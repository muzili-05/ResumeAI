package com.resumeai.aijob.service;

import com.resumeai.aijob.config.AiJobProperties;
import com.resumeai.aijob.event.AiJobReadyEvent;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class AiJobDispatcherTest {
    @Test void dispatchesCommittedEvent() {
        AiJobMapper mapper = mock(AiJobMapper.class); AiJobProcessor processor = mock(AiJobProcessor.class);
        new AiJobDispatcher(mapper, processor, new AiJobProperties(), Runnable::run).onReady(new AiJobReadyEvent(9L));
        verify(processor).process(9L);
    }
}
