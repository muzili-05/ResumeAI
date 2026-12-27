#requires -Version 7.4
<#
.SYNOPSIS
简历分析准确度评测：在人工标注的简历与 JD 检查点上，统计逐条匹配的覆盖率、判断准确率、证据召回和降级率。

.DESCRIPTION
只出报告，不设门槛。真实模型评测需要先在当前终端设置 DEEPSEEK_API_KEY（脚本不接收 Key 参数，避免出现在命令历史里）：
  $env:DEEPSEEK_API_KEY = '<你的 Key>'
评测不接 RAG。对比输入长度时，用不同的 -MaxPromptChars 各跑一次，报告文件名会带上 provider 和长度。
#>
[CmdletBinding()]
param(
    [ValidateSet('deepseek', 'agy', 'local-demo')]
    [string]$Provider = 'deepseek',
    [string]$ModelName = '',
    [int]$MaxPromptChars = 16000,
    [int]$Repeat = 1,
    [int]$TimeoutSeconds = 45,
    [string]$Dataset = "$PSScriptRoot\analysis-eval\resume-jd-v1.json",
    [string]$Output = '',
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$backend = (Resolve-Path "$PSScriptRoot\..\backend").Path
$aiJar = Join-Path $backend 'career-ai-service-app\target\career-ai-service-app-0.0.1-SNAPSHOT.jar'
if (-not $ModelName) { $ModelName = @{ deepseek = 'deepseek-v4-flash'; agy = 'gemini-4-hydrogen-low'; 'local-demo' = 'local-deterministic-baseline' }[$Provider] }
if (-not $Output) { $Output = Join-Path $backend "target\analysis-eval\report-$Provider-$MaxPromptChars.json" }

if ($Provider -eq 'deepseek' -and -not $env:DEEPSEEK_API_KEY) {
    throw "未设置 DEEPSEEK_API_KEY。请先在当前终端执行 `$env:DEEPSEEK_API_KEY = '<你的 Key>'，或使用 -Provider local-demo 只跑本地规则"
}
if (-not $SkipBuild) {
    Push-Location $backend
    try { & mvn.cmd -q -DskipTests -pl career-ai-service-app -am package }
    finally { Pop-Location }
    if ($LASTEXITCODE -ne 0) { throw 'Maven 打包失败' }
}
if (-not (Test-Path -LiteralPath $aiJar)) { throw "找不到 AI 制品：$aiJar" }

& java "-Dstdout.encoding=UTF-8" "-Dsun.stdout.encoding=UTF-8" `
    "-Dloader.main=com.resumeai.modeleval.AnalysisAccuracyEvaluationCli" -cp $aiJar `
    org.springframework.boot.loader.launch.PropertiesLauncher `
    "--dataset=$((Resolve-Path $Dataset).Path)" "--output=$Output" "--provider=$Provider" `
    "--model-name=$ModelName" "--max-prompt-chars=$MaxPromptChars" "--repeat=$Repeat" "--timeout-seconds=$TimeoutSeconds"
if ($LASTEXITCODE -ne 0) { throw "准确度评测执行失败，退出码 $LASTEXITCODE" }
