<#
  CampusLoop 编译脚本（Windows PowerShell 5.1 / PowerShell 7 均可）
  用法：powershell -ExecutionPolicy Bypass -File .\build.ps1
  说明：只编译 src 下的源文件，产物写入 build\classes，不污染源码目录。
        路径含空格也可正常工作（PowerShell 直接传递参数数组，不拼接命令行字符串）。
#>
[CmdletBinding()]
param(
    [string]$JavaHome = $env:JAVA_HOME
)

$ErrorActionPreference = 'Stop'

# javac 的中文诊断也需要一致的终端代码页与管道编码。
$consoleUtf8Encoding = New-Object System.Text.UTF8Encoding($false)
[Console]::InputEncoding = $consoleUtf8Encoding
[Console]::OutputEncoding = $consoleUtf8Encoding
$OutputEncoding = $consoleUtf8Encoding

# 解析 JDK 工具路径：优先 JAVA_HOME，其次 PATH。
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
$classesDir = Join-Path $root 'build\classes'

if (-not (Test-Path -LiteralPath $srcDir)) { throw "源目录不存在：$srcDir" }
$sources = @(Get-ChildItem -LiteralPath $srcDir -Recurse -Filter '*.java' -File | Select-Object -ExpandProperty FullName)
if ($sources.Count -eq 0) { throw "在 $srcDir 下没有找到 .java 源文件" }

$javac = Resolve-JdkTool -ToolName 'javac' -JavaHome $JavaHome
Write-Host "[build] javac      : $javac"

if (Test-Path -LiteralPath $classesDir) { Remove-Item -LiteralPath $classesDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $classesDir | Out-Null

& $javac -encoding UTF-8 --release 17 -d $classesDir $sources
if ($LASTEXITCODE -ne 0) { throw "编译失败，javac 退出码 $LASTEXITCODE" }

$resourcesDir = Join-Path $root 'resources'
if (Test-Path -LiteralPath $resourcesDir) {
    Get-ChildItem -LiteralPath $resourcesDir | Copy-Item -Destination $classesDir -Recurse -Force
}

Write-Host "[build] 编译成功   : $($sources.Count) 个源文件 -> $classesDir"
