#requires -Version 7.4
<#
.SYNOPSIS
按用户名精确清理冒烟脚本产生的测试数据：MySQL 行、上传文件与 Redis 键。

.DESCRIPTION
只接受冒烟和压测脚本的隔离前缀（outbox_、jwt_smoke_、e2e_smoke_、load_test_ 后接时间戳），其他用户名直接拒绝。
清理范围：面试轮次/会话、AI 任务、简历解析 Outbox 事件、简历、用户；
backend/data/resumes 下对应的 UUID PDF；该用户的简历缓存与限流计数键。
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateNotNullOrEmpty()]
    [string[]]$Usernames,
    [string]$MysqlContainer = 'resumeai-mysql',
    [string]$RedisContainer = 'resumeai-redis'
)

$ErrorActionPreference = 'Stop'
$resumeRoot = Join-Path (Resolve-Path "$PSScriptRoot\..\backend").Path 'data\resumes'

foreach ($username in $Usernames) {
    if ($username -cnotmatch '^(outbox|jwt_smoke|e2e_smoke|load_test)_\d{10,}$') {
        throw "只允许清理冒烟脚本前缀的测试用户：$username"
    }
}
$inList = ($Usernames | ForEach-Object { "'$_'" }) -join ','

function Invoke-Mysql([string]$Sql) {
    $output = $Sql | docker exec -i $MysqlContainer mysql -uresumeai -presumeai_dev -Dresume_ai -N 2>$null
    if ($LASTEXITCODE -ne 0) { throw "MySQL 清理失败，退出码 $LASTEXITCODE" }
    return $output
}

# 先取文件名再删行；文件名只允许服务端生成的 UUID PDF。
$storedFiles = @(Invoke-Mysql "SELECT stored_filename FROM resumes WHERE owner_username IN ($inList);")
$counts = Invoke-Mysql @"
START TRANSACTION;
DELETE t FROM interview_turns t JOIN interview_sessions s ON s.id = t.session_id WHERE s.owner_username IN ($inList);
SELECT CONCAT('interview_turns=', ROW_COUNT());
DELETE FROM interview_sessions WHERE owner_username IN ($inList);
SELECT CONCAT('interview_sessions=', ROW_COUNT());
DELETE FROM ai_jobs WHERE owner_username IN ($inList);
SELECT CONCAT('ai_jobs=', ROW_COUNT());
DELETE o FROM outbox_events o JOIN resumes r ON o.aggregate_type = 'RESUME' AND o.aggregate_id = r.id WHERE r.owner_username IN ($inList);
SELECT CONCAT('outbox_events=', ROW_COUNT());
DELETE FROM resumes WHERE owner_username IN ($inList);
SELECT CONCAT('resumes=', ROW_COUNT());
DELETE FROM job_applications WHERE owner_username IN ($inList);
SELECT CONCAT('job_applications=', ROW_COUNT());
DELETE o FROM outbox_events o JOIN knowledge_documents d ON o.aggregate_type = 'KNOWLEDGE_DOCUMENT' AND o.aggregate_id = d.id WHERE d.owner_username IN ($inList);
DELETE FROM knowledge_documents WHERE owner_username IN ($inList);
SELECT CONCAT('knowledge_documents=', ROW_COUNT());
DELETE FROM users WHERE username IN ($inList);
SELECT CONCAT('users=', ROW_COUNT());
COMMIT;
"@

$removedFiles = 0
foreach ($fileName in $storedFiles) {
    if ($fileName -notmatch '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.pdf$') { continue }
    $target = Join-Path $resumeRoot $fileName
    if (Test-Path -LiteralPath $target -PathType Leaf) {
        Remove-Item -LiteralPath $target -Force
        $removedFiles++
    }
}

function Get-Sha256([string]$Value) {
    $bytes = [Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($Value))
    return [Convert]::ToHexString($bytes).ToLowerInvariant()
}

# 键格式见 ResumeCacheKeyFactory（resumeai:cache:<版本>:<类型>:sha256(用户名):...）
# 与 RedisRequestRateLimiter（resumeai:rate-limit:<范围>:sha256("user:"+用户名)）。
$removedKeys = 0
foreach ($username in $Usernames) {
    $patterns = "resumeai:cache:*:$(Get-Sha256 $username):*", "resumeai:rate-limit:*:$(Get-Sha256 "user:$username")"
    foreach ($pattern in $patterns) {
        $keys = @(docker exec $RedisContainer redis-cli --scan --pattern $pattern | Where-Object { $_ })
        if ($LASTEXITCODE -ne 0) { throw "Redis 扫描失败：$pattern" }
        foreach ($key in $keys) {
            $null = docker exec $RedisContainer redis-cli DEL $key
            $removedKeys++
        }
    }
}

Write-Host ("[CLEANUP] {0} files={1} redisKeys={2}" -f ($counts -join ' '), $removedFiles, $removedKeys) -ForegroundColor DarkGray
