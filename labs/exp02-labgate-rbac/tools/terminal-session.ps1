function Start-LabGateTerminalTab {
    param([string]$Project,[string]$JavaHome,[string[]]$Arguments)
    $profileInfo=& (Join-Path $Project 'tools\install-terminal-profile.ps1') -Quiet -PassThru
    $folder=Join-Path $Project 'build\terminal-sessions'
    [IO.Directory]::CreateDirectory($folder) | Out-Null
    $algorithm=[Security.Cryptography.SHA256]::Create()
    try{$profileHash=([BitConverter]::ToString($algorithm.ComputeHash([IO.File]::ReadAllBytes($profileInfo.path)))).Replace('-','').ToLowerInvariant()}
    finally{$algorithm.Dispose()}
    $profileStamp=Join-Path $folder 'profile-loaded.sha256'
    if($profileInfo.changed -or -not (Test-Path -LiteralPath $profileStamp) -or [IO.File]::ReadAllText($profileStamp).Trim() -ne $profileHash) {
        # 更新settings.json的时间戳，触发Terminal重新加载项目配置片段，文件内容保持原样。
        $settingsFiles=@(
            (Join-Path $env:LOCALAPPDATA 'Packages\Microsoft.WindowsTerminal_8wekyb3d8bbwe\LocalState\settings.json'),
            (Join-Path $env:LOCALAPPDATA 'Packages\Microsoft.WindowsTerminalPreview_8wekyb3d8bbwe\LocalState\settings.json'),
            (Join-Path $env:LOCALAPPDATA 'Microsoft\Windows Terminal\settings.json')
        )
        foreach($settingsFile in $settingsFiles){if(Test-Path -LiteralPath $settingsFile){[IO.File]::SetLastWriteTimeUtc($settingsFile,[DateTime]::UtcNow)}}
        Start-Sleep -Milliseconds 350
        [IO.File]::WriteAllText($profileStamp,$profileHash,(New-Object Text.UTF8Encoding($false)))
    }
    $stem=Join-Path $folder ([Guid]::NewGuid().ToString('N'))
    $request=$stem+'.request.json';$started=$stem+'.started.json';$finished=$stem+'.finished.json'
    $forward=@();if($null -ne $Arguments){$forward=@($Arguments)}
    $payload=[ordered]@{javaHome=$JavaHome;arguments=$forward} | ConvertTo-Json -Depth 4
    [IO.File]::WriteAllText($request,$payload,(New-Object Text.UTF8Encoding($false)))
    $complete=$false
    try {
        $target=if($env:WT_WINDOW_ID){$env:WT_WINDOW_ID}else{'0'}
        $run=Join-Path $Project 'run.ps1'
        & wt.exe '-w' $target 'new-tab' '--profile' 'LabGate' '--title' 'LabGate' '--suppressApplicationTitle' 'powershell.exe' '-NoLogo' '-NoProfile' '-ExecutionPolicy' 'Bypass' '-File' $run '-InPlace' '-SkipBuild' '-SessionFile' $request | Out-Host
        if($LASTEXITCODE -ne 0){throw '无法向当前 Windows Terminal 窗口发送启动请求。'}
        $deadline=[DateTime]::UtcNow.AddSeconds(20)
        while(-not (Test-Path -LiteralPath $started) -and -not (Test-Path -LiteralPath $finished)) {
            if([DateTime]::UtcNow -gt $deadline){throw '临时标签页未确认启动；可用 -InPlace 在当前标签页运行并沿用原字体。'}
            Start-Sleep -Milliseconds 100
        }
        if(-not (Test-Path -LiteralPath $finished)) {
            $info=[IO.File]::ReadAllText($started) | ConvertFrom-Json
            try {
                $child=[Diagnostics.Process]::GetProcessById([int]$info.pid)
                if($child.StartTime.ToUniversalTime().Ticks -eq [long]$info.startTicks){$child.WaitForExit()}
            } catch { if(-not (Test-Path -LiteralPath $finished)){throw '临时标签页进程异常结束。'} }
        }
        $complete=$true
        if(-not (Test-Path -LiteralPath $finished)){throw 'LabGate 标签页被异常关闭，请检查该数据空间的运行日志。'}
        $result=[IO.File]::ReadAllText($finished) | ConvertFrom-Json
        if([int]$result.exitCode -ne 0){
            Write-Host ('LabGate 未正常结束。'+$result.error+' 请检查运行日志。')
        } else { Write-Host '已退出 LabGate，返回原终端。' }
        return [int]$result.exitCode
    } finally {
        if($complete) {
            $allowed=[IO.Path]::GetFullPath($folder)+[IO.Path]::DirectorySeparatorChar
            foreach($file in @($request,$started,$finished)) {
                $absolute=[IO.Path]::GetFullPath($file)
                if($absolute.StartsWith($allowed,[StringComparison]::OrdinalIgnoreCase) -and (Test-Path -LiteralPath $absolute)){Remove-Item -LiteralPath $absolute -Force}
            }
        }
    }
}
