#requires -Version 7.4
<#
.SYNOPSIS
生成内容忠实度评测：在人工标注的"简历原文 + 声明"样例上，对比规则化溯源与裁判模型（Bespoke-MiniCheck）。

.DESCRIPTION
复用 docker-compose.yml 中常驻的 resumeai-ollama，不创建也不删除容器。首次使用：
  docker compose --profile rag up -d
  docker exec resumeai-ollama ollama pull bespoke-minicheck   # 约 4.7 GB，许可请自行确认
门槛：规则检查不得误报、必须识别全部放大指标与不存在的技术；裁判模型与组合结果只报告，
可用 -MinJudgeAccuracy 设置裁判准确率下限。-SkipJudge 时只评测规则（无需 Ollama）。
#>
[CmdletBinding()]
param(
    [string]$OllamaUrl = 'http://127.0.0.1:11434',
    [string]$JudgeModel = 'bespoke-minicheck',
    [string]$Dataset = "$PSScriptRoot\faithfulness-eval\claims-v1.json",
    [double]$MinJudgeAccuracy = 0,
    [switch]$SkipJudge,
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$backend = (Resolve-Path "$PSScriptRoot\..\backend").Path
$aiJar = Join-Path $backend 'career-ai-service-app\target\career-ai-service-app-0.0.1-SNAPSHOT.jar'
$report = Join-Path $backend 'target\faithfulness\report.json'

if (-not $SkipJudge) {
    try { $models = (Invoke-RestMethod "$OllamaUrl/api/tags" -TimeoutSec 3).models.name }
    catch { throw "Ollama 不可用：$OllamaUrl。请先执行 docker compose --profile rag up -d，或使用 -SkipJudge" }
    if (-not ($models | Where-Object { $_ -like "$JudgeModel*" })) {
        throw "未找到裁判模型 $JudgeModel。请先执行 docker exec resumeai-ollama ollama pull $JudgeModel，或使用 -SkipJudge"
    }
}
if (-not $SkipBuild) {
    Push-Location $backend
    try { & mvn.cmd -q -DskipTests -pl career-ai-service-app -am package }
    finally { Pop-Location }
    if ($LASTEXITCODE -ne 0) { throw 'Maven 打包失败' }
}
if (-not (Test-Path -LiteralPath $aiJar)) { throw "找不到 AI 制品：$aiJar" }

$saved = @{}
foreach ($name in 'OLLAMA_BASE_URL', 'FAITHFULNESS_JUDGE_MODEL', 'FAITHFULNESS_SKIP_JUDGE') {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
try {
    $env:OLLAMA_BASE_URL = $OllamaUrl
    $env:FAITHFULNESS_JUDGE_MODEL = $JudgeModel
    $env:FAITHFULNESS_SKIP_JUDGE = if ($SkipJudge) { 'true' } else { 'false' }
    & java "-Dloader.main=com.resumeai.modeleval.FaithfulnessEvaluationCli" -cp $aiJar `
        org.springframework.boot.loader.launch.PropertiesLauncher (Resolve-Path $Dataset).Path $report
    if ($LASTEXITCODE -ne 0) { throw "忠实度评测执行失败，退出码 $LASTEXITCODE" }
} finally {
    foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
}

$result = Get-Content -LiteralPath $report -Raw -Encoding UTF8 | ConvertFrom-Json
$categories = $result.correctByCategory
$failures = @()
if ($result.rule.falseAlarms -gt 0) { $failures += "规则检查误报 $($result.rule.falseAlarms) 条真实声明" }
foreach ($category in 'inflated_metric', 'nonexistent_tech') {
    $counts = $categories.$category
    if ($counts.rule -lt $counts.cases) { $failures += "规则检查未识别全部 $category（$($counts.rule)/$($counts.cases)）" }
}
if (-not $SkipJudge -and $result.judge.accuracy -lt $MinJudgeAccuracy) {
    $failures += ("裁判模型准确率 {0:P1} 低于 {1:P0}" -f $result.judge.accuracy, $MinJudgeAccuracy)
}
if ($failures.Count -gt 0) { throw ($failures -join '；') }
Write-Host '[PASS] 规则检查无误报，且识别全部放大指标与不存在的技术' -ForegroundColor Green
