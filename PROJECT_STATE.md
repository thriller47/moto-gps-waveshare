# Moto Chat GPS — stato operativo del progetto

### Valhalla Next — integrazione Street-name hint — 04/12/2026
Utente conferma build Android con test unitari, SHA256 esatti delle due .so nell'APK, audit ELF 10/10 (zero LOAD invalidi), zipalign 16 KiB e collaudo Samsung senza hint «tutto perfetto». Nessun benchmark comparativo. Integrati metadato canonico Photon limitato a street/house, persistenza opzionale nei tour, hint solo con build Next offline (100 m/0,6), origin GPS esclusa, retry selettivo su original_index, verifica match/score e shape reale, retry senza hint per errore nativo, massimo due tentativi per chiamata. Guardie esistenti 300 m/traghetti applicate a ogni risposta; rifiuto retry non confermato. Snap hint entro 100 m, continuità tappa arrivo/partenza entro 10 m. Coordinate originali immutate; per hint validi solo target GPS di raggiungimento e marker BLE seguono endpoint verificato, soglie arrivo 40 m/tappa 60 m invariate. Gestione preview/avvio, Explorer, ricalcolo/skip e tour; scarto ricalcolo se indice tappa cambiato. Nessuna modifica al motore ufficiale, server online, ranking Photon, BERTino, MotoPack o firmware. Test JVM aggiunti, NON eseguiti; build locale unica da fare con opt-in, audit e prova su dispositivo, nessuna CI né merge.

### Valhalla Next — 04/12/2026
Branch sperimentale separato da valhalla `33c2d8a`; display-adapter08 resta indipendente. Photon abbreviazioni accantonate dall'utente, nessun cambio Photon/BERTino/Road DNA/MotoPack/ESP32.
- WSL: Valhalla `abbd278e78696df3ddb40388db770369ba7d7d19` (versione stampata 3.9.3). Grafo Italia V6 originale, TAR 1.802.874.880 byte, 1580 tile. Auto Cuneo→Mondovì 27,164 km/1652,491 s; moto curve 3 28,131 km/2077,769 s. Warning traffic.tar atteso senza traffico live.
- Locate A/B/C/D: 8/8 Cuneo/Mondovì; Cuneo Nizza 0,2 m→Giolitti 12,5 m; Mondovì Statuto 6,2 m→Einaudi 58,6 m, match 1.0; nome inesistente match false/0.059, stesso way originale. Route A/B/D stessa shape hash 1ea23260ca57496a, snap 6,22 m; C/E (Einaudi/Einauidi) 28,408 km, hash 63cbbcb99893cb89, snap 58,57 m, score 1.0/0.764. Tutti cinque senza traghetti e sotto 300 m. Il nome errato rimane nell'istruzione di arrivo anche quando match false: ricalcolare senza hint rifiutato.
- Anello due tratte raggio 100 m: A 56,298 km, B entrambi match 56,647 km, C tappa errata+arrivo valido 56,312 km, D rimozione selettiva stesso 56,312 km e istruzione corretta. Nessuna prova esaustiva del grafo o accesso reale, hint sintetici. Proposta 100 m/0,6, non soglia definitiva, mantenere tutte le protezioni.
- Utente ha compilato wrapper 0.6.6 con NDK Linux r29 29.0.14206865, vcpkg/baseline 9eec002df1cd109f8f104cd966a763daf9751489 (2026.10.16), submodule motore abbd278e. ARM64 e x86_64: sette export JNI ciascuno, solo liblog/z/m/dl/c, tutti LOAD 0x4000, strip ARM64 da 130M a 7,7M. SHA256 strip ARM64 4dcb49f7c607919a19160925b6e5c0adb99764e9f7fbca02136f8e50ec07fb3c; x86_64 1a6cc12183a09183fb34c6295d2196fb5c7fc544d39d7832e3c8563bb0a7ff0e.
- Predisposto opt-in locale `motoValhallaNextRepo`: AAR ufficiale 0.6.6 con sostituzione delle sole due .so, POM dipendenze conservato sotto versione distinta, filtro ABI 64 bit solo nel pilot. Binari restano sul PC utente, non nel repo. Default ufficiale invariato; nessun pickFirst. Street hint NON ancora implementato. Preparazione AAR, Gradle, audit APK, test JNI e collaudo Android ancora da eseguire; nessuna CI né merge. Procedura in [docs/VALHALLA_NEXT.md](docs/VALHALLA_NEXT.md).

### Verifica finale prima del merge — 02/12/2026
Autorizzato merge dopo controllo CI finale. Confronto GitHub: test/offline-nlu avanti di 214 commit rispetto a valhalla (74db56fe6f92a66dc8df77a7e91cc9d69009aa50), nessuna divergenza prima del presente commit. CI PR verso valhalla: permesso pull-requests: read per rilevamento cambiamenti; profilo firmware TURN ASSIST ON e relativo controllo anche nelle PR verso il ramo stabile, per verificare la configurazione destinata al merge. Richiesti tutti e tre i job (Native, Android, ESP32) verdi sull'ultima revisione della PR prima di integrare. PR #80 aperta, mergeable=true. Il primo push CI (run 46933696751) ha saltato tutti i build per modifica solo workflow; corretto filtro per includere il workflow nei tre job e attivato TURN ASSIST anche sul push di test/offline-nlu. Build Android del bundle 4e17d161 confermata anche da API (run 46928632710, job android success). Nessun esperimento display introdotto in questa fase.

### Chiusura collaudo NLU e prossimo sviluppo — 02/12/2026
Utente conferma sul codice dell'ultimo commit `da27cb735bcb75703c530618429bfa61620431e0`: «corso francia a cuneo» perfetto, nessun errore. Correzione indirizzi quindi collaudata per il caso segnalato; BERTino V7.2 resta congelato. CI Android del bundle confermata dall'utente, ultimo run visibile via API ancora 46752639140 (codice precedente); build/test nativi e firmware con rimozione arco da verificare. Non avviata nuova CI né eseguito merge in questa sessione.
Dopo merge in valhalla, branch sperimentale separato per fluidità display: obiettivo **30 FPS stabili**, riferimento utente circa 24–25 FPS, preservare geometrie e 2D; nessun edificio o pseudo-3D. Test controllati da Android via BLE, una sola build per piattaforma: profili QSPI 30 MHz riferimento, 40 MHz primo esperimento, 60/80 MHz solo se precedenti stabili; verificare frequenza effettiva ottenuta. TE fine VBlank attuale oppure inizio VBlank anticipato (upstream PR #13). Matrice iniziale 30/40 MHz × due fronti, una variabile alla volta. QSPI al boot tramite driver (preferire riavvio controllato rispetto a riconfigurazione live); profilo sperimentale monouso, ritorno sicuro al riferimento in caso di riavvio anomalo, Android conserva navigazione; mantenere probe TE, riconoscimento polarità, timeout fail-open. Misurare FPS e frame-time, render/flush/TE/DMA, heap, errori GDMA, tearing visivo; benchmark ripetibile a moto ferma oltre a prova reale. Ricordare commit `85dd2555`: QSPI 30 MHz, 120 righe PSRAM e coda 10 introdotti per stabilizzare GDMA. Nessun codice sperimentale implementato ora.

### Rendering essenziale ESP32 — 02/12/2026
Utente esclude edifici e prospettiva pseudo-3D upstream; mantenere vista 2D, fluidità e leggibilità, studiare in futuro zoom più evidente sugli incroci complessi senza tagliare le alternative utili. PR upstream #13 già integrata in parte il 24/11 (d32e0ff e 72ce8d7): BLE, fusione IMU, RouteProgressMatcher Kotlin e sei replay visuali sintetici. Rimosso esclusivamente l'arco HUD di percentuale percorso (anche colore traffico associato); restano distanza all'arrivo, manovra, badge limite, tappe/autovelox, arco lifecycle e campo progresso del protocollo/telemetria. Evitate riscritture delle etichette HUD identiche (confronto stringa prima di lv_label_set_text); nessun cambio dei buffer, zoom, geometria, frequenze o predittore. Test nativo aggiunto: variazioni percentuale/traffico non cambiano frame, variazione distanza sì. Da compilare e verificare nel simulatore/ESP32; nessuna misura FPS, nessuna build/CI avviata. Primo intervento separato su test/offline-nlu prima del merge, non modifica il modello. Prossimo sviluppo rendering: benchmark ripetibili su scene dense e rotatorie, tempi rendering/presentazione, pixel trasferiti, heap, FPS e frame-time; confrontare clipping, dirty tiles e semplificazione già presenti prima di ulteriori cambiamenti.

### Bundle distribuito, validazione indirizzi e Info — 02/12/2026
Bundle V7.2 congelato pubblicato dall'utente in main assets, commit `4e17d161f95c716e8231da0f451c69a893196b2e`; verificata presenza modello 67.995.625 byte, manifest, vocabolario, fixture e licenza. Regola .gitattributes preserva byte LF e script confronta blob staged con file originali. Utente conferma CI Android verde su pubblicazione bundle; interrogazione Actions precedente non mostrava ancora quel run, ESP32/Native invariati e precedentemente verdi. Nessun download separato del modello.
Diagnostica utente: «portami in corso Francia a  cuneo» estrae DESTINATION «corso Francia a  cuneo», span normalizzato «corso francia a cuneo», mode confidence 0.9990892117882026; ricerca manuale OK, unico prompt fallito. Probabile causa: isValidAiPlace/HybridPlaceSearch.confident richiede tutti i token, inclusa preposizione assente nei dati restituiti. Aggiunto fallback condiviso resolveSinglePlace solo dopo assenza di risultati validi: prefisso stradale + ultima preposizione a/ad + località -> ricerca con virgola, verifica esatta strada/civico (se richiesto), località nei campi indirizzo e area (gestisce CAP online/offline), validazione originale ancora obbligatoria sul nuovo query; niente fuzzy fallback, no rimozione generica preposizioni, niente modifica all'intento originale. Si applica anche a tappe e località sosta. Conservativo: se i campi non confermano località esatta, fallisce ancora. Aggiunti test JVM con risultati simulati, non eseguiti. In Info aggiunta attribuzione BERTino MIT, link model card fissato e testo integrale asset leggibile offline. Pesi, STT, Photon e routing invariati. Nessuna build/CI avviata per queste modifiche, nessun merge. Verificare su dispositivo nuova build, indirizzi con/senza a/ad e civici, Info e licenza offline prima del merge.

### Collaudo NLU-only e preparazione distribuzione — 02/12/2026
Utente conferma collaudo positivo APK senza Gemma: buon STT/comandi, anelli con meteo, POI a destinazione e a metà strada OK; accetta limite «Corso Francia a Cuneo» (ricerca frase intera fallisce) rispetto a «Corso Francia Cuneo» (OK). Nessuna nuova regola o training. Spazio recuperato/effettiva cancellazione file legacy non quantificati. Come concordato, predisposta distribuzione del bundle V7.2 congelato in main assets (debug/release) con attribuzione MIT upstream dichiarata alla revisione fissata, SHA pin modello/vocab/fixture, script PowerShell per trasferire e stage dal clone Windows, verifica CI sorgenti e APK debug; export sperimentale ora fuori dagli asset. **Blocco: quattro file reali ancora presenti soltanto sul PC utente; non sono stati caricati dall'assistente.** Eseguire procedura README e push; CI deve rifiutare bundle incompleto. Nessuna build/CI avviata con questo commit, nessun merge. Non modificato runtime.

### Fine sessione — 01/12/2026
**Ramo di lavoro: test/offline-nlu.** GitHub Actions [run 46752639140](https://github.com/thriller47/moto-gps-waveshare/actions/runs/46752639140), commit `72b8870489e66d5c4dfec76be83fd2965e12f9ca`: Android, Native ed ESP32 tutti SUCCESS (verificato via GitHub; detect-changes saltato). I risultati si riferiscono al codice prima del presente aggiornamento esclusivamente documentale.
- BERTino V7.2 INT8 congelato (67.995.625 byte); collaudo del pilot con asset sul Samsung positivo anche offline, tempi percepiti brevissimi, indirizzi/tappe/anelli e servizi migliorati. Limite residuo accettato: alcune richieste implicite come «vorrei mangiare qualcosa»; usare una richiesta esplicita di ristorante. L'errore STT «cerca Nutella» al posto di «cerca un hotel» non giustifica una regola NLU.
- Migrazione definitiva a BERTino unico motore implementata e CI verde; eliminati Gemma/LiteRT-LM, downloader, fallback audio e generazione Copilot. Pulizia automatica dei soli due file Gemma legacy prevista al primo avvio, senza toccare dati di navigazione. Nessuna modifica ESP32 o merge in valhalla.
- **Ripresa domani:** dal PC Windows eseguire `moto-android test/offline-nlu`, mantenendo il bundle locale già esportato in `platforms/android/app/src/debug/assets/motonlu/` (manifest.json, model.onnx, vocab.json, fixtures.json). Nessun nuovo training/export necessario. Installare l'APK con aggiornamento in-place, non cancellare i dati dell'app. Verificare avvio, parità, comandi testuali/vocali anche in modalità aereo, ricerca POI diretta e soste vere, spazio effettivamente recuperato e conservazione mappe/impostazioni. L'APK CI non contiene il bundle locale: il collaudo del nuovo APK NLU-only sul Samsung è ancora da effettuare. Nessun merge prima di conferma utente.
- Nessuna nuova build/CI avviata per questo aggiornamento documentale.


### Chiusura pulizia NLU — 01/12/2026
Aggiornati manuale, README e design alla migrazione definitiva autorizzata; controllo presenza dei quattro asset obbligatori (manifest/model/vocab/fixtures) prima di dichiarare disponibilità. Verifica SHA e parità inferenza invariate. Niente pesi nel repo: mantenere asset debug locali. Sorgente revisionato in modo mirato; compilazione e test del nuovo APK, audit ELF e recupero effettivo spazio da verificare sul dispositivo. Nessun CI, merge o modifica ai rami stabili.

### Pulizia codice generativo — 01/12/2026
Completata eliminazione della selezione generativa RoadDNA L2, prompt/candidati testuali e note Copilot; selezione deterministica preserva esattamente il precedente ramo senza modello (primo candidato strada/turismo dopo ranking e meteo). Rimossi parser JSON generativo e riparazioni legacy, mantenuti DTO AiRouteIntent, categorie/sinonimi e utility pure condivise. STT non propone più fallback WAV; diagnostica solo CPU, nessun cambio parametri STT o modello. Test obsoleti specifici di generazione sostituiti da test delle funzioni condivise e selezione deterministica; restano i test NLU, routing e geocoding. Controllo sorgente mirato, non compilato. Migrazione e nuovo APK ancora da verificare sul Samsung. WorkManager conservato per cancellare eventuali download persistenti; non viene più creato alcun download del modello. Cache generica non eliminata indiscriminatamente.

### Pulizia definitiva modello precedente — 01/12/2026
Utente autorizza esplicitamente eliminazione definitiva senza rollback. Migrazione in avvio Android: annulla lavoro WorkManager persistente e cancella solo i file legacy gemma-4-E2B-it.litertlm e .tmp in externalFilesDir(models), marker di completamento solo dopo successo, riprova al prossimo avvio in caso di errore. Nessuna eliminazione ricorsiva, preserva mappe, impostazioni, asset BERTino e cache generica condivisa. Rimossi registrazione WAV e prompt Gemma, UI backend obsoleta, test di migrazione aggiunti e riferimento test al tipo eccezione eliminato corretto. STT Android invariato nei parametri e nelle ipotesi; comando testuale disponibile se STT fallisce. Nessuna build/CI, branch stabile invariato.

### BERTino unico motore — 01/12/2026
Utente: miglioramento marcato dopo f5dadbb, test indirizzi «via Venezia passando da via Ripe» OK, collaudo offline OK; STT ha trascritto «cerca un hotel» come «cerca Nutella», non errore NLU. «Vorrei mangiare qualcosa» ancora non affidabile, accettato dall'utente dato che la ricerca esplicita funziona. Utente autorizza rimozione Gemma esclusivamente da test/offline-nlu. Eliminati percorso runtime LiteRT-LM, generazione JSON/audio, Copilot generativo, download, selector GPU e fallback Gemma. Solo BERTino con asset debug invariati, stessa parità, stesso STT/mapper/Photon/Valhalla; RoadDNA deterministico e meteo compatto. Stato esplicito bundle mancante, nessun download alternativo. Annullato vecchio lavoro WorkManager all'avvio; i file scaricati preesistenti restano fino a rimozione esplicita per consentire rollback. Nessuna nuova build, audit ELF o CI eseguiti. Nessun merge. Compatibilità parser/DTO e test non legati al runtime conservati; asset release non distribuito. Prossima prova locale APK e modalità aereo.

### Ricerca diretta POI vs sosta intermedia — 01/12/2026
Utente: cercando un ristorante a Torino, Canicattì o Reggio Calabria l'app propone una sosta intermedia a metà strada. Verificato codice: AiRouteIntent.isIntermediatePoiStop diventa true con destinazione + POI + serviceAlongRoute/poiStopLocation/waypoint; effectivePoiStopLocation usa MIDPOINT in assenza di tappa/località. Raw output delle tre prove non disponibile: tag SERVICE_ALONG_ROUTE/MIDPOINT spuri sono causa plausibile. Estesa grammatica completa di ricerca diretta con località già estratta (ristorante, bar, caffè, hotel, fuel) e regola implicita precedente: singolo DESTINATION esatto in coda, modalità point, confidenza >=0.70, nessun altro tag incompatibile; rimuove solo SERVICE_ALONG_ROUTE/MIDPOINT spuri e aggiunge eventuale categoria mancante. Non modifica vere tappe, anelli, richieste con clausole, negazioni, preferenze diverse, luoghi o motore geocoding/POI. Test simulati per le tre città, categorie, vere soste e clausole extra aggiunti, non ancora compilati/eseguiti. Pesi invariati, nessuna CI/merge. Verifica Android necessaria.

### Ulteriori prove servizi prima di aggiornare — 01/12/2026
Utente su APK precedente alle correzioni dei servizi: Ho fame -> NO_ACTION, Vorrei un caffè -> richiesta incerta, Cerca un bar -> OK, Hotel -> OK, Posto dove dormire -> NO_ACTION, Caffè a Fossano -> OK, giro di 2 ore con sosta caffè a metà strada -> OK (come da sequenza di prove proposta). Le prime due richieste sono già coperte dal commit 05ae141; aggiunta grammatica completa hotel per "posto dove dormire", "un posto dove dormire" e "devo/voglio/vorrei trovare un posto dove dormire" (anche hotel/albergo). Test positivi e negativi aggiunti, non ancora eseguiti. Nessun cambio a bar, itinerari/anelli o modello. Prossimo passo: unica build locale con le correzioni accumulate e controprova delle frasi fallite, più regressioni dei comandi riusciti. Nessuna CI/merge.

### Servizi impliciti MotoNLU — 01/12/2026
Utente: "cerca un ristorante a Mondovì" funziona, "voglio mangiare qualcosa a Mondovì" produce destinazione diretta senza servizio. Esteso NluSimpleService: comandi positivi completi impliciti per ristorante/caffè/hotel senza luogo -> ricerca vicina; con luogo -> aggiunta POI solo su modalità POINT_TO_POINT, confidenza >=0.70, singolo span DESTINATION esatto in coda, grammatica completa e nessun altro tag incompatibile. Luogo originale preservato, validazione Photon e ricerca POI esistenti, nessuna sosta intermedia aggiunta. Negazioni/condizioni/tappe fuori regola; no fuzzy o nuovi luoghi. Test positivi e negativi aggiunti, non ancora compilati/eseguiti. Pesi e asset invariati; nessuna CI/merge. Non confermato il raw output della frase fallita, né il nuovo comportamento sul dispositivo.

### Prime prove vocali MotoNLU — 01/12/2026
Utente: APK pilot installato, tempi percepiti brevissimi (nessuna misura ms ancora), comandi provati generalmente funzionanti. "Devo fare rifornimento" bloccato per confidenza, "Mi serve benzina" per conteggio entità, "Cerca un benzinaio" alterna confidenza insufficiente e successo; ricerca esplicita con vicino e sosta benzina lungo percorso funzionanti. Non ancora disponibili trascrizioni identiche/raw logits dei fallimenti o riepilogo numerico del gate sul dispositivo. Introdotto NluSimpleService, regola deterministica sull'intera frase positiva normalizzata per sole richieste di carburante senza località, condizioni, negazioni o altri servizi. Prima della soglia di confidenza, crea intento nearby fuel senza destinazione/tappe, preserva raw model e review; non cambia inferenza ONNX, controllo fixture, soglia 0.70 generale, mapper dei percorsi, pesi o asset. Non corregge refusi/STT fuzzy. Test JVM positivi, negativi e non regressione aggiunti ma non eseguiti. Richiesta nuova build locale sul branch test/offline-nlu; niente CI/merge. Gemma ancora presente.

### Parità ARM/x86 MotoNLU — 01/12/2026
Confronto eseguito dall'utente: tokenizer fixture 18 identico, Kotlin e Python sugli stessi logits ARM identici. ORT Android 1.22.0 arm64-v8a vs desktop 1.22.1; stessa SHA ONNX. Destinazione Amatrice e tag invariati, solo span rifiutato Petralia → Petralia Sottana. Differenze max/mean logits token 0.70445/0.13933, tag 0.34111/0.10210, ruolo 0.24111/0.09771. Causa numerica confermata, non isolata tra versione, architettura e kernel. Modificato esclusivamente gate fixture: token/offset sempre identici, tutti i 32 casi valutati se tokenizer passa; tag e span attivi esatti in ogni caso; eccezione limitata a una parola aggiunta in coda a uno span rifiutato esistente, senza altri cambiamenti o sovrapposizioni. Almeno 95% exact (31/32), nessuna altra divergenza; riepilogo motonlu-parity-summary.json e logcat, report failure conservato in caso di blocco. Nessuna correzione live o cambio pesi/runtime. Test JVM aggiunti, non ancora eseguiti; serve build locale e verifica sul Samsung. Non è una misura statistica di affidabilità generale.

### Collaudo Android MotoNLU — 01/12/2026
Utente: export V7.2 verificato, FP32 parità 100%, INT8 97,75%, STT 98,5%, Novel 95,11%; full exact INT8 95,75% storico, 95% STT, 86% Novel. Modello 67.995.625 byte, SHA 0f0b39d99a751ffeebaa9a96891ea051fdf5cf5b660549c519e3bd55115e7435. Build locale Android riuscita, APK installato; primo comando bloccato da parità decoder/ONNX al caso 18 (indice zero). Aggiunto report diagnostico del fixture sintetico con logits e confronto Python sul medesimo tensore; nessun gate rimosso. Causa ancora da verificare. Nessuna nuova build/CI eseguita dall'assistente.

### Guardie pilot
Il mapper distingue durata massima (contratto confronto autostrada esistente) da risparmio minimo: se la condizione è espressa come risparmio o non chiara, richiede una nuova formulazione. Non autorizza sterrato su permessi condizionali/incerti. Il diagnostico esporta JSON dell'intent e tag/span raw (offset UTF-16 del testo normalizzato). Test non ancora eseguiti.


## Pilot Android MotoNLU V7.2 — 01/12/2026
Scelta provvisoria V7.2 originale (SHA 37cdd1b9d6d46f3cf67a28454f5cf05a8751d3747c665e7404d226ccaf920f73). Esame 60 comandi motociclistici normalizzati: V7.2 46/60 raw, 48/60 con regole simulate; refine 46/60 raw, 47/60 con regole; V7.3 43/60 raw, 46/60 con regole; V6.1 46/60. Torture test molto ambiguo, non criterio unico. Nessun ulteriore training.
Pilot locale debug: `bash scripts/offline_nlu/run_android_v72_export.sh` esporta ONNX FP32/INT8, gate parità storico >=99% FP32/95% INT8; gate aggiuntivo STT/novel normalizzati >=95% parità INT8 e max -2pp full exact. Genera bundle ignorato da git in platforms/android/app/src/debug/assets/motonlu, con SHA modello/vocab/fixture, tokenizer WordPiece e fixture Python. Nessun modello nel repository. Runtime ONNX CPU, controlli parità tokenizer/decoder sul primo comando, offset UTF-16 conservati, mapper diretto AiRouteIntent; STT e pipeline Photon/Valhalla invariate. Regole strutturali prudenti, default asfalto, vincoli autostradali espliciti, turismo non negato. Interpretazioni corrette deterministiche mostrano review in anteprima. Con asset presente niente Gemma per inferenza, WAV, Copilot e briefing meteo; senza asset resta percorso precedente. Gemma/download/storage e dipendenza LiteRT-LM ancora presenti, rimozione solo dopo collaudo. Runtime usa sessione ONNX per richiesta (misurare costo di apertura); verifica fixture una volta per istanza. Non è stato eseguito export, build Android, test JVM o test dispositivo dall'assistente. Verificare anche audit ELF 16KiB per nuove librerie ONNX, nessun merge/CI.
```bash
cd ~/MotoGPS/moto-gps-waveshare
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_android_v72_export.sh
```
Per disabilitare pilot spostare la cartella asset motonlu fuori dal progetto e ricostruire debug. L'export non riaddestra.


## V7.3 — confronto da base e rifinitura V7.2
V7.2 utente: storico 95,25% raw/95,75% post, STT 96%, novel originale/normalizzato 87,33%, blind 26/30, regressioni 4/5. V7.3 sostituisce 300 righe (100 preference, 80 service POI, 60 turismo, 60 route), preserva le 1120 righe V7.1/V7.2 e 20 user train, 8000 totali, 4800 STT/3200 naturali, quote familiari e split invariati. Nuovi contrasti di negazione, servizi accettati/rifiutati, parchi/giardini, toponimi composti e ordine tappe. Non copia frasi dei benchmark, ormai diagnostici. Le 80 frasi riservate restano fuori.
Due esperimenti separati, stesso corpus e suite verificati byte per byte: `refine` parte esclusivamente da V7.2 best.pt, verifica SHA sorgente e schema, usa l'intero corpus V7.3 (replay), 1 epoca, encoder LR 5e-6, heads 2.5e-5, nuovo optimizer/scheduler, stessi freeze/batch/accumulation. Salva epoch-0.pt e baseline validation; best.pt selezionato solo su validation tra baseline e nuova epoca; valuta anche epoch-1 se differente. `train` parte da BERTino base, 5 epoche, encoder LR 2e-5, heads 1e-4. `both` genera e confronta i corpus, esegue in sequenza refine e train con benchmark completi (incluso novel normalizzato). Output v73-refine e v73 separati, V7.2 intatta. 
Audit semantico separato dai benchmark: candidate rules nearby senza route, anchor esplicita, meteo senza categoria, conservano review; retrospettivo, non modifica predizioni né decoder. Verifica sui report V7.2: novel normalizzato 393->416/450, 23 riparate, 0 regressioni osservate, 24 modificate. Novel originale 393->411; storico post 383->394; STT 384->394. Non è verifica indipendente o garanzia di sicurezza.
```bash
cd ~/MotoGPS/moto-gps-waveshare
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v73.sh both
```
Default ~/motogps-build/MotoNLU/{v73,v73-refine}; sorgente MOTONLU_V72_WORK (default v72). Nessun training/build eseguito dall'assistente; test preflight sul PC. Su interruzione usare train/refine --resume nella rispettiva cartella, poi post; per refine post impostare MOTONLU_WORK=~/motogps-build/MotoNLU/v73-refine. `both` rifiuta output con checkpoint esistenti.


## V7.2 — contrasto semantico mirato
V7.1 utente: storico 94,50% raw/95% post, STT 94,75%, novel 79,33%, novel normalizzato 83,11% (374/450), blind 24/30, regressioni 4/5. Novel normalizzato: DESTINATION e STOP_LOCATION F1 100%, 10 tappe mancanti, rejected F1 88,07% (11 FP, 2 FN), tag F1 97,39%. V7.2 conserva 7360 righe V7.1, incluse tutte le 480 role-contrast e 20 user train, sostituisce 160 preference +200 service +80 route +80 reject +80 address +40 noaction. Priorità a scheletri ripetuti; categorie turistiche rare e soglie autostrada non rimosse; quote e 4800 STT/3200 naturali esatte. Nuove formulazioni contrastive su sterrato/meteo, negazioni dei servizi, soste nominate vs midpoint, turismo, tappe vs luoghi rifiutati, indirizzi e non-comandi. Nessun esempio benchmark copiato; benchmark identici e 80 frasi riservate non utilizzate. Esperimento da base BERTino, stessi iperparametri e post-processing. Audit sostituzioni, protezione v71, conteggi ruoli/tag, dedup e SHA sorgente. Novel/blind già osservati: non indipendenti. Nessun training/build eseguito dall'assistente.
```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v72.sh generate
bash scripts/offline_nlu/run_motonlu_v72.sh train
bash scripts/offline_nlu/run_motonlu_v72.sh post
bash scripts/offline_nlu/run_motonlu_v72.sh post --suite novel --normalize-input
```
Default ~/motogps-build/MotoNLU/v72; source MOTONLU_V71_WORK (default ~/motogps-build/MotoNLU/v71). Train auto-genera se necessario; --resume con checkpoint esistente.


## V7.1 — contrasto destinazione/tappa/sosta
V7 utente: best ep5 91% storico raw/93% post, STT 91,50% raw e post, novel 76,89%, novel normalizzato 81,11%, blind 26/30, regressioni 4/5. Novel normalizzato: STOP_LOCATION 25 FP, F1 65,75%, modalità 100%, rejected F1 96,15%. V7.1 conserva 7520/8000 righe V7 e sostituisce 300 route base +180 service lungo percorso, priorità a scheletri ripetuti. 54 nuove formulazioni con contrasti geografici con/senza ricerca servizi, più toponimi composti; nessun esempio held-out copiato, 20 user train conservati, 80 riservati esclusi. Quote famiglia e formati 4800 STT/3200 naturali esatte. Nessun cambio a modello, loss, post-processing, iperparametri. Riparte da BERTino base; output v71 separato, fonte v7 verificata via SHA. Test schema e dedup, audit rimozioni/aggiunte e conteggi ruoli. Non ancora eseguito dall'assistente, da verificare su PC.
```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v71.sh train
bash scripts/offline_nlu/run_motonlu_v71.sh post
bash scripts/offline_nlu/run_motonlu_v71.sh post --suite novel --normalize-input
```
Default ~/motogps-build/MotoNLU/v71; sorgente MOTONLU_V7_WORK (default ~/motogps-build/MotoNLU/v7). train genera automaticamente se necessario; generate separato opzionale, train --resume solo con checkpoint.


**V7 fix generazione:** test utente fallito su service 230/500. Il ciclo precedente avanzava template solo dopo accettazione: una forma con poche combinazioni bloccava tutta la famiglia. Rotazione anche sui duplicati/collisioni, ritiro del singolo template dopo 256 tentativi consecutivi senza successo e redistribuzione tra quelli ancora attivi; quote/formati/dedup/holdout invariati. Audit template saturi e progress per famiglia; test capacità limitata e saturazione totale aggiunti. Generazione completa e test da confermare sul PC; nessun training/build eseguito dall'assistente.

**MotoNLU V7 (30/11):** V6.1 completata utente, best ep4 90,50% storica raw (post 92,50%), STT 88,25% raw/94,50% post, novel 78,89%, novel normalizzato 76,44% (+5,11 pp rispetto V6), blind 90%, regressioni 5/5 (incluso Passo di Paperopoli). Scelta V7: 8000 train (4000 replay diversificati + 4000 nuovi contrastivi), 4800 STT e 3200 naturali, quote per famiglia, audit, recupero forme naturali V4/utente solo se annotazioni normalizzate coincidono, collisioni con suite note escluse. Stessa validation storica 400, regressioni 5, STT/novel identici alla V6, 80 frasi riservate intatte. Stesso trainer V6.1 (500 update/epoca, 2500 totali, warmup 250), da BERTino base. Launcher run_motonlu_v7.sh generate/train/post, output ~/motogps-build/MotoNLU/v7. Nuovo corpus non ancora generato o testato dall'assistente; audit e test automatici sul PC. Nessun cambio Android/ESP32/CI, nessun merge. Solo test/offline-nlu.

**MotoNLU V6.1 (30/11):** autorizzato nuovo esperimento; scelto V6.1 prima di V7 per isolare il regime di training dal corpus. V6 post-v1 verificato dall'utente: storico 97% (21 recuperi), STT 94,5% (27 recuperi su 28 cambi), novel 77,56%, novel normalizzato 71,33%, blind 86,67%, regressioni 4/5; zero regressioni Full Exact, ma una tappa fusa aveva perso conferma. Post-v2 mantiene conferma dopo promozione (postprocess_destination_review); report separati. V6.1 in ~/motogps-build/MotoNLU/v61 con copia byte-identica del dataset V6 (hash controllato) e suite STT/novel; BERTino base, seed 47, freeze 3, batch 8, accumulo 2, LR encoder 2e-5/teste 1e-4, warmup 10%, cosine per optimizer update, 5 epoche. Denominatori loss per gruppo effettivo, clipping una volta, coda inclusa; checkpoint optimizer/scheduler e horizon fisso per resume. Best sulla storica raw soltanto. Launcher run_motonlu_v61.sh train (prepara automaticamente e testa), train --resume, post, post --suite novel --normalize-input. V6 e 80 frasi riservate intatti. V7 corpus misto/contrastivo dopo confronto. Nessuna modifica Android/ESP32, nessun training/test Python/build/CI eseguito dall'assistente; solo test/offline-nlu.

**V6 post-processing sperimentale (30/11):** training completato dall'utente, best full_exact 91,75% su 400 storiche; epoca 5 90,50%. Best su STT 87,75% (V4 74%), novel 77,56% (V4 61,11%), blind 30 86,67%, regressioni 4/5. Criticità: ultima fermata assegnata a WAYPOINT, punteggiatura ai bordi, ruoli e negazioni colloquiali, servizi negati, Passo di Paperopoli. Nuovo launcher `run_motonlu_v6_post.sh` (valutazione paired raw/corretto, contatori repaired/regressed, suite separate, normalizzazione opzionale di input e gold, test unitari prima dell'inferenza). Promozione limitata a liste esplicite "in ordine ... ultima fermata/destinazione finale/arrivo a" senza altri conflitti; nessuna promozione generica, nessuna correzione di luoghi. Checkpoint/corpus e Android/ESP32 intatti, niente CI; test Python ed esiti da verificare sul PC. V6.1 e V7 rinviate; 80 frasi utente sempre riservate. Solo test/offline-nlu.

**V6 normalizzazione STT:** tutto il training lowercase, punteggiatura Unicode sostituita da spazi, accenti conservati, apostrofi e slash separati, offset ricalcolati. Dedup dopo normalizzazione, esclusi conflitti ereditati e collisioni con test; rimpiazzo esempi scartati per mantenere 15000. Validation storica originale invariata; stt.jsonl 400 frasi normalizzate per confronto stt/stt-v4. Se dataset precedente già generato, usare MOTONLU_WORK nuovo per non sovrascriverlo. Nessuna esecuzione locale/build.

**MotoNLU v6 (30/11):** v5.1 ultima epoca full_exact 70,75%, waypoint F1 76%, rejected F1 88,64%; best rimasto v4. Log v5/v4: puntata estratta come tappa, al posto di interpretato come tappa, nomi composti divisi, virgole ambigue, meteo indifferente interpretato come avoid. V6 da BERTino base, tre teste e impostazioni v4, 15000 train (5500 v4 + 20 frasi utente + 9480 aggiunte stratificate), 400 validation storica, 5 regressioni, 450 validation sintetica nuova separata dalla selezione, blind 30 invariato. Ogni epoca salvata in epoch-N.pt; best scelto solo su validation 400. Le 80 frasi utente restano fuori dal training e dal repository; esame da annotare. Launcher run_motonlu_v6.sh. Generazione e training non eseguiti dall'assistente, nessuna build e nessuna modifica Android/ESP32.

**MotoNLU v5.1 (30/11):** v5 ultima epoca full_exact 76%, waypoint F1 76,92%, 84 falsi positivi (v4 35), rejected F1 88,64%; best resta v4 epoca zero 82,75%. V5.1 riparte dal v4, replay v4 e aggiunte mirate anziché intero corpus v5, 20 frasi utente selezionate (numeri 1,2,3,5,9,13,14,16,23,27,28,40,42,45,49,58,63,67,78,82), altre 80 riservate e non inserite nel repository/training. LR 5e-6 per encoder e teste, due epoche, pesi ruoli radice quadrata limitati 0,5–2 (ipotesi da verificare), best epoca zero preservato. Launcher run_motonlu_v51.sh, evaluate-v5-last e blind-v5-last leggono last.pt senza modificarlo. Validation v4 invariata, blind 30 invariato; esame 80 da annotare separatamente per richieste supportate/non supportate. Nessuna build/training lato assistente, Android invariato.

**MotoNLU v5 (30/11):** v4 completato dall’utente: validation 400 full_exact 82,75%, rejected F1 90,50%, benchmark storico 595 exact 96,81%, regressioni 4/5. Benchmark v2 privo di annotazioni rejected; 45 predizioni penalizzate non necessariamente errate. V5: warm start best.pt v4, LR 1e-5, tre epoche, replay 6260 train, stessa validation 400, 5 regressioni; baseline epoca zero eleggibile. 30 frasi manuali separate per confronto v4/v5 (non test umano indipendente), ONNX FP32/INT8 con gate parità ereditato. Launcher run_motonlu_v5.sh. Nessun training/build eseguito dall’assistente, Android invariato. Solo test/offline-nlu, [skip ci].

**Esperimento test/offline-nlu (30/11):** nuovo ramo separato da offline-ai (`e9b4d8f`), destinato a rimuovere completamente Gemma dopo validazione di un encoder NLU dedicato. Contratto, corpus iniziale e validatore in [docs/OFFLINE_NLU_DESIGN.md](docs/OFFLINE_NLU_DESIGN.md). Pilot BERTino: generatore per 500 frasi, training CPU a due teste, checkpoint/resume, valutazione ed export ONNX FP32/INT8 in `scripts/offline_nlu/`. Istruzioni in `scripts/offline_nlu/README.md`. Script non ancora eseguiti. Codice Android ancora invariato; nessun modello addestrato, nessuna build. Rami offline-ai, NewUI e valhalla intatti.

**Aggiornato: 30 novembre 2026.** Repository: [thriller47/moto-gps-waveshare](https://github.com/thriller47/moto-gps-waveshare).

Stato corrente e decisioni da preservare; le attività aperte sono in [docs/ROADMAP.md](docs/ROADMAP.md), le procedure in [docs/MANUALE_OPERATIVO.md](docs/MANUALE_OPERATIVO.md). La cronologia precedente è conservata integralmente nello [snapshot 30/11](docs/archive/PROJECT_STATE_SNAPSHOT_2026-11-30.md), non istruzioni correnti.

## 1. Ripartire da qui

| Ramo | Ruolo | Riferimento prima della pulizia |
| --- | --- | --- |
| `valhalla` | Unica baseline stabile | `74db56f` — consolidamento 27/11 |
| `NewUI` | Ramo test permanente | `239c4bb` — meteo per tutte le anteprime |
| `offline-ai` | Ramo di lavoro attuale | `c2d4945` — recupero accessi stradali |

Verifica GitHub 30/11: offline-ai avanti di 169 commit rispetto a valhalla, 0 indietro; rispetto a NewUI divergente (168 avanti, 2 indietro). La funzione meteo di NewUI è già ripresa su offline-ai; non significa identità completa dei rami. Il ramo Road DNA è stato integrato (PR #79) e rimosso; main non esiste. Conservare NewUI, nessun merge automatico.

**Ultimi collaudi utente (29/11):** Touring offline verso Reggio Calabria oltre 500 km ora funziona; Venezia come tappa con Lecce e arrivo Reggio Calabria: recupero accessi e ricerca parcheggi entro 2 km funzionanti. Paperopoli (luogo reale) riconosciuta, Passo di Paperopoli rifiutato. Riscontri sul dispositivo, non certificazione CI né collaudo di tutti gli scenari.

**Ripartenza:** continuare su offline-ai, completare regressioni AI/routing e verifiche in roadmap. Non occorre rigenerare il MotoPack per le ultime correzioni.

## 2. Architettura e dati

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

**Operatività:** input in `C:\MotoGPS\PBF` (italy-latest.osm.pbf, italy.poly, photon-italy.jsonl.zst); WSL Ubuntu 24.04, ~/valhalla-env. `scripts/offline_map/rebuild_motopack_wsl.sh` ricostruisce anche Valhalla dal PBF. Non cancellare/sovrascrivere gli input. SpeedPack: `scripts/offline_map/speedpack_to_sqlite.py`. Procedure complete nel manuale; launcher quotidiani `moto-android offline-ai`, `moto-esp32 NewUI COM4` (porta da verificare), `moto-motopack NewUI`, `moto-simulator NewUI`. Selezionare ramo secondo attività.

## 3. Baseline consolidata (valhalla, 27/11)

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

## 4. NewUI — meteo (28/11), ripreso su offline-ai

Open-Meteo facoltativo per tutte le anteprime Valhalla (singolo, tappe, circolare, tour salvato ricalcolato, Explorer, offline/online). Richiesta esplicita, nessun aggiornamento automatico durante navigazione. Indicatori sulle schede, partenza ora/+1/+2/+3/+6 ore; ETA proporzionale alla distanza senza soste. Max 21 campioni per rotta, orizzonte fino a 8 giorni, durata stimata supportata fino a 6 giorni. Cache fresca 30 min, fallback max 6 ore per stessa sequenza. Confronto solo con copertura completa.

Soglie indicative: freddo <5 °C, possibile ghiaccio ≤0 °C, freddo + precipitazioni ≤3 °C nello stesso campione, raffiche ≥40 km/h, neve/temporali/precipitazioni gelate WMO. Dati mancanti dichiarati, temperatura percepita opzionale. Non garanzia sicurezza asfalto. Open-Meteo free uso non commerciale, CC BY 4.0; verificare condizioni prima di distribuzione commerciale. Utente conferma icone Explorer e prova 1/-2 °C; regressioni altre anteprime, cache/aereo ancora aperte.

## 5. offline-ai — assistente locale e correzioni Android

### AI e STT
- Gemma 4 E2B tramite LiteRT-LM, modello su telefono, executor dedicato, warmup/reset sessione, GPU con fallback CPU; topK 10/topP 0,9/temp 0,2. Samsung: utente riferisce avvio ~9 s, successivi ~1–2 s, non generalizzabili.
- STT Android di sistema online/offline secondo disponibilità (offline riferito sul Samsung), fallback WAV locale Gemma. Grazia 2 s, max 3 segmenti/15 s; WAV separato max 25 s. Rumore/onBeginningOfSpeech non disarma watchdog, solo testo nuovo valido; no-match/timeout o risultato vuoto durante grazia non anticipano chiusura. Callback tardive scartate con orologio monotono/token, cleanup dismiss/dispose. Test sintetici aggiunti, prova sistematica in rumore da completare (`b2cb01d`, `874ffaf`).
- Schema AI: destinazione, tappe, curve, giro, durata, preferenze, turismo, meteo, servizio, località sosta MIDPOINT o città, noAction; una sola categoria POI. Gemma interpreta/seleziona candidati, mapper deterministico usa Photon/Road DNA e Valhalla, niente coordinate inventate.
- Preflight `AiPlaceValidation` prima di enrichment/confronto, match forte o fuzzy controllato e coordinate valide; meta/tappa/località esplicita non trovata blocca conferma e calcolo, messaggio ad alto contrasto Riprova. MIDPOINT non è toponimo. Paperopoli/Passo di Paperopoli confermati (`a5f4d42`).
- Servizi espliciti in città centrati sulla città; lungo rotta su geometria preliminare (fuel 5%, bar/caffè 1/3, ristorante metà, hotel 90%; campionamento e anchor, distanza in linea d'aria, non deviazione garantita). Tour con sosta conserva anchor fissati, selezione POI e inserimento ordinato; niente fallback arbitrario per città esplicita non risolta. Utente conferma diversi test di negazioni, soste e ripensamenti.
- Durata massima indicativa: avviso se ETA supera richiesta (senza soste). Confronto autostrada/senza parallelo e soglia anti-rumore 5 min implementati, collaudo finale da confermare.
- Road DNA seleziona ID reali e fallback deterministico; meteo quick gestisce UNKNOWN/null anche per candidati turistici. Diagnostica: trascrizione, raw JSON scorrevole/copiabile, campi Kotlin normalizzati.
- Breve conferma BLE AI presente nel codice corrente (`sendAiBriefBleConfirmation`, 2,5 s), reintrodotta dopo precedente rimozione; non equivale ad avvio navigazione. Nessun cambio al protocollo firmware per AI. Verificare notifiche.
- Modello da URL Hugging Face resolve/main: revisione immutabile/hash, RAM/termica, compatibilità, tempi e licenze da valutare.

### Routing generale (anche manuale)
- `216d39a`: allineati service_limits.auto.max_distance e service_limits.motorcycle.max_distance a 5.000.000 m all'avvio engine offline. Preferenze/costing, esclusioni e altri limiti conservati. Utente conferma Touring offline Reggio Calabria >500 km risolto. Nessuna rigenerazione MotoPack.
- `75cfa31`, `c2d4945`: errore Valhalla tipizzato per snap oltre 300 m, identifica tappa/destinazione e punto stradale restituito. Dopo fallback fallito, recupero condiviso Road DNA: proposta entro 2,5 km se disponibile, mappa focalizzata su località/accessi, Geoapify su richiesta, conferma manuale e ricalcolo completo conservando ordine. Destinazioni/tappe manuali con requiresRoadAccess aprono recupero senza instradare centroidi. Nessun abbassamento protezioni o sostituzione automatica, nessuna modifica Gemma/Photon. Utente conferma parcheggi entro 2 km per Venezia; non prova ogni proposta accessibile né tutti i casi offline senza rete.
- Da verificare coerenza requiresRoadAccess in selezione turistica AI e giri/Explorer, distinzione tra fuori copertura e area pedonale. Nessuna promessa accessi offline se il router non restituisce geometria.

## 6. Verifiche e regole operative

- CI storica: run 45388783021 (72ce8d7) success; run 46000510064 (27/11) Android/ESP32 success, Native 14/16 per overlay CONNECTED nei test renderer; correzione solo test host e Native verde riferito dall'utente. Non attribuire verde ai commit successivi senza verifica della run. ELF 16 KiB 6/6 PASS si riferisce alla revisione collaudata.
- Ultima sessione offline-ai: APK provato dall'utente come sopra, nuovi test JVM non risultano eseguiti dall'assistente. Nessuna nuova CI per pulizia; stato CI corrente non certificato.
- Windows: JDK 21 (problema Mockito/Byte Buddy con Java 25), SDK/NDK e ESP-IDF nel manuale. Non cambiare toolchain per errore non riprodotto.
- Solo GitHub per modifiche repository; controllare HEAD prima di commit (anche con altri agenti), niente clone/operazioni locali da parte dell'assistente. Commit intermedi [skip ci]; build/CI consolidata al termine quando autorizzata. Mai merge in valhalla senza consenso esplicito.
- Distinguere implementato, collaudato utente e verificato CI; conservare evidenze reali. Mai credenziali API nel repository/log; Geoapify/OpenTripMap opzionali.

## 7. Documenti e archivio

- [Roadmap](docs/ROADMAP.md), [Manuale operativo](docs/MANUALE_OPERATIVO.md).
- [Road DNA design](docs/ROAD_DNA_DESIGN.md), [fonti](docs/ROAD_DNA_DATA_SOURCES.md), [review Photon](docs/PHOTON_ROAD_DNA_REVIEW.md): riferimenti tecnici/storici.
- Snapshot integrali: [30/11](docs/archive/PROJECT_STATE_SNAPSHOT_2026-11-30.md), [22/11](docs/archive/PROJECT_STATE_SNAPSHOT_2026-11-22.md), [19/11](docs/archive/PROJECT_STATE_PRE_CLEANUP_2026-11-19.md), [15/11](docs/archive/PROJECT_STATE_PRE_CLEANUP_2026-11-15.md). Conservano diagnosi, cronologia e ipotesi superate.

### MotoNLU pilot v2 — 30/11/2026

Solo ramo test/offline-nlu. L'utente ha completato il training v1 sul PC officina: epoca 5 exact 60/95, mode 94/95, span F1 68,85%, tag F1 96,94%, 4/5 regressioni, tre indirizzi Mondovì corretti. Errori: ruoli invertiti quando destinazione finale dopo tappe, frammenti di nomi, negazioni, soste e prefisso Passo di. V2: corpus 3000 esempi (2400/595/5), decoder word-level BIO vincolato, padding dinamico, report per ruolo e confronto v1 sulla nuova validation. Venv condivisa, cartelle checkpoint separate. V2 non ancora eseguito; nessuna modifica Android o build. Vedi scripts/offline_nlu/README.md.


## 8. Handoff MotoNLU — ripartenza prossima chat (30/11/2026)

**Branch attivo esclusivamente per questo esperimento: `test/offline-nlu`.** Derivato da offline-ai a e9b4d8f. Ultimo commit funzionale v2: 007c48e; precedenti e5dc9d1 (contratto/seed), 8ac360d (pilot CPU), 4c13c41 (fix esaurimento frasi nearby). Nessun merge, nessuna build Android/ESP32/CI richiesta. Modificare solo tramite GitHub, verificando HEAD e commit concorrenti; intermedi [skip ci]. Android conserva ancora Gemma: obiettivo finale rimuoverla interamente, inclusi download, runtime LiteRT-LM e fallback WAV, soltanto dopo validazione NLU. Conservare STT Android (grazia 2 s, max 3 segmenti/15 s), Photon, RoadDNA, meteo, Valhalla; in assenza STT offrire input testuale, nessun fallback Gemma. RoadDNA Level 1 deterministico già disponibile; briefing meteo Kotlin dai dati, non generativo.

### Scelta modello e risultati
- BERTino (indigo-ai/BERTino, revisione fissata in motonlu.py), DistilBERT italiano, due teste condivise: BIO per DESTINATION, WAYPOINT, STOP_LOCATION, DURATION; multilabel per 34 tag di modo, preferenze, turismo, meteo e servizi. Kotlin costruirà AiRouteIntent; estrazione solo da offset del testo, Photon verifica geografia, conferma in caso di ambiguità. Non confondere correttezza degli span con validità geografica.
- GLiNER zero-shot accantonato, non integrato e nessuna modifica Android. Non serve ripetere l'esperimento.
- V1: generatore corretto, utente conferma 400 train/95 validation/5 regression. Training completato sul PC officina con 2 thread, batch 4, 5 epoche, 128 token, embedding e primi 3 blocchi congelati. Epoca 2 exact 43,16%, span F1 68,33%, tag F1 93,18%; epoca 5 exact 63,16%, span exact 73,68%, mode 98,95%, span F1 68,85%, tag F1 96,94%, DESTINATION 70,50%, WAYPOINT 59,26%, DURATION 91,67%, STOP_LOCATION 0 (supporto insufficiente/non riportato nella metrica v1). Regressioni 4/5: tre indirizzi di Mondovì tutti esatti, domo ossola esatto, Passo di Paperopoli perde Passo di. I nomi restano quelli pronunciati, nessuna correzione geografica nel modello.
- V1 errori osservati: 10/10 frasi con tappe prima della destinazione in validation fallite; frammenti di nomi/indirizzi, negazioni servizio, ripensamenti, meteo, no-action. Non basta aumentare epoche. Validation v1 ormai osservata, non test cieco.
- V2 pubblicato: 3000 esempi (2400 train, 595 nuova validation, 5 regression originali), 1820 DESTINATION, 1503 WAYPOINT, 336 DURATION, 195 STOP_LOCATION, 198 NO_ACTION in train; 33 STOP_LOCATION in validation. Corpus sintetico: indirizzi non necessariamente reali. 34 seed train conservati, 5 seed validation non inclusi nel v2, cinque regression intatte. Pool e formulazioni nuovi. Decoder BIO a livello parola con Viterbi, conserva apostrofi/trattini e non spezza subword in ruoli diversi; non garantisce indirizzo completo. Dynamic padding nei batch per ridurre CPU. Report supporto/false positives per ruolo, F1 null se assente supporto. Stessa architettura, riparte da BERTino originale. Checkpoint v1 non sovrascritti.
- V2 corpus generato e verificato in ambiente GitHub tramite JS (conteggi, unicità, offset). Test Python `test_v2.py` chiamati dal launcher generate; non ancora confermati dall'utente. Al momento del handoff non ci sono risultati v2 né conferma di avvio training. Nessun export ONNX verificato. Obiettivo <100 MB INT8 e bassa latenza, da misurare, non promessa.

### Ambiente e comandi
- Officina PC Intel 8 GB RAM, WSL Ubuntu 26.04.1/Python 3.14 di sistema; uv installa Python 3.12 separato (`uv python install 3.12`, PATH ~/.local/bin). Setup già riuscito. Casa Ryzen 5 3600, 16 GB, Radeon RX 570 4 GB, WSL Ubuntu 24.04; usare CPU. Non alterare venv Valhalla/GLiNER. Venv BERTino `~/motonlu-bertino-env`; requisiti fissati in scripts/offline_nlu/requirements.txt, torch CPU 2.7.1, Transformers 4.52.4. Cache Hugging Face ~/.cache/huggingface, modello base scaricato nel v1.
- Repo WSL `~/MotoGPS/moto-gps-waveshare`. Da radice:
```bash
git fetch origin
git switch test/offline-nlu
git pull --ff-only origin test/offline-nlu
# solo nuovo PC: bash scripts/offline_nlu/run_motonlu_v2.sh setup
bash scripts/offline_nlu/run_motonlu_v2.sh generate
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh train --batch 4
# dopo checkpoint, per ripresa:
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh train --batch 4 --resume
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh evaluate --regression
# confronto v1 sulle stesse 595 nuove frasi:
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh compare-v1 --regression
# solo dopo qualità sufficiente: bash scripts/offline_nlu/run_motonlu_v2.sh export
```
- Sul PC di casa impostare MOTONLU_THREADS=6; mantenere batch 4 se si riprende il training iniziato in officina. Un nuovo training può scegliere batch 8. Resume controlla hash dataset e meta (seed, freeze, batch, lr, length, decoder); epoch può aumentare, thread può cambiare. Ripresa dall'ultima epoca salvata, non dal batch interrotto. Se v2 completato non serve train --resume per valutare/esportare.
- Output esterni al repo: `~/motogps-build/MotoNLU/pilot` (v1), `~/motogps-build/MotoNLU/v2` (v2). Per trasferimento tra PC fermare training dopo checkpoint o al termine, archiviare entrambe le cartelle con tar su disco/USB Windows (es. /mnt/c/MotoGPS/MotoNLU-transfer.tar), estrarre su PC casa sotto ~/motogps-build. Conservare last.pt (modello+optimizer+epoch), best.pt, metadata.json, dataset.jsonl, tokenizer/, encoder_config/, report e log. Non copiare venv; rifare setup. Cache base opzionale (riscaricabile), non necessaria al resume se config/tokenizer locali presenti. Prima estrazione verificare cartelle destinazione e spazio; non sovrascrivere run esistenti senza backup. Non caricare checkpoint pesanti su GitHub.
- Istruzioni complete: [README MotoNLU](scripts/offline_nlu/README.md), [design](docs/OFFLINE_NLU_DESIGN.md). V2 generato già in repo `dataset_v2.jsonl`, Node non richiesto per training.

### Prossimi passi, in ordine
1. Confermare generate/test_v2 e training v2; raccogliere metriche per epoca, report JSON ed errori. Valutare v1 e v2 sullo stesso dataset; non confrontare direttamente percentuali su validation diverse.
2. Preparare test ciechi ulteriori con richieste vocali reali, negazioni, tappe prima/dopo, indirizzi civici e passi, servizi, no-action. Non allenare sulle cinque regression originali. Se v2 insufficiente, ampliare/correggere dati e decoder in base a errori, non applicare sostituzioni arbitrarie.
3. Export FP32/INT8, misurare dimensioni, parità (gate sperimentale 99% FP32/95% INT8), qualità assoluta e latenza/RAM su Samsung. Solo allora Android, rimozione Gemma e test completi; eventuale merge/build su esplicita autorizzazione.


## 9. MotoNLU v3 — 30/11/2026
V2 addestrato dall'utente: sulle stesse 595 frasi v2, v1/v2 exact 168/401 (28,24%/67,39%), span F1 46,05%/83,42%, tag F1 87,47%/96,39%, mode 85,88%/96,30%, destinazione 44,11%/85,30%, tappa 41,24%/81,54%, stop 3,51%/55,38%. Entrambi 4/5 regressioni, Paperopoli perde Passo di. V2 validation osservata e usata per selezione checkpoint, non cieca. V3 conserva solo train e regression v2, aggiunge 1100 train e 220 validation sintetiche con nuove località e formulazioni, attesi 3500/220/5. Benchmark v2 conservato separatamente, alcune nuove formulazioni train derivano dagli errori v2: benchmark diagnostico, non indipendente. Nuova testa BIO LOCATION/DURATION, testa per ruolo token-level aggregata per intero span (DESTINATION, WAYPOINT, STOP_LOCATION, REJECTED_LOCATION), testa tag. Rejected separati dall'output attivo; nuove frasi annotate, vecchie negazioni non riannotate (limite). Controllo strutturale segnala requires_confirmation, non corregge ruoli arbitrariamente; non misura confidenza calibrata. Metriche di confine e rejected aggiunte. V3 parte da BERTino base, cartella v3 separata, nessuna modifica a v1/v2 o Android. Utente conferma tar importato sul PC casa. Comandi:
```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v3.sh generate
MOTONLU_THREADS=6 bash scripts/offline_nlu/run_motonlu_v3.sh train --batch 8
MOTONLU_THREADS=6 bash scripts/offline_nlu/run_motonlu_v3.sh evaluate --regression
MOTONLU_THREADS=6 bash scripts/offline_nlu/run_motonlu_v3.sh benchmark-v2 --regression
```
Resume stesso batch con --resume. Generatore, test Python, training e export v3 non eseguiti dall'assistente; attendere esiti utente. Prima di Android occorrono test ciechi reali e verifica di negazioni, prefissi, coerenza e quantizzazione. Solo GitHub, [skip ci].


## MotoNLU v4 — 30/11/2026
V3 completato sul Ryzen di casa. Best validation v3 (220): exact 173/220=78,64%, span F1 93,57%, tag F1 98,80%, mode 100%, DEST 94,44%, WAYPOINT 92,88%, STOP 84,75%, DURATION 100%, boundary 92,95%, rejected 0/48 corretti, confirmation 20/220. Epoca 5 exact 74,09%, checkpoint precedente migliore. Benchmark storico v2 (595): exact v1 168/595, v2 401/595, v3 538/595 (90,42%); v3 span F1 96,30%, tag F1 99,30%, mode 100%, DEST 96,51%, WAYPOINT 94,86%, STOP e DURATION 100%; confirmation 19/595. Regressioni 4/5: tre indirizzi Mondovì e domo ossola corretti, Passo di Paperopoli diviso in due destinazioni, segnalato incoerente. Errori ricorrenti: negazioni, ordine tappe, MIDPOINT, meteo/asfalto, confini multi-parola. Benchmark storico non cieco: errori osservati usati per sviluppare corpus.
V4: tre teste invariate, nuova cartella v4, partenza BERTino base. Generatore riproduce corpus v3 temporaneo, conserva train e regression, riannota otto famiglie esplicite di negazione attiva v2 con offset verificati, aggiunge 2000 train e 400 validation sintetiche (attesi 5500/400/5). Nuove formulazioni e località per validation; alcune famiglie conservano template già osservati in v3, non test cieco reale. NO_ACTION conserva contratto senza entità. Non affermare che tutte le negazioni residue siano annotate. Full_exact include rejected, selezione checkpoint su full_exact, exact legacy mantenuto; rejected precision/recall/FP e diagnostica incoerenze, mode confidence non calibrata. Nuovi controlli su servizio senza categoria, midpoint senza servizio, nearby+along route. Nessuna correzione arbitraria di ruoli o fusione nomi. V1/V2/V3 e Android invariati. Solo GitHub, [skip ci], niente build locali dall'assistente. Test e generazione da verificare sul PC utente.
Comandi:
```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v4.sh generate
MOTONLU_THREADS=6 bash scripts/offline_nlu/run_motonlu_v4.sh train --batch 8
MOTONLU_THREADS=6 bash scripts/offline_nlu/run_motonlu_v4.sh evaluate --regression
MOTONLU_THREADS=6 bash scripts/offline_nlu/run_motonlu_v4.sh benchmark-v2 --regression
```
Resume stesso batch con --resume. Prima di Android: test indipendente colloquiale, negazioni, regressioni, verifica export INT8 e confidenza. Aggiornare sempre PROJECT_STATE nello stesso commit di sviluppo.

### V4 generator fix
User run: v3 corpus generated (3500/220/5), 203 inherited rejected spans repaired; v4 failed at train/noaction 24/100 because duplicate exclusion exhausted old templates. Added eight training NO_ACTION templates (including two-place retrospective statements) and three validation templates. Atomic validation before publishing dataset, explicit counts 5500/400/5. Training never started; no checkpoints affected. Runtime retest on user PC pending. [skip ci]
