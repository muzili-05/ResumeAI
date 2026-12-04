package com.resumeai.aijob.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.dto.AiJobResponse;
import com.resumeai.aijob.dto.AiJobSummaryResponse;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.event.AiJobReadyEvent;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.aijob.model.AiJobStatus;
import com.resumeai.aijob.model.AiJobType;
import com.resumeai.aijob.service.AiJobFingerprint;
import com.resumeai.aijob.service.AiJobService;
import com.resumeai.aicontract.AiModels;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/** AI Job 的创建、查询和重试；新任务采用直线优化工作流。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiJobServiceImpl implements AiJobService {
    private static final String WORKFLOW_VERSION = "interview-edition-v1";
    private static final int HISTORY_LIMIT = 20;
    private static final int JOB_TITLE_MAX_LENGTH = 40;
    private final AiJobMapper mapper;
    private final ResumeService resumeService;
    private final AiJobFingerprint fingerprint;
    private final AiJobProperties properties;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    @Override @Transactional
    public AiJobResponse createResumeOptimization(Long resumeId, String jobDescription, String username) {
        var resume = resumeService.findById(resumeId, username)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "简历不存在"));
        if (resume.status() != ResumeStatus.PARSED || resume.extractedText() == null || resume.extractedText().isBlank()) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_CONFLICT, "简历尚未解析完成，请稍后重试");
        }
        String jd = fingerprint.normalizeJobDescription(jobDescription);
        String hash = fingerprint.resumeOptimization(resumeId, fingerprint.resumeContentVersion(resume.extractedText()), jd,
                properties.getPromptVersion(), properties.getModelName(), WORKFLOW_VERSION);
        AiJobEntity existing = findByRequest(username, hash);
        if (existing != null) { dispatchIfPending(existing); return toResponse(existing); }
        LocalDateTime now = LocalDateTime.now();
        AiJobEntity job = new AiJobEntity();
        job.setOwnerUsername(username); job.setJobType(AiJobType.RESUME_OPTIMIZATION.name()); job.setResumeId(resumeId);
        job.setResumeVersionTime(resume.updatedAt()); job.setRequestHash(hash); job.setPromptVersion(properties.getPromptVersion());
        job.setModelName(properties.getModelName()); job.setJobDescription(jd); job.setStatus(AiJobStatus.PENDING.name());
        job.setRetryCount(0); job.setCreateTime(now); job.setUpdateTime(now);
        try { mapper.insert(job); }
        catch (DuplicateKeyException exception) {
            AiJobEntity concurrent = findByRequest(username, hash);
            if (concurrent == null) throw exception;
            dispatchIfPending(concurrent); return toResponse(concurrent);
        }
        dispatch(job);
        return toResponse(job);
    }

    @Override @Transactional(readOnly = true)
    public AiJobResponse detail(Long id, String username) { return toResponse(requireOwned(id, username)); }

    @Override @Transactional(readOnly = true)
    public List<AiJobSummaryResponse> listByResume(Long resumeId, String username) {
        // 按当前用户过滤：别人的简历编号查不到任何记录，不需要另外校验简历归属。
        return mapper.selectList(new LambdaQueryWrapper<AiJobEntity>()
                        .eq(AiJobEntity::getOwnerUsername, username)
                        .eq(AiJobEntity::getResumeId, resumeId)
                        .eq(AiJobEntity::getJobType, AiJobType.RESUME_OPTIMIZATION.name())
                        .orderByDesc(AiJobEntity::getCreateTime, AiJobEntity::getId)
                        .last("LIMIT " + HISTORY_LIMIT))
                .stream()
                .map(this::toSummary)
                .toList();
    }

    @Override @Transactional
    public AiJobResponse retry(Long id, String username) {
        AiJobEntity job = requireOwned(id, username);
        if (!AiJobStatus.FAILED.name().equals(job.getStatus())) throw new BusinessException(ErrorCode.RESOURCE_STATE_CONFLICT, "只有失败任务可以重新执行");
        if (mapper.resetForRetry(id, username, LocalDateTime.now()) != 1) throw new BusinessException(ErrorCode.RESOURCE_STATE_CONFLICT, "任务状态已经变化，请刷新后重试");
        AiJobEntity retried = requireOwned(id, username); dispatch(retried); return toResponse(retried);
    }

    private AiJobEntity findByRequest(String username, String hash) { return mapper.selectOne(new LambdaQueryWrapper<AiJobEntity>().eq(AiJobEntity::getOwnerUsername, username).eq(AiJobEntity::getJobType, AiJobType.RESUME_OPTIMIZATION.name()).eq(AiJobEntity::getRequestHash, hash).last("LIMIT 1")); }
    private AiJobEntity requireOwned(Long id, String username) { AiJobEntity job = mapper.selectOne(new LambdaQueryWrapper<AiJobEntity>().eq(AiJobEntity::getId, id).eq(AiJobEntity::getOwnerUsername, username).last("LIMIT 1")); if (job == null) throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "AI 任务不存在"); return job; }
    private void dispatchIfPending(AiJobEntity job) { if (AiJobStatus.PENDING.name().equals(job.getStatus())) dispatch(job); }
    private void dispatch(AiJobEntity job) { eventPublisher.publishEvent(new AiJobReadyEvent(job.getId())); }
    /** 把任务转成列表摘要：只取匹配分和 JD 第一行，不返回完整结果。 */
    private AiJobSummaryResponse toSummary(AiJobEntity job) {
        AiModels.ResumeOptimization result = parseResult(job);
        return new AiJobSummaryResponse(job.getId(), job.getStatus(), result == null ? null : result.score(),
                jobTitle(job.getJobDescription()), job.getResultSource(), job.getCreateTime());
    }

    /** 取 JD 开头作为记录标题；入库前空白已合并成单个空格，没有换行可分，只能按长度截断。 */
    private static String jobTitle(String jobDescription) {
        return jobDescription.length() > JOB_TITLE_MAX_LENGTH
                ? jobDescription.substring(0, JOB_TITLE_MAX_LENGTH) + "…"
                : jobDescription;
    }

    /** 解析任务结果 JSON；还没有结果或内容损坏时返回 null。 */
    private AiModels.ResumeOptimization parseResult(AiJobEntity job) {
        if (job.getResultJson() == null || job.getResultJson().isBlank()) return null;
        try {
            return objectMapper.readValue(job.getResultJson(), AiModels.ResumeOptimization.class);
        } catch (Exception exception) {
            log.error("AI 任务结果无法解析：event=ai_job_result_invalid jobId={}", job.getId(), exception);
            return null;
        }
    }

    private AiJobResponse toResponse(AiJobEntity job) {
        AiModels.ResumeOptimization result = parseResult(job);
        return new AiJobResponse(job.getId(), job.getJobType(), job.getResumeId(), null, job.getStatus(), result, job.getResultSource(), job.getErrorCode(), job.getErrorMessage(), job.getRetryCount() == null ? 0 : job.getRetryCount(), job.getLatencyMs(), job.getCreateTime(), job.getUpdateTime());
    }
}
