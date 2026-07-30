package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.AgentStepEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** Agent Step 的顺序查询、执行租约和状态条件更新。 */
public interface AgentStepMapper extends BaseMapper<AgentStepEntity> {

    @Select("""
            SELECT *
            FROM agent_steps
            WHERE run_id = #{runId}
            ORDER BY step_no
            """)
    List<AgentStepEntity> findByRunId(@Param("runId") Long runId);

    @Select("""
            SELECT *
            FROM agent_steps
            WHERE run_id = #{runId}
              AND status = 'RUNNING'
            ORDER BY step_no
            """)
    List<AgentStepEntity> findRunningByRunId(@Param("runId") Long runId);

    @Select("""
            SELECT *
            FROM agent_steps
            WHERE run_id = #{runId}
              AND step_no = #{stepNo}
            LIMIT 1
            """)
    AgentStepEntity findByRunAndStepNo(
            @Param("runId") Long runId,
            @Param("stepNo") int stepNo
    );

    @Select("""
            SELECT *
            FROM agent_steps
            WHERE run_id = #{runId}
              AND step_type = #{stepType}
            LIMIT 1
            """)
    AgentStepEntity findByRunAndStepType(
            @Param("runId") Long runId,
            @Param("stepType") String stepType
    );

    @Select("""
            SELECT *
            FROM agent_steps
            WHERE run_id = #{runId}
              AND status = 'FAILED'
            ORDER BY step_no
            LIMIT 1
            """)
    AgentStepEntity findFailedByRunId(@Param("runId") Long runId);

    @Select("""
            SELECT *
            FROM agent_steps
            WHERE id = #{id}
            FOR UPDATE
            """)
    AgentStepEntity findByIdForUpdate(@Param("id") Long id);

    @Select("""
            SELECT *
            FROM agent_steps
            WHERE run_id = #{runId}
              AND status = 'WAITING_HUMAN'
            ORDER BY step_no
            LIMIT 1
            FOR UPDATE
            """)
    AgentStepEntity findWaitingHumanForUpdate(@Param("runId") Long runId);

    @Select("""
            SELECT *
            FROM agent_steps
            WHERE run_id = #{runId}
              AND status IN ('PENDING', 'RUNNING', 'WAITING_HUMAN')
            ORDER BY step_no
            LIMIT 1
            FOR UPDATE
            """)
    AgentStepEntity findFirstUnfinishedForUpdate(
            @Param("runId") Long runId
    );

    @Select("""
            SELECT current_step.*
            FROM agent_steps current_step
            WHERE current_step.run_id = #{runId}
              AND current_step.status = 'PENDING'
              AND (
                  (
                      EXISTS (
                          SELECT 1
                          FROM agent_step_policies current_policy
                          WHERE current_policy.step_id = current_step.id
                            AND (
                                current_policy.next_retry_time IS NULL
                                OR current_policy.next_retry_time
                                   <= CURRENT_TIMESTAMP(6)
                            )
                      )
                      AND NOT EXISTS (
                          SELECT 1
                          FROM agent_step_dependencies dependency
                          JOIN agent_steps required_step
                            ON required_step.id = dependency.depends_on_step_id
                          WHERE dependency.step_id = current_step.id
                            AND required_step.status <> 'SUCCEEDED'
                      )
                  )
                  OR (
                      NOT EXISTS (
                          SELECT 1
                          FROM agent_step_policies current_policy
                          WHERE current_policy.step_id = current_step.id
                      )
                      AND NOT EXISTS (
                          SELECT 1
                          FROM agent_steps previous_step
                          WHERE previous_step.run_id = current_step.run_id
                            AND previous_step.step_no < current_step.step_no
                            AND previous_step.status <> 'SUCCEEDED'
                      )
                  )
              )
            ORDER BY current_step.step_no
            LIMIT 1
            """)
    AgentStepEntity findNextExecutable(@Param("runId") Long runId);

    /**
     * 使用数据库时钟计算最近一次待重试还需等待的毫秒数，避免 JVM/DB 时钟和
     * DATETIME(6) 精度差异让 Processor 过早退出。
     */
    @Select("""
            SELECT CAST(
                CEIL(
                    GREATEST(
                        0,
                        TIMESTAMPDIFF(
                            MICROSECOND,
                            CURRENT_TIMESTAMP(6),
                            MIN(policy.next_retry_time)
                        )
                    ) / 1000
                ) AS SIGNED
            )
            FROM agent_step_policies policy
            JOIN agent_steps step
              ON step.id = policy.step_id
             AND step.run_id = policy.run_id
            WHERE policy.run_id = #{runId}
              AND step.status = 'PENDING'
              AND policy.next_retry_time IS NOT NULL
            """)
    Long findPendingRetryDelayMs(@Param("runId") Long runId);

    /**
     * 使用数据库时钟计算当前 RUNNING Step 的剩余租约。
     *
     * <p>工具步骤读取物化租约；VALIDATE_GOAL/PLAN 没有工具策略行，因此从
     * Step 心跳和 Run 冻结的 stepTimeout 派生控制步骤租约，并受 Run 总截止
     * 时间进一步收紧。</p>
     */
    @Select("""
            SELECT CAST(
                CEIL(
                    GREATEST(
                        0,
                        TIMESTAMPDIFF(
                            MICROSECOND,
                            CURRENT_TIMESTAMP(6),
                            MIN(
                                CASE
                                  WHEN policy.lease_expires_time IS NOT NULL
                                    THEN policy.lease_expires_time
                                  ELSE LEAST(
                                    TIMESTAMPADD(
                                      MICROSECOND,
                                      run_policy.step_timeout_ms * 1000,
                                      step.update_time
                                    ),
                                    run_policy.deadline_at
                                  )
                                END
                            )
                        )
                    ) / 1000
                ) AS SIGNED
            )
            FROM agent_steps step
            JOIN agent_run_policies run_policy
              ON run_policy.run_id = step.run_id
            LEFT JOIN agent_step_policies policy
              ON policy.step_id = step.id
             AND policy.run_id = step.run_id
            WHERE step.run_id = #{runId}
              AND step.status = 'RUNNING'
            """)
    Long findRunningLeaseDelayMs(@Param("runId") Long runId);

    @Select("SELECT CURRENT_TIMESTAMP(6)")
    LocalDateTime currentDatabaseTime();

    @Update("""
            UPDATE agent_steps
            SET status = 'RUNNING',
                execution_token = #{executionToken},
                attempt_count = attempt_count + 1,
                started_time = #{now},
                finished_time = NULL,
                latency_ms = NULL,
                error_code = NULL,
                error_message = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'PENDING'
            """)
    int claim(
            @Param("id") Long id,
            @Param("executionToken") String executionToken,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'SUCCEEDED',
                output_summary = #{outputSummary},
                output_artifact_id = #{artifactId},
                execution_token = NULL,
                latency_ms = #{latencyMs},
                finished_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            """)
    int markSucceeded(
            @Param("id") Long id,
            @Param("executionToken") String executionToken,
            @Param("outputSummary") String outputSummary,
            @Param("artifactId") Long artifactId,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'WAITING_HUMAN',
                output_summary = #{outputSummary},
                output_artifact_id = #{artifactId},
                execution_token = NULL,
                latency_ms = #{latencyMs},
                error_code = NULL,
                error_message = NULL,
                finished_time = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            """)
    int markWaitingHuman(
            @Param("id") Long id,
            @Param("executionToken") String executionToken,
            @Param("outputSummary") String outputSummary,
            @Param("artifactId") Long artifactId,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'PENDING',
                output_summary = NULL,
                output_artifact_id = NULL,
                execution_token = NULL,
                latency_ms = NULL,
                started_time = NULL,
                finished_time = NULL,
                error_code = NULL,
                error_message = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND run_id = #{runId}
              AND status = 'WAITING_HUMAN'
              AND execution_token IS NULL
              AND output_artifact_id = #{assessmentArtifactId}
            """)
    int resumeWaitingHuman(
            @Param("id") Long id,
            @Param("runId") Long runId,
            @Param("assessmentArtifactId") Long assessmentArtifactId,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'FAILED',
                execution_token = NULL,
                latency_ms = #{latencyMs},
                error_code = #{errorCode},
                error_message = #{errorMessage},
                finished_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            """)
    int markFailed(
            @Param("id") Long id,
            @Param("executionToken") String executionToken,
            @Param("errorCode") String errorCode,
            @Param("errorMessage") String errorMessage,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'FAILED',
                execution_token = NULL,
                latency_ms = #{latencyMs},
                error_code = #{errorCode},
                error_message = #{errorMessage},
                finished_time = #{now},
                update_time = #{now}
            WHERE id = #{stepId}
              AND run_id = #{runId}
              AND status IN ('PENDING', 'RUNNING')
            """)
    int markUnfinishedFailed(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId,
            @Param("errorCode") String errorCode,
            @Param("errorMessage") String errorMessage,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'PENDING',
                execution_token = NULL,
                latency_ms = #{latencyMs},
                error_code = #{errorCode},
                error_message = #{errorMessage},
                finished_time = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            """)
    int scheduleRetry(
            @Param("id") Long id,
            @Param("executionToken") String executionToken,
            @Param("errorCode") String errorCode,
            @Param("errorMessage") String errorMessage,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    /**
     * Run 总截止时间已经到达时，原子终止最早的未完成步骤。
     *
     * <p>调用方必须先锁定 Run，并先终止在途 ToolCall，避免清空 token 后失去审计关联。</p>
     */
    @Update("""
            UPDATE agent_steps
            SET status = 'FAILED',
                execution_token = NULL,
                error_code = 'AGENT_RUN_DEADLINE_EXCEEDED',
                error_message = 'Agent Run 已超过冻结的执行期限',
                finished_time = #{now},
                update_time = #{now}
            WHERE run_id = #{runId}
              AND status IN ('PENDING', 'RUNNING', 'WAITING_HUMAN')
            ORDER BY step_no
            LIMIT 1
            """)
    int failFirstUnfinishedByDeadline(
            @Param("runId") Long runId,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps FORCE INDEX (idx_agent_step_run_status)
            SET status = 'PENDING',
                execution_token = NULL,
                error_code = 'STALE_RECOVERED',
                error_message = '步骤执行中断，已从最近检查点恢复',
                update_time = #{now}
            WHERE run_id = #{runId}
              AND status = 'RUNNING'
              AND update_time < #{cutoff}
            """)
    int recoverStale(
            @Param("runId") Long runId,
            @Param("cutoff") LocalDateTime cutoff,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'PENDING',
                execution_token = NULL,
                error_code = 'STALE_RECOVERED',
                error_message = '步骤执行中断，已从最近检查点恢复',
                update_time = #{now}
            WHERE id = #{stepId}
              AND run_id = #{runId}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            """)
    int recoverStaleByToken(
            @Param("runId") Long runId,
            @Param("stepId") Long stepId,
            @Param("executionToken") String executionToken,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'PENDING',
                execution_token = NULL,
                error_code = NULL,
                error_message = NULL,
                finished_time = NULL,
                latency_ms = NULL,
                update_time = #{now}
            WHERE run_id = #{runId}
              AND status = 'FAILED'
            """)
    int resetFailed(
            @Param("runId") Long runId,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_steps
            SET status = 'CANCELLED',
                execution_token = NULL,
                error_code = NULL,
                error_message = NULL,
                finished_time = #{now},
                update_time = #{now}
            WHERE run_id = #{runId}
              AND status IN ('PENDING', 'RUNNING', 'WAITING_HUMAN')
            """)
    int cancelUnfinished(
            @Param("runId") Long runId,
            @Param("now") LocalDateTime now
    );

    /**
     * 异常失败时只终止可能由旧版本并发漏洞留下的其他 RUNNING Step。
     * 未来 PENDING Step 必须保留，人工重试当前失败步骤后仍可继续执行。
     */
    @Update("""
            UPDATE agent_steps
            SET status = 'CANCELLED',
                execution_token = NULL,
                error_code = NULL,
                error_message = NULL,
                finished_time = #{now},
                update_time = #{now}
            WHERE run_id = #{runId}
              AND id <> #{failedStepId}
              AND status = 'RUNNING'
            """)
    int cancelOtherRunning(
            @Param("runId") Long runId,
            @Param("failedStepId") Long failedStepId,
            @Param("now") LocalDateTime now
    );
}
