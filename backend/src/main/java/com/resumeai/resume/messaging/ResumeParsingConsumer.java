package com.resumeai.resume.messaging;

import com.resumeai.resume.service.ResumeParsingProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * RabbitMQ 简历解析任务消费者。
 */
@Component
@ConditionalOnProperty(
        name = "resume.rabbit.consumer-enabled",
        havingValue = "true",
        matchIfMissing = true
)
@RequiredArgsConstructor
@Slf4j
public class ResumeParsingConsumer {
    private final ResumeParsingProcessor processor;

    @RabbitListener(queues = "${resume.rabbit.queue:resume.parsing.queue}")
    public void consume(ResumeParsingMessage message) {
        if (message == null || message.resumeId() == null) {
            throw new AmqpRejectAndDontRequeueException("简历解析消息缺少 resumeId");
        }
        log.info("Resume parsing message received: resumeId={}", message.resumeId());
        processor.process(message.resumeId());
    }
}
