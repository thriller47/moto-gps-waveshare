# RC4 — collaudo pre-merge di Moto Chat GPS
27 dicembre 2026 · candidato debug-gemini · baseline di codice: `b2900d89dc7b51f1433c3e69cdf0e8d77e2593bb` (RC3).
Il commit RC4 aggiorna solo documentazione. Valhalla resta `38232c70f2d47d0f1937f1ebff867b1dc0a98440`. Non eseguire merge, CI, training o promozioni sperimentali in questa fase.

## 1. Prima di cambiare APK o flag: salva e ripristina V4
Da fermo, termina la navigazione e salva **Ferma ed esporta tutto (ZIP)** dall'APK ancora installato. Conserva APK e firmware precedenti e una copia dei pacchetti originali fuori dal telefono. Non cancellare dati, non disinstallare. Non avviare importazioni o download.
Da PowerShell Windows nella root aggiornata:

~~~powershell
Set-Location C:\MotoGPS\moto-gps-waveshare
git status --short
git fetch origin
git switch debug-gemini
git merge --ff-only origin/debug-gemini
git rev-parse HEAD
git submodule update --init --recursive
~~~

Fermarsi se il checkout contiene modifiche locali non riconosciute, se il fast-forward fallisce o se HEAD differisce dal candidato RC4 annunciato. Il launcher gestisce separatamente il backup di sdkconfig locale; non forzare altri reset. Se HEAD è avanzato oltre RC4, non compilare alla cieca.

Con l'APK debug MN13 precedente ancora installato:

~~~powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "R5CXA3SF4QT"
$pkg = "com.motogps.android"
& $adb devices
.\mn09.ps1 Stato
.\mn09.ps1 Esporta
& $adb -s $serial shell run-as $pkg ls -ld files/maps/.osm_packages files/.mn11-packages
~~~

Esporta è facoltativo se il log singolo non esiste; l'assenza del log non dimostra lo stato della V4. Verifica fisicamente le directory (un errore ls per la directory assente è atteso): se esiste soltanto `files/.mn11-packages`, esegui `.\mn09.ps1 Ripristina`. Se entrambe esistono o entrambe mancano, fermati e conserva i dati; non sovrascrivere. Se V4 è già in `files/maps/.osm_packages` non ripetere Ripristina. Verifica anche la presenza del pacchetto MotoMap leggibile nella cartella ripristinata.

Solo dopo V4 ripristinata, disabilita Next e lo shadow vocale, senza toccare altri file:

~~~powershell
.\mn09.ps1 V4
& $adb -s $serial shell am force-stop $pkg
& $adb -s $serial shell run-as $pkg rm -f files/c1062-shadow.mode
~~~

Riapri a mano, verifica strade grigie, mappa e itinerario offline. Mantieni **Offload Parity OFF** e BERTino operativo per la baseline; C7 esplicito solo per il test cambio motore. Se run-as non è disponibile o non puoi verificare V4, non sostituire l'APK: chiedi una procedura specifica. Stato e i log vecchi non sono prova di copertura correntemente attiva.

## 2. Build standard, senza installare/flashare
Da PowerShell Windows, root riga 1, con ambiente abituale. Due launcher standard:

~~~powershell
moto-android debug-gemini -BuildOnly
moto-esp32 debug-gemini -BuildOnly
~~~

Android esegue testDebugUnitTest + assembleDebug. ESP32 usa profilo normale, senza RenderShadow/Replay/LiveProtected; in caso di esito rosso fermati e invia errore completo. Controlla commit dopo ciascun launcher (fanno fetch/update) e conserva log, versione toolchain, artefatti. Non passare -Mn06 e non avere override globali Gradle `motoMn06Enabled=true` o `motoValhallaOfficial=true`: il wrapper congelato deve rimanere attivo. Suffisso debug atteso -C7b6.5 senza MN13.

Inoltre, con JDK 21 e SDK configurati come in [manuale §3](MANUALE_OPERATIVO.md), build release standard:

~~~powershell
Push-Location platforms\android
.\gradlew.bat -PmotoMn06Enabled=false -PmotoValhallaOfficial=false assembleRelease
$buildExit = $LASTEXITCODE
Pop-Location
if ($buildExit -ne 0) { throw "Release fallita: $buildExit" }
~~~

Controlli sui due APK standard (adattare build-tools e SDK; scegliere il file release prodotto dalla build corrente e verificarne l'orario):

~~~powershell
$debug = "platforms\android\app\build\outputs\apk\debug\app-debug.apk"
$release = "platforms\android\app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $release)) { $release = "platforms\android\app\build\outputs\apk\release\app-release-unsigned.apk" }
foreach ($apk in @($debug,$release)) {
    if (-not (Test-Path $apk)) { throw "APK mancante: $apk" }
    py -3 scripts\offline_nlu\verify_android_bundle.py --apk $apk
    if ($LASTEXITCODE -ne 0) { throw "Bundle NLU non valido: $apk" }
    py -3 scripts\diagnostics\check_android_16k_elf.py $apk
    if ($LASTEXITCODE -ne 0) { throw "ELF non valido: $apk" }
    py -3 scripts\diagnostics\valhalla_next_bundle.py verify --apk $apk
    if ($LASTEXITCODE -ne 0) { throw "Valhalla non valido: $apk" }
    & "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\zipalign.exe" -c -P 16 -v 4 $apk
    if ($LASTEXITCODE -ne 0) { throw "ZIP non allineato: $apk" }
    Get-FileHash $apk -Algorithm SHA256
}
Get-FileHash platforms\esp32\build\moto-gps-waveshare.bin -Algorithm SHA256
git rev-parse HEAD
~~~

Conservare APK e firmware (inclusi bootloader/partizioni/signed variant se pertinenti) prima di costruire esperimenti. Non installare unsigned; un eventuale test release su device richiede firma compatibile e backup. Non disinstallare per aggirare un errore di firma/versione. Controllare config ESP32 di riferimento (CPU 240 MHz, PSRAM, risorse display e BLE), senza flag sperimentali.

## 3. Collaudo da fermo (sequenza)
Dopo entrambe le build e i controlli riusciti, installa APK debug standard con il firmware precedente; verifica avvio, mappe, BLE. Poi flasha il firmware standard appena costruito con `idf.py -p COM4 flash monitor` nel corretto ambiente ESP-IDF e directory platforms/esp32, porta reale verificata. In alternativa usa il launcher normale, ricontrollando prima HEAD (rifà build). Installazione Android:

~~~powershell
& $adb -s $serial install -r $debug
~~~

Segna PASS / FAIL / NON ESEGUITO per ogni gruppo. Fallimento bloccante: stop, salva log e riferisci, niente merge.

| Gruppo | Azioni / evidenza attesa |
| --- | --- |
| Avvio e BLE | Avvio a freddo, connessione/riconnessione, 2D/2.5D, strade grigie, zoom, autovelox, avviso e distanza svolta; libero/guidato. Nessun blocco, layout concordato, nessuna freccia svolta nuova. |
| P1-01 radio | A banco: 5 cicli avvio/stop immediato poi fino a 100, anche cambio rete controllato. Registra free PSRAM e largest block prima/dopo a riposo; nessuna perdita progressiva o errore decoder. Non dedurre 100 cicli reali dai 500 casi host. |
| P1-02 NLU | BERTino V7.2: warm reuse, 10 passaggi BERTino→C7→BERTino con comando fra i passaggi, annulla a metà ricerca e riprova. Zero crash/ANR, nessuna azione tardiva; misura PSS con `adb shell dumpsys meminfo com.motogps.android` a riposo prima/dopo, stesso scenario. Ripristina baseline BERTino. |
| P1-03 preferenze | Imposta Touring/evita autostrade/preferisci autostrade ed escludi sterrato in combinazioni coerenti, curva e altri flag; salva e riapri tour, ruota 4–5 volte, pausa/ripresa. Verifica override del tour, preferenze globali al termine e ordine tappe. |
| P1-04 e P2-15 mappe | Solo a banco e con backup: annulla un download cache, prova pulizia/import solo dopo conclusione del writer; avvio navigazione non deve sovrapporsi a import/purge. Verifica che la cache non ricompaia tardivamente. Test esito parziale/ripristino MotoPack soltanto con fixture/copia di laboratorio, non danneggiare il pack reale; se indisponibile NON ESEGUITO. Non necessaria una chiamata al provider per il test host. |
| P1-05 salto BLE | Itinerario con almeno due tappe. Salto da ESP32: una tappa sola, ricalcolo, poi secondo comando legittimo e reconnect. ACK wire e duplicate dopo ricalcolo coperti host; perdita ACK/ritrasmissione reale soltanto se disponiamo di fixture controllata, altrimenti NON ESEGUITO. |
| P1-06 limite | Verifica limite noto → sconosciuto/copertura assente → noto: il valore precedente non rimane appeso, scena BLE valida non cancellata. Non rimuovere mappe reali per simulare il caso. |
| P1-07 Explorer | Su tour nuovo con hint automatico e una tappa manuale, verifica progressione, ricalcolo, salto e ripresa. Per provare snap >60 m serve traccia con endpoint verificabile; la tappa manuale non deve spostarsi. Senza evidenza del caso, gate aperto. |
| P2-05/06/08/09 | Solo prova esplicita C7, senza promozione: route entro durata/cap prima e dopo ricalcolo in anteprima, «andiamo a Cuneo fermandoci per un caffè a Fossano», «portami in corso Nizza 12 Cuneo», comune composto e giro con curve medie e tappa. Confronta anteprima, preferenze, tipo servizio. |
| Energia | Pausa caffè, standby, ripresa, spegnimento da ESP32; verificare Android+ESP32 e radio secondo comportamento precedente. |

Le prove da banco di radio/NN/lease non sostituiscono il collaudo reale. Per release firmata compatibile ripetere almeno avvio, navigazione offline, BERTino, BLE e verifica assenza sperimentali; se non firmabile, registrare solo build/verifica strutturale e mantenere il gate installazione aperto.

## 4. Prova su strada e gate separati
Solo dopo collaudo base da fermo: percorso noto, tratto libero, guidato con tappe, rotonde, ricalcolo per deviazione ordinaria sicura, badge limiti e autovelox, fluidità/shadow OFF; zero crash, schermata vuota persistente, errori evidenti di indicazione o regressioni rispetto alla baseline. Controllare 2D/2.5D anche in arrivo. Non maneggiare telefono o provocare perdite BLE in marcia; fermarsi per operazioni e diagnostica. Esporta ZIP completo da fermo. Se un caso non si presenta, NON ESEGUITO.

Dopo il baseline, in sessioni distinte e solo se autorizzate:
- MN13/Next: nuovo APK `moto-android debug-gemini -Mn06 -BuildOnly`, pin e log separati, riattiva Next solo con TAR/delta verificati; prova normale/isolamento e sempre ripristina V4 prima di tornare ad APK standard. Stato deve attestare versione e PID correnti. Verifica P2-01 e P2-02; badge e copertura.
- Offload Parity: separato con firmware/flag previsti dal manuale, confronta FPS, audit, fallback, heap; poi torna a baseline.
- C7/C10.6.2 shadow: separato, marker esplicito e C7 operativo; nessuna decisione shadow applicata. Debiti P2-07/10/11 restano gate pre-promozione.

## 5. Consegna a Motolab per RC5
Riporta SHA HEAD e SHA256 artefatti, terminali build (debug/unit test, release, firmware), esiti ELF/bundle/ZIP e firma senza chiavi, esito ripristino V4, versione device/firmware, tabella PASS/FAIL/NON ESEGUITO, ZIP diagnosticati e osservazioni. Rimuovi eventuali informazioni personali prima di condividerli. Gli esperimenti non eseguiti restano disattivati e non promossi. P2-15 e P1-07 non chiusi senza evidenza. RC4 rimane aperta fino a verifica; solo dopo audit indipendente RC5 e autorizzazione esplicita si procede verso valhalla/CI consolidata.
