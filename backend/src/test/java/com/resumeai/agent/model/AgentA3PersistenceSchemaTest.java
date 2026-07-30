package com.resumeai.agent.model;

import com.resumeai.agent.mapper.AgentRunPolicyMapper;
import com.resumeai.agent.mapper.AgentRunMapper;
import com.resumeai.agent.mapper.AgentStepMapper;
import com.resumeai.agent.mapper.ToolCallMapper;
import com.resumeai.aijob.mapper.AiJobMapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** A3 companion 表、预算栅栏和安全调用日志的 DDL 协议测试。 */
class AgentA3PersistenceSchemaTest {

    @Test
    void shouldCreateOnlyAdditiveCompanionTablesForAnExistingA2Database()
            throws IOException {
        String schema = schema();

        assertThat(schema)
                .contains("CREATE TABLE IF NOT EXISTS agent_run_policies")
                .contains("CREATE TABLE IF NOT EXISTS agent_step_policies")
                .contains("CREATE TABLE IF NOT EXISTS agent_step_dependencies")
                .contains("CREATE TABLE IF NOT EXISTS tool_calls")
                .contains("execution_token CHAR(36)")
                .contains("tool_registry_hash CHAR(64) NOT NULL")
                .contains("run_timeout_ms BIGINT NOT NULL")
                .contains("step_timeout_ms BIGINT NOT NULL")
                .contains("step_max_attempts INT NOT NULL")
                .contains("deadline_at DATETIME(6) NOT NULL")
                .contains("trace_revision BIGINT NOT NULL DEFAULT 0")
                .contains("chk_agent_run_policy_state")
                .contains("chk_agent_step_policy_execution")
                .contains("failure_policy = 'RETRY_THEN_FAIL'")
                .contains("chk_tool_call_state")
                .contains("UNIQUE KEY uk_tool_call_attempt "
                        + "(step_id, attempt_no, call_no)")
                .contains("INDEX idx_tool_call_fence")
                .contains("request_summary_json JSON NOT NULL");
        String agentSteps = schema.substring(
                schema.indexOf("CREATE TABLE IF NOT EXISTS agent_steps"),
                schema.indexOf("CREATE TABLE IF NOT EXISTS agent_artifacts")
        );
        assertThat(agentSteps)
                .contains(
                        "started_time DATETIME(6)",
                        "update_time DATETIME(6)",
                        "migrate_agent_step_time_precision",
                        "MODIFY COLUMN started_time DATETIME(6)"
                );
    }

    @Test
    void shouldKeepRawPayloadsTokensAndUpstreamMessagesOutOfTheTraceContract()
            throws IOException {
        String toolCalls = schema().substring(
                schema().indexOf("CREATE TABLE IF NOT EXISTS tool_calls"),
                schema().indexOf("CREATE TABLE IF NOT EXISTS outbox_events")
        );

        assertThat(toolCalls)
                .contains("execution_token CHAR(36) NOT NULL")
                .doesNotContain(
                        "request_json",
                        "response_json",
                        "error_message",
                        "resume_text",
                        "job_description",
                        "api_key",
                        "jwt"
                );
    }

    @Test
    void shouldFreezeEveryAllowedPlanAndToolCallStatus() throws IOException {
        String schema = schema();

        assertThat(schema)
                .contains("plan_status IN ('PENDING', 'ACCEPTED', 'REJECTED')")
                .contains(
                        "'RUNNING'",
                        "'SUCCEEDED'",
                        "'FAILED'",
                        "'TIMED_OUT'",
                        "'SUPERSEDED'",
                        "'CANCELLED'",
                        "'REJECTED'"
                );
        assertThat(AgentPlanStatus.values()).containsExactly(
                AgentPlanStatus.PENDING,
                AgentPlanStatus.ACCEPTED,
                AgentPlanStatus.REJECTED
        );
        assertThat(ToolCallStatus.values()).containsExactly(
                ToolCallStatus.RUNNING,
                ToolCallStatus.SUCCEEDED,
                ToolCallStatus.FAILED,
                ToolCallStatus.TIMED_OUT,
                ToolCallStatus.SUPERSEDED,
                ToolCallStatus.CANCELLED,
                ToolCallStatus.REJECTED
        );
    }

    @Test
    void shouldFencePlanAndToolArtifactsInTheConditionalUpdates()
            throws NoSuchMethodException {
        String acceptPlan = updateSql(
                AgentRunPolicyMapper.class,
                "markPlanAccepted",
                Long.class,
                Long.class,
                String.class,
                LocalDateTime.class
        );
        String succeedCall = updateSql(
                ToolCallMapper.class,
                "markSucceededInCheckpoint",
                Long.class,
                Long.class,
                Long.class,
                String.class,
                String.class,
                Long.class,
                String.class,
                long.class,
                LocalDateTime.class
        );
        String failCheckpointCall = updateSql(
                ToolCallMapper.class,
                "failRunningAtCheckpoint",
                Long.class,
                Long.class,
                String.class,
                long.class,
                LocalDateTime.class
        );

        assertThat(acceptPlan)
                .contains(
                        "artifact.run_id = policy.run_id",
                        "artifact.artifact_type = 'EXECUTION_PLAN'",
                        "JSON_EXTRACT(artifact.content_json, '$.planHash')",
                        "producer.step_type = 'PLAN'"
                );
        assertThat(succeedCall)
                .contains(
                        "artifact.artifact_type = policy.artifact_type",
                        "artifact.content_hash = #{outputHash}",
                        "policy.lease_expires_time > CURRENT_TIMESTAMP(6)",
                        "call_record.deadline_at > CURRENT_TIMESTAMP(6)",
                        "run_policy.deadline_at > CURRENT_TIMESTAMP(6)",
                        "run_policy.plan_status = 'ACCEPTED'"
                );
        assertThat(failCheckpointCall)
                .contains(
                        "call_record.status = 'FAILED'",
                        "call_record.error_code = 'CHECKPOINT_COMMIT_FAILED'",
                        "call_record.retryable = FALSE",
                        "call_record.execution_token = #{executionToken}",
                        "step.execution_token = #{executionToken}"
                );
    }

    @Test
    void shouldReadOnlySafeTraceColumnsAndValidateAllowedInputLineage()
            throws NoSuchMethodException {
        String traceSelect = selectSql(
                ToolCallMapper.class,
                "findByRunId",
                Long.class
        );
        String inputLineage = selectSql(
                ToolCallMapper.class,
                "countAllowedInputArtifacts",
                Long.class,
                Long.class,
                List.class
        );
        String activeLease = selectSql(
                ToolCallMapper.class,
                "lockActiveStepLease",
                Long.class,
                Long.class,
                int.class,
                String.class
        );

        assertThat(traceSelect)
                .contains("call_record.request_summary_json")
                .doesNotContain("execution_token");
        assertThat(inputLineage)
                .contains(
                        "WITH RECURSIVE allowed_steps",
                        "artifact.run_id = #{runId}",
                        "artifact.producer_step_id IN",
                        "agent_step_dependencies"
                );
        assertThat(activeLease)
                .contains("step.attempt_count = #{attemptNo}");
    }

    @Test
    void shouldUseMicrosecondDatabaseClockForPendingRetryEligibility()
            throws NoSuchMethodException {
        String nextExecutable = selectSql(
                AgentStepMapper.class,
                "findNextExecutable",
                Long.class
        );
        String retryDelay = selectSql(
                AgentStepMapper.class,
                "findPendingRetryDelayMs",
                Long.class
        );
        String runningLeaseDelay = selectSql(
                AgentStepMapper.class,
                "findRunningLeaseDelayMs",
                Long.class
        );

        assertThat(nextExecutable)
                .contains("<= CURRENT_TIMESTAMP(6)");
        assertThat(retryDelay)
                .contains(
                        "CURRENT_TIMESTAMP(6)",
                        "MIN(policy.next_retry_time)",
                        "TIMESTAMPDIFF",
                        "MICROSECOND"
                );
        assertThat(runningLeaseDelay)
                .contains(
                        "CURRENT_TIMESTAMP(6)",
                        "policy.lease_expires_time",
                        "ELSE LEAST(",
                        "run_policy.step_timeout_ms * 1000",
                        "step.update_time",
                        "run_policy.deadline_at",
                        "step.status = 'RUNNING'"
                );
    }

    @Test
    void shouldRequeueInterruptedA3JobsFromFrozenLeasesBeforeRunDeadline()
            throws NoSuchMethodException {
        String leaseCandidates = selectSql(
                AiJobMapper.class,
                "findReadyControlledRunIds",
                int.class
        );
        String leaseRecovery = updateSql(
                AiJobMapper.class,
                "recoverReadyControlledAgentJob",
                Long.class,
                Long.class,
                LocalDateTime.class
        );

        assertThat(leaseCandidates)
                .contains(
                        "run.workflow_version IN (",
                        "'career-controlled-v3'",
                        "'career-fact-human-v4'",
                        "run_policy.deadline_at > CURRENT_TIMESTAMP(6)",
                        "step_policy.lease_expires_time",
                        "run_policy.step_timeout_ms * 1000",
                        "step_policy.next_retry_time"
                );
        assertThat(leaseRecovery)
                .contains(
                        "run.id = #{runId}",
                        "job.id = #{jobId}",
                        "job.status = 'PENDING'",
                        "AGENT_LEASE_RECOVERY_READY"
                )
                .doesNotContain(
                        "run_policy.deadline_at <= CURRENT_TIMESTAMP(6)"
                );
    }

    @Test
    void shouldKeepGenericStaleRecoveryAwayFromControlledRuns()
            throws NoSuchMethodException {
        String genericRecovery = updateSql(
                AiJobMapper.class,
                "recoverStaleRunning",
                LocalDateTime.class,
                LocalDateTime.class
        );

        assertThat(genericRecovery)
                .contains(
                        "NOT EXISTS",
                        "run.ai_job_id = job.id",
                        "run.workflow_version IN (",
                        "'career-controlled-v3'",
                        "'career-fact-human-v4'"
                );
    }

    @Test
    void shouldFenceEveryWorkerJobMutationByExecutionGeneration()
            throws NoSuchMethodException {
        String claim = updateSql(
                AiJobMapper.class,
                "claim",
                Long.class,
                String.class,
                LocalDateTime.class
        );
        String heartbeat = updateSql(
                AiJobMapper.class,
                "touchRunning",
                Long.class,
                String.class,
                LocalDateTime.class
        );
        String defer = updateSql(
                AiJobMapper.class,
                "deferAfterTransientFailure",
                Long.class,
                String.class,
                LocalDateTime.class
        );
        String succeed = updateSql(
                AiJobMapper.class,
                "markSucceeded",
                Long.class,
                String.class,
                String.class,
                String.class,
                long.class,
                LocalDateTime.class
        );
        String fail = updateSql(
                AiJobMapper.class,
                "markFailed",
                Long.class,
                String.class,
                String.class,
                String.class,
                long.class,
                LocalDateTime.class
        );

        assertThat(claim).contains("execution_token = #{executionToken}");
        assertThat(List.of(heartbeat, defer, succeed, fail))
                .allSatisfy(sql -> assertThat(sql).contains(
                        "status = 'RUNNING'",
                        "execution_token = #{executionToken}"
                ));
    }

    @Test
    void shouldScanExpiredControlledRunsWithTheDatabaseClock()
            throws NoSuchMethodException {
        String expiredRuns = selectSql(
                AgentRunMapper.class,
                "findExpiredControlledIds",
                int.class
        );
        String deadlineFailure = updateSql(
                AiJobMapper.class,
                "markDeadlineFailed",
                Long.class,
                String.class,
                String.class,
                LocalDateTime.class
        );

        assertThat(expiredRuns).contains(
                "run.workflow_version IN (",
                "'career-controlled-v3'",
                "'career-fact-human-v4'",
                "policy.deadline_at <= CURRENT_TIMESTAMP(6)",
                "run.status = 'RUNNING'"
        );
        assertThat(deadlineFailure).contains(
                "status IN ('PENDING', 'RUNNING')",
                "execution_token = NULL"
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

    private String updateSql(
            Class<?> mapper,
            String method,
            Class<?>... parameterTypes
    ) throws NoSuchMethodException {
        Update annotation = mapper.getMethod(method, parameterTypes)
                .getAnnotation(Update.class);
        return String.join("\n", annotation.value());
    }

    private String selectSql(
            Class<?> mapper,
            String method,
            Class<?>... parameterTypes
    ) throws NoSuchMethodException {
        Select annotation = mapper.getMethod(method, parameterTypes)
                .getAnnotation(Select.class);
        return String.join("\n", annotation.value());
    }
}
