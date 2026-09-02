package com.resumeai.agent.service.messaging;

import com.resumeai.agent.config.AgentDispatchProperties;
import com.resumeai.aijob.event.AiJobReadyEvent;
import com.resumeai.outbox.service.OutboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Agent Job 调度出口。
 *
 * <p>业务服务只声明“这个 Job/Run 代次可以执行”，不直接依赖 RabbitTemplate。
 * LOCAL 用于 A4 兼容，OUTBOX 用于 A5 可靠发布。</p>
 */
@Service
@RequiredArgsConstructor
public class AgentJobDispatchService {
    private final AgentDispatchProperties properties;
    private final OutboxService outboxService;
    private final ApplicationEventPublisher eventPublisher;

    public void request(
            Long jobId,
            Long runId,
            Integer runVersion
    ) {
        if (properties.getMode() == AgentDispatchProperties.Mode.OUTBOX) {
            outboxService.enqueueAgentJobReady(jobId, runId, runVersion);
            return;
        }
        eventPublisher.publishEvent(new AiJobReadyEvent(jobId));
    }
}
