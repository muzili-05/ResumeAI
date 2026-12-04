package com.resumeai.config;

import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 为受限的死信队列运维操作提供 RabbitAdmin；自己声明是为了自动配置没提供时 DLQ 模块也能启动，同时仍允许自定义的 {@link RabbitAdmin} 覆盖它。
 */
@Configuration(proxyBeanMethods = false)
public class RabbitAdminConfig {

    @Bean
    @ConditionalOnMissingBean(RabbitAdmin.class)
    public RabbitAdmin rabbitAdmin(ConnectionFactory connectionFactory) {
        return new RabbitAdmin(connectionFactory);
    }
}
