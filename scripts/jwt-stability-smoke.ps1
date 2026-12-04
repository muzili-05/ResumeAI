#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$JarPath = "$PSScriptRoot\..\backend\career-service-app\target\career-service-app-0.0.1-SNAPSHOT.jar",
    [int]$InstanceAPort = 18083,
    [int]$InstanceBPort = 18084,
    [int]$DifferentKeyPort = 18085,
    [int]$StartupTimeoutSeconds = 45
)

$ErrorActionPreference = "Stop"
$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$logPath = "$PSScriptRoot\..\tmp\jwt-stability-smoke"
# 本脚本不调用 AI；业务服务启动要求内部令牌，使用一次性随机值。
$aiToken = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
. "$PSScriptRoot\smoke-auth.ps1"
# 登录密码 RSA 私钥：所有临时实例共用一把，和 JWT 共享密钥是同一个道理。
$passwordRsaKey = New-SmokeRsaPrivateKey
$instanceA = $null
$instanceB = $null
$restartedA = $null
$differentKeyInstance = $null

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) {
        throw "验收失败：$Message"
    }
    Write-Host "[PASS] $Message" -ForegroundColor Green
}

function New-RandomJwtSecret {
    return [Convert]::ToBase64String(
        [Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
    )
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

function Wait-Healthy {
    param(
        [int]$Port,
        [System.Diagnostics.Process]$Process
    )
    $deadline = (Get-Date).AddSeconds($StartupTimeoutSeconds)
    do {
        if ($Process.HasExited) {
            throw "端口 $Port 的临时应用提前退出，请检查验收日志"
        }
        try {
            $health = Invoke-RestMethod "http://localhost:$Port/actuator/health" -TimeoutSec 2
            if ($health.status -eq "UP") {
                return
            }
        } catch {
            Start-Sleep -Milliseconds 500
        }
    } while ((Get-Date) -lt $deadline)
    throw "端口 $Port 上的临时应用未在限定时间内健康启动"
}

function Start-TestInstance {
    param(
        [string]$Name,
        [int]$Port,
        [string]$Secret,
        [string]$Stamp
    )
    Assert-PortFree $Port
    $process = $null
    try {
        $process = Start-Process java -ArgumentList @(
            "-jar", $JarPath,
            "--server.port=$Port",
            "--management.health.rabbit.enabled=false",
            "--outbox.dispatch-delay-ms=60000",
            "--ai.jobs.dispatch-delay-ms=60000"
        ) -Environment @{ JWT_SECRET = $Secret; AI_INTERNAL_TOKEN = $aiToken; AUTH_PASSWORD_RSA_PRIVATE_KEY = $passwordRsaKey } `
            -WorkingDirectory $backendPath `
            -RedirectStandardOutput "$logPath\$Name-$Stamp.out.log" `
            -RedirectStandardError "$logPath\$Name-$Stamp.err.log" `
            -WindowStyle Hidden -PassThru
        Wait-Healthy -Port $Port -Process $process
        return $process
    } catch {
        Stop-TestProcess $process
        throw
    }
}

function Get-ProtectedStatus {
    param(
        [int]$Port,
        [AllowEmptyString()][string]$Token
    )
    $headers = @{}
    if (-not [string]::IsNullOrWhiteSpace($Token)) {
        $headers.Authorization = "Bearer $Token"
    }
    $response = Invoke-WebRequest -Method GET `
        -Uri "http://localhost:$Port/api/resumes" `
        -Headers $headers `
        -SkipHttpErrorCheck `
        -TimeoutSec 5
    return [int]$response.StatusCode
}

if (-not (Test-Path -LiteralPath $JarPath)) {
    throw "找不到后端 JAR，请先执行 mvn.cmd -DskipTests package：$JarPath"
}

Assert-PortFree $InstanceAPort
Assert-PortFree $InstanceBPort
Assert-PortFree $DifferentKeyPort

New-Item -ItemType Directory -Force -Path $logPath | Out-Null
$stamp = Get-Date -Format "yyyyMMddHHmmss"
$username = $null
$passed = $false
$sharedSecret = New-RandomJwtSecret
$differentSecret = New-RandomJwtSecret
$tokenA = $null
$tokenB = $null

try {
    $instanceA = Start-TestInstance "instance-a" $InstanceAPort $sharedSecret $stamp
    $instanceB = Start-TestInstance "instance-b" $InstanceBPort $sharedSecret $stamp

    $suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $username = "jwt_smoke_$suffix"
    $register = Invoke-RestMethod -Method POST `
        -Uri "http://localhost:$InstanceAPort/api/auth/register" `
        -ContentType "application/json" `
        -Body (@{
            username = $username
            password = Protect-SmokePassword "http://localhost:$InstanceAPort" "Smoke123!"
            email = "$username@example.com"
        } | ConvertTo-Json)
    $tokenA = $register.data.token
    Assert-True (-not [string]::IsNullOrWhiteSpace($tokenA)) "实例 A 成功签发 JWT"

    $instanceAStatus = Get-ProtectedStatus $InstanceAPort $tokenA
    $instanceBStatus = Get-ProtectedStatus $InstanceBPort $tokenA
    Assert-True ($instanceAStatus -eq 200) "JWT 可访问签发它的实例 A"
    Assert-True ($instanceBStatus -eq 200) "同配置实例 B 可验证实例 A 签发的 JWT"

    $login = Invoke-RestMethod -Method POST `
        -Uri "http://localhost:$InstanceBPort/api/auth/login" `
        -ContentType "application/json" `
        -Body (@{
            username = $username
            # 故意用实例 A 的公钥加密、发给实例 B：私钥一致时 B 才能解开。
            password = Protect-SmokePassword "http://localhost:$InstanceAPort" "Smoke123!"
        } | ConvertTo-Json)
    $tokenB = $login.data.token
    $reverseStatus = Get-ProtectedStatus $InstanceAPort $tokenB
    Assert-True ($reverseStatus -eq 200) "实例 A 可验证实例 B 签发的 JWT"

    Stop-TestProcess $instanceA
    $instanceA = $null
    Assert-PortFree $InstanceAPort
    $restartedA = Start-TestInstance "instance-a-restarted" $InstanceAPort $sharedSecret $stamp
    $restartStatus = Get-ProtectedStatus $InstanceAPort $tokenA
    Assert-True ($restartStatus -eq 200) "实例 A 重启后原 JWT 在有效期内仍然可用"

    $differentKeyInstance = Start-TestInstance `
        "instance-different-key" $DifferentKeyPort $differentSecret $stamp
    $differentKeyStatus = Get-ProtectedStatus $DifferentKeyPort $tokenA
    Assert-True ($differentKeyStatus -eq 401) "不同密钥实例拒绝原 JWT"

    $tamperedParts = $tokenA.Split(".")
    Assert-True ($tamperedParts.Count -eq 3) "待篡改 Token 使用标准三段 JWT 格式"
    $signature = $tamperedParts[2]
    $replacement = if ($signature[0] -eq "A") { "B" } else { "A" }
    $tamperedParts[2] = "$replacement$($signature.Substring(1))"
    $tamperedToken = [string]::Join(".", $tamperedParts)
    $tamperedStatus = Get-ProtectedStatus $InstanceAPort $tamperedToken
    $missingStatus = Get-ProtectedStatus $InstanceAPort ""
    Assert-True ($tamperedStatus -eq 401) "篡改 JWT 返回 401"
    Assert-True ($missingStatus -eq 401) "缺少 JWT 返回 401"

    Stop-TestProcess $instanceB
    Stop-TestProcess $restartedA
    Stop-TestProcess $differentKeyInstance

    $logFiles = Get-ChildItem -LiteralPath $logPath -Filter "*-$stamp.*.log"
    Assert-True ($logFiles.Count -gt 0) "已收集临时应用日志用于敏感信息检查"
    $sensitiveValues = @(
        $sharedSecret, $differentSecret, $tokenA, $tokenB, $tamperedToken
    )
    $sensitiveValueLeaked = $false
    foreach ($sensitiveValue in $sensitiveValues) {
        $matchedLine = $logFiles |
            Select-String -SimpleMatch $sensitiveValue |
            Select-Object -First 1
        if ($null -ne $matchedLine) {
            $sensitiveValueLeaked = $true
            break
        }
    }
    Assert-True (-not $sensitiveValueLeaked) "临时应用日志未记录完整 JWT 或签名密钥"

    $passed = $true
    [pscustomobject]@{
        Result = "PASSED"
        InstanceA = $instanceAStatus
        InstanceBSharedSecret = $instanceBStatus
        ReverseVerification = $reverseStatus
        RestartedA = $restartStatus
        DifferentSecret = $differentKeyStatus
        TamperedToken = $tamperedStatus
        MissingToken = $missingStatus
    } | Format-List
} finally {
    Stop-TestProcess $instanceA
    Stop-TestProcess $instanceB
    Stop-TestProcess $restartedA
    Stop-TestProcess $differentKeyInstance
    # 本轮测试数据一律删除；日志只在失败时保留用于排查。
    if ($username) {
        & "$PSScriptRoot\cleanup-smoke-users.ps1" -Usernames $username
    }
    if ($passed) {
        Get-ChildItem -LiteralPath $logPath -Filter "*-$stamp.*.log" | Remove-Item -Force
    }
    if (-not (Get-ChildItem -LiteralPath $logPath)) {
        Remove-Item -LiteralPath $logPath
    }
}
