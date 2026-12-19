# MotoMap Next — MN05c / MN06 / MN05d / MN07a / MN07b/c / MN07d / MN07d.1 Android (19/12/2026)

**Laboratorio: non sostituisce le mappe correnti.** Nessuna modifica ESP32, BLE, routing attivo, renderer o MapLibre. Ramo `motomap-next` da `android-render-offload@41c379ba01cd921225f4c27c3da303014b326bff` per confrontare lo stesso renderer; `valhalla` resta l'unica integrazione stabile. Il nome è scelto per il comando esistente del launcher e non è fra i trigger push di Project Build. Non fare merge o CI finché autorizzati.

## Risultato MN05c

Italia V7, stesso PBF e TAR: 4.106.642 way persistite e ricontrollate; 2.082.541 esatte riusabili dal grafo; 2.024.101 sostitutive (450.732 ID non allineati, 1.549.746 differenze, 23.623 assenti). SQLite 754.241.536 byte (719,3 MiB), 28.094.534 punti sostitutivi. I 619.656 segmenti non coperti a 25 cm riguardano 436.634 way, ma questo non certifica la topologia. Il criterio esatto è troppo costoso come formato definitivo: conservare questo archivio come riferimento e progettare MN05d dopo il primo risultato Android. Report utente `mn05c-report.json`, complete=true, 12 finestre oracle.

**Non rigenerare il PBF o Valhalla V7. Non rimuovere MotoMap v4.** Conservare il database MN05c originale e convertirne una copia come sotto. La prima prova confronta le adiacenze E6/ID, classe, layer, junction e limite canonico dello stesso PBF; non dimostra equivalenza delle scene live o del matching. Il flag known nel database distingue il limite esplicito dal fallback.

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

## 2 — Dati separati MN06-grid (solo dopo build positiva)

**Procedura di riferimento già eseguita sul Samsung; per il prossimo test MN05d andare alla sezione 4.**

**Correzione MN06-grid (18/12/2026):** l'utente conferma build APK riuscita, ma il Samsung segnala `SQLiteException: no such module: rtree_i32`. Il database originale usa una virtual table SQLite non disponibile nella runtime del test. Non aggiungiamo un'altra libreria SQLite: convertiamo in WSL il delta verificato in un database ordinario, schema `mn05c-exact-grid-1`, griglia E6 da 20.000 unità, indice B-tree `(cell,way)`, fallback separato per bbox oltre 64 celle. La query usa anche il filtro bbox e il clipping E6 originali; per finestre oltre 400 celle usa scansione bbox esatta. Nessuna modifica alle geometrie, alla topologia o al wrapper JNI. La dimensione e le prestazioni del nuovo archivio sono ancora da misurare sull'Italia/Samsung.

Da WSL dopo aggiornamento del checkout Windows con il launcher, convertire l'archivio MN05c già generato. Il comando cerca il report originale con hash noto tra le cartelle direttamente sotto `~/motogps-build`; in alternativa passare come primo argomento la cartella MN05c originale esatta. Non riscrive l'originale; richiede spazio per la nuova copia e verifica hash, righe/byte, bounds, 12 finestre bbox e integrità. Attendere READY prima di copiare:

~~~bash
cd /mnt/c/MotoGPS/moto-gps-waveshare
GRID="$HOME/motogps-build/MN05c-grid-$(date +%Y%m%d-%H%M%S)"
DEV=/mnt/c/MotoGPS/MotoMap-Next-MN05c-MN06/device
python3 scripts/diagnostics/motomap_next/mn05c/migrate_grid.py "$HOME/motogps-build" "$GRID" &&
  mkdir -p "$DEV" &&
  cp "$GRID/italy-v7.mn05c.sqlite" "$GRID/mn05c-report.json" "$DEV/"
~~~

Copiare anche il TAR V7 in `$DEV` **solo se non è già sul telefono** nella cartella di prova o se il TAR esatto non è già in routing. Non sostituire mai routing/valhalla_tiles.tar. Verificare spazio libero per la nuova dimensione riportata da migrate_grid.py e il TAR di circa 1,9 GiB se necessario.

~~~bash
cp "$HOME/motogps-build/ValhallaItaliaV7/valhalla_tiles.tar" "$DEV/"
~~~

Da PowerShell dopo installazione e una normale apertura dell'app:
~~~powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"  # se SDK custom: tuo percorso adb
$serial = "R5CXA3SF4QT"
$dev = "C:\MotoGPS\MotoMap-Next-MN05c-MN06\device"
$remote = "/sdcard/Android/data/com.motogps.android/files/motomap-next"
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell mkdir -p $remote
& $adb -s $serial push "$dev\italy-v7.mn05c.sqlite" "$remote/"
& $adb -s $serial push "$dev\mn05c-report.json" "$remote/"
# Solo se TAR V7 non già disponibile sul telefono:
& $adb -s $serial push "$dev\valhalla_tiles.tar" "$remote/"
~~~

## 3 — Test a banco (non durante guida)

Terminare eventuale navigazione. Modalità aereo, ESP32 non necessario:
~~~powershell
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell am start -n com.motogps.android/com.motogps.android.map.next.Mn06Activity
~~~
Premere MN06 · Riferimento MN05c (nelle versioni precedenti: Esegui confronto offline). Debug Activity protetta da DUMP, richiede ARM64; prima verifica SHA256 TAR e delta. 12 finestre (Cuneo, zona densa indicativa, Sestriere, arteria) con prima query e 20 ripetizioni, confronto oracle PBF e v4 installato. Il vecchio report, se presente, viene archiviato. Se il test termina:
~~~powershell
& $adb -s $serial pull "$remote/mn06-report.json" "$dev\mn06-report.json"
~~~
Inviare il JSON e se necessario il log; non inviare TAR o DB. Gate 12/12 oracle exact + ripetibilità, differenze v4 motivate (estratto/cache possono differire), tempi e PSS valutati prima delle scene live. PSS intero processo e cache OS non resettata: non è consumo energetico o prova di ricalcolo concorrente. Verificare anche la normale navigazione con la libreria ricostruita a veicolo fermo prima di qualunque test su strada.

## 4 — MN05d lossless: confronto sul Samsung

**Procedura di riferimento già eseguita; per MN07a andare alla sezione 5.**

### Baseline misurata (report utente, APK grid 2b97f895)

- 12/12 hash oracle identici, 15.560 segmenti sommati (non unici), 240/240 query warm stabili, zero differenze V4. motorway-250 vuota: non prova geometrie in quella finestra.
- Delta grid 666.583.040 byte (635,7 MiB), -83,6 MiB / -11,6% vs RTree. TAR 2.027.540.480 byte, combinazione 2.694.123.520 byte.
- Prima query Next 3,30–66,85 ms vs 728–859 ms V4 dopo clearTileCache; non cold OS. Warm p95 Next peggiore rispetto a V4 (1,28–10,03×). Cuneo 1500 p95 69,08 vs 36,57 ms; median native 14,35 e merge 50,35 ms. Il merge contiene più operazioni: il parsing testuale è candidato, non una causa isolata.
- PSS intero processo 116,7→167,6 MiB, massimo campionato 185,9 MiB. Nessuna prova navigazione concorrente, BLE, FPS o autonomia.

### Formato sperimentale

Schema `mn05d-compact-grid-1` (user_version=3). Stessa SQLite standard, indice B-tree e regole di selezione; stessa lista globale di way, stessi bbox, sostituzioni, vertici E6/ID, flag known e layer/junction. Ogni geometria usa count uvarint, poi delta X/Y/ID da zero ZigZag/uvarint64 canonici; nessuna quantizzazione ulteriore, nessun vertex skip. Attributi integer: classe bit 0–1, velocità 2–9, known 10, layer+9 11–15, junction 16–17. `geom IS NULL` resta il segnale di way riusabile dal grafo. L'originale grid intatto, nuovo file e report separati. Conversione verificata su tutte le righe e bytes ricostruiti, indice completo e parità candidati nelle 12 finestre; l'oracle originale resta invariato. Si misura dimensione reale, non assumiamo risparmio nazionale dai fixture. Il debug conserva entrambi i reader per A/B in sessioni separate. Nessun JNI, cache geometrie, renderer o Gradle cambiato in questa fase.

### Procedura

PowerShell, checkout pulito e aggiornato con il launcher:
~~~powershell
moto-android motomap-next
~~~

WSL: serve il grid esatto del precedente test (SHA-256 e972f481…). Lo script cerca una cartella direttamente sotto il build root con report corrispondente; altrimenti passare la cartella grid esatta. Richiede spazio per la nuova copia. Attendere READY; non copiare file .partial.

~~~bash
cd /mnt/c/MotoGPS/moto-gps-waveshare
OUT="$HOME/motogps-build/MN05d-$(date +%Y%m%d-%H%M%S)"
DEV=/mnt/c/MotoGPS/MotoMap-Next-MN05c-MN06/device
python3 scripts/diagnostics/motomap_next/mn05c/compact_delta.py "$HOME/motogps-build" "$OUT" &&
  mkdir -p "$DEV" &&
  cp "$OUT/italy-v7.mn05d.sqlite" "$OUT/mn05d-report.json" "$DEV/"
~~~

PowerShell: il TAR V7 e il riferimento MN05c sono già presenti, non ricopiarli. Terminare navigazione e attivare modalità aereo; ESP32 non necessario.

~~~powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "R5CXA3SF4QT"
$dev = "C:\MotoGPS\MotoMap-Next-MN05c-MN06\device"
$remote = "/sdcard/Android/data/com.motogps.android/files/motomap-next"
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell mkdir -p $remote
& $adb -s $serial push "$dev\italy-v7.mn05d.sqlite" "$remote/"
& $adb -s $serial push "$dev\mn05d-report.json" "$remote/"
& $adb -s $serial shell am start -n com.motogps.android/com.motogps.android.map.next.Mn06Activity
~~~

Premere **MN05d · Confronto formato compatto**. Se termina, recuperare:
~~~powershell
& $adb -s $serial pull "$remote/mn05d-android-report.json" "$dev\mn05d-android-report.json"
~~~

Inviare `mn05d-report.json` (conversione, byte geometry/DB e verifica completa) e `mn05d-android-report.json` (benchmark). Per controllo rigoroso ripetere a temperatura/stato del telefono comparabili dopo force-stop/avvio, scegliendo **MN06 · Riferimento MN05c**, che salva separatamente `mn06-report.json`. Entrambi registrano 20 ripetizioni e `warm_delta_decode_ms` per misurare soltanto la decodifica dei blob sostitutivi dopo getBlob. Non si azzera la cache OS; PSS intero processo, non consumo energetico. Gate: 12/12 oracle e ripetibilità, differenze V4 motivate, riduzione byte installati, confronto warm p95 e decode; se regressione materiale ripetere A/B prima di promuovere. Prima di collegare alle scene live serviranno replay e test di ricalcolo concorrente. JNI binario/cache restano esperimenti successivi.

## 5 — MN07a: trasporto binario A/B

### Baseline misurata MN05d (report utente, APK 8948445)

- 12/12 oracle e 240/240 warm stabili, 15.560 segmenti sommati, zero differenze V4. Verifica nazionale 4.106.642 way, 28.094.534 punti, compattazione 115,33 s.
- Delta 346.046.464 byte (330,0 MiB; -48,1% dal grid, -54,1% dal RTree); TAR + delta 2.373.586.944 byte (2,21 GiB). Blob geometrie 449.512.544 → 180.802.294 byte (-59,8%).
- Warm p95 mediana dei rapporti +1,2% vs grid, 11/12 finestre entro ±10%; Sestriere 1500 +17,8% da ripetere. Cuneo 1500 67,51 ms, dense 1500 55,21 ms. Max p95 delta-decode 1,14 ms, non costo incrementale vs grid. Picco PSS campionato 187,2 MiB vs 185,9; nessuna prova di riduzione RAM/autonomia.
- Input fissato: SHA-256 MN05d `5deea9567028added7884db3574689c2017f9823a5ac57312a49736fc8f141f3`, stesso TAR V7 e oracle.

### Implementazione isolata

Il reader usa lo stesso scan Valhalla per testo/binario, nuovo JNI `readWindowBinary` restituisce un ByteArray, non un puntatore nativo. Wire `mn07-le-v1`: 4 byte magic MN07 + u32 count; ogni record u64 way, u32 count ID, u32 count punti, gli ID u64 e coppie E6 i32 x/y. LE esplicito, non ABI di struct; cap 50k record, 150k punti, 300k ID e 4.400.008 byte, errore su header troncati, conteggi oltre cap o bytes extra. Il parser conserva offset e decodifica punti solo dopo la membership, così ID disallineati nei record sostituiti non bloccano la query. Attributi, indice, clipping, chiavi esatte e compressione rimangono invariati. Raw audit una volta/finestra dopo le misure confronta testo originale con quello ricostruito dal binario, anche per vie scartate. Il nuovo simbolo JNI è obbligatorio per l'AAR ARM64 debug; controllo ELF 16 KiB, dipendenze, JNI originali e x86_64 frozen invariati. Nessun cambio al protocollo ESP32 o routing.

### Procedura sul PC/telefono (nessuna conversione dati)

PowerShell, checkout pulito:
~~~powershell
moto-android motomap-next
~~~

Il task nativo si aggiorna automaticamente, riusa l'albero CMake/vcpkg già disponibile; non cancellare cache. Può ricompilare/rilinkare il wrapper. MN05d, report e TAR sono già presenti sul telefono. A banco, navigazione non attiva e modalità aereo; niente ESP32.

~~~powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "R5CXA3SF4QT"
$dev = "C:\MotoGPS\MotoMap-Next-MN05c-MN06\device"
$remote = "/sdcard/Android/data/com.motogps.android/files/motomap-next"
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell am start -n com.motogps.android/com.motogps.android.map.next.Mn06Activity
~~~

Premere **MN07a · A/B testo vs binario**; al termine:
~~~powershell
& $adb -s $serial pull "$remote/mn07a-android-report.json" "$dev\mn07a-android-report.json"
~~~

Un solo JSON. 12 finestre, prima coppia separata e 20 coppie warm alternate; stesso GraphReader/SQLite/worker, ordine bilanciato per finestra. Non è cold OS, non interroga V4 durante il confronto (parità V4 precedente, oracle PBF per entrambe). Report per trasporto: full p50/p95/max, scan+JNI, parsing iniziale, membership SQLite, graph merge (include decode lazy/clipping/string keys), replacement (include query SQL/clip e decode), decode sottofase, byte payload e differenze accoppiate. PSS intero processo condiviso; byte wire non indica heap. Gate: 12/12 oracle entrambe, 12/12 raw, tutte le 240 coppie warm esatte, stessa membership/conteggi; misurare p95 e paired delta prima di proseguire con allocazioni/cache/replay. Obiettivo 15 ms a 1500 m è aspirazione da misurare, non promessa del solo JNI.

## 6 — MN07b/c: fusione geometrica A/B

MN07a collaudato sul Samsung (report utente): 12/12 oracle/raw, 240 coppie stabili esatte; 227/240 binario più rapido, riduzione mediana p95 19,6%, byte trasferiti -35,3%. Cuneo 1500 49,22 ms e dense 1500 42,24 ms binario. Il nuovo confronto usa binario in entrambe le braccia, stessi reader, database, query e membership; chiavi strutturate e clipping senza array nella variante. Risultato strutturato, controllo canonico fuori timer con costo di conversione riportato esplicitamente; riferimento stringhe confrontato per set esatto, conteggi, oracle e stabilità. Timing residuo SQL/other include preparazione, cursor/blob/attributi e overhead, non puro tempo SQLite; geometry include decode+clipping+add. Non è un confronto di heap isolato né live/routing concorrente.

**Non ricopiare o rigenerare mappe. Non aggiornare ESP32.** Da PowerShell, checkout pulito:
~~~powershell
moto-android motomap-next
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "R5CXA3SF4QT"
$dev = "C:\MotoGPS\MotoMap-Next-MN05c-MN06\device"
$remote = "/sdcard/Android/data/com.motogps.android/files/motomap-next"
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell am start -n com.motogps.android/com.motogps.android.map.next.Mn06Activity
~~~

A banco, modalità aereo e navigazione non attiva, scegliere **MN07b/c · A/B chiavi strutturate**. A fine test:
~~~powershell
& $adb -s $serial pull "$remote/mn07bc-android-report.json" "$dev\mn07bc-android-report.json"
~~~

Gate: 12/12 oracle e raw, 240/240 coppie esatte, stessa membership/conteggi, confrontare p95 e delta accoppiato. Obiettivo auspicato ≥15% p95 urbano contro MN07a nella stessa sessione; verificare anche query+canonicalizzazione, perché l'oracle usa stringhe ma il futuro provider live non deve serializzarle. Nessuna modifica al wrapper o ai dati. Test sintetici JVM con stub passati; APK e test reale pendenti. Solo dopo valutare cache MN07d/replay/movimento/concorrenza routing.

## 7 — MN07d: cache in movimento A/B

MN07b/c collaudato sul Samsung: 12/12 oracle/raw, 240/240 esatte; Cuneo 1500 52,80→23,05 ms, zona densa 43,14→19,59 ms. MN07d confronta il provider strutturato integrale con cache a finestra: margine 2500 E6 lon/1800 E6 lat (circa 200 m in Italia), recupero sole strisce scoperte con halo 1 E6, max 50.000 chiavi trattenute, LRU membership 8.192 way (anche assenti). I limiti sono sui dati conservati e non garantiscono picco heap. Cache separata per ogni scenario e stesso reader/DB; niente cache persistente, import o JNI nuovi.

**Solo banco, nessuna rigenerazione mappe né ESP32.** Da PowerShell:
~~~powershell
moto-android motomap-next
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "R5CXA3SF4QT"
$remote = "/sdcard/Android/data/com.motogps.android/files/motomap-next"
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell am start -n com.motogps.android/com.motogps.android.map.next.Mn06Activity
~~~
Selezionare **MN07d · A/B cache in movimento**, modalità aereo e navigazione ferma. Attendere il riepilogo, poi:
~~~powershell
& $adb -s $serial pull "$remote/mn07d-android-report.json" "C:\MotoGPS\mn07d-android-report.json"
~~~
Inviare il JSON. 12 scenari, 40 passi ciascuno (480 coppie), spostamento sintetico, cambio direzione/zoom, salto e rientro. Il primo carico, i miss e i salti entrano tutti nelle misure; confronto set strutturati senza conversione diagnostica nel timer. Anchor originale/ritorno/sosta confrontati anche con digest PBF; gli altri passi hanno come riferimento la query integrale, non ground truth OSM indipendente. Gate: 480/480 coppie esatte, 12/12 finestre e raw anchor; misurare tempo totale, p95/max con e senza hit, query sorgente, byte, cap e PSS (processo intero condiviso). Un buon p50 non basta se i refill hanno picchi inaccettabili. Se i bin nativi non sono monotoni o il provider fallisce su finestre espanse, analizzare prima di qualsiasi uso live. Prova synth JVM passata; benchmark Android, replay reale e concorrenza routing pendenti.

## 8 — MN07d.1: cache adattiva A/B/C

Report Samsung MN07d (19/12): 480/480 esatte, 388 hit, tempo totale -69,4%, byte -86%, ma p95 peggiore in 11/12 finestre. Multi-striscia 2/36 e 0/8 più rapide (2 e 4 query). Nuova policy: mantenere hit, una sola striscia e salti; per almeno 2 strisce sovrapposte, ricaricare il nuovo rettangolo con padding+halo in un'unica query. Cap/wire/JNI/dati invariati. Nessuna parità usata come fallback per mascherare errori.

Confronto a tre strategie nello stesso test (integrale MN07b/c, cache strisce MN07d, cache adattiva MN07d.1), stessi 480 passi, geometrie e LRU separate per le due cache; reader/DB condivisi, ordine delle 6 permutazioni bilanciato. I precedenti pulsanti rimangono disponibili. Non è cold OS, non è memoria isolata né replay reale. Misure inclusi miss, primo carico e salti; subset multi-strip identificato nel controllo MN07d. Refill adattivo carica l'intera area con margine, non la sola area del diretto e può aumentare byte/geometrie.

**Solo banco, nessuna rigenerazione mappe né ESP32.** Da PowerShell:
~~~powershell
moto-android motomap-next
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "R5CXA3SF4QT"
$remote = "/sdcard/Android/data/com.motogps.android/files/motomap-next"
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell am start -n com.motogps.android/com.motogps.android.map.next.Mn06Activity
~~~
Selezionare **MN07d.1 · A/B/C cache adattiva** in modalità aereo e senza navigazione. A fine test:
~~~powershell
& $adb -s $serial pull "$remote/mn07d1-android-report.json" "C:\MotoGPS\mn07d1-android-report.json"
~~~
Inviare il JSON. Gate: 480/480 triple, entrambi i confronti esatti, 12/12 oracle/raw; confrontare p95/max, total e subset multi-strip/zoom out nello stesso report. Cap e PSS (processo con due cache) non provano consumo reale. Test host con stub OK, build e telefono pendenti. Solo dopo decidere MN08/replay/concorrenza.

## 9 — MN08a: shadow live

MN07d.1 sul Samsung: 480/480 triple, 12/12 oracle/raw; p95 globale integrale/strisce/adattivo 20,148/15,765/11,387 ms, totale 3560,72/1068,24/857,81 ms. 388 hit, 92 query native; 41/44 multi-striscia più rapidi. Non è un test live.

**Test a banco prima della strada.** MN08a è debug Next ARM64, da C7b.4 attivo di default salvo opt-out esplicito. Osserva solo le query del contesto Android 1500 m e del contesto BLE (delta 5000 E6), non cambia i risultati v4, routing, scene, avvisi o firmware. Reader separato, cache adattive e membership separate per sorgente; una sola richiesta in corso, nessuna coda, almeno 1 s tra accettazioni per sorgente. Hash dataset una volta all'avvio, prima dei campioni. I file non devono essere sostituiti durante la sessione; la verifica dimensione/mtime non è un lock. Il reader resta aperto fino a stop su errore/cap o force-stop; nessun lavoro periodico senza query live.

Da PowerShell, con le mappe sperimentali già presenti (non eliminare MotoMap v4):

~~~powershell
moto-android motomap-next
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "R5CXA3SF4QT"
$remote = "/sdcard/Android/data/com.motogps.android/files/motomap-next"
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial shell mkdir -p "$remote"
& $adb -s $serial shell rm -f "$remote/mn08-shadow.disabled"
~~~

Aprire normalmente Moto Chat GPS, restando fermi. Attendere la riga event=ready (SHA TAR e Delta circa 2,2 GiB verificati in background; non avviare subito il percorso):

~~~powershell
& $adb -s $serial shell cat "$remote/mn08-shadow.jsonl"
~~~

Se appare stopped/preflight, non proseguire; inviare il report. Avviare la diagnostica completa come di consueto e provare navigazione libera e guidata, con ESP32 già aggiornato alla versione in uso. Verificare anche ricalcolo, zoom, sosta/partenza. Per un successivo test su strada, partire solo dopo il banco positivo; confrontare lo stesso itinerario OFF/ON, fasce di velocità e pacing distinti, stesso renderer/zoom. A fine prova esportare la diagnostica completa prima del force-stop, poi:

~~~powershell
& $adb -s $serial shell am force-stop com.motogps.android
& $adb -s $serial pull "$remote/mn08-shadow.jsonl" "C:\MotoGPS\mn08-shadow.jsonl"
& $adb -s $serial shell touch "$remote/mn08-shadow.disabled"
~~~

Inviare JSONL e ZIP diagnostica, non il TAR. Al riavvio successivo con marker disabled l'osservatore non parte. Rimuoverlo a processo fermo per riabilitare; il vecchio marker enabled non è più necessario. Un nuovo avvio abilitato archivia il solo report precedente; scaricare prima i risultati. Cap 1800 campioni; primo e ogni decimo campione per source confrontati con query integrale Next, fuori timer; stop su differenza cache/integrale o errore. Solo i segmenti legacy identificabili validi e realmente intersecanti sono comparati; OFM/assenza topologia e record invalidi contati distintamente. only_legacy/only_next sono differenze di chiavi complete (way, endpoint E6/ID, classe, speed, layer e junction); possono derivare da differenza di sorgenti/copertura, non necessariamente bug. Nessun dato GPS/ID scritto nel JSONL. Campioni possono essere scartati per busy/throttle (contatori cumulativi). Gate: nessun errore, campioni di entrambe le sorgenti, ogni audit esatto, differenze v4 spiegate e nessuna regressione funzionale; misurare p95/max per source e modalità, tempi di ricalcolo, FPS per fascia di velocità, e memoria OFF/ON. I tempi query non sono un A/B isolato; non concludere autonomia o FPS migliori. Nessun uso live di Next finché non approvato.

## Verifiche svolte / da svolgere

- 4 test Python generatori/sorgente oracle e 3 test sintetici di repack/bocciatura pin e perdita JNI: OK in ambiente locale. I test ELF/JNI del packaging simulano gli output degli strumenti, non audit di un binario reale.
- Kotlin debug compilato su JVM **con stub**, clipping/dedup/digest test sintetico OK; test Gradle/AGP reali non eseguiti. Bash syntax check OK.
- APK precedente compilato/installato secondo l'utente; primo test RTree fallito, successivo grid nazionale e benchmark Samsung positivi (sezione 4).
- MN05d: 10 test Python (4 nuovi + 6 precedenti inclusi conversione grid/persistenza), compilazione Kotlin con stub JVM, 203 vettori Python→Kotlin compresi ID Long.MAX_VALUE, input malformati e digest precedente OK. Conversione nazionale MN05d e test Samsung successivamente positivi (sezione 5), report utente.
- MN07a: writer C++ host con -Wall -Wextra -Werror, 203 vettori C++→Kotlin (287 record allineati), malformati/digest OK, compilazione Kotlin con stub, 10 test Python dati e 4 packaging sintetici OK. NDK/AGP/APK/Samsung/CI reali non eseguiti; nessun firmware flash o promozione.

Dati © OpenStreetMap contributors (ODbL): https://www.openstreetmap.org/copyright. Licenze/provenance della distribuzione frozen rimangono asset; prima della distribuzione della variante verificare dipendenze effettive e avvisi. Solo sperimentazione debug.
