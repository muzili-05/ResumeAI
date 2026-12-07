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
    # 小于 0 时只报告不阻塞：知识库扩到 v3 后正负例分数已交叉，纯向量阈值不存在正余量。
    [double]$MinMargin = 0.01,
    # 章节级 Hit@3 下限，只对有章节标注的评测集（v3 起）有效；0 表示不检查。
    [double]$MinSectionHitAt3 = 0,
    # JD 要求覆盖率@JdTopK 下限，需要同时传 -JdQueryFile；0 表示不检查。
    [double]$MinJdCoverage = 0,
    # JD 检索评测（整段 JD 作查询，模拟简历优化和面试出题）；为空则不跑。interviewCases 需要 QueryFile 为 v3。
    [string]$JdQueryFile = '',
    # 线上 RAG_TOP_K 默认 5，片段都很短，5 条都会进入提示词。
    [int]$JdTopK = 5,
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

function Get-Expected($Item) {
    # v3 起用 expected 列出可接受的 (source, section)；v1/v2 只有 expectedSource。
    if ($Item.expected) { return @($Item.expected) }
    return @([pscustomobject]@{ source = $Item.expectedSource; section = $null })
}

function Get-SectionMetrics($Rows) {
    # 章节级指标只统计有章节标注的问题；同时给出这组问题的文档级 Hit@1 便于对照。
    $labeled = @($Rows | Where-Object { $null -ne $_.SectionRank })
    if ($labeled.Count -eq 0) { return $null }
    $mrr = ($labeled | ForEach-Object { if ($_.SectionRank -gt 0) { 1.0 / $_.SectionRank } else { 0 } } | Measure-Object -Sum).Sum
    return [ordered]@{
        queries = $labeled.Count
        hitAt1 = [math]::Round(@($labeled | Where-Object { $_.SectionRank -eq 1 }).Count / $labeled.Count, 4)
        hitAt3 = [math]::Round(@($labeled | Where-Object { $_.SectionRank -ge 1 }).Count / $labeled.Count, 4)
        mrrAt3 = [math]::Round($mrr / $labeled.Count, 4)
        docHitAt1 = [math]::Round(@($labeled | Where-Object { $_.Rank -eq 1 }).Count / $labeled.Count, 4)
    }
}

function Test-Accepted($Result, $Accept) {
    # accept 的 sections 为空表示整份文档都算。
    $source = [string]$Result.source
    $leaf = (([string]$Result.section) -split ' > ')[-1]
    return @($Accept | Where-Object {
        $source -like "*$($_.source)" -and (-not $_.sections -or @($_.sections) -contains $leaf)
    }).Count -gt 0
}

function Invoke-JdEvaluation($QueryById) {
    $jdSet = Get-Content -LiteralPath $JdQueryFile -Raw -Encoding UTF8 | ConvertFrom-Json
    $jdRows = foreach ($jd in $jdSet.jds) {
        $results = Search $jd.text $JdTopK
        $covered = @($jd.items | Where-Object { $item = $_; @($results | Where-Object { Test-Accepted $_ $item.accept }).Count -gt 0 })
        $noise = @($results | Where-Object { $result = $_; @($jd.items | Where-Object { Test-Accepted $result $_.accept }).Count -eq 0 })
        [pscustomobject]@{
            Id = $jd.id
            Covered = $covered.Count
            Denominator = [math]::Min(@($jd.items).Count, $JdTopK)
            Returned = $results.Count
            Noise = $noise.Count
            Missed = @($jd.items | Where-Object { $covered -notcontains $_ } | ForEach-Object { $_.name })
            Results = @($results | ForEach-Object { "$([IO.Path]::GetFileName([string]$_.source)) # $(([string]$_.section -split ' > ')[-1])" })
        }
    }
    $interviewRows = foreach ($case in @($jdSet.interviewCases)) {
        $question = $QueryById[$case.questionId]
        if ($null -eq $question) { continue }
        $jdText = ($jdSet.jds | Where-Object { $_.id -eq $case.jd }).text
        $results = Search "$($question.query) $jdText" $JdTopK
        $rank = 0
        for ($i = 0; $i -lt $results.Count; $i++) {
            $leaf = (([string]$results[$i].section) -split ' > ')[-1]
            if (@($question.expected | Where-Object { [string]$results[$i].source -like "*$($_.source)" -and $leaf -eq $_.section }).Count -gt 0) { $rank = $i + 1; break }
        }
        [pscustomobject]@{ Id = $case.id; QuestionId = $case.questionId; Jd = $case.jd; Rank = $rank }
    }
    $coverage = ($jdRows | Measure-Object Covered -Sum).Sum / ($jdRows | Measure-Object Denominator -Sum).Sum
    $returned = ($jdRows | Measure-Object Returned -Sum).Sum
    $summary = [ordered]@{
        querySet = $jdSet.version
        topK = $JdTopK
        coverageAtK = [math]::Round($coverage, 4)
        noiseRate = if ($returned -gt 0) { [math]::Round(($jdRows | Measure-Object Noise -Sum).Sum / $returned, 4) } else { $null }
        interviewHitAtK = if (@($interviewRows).Count -gt 0) { [math]::Round(@($interviewRows | Where-Object { $_.Rank -gt 0 }).Count / @($interviewRows).Count, 4) } else { $null }
        interviewMrr = if (@($interviewRows).Count -gt 0) { [math]::Round(($interviewRows | ForEach-Object { if ($_.Rank -gt 0) { 1.0 / $_.Rank } else { 0 } } | Measure-Object -Sum).Sum / @($interviewRows).Count, 4) } else { $null }
        jds = $jdRows
        interviews = $interviewRows
    }
    Write-Host ("JD 检索：要求覆盖率@{0} {1:P1}  噪声率 {2:P1}  面试题命中@{0} {3:P1}  MRR {4:N2}" -f $JdTopK, $summary.coverageAtK, $summary.noiseRate, $summary.interviewHitAtK, $summary.interviewMrr)
    $jdRows | ForEach-Object { Write-Host ("  {0,-18} {1}/{2}  漏：{3}" -f $_.Id, $_.Covered, $_.Denominator, ($_.Missed -join '、')) }
    return $summary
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

function Search([string]$Query, [int]$K = $TopK) {
    $headers = @{
        'X-Internal-Service-Token' = $token
        'X-Request-Id' = [Guid]::NewGuid().ToString()
        'X-Request-Deadline-Epoch-Ms' = [string]([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() + 30000)
    }
    $body = @{ query = $Query; topK = $K } | ConvertTo-Json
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
        $expected = Get-Expected $item
        $rank = 0
        $sectionRank = 0
        for ($i = 0; $i -lt $results.Count; $i++) {
            $source = [string]$results[$i].source
            $section = [string]$results[$i].section
            if ($rank -eq 0 -and @($expected | Where-Object { $source -like "*$($_.source)" }).Count -gt 0) { $rank = $i + 1 }
            if ($sectionRank -eq 0 -and @($expected | Where-Object {
                    $_.section -and $source -like "*$($_.source)" -and ($section -eq $_.section -or $section.EndsWith(" > $($_.section)"))
                }).Count -gt 0) { $sectionRank = $i + 1 }
        }
        [pscustomobject]@{
            Id = $item.id
            Subset = $item.subset
            Type = $item.type
            Expected = ($expected | ForEach-Object { $_.source } | Select-Object -Unique) -join ' | '
            ExpectedSection = ($expected | Where-Object { $_.section } | ForEach-Object { $_.section }) -join ' | '
            Rank = $rank
            SectionRank = if (@($expected | Where-Object { $_.section }).Count -gt 0) { $sectionRank } else { $null }
            Top1 = if ($results.Count -gt 0) { [IO.Path]::GetFileName([string]$results[0].source) } else { '(无结果)' }
            Top1Section = if ($results.Count -gt 0) { $results[0].section } else { $null }
            Top1Score = if ($results.Count -gt 0) { [math]::Round([double]$results[0].score, 4) } else { $null }
            Returned = @($results | ForEach-Object { "$([IO.Path]::GetFileName([string]$_.source)) # $(([string]$_.section -split ' > ')[-1])" })
            Query = $item.query
        }
    }

    # 无关问题：经过 rag.min-score 过滤后仍返回结果即为误召回。
    $negativeRows = foreach ($item in @($evaluation.negativeQueries)) {
        $results = Search $item.query
        [pscustomobject]@{
            Id = $item.id
            Kind = $item.kind
            Returned = $results.Count
            TopScore = if ($results.Count -gt 0) { [math]::Round([double]$results[0].score, 4) } else { $null }
            Query = $item.query
        }
    }
    $falseRecalls = @($negativeRows | Where-Object { $_.Returned -gt 0 }).Count

    # 阈值余量：绕过阈值测量正例在预期文档上的最高分、无关问题的最高分。
    $positiveRaw = foreach ($item in $evaluation.queries) {
        $sources = @(Get-Expected $item | ForEach-Object { $_.source })
        $hit = Get-RawCandidates $item.query | Where-Object {
            $candidate = [string]$_.payload.source
            @($sources | Where-Object { $candidate -like "*$_" }).Count -gt 0
        } | Select-Object -First 1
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
    $sectionMetrics = Get-SectionMetrics $rows
    $groupMetrics = [ordered]@{}
    foreach ($field in @('Subset', 'Type')) {
        $rows | Where-Object { $_.$field } | Group-Object $field | ForEach-Object {
            $groupMetrics["$($field.ToLower()):$($_.Name)"] = Get-SectionMetrics $_.Group
        }
    }
    $jdSummary = $null
    if ($JdQueryFile) {
        $queryById = @{}
        $evaluation.queries | ForEach-Object { $queryById[$_.id] = $_ }
        $jdSummary = Invoke-JdEvaluation $queryById
    }
    $report = [ordered]@{
        evaluatedAt = [DateTimeOffset]::Now.ToString('O')
        jd = $jdSummary
        querySet = $evaluation.version
        collection = $Collection
        embeddingModel = 'bge-m3'
        topK = $TopK
        chunks = $first.chunks
        queries = $total
        hitAt1 = [math]::Round($hitAt1, 4)
        hitAt3 = [math]::Round($hitAt3, 4)
        mrrAt3 = [math]::Round($mrr, 4)
        section = $sectionMetrics
        groups = $groupMetrics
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
    $report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $reportPath -Encoding UTF8

    $rows | Format-Table Id, Rank, Top1Score, Top1, Top1Section -AutoSize | Out-String -Width 200 | Write-Host
    $rows | Group-Object Expected | ForEach-Object {
        $top1 = @($_.Group | Where-Object { $_.Rank -eq 1 }).Count
        Write-Host ("  {0,-34} Hit@1 {1}/{2}" -f $_.Name, $top1, $_.Count)
    }
    $misses = @($rows | Where-Object { $_.Rank -ne 1 -or ($null -ne $_.SectionRank -and $_.SectionRank -ne 1) })
    if ($misses.Count -gt 0) {
        Write-Host '未排第一的问题（文档或章节）：'
        $misses | ForEach-Object {
            $sectionText = if ($null -ne $_.SectionRank) { "，章节排名 $($_.SectionRank)，第一条章节 $((([string]$_.Top1Section) -split ' > ')[-1])" } else { '' }
            Write-Host "  [$($_.Id)] 期望 $($_.Expected)，排名 $($_.Rank)$sectionText，第一条 $($_.Top1)：$($_.Query)"
        }
    }
    if (@($negativeRows).Count -gt 0) {
        Write-Host ("无关问题误召回 {0}/{1}（阈值 {2} 过滤后）" -f $falseRecalls, @($negativeRows).Count, $threshold)
        Write-Host ("阈值余量：正例预期文档最低 {0:N3}（{1}）高出阈值 {2:N3}；无关问题最高 {3:N3}（{4}）低于阈值 {5:N3}" -f $weakestPositive.Score, $weakestPositive.Id, $marginAbove, $strongestNegative.Score, $strongestNegative.Id, $marginBelow)
    }
    if ($null -ne $sectionMetrics) {
        Write-Host ("章节级：Hit@1={0:P1}  Hit@3={1:P1}  MRR@3={2:N3}（{3} 条有章节标注）" -f $sectionMetrics.hitAt1, $sectionMetrics.hitAt3, $sectionMetrics.mrrAt3, $sectionMetrics.queries)
        foreach ($entry in $groupMetrics.GetEnumerator()) {
            Write-Host ("  {0,-18} 章节 Hit@1 {1:P1}  Hit@3 {2:P1}  文档 Hit@1 {3:P1}（{4} 条）" -f $entry.Key, $entry.Value.hitAt1, $entry.Value.hitAt3, $entry.Value.docHitAt1, $entry.Value.queries)
        }
        @($negativeRows) | Where-Object { $_.Kind } | Group-Object Kind | ForEach-Object {
            Write-Host ("  无关问题 {0,-12} 误召回 {1}/{2}" -f $_.Name, @($_.Group | Where-Object { $_.Returned -gt 0 }).Count, $_.Count)
        }
    }
    Write-Host ("Hit@1={0:P1}  Hit@3={1:P1}  MRR@3={2:N3}  报告：{3}" -f $hitAt1, $hitAt3, $mrr, $reportPath)
    if ($hitAt3 -lt $MinHitAt3) {
        throw ("Hit@3 {0:P1} 低于阈值 {1:P0}" -f $hitAt3, $MinHitAt3)
    }
    if ($falseRecalls -gt $MaxFalseRecalls) {
        throw "无关问题误召回 $falseRecalls 个，超过允许的 $MaxFalseRecalls 个，请重新校准 rag.min-score"
    }
    if ($MinSectionHitAt3 -gt 0) {
        if ($null -eq $sectionMetrics) { throw "评测集 $($evaluation.version) 没有章节标注，无法检查章节级 Hit@3" }
        if ($sectionMetrics.hitAt3 -lt $MinSectionHitAt3) {
            throw ("章节级 Hit@3 {0:P1} 低于阈值 {1:P0}" -f $sectionMetrics.hitAt3, $MinSectionHitAt3)
        }
    }
    if ($MinJdCoverage -gt 0) {
        if ($null -eq $jdSummary) { throw '检查 JD 覆盖率需要同时传 -JdQueryFile' }
        if ($jdSummary.coverageAtK -lt $MinJdCoverage) {
            throw ("JD 要求覆盖率 {0:P1} 低于阈值 {1:P0}" -f $jdSummary.coverageAtK, $MinJdCoverage)
        }
    }
    if ($MinMargin -lt 0) {
        Write-Host "阈值余量只报告不阻塞（-MinMargin $MinMargin）" -ForegroundColor Yellow
    } elseif ($marginAbove -lt $MinMargin -or ($null -ne $marginBelow -and $marginBelow -lt $MinMargin)) {
        throw "阈值余量不足（高出 $marginAbove、低于 $marginBelow，要求至少 $MinMargin），请重新校准 rag.min-score 或改进检索"
    }
    Write-Host '[PASS] RAG 检索评测达到门禁要求' -ForegroundColor Green
} finally {
    if ($null -ne $aiProcess -and -not $aiProcess.HasExited) {
        Stop-Process -Id $aiProcess.Id
        $aiProcess.WaitForExit()
    }
    foreach ($name in $saved.Keys) {
        [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process')
    }
}
