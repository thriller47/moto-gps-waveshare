$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
function Assert-MotoScriptSyntax {
    param([string]$Source, [string]$Name)
    $tokens = $null
    $errors = $null
    $null = [System.Management.Automation.Language.Parser]::ParseInput($Source, [ref]$tokens, [ref]$errors)
    if ($errors.Count -gt 0) {
        throw ("Invalid PowerShell syntax in " + $Name + ": " + (($errors | ForEach-Object { $_.Message }) -join '; '))
    }
}
$start = '# BEGIN MOTO GPS BUILD COMMANDS'
$end = '# END MOTO GPS BUILD COMMANDS'
$block = @'
# BEGIN MOTO GPS BUILD COMMANDS
function moto-android {
    & (Join-Path $env:LOCALAPPDATA 'MotoGPS\launchers\moto-android.ps1') @args
}
function moto-esp32 {
    param(
        [Parameter(Mandatory=$true,Position=0)][string]$Branch,
        [Parameter(Position=1)][ValidatePattern('^COM[1-9][0-9]*$')][string]$Port = 'COM3',
        [switch]$BuildOnly,
        [switch]$RenderShadow,
        [switch]$ReplayOnly,
        [switch]$ReplayProtected,
        [switch]$LiveProtected,
        [ValidateSet('30','40')][string]$QspiMHz = '30',
        [ValidateSet('1','10')][string]$QueueDepth = '10',
        [ValidateSet('120','240','320','466')][string]$BufferRows = '120',
        [ValidateSet('Grid','Dense','Replay')][string]$BenchScene = 'Grid',
        [ValidateSet('Off','On')][string]$RasterProfile = 'Off',
        [ValidateSet('Off','On')][string]$ShortBands = 'Off',
        [string]$ReplayFile = '',
        [ValidateSet('Quick','Standard','Full')][string]$ReplayMode = 'Standard',
        [ValidateRange(-1,86400)][int]$ReplayStartSec = -1,
        [ValidateSet('Off','On')][string]$FlushProfile = 'Off',
        [ValidateSet('Auto','Off','On')][string]$SwappedRGB565 = 'Auto',
        [ValidateSet('Off','On')][string]$RoundRoadCull = 'Off',
        [ValidateSet('Off','On')][string]$SwappedMask16 = 'Off',
        [ValidateSet('Off','On')][string]$IramBlend = 'Off',
        [ValidateSet('Off','On')][string]$IramLine = 'Off',
        [ValidateSet('1','2')][string]$DrawTiles = '1',
        [ValidateSet('0','1')][string]$NavCore = '0',
        [ValidateSet('2','3')][string]$Draw0Priority = '2',
        [ValidateSet('O2','O3')][string]$LvglOpt = 'O2',
        [ValidateSet('Split','Psram')][string]$LvglPool = 'Split',
        [ValidateSet('Off','On')][string]$DmaStaging = 'Off',
        [ValidateSet('0','5')][string]$GdmaTxPriority = '0',
        [ValidateSet('Off','On')][string]$TeIrqDisarm = 'Off',
        [ValidateSet('Off','On')][string]$LockDiag = 'Off',
        [ValidateSet('Off','On')][string]$GpioIsrReuse = 'Off'
    )
    $launcherArgs = @($Branch, $Port, '-QspiMHz', $QspiMHz, '-QueueDepth', $QueueDepth, '-BenchScene', $BenchScene, '-RasterProfile', $RasterProfile, '-ShortBands', $ShortBands)
    if ($PSBoundParameters.ContainsKey('LockDiag')) { $launcherArgs += @('-LockDiag', $LockDiag) }
    if ($PSBoundParameters.ContainsKey('GpioIsrReuse')) { $launcherArgs += @('-GpioIsrReuse', $GpioIsrReuse) }
    if ($PSBoundParameters.ContainsKey('TeIrqDisarm')) { $launcherArgs += @('-TeIrqDisarm', $TeIrqDisarm) }
    if ($PSBoundParameters.ContainsKey('GdmaTxPriority')) { $launcherArgs += @('-GdmaTxPriority', $GdmaTxPriority) }
    if ($PSBoundParameters.ContainsKey('DmaStaging')) { $launcherArgs += @('-DmaStaging', $DmaStaging) }
    if ($PSBoundParameters.ContainsKey('LvglPool')) { $launcherArgs += @('-LvglPool', $LvglPool) }
    if ($PSBoundParameters.ContainsKey('LvglOpt')) { $launcherArgs += @('-LvglOpt', $LvglOpt) }
    if ($PSBoundParameters.ContainsKey('Draw0Priority')) { $launcherArgs += @('-Draw0Priority', $Draw0Priority) }
    if ($PSBoundParameters.ContainsKey('NavCore')) { $launcherArgs += @('-NavCore', $NavCore) }
    if ($PSBoundParameters.ContainsKey('DrawTiles')) { $launcherArgs += @('-DrawTiles', $DrawTiles) }
    if ($PSBoundParameters.ContainsKey('IramLine')) { $launcherArgs += @('-IramLine', $IramLine) }
    if ($PSBoundParameters.ContainsKey('IramBlend')) { $launcherArgs += @('-IramBlend', $IramBlend) }
    if ($PSBoundParameters.ContainsKey('SwappedMask16')) { $launcherArgs += @('-SwappedMask16', $SwappedMask16) }
    if ($PSBoundParameters.ContainsKey('RoundRoadCull')) { $launcherArgs += @('-RoundRoadCull', $RoundRoadCull) }
    if ($PSBoundParameters.ContainsKey('SwappedRGB565')) { $launcherArgs += @('-SwappedRGB565', $SwappedRGB565) }
    if ($FlushProfile -ne 'Off') { $launcherArgs += @('-FlushProfile', $FlushProfile) }
    if ($ReplayFile) { $launcherArgs += @('-ReplayFile', $ReplayFile) }
    if ($PSBoundParameters.ContainsKey('ReplayMode')) { $launcherArgs += @('-ReplayMode', $ReplayMode) }
    if ($PSBoundParameters.ContainsKey('ReplayStartSec')) { $launcherArgs += @('-ReplayStartSec', "$ReplayStartSec") }
    # Omission lets the installed script choose the target branch default.
    if ($PSBoundParameters.ContainsKey('BufferRows')) { $launcherArgs += @('-BufferRows', $BufferRows) }
    if ($BuildOnly) { $launcherArgs += '-BuildOnly' }
    if ($RenderShadow) { $launcherArgs += '-RenderShadow' }
    if ($ReplayOnly) { $launcherArgs += '-ReplayOnly' }
    if ($ReplayProtected) { $launcherArgs += '-ReplayProtected' }
    if ($LiveProtected) { $launcherArgs += '-LiveProtected' }
    & (Join-Path $env:LOCALAPPDATA 'MotoGPS\launchers\moto-esp32-start.cmd') @launcherArgs
}
function moto-motopack {
    & (Join-Path $env:LOCALAPPDATA 'MotoGPS\launchers\moto-motopack.ps1') @args
}
function moto-simulator {
    & (Join-Path $env:LOCALAPPDATA 'MotoGPS\launchers\moto-simulator.ps1') @args
}
# END MOTO GPS BUILD COMMANDS
'@
Assert-MotoScriptSyntax $block 'Moto GPS profile block'

# Validate all source scripts before replacing any installed launcher.
foreach ($name in @('moto-android.ps1','moto-esp32.ps1','moto-motopack.ps1','moto-simulator.ps1')) {
    Assert-MotoScriptSyntax (Get-Content -Raw -LiteralPath (Join-Path $root $name)) $name
}
# Install independent launchers outside the checkout so switching to a branch
# without the scripts does not remove the commands. Re-run after script updates.
$dir = Join-Path $env:LOCALAPPDATA 'MotoGPS\launchers'
New-Item -ItemType Directory -Force -Path $dir | Out-Null
# The wrappers live outside Git but the build scripts use the real repo root.
# Copy the build scripts and replace their root argument with an explicit path.
foreach ($name in @('moto-android.ps1','moto-esp32.ps1')) {
    $source = Get-Content -Raw -LiteralPath (Join-Path $root $name)
    $needle = 'Update-MotoRepository $Branch $PSScriptRoot'
    if (-not $source.Contains($needle)) { throw "Unexpected script format: $name" }
    $literal = "'" + $root.Replace("'","''") + "'"
    $installedSource = $source.Replace($needle,('Update-MotoRepository $Branch ' + $literal))
    Assert-MotoScriptSyntax $installedSource $name
    $installedSource |
        Set-Content -LiteralPath (Join-Path $dir $name) -Encoding UTF8
}
foreach ($name in @('moto-esp32.cmd','moto-esp32-start.cmd','moto-motopack.ps1','moto-simulator.ps1')) {
    Copy-Item -LiteralPath (Join-Path $root $name) -Destination $dir -Force
}
$profilePath = $PROFILE.CurrentUserAllHosts
New-Item -ItemType Directory -Force -Path (Split-Path $profilePath) | Out-Null
$existing = ''
if (Test-Path -LiteralPath $profilePath) {
    $existing = [string](Get-Content -Raw -LiteralPath $profilePath)
    Copy-Item -LiteralPath $profilePath -Destination ($profilePath + '.moto-backup.' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
}
$pattern = '(?ms)^' + [regex]::Escape($start) + '\r?\n.*?^' + [regex]::Escape($end) + '[ \t]*\r?$'
if ($existing.Contains($start) -or $existing.Contains($end)) {
    if ([regex]::Matches($existing,$pattern).Count -ne 1) { throw 'Existing profile block is incomplete or duplicated. Inspect profile.' }
    $existing = [regex]::Replace($existing,$pattern,[System.Text.RegularExpressions.MatchEvaluator]{param($match) $block})
} else {
    $existing = $existing.TrimEnd() + [Environment]::NewLine + [Environment]::NewLine + $block
}
Assert-MotoScriptSyntax $existing 'Merged PowerShell profile'
Set-Content -LiteralPath $profilePath -Value $existing -Encoding UTF8
Write-Host 'Installed. Open a new Windows PowerShell. Use moto-android debug-gemini -Mn06 for MN09 and C7b.6.5; use valhalla for stable Android, ESP32, MotoPack and simulator.'
