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
        Invoke-Mn09Adb @('shell','touch',$marker)
        Write-Host 'V4 forzata sulle nuove letture. Chiudere e riaprire la app da fermo per svuotare le scene.'
    }
    'Next' {
        Invoke-Mn09Adb @('shell','rm','-f',$marker)
        Write-Host 'Rimosso il solo marker MN09. Salvare i log e riavviare la app da fermo per ripetere i controlli.'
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
        if ($files -notcontains 'mn09.jsonl') { Write-Host 'Nessun log MN09. Verificare avvio e preflight.'; return }
        $first=Invoke-Mn09Adb @('shell','head','-n','2',$log)
        $first
        $last=Invoke-Mn09Adb @('shell','tail','-n','1',$log)
        $obj=$last | ConvertFrom-Json
        if ($obj.event -eq 'sample') {
            Write-Host "Ultima richiesta registrata: $($obj.source) -> $($obj.selected) ($($obj.reason))"
        } else { Write-Host "Ultimo evento: $($obj.event)" }
        Write-Host 'Controllare started_ms e orario del telefono. ready indica solo preflight superato.'
    }
}
