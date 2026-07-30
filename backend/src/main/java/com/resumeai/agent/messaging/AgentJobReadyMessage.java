package com.resumeai.agent.messaging;

import com.resumeai.outbox.model.OutboxEventType;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A5 Agent 调度消息的最小化契约。
 *
 * <p>消息只携带数据库定位和代次信息，不携带 JWT、简历、JD、Prompt 或模型报文。
 * Runtime 必须回到 MySQL 重新校验 Job/Run 状态。</p>
 */
public record AgentJobReadyMessage(
        String eventId,
        String eventType,
        Long jobId,
        Long runId,
        Integer runVersion,
        String schemaVersion
) {
    public static final String SCHEMA_VERSION = "1.0.0";

    public static AgentJobReadyMessage create(
            Long jobId,
            Long runId,
            Integer runVersion
    ) {
        requirePositive(jobId, "jobId");
        requirePositive(runId, "runId");
        if (runVersion == null || runVersion < 0) {
            throw new IllegalArgumentException("runVersion 不能小于 0");
        }
        String eventType = OutboxEventType.AGENT_JOB_READY.name();
        String identity = eventType + "|" + jobId + "|" + runId + "|" + runVersion;
        String eventId = UUID.nameUUIDFromBytes(
                identity.getBytes(StandardCharsets.UTF_8)
        ).toString();
        return new AgentJobReadyMessage(
                eventId,
                eventType,
                jobId,
                runId,
                runVersion,
                SCHEMA_VERSION
        );
    }

    public void validate() {
        requirePositive(jobId, "jobId");
        requirePositive(runId, "runId");
        if (runVersion == null || runVersion < 0) {
            throw new IllegalArgumentException("runVersion 不能小于 0");
        }
        if (!OutboxEventType.AGENT_JOB_READY.name().equals(eventType)) {
            throw new IllegalArgumentException("Agent 调度事件类型不受支持");
        }
        if (!SCHEMA_VERSION.equals(schemaVersion)) {
            throw new IllegalArgumentException("Agent 调度消息 Schema 版本不受支持");
        }
        AgentJobReadyMessage expected = create(jobId, runId, runVersion);
        if (!expected.eventId().equals(eventId)) {
            throw new IllegalArgumentException("Agent 调度事件 ID 与业务代次不一致");
        }
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " 必须是正整数");
        }
    }
}
