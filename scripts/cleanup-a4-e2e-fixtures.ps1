[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory = $true)]
    [ValidateNotNullOrEmpty()]
    [string[]]$ResumeFileNames
)

$ErrorActionPreference = "Stop"
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$resumeRoot = (Resolve-Path (Join-Path $projectRoot "backend\data\resumes")).Path

foreach ($fileName in $ResumeFileNames) {
    if ([IO.Path]::GetFileName($fileName) -ne $fileName -or
        $fileName -notmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.pdf$') {
        throw "只允许删除 A4 验收生成的 UUID PDF 文件名：$fileName"
    }
    $target = Join-Path $resumeRoot $fileName
    if ((Test-Path -LiteralPath $target -PathType Leaf) -and
        $PSCmdlet.ShouldProcess($target, "Remove A4 E2E uploaded resume fixture")) {
        Remove-Item -LiteralPath $target -Force
    }
}

$a4TemporaryFiles = @(
    (Join-Path $projectRoot "tmp\pdfs\a4-e2e-resume-fixture.pdf"),
    (Join-Path $projectRoot "tmp\pdfs\a4-e2e-resume-fixture.png")
)
foreach ($target in $a4TemporaryFiles) {
    if ((Test-Path -LiteralPath $target -PathType Leaf) -and
        $PSCmdlet.ShouldProcess($target, "Remove A4 E2E temporary fixture")) {
        Remove-Item -LiteralPath $target -Force
    }
}

$a4LogDirectories = @(
    (Join-Path $projectRoot "tmp\agent-a4-smoke"),
    (Join-Path $projectRoot "tmp\a4-runner")
)
foreach ($target in $a4LogDirectories) {
    if ((Test-Path -LiteralPath $target -PathType Container) -and
        $PSCmdlet.ShouldProcess($target, "Remove A4 E2E logs")) {
        Remove-Item -LiteralPath $target -Recurse -Force
    }
}

Write-Host "A4_E2E_FIXTURE_CLEANUP_COMPLETE" -ForegroundColor Green
