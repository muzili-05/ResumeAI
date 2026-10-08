package com.resumeai.modelgateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 模型网关基础配置。
 */
@Configuration
public class ModelGatewayConfig {
    @Bean
    Clock modelGatewayClock() {
        return Clock.systemUTC();
    }
}
