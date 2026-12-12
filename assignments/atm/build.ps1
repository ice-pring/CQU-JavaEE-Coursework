$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$classes = Join-Path $PSScriptRoot 'build\classes'
New-Item -ItemType Directory -Path $classes -Force | Out-Null
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& javac -encoding UTF-8 --release 17 -Xlint:all -Werror -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }
& jar --create --file (Join-Path $PSScriptRoot 'build\atm.jar') --main-class atm.ATMMain -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'JAR creation failed.' }
Write-Host 'Built build/atm.jar (JDK 17+)'
