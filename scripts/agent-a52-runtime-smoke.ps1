#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$JarPath =
        "$PSScriptRoot\..\backend\target\resumeai-app-0.0.1-SNAPSHOT.jar",
    [int]$ApiPort = 18093,
    [int]$TimeoutSeconds = 120
)

$ErrorActionPreference = "Stop"
. "$PSScriptRoot\agent-smoke-common.ps1"

$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$resolvedJar = (Resolve-Path -LiteralPath $JarPath).Path
$shutdownHelper = (
    Resolve-Path "$PSScriptRoot\AgentRuntimeShutdown.java"
).Path
$logDirectory = "$PSScriptRoot\..\tmp\agent-a52-runtime-smoke"
$baseUrl = "http://127.0.0.1:$ApiPort"
$suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$jwtSecret = New-AgentSmokeJwtSecret
$username = "agent_a52_$suffix"
$password = "Smoke123!"
$consumerName = "career-agent-a52-smoke-$suffix"
$exchange = "career.agent.a52.exchange.$suffix"
$queue = "career.agent.a52.queue.$suffix"
$routingKey = "agent.a52.ready.$suffix"
$deadExchange = "career.agent.a52.dlx.$suffix"
$deadQueue = "career.agent.a52.dead.$suffix"
$deadRoutingKey = "agent.a52.dead.$suffix"
$retryExchange = "career.agent.a52.retry.exchange.$suffix"
$retryQueue = "career.agent.a52.retry.queue.$suffix"
$retryRoutingKey = "agent.a52.retry.$suffix"
$api = $null
$runtimes = [Collections.Generic.List[object]]::new()
$allLogs = [Collections.Generic.List[string]]::new()
$token = ""
$resumeText = "Java Spring Boot MySQL Redis RabbitMQ Agent checkpoint $suffix"
$topologyArguments = @(
    "--career.agent.dispatch.mode=OUTBOX",
    "--career.agent.dispatch.consumer-name=$consumerName",
    "--career.agent.dispatch.exchange=$exchange",
    "--career.agent.dispatch.queue=$queue",
    "--career.agent.dispatch.routing-key=$routingKey",
    "--career.agent.dispatch.dead-letter-exchange=$deadExchange",
    "--career.agent.dispatch.dead-letter-queue=$deadQueue",
    "--career.agent.dispatch.dead-letter-routing-key=$deadRoutingKey",
    "--career.agent.dispatch.retry-exchange=$retryExchange",
    "--career.agent.dispatch.retry-queue=$retryQueue",
    "--career.agent.dispatch.retry-routing-key=$retryRoutingKey",
    "--career.agent.dispatch.consumer-retry-delay-ms=1000",
    "--career.agent.dispatch.consumer-max-attempts=30",
    "--career.agent.dispatch.recovery-delay-ms=200",
    "--career.agent.dispatch.consumer-shutdown-timeout-ms=10000",
    "--resume.rabbit.consumer-enabled=false"
)

function Get-SingleValue {
    param([Parameter(Mandatory = $true)][string]$Sql)

    $rows = @(Invoke-AgentSmokeMySql -Sql $Sql)
    if ($rows.Count -ne 1) {
        throw "验收失败：SQL 预期 1 行，实际 $($rows.Count) 行"
    }
    return "$($rows[0])"
}

function Wait-SqlMatch {
    param(
        [Parameter(Mandatory = $true)][string]$Sql,
        [Parameter(Mandatory = $true)][string]$Pattern,
        [Parameter(Mandatory = $true)][string]$Description
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $value = Get-SingleValue -Sql $Sql
        if ($value -match $Pattern) {
            Assert-AgentSmoke $true "$Description：$value"
            return $value
        }
        Start-Sleep -Milliseconds 250
    } while ((Get-Date) -lt $deadline)
    throw "验收失败：$Description，最后状态=$value"
}

function Start-AgentRuntime {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][string]$InstanceId,
        [int]$JobStaleAfterMs = 600000
    )

    New-Item -ItemType Directory -Force -Path $logDirectory | Out-Null
    $stamp = "{0}-{1}" -f (
        Get-Date -Format "yyyyMMddHHmmssfff"
    ), ([Guid]::NewGuid().ToString("N"))
    $stdout = Join-Path $logDirectory "$Name-$stamp.out.log"
    $stderr = Join-Path $logDirectory "$Name-$stamp.err.log"
    $arguments = @(
        "-jar", $resolvedJar,
        "--spring.main.web-application-type=none",
        "--spring.application.admin.enabled=true",
        "--management.health.rabbit.enabled=false",
        "--ai.jobs.stale-after-ms=$JobStaleAfterMs",
        "--outbox.publisher-enabled=false",
        "--career.agent.workflow-version=career-controlled-v3",
        "--career.agent.max-steps=8",
        "--career.agent.dispatch.consumer-enabled=true",
        "--career.agent.dispatch.consumer-instance-id=$InstanceId"
    ) + $topologyArguments
    $process = Start-Process -FilePath "java" -ArgumentList $arguments `
        -Environment @{
            JWT_SECRET = $jwtSecret
            DEEPSEEK_API_KEY = ""
            AGENT_RUNTIME_ENABLED = "true"
        } -WorkingDirectory $backendPath `
        -RedirectStandardOutput $stdout `
        -RedirectStandardError $stderr `
        -WindowStyle Hidden -PassThru
    $owned = [pscustomobject]@{
        Name = $Name
        InstanceId = $InstanceId
        Process = $process
        ProcessId = $process.Id
        StartTimeUtcTicks = $process.StartTime.ToUniversalTime().Ticks
        StandardOutput = $stdout
        StandardError = $stderr
    }
    $runtimes.Add($owned)
    $allLogs.Add($stdout)
    $allLogs.Add($stderr)

    $deadline = (Get-Date).AddSeconds(45)
    do {
        $process.Refresh()
        if ($process.HasExited) {
            $detail = Get-Content -LiteralPath $stdout -Tail 80 |
                Out-String
            throw "Runtime $Name 启动失败，退出码 $($process.ExitCode)：$detail"
        }
        $content = Get-Content -LiteralPath $stdout -Raw `
            -ErrorAction SilentlyContinue
        if ($content -match "Started ResumeAiApplication") {
            Assert-AgentSmoke $true `
                "独立 Runtime $InstanceId 以无 Web 模式启动"
            return $owned
        }
        Start-Sleep -Milliseconds 250
    } while ((Get-Date) -lt $deadline)
    throw "Runtime $Name 未在 45 秒内启动"
}

function Stop-AgentRuntimeGracefully {
    param([AllowNull()][object]$OwnedRuntime)

    if ($null -eq $OwnedRuntime) {
        return
    }
    $actual = Get-Process -Id $OwnedRuntime.ProcessId `
        -ErrorAction SilentlyContinue
    if ($null -eq $actual) {
        return
    }
    if ($actual.StartTime.ToUniversalTime().Ticks -ne
        [long]$OwnedRuntime.StartTimeUtcTicks) {
        throw "Runtime PID 已复用，拒绝停止"
    }
    $shutdownOutput = @(
        & java --add-modules jdk.attach $shutdownHelper `
            "$($OwnedRuntime.ProcessId)" 2>&1
    )
    if ($LASTEXITCODE -ne 0) {
        throw "Runtime 优雅关闭请求失败：$($shutdownOutput -join ' ')"
    }
    if (-not $OwnedRuntime.Process.WaitForExit(15000)) {
        throw "Runtime 未在 listener shutdown timeout 内退出"
    }
    Assert-AgentSmoke $true `
        "Runtime $($OwnedRuntime.InstanceId) 完成 Spring Context 优雅停机"
}

function Stop-AgentRuntimeAbruptly {
    param([AllowNull()][object]$OwnedRuntime)

    if ($null -eq $OwnedRuntime) {
        return
    }
    $actual = Get-Process -Id $OwnedRuntime.ProcessId `
        -ErrorAction SilentlyContinue
    if ($null -ne $actual) {
        Stop-Process -Id $OwnedRuntime.ProcessId
        if (-not $OwnedRuntime.Process.WaitForExit(10000)) {
            throw "崩溃演练 Runtime 未退出"
        }
    }
}

function New-AgentJob {
    param([Parameter(Mandatory = $true)][string]$Description)

    $response = Invoke-AgentSmokeApi -BaseUrl $baseUrl -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $token -Body @{ jobDescription = $Description }
    return [pscustomobject]@{
        JobId = [long]$response.data.id
        RunId = [long]$response.data.agentRunId
        Description = $Description
    }
}

function Wait-AgentJobSucceeded {
    param([Parameter(Mandatory = $true)][object]$Job)

    return Wait-SqlMatch -Sql @"
SELECT CONCAT_WS(
  '|',
  job.status,
  run.status,
  run.checkpoint_step_no,
  run.total_steps,
  (SELECT COUNT(*) FROM agent_artifacts a WHERE a.run_id=run.id)
)
FROM ai_jobs job
JOIN agent_runs run ON run.ai_job_id=job.id
WHERE job.id=$($Job.JobId) AND run.id=$($Job.RunId);
"@ -Pattern "^SUCCEEDED\|SUCCEEDED\|8\|8\|8$" `
        -Description "Job $($Job.JobId) 由 Runtime 执行并持久化 8 个检查点"
}

function Get-OutboxMessage {
    param([Parameter(Mandatory = $true)][long]$RunId)

    $row = Get-SingleValue -Sql @"
SELECT CONCAT(event_id, '|', HEX(CAST(payload_json AS CHAR)))
FROM outbox_events
WHERE aggregate_type='AGENT_RUN'
  AND aggregate_id=$RunId
  AND event_type='AGENT_JOB_READY';
"@
    $parts = $row.Split("|", 2)
    return [pscustomobject]@{
        EventId = $parts[0]
        Payload = [Text.Encoding]::UTF8.GetString(
            [Convert]::FromHexString($parts[1])
        )
    }
}

function Invoke-RabbitPublish {
    param(
        [Parameter(Mandatory = $true)][string]$Payload,
        [Parameter(Mandatory = $true)][string]$MessageId
    )

    $credentials = [Convert]::ToBase64String(
        [Text.Encoding]::ASCII.GetBytes("resumeai:resumeai_dev")
    )
    $encodedExchange = [Uri]::EscapeDataString($exchange)
    $response = Invoke-RestMethod -Method "POST" `
        -Uri "http://127.0.0.1:15672/api/exchanges/%2F/$encodedExchange/publish" `
        -Headers @{ Authorization = "Basic $credentials" } `
        -ContentType "application/json" `
        -Body (@{
            properties = @{
                content_type = "application/json"
                delivery_mode = 2
                message_id = $MessageId
            }
            routing_key = $routingKey
            payload = $Payload
            payload_encoding = "string"
        } | ConvertTo-Json -Depth 8 -Compress)
    Assert-AgentSmoke ([bool]$response.routed) `
        "RabbitMQ 接受指定持久化测试消息"
}

function Get-QueueState {
    param([Parameter(Mandatory = $true)][string]$QueueName)

    $credentials = [Convert]::ToBase64String(
        [Text.Encoding]::ASCII.GetBytes("resumeai:resumeai_dev")
    )
    $encodedQueue = [Uri]::EscapeDataString($QueueName)
    return Invoke-RestMethod -Method "GET" `
        -Uri "http://127.0.0.1:15672/api/queues/%2F/$encodedQueue" `
        -Headers @{ Authorization = "Basic $credentials" }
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
        Write-Warning "未能清理 $Type/$Name"
    }
}

Assert-AgentSmokeCommand -Name "java"
Assert-AgentSmokeCommand -Name "docker"
Assert-AgentSmokeContainerRunning -Container "resumeai-mysql"
Assert-AgentSmokeContainerRunning -Container "resumeai-rabbitmq"
Assert-AgentSmokePortFree -Port $ApiPort
Assert-AgentSmoke ($TimeoutSeconds -ge 30) "验收超时配置不少于 30 秒"

try {
    $api = Start-AgentSmokeApplication -Name "a52-api" `
        -JarPath $resolvedJar -BackendPath $backendPath `
        -BaseUrl $baseUrl -Port $ApiPort -LogDirectory $logDirectory `
        -JwtSecret $jwtSecret -RuntimeEnabled $false `
        -StartupTimeoutSeconds 45 -StaleAfterMs 600000 `
        -WorkflowVersion "career-controlled-v3" `
        -MaxSteps 8 `
        -AdditionalApplicationArguments (
            $topologyArguments + @(
                "--career.agent.dispatch.consumer-enabled=false",
                "--outbox.publisher-enabled=true"
            )
        )
    $allLogs.Add($api.StandardOutput)
    $allLogs.Add($api.StandardError)
    $runtimeOne = Start-AgentRuntime -Name "runtime-one" `
        -InstanceId "runtime-one"

    $register = Invoke-AgentSmokeApi -BaseUrl $baseUrl -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $username
            password = $password
            email = "$username@example.com"
        }
    $token = "$($register.data.token)"
    Assert-AgentSmoke (-not [string]::IsNullOrWhiteSpace($token)) `
        "A5.2 隔离账号创建成功"

    $resumeId = [long](Get-SingleValue -Sql @"
INSERT INTO resumes (
  owner_username, original_filename, stored_filename, file_path,
  original_text, parsed_profile, status, create_time, update_time
) VALUES (
  '$username', 'a52-smoke.pdf', 'a52-$suffix.pdf',
  'smoke/a52-$suffix.pdf', '$resumeText', JSON_OBJECT(),
  'PARSED', NOW(), NOW()
);
SELECT LAST_INSERT_ID();
"@)
    Assert-AgentSmoke ($resumeId -gt 0) "已准备隔离的 PARSED 简历"

    $baseline = New-AgentJob -Description "A52_BASELINE_$suffix"
    $null = Wait-AgentJobSucceeded -Job $baseline
    $message = Get-OutboxMessage -RunId $baseline.RunId
    $auditBefore = Get-SingleValue -Sql @"
SELECT CONCAT_WS(
  '|',
  status,
  delivery_count,
  run_version
)
FROM agent_message_consumptions
WHERE event_id='$($message.EventId)'
  AND consumer_name='$consumerName';
"@
    Assert-AgentSmoke ($auditBefore -eq "SUCCEEDED|1|0") `
        "首次投递仅消费一次并写入持久化幂等审计"
    $businessBefore = Get-SingleValue -Sql @"
SELECT CONCAT_WS(
  '|',
  run.version,
  run.checkpoint_step_no,
  (SELECT COUNT(*) FROM agent_artifacts a WHERE a.run_id=run.id),
  (SELECT COUNT(*) FROM agent_steps s
   WHERE s.run_id=run.id AND s.status='SUCCEEDED')
)
FROM agent_runs run WHERE run.id=$($baseline.RunId);
"@

    1..10 | ForEach-Object {
        Invoke-RabbitPublish -Payload $message.Payload `
            -MessageId $message.EventId
    }
    $null = Wait-SqlMatch -Sql @"
SELECT CONCAT_WS('|', status, delivery_count)
FROM agent_message_consumptions
WHERE event_id='$($message.EventId)'
  AND consumer_name='$consumerName';
"@ -Pattern "^SUCCEEDED\|11$" `
        -Description "同一 eventId 重复投递 10 次后均由持久化审计幂等 ACK"
    $businessAfter = Get-SingleValue -Sql @"
SELECT CONCAT_WS(
  '|',
  run.version,
  run.checkpoint_step_no,
  (SELECT COUNT(*) FROM agent_artifacts a WHERE a.run_id=run.id),
  (SELECT COUNT(*) FROM agent_steps s
   WHERE s.run_id=run.id AND s.status='SUCCEEDED')
)
FROM agent_runs run WHERE run.id=$($baseline.RunId);
"@
    Assert-AgentSmoke ($businessAfter -eq $businessBefore) `
        "重复消息没有重跑 Step 或改写 Artifact：$businessAfter"

    Invoke-RabbitPublish -Payload $message.Payload `
        -MessageId ([Guid]::NewGuid().ToString())
    $deadline = (Get-Date).AddSeconds(20)
    do {
        Start-Sleep -Milliseconds 250
        $deadState = Get-QueueState -QueueName $deadQueue
    } while ([int]$deadState.messages_ready -lt 1 -and
        (Get-Date) -lt $deadline)
    Assert-AgentSmoke ([int]$deadState.messages_ready -ge 1) `
        "契约被篡改的消息被拒绝并进入 DLQ"

    Stop-AgentRuntimeGracefully -OwnedRuntime $runtimeOne
    $runtimeOne = $null
    $queueAfterShutdown = Get-QueueState -QueueName $queue
    Assert-AgentSmoke ([int]$queueAfterShutdown.messages_unacknowledged -eq 0) `
        "优雅停机后主队列没有遗留 unacked 消息"

    $recovery = New-AgentJob -Description "A52_CRASH_RECOVERY_$suffix"
    $null = Wait-SqlMatch -Sql @"
SELECT CONCAT_WS('|', job.status, run.status, outbox.status)
FROM ai_jobs job
JOIN agent_runs run ON run.ai_job_id=job.id
JOIN outbox_events outbox
  ON outbox.aggregate_id=run.id
 AND outbox.aggregate_type='AGENT_RUN'
WHERE job.id=$($recovery.JobId);
"@ -Pattern "^PENDING\|CREATED\|SENT$" `
        -Description "无 Runtime 时消息已可靠发送且业务仍未执行"
    $crashToken = [Guid]::NewGuid().ToString()
    $updated = [int](Get-SingleValue -Sql @"
UPDATE ai_jobs
SET status='RUNNING',
    execution_token='$crashToken',
    started_time=DATE_SUB(NOW(), INTERVAL 5 SECOND),
    update_time=DATE_SUB(NOW(), INTERVAL 5 SECOND)
WHERE id=$($recovery.JobId) AND status='PENDING';
SELECT ROW_COUNT();
"@)
    Assert-AgentSmoke ($updated -eq 1) `
        "已构造进程在 Job 抢占后、首个 Step 租约前崩溃的精确持久化现场"

    $recoveryRuntime = Start-AgentRuntime -Name "runtime-recovery" `
        -InstanceId "runtime-recovery" -JobStaleAfterMs 1000
    $null = Wait-AgentJobSucceeded -Job $recovery
    $recoveryLogs = Get-Content -LiteralPath `
        $recoveryRuntime.StandardOutput -Raw
    Assert-AgentSmoke (
        $recoveryLogs -match (
            "event=agent_runtime_idle_claim_recovered " +
            "runId=$($recovery.RunId)"
        )
    ) "Runtime 日志证明空闲抢占恢复器命中了目标 Run"
    Stop-AgentRuntimeAbruptly -OwnedRuntime $recoveryRuntime
    $recoveryRuntime = $null
    Assert-AgentSmoke $true "已执行 Runtime 进程非优雅退出故障动作"

    $runtimeA = Start-AgentRuntime -Name "runtime-a" `
        -InstanceId "runtime-a"
    $runtimeB = Start-AgentRuntime -Name "runtime-b" `
        -InstanceId "runtime-b"
    $parallelJobs = [Collections.Generic.List[object]]::new()
    1..8 | ForEach-Object {
        $parallelJobs.Add(
            (New-AgentJob -Description "A52_MULTI_${suffix}_$_")
        )
    }
    foreach ($job in $parallelJobs) {
        $null = Wait-AgentJobSucceeded -Job $job
    }
    Start-Sleep -Milliseconds 500
    $runtimeALogs = Get-Content -LiteralPath $runtimeA.StandardOutput -Raw
    $runtimeBLogs = Get-Content -LiteralPath $runtimeB.StandardOutput -Raw
    Assert-AgentSmoke (
        $runtimeALogs.Contains("instanceId=runtime-a") -and
        $runtimeBLogs.Contains("instanceId=runtime-b")
    ) "两个独立 Runtime 实例均实际消费了至少一个 Job"
    Stop-AgentRuntimeGracefully -OwnedRuntime $runtimeA
    $runtimeA = $null
    Stop-AgentRuntimeGracefully -OwnedRuntime $runtimeB
    $runtimeB = $null

    $finalQueue = Get-QueueState -QueueName $queue
    Assert-AgentSmoke (
        [int]$finalQueue.messages_ready -eq 0 -and
        [int]$finalQueue.messages_unacknowledged -eq 0
    ) "双实例完成后主队列 ready/unacked 均为 0"
    Assert-AgentSmokeLogsSafe -LogFiles @($allLogs) `
        -SensitiveValues @(
            $jwtSecret,
            $token,
            $password,
            $resumeText
        )

    [pscustomobject]@{
        Result = "PASSED"
        BaselineJobId = $baseline.JobId
        DuplicateDeliveries = 11
        DuplicateBusinessState = $businessAfter
        DeadLetterMessages = [int]$deadState.messages_ready
        RecoveryJobId = $recovery.JobId
        RecoveryRunId = $recovery.RunId
        ParallelJobs = $parallelJobs.Count
        FinalQueueReady = [int]$finalQueue.messages_ready
        FinalQueueUnacked = [int]$finalQueue.messages_unacknowledged
    } | Format-List
} finally {
    foreach ($runtime in @($runtimes)) {
        try {
            Stop-AgentRuntimeAbruptly -OwnedRuntime $runtime
        } catch {
            Write-Warning "Runtime 清理失败：$($_.Exception.Message)"
        }
    }
    Stop-AgentSmokeApplication -OwnedProcess $api
    Remove-SmokeRabbitResource -Type "queue" -Name $queue
    Remove-SmokeRabbitResource -Type "queue" -Name $retryQueue
    Remove-SmokeRabbitResource -Type "queue" -Name $deadQueue
    Remove-SmokeRabbitResource -Type "exchange" -Name $exchange
    Remove-SmokeRabbitResource -Type "exchange" -Name $retryExchange
    Remove-SmokeRabbitResource -Type "exchange" -Name $deadExchange
}
