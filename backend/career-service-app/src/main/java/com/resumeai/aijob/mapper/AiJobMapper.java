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

    @Select("""
            SELECT id
            FROM ai_jobs
            WHERE status = 'PENDING'
            ORDER BY id
            LIMIT #{limit}
            """)
    List<Long> findPendingIds(@Param("limit") int limit);
}
