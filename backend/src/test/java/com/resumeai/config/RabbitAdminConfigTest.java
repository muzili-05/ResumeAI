package com.resumeai.config;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class RabbitAdminConfigTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(RabbitAdminConfig.class)
            .withBean(ConnectionFactory.class, () -> mock(ConnectionFactory.class));

    @Test
    void providesRabbitAdminWhenAutoConfigurationDoesNot() {
        contextRunner.run(context -> assertThat(context).hasSingleBean(RabbitAdmin.class));
    }

    @Test
    void preservesCustomRabbitAdmin() {
        RabbitAdmin customAdmin = mock(RabbitAdmin.class);

        contextRunner.withBean(RabbitAdmin.class, () -> customAdmin)
                .run(context -> assertThat(context.getBean(RabbitAdmin.class)).isSameAs(customAdmin));
    }
}
