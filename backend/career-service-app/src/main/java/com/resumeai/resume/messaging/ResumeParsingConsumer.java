package com.resumeai.resume.messaging;

import com.resumeai.common.logging.RequestIdContext;
import com.resumeai.resume.service.ResumeParsingProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.slf4j.MDC;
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
        // 恢复上传请求的标识；旧消息没有标识时用简历主键生成稳定值，保证 Worker 与 AI 日志可关联。
        String requestId = RequestIdContext.isSafe(message.requestId())
                ? message.requestId()
                : "resume-" + message.resumeId();
        MDC.put(RequestIdContext.MDC_KEY, requestId);
        try {
            log.info("Resume parsing message received: resumeId={}", message.resumeId());
            processor.process(message.resumeId());
        } finally {
            MDC.remove(RequestIdContext.MDC_KEY);
        }
    }
}
