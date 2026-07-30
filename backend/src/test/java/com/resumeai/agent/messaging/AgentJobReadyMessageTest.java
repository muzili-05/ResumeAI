package com.resumeai.agent.messaging;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentJobReadyMessageTest {

    @Test
    void shouldCreateDeterministicIdentityForOneRunGeneration() {
        AgentJobReadyMessage first =
                AgentJobReadyMessage.create(88L, 301L, 4);
        AgentJobReadyMessage retry =
                AgentJobReadyMessage.create(88L, 301L, 4);
        AgentJobReadyMessage nextGeneration =
                AgentJobReadyMessage.create(88L, 301L, 5);

        assertThat(retry).isEqualTo(first);
        assertThat(nextGeneration.eventId()).isNotEqualTo(first.eventId());
        assertThat(first.schemaVersion())
                .isEqualTo(AgentJobReadyMessage.SCHEMA_VERSION);
        first.validate();
    }

    @Test
    void shouldRejectTamperedIdentityAndInvalidCoordinates() {
        AgentJobReadyMessage valid =
                AgentJobReadyMessage.create(88L, 301L, 4);
        AgentJobReadyMessage tampered = new AgentJobReadyMessage(
                "f5e7c985-e32d-45a2-ae92-6f50af57fbc3",
                valid.eventType(),
                valid.jobId(),
                valid.runId(),
                valid.runVersion(),
                valid.schemaVersion()
        );

        assertThatThrownBy(tampered::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("事件 ID");
        assertThatThrownBy(() ->
                AgentJobReadyMessage.create(0L, 301L, 4)
        ).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
                AgentJobReadyMessage.create(88L, 301L, -1)
        ).isInstanceOf(IllegalArgumentException.class);
    }
}
