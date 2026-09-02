package com.resumeai.aijob.service;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.service.workflow.AgentWorkflowProcessor;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * 原子抢占并执行一个 AI 后台任务。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AiJobProcessor {
    private static final int MAX_ERROR_MESSAGE_LENGTH = 500;

    private final AiJobMapper mapper;
    private final AgentWorkflowProcessor workflowProcessor;
    private final AgentRuntimeProperties agentProperties;
    private final AgentCheckpointService checkpointService;

    public AiJobProcessOutcome process(Long jobId) {
        if (!agentProperties.isEnabled()) {
            return AiJobProcessOutcome.DISABLED;
        }
        LocalDateTime startedAt = LocalDateTime.now();
        String executionToken = UUID.randomUUID().toString();
        if (mapper.claim(jobId, executionToken, startedAt) != 1) {
            return AiJobProcessOutcome.ALREADY_CLAIMED;
        }
        AiJobEntity entity = mapper.selectById(jobId);
        if (entity == null
                || !Objects.equals(
                executionToken,
                entity.getExecutionToken()
        )) {
            if (entity == null) {
                mapper.deferAfterTransientFailure(
                        jobId,
                        executionToken,
                        LocalDateTime.now()
                );
            }
            log.warn(
                    "event=ai_job_claim_not_visible jobId={} reason={}",
                    jobId,
                    entity == null ? "missing" : "execution_superseded"
            );
            return entity == null
                    ? AiJobProcessOutcome.DEFERRED
                    : AiJobProcessOutcome.ALREADY_CLAIMED;
        }

        try {
            workflowProcessor.process(entity);
            return AiJobProcessOutcome.COMPLETED;
        } catch (TransientDataAccessException exception) {
            int deferred = mapper.deferAfterTransientFailure(
                    jobId,
                    executionToken,
                    LocalDateTime.now()
            );
            log.warn(
                    "event=ai_job_execution_deferred jobId={} type={} reason=transient_data_access persisted={}",
                    jobId,
                    entity.getJobType(),
                    deferred == 1
            );
            return AiJobProcessOutcome.DEFERRED;
        } catch (Exception exception) {
            ErrorCode errorCode = exception instanceof BusinessException businessException
                    ? businessException.getErrorCode()
                    : ErrorCode.INTERNAL_ERROR;
            String message = safeMessage(exception);
            long latencyMs = Math.max(
                    0,
                    Duration.between(
                            startedAt,
                            LocalDateTime.now()
                    ).toMillis()
            );
            try {
                if (checkpointService.convergeUnexpectedFailure(
                        entity,
                        errorCode.name(),
                        message,
                        latencyMs
                )) {
                    log.warn(
                            "event=ai_job_agent_failure_converged jobId={} type={} code={}",
                            jobId,
                            entity.getJobType(),
                            errorCode.name()
                    );
                    return AiJobProcessOutcome.COMPLETED;
                }
            } catch (Exception convergenceFailure) {
                int deferred = mapper.deferAfterTransientFailure(
                        jobId,
                        executionToken,
                        LocalDateTime.now()
                );
                log.error(
                        "event=ai_job_failure_convergence_deferred jobId={} type={} persisted={}",
                        jobId,
                        entity.getJobType(),
                        deferred == 1
                );
                return AiJobProcessOutcome.DEFERRED;
            }
            mapper.markFailed(
                    jobId,
                    executionToken,
                    errorCode.name(),
                    message,
                    latencyMs,
                    LocalDateTime.now()
            );
            log.warn(
                    "event=ai_job_bootstrap_failed jobId={} type={} code={}",
                    jobId, entity.getJobType(), errorCode.name()
            );
            return AiJobProcessOutcome.COMPLETED;
        }
    }

    private String safeMessage(Exception exception) {
        String value = exception.getMessage();
        if (value == null || value.isBlank()) {
            value = "AI 任务执行失败";
        }
        return value.length() <= MAX_ERROR_MESSAGE_LENGTH
                ? value
                : value.substring(0, MAX_ERROR_MESSAGE_LENGTH);
    }
}
