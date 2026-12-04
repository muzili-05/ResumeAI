#requires -Version 7.4
<#
.SYNOPSIS
完整接口验收：认证边界、AI 分析、上传解析、缓存、模拟面试、参数校验、跨用户隔离与并发读。

.DESCRIPTION
面向已运行的本地业务服务（./scripts/run-two-service-local.ps1 启动，默认 8080），不启停进程。
测试用户使用 e2e_smoke_ 前缀，无论成功失败都在结束时清理；未指定 -PdfPath 时生成临时 PDF。
#>
param(
    [string]$PdfPath = '',
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$RedisContainer = 'resumeai-redis',
    [int]$PollTimeoutSeconds = 90,
    [ValidateRange(1, 200)][int]$ConcurrentRequests = 50
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

function Write-Step {
    param([Parameter(Mandatory = $true)][string]$Name)
    Write-Host "`n==> $Name" -ForegroundColor Cyan
}

function Assert-True {
    param(
        [Parameter(Mandatory = $true)][bool]$Condition,
        [Parameter(Mandatory = $true)][string]$Message
    )

    if (-not $Condition) {
        throw "验收失败：$Message"
    }
    Write-Host "[PASS] $Message" -ForegroundColor Green
}

function Get-ErrorStatus {
    param([Parameter(Mandatory = $true)][scriptblock]$Request)

    try {
        $null = & $Request
        return 200
    } catch {
        if ($null -eq $_.Exception.Response) {
            throw
        }
        return [int]$_.Exception.Response.StatusCode
    }
}

function Invoke-TimedRequest {
    param([Parameter(Mandatory = $true)][scriptblock]$Request)

    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    $value = & $Request
    $watch.Stop()

    return [PSCustomObject]@{
        Value = $value
        ElapsedMs = [Math]::Round($watch.Elapsed.TotalMilliseconds, 2)
    }
}

if ($PdfPath -and -not (Test-Path -LiteralPath $PdfPath -PathType Leaf)) {
    throw "找不到验收用 PDF：$PdfPath"
}

if ($PdfPath -and [IO.Path]::GetExtension($PdfPath) -ne '.pdf') {
    throw '-PdfPath 必须指向 .pdf 文件'
}

foreach ($commandName in 'curl.exe', 'docker', 'node') {
    if ($null -eq (Get-Command $commandName -ErrorAction SilentlyContinue)) {
        throw "缺少必需命令：$commandName"
    }
}

$suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$username = "e2e_smoke_$suffix"
$otherUsername = "e2e_smoke_$($suffix + 1)"
$password = 'Smoke123456'
$email = "$username@example.com"
$jobDescription = 'Java backend intern, Spring Boot, MySQL, Redis, REST API and concurrency.'

Write-Step '检查业务服务与认证边界'
$serviceHealth = Invoke-RestMethod -Uri "$BaseUrl/actuator/health"
Assert-True ($serviceHealth.status -eq 'UP') '业务服务健康检查为 UP'

$unauthenticatedStatus = [int](curl.exe -sS -o NUL -w '%{http_code}' "$BaseUrl/api/resumes")
Assert-True ($unauthenticatedStatus -eq 401) "未登录访问返回 401（实际 $unauthenticatedStatus）"

$generatedPdf = $null
if (-not $PdfPath) {
    . "$PSScriptRoot\smoke-pdf.ps1"
    $generatedPdf = Join-Path $projectRoot "tmp\integration-smoke-$suffix.pdf"
    New-Item -ItemType Directory -Force -Path (Split-Path $generatedPdf) | Out-Null
    New-SmokePdf $generatedPdf @(
        'Integration Smoke - Java Backend Engineer',
        'Skills: Java, Spring Boot, MySQL, Redis, REST API',
        'Built REST APIs with Spring Boot and added Redis cache-aside caching.'
    )
    $PdfPath = $generatedPdf
}

try {
Write-Step '注册并登录'
. "$PSScriptRoot\smoke-auth.ps1"
$registerBody = @{
    username = $username
    password = Protect-SmokePassword $BaseUrl $password
    email = $email
} | ConvertTo-Json

$register = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/register" `
    -ContentType 'application/json' -Body $registerBody
Assert-True ([bool]$register.success) '注册成功'
Assert-True (-not [string]::IsNullOrWhiteSpace($register.data.token)) '注册返回 JWT'

$loginBody = @{ username = $username; password = (Protect-SmokePassword $BaseUrl $password) } | ConvertTo-Json
$login = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/login" `
    -ContentType 'application/json' -Body $loginBody
Assert-True ([bool]$login.success) '登录成功'

$token = $login.data.token
$headers = @{ Authorization = "Bearer $token" }

Write-Step '经业务服务调用 AI 分析（LOCAL_DEMO 或 DeepSeek）'
$analysisBody = @{
    resumeText = 'Java developer with Spring Boot, MySQL and Redis project experience.'
    jobDescription = $jobDescription
} | ConvertTo-Json
$analysis = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/analysis/resume/optimize" `
    -Headers $headers -ContentType 'application/json' -Body $analysisBody
Assert-True ([bool]$analysis.success) 'AI 分析请求成功'
Assert-True ($analysis.data.score -ge 0 -and $analysis.data.score -le 100) '分析得分在 0–100 之间'

Write-Step '上传 PDF 并等待异步解析'
$uploadRaw = curl.exe -sS -X POST "$BaseUrl/api/resumes/upload" `
    -H "Authorization: Bearer $token" `
    -F "file=@$PdfPath;type=application/pdf"
if ($LASTEXITCODE -ne 0) {
    throw "验收失败：PDF 上传时 curl 退出码 $LASTEXITCODE"
}

$upload = $uploadRaw | ConvertFrom-Json
Assert-True ([bool]$upload.success) "PDF 上传成功（$($upload.message)）"
$resumeId = [long]$upload.data.id
Assert-True ($resumeId -gt 0) '上传返回有效的简历 ID'

$deadline = (Get-Date).AddSeconds($PollTimeoutSeconds)
$finalStatus = $upload.data.status
$lastPrintedStatus = $null
$pollCount = 0
do {
    $pollCount++
    $page = Invoke-RestMethod -Uri "$BaseUrl/api/resumes?page=1&size=50" -Headers $headers
    $item = @($page.data.items) |
        Where-Object { [long]$_.id -eq $resumeId } |
        Select-Object -First 1

    if ($null -ne $item) {
        $finalStatus = $item.status
        if ($finalStatus -ne $lastPrintedStatus) {
            Write-Host "简历 $resumeId 状态：$finalStatus"
            $lastPrintedStatus = $finalStatus
        }
        if ($finalStatus -eq 'FAILED') {
            throw "验收失败：简历解析失败：$($item.errorMessage)"
        }
    }

    if ($finalStatus -ne 'PARSED') {
        Start-Sleep -Milliseconds 500
    }
} while ($finalStatus -ne 'PARSED' -and (Get-Date) -lt $deadline)

Assert-True ($finalStatus -eq 'PARSED') "简历解析完成（最终状态 $finalStatus）"

Write-Step '验证详情与优化结果的 Cache-Aside 缓存'
$detailFirst = Invoke-TimedRequest {
    Invoke-RestMethod -Uri "$BaseUrl/api/resumes/$resumeId" -Headers $headers
}
$detailSecond = Invoke-TimedRequest {
    Invoke-RestMethod -Uri "$BaseUrl/api/resumes/$resumeId" -Headers $headers
}
Assert-True ([bool]$detailSecond.Value.success) '简历详情请求成功'
Assert-True (-not [string]::IsNullOrWhiteSpace($detailSecond.Value.data.extractedText)) '解析文本非空'

$optimizeBody = @{ jobDescription = $jobDescription } | ConvertTo-Json
$optimizeFirst = Invoke-TimedRequest {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/resumes/$resumeId/optimize" `
        -Headers $headers -ContentType 'application/json' -Body $optimizeBody
}
$optimizeSecond = Invoke-TimedRequest {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/resumes/$resumeId/optimize" `
        -Headers $headers -ContentType 'application/json' -Body $optimizeBody
}
Assert-True ([bool]$optimizeSecond.Value.success) '简历优化请求成功'

$userHash = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($username))).ToLowerInvariant()
$cacheKeys = @(docker exec $RedisContainer redis-cli --scan --pattern "resumeai:cache:*:${userHash}:$resumeId*")
if ($LASTEXITCODE -ne 0) {
    throw '验收失败：无法读取 Redis 缓存键'
}
$cacheEntries = @($cacheKeys | ForEach-Object {
    [PSCustomObject]@{
        Key = $_
        TTL = [int](docker exec $RedisContainer redis-cli TTL $_)
    }
})
# LOCAL_DEMO 降级结果按设计不缓存（见 ResumeAnalysisServiceImpl），此时只有详情缓存。
$expectedCacheKeys = if ($optimizeSecond.Value.data.source -eq 'LOCAL_DEMO') { 1 } else { 2 }
Assert-True ($cacheEntries.Count -ge $expectedCacheKeys) "缓存键数量达到 $expectedCacheKeys 个（实际 $($cacheEntries.Count)）"
Assert-True (@($cacheEntries | Where-Object { $_.TTL -le 0 }).Count -eq 0) '所有缓存键都设置了过期时间'

Write-Step '模拟面试流程'
$startBody = @{ resumeId = $resumeId; jobDescription = $jobDescription } | ConvertTo-Json
$session = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/interviews/sessions" `
    -Headers $headers -ContentType 'application/json' -Body $startBody
Assert-True ($session.data.status -eq 'ACTIVE') '面试会话以 ACTIVE 开始'
$sessionId = [long]$session.data.id

$answerBody = @{
    answer = 'I built REST APIs with Spring Boot, optimized MySQL indexes, and added Redis cache-aside caching.'
} | ConvertTo-Json
$answered = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/interviews/sessions/$sessionId/answers" `
    -Headers $headers -ContentType 'application/json' -Body $answerBody
Assert-True (@($answered.data.turns).Count -eq 1) '第一轮回答已保存'

$finished = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/interviews/sessions/$sessionId/finish" `
    -Headers $headers
Assert-True ($finished.data.status -eq 'COMPLETED') '面试会话已结束（COMPLETED）'

Write-Step '参数校验与跨用户数据隔离'
$oversizedPageStatus = Get-ErrorStatus {
    Invoke-RestMethod -Uri "$BaseUrl/api/resumes?page=1&size=51" -Headers $headers
}
Assert-True ($oversizedPageStatus -eq 400) "分页 size=51 返回 400（实际 $oversizedPageStatus）"

$readmePath = Join-Path $projectRoot 'README.md'
$invalidFileStatus = [int](curl.exe -sS -o NUL -w '%{http_code}' -X POST "$BaseUrl/api/resumes/upload" `
    -H "Authorization: Bearer $token" `
    -F "file=@$readmePath;type=text/markdown")
Assert-True ($invalidFileStatus -eq 400) "上传非 PDF 返回 400（实际 $invalidFileStatus）"


$otherRegisterBody = @{
    username = $otherUsername
    password = Protect-SmokePassword $BaseUrl $password
    email = "$otherUsername@example.com"
} | ConvertTo-Json
$otherRegister = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/register" `
    -ContentType 'application/json' -Body $otherRegisterBody
$otherHeaders = @{ Authorization = "Bearer $($otherRegister.data.token)" }

$crossResumeStatus = Get-ErrorStatus {
    Invoke-RestMethod -Uri "$BaseUrl/api/resumes/$resumeId" -Headers $otherHeaders
}
$crossSessionStatus = Get-ErrorStatus {
    Invoke-RestMethod -Uri "$BaseUrl/api/interviews/sessions/$sessionId" -Headers $otherHeaders
}
Assert-True ($crossResumeStatus -eq 404) "其他用户读取简历返回 404（实际 $crossResumeStatus）"
Assert-True ($crossSessionStatus -eq 404) "其他用户读取面试返回 404（实际 $crossSessionStatus）"

Write-Step "并发读取已缓存的详情 $ConcurrentRequests 次"
$env:RESUMEAI_LOAD_TOKEN = $token
$env:RESUMEAI_LOAD_URL = "$BaseUrl/api/resumes/$resumeId"
$env:RESUMEAI_LOAD_COUNT = [string]$ConcurrentRequests
try {
    $nodeScript = @'
const count = Number(process.env.RESUMEAI_LOAD_COUNT);
const started = performance.now();
Promise.all(Array.from({ length: count }, async () => {
  const requestStarted = performance.now();
  const response = await fetch(process.env.RESUMEAI_LOAD_URL, {
    headers: { Authorization: 'Bearer ' + process.env.RESUMEAI_LOAD_TOKEN }
  });
  await response.arrayBuffer();
  return { status: response.status, elapsedMs: performance.now() - requestStarted };
})).then(results => {
  const times = results.map(item => item.elapsedMs).sort((a, b) => a - b);
  const success = results.filter(item => item.status === 200).length;
  const average = times.reduce((sum, value) => sum + value, 0) / count;
  console.log(JSON.stringify({
    requests: count,
    success,
    failed: count - success,
    totalMs: Number((performance.now() - started).toFixed(2)),
    averageMs: Number(average.toFixed(2)),
    p95Ms: Number(times[Math.ceil(count * 0.95) - 1].toFixed(2)),
    maxMs: Number(times[times.length - 1].toFixed(2))
  }));
}).catch(error => {
  console.error(error);
  process.exit(1);
});
'@
    $loadRaw = node -e $nodeScript
    if ($LASTEXITCODE -ne 0) {
        throw "验收失败：并发检查退出码 $LASTEXITCODE"
    }
    $loadResult = $loadRaw | ConvertFrom-Json
} finally {
    Remove-Item Env:RESUMEAI_LOAD_TOKEN -ErrorAction SilentlyContinue
    Remove-Item Env:RESUMEAI_LOAD_URL -ErrorAction SilentlyContinue
    Remove-Item Env:RESUMEAI_LOAD_COUNT -ErrorAction SilentlyContinue
}
Assert-True ($loadResult.failed -eq 0) "并发请求全部成功（失败 $($loadResult.failed) 个）"

$summary = [PSCustomObject]@{
    Username = $username
    ResumeId = $resumeId
    UploadInitialStatus = $upload.data.status
    FinalStatus = $finalStatus
    PollCount = $pollCount
    ExtractedCharacters = ([string]$detailSecond.Value.data.extractedText).Length
    AnalysisSource = $analysis.data.source
    DetailFirstMs = $detailFirst.ElapsedMs
    DetailSecondMs = $detailSecond.ElapsedMs
    OptimizeFirstMs = $optimizeFirst.ElapsedMs
    OptimizeSecondMs = $optimizeSecond.ElapsedMs
    CacheEntries = $cacheEntries
    InterviewSessionId = $sessionId
    InterviewStatus = $finished.data.status
    OverallScore = $finished.data.overallScore
    UnauthenticatedStatus = $unauthenticatedStatus
    InvalidFileStatus = $invalidFileStatus
    CrossUserResumeStatus = $crossResumeStatus
    CrossUserSessionStatus = $crossSessionStatus
    Concurrency = $loadResult
}

Write-Host "`n完整接口验收通过" -ForegroundColor Green
$summary | ConvertTo-Json -Depth 8
} finally {
    # 两个测试用户及其简历、面试、文件和缓存一律删除。
    & "$PSScriptRoot\cleanup-smoke-users.ps1" -Usernames $username, $otherUsername
    if ($generatedPdf) {
        Remove-Item -LiteralPath $generatedPdf -Force -ErrorAction SilentlyContinue
    }
}
