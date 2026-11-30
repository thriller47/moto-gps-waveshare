# MotoNLU — pilot BERTino (WSL)

Esperimento **solo** su test/offline-nlu. Nessuna integrazione Android. Nessuna modifica alle mappe, alla venv Valhalla o alla venv GLiNER.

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
