package com.resumeai.outbox.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.outbox.entity.OutboxEventEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Outbox 原子认领与状态迁移 SQL。
 *
 * <p>claim_token 让多个应用实例可以竞争同一批事件，但每条事件只会被一个实例处理。</p>
 */
public interface OutboxEventMapper extends BaseMapper<OutboxEventEntity> {

    @Insert("""
            INSERT INTO outbox_events (
              event_id,
              aggregate_type,
              aggregate_id,
              event_type,
              payload_json,
              status,
              attempt_count,
              next_attempt_time,
              create_time,
              update_time
            ) VALUES (
              #{event.eventId},
              #{event.aggregateType},
              #{event.aggregateId},
              #{event.eventType},
              #{event.payloadJson},
              #{event.status},
              #{event.attemptCount},
              #{event.nextAttemptTime},
              #{event.createTime},
              #{event.updateTime}
            )
            ON DUPLICATE KEY UPDATE event_id = event_id
            """)
    int insertIdempotent(@Param("event") OutboxEventEntity event);

    @Select("""
            SELECT *
            FROM outbox_events
            WHERE event_id = #{eventId}
            LIMIT 1
            """)
    OutboxEventEntity findByEventId(@Param("eventId") String eventId);

    @Update("""
            UPDATE outbox_events
            SET status = 'PROCESSING',
                claim_token = #{claimToken},
                claimed_time = #{now},
                update_time = #{now}
            WHERE status = 'PENDING'
              AND next_attempt_time <= #{now}
            ORDER BY id
            LIMIT #{batchSize}
            """)
    int claimAvailable(
            @Param("claimToken") String claimToken,
            @Param("now") LocalDateTime now,
            @Param("batchSize") int batchSize
    );

    @Select("""
            SELECT *
            FROM outbox_events
            WHERE claim_token = #{claimToken}
              AND status = 'PROCESSING'
            ORDER BY id
            """)
    List<OutboxEventEntity> findClaimed(@Param("claimToken") String claimToken);

    @Update("""
            UPDATE outbox_events
            SET status = 'SENT',
                sent_time = #{now},
                claim_token = NULL,
                claimed_time = NULL,
                last_error = NULL,
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'PROCESSING'
              AND claim_token = #{claimToken}
            """)
    int markSent(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE outbox_events
            SET status = #{status},
                attempt_count = attempt_count + 1,
                next_attempt_time = #{nextAttemptTime},
                claim_token = NULL,
                claimed_time = NULL,
                last_error = #{lastError},
                update_time = #{now}
            WHERE id = #{id}
              AND status = 'PROCESSING'
              AND claim_token = #{claimToken}
            """)
    int markPublishFailed(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("status") String status,
            @Param("nextAttemptTime") LocalDateTime nextAttemptTime,
            @Param("lastError") String lastError,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE outbox_events
            SET status = 'PENDING',
                claim_token = NULL,
                claimed_time = NULL,
                next_attempt_time = #{now},
                last_error = '发布进程中断，任务已恢复',
                update_time = #{now}
            WHERE status = 'PROCESSING'
              AND claimed_time < #{cutoff}
            """)
    int recoverStale(
            @Param("cutoff") LocalDateTime cutoff,
            @Param("now") LocalDateTime now
    );
}
