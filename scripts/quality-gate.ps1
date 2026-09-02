[CmdletBinding()]
param(
    [string]$BaseUrl = "https://muzilizz.icu",
    [int]$HealthRequests = 30,
    [int]$Concurrency = 5,
    [switch]$SkipBuild,
    [switch]$Stress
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
