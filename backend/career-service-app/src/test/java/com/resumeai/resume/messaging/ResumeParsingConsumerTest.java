package com.resumeai.resume.messaging;

import com.resumeai.resume.service.ResumeParsingProcessor;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
}
