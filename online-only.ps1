param(
    [ValidateSet('Stato','Isola','Ripristina')]
    [string]$Azione='Stato',
    [string]$Serial='R5CXA3SF4QT',
    [string]$Adb=(Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe')
)
$ErrorActionPreference='Stop'
$package='com.motogps.android'
$external="/sdcard/Android/data/$package/files"
$helper=Join-Path $PSScriptRoot 'scripts\diagnostics\online_only.sh'
if (-not (Test-Path -LiteralPath $Adb -PathType Leaf)) { throw 'Specificare -Adb con il percorso di adb.exe' }
if (-not (Test-Path -LiteralPath $helper -PathType Leaf)) { throw 'Checkout incompleto: manca online_only.sh' }
$scriptText=[IO.File]::ReadAllText($helper).Replace("`r","")
$payload=[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($scriptText))
$session=Get-Date -Format 'yyyyMMdd-HHmmss-fff'
function Invoke-OnlineAdb([string[]]$Params) {
    & $Adb -s $Serial @Params
    if ($LASTEXITCODE -ne 0) { throw "Errore ADB $LASTEXITCODE" }
}
function Invoke-Volume([string]$Operation,[string]$Volume) {
    if ($Volume -eq 'internal') {
        Invoke-OnlineAdb @('shell',"echo $payload | base64 -d | run-as $package sh -s -- $Operation internal $session")
    } else {
        Invoke-OnlineAdb @('shell',"cd $external && echo $payload | base64 -d | sh -s -- $Operation external $session")
    }
}
Invoke-OnlineAdb @('get-state')
$info=Invoke-OnlineAdb @('shell','dumpsys','package',$package)
$info | Select-String 'versionName=' | Select-Object -First 1
Invoke-OnlineAdb @('shell','run-as',$package,'id')
if ($Azione -eq 'Stato') {
    Invoke-Volume 'stato' 'internal'
    Invoke-Volume 'stato' 'external'
    return
}
if ($Azione -eq 'Isola' -and -not ($info -match '^\s*versionName=1\.0\.2-C7b6\.5-RC[56]\s*$')) {
    throw 'Installare prima APK debug standard RC5 o RC6 senza -Mn06; ripristinare V4 prima di cambiare APK.'
}
# Run only while parked, navigation/imports stopped, diagnostic ZIP exported.
Invoke-OnlineAdb @('shell','am','force-stop',$package)
# pidof exits nonzero when no process remains: check its output, not that exit alone.
$running=& $Adb -s $Serial shell pidof $package
if ($LASTEXITCODE -eq 0 -or $running) { throw 'App ancora attiva o verifica PID non riuscita.' }
Invoke-OnlineAdb @('get-state')
try {
    if ($Azione -eq 'Isola') {
        Invoke-Volume 'preflight' 'internal'
        Invoke-Volume 'preflight' 'external'
        Invoke-Volume 'isola' 'internal'
        Invoke-Volume 'isola' 'external'
        Write-Host 'ISOLAMENTO COMPLETO. Riaprire app con Internet attivo; verificare Mappe offline vuote. Non importare pacchetti.'
    } else {
        Invoke-Volume 'restore-check' 'internal'
        Invoke-Volume 'restore-check' 'external'
        Invoke-Volume 'ripristina' 'internal'
        Invoke-Volume 'ripristina' 'external'
        Write-Host 'RIPRISTINO COMPLETO. Riaprire app e verificare pacchetti e percorso.'
    }
} catch {
    Write-Warning 'Non avviare la app se l operazione e incompleta. Eseguire Stato e Ripristina; nessun clear data, niente reinstallazione.'
    throw
}
