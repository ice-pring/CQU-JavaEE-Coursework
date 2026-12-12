param(
  [switch]$Rebuild
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$jar = Join-Path $root 'backend\target\cqupulse-api-0.1.0.jar'
$srcDir = Join-Path $root 'backend\src'
$pomFile = Join-Path $root 'backend\pom.xml'
$data = Join-Path $root '.runtime\data'
$logOut = Join-Path $root '.runtime\backend-stdout.log'
$logErr = Join-Path $root '.runtime\backend-stderr.log'
$frontend = Join-Path $root 'frontend'

New-Item -ItemType Directory -Force -Path (Join-Path $root '.runtime') | Out-Null

# 先清理上次可能残留的 cqupulse-api 后端进程，避免锁住 JAR 或 H2 数据文件
Get-CimInstance Win32_Process -Filter "Name='java.exe'" -ErrorAction SilentlyContinue |
  Where-Object { $_.CommandLine -like '*cqupulse-api-0.1.0.jar*' } |
  ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
Start-Sleep -Milliseconds 300

$needBuild = $Rebuild -or (-not (Test-Path $jar))
if (-not $needBuild) {
  $jarInfo = Get-Item $jar
  # Spring Boot 可执行 fat JAR 通常 > 20 MB；若 < 5 MB 说明上次 repackage 中断，需强制重打
  if ($jarInfo.Length -lt 5MB) {
    $needBuild = $true
  } else {
    $jarTime = $jarInfo.LastWriteTimeUtc
    $newerSrc = Get-ChildItem -Path $srcDir -Recurse -File | Where-Object { $_.LastWriteTimeUtc -gt $jarTime } | Select-Object -First 1
    $newerPom = (Get-Item $pomFile).LastWriteTimeUtc -gt $jarTime
    if ($newerSrc -or $newerPom) { $needBuild = $true }
  }
}

if ($needBuild) {
  Write-Host '检测到后端需要重新打包，正在使用 Maven 构建可执行 JAR...' -ForegroundColor Cyan
  $localMvn = 'D:\Project\Java\exp\CampusLoopWeb\.tools\apache-maven-3.9.16\bin\mvn.cmd'
  $mvnCmd = if (Test-Path $localMvn) { $localMvn } else { 'mvn.cmd' }
  & $mvnCmd -f $pomFile package -DskipTests
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

Write-Host '启动 CQU Pulse 后端 (http://127.0.0.1:9085)，等待服务就绪...' -ForegroundColor Cyan
$backend = Start-Process -FilePath 'java' `
  -ArgumentList @('-jar', $jar, '--server.port=9085', "--cqupulse.data-root=$data") `
  -WorkingDirectory $root `
  -RedirectStandardOutput $logOut `
  -RedirectStandardError $logErr `
  -WindowStyle Hidden `
  -PassThru

function Show-BackendLogs {
  if (Test-Path $logErr) {
    $errText = Get-Content -Path $logErr -Tail 40 -ErrorAction SilentlyContinue
    if ($errText) {
      Write-Host '--- 后端 stderr ---' -ForegroundColor Red
      $errText | ForEach-Object { Write-Host $_ -ForegroundColor Red }
    }
  }
  if (Test-Path $logOut) {
    $outText = Get-Content -Path $logOut -Tail 40 -ErrorAction SilentlyContinue
    if ($outText) {
      Write-Host '--- 后端 stdout ---' -ForegroundColor Yellow
      $outText | ForEach-Object { Write-Host $_ }
    }
  }
}

try {
  $ready = $false
  $healthInfo = $null
  for ($i = 0; $i -lt 40; $i++) {
    if ($backend.HasExited) {
      Show-BackendLogs
      throw "后端进程异常退出（退出码 $($backend.ExitCode)），详细日志见 $logOut 和 $logErr"
    }
    try {
      $resp = Invoke-WebRequest -Uri 'http://127.0.0.1:9085/api/system/health' -UseBasicParsing -TimeoutSec 2
      if ($resp.StatusCode -eq 200) {
        $healthInfo = $resp.Content | ConvertFrom-Json
        $ready = $true
        break
      }
    } catch {
      Start-Sleep -Milliseconds 500
    }
  }
  if (-not $ready) {
    Show-BackendLogs
    throw "等待后端 9085 端口就绪超时，详细日志见 $logOut 和 $logErr"
  }

  if ($healthInfo) {
    Write-Host ("后端健康就绪！状态: {0} · 校内新闻: {1} 篇 · Lucene 索引: {2} 篇 · 缓存配图: {3} 张 · 数据源: {4} 个" -f $healthInfo.status, $healthInfo.articles, $healthInfo.indexedDocs, $healthInfo.cachedImages, $healthInfo.sources) -ForegroundColor Green
  }
  Write-Host '正在启动 CQU Pulse 前端 (http://127.0.0.1:5315)... 按 Ctrl+C 停止全部服务' -ForegroundColor Green
  Set-Location $frontend
  if (-not (Test-Path (Join-Path $frontend 'node_modules'))) {
    Write-Host '首次运行检测到缺少 frontend/node_modules，正在自动安装前端依赖...' -ForegroundColor Cyan
    npm.cmd install
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
  }
  npm.cmd run dev
} finally {
  if ($backend -and -not $backend.HasExited) {
    Write-Host '正在停止 CQU Pulse 后端...' -ForegroundColor Yellow
    Stop-Process -Id $backend.Id -Force -ErrorAction SilentlyContinue
  }
}
