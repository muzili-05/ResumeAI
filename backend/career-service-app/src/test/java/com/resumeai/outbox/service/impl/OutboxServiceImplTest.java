package com.resumeai.outbox.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.common.logging.RequestIdContext;
import com.resumeai.outbox.entity.OutboxEventEntity;
import com.resumeai.outbox.mapper.OutboxEventMapper;
import com.resumeai.resume.messaging.ResumeParsingMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OutboxServiceImplTest {
    private final OutboxEventMapper mapper = mock(OutboxEventMapper.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final OutboxServiceImpl service = new OutboxServiceImpl(mapper, objectMapper);

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void storesUploadRequestIdInParsingEvent() throws Exception {
        when(mapper.insert(any(OutboxEventEntity.class))).thenReturn(1);
        MDC.put(RequestIdContext.MDC_KEY, "req-upload");

        service.enqueueResumeParsing(42L);

        assertThat(storedMessage()).isEqualTo(new ResumeParsingMessage(42L, "req-upload"));
    }

    @Test
    void storesNullRequestIdOutsideHttpRequest() throws Exception {
        when(mapper.insert(any(OutboxEventEntity.class))).thenReturn(1);

        service.enqueueResumeParsing(42L);

        assertThat(storedMessage().requestId()).isNull();
    }

    private ResumeParsingMessage storedMessage() throws Exception {
        ArgumentCaptor<OutboxEventEntity> captor = ArgumentCaptor.forClass(OutboxEventEntity.class);
        verify(mapper).insert(captor.capture());
        return objectMapper.readValue(captor.getValue().getPayloadJson(), ResumeParsingMessage.class);
    }
}
