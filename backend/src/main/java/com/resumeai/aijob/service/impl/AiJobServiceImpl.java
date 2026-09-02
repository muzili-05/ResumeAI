package com.resumeai.aijob.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.input.ContentVersionFactory;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.service.messaging.AgentJobDispatchService;
import com.resumeai.agent.service.run.AgentRunService;
import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.dto.AiJobResponse;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.aijob.model.AiJobStatus;
import com.resumeai.aijob.model.AiJobType;
import com.resumeai.aijob.service.AiJobFingerprint;
import com.resumeai.aijob.service.AiJobService;
import com.resumeai.analysisclient.AnalysisModels;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * AI 后台任务的创建、查询和人工重试实现。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiJobServiceImpl implements AiJobService {
    private final AiJobMapper mapper;
    private final ResumeService resumeService;
    private final AiJobFingerprint fingerprint;
    private final AiJobProperties properties;
    private final AgentRuntimeProperties agentProperties;
    private final ContentVersionFactory contentVersionFactory;
    private final AgentRunService agentRunService;
    private final AgentJobDispatchService dispatchService;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional
    public AiJobResponse createResumeOptimization(
            Long resumeId,
            String jobDescription,
            String username
    ) {
        var resume = resumeService.findById(resumeId, username)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "简历不存在"));
        if (resume.status() != ResumeStatus.PARSED || resume.extractedText() == null
                || resume.extractedText().isBlank()) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "简历尚未解析完成，请稍后重试"
            );
        }

        String normalizedJd = fingerprint.normalizeJobDescription(jobDescription);
        String resumeContentVersion = contentVersionFactory
                .resume(resume.extractedText())
                .value();
        String requestHash = fingerprint.resumeOptimization(
                resumeId,
                resumeContentVersion,
                normalizedJd,
                properties.getPromptVersion(),
                properties.getModelName(),
                agentProperties.getWorkflowVersion()
        );
        AiJobEntity existing = findByRequest(username, requestHash);
        if (existing != null) {
            AgentRunEntity run = agentRunService.ensureCreated(
                    existing,
                    resumeContentVersion
            );
            dispatchIfPending(existing, run);
            return toResponse(existing);
        }

        LocalDateTime now = LocalDateTime.now();
        AiJobEntity entity = new AiJobEntity();
        entity.setOwnerUsername(username);
        entity.setJobType(AiJobType.RESUME_OPTIMIZATION.name());
        entity.setResumeId(resumeId);
        entity.setResumeVersionTime(resume.updatedAt());
        entity.setRequestHash(requestHash);
        entity.setPromptVersion(properties.getPromptVersion());
        entity.setModelName(properties.getModelName());
        entity.setJobDescription(normalizedJd);
        entity.setStatus(AiJobStatus.PENDING.name());
        entity.setRetryCount(0);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);

        try {
            mapper.insert(entity);
        } catch (DuplicateKeyException exception) {
            AiJobEntity concurrent = findByRequest(username, requestHash);
            if (concurrent == null) {
                throw exception;
            }
            AgentRunEntity run = agentRunService.ensureCreated(
                    concurrent,
                    resumeContentVersion
            );
            dispatchIfPending(concurrent, run);
            return toResponse(concurrent);
        }
        AgentRunEntity run = agentRunService.ensureCreated(
                entity,
                resumeContentVersion
        );
        requestDispatch(entity, run);
        log.info(
                "event=ai_job_created jobId={} type={} resumeId={} username={}",
                entity.getId(), entity.getJobType(), resumeId, username
        );
        return toResponse(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public AiJobResponse detail(Long id, String username) {
        return toResponse(requireOwned(id, username));
    }

    @Override
    @Transactional
    public AiJobResponse retry(Long id, String username) {
        AiJobEntity entity = requireOwned(id, username);
        if (!AiJobStatus.FAILED.name().equals(entity.getStatus())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "只有失败任务可以重新执行"
            );
        }
        LocalDateTime now = LocalDateTime.now();
        AgentRunEntity run = agentRunService.resetFailedByJob(id);
        if (mapper.resetForRetry(id, username, now) != 1) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "任务状态已经变化，请刷新后重试"
            );
        }
        requestDispatch(entity, run);
        AiJobEntity retried = requireOwned(id, username);
        log.info("event=ai_job_retried jobId={} username={}", id, username);
        return toResponse(retried);
    }

    private AiJobEntity findByRequest(String username, String requestHash) {
        return mapper.selectOne(new LambdaQueryWrapper<AiJobEntity>()
                .eq(AiJobEntity::getOwnerUsername, username)
                .eq(AiJobEntity::getJobType, AiJobType.RESUME_OPTIMIZATION.name())
                .eq(AiJobEntity::getRequestHash, requestHash)
                .last("LIMIT 1"));
    }

    private AiJobEntity requireOwned(Long id, String username) {
        AiJobEntity entity = mapper.selectOne(new LambdaQueryWrapper<AiJobEntity>()
                .eq(AiJobEntity::getId, id)
                .eq(AiJobEntity::getOwnerUsername, username)
                .last("LIMIT 1"));
        if (entity == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "AI 任务不存在");
        }
        return entity;
    }

    private void dispatchIfPending(
            AiJobEntity entity,
            AgentRunEntity run
    ) {
        if (AiJobStatus.PENDING.name().equals(entity.getStatus())) {
            requestDispatch(entity, run);
        }
    }

    private void requestDispatch(
            AiJobEntity entity,
            AgentRunEntity run
    ) {
        if (run == null
                || run.getId() == null
                || run.getDispatchVersion() == null) {
            throw new IllegalStateException("Agent Run 调度信息不完整");
        }
        dispatchService.request(
                entity.getId(),
                run.getId(),
                run.getDispatchVersion()
        );
    }

    private AiJobResponse toResponse(AiJobEntity entity) {
        AnalysisModels.ResumeOptimization result = null;
        if (entity.getResultJson() != null && !entity.getResultJson().isBlank()) {
            try {
                result = objectMapper.readValue(
                        entity.getResultJson(),
                        AnalysisModels.ResumeOptimization.class
                );
            } catch (Exception exception) {
                log.error("event=ai_job_result_invalid jobId={}", entity.getId(), exception);
            }
        }
        return new AiJobResponse(
                entity.getId(),
                entity.getJobType(),
                entity.getResumeId(),
                agentRunService.findRunIdByAiJobId(entity.getId()),
                entity.getStatus(),
                result,
                entity.getResultSource(),
                entity.getErrorCode(),
                entity.getErrorMessage(),
                entity.getRetryCount() == null ? 0 : entity.getRetryCount(),
                entity.getLatencyMs(),
                entity.getCreateTime(),
                entity.getUpdateTime()
        );
    }
}
