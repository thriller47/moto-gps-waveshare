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
$ErrorActionPreference = 'Stop'
function Invoke-Checked {
    param([string]$Exe, [string[]]$Arguments)
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Exe failed ($LASTEXITCODE)" }
}
function Update-MotoRepository {
    param([string]$Branch, [string]$Root)
    Set-Location -LiteralPath $Root
    Invoke-Checked git @('check-ref-format','--branch',$Branch)
    $dirty = @(& git status --porcelain --untracked-files=no)
    if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect Git status.' }
    $config = 'platforms/esp32/sdkconfig'
    # Only a plain unstaged modification of the generated config is allowed.
    # Staged changes, deletions, conflicts and every other file still block.
    $other = @($dirty | Where-Object { $_ -cne " M $config" })
    if ($other.Count -gt 0) { throw ("Tracked local changes: commit or save them first." + [Environment]::NewLine + ($other -join [Environment]::NewLine)) }
    if ($dirty.Count -gt 0) {
        $backupDir = Join-Path $env:LOCALAPPDATA 'MotoGPS\sdkconfig-backups'
        New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
        $backup = Join-Path $backupDir ('sdkconfig-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff') + '-' + [Guid]::NewGuid().ToString('N'))
        Copy-Item -LiteralPath $config -Destination $backup -ErrorAction Stop
        if ((Get-FileHash -LiteralPath $config).Hash -ne (Get-FileHash -LiteralPath $backup).Hash) { throw 'sdkconfig backup verification failed.' }
        Write-Host "Saved local sdkconfig: $backup"
        Invoke-Checked git @('restore','--worktree','--',$config)
        $remaining = @(& git status --porcelain --untracked-files=no)
        if ($LASTEXITCODE -ne 0 -or $remaining.Count -gt 0) { throw 'Checkout is not clean after sdkconfig backup.' }
    }
    Invoke-Checked git @('fetch','origin')
    & git show-ref --verify --quiet "refs/remotes/origin/$Branch"
    if ($LASTEXITCODE -ne 0) { throw "Remote branch not found: $Branch" }
    Invoke-Checked git @('switch',$Branch)
    Invoke-Checked git @('merge','--ff-only',"origin/$Branch")
    $head = & git rev-parse HEAD
    $remote = & git rev-parse "origin/$Branch"
    if ($LASTEXITCODE -ne 0 -or $head -ne $remote) { throw 'Local HEAD does not match remote; no build.' }
    Invoke-Checked git @('submodule','update','--init','--recursive')
    Invoke-Checked git @('log','-1','--oneline')
}

try {
    if (-not $env:IDF_PATH) { throw 'Run moto first, then use the CMD launcher.' }
    Get-Command idf.py -ErrorAction Stop | Out-Null
    if (-not $BuildOnly) {
        $ports = @([System.IO.Ports.SerialPort]::GetPortNames())
        if ($ports -notcontains $Port) {
            throw "Serial port $Port not found. Available: $($ports -join ', '). Use moto-esp32 $Branch COM4 (or your actual port)."
        }
        Write-Host "Selected serial port: $Port"
    }
    if ($BenchScene -eq 'Replay') {
        if (-not $ReplayFile -or -not (Test-Path -LiteralPath $ReplayFile -PathType Leaf)) {
            throw 'Replay requires -ReplayFile pointing to the original diagnostics ZIP or JSONL.'
        }
        $ReplayFile = (Resolve-Path -LiteralPath $ReplayFile).Path
    } elseif ($ReplayFile -or $ReplayMode -ne 'Standard' -or $ReplayStartSec -ne -1) {
        throw 'Replay options require -BenchScene Replay.'
    }
    Update-MotoRepository $Branch $PSScriptRoot
    Set-Location platforms/esp32
    Invoke-Checked idf.py @('--version')
    $defaults = 'sdkconfig.defaults;sdkconfig.perf.defaults'
    if (-not (Test-Path sdkconfig.perf.defaults)) { throw 'Branch lacks performance defaults; use its documented build procedure.' }
    $required = @(Get-Content sdkconfig.perf.defaults | Where-Object { $_ -match '^CONFIG_[A-Z0-9_]+=y$' })
    if ($required.Count -eq 0) { throw 'Performance defaults are empty.' }
    if (Test-Path sdkconfig) {
        $lines = @(Get-Content sdkconfig)
        $changed = $false
        foreach ($setting in $required) {
            $key = $setting.Split('=')[0]
            if ($lines -cnotcontains $setting) {
                $escaped = [regex]::Escape($key)
                $lines = @($lines | Where-Object { $_ -notmatch "^($escaped=|# $escaped is not set$)" })
                $lines += $setting
                $changed = $true
            }
        }
        if ($changed) {
            $backup = 'sdkconfig.backup.' + (Get-Date -Format 'yyyyMMdd-HHmmss-fff')
            Copy-Item sdkconfig $backup
            $lines | Set-Content sdkconfig -Encoding ASCII
            Write-Host "Saved $backup and enabled required runtime stats."
        }
    }
    # Explicit baseline defaults on every invocation prevent stale cache tests.
    $clockOverride = if ($QspiMHz -eq '40') { '40' } else { '0' }
    $buildArgs = @('-DSDKCONFIG_DEFAULTS='+$defaults)
    $cmakeSource = Get-Content main/CMakeLists.txt -Raw
    if ($cmakeSource.Contains('MOTO_ESP_RENDER_SHADOW')) {
        if ($RenderShadow -and $BenchScene -eq 'Replay' -and -not $cmakeSource.Contains('MOTO_ESP_REPLAY_PARITY')) { throw 'This branch has no embedded replay parity adapter.' }
        $shadowFlag = if ($RenderShadow) { 'ON' } else { 'OFF' }
        $buildArgs += "-DMOTO_ESP_RENDER_SHADOW=$shadowFlag"
    } elseif ($RenderShadow) { throw 'Branch has no RenderShadow experiment.' }
    if ($ReplayOnly -and (-not $RenderShadow -or $BenchScene -ne 'Replay')) { throw 'ReplayOnly requires -RenderShadow -BenchScene Replay.' }
    if ($cmakeSource.Contains('MOTO_ESP_REPLAY_ONLY')) {
        $onlyFlag = if ($ReplayOnly) { 'ON' } else { 'OFF' }
        $buildArgs += "-DMOTO_ESP_REPLAY_ONLY=$onlyFlag"
    } elseif ($ReplayOnly) { throw 'Branch has no ReplayOnly benchmark.' }
    if ($ReplayProtected -and ($ReplayOnly -or -not $RenderShadow -or $BenchScene -ne 'Replay')) { throw 'ReplayProtected requires -RenderShadow -BenchScene Replay and cannot be combined with ReplayOnly.' }
    if ($cmakeSource.Contains('MOTO_ESP_REPLAY_PROTECTED')) {
        $protectedFlag = if ($ReplayProtected) { 'ON' } else { 'OFF' }
        $buildArgs += "-DMOTO_ESP_REPLAY_PROTECTED=$protectedFlag"
    } elseif ($ReplayProtected) { throw 'Branch has no ReplayProtected benchmark.' }
    if ($LiveProtected -and (-not $RenderShadow -or $BenchScene -eq 'Replay' -or $ReplayOnly -or $ReplayProtected)) { throw 'LiveProtected requires RenderShadow and no replay.' }
    if ($cmakeSource.Contains('MOTO_ESP_LIVE_PROTECTED')) {
        $liveFlag = if ($LiveProtected) { 'ON' } else { 'OFF' }
        $buildArgs += "-DMOTO_ESP_LIVE_PROTECTED=$liveFlag"
    } elseif ($LiveProtected) { throw 'Branch has no LiveProtected experiment.' }
    # The new branch has a road-tested 320-row default. Older branches
    # retain 120 unless a buffer is explicitly requested.
    $complexSceneSupported = $cmakeSource.Contains('MOTO_ESP_BENCH_SCENE')
    if ($complexSceneSupported -and -not $PSBoundParameters.ContainsKey('BufferRows')) {
        $BufferRows = '320'
    }
    if ($BenchScene -eq 'Replay') {
        if (-not $cmakeSource.Contains('MOTO_ESP_BENCH_REPLAY')) {
            throw 'This branch does not support real GPS replay.'
        }
        # The source path is resolved before changing checkout or directory.
        # The generated header is confined to the ignored IDF build folder.
        Invoke-Checked python @('../../scripts/diagnostics/prepare_esp_replay.py', $ReplayFile, 'build/moto_replay.generated.hpp', '--mode', $ReplayMode, '--start-sec', "$ReplayStartSec")
    }
    if ($complexSceneSupported) {
        $buildArgs += "-DMOTO_ESP_BENCH_SCENE=$($BenchScene.ToUpperInvariant())"
        Write-Host "Benchmark scene: $BenchScene"
    } elseif ($BenchScene -ne 'Grid') {
        throw 'This branch does not support complex scene A/B parameters.'
    }
    # Branch capability, not the branch name: the same defaults survive a
    # future merge into valhalla. Older test branches keep their old defaults.
    $consolidated = $cmakeSource.Contains('MOTO_DISPLAY_CONSOLIDATED_DEFAULTS')
    if ($consolidated) {
        if ($QspiMHz -ne '30' -or $DmaStaging -ne 'Off' -or $GdmaTxPriority -ne '0' -or $LvglOpt -ne 'O2' -or $IramLine -ne 'Off' -or $SwappedMask16 -ne 'Off' -or $DrawTiles -ne '1' -or $NavCore -ne '0' -or $Draw0Priority -ne '2') {
            throw 'Rejected L experiment: use display-render-l for historical A/B.'
        }
        # A rollback to a smaller buffer, native byte order, or a profiler
        # deliberately selects the split/reference configuration by default.
        # Explicit user flags are never overwritten.
        $candidate = $BufferRows -eq '320' -and $QueueDepth -eq '10' -and $RasterProfile -eq 'Off' -and $FlushProfile -eq 'Off' -and $SwappedRGB565 -ne 'Off'
        if (($PSBoundParameters.ContainsKey('RoundRoadCull') -and $RoundRoadCull -eq 'Off') -or ($PSBoundParameters.ContainsKey('IramBlend') -and $IramBlend -eq 'Off') -or ($PSBoundParameters.ContainsKey('LvglPool') -and $LvglPool -eq 'Split')) { $candidate = $false }
        if ($candidate) {
            if (-not $PSBoundParameters.ContainsKey('SwappedRGB565')) { $SwappedRGB565 = 'On' }
            if (-not $PSBoundParameters.ContainsKey('RoundRoadCull')) { $RoundRoadCull = 'On' }
            if (-not $PSBoundParameters.ContainsKey('IramBlend')) { $IramBlend = 'On' }
            if (-not $PSBoundParameters.ContainsKey('LvglPool') -and $SwappedRGB565 -eq 'On') { $LvglPool = 'Psram' }
            if (-not $PSBoundParameters.ContainsKey('TeIrqDisarm') -and $LvglPool -eq 'Psram' -and $SwappedRGB565 -eq 'On') { $TeIrqDisarm = 'On' }
        }
        if (-not $PSBoundParameters.ContainsKey('LockDiag')) { $LockDiag = 'On' }
        if (-not $PSBoundParameters.ContainsKey('GpioIsrReuse')) { $GpioIsrReuse = 'On' }
        Write-Host "Consolidated display defaults: candidate=$candidate pool=$LvglPool cull=$RoundRoadCull IRAM=$IramBlend TE-disarm=$TeIrqDisarm"
    }
    $l7Supported = $cmakeSource.Contains('L7A requires the complete L6 reference configuration')
    if ($l7Supported) {
        if ($LvglOpt -eq 'O3' -and ($RoundRoadCull -ne 'On' -or $IramBlend -ne 'On' -or $SwappedRGB565 -ne 'On' -or $DrawTiles -ne '1' -or $NavCore -ne '0' -or $Draw0Priority -ne '2' -or $IramLine -ne 'Off' -or $SwappedMask16 -ne 'Off' -or $RasterProfile -ne 'Off' -or $FlushProfile -ne 'Off')) {
            throw 'L7A LvglOpt O3 requires L6: SwappedRGB565 On, RoundRoadCull On, IramBlend On, Tile1, NavCore 0, Draw0Priority 2 and other experiments Off.'
        }
        # Explicit default clears the previous O3 experiment from the cache.
        $buildArgs += "-DMOTO_ESP_LVGL_OPT=$LvglOpt"
        Write-Host "LVGL optimization: $LvglOpt"
    } elseif ($LvglOpt -ne 'O2') {
        throw 'This branch does not support LvglOpt.'
    }
    if ($cmakeSource.Contains('L8B requires the complete L6 O2 reference configuration')) {
        if ($LvglPool -eq 'Psram' -and ($LvglOpt -ne 'O2' -or $RoundRoadCull -ne 'On' -or $IramBlend -ne 'On' -or $SwappedRGB565 -ne 'On' -or $DrawTiles -ne '1' -or $NavCore -ne '0' -or $Draw0Priority -ne '2' -or $IramLine -ne 'Off' -or $SwappedMask16 -ne 'Off' -or $RasterProfile -ne 'Off' -or $FlushProfile -ne 'Off')) {
            throw 'L8B LvglPool Psram requires the L6 O2 reference configuration.'
        }
        $poolMode = if ($LvglPool -eq 'Psram') { 'ON' } else { 'OFF' }
        $buildArgs += "-DMOTO_ESP_LVGL_SINGLE_PSRAM=$poolMode"
        Write-Host "LVGL pool: $LvglPool"
    } elseif ($LvglPool -ne 'Split') {
        throw 'This branch does not support LvglPool.'
    }
    if ($cmakeSource.Contains('L8E2 requires L8B, QSPI30')) {
        if ($DmaStaging -eq 'On' -and ($LvglPool -ne 'Psram' -or $QspiMHz -ne '30' -or $SwappedRGB565 -ne 'On' -or $QueueDepth -ne '10')) {
            throw 'L8E2 DmaStaging On requires L8B, QSPI30, SwappedRGB565 On and baseline QueueDepth10.'
        }
        $buildArgs += "-DMOTO_ESP_LCD_STAGING=$($DmaStaging.ToUpperInvariant())"
        Write-Host "DMA staging: $DmaStaging (On uses queue2 only during automatic benchmark)"
    } elseif ($DmaStaging -ne 'Off') {
        throw 'This branch does not support DmaStaging.'
    }
    if ($cmakeSource.Contains('L8E3 requires L8B direct DMA')) {
        $l8e4Clock = $cmakeSource.Contains('MOTO_ESP_L8E4_QSPI40') -and $QspiMHz -eq '40'
        if ($GdmaTxPriority -ne '0' -and ($LvglPool -ne 'Psram' -or $DmaStaging -ne 'Off' -or ($QspiMHz -ne '30' -and -not $l8e4Clock) -or $SwappedRGB565 -ne 'On' -or $QueueDepth -ne '10')) {
            throw 'L8E3 GdmaTxPriority 5 requires L8B direct DMA, QSPI30 (or isolated L8E4 QSPI40), SwappedRGB565 On and QueueDepth10.'
        }
        if ($l8e4Clock -and $GdmaTxPriority -eq '5') { Write-Host 'L8E4: QSPI40 + GDMA TX5 only during automatic benchmark; normal boot QSPI30/default priority.' }
        $buildArgs += "-DMOTO_ESP_GDMA_TX_PRIORITY=$GdmaTxPriority"
        Write-Host "LCD GDMA TX priority: $GdmaTxPriority (5 only during automatic benchmark)"
    } elseif ($GdmaTxPriority -ne '0') {
        throw 'This branch does not support GdmaTxPriority.'
    }
    if ($cmakeSource.Contains('L8E5 requires L8B direct DMA')) {
        if ($TeIrqDisarm -eq 'On' -and ($LvglPool -ne 'Psram' -or $DmaStaging -ne 'Off' -or $GdmaTxPriority -ne '0' -or $QspiMHz -ne '30' -or $SwappedRGB565 -ne 'On' -or $QueueDepth -ne '10')) {
            throw 'L8E5 TeIrqDisarm On requires L8B direct DMA, QSPI30, default GDMA, SwappedRGB565 On and QueueDepth10.'
        }
        $buildArgs += "-DMOTO_ESP_TE_IRQ_DISARM=$($TeIrqDisarm.ToUpperInvariant())"
        Write-Host "TE IRQ disarm: $TeIrqDisarm (automatic TE-OFF non-paced benchmark only)"
    } elseif ($TeIrqDisarm -ne 'Off') {
        throw 'This branch does not support TeIrqDisarm.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_LOCK_DIAG') -and $cmakeSource.Contains('MOTO_ESP_GPIO_ISR_REUSE')) {
        $buildArgs += "-DMOTO_ESP_LOCK_DIAG=$($LockDiag.ToUpperInvariant())"
        $buildArgs += "-DMOTO_ESP_GPIO_ISR_REUSE=$($GpioIsrReuse.ToUpperInvariant())"
        Write-Host "L8E6 lock diagnostics: $LockDiag; GPIO ISR reuse: $GpioIsrReuse"
    } elseif ($LockDiag -ne 'Off' -or $GpioIsrReuse -ne 'Off') {
        throw 'This branch does not support LockDiag or GpioIsrReuse.'
    }
    # L5C: top-level option is mirrored by main's isolation guard.
    if ($cmakeSource.Contains('L5C requires Tile1')) {
        if ($Draw0Priority -eq '3' -and ($NavCore -ne '0' -or $DrawTiles -ne '1' -or $IramLine -ne 'Off' -or $IramBlend -ne 'Off' -or $SwappedMask16 -ne 'Off' -or $RoundRoadCull -ne 'Off' -or $RasterProfile -ne 'Off' -or $FlushProfile -ne 'Off' -or $SwappedRGB565 -eq 'Off')) {
            throw 'L5C Draw0Priority 3 requires NavCore 0, DrawTiles 1, original swapped RGB565, L2/L3/L4 and profilers Off.'
        }
        $fairPriority = if ($Draw0Priority -eq '2') { 'ON' } else { 'OFF' }
        $buildArgs += "-DMOTO_ESP_DRAW0_FAIR_PRIORITY=$fairPriority"
        Write-Host "CPU0 draw worker priority policy: $Draw0Priority"
    } elseif ($Draw0Priority -ne '2') {
        throw 'This branch does not support Draw0Priority.'
    } elseif ((Get-Content CMakeLists.txt -Raw).Contains('MOTO_ESP_DRAW0_FAIR_PRIORITY')) {
        # Restore the historical default even when switching to K3.
        $buildArgs += '-DMOTO_ESP_DRAW0_FAIR_PRIORITY=ON'
    }
    if ($cmakeSource.Contains('MOTO_ESP_NAV_PRODUCER_CORE')) {
        if ($NavCore -eq '1' -and ($DrawTiles -ne '1' -or $IramLine -ne 'Off' -or $IramBlend -ne 'Off' -or $SwappedMask16 -ne 'Off' -or $RoundRoadCull -ne 'Off' -or $RasterProfile -ne 'Off' -or $FlushProfile -ne 'Off' -or $SwappedRGB565 -eq 'Off')) {
            throw 'L5B NavCore 1 requires DrawTiles 1, original swapped RGB565, L2/L3/L4 Off and profilers Off.'
        }
        # Explicit default also resets a previous experiment's CMake cache.
        $buildArgs += "-DMOTO_ESP_NAV_PRODUCER_CORE=$NavCore"
        Write-Host "NAV producer core (dual-core profile): $NavCore"
    } elseif ($NavCore -ne '0') {
        throw 'This branch does not support NavCore.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_LVGL_DRAW_TILES')) {
        if ($DrawTiles -eq '2' -and ($IramLine -ne 'Off' -or $IramBlend -ne 'Off' -or $SwappedMask16 -ne 'Off' -or $RoundRoadCull -ne 'Off' -or $RasterProfile -ne 'Off' -or $FlushProfile -ne 'Off' -or $SwappedRGB565 -eq 'Off')) {
            throw 'L5A DrawTiles 2 requires original swapped RGB565, L2/L3/L4 Off and profilers Off.'
        }
        # Explicit even when omitted: never inherit Tile2 from CMake cache.
        $buildArgs += "-DMOTO_ESP_LVGL_DRAW_TILES=$DrawTiles"
        Write-Host "LVGL internal draw tiles: $DrawTiles"
    } elseif ($DrawTiles -ne '1') {
        throw 'This branch does not support DrawTiles.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_IRAM_LINE_SKEW')) {
        if ($IramLine -eq 'On' -and ($IramBlend -ne 'Off' -or $SwappedMask16 -ne 'Off' -or $RoundRoadCull -ne 'Off' -or $RasterProfile -ne 'Off' -or $FlushProfile -ne 'Off' -or $SwappedRGB565 -eq 'Off')) {
            throw 'IramLine requires IramBlend Off, original swapped RGB565, RoundRoadCull Off and profilers Off.'
        }
        $buildArgs += "-DMOTO_ESP_IRAM_LINE_SKEW=$($IramLine.ToUpperInvariant())"
        Write-Host "IRAM line rasterizer: $IramLine"
    } elseif ($IramLine -ne 'Off') {
        throw 'This branch does not support IramLine.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_IRAM_SWAPPED_FILL')) {
        if ($IramBlend -eq 'On' -and ($SwappedMask16 -ne 'Off' -or $IramLine -ne 'Off' -or $RasterProfile -ne 'Off' -or $FlushProfile -ne 'Off' -or $SwappedRGB565 -eq 'Off')) {
            throw 'IramBlend requires original swapped RGB565, SwappedMask16/IramLine Off and profilers Off.'
        }
        if ($IramBlend -eq 'On' -and $RoundRoadCull -eq 'On') {
            if (-not $cmakeSource.Contains('Moto L6: combined round-road culling + IRAM swapped fill')) {
                throw 'This branch does not support the L6 combination.'
            }
            if ($DrawTiles -ne '1' -or $NavCore -ne '0' -or $Draw0Priority -ne '2') {
                throw 'L6 requires DrawTiles 1, NavCore 0 and Draw0Priority 2.'
            }
            Write-Host 'L6: combined round-road culling + IRAM swapped fill'
        }
        $buildArgs += "-DMOTO_ESP_IRAM_SWAPPED_FILL=$($IramBlend.ToUpperInvariant())"
        Write-Host "IRAM swapped fill: $IramBlend"
    } elseif ($IramBlend -ne 'Off') {
        throw 'This branch does not support IramBlend.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_SWAPPED_MASK16')) {
        if ($SwappedMask16 -eq 'On' -and ($RoundRoadCull -ne 'Off' -or $RasterProfile -ne 'Off' -or $FlushProfile -ne 'Off' -or $SwappedRGB565 -eq 'Off')) {
            throw 'SwappedMask16 requires swapped RGB565, RoundRoadCull Off and both profilers Off.'
        }
        $buildArgs += "-DMOTO_ESP_SWAPPED_MASK16=$($SwappedMask16.ToUpperInvariant())"
        Write-Host "Swapped mask16: $SwappedMask16"
    } elseif ($SwappedMask16 -ne 'Off') {
        throw 'This branch does not support SwappedMask16.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_ROUND_ROAD_CULL')) {
        $buildArgs += "-DMOTO_ESP_ROUND_ROAD_CULL=$($RoundRoadCull.ToUpperInvariant())"
        Write-Host "Round road culling: $RoundRoadCull"
    } elseif ($RoundRoadCull -ne 'Off') {
        throw 'This branch does not support round road culling.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_SHORT_ROAD_SIMPLIFY')) {
        # Old experimental branches: never reuse an enabled cached trial.
        $buildArgs += '-DMOTO_ESP_SHORT_ROAD_SIMPLIFY=OFF'
    }
    if ($cmakeSource.Contains('MOTO_ESP_SWAPPED_RGB565')) {
        $rasterSupportsSwapped = $cmakeSource.Contains('RasterProfile supports both byte orders (L1)')
        $l8dClock = $cmakeSource.Contains('L8D requires explicit SwappedRGB565 ON') -and $LvglPool -eq 'Psram' -and $QspiMHz -eq '40'
        if ($l8dClock -and $SwappedRGB565 -ne 'On') { throw 'L8D requires explicit SwappedRGB565 On.' }
        if ($SwappedRGB565 -eq 'On' -and (($RasterProfile -ne 'Off' -and -not $rasterSupportsSwapped) -or $BufferRows -ne '320' -or ($QspiMHz -ne '30' -and -not $l8dClock) -or $QueueDepth -ne '10')) {
            throw 'Swapped RGB565 requires compatible raster profiler (or RasterProfile Off), BufferRows320, queue10 and QSPI30 (except isolated L8D).'
        }
        if ($l8dClock) { Write-Host 'L8D: 40 MHz only in automatic TE-OFF dual-core benchmark; normal boot 30 MHz.' }
        $buildArgs += "-DMOTO_ESP_SWAPPED_RGB565=$($SwappedRGB565.ToUpperInvariant())"
        Write-Host "GPS RGB565 swapped: $SwappedRGB565"
    } elseif ($cmakeSource.Contains('MOTO_ESP_SWAPPED_REPLAY')) {
        # Historical I branch: Auto retains its original OFF default.
        $legacySwap = if ($SwappedRGB565 -eq 'On') { 'ON' } else { 'OFF' }
        if ($legacySwap -eq 'ON' -and ($BenchScene -ne 'Replay' -or $FlushProfile -ne 'On' -or $RasterProfile -ne 'Off' -or $BufferRows -ne '320' -or $QspiMHz -ne '30' -or $QueueDepth -ne '10')) {
            throw 'Historical swapped replay requires Replay, FlushProfile On, RasterProfile Off, BufferRows320, QSPI30 and queue10.'
        }
        $buildArgs += "-DMOTO_ESP_SWAPPED_REPLAY=$legacySwap"
        Write-Host "Historical RGB565 swapped replay: $legacySwap"
    } elseif ($SwappedRGB565 -eq 'On') {
        throw 'This branch does not support swapped RGB565.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_FLUSH_PROFILE')) {
        $buildArgs += "-DMOTO_ESP_FLUSH_PROFILE=$($FlushProfile.ToUpperInvariant())"
        Write-Host "Flush profile: $FlushProfile"
    } elseif ($FlushProfile -ne 'Off') {
        throw 'This branch does not support flush profiling.'
    }
    if ($FlushProfile -eq 'On' -and $RasterProfile -ne 'Off') {
        throw 'Run flush and raster profiling separately.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_RASTER_PROFILE')) {
        $buildArgs += "-DMOTO_ESP_RASTER_PROFILE=$($RasterProfile.ToUpperInvariant())"
        Write-Host "Raster profile: $RasterProfile"
    } elseif ($RasterProfile -ne 'Off') {
        throw 'This branch does not support raster profiling.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_SHORT_ROAD_BANDS')) {
        $buildArgs += "-DMOTO_ESP_SHORT_ROAD_BANDS=$($ShortBands.ToUpperInvariant())"
        Write-Host "Short road bands: $ShortBands"
    } elseif ($ShortBands -ne 'Off') {
        throw 'This branch does not support short road bands.'
    }
    if ($cmakeSource.Contains('MOTO_ESP_LCD_CLOCK_OVERRIDE')) {
        $buildArgs += @("-DMOTO_ESP_LCD_CLOCK_OVERRIDE=$clockOverride", "-DMOTO_ESP_LCD_QUEUE_DEPTH=$QueueDepth", "-DMOTO_ESP_DRAW_BUFFER_RETEST_MODE=PSRAM$BufferRows")
        Write-Host "LCD A/B: QSPI $QspiMHz MHz, queue $QueueDepth, PSRAM $BufferRows rows"
    } elseif ($QspiMHz -ne '30' -or $QueueDepth -ne '10' -or $BufferRows -ne '120') {
        throw 'This branch does not support the LCD A/B build parameters.'
    }
    Invoke-Checked idf.py ($buildArgs + @('reconfigure'))
    $actual = @(Get-Content sdkconfig)
    foreach ($setting in $required) {
        if ($actual -cnotcontains $setting) { throw "Kconfig did not enable $setting; inspect sdkconfig before building." }
    }
    # Verify generated commands before spending time building the experiment.
    $verifyL7 = $l7Supported -and ($LvglOpt -eq 'O3' -or $PSBoundParameters.ContainsKey('LvglOpt')) -and $RoundRoadCull -eq 'On' -and $IramBlend -eq 'On'
    if ($verifyL7) {
        Invoke-Checked python @('../../scripts/diagnostics/check_esp_lvgl_opt.py', 'build/compile_commands.json', '--mode', $LvglOpt)
    }
    Invoke-Checked idf.py ($buildArgs + @('build'))
    if ($verifyL7) {
        Invoke-Checked python @('../../scripts/diagnostics/check_esp_lvgl_opt.py', 'build/compile_commands.json', '--mode', $LvglOpt, '--elf', 'build/moto_gps_esp32.elf')
    }
    if ($cmakeSource.Contains('MOTO_ESP_IRAM_LINE_SKEW') -and $PSBoundParameters.ContainsKey('IramLine') -and -not $verifyL7) {
        # Verify the optimized public function, section and size.
        # Fail before flashing if the linker/optimizer changed the experiment.
        Invoke-Checked python @('../../scripts/diagnostics/check_esp_iram_line.py', 'build/moto_gps_esp32.elf', '--mode', $IramLine)
    }
    if ($verifyL7 -or ($cmakeSource.Contains('MOTO_ESP_IRAM_SWAPPED_FILL') -and $PSBoundParameters.ContainsKey('IramBlend')) -or
        ($cmakeSource.Contains('MOTO_ESP_IRAM_LINE_SKEW') -and $PSBoundParameters.ContainsKey('IramLine'))) {
        Invoke-Checked idf.py @('size')
    }
    if (-not $BuildOnly) {
        Invoke-Checked idf.py @('-p',$Port,'flash','monitor')
    }
} catch { Write-Error $_ -ErrorAction Continue; exit 1 }
