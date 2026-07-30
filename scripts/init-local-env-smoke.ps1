#requires -Version 7.0

[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"
$initializer = (Resolve-Path "$PSScriptRoot\init-local-env.ps1").Path
$testRoot = Join-Path ([IO.Path]::GetTempPath()) (
    "resumeai-init-env-" + [Guid]::NewGuid().ToString("N")
)
$testEnv = Join-Path $testRoot ".env"

function Assert-True {
    param([bool]$Condition, [string]$Message)
    if (-not $Condition) {
        throw "验收失败：$Message"
    }
    Write-Host "[PASS] $Message" -ForegroundColor Green
}

function Read-JwtSecret {
    $line = Get-Content -LiteralPath $testEnv |
        Where-Object { $_ -match '^JWT_SECRET=' } |
        Select-Object -Last 1
    return ($line -split "=", 2)[1]
}

function Invoke-Initializer {
    & $initializer -EnvPath $testEnv | Out-Null
}

try {
    Invoke-Initializer
    $firstSecret = Read-JwtSecret
    Assert-True (
        [Convert]::FromBase64String($firstSecret).Length -eq 32
    ) "首次执行生成 32 字节随机密钥"

    Invoke-Initializer
    $secondSecret = Read-JwtSecret
    Assert-True ($secondSecret -ceq $firstSecret) "重复执行保留已有有效密钥"

    $unpaddedSecret = $firstSecret.TrimEnd("=")
    @(
        "DEEPSEEK_API_KEY=preserved",
        "JWT_SECRET=$unpaddedSecret"
    ) | Set-Content -LiteralPath $testEnv -Encoding utf8NoBOM
    Invoke-Initializer
    Assert-True (
        (Read-JwtSecret) -ceq $unpaddedSecret
    ) "保留 Java 解码器可接受的无填充 Base64 密钥"

    @(
        "JWT_SECRET=invalid",
        "DEEPSEEK_API_KEY=preserved",
        "JWT_SECRET=$firstSecret"
    ) | Set-Content -LiteralPath $testEnv -Encoding utf8NoBOM
    Invoke-Initializer
    $jwtLineCount = @(
        Get-Content -LiteralPath $testEnv |
            Where-Object { $_ -match '^JWT_SECRET=' }
    ).Count
    Assert-True ($jwtLineCount -eq 1) "清理重复密钥配置"
    Assert-True ((Read-JwtSecret) -ceq $firstSecret) "清理重复项时保留最终有效密钥"

    @(
        "DEEPSEEK_API_KEY=preserved",
        "JWT_SECRET=dG9vLXNob3J0"
    ) | Set-Content -LiteralPath $testEnv -Encoding utf8NoBOM
    Invoke-Initializer
    $replacementSecret = Read-JwtSecret
    Assert-True (
        [Convert]::FromBase64String($replacementSecret).Length -eq 32
    ) "替换不足 32 字节的弱密钥"
    Assert-True (
        (Get-Content -LiteralPath $testEnv) -contains "DEEPSEEK_API_KEY=preserved"
    ) "更新密钥时保留其他本地配置"

    [pscustomobject]@{
        Result = "PASSED"
        Cases = 7
    } | Format-List
} finally {
    $resolvedTestRoot = [IO.Path]::GetFullPath($testRoot)
    $resolvedTempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
    $safePrefix = $resolvedTestRoot.StartsWith(
        $resolvedTempRoot,
        [StringComparison]::OrdinalIgnoreCase
    )
    $safeName = (Split-Path $resolvedTestRoot -Leaf) -like "resumeai-init-env-*"
    if ($safePrefix -and $safeName -and (Test-Path -LiteralPath $resolvedTestRoot)) {
        Remove-Item -LiteralPath $resolvedTestRoot -Recurse -Force
    }
}
