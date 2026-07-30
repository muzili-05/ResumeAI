param(
    [switch]$SkipFrontend
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

function Invoke-Checked {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][scriptblock]$Command
    )

    Write-Host "`n==> $Name" -ForegroundColor Cyan
    & $Command
    if ($LASTEXITCODE -ne 0) {
        throw "$Name failed with exit code $LASTEXITCODE"
    }
}

Push-Location $projectRoot
try {
    Invoke-Checked 'Validate Docker Compose configuration' { docker compose config --quiet }
    Invoke-Checked 'Run backend clean verification' { mvn -B clean verify }

    if (-not $SkipFrontend) {
        Push-Location (Join-Path $projectRoot 'frontend')
        try {
            Invoke-Checked 'Run frontend lint' { npm.cmd run lint }
            Invoke-Checked 'Run frontend tests' { npm.cmd run test }
            Invoke-Checked 'Run frontend production build' { npm.cmd run build }
            Invoke-Checked 'Check frontend formatting' { npm.cmd run format:check }
        } finally {
            Pop-Location
        }
    }

    Write-Host "`nAll configured checks passed." -ForegroundColor Green
} finally {
    Pop-Location
}
