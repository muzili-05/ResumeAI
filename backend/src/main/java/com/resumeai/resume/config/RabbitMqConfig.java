package com.resumeai.resume.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 声明简历解析使用的持久化交换机、队列、绑定关系和死信队列。
 */
@Configuration
public class RabbitMqConfig {
    @Bean
    public DirectExchange resumeParsingExchange(ResumeRabbitProperties properties) {
        return new DirectExchange(properties.getExchange(), true, false);
    }

    @Bean
    public Queue resumeParsingQueue(ResumeRabbitProperties properties) {
        return QueueBuilder.durable(properties.getQueue())
                .deadLetterExchange(properties.getDeadLetterExchange())
                .deadLetterRoutingKey(properties.getDeadLetterRoutingKey())
                .build();
    }

    @Bean
    public Binding resumeParsingBinding(
            Queue resumeParsingQueue,
            DirectExchange resumeParsingExchange,
            ResumeRabbitProperties properties
    ) {
        return BindingBuilder.bind(resumeParsingQueue)
                .to(resumeParsingExchange)
                .with(properties.getRoutingKey());
    }

    @Bean
    public DirectExchange resumeParsingDeadLetterExchange(ResumeRabbitProperties properties) {
        return new DirectExchange(properties.getDeadLetterExchange(), true, false);
    }

    @Bean
    public Queue resumeParsingDeadLetterQueue(ResumeRabbitProperties properties) {
        return QueueBuilder.durable(properties.getDeadLetterQueue()).build();
    }

    @Bean
    public Binding resumeParsingDeadLetterBinding(
            Queue resumeParsingDeadLetterQueue,
            DirectExchange resumeParsingDeadLetterExchange,
            ResumeRabbitProperties properties
    ) {
        return BindingBuilder.bind(resumeParsingDeadLetterQueue)
                .to(resumeParsingDeadLetterExchange)
                .with(properties.getDeadLetterRoutingKey());
    }

    @Bean
    public MessageConverter rabbitMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
