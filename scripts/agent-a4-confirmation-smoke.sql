-- 在隔离数据库内验证 A4.3 的 MySQL 8.4 JSON、版本栅栏、Deadline 顺延和三层恢复。
-- 调用方负责先应用 backend/src/main/resources/db/monolith-schema.sql，并在执行后删除库。
START TRANSACTION;

INSERT INTO resumes (
  id, owner_username, original_filename, stored_filename, file_path, status
) VALUES (
  900001, 'a4-smoke', 'resume.pdf', 'a4-smoke.pdf', '/tmp/a4-smoke.pdf', 'PARSED'
);

INSERT INTO ai_jobs (
  id, owner_username, job_type, resume_id, resume_version_time,
  request_hash, prompt_version, model_name, job_description, status,
  retry_count, execution_token
) VALUES (
  900002, 'a4-smoke', 'RESUME_OPTIMIZATION', 900001, '2026-07-30 08:50:00',
  REPEAT('1', 64), 'v1', 'local-smoke', 'Java 后端', 'WAITING_HUMAN',
  0, NULL
);

INSERT INTO agent_runs (
  id, ai_job_id, owner_username, resume_id, resume_version_time,
  goal_type, goal_text, workflow_version, status, checkpoint_step_no,
  total_steps, started_time, version
) VALUES (
  900003, 900002, 'a4-smoke', 900001, '2026-07-30 08:50:00',
  'RESUME_OPTIMIZATION', 'a4 smoke', 'career-fact-human-v4',
  'WAITING_HUMAN', 6, 8, '2026-07-30 08:50:00', 1
);

INSERT INTO agent_steps (
  id, run_id, step_no, step_type, status, output_summary, attempt_count
) VALUES
  (900004, 900003, 2, 'PLAN', 'SUCCEEDED', 'plan', 1),
  (900005, 900003, 7, 'FACT_CHECK', 'WAITING_HUMAN', 'waiting', 1);

INSERT INTO agent_artifacts (
  id, run_id, producer_step_id, artifact_type, artifact_version,
  content_json, content_hash
) VALUES
  (
    900006, 900003, 900004, 'EXECUTION_PLAN', 1,
    JSON_OBJECT('planHash', REPEAT('2', 64)), REPEAT('3', 64)
  ),
  (
    900007, 900003, 900005, 'FACT_CHECK_REPORT', 1,
    JSON_OBJECT('passed', FALSE), REPEAT('4', 64)
  );

UPDATE agent_steps
SET output_artifact_id = 900007
WHERE id = 900005;

INSERT INTO agent_run_policies (
  run_id, plan_artifact_id, plan_hash, planner_version, policy_version,
  tool_registry_hash, plan_status, max_steps, max_tool_calls,
  used_tool_calls, max_model_calls, used_model_calls, run_timeout_ms,
  step_timeout_ms, step_max_attempts, deadline_at, trace_revision
) VALUES (
  900003, 900006, REPEAT('2', 64), 'controlled-planner-v1',
  'controlled-policy-v1', REPEAT('5', 64), 'ACCEPTED', 8, 8, 7, 2, 2,
  600000, 45000, 2, '2026-07-30 09:10:00.000000', 0
);

INSERT INTO human_confirmations (
  id, run_id, step_id, assessment_artifact_id, owner_username,
  claim_id, claim_type, claim_index, claim_text, claim_text_sha256,
  reason_code, question, options_json, status, version,
  create_time, update_time
) VALUES (
  900008, 900003, 900005, 900007, 'a4-smoke',
  CONCAT('claim_', REPEAT('a', 64)), 'SUMMARY', 0, '使用 Kafka',
  REPEAT('b', 64), 'NO_SINGLE_EVIDENCE_COVERS_CLAIM', '是否确认？',
  JSON_ARRAY('CONFIRM', 'REMOVE'), 'PENDING', 1,
  '2026-07-30 09:00:00.000000', '2026-07-30 09:00:00.000000'
);

SET @answer_json = JSON_OBJECT(
  'submittedVersion', 1,
  'decision', 'CONFIRM',
  'claimId', CONCAT('claim_', REPEAT('a', 64)),
  'attestedText', '使用 Kafka',
  'attestedTextSha256', REPEAT('b', 64)
);
SET @resume_now = TIMESTAMP('2026-07-30 09:12:00.000000');
SET @wait_started_at = TIMESTAMP('2026-07-30 09:00:00.000000');

UPDATE human_confirmations
SET answer_json = @answer_json,
    status = 'ANSWERED',
    version = version + 1,
    answered_by = 'a4-smoke',
    answered_time = @resume_now,
    update_time = @resume_now
WHERE id = 900008
  AND run_id = 900003
  AND owner_username = 'a4-smoke'
  AND assessment_artifact_id = 900007
  AND status = 'PENDING'
  AND version = 1
  AND answer_json IS NULL
  AND answered_by IS NULL
  AND answered_time IS NULL;

SET @answer_rows = ROW_COUNT();

UPDATE agent_run_policies policy
JOIN agent_runs run ON run.id = policy.run_id
SET policy.deadline_at = TIMESTAMPADD(
      MICROSECOND,
      TIMESTAMPDIFF(MICROSECOND, @wait_started_at, @resume_now),
      policy.deadline_at
    ),
    policy.trace_revision = policy.trace_revision + 1,
    policy.update_time = @resume_now
WHERE policy.run_id = 900003
  AND policy.plan_status = 'ACCEPTED'
  AND policy.deadline_at IS NOT NULL
  AND run.workflow_version = 'career-fact-human-v4'
  AND run.status = 'WAITING_HUMAN'
  AND @wait_started_at <= @resume_now;

SET @deadline_rows = ROW_COUNT();

UPDATE agent_steps
SET status = 'PENDING',
    output_summary = NULL,
    output_artifact_id = NULL,
    execution_token = NULL,
    latency_ms = NULL,
    started_time = NULL,
    finished_time = NULL,
    error_code = NULL,
    error_message = NULL,
    update_time = @resume_now
WHERE id = 900005
  AND run_id = 900003
  AND status = 'WAITING_HUMAN'
  AND execution_token IS NULL
  AND output_artifact_id = 900007;

SET @step_rows = ROW_COUNT();

UPDATE agent_runs
SET status = 'RUNNING',
    error_code = NULL,
    error_message = NULL,
    update_time = @resume_now,
    version = version + 1
WHERE id = 900003
  AND owner_username = 'a4-smoke'
  AND workflow_version = 'career-fact-human-v4'
  AND status = 'WAITING_HUMAN'
  AND checkpoint_step_no = 6;

SET @run_rows = ROW_COUNT();

UPDATE ai_jobs
SET status = 'PENDING',
    execution_token = NULL,
    error_code = NULL,
    error_message = NULL,
    started_time = NULL,
    finished_time = NULL,
    update_time = @resume_now
WHERE id = 900002
  AND owner_username = 'a4-smoke'
  AND status = 'WAITING_HUMAN'
  AND execution_token IS NULL;

SET @job_rows = ROW_COUNT();

SELECT CONCAT_WS(
  '|',
  @answer_rows,
  @deadline_rows,
  @step_rows,
  @run_rows,
  @job_rows,
  confirmation.status,
  confirmation.version,
  JSON_UNQUOTE(JSON_EXTRACT(confirmation.answer_json, '$.decision')),
  step.status,
  run.status,
  job.status,
  DATE_FORMAT(policy.deadline_at, '%Y-%m-%d %H:%i:%s.%f'),
  policy.trace_revision
) AS a4_confirmation_smoke_result
FROM human_confirmations confirmation
JOIN agent_steps step ON step.id = confirmation.step_id
JOIN agent_runs run ON run.id = confirmation.run_id
JOIN ai_jobs job ON job.id = run.ai_job_id
JOIN agent_run_policies policy ON policy.run_id = run.id
WHERE confirmation.id = 900008;

ROLLBACK;
