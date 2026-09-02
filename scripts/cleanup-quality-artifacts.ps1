[CmdletBinding(SupportsShouldProcess)]
param()

$ErrorActionPreference = "Stop"
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path

# 只清理本项目可再生的构建产物和质量脚本临时目录，不触碰生产卷、数据库备份或最终文档。
$reproducible = @(
    (Join-Path $projectRoot "backend\target"),
    (Join-Path $projectRoot "frontend\dist"),
    (Join-Path $projectRoot "frontend\.vite")
)
foreach ($path in $reproducible) {
    if (Test-Path -LiteralPath $path) {
        if ($PSCmdlet.ShouldProcess($path, "Remove reproducible build artifact")) {
            Remove-Item -LiteralPath $path -Recurse -Force
        }
    }
}

$tempRoot = [System.IO.Path]::GetTempPath()
Get-ChildItem -LiteralPath $tempRoot -Directory -Filter "resumeai-quality-*" -ErrorAction SilentlyContinue |
    ForEach-Object {
        if ($PSCmdlet.ShouldProcess($_.FullName, "Remove quality temporary directory")) {
            Remove-Item -LiteralPath $_.FullName -Recurse -Force
        }
    }

Write-Host "CLEANUP_COMPLETE: production data, backups, rollback releases and final documents were preserved." -ForegroundColor Green
