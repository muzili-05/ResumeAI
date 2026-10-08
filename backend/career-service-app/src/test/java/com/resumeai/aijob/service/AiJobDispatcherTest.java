package com.resumeai.aijob.service;

import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.event.AiJobReadyEvent;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AiJobDispatcherTest {
    @Test
    void injectsDedicatedExecutorWhenTaskSchedulerAlsoExists() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(AiJobMapper.class, () -> mock(AiJobMapper.class));
            context.registerBean(AiJobProcessor.class, () -> mock(AiJobProcessor.class));
            context.registerBean(AiJobProperties.class, AiJobProperties::new);
            context.registerBean("aiJobExecutor", Executor.class, () -> Runnable::run);
            context.registerBean("taskScheduler", Executor.class, () -> command -> {});
            context.registerBean(AiJobDispatcher.class);

            context.refresh();

            assertThat(context.getBean(AiJobDispatcher.class)).isNotNull();
        }
    }

    @Test
    void resumeWorkerCanDisableDispatcher() {
        new ApplicationContextRunner()
                .withBean(AiJobMapper.class, () -> mock(AiJobMapper.class))
                .withBean(AiJobProcessor.class, () -> mock(AiJobProcessor.class))
                .withBean(AiJobProperties.class, AiJobProperties::new)
                .withBean("aiJobExecutor", Executor.class, () -> Runnable::run)
                .withBean(AiJobDispatcher.class)
                .withPropertyValues("ai.jobs.dispatcher-enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AiJobDispatcher.class));
    }

    @Test void dispatchesCommittedEvent() {
        AiJobMapper mapper = mock(AiJobMapper.class); AiJobProcessor processor = mock(AiJobProcessor.class);
        new AiJobDispatcher(mapper, processor, new AiJobProperties(), Runnable::run).onReady(new AiJobReadyEvent(9L));
        verify(processor).process(9L);
    }
}
