param(
    [string]$BackendPath = (Join-Path $PSScriptRoot "..\backend")
)

$ErrorActionPreference = "Stop"

$resolvedBackend = Resolve-Path -LiteralPath $BackendPath
Write-Host "CareerPilot A6.2 fixed model evaluation"
Write-Host "Backend: $resolvedBackend"

Push-Location $resolvedBackend
try {
    mvn.cmd -pl ai-core -am "-Dtest=DeepSeekClientTest,ModelEvaluationRunnerTest,AiCareerServiceTest,DefaultModelGatewayTest,ModelGatewayUsageTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
}
finally {
    Pop-Location
}
