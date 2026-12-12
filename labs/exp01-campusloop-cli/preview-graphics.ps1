<# 在当前终端体验真实项目；图片能力实测不可用时自动使用兼容启动画面。 #>
[CmdletBinding()]
param([string]$JavaHome = $env:JAVA_HOME)
$ErrorActionPreference = 'Stop'
$taskRun = Join-Path $PSScriptRoot 'run.ps1'
# 复用调用者的窗口、标签页与输入输出；能力探测统一由运行入口完成。
& $taskRun -JavaHome $JavaHome --demo --timeout 30 --color=always
exit $LASTEXITCODE
