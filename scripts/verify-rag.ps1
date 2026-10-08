[CmdletBinding()]
param(
    [switch]$RealQdrant,
    [switch]$Offline,
    [string]$MavenSettings,
    [string]$QdrantImage = 'qdrant/qdrant:v1.12.4'
)

$ErrorActionPreference = 'Stop'
$backend = Join-Path $PSScriptRoot '..\backend'
$maven = (Get-Command mvn.cmd -ErrorAction SilentlyContinue).Source
if (-not $maven) { $maven = (Get-Command mvn -ErrorAction Stop).Source }
$mavenArgs = @('-B', '-ntp')
if ($Offline) { $mavenArgs += '-o' }
if ($MavenSettings) {
    $settings = (Resolve-Path -LiteralPath $MavenSettings).Path
    $mavenArgs += @('-s', $settings, '-gs', $settings)
}
$previousUrl = $env:RAG_QDRANT_TEST_URL
$containerName = 'resumeai-rag-test-' + [Guid]::NewGuid().ToString('N')
$containerCreated = $false
Push-Location $backend
try {
    # 默认只跑离线契约；显式开关才创建无挂载、随机回环端口的临时向量库。
    Remove-Item Env:RAG_QDRANT_TEST_URL -ErrorAction SilentlyContinue
    if ($RealQdrant) {
        & docker run --detach --rm --name $containerName --label "resumeai.rag.test=$containerName" --publish '127.0.0.1::6333' $QdrantImage
        if ($LASTEXITCODE -ne 0) { throw 'Failed to start isolated Qdrant container' }
        $containerCreated = $true
        $port = & docker port $containerName 6333/tcp
        if ($LASTEXITCODE -ne 0 -or $port -notmatch '^127\.0\.0\.1:[0-9]+$') { throw 'Unexpected Qdrant port binding' }
        $env:RAG_QDRANT_TEST_URL = 'http://' + $port.Trim()
        $ready = $false
        for ($attempt = 0; $attempt -lt 30; $attempt++) {
            try {
                $null = Invoke-RestMethod ($env:RAG_QDRANT_TEST_URL + '/readyz') -TimeoutSec 1
                $ready = $true
                break
            } catch { Start-Sleep -Seconds 1 }
        }
        if (-not $ready) { throw 'Isolated Qdrant did not become ready' }
    }
    & $maven @mavenArgs '-Dtest=*Rag*Test,MarkdownKnowledgeChunkerTest,AiCareerServiceTest,ModelEvaluationRunnerTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
    if ($LASTEXITCODE -ne 0) { throw 'RAG verification failed; see backend/*/target/surefire-reports' }
} finally {
    Pop-Location
    if ($null -eq $previousUrl) {
        Remove-Item Env:RAG_QDRANT_TEST_URL -ErrorAction SilentlyContinue
    } else { $env:RAG_QDRANT_TEST_URL = $previousUrl }
    if ($containerCreated) {
        $owner = & docker inspect --format '{{ index .Config.Labels "resumeai.rag.test" }}' $containerName
        if ($LASTEXITCODE -ne 0 -or $owner -ne $containerName) { throw 'Cannot confirm test container ownership; cleanup blocked' }
        & docker stop $containerName
        if ($LASTEXITCODE -ne 0) { throw 'Failed to remove isolated Qdrant container' }
        $remaining = & docker ps -a --filter "name=^/$containerName`$" --format '{{.Names}}'
        if ($remaining) { throw "Test container still exists: $containerName" }
    }
}
