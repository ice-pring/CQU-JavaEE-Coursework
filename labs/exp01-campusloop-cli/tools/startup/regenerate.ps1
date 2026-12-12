<# 仅供美术资源维护：运行程序不需要 Python 或 Pillow。 #>
[CmdletBinding()]
param([string]$JavaHome = $env:JAVA_HOME, [string]$PythonExe = 'python')
$ErrorActionPreference = 'Stop'
$taskRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$taskWork = Join-Path $taskRoot 'build\startup-artwork'
[void](New-Item -ItemType Directory -Force -Path $taskWork)
& (Join-Path $taskRoot 'build.ps1') -JavaHome $JavaHome
if ($JavaHome) {
    $taskJavac = Join-Path $JavaHome 'bin\javac.exe'
    $taskJava = Join-Path $JavaHome 'bin\java.exe'
} else {
    $taskJavac = (Get-Command javac -ErrorAction Stop).Source
    $taskJava = (Get-Command java -ErrorAction Stop).Source
}
$taskClasses = Join-Path $taskRoot 'build\classes'
& $taskJavac -encoding UTF-8 --release 17 -cp $taskClasses -d $taskWork (Join-Path $PSScriptRoot 'SixelGeometryCapture.java')
if ($LASTEXITCODE -ne 0) { throw '几何数据导出工具编译失败' }
$taskGeometry = Join-Path $taskWork 'geometry.json'
& $taskJava -cp ($taskWork + ';' + $taskClasses) campusloop.ui.SixelGeometryCapture $taskGeometry
if ($LASTEXITCODE -ne 0) { throw '几何数据导出失败' }
& $PythonExe (Join-Path $PSScriptRoot 'generate_images.py') --geometry $taskGeometry --output (Join-Path $taskRoot 'resources\campusloop\ui\startup') --preview $taskWork
if ($LASTEXITCODE -ne 0) { throw '图片资源生成失败；仅此维护步骤需要 Pillow' }
