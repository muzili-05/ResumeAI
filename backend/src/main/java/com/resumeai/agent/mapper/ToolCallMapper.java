package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.ToolCallEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** 工具调用的执行栅栏、终态条件更新和安全轨迹查询。 */
public interface ToolCallMapper extends BaseMapper<ToolCallEntity> {

    @Select("SELECT CURRENT_TIMESTAMP(6)")
    LocalDateTime currentDatabaseTime();

    @Select("""
            SELECT step.id
            FROM agent_steps step
            WHERE step.id = #{stepId}
              AND step.run_id = #{runId}
              AND step.status = 'RUNNING'
              AND step.attempt_count = #{attemptNo}
              AND step.execution_token = #{executionToken}
            LIMIT 1
            FOR UPDATE
            """)
    Long lockActiveStepLease(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId,
            @Param("attemptNo") int attemptNo,
            @Param("executionToken") String executionToken
    );

    @Select("""
            SELECT *
            FROM tool_calls
            WHERE step_id = #{stepId}
              AND attempt_no = #{attemptNo}
              AND call_no = #{callNo}
            LIMIT 1
            FOR UPDATE
            """)
    ToolCallEntity findAttemptForUpdate(
            @Param("stepId") Long stepId,
            @Param("attemptNo") int attemptNo,
            @Param("callNo") int callNo
    );

    @Select("""
            SELECT
              call_record.id,
              call_record.run_id,
              call_record.step_id,
              call_record.attempt_no,
              call_record.call_no,
              call_record.tool_name,
              call_record.tool_version,
              call_record.input_schema,
              call_record.output_schema,
              call_record.schema_version,
              call_record.status,
              call_record.input_hash,
              call_record.output_hash,
              call_record.request_summary_json,
              call_record.result_artifact_id,
              call_record.model_call_cost,
              call_record.result_source,
              call_record.latency_ms,
              call_record.error_code,
              call_record.retryable,
              call_record.started_at,
              call_record.deadline_at,
              call_record.finished_at,
              call_record.create_time,
              call_record.update_time
            FROM tool_calls call_record
            JOIN agent_steps step ON step.id = call_record.step_id
            WHERE call_record.run_id = #{runId}
            ORDER BY step.step_no, call_record.attempt_no, call_record.call_no
            """)
    List<ToolCallEntity> findByRunId(@Param("runId") Long runId);

    @Select("""
            <script>
            WITH RECURSIVE allowed_steps (step_id) AS (
              SELECT control_step.id
              FROM agent_steps control_step
              WHERE control_step.run_id = #{runId}
                AND control_step.step_no &lt;= 2
              UNION DISTINCT
              SELECT direct_dependency.depends_on_step_id
              FROM agent_step_dependencies direct_dependency
              WHERE direct_dependency.run_id = #{runId}
                AND direct_dependency.step_id = #{stepId}
              UNION DISTINCT
              SELECT ancestor.depends_on_step_id
              FROM agent_step_dependencies ancestor
              JOIN allowed_steps allowed
                ON allowed.step_id = ancestor.step_id
              WHERE ancestor.run_id = #{runId}
            )
            SELECT COUNT(DISTINCT artifact.id)
            FROM agent_artifacts artifact
            JOIN agent_steps producer
              ON producer.id = artifact.producer_step_id
             AND producer.run_id = artifact.run_id
            WHERE artifact.run_id = #{runId}
              AND artifact.producer_step_id IN (
                SELECT step_id FROM allowed_steps
              )
              AND artifact.id IN
              <foreach collection="artifactIds"
                       item="artifactId"
                       open="("
                       separator=","
                       close=")">
                #{artifactId}
              </foreach>
            </script>
            """)
    int countAllowedInputArtifacts(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId,
            @Param("artifactIds") List<Long> artifactIds
    );

    @Update("""
            UPDATE tool_calls call_record
            JOIN agent_steps step
              ON step.id = call_record.step_id
             AND step.run_id = call_record.run_id
            JOIN agent_step_policies policy
              ON policy.step_id = call_record.step_id
             AND policy.run_id = call_record.run_id
            JOIN agent_run_policies run_policy
              ON run_policy.run_id = call_record.run_id
            JOIN agent_artifacts artifact
              ON artifact.id = #{artifactId}
             AND artifact.run_id = call_record.run_id
             AND artifact.producer_step_id = call_record.step_id
             AND artifact.artifact_type = policy.artifact_type
             AND artifact.content_hash = #{outputHash}
            SET call_record.status = 'SUCCEEDED',
                call_record.output_hash = #{outputHash},
                call_record.result_artifact_id = #{artifactId},
                call_record.result_source = #{resultSource},
                call_record.latency_ms = #{latencyMs},
                call_record.error_code = NULL,
                call_record.retryable = FALSE,
                call_record.finished_at = #{now},
                call_record.update_time = #{now}
            WHERE call_record.id = #{callId}
              AND call_record.run_id = #{runId}
              AND call_record.step_id = #{stepId}
              AND call_record.status = 'RUNNING'
              AND call_record.execution_token = #{executionToken}
              AND step.status = 'RUNNING'
              AND step.execution_token = #{executionToken}
              AND policy.lease_expires_time > CURRENT_TIMESTAMP(6)
              AND call_record.deadline_at > CURRENT_TIMESTAMP(6)
              AND run_policy.deadline_at > CURRENT_TIMESTAMP(6)
              AND run_policy.plan_status = 'ACCEPTED'
            """)
    int markSucceededInCheckpoint(
            @Param("callId") Long callId,
            @Param("runId") Long runId,
            @Param("stepId") Long stepId,
            @Param("executionToken") String executionToken,
            @Param("outputHash") String outputHash,
            @Param("artifactId") Long artifactId,
            @Param("resultSource") String resultSource,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE tool_calls call_record
            JOIN agent_steps step
              ON step.id = call_record.step_id
             AND step.run_id = call_record.run_id
            SET call_record.status = #{status},
                call_record.output_hash = NULL,
                call_record.result_artifact_id = NULL,
                call_record.result_source = NULL,
                call_record.latency_ms = #{latencyMs},
                call_record.error_code = #{errorCode},
                call_record.retryable = #{retryable},
                call_record.finished_at = #{now},
                call_record.update_time = #{now}
            WHERE call_record.id = #{callId}
              AND call_record.run_id = #{runId}
              AND call_record.step_id = #{stepId}
              AND call_record.status = 'RUNNING'
              AND call_record.execution_token = #{executionToken}
              AND step.status = 'RUNNING'
              AND step.execution_token = #{executionToken}
            """)
    int markFailedInExecution(
            @Param("callId") Long callId,
            @Param("runId") Long runId,
            @Param("stepId") Long stepId,
            @Param("executionToken") String executionToken,
            @Param("status") String status,
            @Param("errorCode") String errorCode,
            @Param("retryable") boolean retryable,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE tool_calls call_record
            JOIN agent_steps step
              ON step.id = call_record.step_id
             AND step.run_id = call_record.run_id
            SET call_record.status = 'FAILED',
                call_record.output_hash = NULL,
                call_record.result_artifact_id = NULL,
                call_record.result_source = NULL,
                call_record.latency_ms = #{latencyMs},
                call_record.error_code = 'CHECKPOINT_COMMIT_FAILED',
                call_record.retryable = FALSE,
                call_record.finished_at = #{now},
                call_record.update_time = #{now}
            WHERE call_record.run_id = #{runId}
              AND call_record.step_id = #{stepId}
              AND call_record.status = 'RUNNING'
              AND call_record.execution_token = #{executionToken}
              AND step.status = 'RUNNING'
              AND step.execution_token = #{executionToken}
            """)
    int failRunningAtCheckpoint(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId,
            @Param("executionToken") String executionToken,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE tool_calls
            SET status = 'SUPERSEDED',
                output_hash = NULL,
                result_artifact_id = NULL,
                result_source = NULL,
                error_code = 'STALE_RECOVERED',
                retryable = TRUE,
                finished_at = #{now},
                update_time = #{now}
            WHERE run_id = #{runId}
              AND step_id = #{stepId}
              AND execution_token = #{executionToken}
              AND status = 'RUNNING'
            """)
    int supersedeRunning(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId,
            @Param("executionToken") String executionToken,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE tool_calls
            SET status = 'CANCELLED',
                output_hash = NULL,
                result_artifact_id = NULL,
                result_source = NULL,
                error_code = NULL,
                retryable = FALSE,
                finished_at = #{now},
                update_time = #{now}
            WHERE run_id = #{runId}
              AND status = 'RUNNING'
            """)
    int cancelRunningByRun(
            @Param("runId") Long runId,
            @Param("now") LocalDateTime now
    );
}
