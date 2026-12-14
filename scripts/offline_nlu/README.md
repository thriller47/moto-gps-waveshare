# MotoNLU — pilot BERTino (WSL)

Esperimento **solo** su test/offline-nlu. Dal 01/12/2026 BERTino V7.2 è l'unico motore NLU Android su questo ramo. I paragrafi di addestramento e pilot sottostanti sono cronologia e istruzioni riproducibili. Nessuna modifica alle mappe, alla venv Valhalla o alla venv GLiNER.

## Installazione (PC casa, WSL Ubuntu 24.04, CPU)

Dalla radice del repository WSL:

```bash
git fetch origin
git switch test/offline-nlu
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu.sh setup
bash scripts/offline_nlu/run_motonlu.sh generate
```

Se il ramo non esiste localmente: `git switch -c test/offline-nlu --track origin/test/offline-nlu`.
Se manca il modulo venv, installare `sudo apt install python3.12 python3.12-venv` su Ubuntu 24.04. Non utilizzare Python 3.14 per queste versioni fissate. Ambiente dedicato: ~/motonlu-bertino-env. Setup richiede rete e spazio; verificare almeno 8 GB liberi per ambiente, pesi, checkpoint ed esportazioni. Chiudere Android Studio. BERTino viene scaricato al primo train, revisione fissata, da Hugging Face. I pesi PyTorch originali sono circa 273 MB; non confondere con TF e file cache.

## Addestramento

```bash
bash scripts/offline_nlu/run_motonlu.sh train
```

CPU 6 thread, batch 8, max 128 token, 5 epoche, embedding e primi 3 blocchi congelati. Un solo encoder e due teste. I pesi delle teste partono casuali. Valori sperimentali, non ottimizzati. Le sequenze troppo lunghe vengono rifiutate invece di essere troncate. Loss pesate per classi rare, argmax BIO e multilabel a soglia 0.5 con gruppi esclusivi. La confidenza non è calibrata. Nessun geocoding in questa fase. Nessuna integrazione se scarsa qualità.

Checkpoint last.pt alla fine di ogni epoca, best.pt selezionato solo sul validation set per exact match e F1. Per riprendere dopo interruzione:

```bash
bash scripts/offline_nlu/run_motonlu.sh train --resume
```

Per proseguire da 5 a 8 epoche: `bash scripts/offline_nlu/run_motonlu.sh train --resume --epochs 8`. Dataset e impostazioni iniziali devono restare identici. Se si cambia batch, freeze o dataset, iniziare una nuova cartella con MOTONLU_WORK. Un'interruzione prima del primo checkpoint richiede una nuova run. Nessuna stima garantita dei tempi. Su CPU vecchia eventualmente `MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu.sh train --batch 4`, mantenendo stessi parametri al resume.

## Valutazione

```bash
bash scripts/offline_nlu/run_motonlu.sh evaluate
```

Mostra precision/recall/F1 span con ruolo e offset esatti, match completo di tutti i tag e span, mode accuracy, tag F1, errori caso per caso. Il pilot prevede 400 training, 95 validation, 5 regressione. Training/validation sintetici con pool di template e località distinti per gli esempi generati; il seed originale è mantenuto. Il pilot non è un campione rappresentativo di STT reali. 5 casi reali/predisposti sono esclusi da training e scelta del checkpoint. Non usarli per tuning.

Solo quando il risultato validation è soddisfacente:
```bash
bash scripts/offline_nlu/run_motonlu.sh evaluate --regression
```

Non interpretare le predizioni come istruzioni di guida. Anche una destinazione estratta correttamente può essere inesistente; Photon la dovrà verificare. Negazioni, ripensamenti, soglie autostrada e indirizzi completi richiedono test indipendenti più ampi prima dell'uso su strada. Non è previsto confronto numerico automatico con Gemma senza raccogliere output comparabili.

## Esportazione (dopo valutazione)

```bash
bash scripts/offline_nlu/run_motonlu.sh export
```

Produce ONNX FP32 e dinamico INT8 (MatMul/Gather, dove supportato). Confronta predizioni PyTorch/FP32/INT8 su validation, misura dimensioni e SHA256. Gate sperimentale di parità FP32 99%, INT8 95%; non è un gate di accuratezza. Nessuna garanzia che INT8 sia sotto 100 MB, quantizzazione ed export da verificare in pratica. Tokenizer e metadata devono essere distribuiti con il modello, non decodificare subword per ricostruire indirizzi. Latenze misurate sul PC non equivalgono a Samsung.

## Output

Tutto in ~/motogps-build/MotoNLU/pilot (override MOTONLU_WORK), non in git. Log, dataset.jsonl, metadata.json, tokenizer/, encoder_config/, last.pt, best.pt, best_validation.json, validation_report.json, eventuale regression_report.json, eventuale export_report.json. Dopo il primo training condividere best_validation.json e il riepilogo console; non pubblicare checkpoint o artefatti pesanti su GitHub.

**Stato:** codice preparato ma non eseguito dall'assistente. Nessun training, export, test Python o build Android verificato. Il pilot è intenzionalmente piccolo; ampliare e diversificare se necessario.

### Test del generatore (senza training)

```bash
$HOME/motonlu-bertino-env/bin/python scripts/offline_nlu/test_generate_dataset.py
```

Verifica capacità e bilanciamento delle richieste di servizi vicini, conteggi 400/95/5, riproducibilità su tre seed e conservazione dei casi originali. Corretto il pool nearby che prima conteneva soltanto 20 frasi uniche per una quota di 25.


## MotoNLU v2 — corpus da 3.000 frasi

Il pilot originale resta in `~/motogps-build/MotoNLU/pilot`; il v2 usa una nuova cartella `~/motogps-build/MotoNLU/v2`. Non sovrascrive i checkpoint v1, non riprende il training dal checkpoint v1 e non modifica Android. Riutilizza la stessa venv Python e la cache BERTino.

```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v2.sh generate
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh train --batch 4
```

Generate valida e copia il corpus già pubblicato `dataset_v2.jsonl`, poi esegue i test unitari. Non serve Node.js per usare il corpus; il generatore riproducibile opzionale è `node scripts/offline_nlu/generate_dataset_v2.cjs /percorso/dataset.jsonl` (Node 18+). Verifiche previste: 2400 training, 595 nuova validation, 5 regressione originali; 195 STOP_LOCATION nel training, 33 in validation. Dataset sintetico: indirizzi e civici sono esempi linguistici e non dati geografici confermati.

Training v2: stessa architettura e iperparametri di base, 5 epoche; sequenze ridotte dinamicamente ai token effettivi nei batch per ridurre il costo CPU. Il decoder word aggrega gli score BIO dei subword entro ogni parola e usa Viterbi con transizioni BIO valide. I confini delle parole sono vincolati, non viene garantita la completezza dell'indirizzo o l'esattezza del ruolo. Il decoder è salvato nei metadata; v1 usa ancora quello token. Il report include supporto e falsi positivi per ruolo, F1 null se non esistono esempi positivi. Nessun recupero inventato di nomi né regole basate su città specifiche.

Ripresa (dopo almeno un checkpoint):
```bash
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh train --batch 4 --resume
```

Valutazione:
```bash
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh evaluate
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh evaluate --regression
```

Confronto facoltativo del v1 già addestrato sulle STESSE 595 frasi v2 (report in v2/comparison-v1, non sovrascrive i report v1):
```bash
MOTONLU_THREADS=2 bash scripts/offline_nlu/run_motonlu_v2.sh compare-v1 --regression
```

La validazione v1 è stata analizzata e ha guidato la progettazione v2. Le 595 frasi v2 usano nuovi pool di località e nuove formulazioni generate; non sono un test cieco su trascrizioni reali e saranno utilizzate per selezionare il checkpoint. Le cinque regressioni sono già state osservate, conservate senza training. Prima di integrare Android servirà un ulteriore insieme cieco di richieste reali e test di negazione/ambiguità. Non confrontare percentuali di v1 e v2 su dataset diversi come se fossero lo stesso benchmark.

Risultato v1 comunicato dall'utente, epoca 5: exact 60/95, span F1 68,85%, tag F1 96,94%, mode accuracy 94/95; regressione 4/5, tutti e tre gli indirizzi Mondovì esatti, Passo di Paperopoli troncato in Paperopoli. v2 non ancora addestrato. I test Python del v2 non sono stati eseguiti dall'assistente; il corpus è stato generato e verificato in fase di preparazione, il launcher esegue i test prima del training.


## V6 — confronto post-processing sperimentale

Checkpoint, corpus e launcher V6 originali invariati. Nuovo valutatore: pulizia dei bordi degli span con offset coerenti (punteggiatura interna e durate intatte); promozione solo per lista esplicitamente introdotta da "in ordine" e chiusa da "ultima fermata", "destinazione finale" o "arrivo a", senza altre issue, luoghi rifiutati, servizi o testo finale ambiguo. Nessun fallback posizionale generico.

```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v6_post.sh
bash scripts/offline_nlu/run_motonlu_v6_post.sh --suite novel --normalize-input
# opzionale: confronto diagnostico ultima epoca
bash scripts/offline_nlu/run_motonlu_v6_post.sh --checkpoint epoch-5
```

Test unitari prima dell'inferenza, oppure argomento test. Default best.pt e tutte le suite (storica, regressioni, STT, novel, blind 30). Opzione --suite historical|regression|stt|novel|blind. Report in $MOTONLU_WORK/postprocess-v1/<checkpoint>/original/ oppure normalized (default work ~/motogps-build/MotoNLU/v6). Raw e corretto dalla stessa inferenza; report con cambiamenti, repaired, regressed, SHA256 checkpoint. Non sovrascrive i report V6 precedenti; ripetere una combinazione sostituisce solo il relativo report sperimentale. Normalizzazione opt-in valuta input e annotazioni normalizzati, non è ancora mapping di runtime Android. Suite già osservate, non test ciechi. Non usare le 80 frasi riservate. V6.1 (scheduler/accumulo) e V7 (varietà contrastiva) rinviate al confronto. Test Python da eseguire sul PC; nessuna build, export o training eseguito dall'assistente.

## V6.1 — optimizer controlled experiment

Stesso corpus V6 già addestrato, senza rigenerazione: copia byte-identica dataset.jsonl, stt.jsonl e novel.jsonl in ~/motogps-build/MotoNLU/v61. Hash del dataset verificato contro metadata V6; nessuna sovrascrittura di file differenti. Override sorgente MOTONLU_V6_WORK e destinazione MOTONLU_WORK. BERTino base, seed 47, freeze 3, batch fisico 8, accumulo 2 (effettivo 16), encoder LR max 2e-5, teste 1e-4, warmup 10%, cosine decay per update optimizer, 5 epoche fisse. Loss normalizzate per denominatore effettivo di ciascuna testa, ultimo gruppo incluso. Clipping una volta per update. 938 update/epoca, 4690 totali, warmup 469 per 15000 righe. Best selezionato solo su validation storica raw, ogni epoca salvata. Resume conserva scheduler/optimizer e richiede stessa durata totale, batch, accumulo e altri parametri; non estendere una run cosine in corso.

```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v61.sh train
# solo dopo interruzione con almeno un checkpoint:
bash scripts/offline_nlu/run_motonlu_v61.sh train --resume
# dopo training:
bash scripts/offline_nlu/run_motonlu_v61.sh post
bash scripts/offline_nlu/run_motonlu_v61.sh post --suite novel --normalize-input
```

Test meccanica accumulo, denominatori e scheduler prima del training, senza download del modello durante i test. Output V6.1 separati; test Python e training da eseguire sul PC. Confronto post-processing v2: promozione esplicita continua a correggere il ruolo, ma conserva richiesta di revisione (postprocess_destination_review) perché gli span possono contenere località fuse. Report sotto postprocess-v2, non sovrascrive v1. V6 post-v1: storico 97%, STT 94,5%, novel 77,56%, novel normalizzato 71,33%, blind 86,67%, regressioni 4/5, zero regressioni Full Exact osservate; un caso STT parzialmente corretto aveva perso richiesta di conferma. V7 corpus misto/contrastivo da valutare successivamente. 80 frasi riservate non utilizzate.


## V7 — corpus più piccolo e misto

Esperimento da BERTino base, stessi iperparametri V6.1. 8000 train, 400 validation storiche e 5 regressioni invariate; STT 400 e novel 450 copiati byte per byte da V6. Fonte: V6 già addestrata, hash dataset verificato. 4000 replay selezionati con round-robin sugli scheletri (entità mascherate e tag), conservando gli esempi utente già ammessi in V6, e 4000 esempi nuovi con oltre 100 formulazioni contrastive. 4800 STT/3200 naturali esatti: per replay naturale recupero originale V4/utente solo se normalizzazione e annotazioni coincidono; eventuale quota mancante compensata nei nuovi esempi. Quote di generazione: route 2000, reject 1500, address 1200, preference 1100, service/tourism 1000, noaction 700, loop/duration 500. Famiglie non sono etichette semantiche esclusive. Tutti i tag/ruoli devono comparire; audit con conteggi e scheletri, esclusione collisioni normalizzate con validation/regressioni/novel/STT/blind e V2 held-out. Non elimina ogni quasi duplicato, non verifica geografia, esempi sintetici. Le 80 frasi riservate non sono nel repo e non vengono usate. Novel già osservato: confronto diagnostico, non test cieco. Riduzione e composizione cambiano insieme.

```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v7.sh generate
bash scripts/offline_nlu/run_motonlu_v7.sh train
# dopo interruzione, stesso piano:
bash scripts/offline_nlu/run_motonlu_v7.sh train --resume
# dopo training:
bash scripts/offline_nlu/run_motonlu_v7.sh post
bash scripts/offline_nlu/run_motonlu_v7.sh post --suite novel --normalize-input
```

Default ~/motogps-build/MotoNLU/v7, sorgente ~/motogps-build/MotoNLU/v6, override MOTONLU_WORK e MOTONLU_V6_WORK. Nessuna sovrascrittura corpus differente; corpus_audit.json con SHA e statistiche. Test template e optimizer prima di generate/train. Batch 8, accumulo 2, seed 47, encoder 2e-5, teste 1e-4, cosine con warmup 10%, 5 epoche (500 update/epoca, 2500 totali, 250 warmup). Best raw storica; post-v2 invariato. V6/V6.1 intatti. Test Python/generazione/training da verificare sul PC, nessuna build CI/Android/ESP32.

**V7 fix generazione:** rotazione round-robin anche se il candidato è duplicato o escluso; dopo 256 mancate accettazioni consecutive il template viene ritirato e la quota redistribuita nella stessa famiglia. Nessuna deroga al dedup o alle quote. Audit `retired_templates` e riepilogo per famiglia; non certifica l'esaurimento matematico di tutte le combinazioni. Se l'intera famiglia non raggiunge la quota, errore esplicito. Test automatici aggiunti.


## V7.1 — contrasto destinazione/tappa/sosta
V7 utente: best ep5 91% storico raw/93% post, STT 91,50% raw e post, novel 76,89%, novel normalizzato 81,11%, blind 26/30, regressioni 4/5. Novel normalizzato: STOP_LOCATION 25 FP, F1 65,75%, modalità 100%, rejected F1 96,15%. V7.1 conserva 7520/8000 righe V7 e sostituisce 300 route base +180 service lungo percorso, priorità a scheletri ripetuti. 54 nuove formulazioni con contrasti geografici con/senza ricerca servizi, più toponimi composti; nessun esempio held-out copiato, 20 user train conservati, 80 riservati esclusi. Quote famiglia e formati 4800 STT/3200 naturali esatte. Nessun cambio a modello, loss, post-processing, iperparametri. Riparte da BERTino base; output v71 separato, fonte v7 verificata via SHA. Test schema e dedup, audit rimozioni/aggiunte e conteggi ruoli. Non ancora eseguito dall'assistente, da verificare su PC.
```bash
git pull --ff-only origin test/offline-nlu
bash scripts/offline_nlu/run_motonlu_v71.sh train
bash scripts/offline_nlu/run_motonlu_v71.sh post
bash scripts/offline_nlu/run_motonlu_v71.sh post --suite novel --normalize-input
```
Default ~/motogps-build/MotoNLU/v71; sorgente MOTONLU_V7_WORK (default ~/motogps-build/MotoNLU/v7). train genera automaticamente se necessario; generate separato opzionale, train --resume solo con checkpoint.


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
