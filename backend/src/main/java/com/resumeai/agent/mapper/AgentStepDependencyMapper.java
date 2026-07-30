package com.resumeai.agent.mapper;

import com.resumeai.agent.entity.AgentStepDependencyEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 已验证计划 DAG 的依赖边持久化接口。 */
public interface AgentStepDependencyMapper {

    @Insert("""
            INSERT INTO agent_step_dependencies (
                run_id,
                step_id,
                depends_on_step_id,
                create_time
            ) VALUES (
                #{runId},
                #{stepId},
                #{dependsOnStepId},
                #{createTime}
            )
            """)
    int insert(AgentStepDependencyEntity dependency);

    @Select("""
            SELECT *
            FROM agent_step_dependencies
            WHERE run_id = #{runId}
            ORDER BY step_id, depends_on_step_id
            """)
    List<AgentStepDependencyEntity> findByRunId(@Param("runId") Long runId);
}
