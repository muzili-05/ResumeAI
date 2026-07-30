package com.resumeai.agent.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 面向当前 Run 所有者的安全执行轨迹。
 *
 * <p>该响应不包含执行令牌、原始请求/响应、简历正文、JD 或上游错误消息。</p>
 */
public record AgentExecutionTraceResponse(
        Long runId,
        String workflowVersion,
        Long traceRevision,
        PlanTrace plan,
        BudgetTrace budget,
        List<ToolCallTrace> calls
) {
    public AgentExecutionTraceResponse {
        calls = calls == null ? List.of() : List.copyOf(calls);
    }

    public record PlanTrace(
            Long artifactId,
            String planHash,
            String plannerVersion,
            String policyVersion,
            String status,
            String rejectionCode,
            List<PlanNodeTrace> nodes
    ) {
        public PlanTrace {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
        }
    }

    public record BudgetTrace(
            int maxSteps,
            int maxToolCalls,
            int usedToolCalls,
            int maxModelCalls,
            int usedModelCalls,
            long runTimeoutMs,
            long stepTimeoutMs,
            int stepMaxAttempts,
            LocalDateTime deadlineAt
    ) {
    }

    public record PlanNodeTrace(
            String nodeId,
            Long stepId,
            int stepNo,
            String stepType,
            String artifactType,
            String toolName,
            String toolVersion,
            String inputSchema,
            String outputSchema,
            String schemaVersion,
            List<String> dependsOn,
            long timeoutMs,
            int maxAttempts,
            int modelCallCost,
            String failurePolicy
    ) {
        public PlanNodeTrace {
            dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
        }
    }

    public record ToolCallTrace(
            Long id,
            Long stepId,
            int stepNo,
            String stepType,
            String planNodeId,
            int attemptNo,
            int callNo,
            String toolName,
            String toolVersion,
            String inputSchema,
            String outputSchema,
            String schemaVersion,
            String status,
            String inputHash,
            String outputHash,
            List<Long> inputArtifactIds,
            Long resultArtifactId,
            int modelCallCost,
            String resultSource,
            Long latencyMs,
            String errorCode,
            boolean retryable,
            LocalDateTime startedAt,
            LocalDateTime deadlineAt,
            LocalDateTime finishedAt
    ) {
        public ToolCallTrace {
            inputArtifactIds = inputArtifactIds == null
                    ? List.of()
                    : List.copyOf(inputArtifactIds);
        }
    }
}
