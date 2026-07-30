param(
    [Parameter(Mandatory = $true)][string]$PdfPath,
    [string]$BaseUrl = 'http://127.0.0.1:8081',
    [string]$AnalysisUrl = 'http://127.0.0.1:8082',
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
        throw $Message
    }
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

if (-not (Test-Path -LiteralPath $PdfPath -PathType Leaf)) {
    throw "PDF does not exist: $PdfPath"
}

if ([IO.Path]::GetExtension($PdfPath) -ne '.pdf') {
    throw 'PdfPath must point to a .pdf file.'
}

foreach ($commandName in 'curl.exe', 'docker', 'node') {
    if ($null -eq (Get-Command $commandName -ErrorAction SilentlyContinue)) {
        throw "Required command is unavailable: $commandName"
    }
}

$suffix = (Get-Date -Format 'yyyyMMddHHmmss') + (Get-Random -Minimum 100 -Maximum 999)
$username = "e2e$suffix"
$password = 'Smoke123456'
$email = "$username@example.com"
$jobDescription = 'Java backend intern, Spring Boot, MySQL, Redis, REST API and concurrency.'

Write-Step 'Check Gateway and authentication boundary'
$gatewayHealth = Invoke-RestMethod -Uri "$BaseUrl/actuator/health"
Assert-True ($gatewayHealth.status -eq 'UP') 'Gateway health is not UP.'

$unauthenticatedStatus = [int](curl.exe -sS -o NUL -w '%{http_code}' "$BaseUrl/api/resumes")
Assert-True ($unauthenticatedStatus -eq 401) "Expected unauthenticated request to return 401, got $unauthenticatedStatus."

Write-Step 'Register and log in'
$registerBody = @{
    username = $username
    password = $password
    email = $email
} | ConvertTo-Json

$register = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/register" `
    -ContentType 'application/json' -Body $registerBody
Assert-True ([bool]$register.success) 'Registration failed.'
Assert-True (-not [string]::IsNullOrWhiteSpace($register.data.token)) 'Registration did not return a JWT.'

$loginBody = @{ username = $username; password = $password } | ConvertTo-Json
$login = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/login" `
    -ContentType 'application/json' -Body $loginBody
Assert-True ([bool]$login.success) 'Login failed.'

$token = $login.data.token
$headers = @{ Authorization = "Bearer $token" }
$resumeHealth = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/actuator/health' -Headers $headers
Assert-True ($resumeHealth.status -eq 'UP') 'Resume Service health is not UP.'

Write-Step 'Check internal Analysis Service and LOCAL_DEMO/DeepSeek response'
$analysisBody = @{
    resumeText = 'Java developer with Spring Boot, MySQL and Redis project experience.'
    jobDescription = $jobDescription
} | ConvertTo-Json
$analysis = Invoke-RestMethod -Method Post -Uri "$AnalysisUrl/api/analysis/resume/optimize" `
    -Headers $headers -ContentType 'application/json' -Body $analysisBody
Assert-True ([bool]$analysis.success) 'Analysis Service request failed.'
Assert-True ($analysis.data.score -ge 0 -and $analysis.data.score -le 100) 'Analysis score is outside 0-100.'

Write-Step 'Upload a real PDF and wait for asynchronous parsing'
$uploadRaw = curl.exe -sS -X POST "$BaseUrl/api/resumes/upload" `
    -H "Authorization: Bearer $token" `
    -F "file=@$PdfPath;type=application/pdf"
if ($LASTEXITCODE -ne 0) {
    throw "PDF upload failed with curl exit code $LASTEXITCODE."
}

$upload = $uploadRaw | ConvertFrom-Json
Assert-True ([bool]$upload.success) "PDF upload failed: $($upload.message)"
$resumeId = [long]$upload.data.id
Assert-True ($resumeId -gt 0) 'Upload did not return a valid resume id.'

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
            Write-Host "Resume $resumeId status: $finalStatus"
            $lastPrintedStatus = $finalStatus
        }
        if ($finalStatus -eq 'FAILED') {
            throw "Resume parsing failed: $($item.errorMessage)"
        }
    }

    if ($finalStatus -ne 'PARSED') {
        Start-Sleep -Milliseconds 500
    }
} while ($finalStatus -ne 'PARSED' -and (Get-Date) -lt $deadline)

Assert-True ($finalStatus -eq 'PARSED') "Resume parsing timed out with status $finalStatus."

Write-Step 'Verify detail and optimization Cache-Aside behavior'
$detailFirst = Invoke-TimedRequest {
    Invoke-RestMethod -Uri "$BaseUrl/api/resumes/$resumeId" -Headers $headers
}
$detailSecond = Invoke-TimedRequest {
    Invoke-RestMethod -Uri "$BaseUrl/api/resumes/$resumeId" -Headers $headers
}
Assert-True ([bool]$detailSecond.Value.success) 'Resume detail request failed.'
Assert-True (-not [string]::IsNullOrWhiteSpace($detailSecond.Value.data.extractedText)) 'Parsed resume text is empty.'

$optimizeBody = @{ jobDescription = $jobDescription } | ConvertTo-Json
$optimizeFirst = Invoke-TimedRequest {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/resumes/$resumeId/optimize" `
        -Headers $headers -ContentType 'application/json' -Body $optimizeBody
}
$optimizeSecond = Invoke-TimedRequest {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/resumes/$resumeId/optimize" `
        -Headers $headers -ContentType 'application/json' -Body $optimizeBody
}
Assert-True ([bool]$optimizeSecond.Value.success) 'Resume optimization request failed.'

$cacheKeys = @(docker exec $RedisContainer redis-cli --scan --pattern "resumeai:cache:*:$resumeId*")
if ($LASTEXITCODE -ne 0) {
    throw 'Unable to inspect Redis cache keys.'
}
$cacheEntries = @($cacheKeys | ForEach-Object {
    [PSCustomObject]@{
        Key = $_
        TTL = [int](docker exec $RedisContainer redis-cli TTL $_)
    }
})
Assert-True ($cacheEntries.Count -ge 2) "Expected detail and optimization cache keys, found $($cacheEntries.Count)."
Assert-True (@($cacheEntries | Where-Object { $_.TTL -le 0 }).Count -eq 0) 'One or more cache keys have no positive TTL.'

Write-Step 'Run the mock interview flow'
$startBody = @{ resumeId = $resumeId; jobDescription = $jobDescription } | ConvertTo-Json
$session = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/interviews/sessions" `
    -Headers $headers -ContentType 'application/json' -Body $startBody
Assert-True ($session.data.status -eq 'ACTIVE') 'Interview session did not start as ACTIVE.'
$sessionId = [long]$session.data.id

$answerBody = @{
    answer = 'I built REST APIs with Spring Boot, optimized MySQL indexes, and added Redis cache-aside caching.'
} | ConvertTo-Json
$answered = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/interviews/sessions/$sessionId/answers" `
    -Headers $headers -ContentType 'application/json' -Body $answerBody
Assert-True (@($answered.data.turns).Count -eq 1) 'The first interview answer was not persisted.'

$finished = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/interviews/sessions/$sessionId/finish" `
    -Headers $headers
Assert-True ($finished.data.status -eq 'COMPLETED') 'Interview session was not completed.'

Write-Step 'Check validation and cross-user data isolation'
$oversizedPageStatus = Get-ErrorStatus {
    Invoke-RestMethod -Uri "$BaseUrl/api/resumes?page=1&size=51" -Headers $headers
}
Assert-True ($oversizedPageStatus -eq 400) "Expected size=51 to return 400, got $oversizedPageStatus."

$readmePath = Join-Path $projectRoot 'README.md'
$invalidFileStatus = [int](curl.exe -sS -o NUL -w '%{http_code}' -X POST "$BaseUrl/api/resumes/upload" `
    -H "Authorization: Bearer $token" `
    -F "file=@$readmePath;type=text/markdown")
Assert-True ($invalidFileStatus -eq 400) "Expected a non-PDF upload to return 400, got $invalidFileStatus."

$otherUsername = "other$suffix"
$otherRegisterBody = @{
    username = $otherUsername
    password = $password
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
Assert-True ($crossResumeStatus -eq 404) "Expected cross-user resume access to return 404, got $crossResumeStatus."
Assert-True ($crossSessionStatus -eq 404) "Expected cross-user interview access to return 404, got $crossSessionStatus."

Write-Step "Run $ConcurrentRequests concurrent cached detail requests"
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
        throw "Concurrent request check failed with exit code $LASTEXITCODE."
    }
    $loadResult = $loadRaw | ConvertFrom-Json
} finally {
    Remove-Item Env:RESUMEAI_LOAD_TOKEN -ErrorAction SilentlyContinue
    Remove-Item Env:RESUMEAI_LOAD_URL -ErrorAction SilentlyContinue
    Remove-Item Env:RESUMEAI_LOAD_COUNT -ErrorAction SilentlyContinue
}
Assert-True ($loadResult.failed -eq 0) "$($loadResult.failed) concurrent requests failed."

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

Write-Host "`nIntegration smoke test passed. Test data remains in the local development database." -ForegroundColor Green
$summary | ConvertTo-Json -Depth 8
