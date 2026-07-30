#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$BaseUrl = "http://127.0.0.1:18087",
    [string]$PdfPath = "",
    [string]$JarPath = "$PSScriptRoot\..\backend\target\resumeai-app-0.0.1-SNAPSHOT.jar",
    [int]$TimeoutSeconds = 90,
    [int]$StartupTimeoutSeconds = 45,
    [string]$MySqlContainer = "resumeai-mysql"
)

$ErrorActionPreference = "Stop"
. "$PSScriptRoot\agent-smoke-common.ps1"

function Get-SingleMySqlValue {
    param([Parameter(Mandatory = $true)][string]$Sql)

    $rows = @(
        Invoke-AgentSmokeMySql -Sql $Sql -Container $MySqlContainer
    )
    if ($rows.Count -ne 1) {
        throw "验收失败：SQL 预期返回 1 行，实际返回 $($rows.Count) 行"
    }
    return "$($rows[0])"
}

function Get-AgentStepRows {
    param([Parameter(Mandatory = $true)][long]$RunId)

    $sql = @"
SELECT CONCAT_WS(
    '|',
    step_no,
    id,
    status,
    attempt_count,
    COALESCE(output_artifact_id, 0),
    COALESCE(DATE_FORMAT(finished_time, '%Y-%m-%dT%H:%i:%s.%f'), ''),
    COALESCE(execution_token, '')
)
FROM agent_steps
WHERE run_id=$RunId
ORDER BY step_no;
"@
    $rows = @(Invoke-AgentSmokeMySql -Sql $sql -Container $MySqlContainer)
    return @(
        $rows | ForEach-Object {
            $parts = "$_".Split("|")
            if ($parts.Count -ne 7) {
                throw "验收失败：Agent Step 查询结果列数异常"
            }
            [pscustomobject]@{
                StepNo = [int]$parts[0]
                Id = [long]$parts[1]
                Status = $parts[2]
                AttemptCount = [int]$parts[3]
                ArtifactId = [long]$parts[4]
                FinishedTime = $parts[5]
                ExecutionToken = $parts[6]
            }
        }
    )
}

function Get-AgentArtifactRows {
    param([Parameter(Mandatory = $true)][long]$RunId)

    $sql = @"
SELECT CONCAT_WS(
    '|',
    artifact.id,
    step.step_no,
    artifact.producer_step_id,
    artifact.artifact_type,
    artifact.artifact_version,
    artifact.content_hash
)
FROM agent_artifacts artifact
JOIN agent_steps step ON step.id=artifact.producer_step_id
WHERE artifact.run_id=$RunId
  AND step.run_id=$RunId
ORDER BY step.step_no;
"@
    $rows = @(Invoke-AgentSmokeMySql -Sql $sql -Container $MySqlContainer)
    return @(
        $rows | ForEach-Object {
            $parts = "$_".Split("|")
            if ($parts.Count -ne 6) {
                throw "验收失败：Agent Artifact 查询结果列数异常"
            }
            [pscustomobject]@{
                Id = [long]$parts[0]
                StepNo = [int]$parts[1]
                ProducerStepId = [long]$parts[2]
                ArtifactType = $parts[3]
                ArtifactVersion = [int]$parts[4]
                ContentHash = $parts[5]
            }
        }
    )
}

function Get-Sha256 {
    param([Parameter(Mandatory = $true)][string]$Value)

    $bytes = [Text.Encoding]::UTF8.GetBytes($Value)
    $hash = [Security.Cryptography.SHA256]::HashData($bytes)
    return [Convert]::ToHexString($hash).ToLowerInvariant()
}

function Assert-InitialRun {
    param(
        [Parameter(Mandatory = $true)][long]$RunId,
        [Parameter(Mandatory = $true)][string]$Token
    )

    $response = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "GET" `
        -Path "/api/agent-runs/$RunId" -Token $Token
    $steps = @($response.data.steps)
    Assert-AgentSmoke (
        $response.data.status -eq "CREATED" -and
        [int]$response.data.checkpointStepNo -eq 0 -and
        [int]$response.data.totalSteps -eq 7
    ) "Run $RunId 初始状态为 CREATED 且检查点为 0/7"
    Assert-AgentSmoke (
        $steps.Count -eq 7 -and
        @($steps | Where-Object { "$($_.status)" -eq "PENDING" }).Count -eq 7
    ) "Run $RunId 初始七个步骤均为 PENDING"
}

function Assert-FinalRun {
    param(
        [Parameter(Mandatory = $true)][long]$JobId,
        [Parameter(Mandatory = $true)][long]$RunId,
        [Parameter(Mandatory = $true)][string]$Token,
        [Parameter(Mandatory = $true)][string]$Scenario
    )

    $job = Wait-AgentSmokeJobTerminal -BaseUrl $testBaseUrl -JobId $JobId `
        -Token $Token -TimeoutSeconds $TimeoutSeconds
    Assert-AgentSmoke ($job.status -eq "SUCCEEDED") `
        "$Scenario 的 AI Job 最终成功"

    $runResponse = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "GET" `
        -Path "/api/agent-runs/$RunId" -Token $Token
    $steps = @($runResponse.data.steps)
    Assert-AgentSmoke (
        $runResponse.data.status -eq "SUCCEEDED" -and
        [int]$runResponse.data.checkpointStepNo -eq 7 -and
        [int]$runResponse.data.totalSteps -eq 7
    ) "$Scenario 的 Run 最终成功且检查点为 7/7"
    Assert-AgentSmoke (
        $steps.Count -eq 7 -and
        @($steps | Where-Object { "$($_.status)" -eq "SUCCEEDED" }).Count -eq 7
    ) "$Scenario 的七个步骤最终全部成功"
    return $runResponse.data
}

if ($TimeoutSeconds -lt 10 -or $StartupTimeoutSeconds -lt 10) {
    throw "TimeoutSeconds 和 StartupTimeoutSeconds 不能小于 10"
}

Assert-AgentSmokeCommand -Name "java"
Assert-AgentSmokeCommand -Name "docker"
Assert-AgentSmokeContainerRunning -Container $MySqlContainer
Assert-AgentSmokeContainerRunning -Container "resumeai-rabbitmq"

$resolvedPdf = Resolve-AgentSmokePdf -PdfPath $PdfPath
if (-not (Test-Path -LiteralPath $JarPath -PathType Leaf)) {
    throw "找不到后端 JAR，请先执行 mvn.cmd package：$JarPath"
}
$resolvedJar = (Resolve-Path -LiteralPath $JarPath).Path
$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$endpoint = Resolve-AgentSmokeEndpoint -BaseUrl $BaseUrl
$testBaseUrl = $endpoint.BaseUrl
$testPort = [int]$endpoint.Port
$logDirectory = "$PSScriptRoot\..\tmp\agent-a1-checkpoint-smoke"

$application = $null
$allLogFiles = [Collections.Generic.List[string]]::new()
$enabledLogFiles = @()
$jwtSecret = New-AgentSmokeJwtSecret
$token = ""
$password = "A1!" + [Guid]::NewGuid().ToString("N")
$recoveryCanary = "A1_RECOVERY_JD_" + [Guid]::NewGuid().ToString("N")
$retryCanary = "A1_RETRY_JD_" + [Guid]::NewGuid().ToString("N")
$cancelCanary = "A1_CANCEL_JD_" + [Guid]::NewGuid().ToString("N")
$recoveryJd = "$recoveryCanary Java 后端高并发、MySQL、Redis、RabbitMQ 与稳定性治理。"
$retryJd = "$retryCanary Java 后端微服务、Spring Boot、缓存与故障恢复。"
$cancelJd = "$cancelCanary Java 后端任务取消、并发控制与资源释放。"
$resumeFragments = @()
$resumeId = 0L
$recoveryJobId = 0L
$recoveryRunId = 0L
$retryJobId = 0L
$retryRunId = 0L
$cancelJobId = 0L
$cancelRunId = 0L

try {
    # 先让应用真实执行幂等建表，再检查 A1 schema，而不是只检查 SQL 文本。
    $application = Start-AgentSmokeApplication -Name "runtime-disabled-create" `
        -JarPath $resolvedJar -BackendPath $backendPath `
        -BaseUrl $testBaseUrl -Port $testPort `
        -LogDirectory $logDirectory -JwtSecret $jwtSecret `
        -RuntimeEnabled $false -StartupTimeoutSeconds $StartupTimeoutSeconds `
        -StaleAfterMs 600000
    $allLogFiles.Add($application.StandardOutput)
    $allLogFiles.Add($application.StandardError)
    Assert-AgentSmoke $true `
        "临时应用以 AGENT_RUNTIME_ENABLED=false 启动"

    $tableCount = [int](Get-SingleMySqlValue -Sql @"
SELECT COUNT(*)
FROM information_schema.tables
WHERE table_schema=DATABASE()
  AND table_name IN ('agent_runs','agent_steps','agent_artifacts')
  AND engine='InnoDB';
"@)
    Assert-AgentSmoke ($tableCount -eq 3) `
        "A1 三张持久化表均存在且使用 InnoDB"

    $runColumnCount = [int](Get-SingleMySqlValue -Sql @"
SELECT COUNT(*)
FROM information_schema.columns
WHERE table_schema=DATABASE()
  AND table_name='agent_runs'
  AND column_name IN (
    'ai_job_id','owner_username','resume_id','workflow_version','status',
    'checkpoint_step_no','total_steps','final_artifact_id','version'
  );
"@)
    Assert-AgentSmoke ($runColumnCount -eq 9) `
        "agent_runs 包含归属、版本、状态和检查点关键列"

    $stepColumnCount = [int](Get-SingleMySqlValue -Sql @"
SELECT COUNT(*)
FROM information_schema.columns
WHERE table_schema=DATABASE()
  AND table_name='agent_steps'
  AND column_name IN (
    'run_id','step_no','step_type','status','output_artifact_id',
    'attempt_count','execution_token','started_time','finished_time'
  );
"@)
    Assert-AgentSmoke ($stepColumnCount -eq 9) `
        "agent_steps 包含顺序、租约、次数和 Artifact 关键列"

    $artifactColumnCount = [int](Get-SingleMySqlValue -Sql @"
SELECT COUNT(*)
FROM information_schema.columns
WHERE table_schema=DATABASE()
  AND table_name='agent_artifacts'
  AND column_name IN (
    'run_id','producer_step_id','artifact_type','artifact_version',
    'content_json','content_hash'
  );
"@)
    Assert-AgentSmoke ($artifactColumnCount -eq 6) `
        "agent_artifacts 包含生产步骤、版本、JSON 与 SHA-256 关键列"

    $foreignKeyCount = [int](Get-SingleMySqlValue -Sql @"
SELECT COUNT(DISTINCT constraint_name)
FROM information_schema.referential_constraints
WHERE constraint_schema=DATABASE()
  AND constraint_name IN (
    'fk_agent_run_job','fk_agent_step_run',
    'fk_agent_artifact_run','fk_agent_artifact_step'
  );
"@)
    Assert-AgentSmoke ($foreignKeyCount -eq 4) `
        "Agent Run、Step、Artifact 的四个外键均已生效"

    $uniqueIndexCount = [int](Get-SingleMySqlValue -Sql @"
SELECT COUNT(DISTINCT index_name)
FROM information_schema.statistics
WHERE table_schema=DATABASE()
  AND non_unique=0
  AND index_name IN (
    'uk_agent_run_job','uk_agent_run_step','uk_agent_run_artifact'
  );
"@)
    Assert-AgentSmoke ($uniqueIndexCount -eq 3) `
        "Job-Run、Run-Step 与 Run-Artifact 唯一约束均已生效"

    $suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $username = "a1_recover_$suffix"
    $registered = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $username
            password = $password
            email = "$username@example.com"
        }
    $token = "$($registered.data.token)"
    Assert-AgentSmoke (
        $registered.success -and -not [string]::IsNullOrWhiteSpace($token)
    ) "恢复演练用户注册成功（JWT 值未输出）"

    $upload = Invoke-RestMethod -Method "POST" `
        -Uri "$testBaseUrl/api/resumes/upload" `
        -Headers @{ Authorization = "Bearer $token" } `
        -Form @{ file = Get-Item -LiteralPath $resolvedPdf } `
        -TimeoutSec 20 -ErrorAction Stop
    $resumeId = [long]$upload.data.id
    Assert-AgentSmoke ($upload.success -and $resumeId -gt 0) `
        "恢复演练 PDF 上传成功"
    $null = Wait-AgentSmokeResumeParsed -BaseUrl $testBaseUrl `
        -ResumeId $resumeId -Token $token -TimeoutSeconds $TimeoutSeconds
    Assert-AgentSmoke $true "恢复演练简历异步解析完成"
    $resumeFragments = @(
        Get-AgentSmokeResumeFragments -ResumeId $resumeId `
            -Container $MySqlContainer
    )
    Assert-AgentSmoke ($resumeFragments.Count -gt 0) `
        "已生成内存态简历日志扫描片段（值未输出）"

    $recoveryCreated = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl `
        -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $token -Body @{ jobDescription = $recoveryJd }
    $recoveryJobId = [long]$recoveryCreated.data.id
    $recoveryRunId = [long]$recoveryCreated.data.agentRunId

    $retryCreated = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl `
        -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $token -Body @{ jobDescription = $retryJd }
    $retryJobId = [long]$retryCreated.data.id
    $retryRunId = [long]$retryCreated.data.agentRunId

    $cancelCreated = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl `
        -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $token -Body @{ jobDescription = $cancelJd }
    $cancelJobId = [long]$cancelCreated.data.id
    $cancelRunId = [long]$cancelCreated.data.agentRunId
    Assert-AgentSmoke (
        $recoveryJobId -gt 0 -and $recoveryRunId -gt 0 -and
        $retryJobId -gt 0 -and $retryRunId -gt 0 -and
        $cancelJobId -gt 0 -and $cancelRunId -gt 0 -and
        $recoveryJobId -ne $retryJobId -and
        $recoveryJobId -ne $cancelJobId -and
        $retryJobId -ne $cancelJobId -and
        $recoveryRunId -ne $retryRunId -and
        $recoveryRunId -ne $cancelRunId -and
        $retryRunId -ne $cancelRunId
    ) "不同 JD 创建三个独立 Job/Run"
    Assert-InitialRun -RunId $recoveryRunId -Token $token
    Assert-InitialRun -RunId $retryRunId -Token $token
    Assert-InitialRun -RunId $cancelRunId -Token $token

    $cancelled = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/agent-runs/$cancelRunId/cancel" -Token $token
    $cancelledSteps = @($cancelled.data.steps)
    Assert-AgentSmoke (
        $cancelled.data.status -eq "CANCELLED" -and
        [int]$cancelled.data.checkpointStepNo -eq 0 -and
        $cancelledSteps.Count -eq 7 -and
        @(
            $cancelledSteps |
                Where-Object { "$($_.status)" -eq "CANCELLED" }
        ).Count -eq 7
    ) "Runtime=false 时取消 Run 会原子取消七个未完成步骤"
    $cancelledJob = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "GET" `
        -Path "/api/ai-jobs/$cancelJobId" -Token $token
    Assert-AgentSmoke ($cancelledJob.data.status -eq "CANCELLED") `
        "取消 Run 同时将外层 AI Job 标记为 CANCELLED"
    $cancelledAgain = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/agent-runs/$cancelRunId/cancel" -Token $token
    Assert-AgentSmoke ($cancelledAgain.data.status -eq "CANCELLED") `
        "重复取消同一 Run 保持幂等"

    Stop-AgentSmokeApplication -OwnedProcess $application
    $application = $null
    Assert-AgentSmoke $true `
        "Runtime=false 创建阶段进程已按登记 PID 和端口停止"

    # 无应用进程存活时，按本次 Run/Job/Step 的精确 ID 和前置状态构造恢复现场。
    $recoveryStepRows = @(Get-AgentStepRows -RunId $recoveryRunId)
    $retryStepRows = @(Get-AgentStepRows -RunId $retryRunId)
    Assert-AgentSmoke (
        $recoveryStepRows.Count -eq 7 -and $retryStepRows.Count -eq 7
    ) "SQL 注入前两个 Run 均恰好有七个步骤"
    $recoveryStepOneRows = @(
        $recoveryStepRows | Where-Object { [int]$_.StepNo -eq 1 }
    )
    $recoveryStepTwoRows = @(
        $recoveryStepRows | Where-Object { [int]$_.StepNo -eq 2 }
    )
    $retryStepOneRows = @(
        $retryStepRows | Where-Object { [int]$_.StepNo -eq 1 }
    )
    $retryStepTwoRows = @(
        $retryStepRows | Where-Object { [int]$_.StepNo -eq 2 }
    )
    Assert-AgentSmoke (
        $recoveryStepOneRows.Count -eq 1 -and
        $recoveryStepTwoRows.Count -eq 1 -and
        $retryStepOneRows.Count -eq 1 -and
        $retryStepTwoRows.Count -eq 1
    ) "步骤 1/2 均通过脚本块筛选且结果已标量化"

    $recoveryStepOneId = [long]$recoveryStepOneRows[0].Id
    $recoveryStepTwoId = [long]$recoveryStepTwoRows[0].Id
    $retryStepOneId = [long]$retryStepOneRows[0].Id
    $retryStepTwoId = [long]$retryStepTwoRows[0].Id
    $recoveryJson = '{"probe":"checkpoint-recovery","valid":true}'
    $retryJson = '{"probe":"failed-step-retry","valid":true}'
    $recoveryHash = Get-Sha256 -Value $recoveryJson
    $retryHash = Get-Sha256 -Value $retryJson
    $recoveryLease = [Guid]::NewGuid().ToString()

    $recoveryInjectSql = @"
START TRANSACTION;
INSERT INTO agent_artifacts (
    run_id, producer_step_id, artifact_type, artifact_version,
    content_json, content_hash, create_time
) VALUES (
    $recoveryRunId, $recoveryStepOneId, 'GOAL_VALIDATION', 1,
    '$recoveryJson', '$recoveryHash', DATE_SUB(NOW(), INTERVAL 2 MINUTE)
);
SET @recovery_artifact_id=LAST_INSERT_ID();
UPDATE agent_steps
SET status='SUCCEEDED',
    output_summary='checkpoint recovery probe',
    output_artifact_id=@recovery_artifact_id,
    attempt_count=1,
    execution_token=NULL,
    started_time=DATE_SUB(NOW(), INTERVAL 2 MINUTE),
    finished_time=DATE_SUB(NOW(), INTERVAL 119 SECOND),
    latency_ms=1000,
    error_code=NULL,
    error_message=NULL,
    update_time=DATE_SUB(NOW(), INTERVAL 119 SECOND)
WHERE id=$recoveryStepOneId
  AND run_id=$recoveryRunId
  AND step_no=1
  AND status='PENDING'
  AND attempt_count=0;
UPDATE agent_steps
SET status='RUNNING',
    attempt_count=1,
    execution_token='$recoveryLease',
    started_time=DATE_SUB(NOW(), INTERVAL 10 SECOND),
    finished_time=NULL,
    latency_ms=NULL,
    error_code=NULL,
    error_message=NULL,
    update_time=DATE_SUB(NOW(), INTERVAL 10 SECOND)
WHERE id=$recoveryStepTwoId
  AND run_id=$recoveryRunId
  AND step_no=2
  AND status='PENDING'
  AND attempt_count=0;
UPDATE agent_runs
SET status='RUNNING',
    checkpoint_step_no=1,
    final_artifact_id=NULL,
    started_time=DATE_SUB(NOW(), INTERVAL 2 MINUTE),
    finished_time=NULL,
    error_code=NULL,
    error_message=NULL,
    update_time=DATE_SUB(NOW(), INTERVAL 10 SECOND),
    version=version+1
WHERE id=$recoveryRunId
  AND ai_job_id=$recoveryJobId
  AND status='CREATED'
  AND checkpoint_step_no=0;
UPDATE ai_jobs
SET status='RUNNING',
    result_json=NULL,
    result_source=NULL,
    started_time=DATE_SUB(NOW(), INTERVAL 2 MINUTE),
    finished_time=NULL,
    error_code=NULL,
    error_message=NULL,
    update_time=DATE_SUB(NOW(), INTERVAL 10 SECOND)
WHERE id=$recoveryJobId
  AND status='PENDING';
COMMIT;
"@
    $null = Invoke-AgentSmokeMySql -Sql $recoveryInjectSql `
        -Container $MySqlContainer

    $retryInjectSql = @"
START TRANSACTION;
INSERT INTO agent_artifacts (
    run_id, producer_step_id, artifact_type, artifact_version,
    content_json, content_hash, create_time
) VALUES (
    $retryRunId, $retryStepOneId, 'GOAL_VALIDATION', 1,
    '$retryJson', '$retryHash', DATE_SUB(NOW(), INTERVAL 2 MINUTE)
);
SET @retry_artifact_id=LAST_INSERT_ID();
UPDATE agent_steps
SET status='SUCCEEDED',
    output_summary='retry checkpoint probe',
    output_artifact_id=@retry_artifact_id,
    attempt_count=1,
    execution_token=NULL,
    started_time=DATE_SUB(NOW(), INTERVAL 2 MINUTE),
    finished_time=DATE_SUB(NOW(), INTERVAL 119 SECOND),
    latency_ms=1000,
    error_code=NULL,
    error_message=NULL,
    update_time=DATE_SUB(NOW(), INTERVAL 119 SECOND)
WHERE id=$retryStepOneId
  AND run_id=$retryRunId
  AND step_no=1
  AND status='PENDING'
  AND attempt_count=0;
UPDATE agent_steps
SET status='FAILED',
    attempt_count=1,
    execution_token=NULL,
    started_time=DATE_SUB(NOW(), INTERVAL 10 SECOND),
    finished_time=DATE_SUB(NOW(), INTERVAL 9 SECOND),
    latency_ms=1000,
    error_code='RECOVERY_DRILL',
    error_message='deterministic failed step',
    update_time=DATE_SUB(NOW(), INTERVAL 9 SECOND)
WHERE id=$retryStepTwoId
  AND run_id=$retryRunId
  AND step_no=2
  AND status='PENDING'
  AND attempt_count=0;
UPDATE agent_runs
SET status='FAILED',
    checkpoint_step_no=1,
    final_artifact_id=NULL,
    started_time=DATE_SUB(NOW(), INTERVAL 2 MINUTE),
    finished_time=DATE_SUB(NOW(), INTERVAL 9 SECOND),
    error_code='RECOVERY_DRILL',
    error_message='deterministic failed step',
    update_time=DATE_SUB(NOW(), INTERVAL 9 SECOND),
    version=version+1
WHERE id=$retryRunId
  AND ai_job_id=$retryJobId
  AND status='CREATED'
  AND checkpoint_step_no=0;
UPDATE ai_jobs
SET status='FAILED',
    result_json=NULL,
    result_source=NULL,
    started_time=DATE_SUB(NOW(), INTERVAL 2 MINUTE),
    finished_time=DATE_SUB(NOW(), INTERVAL 9 SECOND),
    error_code='RECOVERY_DRILL',
    error_message='deterministic failed step',
    update_time=DATE_SUB(NOW(), INTERVAL 9 SECOND)
WHERE id=$retryJobId
  AND status='PENDING';
COMMIT;
"@
    $null = Invoke-AgentSmokeMySql -Sql $retryInjectSql `
        -Container $MySqlContainer

    $recoveryInjectedSteps = @(Get-AgentStepRows -RunId $recoveryRunId)
    $recoveryInjectedArtifacts = @(
        Get-AgentArtifactRows -RunId $recoveryRunId
    )
    $recoveryInjectedStepOneRows = @(
        $recoveryInjectedSteps | Where-Object { [int]$_.StepNo -eq 1 }
    )
    $recoveryInjectedStepTwoRows = @(
        $recoveryInjectedSteps | Where-Object { [int]$_.StepNo -eq 2 }
    )
    Assert-AgentSmoke (
        $recoveryInjectedStepOneRows.Count -eq 1 -and
        $recoveryInjectedStepTwoRows.Count -eq 1 -and
        $recoveryInjectedArtifacts.Count -eq 1
    ) "中断现场只有一个成功步骤和一个 Artifact"
    $recoveryInjectedStepOne = $recoveryInjectedStepOneRows[0]
    $recoveryInjectedStepTwo = $recoveryInjectedStepTwoRows[0]
    $recoveryInjectedArtifact = $recoveryInjectedArtifacts[0]
    Assert-AgentSmoke (
        $recoveryInjectedStepOne.Status -eq "SUCCEEDED" -and
        $recoveryInjectedStepOne.AttemptCount -eq 1 -and
        $recoveryInjectedStepTwo.Status -eq "RUNNING" -and
        $recoveryInjectedStepTwo.AttemptCount -eq 1 -and
        -not [string]::IsNullOrWhiteSpace(
            $recoveryInjectedStepTwo.ExecutionToken
        )
    ) "中断现场为 step1 成功、step2 持过期执行令牌运行中"
    $recoveryState = Get-SingleMySqlValue -Sql @"
SELECT CONCAT_WS('|', run.status, run.checkpoint_step_no, job.status)
FROM agent_runs run
JOIN ai_jobs job ON job.id=run.ai_job_id
WHERE run.id=$recoveryRunId AND job.id=$recoveryJobId;
"@
    Assert-AgentSmoke ($recoveryState -eq "RUNNING|1|RUNNING") `
        "中断现场 Run checkpoint=1 且外层 Job 为过期 RUNNING"

    $retryInjectedSteps = @(Get-AgentStepRows -RunId $retryRunId)
    $retryInjectedArtifacts = @(Get-AgentArtifactRows -RunId $retryRunId)
    $retryInjectedStepOneRows = @(
        $retryInjectedSteps | Where-Object { [int]$_.StepNo -eq 1 }
    )
    $retryInjectedStepTwoRows = @(
        $retryInjectedSteps | Where-Object { [int]$_.StepNo -eq 2 }
    )
    Assert-AgentSmoke (
        $retryInjectedStepOneRows.Count -eq 1 -and
        $retryInjectedStepTwoRows.Count -eq 1 -and
        $retryInjectedArtifacts.Count -eq 1
    ) "重试现场只有一个成功步骤和一个 Artifact"
    $retryInjectedStepOne = $retryInjectedStepOneRows[0]
    $retryInjectedStepTwo = $retryInjectedStepTwoRows[0]
    $retryInjectedArtifact = $retryInjectedArtifacts[0]
    Assert-AgentSmoke (
        $retryInjectedStepOne.Status -eq "SUCCEEDED" -and
        $retryInjectedStepTwo.Status -eq "FAILED" -and
        $retryInjectedStepTwo.AttemptCount -eq 1
    ) "重试现场为 step1 成功、step2 失败"

    # 以较大 stale 阈值重启 disabled 实例，只调用正式 retry API，不触发恢复扫描。
    $application = Start-AgentSmokeApplication -Name "runtime-disabled-retry" `
        -JarPath $resolvedJar -BackendPath $backendPath `
        -BaseUrl $testBaseUrl -Port $testPort `
        -LogDirectory $logDirectory -JwtSecret $jwtSecret `
        -RuntimeEnabled $false -StartupTimeoutSeconds $StartupTimeoutSeconds `
        -StaleAfterMs 600000
    $allLogFiles.Add($application.StandardOutput)
    $allLogFiles.Add($application.StandardError)

    $retried = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/ai-jobs/$retryJobId/retry" -Token $token
    Assert-AgentSmoke (
        $retried.data.status -eq "PENDING" -and
        [int]$retried.data.retryCount -eq 1 -and
        [long]$retried.data.agentRunId -eq $retryRunId
    ) "正式 retry API 将失败 Job 重新排队且重试次数加一"

    $retryAfterApi = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl `
        -Method "GET" -Path "/api/agent-runs/$retryRunId" -Token $token
    $retryAfterApiSteps = @($retryAfterApi.data.steps)
    $retryAfterApiStepOneRows = @(
        $retryAfterApiSteps | Where-Object { [int]$_.stepNo -eq 1 }
    )
    $retryAfterApiStepTwoRows = @(
        $retryAfterApiSteps | Where-Object { [int]$_.stepNo -eq 2 }
    )
    Assert-AgentSmoke (
        $retryAfterApi.data.status -eq "RUNNING" -and
        [int]$retryAfterApi.data.checkpointStepNo -eq 1 -and
        $retryAfterApiStepOneRows.Count -eq 1 -and
        "$($retryAfterApiStepOneRows[0].status)" -eq "SUCCEEDED" -and
        [int]$retryAfterApiStepOneRows[0].attemptCount -eq 1 -and
        $retryAfterApiStepTwoRows.Count -eq 1 -and
        "$($retryAfterApiStepTwoRows[0].status)" -eq "PENDING" -and
        [int]$retryAfterApiStepTwoRows[0].attemptCount -eq 1
    ) "retry 只重置唯一 FAILED step2，保留 checkpoint 与 step1"

    $retryAfterApiArtifacts = @(Get-AgentArtifactRows -RunId $retryRunId)
    Assert-AgentSmoke (
        $retryAfterApiArtifacts.Count -eq 1 -and
        $retryAfterApiArtifacts[0].Id -eq $retryInjectedArtifact.Id -and
        $retryAfterApiArtifacts[0].ContentHash -eq
            $retryInjectedArtifact.ContentHash
    ) "retry API 未改写已成功的 step1 Artifact"

    $recoveryStillStale = Get-SingleMySqlValue -Sql @"
SELECT CONCAT_WS('|', run.status, run.checkpoint_step_no, job.status, step.status)
FROM agent_runs run
JOIN ai_jobs job ON job.id=run.ai_job_id
JOIN agent_steps step ON step.run_id=run.id AND step.step_no=2
WHERE run.id=$recoveryRunId AND job.id=$recoveryJobId;
"@
    Assert-AgentSmoke ($recoveryStillStale -eq "RUNNING|1|RUNNING|RUNNING") `
        "disabled 重试实例未提前改写中断恢复现场"

    Stop-AgentSmokeApplication -OwnedProcess $application
    $application = $null
    Assert-AgentSmoke $true `
        "Runtime=false 重试阶段进程已按登记 PID 和端口停止"

    # 开启 Runtime，1 秒阈值会回收外层 Job 与 step2 的过期租约。
    $application = Start-AgentSmokeApplication -Name "runtime-enabled-recover" `
        -JarPath $resolvedJar -BackendPath $backendPath `
        -BaseUrl $testBaseUrl -Port $testPort `
        -LogDirectory $logDirectory -JwtSecret $jwtSecret `
        -RuntimeEnabled $true -StartupTimeoutSeconds $StartupTimeoutSeconds `
        -StaleAfterMs 1000
    $allLogFiles.Add($application.StandardOutput)
    $allLogFiles.Add($application.StandardError)
    $enabledLogFiles = @(
        $application.StandardOutput,
        $application.StandardError
    )

    $null = Assert-FinalRun -JobId $recoveryJobId `
        -RunId $recoveryRunId -Token $token -Scenario "过期租约恢复"
    $null = Assert-FinalRun -JobId $retryJobId `
        -RunId $retryRunId -Token $token -Scenario "失败步骤重试"

    $cancelAfterRestart = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl `
        -Method "GET" -Path "/api/agent-runs/$cancelRunId" -Token $token
    $cancelAfterRestartSteps = @($cancelAfterRestart.data.steps)
    $cancelArtifactCount = [int](Get-SingleMySqlValue -Sql @"
SELECT COUNT(*) FROM agent_artifacts WHERE run_id=$cancelRunId;
"@)
    Assert-AgentSmoke (
        $cancelAfterRestart.data.status -eq "CANCELLED" -and
        [int]$cancelAfterRestart.data.checkpointStepNo -eq 0 -and
        $cancelAfterRestartSteps.Count -eq 7 -and
        @(
            $cancelAfterRestartSteps |
                Where-Object { "$($_.status)" -eq "CANCELLED" }
        ).Count -eq 7 -and
        $cancelArtifactCount -eq 0
    ) "重启扫描不会重新执行已取消 Run，且没有生成 Artifact"

    $recoveryFinalSteps = @(Get-AgentStepRows -RunId $recoveryRunId)
    $recoveryFinalArtifacts = @(Get-AgentArtifactRows -RunId $recoveryRunId)
    $recoveryFinalStepOneRows = @(
        $recoveryFinalSteps | Where-Object { [int]$_.StepNo -eq 1 }
    )
    $recoveryFinalStepTwoRows = @(
        $recoveryFinalSteps | Where-Object { [int]$_.StepNo -eq 2 }
    )
    Assert-AgentSmoke (
        $recoveryFinalStepOneRows.Count -eq 1 -and
        $recoveryFinalStepTwoRows.Count -eq 1
    ) "恢复后 step1/step2 查询均标量化为唯一结果"
    $recoveryFinalStepOne = $recoveryFinalStepOneRows[0]
    $recoveryFinalStepTwo = $recoveryFinalStepTwoRows[0]
    Assert-AgentSmoke (
        $recoveryFinalStepOne.AttemptCount -eq 1 -and
        $recoveryFinalStepOne.FinishedTime -eq
            $recoveryInjectedStepOne.FinishedTime -and
        $recoveryFinalStepOne.ArtifactId -eq
            $recoveryInjectedStepOne.ArtifactId
    ) "恢复没有重跑 step1，attempt/finished/artifact 均保持不变"
    Assert-AgentSmoke ($recoveryFinalStepTwo.AttemptCount -eq 2) `
        "过期 step2 的 attempt 仅从 1 增加到 2"
    $recoveryLaterSteps = @(
        $recoveryFinalSteps | Where-Object { [int]$_.StepNo -ge 3 }
    )
    Assert-AgentSmoke (
        $recoveryLaterSteps.Count -eq 5 -and
        @(
            $recoveryLaterSteps |
                Where-Object { [int]$_.AttemptCount -eq 1 }
        ).Count -eq 5
    ) "恢复后的 step3-step7 均只执行一次"
    Assert-AgentSmoke (
        $recoveryFinalArtifacts.Count -eq 7 -and
        @($recoveryFinalArtifacts.Id | Select-Object -Unique).Count -eq 7 -and
        @(
            $recoveryFinalArtifacts.ArtifactType | Select-Object -Unique
        ).Count -eq 7
    ) "恢复 Run 最终有 7 个无重复 Artifact"
    $recoveryFinalFirstArtifacts = @(
        $recoveryFinalArtifacts |
            Where-Object { [int]$_.StepNo -eq 1 }
    )
    Assert-AgentSmoke (
        $recoveryFinalFirstArtifacts.Count -eq 1 -and
        $recoveryFinalFirstArtifacts[0].Id -eq
            $recoveryInjectedArtifact.Id -and
        $recoveryFinalFirstArtifacts[0].ContentHash -eq
            $recoveryInjectedArtifact.ContentHash
    ) "恢复后 step1 Artifact ID 与哈希保持不变"

    $retryFinalSteps = @(Get-AgentStepRows -RunId $retryRunId)
    $retryFinalArtifacts = @(Get-AgentArtifactRows -RunId $retryRunId)
    $retryFinalStepOneRows = @(
        $retryFinalSteps | Where-Object { [int]$_.StepNo -eq 1 }
    )
    $retryFinalStepTwoRows = @(
        $retryFinalSteps | Where-Object { [int]$_.StepNo -eq 2 }
    )
    Assert-AgentSmoke (
        $retryFinalStepOneRows.Count -eq 1 -and
        $retryFinalStepTwoRows.Count -eq 1 -and
        $retryFinalStepOneRows[0].AttemptCount -eq 1 -and
        $retryFinalStepOneRows[0].FinishedTime -eq
            $retryInjectedStepOne.FinishedTime -and
        $retryFinalStepTwoRows[0].AttemptCount -eq 2
    ) "失败重试没有重跑 step1，step2 attempt 从 1 增加到 2"
    Assert-AgentSmoke (
        $retryFinalArtifacts.Count -eq 7 -and
        @($retryFinalArtifacts.Id | Select-Object -Unique).Count -eq 7 -and
        @($retryFinalArtifacts.ArtifactType | Select-Object -Unique).Count -eq 7
    ) "重试 Run 最终有 7 个无重复 Artifact"
    $retryFinalFirstArtifacts = @(
        $retryFinalArtifacts | Where-Object { [int]$_.StepNo -eq 1 }
    )
    Assert-AgentSmoke (
        $retryFinalFirstArtifacts.Count -eq 1 -and
        $retryFinalFirstArtifacts[0].Id -eq $retryInjectedArtifact.Id -and
        $retryFinalFirstArtifacts[0].ContentHash -eq
            $retryInjectedArtifact.ContentHash
    ) "失败重试后 step1 Artifact ID 与哈希保持不变"

    $recoveryArtifactApi = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl `
        -Method "GET" `
        -Path "/api/agent-runs/$recoveryRunId/artifacts/$($recoveryInjectedArtifact.Id)" `
        -Token $token
    $retryArtifactApi = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl `
        -Method "GET" `
        -Path "/api/agent-runs/$retryRunId/artifacts/$($retryInjectedArtifact.Id)" `
        -Token $token
    Assert-AgentSmoke (
        "$($recoveryArtifactApi.data.contentHash)" -eq
            $recoveryInjectedArtifact.ContentHash -and
        "$($retryArtifactApi.data.contentHash)" -eq
            $retryInjectedArtifact.ContentHash
    ) "恢复与重试保留的 step1 Artifact 均通过 API SHA-256 校验"

    Stop-AgentSmokeApplication -OwnedProcess $application
    $application = $null

    $enabledLogContent = (
        $enabledLogFiles |
            ForEach-Object { Get-Content -LiteralPath $_ -Raw }
    ) -join "`n"
    Assert-AgentSmoke (
        $enabledLogContent.Contains(
            "event=agent_steps_stale_recovered runId=$recoveryRunId",
            [StringComparison]::Ordinal
        )
    ) "启用后的日志记录了目标 Run 的过期 step 租约恢复事件"

    $sensitiveValues = @(
        $jwtSecret,
        $token,
        $password,
        $recoveryJd,
        $retryJd,
        $cancelJd,
        $recoveryCanary,
        $retryCanary,
        $cancelCanary
    ) + $resumeFragments
    Assert-AgentSmokeLogsSafe -LogFiles @($allLogFiles) `
        -SensitiveValues $sensitiveValues

    [pscustomobject]@{
        Result = "PASSED"
        ResumeId = $resumeId
        RecoveryJobId = $recoveryJobId
        RecoveryRunId = $recoveryRunId
        RecoveryStep1Attempts = $recoveryFinalStepOne.AttemptCount
        RecoveryStep2Attempts = $recoveryFinalStepTwo.AttemptCount
        RetryJobId = $retryJobId
        RetryRunId = $retryRunId
        RetryStep1Attempts = $retryFinalStepOneRows[0].AttemptCount
        RetryStep2Attempts = $retryFinalStepTwoRows[0].AttemptCount
        CancelJobId = $cancelJobId
        CancelRunId = $cancelRunId
        CancelStatus = $cancelAfterRestart.data.status
        FinalCheckpoint = "7/7"
    } | Format-List
} finally {
    if ($null -ne $application) {
        Stop-AgentSmokeApplication -OwnedProcess $application
    }
}
