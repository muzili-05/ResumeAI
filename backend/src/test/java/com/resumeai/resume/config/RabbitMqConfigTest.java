package com.resumeai.resume.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;

import static org.assertj.core.api.Assertions.assertThat;

class RabbitMqConfigTest {
    private final ResumeRabbitProperties properties = new ResumeRabbitProperties();
    private final RabbitMqConfig config = new RabbitMqConfig();

    @Test
    void shouldBuildDurableMainQueueWithDeadLetterRouting() {
        Queue queue = config.resumeParsingQueue(properties);

        assertThat(queue.isDurable()).isTrue();
        assertThat(queue.getName()).isEqualTo("resume.parsing.queue");
        assertThat(queue.getArguments())
                .containsEntry("x-dead-letter-exchange", "resume.parsing.dlx")
                .containsEntry("x-dead-letter-routing-key", "resume.parse.dead");
    }

    @Test
    void shouldBindMainQueueToDirectExchange() {
        Queue queue = config.resumeParsingQueue(properties);
        DirectExchange exchange = config.resumeParsingExchange(properties);

        Binding binding = config.resumeParsingBinding(queue, exchange, properties);

        assertThat(exchange.isDurable()).isTrue();
        assertThat(binding.getExchange()).isEqualTo("resume.parsing.exchange");
        assertThat(binding.getRoutingKey()).isEqualTo("resume.parse");
    }
}
