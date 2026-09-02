package com.resumeai.agent.service.runtime.recovery;

import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.service.runtime.checkpoint.AgentCheckpointService;
import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.mapper.AiJobMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 独立 Runtime 的数据库租约恢复器。
 *
 * <p>它只修复过期状态，不绕过 RabbitMQ 直接执行 PENDING Job；恢复后的重试消息仍需
 * 由手动 ACK 消费者推进。</p>
 */
@Component
@ConditionalOnProperty(
        name = "career.agent.dispatch.consumer-enabled",
        havingValue = "true"
)
@RequiredArgsConstructor
@Slf4j
public class AgentRuntimeRecoveryScheduler {
    private final AiJobMapper jobMapper;
    private final AgentRunMapper runMapper;
    private final AiJobProperties jobProperties;
    private final AgentCheckpointService checkpointService;
    private final AgentLeaseRecoveryService leaseRecoveryService;

    @Scheduled(fixedDelayString = "${career.agent.dispatch.recovery-delay-ms:2000}")
    public void recover() {
        LocalDateTime now = LocalDateTime.now();
        for (Long runId : runMapper.findExpiredControlledIds(
                jobProperties.getDispatchBatchSize()
        )) {
            try {
                checkpointService.expireControlledRunFromScheduler(runId);
            } catch (RuntimeException exception) {
                log.warn(
                        "event=agent_runtime_deadline_recovery_deferred runId={}",
                        runId
                );
            }
        }
        for (Long runId : jobMapper.findReadyControlledRunIds(
                jobProperties.getDispatchBatchSize()
        )) {
            try {
                leaseRecoveryService.requeueReadyJob(runId, now);
            } catch (RuntimeException exception) {
                log.warn(
                        "event=agent_runtime_lease_recovery_deferred runId={}",
                        runId
                );
            }
        }
        LocalDateTime staleCutoff = now.minus(
                Duration.ofMillis(jobProperties.getStaleAfterMs())
        );
        for (Long runId : runMapper.findStaleIdleControlledIds(
                staleCutoff,
                jobProperties.getDispatchBatchSize()
        )) {
            try {
                if (leaseRecoveryService.requeueStaleIdleJob(
                        runId,
                        staleCutoff,
                        now
                )) {
                    log.warn(
                            "event=agent_runtime_idle_claim_recovered runId={}",
                            runId
                    );
                }
            } catch (RuntimeException exception) {
                log.warn(
                        "event=agent_runtime_idle_claim_recovery_deferred runId={}",
                        runId
                );
            }
        }
        int recovered = jobMapper.recoverStaleRunning(
                staleCutoff,
                now
        );
        if (recovered > 0) {
            log.warn(
                    "event=agent_runtime_jobs_recovered count={}",
                    recovered
            );
        }
    }
}
