[CmdletBinding()]
param([string]$JavaHome='')
$ErrorActionPreference='Stop'
if (-not $JavaHome) { $tool=Get-Command javac -ErrorAction Stop; $JavaHome=Split-Path (Split-Path $tool.Source -Parent) -Parent }
& (Join-Path $PSScriptRoot 'build.ps1') -JavaHome $JavaHome
$library=Join-Path $PSScriptRoot 'lib\h2-2.5.252.jar'
$classes=Join-Path $PSScriptRoot 'build\classes'
$target=Join-Path $PSScriptRoot 'build\test-classes'
New-Item -ItemType Directory -Path $target -Force | Out-Null
$sources=@(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'tests') -Recurse -Filter '*.java')
$argfile=Join-Path $PSScriptRoot 'build\test-sources.args'
[IO.File]::WriteAllLines($argfile,@($sources|ForEach-Object{'"'+$_.FullName.Replace('\','/')+'"'}),(New-Object Text.UTF8Encoding($false)))
& (Join-Path $JavaHome 'bin\javac.exe') '-J-Dfile.encoding=UTF-8' '--release' '17' '-encoding' 'UTF-8' '-Xlint:all' '-Werror' '-cp' ($classes+';'+$library) '-d' $target ('@'+$argfile)
if ($LASTEXITCODE -ne 0) { throw '测试编译失败。' }
& (Join-Path $JavaHome 'bin\java.exe') '-Dfile.encoding=UTF-8' '-cp' ($target+';'+$classes+';'+$library) 'labgate.tests.TestRunner'
if ($LASTEXITCODE -ne 0) { throw '验收测试失败。' }
