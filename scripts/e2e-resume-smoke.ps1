#requires -Version 7.4
<#
.SYNOPSIS
一键端到端回归：注册 -> 上传 PDF -> 异步解析 -> 异步 AI 分析 -> 请求 ID 追踪 -> 清理测试数据。

.DESCRIPTION
面向已运行的本地服务，不启动也不停止任何进程。先启动：
  ./scripts/run-two-service-local.ps1 -WithWorker
测试用户使用 e2e_smoke_<毫秒> 前缀，无论成功失败都在结束时清理（MySQL、上传文件、Redis 键）。
未提供 -PdfPath 时在 tmp/e2e-smoke 生成一份带标记文本的最小 PDF，结束后删除。
-LogDir 存在时校验上传请求的 X-Request-ID 同时出现在业务服务与 Worker 日志中。
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$PdfPath = '',
    [string]$LogDir = "$PSScriptRoot\..\backend\target\two-service-local",
    [string]$JobDescription = 'Java backend engineer: Spring Boot, MySQL, Redis, RabbitMQ, REST API design.',
    [int]$ParseTimeoutSeconds = 60,
    [int]$AnalysisTimeoutSeconds = 120
)

$ErrorActionPreference = 'Stop'
$tmpDir = Join-Path (Resolve-Path "$PSScriptRoot\..").Path 'tmp\e2e-smoke'
$suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$username = $null
$generatedPdf = $null
$marker = "E2E-MARKER-$suffix"

function Assert-True([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw "验收失败：$Message" }
    Write-Host "[PASS] $Message" -ForegroundColor Green
}

function Wait-Until([scriptblock]$Probe, [scriptblock]$Done, [int]$TimeoutSeconds) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $value = & $Probe
        if (& $Done $value) { return $value }
        Start-Sleep -Milliseconds 500
    } while ((Get-Date) -lt $deadline)
    return $value
}

. "$PSScriptRoot\smoke-pdf.ps1"
. "$PSScriptRoot\smoke-auth.ps1"

$health = Invoke-RestMethod "$BaseUrl/actuator/health" -TimeoutSec 5
Assert-True ($health.status -eq 'UP') "业务服务健康：$BaseUrl"

if (-not $PdfPath) {
    New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null
    $generatedPdf = Join-Path $tmpDir "resume-$suffix.pdf"
    New-SmokePdf $generatedPdf @(
        'Zhang Test - Java Backend Engineer', $marker,
        'Skills: Java, Spring Boot, MySQL, Redis, RabbitMQ',
        'Built an order service with Spring Boot and MySQL; reduced P95 latency from 800ms to 200ms.',
        'Introduced Redis cache-aside and RabbitMQ async processing for resume parsing.'
    )
    $PdfPath = $generatedPdf
}

try {
    $username = "e2e_smoke_$suffix"
    $register = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/register" -ContentType 'application/json' `
        -Body (@{ username = $username; password = (Protect-SmokePassword $BaseUrl 'Smoke123!'); email = "$username@example.com" } | ConvertTo-Json)
    $headers = @{ Authorization = "Bearer $($register.data.token)" }
    Assert-True (-not [string]::IsNullOrWhiteSpace($register.data.token)) "注册测试用户 $username"

    $uploadRequestId = "e2e-$suffix"
    $upload = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/resumes/upload" `
        -Headers ($headers + @{ 'X-Request-ID' = $uploadRequestId }) -Form @{ file = Get-Item -LiteralPath $PdfPath }
    $resumeId = [long]$upload.data.id
    Assert-True ($resumeId -gt 0) "上传 PDF，简历 ID $resumeId"

    $parseWatch = [Diagnostics.Stopwatch]::StartNew()
    $detail = Wait-Until { (Invoke-RestMethod "$BaseUrl/api/resumes/$resumeId" -Headers $headers).data } `
        { param($d) $d.status -ne 'PROCESSING' } $ParseTimeoutSeconds
    Assert-True ($detail.status -eq 'PARSED') "异步解析完成：$($detail.status) $($detail.errorMessage)（$($parseWatch.ElapsedMilliseconds) ms）"
    if (-not $generatedPdf) { $marker = $null }
    Assert-True (-not $marker -or ([string]$detail.extractedText).Contains($marker)) '解析文本包含上传内容'

    $job = (Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/ai-jobs/resume-optimization/$resumeId" -Headers $headers `
        -ContentType 'application/json' -Body (@{ jobDescription = $JobDescription } | ConvertTo-Json)).data
    $analysisWatch = [Diagnostics.Stopwatch]::StartNew()
    $job = Wait-Until { (Invoke-RestMethod "$BaseUrl/api/ai-jobs/$($job.id)" -Headers $headers).data } `
        { param($j) $j.status -in 'SUCCEEDED', 'FAILED', 'CANCELLED' } $AnalysisTimeoutSeconds
    Assert-True ($job.status -eq 'SUCCEEDED') "异步 AI 分析完成：$($job.status) $($job.errorCode)（$($analysisWatch.ElapsedMilliseconds) ms）"
    Assert-True ($job.result.score -ge 0 -and $job.result.score -le 100) "分析得分 $($job.result.score)，来源 $($job.resultSource)"

    $logs = @(Get-ChildItem -LiteralPath $LogDir -Filter '*.out.log' -ErrorAction SilentlyContinue)
    if ($logs.Count -eq 0) {
        Write-Host "[SKIP] 未找到日志目录 $LogDir，跳过请求 ID 追踪" -ForegroundColor Yellow
    } else {
        $hits = @($logs | Where-Object { Select-String -LiteralPath $_.FullName -SimpleMatch "[$uploadRequestId]" -Quiet })
        Assert-True ($hits.Name -contains 'career-service.out.log') "上传请求 ID 出现在业务服务日志"
        if ($logs.Name -contains 'resume-worker.out.log') {
            Assert-True ($hits.Name -contains 'resume-worker.out.log') "同一请求 ID 经 Outbox/MQ 传到 Worker 日志"
        }
    }

    [pscustomobject]@{
        Result = 'PASSED'
        Username = $username
        ResumeId = $resumeId
        AiJobId = $job.id
        Score = $job.result.score
        ResultSource = $job.resultSource
        RequestId = $uploadRequestId
    } | Format-List
} finally {
    if ($username) { & "$PSScriptRoot\cleanup-smoke-users.ps1" -Usernames $username }
    if ($generatedPdf) {
        Remove-Item -LiteralPath $generatedPdf -Force -ErrorAction SilentlyContinue
        if (-not (Get-ChildItem -LiteralPath $tmpDir)) { Remove-Item -LiteralPath $tmpDir }
    }
}
