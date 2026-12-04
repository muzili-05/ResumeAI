#requires -Version 7.0

[CmdletBinding()]
param(
    [string]$EnvPath = "$PSScriptRoot\..\.env"
)

$ErrorActionPreference = "Stop"
$templatePath = (Resolve-Path "$PSScriptRoot\..\.env.example").Path
$targetPath = [IO.Path]::GetFullPath($EnvPath)
$targetDirectory = Split-Path -Parent $targetPath

if (-not (Test-Path -LiteralPath $targetDirectory)) {
    New-Item -ItemType Directory -Path $targetDirectory -Force | Out-Null
}
if (-not (Test-Path -LiteralPath $targetPath)) {
    Copy-Item -LiteralPath $templatePath -Destination $targetPath
    Write-Host "[INIT] 已从 .env.example 创建本地配置文件"
}

# 登录密码 RSA 私钥：没有或为空时生成一把，已有的不动（换钥会让已打开的登录页加密失败一次）。
$rsaLines = @(Get-Content -LiteralPath $targetPath)
if (-not ($rsaLines -match '^AUTH_PASSWORD_RSA_PRIVATE_KEY=.+')) {
    $rsaKey = [Convert]::ToBase64String([Security.Cryptography.RSA]::Create(2048).ExportPkcs8PrivateKey())
    @($rsaLines -notmatch '^AUTH_PASSWORD_RSA_PRIVATE_KEY=') + "AUTH_PASSWORD_RSA_PRIVATE_KEY=$rsaKey" |
        Set-Content -LiteralPath $targetPath -Encoding utf8NoBOM
    Write-Host "[INIT] 已生成 AUTH_PASSWORD_RSA_PRIVATE_KEY，真实值未输出"
    Remove-Variable rsaKey
}

$lines = @(Get-Content -LiteralPath $targetPath)
$jwtLines = @($lines | Where-Object { $_ -match '^JWT_SECRET=' })
$candidate = if ($jwtLines.Count -gt 0) {
    ($jwtLines[-1] -split '=', 2)[1]
} else {
    ""
}

$hasValidSecret = $false
if (-not [string]::IsNullOrWhiteSpace($candidate)) {
    try {
        $usesStandardBase64 = $candidate -match '^[A-Za-z0-9+/]+={0,2}$' -and
            $candidate.Length % 4 -ne 1
        if ($usesStandardBase64) {
            $normalizedCandidate = $candidate
            if (-not $candidate.Contains("=")) {
                $paddingLength = (4 - ($candidate.Length % 4)) % 4
                $normalizedCandidate = $candidate.PadRight(
                    $candidate.Length + $paddingLength,
                    "="
                )
            }
            $decoded = [Convert]::FromBase64String($normalizedCandidate)
            $hasValidSecret = $decoded.Length -ge 32
        }
    } catch {
        $hasValidSecret = $false
    }
}

if ($hasValidSecret) {
    if ($jwtLines.Count -eq 1) {
        Write-Host "[KEEP] 已保留现有 JWT_SECRET，不会因重复初始化而轮换"
        return
    }

    $normalizedLines = @($lines | Where-Object { $_ -notmatch '^JWT_SECRET=' })
    $normalizedLines += "JWT_SECRET=$candidate"
    $normalizedLines | Set-Content -LiteralPath $targetPath -Encoding utf8NoBOM
    Write-Host "[FIX] 已清理重复 JWT_SECRET，并保留原有效密钥"
    Remove-Variable candidate, decoded, normalizedCandidate -ErrorAction SilentlyContinue
    return
}

$newSecret = [Convert]::ToBase64String(
    [Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
)
$updatedLines = @($lines | Where-Object { $_ -notmatch '^JWT_SECRET=' })
$updatedLines += "JWT_SECRET=$newSecret"
$updatedLines | Set-Content -LiteralPath $targetPath -Encoding utf8NoBOM

if ($jwtLines.Count -eq 0 -or [string]::IsNullOrWhiteSpace($candidate)) {
    Write-Host "[INIT] 已生成 JWT_SECRET，真实值未输出"
} else {
    Write-Host "[FIX] 原 JWT_SECRET 无效或存在重复项，已安全替换且未输出真实值"
}

Remove-Variable candidate, decoded, newSecret, normalizedCandidate -ErrorAction SilentlyContinue
