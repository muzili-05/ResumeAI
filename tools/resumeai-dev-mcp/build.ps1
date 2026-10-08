param()

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
mvn -B -ntp clean package
