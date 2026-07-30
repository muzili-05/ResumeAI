package com.resumeai.agent.config;

import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Agent Runtime 专用的手动 ACK、单消息预取容器。 */
@Configuration
public class AgentConsumerRabbitConfig {

    @Bean
    public SimpleRabbitListenerContainerFactory agentManualAckContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer,
            ConnectionFactory connectionFactory,
            AgentDispatchProperties properties
    ) {
        SimpleRabbitListenerContainerFactory factory =
                new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setPrefetchCount(1);
        factory.setDefaultRequeueRejected(false);
        factory.setContainerCustomizer(container ->
                container.setShutdownTimeout(
                        properties.getConsumerShutdownTimeoutMs()
                )
        );
        return factory;
    }
}
