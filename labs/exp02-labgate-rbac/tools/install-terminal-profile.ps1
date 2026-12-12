[CmdletBinding()]
param([switch]$Preview,[switch]$Uninstall,[switch]$Quiet,[switch]$PassThru)
$ErrorActionPreference='Stop'
if($Preview -and $Uninstall) { throw '-Preview 与 -Uninstall 不能同时使用。' }
$taskProject=Split-Path $PSScriptRoot -Parent
$taskFolder=Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'Microsoft\Windows Terminal\Fragments\LabGate'
$taskFile=Join-Path $taskFolder 'labgate.json'
$taskGuid='{324be248-c3b6-4a5d-9c7e-e36514372646}'
$taskRun=Join-Path $taskProject 'run.ps1'
$taskProfile=[ordered]@{
    guid=$taskGuid
    name='LabGate'
    commandline=('powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "'+$taskRun+'" -InPlace --demo')
    startingDirectory=$taskProject
    tabTitle='LabGate'
    font=[ordered]@{face='Consolas, SimSun';size=14;weight='normal';builtinGlyphs=$true}
    colorScheme='LabGate Ink'
    padding='12, 8'
    useAcrylic=$false
    cursorShape='bar'
    closeOnExit='always'
}
$taskScheme=[ordered]@{
    name='LabGate Ink';background='#0b0e13';foreground='#e3e8ed';cursorColor='#e3e8ed';selectionBackground='#284b5c'
    black='#0b0e13';red='#ed8c94';green='#8fcda2';yellow='#e4b875';blue='#76a8da';purple='#b7a5df';cyan='#64d2df';white='#dbe5ef'
    brightBlack='#8193a5';brightRed='#f4a3aa';brightGreen='#aae0ba';brightYellow='#f1cb8c';brightBlue='#9fc6eb';brightPurple='#d0bff0';brightCyan='#82e1ea';brightWhite='#f2f6fa'
}
$taskJson=[ordered]@{profiles=@($taskProfile);schemes=@($taskScheme)} | ConvertTo-Json -Depth 6
if($Preview) { $taskJson; return }
if(Test-Path -LiteralPath $taskFile) {
    $taskExisting=Get-Content -LiteralPath $taskFile -Raw -Encoding UTF8 | ConvertFrom-Json
    if(@($taskExisting.profiles).Count -ne 1 -or $taskExisting.profiles[0].guid -ne $taskGuid) {
        throw '同名文件不属于 LabGate 的独立配置，未覆盖。'
    }
}
if($Uninstall) {
    if(Test-Path -LiteralPath $taskFile) { Remove-Item -LiteralPath $taskFile }
    Write-Host '已移除 LabGate 独立配置；已有终端默认设置未修改。'
    return
}
New-Item -ItemType Directory -Path $taskFolder -Force | Out-Null
if(Test-Path -LiteralPath $taskFile) {
    $taskBefore=[IO.File]::ReadAllText($taskFile)
    if($taskBefore -ne $taskJson) { [IO.File]::WriteAllText(($taskFile+'.before-update.bak'),$taskBefore,(New-Object Text.UTF8Encoding($false))) }
}
$taskChanged=-not (Test-Path -LiteralPath $taskFile) -or [IO.File]::ReadAllText($taskFile) -ne $taskJson
if($taskChanged){[IO.File]::WriteAllText($taskFile,$taskJson,(New-Object Text.UTF8Encoding($false)))}
if(-not $Quiet) {
    Write-Host '已配置 LabGate 临时标签页：英文 Consolas，中文宋体。'
    Write-Host '退出程序后标签页自动关闭，原标签页字体不变；全局默认设置未修改。'
}
if($PassThru){[pscustomobject]@{path=$taskFile;changed=$taskChanged}}
