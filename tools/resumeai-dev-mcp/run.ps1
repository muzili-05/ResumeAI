param()

$ErrorActionPreference = 'Stop'
$toolRoot = (Resolve-Path $PSScriptRoot).Path
$projectRoot = (Resolve-Path (Join-Path $toolRoot '..\..')).Path
$jar = Join-Path $toolRoot 'target\resumeai-dev-mcp-0.1.0-SNAPSHOT.jar'

if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) {
    throw "MCP JAR not found: $jar. Run .\build.ps1 first."
}

$env:MCP_PROJECT_ROOT = $projectRoot
$env:MCP_LOG_ROOT = Join-Path $projectRoot 'backend\logs'

& java -jar $jar
exit $LASTEXITCODE
