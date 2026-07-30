package com.resumeai.agent.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 在监听器接收消息前拒绝会造成双执行或只重试不执行的 Runtime 配置。
 */
@Component
@ConditionalOnProperty(
        name = "career.agent.dispatch.consumer-enabled",
        havingValue = "true"
)
@RequiredArgsConstructor
public class AgentRuntimeRoleGuard {
    private final AgentDispatchProperties dispatchProperties;
    private final AgentRuntimeProperties runtimeProperties;

    @PostConstruct
    public void validate() {
        if (dispatchProperties.getMode() != AgentDispatchProperties.Mode.OUTBOX) {
            throw new IllegalStateException(
                    "Agent 消费者仅允许在 OUTBOX 调度模式下启动"
            );
        }
        if (!runtimeProperties.isEnabled()) {
            throw new IllegalStateException(
                    "Agent 消费者启动时 AGENT_RUNTIME_ENABLED 必须为 true"
            );
        }
    }
}
