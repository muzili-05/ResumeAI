[CmdletBinding()]
param(
    [ValidateSet('Start', 'Stop', 'Status')]
    [string]$Action = 'Start',
    [string]$InternalToken = 'local-two-service-token-change-me-20260921',
    [int]$BusinessPort = 8080,
    [int]$AiPort = 8081,
    [int]$WorkerPort = 8082,
    # 额外启动简历解析 Worker：业务进程不再消费解析队列，由 Worker 消费（与生产 resume-worker 角色一致）。
    [switch]$WithWorker,
    # 用本机 agy 命令行（Hydrogen 低档）代替本地演示模型。
    [switch]$UseAgy,
    # 打开知识库检索；需要本地 Qdrant 和 Ollama 已启动。
    [switch]$UseRag,
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$backend = Join-Path $root 'backend'
$stateDir = Join-Path $backend 'target/two-service-local'
$stateFile = Join-Path $stateDir 'processes.json'
$businessJar = Join-Path $backend 'career-service-app/target/career-service-app-0.0.1-SNAPSHOT.jar'
$aiJar = Join-Path $backend 'career-ai-service-app/target/career-ai-service-app-0.0.1-SNAPSHOT.jar'
# Worker 复用业务制品，只通过环境变量切换角色。
$workerRoleEnvironment = [ordered]@{
    PUBLIC_API_ENABLED = 'false'
    RESUME_CONSUMER_ENABLED = 'true'
    OUTBOX_PUBLISHER_ENABLED = 'false'
    AI_JOB_DISPATCHER_ENABLED = 'false'
    FLYWAY_ENABLED = 'false'
}

function Test-HttpHealth([int]$Port) {
    try {
        $health = Invoke-RestMethod "http://127.0.0.1:$Port/actuator/health" -TimeoutSec 2
        return $health.status -eq 'UP'
    } catch {
        return $false
    }
}

function Wait-HttpHealth([int]$Port, [string]$Name, [int]$TimeoutSeconds = 45) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        if (Test-HttpHealth $Port) { return }
        Start-Sleep -Milliseconds 500
    } while ((Get-Date) -lt $deadline)
    throw "$Name did not become healthy on port $Port within $TimeoutSeconds seconds."
}

function Read-State {
    if (-not (Test-Path -LiteralPath $stateFile -PathType Leaf)) { return $null }
    return Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
}

function Stop-RecordedProcess([int]$ProcessId, [string]$ExpectedJar) {
    $process = Get-CimInstance Win32_Process -Filter "ProcessId = $ProcessId" -ErrorAction SilentlyContinue
    if ($null -eq $process) { return }
    $expected = [IO.Path]::GetFullPath($ExpectedJar)
    if (-not ([string]$process.CommandLine).Contains($expected, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to stop PID $ProcessId because its command line does not contain $expected."
    }
    Stop-Process -Id $ProcessId
    Wait-Process -Id $ProcessId -Timeout 15 -ErrorAction SilentlyContinue
}

if ($Action -eq 'Status') {
    $state = Read-State
    [pscustomobject]@{
        StateFile = $stateFile
        BusinessPid = $state.businessPid
        AiPid = $state.aiPid
        WorkerPid = $state.workerPid
        BusinessHealthy = Test-HttpHealth $BusinessPort
        AiHealthy = Test-HttpHealth $AiPort
        WorkerHealthy = if ($state.workerPid) { Test-HttpHealth ([int]$state.workerPort) } else { $null }
    } | Format-List
    exit 0
}

if ($Action -eq 'Stop') {
    $state = Read-State
    if ($null -eq $state) {
        Write-Host 'No recorded two-service processes.'
        exit 0
    }
    # 先停 Worker，避免业务进程停止后仍有消费者处理消息。
    if ($state.workerPid) { Stop-RecordedProcess ([int]$state.workerPid) $businessJar }
    Stop-RecordedProcess ([int]$state.businessPid) $businessJar
    Stop-RecordedProcess ([int]$state.aiPid) $aiJar
    Remove-Item -LiteralPath $stateFile -Force
    Write-Host 'Recorded local processes stopped.' -ForegroundColor Green
    exit 0
}

if ($InternalToken.Length -lt 32) {
    throw 'InternalToken must contain at least 32 characters.'
}
$ports = @($BusinessPort, $AiPort) + $(if ($WithWorker) { @($WorkerPort) } else { @() })
if (Get-NetTCPConnection -LocalPort $ports -State Listen -ErrorAction SilentlyContinue) {
    throw "One of ports $($ports -join ', ') is already in use."
}

if (-not $SkipBuild) {
    Push-Location $backend
    try { & mvn.cmd -DskipTests package }
    finally { Pop-Location }
    if ($LASTEXITCODE -ne 0) { throw 'Maven package failed.' }
}
foreach ($jar in $businessJar,$aiJar) {
    if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw "Missing executable jar: $jar" }
}

New-Item -ItemType Directory -Force -Path $stateDir | Out-Null
$aiOut = Join-Path $stateDir 'ai-service.out.log'
$aiError = Join-Path $stateDir 'ai-service.err.log'
$businessOut = Join-Path $stateDir 'career-service.out.log'
$businessError = Join-Path $stateDir 'career-service.err.log'
$workerOut = Join-Path $stateDir 'resume-worker.out.log'
$workerError = Join-Path $stateDir 'resume-worker.err.log'
$saved = @{}
foreach ($name in @('AI_INTERNAL_TOKEN','AI_MODEL_PROVIDER','AI_MODEL_NAME','AI_JOB_MODEL_NAME','RESUME_CACHE_SCHEMAVERSION','RAG_ENABLED','AI_SERVICE_BASE_URL','SERVER_PORT') + @($workerRoleEnvironment.Keys)) {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}

$aiProcess = $null
$businessProcess = $null
$workerProcess = $null
try {
    $env:AI_INTERNAL_TOKEN = $InternalToken
    $env:AI_MODEL_PROVIDER = if ($UseAgy) { 'agy' } else { 'local-demo' }
    if ($UseAgy) {
        $env:AI_MODEL_NAME = 'gemini-4-hydrogen-low'
        # 分析任务按模型名去重，不一起改会直接返回旧模型的结果。
        $env:AI_JOB_MODEL_NAME = $env:AI_MODEL_NAME
        # Redis 里的分析结果缓存不区分模型，换一个版本号隔开。
        $env:RESUME_CACHE_SCHEMAVERSION = 'agy'
    }
    $env:RAG_ENABLED = if ($UseRag) { 'true' } else { 'false' }
    $env:SERVER_PORT = [string]$AiPort
    # JDK 17 在中文 Windows 上默认按 GBK 写日志，重定向到文件后用 UTF-8 打开会乱码，所以三个进程都显式指定 UTF-8。
    $aiProcess = Start-Process java -ArgumentList '-Dfile.encoding=UTF-8', '-jar', $aiJar -WorkingDirectory $backend `
        -RedirectStandardOutput $aiOut -RedirectStandardError $aiError -WindowStyle Hidden -PassThru
    Wait-HttpHealth $AiPort 'career-ai-service'

    $env:AI_SERVICE_BASE_URL = "http://127.0.0.1:$AiPort"
    $env:SERVER_PORT = [string]$BusinessPort
    # 有 Worker 时业务进程只发布 Outbox，不消费解析队列。
    $env:RESUME_CONSUMER_ENABLED = if ($WithWorker) { 'false' } else { 'true' }
    $businessProcess = Start-Process java -ArgumentList '-Dfile.encoding=UTF-8', '-jar', $businessJar -WorkingDirectory $backend `
        -RedirectStandardOutput $businessOut -RedirectStandardError $businessError -WindowStyle Hidden -PassThru
    Wait-HttpHealth $BusinessPort 'career-service'

    if ($WithWorker) {
        foreach ($entry in $workerRoleEnvironment.GetEnumerator()) {
            [Environment]::SetEnvironmentVariable($entry.Key, $entry.Value, 'Process')
        }
        $env:SERVER_PORT = [string]$WorkerPort
        $workerProcess = Start-Process java -ArgumentList '-Dfile.encoding=UTF-8', '-jar', $businessJar -WorkingDirectory $backend `
            -RedirectStandardOutput $workerOut -RedirectStandardError $workerError -WindowStyle Hidden -PassThru
        Wait-HttpHealth $WorkerPort 'resume-worker'
    }

    @{
        businessPid = $businessProcess.Id
        aiPid = $aiProcess.Id
        businessPort = $BusinessPort
        aiPort = $AiPort
        workerPid = $(if ($workerProcess) { $workerProcess.Id } else { $null })
        workerPort = $(if ($WithWorker) { $WorkerPort } else { $null })
        startedAt = [DateTimeOffset]::Now.ToString('O')
    } | ConvertTo-Json | Set-Content -LiteralPath $stateFile -Encoding UTF8
    Write-Host "Local services are healthy$(if ($WithWorker) { ' (with resume-worker)' }). State: $stateFile" -ForegroundColor Green
} catch {
    if ($null -ne $workerProcess -and -not $workerProcess.HasExited) { Stop-Process -Id $workerProcess.Id }
    if ($null -ne $businessProcess -and -not $businessProcess.HasExited) { Stop-Process -Id $businessProcess.Id }
    if ($null -ne $aiProcess -and -not $aiProcess.HasExited) { Stop-Process -Id $aiProcess.Id }
    throw
} finally {
    # 原本没有的变量要删掉：PowerShell 把 $null 传给 .NET 时会变成空字符串，留下空值变量，下次在同一窗口启动时 Spring 绑定 FLYWAY_ENABLED 等布尔配置会失败。
    foreach ($name in $saved.Keys) {
        if ($null -eq $saved[$name]) { Remove-Item "Env:$name" -ErrorAction SilentlyContinue }
        else { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
    }
}
