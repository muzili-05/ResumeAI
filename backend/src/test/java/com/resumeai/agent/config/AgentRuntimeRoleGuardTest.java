package com.resumeai.agent.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentRuntimeRoleGuardTest {

    @Test
    void shouldAcceptEnabledOutboxRuntime() {
        AgentDispatchProperties dispatch = new AgentDispatchProperties();
        dispatch.setMode(AgentDispatchProperties.Mode.OUTBOX);
        AgentRuntimeProperties runtime = new AgentRuntimeProperties();

        assertThatCode(() ->
                new AgentRuntimeRoleGuard(dispatch, runtime).validate()
        ).doesNotThrowAnyException();
    }

    @Test
    void shouldRejectLocalDispatchBecauseItCanExecuteTwice() {
        AgentDispatchProperties dispatch = new AgentDispatchProperties();
        AgentRuntimeProperties runtime = new AgentRuntimeProperties();

        assertThatThrownBy(() ->
                new AgentRuntimeRoleGuard(dispatch, runtime).validate()
        ).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OUTBOX");
    }

    @Test
    void shouldRejectConsumerWhoseRuntimeExecutionIsDisabled() {
        AgentDispatchProperties dispatch = new AgentDispatchProperties();
        dispatch.setMode(AgentDispatchProperties.Mode.OUTBOX);
        AgentRuntimeProperties runtime = new AgentRuntimeProperties();
        runtime.setEnabled(false);

        assertThatThrownBy(() ->
                new AgentRuntimeRoleGuard(dispatch, runtime).validate()
        ).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AGENT_RUNTIME_ENABLED");
    }
}
