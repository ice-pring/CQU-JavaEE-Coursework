<#
  CampusLoop 测试脚本（Windows PowerShell 5.1 / PowerShell 7 均可）
  用法：powershell -ExecutionPolicy Bypass -File .\test.ps1
  说明：把 src 与 tests 一起编译到 build\test-classes，再运行 campusloop.test.TestRunner。
        任何测试失败都会以非 0 退出码结束。
#>
[CmdletBinding()]
param(
    [string]$JavaHome = $env:JAVA_HOME
)

$ErrorActionPreference = 'Stop'

# 与 run.ps1 保持一致，同时覆盖交互终端与 PowerShell 管道。
$consoleUtf8Encoding = New-Object System.Text.UTF8Encoding($false)
[Console]::InputEncoding = $consoleUtf8Encoding
[Console]::OutputEncoding = $consoleUtf8Encoding
$OutputEncoding = $consoleUtf8Encoding

function Resolve-JdkTool {
    param(
        [Parameter(Mandatory = $true)][string]$ToolName,
        [string]$JavaHome
    )
    if ($JavaHome) {
        $candidate = Join-Path $JavaHome (Join-Path 'bin' ($ToolName + '.exe'))
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    $command = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    throw "未找到 $ToolName。请把 JAVA_HOME 指向 JDK 17，或使用 -JavaHome 参数指定。"
}

$root = $PSScriptRoot
$srcDir = Join-Path $root 'src'
$testsDir = Join-Path $root 'tests'
$testClassesDir = Join-Path $root 'build\test-classes'

$sources = @()
$sources += @(Get-ChildItem -LiteralPath $srcDir -Recurse -Filter '*.java' -File | Select-Object -ExpandProperty FullName)
if (Test-Path -LiteralPath $testsDir) {
    $sources += @(Get-ChildItem -LiteralPath $testsDir -Recurse -Filter '*.java' -File | Select-Object -ExpandProperty FullName)
}
if ($sources.Count -eq 0) { throw '没有找到任何源文件' }

$javac = Resolve-JdkTool -ToolName 'javac' -JavaHome $JavaHome
$java = Resolve-JdkTool -ToolName 'java' -JavaHome $JavaHome

if (Test-Path -LiteralPath $testClassesDir) { Remove-Item -LiteralPath $testClassesDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $testClassesDir | Out-Null

& $javac -encoding UTF-8 --release 17 -d $testClassesDir $sources
if ($LASTEXITCODE -ne 0) {
    Write-Host '[test] 编译失败'
    exit 1
}

$resourcesDir = Join-Path $root 'resources'
if (Test-Path -LiteralPath $resourcesDir) {
    Get-ChildItem -LiteralPath $resourcesDir | Copy-Item -Destination $testClassesDir -Recurse -Force
}

& $java '-Dfile.encoding=UTF-8' -cp $testClassesDir campusloop.test.TestRunner
$exitCode = $LASTEXITCODE
if ($exitCode -ne 0) {
    Write-Host "[test] 存在失败项，退出码 $exitCode"
    exit $exitCode
}
Write-Host '[test] 全部通过'
exit 0
