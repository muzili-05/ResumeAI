package com.resumeai.agent.model;

import com.resumeai.agent.mapper.AgentMessageConsumptionMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AgentA5RuntimePersistenceSchemaTest {

    @Test
    void shouldPersistDispatchGenerationAndDurableConsumerAudit()
            throws IOException {
        assertThat(schema()).contains(
                "dispatch_version INT NOT NULL DEFAULT 0",
                "CREATE TABLE IF NOT EXISTS agent_message_consumptions",
                "event_id CHAR(36) NOT NULL",
                "consumer_name VARCHAR(64) NOT NULL",
                "delivery_count INT NOT NULL DEFAULT 1",
                "UNIQUE KEY uk_agent_message_consumer"
        );
    }

    @Test
    void duplicateDeliveryMustOnlyIncrementAuditCounter() throws Exception {
        assertThat(sql(
                AgentMessageConsumptionMapper.class,
                "recordDelivery",
                Insert.class,
                String.class,
                String.class,
                Long.class,
                Long.class,
                Integer.class,
                LocalDateTime.class
        )).contains(
                "ON DUPLICATE KEY UPDATE",
                "delivery_count = delivery_count + 1"
        );
    }

    @Test
    void idleClaimRecoveryMustExcludeActiveAndFutureRetrySteps()
            throws Exception {
        assertThat(sql(
                AgentRunMapper.class,
                "findStaleIdleControlledIds",
                Select.class,
                LocalDateTime.class,
                int.class
        )).contains(
                "job.status = 'RUNNING'",
                "running_step.status = 'RUNNING'",
                "pending_policy.next_retry_time",
                "> CURRENT_TIMESTAMP(6)"
        );
        assertThat(sql(
                AiJobMapper.class,
                "recoverStaleIdleControlledAgentJob",
                Update.class,
                Long.class,
                Long.class,
                LocalDateTime.class,
                LocalDateTime.class
        )).contains(
                "AGENT_IDLE_CLAIM_RECOVERED",
                "job.update_time < #{cutoff}",
                "NOT EXISTS"
        );
    }

    private String schema() throws IOException {
        try (var stream = getClass().getClassLoader().getResourceAsStream(
                "db/monolith-schema.sql"
        )) {
            if (stream == null) {
                throw new IllegalStateException("找不到 monolith-schema.sql");
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private <T extends java.lang.annotation.Annotation> String sql(
            Class<?> mapper,
            String method,
            Class<T> annotationType,
            Class<?>... parameterTypes
    ) throws Exception {
        T annotation = mapper.getMethod(method, parameterTypes)
                .getAnnotation(annotationType);
        String[] value;
        if (annotation instanceof Insert insert) {
            value = insert.value();
        } else if (annotation instanceof Select select) {
            value = select.value();
        } else if (annotation instanceof Update update) {
            value = update.value();
        } else {
            throw new IllegalArgumentException("不支持的 SQL 注解");
        }
        return String.join("\n", value);
    }
}
