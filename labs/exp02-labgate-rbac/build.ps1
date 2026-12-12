[CmdletBinding()]
param([string]$JavaHome = '',[switch]$Rebuild)
$ErrorActionPreference='Stop'
if (-not $JavaHome) { $javacCommand=Get-Command javac -ErrorAction Stop; $JavaHome=Split-Path (Split-Path $javacCommand.Source -Parent) -Parent }
$compiler=Join-Path $JavaHome 'bin\javac.exe'
if (-not (Test-Path -LiteralPath $compiler)) { throw '找不到 javac，请使用 -JavaHome 指定 JDK 17 或更新版本。' }
$taskRoot=$PSScriptRoot
$buildRoot=Join-Path $taskRoot 'build'
[IO.Directory]::CreateDirectory($buildRoot) | Out-Null
function Get-ContentHash([string]$Path) {
    $algorithm=[Security.Cryptography.SHA256]::Create();$stream=[IO.File]::OpenRead($Path)
    try { return ([BitConverter]::ToString($algorithm.ComputeHash($stream))).Replace('-','').ToLowerInvariant() }
    finally { $stream.Dispose();$algorithm.Dispose() }
}
$library=Join-Path $taskRoot 'lib\h2-2.5.252.jar'
if ((Get-ContentHash $library) -ne [IO.File]::ReadAllText($library+'.sha256').Trim()) { throw 'H2 驱动校验失败。' }
$classes=Join-Path $buildRoot 'classes'
$sources=@(Get-ChildItem -LiteralPath (Join-Path $taskRoot 'src') -Filter '*.java' -Recurse | Sort-Object FullName)
$resources=@(Get-ChildItem -LiteralPath (Join-Path $taskRoot 'resources') -File | Sort-Object FullName)
$nativeSource=Join-Path $taskRoot 'tools\ConsoleSupport.cs'
$nativeDll=Join-Path $buildRoot 'console-support.dll'
$nativeInput=$nativeDll+'.input.sha256';$nativeOutput=$nativeDll+'.sha256'
$nativeHash=Get-ContentHash $nativeSource
$nativeValid=(Test-Path -LiteralPath $nativeDll) -and (Test-Path -LiteralPath $nativeInput) -and (Test-Path -LiteralPath $nativeOutput)
if($nativeValid){$nativeValid=([IO.File]::ReadAllText($nativeInput).Trim() -eq $nativeHash) -and ([IO.File]::ReadAllText($nativeOutput).Trim() -eq (Get-ContentHash $nativeDll))}
if(-not $nativeValid) {
    $framework=if([Environment]::Is64BitOperatingSystem){'Framework64'}else{'Framework'}
    $csc=Join-Path ([Environment]::GetFolderPath('Windows')) ('Microsoft.NET\'+$framework+'\v4.0.30319\csc.exe')
    if(Test-Path -LiteralPath $csc) {
        & $csc '/nologo' '/target:library' '/optimize+' ('/out:'+$nativeDll) $nativeSource
        if($LASTEXITCODE -ne 0){throw '控制台辅助组件编译失败。'}
        [IO.File]::WriteAllText($nativeInput,$nativeHash,(New-Object Text.UTF8Encoding($false)))
        [IO.File]::WriteAllText($nativeOutput,(Get-ContentHash $nativeDll),(New-Object Text.UTF8Encoding($false)))
    }
}
$parts=@('release=17;lint=all;werror',([IO.Path]::GetFullPath($compiler)),(Get-ContentHash $compiler),(Get-ContentHash $PSCommandPath),(Get-ContentHash $library),$nativeHash)
foreach($file in @($sources)+@($resources)){$parts+=($file.FullName.Substring($taskRoot.Length)+'='+(Get-ContentHash $file.FullName))}
$sha=[Security.Cryptography.SHA256]::Create()
try{$fingerprint=([BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes(($parts -join "`n"))))).Replace('-','').ToLowerInvariant()}
finally{$sha.Dispose()}
$cacheFile=Join-Path $buildRoot 'build-cache.json';$hit=$false
if(-not $Rebuild -and (Test-Path -LiteralPath $cacheFile)) {
    try {
        $cache=[IO.File]::ReadAllText($cacheFile) | ConvertFrom-Json
        $hit=$cache.fingerprint -eq $fingerprint -and @($cache.outputs).Count -gt 0
        if($hit){$hit=@(Get-ChildItem -LiteralPath $classes -File -Recurse).Count -eq @($cache.outputs).Count}
        foreach($output in @($cache.outputs)) {
            if(-not $hit){break}
            $path=[IO.Path]::GetFullPath((Join-Path $classes $output.path))
            if(-not $path.StartsWith(([IO.Path]::GetFullPath($classes)+[IO.Path]::DirectorySeparatorChar),[StringComparison]::OrdinalIgnoreCase)){$hit=$false;break}
            $hit=(Test-Path -LiteralPath $path) -and (Get-ContentHash $path) -eq $output.sha256
        }
    }catch{$hit=$false}
}
if($hit){Write-Host ('[build] 校验通过，复用 '+$sources.Count+' 个源文件的编译结果。');return}
$staging=Join-Path $buildRoot ('classes-next-'+[Guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($staging) | Out-Null
$argfile=Join-Path $buildRoot 'sources.args'
[IO.File]::WriteAllLines($argfile,@($sources|ForEach-Object{'"'+$_.FullName.Replace('\','/')+'"'}),(New-Object Text.UTF8Encoding($false)))
try {
    & $compiler '-J-Dfile.encoding=UTF-8' '--release' '17' '-encoding' 'UTF-8' '-Xlint:all' '-Werror' '-cp' $library '-d' $staging ('@'+$argfile)
    if($LASTEXITCODE -ne 0){throw 'Java 编译失败，保留上次成功构建；本次不会启动旧代码。'}
    foreach($resource in $resources){Copy-Item -LiteralPath $resource.FullName -Destination $staging -Force}
    $old=Join-Path $buildRoot ('classes-previous-'+[Guid]::NewGuid().ToString('N'))
    if(Test-Path -LiteralPath $classes){[IO.Directory]::Move($classes,$old)}
    try{[IO.Directory]::Move($staging,$classes)}catch{if(Test-Path -LiteralPath $old){[IO.Directory]::Move($old,$classes)};throw}
    if(Test-Path -LiteralPath $old){
        $safeOld=[IO.Path]::GetFullPath($old);$safeBuild=[IO.Path]::GetFullPath($buildRoot)+[IO.Path]::DirectorySeparatorChar
        if(-not $safeOld.StartsWith($safeBuild,[StringComparison]::OrdinalIgnoreCase)){throw '拒绝清理构建目录外的路径。'}
        Remove-Item -LiteralPath $safeOld -Recurse -Force
    }
    $outputs=@(Get-ChildItem -LiteralPath $classes -File -Recurse|ForEach-Object{[ordered]@{path=$_.FullName.Substring($classes.Length+1);sha256=(Get-ContentHash $_.FullName)}})
    [IO.File]::WriteAllText($cacheFile,([ordered]@{fingerprint=$fingerprint;outputs=$outputs}|ConvertTo-Json -Depth 5),(New-Object Text.UTF8Encoding($false)))
    Write-Host ('[build] '+$sources.Count+' 个源文件，JDK 17 严格编译通过。')
}finally{
    if(Test-Path -LiteralPath $staging){
        $safeStage=[IO.Path]::GetFullPath($staging);$safeBuild=[IO.Path]::GetFullPath($buildRoot)+[IO.Path]::DirectorySeparatorChar
        if($safeStage.StartsWith($safeBuild,[StringComparison]::OrdinalIgnoreCase)){Remove-Item -LiteralPath $safeStage -Recurse -Force}
    }
}
