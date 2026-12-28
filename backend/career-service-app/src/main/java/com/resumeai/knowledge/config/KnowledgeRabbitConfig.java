package com.resumeai.knowledge.config;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 声明知识库同步用的交换机、队列和死信队列。 */
@Configuration
public class KnowledgeRabbitConfig {
    public static final String EXCHANGE = "knowledge.sync.exchange";
    public static final String QUEUE = "knowledge.sync.queue";
    public static final String ROUTING_KEY = "knowledge.sync";
    private static final String DEAD_EXCHANGE = "knowledge.sync.dlx";
    private static final String DEAD_QUEUE = "knowledge.sync.dead.queue";

    /** 单独用一条队列，长文档入库不会堵住简历解析。 */
    @Bean
    public Declarables knowledgeSyncTopology() {
        DirectExchange exchange = new DirectExchange(EXCHANGE, true, false);
        DirectExchange deadExchange = new DirectExchange(DEAD_EXCHANGE, true, false);
        Queue queue = QueueBuilder.durable(QUEUE)
                .deadLetterExchange(DEAD_EXCHANGE)
                .deadLetterRoutingKey(ROUTING_KEY)
                .build();
        Queue deadQueue = QueueBuilder.durable(DEAD_QUEUE).build();
        return new Declarables(exchange, deadExchange, queue, deadQueue,
                BindingBuilder.bind(queue).to(exchange).with(ROUTING_KEY),
                BindingBuilder.bind(deadQueue).to(deadExchange).with(ROUTING_KEY));
    }
}
