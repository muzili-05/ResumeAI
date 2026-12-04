#requires -Version 7.4
<#
.SYNOPSIS
AI 后台任务验收：异步解析 -> 创建任务 -> 执行成功 -> 相同请求幂等复用 -> 其他用户 404。

.DESCRIPTION
面向已运行的本地业务服务（默认 8080），不启停进程。测试用户使用 e2e_smoke_ 前缀，
无论成功失败都在结束时清理；未指定 -PdfPath 时生成临时 PDF。
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$PdfPath = "",
    [int]$TimeoutSeconds = 90
)

$ErrorActionPreference = "Stop"

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) {
        throw "验收失败：$Message"
    }
    Write-Host "[PASS] $Message" -ForegroundColor Green
}

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        [string]$Token = "",
        [object]$Body = $null
    )
    $headers = @{}
    if ($Token) {
        $headers.Authorization = "Bearer $Token"
    }
    $parameters = @{
        Method = $Method
        Uri = "$BaseUrl$Path"
        Headers = $headers
    }
    if ($null -ne $Body) {
        $parameters.ContentType = "application/json"
        $parameters.Body = $Body | ConvertTo-Json -Depth 10
    }
    Invoke-RestMethod @parameters
}

if ($PdfPath -and -not (Test-Path -LiteralPath $PdfPath)) {
    throw "找不到验收用 PDF：$PdfPath"
}

$health = Invoke-RestMethod "$BaseUrl/actuator/health"
Assert-True ($health.status -eq "UP") "应用健康检查为 UP"

. "$PSScriptRoot\smoke-auth.ps1"
$suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$password = "Smoke123!"
$ownerName = "e2e_smoke_$suffix"
$otherName = "e2e_smoke_$($suffix + 1)"
$generatedPdf = $null
if (-not $PdfPath) {
    . "$PSScriptRoot\smoke-pdf.ps1"
    $generatedPdf = Join-Path ([IO.Path]::GetTempPath()) "ai-job-smoke-$suffix.pdf"
    New-SmokePdf $generatedPdf @("AI Job Smoke - Java Backend Engineer", "Skills: Java, Spring Boot, MySQL, Redis")
    $PdfPath = $generatedPdf
}

try {

$owner = Invoke-Api POST "/api/auth/register" -Body @{
    username = $ownerName
    password = Protect-SmokePassword $BaseUrl $password
    email = "$ownerName@example.com"
}
Assert-True ($owner.success -and $owner.data.token) "主用户注册并取得 JWT"
$ownerToken = $owner.data.token

$upload = Invoke-RestMethod -Method POST -Uri "$BaseUrl/api/resumes/upload" `
    -Headers @{ Authorization = "Bearer $ownerToken" } `
    -Form @{ file = Get-Item -LiteralPath $PdfPath }
Assert-True ($upload.success -and $upload.data.id) "PDF 上传成功"
$resumeId = $upload.data.id

$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
do {
    Start-Sleep -Milliseconds 500
    $resume = Invoke-Api GET "/api/resumes/$resumeId" -Token $ownerToken
    if ($resume.data.status -eq "FAILED") {
        throw "验收失败：简历解析失败：$($resume.data.errorMessage)"
    }
} while ($resume.data.status -ne "PARSED" -and (Get-Date) -lt $deadline)
Assert-True ($resume.data.status -eq "PARSED") "RabbitMQ 异步简历解析完成"

$request = @{
    jobDescription = "Java 后端开发，负责 Spring Boot、MySQL、Redis 和高并发业务优化。"
}
$created = Invoke-Api POST "/api/ai-jobs/resume-optimization/$resumeId" `
    -Token $ownerToken -Body $request
Assert-True ($created.success -and $created.data.id) "AI 后台任务创建成功"
$jobId = $created.data.id

do {
    Start-Sleep -Milliseconds 500
    $job = Invoke-Api GET "/api/ai-jobs/$jobId" -Token $ownerToken
} while ($job.data.status -notin @("SUCCEEDED", "FAILED") -and (Get-Date) -lt $deadline)
Assert-True ($job.data.status -eq "SUCCEEDED") "AI 任务执行成功"
Assert-True ($null -ne $job.data.result) "成功任务包含结构化结果"

$duplicate = Invoke-Api POST "/api/ai-jobs/resume-optimization/$resumeId" `
    -Token $ownerToken -Body $request
Assert-True ($duplicate.data.id -eq $jobId) "相同请求幂等复用原任务"

$other = Invoke-Api POST "/api/auth/register" -Body @{
    username = $otherName
    password = Protect-SmokePassword $BaseUrl $password
    email = "$otherName@example.com"
}
$foreign = Invoke-WebRequest -Method GET -Uri "$BaseUrl/api/ai-jobs/$jobId" `
    -Headers @{ Authorization = "Bearer $($other.data.token)" } `
    -SkipHttpErrorCheck
Assert-True ($foreign.StatusCode -eq 404) "其他用户无法读取任务（HTTP 404）"

[pscustomobject]@{
    Result = "PASSED"
    ResumeId = $resumeId
    JobId = $jobId
    JobStatus = $job.data.status
    ResultSource = $job.data.resultSource
    LatencyMs = $job.data.latencyMs
} | Format-List
} finally {
    & "$PSScriptRoot\cleanup-smoke-users.ps1" -Usernames $ownerName, $otherName
    if ($generatedPdf) {
        Remove-Item -LiteralPath $generatedPdf -Force -ErrorAction SilentlyContinue
    }
}
