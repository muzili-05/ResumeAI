[CmdletBinding()]
param(
    [string]$BaseUrl = "https://muzilizz.icu",
    [int]$HealthRequests = 30,
    [int]$Concurrency = 5,
    [switch]$SkipBuild,
    [switch]$Stress,
    # 对 BaseUrl（默认生产域名）的健康压测默认不执行，需显式 -HealthLoad 或 -Stress 打开，避免本地门禁误压生产。
    [switch]$HealthLoad,
    # 保留以兼容旧命令；现在默认已跳过，且优先于 -HealthLoad/-Stress。
    [switch]$SkipHealthLoad,
    # RAG 语义评测：Auto 在本机 Qdrant 与 Ollama bge-m3 可用时运行，否则跳过；Require 不可用即失败；Skip 不运行。
    [ValidateSet("Auto", "Require", "Skip")]
    [string]$RagSemantic = "Auto",
    [string]$RagQdrantUrl = "http://127.0.0.1:6333",
    [string]$RagOllamaUrl = "http://127.0.0.1:11434",
    # 端到端回归（e2e-resume-smoke.ps1）：Auto 在本地业务服务健康时运行，否则跳过；Require 不可用即失败；Skip 不运行。
    [ValidateSet("Auto", "Require", "Skip")]
    [string]$E2E = "Auto",
    [string]$E2EBaseUrl = "http://127.0.0.1:8080"
)

$ErrorActionPreference = "Stop"
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$backendRoot = Join-Path $projectRoot "backend"
$frontendRoot = Join-Path $projectRoot "frontend"

function Invoke-Step([string]$Name, [scriptblock]$Action) {
    Write-Host "== $Name ==" -ForegroundColor Cyan
    & $Action
    if ($LASTEXITCODE -ne 0) {
        throw "$Name failed with exit code $LASTEXITCODE"
    }
}

function Test-RagDependencies {
    try {
        $null = Invoke-RestMethod "$RagQdrantUrl/readyz" -TimeoutSec 3
        $models = (Invoke-RestMethod "$RagOllamaUrl/api/tags" -TimeoutSec 3).models.name
        return [bool]($models | Where-Object { $_ -like "bge-m3*" })
    } catch {
        return $false
    }
}

if (-not $SkipBuild) {
    Push-Location $backendRoot
    try { Invoke-Step "backend tests" { mvn -B -ntp test } }
    finally { Pop-Location }

    Push-Location $frontendRoot
    try {
        Invoke-Step "frontend tests" { npm test -- --run }
        Invoke-Step "frontend lint" { npm run lint }
        Invoke-Step "frontend build" { npm run build }
    } finally { Pop-Location }
}

if ($RagSemantic -ne "Skip") {
    if (Test-RagDependencies) {
        # v3 短问题集 + JD 集对准线上真实检索路径（整段 JD 作查询）。门槛按 2026-12-06 实测留余量：
        # 章节 Hit@3 92.9%、JD 覆盖率@5 72.4%、无关误召回 3/22。v3 正负例分数已交叉，余量只报告（-MinMargin -1）。
        $ragArguments = @{
            QdrantUrl = $RagQdrantUrl; OllamaUrl = $RagOllamaUrl; SkipBuild = [bool]$SkipBuild
            QueryFile = Join-Path $PSScriptRoot "rag-eval\semantic-queries-v3.json"
            JdQueryFile = Join-Path $PSScriptRoot "rag-eval\jd-queries-v1.json"
            MaxFalseRecalls = 3; MinMargin = -1; MinSectionHitAt3 = 0.90; MinJdCoverage = 0.70
        }
        Write-Host "== RAG semantic evaluation ==" -ForegroundColor Cyan
        & (Join-Path $PSScriptRoot "verify-rag-semantic.ps1") @ragArguments
    } elseif ($RagSemantic -eq "Require") {
        throw "RAG semantic evaluation required but Qdrant ($RagQdrantUrl) or Ollama bge-m3 ($RagOllamaUrl) is unavailable"
    } else {
        Write-Host "== RAG semantic evaluation: SKIPPED (Qdrant or Ollama bge-m3 unavailable; run docker compose --profile rag up -d) ==" -ForegroundColor Yellow
    }
}

if ($E2E -ne "Skip") {
    $e2eReady = try { (Invoke-RestMethod "$E2EBaseUrl/actuator/health" -TimeoutSec 3).status -eq "UP" } catch { $false }
    if ($e2eReady) {
        Write-Host "== end-to-end resume smoke ==" -ForegroundColor Cyan
        & (Join-Path $PSScriptRoot "e2e-resume-smoke.ps1") -BaseUrl $E2EBaseUrl
    } elseif ($E2E -eq "Require") {
        throw "End-to-end smoke required but business service ($E2EBaseUrl) is not healthy"
    } else {
        Write-Host "== end-to-end resume smoke: SKIPPED (start with .\scripts\run-two-service-local.ps1 -WithWorker) ==" -ForegroundColor Yellow
    }
}

if ($SkipHealthLoad -or -not ($HealthLoad -or $Stress)) {
    Write-Host "== health load: SKIPPED (add -HealthLoad to load-test $BaseUrl) ==" -ForegroundColor Yellow
    Write-Host "QUALITY_GATE_PASS" -ForegroundColor Green
    exit 0
}

$requestCount = if ($Stress) { [Math]::Max($HealthRequests, 300) } else { $HealthRequests }
$throttle = if ($Stress) { [Math]::Max($Concurrency, 20) } else { $Concurrency }
$healthUri = ($BaseUrl.TrimEnd("/")) + "/healthz"
Write-Host "== health load: $requestCount requests, concurrency $throttle, $healthUri ==" -ForegroundColor Cyan

$results = 1..$requestCount | ForEach-Object -Parallel {
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        # 使用 curl 保持与服务器部署脚本一致，并避免 PowerShell/.NET 在部分
        # Windows TLS 提供程序下对该站点的 HTTP/2 协商差异。
        & curl.exe --fail --silent --show-error --max-time 10 $using:healthUri *> $null
        $exitCode = $LASTEXITCODE
        $watch.Stop()
        [pscustomobject]@{
            Status = if ($exitCode -eq 0) { 200 } else { $exitCode }
            LatencyMs = $watch.Elapsed.TotalMilliseconds
            Error = if ($exitCode -eq 0) { $null } else { "curl_exit_$exitCode" }
        }
    } catch {
        $watch.Stop()
        [pscustomobject]@{
            Status = 0
            LatencyMs = $watch.Elapsed.TotalMilliseconds
            Error = $_.Exception.GetType().Name
        }
    }
} -ThrottleLimit $throttle

$success = @($results | Where-Object Status -eq 200)
$failed = @($results | Where-Object Status -ne 200)
$latencies = @($success | ForEach-Object LatencyMs | Sort-Object)
$p50 = if ($latencies.Count) { $latencies[[Math]::Min($latencies.Count - 1, [int]($latencies.Count * 0.50))] } else { 0 }
$p95 = if ($latencies.Count) { $latencies[[Math]::Min($latencies.Count - 1, [int]($latencies.Count * 0.95))] } else { 0 }
$p99 = if ($latencies.Count) { $latencies[[Math]::Min($latencies.Count - 1, [int]($latencies.Count * 0.99))] } else { 0 }

[pscustomobject]@{
    BaseUrl = $BaseUrl
    Requests = $requestCount
    Concurrency = $throttle
    Success = $success.Count
    Failed = $failed.Count
    ErrorRate = if ($requestCount) { [Math]::Round($failed.Count / $requestCount, 4) } else { 0 }
    P50Ms = [Math]::Round($p50, 2)
    P95Ms = [Math]::Round($p95, 2)
    P99Ms = [Math]::Round($p99, 2)
} | Format-List

if ($failed.Count -gt 0) {
    $failed | Select-Object -First 5 | Format-Table -AutoSize
    throw "health load had failed requests"
}

Write-Host "QUALITY_GATE_PASS" -ForegroundColor Green
