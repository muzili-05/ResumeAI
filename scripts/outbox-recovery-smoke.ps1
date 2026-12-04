#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$JarPath = "$PSScriptRoot\..\backend\career-service-app\target\career-service-app-0.0.1-SNAPSHOT.jar",
    [string]$AiJarPath = "$PSScriptRoot\..\backend\career-ai-service-app\target\career-ai-service-app-0.0.1-SNAPSHOT.jar",
    [string]$PdfPath = "",
    [int]$AiPort = 18089,
    [int]$BadAppPort = 18081,
    [int]$GoodAppPort = 18082,
    [int]$UnavailableRabbitPort = 5679,
    [int]$TimeoutSeconds = 90
)

$ErrorActionPreference = "Stop"
$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$logPath = "$PSScriptRoot\..\tmp\outbox-smoke"
$aiProcess = $null
$badProcess = $null
$goodProcess = $null
$jwtSecret = [Convert]::ToBase64String(
    [Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
)
# 业务服务只通过内部 HTTP 调用 AI；本轮使用一次性内部令牌，不复用任何环境中的令牌。
$aiToken = [Convert]::ToBase64String(
    [Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
)
. "$PSScriptRoot\smoke-auth.ps1"
$businessEnvironment = @{
    JWT_SECRET = $jwtSecret
    AUTH_PASSWORD_RSA_PRIVATE_KEY = New-SmokeRsaPrivateKey
    AI_INTERNAL_TOKEN = $aiToken
    AI_SERVICE_BASE_URL = "http://127.0.0.1:$AiPort"
}

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) {
        throw "验收失败：$Message"
    }
    Write-Host "[PASS] $Message" -ForegroundColor Green
}

function Wait-Healthy {
    param([int]$Port)
    $deadline = (Get-Date).AddSeconds(30)
    do {
        try {
            $health = Invoke-RestMethod "http://localhost:$Port/actuator/health" -TimeoutSec 2
            if ($health.status -eq "UP") {
                return
            }
        } catch {
            Start-Sleep -Milliseconds 500
        }
    } while ((Get-Date) -lt $deadline)
    throw "端口 $Port 上的临时应用未健康启动"
}

function Stop-TestProcess {
    param([System.Diagnostics.Process]$Process)
    if ($null -ne $Process -and -not $Process.HasExited) {
        Stop-Process -Id $Process.Id
        $Process.WaitForExit()
    }
}

function Assert-PortFree {
    param([int]$Port)
    $listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    if ($null -ne $listener) {
        throw "验收端口 $Port 已被其他进程占用"
    }
}

function Query-OutboxState {
    param([long]$ResumeId, [bool]$IncludeSent)
    $fields = if ($IncludeSent) {
        "r.status,o.status,o.attempt_count,IF(o.sent_time IS NULL,0,1)"
    } else {
        "r.status,o.status,o.attempt_count"
    }
    $sql = @"
SELECT CONCAT_WS('|',$fields)
FROM resumes r
JOIN outbox_events o
  ON o.aggregate_id=r.id
 AND o.event_type='RESUME_PARSE_REQUESTED'
WHERE r.id=$ResumeId;
"@
    docker exec resumeai-mysql mysql -uresumeai -presumeai_dev `
        -Dresume_ai -N -e $sql 2>$null
}

foreach ($jar in $JarPath, $AiJarPath) {
    if (-not (Test-Path -LiteralPath $jar)) {
        throw "找不到后端 JAR，请先在 backend 目录执行 mvn.cmd -DskipTests package：$jar"
    }
}
if ($PdfPath -and -not (Test-Path -LiteralPath $PdfPath)) {
    throw "找不到验收用 PDF：$PdfPath"
}

Assert-PortFree $AiPort
Assert-PortFree $BadAppPort
Assert-PortFree $GoodAppPort
Assert-PortFree $UnavailableRabbitPort

New-Item -ItemType Directory -Force -Path $logPath | Out-Null
$stamp = Get-Date -Format "yyyyMMddHHmmss"
$username = $null
$passed = $false
# 未指定时生成一次性文本 PDF，结束后删除。
$generatedPdf = $null
if (-not $PdfPath) {
    . "$PSScriptRoot\smoke-pdf.ps1"
    $generatedPdf = Join-Path $logPath "resume-$stamp.pdf"
    New-SmokePdf $generatedPdf @('Outbox Smoke - Java Backend Engineer', 'Skills: Java, Spring Boot, MySQL, RabbitMQ')
    $PdfPath = $generatedPdf
}

try {
    $aiProcess = Start-Process java -ArgumentList @(
        "-jar", $AiJarPath,
        "--server.port=$AiPort"
    ) -Environment @{ AI_INTERNAL_TOKEN = $aiToken } `
        -WorkingDirectory $backendPath `
        -RedirectStandardOutput "$logPath\ai-$stamp.out.log" `
        -RedirectStandardError "$logPath\ai-$stamp.err.log" `
        -WindowStyle Hidden -PassThru
    Wait-Healthy $AiPort
    Assert-True $true "临时 AI 服务已启动"

    $badProcess = Start-Process java -ArgumentList @(
        "-jar", $JarPath,
        "--server.port=$BadAppPort",
        "--spring.rabbitmq.port=$UnavailableRabbitPort",
        "--management.health.rabbit.enabled=false",
        "--outbox.dispatch-delay-ms=500",
        "--outbox.initial-backoff-ms=500",
        "--outbox.max-backoff-ms=1000"
    ) -Environment $businessEnvironment `
        -WorkingDirectory $backendPath `
        -RedirectStandardOutput "$logPath\bad-$stamp.out.log" `
        -RedirectStandardError "$logPath\bad-$stamp.err.log" `
        -WindowStyle Hidden -PassThru
    Wait-Healthy $BadAppPort
    Assert-True $true "RabbitMQ 不可用的临时应用已启动"

    $suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $username = "outbox_$suffix"
    $register = Invoke-RestMethod -Method POST `
        -Uri "http://localhost:$BadAppPort/api/auth/register" `
        -ContentType "application/json" `
        -Body (@{
            username = $username
            password = Protect-SmokePassword "http://localhost:$BadAppPort" "Smoke123!"
            email = "$username@example.com"
        } | ConvertTo-Json)
    $token = $register.data.token

    $upload = Invoke-RestMethod -Method POST `
        -Uri "http://localhost:$BadAppPort/api/resumes/upload" `
        -Headers @{ Authorization = "Bearer $token" } `
        -Form @{ file = Get-Item -LiteralPath $PdfPath }
    $resumeId = [long]$upload.data.id
    Assert-True ($resumeId -gt 0) "RabbitMQ 不可用时上传事务仍成功"

    $deadline = (Get-Date).AddSeconds(15)
    do {
        Start-Sleep -Milliseconds 500
        $downState = Query-OutboxState $resumeId $false
    } while ($downState -notmatch "^PROCESSING\|PENDING\|[1-9]" -and (Get-Date) -lt $deadline)
    Assert-True ($downState -match "^PROCESSING\|PENDING\|[1-9]") `
        "事件留在 MySQL 并记录失败次数：$downState"

    Stop-TestProcess $badProcess
    $badProcess = $null
    Assert-PortFree $BadAppPort

    $goodProcess = Start-Process java -ArgumentList @(
        "-jar", $JarPath,
        "--server.port=$GoodAppPort",
        "--outbox.dispatch-delay-ms=500",
        "--outbox.initial-backoff-ms=500",
        "--outbox.max-backoff-ms=1000"
    ) -Environment $businessEnvironment `
        -WorkingDirectory $backendPath `
        -RedirectStandardOutput "$logPath\good-$stamp.out.log" `
        -RedirectStandardError "$logPath\good-$stamp.err.log" `
        -WindowStyle Hidden -PassThru
    Wait-Healthy $GoodAppPort

    # 直接复用故障实例签发的 Token，同时验证 JWT 不再绑定单个 JVM 启动周期。
    $initialDetail = Invoke-RestMethod -Method GET `
        -Uri "http://localhost:$GoodAppPort/api/resumes/$resumeId" `
        -Headers @{ Authorization = "Bearer $token" }
    Assert-True ($null -ne $initialDetail.data) "应用重启后原 JWT 仍可访问受保护资源"

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        Start-Sleep -Milliseconds 500
        $detail = Invoke-RestMethod -Method GET `
            -Uri "http://localhost:$GoodAppPort/api/resumes/$resumeId" `
            -Headers @{ Authorization = "Bearer $token" }
        $resumeStatus = $detail.data.status
    } while ($resumeStatus -eq "PROCESSING" -and (Get-Date) -lt $deadline)

    $recoveredState = Query-OutboxState $resumeId $true
    Assert-True ($resumeStatus -eq "PARSED") "RabbitMQ 恢复后简历完成解析"
    Assert-True ($recoveredState -match "^PARSED\|SENT\|[1-9][0-9]*\|1$") `
        "原事件自动补发并记录发送时间：$recoveredState"

    $passed = $true
    [pscustomobject]@{
        Result = "PASSED"
        ResumeId = $resumeId
        BrokerDownState = $downState
        RecoveredState = $recoveredState
    } | Format-List
} finally {
    Stop-TestProcess $badProcess
    Stop-TestProcess $goodProcess
    Stop-TestProcess $aiProcess
    # 本轮测试数据一律删除；日志只在失败时保留用于排查。
    if ($username) {
        & "$PSScriptRoot\cleanup-smoke-users.ps1" -Usernames $username
    }
    if ($passed) {
        Get-ChildItem -LiteralPath $logPath -Filter "*-$stamp.*.log" | Remove-Item -Force
    }
    if ($generatedPdf) {
        Remove-Item -LiteralPath $generatedPdf -Force -ErrorAction SilentlyContinue
    }
    if (-not (Get-ChildItem -LiteralPath $logPath)) {
        Remove-Item -LiteralPath $logPath
    }
}
