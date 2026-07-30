package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.AgentRunEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** Agent Run 的条件更新和归属查询。 */
public interface AgentRunMapper extends BaseMapper<AgentRunEntity> {

    @Select("""
            SELECT *
            FROM agent_runs
            WHERE ai_job_id = #{aiJobId}
            LIMIT 1
            """)
    AgentRunEntity findByAiJobId(@Param("aiJobId") Long aiJobId);

    @Select("""
            SELECT *
            FROM agent_runs
            WHERE id = #{id}
              AND owner_username = #{username}
            LIMIT 1
            """)
    AgentRunEntity findOwned(
            @Param("id") Long id,
            @Param("username") String username
    );

    @Select("""
            SELECT *
            FROM agent_runs
            WHERE id = #{id}
              AND owner_username = #{username}
            LIMIT 1
            FOR UPDATE
            """)
    AgentRunEntity findOwnedForUpdate(
            @Param("id") Long id,
            @Param("username") String username
    );

    @Select("""
            SELECT *
            FROM agent_runs
            WHERE id = #{id}
            FOR UPDATE
            """)
    AgentRunEntity findByIdForUpdate(@Param("id") Long id);

    @Select("""
            SELECT run.id
            FROM agent_runs run
            JOIN agent_run_policies policy ON policy.run_id = run.id
            WHERE run.status = 'RUNNING'
              AND run.workflow_version IN (
                'career-controlled-v3',
                'career-fact-human-v4'
              )
              AND policy.deadline_at <= CURRENT_TIMESTAMP(6)
            ORDER BY policy.deadline_at, run.id
            LIMIT #{limit}
            """)
    List<Long> findExpiredControlledIds(@Param("limit") int limit);

    /**
     * 找出抢占后长期没有活动 Step 租约的受控 Run。
     *
     * <p>未来退避时间尚未到的 PENDING Step 不属于空闲中断，不能提前抢占。</p>
     */
    @Select("""
            SELECT run.id
            FROM agent_runs run
            JOIN ai_jobs job ON job.id = run.ai_job_id
            WHERE job.status = 'RUNNING'
              AND job.update_time < #{cutoff}
              AND run.status IN ('CREATED', 'RUNNING')
              AND run.workflow_version IN (
                'career-controlled-v3',
                'career-fact-human-v4'
              )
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
            ORDER BY job.update_time, run.id
            LIMIT #{limit}
            """)
    List<Long> findStaleIdleControlledIds(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("limit") int limit
    );

    @Update("""
            UPDATE agent_runs
            SET status = 'RUNNING',
                started_time = COALESCE(started_time, #{now}),
                error_code = NULL,
                error_message = NULL,
                update_time = #{now},
                version = version + 1
            WHERE id = #{id}
              AND status = 'CREATED'
            """)
    int start(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Update("""
            UPDATE agent_runs
            SET checkpoint_step_no = #{stepNo},
                update_time = #{now},
                version = version + 1
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND checkpoint_step_no = #{expectedCheckpoint}
            """)
    int advanceCheckpoint(
            @Param("id") Long id,
            @Param("expectedCheckpoint") int expectedCheckpoint,
            @Param("stepNo") int stepNo,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_runs
            SET status = 'WAITING_HUMAN',
                error_code = NULL,
                error_message = NULL,
                update_time = #{now},
                version = version + 1
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND checkpoint_step_no = #{expectedCheckpoint}
            """)
    int markWaitingHuman(
            @Param("id") Long id,
            @Param("expectedCheckpoint") int expectedCheckpoint,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_runs
            SET status = 'RUNNING',
                error_code = NULL,
                error_message = NULL,
                update_time = #{now},
                dispatch_version = dispatch_version + 1,
                version = version + 1
            WHERE id = #{id}
              AND owner_username = #{username}
              AND workflow_version = 'career-fact-human-v4'
              AND status = 'WAITING_HUMAN'
              AND checkpoint_step_no = #{expectedCheckpoint}
            """)
    int resumeWaitingHuman(
            @Param("id") Long id,
            @Param("username") String username,
            @Param("expectedCheckpoint") int expectedCheckpoint,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_runs
            SET status = 'SUCCEEDED',
                checkpoint_step_no = #{stepNo},
                final_artifact_id = #{artifactId},
                error_code = NULL,
                error_message = NULL,
                finished_time = #{now},
                update_time = #{now},
                version = version + 1
            WHERE id = #{id}
              AND status = 'RUNNING'
              AND checkpoint_step_no = #{expectedCheckpoint}
              AND total_steps = #{stepNo}
            """)
    int markSucceeded(
            @Param("id") Long id,
            @Param("expectedCheckpoint") int expectedCheckpoint,
            @Param("stepNo") int stepNo,
            @Param("artifactId") Long artifactId,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_runs
            SET status = 'FAILED',
                error_code = #{errorCode},
                error_message = #{errorMessage},
                finished_time = #{now},
                update_time = #{now},
                version = version + 1
            WHERE id = #{id}
              AND status = 'RUNNING'
            """)
    int markFailed(
            @Param("id") Long id,
            @Param("errorCode") String errorCode,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_runs
            SET status = 'FAILED',
                error_code = #{errorCode},
                error_message = #{errorMessage},
                finished_time = #{now},
                update_time = #{now},
                version = version + 1
            WHERE id = #{id}
              AND status IN ('CREATED', 'RUNNING', 'WAITING_HUMAN')
            """)
    int markActiveFailed(
            @Param("id") Long id,
            @Param("errorCode") String errorCode,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_runs
            SET status = 'RUNNING',
                error_code = NULL,
                error_message = NULL,
                finished_time = NULL,
                update_time = #{now},
                dispatch_version = dispatch_version + 1,
                version = version + 1
            WHERE ai_job_id = #{aiJobId}
              AND status = 'FAILED'
            """)
    int resetFailedByJob(
            @Param("aiJobId") Long aiJobId,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_runs
            SET status = 'CANCELLED',
                error_code = NULL,
                error_message = NULL,
                finished_time = #{now},
                update_time = #{now},
                version = version + 1
            WHERE id = #{id}
              AND owner_username = #{username}
              AND status IN ('CREATED', 'RUNNING', 'WAITING_HUMAN')
            """)
    int cancelOwned(
            @Param("id") Long id,
            @Param("username") String username,
            @Param("now") LocalDateTime now
    );
}
