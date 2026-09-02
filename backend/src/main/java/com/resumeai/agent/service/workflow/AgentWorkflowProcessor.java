package com.resumeai.agent.service.workflow;

import com.resumeai.agent.config.AgentRuntimeProperties;
import com.resumeai.agent.entity.AgentRunEntity;
import com.resumeai.agent.entity.AgentStepEntity;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.model.AgentRunStatus;
import com.resumeai.agent.planning.AgentPlanValidationException;
import com.resumeai.agent.service.run.AgentRunService;
import com.resumeai.agent.runtime.AgentExecutionSupersededException;
import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.service.runtime.lease.AgentStepLeaseService;
import com.resumeai.agent.service.runtime.recovery.AgentLeaseRecoveryService;
import com.resumeai.agent.workflow.AgentStepOutput;
import com.resumeai.agent.tool.AgentToolSchemaValidationException;
import com.resumeai.agent.tool.AgentToolExecutionException;
import com.resumeai.aijob.entity.AiJobEntity;
import com.resumeai.common.api.ErrorCode;
import com.resumeai.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 顺序驱动固定七步工作流，不在模型调用期间持有数据库事务。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AgentWorkflowProcessor {
    private static final int MAX_ERROR_MESSAGE_LENGTH = 500;
    private static final int TRANSIENT_OPERATION_MAX_ATTEMPTS = 3;

    private final AgentRunService runService;
    private final AgentRunMapper runMapper;
    private final AgentRunPolicyMapper runPolicyMapper;
    private final AgentStepMapper stepMapper;
    private final FixedAgentStepExecutor stepExecutor;
    private final AgentCheckpointService checkpointService;
    private final AgentStepLeaseService leaseService;
    private final AgentLeaseRecoveryService leaseRecoveryService;
    private final FixedAgentWorkflowDefinition workflow;
    private final AgentRuntimeProperties properties;

    public void process(AiJobEntity job) {
        Instant runTimer = Instant.now();
        AgentRunEntity run = runService.ensureCreated(job);
        startIfCreated(run);
        recoverStaleStep(run, job);
        if (expireControlledRunIfNeeded(job, run, runTimer)) {
            return;
        }

        int maxClaims = Math.max(1, run.getTotalSteps());
        if (workflow.isControlled(run.getWorkflowVersion())) {
            var policy = runPolicyMapper.findByRunId(run.getId());
            maxClaims = policy == null
                    ? maxClaims
                    : Math.max(
                    maxClaims,
                    2 * Math.max(
                            1,
                            policy.getStepMaxAttempts() == null
                                    ? 1
                                    : policy.getStepMaxAttempts()
                    )
                            + Math.max(
                            0,
                            policy.getMaxToolCalls() == null
                                    ? 0
                                    : policy.getMaxToolCalls()
                    )
            );
        }
        int claimedCount = 0;
        int idleChecks = 0;
        int maxIdleChecks = Math.max(3, maxClaims);
        while (claimedCount < maxClaims && idleChecks < maxIdleChecks) {
            run = runMapper.selectById(run.getId());
            if (run == null || !AgentRunStatus.RUNNING.name().equals(run.getStatus())) {
                return;
            }
            if (expireControlledRunIfNeeded(job, run, runTimer)) {
                return;
            }
            if (workflow.isControlled(run.getWorkflowVersion())) {
                RunningLeaseState runningLease = handleRunningLease(run, job);
                if (runningLease == RunningLeaseState.RECOVERED) {
                    idleChecks++;
                    continue;
                }
                if (runningLease == RunningLeaseState.BLOCKED) {
                    return;
                }
            }
            AgentStepEntity step = stepMapper.findNextExecutable(run.getId());
            if (step == null) {
                if (workflow.isControlled(run.getWorkflowVersion())
                        && waitForPendingRetry(run.getId())) {
                    idleChecks++;
                    continue;
                }
                // 可能有另一个仍持有效令牌的执行线程；等待下次扫描，不能并发重复调用。
                return;
            }

            String executionToken = UUID.randomUUID().toString();
            LocalDateTime claimedAt = LocalDateTime.now();
            AgentStepEntity claimedStep;
            try {
                claimedStep = leaseService.claim(
                        job.getId(),
                        job.getExecutionToken(),
                        run.getId(),
                        step.getId(),
                        executionToken,
                        claimedAt
                );
            } catch (AgentExecutionSupersededException exception) {
                if (workflow.isControlled(run.getWorkflowVersion())
                        && recoverSupersededLease(run, job)) {
                    continue;
                }
                return;
            } catch (TransientDataAccessException exception) {
                throw exception;
            } catch (Exception exception) {
                persistClaimFailure(
                        job,
                        run,
                        step,
                        executionToken,
                        exception,
                        runTimer
                );
                return;
            }
            if (claimedStep == null) {
                idleChecks++;
                continue;
            }
            claimedCount++;
            idleChecks = 0;
            Instant stepTimer = Instant.now();
            AgentRunEntity executingRun = run;
            try {
                AgentStepOutput output = retryTransient(
                        executingRun.getId(),
                        claimedStep.getId(),
                        "step_execute",
                        () -> workflow.isControlled(
                                executingRun.getWorkflowVersion()
                        )
                                ? stepExecutor.execute(
                                job,
                                executingRun,
                                claimedStep,
                                executionToken
                        )
                                : stepExecutor.execute(
                                job,
                                executingRun,
                                claimedStep
                        )
                );
                long stepLatency = elapsed(stepTimer);
                if (output.waitingHuman()) {
                    int confirmationCount = retryTransient(
                            executingRun.getId(),
                            claimedStep.getId(),
                            "human_checkpoint",
                            () -> checkpointService.waitForHuman(
                                    job,
                                    executingRun,
                                    claimedStep,
                                    executionToken,
                                    output,
                                    stepLatency
                            )
                    );
                    log.info(
                            "event=agent_step_waiting_human runId={} stepId={} stepNo={} confirmationCount={} latencyMs={}",
                            run.getId(),
                            claimedStep.getId(),
                            claimedStep.getStepNo(),
                            confirmationCount,
                            stepLatency
                    );
                    return;
                }
                retryTransient(
                        executingRun.getId(),
                        claimedStep.getId(),
                        "success_checkpoint",
                        () -> {
                            checkpointService.complete(
                                    job,
                                    executingRun,
                                    claimedStep,
                                    executionToken,
                                    output,
                                    stepLatency,
                                    elapsed(runTimer)
                            );
                            return null;
                        }
                );
                log.info(
                        "event=agent_step_succeeded runId={} stepId={} stepNo={} stepType={} latencyMs={}",
                        run.getId(),
                        claimedStep.getId(),
                        claimedStep.getStepNo(),
                        claimedStep.getStepType(),
                        stepLatency
                );
            } catch (AgentToolExecutionException exception) {
                AgentCheckpointService.ToolFailureOutcome outcome;
                try {
                    outcome = retryTransient(
                            run.getId(),
                            claimedStep.getId(),
                            "failure_checkpoint",
                            () -> checkpointService.failTool(
                                    job,
                                    executingRun.getId(),
                                    claimedStep.getId(),
                                    executionToken,
                                    exception,
                                    elapsed(runTimer)
                            )
                    );
                } catch (AgentExecutionSupersededException superseded) {
                    // catch 块里抛出的异常不会进入下面的同级 catch；必须在这里吞掉，
                    // 否则旧执行器会冒泡到 AiJobProcessor，误伤已经接管的新版任务。
                    log.warn(
                            "event=agent_tool_failure_discarded runId={} stepId={} reason=execution_superseded",
                            run.getId(),
                            claimedStep.getId()
                    );
                    if (recoverSupersededLease(run, job)) {
                        continue;
                    }
                    expireControlledRunIfNeeded(job, run, runTimer);
                    return;
                } catch (TransientDataAccessException transientFailure) {
                    throw transientFailure;
                } catch (Exception failurePersistenceException) {
                    persistFailure(
                            job,
                            run,
                            claimedStep,
                            executionToken,
                            failurePersistenceException,
                            stepTimer,
                            runTimer
                    );
                    return;
                }
                if (!outcome.retryScheduled()) {
                    return;
                }
                log.warn(
                        "event=agent_tool_retry_scheduled runId={} stepId={} code={} delayMs={}",
                        run.getId(),
                        claimedStep.getId(),
                        exception.safeErrorCode(),
                        outcome.retryDelayMs()
                );
                if (!waitForRetry(outcome.retryDelayMs())) {
                    return;
                }
                continue;
            } catch (AgentExecutionSupersededException exception) {
                log.warn(
                        "event=agent_step_result_discarded runId={} stepId={} reason=execution_superseded",
                        run.getId(),
                        claimedStep.getId()
                );
                if (recoverSupersededLease(run, job)) {
                    continue;
                }
                expireControlledRunIfNeeded(job, run, runTimer);
                return;
            } catch (TransientDataAccessException exception) {
                // 交还外层 AiJobProcessor 重新排队；数据库瞬时故障不是业务失败。
                throw exception;
            } catch (Exception exception) {
                persistFailure(
                        job,
                        run,
                        claimedStep,
                        executionToken,
                        exception,
                        stepTimer,
                        runTimer
                );
                return;
            }
        }
    }

    private void startIfCreated(AgentRunEntity run) {
        if (AgentRunStatus.CREATED.name().equals(run.getStatus())) {
            runMapper.start(run.getId(), LocalDateTime.now());
        }
    }

    private void recoverStaleStep(AgentRunEntity run, AiJobEntity job) {
        LocalDateTime now = LocalDateTime.now();
        int recovered = workflow.isControlled(run.getWorkflowVersion())
                ? leaseRecoveryService.recover(
                run.getId(),
                job.getId(),
                job.getExecutionToken(),
                now
        )
                : stepMapper.recoverStale(
                        run.getId(),
                        now.minus(Duration.ofMillis(
                                properties.getStaleAfterMs()
                        )),
                        now
                );
        if (recovered > 0) {
            log.warn(
                    "event=agent_steps_stale_recovered runId={} count={}",
                    run.getId(),
                    recovered
            );
        }
    }

    private void persistFailure(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String executionToken,
            Exception exception,
            Instant stepTimer,
            Instant runTimer
    ) {
        String code = exception instanceof AgentPlanValidationException planFailure
                ? planFailure.error().name()
                : exception instanceof BusinessException businessException
                ? businessException.getErrorCode().name()
                : ErrorCode.INTERNAL_ERROR.name();
        String message = workflow.isControlled(run.getWorkflowVersion())
                ? safeControlledMessage(code)
                : safeMessage(exception);
        try {
            checkpointService.fail(
                    job,
                    run.getId(),
                    step.getId(),
                    executionToken,
                    code,
                    message,
                    elapsed(stepTimer),
                    elapsed(runTimer)
            );
            log.warn(
                    "event=agent_step_failed runId={} stepId={} stepNo={} stepType={} code={} failureType={} diagnostic={}",
                    run.getId(),
                    step.getId(),
                    step.getStepNo(),
                    step.getStepType(),
                    code,
                    exception.getClass().getSimpleName(),
                    safeFailureDiagnostic(exception)
            );
        } catch (AgentExecutionSupersededException superseded) {
            log.warn(
                    "event=agent_step_failure_discarded runId={} stepId={} reason=execution_superseded",
                    run.getId(),
                    step.getId()
            );
        }
    }

    private long elapsed(Instant started) {
        return Math.max(0, Duration.between(started, Instant.now()).toMillis());
    }

    private String safeMessage(Exception exception) {
        String value = exception.getMessage();
        if (value == null || value.isBlank()) {
            value = "Agent 步骤执行失败";
        }
        return value.length() <= MAX_ERROR_MESSAGE_LENGTH
                ? value
                : value.substring(0, MAX_ERROR_MESSAGE_LENGTH);
    }

    private String safeControlledMessage(String errorCode) {
        if (errorCode != null && errorCode.startsWith("PLAN_")) {
            return "受控计划未通过服务端安全策略";
        }
        return "Agent 步骤执行失败，详情已按安全错误码记录";
    }

    /**
     * 受控流程只记录异常类型；Schema 异常额外记录字段名，不记录原始输入或模型响应。
     */
    private String safeFailureDiagnostic(Exception exception) {
        if (exception instanceof AgentToolSchemaValidationException
                || exception instanceof IllegalStateException) {
            return safeMessage(exception);
        }
        return exception.getClass().getSimpleName();
    }

    private boolean waitForRetry(long delayMs) {
        try {
            Thread.sleep(Math.max(0, delayMs));
            return true;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * 同一执行令牌内只重试数据库瞬时错误。
     *
     * <p>工具调用成功检查点仍使用原 output 和 token，不会因为一次死锁就等待
     * Step 租约过期并耗尽业务尝试次数。</p>
     */
    private <T> T retryTransient(
            Long runId,
            Long stepId,
            String operation,
            Supplier<T> action
    ) {
        long delayMs = Math.max(1, properties.getRetryInitialBackoffMs());
        for (int attempt = 1;
             attempt <= TRANSIENT_OPERATION_MAX_ATTEMPTS;
             attempt++) {
            try {
                return action.get();
            } catch (TransientDataAccessException exception) {
                if (attempt == TRANSIENT_OPERATION_MAX_ATTEMPTS) {
                    throw exception;
                }
                log.warn(
                        "event=agent_transient_operation_retry runId={} stepId={} operation={} attempt={}",
                        runId,
                        stepId,
                        operation,
                        attempt
                );
                if (!waitForRetry(delayMs)) {
                    throw exception;
                }
                delayMs = Math.min(
                        properties.getRetryMaxBackoffMs(),
                        Math.max(delayMs, 1) * 2
                );
            }
        }
        throw new IllegalStateException("瞬时重试循环未返回");
    }

    private void persistClaimFailure(
            AiJobEntity job,
            AgentRunEntity run,
            AgentStepEntity step,
            String attemptedExecutionToken,
            Exception exception,
            Instant runTimer
    ) {
        String code = exception instanceof BusinessException businessException
                ? businessException.getErrorCode().name()
                : ErrorCode.INTERNAL_ERROR.name();
        String message = workflow.isControlled(run.getWorkflowVersion())
                ? safeControlledMessage(code)
                : safeMessage(exception);
        try {
            checkpointService.failBeforeExecution(
                    job,
                    run.getId(),
                    step.getId(),
                    attemptedExecutionToken,
                    step.getAttemptCount() == null
                            ? 0
                            : step.getAttemptCount(),
                    code,
                    message,
                    elapsed(runTimer)
            );
            log.warn(
                    "event=agent_step_claim_failed runId={} stepId={} code={}",
                    run.getId(),
                    step.getId(),
                    code
            );
        } catch (AgentExecutionSupersededException superseded) {
            log.warn(
                    "event=agent_step_claim_failure_discarded runId={} stepId={} reason=execution_superseded",
                    run.getId(),
                    step.getId()
            );
        }
    }

    private boolean waitForPendingRetry(Long runId) {
        Long databaseDelayMs = stepMapper.findPendingRetryDelayMs(runId);
        if (databaseDelayMs == null
                || databaseDelayMs < 0
                || databaseDelayMs > properties.getRetryMaxBackoffMs() + 1_000) {
            return false;
        }
        // CEIL 后再留少量调度余量，下一次查询应已跨过 DATETIME(6) 边界。
        return waitForRetry(databaseDelayMs + 5);
    }

    /**
     * 处理“工具已返回，但检查点事务在租约边界之后提交”的情况。
     *
     * <p>等待时间由数据库时钟计算，最长受冻结节点超时约束；等待结束后立即
     * SUPERSEDE 旧调用并恢复 Step，避免外层 Job 正常返回后长期停在 RUNNING。</p>
     */
    private RunningLeaseState handleRunningLease(
            AgentRunEntity run,
            AiJobEntity job
    ) {
        Long databaseDelayMs = stepMapper.findRunningLeaseDelayMs(run.getId());
        if (databaseDelayMs == null) {
            return RunningLeaseState.NONE;
        }
        if (databaseDelayMs < 0) {
            return RunningLeaseState.BLOCKED;
        }
        var policy = runPolicyMapper.findByRunId(run.getId());
        long maxWaitMs = policy == null || policy.getStepTimeoutMs() == null
                ? properties.getStepTimeoutMs()
                : policy.getStepTimeoutMs();
        if (databaseDelayMs > maxWaitMs + 1_000) {
            return RunningLeaseState.BLOCKED;
        }
        if (!waitForRetry(databaseDelayMs + 5)) {
            return RunningLeaseState.BLOCKED;
        }
        return recoverSupersededLease(run, job)
                ? RunningLeaseState.RECOVERED
                : RunningLeaseState.BLOCKED;
    }

    private boolean recoverSupersededLease(
            AgentRunEntity run,
            AiJobEntity job
    ) {
        LocalDateTime databaseNow = stepMapper.currentDatabaseTime();
        int recovered = leaseRecoveryService.recover(
                run.getId(),
                job.getId(),
                job.getExecutionToken(),
                databaseNow == null ? LocalDateTime.now() : databaseNow
        );
        if (recovered > 0) {
            log.warn(
                    "event=agent_steps_stale_handled runId={} count={}",
                    run.getId(),
                    recovered
            );
            return true;
        }
        return false;
    }

    private boolean expireControlledRunIfNeeded(
            AiJobEntity job,
            AgentRunEntity run,
            Instant runTimer
    ) {
        return workflow.isControlled(run.getWorkflowVersion())
                && checkpointService.expireControlledRunIfNeeded(
                        job,
                        run.getId(),
                        elapsed(runTimer)
                );
    }

    private enum RunningLeaseState {
        NONE,
        RECOVERED,
        BLOCKED
    }
}
