param([ValidateSet('gui', 'cli', 'maintenance')][string]$Mode = 'gui', [switch]$Memory, [string]$DataDirectory = 'data')
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
& (Join-Path $PSScriptRoot 'build.ps1')
$arguments = @("--$Mode", '--data', $DataDirectory)
if ($Memory) { $arguments += '--memory' }
& java '-Dfile.encoding=UTF-8' -jar (Join-Path $PSScriptRoot 'build\atm.jar') @arguments
if ($LASTEXITCODE -ne 0) { throw 'ATM exited with an error.' }
