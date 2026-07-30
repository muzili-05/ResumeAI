package com.resumeai.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.agent.entity.AgentMessageConsumptionEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/** Agent 消息消费审计 SQL。 */
public interface AgentMessageConsumptionMapper
        extends BaseMapper<AgentMessageConsumptionEntity> {

    @Insert("""
            INSERT INTO agent_message_consumptions (
              event_id, consumer_name, job_id, run_id, run_version,
              status, delivery_count, first_delivery_time,
              last_delivery_time
            ) VALUES (
              #{eventId}, #{consumerName}, #{jobId}, #{runId},
              #{runVersion}, 'PROCESSING', 1, #{now}, #{now}
            )
            ON DUPLICATE KEY UPDATE
              delivery_count = delivery_count + 1,
              last_delivery_time = VALUES(last_delivery_time)
            """)
    int recordDelivery(
            @Param("eventId") String eventId,
            @Param("consumerName") String consumerName,
            @Param("jobId") Long jobId,
            @Param("runId") Long runId,
            @Param("runVersion") Integer runVersion,
            @Param("now") LocalDateTime now
    );

    @Select("""
            SELECT *
            FROM agent_message_consumptions
            WHERE event_id = #{eventId}
              AND consumer_name = #{consumerName}
            LIMIT 1
            """)
    AgentMessageConsumptionEntity find(
            @Param("eventId") String eventId,
            @Param("consumerName") String consumerName
    );

    @Update("""
            UPDATE agent_message_consumptions
            SET status = 'SUCCEEDED',
                last_error = NULL,
                succeeded_time = #{now},
                last_delivery_time = #{now}
            WHERE event_id = #{eventId}
              AND consumer_name = #{consumerName}
              AND status <> 'SUCCEEDED'
            """)
    int markSucceeded(
            @Param("eventId") String eventId,
            @Param("consumerName") String consumerName,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_message_consumptions
            SET status = 'DEFERRED',
                last_error = #{lastError},
                last_delivery_time = #{now}
            WHERE event_id = #{eventId}
              AND consumer_name = #{consumerName}
              AND status <> 'SUCCEEDED'
            """)
    int markDeferred(
            @Param("eventId") String eventId,
            @Param("consumerName") String consumerName,
            @Param("lastError") String lastError,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE agent_message_consumptions
            SET status = 'FAILED',
                last_error = #{lastError},
                last_delivery_time = #{now}
            WHERE event_id = #{eventId}
              AND consumer_name = #{consumerName}
              AND status <> 'SUCCEEDED'
            """)
    int markFailed(
            @Param("eventId") String eventId,
            @Param("consumerName") String consumerName,
            @Param("lastError") String lastError,
            @Param("now") LocalDateTime now
    );
}
