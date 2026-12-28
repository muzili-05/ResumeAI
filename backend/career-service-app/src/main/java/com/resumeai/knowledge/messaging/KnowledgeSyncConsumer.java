package com.resumeai.knowledge.messaging;

import com.resumeai.common.logging.RequestIdContext;
import com.resumeai.knowledge.config.KnowledgeRabbitConfig;
import com.resumeai.knowledge.service.KnowledgeSyncProcessor;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** 知识库同步消息消费者，和简历解析部署在同一个 Worker。 */
@Component
@ConditionalOnProperty(name = "resume.rabbit.consumer-enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class KnowledgeSyncConsumer {
    private final KnowledgeSyncProcessor processor;

    /** 逐条处理：AI 侧入库本来就是串行的，并发消费只会让后面的请求干等到超时。 */
    @RabbitListener(queues = KnowledgeRabbitConfig.QUEUE, concurrency = "1")
    public void consume(KnowledgeSyncMessage message) {
        MDC.put(RequestIdContext.MDC_KEY, RequestIdContext.isSafe(message.requestId())
                ? message.requestId()
                : "knowledge-" + message.documentId());
        try {
            processor.process(message.documentId());
        } finally {
            MDC.remove(RequestIdContext.MDC_KEY);
        }
    }
}
