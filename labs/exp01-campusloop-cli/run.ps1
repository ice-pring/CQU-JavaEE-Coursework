<#
  CampusLoop 运行脚本（Windows PowerShell 5.1 / PowerShell 7 均可）
  用法：powershell -ExecutionPolicy Bypass -File .\run.ps1 [程序参数]
  说明：先重新编译（调用 build.ps1），再以 campusloop.Main 为入口启动程序。
        控制台输出统一为 UTF-8，避免中文乱码。
#>
# JavaHome只允许用命名参数指定，避免直接执行脚本时把--demo误绑定为路径。
[CmdletBinding(PositionalBinding = $false)]
param(
    [string]$JavaHome = $env:JAVA_HOME,
    [Parameter(ValueFromRemainingArguments = $true)][string[]]$AppArgs
)

$ErrorActionPreference = 'Stop'

# JDK 17 在 Windows 交互终端中按输入代码页选择控制台字符集。
# 因此输入、输出和 PowerShell 管道必须一起设定，不能只改 file.encoding。
$consoleUtf8Encoding = New-Object System.Text.UTF8Encoding($false)
[Console]::InputEncoding = $consoleUtf8Encoding
[Console]::OutputEncoding = $consoleUtf8Encoding
$OutputEncoding = $consoleUtf8Encoding

function Resolve-JdkTool {
    param(
        [Parameter(Mandatory = $true)][string]$ToolName,
        [string]$JavaHome
    )
    if ($JavaHome) {
        $candidate = Join-Path $JavaHome (Join-Path 'bin' ($ToolName + '.exe'))
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    $command = Get-Command $ToolName -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    throw "未找到 $ToolName。请把 JAVA_HOME 指向 JDK 17，或使用 -JavaHome 参数指定。"
}

$root = $PSScriptRoot
& (Join-Path $root 'build.ps1') -JavaHome $JavaHome

$java = Resolve-JdkTool -ToolName 'java' -JavaHome $JavaHome
$classesDir = Join-Path $root 'build\classes'

# 只修改本次终端输出模式，退出时还原；不写注册表或用户配置。
# 旧终端、受限主机或重定向时自动使用纯文本，不额外安装依赖。
$previousAnsiCapability = $env:CAMPUSLOOP_ANSI
$previousTerminalColumns = $env:CAMPUSLOOP_COLUMNS
$previousTerminalRows = $env:CAMPUSLOOP_ROWS
$previousFineArt = $env:CAMPUSLOOP_FINE_ART
$previousSixel = $env:CAMPUSLOOP_SIXEL
$previousCellWidth = $env:CAMPUSLOOP_CELL_WIDTH
$previousCellHeight = $env:CAMPUSLOOP_CELL_HEIGHT
$env:CAMPUSLOOP_SIXEL = '0'
$env:CAMPUSLOOP_CELL_WIDTH = $null
$env:CAMPUSLOOP_CELL_HEIGHT = $null
$env:CAMPUSLOOP_FINE_ART = '0'
$env:CAMPUSLOOP_ANSI = '0'
$nativeConsoleHandle = [IntPtr]::Zero
[uint32]$savedConsoleMode = 0
$restoreConsoleMode = $false
$applicationNotified = $false
$previousConsoleFont = $null
try {
    if (-not [Console]::IsOutputRedirected) {
        try {
            . (Join-Path $PSScriptRoot 'terminal.ps1')
            $nativeConsoleHandle = [CampusLoop.NativeConsole]::GetStdHandle(-11)
            if ([CampusLoop.NativeConsole]::GetConsoleMode($nativeConsoleHandle, [ref]$savedConsoleMode)) {
                $restoreConsoleMode = $true
                # Windows PowerShell 5.1在首次进入原生程序时会恢复旧控制台模式。
                # 先进入应用阶段，再启用VT；随后调用java时不会把VT重新关闭。
                $Host.NotifyBeginApplication()
                $applicationNotified = $true
                # ENABLE_PROCESSED_OUTPUT (1) + ENABLE_VIRTUAL_TERMINAL_PROCESSING (4)
                $colorConsoleMode = $savedConsoleMode -bor 5
                if ([CampusLoop.NativeConsole]::SetConsoleMode($nativeConsoleHandle, $colorConsoleMode)) {
                    $env:CAMPUSLOOP_ANSI = '1'
                }
            }
            # 仅在当前窗口临时选择已安装、且通过完整点阵字形检测的等宽字体。
            # 无字体或终端拒绝选择时保留原字体，并使用通用字符画。
            if (-not [CampusLoop.NativeConsole]::SupportsFineArt()) {
                try {
                    $previousConsoleFont = [CampusLoop.NativeConsole]::ReadFont()
                    [void][CampusLoop.NativeConsole]::TryPreviewFont()
                } catch { }
            }
            $env:CAMPUSLOOP_COLUMNS = [string][Console]::WindowWidth
            $env:CAMPUSLOOP_ROWS = [string][Console]::WindowHeight
            if ([CampusLoop.NativeConsole]::SupportsFineArt()) { $env:CAMPUSLOOP_FINE_ART = '1' }
            if ($env:CAMPUSLOOP_ANSI -eq '1' -and -not [Console]::IsInputRedirected) {
                try {
                    $graphics = [CampusLoop.NativeConsole]::ProbeGraphics(300)
                    if ($null -ne $graphics -and $graphics.Length -eq 2) {
                        $env:CAMPUSLOOP_SIXEL = '1'
                        $env:CAMPUSLOOP_CELL_WIDTH = [string]$graphics[0]
                        $env:CAMPUSLOOP_CELL_HEIGHT = [string]$graphics[1]
                    }
                } catch { $env:CAMPUSLOOP_SIXEL = '0' }
            }
        } catch {
            $env:CAMPUSLOOP_ANSI = '0'
        }
    }
    Push-Location -LiteralPath $root
    try {
        & $java '-Dfile.encoding=UTF-8' -cp $classesDir campusloop.Main @AppArgs
        $applicationExitCode = $LASTEXITCODE
    } finally {
        Pop-Location
    }
} finally {
    try {
        if ($applicationNotified) { $Host.NotifyEndApplication() }
    } finally {
        if ($restoreConsoleMode) {
            [void][CampusLoop.NativeConsole]::SetConsoleMode($nativeConsoleHandle, $savedConsoleMode)
        }
        if ($null -ne $previousConsoleFont) {
            try { [void][CampusLoop.NativeConsole]::RestoreFont($previousConsoleFont) } catch { }
        }
        $env:CAMPUSLOOP_ANSI = $previousAnsiCapability
        $env:CAMPUSLOOP_COLUMNS = $previousTerminalColumns
        $env:CAMPUSLOOP_ROWS = $previousTerminalRows
        $env:CAMPUSLOOP_FINE_ART = $previousFineArt
        $env:CAMPUSLOOP_SIXEL = $previousSixel
        $env:CAMPUSLOOP_CELL_WIDTH = $previousCellWidth
        $env:CAMPUSLOOP_CELL_HEIGHT = $previousCellHeight
    }
}
exit $applicationExitCode
