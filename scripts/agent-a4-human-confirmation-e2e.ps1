#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$BaseUrl = "http://127.0.0.1:18090",
    [string]$PdfPath = "",
    [string]$JarPath = "$PSScriptRoot\..\backend\target\resumeai-app-0.0.1-SNAPSHOT.jar",
    [int]$TimeoutSeconds = 120,
    [int]$StartupTimeoutSeconds = 45,
    [string]$MySqlContainer = "resumeai-mysql",
    [string]$RedisContainer = "resumeai-redis",
    [string]$RabbitMqContainer = "resumeai-rabbitmq"
)

$ErrorActionPreference = "Stop"
. "$PSScriptRoot\agent-smoke-common.ps1"

function Wait-A4JobStatus {
    param(
        [Parameter(Mandatory = $true)][long]$JobId,
        [Parameter(Mandatory = $true)][string]$Token,
        [Parameter(Mandatory = $true)][string[]]$ExpectedStatuses
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $response = Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl `
            -Method "GET" -Path "/api/ai-jobs/$JobId" -Token $Token
        $status = "$($response.data.status)"
        if ($status -in $ExpectedStatuses) {
            return $response.data
        }
        if ($status -in @("SUCCEEDED", "FAILED", "CANCELLED")) {
            throw "验收失败：AI Job 提前进入 $status，错误码 $($response.data.errorCode)"
        }
        Start-Sleep -Milliseconds 300
    } while ((Get-Date) -lt $deadline)
    throw "验收失败：AI Job 未在 $TimeoutSeconds 秒内进入 $($ExpectedStatuses -join '/')"
}

function Get-A4RedisHits {
    $line = @(
        & docker exec $RedisContainer redis-cli INFO stats 2>&1 |
            Where-Object { "$_".StartsWith("keyspace_hits:") }
    )
    if ($LASTEXITCODE -ne 0 -or $line.Count -ne 1) {
        throw "无法读取 Redis keyspace_hits"
    }
    return [long]("$($line[0])".Split(":", 2)[1].Trim())
}

function Assert-A4RedisBusinessPath {
    param([Parameter(Mandatory = $true)][long]$ResumeId)

    $before = Get-A4RedisHits
    1..2 | ForEach-Object {
        $response = Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl `
            -Method "GET" -Path "/api/resumes/$ResumeId" -Token $ownerToken
        Assert-AgentSmoke ("$($response.data.status)" -eq "PARSED") `
            "第 $_ 次详情请求返回 PARSED"
    }
    $after = Get-A4RedisHits
    $keys = @(
        & docker exec $RedisContainer redis-cli --raw --scan `
            --pattern "*:detail:*:$ResumeId" 2>&1 |
            ForEach-Object { "$_".Trim() } |
            Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    )
    if ($LASTEXITCODE -ne 0) {
        throw "无法扫描 Redis Resume Detail Key"
    }
    Assert-AgentSmoke ($after -ge $before + 2) `
        "两次 Resume Detail 请求均命中 Redis"
    Assert-AgentSmoke ($keys.Count -eq 1) `
        "Redis 中存在唯一 Resume Detail 缓存 Key（Key 值未输出）"
    $ttl = [long](& docker exec $RedisContainer redis-cli TTL $keys[0])
    Assert-AgentSmoke ($ttl -gt 0) "Resume Detail 缓存设置了正 TTL"
}

function Assert-A4RabbitBusinessPath {
    $json = (& docker exec $RabbitMqContainer rabbitmqctl -q list_queues `
            name consumers messages_ready messages_unacknowledged --formatter json 2>&1) `
        -join "`n"
    if ($LASTEXITCODE -ne 0) {
        throw "无法读取 RabbitMQ 队列状态"
    }
    $queues = @($json | ConvertFrom-Json)
    $parsingQueue = @(
        $queues | Where-Object { "$($_.name)" -eq "resume.parsing.queue" }
    )
    Assert-AgentSmoke (
        $parsingQueue.Count -eq 1 -and [int]$parsingQueue[0].consumers -ge 1
    ) "RabbitMQ 简历解析队列存在真实消费者"
    Assert-AgentSmoke (
        [int]$parsingQueue[0].messages_ready -eq 0 -and
        [int]$parsingQueue[0].messages_unacknowledged -eq 0
    ) "本次 PDF 解析消息已消费且无积压"

    $sent = @(
        Invoke-AgentSmokeMySql -Container $MySqlContainer -Sql @"
SELECT COUNT(*) FROM outbox_events
WHERE aggregate_id=$resumeId
  AND event_type='RESUME_PARSE_REQUESTED'
  AND status='SENT';
"@
    )
    Assert-AgentSmoke ($sent.Count -eq 1 -and [int]$sent[0] -eq 1) `
        "MySQL Outbox 中本次 PDF 解析事件已标记 SENT"
}

function Get-A4HttpResponse {
    param(
        [Parameter(Mandatory = $true)][string]$Method,
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string]$Token,
        [AllowNull()][object]$Body = $null
    )

    $parameters = @{
        Method = $Method
        Uri = "$($endpoint.BaseUrl)$Path"
        Headers = @{ Authorization = "Bearer $Token" }
        SkipHttpErrorCheck = $true
        TimeoutSec = 15
    }
    if ($null -ne $Body) {
        $parameters.ContentType = "application/json"
        $parameters.Body = $Body | ConvertTo-Json -Compress
    }
    return Invoke-WebRequest @parameters
}

if ($TimeoutSeconds -lt 10 -or $StartupTimeoutSeconds -lt 10) {
    throw "TimeoutSeconds 和 StartupTimeoutSeconds 不能小于 10"
}
Assert-AgentSmokeCommand -Name "java"
Assert-AgentSmokeCommand -Name "docker"
Assert-AgentSmokeContainerRunning -Container $MySqlContainer
Assert-AgentSmokeContainerRunning -Container $RedisContainer
Assert-AgentSmokeContainerRunning -Container $RabbitMqContainer

$resolvedPdf = Resolve-AgentSmokePdf -PdfPath $PdfPath
if (-not (Test-Path -LiteralPath $JarPath -PathType Leaf)) {
    throw "找不到后端 JAR，请先执行 mvn -DskipTests package：$JarPath"
}
$resolvedJar = (Resolve-Path -LiteralPath $JarPath).Path
$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$endpoint = Resolve-AgentSmokeEndpoint -BaseUrl $BaseUrl
$logDirectory = "$PSScriptRoot\..\tmp\agent-a4-smoke"
$application = $null
$logFiles = [Collections.Generic.List[string]]::new()
$jwtSecret = New-AgentSmokeJwtSecret
$password = "A4!" + [Guid]::NewGuid().ToString("N")
$ownerToken = ""
$otherToken = ""
$jobDescription = "Kafka 与 Kubernetes 后端岗位；只允许使用简历原文或用户确认的事实。"
$resumeFragments = @()
$confirmationTexts = [Collections.Generic.List[string]]::new()
$resumeId = 0L
$jobId = 0L
$runId = 0L

try {
    $application = Start-AgentSmokeApplication -Name "a4-human-confirmation" `
        -JarPath $resolvedJar -BackendPath $backendPath `
        -BaseUrl $endpoint.BaseUrl -Port ([int]$endpoint.Port) `
        -LogDirectory $logDirectory -JwtSecret $jwtSecret `
        -RuntimeEnabled $true -StartupTimeoutSeconds $StartupTimeoutSeconds `
        -WorkflowVersion "career-fact-human-v4" `
        -MaxSteps 8 -MaxToolCalls 8 -MaxModelCalls 2
    $logFiles.Add($application.StandardOutput)
    $logFiles.Add($application.StandardError)
    Assert-AgentSmoke $true `
        "临时应用隔离本机 .env 后使用 V4 和真实 MySQL/Redis/RabbitMQ 启动"
    $resultSourceWidth = @(
        Invoke-AgentSmokeMySql -Container $MySqlContainer -Sql @"
SELECT character_maximum_length
FROM information_schema.columns
WHERE table_schema=DATABASE()
  AND table_name='ai_jobs'
  AND column_name='result_source';
"@
    )
    Assert-AgentSmoke (
        $resultSourceWidth.Count -eq 1 -and
        [int]$resultSourceWidth[0] -eq 64
    ) "启动迁移已把 AI Job 结果来源字段扩展为 64 字符"

    $suffix = "{0}_{1}" -f (
        [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    ), ([Guid]::NewGuid().ToString("N").Substring(0, 8))
    $ownerName = "a4_owner_$suffix"
    $otherName = "a4_other_$suffix"
    $owner = Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $ownerName
            password = $password
            email = "$ownerName@example.com"
        }
    $other = Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $otherName
            password = $password
            email = "$otherName@example.com"
        }
    $ownerToken = "$($owner.data.token)"
    $otherToken = "$($other.data.token)"
    Assert-AgentSmoke (
        -not [string]::IsNullOrWhiteSpace($ownerToken) -and
        -not [string]::IsNullOrWhiteSpace($otherToken)
    ) "两个真实认证用户均取得 JWT（值未输出）"

    $upload = Invoke-RestMethod -Method "POST" `
        -Uri "$($endpoint.BaseUrl)/api/resumes/upload" `
        -Headers @{ Authorization = "Bearer $ownerToken" } `
        -Form @{ file = Get-Item -LiteralPath $resolvedPdf } `
        -TimeoutSec 20 -ErrorAction Stop
    $resumeId = [long]$upload.data.id
    Assert-AgentSmoke ($upload.success -and $resumeId -gt 0) "真实 PDF 上传成功"
    $resume = Wait-AgentSmokeResumeParsed -BaseUrl $endpoint.BaseUrl `
        -ResumeId $resumeId -Token $ownerToken -TimeoutSeconds $TimeoutSeconds
    Assert-AgentSmoke (
        "$($resume.status)" -eq "PARSED" -and
        -not [string]::IsNullOrWhiteSpace("$($resume.extractedText)")
    ) "RabbitMQ 异步解析得到非空简历正文"
    $resumeFragments = @(
        Get-AgentSmokeResumeFragments -ResumeId $resumeId `
            -Container $MySqlContainer
    )
    Assert-A4RabbitBusinessPath
    Assert-A4RedisBusinessPath -ResumeId $resumeId

    $created = Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl `
        -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $ownerToken -Body @{ jobDescription = $jobDescription }
    $jobId = [long]$created.data.id
    $runId = [long]$created.data.agentRunId
    Assert-AgentSmoke ($jobId -gt 0 -and $runId -gt 0) `
        "V4 AI Job 与 Agent Run 创建成功"

    $waitingJob = Wait-A4JobStatus -JobId $jobId -Token $ownerToken `
        -ExpectedStatuses @("WAITING_HUMAN")
    $run = (
        Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "GET" `
            -Path "/api/agent-runs/$runId" -Token $ownerToken
    ).data
    $factStep = @($run.steps | Where-Object { "$($_.stepType)" -eq "FACT_CHECK" })
    Assert-AgentSmoke (
        "$($waitingJob.status)" -eq "WAITING_HUMAN" -and
        "$($run.status)" -eq "WAITING_HUMAN" -and
        [int]$run.checkpointStepNo -eq 6 -and
        [int]$run.totalSteps -eq 8 -and
        $factStep.Count -eq 1 -and
        "$($factStep[0].status)" -eq "WAITING_HUMAN"
    ) "Job、Run 和 FACT_CHECK 原子进入 WAITING_HUMAN"

    $traceBefore = (
        Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "GET" `
            -Path "/api/agent-runs/$runId/execution-trace" -Token $ownerToken
    ).data
    Assert-AgentSmoke ("$($traceBefore.workflowVersion)" -eq "career-fact-human-v4") `
        "真实 Run 冻结 career-fact-human-v4"

    $list = (
        Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "GET" `
            -Path "/api/agent-runs/$runId/confirmations" -Token $ownerToken
    ).data
    $confirmations = @($list.confirmations)
    Assert-AgentSmoke (
        "$($list.runStatus)" -eq "WAITING_HUMAN" -and
        $confirmations.Count -ge 1
    ) "服务端返回至少一个逐 Claim 确认项"
    foreach ($item in $confirmations) {
        $confirmationTexts.Add("$($item.claimText)")
        Assert-AgentSmoke (
            "$($item.status)" -eq "PENDING" -and
            [int]$item.version -eq 1 -and
            "$($item.claimId)" -match "^claim_[0-9a-f]{64}$" -and
            "$($item.claimTextSha256)" -match "^[0-9a-f]{64}$" -and
            (@($item.options) -join ",") -eq "CONFIRM,REMOVE"
        ) "确认项 $($item.id) 具有冻结 Claim、哈希、版本和固定选项"
    }

    $foreignList = Get-A4HttpResponse -Method "GET" `
        -Path "/api/agent-runs/$runId/confirmations" -Token $otherToken
    Assert-AgentSmoke ([int]$foreignList.StatusCode -eq 404) `
        "其他用户读取确认列表返回 HTTP 404"

    $summary = @(
        $confirmations | Where-Object { "$($_.claimType)" -eq "SUMMARY" }
    ) | Select-Object -First 1
    if ($null -eq $summary) {
        $summary = $confirmations[0]
    }
    $summaryRequest = @{
        confirmationVersion = [int]$summary.version
        decision = "CONFIRM"
    }
    $foreignAnswer = Get-A4HttpResponse -Method "POST" `
        -Path "/api/agent-runs/$runId/confirmations/$($summary.id)/answer" `
        -Token $otherToken -Body $summaryRequest
    Assert-AgentSmoke ([int]$foreignAnswer.StatusCode -eq 404) `
        "其他用户回答确认项返回 HTTP 404"

    $firstAnswer = (
        Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "POST" `
            -Path "/api/agent-runs/$runId/confirmations/$($summary.id)/answer" `
            -Token $ownerToken -Body $summaryRequest
    ).data
    Assert-AgentSmoke (
        "$($firstAnswer.confirmation.status)" -eq "ANSWERED" -and
        "$($firstAnswer.confirmation.decision)" -eq "CONFIRM" -and
        [int]$firstAnswer.confirmation.version -eq 2
    ) "服务端记录 CONFIRM 并把版本从 1 更新为 2"

    $duplicate = (
        Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "POST" `
            -Path "/api/agent-runs/$runId/confirmations/$($summary.id)/answer" `
            -Token $ownerToken -Body $summaryRequest
    ).data
    Assert-AgentSmoke (
        [long]$duplicate.confirmation.id -eq [long]$summary.id -and
        [int]$duplicate.confirmation.version -eq 2 -and
        -not [bool]$duplicate.runResumed
    ) "完全相同的回答重放保持幂等且不重复恢复"

    $conflict = Get-A4HttpResponse -Method "POST" `
        -Path "/api/agent-runs/$runId/confirmations/$($summary.id)/answer" `
        -Token $ownerToken -Body @{
            confirmationVersion = [int]$summary.version
            decision = "REMOVE"
        }
    $conflictBody = $conflict.Content | ConvertFrom-Json
    Assert-AgentSmoke (
        [int]$conflict.StatusCode -eq 409 -and
        "$($conflictBody.code)" -eq "RESOURCE_STATE_CONFLICT"
    ) "同一旧版本改成另一决定返回 RESOURCE_STATE_CONFLICT"

    foreach ($item in $confirmations) {
        if ([long]$item.id -eq [long]$summary.id) {
            continue
        }
        $answer = (
            Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "POST" `
                -Path "/api/agent-runs/$runId/confirmations/$($item.id)/answer" `
                -Token $ownerToken -Body @{
                    confirmationVersion = [int]$item.version
                    decision = "REMOVE"
                }
        ).data
        Assert-AgentSmoke (
            "$($answer.confirmation.decision)" -eq "REMOVE" -and
            [int]$answer.confirmation.version -eq 2
        ) "确认项 $($item.id) 记录 REMOVE"
    }

    $terminal = Wait-A4JobStatus -JobId $jobId -Token $ownerToken `
        -ExpectedStatuses @("SUCCEEDED")
    $finalRun = (
        Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "GET" `
            -Path "/api/agent-runs/$runId" -Token $ownerToken
    ).data
    Assert-AgentSmoke (
        "$($terminal.status)" -eq "SUCCEEDED" -and
        "$($finalRun.status)" -eq "SUCCEEDED" -and
        [int]$finalRun.checkpointStepNo -eq 8
    ) "最后一项回答后 Job 和 Run 恢复并完成 8/8"

    if ("$($summary.claimType)" -eq "SUMMARY") {
        Assert-AgentSmoke (
            "$($terminal.result.optimizedSummary)" -eq "$($summary.claimText)"
        ) "最终摘要只采用用户明确 CONFIRM 的冻结文本"
    }
    $terminalJson = $terminal.result | ConvertTo-Json -Depth 20 -Compress
    foreach ($removed in @(
            $confirmations |
                Where-Object { [long]$_.id -ne [long]$summary.id }
        )) {
        Assert-AgentSmoke (
            -not $terminalJson.Contains(
                "$($removed.claimText)",
                [StringComparison]::Ordinal
            )
        ) "最终报告不包含选择 REMOVE 的 Claim $($removed.id)"
    }

    $finalFactStep = @(
        $finalRun.steps | Where-Object { "$($_.stepType)" -eq "FACT_CHECK" }
    )[0]
    $factArtifact = (
        Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "GET" `
            -Path "/api/agent-runs/$runId/artifacts/$($finalFactStep.outputArtifactId)" `
            -Token $ownerToken
    ).data
    $summaryReview = @(
        $factArtifact.content.data.claimReviews |
            Where-Object { "$($_.claimId)" -eq "$($summary.claimId)" }
    )
    Assert-AgentSmoke (
        $summaryReview.Count -eq 1 -and
        "$($summaryReview[0].verdict)" -eq "USER_CONFIRMED" -and
        @($summaryReview[0].evidenceIds).Count -eq 0 -and
        [long]$summaryReview[0].confirmationId -eq [long]$summary.id -and
        [int]$summaryReview[0].confirmationVersion -eq 2
    ) "事实门禁把人工确认与简历 Evidence 分开审计"

    $databaseState = @(
        Invoke-AgentSmokeMySql -Container $MySqlContainer -Sql @"
SELECT CONCAT(
  run_record.workflow_version, '|',
  run_record.status, '|',
  run_record.checkpoint_step_no, '|',
  job.status, '|',
  job.result_source, '|',
  step.status, '|',
  SUM(confirmation.status='ANSWERED'), '|',
  SUM(confirmation.version=2), '|',
  SUM(confirmation.answer_json IS NOT NULL)
)
FROM agent_runs run_record
JOIN ai_jobs job ON job.id=run_record.ai_job_id
JOIN agent_steps step
  ON step.run_id=run_record.id AND step.step_type='FACT_CHECK'
JOIN human_confirmations confirmation ON confirmation.run_id=run_record.id
WHERE run_record.id=$runId
GROUP BY run_record.id, run_record.workflow_version, run_record.status,
         run_record.checkpoint_step_no, job.status, job.result_source,
         step.status;
"@
    )
    $expectedCount = $confirmations.Count
    Assert-AgentSmoke (
        $databaseState.Count -eq 1 -and
        "$($databaseState[0])" -eq
        "career-fact-human-v4|SUCCEEDED|8|SUCCEEDED|FACT_GATED/LOCAL_DEMO|SUCCEEDED|$expectedCount|$expectedCount|$expectedCount"
    ) "MySQL 保存 V4 成功终态、全部答案和版本"

    $traceAfter = (
        Invoke-AgentSmokeApi -BaseUrl $endpoint.BaseUrl -Method "GET" `
            -Path "/api/agent-runs/$runId/execution-trace" -Token $ownerToken
    ).data
    Assert-AgentSmoke (
        [DateTime]$traceAfter.budget.deadlineAt -gt
        [DateTime]$traceBefore.budget.deadlineAt
    ) "等待人工确认的时间已顺延到数据库 Deadline"

    Stop-AgentSmokeApplication -OwnedProcess $application
    $application = $null
    $applicationLogs = @(
        $logFiles |
            Where-Object { Test-Path -LiteralPath $_ } |
            ForEach-Object { Get-Content -LiteralPath $_ -Raw }
    ) -join "`n"
    Assert-AgentSmoke (
        -not $applicationLogs.Contains(
            "Deadlock found when trying to get lock",
            [StringComparison]::Ordinal
        ) -and
        -not $applicationLogs.Contains(
            "event=agent_step_failed runId=$runId",
            [StringComparison]::Ordinal
        )
    ) "本次 Run 日志无数据库死锁或步骤失败"
    Assert-AgentSmokeLogsSafe -LogFiles @($logFiles) `
        -SensitiveValues (
        @(
            $jwtSecret,
            $ownerToken,
            $otherToken,
            $password,
            $jobDescription
        ) + $resumeFragments + @($confirmationTexts)
        )

    [pscustomobject]@{
        Result = "PASSED"
        WorkflowVersion = "career-fact-human-v4"
        ResumeId = $resumeId
        AiJobId = $jobId
        AgentRunId = $runId
        ConfirmationCount = $confirmations.Count
        Confirmed = 1
        Removed = $confirmations.Count - 1
        MySql = "PASSED"
        Redis = "PASSED"
        RabbitMq = "PASSED"
    } | Format-List
} finally {
    if ($null -ne $application) {
        Stop-AgentSmokeApplication -OwnedProcess $application
    }
}
