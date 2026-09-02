package com.resumeai.aijob.service;

import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.event.AiJobReadyEvent;
import com.resumeai.aijob.mapper.AiJobMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.agent.service.runtime.recovery.AgentLeaseRecoveryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.Executor;

/**
 * 将已提交的数据库任务交给受控线程池，并定时恢复中断任务。
 */
@Component
@ConditionalOnProperty(
        name = "career.agent.dispatch.mode",
        havingValue = "LOCAL",
        matchIfMissing = true
)
@Slf4j
public class AiJobDispatcher {
    private final AiJobMapper mapper;
    private final AiJobProcessor processor;
    private final AiJobProperties properties;
    private final AgentRunMapper runMapper;
    private final AgentCheckpointService checkpointService;
    private final AgentLeaseRecoveryService leaseRecoveryService;

    private final Executor executor;

    public AiJobDispatcher(
            AiJobMapper mapper,
            AiJobProcessor processor,
            AiJobProperties properties,
            AgentRunMapper runMapper,
            AgentCheckpointService checkpointService,
            AgentLeaseRecoveryService leaseRecoveryService,
            @Qualifier("aiJobExecutor") Executor executor
    ) {
        this.mapper = mapper;
        this.processor = processor;
        this.properties = properties;
        this.runMapper = runMapper;
        this.checkpointService = checkpointService;
        this.leaseRecoveryService = leaseRecoveryService;
        this.executor = executor;
    }

    @TransactionalEventListener(
            phase = TransactionPhase.AFTER_COMMIT,
            fallbackExecution = true
    )
    public void onReady(AiJobReadyEvent event) {
        submit(event.jobId());
    }

    @Scheduled(fixedDelayString = "${ai.jobs.dispatch-delay-ms:2000}")
    public void dispatchPending() {
        LocalDateTime now = LocalDateTime.now();
        int expired = 0;
        for (Long runId : runMapper.findExpiredControlledIds(
                properties.getDispatchBatchSize()
        )) {
            try {
                if (checkpointService.expireControlledRunFromScheduler(runId)) {
                    expired++;
                }
            } catch (RuntimeException exception) {
                log.warn(
                        "event=controlled_agent_deadline_enforcement_deferred runId={}",
                        runId
                );
            }
        }
        if (expired > 0) {
            log.warn(
                    "event=controlled_agent_deadlines_enforced count={}",
                    expired
            );
        }
        int leaseReady = 0;
        for (Long runId : mapper.findReadyControlledRunIds(
                properties.getDispatchBatchSize()
        )) {
            try {
                if (leaseRecoveryService.requeueReadyJob(runId, now)) {
                    leaseReady++;
                }
            } catch (RuntimeException exception) {
                log.warn(
                        "event=controlled_agent_lease_requeue_deferred runId={}",
                        runId
                );
            }
        }
        if (leaseReady > 0) {
            log.warn(
                    "event=controlled_agent_leases_requeued count={}",
                    leaseReady
            );
        }
        int recovered = mapper.recoverStaleRunning(
                now.minus(Duration.ofMillis(properties.getStaleAfterMs())),
                now
        );
        if (recovered > 0) {
            log.warn("event=ai_jobs_stale_recovered count={}", recovered);
        }
        for (Long jobId : mapper.findPendingIds(properties.getDispatchBatchSize())) {
            submit(jobId);
        }
    }

    private void submit(Long jobId) {
        try {
            executor.execute(() -> processor.process(jobId));
        } catch (TaskRejectedException exception) {
            log.warn("event=ai_job_dispatch_deferred jobId={} reason=executor_saturated", jobId);
        }
    }
}
