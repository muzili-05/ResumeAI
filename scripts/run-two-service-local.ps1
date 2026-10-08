[CmdletBinding()]
param(
    [ValidateSet('Start', 'Stop', 'Status')]
    [string]$Action = 'Start',
    [string]$InternalToken = 'local-two-service-token-change-me-20260921',
    [int]$BusinessPort = 8080,
    [int]$AiPort = 8081,
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$backend = Join-Path $root 'backend'
$stateDir = Join-Path $backend 'target/two-service-local'
$stateFile = Join-Path $stateDir 'processes.json'
$businessJar = Join-Path $backend 'career-service-app/target/career-service-app-0.0.1-SNAPSHOT.jar'
$aiJar = Join-Path $backend 'career-ai-service-app/target/career-ai-service-app-0.0.1-SNAPSHOT.jar'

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
        BusinessHealthy = Test-HttpHealth $BusinessPort
        AiHealthy = Test-HttpHealth $AiPort
    } | Format-List
    exit 0
}

if ($Action -eq 'Stop') {
    $state = Read-State
    if ($null -eq $state) {
        Write-Host 'No recorded two-service processes.'
        exit 0
    }
    Stop-RecordedProcess ([int]$state.businessPid) $businessJar
    Stop-RecordedProcess ([int]$state.aiPid) $aiJar
    Remove-Item -LiteralPath $stateFile -Force
    Write-Host 'Recorded two-service processes stopped.' -ForegroundColor Green
    exit 0
}

if ($InternalToken.Length -lt 32) {
    throw 'InternalToken must contain at least 32 characters.'
}
if (Get-NetTCPConnection -LocalPort $BusinessPort,$AiPort -State Listen -ErrorAction SilentlyContinue) {
    throw "Port $BusinessPort or $AiPort is already in use."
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
$saved = @{}
foreach ($name in 'AI_INTERNAL_TOKEN','AI_MODEL_PROVIDER','RAG_ENABLED','AI_SERVICE_BASE_URL','SERVER_PORT') {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}

$aiProcess = $null
$businessProcess = $null
try {
    $env:AI_INTERNAL_TOKEN = $InternalToken
    $env:AI_MODEL_PROVIDER = 'local-demo'
    $env:RAG_ENABLED = 'false'
    $env:SERVER_PORT = [string]$AiPort
    $aiProcess = Start-Process java -ArgumentList '-jar', $aiJar -WorkingDirectory $backend `
        -RedirectStandardOutput $aiOut -RedirectStandardError $aiError -WindowStyle Hidden -PassThru
    Wait-HttpHealth $AiPort 'career-ai-service'

    $env:AI_SERVICE_BASE_URL = "http://127.0.0.1:$AiPort"
    $env:SERVER_PORT = [string]$BusinessPort
    $businessProcess = Start-Process java -ArgumentList '-jar', $businessJar -WorkingDirectory $backend `
        -RedirectStandardOutput $businessOut -RedirectStandardError $businessError -WindowStyle Hidden -PassThru
    Wait-HttpHealth $BusinessPort 'career-service'

    @{
        businessPid = $businessProcess.Id
        aiPid = $aiProcess.Id
        businessPort = $BusinessPort
        aiPort = $AiPort
        startedAt = [DateTimeOffset]::Now.ToString('O')
    } | ConvertTo-Json | Set-Content -LiteralPath $stateFile -Encoding UTF8
    Write-Host "Two services are healthy. State: $stateFile" -ForegroundColor Green
} catch {
    if ($null -ne $businessProcess -and -not $businessProcess.HasExited) { Stop-Process -Id $businessProcess.Id }
    if ($null -ne $aiProcess -and -not $aiProcess.HasExited) { Stop-Process -Id $aiProcess.Id }
    throw
} finally {
    foreach ($name in $saved.Keys) {
        [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process')
    }
}
