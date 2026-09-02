package com.resumeai.agent.service.input;

import com.resumeai.agent.input.ContentVersionFactory;
import com.resumeai.agent.entity.AgentRunInputEntity;
import com.resumeai.agent.mapper.AgentRunInputMapper;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.model.ResumeStatus;
import com.resumeai.resume.service.ResumeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 在创建 Run 的事务中校验并冻结 A2 工具所需的内容版本。
 */
@Service
@RequiredArgsConstructor
public class AgentRunInputService {
    public static final String EXTRACTION_VERSION = "pdfbox-flat-v1";

    private final AgentRunInputMapper mapper;
    private final ResumeService resumeService;
    private final ContentVersionFactory versionFactory;

    /**
     * 创建一次且不可变的 Run 输入记录。
     *
     * <p>{@code resumeVersionTime} 只用于发现“创建 Job 后简历又发生变化”的并发
     * 冲突；真正参与证据链的是正文内容版本。</p>
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunInputEntity create(
            AiJobEntity job,
            Long runId,
            LocalDateTime now
    ) {
        return create(job, runId, now, null);
    }

    /**
     * 使用任务创建入口首次读取正文时得到的内容版本做二次一致性校验。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AgentRunInputEntity create(
            AiJobEntity job,
            Long runId,
            LocalDateTime now,
            String expectedResumeContentVersion
    ) {
        var resume = resumeService.findById(job.getResumeId(), job.getOwnerUsername())
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND,
                        "简历不存在"
                ));
        if (resume.status() != ResumeStatus.PARSED
                || resume.extractedText() == null
                || resume.extractedText().isBlank()) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "简历尚未解析完成"
            );
        }
        var resumeVersion = versionFactory.resume(resume.extractedText());
        if (expectedResumeContentVersion != null
                && !expectedResumeContentVersion.equals(resumeVersion.value())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "简历正文已更新，请重新创建优化任务"
            );
        }
        if (!sameDatabaseTime(resume.updatedAt(), job.getResumeVersionTime())) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_STATE_CONFLICT,
                    "简历已更新，请重新创建优化任务"
            );
        }

        var jdVersion = versionFactory.jobDescription(job.getJobDescription());
        AgentRunInputEntity input = new AgentRunInputEntity();
        input.setRunId(runId);
        input.setResumeContentVersion(resumeVersion.value());
        input.setResumeTextSha256(resumeVersion.textSha256());
        input.setJdContentVersion(jdVersion.value());
        input.setJdTextSha256(jdVersion.textSha256());
        input.setExtractionVersion(EXTRACTION_VERSION);
        input.setCreateTime(now);
        if (mapper.insert(input) != 1) {
            throw new IllegalStateException("无法保存 Agent Run 输入，runId=" + runId);
        }
        return input;
    }

    @Transactional(readOnly = true)
    public AgentRunInputEntity require(Long runId) {
        if (runId == null || runId <= 0) {
            throw new IllegalArgumentException("runId 必须为正数");
        }
        AgentRunInputEntity input = mapper.findByRunId(runId);
        if (input == null) {
            throw new IllegalStateException("Agent Run 缺少不可变输入，runId=" + runId);
        }
        return input;
    }

    private boolean sameDatabaseTime(LocalDateTime first, LocalDateTime second) {
        return first != null
                && second != null
                && first.withNano(0).equals(second.withNano(0));
    }
}
