param(
    [Parameter(Mandatory = $true)][string]$Token,
    [Parameter(Mandatory = $true)][long]$ResumeId,
    [string]$BaseUrl = 'http://localhost:8081/api',
    [string]$JobDescription = 'Java backend, Spring Boot, MySQL, Redis.'
)

$ErrorActionPreference = 'Stop'
$headers = @{ Authorization = "Bearer $Token" }

function Invoke-TimedRequest {
    param(
        [string]$Name,
        [scriptblock]$Request
    )

    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    $null = & $Request
    $watch.Stop()
    [PSCustomObject]@{
        Request = $Name
        ElapsedMs = $watch.ElapsedMilliseconds
    }
}

$results = @()
$results += Invoke-TimedRequest 'detail-first' {
    Invoke-RestMethod -Method Get -Uri "$BaseUrl/resumes/$ResumeId" -Headers $headers
}
$results += Invoke-TimedRequest 'detail-second-cache-hit' {
    Invoke-RestMethod -Method Get -Uri "$BaseUrl/resumes/$ResumeId" -Headers $headers
}

$body = @{ jobDescription = $JobDescription } | ConvertTo-Json
$results += Invoke-TimedRequest 'optimize-first' {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl/resumes/$ResumeId/optimize" `
        -Headers $headers -ContentType 'application/json' -Body $body
}
$results += Invoke-TimedRequest 'optimize-second-cache-hit' {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl/resumes/$ResumeId/optimize" `
        -Headers $headers -ContentType 'application/json' -Body $body
}

$results | Format-Table -AutoSize
Write-Host "`nRedis keys:" -ForegroundColor Cyan
docker exec resumeai-redis redis-cli --scan --pattern 'resumeai:cache:*'
