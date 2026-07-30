package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.AgentRunPolicyEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/** Run 计划状态和调用预算的条件更新接口。 */
public interface AgentRunPolicyMapper extends BaseMapper<AgentRunPolicyEntity> {

    @Select("""
            SELECT *
            FROM agent_run_policies
            WHERE run_id = #{runId}
            LIMIT 1
            """)
    AgentRunPolicyEntity findByRunId(@Param("runId") Long runId);

    @Select("""
            SELECT *
            FROM agent_run_policies
            WHERE run_id = #{runId}
            LIMIT 1
            FOR UPDATE
            """)
    AgentRunPolicyEntity findByRunIdForUpdate(@Param("runId") Long runId);

    @Update("""
            UPDATE agent_run_policies
            SET used_tool_calls = used_tool_calls + 1,
                used_model_calls = used_model_calls + #{modelCallCost},
                trace_revision = trace_revision + 1,
                update_time = #{now}
            WHERE run_id = #{runId}
              AND plan_status = 'ACCEPTED'
              AND deadline_at > CURRENT_TIMESTAMP(6)
              AND used_tool_calls + 1 <= max_tool_calls
              AND used_model_calls + #{modelCallCost} <= max_model_calls
            """)
    int reserveCallBudget(
            @Param("runId") Long runId,
            @Param("modelCallCost") int modelCallCost,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_run_policies policy
            JOIN agent_artifacts artifact
              ON artifact.id = #{artifactId}
             AND artifact.run_id = policy.run_id
             AND artifact.artifact_type = 'EXECUTION_PLAN'
             AND JSON_UNQUOTE(
                   JSON_EXTRACT(artifact.content_json, '$.planHash')
                 ) = #{planHash}
            JOIN agent_steps producer
              ON producer.id = artifact.producer_step_id
             AND producer.run_id = policy.run_id
             AND producer.step_type = 'PLAN'
            SET policy.plan_artifact_id = artifact.id,
                policy.plan_hash = #{planHash},
                policy.plan_status = 'ACCEPTED',
                policy.rejection_code = NULL,
                policy.trace_revision = policy.trace_revision + 1,
                policy.update_time = #{now}
            WHERE policy.run_id = #{runId}
              AND policy.plan_status = 'PENDING'
            """)
    int markPlanAccepted(
            @Param("runId") Long runId,
            @Param("artifactId") Long artifactId,
            @Param("planHash") String planHash,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_run_policies
            SET plan_artifact_id = NULL,
                plan_hash = #{planHash},
                plan_status = 'REJECTED',
                rejection_code = #{rejectionCode},
                trace_revision = trace_revision + 1,
                update_time = #{now}
            WHERE run_id = #{runId}
              AND plan_status = 'PENDING'
            """)
    int markPlanRejected(
            @Param("runId") Long runId,
            @Param("planHash") String planHash,
            @Param("rejectionCode") String rejectionCode,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_run_policies
            SET trace_revision = trace_revision + 1,
                update_time = #{now}
            WHERE run_id = #{runId}
            """)
    int bumpTraceRevision(
            @Param("runId") Long runId,
            @Param("now") LocalDateTime now
    );

    /**
     * 用户思考时间不消耗 Agent 的冻结执行预算。时间差全部来自数据库持久化时间，
     * 不能由浏览器传入。
     */
    @Update("""
            UPDATE agent_run_policies policy
            JOIN agent_runs run ON run.id = policy.run_id
            SET policy.deadline_at = TIMESTAMPADD(
                    MICROSECOND,
                    TIMESTAMPDIFF(
                      MICROSECOND,
                      #{waitStartedAt},
                      #{now}
                    ),
                    policy.deadline_at
                ),
                policy.trace_revision = policy.trace_revision + 1,
                policy.update_time = #{now}
            WHERE policy.run_id = #{runId}
              AND policy.plan_status = 'ACCEPTED'
              AND policy.deadline_at IS NOT NULL
              AND run.workflow_version = 'career-fact-human-v4'
              AND run.status = 'WAITING_HUMAN'
              AND #{waitStartedAt} <= #{now}
            """)
    int extendDeadlineForHumanWait(
            @Param("runId") Long runId,
            @Param("waitStartedAt") LocalDateTime waitStartedAt,
            @Param("now") LocalDateTime now
    );
}
