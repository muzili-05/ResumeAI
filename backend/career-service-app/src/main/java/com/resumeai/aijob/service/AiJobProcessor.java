package com.resumeai.aijob.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import com.resumeai.resume.service.ResumeAnalysisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/** 执行确定性的简历优化后台任务，不再创建 Agent Run。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AiJobProcessor {
    private static final int MAX_ERROR_MESSAGE_LENGTH = 500;
    private final AiJobMapper mapper;
    private final ResumeAnalysisService resumeAnalysisService;
    private final ObjectMapper objectMapper;

    public AiJobProcessOutcome process(Long jobId) {
        LocalDateTime startedAt = LocalDateTime.now();
        String token = UUID.randomUUID().toString();
        if (mapper.claim(jobId, token, startedAt) != 1) return AiJobProcessOutcome.ALREADY_CLAIMED;
        AiJobEntity job = mapper.selectById(jobId);
        if (job == null || !Objects.equals(token, job.getExecutionToken())) return AiJobProcessOutcome.ALREADY_CLAIMED;
        try {
            var result = resumeAnalysisService.optimize(job.getResumeId(), job.getJobDescription(), job.getOwnerUsername());
            long latency = Math.max(0, Duration.between(startedAt, LocalDateTime.now()).toMillis());
            return mapper.markSucceeded(jobId, token, objectMapper.writeValueAsString(result), result.source(), latency, LocalDateTime.now()) == 1
                    ? AiJobProcessOutcome.COMPLETED : AiJobProcessOutcome.ALREADY_CLAIMED;
        } catch (TransientDataAccessException exception) {
            mapper.deferAfterTransientFailure(jobId, token, LocalDateTime.now());
            return AiJobProcessOutcome.DEFERRED;
        } catch (Exception exception) {
            ErrorCode code = exception instanceof BusinessException business ? business.getErrorCode() : ErrorCode.INTERNAL_ERROR;
            long latency = Math.max(0, Duration.between(startedAt, LocalDateTime.now()).toMillis());
            mapper.markFailed(jobId, token, code.name(), safeMessage(exception), latency, LocalDateTime.now());
            log.warn("AI 任务失败：event=ai_job_failed jobId={} code={}", jobId, code.name());
            return AiJobProcessOutcome.COMPLETED;
        }
    }

    private String safeMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) message = "AI 任务执行失败";
        return message.length() <= MAX_ERROR_MESSAGE_LENGTH ? message : message.substring(0, MAX_ERROR_MESSAGE_LENGTH);
    }
}
