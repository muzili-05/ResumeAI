package com.resumeai.aijob.config;

import com.resumeai.common.logging.RequestIdContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * AI 后台任务的受控线程池和定时扫描配置。
 */
@Configuration
@EnableScheduling
public class AiJobConfig {

    @Bean(name = "aiJobExecutor")
    public Executor aiJobExecutor(AiJobProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("ai-job-");
        executor.setCorePoolSize(properties.getCorePoolSize());
        executor.setMaxPoolSize(properties.getMaxPoolSize());
        executor.setQueueCapacity(properties.getQueueCapacity());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        // 任务在请求提交后执行，复制提交线程的请求标识到工作线程。
        executor.setTaskDecorator(RequestIdContext::propagate);
        executor.initialize();
        return executor;
    }
}
