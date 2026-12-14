# Moto Chat GPS — Roadmap operativa

**Aggiornata:** 9 dicembre 2026 · **Stabile:** `valhalla` (`92256be`, PR #82 e #83 integrate) · **Sviluppo attivo:** `android-render-offload` · **Riferimento prospettiva:** `display-perspective-3d`.

Attività aperte, non diario dei commit. Stato implementato e verifiche in [PROJECT_STATE.md](../PROJECT_STATE.md), procedure in [MANUALE_OPERATIVO.md](MANUALE_OPERATIVO.md). Versione precedente in [archivio 30/11](archive/ROADMAP_2026-11-30.md). Le priorità proposte non autorizzano nuovi sviluppi o merge; implementato non equivale a collaudo integrale.

## P0 — Android render offload: collaudo D e fase E (priorità corrente)

Stato dettagliato, riferimenti commit e scenari di prova in [PROJECT_STATE.md](../PROJECT_STATE.md#priorità-corrente--android-render-offload-e-autonomia-esp32-08122026) e [ANDROID_RENDER_OFFLOAD.md](ANDROID_RENDER_OFFLOAD.md). Caselle di implementazione non implicano collaudo.

- [x] A/B/C: JNI headless, feed GPS locale, navigazione autonoma Android, percorso completo, UI adattiva.
- [x] D0: dialoghi centrati, pannello Opzioni percorso, tastiera Tappe. Utente conferma secondo fix dialoghi su Samsung.
- [x] D1: interpolazione posizione/heading 160 ms, reset >55 m.
- [x] D2: viewport indipendente e geometrie originali MotoMap, cache ±1,5 km, indice 64 segmenti.
- [x] D2.5: proiezione/clipping C++ condivisi. Utente conferma tre verdi prima di D3/D4; non verificato run ID.
- [x] D3/D4: zoom 1–4× stateful e 2.5D Android 200%/250%/2D, rotta fino a 6 km nella query, niente edifici/flatten. Commit `6aa731a`, implementato non collaudato.
- [ ] Build/test D3/D4 e verifica locale Android (`moto-android android-render-offload`), tre job effettivi al gate finale. Verificare Canvas 2.5D, zoom e allineamento in entrambe le orientazioni; stessa rotta con/ senza BLE. Non cambiare firmware per il primo confronto se non necessario.
- [ ] D5: collaudo su strada Android + ESP32 stabile nello stesso giro; rotonde/tornanti/svolte, ricalcoli/tappe/arrivo, ritardo/incroci, copertura strade, linea verde lontana, modalità 2D/200/250; GPS stale/ripresa, BLE, offline, giorno/notte, UI. Benchmark Android frame time, CPU, proiezione/raster, memoria, energia. Replay a banco per cambi modalità, GPS indotti e test ripetibili; nessuna interazione col telefono durante la guida.

- [ ] D5a: feedback strada 08/12: ESP32 positivo; Android buona mappa, rotazione a scatti, occasionali strisce grigie rettilinee. Implementato primo fix: follower camera indipendente dagli snapshot, clipping segmenti prima del divide prospettico e disegno screen-space. Ricompilare, testare 2D/200/250 e misurare frame time; se persiste fornire replay/video. Causa non confermata, firmware invariato.

- [ ] D5b: GPS+IMU Android opzionale, game rotation vector relativo senza magnetometro, GPS assoluto e correzione timestamp-aware; fallback, lifecycle, test e log. Implementata, da compilare e confrontare con solo GPS a telefono fissato. E resta subordinata a collaudo Android.

- [x] Retest D5a/b 09/12: artefatti assenti 2D/2.5D e rotazione GPS+IMU confermata su strada.
- [ ] D5c: previsione posizione camera tra fix (1,6 s/45 m, correzione graduale, heading visuale, stop/reset). Implementata, da compilare e collaudare.
- [ ] D5d: stabilizzazione zoom per manovra/progresso, rilascio dopo uscita e isteresi geometrica. Implementata, da verificare su svolte/rotonde/tornanti. E resta subordinata a collaudo Android.

- [x] Retest D5c/d 09/12: fluidità avanzamento/rotazione durante guida raggiunta; zoom da rifinire. Scatti dopo arrivo ancora presenti nella build provata.
- [ ] D5e: policy camera condivisa permette previsione/IMU anche in arrived, mantiene guardie fix e routing; easing zoom logaritmico 300/450 ms con limite velocità relativa. Implementato, da compilare e provare oltre l'arrivo, rotonde/svolte e arresto.
- [ ] D5f: verde solo sul tracciato residuo, taglio per chainage e piccolo rifilo visuale durante predizione; nessun verde dopo arrivo. Implementato, testare 2D/2.5D, loop e ricalcoli.
- [x] D5g: tempo residuo aggiornato sul progresso effettivo, tempi Valhalla per step e fallback dal totale iniziale, senza nuove richieste. Utente conferma compilazione e collaudo OK 09/12; scenari specifici e CI non documentati.
- [ ] D6a: navigazione libera Android senza meta implementata, feed separato, GPS+IMU automatico e fallback, mappa offline, selettore 2D/200/250, zoom per velocità, limite locale, lifecycle. Build/strada da verificare.
- [ ] D6b: segnalini guidata e libera, matching conservativo OSM/Valhalla (admin IT), contesto azzurro e avvisi ambra, dedup, test e misure. Implementata prima versione, da collaudare. Nessuna rotta fittizia o avviso corridoio senza percorso.
- [x] D6c: ripristino Salta tappa fullscreen, collaudo utente OK 11/12; tempo residuo OK. Libera: prime attivazioni SpeedPack con fallback graph snap, ma intermittenza e seconda postazione a 180 m.
- [x] D6d: stabilità SpeedPack libera confermata sul giro 11/12: c4 445 m/38 s, c1 180 m/14,5 s, nessuna interruzione HUD. Entrambe corrette in guidata (utente). Resto dei casi di regressione/consumi da verificare; anticipo c1 ancora insufficiente.
- [ ] D6e: curva fra way con nodo condiviso e unica uscita non di ritorno, stessa classe/layer, 35–70°, niente rotatorie, verifica Valhalla ordinata e guardie D6d conservate. Nuovo FREE_SPEEDPACK_CORRIDOR per motivo arresto, estensione e candidati pseudonimi. Quattro test JVM aggiunti; build/CI e retest c1 pendenti. Ultima correzione SpeedPack prima di E0, nessuna promessa sul risultato a 550 m.
- [ ] Transizione dopo arrivo e supporto libera ESP32 tramite E; nessuna modifica in D6e. Dopo il retest mirato D6e, priorità a E0 (baseline autonomia).

### NLU-P — Latenza ricerca dopo BERTino

- [ ] P0: strumentazione baseline implementata (durate, req/phase, duplicate lookup, nessuna cache), build e ZIP diagnostico da ottenere.
- [ ] P1: analisi log completata (Corso Nizza: due timeout online ~12 s); qualifica preventiva, memo validati per richiesta, skip rete non validata implementati; collaudo A/B pendente.
- [ ] P2: giri ad anello con distanza esplicita 30–300 km (targetDistanceKm), distinguere durata, budget, anteprima e regressioni; implementato, da collaudare.
- [ ] P3: ripetere stessi test A/B, valutare riuso percorsi e ulteriori query solo se misurato.

### E — ESP32 terminale grafico, priorità autonomia

Nuovo obiettivo concordato 08/12: **25–30 FPS stabili**, frame pacing regolare, riduzione corrente/energia, qualità e latenza non peggiorate. Niente rincorsa a 60 FPS. Cadenza adattiva da fermo. Nessun risultato energetico ancora misurato.

| Fase | Stato | Attività / gate |
| --- | --- | --- |
| E0 | Baseline acquisita | 11/12: 31,12 FPS, projection2490 us, 656/656, zero timeout, reboot/BLE OK; ripetizioni e autonomia pendenti. Nessun misuratore USB, confronto durata batteria futuro. |
| E1a | Specificata | [Render Offload V1](RENDER_OFFLOAD_V1.md): wire contract per E1b; bit18, tipi 0x16–18, scene max1020 B, camera41 B, reset10 B, ACK e fallback. Non implementata. |
| E1b | Shadow integrato | Codec C++/Kotlin, ACK e policy collegati alla FIFO nel solo esperimento bit19, build/test e collaudo GATT pendenti. Bit18 live non pubblicizzato. |
| E1c | Shadow integrato | Feed guidato e finestre legacy al producer shadow; camera 200 ms max, zoom 1x e envelope diagnostico, non proof. Coverage/progress/zoom reali da integrare. |
| E2a | Shadow integrato | Cache collegata a PhoneNavBridge con Starting/Ready bit19, invalidazione legacy lifecycle, ACK. Default off; nessun output LVGL. Build/test pendenti. |
| E2b | Base implementata | Proiezione locale 2D a moto_ui_state_t, HUD-only presenter, cache scene immutabili senza copie per frame. Test native scritti; integrazione LVGL/bridge, prove parità e build pendenti. |
| E2c | Probe shadow | Follower locale e riferimenti IMU/speed collegati al render task solo per probe; handoff reale, validazione build e fluidità pendenti. |
| E2d | Proiezione base implementata | Ottiche 200/250, clipping, segmenti indipendenti con width factor, marker e gate coverage; test scritti. Far field producer, raster LVGL e parità ancora da integrare. |
| E-INT1 | Trasporto verificato | Build Android/ESP32 OK; bit20 negoziato e camera ricevuta ~5 Hz. Probe bit19 durante navigazione da qualificare. |
| E-INT2a | Fallback verificato | Build OK, selettore e RX bit20 OK; 0 accettati nel primo test (last8 zoom), fallback legacy. |
| E-INT2b.1 | Implementato, da collaudare | Zoom nativo Android sulle finestre BLE, flag nativo, eventi RAM/BLE 13–16 nel ZIP BASE/DEBUG. Build/test e parità effettiva pendenti. |
| E-INT2b.2a | Profilo zoom allineato, da collaudare | Primo test b.1: 62 frame accettati, 285 fallback; ultime 5 finestre 100%. Stream disattiva local-bend Nov17 (solo UI Android), conserva curve zoom ESP32, usa origine route BLE; decoder eventi 13–16 corretto. Solo rebuild Android. |
| E-INT2c.1 | Implementato, da collaudare | Report mattutino: 11/31649 frame accettati in movimento, fallback normale. Probe stessa posa legacy solo diagnostico, raw route, verifica compatibilità map basis, cache reason e delta posa, ZIP eventi 17–18. |
| E-INT2c.2a | Implementato, da collaudare | Posa unica ESP32 nel trial bit20 e replay, verifica geometria e freschezza invariata. |
| E-INT2c.2b | Da fare | Separare posa/zoom dalla proiezione e memorizzare verifica scena per percorso autonomo. |
| E-INT2c.3 | Da fare, dopo diagnosi | Ridurre churn scene e finestre senza camera valida. |
| E-INT2c.4a | Implementato, da collaudare | Replay embedded + RenderShadow: ricostruzione scena e camera da v1, cache separata, confronto normale e posa allineata, display legacy. Non riproduce pacchetti BLE/IMU reali. |
| E-INT2c.4b | Da fare | Collaudo replay e confronto con giro reale a dispositivo fissato; eventuale cattura V2 dei dati effettivi. |
| E-INT2b.2 | Da fare, dopo E-INT2c | Parità continua e prove semantiche di copertura, progress, alert e handoff atomico indipendente, poi bit18 autonomo. Nessun risparmio dichiarato dal confronto doppio. |
| E3a | Selettore sperimentale | Legacy/Shadow/Parità 2D senza reflash (riconnessione); live autonomo e collaudo pendenti. |
| E3b | Da fare | Conservare topologia/uscite, pre-clipping e semplificazione conservativa, valutare cap punti e primitive vs pixel equivalence, memoria e qualità. |
| E3c | Da fare | Benchmark stessa cadenza 25–30 e hardware. Solo dopo vantaggio isolato: prove 160 MHz, poi 80 MHz, DFS/light sleep compatibilità radio/IMU/display, idle/dirty/PSRAM/BLE; una variabile per volta. |
| E4 | Da fare | Consolidamento con autonomia/energia misurate, stabilità e latenza non peggiorate, collaudo e tre verdi + consenso esplicito. |
| F | Da fare | MotoPack: studio deduplica MotoMap, codifica compatta/indice, eventuale riuso grafo Valhalla se conserva geometria e topologia; confronto spazio/prestazioni, formato non deciso. |

Proposta di messaggi non congelata: `RenderScene`, `RenderCamera`, `RenderReset`, `RenderSceneDelta` (successivo). Non framebuffer. Rispettare limiti reali UI e MTU, prima full replace atomico, poi delta se utile. Il motore attuale richiama NavPresenter anche nei motion tick; obiettivo sperimentale ridurre il costo della proiezione di almeno 70%, non risultato. Il consumo va misurato, non dedotto da FPS o CPU. Lasciare LVGL/QSPI/TE/buffer invariati durante prima A/B; eventuale pacing a 30 Hz non implica ripristinare toggle 2TE rimosso. Non eliminare la correzione IMU. Nessuna modifica firmware/protocollo E effettuata finora.

## P0 — Ricerca Road DNA offline (integrata con PR #83)

- [x] Collegare categorie geografiche Ristoranti/Hotel a Photon POI; Bar/caffetterie e Distributori nel solo menu zona, già supportati dal dataset. Raggio fisso 1–20 km, ordine per distanza e deduplica; non dipende da Tourist v1.
- [x] Consigliati offline e online nella zona: penalità morbide per ripetizione categoria/distanza/concentrazione, whitelist turistica invariata; senza quote rigide. Geoapify saltato senza rete validata; mappa offline subito consultabile.
- [x] BERTino condivide searchExactCategory; raggi/ancore/stop invariati; riconoscimento deterministico dei comandi espliciti completi di servizio vicino (grammatica esistente), test negativi località/tappe; nessun nuovo modello o MotoPack necessario.
- [x] Collaudo APK generale confermato dall'utente 07/12 («correzione perfetta»); nessun dettaglio/log dei singoli scenari. Divertimenti resta online; servizi lungo corridoio non aggiunti.
- [x] PR #83 integrata in valhalla (`92256be`) e riallineata in android-render-offload (`a33bc96`); Android PR verde, Native/ESP32 skipped per path filter. Branch sorgente eliminato dall'utente. Ripetere verifica offline nell'APK sperimentale combinato.

## P0 — Valhalla Next e integrazione
- [x] WSL abbd278e: grafo V6, auto/moto, locate A/B/C/D, route A–E, anello e fallback selettivo sperimentale.
- [x] Build native ARM64/x86_64 utente, strip, JNI, LOAD 16 KiB.
- [x] AAR locale, APK ELF/zipalign, hash e collaudo utente motore senza hint.
- [x] Implementazione hint canonici Photon, gating Next offline, fallback limitato, target stradali separati; test JVM scritti, non eseguiti.
- [x] Pilot Android: build/installazione e diagnostica 9/9 richieste, 14/14 hint, due tappe e BERTino.
- [x] Test 05/12: 5/5 richieste, 7/7 hint, skip tappa, due ricalcoli e arrivo offline.
- [ ] Fallback su Samsung, percorso senza hint nella stessa sessione, arrivo naturale tappa e regressioni residue.
- [x] Bundle Maven congelato pubblicato: 214 file verificati, 6/6 test, build senza Maven locale, hash APK e avvisi, ELF 10/10, zipalign 16 KiB, installazione e funzionamento confermati dall'utente.
- [x] CI Native/Android/ESP32 tutti verdi (run 47500642041, `7fc83955`); PR #81 integrata in `valhalla` (`cbf08b7`), tree identico. Nessuna modifica Photon abbreviazioni, BERTino o MotoPack. Vedi [procedura](VALHALLA_NEXT.md).

## Storico — Display performance LVGL 9.6 (sessione 04/12, consolidato)

Le fasi e gli eventuali gate aperti qui sotto sono il diario tecnico precedente alla PR #82; non riaprire esperimenti FPS per default. La priorità corrente è E (autonomia a 25–30 FPS).

Baseline storica pre-K/L: QSPI nominale 30 MHz, coda 10, due buffer PSRAM320, TE OFF, Dual Core, Tile1, dirty4x4, AA/subpixel preservati, pool 16 KiB SRAM + 2 MiB PSRAM. Baseline stabile attuale: K3 16ms, culling conservativo, fill IRAM, pool unico PSRAM2064KiB, GPIO reuse, lock diag, disarmo TE solo benchmark. GRID 21,32/28,39/35,63 FPS (1×/2×/4×); DENSE 1× 21,39 FPS senza profiler. Obiettivo 30 FPS DENSE: circa -28,7% del tempo per frame, non promessa. Consultare PROJECT_STATE per log, stato e comandi; risultati precedenti non vanno generalizzati.

### Sequenza A/B proposta (una variabile per volta)

- [x] **D — ShortBands 16 px**: -4,36% FPS medio vs C; riduzione mask_px ma più task/callback, minimo29 KiB, BENCH_DONE e handshake riusciti. Scartato e rimosso su display-adapter08; mantenuto solo come riferimento storico su display-performance-lvgl96.
- [x] **E — BSP/adapter 3.0.1/0.8.0**: build e grafica confermate dall'utente, +1,17% FPS medio relativo, SRAM min26KiB (-3KiB), BENCH_DONE e BLE OK. Restano touch/standby/power/strada e log solver.
- [x] **Replay reale privato F**: 27.28 FPS, 656/656 eventi, durata120019ms, max lateness41ms, min26KiB, BENCH_DONE/reboot/BLE OK. Fixture Standard hash e53f4130..., 98176B. Dense resta disponibile.
- [x] **G — TE ASYNC_FULL**: scartato (18.46 FPS TX/render vs27.28 F, −32.33%, SRAM min22KiB, flush25.659ms/frame, TX33.117ms/TE16.607ms, plateau20FPS); replay/riavvio/BLE OK, grafica non confermata. Codice rimosso, storico c59a924.
- [x] **Pacing timestamp**: implementato K1, verificato a banco K1/K2/K3. Promozione definitiva subordinata a collaudi e CI.
- [x] **H — Flush profiling**: 27.21 FPS vs27.28 F (−0.26%), 6764 flush/swap/panel, 0 error/unpaired; flush6.212ms/frame di cui swap4.336ms (69.79%), cache1.419ms (22.84%), panel esclusa cache0.363ms, residuo0.095ms. 656/656, min26KiB, reboot/BLE OK.
- [x] **I — RGB565_SWAPPED**: 30,23 FPS (+11,10% H), flush1,585ms/frame (−74,48%), swap=0, 7288 flush/panel, zero error/unpaired, min26KiB, replay/BLE/reboot OK; grafica confermata. Storico fc36a9d; reboot normale RGB565 in I.
- [x] **J — RGB565_SWAPPED GPS normale**: default Auto sul profilo validato, Off rollback, radio/profili alternativi nativi, profiler OFF, refresh25ms. Build e test su strada 05/12: buona fluidità, nessun tearing, rotonde/svolte OK. FPS su strada non misurati.
- [ ] Touch/splash, pausa caffè, power, replay non profilato e misure FPS/flush; K solo separatamente dopo CI/merge.
- [x] **K1 — Pacing 25 ms**: build e A/B stesso replay riusciti (J 30,34 FPS/26,75 Hz NAV, K1 30,74 FPS/30,95 Hz NAV; over34 29,18→25,98%, lock max 65,819→96,244 ms, 0 timeout, SRAM min26KiB). Singola run per config, strada e CI non eseguite. Conservato per K2.
- [x] **K2 — Refresh 20 ms**: build e replay riusciti, 30,96 FPS (+0,72% vs K1), 32,78 Hz NAV (+5,91%), over34 26,09%, lock max102,062 ms, 0 timeout, max late39 ms, SRAM min26KiB, reboot/BLE OK. Picchi40,5 FPS/49Hz NAV. Una run, non ancora CI/strada; non promuovere prima del confronto K3.
- [x] **K3 — Refresh 16 ms**: replay riuscito 31,13 FPS/34,67 Hz NAV (+29,61% vs J), over34 25,31%, lock max94,654ms/0 timeout, max late16ms, min26KiB, reboot/BLE OK. Scelto come riferimento sperimentale L (una run, restano strada/UI/consumi/CI).
- [x] **L1 — Scene dense, profiling**: DENSE OFF/ON riuscito RGB565_SWAPPED, media dinamica28,31→27,79 FPS (-1,84%); 1x24,76→24,24. Fase2 mask29,80% e blend23,17% dei cicli linee campionate, dispatcher~0,88ms/frame. SRAM min26KiB, zero timeout, reboot. Profiler OFF per L2.
- [x] **L2 — Culling conservativo**: build Dense ON riuscita, 1x invariato (zero round_culls), 2x28,89→29,72 FPS (3083 cull), 4x38,38→38,74 (2406), media dinamica+0,81%, min26KiB/no timeout/reboot/BLE. Promosso nel candidato consolidato; strada/replay positivi, pixel test automatico pendente.
- [x] **L3 — Swapped mask16**: boot selftest1872/1872, Dense regressione tutte le fasi, media27,71 vs28,31 (-2,13%), lock max130,198ms, SRAM min26KiB, reboot/BLE. Scartato per prestazioni, OFF.
- [x] **L4A — IRAM fill SWAPPED**: A/B Dense placement OK, media28,27→28,67 (+1,41%), render1x −0,62/0,63ms, DIRAM+2052B, heap−2048B/min26→24KiB, DMA largest47104 invariato, lock max80,737→99,313ms, zero timeout/reboot. ON BLE connected/notify, log prima handshake. Candidato con riserva; OFF per L4B.
- [x] **L4B — IRAM raster linee**: mapping lv_draw_sw_line confermato al boot, Dense media28,27→28,38 (+0,37%), DIRAM+1876B vs precedente OFF, heap min24KiB, DMA largest invariato, lock max76,596ms, zero timeout/reboot/handshake. Beneficio marginale, OFF; salta L4C per margine SRAM.
- [x] **L5A — Bilanciamento tramite Tile1/Tile2**: A/B Dense 28,33→28,22 FPS (−0,37%), fase2 line_calls/frame103,82→117,04 e callback/frame2,313→2,875ms, CPU1 89→96%, min26KiB, zero timeout/reboot. Tile2 non promosso, Tile1 confermato.
- [x] **L5B — Affinità producer NAV**: CPU1 confermato, Dense media28,33→28,23 (−0,35%), projection fase2 1,620→7,913ms, lock max80,325→122,616ms, NAV4x43,67→39,75Hz, min26KiB, zero timeout/reboot/handshake. Scartato, NavCore0.
- [x] **L5C — Priorità worker CPU0**: Dense media28,33→28,47 (+0,52%), projection fase2 1,620→4,750ms e fase5 1,860→7,694ms, lock max75,012ms, min26KiB, zero timeout/reboot/handshake. Scartato, Draw0Priority2. L5 chiuso.
- [x] **L6 — Consolidamento sperimentale**: K3+L2+L4A, Dense media28,90 (+2,03%), rotonda30,26 FPS; replay identico K3 31,57 FPS/35,21Hz NAV (+1,41/+1,56%), over34 23,41%, lock96,409ms, heap min24KiB, timeout0/reboot/BLE. Candidato consolidato con L8B/E5/E6; strada e replay positivi, native pixel test/CI pendenti.
- [x] **L7A — Compiler LVGL O3**: Dense29,046 vs L6 28,900 (+0,51%), lock adapter fallito una volta, flash code +~69,6KB; beneficio marginale, O2 mantenuto.
- [ ] **L7B — Compiler renderer MotoGPS O3**: solo dopo L7A, confronto separato e test numerici.
- [x] **L8A — Frammentazione TLSF**: monitor sotto lock fuori timing, frag_bp2 a regime; warning expand non è frammentazione.
- [x] **L8B — Pool unico PSRAM**: Dense riuscito, SRAM min25.088→41.464B, DMA min17.356→33.732B, FPS28,918→28,704; replay finale31,25, radio/WiFi/standby e strada positivi. Pool2064KiB conservato.
- [ ] **L8C — Riduzione pool (sospeso)**: utente preferisce mantenere 2064 KiB, PSRAM abbondante, nessun beneficio FPS/SRAM dimostrato. Riprendere solo con esigenza concreta.
- [x] **L8D — QSPI40 retest**: fallito prima del Dense, DMA TX underflow/ESP_ERR_INVALID_STATE anche con SRAM recuperata. Rollback30.
- [x] **L8E1 — Clock reale**: IDF LCD_SPI_CLOCK actual_khz26666 per 30MHz richiesti, boot/BLE OK; DMA burst32 e underflow PSRAM verificati nel sorgente.
- [x] **L8E2 — Trasferimento SRAM staging**: Dense completato, no underflow/timeout, FPS28,704→18,448 (-35,73%), flush~22ms/frame (riciclo~18ms/frame); scartato, DmaStaging Off.
- [x] **L8E3 — Priorità GDMA TX**: Dense30 28,718 vs28,704 FPS (+0,049%), heap invariato, no underflow/NAV timeout; un errore adapter lock non attribuito. Non promuovere.
- [x] **L8E4 — QSPI40 + GDMA TX5**: utente riferisce fallimento, log assente; rollback30/priority0, non ripetere senza nuova evidenza.
- [x] **L8E5 — TE ISR OFF**: Dense disarmed1 edges22 costante, FPS28,740 (+0,125% vs L8B), lock max79,467 vs119,223ms, timeout0/underflow0, heap invariato, reboot/BLE OK; replay finale positivo (edges18 costante); solo benchmark, non navigazione normale; consumi non misurati.
- [x] **L8E6A — Timeout lock LVGL**: Dense28,726, zero errori; diagnostica attiva, messaggio failure non esercitato. Scope board_port_lock.
- [x] **L8E6B — GPIO ISR ownership**: Dense28,714, zero ERROR, touch GPIO11/TE13 reuse OK, TE ON legacy e reboot BLE OK; touch/radio/WiFi confermati utente. Standby/power OK con BT off; reconnect automatico all'accensione con BT attivo confermato su strada. Caso BT OFF/ON separato.
- [x] **Consolidamento display — collaudo hardware**: branch display-consolidated, codice96296b7; strada32,59 FPS nei campioni ricevuti, nessun artefatto/svolte/rotonde/ricalcoli OK, riconnessione automatica confermata, replay identico31,25 FPS (+3,00% J), SRAM min41464B, zero ERROR/timeout, reboot BLE OK. Pool2064 invariato. TE ON legacy verificato; 2TE non requisito. Caso BT telefono OFF/ON separato, consumi non misurati.
- [x] **Consolidamento display — CI e promozione**: native (pixel equivalence), Android, ESP32 GRID tutti verdi, run 47663557541 su fc7a3d4; consenso esplicito e PR #82 integrata in valhalla, merge 2f9cfd1. Run post-merge 47664345891 completato con successo, verificato 07/12.
- [ ] **M — Cache writeback**: valutare solo con evidenza, nessuna rimozione sync; costo residuo misurato I 1,1525ms/frame.
- [ ] **Alternativa swap (sospesa; solo fallback nativo)**: leggere implementazione upstream prima di riscriverla (potrebbe già essere SWAR). Microbenchmark 16/32 bit SWAR, eventuale 64 bit solo con prova; allineamento, aliasing e code dispari. IRAM solo dopo bilancio memoria; non rimuovere cache sync.
- [ ] **TE ISR OFF**: valutare disarmo dopo probe quando TE OFF e non paced, mantenere riattivazione/probe/reset diagnostica e modalità TE ON/early_te; ANYEDGE fino a 120 interrupt/s teorici, non 60 context switch garantiti. Confrontare FPS/jitter, stabilità e consumi.
- [x] **Producer Core1 prio2** vs Core0 prio2: vedi L5B, regressione NAV, CPU0 confermato. L5C verifica separatamente la priorità worker0.
- [ ] **MapOriginPredictor float**: microbenchmark su target con movimento, non solo GRID/DENSE a velocità zero. Conservare double per coordinate assolute e sottrazione geografica, valutare float per dt/speed/heading/turn_scale/alpha/offset metri, funzioni float e cache del fattore longitudine con tolleranza verificata. Test numerici e regressioni rotatorie, incroci, soglie, correzione GPS, stop, outage, ritardo e replay. Nessuna modifica alla fusione o ai vincoli senza prova.
- [ ] **Culling geometrico anticipato**: proiezione/segmenti fuori viewport e fuori cerchio, padding AA/spessore e intersezioni conservative; poi occlusione HUD realmente opachi. Preservare pixel visibili e topologia. Prima senza cambiare flush; 21,5% fuori cerchio è limite del quadrato intero, non risparmio reale. Evitare split DMA che annulla beneficio 320.
- [ ] **RGB565 fast-path V2**: profilare distribuzione larghezza, allineamento, blocchi zero/opachi/misti e lunghezza span; confrontare upstream, scalare 16, unrolled 32, PIE con setup riutilizzato solo se ABI/CP3/preemption sicuri. fill_span inline ricarica q0 quattro volte per blocco opaco da 16; soglia 32 confermata, costo branch/CP3 non dimostrato. Test esatti con canary, stride, fallback e maschere miste; non ripetere variante ff6d1ea regressiva.
- [ ] **Tick adapter**: 0.8.0 usa lv_tick_set_cb per LVGL9, senza timer periodico; verificarne l'effetto con E. FreeRTOS già 1000 Hz, tick LVGL distinto dal refresh e dal risveglio dispatcher; non introdurre ulteriore timer.
- [ ] **Tile1 vs Tile2**: vedi L5A; precedente LVGL9.5 favoriva Tile1 a zoom basso. Misurare dispatcher, task e dipendenze; bilanciamento non è fine a sé stesso.
- [ ] **Pipeline event-driven**: notifica coalescente a moto_ui_render dopo LV_EVENT_RENDER_READY, solo se lavoro utile pendente; niente LVGL/lock ricorsivo nel callback, preparazione fuori lock, proprietà buffer fino a DMA complete. Non confondere render ready con flush completo; prevenire loop di auto-invalidazione, starvation e frame obsoleti. Confrontare paced/early_te/te_off, gap_us, DisplayTeCycles e latenze; zero gap non garantito.
- [ ] **Memoria producer**: misurare high-water mark 8 KiB PSRAM durante ricalcoli/NAV/route/standby; test SRAM a pari dimensione se margine, ridurre a 5–6 KiB solo con prove worst-case. Misurare size/size-files/map, heap minima e largest DMA/internal. Non assumere 49 KiB soglia sufficiente. Pool 24/32 KiB solo se margine, 64 KiB non prioritario (Pool16 recuperò 48 KiB a -2,1% FPS).
- [ ] **IRAM selettiva**: solo simboli realmente caldi dopo profilazione (line/blend/RGB565/dispatcher), valutare linker fragment senza modifiche submodule; non trasferire TU intere o flag globale. Maschere già IRAM; monitorare costo statico/minimi heap e BLE.
- [ ] **Tappi/AA**: solo eventuale eliminazione ridondanze alle giunzioni con continuità e identità visiva verificata; niente disattivazione generalizzata di round caps, subpixel o AA. Ultima risorsa, non autorizza degrado.
- [ ] **Release pulita**: separare profili misura/release, disattivare raster profiling, telemetria periodica e runtime stats FreeRTOS (anche contabilizzazione context switch), verificare sdkconfig cache e dipendenze check_signal_baseline.py; mantenere diagnostica BLE necessaria, watchdog, errori e protezioni. Assertions silent non elimina necessariamente costo; non ridurre protezioni in fase sperimentale. LV_BUILD_EXAMPLES/DEMOS già 0.

### Vincoli, rollback e collaudo

- QSPI40 storicamente instabile: unica eccezione L8D a banco con L8B; non ripetere QSPI60 (instabile), PSRAM240 (regressione), PSRAM466 (nessun beneficio nelle fasi confrontabili, log incompleto) o SRAM24 (-17,45%, minimo 7 KiB); SRAM48/64 sospesi per memoria. PSRAM120 rollback esplicito. Riprendere 466 solo se misure reali dimostrano area dinamica >320 e costo split rilevante.
- Benchmark GRID e DENSE a moto ferma, stesse fasi/zoom/velocità angolare, log completi BENCH_DONE, profilo identico salvo variabile in esame; confrontare FPS, p95/max intervallo, gap/prep/render/flush/DMA/lock, task, heap minimo e largest, handshake BLE/reboot. Aggiungere scenario avanzamento, aggiornamenti contesto e replay BLE per rappresentatività; test su strada solo con build consolidata e sicura. Nessuna guida con build sintetica.
- Baseline invariata fino a risultato positivo ripetibile, rollback per regressioni visive, BLE, latenza, memoria o stabilità. Non sommare percentuali dei cicli nested o dei core paralleli come tempo frame; nessuna stima consultiva equivale a risultato misurato.
- Solo GitHub, commit intermedi [skip ci], build/CI consolidata quando autorizzata; nessun merge senza consenso.

## P1 — Regressioni residue offline-ai (integrato in valhalla)

- [x] BERTino V7.2 INT8 NLU-only congelato; Gemma rimosso; STT Android e diagnostica.
- [x] Preflight geografico e rifiuto destinazioni inesistenti (Passo di Paperopoli confermato).
- [x] Limite Touring offline 5.000 km (Reggio Calabria confermato).
- [x] Recupero accessi stradali e ricerca parcheggi (Venezia confermata).
- [ ] STT: rumore e pause, cutoff 2 s, 3 segmenti/15 s, dismiss e callback tardive, modalità aereo e altri dispositivi.
- [ ] Batteria frasi: negazioni, ripensamenti, omonimi qualificati, località inesistenti, soste esplicite/a metà, giri con sosta, durata 1h45, più tappe, non-travel e assenza GPS/rete. Verificare scelta condizionata autostrada e soglia 5 min; schema oggi a singolo POI.
- [ ] Verificare percorso effettivo dopo enrichment, durata/tappe, notifiche BLE; nessun avvio con percorso non valido.
- [ ] Accessi: destinazione finale e tappe multiple, offline senza Geoapify, assenza geometria, reale fuori copertura, cambio/annullamento, borghi pedonali, laghi/spiagge e POI AI. Allineare requiresRoadAccess nei flussi turistici/giri non ancora unificati. Conservare 300 m e conferma esplicita.
- [ ] Misurare RAM, termica, tempi cold/warm e motorcycle lungo; verifica bundle immutabile/hash e licenze prima della distribuzione.
- [x] PR #80 integrata in valhalla il 02/12; verifiche residue e differenze NewUI da preservare secondo PROJECT_STATE.

## P1 — Meteo, Road DNA ed Explorer

- [x] Explorer 2.0 e DNA V2 implementati, varietà itinerari confermata.
- [x] Meteo facoltativo per tutte le anteprime in NewUI e offline-ai, icone Explorer confermate.
- [ ] Correzione anteprima percorsi/tour: pannello unico scorrevole, varianti in testa, meteo compatto, CTA fissa; verificare layout su dispositivo.
- [ ] Test meteo singolo, circolare, tappe, salvato, online e lungo; orari, cache, aereo, dati parziali/confronto; nessuna richiesta durante guida. Soglie indicative, non garanzia.
- [ ] Confrontare profili Curve/Panorami/Touring con/senza DNA V2, qualità tratti, fondo, ampiezza/corsie, tappe obbligatorie, salvataggio/ripresa, assenza DEM e prestazioni. Calibrare MotoScore su dati reali.
- [ ] Migliorare passi, belvedere, turismo e soste; interesse turistico non equivale a panorama visibile. Dedup e accessi reali, non centroidi. Valutare inventario tracktype, motorcycle/conditional, maxspeed conditional, hazard, traffic_calming, barriere, passaggi a livello; copertura prima di usare, tag mancanti sconosciuti.
- [ ] Regressione gestione mappe/import singoli, riavvio, annullamento, DEM/turismo.

## P1 — SpeedPack: perfezionamento, non nuova implementazione

- [x] Inventario, indice separato, MapAtlas, Android Road DNA e BLE/ESP32 integrati; ricalcolo/inversione verificati dall'utente.
- [ ] Falsi avvisi su parallele, cavalcavia, anelli, direzione incerta, arrivo/tappa, GPS perso, BLE riconnesso e dati mancanti. Mantenere ambra potenziali sul percorso anche con direzione incerta.
- [ ] Misurare trace native, latenza/heap nei ricalcoli, copertura e duplicati reali. Nessuna query continua esterna.
- [ ] Valutare controllo paese e disattivazione per normativa locale; switch attuale default off e admin IT non equivalgono a geofence completa.
- [ ] Tutor/velocità media solo con ingresso/uscita, tratto e direzione affidabili. Eventuale preferenza «Evita autovelox» da discutere nel rispetto della normativa e della sicurezza; non autorizzata qui.

## P1 — Hardware: IMU, zoom, autonomia

- [ ] Audit QMI8658 in moto, cavalletto, raddrizzamento, rettilineo, pieghe 15/30/45°, transizioni, frenata, vibrazioni, perdita/ripresa GNSS. Misurare yaw, verticale, bias, deriva/convergenza con test coerenti a sei assi. Non assumere difetto; precedenti test soprattutto in auto.
- [ ] Zoom rotonde/tornanti/U-turn/svincoli: migliorare solo casi riproducibili, conservare contesto, rotonde complete, niente frecce di svolta ordinarie.
- [ ] Verificare ritaglio verde 7 px, heap, FPS, warning, radio, tappe e ricalcoli; base freccia, standby e spegnimento già collaudati, ripetere su revisione consolidata.
- [ ] Misurare autonomia navigazione/standby/pausa caffè (30 s, timeout 1–30 min); ottimizzare dopo misure. Replay IMU grezzo solo se necessario.
- Riferimenti: motion_heading_sensor.cpp, motion_heading_axis.hpp, motion_heading_fusion.hpp, phone_nav_bridge.cpp, motion_heading_fusion_tests.cpp.

## P2 — Servizi lungo rotta e Garage/GPX

- [x] Photon offline/online carburante, ristorazione, bar/caffè, hotel; offline-ai prima selezione servizi AI su geometria preliminare e nei giri.
- [ ] Estendere selezione manuale lungo percorso a servizi, officine moto, parcheggi, acqua/toilette; deviazione effettiva su rete, accessibilità, direzione, scelta esplicita come tappa. Niente icone superflue ESP32.
- [ ] Valutare AI con più servizi, ordine e località esplicite; distinguere sosta e meta.
- [ ] Garage: raccolta percorsi, preferiti, cronologia, classificazione Road DNA, estendendo salvataggio/ripresa esistenti.
- [ ] Import/export GPX: distinguere itinerario pianificato, traccia percorsa e replay diagnostico; definire geometria, tappe, ricalcolo e offline.

## P2 — Internazionale e mappe

- [x] Ricerca ibrida Photon e validazione Valhalla internazionale consolidate; Paris/Barcelonnette con mappe attive confermate.
- [ ] Italia/Francia con copertura mista MotoMap/OpenFreeMap, fallback routing online, modalità aereo, tappe, ricalcoli, traghetti esclusi. Non promettere offline estero senza grafo.
- [ ] Rotonde OpenFreeMap (OFM_RING, replay sei bracci), strade grigie e isteresi, download esplicito corridoio 7 tile; valutare limiti 3000 tile/50 MiB, pianificazione per sezioni, ripresa, stima spazio/rete e tetto dopo esclusione tile già coperte.
- [ ] Se richiesto, pianificare pack di altre regioni/paesi e gestione copertura; misurare spazio e compatibilità.

## Regole

Valhalla unica baseline stabile; branch attivi verificati 08/12: android-render-offload e display-perspective-3d oltre a valhalla. Precedenti rami di test eliminati dall'utente, riferimenti storici nei commit. Non ricreare o cancellare rami senza consenso. Solo GitHub, controllo HEAD, commit intermedi [skip ci], una build/CI consolidata quando autorizzata, nessuna build per documentazione. Nessun merge senza consenso. Collaudi utente non sostituiscono CI e viceversa. Non riproporre come novità quanto già implementato.

Riferimenti storici: [roadmap 21/11](archive/ROADMAP_2026-11-21.md), [Road DNA design](ROAD_DNA_DESIGN.md), [fonti dati](ROAD_DNA_DATA_SOURCES.md), [review Photon](PHOTON_ROAD_DNA_REVIEW.md).


**E-INT2c.2b — geometry memo:** replay 75c033d: 3795/4120 (92.11%), 325 mismatches, 0 missing, 54/54 eligible aligned samples, 606/606 events, 32.95 FPS, projection+diagnostic 8415us. Separate static ordered geometry validation from dynamic pose validation. Render-task memo retains immutable scene shared ownership, route sequence, map mutation serial, basis/revision/counts; caches positive and negative geometric results only. Invalidates on replacement, no view, replay reset; freshness, navigation validity, pose bounds, full pixel comparator and handoff remain per frame. Replay uses same memo and emits REPLAY_GEOMETRY_MEMO checks/hits. No protocol change, no autonomous permission, no change to motion or scene cadence. Regression tests updated, not executed. Repeat identical Standard replay to quantify overhead reduction; no Android rebuild or launcher reinstall for replay. [skip ci].


**E-INT2c.3a — scene change scheduling:** c.2b replay 4307/4696 (91.72%), 216 checks/4480 hits, 4321us, 34.60 FPS, 606/606. Bit20 Android geometry changes (ordered route/markers or map content/basis) bypass 200ms camera-only offer throttle on next navigation offer. Same producer key deduplicates unchanged geometry. Sender stages newest matching camera before scene ACK, dispatches only after matching committed identity, clears staged camera on replacement/reset, retains fix age at actual send, legacy FIFO/control priority unchanged. Bit19 behavior unchanged. Replay bypasses camera throttle on route/map mutation serial change; retries bounded by cadence, same freshness and strict comparator. Reconstructed replay does not test actual BLE ACK latency. No new wire fields, no geometry truncation or tolerance changes, no autonomous mode. Tests added/updated, not run. Repeat Standard replay (ESP32 only), then update Android and flash non-replay ESP32 for live BASE test. Further wire revision synchronization/priority changes deferred until actual live evidence; no stable merge. [skip ci].


**E-INT2c.5a/5b (13/12):** User's 2D and 250% return trip prompted route-revision and transport work. 5a keeps the original GPS anchor sequence (including repeated anchor receipts) for prediction and final handoff; a separate monotonic content serial changes only for ordered route points, marker indices/coordinates/counts, route token/generation or explicit invalidation. The live geometry memo keys on content serial; handoff reason 5 now means changed content, reason 9 means raced anchor receipt with unchanged content. All previous acceptance predicates retained. 5b: negotiated bit21 (`CapabilityRenderRoadReuse`), RenderScene mode3 carries route, markers and alerts, with zero roads/spans; implicit base is ACKed consecutive revision N-1 of the same session/epoch/route and equal bounds. Sender only compacts against full ACKed scene with exact equal ordered road vertices/spans and nonempty roads; revision gaps, changed roads/bounds, reset/reconnect, old peer use full mode1. Receiver reconstructs owned full mode1 before publication, checks capability/bounds/identity/consecutive revision; identical retries idempotent and preserve camera, conflicting retries rejected. Camera remains gated by matching ACK and 1500 ms age; legacy and final pixel parity unchanged. No autonomous renderer. Payload saving is exactly 4 bytes per omitted road point plus 3 per omitted span (max 840 B, not measured BLE savings). Tests added for route serial, compact codec, ACKed predecessor, gap, changed roads, receiver reset/retry/negotiation. Not built or tested in this session. Next: compile both, verify mode3 in RENDER_TX_DISPATCH and compare scene bytes/frame counts, camera age, reason5/9 and real road parity. No stable merge. Offload-only benchmark proposed as separate bench-only opt-in (not implemented): hide invalid map, no legacy projection, compare same replay and quantify availability/FPS/CPU, never use on road before safe fallback validation. [skip ci].


**E-INT2c.5c (13/12) — bench-only ReplayOnly:** opt-in `-ReplayOnly` requires `-RenderShadow -BenchScene Replay` with the identical private fixture. CMake rejects other combinations; launcher explicitly resets flag OFF by default. During active replay only, shared NavPresenter HUD/contextual zoom without geographic projection; reconstructed producer also uses zoom-only (applies to replay parity control as well). Preserve predictor, local cache identity/age/ordered geometry validation and 2D local projection; skip legacy pixel comparison and live shadow probe during the exclusive benchmark. Publish local map through existing LVGL path, or HUD with zero route/roads/markers on missing/expired/mismatched scene; recheck cache age at publication. Guided/visible/blank/other are applied navigation/motion frames, not LCD FPS. Compare REPLAY_OFFLOAD_ONLY_DONE, BENCH_NAV/DISPLAY/CORE/HEAP and availability against same-commit replay parity and legacy; lower map availability can inflate FPS. Reconstructed producer runs on ESP32 and replay v1 lacks real BLE/ACK/IMU, marker/alert payloads and coverage proof; not live autonomous validation or energy evidence. Normal firmware behavior remains legacy/parity outside active replay; never use fixture firmware on road. Reinstall launcher from updated branch, restore normal non-replay firmware before live tests. No Android changes in 5c. Native tests added; compile/CI/hardware not run. [skip ci].


**E-INT2c.5e/5f (14/12, android-render-offload):** Road test 5a/5b reported 50.82% applied (11,177/21,994 counted frames); 626/784 compact scenes, median write 52 ms compact vs 231 ms full, camera RX age median 875 ms; five reroutes intentional (user confirmed). Coverage of delivered ESP diagnostics was shorter than Android capture, so reported counts are not full-ride denominators. 5e raises diagnostic drain rate adaptively (4 records/batch, 1/2/4 batches/s at backlog <8/8–15/≥16; no blocking drain, pending command ACK/RX queue deferral). Generation clears pending prior capture; event22 every 10 s reports queued records, oldest queued age, overwritten, sent, deferred. 5f retains one camera paired with in-flight scene until matching ACK, then gives it priority over newer offload scene, at legacy idle message boundary only. Real fix age still re-evaluated on dispatch, stale pair dropped/logged. Cache separates accepted scene (ACK/reuse base) from published scene; in negotiated bit21 stream stages new geometry and publishes matching camera+scene together under cache mutex. Old pair may remain eligible for existing full pixel comparison only until original 1500 ms age; no old revision camera refresh, invalid matching camera/reset/route lifecycle invalidate view. All original legacy geometry, pending navigation and final handoff guards remain; this is atomic offload pair publication, not atomic legacy navigation transaction or autonomous proof. One extra retained immutable scene may cost memory. Wire format/capability unchanged; old clients remain supported. Added native cache and Kotlin sender regression cases, codec event22, logs paired and camera drop. No builds/tests executed here; no stable merge. Next road test same TE OFF/240 MHz/BASE/parity and complete capture, compare event22 backlog/age/loss, scene ACK times, waiting-camera fallback, reason5/8/9/13, heap, FPS. Then consider autonomous protected render only after validation.


**E-INT2c.5g — ReplayProtected (14/12/2026, experimental android-render-offload).** 5e road validation: event22 70 samples, median queue 6, maximum sampled 13, median oldest age 1.11 s, max 2.50 s, zero overwritten, 3,981 consecutive records, approx. 99.5% temporal coverage. 5f road test: 11,876/25,564 applied (46.46%), 6,046 positive parity candidates rejected at handoff; 80.97% compact scenes, no observed negative ACK; performance benefit not established. Rider reported no unusual display behaviour and deliberate reroute. Do not equate different road runs with controlled A/B.

5g is PRIVATE BENCH ONLY, not live autonomous authorization. With RenderShadow+BenchScene Replay and ReplayProtected (mutually exclusive with ReplayOnly), use one authoritative predicted pose and zoom/HUD update. Check fresh camera, immutable scene, ordered legacy geometry via memo, route identity, bounds, no unsupported marker/alert. First eligible frame for each new scene/connection/route-content or map serial/zoom-mode and at least every 500 ms while eligible: full legacy projection + existing pixel parity oracle. Between audits project local geometry only; preserve legacy route signature/map revision/heading/HUD. Missing/invalid geometry, expired camera, unsupported features or mismatch clears qualification and renders full legacy using already-computed zoom; no blank-map optimization. Final handoff rechecks navigation/geometry/map/anchor/pending state and cache freshness; on failure unlock display, project legacy and reacquire (timeout retries normally). No live flags/protocol changed. A periodic audit does not prove pixel equivalence at unaudited poses or real BLE geographic provenance.

REPLAY_PROTECTED_DONE counts applied render iterations: guided=fast+audit_ok+no_view+geometry+unsupported+projection+audit_mismatch+late; other non-guided. fast skips legacy geographic projection; audit_ok performs both. Other guided categories publish legacy. checks/hits are raw geometry memo counters. Compare to BENCH_DISPLAY, BENCH_NAV, BENCH_HEAP and REPLAY_DONE. Late fallback projection included in BENCH_NAV projection timing; combined lock waiting excludes that projection. Tests added for first audit, fast path, timed re-audit, changed raw route, unsupported alert, pose outside, expiry and lifecycle invalidation. Existing pixel mismatch regressions retained. No build/test run by connector.

Reinstall launcher once from current branch, then in new PowerShell run:
```powershell
moto-esp32 android-render-offload COM4 -RenderShadow -ReplayProtected -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa (1)(3).zip" -ReplayMode Standard
```
Same TE OFF, 240 MHz, automatic bench and 320-row buffers as prior A/B. Compare previous parity (34.37 FPS, 4356 us, 4676/4676 parity) and ReplayOnly (34.50 FPS, 3408 us, 4815/4815 visible). Repeat full parity on same commit if controlled comparison needed. For road use restore normal firmware without ReplayProtected/ReplayOnly/BenchScene Replay. Android unchanged in 5g. Next step after bench evidence: design live proof and safe fallback with explicit provenance and marker/alert qualification; no autonomous road mode yet.


**E-INT2c.5g.2 — protected handoff diagnostics (14/12/2026).** First 5g hardware replay (Standard, fixture efd844b7…, 240 MHz, TE OFF, 320 rows) delivered 606/606 events, 4702 applied guided iterations: 3677 fast (78.20%), 495 audit_ok (10.53%), 530 late fallback (11.27%), no other fallback categories. 34.41 FPS, 3673 us projection avg, 39.17 Hz, minimum internal heap 41128 bytes, zero lock/TE timeouts. Audit samples matched, not proof for every intermediate frame or real BLE. A 291.6 ms display interval recurred around replay 100 s; cause not established.

5g.2 keeps all handoff guards and the 500 ms audit interval; every rejected candidate still revokes qualification. Separate first-failure reason counters use live parity numbering: state lock, invalid navigation, route identity/content, anchor, map revision/geometry, pending navigation, cache invalid, scene/camera replacement, clock or expiry. On a rejected AuditMatch frame, the full legacy projection already exists in the presenter for the same captured snapshot; reuse it under the acquired display lock. Fast rejection still unlocks, projects full legacy without a second zoom update and reacquires. No retry loop or guard relaxation. Added tests for reason ordering, expiration/clock status and retained legacy state. Live road mode unchanged.

REPLAY_PROTECTED_HANDOFF and REPLAY_PROTECTED_HANDOFF_DONE report cumulative late_fast, late_audit, each first-failure count (sum = applied late; failed relocks excluded), relock_timeout (attempts), first_wait_max_us, late_wait_max_us, relock_wait_max_us, reproject_total_us (applied fast late fallback only). Late audit reuses existing legacy without additional projection/relock. Periodic logs every ~2 s allow time-window correlation with DISPLAY_CADENCE; no cause asserted for the isolated long interval. BENCH_NAV and NAV_EXP lock accounting exclude added fallback projection; timings are wall durations, not pure CPU. No Android or launcher changes. No builds/tests executed by connector. Repeat same command and same replay before any live autonomous implementation:
```powershell
moto-esp32 android-render-offload COM4 -RenderShadow -ReplayProtected -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa (1)(3).zip" -ReplayMode Standard
```
Keep TE OFF, automatic benchmark ON, 240 MHz, BLE disconnected during replay. Compare both DONE lines, BENCH_DISPLAY/NAV/HEAP and REPLAY_DONE. Continue to require actual live provenance and fallback qualification before road autonomy.


**E-INT2c.5g.3 — LiveProtected, experimental (14/12/2026).** 5g.2 completed Standard and two Full hardware replays (24m29s combined Full, all 7639 events consumed, zero audit mismatches and LVGL timeouts). These results do not prove live BLE provenance or every unaudited pose.

LiveProtected is an explicit separate firmware opt-in, OFF by default, incompatible with private replay builds and disabled during automatic benchmarks. Android still uses its existing Offload Parity toggle to enable the negotiated bit20 stream (bit21 reuse when supported); no new capability or UI setting. Regular firmware built without LiveProtected retains full parity. Boot marker LIVE_PROTECTED_BUILD confirms the experimental image. Turning the stream off or disconnecting restores legacy. No ESP perspective, clocks, IMU, route prediction, LVGL, BLE write policy or freshness changes.

Live protection checks the real independently received legacy MapScene basis, ordered E6 route and road vertices quantized to Q3, span layout, route identity, immutable scene pointer, connection, route/map serials, predicted pose and valid camera. It explicitly rejects markers/alerts on either side. An additional conservative numerical envelope estimates point/centre quantization, latitude scale change, scale and heading quantization and anchor error, with FP reserve; rejects estimated error >=0.49px. This is a conservative engineering guard, not a formal numerical proof, nor proof of geographic coverage beyond the legacy windows. Each new qualification (scene, connection, content, map/basis or zoom mode) requires full independent pixel audit; repeat within 500ms, including final deadline at handoff. Fast path calls the protected local projection API, restores legacy metadata/HUD, and keeps all existing final state/cache guards. Late failed audit reuses legacy; late failed fast projects legacy outside display mutex and reacquires. No blank map fallback. The capture-to-publication scheduling semantics remain those of live parity; not a new atomic navigation/display transaction. A mismatch revokes qualification.

New BASE numeric events 23 fast_applied,audit_applied,fallback_total,late_fallback,audit_mismatch; 24 no_view,geometry,unsupported_marker_or_alert,envelope,projection (per window). Event19 counts rejected live handoffs only, reason10 audit deadline; event20 sampled camera ages. Live autonomous frames are not counted as pixel parity via event13. Export logs with updated Android decoder. Native and Android regression cases added; no build/CI run by connector.

Initial **stationary bench only** with real phone BLE, no riding until reviewed: reinstall launcher from android-render-offload, open a new PowerShell, build Android and ESP32:
```powershell
moto-android android-render-offload
moto-esp32 android-render-offload COM4 -RenderShadow -LiveProtected
```
TE OFF, 240MHz, automatic benchmark OFF, Android Offload Parity ON (stream switch), BASE + full capture. Test navigation start, route updates, reroute, stopping navigation, BLE disconnect/reconnect, toggle stream off/on; test alert/waypoint fallback if legitimately observable, otherwise leave pending. Compare events23/24, 19/20, queue age, FPS, heap; expect conservative envelope to reduce fast availability versus replay. Restore regular parity firmware via same command without -LiveProtected. No road authorization from replay or first build. valhalla unchanged.


## SI0/SI1 — Soste intelligenti + BERTino (14/12/2026)

Branch separato `smart-stops-bertino` da `android-render-offload` @ `63fe77f`, dopo test a banco 5g.3 riferito OK. Nessuna modifica firmware/protocollo, branch offload o valhalla; niente CI/merge. Prima fase: itinerario attivo modificabile, fondamento per soste e NLU.

- SI0 implementato: bozza immutabile con sessione, destinazione, tappe raggiunte e residue, add/remove/move/replace, valida coordinate/accesso e duplicati, fino a 8 tappe residue e 32 nello storico del viaggio (come TourSessionStore). Ritorno dei tour circolari fisso; checkpoint scritto prima della sostituzione. Consente riaggiungere un luogo già visitato intenzionalmente. Un solo calcolo Valhalla alla conferma (offline preferito, fallback esistente), nessuna mutazione di percorso/provider durante IO; rifiuta geometria assente/degenerata, sessione/progresso/preferenze/route cambiati, fix obsoleto o movimento >60m. Concorrenza con skip/reroute serializzata; vecchia guida/SpeedPack mantenute durante calcolo opzionale. Commit main-thread senza sospensioni tra assegnazioni di stato, reset dei matcher e aggiornamento BLE/Android col percorso verificato. Errore di pubblicazione post-commit distinto da calcolo fallito; nessuna garanzia di transazione atomica tra storage, BLE e display.
- SI1 implementato: pulsante Tappe in fullscreen, Modifica itinerario in riepilogo, editor esistente riusato con bozza esplicita, lista raggiunte/residue, ricerca Photon/coordinate, long-press su mappa esistente (punti, non catalogo POI Road DNA), cambio destinazione non circolare, conferma unica/annulla, stato calcolo ed errori. La mappa di selezione mostra il vecchio percorso; nuove tappe solo dopo conferma. Non mostrare le vecchie varianti pianificate come attive. Nessuna nuova ricerca servizi, ranking, dataset o training. Mappa base soggetta alla copertura/cache esistenti; non promette nuovi tile offline.
- Test JVM per modello bozza e regressioni di capacità, storico, duplicati, accesso e stale; build e test da eseguire sul dispositivo/PC utente. Verifica Android a banco: aggiungere a percorso senza tappe, più tappe/riordino/eliminazione, annulla, cambio destinazione, no-fix, ricalcolo fallito e vecchia guida, tappe raggiunte durante IO, stop/arrivo, tour circolare e checkpoint, BLE con nuovo token. Usare da fermo. Test automatico end-to-end del ViewModel/race ancora da aggiungere.
- SI2 motore soste (Photon/Road DNA + deviazioni Valhalla), SI3 UI/integrazione e SI4–SI5 BERTino contestuale/dataset V8, SI6–SI7 suggerimenti e soste multiple: pendenti. Il primo sviluppo non modifica i pesi del modello. Test strada 5g.3 resta sulla build `android-render-offload`; non mescolare APK sperimentale SI col test di riferimento.


## SI2 — Motore soste intelligenti e overview itinerario attivo (14/12/2026)

SI0/SI1 compilazione e prova da fermo confermate positive dall'utente. Segnalata impossibilità di vedere l'itinerario totale modificato. Branch `smart-stops-bertino` soltanto; `android-render-offload` e `valhalla` intatti.

- Fix SI1: ActiveRouteOverview pubblicato dalla geometria completa effettivamente committata, identità route token/generation, destinazione e tappe residue con offset numerazione; aggiorna su start/edit/skip/reroute/reach, azzera su stop/errore. Pulsante Percorso apre la mappa panoramica esistente RouteMapView e fit automatico alla nuova identità, Mostra tutto consente rifit. Non usa più LiveRenderOffload nella vista panoramica né varianti iniziali obsolete. Mostra l'intera geometria dall'ultimo calcolo (non la traccia già percorsa). Copertura sfondo mappa dipende da tile/cache esistenti.
- SI2: SmartStopPlanner calcola riferimento Valhalla **solo offline**, stessa origine/GPS bearing, preferenze, destinazione e tappe residue della bozza. Aggiunge leg_summaries al JSON normalizzato Android, con end_point_index, distance_m, duration_s provenienti dalle tratte raw; nessun campo BLE cambiato. Tempo target dai tempi lungo la shape (fallback distribuzione stimata); distanza target e inserimento ordinato da chainage/tratte, senza match ingenuo delle tappe. Categoria fuel/bar+cafe/restaurant da Photon, belvedere Road DNA solo punto esatto non area, snap massimo 100m belvedere e 300m servizi (non prova ingresso/parcheggio). Appena possibile nei primi 30km, tempo/km/metà; finestra di ricerca approssimata ±25% con minimo 10min/8km, max otto ancore da 4km, dedup, shortlist max otto percorsi candidati, max cinque risultati. Verifica full-route delta minuti/km e tempo/distanza effettivi fino alla nuova tratta, conservando l'ordine degli stop. Non esaustivo, niente orari/accessi verificati.
- Pilot SI2 UI: Tappe > Soste intelligenti in navigazione attiva; scegli tipo/posizione/vincoli, cerca, aggiungi proposta alla bozza, poi Applica modifiche SI0. Capture immutabile con route ref, draft/session, preferenze, origine, scarto se stale/fix o movimento >60m; cancel su edit/reroute/reach/close/stop. La ricerca non cambia percorso né attiva ricalcolo; sincronizzazione attore Valhalla esistente, native call in corso non preemptibile. I limiti sono applicati alle proposte rispetto al riferimento offline ricalcolato (non prova di deviazione dal tracciato originale). Il successivo apply SI0 ricalcola e può differire; enforcement finale del budget e preview candidate-specific ancora da sviluppare in SI3. Ricerca e modifica da fermo. Nessun aggiornamento pesi BERTino o MotoPack.
- Aggiunti test JVM sintetici per ranking, rispetto budget, inserimento ordinato, snap, loop, cap e leg metadata; non eseguiti. Build Android da fare e test a banco con MotoPack, verificare panoramica dopo aggiunta/riordino/cambio destinazione/skip/ricalcolo; provare tutte categorie e richieste, fallimento/offline e annulla. SI3 resta integrazione completa in pianificazione, preview e validazione budget al commit; SI4+ NLU e dataset V8 pendenti. No CI/merge.


### SI2b — Selettore cartografico tappe e soste (14/12/2026)

Utente conferma funzionamento tappe e soste intelligenti, ma segnala mappa troppo scura durante la selezione e assenza di una mappa comoda per scegliere le soste. Corretto esclusivamente sul branch smart-stops-bertino. RouteWaypointsSheet scrim trasparente (prima 85%) e nightMode ereditato dal tema mappa, toggle Giorno/Notte locale. ItineraryMapPicker condiviso, grande mappa separata dalla lista scrollabile; in landscape mappa e controlli affiancati. Selezione manuale dalla pianificazione e dalla navigazione tramite pressione prolungata, puntatore provvisorio e conferma esplicita, senza modifica immediata della navigazione. Indietro del selettore torna all'editor; dismiss della sheet annulla normalmente. Soste: apertura mappa alla ricerca con risultati; numeri blu, selezionato ambra, elenco sincronizzato, Inquadra e Mostra tutto; conferma inserisce nella bozza, poi Applica modifiche resta obbligatorio per l'itinerario attivo. Geometria verde del riferimento offline e ambra del candidato dalla risposta Valhalla già verificata; nessun ulteriore routing per mostrare la proposta. Conservate geometrie dei soli risultati restituiti (max 5 + riferimento); nuovo test assert sulle shape esatte. Tema/overlay, non modifica ranking, limiti o protocollo BLE. La preview resta una stima e apply ricalcola; verifica definitiva budget SI3 ancora aperta. Build/test non eseguiti dal connector, verificare da fermo portrait/landscape, tap/pinch/long press, ritorno al form e selezione da pin/lista. Tile/cache della mappa esistenti, nessuna nuova copertura offline. Branch di domani invariato.


### SI3 — Pianificazione e verifica definitiva soste (14/12/2026)

Utente ha confermato il selettore SI2b (mappa racchiusa, clipping nativo e lista separata @ 79c1be5). SI3 implementata sul solo branch `smart-stops-bertino`.

- Soste intelligenti disponibili nello stesso editor Tappe anche prima di avviare la navigazione. Usa partenza pianificata esplicita se presente (tour salvati) o fix GPS fresco, preferenze, destinazione e tappe della variante selezionata. Stessa mappa delle proposte, geometrie reali di riferimento e alternativa. L'inserimento in pianificazione calcola e valida una nuova rotta offline prima di sostituire la preview; su errore mantiene quella precedente. Conserva il limite di durata AI dell'opzione; il nuovo percorso non è necessariamente identico alla variante Explorer originale, perché ricalcolato con le stesse tappe/preferenze.
- Ogni sosta aggiunta conserva temporaneamente SmartStopRequest nel PlaceSearchResult della bozza/preview (non nel protocollo BLE). SmartStopBudget.evaluate riutilizzato da ricerca e commit: verifica differenze totali in m/s, arrivo nel target time/km/half/soon e snap massimo, leg count e geometria raw. Alla conferma durante navigazione, all'inserimento e ai ricalcoli della preview, e di nuovo all'avvio, il percorso effettivamente pubblicato è quello che ha superato la verifica, non un successivo routing. Un riferimento per ogni sosta, calcolato senza quella sosta ma con tutte le altre nell'ordine corrente; stessa origine, preferenze, policy bearing/strict retry. Rifiuto se manca il grafo locale o se la sosta supera limiti/accesso; nessun fallback online e nessuna sostituzione automatica del POI. La richiesta sopravvive a riordino/rimozione di altri stop; viene eliminata con la sosta o dopo l'avvio/apply riuscito. Ricalcoli automatici successivi alla partenza non garantiscono ancora il budget originale. Non persiste come vincolo nei tour salvati: future SI7.
- Più ricerche successive sono consentite entro 8 tappe residue; i limiti sono marginali per singola sosta, non un budget cumulativo né ottimizzazione multi-stop. Verifica finale = un percorso completo + fino a un riferimento per sosta (eventuale retry orientato); lavoro IO, non preemptibile durante una chiamata nativa. Capture/stale guard e seriale impediscono commit da risultati obsoleti; posizione GPS entro 60m quando è origine effettiva. Vecchia navigazione e SpeedPack restano attivi fino al commit valido. Modalità da fermo. Nessuna modifica firmware, BLE, MotoPack o pesi BERTino.
- Test JVM nuovi per ritorno esatto della rotta verificata, limite minuti/km incluso, accesso e tempo non validi, riferimenti ordinati con più soste, errore offline. Log SMART_STOP phase=budget_ok con delta e limiti. Test non eseguiti; build Android a banco, prova inserimento in preview e avvio, modifica tappe con sosta vincolata, rifiuto su budget non più valido, annulla ricerca, verifica UI in portrait/landscape. Niente CI/merge. SI4 prossima: schema semantico BERTino contestuale e integrazione con editor/motore; SI5 dataset V8 e training, SI6/SI7 pendenti.


### SI4 — BERTino contestuale, pilot a contratto tipizzato (14/12/2026)

Utente conferma SI3 compilata/collaudata. Branch smart-stops-bertino; nessun cambio a firmware, protocollo, MotoPack, branch android-render-offload o valhalla. V7.2 ONNX/manifest/decoder/fixture e richieste di viaggio normali invariati. Nuovo contratto Kotlin ContextualRouteCommand (FindStop/FindPlace/Remove/Move, selettore Next/Number/Name) e interprete **deterministico**, esplicitamente selezionato nell'editor, non nuova inferenza neurale. Il modello V7.2 non possiede ruoli separati per tempo/km di sosta e budget: SI5 dovrà addestrare/validare V8 prima di sostituirlo. Nessun addestramento effettuato. 

- Tappe in preview o navigazione: BERTino · Voce (pipeline STT Android già esistente, stessa disponibilità modello/permesso microfono) e Comando testo. Interpreta, mostra trascrizione/riepilogo e chiede conferma. Modalità contestuale non ricade sulla creazione di un nuovo viaggio se il comando non è supportato. Anchor della bozza/itinerario e comando monouso, chiusura su cambio del contesto. Ricerca e modifica da fermo. Testo e voce usano stesso contratto; nessuna selezione automatica di un POI/località. 
- Soste carburante, caffè, pranzo, belvedere, ASAP/tempo/km/metà; quantità intere numeriche e parole italiane, limiti distinti min/km (default 10+10 esplicitamente mostrati). Richieste singole, rigetto negazioni e sintassi ambigua/composta; le varianti non contemplate devono essere riformulate. Ricerca SI2 già parametrizzata, mappa SI2b, conferma SI3. Più richieste successive consentite, frase multi-intento non ancora supportata. 
- Aggiunta tappa e cambio destinazione attiva (non tour circolare) aprono ricerca Photon e selezione esplicita; rimozione per numero assoluto visibile o nome esatto univoco, spostamento di una posizione, salta prossima tappa equivale a rimuoverla dalla bozza (non skip immediato). Tappe raggiunte non modificabili. In navigazione resta necessario Applica modifiche; in pianificazione le modifiche della lista usano la normale preview. Cambio destinazione da comando disponibile solo nell'editor attivo.
- Test JVM nuovi per durata/budget, unità, default, accenti e nomi, comandi negativi, selettori assoluti e ambiguità. Build/test Android da fare; verifica testo e STT, conferma/rifiuto, apertura mappa, nessun cambio rotta prima di Applica, annulla/riordino e regressione BERTino normale. Nessun CI/merge. SI5: schema multi-intento e dataset V8 con replay V7.2/V7.3, suite negative/STT, split per famiglie/parafrasi e metriche per ruoli target e budget; training/export ONNX e parity Android solo dopo validazione.


### SI4 regression and SI5a — V8a contextual neural experiment (14/12/2026)

Utente: tre tentativi «aggiungi una tappa per un caffe tra 15 minuti» non riconosciuti. Nel pilot SI4 la grammatica serviceHead ammetteva sosta ma non tappa; la frase finiva nella gestione geografica e veniva rifiutata. Fix immediato per tappa/sosta/tappa intermedia con servizio esplicito, test JVM sulle quattro formulazioni (incluso controllo tappa geografica). Non è un addestramento e non basta per generalizzare.

V8a: esperimento **separato** di NLU neurale contestuale, destinato all'editor esplicito. Mantiene V7.2 ONNX/manifest/decoder e normale pipeline intatti; nessun export o sostituzione automatica del modello Android. Nuove teste classificazione 11 azioni e BIO 9 ruoli: STOP_TIME/DISTANCE/HALF/SOON, MAX_EXTRA_TIME/DISTANCE, PLACE, STOP_NAME/NUMBER. Una sola azione per comando; multi-intento non supportato e inserito nei casi negativi. Tempo/limiti distinti; senza posizione esplicita la sosta è ASAP. Rimozione/spostamento/nomi/numero richiedono comunque validazione editor e conferma.

Generatore deterministico seed 4801: quote pianificate 2724 train, 483 validation, 483 heldout, 4 regressioni utente escluse dagli altri split (dedup normalizzata). Formulazioni per split disgiunte, stesso dominio e slot, circa 60% trasformazioni stile STT; benchmark sintetico, non blind indipendente e non rappresenta errori reali STT. Include rifiuti, contraddizioni, tempi fuori range, comandi di nuovo viaggio, multi-intento, tappe geografiche vs servizi, quantità in lettere/cifre. Audit quote/offset/ruoli/dedup/sha; nessuna modifica ai corpus V7.2/V7.3 o alle 80 frasi riservate. Non garantisce copertura linguistica esaustiva.

Training separato in ~/motogps-build/MotoNLU/v8a-contextual (MOTONLU_WORK), da encoder V7.2 best.pt (MOTONLU_V72_WORK, metadata/dataset SHA verificati), nuove teste casuali, CPU, embeddings + 3 layer frozen, batch 8 accum 2, encoder 1e-5, heads 1e-4, cosine warmup 10%, 3 epoche. Best solo su validation full exact e span F1; checkpoint per epoca, last/resume con metadati/scheduler identici. Evaluate separato produce report validation/heldout/regression, errori, F1 per ruolo, false action su reject e confidenza sperimentale .85 (non calibrata). Prima dell'export valutare metriche, errori, suite di frasi reali, semantica dei valori e rifiuti; eventuali correzioni corpus/decoder senza sostituzione V7.2. Android non usa ancora il modello V8a.

```bash
git switch smart-stops-bertino
git pull --ff-only origin smart-stops-bertino
bash scripts/offline_nlu/run_motonlu_v8.sh generate
bash scripts/offline_nlu/run_motonlu_v8.sh train
bash scripts/offline_nlu/run_motonlu_v8.sh evaluate
```

Dopo interruzione, stesso piano: train --resume (serve last.pt). Nessuna generazione, compilazione, training o valutazione eseguita dall'assistente; eseguire sul PC. Branch android-render-offload e valhalla intatti, niente CI/merge. SI5b: valutazione e adattamento decoder/ONNX Android dopo esito; multi-intento separato successivo.
