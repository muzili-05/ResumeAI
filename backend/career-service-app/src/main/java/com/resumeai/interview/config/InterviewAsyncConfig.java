package com.resumeai.interview.config;

import com.resumeai.common.logging.RequestIdContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 面试 SSE 回答评估的专用有界线程池。
 *
 * <p>评估会同步调用 AI（最长约 55 秒），不能放在 JDK 公共 ForkJoinPool 中阻塞其他任务；
 * 线程和队列都满时拒绝，由控制器返回 busy 事件。</p>
 */
@Configuration(proxyBeanMethods = false)
public class InterviewAsyncConfig {

    @Bean(name = "interviewAnswerExecutor")
    public Executor interviewAnswerExecutor(
            @Value("${interview.answer-executor.max-threads:8}") int maxThreads,
            @Value("${interview.answer-executor.queue-capacity:16}") int queueCapacity
    ) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("interview-answer-");
        executor.setCorePoolSize(Math.min(2, maxThreads));
        executor.setMaxPoolSize(maxThreads);
        executor.setQueueCapacity(queueCapacity);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setTaskDecorator(RequestIdContext::propagate);
        executor.initialize();
        return executor;
    }
}
