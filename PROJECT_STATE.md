# Moto Chat GPS — stato operativo del progetto

**Aggiornato: 04 dicembre 2026.** [Repository](https://github.com/thriller47/moto-gps-waveshare) · [Manuale operativo](docs/MANUALE_OPERATIVO.md) · [Roadmap](docs/ROADMAP.md).
Questo documento contiene lo stato attuale; le diagnosi e istruzioni superate rimangono nello [snapshot integrale del 03/12](docs/archive/PROJECT_STATE_SNAPSHOT_2026-12-03.md).

## 1. Ripartire da qui

| Ramo | Ruolo | Riferimento |
| --- | --- | --- |
| `valhalla` | Unica baseline stabile | `33c2d8a` (PR #80 integrata 02/12) |
| `display-adapter08` | Ramo di lavoro attuale, migrazione BSP/adapter | da `a3cc261` |
| `display-performance-lvgl96` | Riferimento pre-migrazione, esperimenti A–D | `a3cc261` (D OFF di default) |
| `NewUI` | Ramo sperimentale da conservare | `239c4bb`, ultimo riferimento storico |

**Collaudo 04/12:** utente conferma 320 righe fluido su strada e senza artefatti. Default 30/10/320; 120 resta rollback esplicito. Non è dimostrato un guadagno FPS medio su strada (tragitti diversi). Dense 20/160 A/B semplificazione breve concluso, guadagno trascurabile: rimosso l'esperimento. Profilazione raster C completata; D fasce corte 16px negativo (-4,36% FPS medio relativo), rimosso dal nuovo branch. Migrazione BSP 3.0.1/adapter 0.8.0: E completato, compilazione senza errori e nessun artefatto grafico confermati dall'utente. Replay reale F completato (27,28 FPS); G vendor TE asincrona completato ma negativo (−32,33% FPS), rimosso; H profilazione flush completata (27,21 FPS, swap 69,79% del flush); I RGB565_SWAPPED predisposto, non ancora compilato. Nessun merge autorizzato.

## 2. Display: configurazione, risultati e decisioni

- ESP32-S3 AMOLED 466×466, ESP-IDF 5.5.6, LVGL 9.6.0 (submodule 80ca777), BSP 3.0.1 e adapter 0.8.0 richiesti dal manifest (prima BSP 3.0.0/adapter 0.6.4; build e collaudo E riusciti; manifest pin, output solver non allegato), QSPI nominale 30 MHz, coda 10, DMA diretto, due buffer PSRAM. 320 righe approvate visivamente e nuovo default CMake/launcher sul branch; per le cache CMake esistenti usare launcher aggiornato o -D esplicito. Altri rami mantengono il proprio default.
- Boot normale TE OFF, Dual Core, dirty4x4, pacing originale, fine VBlank se TE ON. Token normale 5692, TE ON 4668, benchmark 38460; i token non codificano buffer/coda/override di clock. Clock effettivo non misurato (26,67 MHz solo ipotesi). QSPI40/60 non stabili, 80 non provato; non riproporre per guida.
- Pool LVGL iniziale 16 KiB SRAM + 2 MiB PSRAM; swdraw0/1 stack SRAM 8 KiB ciascuno, priorità 2/3; dispatcher SRAM 8 KiB; producer NAV CPU0 stack PSRAM, dispatcher CPU1. Tile1, fasce adattive 32/64/96, dependency clip ON, maschere LVGL annotate in IRAM (`MOTO_ESP_IRAM_MASKS=ON`), SIMD e road cache OFF. Antialiasing e qualità preservati.
- Android: UI diagnostica semplificata, QSPI30/Dual Core/dirty4x4 fissi, TE OFF preselezionato, TE ON opzionale, test da fermo/benchmark automatico mutuamente esclusivi e conferma reboot; codec e telemetria legacy conservati. Override clock40 solo compilazione e permane dopo reboot.

### Benchmark A/B del 03/12

Scena grid-v1, 20 strade/120 punti, rotta 16 punti, TE OFF, zoom 1× a 60°/s, 2× a 60°/s, 4× a 90°/s. Risultati utente; non sono garanzia FPS reali.

| QSPI nominale / coda / righe | FPS 1× | FPS 2× | FPS 4× | Esito |
| --- | ---: | ---: | ---: | --- |
| 30/10/120 (43a6976) | 19.91 | 26.31 | 31.29 | riferimento |
| 30/1/120 | 15.09 | 18.77 | 22.27 | regressione, scartata |
| 40/1/120 | — | — | — | DMA TX underflow, draw failed, lock timeout |
| 40/1/320 | — | — | — | blocco/lock timeout; causa iniziale non catturata |
| 30/10/240 | 18.72 | 22.58 | 26.13 | due flush/frame, regressione |
| **30/10/320** | **21.32** | **28.39** | **35.63** | migliore test completo |
| 30/10/466 | 21.32 | ~28.4* | — | nessun beneficio nelle fasi confrontabili |

*466: log incompleto, fase 4 solo finestre parziali, fase 5 assente. Non ripetere salvo esigenza specifica. 320: +9,62% media dei guadagni relativi delle tre fasi vs 120; render medio 45.364/33.719/26.587 ms; DMA wait 0.058/0.050/1.195 ms; un flush/frame nelle fasi dinamiche; fase 5 oltre 34 ms 1/714 contro 132/627 del riferimento. 240: render 51.860/42.811/36.789 ms, DMA wait 5.455/8.755/11.013 ms; log completo BENCH_DONE, reboot e handshake BLE riusciti. 320: benchmark completo senza underflow/timeout, boot normale e handshake verificato in test separato. 466 consuma ~266 KiB PSRAM in più rispetto a 320 senza guadagno dimostrato. Area dinamica sintetica 466×300 px indicata dalla telemetria; spiega il vantaggio di un solo buffer per l'area, non prova ogni flush in strada.

Memoria a regime 320: internal free 104239 B (~101,8 KiB), minimo storico 29 KiB, PSRAM free 3588580 B (~3,42 MiB); DMA largest al reboot 47104 B. 120: min30 KiB, 240:min29, 466:min28. I due buffer da 320 occupano 596480 B. Non confondere SRAM libera a regime con minimo storico; IRAM condivide memoria fisica, non spostare altro codice senza misura del costo.

### Storia sintetica delle ottimizzazioni precedenti

| Esperimento / commit | FPS 1× (60°/s) | FPS 2× | FPS 4× | Esito |
|---|---:|---:|---:|---|
| Originale grid4x4 TE OFF | 15.87 | 21.42 | 27.90 | riferimento |
| LVGL9.5 dual core, 2 tile | 16.98 | 22.65 | 28.88 | positivo |
| LVGL9.5 dual core, 1 tile (5c5651a) | 17.59 | 23.01 | 27.97 | scelto per costo CPU/callback |
| LVGL9.6 iniziale | 19.20 | 24.77 | 29.26 | positivo |
| Priorità worker0 equa (197bf2e) | 18.83 | 24.25 | 28.94 | proiezione meno penalizzata |
| Fasce adattive (71b4fe8) | 19.47 | 25.08 | 29.62 | positivo |
| SIMD RGB565 (ff6d1ea) | 19.13 | 24.75 | 29.27 | negativo, disattivato |
| Dependency clip (70d7aeb) | 19.52 | 25.71 | 30.86 | positivo |
| Pool16 (7f81eef) | 19.04 | 25.22 | 30.56 | -2.1% medio, +48KiB SRAM |
| Stack raster SRAM (346c0d0) | 19.23 | 25.47 | 30.70 | +0.9% medio |
| Dispatcher SRAM (1f4a321) | 19.50 | 25.84 | 31.06 | +1.44% medio |
| SRAM24 (171659e) | 15.85 | 21.37 | 26.75 | -17.45% medio, rollback |
| PSRAM120 + maschere IRAM (43a6976) | 19.91 | 26.31 | 31.29 | nuova baseline |

SRAM24 minimo 7 KiB e riconnessione richiesta manualmente: scartato, non attribuire causalità BLE alla memoria senza prova. Maschere IRAM costo SRAM osservato 3072 B rispetto al riferimento, non dimensione dei soli simboli; non modificare globalmente LV_ATTRIBUTE_FAST_MEM. SIMD RGB565 mask16/pie_fill corretto nei self-test ma più lento; evitare di ripetere lo stesso esperimento. Log e commit dettagliati nello snapshot.

### Prossimi esperimenti e prima implementazione (04/12)

- Prima diagnosi rappresentativa, non ulteriore IRAM: misurare SRAM statica (idf.py size/size-files, map), minimo e blocco massimo; non ridurre AA, geometria o protezioni.
- Il firmware/UI può contenere 24 polilinee/192 punti; Android usa MAX_ROADS=20, MAX_POINTS=160 (RoadContextSceneSelector.kt), benchmark 20/120. A 20 polilinee piene: 140 segmenti prima di semplificazione contro 100 sintetici.
- Verifica codice c2a9fd2: project_road_context proietta tutti i punti, anche fuori campo; UI interpola tutti, ricalcola semplificazione e bounds quando cambiano, poi draw_road_scene scarta span/segmenti fuori clip. Benchmark posizione fissa e speed=0, rotazione sintetica, BLE advertising off; RenderMotion prevalente. Guida reale anche avanzamento, predizione, aggiornamenti RenderNavigation con snapshot completo/UI, variazioni zoom e geometria. Non è dimostrato quale causa domini.
- Benchmark compile-time BenchScene Grid/Dense (default Grid, grid-v1 identico; dense-v1 20×8=160 punti, rettilinei non uniformi, curve, anello e quattro uscite, route16 e fasi originali). Posizione e speed ancora fissi; avanzamento, aggiornamenti contesto/navigazione e replay BLE sono passi successivi.
- A/B Dense 30/10/320, 04/12 (log completi, firmware c4c5fd8/0520552): OFF→ON FPS 21.39→21.43, 21.12→21.17, 21.18→21.24, 24.25→24.31, 31.74→31.86; +0.27% medio relativo, nessun beneficio significativo. Fase 2 line_calls/frame 103.75→103.74, geometry_us/update 46.35→56.70, render 45.721→45.606 ms. Entrambi SRAM minima 29 KiB, BENCH_DONE e handshake BLE riusciti. Tolleranza 0.125px quasi non semplificava la scena. Eliminati opzione e codice sperimentale, ripristinati renderer e test pre-A/B; commit storico c4c5fd8. Nessuna generalizzazione ad altri metodi.
- Profilazione opt-in RasterProfile On: hook solo chiamanti LVGL 9.6, nessuna modifica submodule/algoritmo/IRAM, due contatori per core e dispatcher (static_assert <=256 B), campione pseudocasuale ~1/8 linee, BENCH_RASTER e BENCH_DISPATCH per fase. Misura cicli CCOUNT (includono preemption e overhead, non CPU esclusiva), lunghezza righe mask apply e rettangoli RGB565 color fill, solo entro linee campionate; non pixel realmente modificati, non tutte le operazioni blend. line_cycles include mask/rgb, non sommare; due core lavorano in parallelo. Dispatcher search null non prova attesa da dipendenze; confrontare CORE_PERF e FPS, non confondere tempi wall-clock con CPU. Nessun log per riga, nessun nuovo task o buffer. Profilazione OFF default. Test C 04/12 completo, 20.96/20.71/20.78/23.80/31.24 FPS, -1.85% medio relativo rispetto ad A; a 1x/60: 6472 campioni su 51472 linee, ~98.1% diagonali, 30.2% cicli campionati maschere e 22.1% RGB565 (nested in line_cycles). ~169k mask px/frame estrapolati, 0.93 ms/frame ricerca dispatcher; 51.3% ricerche senza task non prova dipendenza. SRAM min29 KiB, BENCH_DONE e reboot; log termina prima handshake BLE. Profilazione verificata su dispositivo.
- A/B D (11c6497, 04/12): 19.93/19.71/19.83/22.44/30.68 FPS vs C 20.96/20.71/20.78/23.80/31.24 (-4.36% medio relativo). Fase 2: 396 frame, 61517 linee raster, 7757 campioni, 7663496 mask_px campionati (~153k/frame estrapolati), 18281 band_calls (46.2/frame), callback strade 1566774us (3.96ms/frame), render 49.104ms, flush 7.073ms/frame. Area maschere ridotta ma costo task maggiore; nessun beneficio FPS. Minimo SRAM 29 KiB, BENCH_DONE e handshake BLE riusciti, nessun underflow/timeout nel log; identità RGB565 non verificata. Eliminati policy, flag CMake e test specifici D dal nuovo ramo ripristinando esattamente il renderer e test di a890138. Vecchio ramo immutato; launcher conserva ShortBands solo per riprodurre D sul ramo storico, OFF default e On rifiutato sul nuovo.
- Migrazione adapter 0.8.0 / BSP 3.0.1 su display-adapter08, separata da valhalla e dal riferimento 0.6.4. Manifest BSP 3.0.1 confermato nello ZIP utente e upstream Waveshare fb1948e5d82a6b979b2a410f8680e9e8723 (adapter >=0.8.0, IDF >=5.5.5, LVGL >=8,<10); adapter upstream 60cbe7f95828b1c44313b64d5b9762c4c97b2950 conferma stessi requisiti e API usate. Pin esatti via Component Manager; build locale senza errori confermato dall'utente, log solver non allegato. Conservati LVGL_VERSION=9.6.0, buffer 30/10/320, priorità e stack, DMA diretto, init pannello nascosto, touch/power e controllo heap/buffer. Config TE vendor esplicita NONE, gpio=-1, SYNC_FULL e bounce disabled (campi nuovi); GPIO13 e TE gate personalizzato invariati. Nessun ASYNC_FULL né RGB565_SWAPPED, nessuna profilazione flush aggiunta. Adapter 0.8.0 usa lv_tick_set_cb con esp_timer per LVGL9 invece del timer periodico; non è garanzia di FPS. Test E Dense, RasterProfile Off, ShortBands Off, TE OFF: 21.62/21.38/21.43/24.55/32.09 FPS vs A 21.39/21.12/21.18/24.25/31.74 (+1.17% medio relativo). Fase2 render 45.131ms vs45.721, projection1.770 vs2.177ms, flush7.088 vs7.072ms. SRAM min26 vs29KiB, internal101227 vs104383B, PSRAM3584472 vs3588400B. Lock max105.825ms fase3 senza timeout. BENCH_DONE, reboot e handshake riusciti, grafica e build OK utente; touch registrato ma interazione/standby/power/strada non ancora collaudati. Controllare risoluzione componenti, boot e colori, 2x320 PSRAM, heap minimo, DMA, touch, BENCH_DONE e BLE; poi standby/power/strada su build consolidata. Test E è upgrade congiunto BSP+adapter, non isola i singoli contributi. TE asincrona richiede analisi distinta (staging full frame e possibile conflitto GPIO13/DMA), flush profiling dopo baseline replay. Nessuna compilazione o CI eseguita dall'assistente.
- Replay reale v1 (utente approvato 04/12): da ZIP originale o JSONL moto-replay-v1, Quick30s/Standard120s/Full (max30min e fixture<=1MiB), segmento CONTIGUO scelto deterministicamente per densità, movimento e vicinanza manovre; override start-sec. Prefisso route/scene/snapshot coerenti al taglio, ordine/timestamp originali, niente concatenazioni artificiali. Per il file del test strada 320 disponibile nella conversazione: 4735 snapshot,1065 route,234 scene,1149 fix,1 waypoint. Dati personali restano locali in build/moto_replay.generated.hpp ignorato, NON commit/distribuire binario replay. Scelta rispetto allo streaming USB inizialmente proposto: fixture compilata privata, zero parsing JSON o carico USB durante benchmark, dimensione XIP/PSRAM extra da misurare e confrontare solo con la stessa fixture/hash. Usa il normale motion task 25ms, snapshot/geometry under mutex, coalescing/render task, predictor e zoom contestuale, senza forced zoom; IMU fisica e advertising BLE esclusi come Dense. Non ricostruisce flags assenti (stale/offroute ecc.), marker waypoint, speed alert, testo, fusione IMU o latenza BLE; heading campionato dal telefono e accuracy dal fix precedente. REPLAY_BEGIN/DONE, hash, lateness e count, BENCH_DISPLAY/ROADS/ROAD_WORK/NAV/CORE fase0, reboot normale. Modalità normale non riproduce traccia; Grid/Dense invariati. Nuovo launcher BenchScene Replay, ReplayFile, ReplayMode, ReplayStartSec; reinstallare e riaprire PowerShell. Test converter aggiunti, non ancora eseguiti separatamente; build e collaudo hardware F riusciti.
- F (380c604, ELF db8fb0488, log utente 04/12): Standard source_start_ms=367106, hash e53f4130ae8e1374574f57f95ae9e435241b9487561c6aa7eca14a0b44fc2747, fixture98176B, 507 snapshot/116 route/33 scene, eventi656/656, actual120019ms, lateness max41ms/0 oltre100ms, 3274 frame/120013ms=27.28 FPS, render34.257ms/max85.256ms, flush6.137ms/frame, DMA wait2.705ms/frame, 2.08 flush/frame, over34=1712, NAV2967/24.72Hz, projection2.511ms, lock max87.365ms/0 timeout. SRAM min26KiB, internal101227B e PSRAM3486412B (−98060B vs E); BENCH_DONE e handshake dopo reboot17.838s. 19.9–38.5 FPS finestre5s, tratto denso in movimento. Confronto strada non controllato: allineamento approssimativo, no gyro/latency BLE. Baseline A/B solo stesso replay/hash. 
- G (c59a924, ELF 75add18b9, 04/12): stesso hash F, fixture98176B, 656/656 eventi, actual120236ms, lateness max39ms/0 oltre100ms, 2219 frame/120231ms=18.46 FPS render e TX (2219 submitted/completed, pending1/1 ai confini), 963738328 byte full-frame, −32,33% vs F. Render52.476ms/max92.720, flush25.659ms/frame vs6.137, DMA wait0.018ms (attesa spostata nel flush), 2.15 flush/frame, over34=2218, NAV18.10Hz/projection2.447ms/lock max155.641ms/0 timeout. SRAM min22KiB, internal97403B, PSRAM3213028B (−273384B vs F). Warning TX33117us vs TE16607us all'avvio, plateau ~20FPS coerente con tre periodi TE (~49.8ms), non misura diretta di ogni impulso. CPU meno occupata non significa rendering più efficiente. Nessun underflow o abort nel log, BENCH_DONE e handshake dopo reboot17.628s, ripristino partial/TE OFF riuscito. Grafica G non confermata dall'utente. ASYNC_FULL scartata per QSPI30; rimossi flag, hook, callback esterno, watchdog, modifiche avvio/power-off e parametri AsyncTE ripristinando i file del test F prima di H. G resta riproducibile nel commit storico; nessun aumento QSPI.
- H flush profiler opt-in (FlushProfile On): stesso replay F, partial 2x320/30/10, TE OFF, RasterProfile Off; nessun cambio renderer, swap, driver/cache o buffer. Due hook compile-time limitati a lvgl_bridge_v9.c adapter0.8.0 e spi_master.c IDF5.5.6: alias swap LVGL9.6 reale lv_draw_rgb565_swap, esp_lcd_panel_draw_bitmap, esp_cache_msync. CMake verifica presenza call site e guard IRAM; wrapper cache IRAM con owner in DRAM protetto da portMUX FreeRTOS, ignora ISR/altri task e misura solo cache durante sottomissione dello stesso flush, nessuna modifica flag/indirizzo/size/return. Counters <=128B, nessun task, log per fase, OFF default; attivi solo fra BENCH phase e FLUSH_START/FINISH (dopo gate TE). BENCH_FLUSH_PROFILE: flush_us totale, swap_us e pixel, panel_us (include cache_us, attese bus/comandi, bounce eventuale e queue), panel_bytes richiesti, cache_bytes effettivamente richiesti al sync, counts/error/unpaired. Non sono tempi CPU esclusivi né misure di completamento DMA: cache è sottoinsieme panel, residual flush-swap-panel include compaction e overhead, DMA wait a parte nel BENCH_DISPLAY. Controllare coverage (swap_calls/panel_calls=flushes, panel_bytes=2*swap_px, flushes e flush_us coerenti col benchmark, cache_calls>0, error/unpaired=0), heap e FPS rispetto F; non dedurre bounce da differenza bytes senza sorgente/altro test. Nuovo wrapper launcher da reinstallare. Verifica sorgenti e ancore CMake eseguita, prima build H locale fallita su static_assert(__atomic_always_lock_free(sizeof(TaskHandle_t), nullptr)), Xtensa GCC non garantisce lock-free. Corretto con portMUX in DRAM, read_owner IRAM, accessi owner sotto sezioni critiche brevissime, ISR bypass prima del lock, nessuna sezione critica durante timer/cache/panel/log. Conservato limite128B inclusa struttura spinlock, guard placement IRAM e tutti i contatori. Verifica sorgenti IDF5.5.6; seconda build/link e collaudo H riusciti, map non analizzata. Nessun cambio launcher, CI o merge. Non usare build profilata per guida.
- H (427606e, ELF95973ecde, 04/12): stesso hash F, fixture98176B, 656/656 eventi, actual120065ms, max late25ms, 0 oltre100ms; 3267 frame/120063ms=27.21 FPS (−0.26% vs F, singole esecuzioni), render34.399ms/max86.333, flush6.212ms/frame, DMA wait2.703ms/frame, 2.07 flush/frame, over34=1719, NAV24.83Hz/proj2.541ms/lock max85.025ms/0 timeout. BENCH_FLUSH_PROFILE flushes=6764 flush_us=20296159 swap_calls=6764 swap_px=376112192 swap_us=14164828 panel_calls=6764 panel_bytes=752224384 panel_us=5821166 cache_calls=27116 cache_bytes=752224384 cache_us=4634883 error/unpaired=0. Per frame swap4.3357ms (69.79% flush), cache1.4187ms (22.84%), panel esclusa cache0.3631ms (5.84%), residuo0.0949ms (1.53%). Contatori coerenti; cache nested in panel, bytes cache=bytes panel non prova assenza bounce. SRAM min26KiB, internal101099B (−128B vs F), PSRAM3486076B (−336B); BENCH_DONE/reboot/handshake17.836s, nessun underflow/lock timeout. Profiler H promosso, grafica non confermata esplicitamente. Obiettivo30 FPS richiede ~3.42ms/frame risparmiati rispetto H; eliminare swap idealmente ~30.85 FPS se non aumenta raster/attesa/altro.
- I (SwappedRGB565 On, opt-in): solo Replay + FlushProfile On, reference blend/RasterProfile Off, PSRAM320/QSPI30/queue10. LVGL9.6 già supporta RGB565_SWAPPED (sdkconfig CONFIG_LV_DRAW_SW_SUPPORT_RGB565_SWAPPED=y, upstream blend fill/image dedicate, reference screenshots); guard compile per entrambi i formati e no legacy LV_COLOR_16_SWAP. Adapter0.8.0 default partial chiama swap solo per RGB565 nativo, bytes/pixel cached resta 2. Cambio formato display dopo register e prima del primo refresh/worker, usando lv_display_set_color_format (aggiorna layer e header di entrambi i buffer); verifica PARTIAL, size, stride, cf, PSRAM e formato in app_main. Attivo solo boot one-shot automatico TE OFF/QSPI30/dual core, al normale reboot resta RGB565; log LVGL_DISPLAY_FORMAT. Nessun cambio a lv_conf, submodule, WASM, immagini/font/AA, geometria, cache sync, DMA, frequenza, memoria buffer o asset. Non garantisce equivalenza pixel o guadagno: upstream blending trasparenze/AA può aggiungere swap locale; controllare visivamente colori rosso/verde/blu, testo, AA, trasparenze/icone, artefatti, memoria e stabilità. H confrontabile con stesso hash e profiler: I atteso swap_calls=swap_px=swap_us=0, panel_calls=flushes, cache_calls>0/error=0, panel/cache bytes normalizzati per frame (dipendono dirty/numero frame), FPS e render totali, non sommare cache due volte. Build/colloquio hardware I non ancora eseguiti. Se negativo, rollback flag OFF e rimuovere esperimento; no CI/merge.

## 3. Launcher e build

**Correzione launcher 04/12:** installer precedente non parsabile (blocco here-string del profilo duplicato/troncato al pattern COM). Ricostruito dal file integro c2a9fd2, parametri identici a moto-esp32.ps1; validazione blocco prima delle copie e profilo risultante prima del salvataggio. Verifica strutturale GitHub, parser PowerShell e installazione da confermare sul PC. Nessuna modifica firmware.

Il launcher globale è installato fuori dal checkout in LOCALAPPDATA; aggiornare con monitor chiuso e checkout già sul branch sperimentale:
```powershell
cd C:\MotoGPS\moto-gps-waveshare
# Su display-adapter08, dopo il primo checkout tramite launcher:
git pull --ff-only origin display-adapter08
# Solo se il pull riesce:
.\install-moto-commands.ps1
```
Riaprire PowerShell. `Get-Command moto-esp32 -Syntax` non compila. Il wrapper espone Branch, Port (COM3 default), BuildOnly, QspiMHz 30/40, QueueDepth 1/10, BufferRows 120/240/320/466 (omesso: 320 su branch aggiornato, 120 sugli altri), BenchScene Grid/Dense/Replay, RasterProfile Off/On e ShortBands Off/On (On solo nel vecchio branch), ReplayFile ZIP/JSONL, ReplayMode Quick/Standard/Full, ReplayStartSec -1/offset secondi, FlushProfile Off/On (non insieme a RasterProfile On), SwappedRGB565 Off/On (solo Replay profilato). AsyncTE rimosso. Per il primo checkout e build del nuovo ramo usare il launcher già installato, che fa fetch/switch/merge ff-only e salva eventuale sdkconfig locale. Non serve reinstallarlo se è quello del test D. Per il riferimento precedente, se serve ricompilare:
```powershell
moto-esp32 display-performance-lvgl96 COM4 -QspiMHz 30 -QueueDepth 10 -BufferRows 320
```
Per il primo A/B della migrazione, chiudere il monitor seriale e usare:
```powershell
moto-esp32 display-adapter08 COM4 -BenchScene Dense -RasterProfile Off
```
Avviare il benchmark automatico Android TE OFF solo a dispositivo fermo. Controllare dipendenze risolte BSP 3.0.1/adapter 0.8.0, LVGL_ADAPTER_BASELINE, LVGL_VERSION 9.6.0, LVGL_DRAW_BUFFERS 2x320 e log fino a BENCH_DONE/reboot/handshake. Se reconfigure fallisce, conservare l'errore completo: non cancellare managed_components, sdkconfig, NVS o flash indiscriminatamente. Rollback con `moto-esp32 display-performance-lvgl96 COM4` (Grid, RasterProfile e ShortBands OFF). Nessuna nuova opzione launcher necessaria.
Root fallback: `.\moto-esp32-start.cmd` con gli stessi argomenti, dalla root. Rollback esplicito 30/10/120; la cache CMake è sovrascritta dai parametri. Wrapper RasterProfile e ShortBands collaudati con C/D; nuovi parametri replay da verificare su Windows dopo reinstallazione. Nuove opzioni compilazione sperimentali e default buffer 320; nessuna modifica Android/protocollo. Build locale e verifica hardware ancora necessarie. Verificare eventuale sdkconfig locale e backup come da manuale; niente ripristini distruttivi.

CI: run 47171711016 sul commit b3a7a43, tutti e tre i job success; 83→11 warning ESP32 (68 flag deprecate e 4 Kconfig rimossi). Successivamente 045b135 boot default TE OFF Dual Core verificato dall'utente, 7102598 elimina i 10 initializer warning (build locale utente). TLSF deprecazione non verificata in clean build: mantenere LV_MEM_POOL_EXPAND_SIZE per capacità 2 MiB, non rimuovere alla cieca; resta CMake Component Manager rerun con stderr vuoto, cache ccache non salvata. CI non certificata per i commit successivi. Nessuna nuova CI/merge per questo aggiornamento.

## 4. Architettura e dati

| Componente | Stato corrente |
| --- | --- |
| Android | Kotlin/Compose, Dark Touring, ricerca, pianificazione, BLE, gestione mappe e diagnostica |
| Valhalla | Grafo Italia V6; Mobile 0.6.6 (engine 3.9.2), builder Python 3.9.3; fallback HTTP |
| MotoMap v4 | Tile stradali e topologia scena ESP32, distinti dal grafo |
| Photon SQLite v2 | Indirizzi/località e attività offline, fallback online pertinente |
| Tourist SQLite v1 | POI e aree Road DNA, non garanzia di apertura/accessibilità |
| Road DNA stradale V1/V2 | Curve, fondo, rilievo DEM; import compatibile V1/V2 |
| DEM | Profilo altimetrico in Road DNA; /height online su richiesta se necessario |
| SpeedPack | SQLite indipendente dal MotoPack, avvisi potenziali Italia |
| ESP32-S3 AMOLED 1.75C | 466×466, LVGL, BLE, IMU QMI8658 |
| Simulatore LVGL/WASM | Replay GPS e scenari grafici; non simulazione integrale IMU |

MotoPack v4: sei componenti (MotoMap v4, Valhalla V6, Photon v2, DEM, Tourist v1, Road DNA), generato/importato dall'utente, circa 4,07 GB riferiti. Non confondere con vecchi v2/v3. DNA stradale V2 reale: 301.929 sezioni, 42,2 MiB; copertura per km riferita surface 58,28%, smoothness 3,31%, width 2,29%, lanes 20,46%, maxspeed 12,14%, lit 4,22%, incline 0,76%, bridge 0,05%, tunnel 0,06%. Tag mancanti sconosciuti.

**Operatività:** input in `C:\MotoGPS\PBF` (italy-latest.osm.pbf, italy.poly, photon-italy.jsonl.zst); WSL Ubuntu 24.04, ~/valhalla-env. `scripts/offline_map/rebuild_motopack_wsl.sh` ricostruisce anche Valhalla dal PBF. Non cancellare/sovrascrivere gli input. SpeedPack: `scripts/offline_map/speedpack_to_sqlite.py`. Procedure complete nel manuale; launcher quotidiani `moto-android valhalla`, `moto-esp32 valhalla COM4` (porta da verificare), `moto-motopack valhalla`, `moto-simulator valhalla`. Selezionare ramo secondo attività.

## 5. Funzioni consolidate (valhalla)

### Routing e ricerca
- Profili veloce/breve/secondarie e costing motorcycle nativo Touring/Panoramico, curve 0–3. Tappe ordinate (max 8), skip con conferma, itinerari circolari, salvataggio/ripresa tour.
- Photon ibrido: priorità locale solo per match pertinente, qualificatori e scope paese/regione; fallback online, centri abitati e indirizzi effettivi promossi rispetto a omonimi amministrativi; fonte/tipologia in lista. Paris/Barcelonnette e ricerca internazionale con mappe confermati dall'utente.
- Valhalla valida numero tratte, geometria e snap entro 300 m a ogni estremo, hard exclusion traghetti e flag raw, fallback online se locale insufficiente; strict bearing offline-only. Guardia euristica, dati OSM non certificati. Grafo Italia non rende offline l'estero.
- Tema Dark Touring, font Manrope/Space Grotesk, import singoli in avanzate. DEM in Road DNA, non nella card principale.

### Road DNA ed Explorer 2.0
- Explorer offline fino a tre itinerari differenziati, profili Curve/Panorami/Touring, MotoScore indicativo, curve/dislivello/luoghi vicini. Varietà confermata dall'utente; prestazioni e confronto profili ancora da approfondire.
- V2 conserva V1 e tag originali nullable (smoothness, width, lanes, maxspeed, lit, incline, bridge, tunnel). Ranking neutro sui mancanti, bonus/penalità solo su valori noti, esclusione anchor smoothness=impassable; fino a quattro proposte mirate a settori distinti, fallback singola, verifica anchor ordinati entro 100 m, limite similarità 0,75. Valhalla collega gli anchor; MotoScore non prova sicurezza stradale.
- Turismo: POI/aree offline, Geoapify/OpenTripMap opzionali; proposta su rotta esterna all'area, parcheggi/accessi online su richiesta e conferma manuale. Non trasformare centroidi in tappe; punto stradale non equivale a parcheggio/ingresso verificato.

### SpeedPack e avvisi ESP32
- Inventario OSM, integrazione MapAtlas, associazioni way candidate, import separato con schema/quick_check; utente conferma persistenza (10,7 MiB riferiti). Avvisi potenziali da fonti statiche; Tutor/velocità media non implementati come avviso di tratto.
- Anteprima raw-first: corridoio 500 m, confronto way Valhalla entro 50 m; ambra sul percorso, rosso vicino fuori rotta, blu lontano. Non escludere ambra solo per direzione incerta. Dedup conservativa OSM–MapAtlas su stessa way e vicinanza, senza fusione transitiva.
- Contesto navigazione offline: cache immutabile, finestra 2 km avanti/25 m dietro, refresh 400 m, primo piano entro 850 m; trace limitato, fallback segmenti. Admin IT e way coerente per avvisi; switch default off, non geofence nazionale completa.
- BLE SpeedAlert opzionale 0x15, capability bit9, sessione/rotta, clear, refresh 750 ms, scadenza ESP32 2,5 s, soglia 550 m; marker ambra e distanza con precedenza manovre. Utente conferma avvisi dopo ricalcolo/inversione e nuove strade. ZIP precedente: 40 eventi contesto, nessun SPEEDPACK_ERROR, sette ricalcoli riusciti; non generalizzare.

### Firmware e navigazione
- Rotta verde, strade grigie, badge limite velocità, distanza arrivo e svolta in prossimità, zoom contestuale rotonde/tornanti. Non reintrodurre frecce di svolta ordinarie, tachimetro, bussola o musica; residui renderer/bridge rimossi preservando compatibilità legacy.
- Centro proiezione alla base freccia confermato su strada; ritaglio verde 7 px implementato, collaudo specifico non annotato. Tappe gialle numerate, arrivo blu e bandiera ridotta; mai saltare arrivo.
- Pausa caffè: perdita BLE 30 s, timeout 1–30 min; chiusura Closing 120 s. Ready valido, non link fisico, ripristina stato; standby/spegnimento/riconnessione collaudati dall'utente.
- QMI8658 senza magnetometro; GPS autorevole per progressione, IMU orientamento grafico, bias e dt reale. Non cambiare fusione senza misure o protocollo senza test incrociati. Collaudi dinamici soprattutto in auto.

### Meteo delle anteprime

Open-Meteo facoltativo per tutte le anteprime Valhalla (singolo, tappe, circolare, tour salvato ricalcolato, Explorer, offline/online). Richiesta esplicita, nessun aggiornamento automatico durante navigazione. Indicatori sulle schede, partenza ora/+1/+2/+3/+6 ore; ETA proporzionale alla distanza senza soste. Max 21 campioni per rotta, orizzonte fino a 8 giorni, durata stimata supportata fino a 6 giorni. Cache fresca 30 min, fallback max 6 ore per stessa sequenza. Confronto solo con copertura completa.

Soglie indicative: freddo <5 °C, possibile ghiaccio ≤0 °C, freddo + precipitazioni ≤3 °C nello stesso campione, raffiche ≥40 km/h, neve/temporali/precipitazioni gelate WMO. Dati mancanti dichiarati, temperatura percepita opzionale. Non garanzia sicurezza asfalto. Open-Meteo free uso non commerciale, CC BY 4.0; verificare condizioni prima di distribuzione commerciale. Utente conferma icone Explorer e prova 1/-2 °C; regressioni altre anteprime, cache/aereo ancora aperte.

## 6. Assistente locale e routing

- BERTino V7.2 INT8 congelato, unico motore NLU, bundle main assets (modello 67.995.625 byte, manifest, vocab, fixture, licenza MIT) pubblicato in 4e17d161. Gemma/LiteRT-LM e download rimossi; migrazione cancella solo i due file legacy. STT Android di sistema, disponibilità offline dipende dal dispositivo. Non riaddestrare né riesportare senza regressione dimostrata.
- Utente conferma collaudo NLU-only, indirizzi, anelli, POI, «corso francia a cuneo» dopo correzione da27cb7. Conservare guardie deterministiche, fallback indirizzo con verifica località/civico, no coordinate inventate, meta/tappa esplicita non risolta blocca calcolo. MIDPOINT non è toponimo; preferenze e servizi espliciti, una categoria POI; durata indicativa senza soste. Limite residuo richieste implicite/STT, non introdurre regole per errori di trascrizione.
- Valhalla: limite auto/motorcycle 5.000 km; snap entro 300 m, recupero accessi condiviso Road DNA entro 2,5 km, conferma manuale e ricalcolo ordinato; nessun abbassamento protezioni. Utente conferma Reggio Calabria >500 km offline e recupero parcheggi Venezia. Non rigenerare MotoPack per queste correzioni.
- PR #80 integrata il 02/12 in valhalla, run pre-merge 46933772117 su 4c9519c tutti e tre verdi; non equivale a verifica del merge commit. Storico training, diagnosi e comandi di export: snapshot 03/12 e [README MotoNLU](scripts/offline_nlu/README.md).

## 7. Regole operative e archivio

- Solo GitHub per modifiche repository; verificare HEAD prima dei commit, niente clone/operazioni locali dell'assistente. Commit intermedi [skip ci]; build/CI consolidata al termine quando autorizzata. Mai merge in valhalla senza consenso esplicito. Distinguere implementazione, collaudo utente e verifica CI. Non modificare toolchain o protocollo senza prova e test incrociati. Non sacrificare antialiasing/qualità o introdurre pseudo-3D/edifici. Nessuna credenziale nei file/log.
- Branch: display-performance e offline-ai risultavano antenati senza commit esclusivi il 03/12; NewUI ha due commit meteo esclusivi, equivalenza non dimostrata. Non cancellare branch automaticamente.
- Snapshot [03/12](docs/archive/PROJECT_STATE_SNAPSHOT_2026-12-03.md) integrale, [30/11](docs/archive/PROJECT_STATE_SNAPSHOT_2026-11-30.md), [22/11](docs/archive/PROJECT_STATE_SNAPSHOT_2026-11-22.md), [19/11](docs/archive/PROJECT_STATE_PRE_CLEANUP_2026-11-19.md), [15/11](docs/archive/PROJECT_STATE_PRE_CLEANUP_2026-11-15.md). Cronologia, non istruzioni attuali.
- [Road DNA design](docs/ROAD_DNA_DESIGN.md), [fonti](docs/ROAD_DNA_DATA_SOURCES.md), [review Photon](docs/PHOTON_ROAD_DNA_REVIEW.md).
