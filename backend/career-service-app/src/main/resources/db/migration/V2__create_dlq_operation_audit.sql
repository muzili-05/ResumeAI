CREATE TABLE IF NOT EXISTS dlq_operation_audits (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 operation_id CHAR(36) NOT NULL,
 actor VARCHAR(128) NOT NULL,
 queue_name VARCHAR(128) NOT NULL,
 action VARCHAR(20) NOT NULL,
 message_count INT NOT NULL DEFAULT 0,
 status VARCHAR(20) NOT NULL,
 reason VARCHAR(200),
 created_at DATETIME(6) NOT NULL,
 UNIQUE KEY uk_dlq_operation_id (operation_id),
 INDEX idx_dlq_audit_queue_time (queue_name, created_at),
 INDEX idx_dlq_audit_actor_time (actor, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
