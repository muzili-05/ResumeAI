package com.resumeai.ops.dlq.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.resumeai.ops.dlq.entity.DlqOperationAuditEntity;
import org.apache.ibatis.annotations.Insert;

/** DLQ 运维审计数据访问。 */
public interface DlqOperationAuditMapper extends BaseMapper<DlqOperationAuditEntity> {
    @Insert("""
            INSERT INTO dlq_operation_audits
              (operation_id, actor, queue_name, action, message_count,
               status, reason, created_at)
            VALUES
              (#{operationId}, #{actor}, #{queueName}, #{action}, #{messageCount},
               #{status}, #{reason}, #{createdAt})
            """)
    int insertAudit(DlqOperationAuditEntity entity);
}
