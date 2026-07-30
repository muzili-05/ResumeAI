package com.resumeai.agent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A3 工具调用使用独立有界线程池，避免挂起的模型调用占满 AI Job 调度线程。
 *
 * <p>线程中断只能停止等待，真正的迟到结果仍由 Step execution token 拦截。
 * 进程级强制隔离属于 A5。</p>
 */
@Configuration(proxyBeanMethods = false)
public class AgentToolExecutorConfig {

    @Bean(name = "agentToolExecutor", destroyMethod = "shutdown")
    public ExecutorService agentToolExecutor(AgentRuntimeProperties properties) {
        int coreSize = properties.getToolCorePoolSize();
        int maxSize = properties.getToolMaxPoolSize();
        if (coreSize > maxSize) {
            throw new IllegalStateException(
                    "AGENT_TOOL_CORE_POOL_SIZE 不能大于 AGENT_TOOL_MAX_POOL_SIZE"
            );
        }
        if (properties.getRetryInitialBackoffMs()
                > properties.getRetryMaxBackoffMs()) {
            throw new IllegalStateException(
                    "AGENT_RETRY_INITIAL_BACKOFF_MS 不能大于 AGENT_RETRY_MAX_BACKOFF_MS"
            );
        }
        BlockingQueue<Runnable> queue = properties.getToolQueueCapacity() == 0
                ? new SynchronousQueue<>()
                : new ArrayBlockingQueue<>(properties.getToolQueueCapacity());
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                coreSize,
                maxSize,
                60,
                TimeUnit.SECONDS,
                queue,
                namedThreadFactory(),
                new ThreadPoolExecutor.AbortPolicy()
        );
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private ThreadFactory namedThreadFactory() {
        AtomicInteger sequence = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(
                    task,
                    "career-agent-tool-" + sequence.incrementAndGet()
            );
            thread.setDaemon(false);
            return thread;
        };
    }
}
