[CmdletBinding()]
param([ValidateRange(1,20000)][int]$Count=5000,[string]$Lab='L001',[string]$Prefix='EBATCH',[string]$Output='')
$ErrorActionPreference='Stop'
if ($Prefix -notmatch '^E[A-Z0-9_-]{1,17}$') { throw 'Prefix 必须以 E 开头，使用大写字母、数字、下划线或短横线。' }
if ($Lab -notmatch '^L\d{3}$') { throw '实验室 ID 格式应为 L001。' }
$projectRoot=Split-Path $PSScriptRoot -Parent
if (-not $Output) { $Output=Join-Path $projectRoot 'build\samples\assets-import.csv' }
$destination=[IO.Path]::GetFullPath($Output)
[IO.Directory]::CreateDirectory((Split-Path $destination -Parent)) | Out-Null
if (Test-Path -LiteralPath $destination) { throw '目标文件已存在，请指定新的 -Output，避免覆盖原文件。' }
$writer=New-Object IO.StreamWriter($destination,$false,(New-Object Text.UTF8Encoding($true)))
try {
    $writer.WriteLine('设备ID,设备名称,实验室ID')
    for($index=1;$index -le $Count;$index++) { $writer.WriteLine(('{0}{1:D5},实验设备{1:D5},{2}' -f $Prefix,$index,$Lab)) }
} finally { $writer.Dispose() }
Write-Host ('已生成 '+$Count+' 条真实 CSV 记录：'+$destination)
