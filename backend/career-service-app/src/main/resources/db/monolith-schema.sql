CREATE TABLE IF NOT EXISTS users (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 username VARCHAR(64) NOT NULL UNIQUE,
 password VARCHAR(255) NOT NULL,
 email VARCHAR(128),
 nickname VARCHAR(32) NULL,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @has_password_hash = (
 SELECT COUNT(*) FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'password_hash'
);
SET @has_password = (
 SELECT COUNT(*) FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'password'
);
SET @migrate_password = IF(
 @has_password_hash > 0 AND @has_password = 0,
 'ALTER TABLE users CHANGE COLUMN password_hash password VARCHAR(255) NOT NULL',
 'SELECT 1'
);
PREPARE migrate_password_statement FROM @migrate_password;
EXECUTE migrate_password_statement;
DEALLOCATE PREPARE migrate_password_statement;

SET @has_user_nickname = (
 SELECT COUNT(*) FROM information_schema.columns
 WHERE table_schema = DATABASE() AND table_name = 'users' AND column_name = 'nickname'
);
SET @add_user_nickname = IF(
 @has_user_nickname = 0,
 'ALTER TABLE users ADD COLUMN nickname VARCHAR(32) NULL AFTER email',
 'SELECT 1'
);
PREPARE add_user_nickname_statement FROM @add_user_nickname;
EXECUTE add_user_nickname_statement;
DEALLOCATE PREPARE add_user_nickname_statement;

CREATE TABLE IF NOT EXISTS resumes (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 owner_username VARCHAR(64) NOT NULL,
 original_filename VARCHAR(255) NOT NULL,
 stored_filename VARCHAR(255) NOT NULL UNIQUE,
 file_path VARCHAR(500) NOT NULL,
 original_text LONGTEXT,
 parsed_profile JSON,
 status VARCHAR(32) NOT NULL,
 error_message VARCHAR(500),
 score DECIMAL(5,2),
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 INDEX idx_resumes_owner_created (owner_username, create_time, id),
 INDEX idx_resumes_owner_status_created (owner_username, status, create_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS interview_sessions (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 owner_username VARCHAR(64) NOT NULL,
 resume_id BIGINT NOT NULL,
 job_description TEXT NOT NULL,
 status VARCHAR(32) NOT NULL,
 current_question TEXT,
 overall_score DECIMAL(5,1),
 summary TEXT,
 started_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 finished_at DATETIME,
 INDEX idx_sessions_owner_started (owner_username, started_at, id),
 INDEX idx_sessions_resume (resume_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS interview_turns (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 session_id BIGINT NOT NULL,
 turn_no INT NOT NULL,
 question TEXT NOT NULL,
 answer TEXT NOT NULL,
 score INT NOT NULL,
 feedback TEXT,
 strengths JSON,
 improvements JSON,
 evaluation_source VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN',
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_turn_session FOREIGN KEY (session_id) REFERENCES interview_sessions(id) ON DELETE CASCADE,
 UNIQUE KEY uk_session_turn (session_id, turn_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @has_interview_evaluation_source = (
 SELECT COUNT(*)
 FROM information_schema.columns
 WHERE table_schema = DATABASE()
   AND table_name = 'interview_turns'
   AND column_name = 'evaluation_source'
);
SET @add_interview_evaluation_source = IF(
 @has_interview_evaluation_source = 0,
 'ALTER TABLE interview_turns ADD COLUMN evaluation_source VARCHAR(32) NOT NULL DEFAULT ''UNKNOWN'' AFTER improvements',
 'SELECT 1'
);
PREPARE add_interview_evaluation_source_stmt FROM @add_interview_evaluation_source;
EXECUTE add_interview_evaluation_source_stmt;
DEALLOCATE PREPARE add_interview_evaluation_source_stmt;

CREATE TABLE IF NOT EXISTS ai_jobs (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 owner_username VARCHAR(64) NOT NULL,
 job_type VARCHAR(32) NOT NULL,
 resume_id BIGINT NOT NULL,
 resume_version_time DATETIME NOT NULL,
 request_hash CHAR(64) NOT NULL,
 prompt_version VARCHAR(32) NOT NULL,
 model_name VARCHAR(64) NOT NULL,
 job_description TEXT NOT NULL,
 status VARCHAR(20) NOT NULL,
 result_json JSON,
 result_source VARCHAR(64),
 error_code VARCHAR(64),
 error_message VARCHAR(500),
 retry_count INT NOT NULL DEFAULT 0,
 execution_token CHAR(36),
 latency_ms BIGINT,
 started_time DATETIME,
 finished_time DATETIME,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uk_ai_job_request (owner_username, job_type, request_hash),
 INDEX idx_ai_jobs_dispatch (status, update_time, id),
 INDEX idx_ai_jobs_owner_created (owner_username, create_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @has_ai_job_execution_token = (
 SELECT COUNT(*)
 FROM information_schema.columns
 WHERE table_schema = DATABASE()
   AND table_name = 'ai_jobs'
   AND column_name = 'execution_token'
);
SET @add_ai_job_execution_token = IF(
 @has_ai_job_execution_token = 0,
 'ALTER TABLE ai_jobs ADD COLUMN execution_token CHAR(36) NULL AFTER retry_count',
 'SELECT 1'
);
PREPARE add_ai_job_execution_token_statement
 FROM @add_ai_job_execution_token;
EXECUTE add_ai_job_execution_token_statement;
DEALLOCATE PREPARE add_ai_job_execution_token_statement;

-- A4 会保留“事实门禁来源/底层分析来源”的组合审计值，不能截断来源标签。
SET @ai_job_result_source_size = (
 SELECT character_maximum_length
 FROM information_schema.columns
 WHERE table_schema = DATABASE()
   AND table_name = 'ai_jobs'
   AND column_name = 'result_source'
);
SET @widen_ai_job_result_source = IF(
 @ai_job_result_source_size IS NOT NULL
   AND @ai_job_result_source_size < 64,
 'ALTER TABLE ai_jobs MODIFY COLUMN result_source VARCHAR(64) NULL',
 'SELECT 1'
);
PREPARE widen_ai_job_result_source_statement
 FROM @widen_ai_job_result_source;
EXECUTE widen_ai_job_result_source_statement;
DEALLOCATE PREPARE widen_ai_job_result_source_statement;

CREATE TABLE IF NOT EXISTS agent_runs (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 ai_job_id BIGINT NOT NULL,
 owner_username VARCHAR(64) NOT NULL,
 resume_id BIGINT NOT NULL,
 resume_version_time DATETIME NOT NULL,
 goal_type VARCHAR(40) NOT NULL,
 goal_text VARCHAR(500) NOT NULL,
 workflow_version VARCHAR(32) NOT NULL,
 status VARCHAR(24) NOT NULL,
 checkpoint_step_no INT NOT NULL DEFAULT 0,
 total_steps INT NOT NULL,
 final_artifact_id BIGINT,
 error_code VARCHAR(64),
 error_message VARCHAR(500),
 started_time DATETIME,
 finished_time DATETIME,
 dispatch_version INT NOT NULL DEFAULT 0,
 version INT NOT NULL DEFAULT 0,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_agent_run_job FOREIGN KEY (ai_job_id) REFERENCES ai_jobs(id) ON DELETE CASCADE,
 UNIQUE KEY uk_agent_run_job (ai_job_id),
 INDEX idx_agent_run_owner_created (owner_username, create_time, id),
 INDEX idx_agent_run_recovery (status, update_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_run_inputs (
 run_id BIGINT PRIMARY KEY,
 resume_content_version VARCHAR(67) NOT NULL,
 resume_text_sha256 CHAR(64) NOT NULL,
 jd_content_version VARCHAR(68) NOT NULL,
 jd_text_sha256 CHAR(64) NOT NULL,
 extraction_version VARCHAR(32) NOT NULL,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_agent_run_input_run
   FOREIGN KEY (run_id) REFERENCES agent_runs(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_steps (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 run_id BIGINT NOT NULL,
 step_no INT NOT NULL,
 step_type VARCHAR(48) NOT NULL,
 status VARCHAR(24) NOT NULL,
 input_summary VARCHAR(1000),
 output_summary VARCHAR(2000),
 output_artifact_id BIGINT,
 attempt_count INT NOT NULL DEFAULT 0,
 execution_token CHAR(36),
 started_time DATETIME(6),
 finished_time DATETIME(6),
 latency_ms BIGINT,
 error_code VARCHAR(64),
 error_message VARCHAR(500),
 create_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 update_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_agent_step_run FOREIGN KEY (run_id) REFERENCES agent_runs(id) ON DELETE CASCADE,
 UNIQUE KEY uk_agent_run_step (run_id, step_no),
 INDEX idx_agent_step_recovery (status, update_time, id),
 INDEX idx_agent_step_run_status (run_id, status, step_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @agent_step_time_precision = (
 SELECT COALESCE(MIN(datetime_precision), 0)
 FROM information_schema.columns
 WHERE table_schema = DATABASE()
   AND table_name = 'agent_steps'
   AND column_name IN (
     'started_time',
     'finished_time',
     'create_time',
     'update_time'
   )
);
SET @migrate_agent_step_time_precision = IF(
 @agent_step_time_precision < 6,
 'ALTER TABLE agent_steps
    MODIFY COLUMN started_time DATETIME(6),
    MODIFY COLUMN finished_time DATETIME(6),
    MODIFY COLUMN create_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    MODIFY COLUMN update_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)',
 'SELECT 1'
);
PREPARE migrate_agent_step_time_statement
 FROM @migrate_agent_step_time_precision;
EXECUTE migrate_agent_step_time_statement;
DEALLOCATE PREPARE migrate_agent_step_time_statement;

CREATE TABLE IF NOT EXISTS agent_artifacts (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 run_id BIGINT NOT NULL,
 producer_step_id BIGINT NOT NULL,
 artifact_type VARCHAR(48) NOT NULL,
 artifact_version INT NOT NULL,
 content_json JSON NOT NULL,
 content_hash CHAR(64) NOT NULL,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_agent_artifact_run FOREIGN KEY (run_id) REFERENCES agent_runs(id) ON DELETE CASCADE,
 CONSTRAINT fk_agent_artifact_step FOREIGN KEY (producer_step_id) REFERENCES agent_steps(id),
 UNIQUE KEY uk_agent_run_artifact (run_id, artifact_type, artifact_version),
 INDEX idx_agent_artifact_step (producer_step_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @has_agent_run_dispatch_version = (
 SELECT COUNT(*)
 FROM information_schema.columns
 WHERE table_schema = DATABASE()
   AND table_name = 'agent_runs'
   AND column_name = 'dispatch_version'
);
SET @add_agent_run_dispatch_version = IF(
 @has_agent_run_dispatch_version = 0,
    'ALTER TABLE agent_runs ADD COLUMN dispatch_version INT NOT NULL DEFAULT 0 AFTER finished_time',
 'SELECT 1'
);
PREPARE add_agent_run_dispatch_version_statement
 FROM @add_agent_run_dispatch_version;
EXECUTE add_agent_run_dispatch_version_statement;
DEALLOCATE PREPARE add_agent_run_dispatch_version_statement;

CREATE TABLE IF NOT EXISTS human_confirmations (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 run_id BIGINT NOT NULL,
 step_id BIGINT NOT NULL,
 assessment_artifact_id BIGINT NOT NULL,
 owner_username VARCHAR(64) NOT NULL,
 claim_id VARCHAR(70) NOT NULL,
 claim_type VARCHAR(24) NOT NULL,
 claim_index INT NOT NULL,
 claim_text VARCHAR(5000) NOT NULL,
 claim_text_sha256 CHAR(64) NOT NULL,
 reason_code VARCHAR(80) NOT NULL,
 question VARCHAR(500) NOT NULL,
 options_json JSON NOT NULL,
 answer_json JSON,
 status VARCHAR(24) NOT NULL,
 version INT NOT NULL DEFAULT 1,
 answered_by VARCHAR(64),
 answered_time DATETIME(6),
 create_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 update_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_human_confirmation_run
   FOREIGN KEY (run_id) REFERENCES agent_runs(id) ON DELETE CASCADE,
 CONSTRAINT fk_human_confirmation_step
   FOREIGN KEY (step_id) REFERENCES agent_steps(id) ON DELETE CASCADE,
 CONSTRAINT fk_human_confirmation_artifact
   FOREIGN KEY (assessment_artifact_id)
   REFERENCES agent_artifacts(id) ON DELETE RESTRICT,
 CONSTRAINT chk_human_confirmation_status
   CHECK (status IN ('PENDING', 'ANSWERED', 'CANCELLED')),
 CONSTRAINT chk_human_confirmation_position
   CHECK (claim_index >= 0 AND version > 0),
 CONSTRAINT chk_human_confirmation_answer
   CHECK (
     (
       status = 'PENDING'
       AND answer_json IS NULL
       AND answered_by IS NULL
       AND answered_time IS NULL
     )
     OR
     (
       status = 'ANSWERED'
       AND answer_json IS NOT NULL
       AND answered_by IS NOT NULL
       AND answered_time IS NOT NULL
     )
     OR status = 'CANCELLED'
   ),
 UNIQUE KEY uk_human_confirmation_claim (run_id, claim_id),
 INDEX idx_human_confirmation_owner_status (
   owner_username,
   status,
   run_id,
   id
 ),
 INDEX idx_human_confirmation_step (run_id, step_id, status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS resume_evidence (
 evidence_id VARCHAR(67) PRIMARY KEY,
 owner_username VARCHAR(64) NOT NULL,
 resume_id BIGINT NOT NULL,
 resume_content_version VARCHAR(67) NOT NULL,
 source_text VARCHAR(1000) NOT NULL,
 source_text_sha256 CHAR(64) NOT NULL,
 source_start_offset INT NOT NULL,
 source_end_offset INT NOT NULL,
 source_line_start INT NOT NULL,
 source_line_end INT NOT NULL,
 source_page INT,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CONSTRAINT fk_resume_evidence_resume
   FOREIGN KEY (resume_id) REFERENCES resumes(id) ON DELETE CASCADE,
 CONSTRAINT chk_resume_evidence_offsets
   CHECK (source_start_offset >= 0 AND source_end_offset > source_start_offset),
 CONSTRAINT chk_resume_evidence_lines
   CHECK (source_line_start > 0 AND source_line_end >= source_line_start),
 CONSTRAINT chk_resume_evidence_page
   CHECK (source_page IS NULL OR source_page > 0),
 UNIQUE KEY uk_resume_evidence_anchor (
   resume_id,
   resume_content_version,
   source_start_offset,
   source_end_offset
 ),
 INDEX idx_resume_evidence_owner_version (
   owner_username,
   resume_id,
   resume_content_version
 )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_run_policies (
 run_id BIGINT PRIMARY KEY,
 plan_artifact_id BIGINT,
 plan_hash CHAR(64),
 planner_version VARCHAR(32) NOT NULL,
 policy_version VARCHAR(32) NOT NULL,
 tool_registry_hash CHAR(64) NOT NULL,
 plan_status VARCHAR(24) NOT NULL,
 rejection_code VARCHAR(64),
 max_steps INT NOT NULL,
 max_tool_calls INT NOT NULL,
 used_tool_calls INT NOT NULL DEFAULT 0,
 max_model_calls INT NOT NULL,
 used_model_calls INT NOT NULL DEFAULT 0,
 run_timeout_ms BIGINT NOT NULL,
 step_timeout_ms BIGINT NOT NULL,
 step_max_attempts INT NOT NULL,
 deadline_at DATETIME(6) NOT NULL,
 trace_revision BIGINT NOT NULL DEFAULT 0,
 create_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 update_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_agent_run_policy_run
   FOREIGN KEY (run_id) REFERENCES agent_runs(id) ON DELETE CASCADE,
 CONSTRAINT fk_agent_run_policy_plan_artifact
   FOREIGN KEY (plan_artifact_id) REFERENCES agent_artifacts(id) ON DELETE RESTRICT,
 CONSTRAINT chk_agent_run_policy_status
   CHECK (plan_status IN ('PENDING', 'ACCEPTED', 'REJECTED')),
 CONSTRAINT chk_agent_run_policy_state
   CHECK (
     (
       plan_status = 'PENDING'
       AND plan_artifact_id IS NULL
       AND plan_hash IS NULL
       AND rejection_code IS NULL
     )
     OR
     (
       plan_status = 'ACCEPTED'
       AND plan_artifact_id IS NOT NULL
       AND plan_hash IS NOT NULL
       AND rejection_code IS NULL
     )
     OR
     (
       plan_status = 'REJECTED'
       AND plan_artifact_id IS NULL
       AND rejection_code IS NOT NULL
     )
   ),
 CONSTRAINT chk_agent_run_policy_budgets
   CHECK (
     max_steps > 0
     AND max_tool_calls >= 0
     AND used_tool_calls >= 0
     AND used_tool_calls <= max_tool_calls
     AND max_model_calls >= 0
     AND used_model_calls >= 0
     AND used_model_calls <= max_model_calls
     AND run_timeout_ms > 0
     AND step_timeout_ms > 0
     AND step_max_attempts > 0
     AND trace_revision >= 0
   ),
 UNIQUE KEY uk_agent_run_policy_artifact (plan_artifact_id),
 INDEX idx_agent_run_policy_dispatch (plan_status, deadline_at, run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_step_policies (
 step_id BIGINT PRIMARY KEY,
 run_id BIGINT NOT NULL,
 node_id VARCHAR(80) NOT NULL,
 artifact_type VARCHAR(48) NOT NULL,
 tool_name VARCHAR(64) NOT NULL,
 tool_version VARCHAR(32) NOT NULL,
 input_schema VARCHAR(96) NOT NULL,
 output_schema VARCHAR(96) NOT NULL,
 schema_version VARCHAR(32) NOT NULL,
 execution_kind VARCHAR(24) NOT NULL,
 timeout_ms BIGINT NOT NULL,
 max_attempts INT NOT NULL,
 model_call_cost INT NOT NULL DEFAULT 0,
 failure_policy VARCHAR(32) NOT NULL,
 next_retry_time DATETIME(6),
 lease_expires_time DATETIME(6),
 create_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 update_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_agent_step_policy_step
   FOREIGN KEY (step_id) REFERENCES agent_steps(id) ON DELETE CASCADE,
 CONSTRAINT fk_agent_step_policy_run
   FOREIGN KEY (run_id) REFERENCES agent_runs(id) ON DELETE CASCADE,
 CONSTRAINT chk_agent_step_policy_limits
   CHECK (
     timeout_ms > 0
     AND max_attempts > 0
     AND model_call_cost >= 0
   ),
 CONSTRAINT chk_agent_step_policy_execution
   CHECK (
     (execution_kind = 'MODEL' AND model_call_cost > 0)
     OR (execution_kind = 'DETERMINISTIC' AND model_call_cost = 0)
   ),
 CONSTRAINT chk_agent_step_policy_failure
   CHECK (failure_policy = 'RETRY_THEN_FAIL'),
 UNIQUE KEY uk_agent_step_policy_node (run_id, node_id),
 INDEX idx_agent_step_policy_run (run_id, step_id),
 INDEX idx_agent_step_policy_retry (
   run_id,
   next_retry_time,
   lease_expires_time,
   step_id
 )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_step_dependencies (
 run_id BIGINT NOT NULL,
 step_id BIGINT NOT NULL,
 depends_on_step_id BIGINT NOT NULL,
 create_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_agent_step_dependency_run
   FOREIGN KEY (run_id) REFERENCES agent_runs(id) ON DELETE CASCADE,
 CONSTRAINT fk_agent_step_dependency_step
   FOREIGN KEY (step_id) REFERENCES agent_step_policies(step_id) ON DELETE CASCADE,
 CONSTRAINT fk_agent_step_dependency_predecessor
   FOREIGN KEY (depends_on_step_id)
   REFERENCES agent_step_policies(step_id) ON DELETE CASCADE,
 CONSTRAINT chk_agent_step_dependency_not_self
   CHECK (step_id <> depends_on_step_id),
 PRIMARY KEY (step_id, depends_on_step_id),
 INDEX idx_agent_step_dependency_run (
   run_id,
   step_id,
   depends_on_step_id
 )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS tool_calls (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 run_id BIGINT NOT NULL,
 step_id BIGINT NOT NULL,
 attempt_no INT NOT NULL,
 call_no INT NOT NULL,
 execution_token CHAR(36) NOT NULL,
 tool_name VARCHAR(64) NOT NULL,
 tool_version VARCHAR(32) NOT NULL,
 input_schema VARCHAR(96) NOT NULL,
 output_schema VARCHAR(96) NOT NULL,
 schema_version VARCHAR(32) NOT NULL,
 status VARCHAR(24) NOT NULL,
 input_hash CHAR(64) NOT NULL,
 output_hash CHAR(64),
 request_summary_json JSON NOT NULL,
 result_artifact_id BIGINT,
 model_call_cost INT NOT NULL DEFAULT 0,
 result_source VARCHAR(24),
 latency_ms BIGINT,
 error_code VARCHAR(64),
 retryable BOOLEAN NOT NULL DEFAULT FALSE,
 started_at DATETIME(6) NOT NULL,
 deadline_at DATETIME(6) NOT NULL,
 finished_at DATETIME(6),
 create_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 update_time DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_tool_call_run
   FOREIGN KEY (run_id) REFERENCES agent_runs(id) ON DELETE CASCADE,
 CONSTRAINT fk_tool_call_step
   FOREIGN KEY (step_id) REFERENCES agent_step_policies(step_id) ON DELETE CASCADE,
 CONSTRAINT fk_tool_call_result_artifact
   FOREIGN KEY (result_artifact_id)
   REFERENCES agent_artifacts(id) ON DELETE RESTRICT,
 CONSTRAINT chk_tool_call_position
   CHECK (attempt_no > 0 AND call_no > 0),
 CONSTRAINT chk_tool_call_status
   CHECK (
     status IN (
       'RUNNING',
       'SUCCEEDED',
       'FAILED',
       'TIMED_OUT',
       'SUPERSEDED',
       'CANCELLED',
       'REJECTED'
     )
   ),
 CONSTRAINT chk_tool_call_cost
   CHECK (model_call_cost >= 0),
 CONSTRAINT chk_tool_call_latency
   CHECK (latency_ms IS NULL OR latency_ms >= 0),
 CONSTRAINT chk_tool_call_deadline
   CHECK (deadline_at >= started_at),
 CONSTRAINT chk_tool_call_state
   CHECK (
     (
       status = 'RUNNING'
       AND output_hash IS NULL
       AND result_artifact_id IS NULL
       AND result_source IS NULL
       AND latency_ms IS NULL
       AND error_code IS NULL
       AND retryable = FALSE
       AND finished_at IS NULL
     )
     OR
     (
       status = 'SUCCEEDED'
       AND output_hash IS NOT NULL
       AND result_artifact_id IS NOT NULL
       AND latency_ms IS NOT NULL
       AND error_code IS NULL
       AND retryable = FALSE
       AND finished_at IS NOT NULL
     )
     OR
     (
       status IN ('FAILED', 'TIMED_OUT', 'REJECTED')
       AND output_hash IS NULL
       AND result_artifact_id IS NULL
       AND result_source IS NULL
       AND latency_ms IS NOT NULL
       AND error_code IS NOT NULL
       AND finished_at IS NOT NULL
     )
     OR
     (
       status = 'SUPERSEDED'
       AND output_hash IS NULL
       AND result_artifact_id IS NULL
       AND result_source IS NULL
       AND error_code IS NOT NULL
       AND finished_at IS NOT NULL
     )
     OR
     (
       status = 'CANCELLED'
       AND output_hash IS NULL
       AND result_artifact_id IS NULL
       AND result_source IS NULL
       AND error_code IS NULL
       AND retryable = FALSE
       AND finished_at IS NOT NULL
     )
   ),
 UNIQUE KEY uk_tool_call_attempt (step_id, attempt_no, call_no),
 UNIQUE KEY uk_tool_call_artifact (result_artifact_id),
 INDEX idx_tool_call_trace (
   run_id,
   step_id,
   attempt_no,
   call_no
 ),
 INDEX idx_tool_call_fence (
   step_id,
   execution_token,
   status,
   id
 ),
 INDEX idx_tool_call_recovery (
   run_id,
   status,
   update_time,
   id
 )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS outbox_events (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 event_id CHAR(36) NOT NULL,
 aggregate_type VARCHAR(64) NOT NULL,
 aggregate_id BIGINT NOT NULL,
 event_type VARCHAR(64) NOT NULL,
 payload_json JSON NOT NULL,
 status VARCHAR(20) NOT NULL,
 attempt_count INT NOT NULL DEFAULT 0,
 next_attempt_time DATETIME NOT NULL,
 claim_token CHAR(36),
 claimed_time DATETIME,
 sent_time DATETIME,
 last_error VARCHAR(500),
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uk_outbox_event_id (event_id),
 INDEX idx_outbox_dispatch (status, next_attempt_time, id),
 INDEX idx_outbox_claim (claim_token)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS agent_message_consumptions (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 event_id CHAR(36) NOT NULL,
 consumer_name VARCHAR(64) NOT NULL,
 job_id BIGINT NOT NULL,
 run_id BIGINT NOT NULL,
 run_version INT NOT NULL,
 status VARCHAR(20) NOT NULL,
 delivery_count INT NOT NULL DEFAULT 1,
 last_error VARCHAR(500),
 first_delivery_time DATETIME(6) NOT NULL,
 last_delivery_time DATETIME(6) NOT NULL,
 succeeded_time DATETIME(6),
 UNIQUE KEY uk_agent_message_consumer (event_id, consumer_name),
 INDEX idx_agent_message_status_delivery (
   status,
   last_delivery_time,
   id
 )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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

-- 用户上传的知识库文档：只存提取出的文字，向量在 Qdrant；id 自增，按 id 倒序就是按上传时间倒序。
CREATE TABLE IF NOT EXISTS knowledge_documents (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 owner_username VARCHAR(64) NOT NULL,
 filename VARCHAR(255) NOT NULL,
 file_size BIGINT NOT NULL,
 content MEDIUMTEXT NOT NULL,
 status VARCHAR(16) NOT NULL,
 chunk_count INT NOT NULL DEFAULT 0,
 error_message VARCHAR(255),
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 INDEX idx_knowledge_documents_owner (owner_username, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
