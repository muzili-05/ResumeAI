package com.resumeai.agent.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A5 Agent 调度使用的独立持久化 RabbitMQ 拓扑。
 *
 * <p>它不复用 PDF 解析 Queue，避免两个项目能力在同一个消息契约中耦合。</p>
 */
@Configuration
public class AgentRabbitMqConfig {

    @Bean
    public DirectExchange agentDispatchExchange(
            AgentDispatchProperties properties
    ) {
        return new DirectExchange(properties.getExchange(), true, false);
    }

    @Bean
    public Queue agentDispatchQueue(AgentDispatchProperties properties) {
        return QueueBuilder.durable(properties.getQueue())
                .deadLetterExchange(properties.getDeadLetterExchange())
                .deadLetterRoutingKey(properties.getDeadLetterRoutingKey())
                .build();
    }

    @Bean
    public Binding agentDispatchBinding(
            Queue agentDispatchQueue,
            DirectExchange agentDispatchExchange,
            AgentDispatchProperties properties
    ) {
        return BindingBuilder.bind(agentDispatchQueue)
                .to(agentDispatchExchange)
                .with(properties.getRoutingKey());
    }

    @Bean
    public DirectExchange agentDeadLetterExchange(
            AgentDispatchProperties properties
    ) {
        return new DirectExchange(
                properties.getDeadLetterExchange(),
                true,
                false
        );
    }

    @Bean
    public Queue agentDeadLetterQueue(AgentDispatchProperties properties) {
        return QueueBuilder.durable(properties.getDeadLetterQueue()).build();
    }

    @Bean
    public Binding agentDeadLetterBinding(
            Queue agentDeadLetterQueue,
            DirectExchange agentDeadLetterExchange,
            AgentDispatchProperties properties
    ) {
        return BindingBuilder.bind(agentDeadLetterQueue)
                .to(agentDeadLetterExchange)
                .with(properties.getDeadLetterRoutingKey());
    }

    @Bean
    public DirectExchange agentRetryExchange(
            AgentDispatchProperties properties
    ) {
        return new DirectExchange(
                properties.getRetryExchange(),
                true,
                false
        );
    }

    @Bean
    public Queue agentRetryQueue(AgentDispatchProperties properties) {
        return QueueBuilder.durable(properties.getRetryQueue())
                .ttl(properties.getConsumerRetryDelayMs())
                .deadLetterExchange(properties.getExchange())
                .deadLetterRoutingKey(properties.getRoutingKey())
                .build();
    }

    @Bean
    public Binding agentRetryBinding(
            Queue agentRetryQueue,
            DirectExchange agentRetryExchange,
            AgentDispatchProperties properties
    ) {
        return BindingBuilder.bind(agentRetryQueue)
                .to(agentRetryExchange)
                .with(properties.getRetryRoutingKey());
    }
}
