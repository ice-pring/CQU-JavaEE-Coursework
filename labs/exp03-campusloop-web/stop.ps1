$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$stateFile = Join-Path $PSScriptRoot '.runtime\server.json'
if (-not (Test-Path -LiteralPath $stateFile)) { Write-Host 'CampusLoop当前未运行。'; exit 0 }
$state = Get-Content -LiteralPath $stateFile -Raw -Encoding UTF8 | ConvertFrom-Json
$serverProcess = Get-Process -Id $state.pid -ErrorAction SilentlyContinue
if (-not $serverProcess) { Write-Host 'CampusLoop已停止。'; exit 0 }
$details = Get-CimInstance Win32_Process -Filter "ProcessId=$($state.pid)"
if (-not $details.CommandLine.Contains([string]$state.tomcatBase)) { throw '记录的进程与本项目不符，已停止执行。' }
$client = New-Object Net.Sockets.TcpClient
try {
    $client.Connect('127.0.0.1', [int]$state.shutdownPort)
    $stream = $client.GetStream()
    $bytes = [Text.Encoding]::ASCII.GetBytes([string]$state.shutdownToken)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
} finally { $client.Dispose() }
if (-not $serverProcess.WaitForExit(15000)) { throw '应用正在关闭，请稍后检查进程与日志。' }
Write-Host 'CampusLoop已停止，数据保留在本项目的.runtime目录中。'
