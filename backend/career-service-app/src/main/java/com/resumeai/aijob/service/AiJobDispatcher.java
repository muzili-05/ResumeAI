package com.resumeai.aijob.service;

import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.event.AiJobReadyEvent;
import com.resumeai.aijob.mapper.AiJobMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.Executor;

/** 将 AI Job 交给受控线程池，并恢复短暂中断的任务；简历解析 Worker 通过 ai.jobs.dispatcher-enabled=false 关闭。 */
@Component
@ConditionalOnProperty(name = "ai.jobs.dispatcher-enabled", havingValue = "true", matchIfMissing = true)
@Slf4j
public class AiJobDispatcher {
    private final AiJobMapper mapper;
    private final AiJobProcessor processor;
    private final AiJobProperties properties;
    private final Executor executor;

    public AiJobDispatcher(
            AiJobMapper mapper,
            AiJobProcessor processor,
            AiJobProperties properties,
            @Qualifier("aiJobExecutor") Executor executor
    ) {
        this.mapper = mapper;
        this.processor = processor;
        this.properties = properties;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onReady(AiJobReadyEvent event) { submit(event.jobId()); }

    @Scheduled(fixedDelayString = "${ai.jobs.dispatch-delay-ms:2000}")
    public void dispatchPending() {
        LocalDateTime now = LocalDateTime.now();
        mapper.recoverStaleRunning(now.minus(Duration.ofMillis(properties.getStaleAfterMs())), now);
        mapper.findPendingIds(properties.getDispatchBatchSize()).forEach(this::submit);
    }

    private void submit(Long jobId) {
        try { executor.execute(() -> processor.process(jobId)); }
        catch (TaskRejectedException exception) { log.warn("线程池已满，AI 任务延后派发：event=ai_job_dispatch_deferred jobId={} reason=executor_saturated", jobId); }
    }
}
