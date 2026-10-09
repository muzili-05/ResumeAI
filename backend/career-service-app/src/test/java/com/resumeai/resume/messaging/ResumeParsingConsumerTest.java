package com.resumeai.resume.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumeai.common.logging.RequestIdContext;
import com.resumeai.resume.service.ResumeParsingProcessor;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ResumeParsingConsumerTest {
    private final ResumeParsingProcessor processor = mock(ResumeParsingProcessor.class);
    private final ResumeParsingConsumer consumer = new ResumeParsingConsumer(processor);

    @Test
    void shouldDelegateValidMessageToProcessor() {
        consumer.consume(new ResumeParsingMessage(42L));

        verify(processor).process(42L);
    }

    @Test
    void shouldRejectMessageWithoutResumeIdWithoutRequeue() {
        assertThatThrownBy(() -> consumer.consume(new ResumeParsingMessage(null)))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
    }

    @Test
    void restoresUploadRequestIdWhileProcessing() {
        AtomicReference<String> seen = captureRequestIdDuringProcessing();

        consumer.consume(new ResumeParsingMessage(42L, "req-upload"));

        assertThat(seen.get()).isEqualTo("req-upload");
        assertThat(MDC.get(RequestIdContext.MDC_KEY)).isNull();
    }

    @Test
    void derivesStableRequestIdForLegacyOrUnsafeMessages() {
        AtomicReference<String> seen = captureRequestIdDuringProcessing();

        consumer.consume(new ResumeParsingMessage(42L, "bad id\nforged"));

        assertThat(seen.get()).isEqualTo("resume-42");
    }

    @Test
    void legacyPayloadWithoutRequestIdStillDeserializes() throws Exception {
        var message = new ObjectMapper().readValue("{\"resumeId\":7}", ResumeParsingMessage.class);

        assertThat(message.resumeId()).isEqualTo(7L);
        assertThat(message.requestId()).isNull();
    }

    private AtomicReference<String> captureRequestIdDuringProcessing() {
        AtomicReference<String> seen = new AtomicReference<>();
        doAnswer(invocation -> {
            seen.set(MDC.get(RequestIdContext.MDC_KEY));
            return null;
        }).when(processor).process(anyLong());
        return seen;
    }
}
