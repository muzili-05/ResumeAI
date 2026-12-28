-- 投递记录主表：列表按“我的投递，从新到旧”分页，索引顺序与查询条件和排序一致，id 用来固定同一时间的先后。
CREATE TABLE IF NOT EXISTS job_applications (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 owner_username VARCHAR(64) NOT NULL,
 company VARCHAR(100) NOT NULL,
 job_title VARCHAR(100) NOT NULL,
 applied_time DATETIME NOT NULL,
 status VARCHAR(16) NOT NULL,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 INDEX idx_job_applications_owner_applied (owner_username, applied_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 状态历史表：每次成功变更记一行，新增投递不记。
CREATE TABLE IF NOT EXISTS job_application_status_history (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 application_id BIGINT NOT NULL,
 from_status VARCHAR(16) NOT NULL,
 to_status VARCHAR(16) NOT NULL,
 change_time DATETIME NOT NULL,
 CONSTRAINT fk_status_history_application
   FOREIGN KEY (application_id) REFERENCES job_applications(id) ON DELETE CASCADE,
 INDEX idx_status_history_application (application_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
