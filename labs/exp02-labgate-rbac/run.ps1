[CmdletBinding(PositionalBinding=$false)]
param([string]$JavaHome='', [switch]$SkipBuild, [switch]$Rebuild, [switch]$InPlace, [string]$SessionFile='', [Parameter(ValueFromRemainingArguments=$true)][string[]]$AppArguments)
$ErrorActionPreference='Stop'
$taskSessionStem=''
if($SessionFile) {
    $SessionFile=[IO.Path]::GetFullPath($SessionFile)
    $allowed=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot 'build\terminal-sessions'))+[IO.Path]::DirectorySeparatorChar
    if(-not $SessionFile.StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase) -or [IO.Path]::GetFileName($SessionFile) -notmatch '^[a-f0-9]{32}\.request\.json$'){throw '无效的启动会话文件。'}
    if((Get-Item -LiteralPath $SessionFile).Length -gt 65536){throw '启动参数文件过大。'}
    $taskPayload=[IO.File]::ReadAllText($SessionFile)|ConvertFrom-Json
    $JavaHome=[string]$taskPayload.javaHome;$AppArguments=if($null -eq $taskPayload.arguments){@()}else{@($taskPayload.arguments)}
    $taskSessionStem=$SessionFile.Substring(0,$SessionFile.Length-'.request.json'.Length)
}
if (-not $JavaHome) { $javaCommand=Get-Command java -ErrorAction Stop; $JavaHome=Split-Path (Split-Path $javaCommand.Source -Parent) -Parent }
$java=Join-Path $JavaHome 'bin\java.exe'
if (-not $SkipBuild -or $Rebuild) { & (Join-Path $PSScriptRoot 'build.ps1') -JavaHome $JavaHome -Rebuild:$Rebuild }
if(-not $InPlace -and $env:WT_SESSION -and -not [Console]::IsOutputRedirected -and $AppArguments -notcontains '--help' -and (Get-Command wt.exe -ErrorAction SilentlyContinue)) {
    . (Join-Path $PSScriptRoot 'tools\terminal-session.ps1')
    $taskTabExit=Start-LabGateTerminalTab -Project $PSScriptRoot -JavaHome $JavaHome -Arguments $AppArguments
    if($taskTabExit -ne 0){exit $taskTabExit}
    return
}
$previousEncoding=[Console]::OutputEncoding
$previousInput=[Console]::InputEncoding
$previousPipeline=$OutputEncoding
$previousAnsi=$env:LABGATE_ANSI
$previousColumns=$env:LABGATE_COLUMNS
$previousRows=$env:LABGATE_ROWS
$vtEnabled=$false
$notify=$false
$javaExit=1;$taskFailure=''
try {
    if($taskSessionStem){
        $taskStart=[ordered]@{pid=$PID;startTicks=[Diagnostics.Process]::GetCurrentProcess().StartTime.ToUniversalTime().Ticks;profileId=$env:WT_PROFILE_ID}|ConvertTo-Json
        [IO.File]::WriteAllText(($taskSessionStem+'.start.tmp'),$taskStart,(New-Object Text.UTF8Encoding($false)))
        [IO.File]::Move(($taskSessionStem+'.start.tmp'),($taskSessionStem+'.started.json'))
    }
    $utf8=New-Object Text.UTF8Encoding($false)
    [Console]::OutputEncoding=$utf8; [Console]::InputEncoding=$utf8; $OutputEncoding=$utf8
    $env:LABGATE_ANSI='0'
    $env:LABGATE_COLUMNS='80'
    $env:LABGATE_ROWS='25'
    if (-not [Console]::IsOutputRedirected) {
      try {
        if (-not ('LabGateConsoleMode' -as [type])) {
            $taskNativeDll=Join-Path $PSScriptRoot 'build\console-support.dll'
            if(Test-Path -LiteralPath $taskNativeDll){Add-Type -Path $taskNativeDll}
            else {
            Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class LabGateConsoleMode {
 [DllImport("kernel32.dll")] public static extern IntPtr GetStdHandle(int n);
 [DllImport("kernel32.dll")] public static extern bool GetConsoleMode(IntPtr h,out uint mode);
 [DllImport("kernel32.dll")] public static extern bool SetConsoleMode(IntPtr h,uint mode);
}
'@
            }
        }
        $Host.UI.RawUI | Out-Null
        $env:LABGATE_COLUMNS=[string]$Host.UI.RawUI.WindowSize.Width
        $env:LABGATE_ROWS=[string]$Host.UI.RawUI.WindowSize.Height
        $Host.NotifyBeginApplication(); $notify=$true
        $handle=[LabGateConsoleMode]::GetStdHandle(-11)
        [uint32]$previousMode=0
        if ([LabGateConsoleMode]::GetConsoleMode($handle,[ref]$previousMode)) {
            $vtEnabled=[LabGateConsoleMode]::SetConsoleMode($handle,($previousMode -bor 4))
            if ($vtEnabled) { $env:LABGATE_ANSI='1' }
        }
      } catch { $env:LABGATE_ANSI='0' }
    }
    $classpath=(Join-Path $PSScriptRoot 'build\classes')+';'+(Join-Path $PSScriptRoot 'lib\h2-2.5.252.jar')
    & $java '-Dfile.encoding=UTF-8' '-Dsun.stdout.encoding=UTF-8' '-Dsun.stderr.encoding=UTF-8' '-cp' $classpath 'labgate.Main' '--root' $PSScriptRoot @AppArguments
    $javaExit=$LASTEXITCODE
    if($javaExit -ne 0){$taskFailure='Java 退出码 '+$javaExit+'；可用 -InPlace 在当前标签页查看详细提示。'}
} catch {
    $taskFailure=$_.Exception.Message
    throw
} finally {
    if ($vtEnabled) {
        [Console]::Write(([char]27+'[0m'+[char]27+'[?25h'))
        [void][LabGateConsoleMode]::SetConsoleMode($handle,$previousMode)
    }
    if ($notify) { $Host.NotifyEndApplication() }
    [Console]::OutputEncoding=$previousEncoding; [Console]::InputEncoding=$previousInput; $OutputEncoding=$previousPipeline
    $env:LABGATE_ANSI=$previousAnsi
    $env:LABGATE_COLUMNS=$previousColumns
    $env:LABGATE_ROWS=$previousRows
    if($taskSessionStem) {
        $taskResult=[ordered]@{exitCode=$javaExit;error=$taskFailure}|ConvertTo-Json
        $taskResultTemp=$taskSessionStem+'.result.tmp'
        [IO.File]::WriteAllText($taskResultTemp,$taskResult,(New-Object Text.UTF8Encoding($false)))
        [IO.File]::Move($taskResultTemp,($taskSessionStem+'.finished.json'))
    }
}
if ($javaExit -ne 0) { throw ('LabGate 退出码：'+$javaExit) }
