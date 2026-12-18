# MotoMap Next — MN05c / MN06 Android (18/12/2026)

**Laboratorio: non sostituisce le mappe correnti.** Nessuna modifica ESP32, BLE, routing attivo, renderer o MapLibre. Ramo `motomap-next` da `android-render-offload@41c379ba01cd921225f4c27c3da303014b326bff` per confrontare lo stesso renderer; `valhalla` resta l'unica integrazione stabile. Il nome è scelto per il comando esistente del launcher e non è fra i trigger push di Project Build. Non fare merge o CI finché autorizzati.

## Risultato MN05c

Italia V7, stesso PBF e TAR: 4.106.642 way persistite e ricontrollate; 2.082.541 esatte riusabili dal grafo; 2.024.101 sostitutive (450.732 ID non allineati, 1.549.746 differenze, 23.623 assenti). SQLite 754.241.536 byte (719,3 MiB), 28.094.534 punti sostitutivi. I 619.656 segmenti non coperti a 25 cm riguardano 436.634 way, ma questo non certifica la topologia. Il criterio esatto è troppo costoso come formato definitivo: conservare questo archivio come riferimento e progettare MN05d dopo il primo risultato Android. Report utente `mn05c-report.json`, complete=true, 12 finestre oracle.

**Non rigenerare il database o Valhalla V7. Non rimuovere MotoMap v4.** La prima prova confronta le adiacenze E6/ID, classe, layer, junction e limite canonico dello stesso PBF; non dimostra equivalenza delle scene live o del matching. Il flag known nel database distingue il limite esplicito dal fallback.

## Cambio rispetto allo ZIP precedente

La prima prova di libreria separata su WSL si è fermata in vcpkg detect_compiler. Il log riepilogativo non identifica la causa primaria. Il nuovo metodo:
- estende il target CMake esistente `valhalla-wrapper` con i tre JNI MN06, senza una seconda copia di Valhalla nell'APK;
- usa un albero CMake ARM64 **separato** in `~/motogps-build/MN06-wrapper-arm64` e riusa i package vcpkg della build ARM64 precedente. Imposta e valida NDK Linux r29 **prima** di configurare e disabilita l'installazione manifest vcpkg in questa build, evitando di toccare la vecchia cache. Se le dipendenze mancano si ferma, non scarica o modifica automaticamente;
- verifica wrapper 0.6.6, engine abbd278e, vcpkg, submodule, architettura AArch64, SONAME, JNI originali più i tre nuovi, dipendenze dinamiche ed ELF 16 KiB;
- crea un AAR debug locale da quello frozen, cambiando esclusivamente la JNI ARM64. L'originale `third_party/valhalla-next` e il suo manifest rimangono intatti; x86_64 resta byte-identico e non supporta la schermata MN06. La release resta sul pacchetto congelato. I runtime del POM congelato sono dichiarati esplicitamente per il debug AAR locale;
- task Gradle `prepareMn06Wrapper` dipendenza della build debug. Stesso launcher, nessuna reinstallazione del launcher. Dopo la prima build, il normale controllo up-to-date di Gradle riusa l'AAR generato e il cache CMake resta persistente. Il primo build può ricompilare il motore nel nuovo albero, ma non rigenera il TAR né reinstalla i package vcpkg;
- il GraphReader della prova è distinto dall'actor di routing, cache semplice nominale 32 MiB e global_synchronized_cache=false; non è una dimostrazione di concorrenza o di RAM limitata rigidamente.

La toolchain NDK è quella Linux già usata; Android Studio e moto-android orchestrano Gradle, il quale avvia WSL solo per la parte C++ necessaria. Non si può linkare al C++ interno del vecchio .so stripped, e non si deve usare l'NDK Windows con una cache vcpkg Linux.

## 1 — Build Android col launcher abituale

Da PowerShell, verificare checkout pulito:
~~~powershell
cd C:\MotoGPS\moto-gps-waveshare
git status --short
~~~

Se avevi applicato la vecchia patch sul ramo locale test/motomap-next, preserva quel lavoro (ispeziona prima l'output, poi eventualmente `git stash push -u -m "MN06 prima prova locale"`). Non applicare più la vecchia patch. Se una vecchia libmotomap-mn06.so è stata copiata in src/debug/jniLibs, spostala fuori dal checkout in una cartella di backup; il nuovo APK rifiuta entrambe le librerie. Non modificare la libreria frozen.

~~~powershell
moto-android motomap-next
~~~

Oppure `moto-android motomap-next -BuildOnly` per sola build. Android Studio: checkout remoto pulito, aprire platforms/android, debug Build/Run usa lo stesso task. L'eventuale sincronizzazione IDE non sostituisce la compilazione. Il launcher richiede JDK21, Android SDK/NDK del progetto; WSL preesistente deve contenere il wrapper e i package compilati per ARM64 sotto `~/MotoGPS/experiments/valhalla-mobile-street-hint`. Se il percorso è diverso, prima del comando si possono impostare in PowerShell `$env:MOTO_MN06_WRAPPER_ROOT` e `$env:MOTO_MN06_NDK` con percorsi **Linux**; il task li inoltra tramite WSLENV. Non cancellare cache. In caso di errore inviare l'intero log di Gradle a partire dalla riga MN06, non solo il riepilogo.

Artefatti locali: platforms/android/app/build/mn06/valhalla-mobile-mn06.aar e .json con pin/hash/audit. L'APK debug è verificato rispetto al nuovo AAR per entrambi gli ABI, e rifiuta la precedente libmotomap-mn06.so. Non usare il vecchio controllo APK frozen per questo APK sperimentale: esso richiede correttamente l'hash ARM64 originale, che qui cambia per definizione. Restano da verificare APK completo, zipalign e allineamenti con lo script diagnostico 16 KiB. Non distribuire questa build. Firma invariata; se install -r fallisce per firma, non disinstallare (rischio perdita mappe).

## 2 — Dati separati (solo dopo build positiva)

Da WSL, scegliere la cartella MN05c già generata (sostituire il nome esatto):
~~~bash
OUT="$HOME/motogps-build/MN05c-YYYYMMDD-HHMMSS"
DEV=/mnt/c/MotoGPS/MotoMap-Next-MN05c-MN06/device
mkdir -p "$DEV"
test -s "$OUT/mn05c-report.json" && test -s "$OUT/italy-v7.mn05c.sqlite"
cp "$OUT/italy-v7.mn05c.sqlite" "$OUT/mn05c-report.json" "$DEV/"
cp "$HOME/motogps-build/ValhallaItaliaV7/valhalla_tiles.tar" "$DEV/"
~~~

Serve circa 2,59 GiB aggiuntivi sul telefono. Se esattamente il TAR V7 (hash nel report) è già in routing, si può omettere la copia TAR sperimentale; non sostituire mai routing/valhalla_tiles.tar per questa prova.

Da PowerShell dopo installazione e una normale apertura dell'app:
~~~powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"  # se SDK custom: tuo percorso adb
$serial = "R5CXA3SF4QT"
$dev = "C:\MotoGPS\MotoMap-Next-MN05c-MN06\device"
$remote = "/sdcard/Android/data/com.motogps.android/files/motomap-next"
& $adb -s $serial shell mkdir -p $remote
& $adb -s $serial push "$dev\italy-v7.mn05c.sqlite" "$remote/"
& $adb -s $serial push "$dev\mn05c-report.json" "$remote/"
& $adb -s $serial push "$dev\valhalla_tiles.tar" "$remote/"
~~~

## 3 — Test a banco (non durante guida)

Terminare eventuale navigazione. Modalità aereo, ESP32 non necessario:
~~~powershell
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell am start -n com.motogps.android/com.motogps.android.map.next.Mn06Activity
~~~
Premere Esegui confronto offline. Debug Activity protetta da DUMP, richiede ARM64; prima verifica SHA256 TAR e delta. 12 finestre (Cuneo, zona densa indicativa, Sestriere, arteria) con prima query e 20 ripetizioni, confronto oracle PBF e v4 installato. Il vecchio report, se presente, viene archiviato. Se il test termina:
~~~powershell
& $adb -s $serial pull "$remote/mn06-report.json" "$dev\mn06-report.json"
~~~
Inviare il JSON e se necessario il log; non inviare TAR o DB. Gate 12/12 oracle exact + ripetibilità, differenze v4 motivate (estratto/cache possono differire), tempi e PSS valutati prima di MN05d e delle scene live. PSS intero processo e cache OS non resettata: non è consumo energetico o prova di ricalcolo concorrente. Verificare anche la normale navigazione con la libreria ricostruita a veicolo fermo prima di qualunque test su strada.

## Verifiche svolte / da svolgere

- 4 test Python generatori/sorgente oracle e 3 test sintetici di repack/bocciatura pin e perdita JNI: OK in ambiente locale. I test ELF/JNI del packaging simulano gli output degli strumenti, non audit di un binario reale.
- Kotlin debug compilato su JVM **con stub**, clipping/dedup/digest test sintetico OK; test Gradle/AGP reali non eseguiti. Bash syntax check OK.
- Primo APK NDK/Gradle non ancora prodotto; vcpkg locale, CMake e APK reali da verificare sul PC. Nessun CI, firmware flash o test Samsung; nessuna promozione.

Dati © OpenStreetMap contributors (ODbL): https://www.openstreetmap.org/copyright. Licenze/provenance della distribuzione frozen rimangono asset; prima della distribuzione della variante verificare dipendenze effettive e avvisi. Solo sperimentazione debug.
