package com.resumeai.config;

import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides the broker administration client used by the restricted DLQ operations.
 *
 * <p>Spring Boot normally contributes this bean through Rabbit auto-configuration.
 * Declaring it here keeps the DLQ module startable when that optional contribution is
 * not present, while still allowing a custom {@link RabbitAdmin} to replace it.</p>
 */
@Configuration(proxyBeanMethods = false)
public class RabbitAdminConfig {

    @Bean
    @ConditionalOnMissingBean(RabbitAdmin.class)
    public RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
        return new RabbitAdmin(connectionFactory);
    }
}
