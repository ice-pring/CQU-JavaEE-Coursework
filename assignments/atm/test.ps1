$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
& (Join-Path $PSScriptRoot 'build.ps1')
$testClasses = Join-Path $PSScriptRoot 'build\test-classes'
New-Item -ItemType Directory -Path $testClasses -Force | Out-Null
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'tests') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& javac -encoding UTF-8 --release 17 -Xlint:all -Werror -cp (Join-Path $PSScriptRoot 'build\classes') -d $testClasses @sources
if ($LASTEXITCODE -ne 0) { throw 'Test compilation failed.' }
$classPath = (Join-Path $PSScriptRoot 'build\classes') + [IO.Path]::PathSeparator + $testClasses
& java '-Dfile.encoding=UTF-8' '-Djava.awt.headless=true' -cp $classPath atm.TestSuite
if ($LASTEXITCODE -ne 0) { throw 'Business tests failed.' }
if (Test-Path -LiteralPath (Join-Path $testClasses 'atm\UiEvidence.class')) {
    & java '-Dfile.encoding=UTF-8' '-Djava.awt.headless=true' -cp $classPath atm.UiEvidence
    if ($LASTEXITCODE -ne 0) { throw 'Swing tests failed.' }
}
