#requires -Version 7.4

[CmdletBinding()]
param(
    [string]$BaseUrl = "http://127.0.0.1:18087",
    [string]$PdfPath = "",
    [string]$JarPath = "$PSScriptRoot\..\backend\target\resumeai-app-0.0.1-SNAPSHOT.jar",
    [int]$TimeoutSeconds = 90,
    [int]$StartupTimeoutSeconds = 45,
    [string]$MySqlContainer = "resumeai-mysql"
)

$ErrorActionPreference = "Stop"
. "$PSScriptRoot\agent-smoke-common.ps1"

$workflowVersion = "career-evidence-v2"
$artifactVersion = 1
$toolContracts = @{
    2 = @{
        ToolName = "jd-analyzer"
        ToolVersion = "1.0.0"
        InputSchema = "career-agent.jd-analysis-input"
        OutputSchema = "career-agent.jd-profile"
        SchemaVersion = "1.0.0"
    }
    3 = @{
        ToolName = "resume-evidence-extractor"
        ToolVersion = "1.0.0"
        InputSchema = "career-agent.resume-evidence-input"
        OutputSchema = "career-agent.resume-evidence-set"
        SchemaVersion = "1.0.0"
    }
    4 = @{
        ToolName = "gap-analyzer"
        ToolVersion = "1.0.0"
        InputSchema = "career-agent.gap-analysis-input"
        OutputSchema = "career-agent.gap-report"
        SchemaVersion = "1.0.0"
    }
}

function Get-A2Sha256 {
    param([Parameter(Mandatory = $true)][string]$Value)

    $bytes = [Text.Encoding]::UTF8.GetBytes($Value)
    return [Convert]::ToHexString(
        [Security.Cryptography.SHA256]::HashData($bytes)
    ).ToLowerInvariant()
}

function Assert-A2SameSet {
    param(
        [Parameter(Mandatory = $true)]
        [AllowEmptyCollection()]
        [object[]]$First,
        [Parameter(Mandatory = $true)]
        [AllowEmptyCollection()]
        [object[]]$Second,
        [Parameter(Mandatory = $true)][string]$Message
    )

    $firstValues = @($First | ForEach-Object { "$_" } | Sort-Object -Unique)
    $secondValues = @($Second | ForEach-Object { "$_" } | Sort-Object -Unique)
    $same = $firstValues.Count -eq $secondValues.Count -and
        (@(Compare-Object $firstValues $secondValues).Count -eq 0)
    Assert-AgentSmoke $same $Message
}

function Get-A2Artifact {
    param(
        [Parameter(Mandatory = $true)][string]$TestBaseUrl,
        [Parameter(Mandatory = $true)][long]$RunId,
        [Parameter(Mandatory = $true)][object]$Step,
        [Parameter(Mandatory = $true)][string]$Token
    )

    Assert-AgentSmoke ([long]$Step.outputArtifactId -gt 0) `
        "第 $($Step.stepNo) 步绑定有效 Artifact"
    return (
        Invoke-AgentSmokeApi -BaseUrl $TestBaseUrl -Method "GET" `
            -Path "/api/agent-runs/$RunId/artifacts/$($Step.outputArtifactId)" `
            -Token $Token
    ).data
}

function Assert-A2Envelope {
    param(
        [Parameter(Mandatory = $true)][object]$Artifact,
        [Parameter(Mandatory = $true)][int]$StepNo,
        [Parameter(Mandatory = $true)]
        [AllowEmptyCollection()]
        [long[]]$ExpectedInputArtifactIds,
        [AllowNull()][string]$ExpectedResumeVersion,
        [AllowNull()][string]$ExpectedJdVersion
    )

    $contract = $toolContracts[$StepNo]
    $content = $Artifact.content
    Assert-AgentSmoke (
        [int]$Artifact.artifactVersion -eq $artifactVersion -and
        "$($content.toolName)" -eq $contract.ToolName -and
        "$($content.toolVersion)" -eq $contract.ToolVersion -and
        "$($content.inputSchema)" -eq $contract.InputSchema -and
        "$($content.outputSchema)" -eq $contract.OutputSchema -and
        "$($content.schemaVersion)" -eq $contract.SchemaVersion -and
        "$($content.inputHash)" -match "^[0-9a-f]{64}$"
    ) "第 $StepNo 步工具名称、版本、Schema 与输入哈希符合冻结契约"
    Assert-A2SameSet -First @($content.inputArtifactIds) `
        -Second @($ExpectedInputArtifactIds) `
        -Message "第 $StepNo 步只引用预期输入 Artifact"
    Assert-AgentSmoke (
        [string]::Equals(
            "$($content.resumeContentVersion)",
            "$ExpectedResumeVersion",
            [StringComparison]::Ordinal
        ) -and
        [string]::Equals(
            "$($content.jdContentVersion)",
            "$ExpectedJdVersion",
            [StringComparison]::Ordinal
        )
    ) "第 $StepNo 步 envelope 内容版本准确"
}

if ($TimeoutSeconds -lt 10 -or $StartupTimeoutSeconds -lt 10) {
    throw "TimeoutSeconds 和 StartupTimeoutSeconds 不能小于 10"
}

Assert-AgentSmokeCommand -Name "java"
Assert-AgentSmokeCommand -Name "docker"
Assert-AgentSmokeContainerRunning -Container $MySqlContainer
Assert-AgentSmokeContainerRunning -Container "resumeai-rabbitmq"

$resolvedPdf = Resolve-AgentSmokePdf -PdfPath $PdfPath
if (-not (Test-Path -LiteralPath $JarPath -PathType Leaf)) {
    throw "找不到后端 JAR，请先执行 mvn.cmd package：$JarPath"
}
$resolvedJar = (Resolve-Path -LiteralPath $JarPath).Path
$backendPath = (Resolve-Path "$PSScriptRoot\..\backend").Path
$endpoint = Resolve-AgentSmokeEndpoint -BaseUrl $BaseUrl
$testBaseUrl = $endpoint.BaseUrl
$testPort = [int]$endpoint.Port
$logDirectory = "$PSScriptRoot\..\tmp\agent-a2-smoke"

$application = $null
$jwtSecret = New-AgentSmokeJwtSecret
$ownerToken = ""
$otherToken = ""
$password = "A2!" + [Guid]::NewGuid().ToString("N")
$unknownCanary = "a2canary" + [Guid]::NewGuid().ToString("N").Substring(0, 12)
$jobDescription = @"
Java 后端开发，要求掌握 Java、Spring Boot、MySQL 与 Redis。
必须掌握 $unknownCanary。
"@
$secondJobDescription = "$jobDescription`n优先具备 Kubernetes 生产实践。"
$resumeFragments = @()
$resumeId = 0L
$jobId = 0L
$runId = 0L
$secondJobId = 0L
$secondRunId = 0L

try {
    $application = Start-AgentSmokeApplication -Name "a2-evidence" `
        -JarPath $resolvedJar -BackendPath $backendPath `
        -BaseUrl $testBaseUrl -Port $testPort `
        -LogDirectory $logDirectory -JwtSecret $jwtSecret `
        -RuntimeEnabled $true -StartupTimeoutSeconds $StartupTimeoutSeconds `
        -WorkflowVersion $workflowVersion
    Assert-AgentSmoke $true `
        "A2 临时应用以 $workflowVersion 和真实 MySQL/RabbitMQ 启动"

    $suffix = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $ownerName = "a2_owner_$suffix"
    $otherName = "a2_other_$suffix"
    $owner = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $ownerName
            password = $password
            email = "$ownerName@example.com"
        }
    $ownerToken = "$($owner.data.token)"
    Assert-AgentSmoke (
        $owner.success -and -not [string]::IsNullOrWhiteSpace($ownerToken)
    ) "主用户注册成功并取得 JWT（值未输出）"

    $other = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/auth/register" -Body @{
            username = $otherName
            password = $password
            email = "$otherName@example.com"
        }
    $otherToken = "$($other.data.token)"
    Assert-AgentSmoke (
        $other.success -and -not [string]::IsNullOrWhiteSpace($otherToken)
    ) "隔离用户注册成功并取得 JWT（值未输出）"

    $upload = Invoke-RestMethod -Method "POST" `
        -Uri "$testBaseUrl/api/resumes/upload" `
        -Headers @{ Authorization = "Bearer $ownerToken" } `
        -Form @{ file = Get-Item -LiteralPath $resolvedPdf } `
        -TimeoutSec 20 -ErrorAction Stop
    $resumeId = [long]$upload.data.id
    Assert-AgentSmoke ($upload.success -and $resumeId -gt 0) `
        "真实 PDF 上传成功"

    $resume = Wait-AgentSmokeResumeParsed -BaseUrl $testBaseUrl `
        -ResumeId $resumeId -Token $ownerToken `
        -TimeoutSeconds $TimeoutSeconds
    $resumeText = "$($resume.extractedText)"
    Assert-AgentSmoke (-not [string]::IsNullOrWhiteSpace($resumeText)) `
        "RabbitMQ 异步解析得到非空简历正文"
    $resumeFragments = @(
        Get-AgentSmokeResumeFragments -ResumeId $resumeId `
            -Container $MySqlContainer
    )

    $create = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $ownerToken -Body @{ jobDescription = $jobDescription }
    $jobId = [long]$create.data.id
    $runId = [long]$create.data.agentRunId
    Assert-AgentSmoke ($jobId -gt 0 -and $runId -gt 0) `
        "首个 AI Job 与 Agent Run 创建成功"

    $terminal = Wait-AgentSmokeJobTerminal -BaseUrl $testBaseUrl `
        -JobId $jobId -Token $ownerToken -TimeoutSeconds $TimeoutSeconds
    Assert-AgentSmoke ($terminal.status -eq "SUCCEEDED") `
        "首个 Agent 工作流进入 SUCCEEDED"
    $run = (
        Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "GET" `
            -Path "/api/agent-runs/$runId" -Token $ownerToken
    ).data
    $steps = @($run.steps)
    Assert-AgentSmoke (
        $run.status -eq "SUCCEEDED" -and
        [int]$run.checkpointStepNo -eq 7 -and
        $steps.Count -eq 7
    ) "固定七步完成并提交 7/7 检查点"

    $jdArtifact = Get-A2Artifact -TestBaseUrl $testBaseUrl `
        -RunId $runId -Step $steps[1] -Token $ownerToken
    $evidenceArtifact = Get-A2Artifact -TestBaseUrl $testBaseUrl `
        -RunId $runId -Step $steps[2] -Token $ownerToken
    $gapArtifact = Get-A2Artifact -TestBaseUrl $testBaseUrl `
        -RunId $runId -Step $steps[3] -Token $ownerToken

    $jdVersion = "$($jdArtifact.content.data.jdContentVersion)"
    $resumeVersion = "$($evidenceArtifact.content.data.resumeContentVersion)"
    Assert-AgentSmoke (
        $jdVersion -match "^jdv_[0-9a-f]{64}$" -and
        $resumeVersion -match "^rv_[0-9a-f]{64}$"
    ) "JD 与简历内容版本均为稳定 SHA-256 版本"

    Assert-A2Envelope -Artifact $jdArtifact -StepNo 2 `
        -ExpectedInputArtifactIds @() `
        -ExpectedResumeVersion $null -ExpectedJdVersion $jdVersion
    Assert-A2Envelope -Artifact $evidenceArtifact -StepNo 3 `
        -ExpectedInputArtifactIds @([long]$steps[0].outputArtifactId) `
        -ExpectedResumeVersion $resumeVersion -ExpectedJdVersion $null
    Assert-A2Envelope -Artifact $gapArtifact -StepNo 4 `
        -ExpectedInputArtifactIds @(
            [long]$jdArtifact.id,
            [long]$evidenceArtifact.id
        ) -ExpectedResumeVersion $resumeVersion `
        -ExpectedJdVersion $jdVersion

    $requirements = @($jdArtifact.content.data.requirements)
    $evidence = @($evidenceArtifact.content.data.evidence)
    $findings = @($gapArtifact.content.data.findings)
    Assert-AgentSmoke (
        $requirements.Count -gt 0 -and
        $evidence.Count -gt 0 -and
        $findings.Count -eq $requirements.Count
    ) "JD 要求、简历证据和逐要求结论数量完整"
    Assert-AgentSmoke (
        [long]$gapArtifact.content.data.jdProfileArtifactId -eq
            [long]$jdArtifact.id -and
        [long]$gapArtifact.content.data.evidenceArtifactId -eq
            [long]$evidenceArtifact.id
    ) "差距报告显式引用当前 JD 与证据 Artifact"

    $requirementIds = @($requirements | ForEach-Object { "$($_.requirementId)" })
    $evidenceIds = @($evidence | ForEach-Object { "$($_.evidenceId)" })
    Assert-AgentSmoke (
        @($requirementIds | Sort-Object -Unique).Count -eq
            $requirementIds.Count -and
        @($evidenceIds | Sort-Object -Unique).Count -eq $evidenceIds.Count
    ) "requirementId 与 evidenceId 在产物内唯一"

    foreach ($item in $evidence) {
        $start = [int]$item.sourceStart
        $end = [int]$item.sourceEnd
        $sourceText = "$($item.sourceText)"
        Assert-AgentSmoke (
            $start -ge 0 -and
            $end -gt $start -and
            $end -le $resumeText.Length -and
            $resumeText.Substring($start, $end - $start) -ceq $sourceText
        ) "证据 $($item.evidenceId) 可按 UTF-16 [start,end) 回指 PDF 解析原文"
        $sourceHash = Get-A2Sha256 -Value $sourceText
        $expectedId = "ev_" + (
            Get-A2Sha256 -Value (
                "$resumeId|$resumeVersion|$start|$end|$sourceHash"
            )
        )
        Assert-AgentSmoke (
            "$($item.sourceTextSha256)" -eq $sourceHash -and
            "$($item.evidenceId)" -eq $expectedId -and
            $null -eq $item.sourcePage
        ) "证据哈希、稳定 ID 与当前无页码边界准确"
    }

    foreach ($finding in $findings) {
        Assert-AgentSmoke (
            $requirementIds -contains "$($finding.requirementId)"
        ) "Gap finding 引用已存在的 requirementId"
        foreach ($reference in @($finding.evidenceIds)) {
            Assert-AgentSmoke ($evidenceIds -contains "$reference") `
                "Gap finding 不包含悬空 evidenceId"
        }
        if ("$($finding.status)" -eq "UNKNOWN") {
            Assert-AgentSmoke (
                "$($finding.action)" -eq "NEED_CONFIRMATION" -and
                @($finding.evidenceIds).Count -eq 0
            ) "UNKNOWN 严格对应 NEED_CONFIRMATION 且不伪造证据"
        } else {
            Assert-AgentSmoke (@($finding.evidenceIds).Count -gt 0) `
                "$($finding.status) 结论至少引用一条真实证据"
        }
    }

    $unknownFinding = @(
        $findings | Where-Object {
            "$($_.requirementText)".Contains(
                $unknownCanary,
                [StringComparison]::OrdinalIgnoreCase
            )
        }
    )
    Assert-AgentSmoke (
        $unknownFinding.Count -eq 1 -and
        "$($unknownFinding[0].status)" -eq "UNKNOWN" -and
        "$($unknownFinding[0].action)" -eq "NEED_CONFIRMATION"
    ) "简历不存在的 Canary 能力被保守标为 UNKNOWN，而非模型猜测"

    $inputSql = @"
SELECT CONCAT_WS(
    '|',
    inputs.resume_content_version,
    inputs.resume_text_sha256,
    inputs.jd_content_version,
    inputs.jd_text_sha256,
    inputs.extraction_version,
    runs.workflow_version
)
FROM agent_run_inputs inputs
JOIN agent_runs runs ON runs.id=inputs.run_id
WHERE inputs.run_id=$runId;
"@
    $inputRows = @(Invoke-AgentSmokeMySql -Sql $inputSql `
        -Container $MySqlContainer)
    $inputParts = "$($inputRows[0])".Split("|")
    Assert-AgentSmoke (
        $inputRows.Count -eq 1 -and
        $inputParts.Count -eq 6 -and
        $inputParts[0] -eq $resumeVersion -and
        $inputParts[1] -eq (Get-A2Sha256 -Value $resumeText) -and
        $inputParts[2] -eq $jdVersion -and
        $inputParts[3] -match "^[0-9a-f]{64}$" -and
        -not [string]::IsNullOrWhiteSpace($inputParts[4]) -and
        $inputParts[5] -eq $workflowVersion
    ) "MySQL 冻结 Run 输入版本、正文哈希、提取器版本和工作流版本"

    $evidenceSql = @"
SELECT CONCAT_WS(
    '|',
    evidence_id,
    resume_content_version,
    source_text_sha256,
    source_start_offset,
    source_end_offset,
    source_line_start,
    source_line_end,
    IFNULL(source_page, 'NULL'),
    HEX(source_text)
)
FROM resume_evidence
WHERE owner_username='$ownerName'
  AND resume_id=$resumeId
  AND resume_content_version='$resumeVersion'
ORDER BY source_start_offset, source_end_offset;
"@
    $evidenceRows = @(Invoke-AgentSmokeMySql -Sql $evidenceSql `
        -Container $MySqlContainer)
    Assert-AgentSmoke ($evidenceRows.Count -eq $evidence.Count) `
        "MySQL 证据锚点数量与证据 Artifact 一致"
    $databaseEvidence = @{}
    foreach ($row in $evidenceRows) {
        $parts = "$row".Split("|")
        Assert-AgentSmoke ($parts.Count -eq 9) `
            "证据锚点数据库行字段完整"
        $databaseEvidence[$parts[0]] = $parts
    }
    foreach ($item in $evidence) {
        $parts = $databaseEvidence["$($item.evidenceId)"]
        Assert-AgentSmoke (
            $null -ne $parts -and
            $parts[1] -eq $resumeVersion -and
            $parts[2] -eq "$($item.sourceTextSha256)" -and
            [int]$parts[3] -eq [int]$item.sourceStart -and
            [int]$parts[4] -eq [int]$item.sourceEnd -and
            [int]$parts[5] -eq [int]$item.lineStart -and
            [int]$parts[6] -eq [int]$item.lineEnd -and
            $parts[7] -eq "NULL" -and
            [Text.Encoding]::UTF8.GetString(
                [Convert]::FromHexString($parts[8])
            ) -ceq "$($item.sourceText)"
        ) "Artifact 证据与 MySQL 不可变锚点逐字段一致"
    }

    $duplicate = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $ownerToken -Body @{ jobDescription = $jobDescription }
    Assert-AgentSmoke (
        [long]$duplicate.data.id -eq $jobId -and
        [long]$duplicate.data.agentRunId -eq $runId
    ) "相同内容版本请求幂等复用同一 Job 与 Run"

    $second = Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "POST" `
        -Path "/api/ai-jobs/resume-optimization/$resumeId" `
        -Token $ownerToken -Body @{
            jobDescription = $secondJobDescription
        }
    $secondJobId = [long]$second.data.id
    $secondRunId = [long]$second.data.agentRunId
    Assert-AgentSmoke (
        $secondJobId -gt 0 -and $secondJobId -ne $jobId -and
        $secondRunId -gt 0 -and $secondRunId -ne $runId
    ) "不同 JD 内容版本创建新的 Job 与 Run"
    $secondTerminal = Wait-AgentSmokeJobTerminal -BaseUrl $testBaseUrl `
        -JobId $secondJobId -Token $ownerToken `
        -TimeoutSeconds $TimeoutSeconds
    Assert-AgentSmoke ($secondTerminal.status -eq "SUCCEEDED") `
        "第二个内容版本工作流执行成功"
    $secondRun = (
        Invoke-AgentSmokeApi -BaseUrl $testBaseUrl -Method "GET" `
            -Path "/api/agent-runs/$secondRunId" -Token $ownerToken
    ).data
    $secondEvidenceArtifact = Get-A2Artifact `
        -TestBaseUrl $testBaseUrl -RunId $secondRunId `
        -Step @($secondRun.steps)[2] -Token $ownerToken
    $secondEvidenceIds = @(
        $secondEvidenceArtifact.content.data.evidence |
            ForEach-Object { "$($_.evidenceId)" }
    )
    Assert-A2SameSet -First $evidenceIds -Second $secondEvidenceIds `
        -Message "同一简历内容跨 Run 生成完全相同的稳定 evidenceId"
    $databaseCount = @(
        Invoke-AgentSmokeMySql -Container $MySqlContainer -Sql @"
SELECT COUNT(*) FROM resume_evidence
WHERE owner_username='$ownerName'
  AND resume_id=$resumeId
  AND resume_content_version='$resumeVersion';
"@
    )
    Assert-AgentSmoke (
        $databaseCount.Count -eq 1 -and
        [int]$databaseCount[0] -eq $evidence.Count
    ) "第二次提取幂等复用证据锚点，MySQL 未产生重复行"

    $foreignStatus = Get-AgentSmokeHttpStatus -BaseUrl $testBaseUrl `
        -Method "GET" `
        -Path "/api/agent-runs/$runId/artifacts/$($evidenceArtifact.id)" `
        -Token $otherToken
    Assert-AgentSmoke ($foreignStatus -eq 404) `
        "其他用户读取证据 Artifact 返回 404"

    $logFiles = @($application.StandardOutput, $application.StandardError)
    Stop-AgentSmokeApplication -OwnedProcess $application
    $application = $null
    $sensitiveValues = @(
        $jwtSecret,
        $ownerToken,
        $otherToken,
        $password,
        $jobDescription,
        $secondJobDescription,
        $unknownCanary
    ) + $resumeFragments
    Assert-AgentSmokeLogsSafe -LogFiles $logFiles `
        -SensitiveValues $sensitiveValues

    [pscustomobject]@{
        Result = "PASSED"
        ResumeId = $resumeId
        FirstJobId = $jobId
        FirstAgentRunId = $runId
        SecondJobId = $secondJobId
        SecondAgentRunId = $secondRunId
        WorkflowVersion = $workflowVersion
        Requirements = $requirements.Count
        EvidenceAnchors = $evidence.Count
        GapFindings = $findings.Count
        UnknownFindings = @(
            $findings | Where-Object { "$($_.status)" -eq "UNKNOWN" }
        ).Count
    } | Format-List
} finally {
    if ($null -ne $application) {
        Stop-AgentSmokeApplication -OwnedProcess $application
    }
}
