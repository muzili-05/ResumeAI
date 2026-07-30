package com.resumeai.agent.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;

import static org.assertj.core.api.Assertions.assertThat;

class AgentRabbitMqConfigTest {

    @Test
    void shouldBuildDurableMainAndDeadLetterTopology() {
        AgentDispatchProperties properties = new AgentDispatchProperties();
        AgentRabbitMqConfig config = new AgentRabbitMqConfig();

        DirectExchange exchange = config.agentDispatchExchange(properties);
        Queue queue = config.agentDispatchQueue(properties);
        Binding binding = config.agentDispatchBinding(
                queue,
                exchange,
                properties
        );
        DirectExchange deadExchange =
                config.agentDeadLetterExchange(properties);
        Queue deadQueue = config.agentDeadLetterQueue(properties);
        Binding deadBinding = config.agentDeadLetterBinding(
                deadQueue,
                deadExchange,
                properties
        );
        DirectExchange retryExchange = config.agentRetryExchange(properties);
        Queue retryQueue = config.agentRetryQueue(properties);
        Binding retryBinding = config.agentRetryBinding(
                retryQueue,
                retryExchange,
                properties
        );

        assertThat(exchange.isDurable()).isTrue();
        assertThat(queue.isDurable()).isTrue();
        assertThat(queue.getArguments())
                .containsEntry(
                        "x-dead-letter-exchange",
                        properties.getDeadLetterExchange()
                )
                .containsEntry(
                        "x-dead-letter-routing-key",
                        properties.getDeadLetterRoutingKey()
                );
        assertThat(binding.getRoutingKey())
                .isEqualTo(properties.getRoutingKey());
        assertThat(deadExchange.isDurable()).isTrue();
        assertThat(deadQueue.isDurable()).isTrue();
        assertThat(deadBinding.getRoutingKey())
                .isEqualTo(properties.getDeadLetterRoutingKey());
        assertThat(retryExchange.isDurable()).isTrue();
        assertThat(retryQueue.isDurable()).isTrue();
        assertThat(retryQueue.getArguments())
                .containsEntry(
                        "x-message-ttl",
                        properties.getConsumerRetryDelayMs()
                )
                .containsEntry(
                        "x-dead-letter-exchange",
                        properties.getExchange()
                )
                .containsEntry(
                        "x-dead-letter-routing-key",
                        properties.getRoutingKey()
                );
        assertThat(retryBinding.getRoutingKey())
                .isEqualTo(properties.getRetryRoutingKey());
    }
}
