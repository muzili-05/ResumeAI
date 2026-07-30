package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.AgentArtifactEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 不可变 Agent Artifact 的查询接口。 */
public interface AgentArtifactMapper extends BaseMapper<AgentArtifactEntity> {

    @Select("""
            SELECT *
            FROM agent_artifacts
            WHERE run_id = #{runId}
            ORDER BY producer_step_id, id
            """)
    List<AgentArtifactEntity> findByRunId(@Param("runId") Long runId);

    @Select("""
            SELECT *
            FROM agent_artifacts
            WHERE run_id = #{runId}
              AND artifact_type = #{artifactType}
            ORDER BY artifact_version DESC
            LIMIT 1
            """)
    AgentArtifactEntity findLatestByType(
            @Param("runId") Long runId,
            @Param("artifactType") String artifactType
    );

    @Select("""
            SELECT artifact.*
            FROM agent_artifacts artifact
            JOIN agent_runs run ON run.id = artifact.run_id
            WHERE artifact.id = #{artifactId}
              AND artifact.run_id = #{runId}
              AND run.owner_username = #{username}
            LIMIT 1
            """)
    AgentArtifactEntity findOwned(
            @Param("runId") Long runId,
            @Param("artifactId") Long artifactId,
            @Param("username") String username
    );
}
