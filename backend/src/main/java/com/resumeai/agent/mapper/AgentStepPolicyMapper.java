package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.AgentStepPolicyEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/** 已物化计划节点的冻结执行策略查询接口。 */
public interface AgentStepPolicyMapper extends BaseMapper<AgentStepPolicyEntity> {

    @Select("""
            SELECT *
            FROM agent_step_policies
            WHERE step_id = #{stepId}
            LIMIT 1
            """)
    AgentStepPolicyEntity findByStepId(@Param("stepId") Long stepId);

    @Select("""
            SELECT *
            FROM agent_step_policies
            WHERE step_id = #{stepId}
            LIMIT 1
            FOR UPDATE
            """)
    AgentStepPolicyEntity findByStepIdForUpdate(
            @Param("stepId") Long stepId
    );

    @Select("""
            SELECT *
            FROM agent_step_policies
            WHERE run_id = #{runId}
            ORDER BY step_id
            """)
    List<AgentStepPolicyEntity> findByRunId(@Param("runId") Long runId);

    @Update("""
            UPDATE agent_step_policies
            SET next_retry_time = #{nextRetryTime},
                lease_expires_time = NULL,
                update_time = #{now}
            WHERE step_id = #{stepId}
            """)
    int scheduleRetry(
            @Param("stepId") Long stepId,
            @Param("nextRetryTime") LocalDateTime nextRetryTime,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_step_policies
            SET next_retry_time = NULL,
                lease_expires_time = #{leaseExpiresAt},
                update_time = #{now}
            WHERE step_id = #{stepId}
            """)
    int markClaimed(
            @Param("stepId") Long stepId,
            @Param("leaseExpiresAt") LocalDateTime leaseExpiresAt,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_step_policies
            SET next_retry_time = #{now},
                lease_expires_time = NULL,
                update_time = #{now}
            WHERE step_id = #{stepId}
            """)
    int recoverLease(
            @Param("stepId") Long stepId,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_step_policies
            SET next_retry_time = NULL,
                lease_expires_time = NULL,
                update_time = #{now}
            WHERE step_id = #{stepId}
            """)
    int clearLease(
            @Param("stepId") Long stepId,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_step_policies
            SET next_retry_time = NULL,
                lease_expires_time = NULL,
                update_time = #{now}
            WHERE run_id = #{runId}
              AND (
                next_retry_time IS NOT NULL
                OR lease_expires_time IS NOT NULL
              )
            """)
    int clearLeasesByRun(
            @Param("runId") Long runId,
            @Param("now") LocalDateTime now
    );
}
