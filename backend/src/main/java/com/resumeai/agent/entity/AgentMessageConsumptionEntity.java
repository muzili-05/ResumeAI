package com.resumeai.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** Agent 调度消息的持久消费审计与幂等事实。 */
@Getter
@Setter
@TableName("agent_message_consumptions")
public class AgentMessageConsumptionEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String eventId;
    private String consumerName;
    private Long jobId;
    private Long runId;
    private Integer runVersion;
    private String status;
    private Integer deliveryCount;
    private String lastError;
    private LocalDateTime firstDeliveryTime;
    private LocalDateTime lastDeliveryTime;
    private LocalDateTime succeededTime;
}
