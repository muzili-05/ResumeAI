package com.resumeai.aijob.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.aijob.entity.AiJobEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 后台任务的数据访问接口。
 */
public interface AiJobMapper extends BaseMapper<AiJobEntity> {

    @Update("""
            UPDATE ai_jobs
            SET status = 'RUNNING',
                execution_token = #{executionToken},
                started_time = #{now},
                finished_time = NULL,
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

    @Select("""
            SELECT id
            FROM ai_jobs
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            LIMIT 1
            FOR UPDATE
            """)
    Long lockActiveClaim(
            @Param("id") Long id,
            @Param("executionToken") String executionToken
    );

    @Select("""
            SELECT id
            FROM ai_jobs
            WHERE id = #{id}
              AND status IN ('PENDING', 'RUNNING')
            LIMIT 1
            FOR UPDATE
            """)
    Long lockActiveForDeadline(@Param("id") Long id);

    @Update("""
            UPDATE ai_jobs
            SET status = 'SUCCEEDED',
                execution_token = NULL,
                result_json = #{resultJson},
                result_source = #{resultSource},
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
            @Param("resultJson") String resultJson,
            @Param("resultSource") String resultSource,
            @Param("latencyMs") long latencyMs,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE ai_jobs
            SET status = 'FAILED',
                execution_token = NULL,
                error_code = #{errorCode},
                error_message = #{errorMessage},
                latency_ms = #{latencyMs},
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

    /**
     * 每提交一个 Agent 检查点就刷新外层任务心跳，避免长工作流被扫描器误判为中断。
     */
    @Update("""
            UPDATE ai_jobs
            SET update_time = #{now}
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            """)
    int touchRunning(
            @Param("id") Long id,
            @Param("executionToken") String executionToken,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE ai_jobs
            SET status = 'WAITING_HUMAN',
                execution_token = NULL,
                error_code = NULL,
                error_message = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            """)
    int markWaitingHuman(
            @Param("id") Long id,
            @Param("executionToken") String executionToken,
            @Param("now") LocalDateTime now
    );

    /**
     * Agent 调度消息达到发布上限时，只关闭仍未被 Runtime 抢占的 Job。
     */
    @Update("""
            UPDATE ai_jobs
            SET status = 'FAILED',
                execution_token = NULL,
                error_code = 'AGENT_DISPATCH_PUBLISH_FAILED',
                error_message = 'Agent 调度消息多次发布失败，请稍后重试',
                latency_ms = COALESCE(latency_ms, 0),
                finished_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'PENDING'
              AND execution_token IS NULL
            """)
    int failPendingDispatch(
            @Param("id") Long id,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE ai_jobs
            SET status = 'PENDING',
                execution_token = NULL,
                error_code = NULL,
                error_message = NULL,
                started_time = NULL,
                finished_time = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND owner_username = #{username}
              AND status = 'WAITING_HUMAN'
              AND execution_token IS NULL
            """)
    int resumeWaitingHuman(
            @Param("id") Long id,
            @Param("username") String username,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE ai_jobs
            SET status = 'CANCELLED',
                execution_token = NULL,
                error_code = NULL,
                error_message = NULL,
                finished_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND status IN ('PENDING', 'RUNNING', 'WAITING_HUMAN')
            """)
    int markCancelled(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * 数据库死锁等瞬时故障不应制造 Job=FAILED、Run=RUNNING 的不一致状态。
     * 仅释放当前仍为 RUNNING 的外层任务，由下一轮受控扫描重新抢占。
     */
    @Update("""
            UPDATE ai_jobs
            SET status = 'PENDING',
                execution_token = NULL,
                error_code = 'TRANSIENT_RETRY',
                error_message = '遇到临时数据库冲突，已自动重新排队',
                started_time = NULL,
                finished_time = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND execution_token = #{executionToken}
            """)
    int deferAfterTransientFailure(
            @Param("id") Long id,
            @Param("executionToken") String executionToken,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE ai_jobs
            SET status = 'PENDING',
                execution_token = NULL,
                retry_count = retry_count + 1,
                error_code = NULL,
                error_message = NULL,
                started_time = NULL,
                finished_time = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND owner_username = #{username}
              AND status = 'FAILED'
            """)
    int resetForRetry(
            @Param("id") Long id,
            @Param("username") String username,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE ai_jobs job
            SET job.status = 'PENDING',
                job.execution_token = NULL,
                job.error_code = 'STALE_RECOVERED',
                job.error_message = '任务执行中断，已自动重新排队',
                job.started_time = NULL,
                job.finished_time = NULL,
                job.update_time = #{now}
            WHERE job.status = 'RUNNING'
              AND job.update_time < #{cutoff}
              AND NOT EXISTS (
                SELECT 1
                FROM agent_runs run
                WHERE run.ai_job_id = job.id
                  AND run.workflow_version IN (
                    'career-controlled-v3',
                    'career-fact-human-v4'
                  )
              )
            """)
    int recoverStaleRunning(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("now") LocalDateTime now
    );

    /**
     * 硬截止时间由调度器独立执行；持有 Job 行锁后允许收敛 PENDING/RUNNING，
     * 避免先重排再抢占造成 execution token 反复换代。
     */
    @Update("""
            UPDATE ai_jobs
            SET status = 'FAILED',
                execution_token = NULL,
                error_code = #{errorCode},
                error_message = #{errorMessage},
                latency_ms = COALESCE(latency_ms, 0),
                finished_time = #{now},
                update_time = #{now}
            WHERE id = #{id}
              AND status IN ('PENDING', 'RUNNING')
            """)
    int markDeadlineFailed(
            @Param("id") Long id,
            @Param("errorCode") String errorCode,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );

    /**
     * 先用一致性读选出可能需要恢复的 Run；真正更新前会在短事务中按
     * agent_runs -> ai_jobs 的固定顺序加锁并重新检查条件。
     */
    @Select("""
            SELECT run.id
            FROM ai_jobs job
            JOIN agent_runs run
              ON run.ai_job_id = job.id
            JOIN agent_run_policies run_policy
              ON run_policy.run_id = run.id
            WHERE job.status = 'RUNNING'
              AND run.status = 'RUNNING'
              AND run.workflow_version IN (
                'career-controlled-v3',
                'career-fact-human-v4'
              )
              AND run_policy.deadline_at > CURRENT_TIMESTAMP(6)
              AND EXISTS (
                SELECT 1
                FROM agent_steps step
                LEFT JOIN agent_step_policies step_policy
                  ON step_policy.step_id = step.id
                 AND step_policy.run_id = step.run_id
                WHERE step.run_id = run.id
                  AND (
                    (
                      step.status = 'RUNNING'
                      AND (
                        (
                          step_policy.lease_expires_time IS NOT NULL
                          AND step_policy.lease_expires_time
                              <= CURRENT_TIMESTAMP(6)
                        )
                        OR (
                          step_policy.step_id IS NULL
                          AND LEAST(
                            TIMESTAMPADD(
                              MICROSECOND,
                              run_policy.step_timeout_ms * 1000,
                              step.update_time
                            ),
                            run_policy.deadline_at
                          ) <= CURRENT_TIMESTAMP(6)
                        )
                      )
                    )
                    OR (
                      step.status = 'PENDING'
                      AND step_policy.next_retry_time IS NOT NULL
                      AND step_policy.next_retry_time
                          <= CURRENT_TIMESTAMP(6)
                    )
                  )
              )
            ORDER BY run.id
            LIMIT #{limit}
            """)
    List<Long> findReadyControlledRunIds(@Param("limit") int limit);

    /**
     * 调用方已经先锁定指定 Run；按主键只更新其对应 Job，避免全表多表 UPDATE
     * 先锁 Job、检查点事务先锁 Run 所形成的反向锁序。
     */
    @Update("""
            UPDATE ai_jobs job
            JOIN agent_runs run
              ON run.id = #{runId}
             AND run.ai_job_id = job.id
             AND run.status = 'RUNNING'
             AND run.workflow_version IN (
               'career-controlled-v3',
               'career-fact-human-v4'
             )
            JOIN agent_run_policies run_policy
              ON run_policy.run_id = run.id
            SET job.status = 'PENDING',
                job.execution_token = NULL,
                job.error_code = 'AGENT_LEASE_RECOVERY_READY',
                job.error_message = 'Agent 步骤租约已到，已自动重新排队恢复',
                job.started_time = NULL,
                job.finished_time = NULL,
                job.update_time = #{now}
            WHERE job.id = #{jobId}
              AND job.status = 'RUNNING'
              AND run_policy.deadline_at > CURRENT_TIMESTAMP(6)
              AND EXISTS (
                SELECT 1
                FROM agent_steps step
                LEFT JOIN agent_step_policies step_policy
                  ON step_policy.step_id = step.id
                 AND step_policy.run_id = step.run_id
                WHERE step.run_id = run.id
                  AND (
                    (
                      step.status = 'RUNNING'
                      AND (
                        (
                          step_policy.lease_expires_time IS NOT NULL
                          AND step_policy.lease_expires_time
                              <= CURRENT_TIMESTAMP(6)
                        )
                        OR (
                          step_policy.step_id IS NULL
                          AND LEAST(
                            TIMESTAMPADD(
                              MICROSECOND,
                              run_policy.step_timeout_ms * 1000,
                              step.update_time
                            ),
                            run_policy.deadline_at
                          ) <= CURRENT_TIMESTAMP(6)
                        )
                      )
                    )
                    OR (
                      step.status = 'PENDING'
                      AND step_policy.next_retry_time IS NOT NULL
                      AND step_policy.next_retry_time
                          <= CURRENT_TIMESTAMP(6)
                    )
                  )
              )
            """)
    int recoverReadyControlledAgentJob(
            @Param("runId") Long runId,
            @Param("jobId") Long jobId,
            @Param("now") LocalDateTime now
    );

    /**
     * Runtime 在抢占 Job 后、首个 Step 建立租约前崩溃时，重新释放外层 Job。
     * 调用方必须先锁定 Run，保持 Run -> Job 的统一加锁顺序。
     */
    @Update("""
            UPDATE ai_jobs job
            JOIN agent_runs run
              ON run.id = #{runId}
             AND run.ai_job_id = job.id
             AND run.status IN ('CREATED', 'RUNNING')
             AND run.workflow_version IN (
               'career-controlled-v3',
               'career-fact-human-v4'
             )
            SET job.status = 'PENDING',
                job.execution_token = NULL,
                job.error_code = 'AGENT_IDLE_CLAIM_RECOVERED',
                job.error_message = 'Agent 执行器在建立步骤租约前中断，已自动重新排队',
                job.started_time = NULL,
                job.finished_time = NULL,
                job.update_time = #{now}
            WHERE job.id = #{jobId}
              AND job.status = 'RUNNING'
              AND job.update_time < #{cutoff}
              AND NOT EXISTS (
                SELECT 1
                FROM agent_steps running_step
                WHERE running_step.run_id = run.id
                  AND running_step.status = 'RUNNING'
              )
              AND NOT EXISTS (
                SELECT 1
                FROM agent_steps pending_step
                JOIN agent_step_policies pending_policy
                  ON pending_policy.step_id = pending_step.id
                 AND pending_policy.run_id = pending_step.run_id
                WHERE pending_step.run_id = run.id
                  AND pending_step.status = 'PENDING'
                  AND pending_policy.next_retry_time
                      > CURRENT_TIMESTAMP(6)
              )
            """)
    int recoverStaleIdleControlledAgentJob(
            @Param("runId") Long runId,
            @Param("jobId") Long jobId,
            @Param("cutoff") LocalDateTime cutoff,
            @Param("now") LocalDateTime now
    );

    @Select("""
            SELECT id
            FROM ai_jobs
            WHERE status = 'PENDING'
            ORDER BY id
            LIMIT #{limit}
            """)
    List<Long> findPendingIds(@Param("limit") int limit);
}
