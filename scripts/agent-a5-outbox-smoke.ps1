#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$JarPath =
        "$PSScriptRoot\..\backend\target\resumeai-app-0.0.1-SNAPSHOT.jar",
    [int]$BadAppPort = 18091,
    [int]$GoodAppPort = 18092,
    [int]$UnavailableRabbitPort = 5679,
    [int]$TimeoutSeconds = 60
)

$ErrorActionPreference = "Stop"
. "$PSScriptRoot\agent-smoke-common.ps1"

$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$logDirectory = "$PSScriptRoot\..\tmp\agent-a5-outbox-smoke"
$badProcess = $null
$goodProcess = $null
$badLogs = @()
$jwtSecret = New-AgentSmokeJwtSecret
$suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$queue = "career.agent.a5.smoke.$suffix"
$exchange = "career.agent.a5.exchange.$suffix"
$deadQueue = "career.agent.a5.dead.$suffix"
$deadExchange = "career.agent.a5.dlx.$suffix"
$routingKey = "agent.a5.ready.$suffix"
$deadRoutingKey = "agent.a5.dead.$suffix"
$username = "agent_a5_$suffix"
$password = "Smoke123!"
$jobDescription = "A5 reliable dispatch smoke $suffix"
$resumeText = "Java Spring Boot MySQL RabbitMQ evidence $suffix"

function Get-AgentOutboxState {
    param([long]$JobId)

    $sql = @"
SELECT CONCAT_WS(
  '|',
  j.status,
  r.status,
  r.version,
  o.status,
  o.attempt_count,
  IF(o.sent_time IS NULL, 0, 1),
  JSON_LENGTH(JSON_KEYS(o.payload_json)),
  JSON_UNQUOTE(JSON_EXTRACT(o.payload_json, '$.jobId')),
  JSON_UNQUOTE(JSON_EXTRACT(o.payload_json, '$.runId')),
  JSON_UNQUOTE(JSON_EXTRACT(o.payload_json, '$.runVersion'))
)
FROM ai_jobs j
JOIN agent_runs r ON r.ai_job_id = j.id
JOIN outbox_events o
  ON o.aggregate_type = 'AGENT_RUN'
 AND o.aggregate_id = r.id
 AND o.event_type = 'AGENT_JOB_READY'
WHERE j.id = $JobId;
"@
    $rows = @(Invoke-AgentSmokeMySql -Sql $sql)
    if ($rows.Count -eq 0) {
        return ""
    }
    if ($rows.Count -ne 1) {
        throw "验收失败：Job $JobId 对应的 Agent Outbox 记录不是唯一一条"
    }
    return $rows[0]
}

function Get-AgentOutboxCount {
    param([long]$JobId)

    $sql = @"
SELECT COUNT(*)
FROM outbox_events o
JOIN agent_runs r ON r.id = o.aggregate_id
WHERE r.ai_job_id = $JobId
  AND o.aggregate_type = 'AGENT_RUN'
  AND o.event_type = 'AGENT_JOB_READY';
"@
    $rows = @(Invoke-AgentSmokeMySql -Sql $sql)
    return [int]$rows[0]
}

function Get-AgentBundleState {
    param([long]$JobId)

    $sql = @"
SELECT CONCAT_WS(
  '|',
  r.total_steps,
  (SELECT COUNT(*) FROM agent_steps s WHERE s.run_id = r.id),
  (SELECT COUNT(*) FROM outbox_events o
   WHERE o.aggregate_id = r.id
     AND o.aggregate_type = 'AGENT_RUN'
     AND o.event_type = 'AGENT_JOB_READY')
)
FROM agent_runs r
WHERE r.ai_job_id = $JobId;
"@
    $rows = @(Invoke-AgentSmokeMySql -Sql $sql)
    if ($rows.Count -ne 1) {
        throw "验收失败：Job $JobId 的 Run 不是唯一一条"
    }
    return $rows[0]
}

function Get-AgentTargetMessageCount {
    param(
        [long]$JobId,
        [long]$RunId
    )

    $credentials = [Convert]::ToBase64String(
        [Text.Encoding]::ASCII.GetBytes("resumeai:resumeai_dev")
    )
    $encodedQueue = [Uri]::EscapeDataString($queue)
    $messages = @(
        Invoke-RestMethod -Method "POST" `
            -Uri "http://localhost:15672/api/queues/%2F/$encodedQueue/get" `
            -Headers @{ Authorization = "Basic $credentials" } `
            -ContentType "application/json" `
            -Body (@{
                count = 100
                ackmode = "ack_requeue_false"
                encoding = "auto"
                truncate = 50000
            } | ConvertTo-Json -Compress)
    )
    $targetCount = 0
    foreach ($item in $messages) {
        try {
            $payload = "$($item.payload)" | ConvertFrom-Json
            if ([long]$payload.jobId -eq $JobId -and
                [long]$payload.runId -eq $RunId) {
                $targetCount++
            }
        } catch {
            continue
        }
    }
    return [pscustomobject]@{
        Total = $messages.Count
        Target = $targetCount
    }
}

function Remove-SmokeRabbitResource {
    param(
        [ValidateSet("queue", "exchange")][string]$Type,
        [string]$Name
    )

    try {
        & docker exec resumeai-rabbitmq rabbitmqadmin `
            --username resumeai --password resumeai_dev `
            delete $Type --name $Name --idempotently `
            --non-interactive 2>$null | Out-Null
    } catch {
        Write-Warning "未能清理本次验收资源 $Type/$Name"
    }
}

Assert-AgentSmokeCommand -Name "java"
Assert-AgentSmokeCommand -Name "docker"
Assert-AgentSmokeContainerRunning -Container "resumeai-mysql"
Assert-AgentSmokeContainerRunning -Container "resumeai-rabbitmq"
Assert-AgentSmoke (Test-Path -LiteralPath $JarPath -PathType Leaf) `
    "A5.1 后端 JAR 已构建"
Assert-AgentSmokePortFree -Port $BadAppPort
Assert-AgentSmokePortFree -Port $GoodAppPort
Assert-AgentSmokePortFree -Port $UnavailableRabbitPort

$topologyArguments = @(
    "--career.agent.dispatch.mode=OUTBOX",
    "--career.agent.dispatch.exchange=$exchange",
    "--career.agent.dispatch.queue=$queue",
    "--career.agent.dispatch.routing-key=$routingKey",
    "--career.agent.dispatch.dead-letter-exchange=$deadExchange",
    "--career.agent.dispatch.dead-letter-queue=$deadQueue",
    "--career.agent.dispatch.dead-letter-routing-key=$deadRoutingKey",
    "--outbox.initial-backoff-ms=300",
    "--outbox.max-backoff-ms=1000",
    "--outbox.max-attempts=20"
)

try {
    $badProcess = Start-AgentSmokeApplication `
        -Name "a5-broker-down" -JarPath $JarPath `
        -BackendPath $backendPath `
        -BaseUrl "http://localhost:$BadAppPort" -Port $BadAppPort `
        -LogDirectory $logDirectory -JwtSecret $jwtSecret `
        -RuntimeEnabled $false -StartupTimeoutSeconds 30 `
        -WorkflowVersion "career-fact-human-v4" `
        -AdditionalApplicationArguments (
            $topologyArguments + "--spring.rabbitmq.port=$UnavailableRabbitPort"
        )
    Assert-AgentSmoke $true `
        "OUTBOX 模式在 RabbitMQ 不可用时仍能启动 API"

    $register = Invoke-AgentSmokeApi `
        -BaseUrl "http://localhost:$BadAppPort" -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $username
            password = $password
            email = "$username@example.com"
        }
    $token = "$($register.data.token)"
    Assert-AgentSmoke (-not [string]::IsNullOrWhiteSpace($token)) `
        "验收账号创建成功"

    $resumeRows = @(Invoke-AgentSmokeMySql -Sql @"
INSERT INTO resumes (
  owner_username, original_filename, stored_filename, file_path,
  original_text, parsed_profile, status, create_time, update_time
) VALUES (
  '$username', 'a5-smoke.pdf', 'a5-smoke-$suffix.pdf',
  'smoke/a5-smoke-$suffix.pdf', '$resumeText', JSON_OBJECT(),
  'PARSED', NOW(), NOW()
);
SELECT LAST_INSERT_ID();
"@)
    $resumeId = [long]$resumeRows[0]
    Assert-AgentSmoke ($resumeId -gt 0) "已准备隔离的 PARSED 简历事实"

    $create = Invoke-AgentSmokeApi `
        -BaseUrl "http://localhost:$BadAppPort" -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $token -Body @{ jobDescription = $jobDescription }
    $jobId = [long]$create.data.id
    $runId = [long]$create.data.agentRunId
    Assert-AgentSmoke (
        $jobId -gt 0 -and $runId -gt 0 -and
        $create.data.status -eq "PENDING" -and
        (Get-AgentBundleState -JobId $jobId) -eq "8|2|1"
    ) "Job、Run、两个控制 Step 与 Outbox 在同一 API 事务创建"

    $deadline = (Get-Date).AddSeconds(15)
    do {
        Start-Sleep -Milliseconds 300
        $downState = Get-AgentOutboxState -JobId $jobId
    } while (
        $downState -notmatch "^PENDING\|CREATED\|0\|PENDING\|[1-9]" -and
        (Get-Date) -lt $deadline
    )
    Assert-AgentSmoke (
        $downState -match (
            "^PENDING\|CREATED\|0\|PENDING\|[1-9][0-9]*\|0\|6\|" +
            "$jobId\|$runId\|0$"
        )
    ) "Broker 故障时事件保留并退避重试：$downState"

    $duplicate = Invoke-AgentSmokeApi `
        -BaseUrl "http://localhost:$BadAppPort" -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $token -Body @{ jobDescription = $jobDescription }
    Assert-AgentSmoke (
        [long]$duplicate.data.id -eq $jobId -and
        (Get-AgentOutboxCount -JobId $jobId) -eq 1
    ) "重复请求复用同一 Job/Run 且 Outbox 仅一条"

    $badLogs = @(
        $badProcess.StandardOutput,
        $badProcess.StandardError
    )
    Stop-AgentSmokeApplication -OwnedProcess $badProcess
    $badProcess = $null

    $goodProcess = Start-AgentSmokeApplication `
        -Name "a5-broker-recovered" -JarPath $JarPath `
        -BackendPath $backendPath `
        -BaseUrl "http://localhost:$GoodAppPort" -Port $GoodAppPort `
        -LogDirectory $logDirectory -JwtSecret $jwtSecret `
        -RuntimeEnabled $false -StartupTimeoutSeconds 30 `
        -WorkflowVersion "career-fact-human-v4" `
        -AdditionalApplicationArguments $topologyArguments

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        Start-Sleep -Milliseconds 300
        $recoveredState = Get-AgentOutboxState -JobId $jobId
    } while (
        $recoveredState -notmatch "\|SENT\|" -and
        (Get-Date) -lt $deadline
    )
    Assert-AgentSmoke (
        $recoveredState -match (
            "^PENDING\|CREATED\|0\|SENT\|[1-9][0-9]*\|1\|6\|" +
            "$jobId\|$runId\|0$"
        )
    ) "应用重启且 Broker 恢复后原事件自动变为 SENT：$recoveredState"
    $messageCounts = Get-AgentTargetMessageCount `
        -JobId $jobId -RunId $runId
    Assert-AgentSmoke ($messageCounts.Target -eq 1) `
        "Agent 专用持久化队列收到且仅收到一条当前 Job/Run 消息"

    Assert-AgentSmokeLogsSafe `
        -LogFiles @(
            $badLogs[0],
            $badLogs[1],
            $goodProcess.StandardOutput,
            $goodProcess.StandardError
        ) -SensitiveValues @(
            $token,
            $password,
            $jobDescription,
            $resumeText
        )

    [pscustomobject]@{
        Result = "PASSED"
        JobId = $jobId
        RunId = $runId
        BrokerDownState = $downState
        RecoveredState = $recoveredState
        QueueMessages = $messageCounts.Target
        QueueTotalDrained = $messageCounts.Total
    } | Format-List
} finally {
    Stop-AgentSmokeApplication -OwnedProcess $badProcess
    Stop-AgentSmokeApplication -OwnedProcess $goodProcess
    Remove-SmokeRabbitResource -Type "queue" -Name $queue
    Remove-SmokeRabbitResource -Type "queue" -Name $deadQueue
    Remove-SmokeRabbitResource -Type "exchange" -Name $exchange
    Remove-SmokeRabbitResource -Type "exchange" -Name $deadExchange
}
