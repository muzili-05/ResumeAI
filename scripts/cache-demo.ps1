param(
    [Parameter(Mandatory = $true)][string]$Token,
    [Parameter(Mandatory = $true)][long]$ResumeId,
    [string]$BaseUrl = 'http://localhost:8080/api',
    [string]$JobDescription = 'Java backend, Spring Boot, MySQL, Redis.',
    [string]$RedisContainer = 'resumeai-redis'
)

$ErrorActionPreference = 'Stop'
$headers = @{ Authorization = "Bearer $Token" }
$body = @{ jobDescription = $JobDescription } | ConvertTo-Json

# 键格式见 ResumeCacheKeyFactory；简历 ID 全局唯一，按类型和 ID 即可定位本简历的缓存。
$detailPattern = "resumeai:cache:*:detail:*:$ResumeId"
$optimizationPattern = "resumeai:cache:*:optimization:*:${ResumeId}:*"

function Get-CacheKeys([string]$Pattern) {
    return @(docker exec $RedisContainer redis-cli --scan --pattern $Pattern | Where-Object { $_ })
}

function Invoke-TimedRequest([string]$Name, [scriptblock]$Request, [string]$CacheNote = '') {
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    $response = & $Request
    $watch.Stop()
    $script:lastResponse = $response
    [PSCustomObject]@{
        请求 = $Name
        耗时ms = $watch.ElapsedMilliseconds
        缓存 = $CacheNote
    }
}

$detail = { Invoke-RestMethod -Method Get -Uri "$BaseUrl/resumes/$ResumeId" -Headers $headers }
$optimize = {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl/resumes/$ResumeId/optimize" `
        -Headers $headers -ContentType 'application/json' -Body $body
}

$results = @()
$note = if ((Get-CacheKeys $detailPattern).Count -gt 0) { '命中（此前已缓存）' } else { '未命中，回源 MySQL 后写入' }
$results += Invoke-TimedRequest '详情-第1次' $detail $note
$note = if ((Get-CacheKeys $detailPattern).Count -gt 0) { '命中' } else { '未命中（缓存写入失败或被跳过）' }
$results += Invoke-TimedRequest '详情-第2次' $detail $note

$results += Invoke-TimedRequest '分析-第1次' $optimize
$source = $lastResponse.data.source
$note = if ((Get-CacheKeys $optimizationPattern).Count -gt 0) {
    '命中'
} elseif ($source -eq 'LOCAL_DEMO') {
    '未缓存：LOCAL_DEMO 是降级结果，按设计不缓存'
} else {
    '未命中'
}
$results[-1].缓存 = "来源 $source"
$results += Invoke-TimedRequest '分析-第2次' $optimize $note

$results | Format-Table -AutoSize | Out-Host
Write-Host "`n本简历的 Redis 缓存键：" -ForegroundColor Cyan
Get-CacheKeys $detailPattern
Get-CacheKeys $optimizationPattern
