param(
    [string]$BackendPath = (Join-Path $PSScriptRoot "..\backend")
)

$ErrorActionPreference = "Stop"

$resolvedBackend = Resolve-Path -LiteralPath $BackendPath
Write-Host "CareerPilot A6.2 fixed model evaluation"
Write-Host "Backend: $resolvedBackend"

Push-Location $resolvedBackend
try {
    mvn.cmd "-Dtest=DeepSeekClientTest,ModelEvaluationRunnerTest,AiCareerServiceTest,DefaultModelGatewayTest,ModelGatewayUsageTest" test
}
finally {
    Pop-Location
}
