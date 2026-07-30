param(
    [string]$EnvPath = (Join-Path $PSScriptRoot "..\.env"),
    [string]$BaseUrl = "https://api.deepseek.com",
    [string]$Model = "deepseek-chat",
    [string]$EvidencePath = (Join-Path $PSScriptRoot "..\.verification\a6-real-provider-smoke.json"),
    [ValidateRange(5, 120)]
    [int]$TimeoutSeconds = 30,
    [switch]$AllowMissingKey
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

function Write-Evidence {
    param([Parameter(Mandatory = $true)][hashtable]$Data)
    $directory = Split-Path -Parent $EvidencePath
    if (-not (Test-Path -LiteralPath $directory)) {
        New-Item -ItemType Directory -Path $directory | Out-Null
    }
    $Data | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $EvidencePath -Encoding UTF8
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
    return $null
}

$apiKey = Resolve-ApiKey
if ([string]::IsNullOrWhiteSpace($apiKey)) {
    $evidence = @{
        ok = $false
        skipped = $true
        reason = "DEEPSEEK_API_KEY_EMPTY"
        checkedAt = (Get-Date).ToUniversalTime().ToString("o")
        envPath = $EnvPath
        evidencePath = $EvidencePath
    }
    Write-Evidence -Data $evidence
    if ($AllowMissingKey) {
        Write-Host "[SKIP] DEEPSEEK_API_KEY is empty. Evidence: $EvidencePath" -ForegroundColor Yellow
        exit 0
    }
    throw "DEEPSEEK_API_KEY is empty. Configure it in environment or $EnvPath before running real provider smoke."
}

$uri = $BaseUrl.TrimEnd("/") + "/chat/completions"
$body = @{
    model = $Model
    temperature = 0
    max_tokens = 80
    response_format = @{ type = "json_object" }
    messages = @(
        @{ role = "system"; content = "Return only compact JSON." },
        @{ role = "user"; content = "Return exactly this JSON shape with truthful source: {`"source`":`"DEEPSEEK`",`"skills`":[`"Java`"]}." }
    )
} | ConvertTo-Json -Depth 8

$startedAt = Get-Date
$response = Invoke-RestMethod `
    -Uri $uri `
    -Method Post `
    -Headers @{ Authorization = "Bearer $apiKey" } `
    -ContentType "application/json" `
    -Body $body `
    -TimeoutSec $TimeoutSeconds
$latencyMs = [math]::Max(0, [int]((Get-Date) - $startedAt).TotalMilliseconds)

$content = [string]$response.choices[0].message.content
if ([string]::IsNullOrWhiteSpace($content)) {
    throw "Provider returned an empty message content."
}

$parsedContent = $content | ConvertFrom-Json
if ($parsedContent.source -ne "DEEPSEEK") {
    throw "Provider content source was not DEEPSEEK."
}

$usage = $response.usage
if ($null -eq $usage `
        -or $null -eq $usage.prompt_tokens `
        -or $null -eq $usage.completion_tokens `
        -or $null -eq $usage.total_tokens) {
    throw "Provider response did not include complete usage fields."
}

$evidence = @{
    ok = $true
    skipped = $false
    checkedAt = (Get-Date).ToUniversalTime().ToString("o")
    baseUrl = $BaseUrl
    model = $Model
    latencyMs = $latencyMs
    content = @{
        source = $parsedContent.source
        skills = @($parsedContent.skills)
    }
    usage = @{
        promptTokens = [int]$usage.prompt_tokens
        completionTokens = [int]$usage.completion_tokens
        totalTokens = [int]$usage.total_tokens
    }
    evidencePath = $EvidencePath
}
Write-Evidence -Data $evidence
Write-Host "[PASS] DeepSeek real provider smoke passed. Evidence: $EvidencePath" -ForegroundColor Green
