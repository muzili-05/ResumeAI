#requires -Version 7.4
<#
.SYNOPSIS
真实 RAG 语义召回评测：用本机 Qdrant + Ollama bge-m3 导入知识库，再经 AI 服务内部检索接口跑固定评测集。

.DESCRIPTION
复用 docker-compose.yml 中常驻的 resumeai-qdrant 与 resumeai-ollama，不创建也不删除容器；
集合按内容版本幂等导入，重复运行不会产生重复向量。临时启动的 AI 服务进程在结束时停止。
首次使用先执行：docker compose --profile rag up -d；docker exec resumeai-ollama ollama pull bge-m3
#>
[CmdletBinding()]
param(
    [string]$QdrantUrl = 'http://127.0.0.1:6333',
    [string]$OllamaUrl = 'http://127.0.0.1:11434',
    [string]$Collection = 'resumeai_knowledge',
    [string]$QueryFile = "$PSScriptRoot\rag-eval\semantic-queries-v2.json",
    [int]$AiPort = 18091,
    [int]$TopK = 3,
    [double]$MinHitAt3 = 0.8,
    # 无关问题允许被召回的数量；超过即说明 rag.min-score 失效（例如更换了 Embedding 模型）。
    [int]$MaxFalseRecalls = 0,
    # 评测使用的 rag.min-score；小于 0 时读取 AI 服务 application.yml 中的默认值，保证评测的就是交付配置。
    [double]$MinScore = -1,
    # 阈值两侧的最小余量：正例预期文档最高分、无关问题过滤前最高分都必须与阈值相距至少该值。
    [double]$MinMargin = 0.01,
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$backend = (Resolve-Path "$PSScriptRoot\..\backend").Path
$aiJar = Join-Path $backend 'career-ai-service-app\target\career-ai-service-app-0.0.1-SNAPSHOT.jar'
$outputDir = Join-Path $backend 'target\rag-eval'
$token = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$ragEnvironment = [ordered]@{
    RAG_ENABLED = 'true'
    RAG_QDRANT_URL = $QdrantUrl
    RAG_QDRANT_COLLECTION = $Collection
    RAG_EMBEDDING_BASE_URL = $OllamaUrl
    RAG_EMBEDDING_PROVIDER = 'ollama'
    RAG_EMBEDDING_MODEL = 'bge-m3'
    RAG_EMBEDDING_DIMENSION = '1024'
}

function Assert-Dependencies {
    try { $null = Invoke-RestMethod "$QdrantUrl/readyz" -TimeoutSec 3 }
    catch { throw "Qdrant 不可用：$QdrantUrl。请先执行 docker compose --profile rag up -d" }
    try { $models = (Invoke-RestMethod "$OllamaUrl/api/tags" -TimeoutSec 3).models.name }
    catch { throw "Ollama 不可用：$OllamaUrl。请先执行 docker compose --profile rag up -d" }
    if (-not ($models | Where-Object { $_ -like 'bge-m3*' })) {
        throw '未找到 bge-m3 模型。请先执行 docker exec resumeai-ollama ollama pull bge-m3'
    }
}

function Resolve-MinScore {
    if ($MinScore -ge 0) { return $MinScore }
    $config = Join-Path $backend 'career-ai-service-app\src\main\resources\application.yml'
    $match = Select-String -LiteralPath $config -Pattern 'RAG_MIN_SCORE:([0-9.]+)' | Select-Object -First 1
    if ($null -eq $match) { throw "无法从 $config 读取 RAG_MIN_SCORE 默认值，请通过 -MinScore 指定" }
    return [double]$match.Matches[0].Groups[1].Value
}

function Get-RawCandidates([string]$Query) {
    # 绕过阈值直接查询，用于测量阈值两侧余量。请求体必须按 UTF-8 发送，否则中文会被替换后再向量化。
    $embedBody = @{ model = 'bge-m3'; input = $Query } | ConvertTo-Json
    $vector = (Invoke-RestMethod -Method POST "$OllamaUrl/api/embed" -ContentType 'application/json; charset=utf-8' `
        -Body ([Text.Encoding]::UTF8.GetBytes($embedBody))).embeddings[0]
    $searchBody = @{ vector = $vector; limit = 10; with_payload = @('source') } | ConvertTo-Json -Depth 3 -Compress
    return @((Invoke-RestMethod -Method POST "$QdrantUrl/collections/$Collection/points/search" `
        -ContentType 'application/json' -Body $searchBody).result)
}

function Get-PointCount {
    $body = @{ exact = $true } | ConvertTo-Json
    return [int](Invoke-RestMethod -Method POST "$QdrantUrl/collections/$Collection/points/count" `
        -ContentType 'application/json' -Body $body).result.count
}

function Invoke-Ingest([string]$ReportPath) {
    # 直接从 AI 制品启动知识库 CLI，不依赖 Maven；RAG 配置只来自本次设置的进程环境变量。
    & java "-Dloader.main=com.resumeai.rag.RagKnowledgeCli" -cp $aiJar `
        org.springframework.boot.loader.launch.PropertiesLauncher ingest $ReportPath 2>&1 |
        Where-Object { $_ -notmatch 'Hibernate Validator' } | ForEach-Object { Write-Host "  $_" }
    if ($LASTEXITCODE -ne 0) { throw "知识库导入失败，退出码 $LASTEXITCODE" }
    return Get-Content -LiteralPath $ReportPath -Raw | ConvertFrom-Json
}

function Wait-Healthy([int]$Port, [System.Diagnostics.Process]$Process) {
    $deadline = (Get-Date).AddSeconds(60)
    do {
        if ($Process.HasExited) { throw "AI 服务提前退出，见 $outputDir\ai-service.err.log" }
        try {
            if ((Invoke-RestMethod "http://127.0.0.1:$Port/actuator/health" -TimeoutSec 2).status -eq 'UP') { return }
        } catch { Start-Sleep -Milliseconds 500 }
    } while ((Get-Date) -lt $deadline)
    throw "AI 服务未在 60 秒内健康启动"
}

function Search([string]$Query) {
    $headers = @{
        'X-Internal-Service-Token' = $token
        'X-Request-Id' = [Guid]::NewGuid().ToString()
        'X-Request-Deadline-Epoch-Ms' = [string]([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() + 30000)
    }
    $body = @{ query = $Query; topK = $TopK } | ConvertTo-Json
    $response = Invoke-RestMethod -Method POST "http://127.0.0.1:$AiPort/internal/v1/rag/search" `
        -Headers $headers -ContentType 'application/json; charset=utf-8' `
        -Body ([Text.Encoding]::UTF8.GetBytes($body))
    return @($response.data)
}

Assert-Dependencies
$threshold = Resolve-MinScore
$ragEnvironment['RAG_MIN_SCORE'] = $threshold.ToString([Globalization.CultureInfo]::InvariantCulture)
if (-not $SkipBuild) {
    Push-Location $backend
    try { & mvn.cmd -q -DskipTests -pl career-ai-service-app -am package }
    finally { Pop-Location }
    if ($LASTEXITCODE -ne 0) { throw 'Maven 打包失败' }
}
if (-not (Test-Path -LiteralPath $aiJar)) { throw "找不到 AI 制品：$aiJar" }
if (Get-NetTCPConnection -LocalPort $AiPort -State Listen -ErrorAction SilentlyContinue) {
    throw "端口 $AiPort 已被占用"
}
New-Item -ItemType Directory -Force -Path $outputDir | Out-Null

$saved = @{}
foreach ($name in @($ragEnvironment.Keys) + @('AI_INTERNAL_TOKEN', 'AI_MODEL_PROVIDER', 'SERVER_PORT')) {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
$aiProcess = $null
try {
    foreach ($entry in $ragEnvironment.GetEnumerator()) {
        [Environment]::SetEnvironmentVariable($entry.Key, $entry.Value, 'Process')
    }

    # 1. 导入两次：第二次应只覆盖同一批点，点数不增长。
    $first = Invoke-Ingest (Join-Path $outputDir 'ingest-1.json')
    $countAfterFirst = Get-PointCount
    $second = Invoke-Ingest (Join-Path $outputDir 'ingest-2.json')
    $countAfterSecond = Get-PointCount
    if ($first.indexed -ne $first.chunks -or $countAfterFirst -ne $first.chunks -or $countAfterSecond -ne $countAfterFirst) {
        throw "导入不一致：chunks=$($first.chunks) indexed=$($first.indexed) points=$countAfterFirst/$countAfterSecond"
    }
    Write-Host "[PASS] 导入 $($first.files) 个文件 $($first.chunks) 个切片，重复导入后点数保持 $countAfterSecond" -ForegroundColor Green

    # 2. 启动开启 RAG 的 AI 服务，经内部检索接口评测（与业务服务的真实调用路径一致）。
    $env:AI_INTERNAL_TOKEN = $token
    $env:AI_MODEL_PROVIDER = 'local-demo'
    $env:SERVER_PORT = [string]$AiPort
    $aiProcess = Start-Process java -ArgumentList '-jar', $aiJar -WorkingDirectory $backend `
        -RedirectStandardOutput (Join-Path $outputDir 'ai-service.out.log') `
        -RedirectStandardError (Join-Path $outputDir 'ai-service.err.log') -WindowStyle Hidden -PassThru
    Wait-Healthy $AiPort $aiProcess

    $evaluation = Get-Content -LiteralPath $QueryFile -Raw -Encoding UTF8 | ConvertFrom-Json
    $rows = foreach ($item in $evaluation.queries) {
        $results = Search $item.query
        $rank = 0
        for ($i = 0; $i -lt $results.Count; $i++) {
            if ([string]$results[$i].source -like "*$($item.expectedSource)") { $rank = $i + 1; break }
        }
        [pscustomobject]@{
            Id = $item.id
            Expected = $item.expectedSource
            Rank = $rank
            Top1 = if ($results.Count -gt 0) { [IO.Path]::GetFileName([string]$results[0].source) } else { '(无结果)' }
            Top1Section = if ($results.Count -gt 0) { $results[0].section } else { $null }
            Top1Score = if ($results.Count -gt 0) { [math]::Round([double]$results[0].score, 4) } else { $null }
            Query = $item.query
        }
    }

    # 无关问题：经过 rag.min-score 过滤后仍返回结果即为误召回。
    $negativeRows = foreach ($item in @($evaluation.negativeQueries)) {
        $results = Search $item.query
        [pscustomobject]@{
            Id = $item.id
            Returned = $results.Count
            TopScore = if ($results.Count -gt 0) { [math]::Round([double]$results[0].score, 4) } else { $null }
            Query = $item.query
        }
    }
    $falseRecalls = @($negativeRows | Where-Object { $_.Returned -gt 0 }).Count

    # 阈值余量：绕过阈值测量正例在预期文档上的最高分、无关问题的最高分。
    $positiveRaw = foreach ($item in $evaluation.queries) {
        $hit = Get-RawCandidates $item.query | Where-Object { [string]$_.payload.source -like "*$($item.expectedSource)" } | Select-Object -First 1
        [pscustomobject]@{ Id = $item.id; Score = if ($hit) { [double]$hit.score } else { 0.0 } }
    }
    $negativeRaw = foreach ($item in @($evaluation.negativeQueries)) {
        $top = Get-RawCandidates $item.query | Select-Object -First 1
        [pscustomobject]@{ Id = $item.id; Score = if ($top) { [double]$top.score } else { 0.0 } }
    }
    $weakestPositive = $positiveRaw | Sort-Object Score | Select-Object -First 1
    $strongestNegative = $negativeRaw | Sort-Object Score -Descending | Select-Object -First 1
    $marginAbove = [math]::Round($weakestPositive.Score - $threshold, 4)
    $marginBelow = if ($strongestNegative) { [math]::Round($threshold - $strongestNegative.Score, 4) } else { $null }

    $total = @($rows).Count
    $hitAt1 = @($rows | Where-Object { $_.Rank -eq 1 }).Count / $total
    $hitAt3 = @($rows | Where-Object { $_.Rank -ge 1 -and $_.Rank -le 3 }).Count / $total
    $mrr = ($rows | ForEach-Object { if ($_.Rank -gt 0) { 1.0 / $_.Rank } else { 0 } } | Measure-Object -Sum).Sum / $total
    $report = [ordered]@{
        evaluatedAt = [DateTimeOffset]::Now.ToString('O')
        querySet = $evaluation.version
        collection = $Collection
        embeddingModel = 'bge-m3'
        topK = $TopK
        chunks = $first.chunks
        queries = $total
        hitAt1 = [math]::Round($hitAt1, 4)
        hitAt3 = [math]::Round($hitAt3, 4)
        mrrAt3 = [math]::Round($mrr, 4)
        negativeQueries = @($negativeRows).Count
        negativeFalseRecalls = $falseRecalls
        minScore = $threshold
        rawPositiveMinExpectedScore = [math]::Round($weakestPositive.Score, 4)
        rawPositiveMinExpectedId = $weakestPositive.Id
        rawNegativeMaxScore = if ($strongestNegative) { [math]::Round($strongestNegative.Score, 4) } else { $null }
        rawNegativeMaxId = if ($strongestNegative) { $strongestNegative.Id } else { $null }
        marginAboveThreshold = $marginAbove
        marginBelowThreshold = $marginBelow
        results = $rows
        negativeResults = $negativeRows
        rawPositiveScores = $positiveRaw
        rawNegativeScores = $negativeRaw
    }
    $reportPath = Join-Path $outputDir 'semantic-report.json'
    $report | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $reportPath -Encoding UTF8

    $rows | Format-Table Id, Rank, Top1Score, Top1, Top1Section -AutoSize | Out-String -Width 200 | Write-Host
    $rows | Group-Object Expected | ForEach-Object {
        $top1 = @($_.Group | Where-Object { $_.Rank -eq 1 }).Count
        Write-Host ("  {0,-34} Hit@1 {1}/{2}" -f $_.Name, $top1, $_.Count)
    }
    $misses = @($rows | Where-Object { $_.Rank -ne 1 })
    if ($misses.Count -gt 0) {
        Write-Host '未排第一的问题：'
        $misses | ForEach-Object { Write-Host "  [$($_.Id)] 期望 $($_.Expected)，排名 $($_.Rank)，第一条 $($_.Top1)：$($_.Query)" }
    }
    if (@($negativeRows).Count -gt 0) {
        Write-Host ("无关问题误召回 {0}/{1}（阈值 {2} 过滤后）" -f $falseRecalls, @($negativeRows).Count, $threshold)
        Write-Host ("阈值余量：正例预期文档最低 {0:N3}（{1}）高出阈值 {2:N3}；无关问题最高 {3:N3}（{4}）低于阈值 {5:N3}" -f $weakestPositive.Score, $weakestPositive.Id, $marginAbove, $strongestNegative.Score, $strongestNegative.Id, $marginBelow)
    }
    Write-Host ("Hit@1={0:P1}  Hit@3={1:P1}  MRR@3={2:N3}  报告：{3}" -f $hitAt1, $hitAt3, $mrr, $reportPath)
    if ($hitAt3 -lt $MinHitAt3) {
        throw ("Hit@3 {0:P1} 低于阈值 {1:P0}" -f $hitAt3, $MinHitAt3)
    }
    if ($falseRecalls -gt $MaxFalseRecalls) {
        throw "无关问题误召回 $falseRecalls 个，超过允许的 $MaxFalseRecalls 个，请重新校准 rag.min-score"
    }
    if ($marginAbove -lt $MinMargin -or ($null -ne $marginBelow -and $marginBelow -lt $MinMargin)) {
        throw "阈值余量不足（高出 $marginAbove、低于 $marginBelow，要求至少 $MinMargin），请重新校准 rag.min-score 或改进检索"
    }
    Write-Host '[PASS] 语义召回、无关问题过滤与阈值余量均达标' -ForegroundColor Green
} finally {
    if ($null -ne $aiProcess -and -not $aiProcess.HasExited) {
        Stop-Process -Id $aiProcess.Id
        $aiProcess.WaitForExit()
    }
    foreach ($name in $saved.Keys) {
        [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process')
    }
}
