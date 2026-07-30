#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$BaseUrl = "http://127.0.0.1:18090",
    [string]$JarPath =
        "$PSScriptRoot\..\backend\target\resumeai-app-0.0.1-SNAPSHOT.jar",
    [int]$TimeoutSeconds = 30,
    [int]$StartupTimeoutSeconds = 60,
    [string]$MySqlContainer = "resumeai-mysql"
)

$ErrorActionPreference = "Stop"
. "$PSScriptRoot\agent-smoke-common.ps1"

if ($TimeoutSeconds -lt 10 -or $StartupTimeoutSeconds -lt 10) {
    throw "TimeoutSeconds 和 StartupTimeoutSeconds 不能小于 10"
}

Assert-AgentSmokeCommand -Name "java"
Assert-AgentSmokeCommand -Name "docker"
Assert-AgentSmokeContainerRunning -Container $MySqlContainer

if (-not (Test-Path -LiteralPath $JarPath -PathType Leaf)) {
    throw "找不到后端 JAR，请先执行 mvn package：$JarPath"
}

$endpoint = Resolve-AgentSmokeEndpoint -BaseUrl $BaseUrl
$resolvedJar = (Resolve-Path -LiteralPath $JarPath).Path
$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$logDirectory = "$PSScriptRoot\..\tmp\agent-a3-deadline-smoke"
$jwtSecret = New-AgentSmokeJwtSecret
$application = $null
$jobId = 0L
$runId = 0L
$stepId = 0L
$jobToken = [Guid]::NewGuid().ToString()
$stepToken = [Guid]::NewGuid().ToString()
$requestHash = (
    [Guid]::NewGuid().ToString("N") +
    [Guid]::NewGuid().ToString("N")
)

try {
    $application = Start-AgentSmokeApplication `
        -Name "a3-deadline-enforcer" `
        -JarPath $resolvedJar `
        -BackendPath $backendPath `
        -BaseUrl $endpoint.BaseUrl `
        -Port ([int]$endpoint.Port) `
        -LogDirectory $logDirectory `
        -JwtSecret $jwtSecret `
        -RuntimeEnabled $false `
        -StartupTimeoutSeconds $StartupTimeoutSeconds `
        -StaleAfterMs 1000 `
        -WorkflowVersion "career-controlled-v3" `
        -PlannerVersion "controlled-planner-v1" `
        -PolicyVersion "controlled-policy-v1" `
        -MaxSteps 8 `
        -MaxToolCalls 8 `
        -MaxModelCalls 2
    Assert-AgentSmoke $true `
        "硬截止验收应用以 200ms 扫描周期和关闭 Worker 的模式启动"

    $created = @(
        Invoke-AgentSmokeMySql -Container $MySqlContainer -Sql @"
START TRANSACTION;
SET @resume_id=(
  SELECT id FROM resumes
  WHERE status='PARSED'
  ORDER BY id DESC
  LIMIT 1
);
SET @owner=(
  SELECT owner_username FROM resumes WHERE id=@resume_id
);
INSERT INTO ai_jobs (
  owner_username, job_type, resume_id, resume_version_time,
  request_hash, prompt_version, model_name, job_description,
  status, retry_count, execution_token, started_time,
  create_time, update_time
) VALUES (
  @owner, 'RESUME_OPTIMIZATION', @resume_id, CURRENT_TIMESTAMP,
  '$requestHash', 'resume-optimize-v1', 'deadline-smoke',
  'A3 deadline enforcer smoke input',
  'RUNNING', 0, '$jobToken', CURRENT_TIMESTAMP,
  CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
);
SET @job_id=LAST_INSERT_ID();
INSERT INTO agent_runs (
  ai_job_id, owner_username, resume_id, resume_version_time,
  goal_type, goal_text, workflow_version, status,
  checkpoint_step_no, total_steps, started_time,
  create_time, update_time
) VALUES (
  @job_id, @owner, @resume_id, CURRENT_TIMESTAMP,
  'RESUME_OPTIMIZATION', 'deadline smoke',
  'career-controlled-v3', 'RUNNING',
  0, 2, CURRENT_TIMESTAMP,
  CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
);
SET @run_id=LAST_INSERT_ID();
INSERT INTO agent_run_policies (
  run_id, planner_version, policy_version, tool_registry_hash,
  plan_status, max_steps, max_tool_calls, used_tool_calls,
  max_model_calls, used_model_calls, run_timeout_ms,
  step_timeout_ms, step_max_attempts, deadline_at,
  trace_revision, create_time, update_time
) VALUES (
  @run_id, 'controlled-planner-v1', 'controlled-policy-v1',
  REPEAT('a', 64), 'PENDING',
  8, 8, 1, 2, 0, 600000, 45000, 2,
  DATE_SUB(CURRENT_TIMESTAMP(6), INTERVAL 1 SECOND),
  0, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
);
INSERT INTO agent_steps (
  run_id, step_no, step_type, status, input_summary,
  attempt_count, execution_token, started_time,
  create_time, update_time
) VALUES (
  @run_id, 1, 'VALIDATE_GOAL', 'RUNNING', 'deadline smoke',
  1, '$stepToken', CURRENT_TIMESTAMP(6),
  CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
);
SET @step_id=LAST_INSERT_ID();
INSERT INTO agent_step_policies (
  step_id, run_id, node_id, artifact_type,
  tool_name, tool_version, input_schema, output_schema,
  schema_version, execution_kind, timeout_ms, max_attempts,
  model_call_cost, failure_policy, lease_expires_time,
  create_time, update_time
) VALUES (
  @step_id, @run_id, 'deadline-smoke-node', 'GOAL_VALIDATION',
  'deadline-smoke-tool', '1.0.0',
  'deadline.smoke.input', 'deadline.smoke.output',
  '1.0.0', 'DETERMINISTIC', 45000, 2,
  0, 'RETRY_THEN_FAIL',
  DATE_ADD(CURRENT_TIMESTAMP(6), INTERVAL 30 SECOND),
  CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
);
INSERT INTO tool_calls (
  run_id, step_id, attempt_no, call_no, execution_token,
  tool_name, tool_version, input_schema, output_schema,
  schema_version, status, input_hash, request_summary_json,
  model_call_cost, retryable, started_at, deadline_at,
  create_time, update_time
) VALUES (
  @run_id, @step_id, 1, 1, '$stepToken',
  'deadline-smoke-tool', '1.0.0',
  'deadline.smoke.input', 'deadline.smoke.output',
  '1.0.0', 'RUNNING', REPEAT('b', 64), JSON_OBJECT(),
  0, FALSE, CURRENT_TIMESTAMP(6),
  DATE_ADD(CURRENT_TIMESTAMP(6), INTERVAL 30 SECOND),
  CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
);
INSERT INTO agent_steps (
  run_id, step_no, step_type, status, input_summary,
  attempt_count, create_time, update_time
) VALUES (
  @run_id, 2, 'PLAN', 'PENDING', 'deadline smoke',
  0, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
);
COMMIT;
SELECT @job_id, @run_id, @step_id;
"@
    )
    Assert-AgentSmoke ($created.Count -eq 1) `
        "MySQL 原子创建过期 Run、活动 Job/Step/ToolCall"
    $ids = "$($created[0])" -split "`t"
    $jobId = [long]$ids[0]
    $runId = [long]$ids[1]
    $stepId = [long]$ids[2]
    Assert-AgentSmoke (
        $jobId -gt 0 -and $runId -gt 0 -and $stepId -gt 0
    ) "专项验收获得有效 Job、Run 与 Step ID"

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    $state = @()
    do {
        $state = @(
            Invoke-AgentSmokeMySql -Container $MySqlContainer -Sql @"
SELECT
  job.status,
  IF(job.execution_token IS NULL, 'NULL', 'SET'),
  job.error_code,
  run_record.status,
  run_record.error_code,
  run_record.version,
  (SELECT COUNT(*) FROM agent_steps
   WHERE run_id=$runId AND status='RUNNING'),
  (SELECT COUNT(*) FROM tool_calls
   WHERE run_id=$runId AND status='RUNNING'),
  (SELECT COUNT(*) FROM agent_step_policies
   WHERE run_id=$runId
     AND (lease_expires_time IS NOT NULL
          OR next_retry_time IS NOT NULL))
FROM ai_jobs job
JOIN agent_runs run_record ON run_record.ai_job_id=job.id
WHERE job.id=$jobId AND run_record.id=$runId;
"@
        )
        if ($state.Count -eq 1 -and
            ("$($state[0])" -split "`t")[0] -eq "FAILED") {
            break
        }
        Start-Sleep -Milliseconds 100
    } while ((Get-Date) -lt $deadline)

    Assert-AgentSmoke ($state.Count -eq 1) `
        "MySQL 返回唯一硬截止终态"
    $values = "$($state[0])" -split "`t"
    Assert-AgentSmoke (
        $values[0] -eq "FAILED" -and
        $values[1] -eq "NULL" -and
        $values[2] -eq "AGENT_RUN_DEADLINE_EXCEEDED" -and
        $values[3] -eq "FAILED" -and
        $values[4] -eq "AGENT_RUN_DEADLINE_EXCEEDED" -and
        [int]$values[6] -eq 0 -and
        [int]$values[7] -eq 0 -and
        [int]$values[8] -eq 0
    ) "调度器一次性关闭 Job Token、Run、Step、ToolCall 与租约"

    $terminalVersion = [int]$values[5]
    Start-Sleep -Milliseconds 800
    $secondPass = @(
        Invoke-AgentSmokeMySql -Container $MySqlContainer -Sql @"
SELECT status, version FROM agent_runs WHERE id=$runId;
"@
    )
    $secondValues = "$($secondPass[0])" -split "`t"
    Assert-AgentSmoke (
        $secondValues[0] -eq "FAILED" -and
        [int]$secondValues[1] -eq $terminalVersion
    ) "重复扫描保持幂等，不会反复换代或修改终态"

    [pscustomobject]@{
        Result = "PASSED"
        AiJobId = $jobId
        AgentRunId = $runId
        StepId = $stepId
        ErrorCode = $values[2]
        TerminalVersion = $terminalVersion
    }
} finally {
    if ($null -ne $application) {
        Stop-AgentSmokeApplication -OwnedProcess $application
    }
}
