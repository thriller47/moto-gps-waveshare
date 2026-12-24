param(
    [ValidateSet('Stato','Esporta','V4','Next')]
    [string]$Azione='Stato',
    [string]$Serial='R5CXA3SF4QT',
    [string]$Adb=(Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe')
)
$ErrorActionPreference='Stop'
$root='/sdcard/Android/data/com.motogps.android/files/motomap-next'
$marker="$root/mn09-v4"
$log="$root/mn09.jsonl"
function Invoke-Mn09Adb([string[]]$Params) {
    & $Adb -s $Serial @Params
    if ($LASTEXITCODE -ne 0) { throw "Errore ADB $LASTEXITCODE" }
}
if (-not (Test-Path -LiteralPath $Adb -PathType Leaf)) { throw 'Specificare -Adb con il percorso di adb.exe' }
Invoke-Mn09Adb @('get-state')
switch ($Azione) {
    'V4' {
        Invoke-Mn09Adb @('shell','mkdir','-p',$root)
        Invoke-Mn09Adb @('shell','touch',$marker)
        Write-Host 'V4 dal prossimo avvio. Da fermo esportare i log, arrestare completamente la app e riaprirla.'
    }
    'Next' {
        Invoke-Mn09Adb @('shell','rm','-f',$marker)
        $files=Invoke-Mn09Adb @('shell','ls','-1',$root)
        if ($files -contains 'mn08-shadow.disabled') {
            Write-Warning 'Next ancora disabilitato dal marker mn08-shadow.disabled.'
            return
        }
        Write-Host 'Next dal prossimo avvio. Da fermo esportare i log, arrestare completamente la app e riaprirla.'
    }
    'Esporta' {
        $dest=Join-Path $PSScriptRoot ('mn09-'+(Get-Date -Format yyyyMMdd-HHmmss-fff)+'.jsonl')
        Invoke-Mn09Adb @('pull',$log,$dest)
        Write-Host $dest
    }
    'Stato' {
        $info=Invoke-Mn09Adb @('shell','dumpsys','package','com.motogps.android')
        $info | Select-String 'versionName=' | Select-Object -First 1
        $files=Invoke-Mn09Adb @('shell','ls','-1',$root)
        if (($files -contains 'mn09-v4') -or ($files -contains 'mn08-shadow.disabled')) {
            Write-Host 'Marker V4 presente. I log precedenti possono essere obsoleti.'
            return
        }
        if ($files -notcontains 'mn09.jsonl') { Write-Host 'Nessun log Next. Verificare avvio e preflight.'; return }
        $first=@(Invoke-Mn09Adb @('shell','head','-n','2',$log))
        $first
        if ($info -match 'versionName=.*MN10') {
            if ($first.Count -lt 2) { Write-Warning 'Preflight incompleto.'; return }
            $start=$first[0] | ConvertFrom-Json
            $ready=$first[1] | ConvertFrom-Json
            if ($start.version -ne 'MN10' -or $start.mode -ne 'next_only' -or $ready.event -ne 'ready') {
                Write-Warning 'Sessione MN10 non confermata. Attendere il preflight e riprovare.'
                return
            }
            $appProcess=& $Adb -s $Serial shell pidof com.motogps.android
            if ($LASTEXITCODE -ne 0 -or ([string]$appProcess -split '\s+') -notcontains [string]$start.pid) {
                Write-Warning 'Log di un altro avvio o app non attiva. Verificare il preflight.'
                return
            }
        }
        $last=Invoke-Mn09Adb @('shell','tail','-n','1',$log)
        $obj=$last | ConvertFrom-Json
        if ($obj.event -eq 'sample') {
            if ($obj.blocked) { Write-Warning 'Next bloccato. Salvare lo ZIP e ripristinare V4 da fermo.' }
            Write-Host "Ultima richiesta registrata: $($obj.source) -> $($obj.selected) ($($obj.reason))"
        } else { Write-Host "Ultimo evento: $($obj.event)" }
        Write-Host 'Controllare started_ms e orario del telefono. ready indica solo preflight superato.'
    }
}
