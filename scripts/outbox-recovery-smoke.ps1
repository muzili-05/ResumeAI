#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$JarPath = "$PSScriptRoot\..\backend\target\resumeai-app-0.0.1-SNAPSHOT.jar",
    [string]$PdfPath = "",
    [int]$BadAppPort = 18081,
    [int]$GoodAppPort = 18082,
    [int]$UnavailableRabbitPort = 5679,
    [int]$TimeoutSeconds = 90
)

$ErrorActionPreference = "Stop"
$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$logPath = "$PSScriptRoot\..\tmp\outbox-smoke"
$badProcess = $null
$goodProcess = $null
$jwtSecret = [Convert]::ToBase64String(
    [Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
)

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

if (-not $PdfPath) {
    $PdfPath = Get-ChildItem "$PSScriptRoot\..\data\resumes" -Filter *.pdf |
        Select-Object -First 1 -ExpandProperty FullName
}
if (-not (Test-Path -LiteralPath $JarPath)) {
    throw "找不到后端 JAR，请先执行 mvn.cmd package：$JarPath"
}
if (-not $PdfPath -or -not (Test-Path -LiteralPath $PdfPath)) {
    throw "找不到验收用 PDF，请通过 -PdfPath 指定文件"
}

Assert-PortFree $BadAppPort
Assert-PortFree $GoodAppPort
Assert-PortFree $UnavailableRabbitPort

New-Item -ItemType Directory -Force -Path $logPath | Out-Null
$stamp = Get-Date -Format "yyyyMMddHHmmss"

try {
    $badProcess = Start-Process java -ArgumentList @(
        "-jar", $JarPath,
        "--server.port=$BadAppPort",
        "--spring.rabbitmq.port=$UnavailableRabbitPort",
        "--management.health.rabbit.enabled=false",
        "--outbox.dispatch-delay-ms=500",
        "--outbox.initial-backoff-ms=500",
        "--outbox.max-backoff-ms=1000"
    ) -Environment @{ JWT_SECRET = $jwtSecret } `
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
            password = "Smoke123!"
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
    ) -Environment @{ JWT_SECRET = $jwtSecret } `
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

    [pscustomobject]@{
        Result = "PASSED"
        ResumeId = $resumeId
        BrokerDownState = $downState
        RecoveredState = $recoveredState
    } | Format-List
} finally {
    Stop-TestProcess $badProcess
    Stop-TestProcess $goodProcess
}
