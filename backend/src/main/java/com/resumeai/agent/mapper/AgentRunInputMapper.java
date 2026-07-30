package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.AgentRunInputEntity;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** Agent Run 不可变输入指纹的数据访问接口。 */
public interface AgentRunInputMapper extends BaseMapper<AgentRunInputEntity> {

    @Select("""
            SELECT *
            FROM agent_run_inputs
            WHERE run_id = #{runId}
            LIMIT 1
            """)
    AgentRunInputEntity findByRunId(@Param("runId") Long runId);
}
