# MotoNLU — esperimento senza Gemma

Branch isolato `test/offline-nlu`, creato da `offline-ai` a `e9b4d8f` il 30/11/2026. **Obiettivo finale: nessun modello generativo Gemma, nessun download Gemma, nessuna dipendenza LiteRT-LM relativa a Gemma.** Non integrare in valhalla o NewUI senza autorizzazione.

## Architettura obiettivo

STT Android (trascrizione originale immutabile) → encoder NLU testuale → span del testo e classi → Kotlin costruisce AiRouteIntent → Photon verifica la geografia → RoadDNA / Open-Meteo / Valhalla esistenti → anteprima → conferma.

- Primo candidato: [indigo-ai/BERTino](https://huggingface.co/indigo-ai/BERTino), DistilBERT italiano, licenza MIT dichiarata nel model card. È un encoder preaddestrato, **non** un modello già addestrato per navigazione. Confrontare con un encoder multilingue solo dopo un benchmark italiano. Fissare revisione e verificare hash/licenze prima del rilascio.
- Due teste: token classification BIO per span DESTINATION, WAYPOINT, STOP_LOCATION, DURATION; multilabel classification per tipo percorso e preferenze. Mai generare stringhe di indirizzo: gli offset puntano al testo originale. I tag non richiedono generazione JSON. Convertire code point in indici UTF-16 Android in modo esplicito, non ricostruire da token decodificati.
- Geografia: Photon risolve il testo integrale, indirizzo/comune/civico come entità indivisibile, anche senza virgola; non riscrivere via come tappa. Conservare tappe ordinate e riconciliare il comune con riscontro geografico. Toponimo sconosciuto resta span valido, ma Photon lo rifiuta. Domo Ossola resta il testo pronunciato, risoluzione fuzzy geografica separata. Non accettare risultati deboli. Non inventare tappe. Se confidenza bassa o conflitto tra interpretazioni, chiedere conferma.
- Kotlin converte durata (es. un'ora e quarantacinque minuti = 105), flag e categorie whitelist; impone esclusività modalità e categoria POI; gestione negazioni/alternative da apprendere e testare, non fidarsi di singole parole. STOP_LOCATION viene inserita come tappa di servizio secondo mapper, non duplicata. HIGHWAY_THRESHOLD distingue la soglia condizionale da una durata massima; per compatibilità AiRouteIntent attuale usa maxDurationMin e avoidHighways. Non cambiare routing implicitamente.
- RoadDNA: usare selezione deterministica Level 1 già esistente, senza askCopilot. Mantenere ranking, meteo quick e vincoli. Briefing meteo da Kotlin usando dati disponibili e avvertenze per dati mancanti, non inferenza generativa.
- Audio: conservare STT Android 3 segmenti/15 s e grazia 2 s. Rimuovere fallback WAV Gemma; se STT indisponibile mostrare messaggio e input testuale, senza fingere disponibilità offline su ogni telefono. Un altro STT locale dedicato può essere valutato separatamente.

## Primo corpus

`scripts/offline_nlu/seed.jsonl`: 44 esempi annotati (34 training, 5 validation, 5 regression). I tre errori reali di indirizzo sono **solo regression**, mai training o tuning. Gli altri sono esempi sintetici, non dati geografici verificati. Non usare il corpus iniziale come prova di qualità: è minuscolo e non bilanciato. Ampliare con esempi diversificati, negazioni, rumore STT, città/lingue diverse, civici, toponimi ambigui e conversazione. Separare train/validation/test per famiglie di template e comuni, non duplicati di una stessa frase. Conservare il set reale intatto.

Schema e validatore: `scripts/offline_nlu/schema.json`, `validate_dataset.py`. Offset zero-based in code point, end escluso, testo letterale. Un solo ruolo per carattere nel seed. CURVY e ASPHALT sono etichette di preferenze con default da applicare in Kotlin; no-action non ha tag di percorso. Categoria POI singola coerente con contratto esistente. Per richieste ambigue/multiple non degradare silenziosamente: futura etichetta di chiarimento o conferma.

## Sequenza di lavoro e criteri di passaggio

1. Corpus e contratto di output (questa revisione). Validare dati e ampliare il dataset.
2. Fine-tuning encoder con token BIO e multilabel; export ONNX INT8 oppure LiteRT dopo verifica tokenizer/offset e parità float/quantizzato. Non scegliere runtime in base a promessa di velocità. Misurare precisione/recall/F1 span esatti, match completo per richiesta, ordine delle tappe, noAction/negazioni, durata e flag, errori di falsa destinazione. Valutazione separata sui tre casi reali, senza addestrarli.
3. Integrare motore Android solo quando l'artefatto è pronto e riproducibile; conservare mapper e pipeline downstream. Nessun fallback Gemma nel prodotto NLU finale. Rimuovere MotoAiEngine nativo, storage/download card/worker, inizializzazione GPU/CPU e fallback WAV; aggiornare schermate, dipendenze Gradle, test e manuale. Rimozione del file del modello precedente solo dopo scelta esplicita dell'utente (autorizzata il 01/12/2026).
4. Collaudi con/ senza rete, GPS, indirizzi, negazioni, servizi, RoadDNA, meteo, tour, tempi e RAM Samsung. Nessun percorso automatico in caso di incertezza. Build e merge solo con consenso.

**Stato attuale:** preparazione dati, non sostituzione runtime. Il codice Android è ancora quello di offline-ai, non è ancora possibile usare MotoNLU. Nessun modello addestrato, esportato, scaricato o collaudato. Nessuna build/CI avviata.

## Pilot implementato (30/11/2026)

Preparati generatore 500 esempi (400 train, 95 validation, 5 regression), modello BERTino a due teste, checkpoint, metriche exact match/F1 ed export ONNX con gate di parità. Vedi [istruzioni WSL](../scripts/offline_nlu/README.md). Non ancora eseguiti: verificare installazione, generazione, training ed export sul PC prima di toccare Android. GLiNER non viene integrato.

## V2 dopo il primo training

Pilot v1 validato dall'utente, risultati sopra documentati in PROJECT_STATE. Corpus v2 già generato e controllato: 2400/595/5, 195/33 STOP_LOCATION. Nuove famiglie sintattiche, toponimi composti, destinazione dopo tappe, servizi negati, condizioni meteo, conversazioni senza azione. Decoder Viterbi BIO con aggregazione di wordpiece entro confini lessicali, nessuna generazione di parole. Il vincolo non risolve ambiguità semantiche; destinazioni/routing richiedono ancora validazione. V2 riparte da BERTino originale; il checkpoint v1 è conservato per benchmark. Non considerare la nuova validation un test indipendente dal processo di tuning. Nessun training v2, export o Android test svolto.


## Pilot Android MotoNLU V7.2 — 01/12/2026
Scelta provvisoria V7.2 originale (SHA 37cdd1b9d6d46f3cf67a28454f5cf05a8751d3747c665e7404d226ccaf920f73). Esame 60 comandi motociclistici normalizzati: V7.2 46/60 raw, 48/60 con regole simulate; refine 46/60 raw, 47/60 con regole; V7.3 43/60 raw, 46/60 con regole; V6.1 46/60. Torture test molto ambiguo, non criterio unico. Nessun ulteriore training.
Pilot locale debug: `bash scripts/offline_nlu/run_android_v72_export.sh` esporta ONNX FP32/INT8, gate parità storico >=99% FP32/95% INT8; gate aggiuntivo STT/novel normalizzati >=95% parità INT8 e max -2pp full exact. Genera bundle ignorato da git in platforms/android/app/src/debug/assets/motonlu, con SHA modello/vocab/fixture, tokenizer WordPiece e fixture Python. Nessun modello nel repository. Runtime ONNX CPU, controlli parità tokenizer/decoder sul primo comando, offset UTF-16 conservati, mapper diretto AiRouteIntent; STT e pipeline Photon/Valhalla invariate. Regole strutturali prudenti, default asfalto, vincoli autostradali espliciti, turismo non negato. Interpretazioni corrette deterministiche mostrano review in anteprima. Con asset presente niente Gemma per inferenza, WAV, Copilot e briefing meteo; senza asset resta percorso precedente. Gemma/download/storage e dipendenza LiteRT-LM ancora presenti, rimozione solo dopo collaudo. Runtime usa sessione ONNX per richiesta (misurare costo di apertura); verifica fixture una volta per istanza. Non è stato eseguito export, build Android, test JVM o test dispositivo dall'assistente. Verificare anche audit ELF 16KiB per nuove librerie ONNX, nessun merge/CI.
```bash
cd ~/MotoGPS/moto-gps-waveshare
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_android_v72_export.sh
```
Nota storica: durante il pilot era possibile disabilitare BERTino spostando la cartella asset. Dal passaggio a BERTino unico, un APK privo del bundle non offre comandi NLU; non esiste fallback. L'export non riaddestra.


## Android solo BERTino — 01/12/2026
Dopo collaudo utente positivo online e offline, `test/offline-nlu` usa esclusivamente BERTino V7.2 + Kotlin. Il limite segnalato di alcune formulazioni implicite (es. «vorrei mangiare qualcosa») è accettato; nessun ulteriore training. Rimosso fallback Gemma, inferenza LiteRT-LM, downloader e controlli backend GPU. RoadDNA deterministico, meteo compatto, STT Android, geocoding e routing restano invariati. Bundle assente: AI non disponibile, mai fallback. Conservare il bundle locale `platforms/android/app/src/debug/assets/motonlu` e compilare `moto-android test/offline-nlu`; non occorre riesportarlo. Il bundle è ancora solo debug e non è in Git: APK senza asset (incluso release ordinario) non ha NLU. Al primo avvio, la migrazione annulla eventuali download legacy persistenti e rimuove automaticamente soltanto `gemma-4-E2B-it.litertlm` e `gemma-4-E2B-it.litertlm.tmp` da `Android/data/com.motogps.android/files/models/`, come autorizzato dall'utente. Se la rimozione non riesce, ritenta all'avvio successivo. Non cancella mappe, impostazioni, percorsi salvati, asset BERTino o cache condivise. Il codice di registrazione WAV, parser JSON generativo, Copilot L2 e prompt legacy è stato rimosso; restano i tipi condivisi di navigazione e le categorie POI. Non cancellare i dati dell'app. Il branch stabile non viene modificato. Build e audit ELF da verificare sul PC.

## Distribuzione del modello congelato — 02/12/2026

Il collaudo utente dell'APK senza Gemma è positivo: voce, anelli con meteo, POI finali e intermedi. Preferire «Corso Francia Cuneo» a «Corso Francia a Cuneo»; il secondo caso può fallire in geocoding. Non cambiare modello o normalizzazione per ora. La revisione upstream BERTino `90742427dedadb84c393de607c0d66785b59ef51` dichiara MIT. Il modello INT8 collaudato (67.995.625 byte) è sotto 100 MiB. La licenza e l'attribuzione sono predisposte in `src/main/assets/motonlu/LICENSE.txt`.

Il bundle definitivo deve essere versionato in `platforms/android/app/src/main/assets/motonlu/`, incluso in debug e release. Migrazione una tantum da PowerShell nel clone Windows aggiornato, sul ramo test/offline-nlu:
```powershell
git pull --ff-only origin test/offline-nlu
& .\scripts\offline_nlu\stage_frozen_android_bundle.ps1
git status --short
git commit -m "Bundle tested MotoNLU V7.2 INT8 for Android"
git push origin test/offline-nlu
```
Lo script verifica le SHA del bundle locale già collaudato, copia i quattro asset in main, elimina soltanto i duplicati debug dopo verifica e li mette in staging. Controllare che siano i soli file staged prima del commit. Non riesportare. Il commit di preparazione contiene solo la licenza, script e controlli, NON ancora i quattro file binari/JSON: il push dal PC è indispensabile. CI verifica hash e manifest prima della build e gli asset nel debug APK dopo; fino a pubblicazione completa fallirà intenzionalmente. Su altri cloni, rimuovere soltanto eventuali copie debug obsolete dopo verifica del bundle main. In futuro export sperimentali in `$MOTONLU_V72_WORK/android-bundle/motonlu` (default `~/motogps-build/MotoNLU/v72/android-bundle/motonlu`), non sovrascrivere gli asset congelati. Nessun checkpoint PyTorch, corpus o altri pesi in Git. Merge solo dopo APK completo verificato e autorizzazione.
