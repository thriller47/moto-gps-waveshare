param(
    [ValidateSet('Stato','Esporta','V4','Next','Isola','Ripristina')]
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
# Only after explicit invocation, with navigation stopped and logs saved.
function Set-Mn11Packages([string]$Operation) {
    if ($Operation -notin @('Isola','Ripristina')) { throw 'Operazione non valida' }
    $package='com.motogps.android'
    if ($Operation -eq 'Isola') {
        $info=Invoke-Mn09Adb @('shell','dumpsys','package',$package)
        if (-not ($info -match 'versionName=.*-MN1[123]-')) { throw 'Installare MN11, MN12 o MN13 con -Mn06.' }
        $files=Invoke-Mn09Adb @('shell','ls','-1',$root)
        if ($files -contains 'mn09-v4' -or $files -contains 'mn08-shadow.disabled') { throw 'Next disabilitato.' }
        $header=Invoke-Mn09Adb @('shell','head','-n','2',$log)
        if (@($header).Count -lt 2) { throw 'Preflight incompleto.' }
        $pre=$header[0] | ConvertFrom-Json
        $ready=$header[1] | ConvertFrom-Json
        $proc=Invoke-Mn09Adb @('shell','pidof',$package)
        if ($pre.version -notin @('MN11','MN12','MN13') -or $pre.mode -ne 'next_only' -or $ready.event -ne 'ready' -or
            ([string]$proc -split '\s+') -notcontains [string]$pre.pid) { throw 'Avviare MN11/MN12/MN13 e attendere ready.' }
    }
    Invoke-Mn09Adb @('shell','run-as',$package,'id')
    Invoke-Mn09Adb @('shell','am','force-stop',$package)
    # The operation is an enum. Paths are fixed and private to this debug app.
    $script=@'
set -eu
live=files/maps/.osm_packages
held=files/.mn11-packages
test -d files/maps
test ! -L files/maps
test ! -L "$live"
test ! -L "$held"
if [ "$1" = Isola ]; then
    test -d "$live" || { echo "Cartella V4 assente"; exit 2; }
    test ! -e "$held" || { echo "Backup gia presente"; exit 3; }
    found=0
    for f in "$live"/*.[mM][oO][tT][oO][mM][aA][pP].[zZ][iI][pP]; do
        if [ -f "$f" ]; then found=1; fi
    done
    test "$found" = 1 || { echo "Nessun pacchetto MotoMap"; exit 4; }
    mv -n "$live" "$held"
    test -d "$held" && test ! -e "$live" || exit 5
    echo "V4 isolata"
else
    if [ ! -e "$held" ]; then test -d "$live" && echo "V4 gia al suo posto" && exit 0; exit 6; fi
    test -d "$held"
    test ! -e "$live" || { echo "Conflitto cartelle, nessuna sovrascrittura"; exit 7; }
    mv -n "$held" "$live"
    test -d "$live" && test ! -e "$held" || exit 8
    echo "Cartella V4 ripristinata"
fi
'@
    $script=$script.Replace("`r","")
    # Avoid native quoting and CRLF differences in Windows PowerShell.
    $payload=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($script))
    Invoke-Mn09Adb @('shell',"echo $payload | base64 -d | run-as $package sh -s -- $Operation")
    Write-Host 'Riaprire la app. Ripristina non cambia il lettore selezionato.'
}
switch ($Azione) {
    'Isola' { Set-Mn11Packages 'Isola' }
    'Ripristina' { Set-Mn11Packages 'Ripristina' }
    'V4' {
        $info=Invoke-Mn09Adb @('shell','dumpsys','package','com.motogps.android')
        if ($info -match 'versionName=.*-MN1[123]-') {
            Invoke-Mn09Adb @('shell','run-as','com.motogps.android','test','!','-e','files/.mn11-packages')
        }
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
        $versionMatch=[regex]::Match(($info -join [Environment]::NewLine), 'versionName=[^\r\n]*?\b(MN1[0123])(?:[-\s]|$)')
        if ($versionMatch.Success) {
            if ($first.Count -lt 2) { Write-Warning 'Preflight incompleto.'; return }
            $start=$first[0] | ConvertFrom-Json
            $ready=$first[1] | ConvertFrom-Json
            if ($start.version -ne $versionMatch.Groups[1].Value -or $start.mode -ne 'next_only' -or $ready.event -ne 'ready') {
                Write-Warning 'Sessione Next non confermata. Attendere il preflight e riprovare.'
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
        } elseif ($obj.event -eq 'late_completion') {
            if ($obj.blocked) { Write-Warning 'Next bloccato dopo una lettura tardiva. Salvare lo ZIP e ripristinare V4 da fermo.' }
            Write-Host "Ultima lettura tardiva: $($obj.source) ($($obj.reason)), request_id=$($obj.request_id)"
        } else { Write-Host "Ultimo evento: $($obj.event)" }
        Write-Host 'Controllare started_ms e orario del telefono. ready indica solo preflight superato.'
    }
}
