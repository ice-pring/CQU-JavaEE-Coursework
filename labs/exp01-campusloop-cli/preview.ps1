<# 交互式效果预览：调整本次窗口尺寸，执行真实四屏导览，之后可自由操作。 #>
[CmdletBinding()]
param([string]$JavaHome = $env:JAVA_HOME)

$ErrorActionPreference = 'Stop'
$taskUtf8 = New-Object System.Text.UTF8Encoding($false)
[Console]::InputEncoding = $taskUtf8
[Console]::OutputEncoding = $taskUtf8
$OutputEncoding = $taskUtf8
$taskOldTitle = $null
$taskPreviewExit = 0
$taskSavedFont = $null
try {
    $taskOldTitle = $Host.UI.RawUI.WindowTitle
} catch { }
try {
    try { $Host.UI.RawUI.WindowTitle = 'CampusLoop / 校园二手交易 · 效果预览' } catch { }
    # 仅调整本次窗口；Windows Terminal 等不允许设置尺寸时自动忽略。
    try {
        $taskRaw = $Host.UI.RawUI
        $taskWindow = $taskRaw.WindowSize
        $taskMaximum = $taskRaw.MaxPhysicalWindowSize
        $taskWindow.Width = [Math]::Min(100, $taskMaximum.Width)
        $taskWindow.Height = [Math]::Min(44, $taskMaximum.Height)
        $taskBuffer = $taskRaw.BufferSize
        $taskBuffer.Width = [Math]::Max($taskBuffer.Width, $taskWindow.Width)
        $taskBuffer.Height = [Math]::Max(4000, $taskWindow.Height)
        $taskRaw.BufferSize = $taskBuffer
        $taskRaw.WindowSize = $taskWindow
    } catch { }
    # 仅在本次预览窗口选择已安装且通过字形检测的字体，退出时恢复。
    try {
        if (-not [Console]::IsOutputRedirected) {
            . (Join-Path $PSScriptRoot 'terminal.ps1')
            if (-not [CampusLoop.NativeConsole]::SupportsFineArt()) {
                $taskSavedFont = [CampusLoop.NativeConsole]::ReadFont()
                [void][CampusLoop.NativeConsole]::TryPreviewFont()
            }
        }
    } catch { }
    # 此入口用于查看彩色效果；覆盖父进程的NO_COLOR/TERM偏好，但仍须通过VT实测。
    & (Join-Path $PSScriptRoot 'run.ps1') -JavaHome $JavaHome --demo --tour --timeout 30 --color=always
    $taskPreviewExit = $LASTEXITCODE
} finally {
    if ($null -ne $taskSavedFont) {
        try { [void][CampusLoop.NativeConsole]::RestoreFont($taskSavedFont) } catch { }
    }
    if ($null -ne $taskOldTitle) {
        try { $Host.UI.RawUI.WindowTitle = $taskOldTitle } catch { }
    }
}
exit $taskPreviewExit
