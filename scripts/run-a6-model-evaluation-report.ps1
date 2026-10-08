param(
    [ValidateSet("local-demo", "deepseek")]
    [string]$Provider = "local-demo",
    [string]$ModelName = $(if ($Provider -eq "deepseek") { "deepseek-chat" } else { "local-deterministic-baseline" }),
    [string]$BackendPath = (Join-Path $PSScriptRoot "..\backend"),
    [string]$EnvPath = (Join-Path $PSScriptRoot "..\.env"),
    [string]$OutputPath = (Join-Path $PSScriptRoot "..\.verification\a6-model-evaluation-report.json"),
    [switch]$AllowMissingKey,
    [switch]$AllowFailedEvaluation
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [Text.UTF8Encoding]::new()

function Get-EnvFileValue {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string]$Name
    )
    if (-not (Test-Path -LiteralPath $Path)) {
        return $null
    }
    foreach ($line in Get-Content -LiteralPath $Path) {
        if ($line -match "^\s*$([regex]::Escape($Name))\s*=") {
            return (($line -split "=", 2)[1]).Trim().Trim('"').Trim("'")
        }
    }
    return $null
}

function Resolve-ApiKey {
    $fromEnvironment = [Environment]::GetEnvironmentVariable("DEEPSEEK_API_KEY")
    if (-not [string]::IsNullOrWhiteSpace($fromEnvironment)) {
        return $fromEnvironment.Trim()
    }
    $fromProjectEnv = Get-EnvFileValue -Path $EnvPath -Name "DEEPSEEK_API_KEY"
    if (-not [string]::IsNullOrWhiteSpace($fromProjectEnv)) {
        return $fromProjectEnv.Trim()
    }
    $workspaceEnv = Resolve-Path -LiteralPath (Join-Path $PSScriptRoot "..\..\.env") -ErrorAction SilentlyContinue
    if ($workspaceEnv) {
        $fromWorkspaceEnv = Get-EnvFileValue -Path $workspaceEnv.Path -Name "DEEPSEEK_API_KEY"
        if (-not [string]::IsNullOrWhiteSpace($fromWorkspaceEnv)) {
            return $fromWorkspaceEnv.Trim()
        }
    }
    return ""
}

$resolvedBackend = Resolve-Path -LiteralPath $BackendPath
$apiKey = if ($Provider -eq "deepseek") { Resolve-ApiKey } else { "" }
$allowMissing = if ($AllowMissingKey) { "true" } else { "false" }
$failOnEvaluationFailure = if ($AllowFailedEvaluation) { "false" } else { "true" }

Push-Location $resolvedBackend
try {
    $previousApiKey = [Environment]::GetEnvironmentVariable("DEEPSEEK_API_KEY", "Process")
    if ($Provider -eq "deepseek") {
        [Environment]::SetEnvironmentVariable("DEEPSEEK_API_KEY", $apiKey, "Process")
    }
    $arguments = @(
        "-q",
        "-pl", "ai-core", "-am",
        "test-compile",
        "exec:java",
        "-Dexec.classpathScope=test",
        "-Dexec.mainClass=com.resumeai.modeleval.ModelEvaluationCli",
        "-Dexec.args=--provider=$Provider --model-name=$ModelName --output=$OutputPath --allow-missing-key=$allowMissing --fail-on-evaluation-failure=$failOnEvaluationFailure"
    )
    mvn.cmd @arguments
    if ($LASTEXITCODE -ne 0) {
        throw "A6 model evaluation report failed with exit code $LASTEXITCODE"
    }
    Write-Host "[PASS] A6 model evaluation report generated: $OutputPath" -ForegroundColor Green
} finally {
    if ($Provider -eq "deepseek") {
        [Environment]::SetEnvironmentVariable("DEEPSEEK_API_KEY", $previousApiKey, "Process")
    }
    Pop-Location
}
