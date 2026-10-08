package com.resumeai.outbox.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * MySQL Outbox 记录。它把“需要发送的消息”变成可查询、可恢复的持久化数据。
 */
@Data
@TableName("outbox_events")
public class OutboxEventEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String eventId;
    private String aggregateType;
    private Long aggregateId;
    private String eventType;
    private String payloadJson;
    private String status;
    private int attemptCount;
    private LocalDateTime nextAttemptTime;
    private String claimToken;
    private LocalDateTime claimedTime;
    private LocalDateTime sentTime;
    private String lastError;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
