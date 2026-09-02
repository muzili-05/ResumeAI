Set-StrictMode -Version Latest

$script:AgentSmokeOwnedProcesses = @{}

function Assert-AgentSmoke {
    param(
        [Parameter(Mandatory = $true)][bool]$Condition,
        [Parameter(Mandatory = $true)][string]$Message
    )

    if (-not $Condition) {
        throw "验收失败：$Message"
    }
    Write-Host "[PASS] $Message" -ForegroundColor Green
}

function Assert-AgentSmokeCommand {
    param([Parameter(Mandatory = $true)][string]$Name)

    if ($null -eq (Get-Command $Name -ErrorAction SilentlyContinue)) {
        throw "验收前置条件不满足：找不到外部命令 $Name"
    }
}

function Assert-AgentSmokeContainerRunning {
    param([Parameter(Mandatory = $true)][string]$Container)

    $state = @(
        & docker inspect --format "{{.State.Running}}" $Container 2>&1
    )
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) {
        throw "无法检查 Docker 容器 $Container，退出码 $exitCode"
    }
    Assert-AgentSmoke (
        $state.Count -eq 1 -and "$($state[0])".Trim().ToLowerInvariant() -eq "true"
    ) "Docker 容器 $Container 正在运行"
}

function Resolve-AgentSmokePdf {
    param([AllowEmptyString()][string]$PdfPath)

    if ([string]::IsNullOrWhiteSpace($PdfPath)) {
        $defaultDirectory = Join-Path $PSScriptRoot "..\data\resumes"
        if (Test-Path -LiteralPath $defaultDirectory -PathType Container) {
            $PdfPath = Get-ChildItem -LiteralPath $defaultDirectory -Filter *.pdf -File |
                Select-Object -First 1 -ExpandProperty FullName
        }
    }
    if ([string]::IsNullOrWhiteSpace($PdfPath) -or
        -not (Test-Path -LiteralPath $PdfPath -PathType Leaf)) {
        throw "找不到验收用 PDF，请通过 -PdfPath 指定文件"
    }
    if ([IO.Path]::GetExtension($PdfPath) -ne ".pdf") {
        throw "PdfPath 必须指向 PDF 文件"
    }
    return (Resolve-Path -LiteralPath $PdfPath).Path
}

function Resolve-AgentSmokeEndpoint {
    param([Parameter(Mandatory = $true)][string]$BaseUrl)

    try {
        $uri = [Uri]$BaseUrl
    } catch {
        throw "BaseUrl 不是有效 URL：$BaseUrl"
    }
    if ($uri.Scheme -ne "http" -or
        $uri.Host -notin @("localhost", "127.0.0.1", "::1")) {
        throw "为确保只管理本机临时进程，BaseUrl 必须使用本机 HTTP 地址"
    }
    if ($uri.AbsolutePath -ne "/") {
        throw "BaseUrl 不能包含路径"
    }
    return [pscustomobject]@{
        BaseUrl = $BaseUrl.TrimEnd("/")
        Port = $uri.Port
    }
}

function New-AgentSmokeJwtSecret {
    return [Convert]::ToBase64String(
        [Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
    )
}

function Assert-AgentSmokePortFree {
    param([Parameter(Mandatory = $true)][int]$Port)

    $listeners = @(
        Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    )
    if ($listeners.Count -gt 0) {
        throw "验收端口 $Port 已被其他进程占用"
    }
}

function Wait-AgentSmokeHealthy {
    param(
        [Parameter(Mandatory = $true)][string]$BaseUrl,
        [Parameter(Mandatory = $true)][System.Diagnostics.Process]$Process,
        [Parameter(Mandatory = $true)][int]$TimeoutSeconds
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        if ($Process.HasExited) {
            throw "临时应用提前退出，请检查本次验收日志"
        }
        try {
            $health = Invoke-RestMethod -Uri "$BaseUrl/actuator/health" `
                -TimeoutSec 2 -ErrorAction Stop
            if ($health.status -eq "UP") {
                return
            }
        } catch {
            Start-Sleep -Milliseconds 400
        }
    } while ((Get-Date) -lt $deadline)
    throw "临时应用未在 $TimeoutSeconds 秒内健康启动"
}

function Start-AgentSmokeApplication {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][string]$JarPath,
        [Parameter(Mandatory = $true)][string]$BackendPath,
        [Parameter(Mandatory = $true)][string]$BaseUrl,
        [Parameter(Mandatory = $true)][int]$Port,
        [Parameter(Mandatory = $true)][string]$LogDirectory,
        [Parameter(Mandatory = $true)][string]$JwtSecret,
        [Parameter(Mandatory = $true)][bool]$RuntimeEnabled,
        [Parameter(Mandatory = $true)][int]$StartupTimeoutSeconds,
        [int]$StaleAfterMs = 1000,
        [AllowEmptyString()][string]$WorkflowVersion = "",
        [AllowEmptyString()][string]$PlannerVersion = "",
        [AllowEmptyString()][string]$PolicyVersion = "",
        [AllowNull()][Nullable[int]]$MaxSteps = $null,
        [AllowNull()][Nullable[int]]$MaxToolCalls = $null,
        [AllowNull()][Nullable[int]]$MaxModelCalls = $null,
        [string[]]$AdditionalApplicationArguments = @(),
        [hashtable]$AdditionalEnvironment = @{}
    )

    Assert-AgentSmokePortFree -Port $Port
    New-Item -ItemType Directory -Force -Path $LogDirectory | Out-Null
    $stamp = "{0}-{1}" -f (Get-Date -Format "yyyyMMddHHmmssfff"), ([Guid]::NewGuid().ToString("N"))
    $stdoutPath = Join-Path $LogDirectory "$Name-$stamp.out.log"
    $stderrPath = Join-Path $LogDirectory "$Name-$stamp.err.log"
    $runtimeValue = $RuntimeEnabled.ToString().ToLowerInvariant()
    $process = $null
    $owned = $null

    try {
        $applicationArguments = @(
            "-jar", $JarPath,
            "--server.port=$Port",
            "--management.health.rabbit.enabled=false",
            "--ai.jobs.dispatch-delay-ms=200",
            "--ai.jobs.stale-after-ms=$StaleAfterMs",
            "--outbox.dispatch-delay-ms=200",
            "--career.agent.stale-after-ms=$StaleAfterMs"
        )
        if (-not [string]::IsNullOrWhiteSpace($WorkflowVersion)) {
            $applicationArguments +=
                "--career.agent.workflow-version=$WorkflowVersion"
        }
        if (-not [string]::IsNullOrWhiteSpace($PlannerVersion)) {
            $applicationArguments +=
                "--career.agent.planner-version=$PlannerVersion"
        }
        if (-not [string]::IsNullOrWhiteSpace($PolicyVersion)) {
            $applicationArguments +=
                "--career.agent.policy-version=$PolicyVersion"
        }
        if ($null -ne $MaxSteps) {
            if ($MaxSteps -lt 2) {
                throw "MaxSteps 不能小于 2"
            }
            $applicationArguments +=
                "--career.agent.max-steps=$MaxSteps"
        }
        if ($null -ne $MaxToolCalls) {
            if ($MaxToolCalls -lt 0) {
                throw "MaxToolCalls 不能小于 0"
            }
            $applicationArguments +=
                "--career.agent.max-tool-calls=$MaxToolCalls"
        }
        if ($null -ne $MaxModelCalls) {
            if ($MaxModelCalls -lt 0) {
                throw "MaxModelCalls 不能小于 0"
            }
            $applicationArguments +=
                "--career.agent.max-model-calls=$MaxModelCalls"
        }
        $applicationArguments += $AdditionalApplicationArguments
        $processEnvironment = @{
            JWT_SECRET = $JwtSecret
            DEEPSEEK_API_KEY = ""
            AGENT_RUNTIME_ENABLED = $runtimeValue
        }
        foreach ($entry in $AdditionalEnvironment.GetEnumerator()) {
            $processEnvironment[$entry.Key] = "$($entry.Value)"
        }
        $process = Start-Process -FilePath "java" `
            -ArgumentList $applicationArguments `
            -Environment $processEnvironment -WorkingDirectory $BackendPath `
            -RedirectStandardOutput $stdoutPath `
            -RedirectStandardError $stderrPath `
            -WindowStyle Hidden -PassThru

        if ($null -eq $process) {
            throw "java 临时应用进程未创建"
        }
        $owned = [pscustomobject]@{
            Process = $process
            ProcessId = $process.Id
            StartTimeUtcTicks = $process.StartTime.ToUniversalTime().Ticks
            Port = $Port
            StandardOutput = $stdoutPath
            StandardError = $stderrPath
        }
        $script:AgentSmokeOwnedProcesses[$process.Id] = $owned
        Wait-AgentSmokeHealthy -BaseUrl $BaseUrl -Process $process `
            -TimeoutSeconds $StartupTimeoutSeconds
        return $owned
    } catch {
        if ($null -ne $owned) {
            Stop-AgentSmokeApplication -OwnedProcess $owned
        }
        throw
    }
}

function Stop-AgentSmokeApplication {
    param([AllowNull()][object]$OwnedProcess)

    if ($null -eq $OwnedProcess) {
        return
    }
    $processId = [int]$OwnedProcess.ProcessId
    if (-not $script:AgentSmokeOwnedProcesses.ContainsKey($processId)) {
        throw "拒绝停止未由本脚本登记的 PID $processId"
    }
    $registered = $script:AgentSmokeOwnedProcesses[$processId]
    if ([int]$registered.Port -ne [int]$OwnedProcess.Port -or
        [long]$registered.StartTimeUtcTicks -ne [long]$OwnedProcess.StartTimeUtcTicks) {
        throw "PID $processId 的进程登记信息不一致，拒绝停止"
    }

    $actual = Get-Process -Id $processId -ErrorAction SilentlyContinue
    if ($null -ne $actual) {
        if ($actual.StartTime.ToUniversalTime().Ticks -ne
            [long]$OwnedProcess.StartTimeUtcTicks) {
            throw "PID $processId 已被复用，拒绝停止"
        }
        $listeners = @(
            Get-NetTCPConnection -LocalPort ([int]$OwnedProcess.Port) `
                -State Listen -ErrorAction SilentlyContinue
        )
        $foreignListeners = @(
            $listeners | Where-Object { $_.OwningProcess -ne $processId }
        )
        if ($foreignListeners.Count -gt 0) {
            throw "端口 $($OwnedProcess.Port) 的监听者不是本脚本进程，拒绝清理"
        }
        Stop-Process -Id $processId -ErrorAction Stop
        if (-not $actual.WaitForExit(10000)) {
            throw "本脚本创建的 PID $processId 未在限定时间内退出"
        }
    }
    $script:AgentSmokeOwnedProcesses.Remove($processId)

    Start-Sleep -Milliseconds 300
    $remaining = @(
        Get-NetTCPConnection -LocalPort ([int]$OwnedProcess.Port) `
            -State Listen -ErrorAction SilentlyContinue
    )
    if ($remaining.Count -gt 0) {
        throw "临时进程退出后端口 $($OwnedProcess.Port) 仍被占用，未停止未知进程"
    }
}

function Invoke-AgentSmokeApi {
    param(
        [Parameter(Mandatory = $true)][string]$BaseUrl,
        [Parameter(Mandatory = $true)][string]$Method,
        [Parameter(Mandatory = $true)][string]$Path,
        [AllowEmptyString()][string]$Token = "",
        [AllowNull()][object]$Body = $null,
        [int]$TimeoutSeconds = 10
    )

    $headers = @{}
    if (-not [string]::IsNullOrWhiteSpace($Token)) {
        $headers.Authorization = "Bearer $Token"
    }
    $parameters = @{
        Method = $Method
        Uri = "$BaseUrl$Path"
        Headers = $headers
        TimeoutSec = $TimeoutSeconds
        ErrorAction = "Stop"
    }
    if ($null -ne $Body) {
        $parameters.ContentType = "application/json"
        $parameters.Body = $Body | ConvertTo-Json -Depth 20 -Compress
    }
    return Invoke-RestMethod @parameters
}

function Get-AgentSmokeHttpStatus {
    param(
        [Parameter(Mandatory = $true)][string]$BaseUrl,
        [Parameter(Mandatory = $true)][string]$Method,
        [Parameter(Mandatory = $true)][string]$Path,
        [AllowEmptyString()][string]$Token = "",
        [int]$TimeoutSeconds = 10
    )

    $headers = @{}
    if (-not [string]::IsNullOrWhiteSpace($Token)) {
        $headers.Authorization = "Bearer $Token"
    }
    $response = Invoke-WebRequest -Method $Method -Uri "$BaseUrl$Path" `
        -Headers $headers -SkipHttpErrorCheck -TimeoutSec $TimeoutSeconds
    return [int]$response.StatusCode
}

function Wait-AgentSmokeResumeParsed {
    param(
        [Parameter(Mandatory = $true)][string]$BaseUrl,
        [Parameter(Mandatory = $true)][long]$ResumeId,
        [Parameter(Mandatory = $true)][string]$Token,
        [Parameter(Mandatory = $true)][int]$TimeoutSeconds
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $response = Invoke-AgentSmokeApi -BaseUrl $BaseUrl -Method "GET" `
            -Path "/api/resumes/$ResumeId" -Token $Token
        if ($response.data.status -eq "FAILED") {
            throw "验收失败：简历解析进入 FAILED"
        }
        if ($response.data.status -eq "PARSED") {
            return $response.data
        }
        Start-Sleep -Milliseconds 400
    } while ((Get-Date) -lt $deadline)
    throw "验收失败：简历未在 $TimeoutSeconds 秒内完成解析"
}

function Wait-AgentSmokeJobTerminal {
    param(
        [Parameter(Mandatory = $true)][string]$BaseUrl,
        [Parameter(Mandatory = $true)][long]$JobId,
        [Parameter(Mandatory = $true)][string]$Token,
        [Parameter(Mandatory = $true)][int]$TimeoutSeconds
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $response = Invoke-AgentSmokeApi -BaseUrl $BaseUrl -Method "GET" `
            -Path "/api/ai-jobs/$JobId" -Token $Token
        if ($response.data.status -in @("SUCCEEDED", "FAILED", "CANCELLED")) {
            return $response.data
        }
        Start-Sleep -Milliseconds 300
    } while ((Get-Date) -lt $deadline)
    throw "验收失败：AI Job 未在 $TimeoutSeconds 秒内进入终态"
}

function Invoke-AgentSmokeMySql {
    param(
        [Parameter(Mandatory = $true)][string]$Sql,
        [string]$Container = "resumeai-mysql",
        [string]$Database = "resume_ai",
        [string]$Username = "resumeai",
        [string]$Password = "resumeai_dev"
    )

    $output = @(
        & docker exec -e "MYSQL_PWD=$Password" $Container `
            mysql "--default-character-set=utf8mb4" "-u$Username" `
            "-D$Database" -N -B -e $Sql 2>&1
    )
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) {
        throw "docker mysql 命令执行失败，退出码 $exitCode"
    }
    return @($output | ForEach-Object { "$_" } | Where-Object { $_ -ne "" })
}

function Get-AgentSmokeResumeFragments {
    param(
        [Parameter(Mandatory = $true)][long]$ResumeId,
        [string]$Container = "resumeai-mysql"
    )

    $sql = @"
SET @body=(SELECT REGEXP_REPLACE(original_text, '[[:space:]]+', ' ')
           FROM resumes WHERE id=$ResumeId);
SELECT HEX(SUBSTRING(@body, 1, 96))
UNION ALL
SELECT HEX(SUBSTRING(@body, GREATEST(1, FLOOR(CHAR_LENGTH(@body)/2)), 96));
"@
    $hexValues = @(Invoke-AgentSmokeMySql -Sql $sql -Container $Container)
    $fragments = [Collections.Generic.List[string]]::new()
    foreach ($hex in $hexValues) {
        if ($hex -notmatch "^[0-9A-Fa-f]+$" -or ($hex.Length % 2) -ne 0) {
            continue
        }
        $value = [Text.Encoding]::UTF8.GetString([Convert]::FromHexString($hex))
        $value = [Regex]::Replace($value, "\s+", " ").Trim()
        if ($value.Length -ge 24) {
            $fragments.Add($value.Substring(0, [Math]::Min(48, $value.Length)))
        }
    }
    return @($fragments | Select-Object -Unique)
}

function Assert-AgentSmokeLogsSafe {
    param(
        [Parameter(Mandatory = $true)][string[]]$LogFiles,
        [Parameter(Mandatory = $true)][string[]]$SensitiveValues
    )

    $existingLogs = @(
        $LogFiles | Where-Object {
            -not [string]::IsNullOrWhiteSpace($_) -and
            (Test-Path -LiteralPath $_ -PathType Leaf)
        }
    )
    Assert-AgentSmoke ($existingLogs.Count -eq $LogFiles.Count) `
        "已收集全部临时应用日志"
    foreach ($logFile in $existingLogs) {
        $content = Get-Content -LiteralPath $logFile -Raw -ErrorAction Stop
        if ($null -eq $content) {
            $content = ""
        }
        foreach ($sensitiveValue in $SensitiveValues) {
            if (-not [string]::IsNullOrWhiteSpace($sensitiveValue) -and
                $content.Contains($sensitiveValue, [StringComparison]::Ordinal)) {
                throw "验收失败：临时应用日志包含 JWT、口令或请求正文"
            }
        }
    }
    Assert-AgentSmoke $true "临时应用日志未泄漏 JWT、口令、岗位或简历正文"
}
