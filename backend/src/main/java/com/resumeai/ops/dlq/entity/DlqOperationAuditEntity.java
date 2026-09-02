package com.resumeai.ops.dlq.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** DLQ 运维操作审计记录，不保存消息正文。 */
@Getter
@Setter
@TableName("dlq_operation_audits")
public class DlqOperationAuditEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String operationId;
    private String actor;
    private String queueName;
    private String action;
    private Integer messageCount;
    private String status;
    private String reason;
    private LocalDateTime createdAt;
}
