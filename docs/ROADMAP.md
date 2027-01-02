# Moto Chat GPS — Roadmap operativa

## RC6 · compatibilità online (02/01/2027)

- [x] RC5 solo online: navigazione/indirizzi/tappe/skip/corridoio riferiti positivi; 13/13 routing online, 7/7 ricalcoli, 1.254/1.254 snapshot, zero stale. Tre lacune riprodotte e identificate (libera senza tile, POI indice mancante, SpeedPack assente).
- [x] RC6: fallback Photon per categoria/raggio esatti in assenza di indice, area libera esplicita da fermo con lease e limiti OFM, stop alle eccezioni ricorrenti per SpeedPack assente. 11/11 JVM host e 9/9 shell; non build/telefono/CI.
- [ ] [Collaudo RC6](RC6_COLLAUDO.md): ripristinare isolamento RC5 prima dell'aggiornamento; APK standard RC6 + firmware RC5 già flashato, isolare nuovamente; POI voce, libera zona vuota e download, cancellazione/ripresa rete da fermo, zero FREE_SPEEDPACK_ERROR in assenza pack, strada breve, arrivo e ripristino, controllo offline e MN13 separati.
- [ ] Soste intelligenti temporali con garanzia deviazione ed Explorer/RoadDNA senza indici: limiti attuali da verificare separatamente. Release, stress radio/NLU, preferenze/anello, recovery componenti, sicurezza e audit finale restano aperti. Nessuna promozione o merge impliciti.

## RC5 consolidata (31/12/2026)

- [x] Audit preliminare Motolab: merge virtuale esatto, V4/MN13 strada positive riferite, test hardware restanti e release non certificati. Secondo audit: correzioni mirate LVGL, display, Activity, BLE/sessione, pairing cifrato, DEM, delete lease e badge; native BLE golden PASS. JVM fixture aggiunte, da eseguire su PC utente.
- [ ] [Collaudo RC5](RC5_COLLAUDO.md): due build locali + release, pairing cifrato e riconnessione (incl. reboot), skip tappa, rotazione, radio PSRAM, switch NLU, preferenze, anello manuale, mappe recupero e breve strada. Primo pairing solo da fermo; no erase. Nessuna promozione/merge.
- [ ] Ownership fisica/MITM, recupero bond singolo su dispositivo, verifica permessi CCCD/risorse NimBLE; Just Works cifrato non è autenticazione del proprietario. Misurare high-water stack e consumo Coffee Pause; no aumento stack a priori. Offload, MN13 e C7 restano opt-in; niente refactoring strutturale durante gate.

- [x] RC5 debug/ESP32 build e flash, banco positivo e MN13 strada positivo secondo utente; ZIP 31/12: 450/450 snapshot, 110/110 Next, 13/13 audit, zero stale/disconnessioni in marcia, ricalcolo voluto. Arrivo effettivo non provato.
- [ ] **Gate solo online senza pack**: [procedura reversibile](RC5_COLLAUDO.md#gate-solo-online-senza-pacchetti) pronta, 9/9 fixture host; APK standard RC5, rete attiva, verifica assenza pacchetti, ricerca/POI e routing online, navigazione libera/guidata, ricalcolo, arrivo, perdita/ripresa rete da fermo, diagnostica e ripristino degli originali. Non equivale a MN13 Isola. PowerShell/ADB e prova reale ancora da validare.

## Consolidamento pre-merge — RC (27/12/2026)

- [x] RC1: P1-01 PSRAM radio RAII; P1-02 lifetime ONNX operativo; P1-04 lease download/import/purge e check cancellazione OFM. Test host specifici 500 casi C++ e 7 JVM, non build dispositivo.
- [x] RC2: codice P1-03/05/06 e correzione candidata P1-07 (28/28 test JVM host). Rotazione, ACK reale, badge V4/Next e avanzamento hint Explorer restano gate RC4; nessuna promozione Explorer C7.
- [x] RC3: P2-01/02/03/04/05/06/08/09 + copertura CI futura P2-17 e completamento marker P1-07 per anello con POI. Host 19/19 JVM, 14/14 Python, MN07 wire e fixture MN11 PASS; CI/Gradle/hardware non eseguiti. P2 residui sotto, non promozioni.
- [ ] RC4: [preflight e piano collaudo](RC4_COLLAUDO.md) pronti (74 JVM host, 14 Python, BLE golden, 500 casi radio, MN07/MN11 PASS). Restano build/test Android debug/release e ESP32 standard dell’utente, collaudo da fermo e strada, gate separati Next/offload/shadow. Ripristinare MotoMap V4 prima di disattivare MN06 o installare APK senza MN06.
- [ ] RC5: audit Motolab sul pin finale, autorizzazione utente, merge in valhalla e CI consolidata. Nessuna promozione sperimentale implicita.

### Debito P2 rinviato / gate RC4–RC5

- [ ] P2-07/10/11: omonimi tappe, compromesso Breve/penalità, terminali async voce. Gate separato prima promozione C7.
- [ ] P2-12: watchdog GATT solo dopo collaudo stabile e test callback mancanti/tardivi.
- [ ] P2-13/14: diagnostica e UI a rotazione (dopo collaudo RC4).
- [ ] P2-15: RC1 guardie/lease; MotoPack non atomico, test esito parziale e ripristino prima merge.
- [ ] P2-16: offload accessibile opt-in, nessuna promozione; decisione separata su esposizione release.

## Shadow 1.5 · indirizzi diretti (27/12/2026)

- [x] C7 operativo e STT: accetta indirizzi con prefisso stradale anche senza verbo; civico e comune preservati; verifica qualificata senza preposizione.
- [x] Clarify distinto da errore motore; nuovi test lessicali e marker 1.5. Nessun training.
- [ ] Telefono: indirizzo diretto con civico/comune, via senza civico, corso/piazza, civico ambiguo, comando incompleto; verifica anteprima e ZIP.

## MN13 · sfalsamento Android/BLE (27/12/2026)

- [x] Prova MN12: ESP32 funzionante, 64/77 busy Android, 13/103 BLE; 14/14 audit esatti; 8/8 ricalcoli. Lacuna scena Android per scadenza spaziale.
- [x] Fase Android 60 ms, retry limitati 160 ms; BLE immediato. Lease, timeout e parità MN12 invariati. Nuovi campi diagnostici e test host.
- [x] ZIP 7 strada: 50/50 Android, 120/120 BLE, 21/21 audit, 4/4 ricalcoli; zero busy/timeout. V4 isolata.
- [ ] Conferma visiva utente e ripetizione dopo MN11.1.
- [ ] Se restano lacune, verificare gli intervalli reali e i tempi di ammissione prima di modificare raggio/cadenza. Nessun merge automatico.

## Shadow 1.4 · Explorer con meteo (26/12/2026)

- [x] Anello libero C7 con meteo via Explorer senza tappe DNA imposte; direzione esplicita o quattro settori, budget routing invariato.
- [x] Confronto finalisti su campioni reali agli ETA; dati incompleti non classificati favorevoli, avviso per opzione.
- [ ] Gradle e telefono: anello meteo libero, verso est/ovest, assenza rete, anello normale e vincolato, ZIP marker 1.4.
- [ ] BERTino Mini M1 dopo collaudo; nessuna promozione C10.6.2.

## Shadow 1.3 · ordine naturale e tappe adiacenti (26/12/2026)

- [x] Accettare durata/distanza prima o dopo direzione cardinale.
- [x] Segmentare solo tappe anelli espliciti con partizione univoca secondo Photon; interi nomi composti preservati, lookup limitati e shadow senza I/O.
- [ ] Verifica Android: Dogliani Murazzano e Montezemolo, entrambe le forme direzionali, Bastia Mondovì, Ceriale. ZIP marker 1.3.
- [ ] BERTino Mini M1 dopo collaudo; non promuovere C10.6.2.

## Shadow 1.2 · anelli vincolati e direzioni (26/12/2026)

- [x] Shadow 1.1: 22 completati, 7 astensioni, nessun errore/disattivazione; 15 confronti hybrid pari, nessun lift dimostrato.
- [x] Anello con una tappa: alternative sintetiche limitate dopo mismatch esatto, tappa obbligatoria invariata; con grafo locale retry offline.
- [x] Direzioni cardinali semplici C7 → mapper → Explorer; marker 1.2 e confronto orientamento.
- [ ] Gradle su PC e test utente: anello costiero (Ceriale), anelli direzionali, ripetizioni, POI; esportare ZIP. Non promuovere C10.6.2.
- [ ] BERTino Mini M1: holdout congelato, corpus essenziale e confronto indipendente prima di ogni promozione.

## Shadow 1.1 · correzioni prova reale (26/12/2026)

- [x] Analizzato ZIP Shadow 1: 41 CRF, 24 hybrid, 2 errori/15 successivi senza neurale. Rifiuto semantico separato da guasto.
- [x] C7 loop senza quantità, waypoint conservati; Explorer per anello libero C7 con preferenze conservate e orientamento variato per richieste successive.
- [x] Centro POI esatto riusato quando disponibile, destinazione solo servizio selezionato, conferma bloccata senza POI. Nuovo log AI_POI_RESULT.
- [x] 128 regressioni C6/C7/B2; 448 replay audit C10.6.2; catalogo/lift invariati; smoke abstain->successo JVM.
- [ ] Build/test Android locale: due nuovi test routing più suite; collaudo da fermo (POI vicino/a, loop libero ripetuto e con tappe, rifiuto neurale seguito da richiesta valida). Comparare revisioni separatamente.
- [ ] BERTino-mini: definire corpus essenziale e holdout congelato; autorizzare training solo dopo piano e controllo dati. Nessuna promozione automatica.

## Shadow 1 · C10.6.2 (26/12/2026)

- [x] GO Motolab per sola osservazione, non attivazione operativa; candidato JVM mantenuto, contatore GPS/centro legacy.
- [x] Adapter debug OFF per default, release inerte, C7 unico operativo durante la prova. Confronto typed in memoria, nessuna ricerca aggiuntiva, coda comandi assente.
- [x] Regressione catalogo/lift C10.6.2 e cinque test semantici host; istruzioni §9.
- [x] Build e prova Android utente da fermo con HYBRID; 41 campioni CRF e 24 accoppiati. OFF/CRF separati non provati sul telefono.
- [ ] Analisi indipendente della latenza cold/warm, PSS, divergenze, conflitti GPS, unresolved e cancellazioni. Confrontare CRF/ibrido sullo stesso input.
- [ ] Solo dopo prova da fermo positiva: breve prova stradale monitorando fluidità, BLE, standby, MN12. Nessuna promozione automatica.

## MN12 · recupero lettore Next del 26/12/2026

- [x] Timeout e busy recuperabili; lettore esclusivo fino al termine effettivo, nessuna coda o cancellazione JNI. Riutilizzo limitato alla stessa finestra fresca.
- [x] Audit diretto preservato anche a fine tardiva e blocco su discordanza/errore reale. Log per correlare richiesta e fine tardiva. Test JVM host.
- [x] Prova MN12 del 27/12 con V4 isolata: BLE OK e ricalcoli OK, Android con lacuna strade; diagnosi contesa e correzione MN13 sopra.
- [ ] Verificare che un blocco reale o un JNI che non termina richiedano ancora intervento manuale e che Ripristina conservi i pacchetti. Nessuna rimozione definitiva di V4.

## Ricerca vocale C9

- [x] C9.2 codice e JVM. Asfalto esplicito, integrità STT, posizione reale, contesto e tappe multiple.
- [ ] C9.2 telefono. Provare Rapido con e senza asfalto, ricalcolo, sosta HALF con due tappe, assenza fix, pausa e interruzione rete.
- [x] C9.3 codice e JVM. Normalizzazione, civici, profili, messaggi di chiarimento. C8 159/163.
- [ ] C9.3 telefono. Verificare §9 e discutere i quattro scarti C8 prima di cambiare le regole.
- [x] C9.3.1 Pernottamenti Photon e soste turistiche Road DNA, test JVM.
- [ ] Collaudare indice hotel e Tourist sul telefono, controllare punto stradale e deviazioni.
- [x] C9.4 codice e JVM. Margini differenziati, memoria, ampliamento ricerca, alternative STT, omonimi ed errori persistenti.
- [ ] C9.4 telefono. Provare §9, tempi di ricerca e correttezza degli accessi.
- [x] C9.4.1 Corridoio SQLite, ampliamento oltre i primi risultati e tetto globale delle verifiche.
- [ ] C9.4.1 Telefono. Provare due hotel, percorso lungo e POI turistici. Misurare tempi e memoria.
- [x] C9.4.2 Ricerca turistica diretta C7, Geoapify e OpenTripMap facoltativo. Ripristinati i tre esempi della schermata test.
- [ ] C9.4.2 Telefono. Savona e Genova offline e con le API, accessi, omonimi, GPS e anteprima meteo. Verificare la parità funzionale con V7.2 per famiglia prima della rimozione.
- [ ] C9.5 Dettatura locale e latenza. C9.6 Photon e passi alpini.
- [ ] C9.7 Valutare rimozione BERTino solo dopo confronto e collaudo.

## MN11.1 · copertura Next e cache OpenFreeMap

- [x] Campionamento reale Next all'avvio da anteprima, su IO; esito positivo evita il download anche con V4 isolata. Distinguere mancante/ignoto; download esplicito per V4 soltanto.
- [x] Raggruppare le tile z14 in «Cache stradale OpenFreeMap» con numero, spazio ed elenco espandibile.
- [x] Cestino singolo, svuotamento con conferma, feedback parziale e protezioni su operazioni concorrenti e nomi/link; host test.
- [ ] Gradle e Samsung: percorso corto coperto, percorso lungo/lettore non pronto (incerto), strada mancante, eliminazione singola e svuotamento con pacchetti attivi/isolati, verifica blocchi UI e conteggio. Verificare visivamente anche MN13.
- [ ] La prova è campionata, non certificazione totale del corridoio; eventuale integrazione OFM come fallback Next richiede decisione separata.

## MN11 · prova senza pacchetti attivi del 25/12/2026

- [x] Audit residui V4, esclusione reversibile, verifica conflitti su host e misure dei tempi di coda.
- [ ] Verificare su Samsung Isola, anteprima, navigazione libera e guidata, rotatorie, limiti, ricalcolo, arrivo e Ripristina.
- [ ] Prima di ridurre il MotoPack aggiornare generatore, validatori, installazione unificata, copertura OpenFreeMap e testi UI. Verificare installazione pulita con TAR e delta compatibili.

## MN10 · contesto autonomo del 24/12/2026

- [x] Servire android e ble_context con Next dalla prima richiesta valida, senza letture comparative né ripiego automatico su V4. Conservare audit diretto, controllo geometrico e ripristino manuale.
- [x] Verificare su JVM il percorso autonomo e gli errori con lettore simulato.
- [ ] Provare da fermo lo stato e la presenza delle strade su entrambi i dispositivi. Verificare il ripristino manuale V4 e il ritorno a Next dopo riavvio.
- [x] Ripetere il giro con V4 installata, confrontare latenze, ricalcoli, rotatorie e limiti. Escludere soste e post-arrivo dagli FPS. Verificare assenza di legacy_ms, qualification, cache_parity e timeout.
- [ ] Valutare la rimozione fisica di V4 solo dopo aver verificato separatamente gli altri usi del pacchetto.

## MN09b · geometrie coincidenti del 23/12/2026

- [x] Escludere dal disegno i segmenti nulli conservando gli ID, le diramazioni e il confronto integrale con lettura diretta e V4.
- [x] Verificare su JVM il caso sintetico con 3595 chiavi, gli anelli, le differenze di identità e il ripiego su V4.
- [x] MN09b, dieci richieste con un segmento nullo e parità confermata alla richiesta 143. Nessun blocco.
- [ ] Analizzare separatamente i tempi V4 degli audit che superano 800 ms.

## MN09a.1 · continuità GPS del 22/12/2026

- [x] Verificare nello ZIP da fermo la presenza delle due sessioni MN09a.
- [x] Riutilizzare i listener attivi, riprovare solo le registrazioni fallite e tracciare il ciclo di vita Android.
- [x] Samsung da fermo, 14 rotazioni con riuso dei listener e intervallo massimo tra fix di 1,10 s durante le rotazioni.
- [x] Due rotazioni su strada e ricalcolo in 52 ms senza GPS scaduto nei campioni del 23/12.
- [ ] Verificare separatamente l’avviso con segnale realmente scaduto.

## MN09a · diagnostica del 22/12/2026

- [x] Conservare fase, stack limitato e dati geometrici disponibili su errore, misurando anche la lettura V4.
- [x] Includere entrambe le sessioni disponibili nello ZIP completo debug e isolare il replay GPS.
- [x] ZIP del 23/12 verificato, sessione precedente distinta da quella su strada.
- [x] Eccezione localizzata nella ricostruzione di un segmento nullo. Fallback V4 osservato.

## Android · consolidamento debug-gemini del 21/12/2026

- [x] Integrare Home compatta, C7b.6.5, MN08c e MN09 nel flusso `moto-android debug-gemini -Mn06`.
- [x] Verificare su telefono le frasi C7b.6.5 anche cambiando località (prova utente sul pacchetto).
- [x] Ripetere i replay JVM e conservare C8 congelato. Nessun addestramento.
- [ ] Verificare la prima installazione dal branch e il suffisso MN09-C7b6.5.
- [ ] Testare MN09 su strada con V4 disponibile. Controllare entrambe le sorgenti, parità, latenza e cause dei fallback, rotatorie, limiti e ricalcoli. Separare soste e tratto successivo all'arrivo.
- [ ] Verificare la Home nei due orientamenti e il lampo sul telefono durante rotazione o ricalcolo.
- [ ] Raccogliere eventuali anomalie C7 nell'uso quotidiano prima di ampliare la grammatica.

## Branch `debug-gemini` — audit statico, fix e collaudo (20/12/2026)

- [x] Fix MotoMap Next (**A6, M1, M3, B7, B10**): bounds/validazione e preflight
  riordinato in `Mn08Shadow.kt`; parsing v4 strict + dedup unificata + lettura
  ZIP limitata in `HybridMapRepository.kt`; anti-duplicati e fallback basename
  in `MotomapPackImporter.kt`.
- [x] Fix Build/CI/JNI (**A1, A2, A3, A4**): MN06 opt-in (`-PmotoMn06Enabled=true`
  e `-Mn06` in `moto-android.ps1`), dipendenze allineate al POM Valhalla Next,
  filtro CI `motomap_next` senza auto-push CI, rimozione
  `moto_ble_protocol_bridge.cpp` (`5e5210fa`).
- [x] Fix runtime Android/ESP32 (**M2, M4, M7, M8, M9 parz., M10 parz., B2 parz., B5**):
  `LocationForegroundService.kt`, cache ONNX in `MotoNluEngine.kt`,
  `C7SpeechHypotheses.kt`, `C7AndroidBridge.kt`, `C7Parser.kt`,
  `RenderTxPolicy.kt`, `moto_render_scene_bridge.cpp`,
  `FullNavigationOffload.kt`, `ble_nav_transport_nimble.h/.cpp`,
  `motion_heading_sensor.cpp`, `signal_wifi.cpp`.
- [x] Verifiche Android da fermo (`e48c94d2`): build `debug`/`release` OK,
  `C7*` OK (128 frozen replay), BLE e navigazione OK, `mn08-shadow.jsonl` con
  parità 100% (`only_legacy=0`, `only_next=0`, `legacy_invalid=0`,
  `direct_exact=true`, `dropped_invalid=0`, hit `0,77–2,61 ms`).
- [ ] **Test su strada** `debug-gemini -Mn06`: verificare campioni in movimento
  (`incremental` / `adaptive_refill`), `dropped_busy`, `dropped_invalid`,
  latenza/RAM di `MotoNluEngine` e nessuna regressione C7b.4/V7.2.
- [x] Radio Wi-Fi ESP32-S3 (`signal_wifi.cpp`, `d74edeb`): testata e funzionante.
- [ ] **Build e test ESP32-S3 navigazione** su `debug-gemini` (`ble_nav_transport_nimble`, `motion_heading_sensor`) e verifica rapida APK `release`.
- [ ] Backlog residuo (interventi separati): **M5** (`MotoBLEManager.kt` con
  test mirati di riconnessione), **M6** (`payload.size <= 0xFFFF` in
  `MotoBLEProtocolCodec.kt`), **A5** (sicurezza/MITM BLE NimBLE), **B4**
  (cleartext/backup Android), **B3** (doc WGS84 vs `gcj02`), **B6** (test
  hardware pulsante `PWR`), **B1** (benchmark container `mn06.cpp`), **B8**
  (benchmark/estrazione `validate_render_scene()`), **B2** (timeout ACK).
- Esclusi: **B9** (OTA/`partitions.csv`) e scomposizione file monolitici.
20 dicembre 2026 · **Stabile:** `valhalla` (`38232c7`) · **Sviluppo attivo:** `motomap-next` · **Riferimento prospettiva storico:** `3b6afef`.

Attività aperte, non diario dei commit. Stato implementato e verifiche in [PROJECT_STATE.md](../PROJECT_STATE.md), procedure in [MANUALE_OPERATIVO.md](MANUALE_OPERATIVO.md). Versione precedente in [archivio 30/11](archive/ROADMAP_2026-11-30.md). Le priorità proposte non autorizzano nuovi sviluppi o merge; implementato non equivale a collaudo integrale.

## APK Android unificato — MN08a + C7b.4 (19/12/2026)

- [x] Port selettivo C7b.3 e dipendenze SI4, asset V7.2 invariati,
  hook MN08 e ordine BLE preservati; tag versione nell'APK.
- [x] Verifiche host: 128 decisioni congelate, 67 contratti/priority,
  8 SQL sintetici; test Gradle importati senza esecuzione Android qui.
- [ ] `moto-android motomap-next`: unica build locale, Info versione,
  V7.2 e C7, profilo memoria Rapido/Breve/Touring, soste caffè/ristoro/
  benzina, rimozione sosta, modifica itinerario attivo e annullamento.
- [x] C7b.4: alternative autentiche STT, POI vicino a riferimento, 26 check JVM nuovi e 128 replay invariati.
- [ ] Verifica STT reale, ricerca POI e nessuna regressione V7.2.
- [ ] MN08 default ON debug ARM64; verifica opt-out con marker disabled,
  preflight, entrambi source, benchmark/replay e ricalcolo concorrente.
- [x] Manutenzione: rimozione quattro warning sorgente (AGP/Kotlin), semantica invariata; verifica compilazione Android ancora da fare.
- [ ] Pulizia Git autorizzata il 20/12: conservare `valhalla` e `motomap-next`; creare e verificare tag di archivio per i rami storici prima della loro rimozione. Vedi Project State.
- Nessun merge in valhalla, promozione, nuovo training o CI; mantenere rollback C7b.2/C7b.3 e MN08a precedente.

## MotoMap Next — MN05c/MN06 laboratorio (18/12/2026)

- [x] MN05c Italia V7: 4.106.642 way verificate (report utente), 2.024.101 sostitutive, SQLite 719,3 MiB; troppo grande per il formato finale, riferimento conservativo.
- [x] MN06 debug: wrapper ARM64 integrato, grid SQLite standard. Samsung (report utente) 12/12 oracle, 240 ripetizioni esatte, 15.560 segmenti sommati, zero differenze V4. Delta 635,7 MiB, prima query più rapida ma warm p95 Next peggiore in tutte le finestre; nessuna prova live.
- [x] MN05d: conversione nazionale e benchmark Samsung, 330,0 MiB (-48,1% dal grid), 12/12 oracle, 240 ripetizioni, zero differenze v4. Warm p95 mediana relativa +1,2%, Sestriere 1500 +17,8% da ripetere. No live.
- [x] MN07a: Samsung (report utente), 12/12 oracle/raw, 240/240 coppie esatte, binario più rapido 227/240, -19,6% mediana p95 relativo, -35,3% byte wire. Nessuna prova live.
- [x] MN07b/c: collaudato sul Samsung, 12/12 oracle/raw, 240/240 coppie; Cuneo 1500 -56,3%, denso 1500 -54,6% p95 nello stesso A/B.
- [x] MN07d: Samsung 480/480 esatte, 388 hit, -69,4% totale, -86% byte; p95 peggiore in 11/12 finestre. Ottimizzare refill prima di MN08.
- [x] MN07d.1: Samsung 480/480 triple e 12/12 oracle/raw; p95 globale 20,148/15,765/11,387 ms (integrale/strisce/adattivo), 41/44 multi-striscia più rapidi; 92 query native vs 152/480.
- [ ] MN08a: shadow debug default ON con opt-out su finestre live Android/BLE; v4 resta autorità. Test host OK; APK, banco, misure OFF/ON e ricalcolo concorrente da verificare. Nessuna sostituzione prima del gate.
- [ ] Dopo verifica statica: replay, rotonde, layer, SpeedPack/limiti, ricalcolo concorrente, copertura e fallback prima di collegare alle scene live. MapLibre successivo. [Procedura](MOTOMAP_NEXT.md).

## P0 — Android render offload: collaudo D e fase E (priorità corrente)

Stato dettagliato, riferimenti commit e scenari di prova in [PROJECT_STATE.md](../PROJECT_STATE.md#priorità-corrente--android-render-offload-e-autonomia-esp32-08122026) e [ANDROID_RENDER_OFFLOAD.md](ANDROID_RENDER_OFFLOAD.md). Caselle di implementazione non implicano collaudo.

- [x] A/B/C: JNI headless, feed GPS locale, navigazione autonoma Android, percorso completo, UI adattiva.
- [x] D0: dialoghi centrati, pannello Opzioni percorso, tastiera Tappe. Utente conferma secondo fix dialoghi su Samsung.
- [x] D1: interpolazione posizione/heading 160 ms, reset >55 m.
- [x] D2: viewport indipendente e geometrie originali MotoMap, cache ±1,5 km, indice 64 segmenti.
- [x] D2.5: proiezione/clipping C++ condivisi. Utente conferma tre verdi prima di D3/D4; non verificato run ID.
- [x] D3/D4: zoom 1–4× stateful e 2.5D Android 200%/250%/2D, rotta fino a 6 km nella query, niente edifici/flatten. Commit `6aa731a`, implementato non collaudato.
- [ ] Build/test D3/D4 e verifica locale Android (`moto-android motomap-next`), tre job effettivi al gate finale. Verificare Canvas 2.5D, zoom e allineamento in entrambe le orientazioni; stessa rotta con/ senza BLE. Non cambiare firmware per il primo confronto se non necessario.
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

## Firmware ESP32 — aggiornamenti rinviati (21/12/2026)

Da riprendere più avanti, un aggiornamento alla volta. Mantenere invariati clock, buffer audio e parametri di rendering durante il confronto.

- [x] **FW01 · Radio, 22/12/2026.** Fissare [ESP Audio Codec 2.7.0](https://components.espressif.com/components/espressif/esp_audio_codec/changelog) nel manifest di debug-gemini per le correzioni MP3 sui pacchetti corti. YAML verificato.
- [ ] **FW01 · Collaudo.** Verificare versione risolta e build ESP32. Confrontare 2.6.2 e 2.7.0 per 30 minuti ciascuna a banco secondo il manuale, sezione 11. Verificare errori, underrun, heap interno, blocco libero massimo, PSRAM e riconnessione BLE al ritorno in modalità GPS.
- [x] **FW01.1 · Ripresa radio.** Dopo il mancato ripristino osservato su FW01, gestire perdita rete e riapertura dello stream con attese progressive, annullamento e test su host.
- [ ] **FW01.1 · Banco.** Provare sul dispositivo ripristino dopo 30 e 90 s, stop, cambio stazione e volume durante l'attesa, rientro GPS/BLE. Verificare memoria, errori MP3 e tempi di ripresa prima di FW02.
- [ ] **FW02 · Wi-Fi, priorità media.** Verificare la versione ESP-IDF effettiva di launcher, build e configurazione generata. Provare [5.5.7](https://github.com/espressif/esp-idf/releases/tag/v5.5.7) nella serie 5.5.x e confrontare disconnessioni e ripresa dello streaming a parità di codec.
- [ ] **FW03 · Grafica, priorità bassa.** Verificare l’uso dei font binari e la configurazione di GIF, MEMFS e caricamento in RAM. Valutare [LVGL 9.6.1](https://github.com/lvgl/lvgl/releases/tag/v9.6.1) aggiornando insieme il sottomodulo condiviso e il manifest. Verificare il simulatore Web e confrontare fluidità, memoria e resa grafica su ESP32.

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
moto-esp32 motomap-next COM4 -RenderShadow -ReplayProtected -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa (1)(3).zip" -ReplayMode Standard
```
Same TE OFF, 240 MHz, automatic bench and 320-row buffers as prior A/B. Compare previous parity (34.37 FPS, 4356 us, 4676/4676 parity) and ReplayOnly (34.50 FPS, 3408 us, 4815/4815 visible). Repeat full parity on same commit if controlled comparison needed. For road use restore normal firmware without ReplayProtected/ReplayOnly/BenchScene Replay. Android unchanged in 5g. Next step after bench evidence: design live proof and safe fallback with explicit provenance and marker/alert qualification; no autonomous road mode yet.


**E-INT2c.5g.2 — protected handoff diagnostics (14/12/2026).** First 5g hardware replay (Standard, fixture efd844b7…, 240 MHz, TE OFF, 320 rows) delivered 606/606 events, 4702 applied guided iterations: 3677 fast (78.20%), 495 audit_ok (10.53%), 530 late fallback (11.27%), no other fallback categories. 34.41 FPS, 3673 us projection avg, 39.17 Hz, minimum internal heap 41128 bytes, zero lock/TE timeouts. Audit samples matched, not proof for every intermediate frame or real BLE. A 291.6 ms display interval recurred around replay 100 s; cause not established.

5g.2 keeps all handoff guards and the 500 ms audit interval; every rejected candidate still revokes qualification. Separate first-failure reason counters use live parity numbering: state lock, invalid navigation, route identity/content, anchor, map revision/geometry, pending navigation, cache invalid, scene/camera replacement, clock or expiry. On a rejected AuditMatch frame, the full legacy projection already exists in the presenter for the same captured snapshot; reuse it under the acquired display lock. Fast rejection still unlocks, projects full legacy without a second zoom update and reacquires. No retry loop or guard relaxation. Added tests for reason ordering, expiration/clock status and retained legacy state. Live road mode unchanged.

REPLAY_PROTECTED_HANDOFF and REPLAY_PROTECTED_HANDOFF_DONE report cumulative late_fast, late_audit, each first-failure count (sum = applied late; failed relocks excluded), relock_timeout (attempts), first_wait_max_us, late_wait_max_us, relock_wait_max_us, reproject_total_us (applied fast late fallback only). Late audit reuses existing legacy without additional projection/relock. Periodic logs every ~2 s allow time-window correlation with DISPLAY_CADENCE; no cause asserted for the isolated long interval. BENCH_NAV and NAV_EXP lock accounting exclude added fallback projection; timings are wall durations, not pure CPU. No Android or launcher changes. No builds/tests executed by connector. Repeat same command and same replay before any live autonomous implementation:
```powershell
moto-esp32 motomap-next COM4 -RenderShadow -ReplayProtected -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa (1)(3).zip" -ReplayMode Standard
```
Keep TE OFF, automatic benchmark ON, 240 MHz, BLE disconnected during replay. Compare both DONE lines, BENCH_DISPLAY/NAV/HEAP and REPLAY_DONE. Continue to require actual live provenance and fallback qualification before road autonomy.


**E-INT2c.5g.3 — LiveProtected, experimental (14/12/2026).** 5g.2 completed Standard and two Full hardware replays (24m29s combined Full, all 7639 events consumed, zero audit mismatches and LVGL timeouts). These results do not prove live BLE provenance or every unaudited pose.

LiveProtected is an explicit separate firmware opt-in, OFF by default, incompatible with private replay builds and disabled during automatic benchmarks. Android still uses its existing Offload Parity toggle to enable the negotiated bit20 stream (bit21 reuse when supported); no new capability or UI setting. Regular firmware built without LiveProtected retains full parity. Boot marker LIVE_PROTECTED_BUILD confirms the experimental image. Turning the stream off or disconnecting restores legacy. No ESP perspective, clocks, IMU, route prediction, LVGL, BLE write policy or freshness changes.

Live protection checks the real independently received legacy MapScene basis, ordered E6 route and road vertices quantized to Q3, span layout, route identity, immutable scene pointer, connection, route/map serials, predicted pose and valid camera. It explicitly rejects markers/alerts on either side. An additional conservative numerical envelope estimates point/centre quantization, latitude scale change, scale and heading quantization and anchor error, with FP reserve; rejects estimated error >=0.49px. This is a conservative engineering guard, not a formal numerical proof, nor proof of geographic coverage beyond the legacy windows. Each new qualification (scene, connection, content, map/basis or zoom mode) requires full independent pixel audit; repeat within 500ms, including final deadline at handoff. Fast path calls the protected local projection API, restores legacy metadata/HUD, and keeps all existing final state/cache guards. Late failed audit reuses legacy; late failed fast projects legacy outside display mutex and reacquires. No blank map fallback. The capture-to-publication scheduling semantics remain those of live parity; not a new atomic navigation/display transaction. A mismatch revokes qualification.

New BASE numeric events 23 fast_applied,audit_applied,fallback_total,late_fallback,audit_mismatch; 24 no_view,geometry,unsupported_marker_or_alert,envelope,projection (per window). Event19 counts rejected live handoffs only, reason10 audit deadline; event20 sampled camera ages. Live autonomous frames are not counted as pixel parity via event13. Export logs with updated Android decoder. Native and Android regression cases added; no build/CI run by connector.

Initial **stationary bench only** with real phone BLE, no riding until reviewed: reinstall launcher from motomap-next, open a new PowerShell, build Android and ESP32:
```powershell
moto-android motomap-next
moto-esp32 motomap-next COM4 -RenderShadow -LiveProtected
```
TE OFF, 240MHz, automatic benchmark OFF, Android Offload Parity ON (stream switch), BASE + full capture. Test navigation start, route updates, reroute, stopping navigation, BLE disconnect/reconnect, toggle stream off/on; test alert/waypoint fallback if legitimately observable, otherwise leave pending. Compare events23/24, 19/20, queue age, FPS, heap; expect conservative envelope to reduce fast availability versus replay. Restore regular parity firmware via same command without -LiveProtected. No road authorization from replay or first build. valhalla unchanged.

**E-INT2c.5g.5 — overlay ibridi LiveProtected (17/12/2026).** Superato collaudo 5g.4 secondo utente; offload 41,75%, 0 mismatch tra 2.037 audit e 12,54% fallback marker/alert. Nuova qualifica verifica ad ogni frame marker E6/Q3 ordinati e avviso corrispondente; proiezione esatta legacy per marker, alert e rotta quando l'alert è attivo (lo snap dipende dai pixel della rotta). Offload strade di contesto; rotta locale se non c'è alert. Audit integrale e envelope invariati, extent include overlay; mismatch o race sul contenuto/distanza oppure alert scaduto (>=2500 ms secondo guardia legacy) causano fallback. Protocollo, Android e clock invariati. Contatori 23/24/19 invariati: 24 unsupported ora conta mancata qualificazione, non semplice presenza; reason3 include race/alert scaduto. Nessuna stima garantita di recupero FPS/autonomia.

Nuova prova: mantenere APK 5g.4, compilare/flashare solo ESP32 con:
```powershell
moto-esp32 motomap-next COM4 -RenderShadow -LiveProtected
```
TE OFF, 240 MHz, bench automatico OFF, Offload Parity ON e BASE + export completo. A banco verificare avvio, tappe e destinazione, comparsa/aggiornamento/scomparsa avviso, rotta coincidente, nessun marker fantasma in ricalcolo, stop, toggle/disconnessione. Solo dopo esito positivo ripetere percorso confrontabile; controllare 23/24, 19/20 e assenza di mismatch (non confondere fast con audit), FPS minimi e heap. Se avvisi/tappe non osservati, collaudo relativo resta pendente. Nessun replay sintetico sostituisce la verifica BLE reale. Ripristino: stesso comando senza `-LiveProtected`. Build ESP-IDF, flash e collaudo nuovi non eseguiti.

