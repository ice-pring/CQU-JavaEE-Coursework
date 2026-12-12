param([Parameter(ValueFromRemainingArguments = $true)][string[]]$AppArguments)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$projectRoot = $PSScriptRoot
$demo = $false
$openBrowser = $true
$rebuild = $false
$port = 8083
foreach ($argument in $AppArguments) {
    switch -Regex ($argument) {
        '^--demo$' { $demo = $true; break }
        '^--no-open$' { $openBrowser = $false; break }
        '^--rebuild$' { $rebuild = $true; break }
        '^--port=(\d+)$' { $port = [int]$Matches[1]; break }
        default { throw "未知参数：$argument。支持 --demo、--no-open、--rebuild、--port=8083。" }
    }
}
if ($port -lt 1024 -or $port -gt 65533) { throw '端口应位于1024—65533。' }
$runtime = Join-Path $projectRoot '.runtime'
$stateFile = Join-Path $runtime 'server.json'
if (Test-Path -LiteralPath $stateFile) {
    $previous = Get-Content -LiteralPath $stateFile -Raw -Encoding UTF8 | ConvertFrom-Json
    $existing = Get-Process -Id $previous.pid -ErrorAction SilentlyContinue
    if ($existing) {
        $details = Get-CimInstance Win32_Process -Filter "ProcessId=$($previous.pid)"
        if (-not $details.CommandLine.Contains([string]$previous.tomcatBase)) { throw '记录的进程与本项目不符，请检查.runtime/server.json。' }
    }
    if ($existing -and -not $rebuild -and $previous.demo -eq $demo -and $previous.port -eq $port) {
        $url = "http://localhost:$($previous.port)/market"
        Write-Host "CampusLoop已在运行：$url"
        if ($openBrowser) { Start-Process $url }
        exit 0
    }
    if ($existing) { & (Join-Path $projectRoot 'stop.ps1') }
}
$java = (Get-Command java.exe -ErrorAction Stop).Source
$javaHome = Split-Path (Split-Path $java -Parent) -Parent
$maven = Join-Path $projectRoot '.tools\apache-maven-3.9.16\bin\mvn.cmd'
$tomcatHome = Join-Path $projectRoot '.tools\apache-tomcat-10.1.61'
if (-not (Test-Path -LiteralPath $maven) -or -not (Test-Path -LiteralPath $tomcatHome)) {
    throw '缺少本地工具。请先运行tools/prepare_workspace.py准备Maven、Tomcat及资源。'
}
$war = Join-Path $projectRoot 'target\campusloop-web.war'
$latestSource = (Get-ChildItem -LiteralPath (Join-Path $projectRoot 'src') -Recurse -File | Measure-Object LastWriteTimeUtc -Maximum).Maximum
$pomTime = (Get-Item -LiteralPath (Join-Path $projectRoot 'pom.xml')).LastWriteTimeUtc
if ($rebuild -or -not (Test-Path -LiteralPath $war) -or (Get-Item -LiteralPath $war).LastWriteTimeUtc -lt $latestSource -or (Get-Item -LiteralPath $war).LastWriteTimeUtc -lt $pomTime) {
    Write-Host '[build] 正在构建Java Web应用……'
    Push-Location $projectRoot
    $savedJavaHome = $env:JAVA_HOME
    try {
        $env:JAVA_HOME = $javaHome
        & $maven '-Dmaven.repo.local=.m2' '-DskipTests' '-q' 'package'
        if ($LASTEXITCODE -ne 0) { throw 'Maven构建失败。' }
    } finally { $env:JAVA_HOME = $savedJavaHome; Pop-Location }
    Write-Host '[build] 构建完成'
} else { Write-Host '[build] 源码未变化，使用已有构建' }
$tomcatBase = Join-Path $runtime 'tomcat'
foreach ($directory in @('conf','logs','temp','webapps','work')) {
    [void](New-Item -ItemType Directory -Path (Join-Path $tomcatBase $directory) -Force)
}
$dataDirectory = Join-Path $runtime $(if ($demo) { 'demo-data' } else { 'data' })
[void](New-Item -ItemType Directory -Path $dataDirectory -Force)
Copy-Item -LiteralPath (Join-Path $tomcatHome 'conf\web.xml') -Destination (Join-Path $tomcatBase 'conf\web.xml') -Force
Copy-Item -LiteralPath (Join-Path $tomcatHome 'conf\logging.properties') -Destination (Join-Path $tomcatBase 'conf\logging.properties') -Force
$shutdownToken = [guid]::NewGuid().ToString('N')
$shutdownPort = $port + 1
$serverXml = @"
<?xml version="1.0" encoding="UTF-8"?>
<Server port="$shutdownPort" address="127.0.0.1" shutdown="$shutdownToken">
  <Service name="CampusLoop">
    <Connector address="127.0.0.1" port="$port" protocol="HTTP/1.1" connectionTimeout="15000" maxThreads="64" maxConnections="256" acceptCount="64" URIEncoding="UTF-8" server="CampusLoop"/>
    <Engine name="CampusLoop" defaultHost="localhost"><Host name="localhost" appBase="webapps" unpackWARs="true" autoDeploy="false" deployOnStartup="true"/></Engine>
  </Service>
</Server>
"@
[IO.File]::WriteAllText((Join-Path $tomcatBase 'conf\server.xml'), $serverXml, (New-Object Text.UTF8Encoding($false)))
$contextXml = '<Context><CookieProcessor className="org.apache.tomcat.util.http.Rfc6265CookieProcessor" sameSiteCookies="lax"/></Context>'
[IO.File]::WriteAllText((Join-Path $tomcatBase 'conf\context.xml'), $contextXml, (New-Object Text.UTF8Encoding($false)))
Copy-Item -LiteralPath $war -Destination (Join-Path $tomcatBase 'webapps\ROOT.war') -Force
$classPath = (Join-Path $tomcatHome 'bin\bootstrap.jar') + ';' + (Join-Path $tomcatHome 'bin\tomcat-juli.jar')
$javaArguments = @('-Xms128m', '-Xmx768m', '-Dfile.encoding=UTF-8', '-Djava.awt.headless=true', "-Dcatalina.home=$tomcatHome", "-Dcatalina.base=$tomcatBase", "-Djava.io.tmpdir=$(Join-Path $tomcatBase 'temp')", "-Dcampusloop.data=$dataDirectory", "-Dcampusloop.demo=$($demo.ToString().ToLowerInvariant())", '-Djava.util.logging.manager=org.apache.juli.ClassLoaderLogManager', "-Djava.util.logging.config.file=$(Join-Path $tomcatBase 'conf\logging.properties')", '-cp', $classPath, 'org.apache.catalina.startup.Bootstrap', 'start')
$quotedArguments = $javaArguments | ForEach-Object { '"' + $_ + '"' }
$serverProcess = Start-Process -FilePath $java -ArgumentList $quotedArguments -WorkingDirectory $projectRoot -WindowStyle Hidden -RedirectStandardOutput (Join-Path $tomcatBase 'logs\stdout.log') -RedirectStandardError (Join-Path $tomcatBase 'logs\stderr.log') -PassThru
$state = @{pid=$serverProcess.Id;port=$port;shutdownPort=$shutdownPort;shutdownToken=$shutdownToken;tomcatBase=$tomcatBase;demo=$demo}
[IO.File]::WriteAllText($stateFile, ($state | ConvertTo-Json), (New-Object Text.UTF8Encoding($false)))
Add-Type -AssemblyName System.Net.Http
$httpHandler = New-Object System.Net.Http.HttpClientHandler
$httpHandler.UseProxy = $false
$httpClient = New-Object System.Net.Http.HttpClient($httpHandler)
$httpClient.Timeout = [TimeSpan]::FromSeconds(3)
$ready = $false
for ($attempt = 0; $attempt -lt 75; $attempt++) {
    if ($serverProcess.HasExited) { break }
    try {
        $httpResponse = $httpClient.GetAsync("http://127.0.0.1:$port/market").GetAwaiter().GetResult()
        $ok = $httpResponse.IsSuccessStatusCode
        $httpResponse.Dispose()
        if ($ok) { $ready = $true; break }
    } catch { }
    Start-Sleep -Milliseconds 400
}
$httpClient.Dispose()
if (-not $ready) { throw "应用未就绪，请查看 $tomcatBase\logs\stderr.log。" }
$url = "http://localhost:$port/market"
Write-Host "CampusLoop Web已启动：$url"
Write-Host '停止服务：powershell -ExecutionPolicy Bypass -File .\stop.ps1'
if ($openBrowser) { Start-Process $url }
