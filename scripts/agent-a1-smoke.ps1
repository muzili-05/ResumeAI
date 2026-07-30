#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$BaseUrl = "http://127.0.0.1:18086",
    [string]$PdfPath = "",
    [string]$JarPath = "$PSScriptRoot\..\backend\target\resumeai-app-0.0.1-SNAPSHOT.jar",
    [int]$TimeoutSeconds = 90,
    [int]$StartupTimeoutSeconds = 45,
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
$logDirectory = "$PSScriptRoot\..\tmp\agent-a1-smoke"

$application = $null
$jwtSecret = New-AgentSmokeJwtSecret
$ownerToken = ""
$otherToken = ""
$password = "A1!" + [Guid]::NewGuid().ToString("N")
$jobDescriptionCanary = "A1_PRIVATE_JD_" + [Guid]::NewGuid().ToString("N")
$jobDescription = "$jobDescriptionCanary Java 后端开发，要求 Spring Boot、MySQL、Redis、消息队列与高并发治理能力。"
$resumeFragments = @()
$jobId = 0L
$runId = 0L
$resumeId = 0L

$expectedStepTypes = @(
    "VALIDATE_GOAL",
    "ANALYZE_JD",
    "EXTRACT_EVIDENCE",
    "ANALYZE_GAP",
    "REWRITE_RESUME",
    "FACT_CHECK",
    "GENERATE_REPORT"
)
$expectedArtifactTypes = @(
    "GOAL_VALIDATION",
    "JD_PROFILE",
    "RESUME_EVIDENCE_SNAPSHOT",
    "GAP_ANALYSIS",
    "REWRITE_DRAFT",
    "FACT_CHECK_REPORT",
    "FINAL_REPORT"
)

try {
    $application = Start-AgentSmokeApplication -Name "runtime-enabled" `
        -JarPath $resolvedJar -BackendPath $backendPath `
        -BaseUrl $testBaseUrl -Port $testPort `
        -LogDirectory $logDirectory -JwtSecret $jwtSecret `
        -RuntimeEnabled $true -StartupTimeoutSeconds $StartupTimeoutSeconds
    Assert-AgentSmoke $true "A1 临时应用以 AGENT_RUNTIME_ENABLED=true 启动"

    $suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $ownerName = "a1_owner_$suffix"
    $otherName = "a1_other_$suffix"
    $owner = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $ownerName
            password = $password
            email = "$ownerName@example.com"
        }
    $ownerToken = "$($owner.data.token)"
    Assert-AgentSmoke (
        $owner.success -and -not [string]::IsNullOrWhiteSpace($ownerToken)
    ) "主用户注册成功并取得 JWT（值未输出）"

    $other = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $otherName
            password = $password
            email = "$otherName@example.com"
        }
    $otherToken = "$($other.data.token)"
    Assert-AgentSmoke (
        $other.success -and -not [string]::IsNullOrWhiteSpace($otherToken)
    ) "隔离用户注册成功并取得 JWT（值未输出）"

    $upload = Invoke-RestMethod -Method "POST" `
        -Uri "$testBaseUrl/api/resumes/upload" `
        -Headers @{ Authorization = "Bearer $ownerToken" } `
        -Form @{ file = Get-Item -LiteralPath $resolvedPdf } `
        -TimeoutSec 20 -ErrorAction Stop
    $resumeId = [long]$upload.data.id
    Assert-AgentSmoke ($upload.success -and $resumeId -gt 0) "验收 PDF 上传成功"

    $null = Wait-AgentSmokeResumeParsed -BaseUrl $testBaseUrl `
        -ResumeId $resumeId -Token $ownerToken -TimeoutSeconds $TimeoutSeconds
    Assert-AgentSmoke $true "RabbitMQ 异步简历解析完成"
    $resumeFragments = @(
        Get-AgentSmokeResumeFragments -ResumeId $resumeId `
            -Container $MySqlContainer
    )
    Assert-AgentSmoke ($resumeFragments.Count -gt 0) `
        "已生成仅用于日志扫描的内存态简历正文片段（值未输出）"

    $requestBody = @{ jobDescription = $jobDescription }
    $created = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $ownerToken -Body $requestBody
    $jobId = [long]$created.data.id
    $runId = [long]$created.data.agentRunId
    Assert-AgentSmoke ($created.success -and $jobId -gt 0) "AI Job 创建成功"
    Assert-AgentSmoke ($runId -gt 0) "创建响应包含有效 job.agentRunId"

    $terminalJob = Wait-AgentSmokeJobTerminal -BaseUrl $testBaseUrl `
        -JobId $jobId -Token $ownerToken -TimeoutSeconds $TimeoutSeconds
    Assert-AgentSmoke ($terminalJob.status -eq "SUCCEEDED") `
        "AI Job 进入 SUCCEEDED"
    Assert-AgentSmoke ($null -ne $terminalJob.result) `
        "AI Job 保留兼容的结构化最终结果"
    Assert-AgentSmoke ([long]$terminalJob.agentRunId -eq $runId) `
        "Job 查询返回同一个 Agent Run"

    $runResponse = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "GET" `
        -Path "/api/agent-runs/$runId" -Token $ownerToken
    $run = $runResponse.data
    $steps = @($run.steps)
    Assert-AgentSmoke ($run.status -eq "SUCCEEDED") "Agent Run 进入 SUCCEEDED"
    Assert-AgentSmoke (
        [int]$run.checkpointStepNo -eq 7 -and [int]$run.totalSteps -eq 7
    ) "Run 检查点为 7/7"
    Assert-AgentSmoke ($steps.Count -eq 7) "Run 时间线恰好包含 7 个步骤"

    for ($index = 0; $index -lt 7; $index++) {
        $step = $steps[$index]
        Assert-AgentSmoke (
            [int]$step.stepNo -eq ($index + 1) -and
            "$($step.stepType)" -eq $expectedStepTypes[$index]
        ) "第 $($index + 1) 步顺序与固定协议一致"
        Assert-AgentSmoke (
            "$($step.status)" -eq "SUCCEEDED" -and
            [int]$step.attemptCount -eq 1 -and
            $null -ne $step.finishedAt -and
            [long]$step.latencyMs -ge 0
        ) "第 $($index + 1) 步成功且只执行一次"
        Assert-AgentSmoke (
            -not "$($step.inputSummary)".Contains($jobDescriptionCanary) -and
            -not "$($step.outputSummary)".Contains($jobDescriptionCanary)
        ) "第 $($index + 1) 步只暴露脱敏摘要"
    }

    $artifactSql = @"
SELECT CONCAT_WS(
    '|',
    artifact.id,
    artifact.producer_step_id,
    step.step_no,
    artifact.artifact_type,
    artifact.artifact_version,
    artifact.content_hash
)
FROM agent_artifacts artifact
JOIN agent_steps step ON step.id=artifact.producer_step_id
WHERE artifact.run_id=$runId
  AND step.run_id=$runId
ORDER BY step.step_no;
"@
    $artifactRows = @(
        Invoke-AgentSmokeMySql -Sql $artifactSql -Container $MySqlContainer
    )
    $artifacts = @(
        $artifactRows | ForEach-Object {
            $parts = "$_".Split("|")
            if ($parts.Count -ne 6) {
                throw "验收失败：Artifact 查询结果列数异常"
            }
            [pscustomobject]@{
                Id = [long]$parts[0]
                ProducerStepId = [long]$parts[1]
                StepNo = [int]$parts[2]
                ArtifactType = $parts[3]
                ArtifactVersion = [int]$parts[4]
                ContentHash = $parts[5]
            }
        }
    )
    Assert-AgentSmoke ($artifacts.Count -eq 7) "MySQL 中恰好存在 7 个 Artifact"
    Assert-AgentSmoke (
        @($artifacts.Id | Select-Object -Unique).Count -eq 7 -and
        @($artifacts.ProducerStepId | Select-Object -Unique).Count -eq 7 -and
        @($artifacts.ArtifactType | Select-Object -Unique).Count -eq 7
    ) "7 个 Artifact 的编号、生产步骤和类型均唯一"

    for ($index = 0; $index -lt 7; $index++) {
        $artifact = $artifacts[$index]
        Assert-AgentSmoke (
            $artifact.StepNo -eq ($index + 1) -and
            $artifact.ArtifactType -eq $expectedArtifactTypes[$index] -and
            $artifact.ArtifactVersion -eq 1 -and
            $artifact.ContentHash -match "^[0-9a-f]{64}$"
        ) "第 $($index + 1) 步 Artifact 类型、版本和 SHA-256 有效"

        $artifactResponse = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl `
            -Method "GET" `
            -Path "/api/agent-runs/$runId/artifacts/$($artifact.Id)" `
            -Token $ownerToken
        Assert-AgentSmoke (
            [long]$artifactResponse.data.id -eq $artifact.Id -and
            [long]$artifactResponse.data.producerStepId -eq $artifact.ProducerStepId -and
            "$($artifactResponse.data.contentHash)" -eq $artifact.ContentHash -and
            $null -ne $artifactResponse.data.content
        ) "主用户可读取并通过第 $($index + 1) 步 Artifact 完整性校验"
    }

    $duplicate = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $ownerToken -Body $requestBody
    Assert-AgentSmoke (
        [long]$duplicate.data.id -eq $jobId -and
        [long]$duplicate.data.agentRunId -eq $runId
    ) "相同请求幂等复用同一 Job 和同一 Run"

    $foreignRunStatus = Get-AgentSmokeHttpStatus -BaseUrl $testBaseUrl `
        -Method "GET" -Path "/api/agent-runs/$runId" -Token $otherToken
    Assert-AgentSmoke ($foreignRunStatus -eq 404) `
        "其他用户 GET Run 返回 404"

    $foreignArtifactStatus = Get-AgentSmokeHttpStatus -BaseUrl $testBaseUrl `
        -Method "GET" `
        -Path "/api/agent-runs/$runId/artifacts/$($artifacts[0].Id)" `
        -Token $otherToken
    Assert-AgentSmoke ($foreignArtifactStatus -eq 404) `
        "其他用户 GET Artifact 返回 404"

    $foreignCancelStatus = Get-AgentSmokeHttpStatus -BaseUrl $testBaseUrl `
        -Method "POST" -Path "/api/agent-runs/$runId/cancel" `
        -Token $otherToken
    Assert-AgentSmoke ($foreignCancelStatus -eq 404) `
        "其他用户取消 Run 返回 404"

    $terminalCancelStatus = Get-AgentSmokeHttpStatus -BaseUrl $testBaseUrl `
        -Method "POST" -Path "/api/agent-runs/$runId/cancel" `
        -Token $ownerToken
    Assert-AgentSmoke ($terminalCancelStatus -eq 409) `
        "主用户取消 SUCCEEDED Run 返回 409"

    $logFiles = @($application.StandardOutput, $application.StandardError)
    Stop-AgentSmokeApplication -OwnedProcess $application
    $application = $null

    $sensitiveValues = @(
        $jwtSecret,
        $ownerToken,
        $otherToken,
        $password,
        $jobDescription,
        $jobDescriptionCanary
    ) + $resumeFragments
    Assert-AgentSmokeLogsSafe -LogFiles $logFiles `
        -SensitiveValues $sensitiveValues

    [pscustomobject]@{
        Result = "PASSED"
        ResumeId = $resumeId
        JobId = $jobId
        AgentRunId = $runId
        JobStatus = $terminalJob.status
        RunStatus = $run.status
        Checkpoint = "$($run.checkpointStepNo)/$($run.totalSteps)"
        Steps = $steps.Count
        Artifacts = $artifacts.Count
    } | Format-List
} finally {
    if ($null -ne $application) {
        Stop-AgentSmokeApplication -OwnedProcess $application
    }
}
