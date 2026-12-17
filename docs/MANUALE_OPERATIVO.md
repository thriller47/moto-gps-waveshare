# Moto Chat GPS — Manuale operativo

**Aggiornato:** 17 dicembre 2026 · **Repository:** thriller47/moto-gps-waveshare · **Branch stabile:** valhalla (display consolidato, PR #82 integrata).

## BERTino V9g.2 — confronto congelato con originale e 12k (17/12/2026)

Il training V9g.2 è concluso. Non riaddestrare né rigenerare corpus o
training-report. I tre best.pt e relative metadata/tokenizer devono
rimanere nelle rispettive cartelle train-v9d2-B, train-v9f4-12k-matched,
train-v9g2. Il nuovo pin del modello 4k proviene dal report utente.
Valutazione a pesi congelati: selection195, challenge45, 5279 positivi
legacy (testo originale e copia normalizzata) e moto64 normalizzata.
Greedy e Viterbi in ciascun report. Poi export di 72 scenari V9f.2
normalizzati, 64 inferenze distinte e 8 coppie di stato per modello.
Gli ZIP contengono emissioni e operandi, non pesi. Non selezionare
nuovi checkpoint o soglie usando gli holdout.

Da WSL nel worktree V9:

```bash
(
set -e
cd /mnt/c/MotoGPS/moto-gps-v9
test "$(git branch --show-current)" = bertino-v9-unified
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
WORK="$HOME/motogps-build/MotoNLU/v9-unified"
S=scripts/offline_nlu
OUT=$(mktemp -d /mnt/c/MotoGPS/bertino-v9g2-confronto-XXXXXX)
"$PY" -B "$S/test_v9g_policy.py"
"$PY" -B "$S/test_v9g_schedule.py"
for C in baseline 12k v9g2; do
    "$PY" -B -u "$S/evaluate_v9g1.py" --work "$WORK" \
      --candidate-dir "$WORK/candidate-v9g1" --checkpoint "$C" --threads 6 \
      --out "$OUT/eval-$C.json"
    "$PY" -B -u "$S/evaluate_v9e5.py" export --v9f2 \
      --normalized-checkpoint "$C" --work "$WORK" --threads 6 \
      --out "$OUT/policy-$C.zip"
done
"$PY" -B -m zipfile -c "${OUT}.zip" "$OUT"/*.json "$OUT"/policy-*.zip
echo "Report: ${OUT}.zip"
)
```

Condividere solo lo ZIP finale. Il replay Kotlin sarà eseguito
dall'assistente sui bundle; nessun JDK/Kotlin richiesto per l'export.
Facoltativamente, con JDK21, kotlinc e org.json disponibili, eseguire
per ciascun C il comando seguente con OUT impostato alla cartella
creata sopra:

```bash
python3 -B scripts/offline_nlu/evaluate_v9e5.py check --v9f2 \
  --normalized-checkpoint "$C" --bundle "$OUT/policy-$C.zip" \
  --json-jar /mnt/c/MotoGPS/json-20240303.jar \
  --out "$OUT/guard-$C.json"
```

I test puri e il replay gold sintetico JVM sono verificati. L'export
reale richiede i pesi sul PC WSL, non disponibili qui. Una preview
non è un'esecuzione; falso intento raw, errore operandi, preview
indesiderata e copertura sono metriche distinte. Non promuovere il
modello soltanto per le metriche della validation di selezione.

## BERTino V9g.2 — stesse 4000 frasi, budget matched (17/12/2026)

Usare WSL nel worktree V9 già usato per V9g.1. Non rigenerare il corpus,
non riprendere il suo checkpoint: V9g.2 riparte da V7.2 con le tre teste
V9 iniziali identiche; stesso train/validation normalizzati, batch, seed,
loss e LR. Varia solo l'orizzonte cosine (332 warmup, 3327 update).
Il trainer verifica i pin dei file, e non sovrascrive output esistenti.
Rischio: 13,308 passaggi equivalenti sul corpus possono sovradattare.
Le tre validazioni di selezione sono a 1109/2218/3327 update, quindi il
campo best_epoch identifica uno stadio e non un passaggio sul corpus.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9 &&
test "$(git branch --show-current)" = bertino-v9-unified &&
git pull --ff-only origin bertino-v9-unified &&
PY="$HOME/motonlu-bertino-env/bin/python" &&
WORK="$HOME/motogps-build/MotoNLU/v9-unified" &&
V72="$HOME/motogps-build/MotoNLU/v72" &&
S=scripts/offline_nlu &&
OUT="$WORK/train-v9g2" &&
"$PY" -B "$S/test_v9g_schedule.py" &&
"$PY" -B "$S/test_v9_validation_source.py" &&
"$PY" -B "$S/test_v9_training.py" &&
"$PY" -B "$S/test_v9f4_resume.py" &&
"$PY" -B -u "$S/train_motonlu_v9.py" train --v9g2 --budget matched \
  --pilot "$WORK/candidate-v9g1" --v72 "$V72" --threads 6 \
  --variant B --out "$OUT" &&
"$PY" -B -m zipfile -c /mnt/c/MotoGPS/bertino-v9g2-results.zip \
  "$OUT/training-report.json" "$OUT"/validation-epoch-*.json
```

Condividere `C:\MotoGPS\bertino-v9g2-results.zip` (non i pesi).
Tempo optimizer stimato ~51 minuti sul PC del precedente training;
non una misura V9g.2. Se interrotto dopo uno stadio salvato, ripetere
solo il comando train con `--resume` (stesse identiche opzioni e output),
poi il comando ZIP; se nessuno stadio salvato scegliere una nuova
directory pulita o conservare e rinominare quella parziale prima del
riavvio. Niente ripresa dal modello g1. I test torch devono passare
prima di avviare il training. Non lanciare valutazioni holdout per tuning.

Facoltativamente, dopo il training, solo replay di selezione:

```bash
"$PY" -B -u "$S/evaluate_v9g1.py" --work "$WORK" \
  --candidate-dir "$WORK/candidate-v9g1" --checkpoint v9g2 --threads 6 \
  --selection-only --out /mnt/c/MotoGPS/bertino-v9g2-selection.json
```

La modalità e il valutatore sono nuovi; i test Python puri sono passati,
ma i comandi torch e il training reale sono da verificare su WSL.
Nessun cambio Android/ESP32, build o integrazione automatica.

## BERTino V9g.1 — corpus essenziale e training B (17/12/2026)

Da WSL nel worktree V9. Conservare le cartelle V9 originali e il checkpoint
V7.2, già usati nelle fasi precedenti. Il generatore riproduce 4000 righe
normalizzate, verifica i pin e non sovrascrive corpus diversi. V9g.1 cambia
solo il training offline; un nuovo output evita di toccare V9-B o V9f.4.
La suite moto64 resta esclusa dalla selezione; la validation195 originale
resta intatta, la copia normalizzata è la sola usata per il checkpoint.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9 &&
git pull --ff-only origin bertino-v9-unified &&
PY="$HOME/motonlu-bertino-env/bin/python" &&
WORK="$HOME/motogps-build/MotoNLU/v9-unified" &&
V72="$HOME/motogps-build/MotoNLU/v72" &&
S=scripts/offline_nlu &&
"$PY" -B "$S/test_prepare_v9g1.py" &&
"$PY" -B "$S/test_v9_validation_source.py" &&
"$PY" -B "$S/test_v9f4_schedule.py" &&
"$PY" -B "$S/test_v9_training.py" &&
"$PY" -B "$S/test_v9f4_resume.py" &&
"$PY" -B "$S/prepare_v9g1.py" --work "$WORK" --out "$WORK/candidate-v9g1" &&
"$PY" -B -u "$S/train_motonlu_v9.py" smoke --v9g1 \
  --pilot "$WORK/candidate-v9g1" --v72 "$V72" --threads 6 &&
"$PY" -B -u "$S/train_motonlu_v9.py" train --v9g1 \
  --pilot "$WORK/candidate-v9g1" --v72 "$V72" --threads 6 \
  --variant B --out "$WORK/train-v9g1" &&
cp "$WORK/train-v9g1/training-report.json" /mnt/c/MotoGPS/bertino-v9g1-report.json
```

Il primo smoke tokenizza tutte le 4195 righe con i due tokenizer pin e
fa quattro update su B senza salvare checkpoint; il training effettivo
parte da zero, 250 update/epoca, 75 warmup, 750 totali. Se un comando
fallisce non proseguire; inviare l'errore. Se interrotto dopo la prima
validazione, ripetere il solo comando train con `--resume`; se prima,
usare un'altra cartella di output. Conservare gli snapshot. Condividere
solo `C:\MotoGPS\bertino-v9g1-report.json` (non i pesi).

Dopo il congelamento del candidato, il confronto raw e normalizzato
sugli stessi testi si può eseguire separatamente per ciascun modello:

```bash
for C in baseline 12k v9g1; do
  "$PY" -B -u "$S/evaluate_v9g1.py" --work "$WORK" \
    --candidate-dir "$WORK/candidate-v9g1" --checkpoint "$C" --threads 6 \
    --out "/mnt/c/MotoGPS/bertino-v9g1-eval-$C.json" || break
done
```

I tre checkpoint devono essere disponibili. Scegliere nuovi nomi report
per una ripetizione. Non usare risultati moto64 per tuning. Confronto
solo testuale, nessuna misura policy/Android. Prima di promuovere il
modello sono necessari replay V9f.2 col suo hash reale e controlli JVM,
ONNX e Android. Il generatore e i pin sono verificati localmente; i
comandi con torch e i checkpoint effettivi sono da eseguire su WSL.

## BERTino V9f.5 — valutazione del checkpoint 12k selezionato

Da WSL, usare il checkpoint train-v9f4-12k-matched con best_update 2218.
Il valutatore verifica hash del file training-report.json e di best.pt.
Non riaddestrare, non rigenerare il report di training. Confronta
validation195, 5279 positivi legacy e suite congelata V9f.2. I risultati
servono alla valutazione, non alla selezione di nuovi checkpoint.
Non modifica pesi o Android. Inferenza reale da verificare su WSL.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9 &&
git pull --ff-only origin bertino-v9-unified &&
PY="$HOME/motonlu-bertino-env/bin/python" &&
WORK="$HOME/motogps-build/MotoNLU/v9-unified" &&
S=scripts/offline_nlu &&
"$PY" -B "$S/test_v9f5_candidate.py" &&
"$PY" -B -u "$S/evaluate_v9e1.py" --reduced12k --work "$WORK" --threads 6 &&
cp "$WORK/evaluation-v9f5-12k/report.json" /mnt/c/MotoGPS/bertino-v9f5-legacy.json &&
"$PY" -B -u "$S/evaluate_v9e5.py" export --reduced12k --v9f2 \
  --work "$WORK" --out /mnt/c/MotoGPS/bertino-v9f5-scenari.zip --threads 6
```

Condividere bertino-v9f5-legacy.json e bertino-v9f5-scenari.zip.
Il controllo JVM facoltativo usa evaluate_v9e5.py check --reduced12k
--v9f2 con gli stessi argomenti bundle/out/json-jar delle sezioni
precedenti. Se si ripete l'export, scegliere un nome ZIP libero.

## BERTino V9f.4 — training candidato 12000

Da WSL, nel worktree V9, usare l'ambiente PyTorch già impiegato per
V9-B. Il primo confronto mantiene gli stessi 3327 aggiornamenti e
gli stessi tre istanti di validazione del riferimento. La procedura
genera i corpus se assenti e ne verifica gli hash anche se già presenti;
poi esegue test optimizer e resume prima del training. I pesi originali
V7.2 devono essere disponibili. Training reale da verificare su WSL.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9 &&
git pull --ff-only origin bertino-v9-unified &&
PY="$HOME/motonlu-bertino-env/bin/python" &&
WORK="$HOME/motogps-build/MotoNLU/v9-unified" &&
V72="$HOME/motogps-build/MotoNLU/v72" &&
S=scripts/offline_nlu &&
"$PY" -B "$S/test_v9f4_schedule.py" &&
"$PY" -B "$S/test_v9_training.py" &&
"$PY" -B "$S/test_v9f4_resume.py" &&
"$PY" -B "$S/prepare_v9f3.py" --work "$WORK" \
  --out "$WORK/reduced-v9f3" --v72-dataset "$V72/dataset.jsonl" &&
"$PY" -B -u "$S/train_motonlu_v9.py" train \
  --pilot "$WORK/reduced-v9f3/12000" --reduced-size 12000 --budget matched \
  --validation-dir "$WORK/validation-v9d1" --v72 "$V72" --threads 6 \
  --variant B --out "$WORK/train-v9f4-12k-matched" &&
cp "$WORK/train-v9f4-12k-matched/training-report.json" /mnt/c/MotoGPS/bertino-v9f4-12k-report.json
```

Condividere solo C:\MotoGPS\bertino-v9f4-12k-report.json. Non caricare i
pesi. Il trainer richiede output vuoto o --resume con metadati identici.
Se interrotto dopo una validazione, ripetere il solo comando train
con --resume e poi copiare il report. Se interrotto prima del primo
checkpoint, usare una nuova cartella. Mantenere qualche GiB libero per
gli snapshot e optimizer. Non cambiare thread, budget o dimensione
durante resume. Il file best.pt viene materializzato al termine;
last.pt è lo stato dell'ultima validazione. Non rimuovere i best-stage
finché serve il resume. Opzione --budget epochs per un esperimento
separato (2250 update a 12000, 1875 a 10000), sempre con altro output.
Il confronto matched usa 3 stadi di validazione, non 3 veri passaggi
sul corpus ridotto.

## BERTino V9f.3 — rigenerazione dei due corpus ridotti

Da WSL, con i corpus V9 già presenti (candidate-v9b, pilot-v9b1,
validation-v9d1) e il dataset originale V7.2. Nessun checkpoint richiesto.
La procedura verifica gli hash, genera due sottoinsiemi, rifiuta output
preesistenti differenti. I file restano fuori da Git. Verificata in Linux
sui corpus ricostruiti.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9 &&
git pull --ff-only origin bertino-v9-unified &&
python3 -B scripts/offline_nlu/test_prepare_v9f3.py &&
python3 -B scripts/offline_nlu/prepare_v9f3.py \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" \
  --out "$HOME/motogps-build/MotoNLU/v9-unified/reduced-v9f3" \
  --v72-dataset "$HOME/motogps-build/MotoNLU/v72/dataset.jsonl"
```

Output in reduced-v9f3/10000/train.jsonl, 12000/train.jsonl e report.json.
Se V7.2 risiede altrove, indicare il percorso originale verificato.
Il trainer V9d.2 resta vincolato al vecchio corpus: attendere la fase
V9f.4 per i comandi di training dei candidati.

## BERTino V9f.2 — esportazione della suite riservata

Da WSL, con l'ambiente e le cartelle candidate-v9b, pilot-v9b1,
validation-v9d1 e train-v9d2-B già usate per V9. Il comando legge il
checkpoint esistente, non addestra. Usare un nome ZIP libero.
L'audit viene eseguito automaticamente. Le frasi private non servono.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9 &&
git pull --ff-only origin bertino-v9-unified &&
"$HOME/motonlu-bertino-env/bin/python" -B -u scripts/offline_nlu/evaluate_v9e5.py export --v9f2 \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" \
  --out /mnt/c/MotoGPS/bertino-v9f2.zip --threads 6
```

Condividere solo C:\MotoGPS\bertino-v9f2.zip per la verifica. Contiene
le predizioni e i dati per il replay, senza pesi. Attesi 72 scenari e
64 inferenze. Export reale ancora da verificare. Per il controllo locale
facoltativo con i prerequisiti JVM della sezione V9f.1, usare

```bash
python3 -B scripts/offline_nlu/evaluate_v9e5.py check --v9f2 \
  --bundle /mnt/c/MotoGPS/bertino-v9f2.zip \
  --json-jar /mnt/c/MotoGPS/json-20240303.jar --out /mnt/c/MotoGPS/f2-report.json
```

## BERTino V9f.1 — replay facoltativo su Linux o WSL

Nessuna nuova esportazione necessaria. L'audit V9f include ora
`cap_sensitivity`, una simulazione di riduzione senza modificare i file.
Per ripetere i controlli JVM servono Python 3.12, JDK 21, kotlinc 1.9
nel PATH e, per V9e.5/7, il JAR org.json 20240303. Verificato su Linux.
Esempio WSL con archivi e JAR disponibili in C:\MotoGPS dopo il pull
indicato sotto. Usare percorsi di output nuovi e privati.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
DIR=/mnt/c/MotoGPS
S=scripts/offline_nlu
python3 -B "$S/verify_v9e4.py" --v9f1 --bundle "$DIR/bertino-v9e3.zip" --out "$DIR/f1-e3.json"
python3 -B "$S/evaluate_v9e5.py" check --v9f1 --bundle "$DIR/bertino-v9e5.zip" --json-jar "$DIR/json-20240303.jar" --out "$DIR/f1-e5.json"
python3 -B "$S/evaluate_v9e5.py" check --v9f1 --bundle "$DIR/bertino-v9e7.zip" --personal "$DIR/bertino-v9e7.txt" --json-jar "$DIR/json-20240303.jar" --out "$DIR/f1-e7.json"
```

Senza `--v9f1` resta attiva la politica di confronto precedente.
Il report personale contiene testo privato. Tenere fuori da Git.

## BERTino V9f — audit facoltativo da WSL

Eseguito in ambiente Linux sui due split ricostruiti e verificati per hash.
Usa solo Python standard e i dati locali pilot-v9b1 e validation-v9d1.
Stampa statistiche aggregate su terminale. Non richiede pesi o frasi personali.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9 &&
git pull --ff-only origin bertino-v9-unified &&
python3 -B scripts/offline_nlu/test_audit_v9f.py &&
python3 -B scripts/offline_nlu/audit_v9f.py --work "$HOME/motogps-build/MotoNLU/v9-unified"
```

## BERTino V9e.7 — test personale da WSL

Salvare il file annotato privato in C:\MotoGPS\bertino-v9e7.txt
senza modificarlo. Il file e lo ZIP contengono le frasi personali.
Mantenerli fuori dal repository. Da WSL eseguire

```bash
cd /mnt/c/MotoGPS/moto-gps-v9 &&
git pull --ff-only origin bertino-v9-unified &&
"$HOME/motonlu-bertino-env/bin/python" -B -u scripts/offline_nlu/evaluate_v9e5.py export \
  --personal /mnt/c/MotoGPS/bertino-v9e7.txt \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" \
  --out /mnt/c/MotoGPS/bertino-v9e7.zip --threads 6
```

Condividere privatamente lo ZIP risultante. Se esiste già usare
un nome nuovo. Verifica JVM sintetica eseguita, export reale da
eseguire sul PC con checkpoint B. Nessun nuovo training.

## BERTino V9e.5 — export nuovo benchmark (16/12/2026)

Eseguire da **WSL Ubuntu**, nello stesso worktree e ambiente
Python del training V9, con checkpoint B già presente. Non
riaddestrare, non rigenerare il dataset, non avviare Android Studio.

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
"$HOME/motonlu-bertino-env/bin/python" -B -u scripts/offline_nlu/evaluate_v9e5.py export \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" \
  --out /mnt/c/MotoGPS/bertino-v9e5.zip --threads 6
```

Condividere `C:\MotoGPS\bertino-v9e5.zip`. Se il file esiste,
scegliere un nome nuovo con `--out`. L'export non include i pesi,
esegue solo 64 inferenze CPU e conserva 72 scenari incluse 8
variazioni di stato. Il controllo JVM (confronto anche col mapper
route già presente) verrà effettuato qui, senza installare Kotlin
sul PC utente. Test locale sintetico completato, non inferenza
reale: rilevato limite comune sul consenso plurale allo sterrato.
Il guard V9e.4 e il modello B restano congelati fino a misura
reale; non installare ancora V9 su Android. Dettagli in
[README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9e.4 — verifica policy, senza nuovo training (16/12/2026)

Replay del già esportato `C:\MotoGPS\bertino-v9e3.zip`: eseguito
qui con esito positivo (243/243 parità BIO/span, 48/48 esiti
attesi, 28/28 preview concordanti sulle annotazioni note, 0
preview indesiderate). 66 nuovi contrasti policy passati. Il
modello B e le predizioni grezze sono gli stessi di V9e.3. Non
rigenerare il ZIP, non fare training, non compilare Android.

Riproduzione facoltativa da WSL **solo se** `kotlinc` e `java`
sono già nel PATH (nessun bisogno di installarli per ripetere
un test già eseguito):

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
"$HOME/motonlu-bertino-env/bin/python" -B scripts/offline_nlu/verify_v9e4.py \
  --bundle /mnt/c/MotoGPS/bertino-v9e3.zip \
  --out /mnt/c/MotoGPS/bertino-v9e4-report.json
```

Il report deve avere un nome non esistente. `v9e4.acceptance_passed`
deve essere true; i due errori linguistici delle preview recuperate
restano conteggiati nel raw, distinto dall'accordo post-policy.
Guard ancora sperimentale, PREVIEW non autorizza esecuzione;
nessuna prova reale Android. Dettagli e limiti in [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9e.3 — benchmark pipeline (16/12/2026)

Dal worktree V9, export logits reali senza Kotlin/Android:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B -u scripts/offline_nlu/evaluate_v9e3.py export \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" \
  --out /mnt/c/MotoGPS/bertino-v9e3.zip --threads 6
```

Condividere `C:\MotoGPS\bertino-v9e3.zip` (nessun checkpoint).
Usare un nome nuovo se il file esiste. Check JVM qui o
facoltativamente su PC con kotlinc/java; comandi in
[README V9](../scripts/offline_nlu/README_v9.md).
Test locale sintetico completo 243/243 e 48/48 esiti guard gold
passati; inferenza reale ancora da verificare. Nessuna azione
sul navigatore, nessun training o build.

## BERTino V9e.2 — prototipo Kotlin (16/12/2026)

Test JVM locali effettivamente passati: 102 percorsi BIO, 22 scenari
guard, 500/500 parità sintetica Python/Kotlin. Riproduzione facoltativa
solo se `kotlinc` e `java` sono già disponibili in PATH:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
"$HOME/motonlu-bertino-env/bin/python" -B scripts/offline_nlu/verify_v9e2.py
```

Nessuna build Android necessaria. Non installare altri strumenti solo
per ripetere il test già eseguito. Prototipo non collegato al runtime,
PREVIEW non autorizza esecuzione; V9e.3 parità logits reali e verifica
policy su contesti espliciti ancora pendenti. Nessun training.
Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9e.1 — decoder BIO vincolato (16/12/2026)

Baseline sperimentale V9-B congelata, A conservato. Da worktree V9:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_v9_bio.py && \
"$PY" -B -u scripts/offline_nlu/evaluate_v9e1.py \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" --threads 6
```

Condividere `evaluation-v9e1/report.json`. Confronto greedy/Viterbi
su stessi logits, validation195 e 5279 positivi legacy; challenge
non letta. 6 test locali decoder passati; CLI reale da verificare.
Nessun training, salvataggio pesi o modifica Kotlin in questa fase.
Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9d.3 — valutazione congelata (15/12/2026)

Training A/B completato (report utente), epoca migliore 3 per entrambi.
Da worktree V9:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_evaluate_v9d3.py && \
"$PY" -B -u scripts/offline_nlu/evaluate_v9d3.py \
  --work "$HOME/motogps-build/MotoNLU/v9-unified" --threads 6
```

Condividere `evaluation-v9d3/report.json` nel work V9-unified.
Quattro test helper passati localmente; inferenza reale non ancora
eseguita. Nessun nuovo training. Challenge45 e 5279 positivi legacy
proiettati; 1070 negativi storici riportati separatamente, non gold
unificato. Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9d.2 — training A/B (15/12/2026)

Validation195 confermata WSL. Eseguire sequenzialmente:

```bash
cd /mnt/c/MotoGPS/moto-gps-v9
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
WORK="$HOME/motogps-build/MotoNLU/v9-unified"
"$PY" -B scripts/offline_nlu/test_v9_validation_source.py && \
"$PY" -B -u scripts/offline_nlu/train_motonlu_v9.py train \
  --pilot "$WORK/pilot-v9b1" --validation-dir "$WORK/validation-v9d1" \
  --v72 "$HOME/motogps-build/MotoNLU/v72" --threads 6 \
  --variant A --out "$WORK/train-v9d2-A" && \
"$PY" -B -u scripts/offline_nlu/train_motonlu_v9.py train \
  --pilot "$WORK/pilot-v9b1" --validation-dir "$WORK/validation-v9d1" \
  --v72 "$HOME/motogps-build/MotoNLU/v72" --threads 6 \
  --variant B --out "$WORK/train-v9d2-B"
```

Condividere i due training-report.json. Per riprendere dopo un checkpoint
di fine epoca ripetere il comando della singola variante con --resume.
Directory nuove e vuote; non scrivere log dentro prima di avviare.
Quattro test nuovi da eseguire; training completo non verificato qui.
Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9d.1 — validation estesa (15/12/2026)

Smoke optimizer A/B confermato dall'utente, pass=true, nessun checkpoint.
Nel worktree `/mnt/c/MotoGPS/moto-gps-v9`:

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_prepare_v9d1.py && \
"$PY" -B scripts/offline_nlu/prepare_v9d1.py --pilot "$HOME/motogps-build/MotoNLU/v9-unified/pilot-v9b1" --base "$HOME/motogps-build/MotoNLU/v9-unified/candidate-v9b" --out "$HOME/motogps-build/MotoNLU/v9-unified/validation-v9d1"
```

Condividere report.json. Attesi 195 casi, 13 per intento; train e
challenge invariati. CLI completa ancora da verificare; quattro test
locali con helper ricostruiti passati. Non avviare il trainer ancora
vincolato al pilot45. Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9d.0 — smoke optimizer A/B (15/12/2026)

Dal worktree `/mnt/c/MotoGPS/moto-gps-v9`, con pilot V9b.1 già generato:

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_evaluate_v9.py && \
"$PY" -B scripts/offline_nlu/test_v9_training.py && \
"$PY" -B scripts/offline_nlu/train_motonlu_v9.py smoke --pilot "$HOME/motogps-build/MotoNLU/v9-unified/pilot-v9b1" --v72 "$HOME/motogps-build/MotoNLU/v72" --threads 6
```

Condividere report finale. 5 test locali optimizer passati; CLI solo
compilata sintatticamente, smoke reale da verificare. Quattro chiamate
optimizer per encoder (warmup abbreviato); nessun checkpoint salvato.
Non avviare training completo prima di ampliare validazione indipendente.
Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9c.2 — metriche A/B (15/12/2026)

Preflight reale confermato dall'utente: pass=true, 17.774 tokenizzazioni
identiche, gradienti e architetture OK. Nel worktree V9:

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_evaluate_v9.py
```

Test sintetici delle metriche 8/8 verificati localmente. Nessun nuovo
dataset da generare; nessun trainer o training in questa fase.
Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9c — preflight modello (15/12/2026)

Dal worktree `/mnt/c/MotoGPS/moto-gps-v9`, con V9b.1 già generato:

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_motonlu_v9.py && \
"$PY" -B scripts/offline_nlu/test_v9_vocab.py && \
"$PY" -B scripts/offline_nlu/preflight_motonlu_v9.py --pilot "$HOME/motogps-build/MotoNLU/v9-unified/pilot-v9b1" --v72 "$HOME/motogps-build/MotoNLU/v72" --threads 4
```

Condividere output. Sei test locali con encoder fittizio superati; preflight
reale ancora da verificare. Se manca originale BERTino in cache, aggiungere
`--allow-download` per scaricare revisione pin. Nessun training né scrittura
checkpoint. Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9b.1 — pilot contrasti (15/12/2026)

Dal worktree `/mnt/c/MotoGPS/moto-gps-v9` (non checkout Android), con V9b già generato:

```bash
git pull --ff-only origin bertino-v9-unified
PY="$HOME/motonlu-bertino-env/bin/python"
"$PY" -B scripts/offline_nlu/test_prepare_unified_v9b1.py && \
"$PY" -B scripts/offline_nlu/prepare_unified_v9b1.py --base "$HOME/motogps-build/MotoNLU/v9-unified/candidate-v9b" --out "$HOME/motogps-build/MotoNLU/v9-unified/pilot-v9b1"
```

Condividere report.json. Previsti 17.729 train, 45 validation, 45 challenge,
773 diagnostici legacy positivi. Nessun nuovo ZIP da scaricare. Pilot
sintetico, non training-ready definitivo; 6 test locali passati, CLI
completa WSL da verificare. Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9b — corpus candidato (15/12/2026)

Dal worktree separato V9, non dal checkout Android. Conservare il file
bertino-v9b-revisione.zip nella home WSL (senza estrarlo).

```bash
git pull --ff-only origin bertino-v9-unified
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
"$PY" scripts/offline_nlu/test_build_unified_v9.py
"$PY" scripts/offline_nlu/build_unified_v9.py --v72 "${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}" --v8e "${MOTONLU_V8E_WORK:-$HOME/motogps-build/MotoNLU/v8e-contextual}" --review "$HOME/bertino-v9b-revisione.zip" --out "$HOME/motogps-build/MotoNLU/v9-unified/candidate-v9b"
```

Condividere corpus_report.json; nessun training in questa fase. Otto test
unitari e conversione dei corpus caricati passati, screening storico V5/V2
completo via CLI ancora da verificare. Vedi [README V9](../scripts/offline_nlu/README_v9.md).

## BERTino V9 Unified — audit iniziale (15/12/2026)

Esperimento separato, non sostituisce il modello Android. Da WSL, checkout pulito:
```bash
git fetch origin
git switch --track origin/bertino-v9-unified
# Se il branch locale esiste già: git switch bertino-v9-unified
git pull --ff-only origin bertino-v9-unified
PY="${MOTONLU_VENV:-$HOME/motonlu-bertino-env}/bin/python"
"$PY" scripts/offline_nlu/test_audit_unified_v9.py
"$PY" scripts/offline_nlu/audit_unified_v9.py --v72 "${MOTONLU_V72_WORK:-$HOME/motogps-build/MotoNLU/v72}" --v8e "${MOTONLU_V8E_WORK:-$HOME/motogps-build/MotoNLU/v8e-contextual}" --out "$HOME/motogps-build/MotoNLU/v9-unified/audit"
```
Condividere corpus_audit.json per revisione; nessun training in questa fase.
Vedi [contratto V9a](../scripts/offline_nlu/README_v9.md).

## Aggiornamento launcher Shadow — `android-render-offload` (11/12/2026)

Il launcher globale è installato fuori dal checkout: per aggiungere `-RenderShadow` occorre aggiornare sia lo script locale sia il blocco del profilo PowerShell. Chiudere eventuali build/monitor in corso; da PowerShell Windows, checkout pulito:

~~~powershell
& {
    Set-Location 'C:\MotoGPS\moto-gps-waveshare' -ErrorAction Stop
    git fetch origin
    if ($LASTEXITCODE -ne 0) { throw 'Fetch fallito' }
    git switch android-render-offload
    if ($LASTEXITCODE -ne 0) { throw 'Cambio branch fallito' }
    git merge --ff-only origin/android-render-offload
    if ($LASTEXITCODE -ne 0) { throw 'Aggiornamento fallito' }
    .\install-moto-commands.ps1
}
~~~

Chiudere e riaprire PowerShell. Verificare `(Get-Command moto-esp32).Parameters.ContainsKey('RenderShadow')` (True). L'installazione non compila né flasha. Solo quando autorizzato il collaudo: `moto-esp32 android-render-offload COM4 -RenderShadow` oppure aggiungere `-BuildOnly` per compilare senza flash. Senza `-RenderShadow` il launcher imposta OFF sul ramo che supporta l'esperimento, anche con cache CMake precedente. Per i branch senza supporto il flag deve essere omesso. Shadow e replay embedded sono incompatibili. Firmware shadow e test end-to-end ancora da verificare; display legacy invariato. Non è necessario aggiornare Android per la sola reinstallazione dei comandi.

## E-INT2a — selettore prova di parità 2D

Nel firmware sperimentale `-RenderShadow` sono disponibili anche le prove di parità 2D (senza nuovo flag né nuova reinstallazione dei launcher). Android: Diagnostica e replay GPS > Renderer ESP32 sperimentale > Legacy / Shadow BLE / Offload 2D prova di parità. Cambiare modalità a dispositivo fermo, riconnettere per negoziare; Legacy resta default. Il display applica geometria locale solo dopo confronto integrale col frame legacy; altrimenti fallback. `RENDER_PARITY` seriale registra accepted/fallback, last e applied. La prospettiva 2.5D e l'offload autonomo non sono attivi; la prova calcola entrambi i frame, quindi non è benchmark di consumo. Compilazione e test ancora da verificare prima del collaudo. Nessun replay embedded con RenderShadow.

## Collaudo ricerca geografica Road DNA — ramo `road-dna-offline-poi`

Aggiornare solo APK Android con `moto-android road-dna-offline-poi`. MotoPack esistente invariato. Disabilitare Internet senza disattivare GPS, attendere fix recente (30s/100m), Road DNA > Intorno a me: selezionare Ristoranti, Hotel, Bar e caffetterie, Distributori, raggi 1/5/20km. Ripetere Scegli zona con centro diverso; pin Photon offline indicativi, verificare selezione come destinazione e tappa/Valhalla. Consigliati restano turistici, più vari anche nella zona online; controllare assenza di servizi e priorità dei luoghi vicini. Geoapify facoltativo per categorie esistenti, saltato senza rete validata e non deve bloccare la consultazione dei risultati offline né duplicare servizi. Divertimenti solo online; Bar/caffetterie e Distributori nuove voci solo zona Photon, corridoio invariato. BERTino: provare «cerca un ristorante», «trova un hotel», «cerco un bar», «trova un caffè», «cerca un distributore», «cerca un ristorante a Cuneo», «andiamo ad Alba e fermiamoci a mangiare» offline; controllare scelta categoria, località/sosta e calcolo, non cambiare modello. Collaudo generale positivo confermato dall'utente 07/12, senza dettagli per singolo scenario; CI finale autorizzata, risultati ancora da verificare; valhalla invariato.

## Firmware display consolidato — `valhalla` (06/12/2026)

Configurazione stabile K3 + L6 + L8B + L8E5 + L8E6, collaudo hardware positivo e CI Native/Android/ESP32 verde prima del merge PR #82 (`2f9cfd1`). I branch di test K/L e display-consolidated restano disponibili per storico. CI post-merge in corso alla verifica. Pool LVGL unico 2064 KiB PSRAM (non ridotto), QSPI30 nominale/26,666 effettivo, 2x320 PSRAM queue10 DMA diretto, O2, cull conservativo, fill IRAM, lock diagnostics e GPIO reuse. TE disarm solo benchmark automatico TE OFF; TE ON conserva ISR e fallback RGB565. Nessun cambio BLE/Android.

Da PowerShell Windows, checkout pulito (il launcher salva solo modifiche sdkconfig ammesse):

~~~powershell
cd C:\MotoGPS\moto-gps-waveshare
git fetch origin
git switch valhalla
git merge --ff-only origin/valhalla
.\install-moto-commands.ps1
~~~

Riaprire PowerShell. `moto-esp32 valhalla COM4` compila e flasha il profilo normale; `moto-esp32 valhalla COM4 -BenchScene Dense` prepara benchmark sintetico; replay: `moto-esp32 valhalla COM4 -BenchScene Replay -ReplayFile "C:\percorso\diagnostica.zip" -ReplayMode Standard` (sostituire con il file originale già usato; verificare hash/segmento, non distribuire fixture/binario). In Android: Diagnostica e replay GPS > Test rendering ESP32 > TE OFF > Benchmark automatico > Riavvia. Solo a banco. Verificare log MOTION_CADENCE16, LVGL_POOL single_psram, RGB565_SWAPPED, IRAM fill, round cull, L8E6_GPIO reuse_touch, L8E5 disarmed1 e BENCH_TE_IRQ costante, BENCH_DONE, reboot/handshake. Normale reboot TE OFF con probe attivo. Collaudo hardware 06/12 positivo: touch, radio/WiFi, standby/spegnimento nelle condizioni provate, TE ON legacy/OFF, riconnessione automatica all'accensione con BT attivo, strada fluida senza artefatti (32,59 FPS nei campioni). Replay identico 31,25 FPS, 656/656 eventi, SRAM minima41464B, zero timeout/errori. 2TE non richiesto, non ripristinare opzione Android. Caso BT smartphone OFF/ON con reconnect manuale separato. Dopo replay riflashare firmware normale `moto-esp32 valhalla COM4`; strada solo senza fixture. Se reconnect fallisce annotare log Android/ESP32 e confrontare valhalla; non modificare BLE senza evidenza. La baseline precedente è il commit `4360e93`; rollback completo solo tramite operazione Git esplicitamente autorizzata. Rollback diagnostico sulla stabile: `-LvglPool Split -RoundRoadCull Off -IramBlend Off -TeIrqDisarm Off -SwappedRGB565 Auto`; per profiler usare split/reference. Gli esperimenti L rifiutati sono bloccati nella build stabile. Nuovi sviluppi/merge solo dopo autorizzazione.

## Collaudo BERTino — branch `test/offline-nlu`

**Aggiornamento 02/12/2026:** il collaudo della versione senza Gemma è positivo. Distribuzione degli asset in `src/main/assets/motonlu` in preparazione; seguire la procedura [distribuzione del modello congelato](../scripts/offline_nlu/README.md#distribuzione-del-modello-congelato--02122026). Dopo il push dei quattro asset verificati, gli APK debug e release includono BERTino e non richiedono un download separato; MotoPack resta necessario per le funzionalità cartografiche offline. Le istruzioni sottostanti per il bundle debug si riferiscono alla fase precedente alla migrazione.

BERTino V7.2 INT8 è l'unico motore NLU su questo ramo; gli altri rami restano invariati. Conservare il bundle locale `C:\MotoGPS\moto-gps-waveshare\platforms\android\app\src\debug\assets\motonlu\` (manifest.json, model.onnx, vocab.json, fixtures.json). Se è già presente e verificato, non serve esportarlo nuovamente.

Da PowerShell:
```powershell
moto-android test/offline-nlu
```

Installare l'APK debug come normale aggiornamento, senza disinstallare o cancellare i dati dell'app. Al primo avvio la migrazione elimina soltanto i due file del modello precedente (completo e temporaneo); mappe, percorsi e impostazioni vengono conservati. La schermata Mappe offline mostra il bundle incluso nell'APK, senza download del modello. Se il bundle manca, ricompilare con gli asset: nessun fallback. Al primo comando avviene il controllo di integrità e parità. Ripetere le prove in modalità aereo: indirizzi, tappe, servizi vicini/in città, anello e sosta. Verificare anche l'audit ELF a 16 KiB. Per riprodurre l'export solo se necessario, vedere [README MotoNLU](../scripts/offline_nlu/README.md).

## Prima di cominciare — i quattro comandi quotidiani

**Nota storica — collaudo del ramo precedente (offline-ai):** eseguire `moto-android offline-ai`. Provare «non voglio andare da nessuna parte» (pulsante disabilitato), «fammi un giro in montagna dove non nevica», «giro di due ore con una sosta a pranzo» (servizio cercato durante il calcolo su rotta di riferimento), «andiamo ad Alba e fermiamoci a mangiare», «hotel ad Asti» (ricerca ad Asti e meta hotel), «ho un languorino». Per tour con servizio la prima geometria Valhalla viene ricalcolata inserendo la sosta tra tappe, senza confronto Explorer; posizione indicativa, non garanzia di deviazione breve o orario. Se Valhalla stima una durata superiore alla richiesta AI, compare un avviso nella scheda della rotta; non è un vincolo rigido e non include le soste. Verificare anche senza rete: meteo incompleto/non disponibile non significa assenza rischio. Il briefing preliminare non è il meteo dell'intera rotta definitiva: usare Dettagli meteo nella preview.

**Nota per il branch sperimentale `offline-ai`:** le conferme dell'assistente Gemma restano su Android; non vengono inviate notifiche AI dedicate all'ESP32. La navigazione ordinaria via BLE resta invariata.

Aprire **PowerShell di Windows** dal menu Start. Il prompt deve iniziare con `PS`. Non occorre aprire Android Studio, CMD ESP-IDF o Ubuntu per le operazioni automatiche.

| Comando | Cosa fa |
| --- | --- |
| `moto-android NewUI` | Aggiorna il checkout Windows, esegue test/build e installa l'APK sul Samsung. |
| `moto-esp32 NewUI` | Attiva ESP-IDF, aggiorna, verifica sdkconfig, compila, flasha su COM3 e apre il monitor. |
| `moto-motopack NewUI` | Aggiorna il checkout WSL, genera e verifica le mappe, copia il pacchetto in Windows. |
| `moto-simulator NewUI` | Aggiorna WSL, compila WASM, avvia il server locale e apre il browser. |

Usare `valhalla` per la versione consolidata e `NewUI` per le prove e i prossimi sviluppi. Dopo l'integrazione entrambi i branch contengono i launcher, che vengono installati fuori dal checkout; il branch da compilare deve avere una configurazione compatibile. **Collaudi riferiti dall'utente:** launcher ESP32 COM4 funzionante, MotoPack v3 generato manualmente e copiato con CopyOnly, import e quote offline funzionanti, simulatore avviato con apertura browser. Restano da verificare la nuova gestione Ctrl+C e gli altri percorsi automatici non ancora provati. La build Android manuale e il nuovo layout Road DNA sono stati confermati dall'utente.

### Collaudo — meteo di tutti i percorsi (NewUI)

1. Da PowerShell eseguire `moto-android NewUI`. Non occorre aggiornare firmware, MotoPack o DNA stradale.
2. Generare un percorso normale verso una destinazione, con o senza tappe, un tour circolare (anche salvato e riaperto) o un tour Explorer; nella schermata delle varianti premere **Carica meteo** con Internet disponibile. I riepiloghi e le icone appaiono direttamente nelle schede delle alternative. **Dettagli meteo** apre il profilo completo e consente di cambiare l’orario di partenza; alla chiusura le schede mantengono dati e orario. L'app invia a Open-Meteo solo coordinate campionate, fino a 63 per confronto. API gratuita riservata all'uso non commerciale; dati CC BY 4.0 con attribuzione.
3. Controllare temperatura, percepita (quando disponibile), probabilità massima precipitazioni, raffiche e profili (Mostra profilo). Icone indicative: freddo <5 °C, possibile ghiaccio ≤0 °C, freddo con precipitazioni ≤3 °C nello stesso campione, raffiche ≥40 km/h, neve/temporali/precipitazioni gelate da codice meteo. Non sono previsioni della temperatura dell’asfalto o della sensazione in moto. Cambiare la partenza (ora/+1/+2/+3/+6 ore): nessuna nuova richiesta necessaria. Gli orari sono stime proporzionali alla distanza e alla durata Valhalla, senza soste.
4. Chiudere e riaprire, verificare cache; in modalità aereo la medesima richiesta può riutilizzare dati fino a 6 ore, altrimenti mostra indisponibilità senza bloccare gli itinerari. Cambiare itinerari e verificare che non appaiano dati di rotte precedenti.
5. Il confronto tra più alternative indica solo la minore probabilità massima di precipitazioni, quando tutti i campioni sono disponibili e non a pari merito. Su percorso singolo non compare il confronto. Non è un indice di sicurezza. Per tratte lunghe (fino a 6 giorni di guida stimata) l'orizzonte API aumenta fino a 8 giorni, sempre con massimo 21 campioni a percorso, quindi più distanti tra loro. Il meteo resta in anteprima, non viene aggiornato durante la navigazione. Verificare che scelta, MotoScore e navigazione restino invariati.

### PC pulito — clonare il repository da zero (Windows)

1. Installare **Git for Windows** da https://git-scm.com/download/win (oppure usare da PowerShell `winget install --id Git.Git -e`). Chiudere e riaprire PowerShell; verificare che `git --version` funzioni.
2. Per scaricare il progetto, eseguire questi comandi da **PowerShell Windows**. La cartella di destinazione non deve già contenere un repository:

~~~powershell
New-Item -ItemType Directory -Force "C:\MotoGPS" | Out-Null
Set-Location "C:\MotoGPS"
git clone --recurse-submodules --branch NewUI https://github.com/thriller47/moto-gps-waveshare.git
Set-Location "C:\MotoGPS\moto-gps-waveshare"
git branch --show-current
git submodule status --recursive
.\install-moto-commands.ps1
~~~

Se un comando Git fallisce, fermarsi prima di eseguire i successivi. Se GitHub chiede l'accesso, autenticarsi con il proprio account autorizzato tramite Git Credential Manager, senza inserire token nei comandi o nel manuale. Per clonare la versione stabile sostituire `--branch NewUI` con `--branch valhalla`; per installare i launcher serve un branch che contenga `install-moto-commands.ps1`. Non usare `main`, che non esiste. Se il repository esiste già, non clonarlo una seconda volta: aggiornarlo come nel paragrafo seguente.

3. Chiudere e riaprire PowerShell. Installare le toolchain necessarie: Android Studio/SDK per Android (§3), ESP-IDF 5.5.6 per ESP32 (§4–5), WSL Ubuntu 24.04 per MotoPack e simulatore (§1.1, §6–8). Il clone non installa le toolchain né scarica i dati cartografici, che vanno predisposti separatamente.
4. Per MotoPack o simulatore serve anche il **clone Linux separato** indicato in §1.1.B. Non compilare direttamente dal checkout Windows montato in WSL.

### Installazione iniziale o aggiornamento dei launcher

Solo la prima volta o dopo modifiche agli script, da PowerShell Windows:

~~~powershell
& {
    Set-Location "C:\MotoGPS\moto-gps-waveshare" -ErrorAction Stop
    git switch NewUI
    if ($LASTEXITCODE -ne 0) { throw "Cambio branch fallito" }
    git pull --ff-only origin NewUI
    if ($LASTEXITCODE -ne 0) { throw "Aggiornamento fallito" }
    .\install-moto-commands.ps1
}
~~~

Chiudere e riaprire PowerShell. L'installer controlla la sintassi PowerShell dei quattro launcher prima di copiarli e dei due script con percorso riscritto prima di salvarli; in caso di errore interrompe l'installazione. L'installer salva il profilo precedente, aggiorna il proprio blocco senza duplicarlo e conserva il comando moto. Copia i launcher in LOCALAPPDATA. Non modifica la policy di esecuzione; se bloccata, vedere §4.C.

### ESP32 — migrazione adapter 0.8.0 (branch `display-adapter08`, 04/12/2026)

Nuovo ramo da a3cc261, BSP 3.0.1 e adapter 0.8.0 esatti via manifest; LVGL 9.6.0 ed ESP-IDF 5.5.6 invariati. Fasce corte D scartate (-4,36% FPS) e rimosse sul nuovo ramo. Il launcher del test D è già compatibile: con monitor chiuso e COM corretta, eseguire:

~~~powershell
moto-esp32 display-adapter08 COM4 -BenchScene Dense -RasterProfile Off
~~~

Il launcher scarica il ramo e lo seleziona, esegue reconfigure/build/flash/monitor; non serve creare manualmente un branch locale né reinstallare il launcher già aggiornato. In caso di launcher globale obsoleto, da root del checkout del test D usare:

~~~powershell
.\moto-esp32-start.cmd display-adapter08 COM4 -BenchScene Dense -RasterProfile Off
~~~

Prima verifica: output risoluzione dipendenze, BSP 3.0.1/adapter 0.8.0 effettivi, LVGL_VERSION 9.6.0, LVGL_ADAPTER_BASELINE (versioni richieste), 2 buffer PSRAM 320 righe, QSPI30/coda10, splash, colori e touch. Il vendor TE rimane disattivato; probe/gate custom su GPIO13 invariato. Avviare da Android benchmark automatico TE OFF a dispositivo fermo, conservare log fino a BENCH_DONE, reboot e BLE handshake. Riferimento Dense A senza profiler: 21,39/21,12/21,18/24,25/31,74 FPS. Se il solver non trova le versioni o il build fallisce, conservare log; non modificare manifest del produttore o cancellare cache/flash alla cieca. Nessun test nativo/CI o collaudo hardware del nuovo stack ancora eseguito. Rollback:

~~~powershell
moto-esp32 display-performance-lvgl96 COM4
~~~

Il rollback usa BSP 3.0.0/adapter 0.6.4, buffer320 e opzioni Grid/Off/Off. Nessuna guida con firmware sperimentale non collaudato. TE asincrona e misure flush rinviate al primo benchmark.

### ESP32 — benchmark reale privato (display-adapter08)

Copiare sul PC lo ZIP originale della diagnostica completa del viaggio (oppure il singolo motogps-replay.jsonl). Non aggiungerlo al repository. Dopo il pull e reinstallazione launcher, riaprire PowerShell e usare, sostituendo il percorso con quello reale:

~~~powershell
moto-esp32 display-adapter08 COM4 -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa(9).zip" -ReplayMode Standard
~~~

Quick = 30 s, Standard = 120 s, Full = intera navigazione riproducibile (max30min, budget fixture1MiB); auto selezione di un unico segmento continuo, a tempo originale. -ReplayStartSec consente un offset in secondi nel file; il primo snapshot valido successivo determina lo start effettivo. Il converter Python genera in build/moto_replay.generated.hpp e stampa MOTO_REPLAY con hash, intervallo e conteggi. Lo ZIP deve contenere un unico motogps-replay.jsonl (estrarre la parte desiderata se multiparte). Confrontare solo lo stesso hash. Il file generato e il firmware contengono coordinate private; non pubblicarli. Il normale build Grid/Dense non include la fixture.

Dopo il flash avviare benchmark automatico Android TE OFF da fermo (come Dense). REPLAY_BEGIN, BENCH_DISPLAY/ROADS/ROAD_WORK/NAV/CORE fase0, REPLAY_DONE con eventi applicati/previsti, max_late_ms e late_over_100ms, BENCH_DONE e reboot normale. La fase misurata è 30/120s più eventuale chiusura lock; non conta compilazione/boot. Riproduzione al livello snapshot/route/scene/waypoint, non Android routing, BLE reale o gyro; normale predictor e zoom automatico. Il carico flash/XIP può variare con fixture, misurare heap. Non accelerare la traccia; se lateness alta non considerare il test valido. Non guidare durante test; per togliere i dati dal firmware ricompilare Grid (non costituisce cancellazione sicura di eventuali residui flash).

Test convertitore senza flash:
~~~powershell
python -m unittest discover -s scripts/diagnostics -p test_prepare_esp_replay.py
~~~

Nessuna nuova pipeline TE abilitata. Collaudo replay e parser launcher ancora da verificare.

### ESP32 — test H profilazione flush RGB565 (display-adapter08)

G (commit c59a924) scartato: 18,46 FPS TX/render contro 27,28 F (−32,33%), TX full 33,117ms vs TE16,607ms, flush25,659ms/frame, SRAM min22KiB. Replay e reboot/BLE riusciti. Ripristinata pipeline partial di F, eliminati AsyncTE e watchdog sperimentali; non ripetere a QSPI30.

Dopo il pull, reinstallare il launcher e riaprire PowerShell. Usare lo stesso ZIP locale originale e lo stesso intervallo del test F:

~~~powershell
moto-esp32 display-adapter08 COM4 -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa(9).zip" -ReplayMode Standard -FlushProfile On -SwappedRGB565 Off
~~~

Android: benchmark automatico ON, **TE OFF**, QSPI30, dual core ON, da fermo. Stesso hash e53f4130..., 120s. RasterProfile Off. Nuovo log LVGL_FLUSH_PROFILE mode=on; BENCH_FLUSH_PROFILE con flush_us, swap_us/px, panel_us/bytes, cache_us/bytes e contatori; BENCH_DISPLAY conserva DMA wait. Cache è inclusa in panel, non sommarla due volte. Panel time non equivale a completamento DMA. Controllare errori e coverage: swap/panel calls=flushes, bytes=2*swap_px, cache_calls>0, unpaired/error=0, stessa fixture, eventi656/656, BENCH_DONE e handshake. Il profiler non modifica i sorgenti vendor; costo aggiuntivo da misurare. Build e collaudo H riusciti (commit 427606e). Per disabilitare usare -FlushProfile Off (default). Non usare firmware profilato per guida.

### ESP32 — test I RGB565_SWAPPED (storico) e J navigazione normale
H completato: 27,21 FPS, swap4,336ms/frame (69,79% flush), cache1,419ms, 0 error/unpaired. Dopo pull, reinstallazione launcher e riapertura PowerShell:

~~~powershell
moto-esp32 display-adapter08 COM4 -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa(9).zip" -ReplayMode Standard -FlushProfile On -SwappedRGB565 On
~~~

Android: benchmark automatico ON, TE OFF, QSPI30, dual core ON, da fermo. Stesso hash F/H, 120s. Controllare LVGL_DISPLAY_FORMAT actual=RGB565_SWAPPED e BENCH_FLUSH_PROFILE swap_calls=0/swap_px=0/swap_us=0, panel_calls=flushes, cache_calls>0, error/unpaired=0. Valutare render/FPS/heap, colori, AA, font, icone/trasparenze e artefatti. Non assumere miglioramento né identità pixel. In I (commit fc36a9d) il reboot tornava RGB565; test riuscito, 30,23 FPS (+11,10% H), swap zero, grafica confermata. Non usare per guida firmware profilato o con fixture privata. Config condivisa e asset non modificati.

J consolida il formato GPS normale prima del primo refresh. Reinstallare il launcher dopo il pull e riaprire PowerShell. Per il collaudo normale, senza replay né profiler:

~~~powershell
moto-esp32 display-adapter08 COM4
~~~

Default `-SwappedRGB565 Auto`: RGB565_SWAPPED su PSRAM320, QSPI30, coda10, reference blend, RasterProfile Off e runtime TE OFF/dual core. `On` rifiuta build incompatibili; runtime alternativo torna nativo. Radio sempre RGB565. Verificare boot/splash, colori e touch, BLE, pausa caffè, standby/spegnimento e navigazione reale; refresh resta25ms. Reboot GPS normale compatibile mantiene RGB565_SWAPPED. Per rollback esplicito (anche dopo un precedente Auto/On):

~~~powershell
moto-esp32 display-adapter08 COM4 -SwappedRGB565 Off
~~~

Per misurare J senza profiler, stesso ZIP e stesso hash del test I, Replay Standard con `-FlushProfile Off` (default); mai distribuire il binario con fixture privata. `-SwappedRGB565 Off -FlushProfile On` riproduce H. J implementato, non ancora compilato/collaudato.

### ESP32 — storico esperimenti display (branch `display-performance-lvgl96`, 03–04/12/2026)

Il comando globale installato in LOCALAPPDATA usa una copia degli script: dopo il pull **reinstallare** i launcher dal branch di lavoro, poi chiudere e riaprire PowerShell. Non serve aprire CMD ESP-IDF. Da un checkout già sul branch sperimentale, con monitor seriale chiuso:

~~~powershell
cd C:\MotoGPS\moto-gps-waveshare
git pull --ff-only origin display-performance-lvgl96
# Solo se il pull è riuscito:
.\install-moto-commands.ps1
~~~

Se il pull è bloccato da sdkconfig, seguire la procedura di backup sotto; non forzare il pull né perdere modifiche locali. Dopo aver riaperto PowerShell, il comando può partire da qualsiasi cartella. Per controllare la presenza delle opzioni **senza compilare**:

~~~powershell
Get-Command moto-esp32 -Syntax
~~~

Configurazione approvata visivamente su strada il 04/12 (nuovo default sul branch display-performance-lvgl96):

~~~powershell
moto-esp32 display-performance-lvgl96 COM4 -QspiMHz 30 -QueueDepth 10 -BufferRows 320
~~~

Opzioni: `-QspiMHz 30|40` (richiesta nominale, non clock misurato), `-QueueDepth 1|10`, `-BufferRows 120|240|320|466`, `-BuildOnly` (non flasha). Porta posizionale o `-Port COM4`. Default 30/10/320 sul branch aggiornato (buffer omesso: il launcher sceglie 320 qui, 120 sui rami precedenti). I branch privi del supporto A/B accettano solo i default. Ogni invocazione aggiorna esplicitamente le chiavi CMake supportate; una cache CMake manuale preesistente può ancora contenere 120. I 40 MHz hanno prodotto DMA TX underflow o blocco e non sono una configurazione per la guida; 60 già falliti, 80 non provati. Il benchmark Android è da fermo e riavvia nel profilo normale, ma non annulla i parametri compilati.

Profilazione raster 20 strade/160 punti (04/12): semplificazione breve scartata (+0,27% FPS, nessun beneficio significativo). Dopo reinstallazione launcher, eseguire a dispositivo fermo:

~~~powershell
moto-esp32 display-performance-lvgl96 COM4 -BenchScene Dense -RasterProfile On
~~~

Avviare il benchmark automatico Android TE OFF. Conservare log completo fino a BENCH_DONE e reboot; verificare LVGL_RASTER_PROFILE mode=sampled, BENCH_PHASE scene=dense-v1 e BENCH_RASTER per core + BENCH_DISPATCH per fase. Profilo campiona circa 1/8 delle linee e aggiunge overhead; confrontare con Dense OFF già misurato oppure ripetere con -RasterProfile Off. I cicli includono preemption, line_cycles comprende mask/rgb; non sommarli e non interpretare empty come attesa certa da dipendenze. I pixel sono l'area elaborata, non quelli effettivamente modificati. Grid preserva grid-v1; Dense non è un replay GPS. Dopo il test ripristinare il default (Grid/Off) con moto-esp32 display-performance-lvgl96 COM4. Le opzioni sono compile-time: il reboot automatico non elimina gli hook. Non usare build di profilazione in guida. Test C completato con overhead medio osservato -1,85% FPS; minimo SRAM 29 KiB.

A/B D fasce corte: concluso e scartato, -4,36% FPS medio relativo contro C. Il flag ShortBands On è disponibile soltanto sul ramo storico per riproducibilità, non sul nuovo display-adapter08. Minimo SRAM 29 KiB e handshake BLE riusciti; pixel identity non verificata. Il nuovo ramo ripristina le fasce adattive 32/64/96 originali.

Rollback al riferimento precedente:

~~~powershell
moto-esp32 display-performance-lvgl96 COM4 -QspiMHz 30 -QueueDepth 10 -BufferRows 120
~~~

Se il comando globale non è disponibile o non è aggiornato, dalla root del repository usare `.\moto-esp32-start.cmd display-performance-lvgl96 COM4 -QspiMHz 30 -QueueDepth 10 -BufferRows 320`. Il launcher root è già stato collaudato dall'utente; il nuovo wrapper globale va verificato sul PC. Per il log controllare `LCD_QSPI`, `LVGL_DRAW_BUFFERS stage=registered`, profilo, BLE handshake e minimo heap interno.

### Opzioni e precauzioni

| Comando | Funzione |
| --- | --- |
| moto-android NewUI -BuildOnly | Test e build senza installare. |
| moto-esp32 NewUI -BuildOnly | Build senza flash. |
| moto-android NewUI -Serial SERIAL | Seleziona un altro telefono ADB. |
| moto-esp32 NewUI COM4 | Seleziona COM4 (PC di casa); COM3 resta il default. |
| moto-esp32 NewUI -Port COM5 | Sintassi alternativa per selezionare un'altra porta seriale. |
| moto-motopack NewUI -Resume | Riprende senza aggiornare il checkout WSL. |
| moto-motopack NewUI -CopyOnly | Verifica e copia il pacchetto già completato. |
| moto-motopack NewUI -Threads 4 | Usa quattro thread invece di due. |
| moto-simulator NewUI -BuildOnly | Compila WASM senza avviare il server. |

Se il solo file versionato modificato è `platforms/esp32/sdkconfig` (modifica non in staging), i launcher Android ed ESP32 ne salvano una copia verificata in `%LOCALAPPDATA%\MotoGPS\sdkconfig-backups` e ripristinano la versione Git prima dell'aggiornamento. La build ESP32 parte dalla configurazione del branch e riapplica i default prestazionali; eventuali personalizzazioni locali sono conservate nel backup, non riapplicate automaticamente. Modifiche in staging, conflitti, cancellazioni o altri file versionati bloccano ancora l'operazione. Se il pull manuale per aggiornare l'installer è bloccato, salvare sdkconfig con un nome univoco e usare `git restore --worktree -- platforms/esp32/sdkconfig` solo dopo aver verificato che sia una semplice modifica non in staging.

Per ESP32, il launcher verifica che la porta selezionata esista prima di aggiornare o compilare (salvo `-BuildOnly`); non verifica che sia libera o che appartenga alla scheda. Per elencare le porte da PowerShell: `[System.IO.Ports.SerialPort]::GetPortNames()`. Se la porta è occupata, chiudere il monitor precedente. Se la build è già riuscita e il solo flash è fallito, aprire CMD ESP-IDF con il comando `moto`, entrare in `C:\MotoGPS\moto-gps-waveshare\platforms\esp32` ed eseguire `idf.py -p COM4 flash monitor`.

Collegare il dispositivo corretto prima di installare/flashare; chiudere eventuali monitor seriali. Non avviare Android ed ESP32 contemporaneamente sullo stesso checkout. Non avviare un secondo MotoPack né aggiornare il checkout WSL durante la generazione. Il pacchetto finale viene copiato in C:\MotoGPS\MotoChatGPS-Italia.motopack dopo verifica e confronto dei byte; l'importazione sul telefono rimane manuale (§2). Conservare il vecchio pacchetto se serve un rollback.

### Dove trovare le procedure di recupero

- §1: repository, ambienti e preparazione WSL; §2: MotoPack, ripresa e importazione.
- §3: Android, GitHub Actions, compilazione manuale e audit 16 KiB.
- §4–5: ESP-IDF, configurazione, flash manuale.
- §6–8: diagnostica, simulatore e GPS; §9: radio; §10: navigazione e tour; §11: riferimenti rapidi.

Su PC nuovo installare prima Git, Android SDK/JDK, ESP-IDF o WSL secondo l'operazione. **CMD e WSL restano strumenti di recupero e diagnostica**, non il punto di partenza quotidiano. Se il prompt è CMD, digitare exit per tornare a PowerShell; non eseguire comandi PowerShell in CMD. Non forzare Git, cancellare i dati Android o eseguire erase-flash per risolvere errori di build.

Stato e collaudi: [PROJECT_STATE.md](../PROJECT_STATE.md), [ROADMAP.md](ROADMAP.md). Per istruzioni precedenti consultare lo [snapshot del manuale prima di questa riorganizzazione](archive/MANUALE_OPERATIVO_PRE_AUTOMAZIONE_2026-11-24.md).

## 1. Repository e ambienti

**Sorgenti originali delle mappe (Windows):** `C:\MotoGPS\PBF`. **Repository usato in WSL:** `/home/mod/MotoGPS/moto-gps-waveshare`, ossia `~/MotoGPS/moto-gps-waveshare`. **Distribuzione WSL verificata sul PC:** `Ubuntu-24.04` (versione WSL 2). Il checkout Windows `C:\MotoGPS\moto-gps-waveshare`, quando presente, è una **copia distinta**: aggiornare e compilare dalla copia che si sta realmente usando.

Per **aggiornare il branch stabile in WSL** (terminale Ubuntu):

```bash
cd ~/MotoGPS/moto-gps-waveshare
git status --short
git fetch origin --prune
git switch valhalla
git pull --ff-only origin valhalla
git submodule update --init --recursive
git branch --show-current
```

Se `git switch` indica che si è già sul branch ma un nuovo script non esiste, fare `git pull --ff-only`: il branch locale può essere indietro rispetto a GitHub. Controllare `pwd` e `git branch --show-current`. Se `git status --short` mostra modifiche locali, valutarle prima del cambio branch; **non usare `reset --hard` o `git clean` per forzare l'aggiornamento**.

Per aggiornare invece la **versione integrata stabile** in **PowerShell Windows**:

```powershell
Set-Location "C:\MotoGPS\moto-gps-waveshare"
git status --short
git fetch origin --prune
git switch valhalla
git pull --ff-only origin valhalla
git submodule update --init --recursive
```

Il repository non usa più `main`. Il branch `test/*` resta separato da `valhalla` fino a collaudo e approvazione del merge. Un `git pull` non aggiorna automaticamente l'APK, il firmware o le mappe sul telefono.

## 1.1 Preparare WSL Ubuntu e l'ambiente `valhalla-env` da zero

Questa procedura si usa **solo quando si prepara un nuovo PC o si ricrea l'ambiente WSL**. Sul PC attuale, dove `~/valhalla-env` è già disponibile, **non cancellarlo e non ricrearlo**: passare direttamente a «Riattivare e verificare l'ambiente». Tutti i comandi Linux vanno eseguiti in **Ubuntu WSL**, non in PowerShell/CMD Windows. I comandi di installazione richiedono internet.

### A. Installare WSL 2 e Ubuntu 24.04 (una sola volta)

Da **PowerShell Windows come amministratore**, solo se Ubuntu WSL non è ancora presente:

```powershell
wsl --install -d Ubuntu-24.04
```

Se Windows richiede il riavvio, riavviare e completare la creazione dell'utente Linux. Prima di tentare una nuova installazione controllare:

```powershell
wsl --list --verbose
wsl --set-default-version 2
wsl -d Ubuntu-24.04
```

Nel tuo ambiente già configurato non serve ripetere `wsl --install`. I file originali di Windows sono raggiungibili in WSL da `/mnt/c/MotoGPS/PBF`; non spostare i grandi file temporanei di build su `/mnt/c`.

### B. Dipendenze di sistema in Ubuntu

Aprire il terminale **Ubuntu-24.04**:

```bash
sudo apt update
sudo apt install -y \
  python3 python3-venv python3-pip python3-dev \
  build-essential cmake pkg-config git zstd \
  libffi-dev libssl-dev
```

`zstd` serve per leggere `photon-italy.jsonl.zst` e comprimere `valhalla_tiles.tar.zst`. Il compilatore e gli header Python servono come fallback se qualche pacchetto Python non dispone di una wheel precompilata. Il progetto usa inoltre `python3`, `bash`, `git` e gli eseguibili Valhalla. **Non** installare pacchetti Python nel Python di sistema con `sudo pip` o `--break-system-packages`.

### B.1 Clonare il repository in Ubuntu WSL (solo al primo utilizzo)

Dopo aver installato Git con il passaggio B, aprire il terminale **Ubuntu-24.04**, non PowerShell. Il clone Linux è indipendente da quello Windows ed è necessario per MotoPack e simulatore:

```bash
mkdir -p ~/MotoGPS
cd ~/MotoGPS
git clone --recurse-submodules --branch NewUI https://github.com/thriller47/moto-gps-waveshare.git
cd ~/MotoGPS/moto-gps-waveshare
git branch --show-current
git submodule status --recursive
```

Per la versione stabile usare `--branch valhalla`. Se la directory esiste già, non clonare di nuovo e non cancellarla: verificare `git status --short`, aggiornare con fetch/pull fast-forward sul branch desiderato. Se GitHub richiede autenticazione, configurare un accesso autorizzato anche in WSL (le credenziali Windows non sono necessariamente disponibili). Il progetto resta nel filesystem Linux, non in /mnt/c. Copiare i tre sorgenti cartografici in C:\MotoGPS\PBF (vedere §2), raggiungibili come /mnt/c/MotoGPS/PBF.

### C. Creare l'ambiente Python dedicato

Eseguire **solo se `~/valhalla-env` non esiste già**:

```bash
python3 --version
if [ -e "$HOME/valhalla-env" ]; then
  echo "valhalla-env esiste già: non lo sovrascrivo"
else
  python3 -m venv "$HOME/valhalla-env"
fi
source "$HOME/valhalla-env/bin/activate"
python -m pip install --upgrade pip wheel
python -m pip install "pyvalhalla==3.9.3" osmium shapely
```

Per **valhalla e NewUI / MotoPack v4** usare `pyvalhalla==3.9.3` (grafo V6). Solo per revisioni storiche MotoPack v2 usare `pyvalhalla==3.9.1` (grafo V5). Non cambiare versione durante una generazione o una ripresa. L'aggiornamento di un ambiente già esistente è descritto in §2. Il pacchetto PyPI `osmium` fornisce le API Python di **pyosmium** (`import osmium`), mentre `shapely` serve al convertitore MotoMap. Con il Python standard di Ubuntu 24.04 (normalmente 3.12) sono disponibili pacchetti wheel Linux per queste dipendenze; se un'installazione prova a compilare codice nativo, leggere l'errore prima di cambiare versione Python o toolchain.

### D. Riattivare e verificare l'ambiente ogni volta

In **ogni nuova sessione Ubuntu WSL** prima di generare le mappe:

```bash
source "$HOME/valhalla-env/bin/activate"
which python3
python3 -m pip show pyvalhalla osmium shapely
python3 -c "import osmium, shapely, valhalla; print('Valhalla / osmium / Shapely: import OK')"
```

Verificare che `which python3` punti a `~/valhalla-env/bin/python3` e che `pip show pyvalhalla` riporti **3.9.3 per valhalla e NewUI/v4**, oppure **3.9.1 per revisioni storiche v2**. Per gli strumenti effettivamente utilizzati dagli script di costruzione:

```bash
for tool in valhalla_build_config valhalla_build_tiles \
            valhalla_build_extract zstd; do
  command -v "$tool" || echo "MANCANTE: $tool"
done
python3 -c "import osmium, shapely; print('osmium OK; Shapely', shapely.__version__)"
```

Se non compare un `valhalla_build_*`, non assumere che la build sia pronta: controllare che l'ambiente sia attivo, ripetere `python -m pip show pyvalhalla` e usare la diagnostica ufficiale `python -m valhalla valhalla_build_tiles -h`. **I nostri script richiedono comunque che i comandi `valhalla_build_*` siano risolvibili sul `PATH`**; il modulo Python da solo non sostituisce tale requisito.

Se `valhalla-env` **esiste già** ma mancano solo i nuovi moduli POI:

```bash
source "$HOME/valhalla-env/bin/activate"
python -m pip install osmium shapely
python3 -c "import osmium, shapely; print('POI: dipendenze OK')"
```

Non cancellare `valhalla-env`: per passare alla v4 basta aggiornare il pacchetto Python come in §2, a generazione ferma.

### E. Preparare il repository e verificare gli input

In Ubuntu WSL, con ambiente attivo:

```bash
cd ~/MotoGPS/moto-gps-waveshare
git status --short
git fetch origin --prune
git switch valhalla
git pull --ff-only origin valhalla

ls -lh /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf \
       /mnt/c/MotoGPS/PBF/italy.poly \
       /mnt/c/MotoGPS/PBF/photon-italy.jsonl.zst
df -h "$HOME"
```

Il PBF deve corrispondere alla regione del file `.poly` e il dump Photon deve essere in formato JSONL Nominatim/Photon 0.1.x, non un indice Lucene già compilato. Controllare lo spazio disponibile: la rigenerazione mantiene temporaneamente **vecchia e nuova build** e crea grafi intermedi di dimensioni notevoli.

### F. Test rapido prima della rigenerazione (facoltativo)

Dalla radice del repository, nell'ambiente attivo:

```bash
python3 -m unittest discover \
  -s scripts/offline_map -p 'test_add_poi_to_photon.py' -v
```

Questo controlla lo script POI con dati sintetici; **non** è una prova di generazione completa sul PBF Italia. Per avviare la ricostruzione reale seguire la sezione 2. In caso di errori fermarsi prima di sostituire i dati esistenti. Gli strumenti POI e la procedura integrata sono ancora **da collaudare con l'intero dataset italiano** nel branch sperimentale.

### Riconnessione BLE automatica dopo allontanamento (20 novembre 2026 — collaudata)

Se la connessione tra telefono ed ESP32 si interrompe **involontariamente** (es. allontanamento con errore GATT 19, oppure altra perdita link), Android riprova la scansione del servizio BLE automaticamente. Il recupero applica scansioni di **12 secondi**, separate da pause crescenti di **1,5 / 3 / 6 / 12 / 30 secondi** (poi 30 secondi). Quando il collegamento torna disponibile, il normale handshake riattiva il precedente ripristino della rotta (geometria e snapshot) senza chiedere di avviare nuovamente la navigazione. La pressione volontaria di **Disconnetti** e la chiusura dell'app interrompono i tentativi; non invia richieste ripetute di avvio radio all'ESP32.

**Test richiesto:** avviare una navigazione, allontanarsi finché BLE si disconnette, tornare entro il raggio BLE senza premere Connetti e controllare se si ristabilisce automaticamente la sessione. La diagnostica riporta `BLE_RECONNECT phase=lost`, `phase=scheduled delay_ms=...`, `phase=scan`, `phase=scan_timeout` o `phase=scan_failed`. Verificare anche che la disconnessione manuale **non** riavvii la scansione e che, al rientro, rotta e navigazione siano immediatamente disponibili. **Confermata dall'utente al primo tentativo su dispositivo**, senza necessità di ricollegarsi manualmente.

### Pausa caffè — collaudata (21/11/2026)

**Branch di riferimento:** `valhalla` (collaudo in `test/coffee-pause-20261120`). L'utente conferma spegnimento alla scadenza, riconnessione automatica e risveglio prima del limite anche con schermo del telefono spento. Il fix Android alterna `autoConnect` nativo per 30 s verso l'ultimo dispositivo noto e scansione filtrata di 12 s; handshake incompleto chiuso dopo massimo 20 s dalla connessione e ritentato con backoff. Eventi aggiuntivi `BLE_RECONNECT phase=system_connect/connect_timeout/connect_failed/ready`.

- Dall'app Android: **⋮ → ☕ Pausa caffè**. Selezionare un limite di **1–30 minuti** (predefinito **10 minuti**) e premere **Salva**. L'impostazione rimane nelle preferenze Android; viene inviata all'ESP32 mediante un messaggio BLE `PowerPolicy (0x23)` **dopo ogni handshake riuscito** e anche quando la si modifica durante una connessione. L'ESP trattiene il valore in RAM durante l'allontanamento, senza dipendere dal telefono; a ogni nuova accensione viene reimpostato a 10 minuti fino al primo collegamento Android.
- Dopo **30 secondi senza connessione BLE** e dopo che c'è stata almeno una connessione: luminosità del CO5300 a zero (OLED nero), rendering IMU e campionamento software ridotti. **NimBLE resta attivo in advertising**, quindi Android può rilevare e riconnettere l'ESP. Non è deep sleep in questa fase; TE e controller display restano inizializzati per un risveglio rapido.
- Se il BLE ritorna prima della scadenza: luminosità a 100, campionamento IMU regolare e ri-sincronizzazione navigazione dal telefono **senza riavviare la rotta**.
- Se l'assenza BLE dura per il limite configurato, misurato **dall'inizio dell'assenza** (non da 30 secondi dopo), il dispositivo esegue lo **spegnimento AXP2101**, con fallback deep sleep come prima. Dopo lo spegnimento il BLE **non può riaccendere** il dispositivo: usare il pulsante fisico.
- **Chiusura volontaria (NewUI, prova precedente positiva; correzione pausa successiva da collaudare):** Disconnetti o chiusura normale dell'app inviano `Closing` prima di interrompere BLE; ESP32 resta sveglio e si spegne dopo 120 s, salvo riconnessione. Se Android termina forzatamente il processo o il messaggio non arriva, resta la pausa caffè. Verificare con APK e firmware aggiornati: log Android `BLE_POWER_POLICY phase=voluntary_closing`, seriale ESP32 `Voluntary phone closing received`.
- **Arrivo a destinazione:** conserva il precedente autospegnimento dopo **120 secondi** dall'arrivo, anche in caso di successiva disconnessione. Il pulsante PWR con pressione di **3 secondi** resta invariato.
- Non viene inviato un comando ripetuto per avviare la radio. Un ESP32 con firmware precedente ignora il nuovo controllo opzionale e conserva il suo comportamento precedente.

**Test consigliati:** aggiornare **sia APK sia firmware ESP32**, aprire la voce Pausa caffè e selezionare per esempio **1 minuto** per una prova rapida; con navigazione attiva allontanarsi, verificare schermo nero a ~30 s, rientrare prima di 1 min e verificare risveglio e rotta già pronta. Ripetere lasciando scadere 1 min e controllare lo spegnimento (senza aspettarsi risveglio BLE). Impostare 10/30 min per verificare la sincronizzazione configurazione. Riprovare anche arrivo a destinazione e pulsante manuale. Leggere log seriale ESP32 `COFFEE_PAUSE state=entered/resumed`, `Coffee pause auto-off timeout: N min`, `Power off requested: coffee pause timeout...` e diagnostica Android `BLE_POWER_POLICY`.

**Correzione NewUI del 24/11:** un link fisico o Starting non azzera più la scadenza; serve Phone Ready valido. Closing sopravvive ai tentativi incompleti. La correzione è implementata ma non ancora collaudata su ESP32.

**Nota consumi:** schermo nero e polling IMU più lento dovrebbero ridurre il consumo; **l'autonomia effettiva non è misurata** e va verificata con batteria/USB nelle diverse condizioni.

### Road DNA Explorer (integrato; Explorer 2.0 da collaudare)

Con il MotoPack già installato, aprire **Crea tour**, lasciare attivo **Explorer**, scegliere 30–300 km, direzione N/E/S/O e profilo Curve, Panorami o Touring. Aggiungere eventuali tappe obbligatorie nell'ordine desiderato. Toccare **Genera itinerari**: vengono calcolati fino a otto candidati sul grafo locale, senza inviare richieste online. Nell'anteprima scegliere una delle massimo tre varianti distinte per vedere il percorso e le sue tappe; MotoScore, curve, tornanti e ripetizioni sono stime, dislivello e luoghi possono essere non disponibili. La distanza è indicativa; verificare sempre il giro reale. Con più tappe obbligatorie può risultare una sola variante. È possibile salvare o avviare il tour selezionato; l'avvio ricalcola con le tappe scelte dalla posizione corrente. Disattivare Explorer per usare il normale tour singolo anche online. Non serve rigenerare il MotoPack o aggiornare ESP32 per questa funzione. Prima prova: `moto-android NewUI`, poi modalità aereo con GPS e grafo locale disponibile. Funzione non ancora collaudata.

### DNA stradale Italia — indice separato (valhalla e NewUI)

**Procedura separata per sperimentazione o recupero:** MotoPack v4 contiene già questo indice e lo installa automaticamente. Per generare soltanto l'indice senza ricostruire il pacchetto, in Ubuntu WSL, nella copia Git già configurata:

```bash
cd ~/MotoGPS/moto-gps-waveshare
git fetch origin
git switch NewUI
git pull --ff-only origin NewUI
source ~/valhalla-env/bin/activate
python3 -m pip install osmium
mkdir -p ~/motogps-build/RoadDNA-Italia
python3 scripts/offline_map/road_dna_to_sqlite.py \
  /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf \
  --output ~/motogps-build/RoadDNA-Italia/road-dna-italy.sqlite
cp ~/motogps-build/RoadDNA-Italia/road-dna-italy.sqlite /mnt/c/MotoGPS/road-dna-italy.sqlite
```

Se disponibile, aggiungere al comando Python **--elevation /percorso/esatto/elevation-italy.zip** prima di avviarlo (usa il DEM già generato, non lo scarica). Senza DEM l'indice funziona con rilievo non disponibile. Il generatore rifiuta di sovrascrivere un indice esistente: usare un altro nome o spostare il precedente dopo averlo salvato. Non modifica PBF, DEM o MotoPack. Usare lo stesso PBF del grafo installato per ridurre incongruenze.

Da PowerShell: `moto-android NewUI`. Copiare il file SQLite nella cartella Download del telefono (USB/MTP), aprire **Mappe offline → Opzioni avanzate → Importa DNA stradale SQLite** e selezionarlo. In **Crea tour**, con Explorer attivo e senza tappe obbligatorie, si può attivare/disattivare **DNA stradale · giri mirati**. Gli otto candidati originali rimangono disponibili; fino a quattro aggiuntivi mirano a tratti indicizzati, le schede selezionate di questo tipo hanno il suffisso Mirato. La geometria e il percorso sono comunque calcolati da Valhalla. Con tappe obbligatorie il generatore resta quello precedente. Non occorre flash ESP32. Collaudo utente dell'indice separato: 301.929 tratti, 39,2 MiB; proposte mirate simili alle tradizionali. La versione con costing motorcycle nativo e MotoPack v4 resta da collaudare. Dati OSM © OpenStreetMap contributors, ODbL.

#### DNA stradale V2 — copertura dei tag OSM (integrato, 27/11)

Il V2 aggiunge smoothness, width, lanes, maxspeed, lit, incline, bridge e tunnel; conserva i valori originali come testo, NULL se assenti. Non cambia la selezione delle sezioni curve del V1. Il rapporto indica la copertura per sezioni e per lunghezza, non sull'intera rete italiana. Il report reale V2 (301.929 sezioni, 42,2 MiB) mostra copertura per km surface 58,28%, smoothness 3,31%, width 2,29%, lanes 20,46%: Explorer 2.0 usa i tag dichiarati come correzioni limitate al ranking e lascia neutri quelli assenti o non standard. Esclude impassable solo dagli anchor candidati, non dall'intero grafo Valhalla. Gli APK aggiornati valhalla e NewUI accettano entrambi i formati, così come il generatore MotoPack v4; solo le revisioni precedenti alla V2 accettano esclusivamente V1. Per non perdere il rilievo usare il DEM già generato. In WSL:

```bash
cd ~/MotoGPS/moto-gps-waveshare
git fetch origin
git switch NewUI
git pull --ff-only origin NewUI
source ~/valhalla-env/bin/activate
mkdir -p ~/motogps-build/RoadDNA-Italia
set -o pipefail
python3 scripts/offline_map/road_dna_to_sqlite.py \
  /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf \
  --output ~/motogps-build/RoadDNA-Italia/road-dna-italy-v2.sqlite \
  --elevation ~/motogps-build/ItaliaUnificata-RoadDNA-v4/elevation-italy.zip \
  | tee ~/motogps-build/RoadDNA-Italia/road-dna-v2-coverage.txt
```

Verificare che PBF e DEM esistano; se il DEM è altrove sostituire il percorso. Se manca, omettere il parametro (rilievo non disponibile). Solo se il comando termina correttamente, copiare il nuovo SQLite e il report in Windows:

```bash
cp ~/motogps-build/RoadDNA-Italia/road-dna-italy-v2.sqlite /mnt/c/MotoGPS/
cp ~/motogps-build/RoadDNA-Italia/road-dna-v2-coverage.txt /mnt/c/MotoGPS/
```

Conservare il vecchio indice V1 come backup. Dopo aggiornamento APK con `moto-android valhalla` (o `NewUI` per le prove), importare il nuovo SQLite dalla sezione DNA stradale (sostituzione atomica); non è necessario rigenerare il MotoPack. Non occorre ripristinare V1 passando tra i due branch aggiornati. Il report completo JSON è anche nel campo metadata.tag_coverage. Non interpretare dati mancanti come strada in buono stato; non dedurre condizioni attuali dal tag OSM.

**Collaudo Explorer 2.0 (integrato, ancora da confermare):** usare l'indice V2 già generato, senza ripetere la generazione. Installare con `moto-android NewUI`, importare il solo SQLite V2, attivare DNA stradale · giri mirati. Confrontare lo stesso punto di partenza/distanza/orientamento nei profili Curve, Panorami, Touring, con e senza DNA. Le proposte Mirato collegano fino a due sezioni attraverso Valhalla; massimo cinque tappe generate, nessun accesso turistico inventato. Se non trova una coppia valida tenta una sezione; mantiene gli otto piani base e le tappe obbligatorie. Il punteggio curve filtra le manovre esplicite dove gli indici sono validi; è una stima. Diagnostica ROAD_DNA_EXPLORER_INDEX (schema, settori, sezioni, score e distanza minima), CANDIDATE (score, curve, ripetizioni, rifiuti), FINALIST (turismo e score). Verificare che siano distinti, percorribili, di durata ragionevole e che le tappe automatiche non richiedano fermate inutili. Non è stato eseguito il collaudo; nessuna modifica firmware.

**Routing internazionale e ricerca ibrida (integrato, 27/11):** non cancellare MotoPack per cercare all'estero. Con rete disponibile, ricerca per nome e qualificatore (es. `Paris, France`, `Barcelonnette, France`, `Marseille, France`): se il risultato locale non corrisponde, Photon online integra i risultati (indicazione Offline/Online). Un omonimo locale esatto può richiedere qualificatore esplicito. Valhalla controlla gli estremi reali di ogni tratta: massimo 300 m dalla posizione richiesta, altrimenti tenta il servizio online; se indisponibile mostra errore, senza inventare tratti. Le tappe molto lontane da una strada possono richiedere un punto accessibile. L'opzione Escludi traghetti vale anche in Breve; la risposta è controllata per summary e manovre ferry. Autostrade/pedaggi restano preferenze, non divieti. In anteprima controllare la fonte Valhalla offline/online; log PHOTON_HYBRID e ROUTING_HYBRID. Dopo `moto-android valhalla` (o `NewUI` per prove), verificare i tre esempi con mappe installate, tappe estere, ricalcolo e Italia in modalità aereo. L'utente ha confermato il funzionamento internazionale con mappe installate; restano i collaudi specifici su tappe, ricalcolo e modalità aereo e la CI. Nessuna rigenerazione MotoPack o flash ESP32.

**Omonimi Photon (integrato):** i risultati online mostrano il tipo OSM quando riconosciuto (centro abitato, area amministrativa, indirizzo, strada, località). Tra omonimi con lo stesso paese/regione, precedenza al centro abitato e ai punti con indirizzo; le aree amministrative restano selezionabili. Non significa accesso stradale garantito: la verifica Valhalla di 300 m resta attiva. L'utente conferma che la Barcelonnette irraggiungibile è etichettata Area amministrativa; resta utile verificare gli indirizzi italiani omonimi. JSON originale non acquisito dall'ambiente remoto; test automatici da verificare in CI.

## 1.2. Road DNA online — chiavi Geoapify e OpenTripMap

**Non serve alcuna chiave per la navigazione o per Road DNA offline.** Le funzioni online sono integrate in `valhalla`; il funzionamento dei singoli provider e la completezza delle schede dipendono dalle credenziali, dalla rete e dai dati disponibili.

1. Ottenere **chiavi personali** sui portali https://myprojects.geoapify.com e https://dev.opentripmap.org. Non inviarle in chat, non salvarle nel repository e non inserirle negli screenshot diagnostici.
2. Nella nuova APK Android aprire **⋮ → API Road DNA**. Inserire la chiave Geoapify e premere **Salva**; ripetere per OpenTripMap. Lo stato conferma se ciascun provider e' configurato; usare **Verifica** per provare una richiesta HTTPS minima o **Elimina** per rimuovere la chiave. I campi sono mascherati, il valore non viene ripresentato dopo il salvataggio.
3. Pianificare un itinerario, aprire **Road DNA · Guida e luoghi da scoprire** e leggere l'analisi locale. Solo con il tasto **Cerca online (su richiesta)** vengono inviate coordinate ai provider: a Geoapify un corridoio di 2 km attorno alla geometria Valhalla, a OpenTripMap fino a cinque punti campione lungo la rotta. Selezionare **Dettagli OpenTripMap** per richiedere la descrizione di un luogo specifico; per un risultato Geoapify e' disponibile **Cerca scheda su OpenTripMap**, con abbinamento conservativo per nome e posizione entro 200 m (nessuna scheda se non e' verificabile). Senza chiavi la ricerca non parte; con una sola chiave funziona solo il relativo provider.
4. Controllare risultati, indicazione di copertura parziale e distanze in linea d'aria: non equivalgono a accessi stradali, deviazioni o visibilita' dei luoghi in moto. Non aggiungere ancora questi POI automaticamente come tappe.

**Protezione delle credenziali:** Android Keystore + AES-GCM, file `noBackupFilesDir` esclusi dai backup Android, niente chiavi nel MotoPack, nei log o nel codice. Geoapify riceve `x-api-key` via HTTPS, OpenTripMap richiede `apikey` come parametro URL HTTPS. Evitare di registrare traffico completo o incollare link con chiavi. Nessuna chiamata periodica, nessun accesso a POI durante navigazione, nessun cambiamento ESP32/BLE.

**Controlli utili dopo aggiornamenti:** test JUnit `RoadDnaOnlineTest.kt`; test manuale `Verifica` per entrambi i provider con le proprie credenziali, ricerca su itinerario reale (Sestriere/Lago Maggiore), cambio rotta durante caricamento, assenza rete, errore 401/429 e controllo che dati e URL con chiavi non entrino nella diagnostica. Una CI finale soltanto quando autorizzata.

## 2. Rigenerazione completa MotoPack — procedura consigliata

### MotoPack v4 e routing motorcycle nativo (integrato in valhalla, 25–27/11/2026)

Il nuovo pacchetto v4 aggiunge l'indice DNA stradale al MotoPack v3 e ricrea il grafo V6 con pyvalhalla 3.9.3. Valhalla Mobile 0.6.6 resta sul motore 3.9.2; compatibilità di lettura e risultati sul telefono da verificare. Il nuovo importatore accetta v4; non è necessario disinstallare Android, cancellare mappe o flashare ESP32. I profili Touring/Panoramico usano costing motorcycle; il livello curve 0–3 vale 0.5/0.6/0.8/1.0, Panoramico 0.8, uso trails 0, exclude_unpaved true. Le preferenze vengono applicate anche a tappe e ricalcoli. Rapido, breve e secondarie mantengono auto. Il server online potrebbe non supportare la preferenza curve.

**Procedura ordinaria — PowerShell Windows.** Dopo il primo clone e la preparazione WSL (§1.1), non occorre eseguire manualmente tutti i convertitori. Per la prima v4, a generazione ferma, aggiornare i launcher come in apertura e aggiornare una sola volta l'ambiente Python da Ubuntu:

~~~bash
source ~/valhalla-env/bin/activate
python -m pip install --upgrade "pyvalhalla==3.9.3"
python -m pip show pyvalhalla
~~~

Controllare che i tre sorgenti siano in C:\MotoGPS\PBF: italy-latest.osm.pbf, italy.poly (corrispondente all'estratto), photon-italy.jsonl.zst. Il launcher non scarica questi file e non installa automaticamente pyvalhalla. Dopo aver riaperto PowerShell:

~~~powershell
moto-motopack NewUI
~~~

Due thread per default; sul Ryzen si può provare `moto-motopack NewUI -Threads 4` se la RAM disponibile lo consente. Il launcher aggiornato rileva v4, aggiorna il checkout WSL, genera e verifica il pacchetto, quindi lo copia in C:\MotoGPS\MotoChatGPS-Italia.motopack. La cartella WSL finale è ~/motogps-build/ItaliaUnificata-RoadDNA-v4. Riutilizza la cache DEM e ricrea gli indici dal PBF; non sovrascrive i sorgenti. Verificare spazio libero anche per staging e vecchia build.

**Se una generazione è in corso, non aggiornare il checkout WSL, i launcher in esecuzione o l'ambiente Python, e non avviare una seconda generazione.** La generazione manuale v4 avviata dall'utente il 25/11 va lasciata terminare; aggiornare i launcher solo dopo. Per riprendere una generazione avviata col launcher mantenere lo stesso checkout e ambiente:

~~~powershell
moto-motopack NewUI -Resume
~~~

Per verificare e copiare un pacchetto v4 già completato (anche manualmente nella cartella standard), usare il launcher aggiornato senza modificare il checkout WSL:

~~~powershell
moto-motopack NewUI -CopyOnly
~~~

**Recupero manuale — Ubuntu WSL** (solo se il launcher non è disponibile). Non usare questi comandi durante una generazione in corso:

~~~bash
cd ~/MotoGPS/moto-gps-waveshare
git fetch origin
git switch NewUI
git pull --ff-only origin NewUI
source ~/valhalla-env/bin/activate
python -m pip show pyvalhalla
df -h ~ /mnt/c
bash scripts/offline_map/rebuild_motopack_wsl.sh \
  --threads 2 \
  --out "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v4"
~~~

Se interrotta, ripetere solo il comando bash con lo stesso output, thread e ambiente, aggiungendo --resume, senza fare un nuovo pull. Per la copia finale verificata vedere più sotto. Un vecchio staging v2/v3 non va riusato per v4.

**Installazione Android:** in PowerShell eseguire `moto-android NewUI`. Copiare il pacchetto in Download sul telefono, fermare la navigazione e importare da Mappe offline → Importa MotoPack (.motopack). Controllare tutti e sei i componenti, incluso DNA stradale; non occorre importarlo separatamente. Nessun flash ESP32 necessario. Prova necessaria: Touring curve 0 e 3, Panoramico, Explorer con tappe, ricalcolo, itinerario lungo e controllo sterrati noti. Costing motorcycle ancora beta; dati OSM non certificano accessi o superficie. La compatibilità del grafo 3.9.3 con il motore Android 3.9.2 e il launcher v4 non sono ancora collaudati.

### Storico — MotoPack v3 con quote DEM (revisione NewUI del 23/11/2026; superato da v4)

**Solo riferimento storico:** questi comandi appartengono alla precedente revisione v3, non al NewUI attuale. La generazione e l'importazione DEM v3 sono state confermate dall'utente. All'epoca, il pacchetto unificato era **MotoPack v3**: MotoMap v4, Photon v2, Tourist/Road DNA v1, grafo Valhalla V5 e archivio DEM Skadi. **Un MotoPack v2 precedente non è accettato dal nuovo importatore v3**; l'utente ha autorizzato questa incompatibilità per poter ripartire con dati aggiornati. Il firmware ESP32 e il protocollo BLE non cambiano.

**Prima di lanciare la rigenerazione**, in **WSL Ubuntu** (non PowerShell) controllare che il progetto sia davvero sul branch di prova e che siano disponibili gli strumenti:

```bash
cd ~/MotoGPS/moto-gps-waveshare
git switch NewUI
git pull --ff-only origin NewUI
source ~/valhalla-env/bin/activate
command -v valhalla_build_config
command -v valhalla_build_elevation
command -v valhalla_build_tiles
command -v valhalla_build_extract
command -v zstd
ls -lh /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf /mnt/c/MotoGPS/PBF/italy.poly /mnt/c/MotoGPS/PBF/photon-italy.jsonl.zst
```

Se `valhalla_build_elevation` non viene trovato, **fermarsi**: occorre rendere disponibile lo script di download dell'installazione Valhalla compatibile con `valhalla-env`; non modificare il PBF né cancellare il vecchio pacchetto per tentare di risolvere. Il downloader Tilezen richiede **internet e spazio aggiuntivo su disco**, perché scarica i DEM di Italia e zone limitrofe; la generazione e l'importazione dell'APK non sono state ancora verificate sul PC/telefono.

**Procedura ordinaria:** usare moto-motopack NewUI da PowerShell (opzioni e installazione in apertura). Il launcher usa Ubuntu-24.04, valhalla-env e due thread per default, sceglie output v2/v3 dal generatore nelle revisioni precedenti (v4 nel NewUI attuale) e verifica il risultato prima della copia Windows. Il lock protegge i launcher concorrenti; non garantisce la protezione da avvii manuali simultanei. Per recupero manuale usare le istruzioni seguenti, senza aggiornare il checkout durante la generazione.

**Alternativa manuale WSL — rigenerazione v3** (dopo un controllo dello spazio libero):

```bash
bash scripts/offline_map/rebuild_motopack_wsl.sh --threads 2 --out "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v3"
```

Il sistema mantiene i tasselli SRTMv3 nella cache persistente `~/motogps-build/DEM-Italia`, **fuori** dalla cartella di output che lo script sostituisce dopo la verifica. Un download successivo può riutilizzare i file già presenti. La cartella può essere cambiata senza spostarla nel PBF:

```bash
MOTOGPS_ELEVATION_CACHE="$HOME/motogps-build/DEM-Italia" \
  bash scripts/offline_map/rebuild_motopack_wsl.sh --threads 2 --out "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v3"
```

Il nuovo componente è `elevation-italy.zip` all'interno di `MotoChatGPS-Italia.motopack`. La verifica Python controlla tipo, SHA-256, lunghezza e presenza minima dei tasselli. L'importatore Android verifica l'intero contenuto prima di installare e copia le quote in `Android/data/com.motogps.android/files/routing/elevation`. Valhalla riceve quel percorso nella configurazione locale. Il grafico delle quote compare **solo nella finestra Road DNA del percorso Android**, aprendo il pannello **Profilo altimetrico**. Se i campioni sono assenti, l'app espone uno stato chiaro e non inventa altitudini.

**Profilo altimetrico in Road DNA:** pianificare un itinerario, scegliere la variante e aprire **Road DNA** dalla scheda della rotta. Sotto l'analisi curve, toccare **Profilo altimetrico — Mostra ▼** per quota minima/massima, salita/discesa e grafico. Toccando **Nascondi ▲** si richiude; il contenuto della finestra scorre indipendentemente dall'anteprima, che non contiene più il pannello. Il pulsante Chiudi resta fuori dal contenuto scorrevole. La resa orizzontale va collaudata. Il pannello non compare durante la guida e l'ESP32 non riceve quote né grafici.

**Quote online quando mancano DEM:** se il percorso non include campioni di quota validi, **l'apertura del solo profilo altimetrico** avvia una singola richiesta al servizio pubblico Valhalla `/height` con la geometria della rotta selezionata (max 4.500 punti, campionamento non più fitto di 100 m). Appare **Recupero online delle quote DEM…**, quindi il grafico viene aggiornato solo con dati validi. Il servizio non è interpellato all'avvio della guida o a ogni ricalcolo. Cambiare variante, generare una nuova anteprima o avviare la navigazione annulla la richiesta e azzera il profilo precedente.

**Road DNA · Guida e luoghi** riunisce curve, profilo DEM espandibile e ricerca turistica offline/online. Il recupero altimetrico resta separato e parte solo aprendo il profilo.

Il recupero online **richiede Internet** e che il server abbia DEM disponibili; senza rete, su HTTP 429/503 o con risposta senza quote, il percorso e l'analisi delle curve restano funzionanti. **Non è prevista alcuna chiamata automatica durante la navigazione o i ricalcoli BLE.** I valori di dislivello ricavati dal server sono comunque indicativi.

**Font del design Dark Touring:** Space Grotesk (titoli e etichette) e Manrope (testo) sono risorse incluse nell'APK `NewUI` e **non richiedono Internet**. I testi SIL Open Font License 1.1 sono nel repository in `docs/licenses/MANROPE_OFL.txt` e `docs/licenses/SPACE_GROTESK_OFL.txt`, con attribuzione nella schermata Informazioni. L'aspetto del font sul telefono resta da validare con la prima build autorizzata.

**Attenzione:** le quote sono DEM, quindi indicative; tornanti e classificazione delle curve sono stimati geometricamente, non misure di aderenza o di velocità consigliata. Il nuovo layout Android è stato compilato e provato con esito positivo secondo l'utente; la generazione/importazione DEM offline resta da collaudare.



### Alternativa manuale WSL — MotoPack v2 (solo branch valhalla precedente all'integrazione v4)

**Un unico comando in WSL** ricrea **MotoMap v4** (strade e copertura), **Photon SQLite v2 con POI OSM** (ricerca indirizzi, carburante, ristorazione e alloggi), **Tourist SQLite v1** (Road DNA turistico) e **Valhalla V5** (grafo moto dal PBF aggiornato), quindi assembla e verifica il pacchetto `MotoChatGPS-Italia.motopack`. Usa lo script `scripts/offline_map/rebuild_motopack_wsl.sh`, presente nel branch stabile `valhalla`.

**Sorgenti attuali in `C:\MotoGPS\PBF`:**

- `italy-latest.osm.pbf`
- `italy.poly` (deve corrispondere all'estratto PBF)
- `photon-italy.jsonl.zst`

Il file sorgente eventualmente presente `valhalla_italia_v5.tar.zst` **non è usato dalla rigenerazione completa**: il grafo viene ricostruito dal PBF. I file di input non vengono sovrascritti.

**Da WSL Ubuntu-24.04** (prima configurare e verificare `valhalla-env` con la sezione 1.1; richiesti `pyvalhalla==3.9.1`, `osmium`, `shapely`, `zstd`):

```bash
cd ~/MotoGPS/moto-gps-waveshare
source ~/valhalla-env/bin/activate
ls scripts/offline_map/rebuild_motopack_wsl.sh
df -h ~
bash scripts/offline_map/rebuild_motopack_wsl.sh --threads 2
```

Se `ls` non trova lo script, aggiornare il branch come nella sezione 1. Per il builder servono `valhalla_build_config`, `valhalla_build_tiles`, `valhalla_build_extract`; verificare con `command -v`. **Non lanciare separatamente i tre convertitori**: lo script li esegue già. Il PC Ryzen ha usato normalmente **due thread**, per evitare di saturare RAM e swap.

**Cartella di output v2:**

```text
/home/mod/motogps-build/ItaliaUnificata-RoadDNA-v2/
├── italy-v4.motomap.zip
├── photon-italy-v2.sqlite
├── tourist-italy-v1.sqlite
├── ValhallaItaliaV5/
│   └── valhalla_tiles.tar.zst
└── MotoChatGPS-Italia.motopack
```

Lo script scrive prima su filesystem **Linux WSL**, in una cartella temporanea; **solo dopo verifica SHA-256** sostituisce la cartella finale esistente. In caso di errore preserva sia l'output precedente sia lo staging interrotto per il successivo `--resume`; se trova file estranei fra gli output, si ferma senza cancellarli. Richiede spazio per vecchia e nuova generazione contemporaneamente, oltre ai grafi Valhalla temporanei. Non usare `sudo` o `rm -rf` per ripartire. Per un'altra destinazione: `--out "$HOME/motogps-build/ItaliaUnificata-Nuova" --threads 2`.

**Verifica al termine** (non affermare che la nuova generazione sia valida solo perché MotoMap ha stampato il numero di tile):

```bash
python3 scripts/offline_map/motopack.py verify \
  "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v2/MotoChatGPS-Italia.motopack"
ls -lh "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v2/"
```

### Ripresa dopo un errore durante Road DNA (storico v2, 21/11/2026)

Se il terminale si arresta con `relation_missing_member_way` dopo avere risolto milioni di nodi, alcune relation OSM hanno membri assenti dall'estratto PBF. Il generatore aggiornato **salta solo quelle relazioni**, non pubblica un poligono incompleto e registra `relation_coverage=partial`, `relation_missing_member_way` e i primi ID saltati nella tabella `tourist_metadata`. Controllare poi laghi e aree protette sui percorsi di interesse; non dichiarare copertura turistica assoluta.

Aggiornare prima il branch stabile `valhalla`; dal repository WSL con `valhalla-env` attivo:

```bash
git switch valhalla
git pull --ff-only origin valhalla
PYTHONPATH=scripts/offline_map python3 -m unittest discover -s scripts/offline_map -p 'test_tourist_to_sqlite.py' -v
bash scripts/offline_map/rebuild_motopack_wsl.sh --threads 2 --resume
```

Il wrapper individua la cartella di staging della destinazione (se presente), verifica l'identità dei file sorgenti e riutilizza i componenti completi. Quando `tourist-italy-v1.sqlite.part` contiene un checkpoint nuovo e valido, la ripresa ricostruisce **soltanto i poligoni**, senza rieseguire i tre passaggi PBF. Se la generazione fallita è stata eseguita con la *vecchia* versione dello script, il `.part` e lo staging potrebbero essere stati cancellati automaticamente: in questo caso `--resume` avvia una nuova generazione o riutilizza solamente i file finali ancora esistenti. Non è possibile recuperare dal terminale le coordinate temporanee già eliminate.

Per il builder diretto su una cartella di output permanente, ripetere **gli stessi** `--pbf`, `--poly`, `--photon`, `--out` e aggiungere `--resume` a `build_motopack_wsl.sh`. Non rinominare un vecchio `.part` per aggirare il controllo di provenienza. In caso di checkpoint parziale (prima della fine della terza passata), va ispezionato e va iniziata una nuova generazione in una directory diversa.

A pacchetto generato, verificare la copertura registrata:

```bash
python3 - "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v2/tourist-italy-v1.sqlite" <<'PY'
import sqlite3, sys
with sqlite3.connect(sys.argv[1]) as db:
    print(dict(db.execute("SELECT key,value FROM tourist_metadata")))
    print("integrity:", db.execute("PRAGMA integrity_check").fetchone()[0])
PY
```

La verifica attesa è `OK: MotoMap v4 + Valhalla V5 + Photon v2`, accompagnata dall'esito finale `PRONTO` dello script.

### Accedere alla cartella WSL da Windows

**Metodo immediato dal terminale WSL:**

```bash
explorer.exe "$(wslpath -w "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v2")"
```

**Metodo diretto da Windows:** premere **Win+R** e incollare il percorso della tua distribuzione (non `Ubuntu` generico):

```text
\\wsl.localhost\Ubuntu-24.04\home\mod\motogps-build\ItaliaUnificata-RoadDNA-v2
```

Anche `\\wsl$\Ubuntu-24.04\home\mod\motogps-build\ItaliaUnificata-RoadDNA-v2` è utilizzabile. Se la distribuzione cambia, verificare con `wsl -l -v` da PowerShell. Non spostare la build su `/mnt/c` durante la compilazione.

**Copia finale in Windows:** il launcher la esegue automaticamente. Se il pacchetto è già pronto, usare `moto-motopack NewUI -CopyOnly` con il launcher aggiornato, senza aggiornare il checkout WSL. Per recupero manuale, da WSL con valhalla-env attivo e revisione corrispondente al pacchetto:

~~~bash
PACK="$HOME/motogps-build/ItaliaUnificata-RoadDNA-v4/MotoChatGPS-Italia.motopack"
DEST=/mnt/c/MotoGPS/MotoChatGPS-Italia.motopack
python3 scripts/offline_map/motopack.py verify "$PACK" &&
  cp -- "$PACK" "$DEST.part" &&
  cmp -- "$PACK" "$DEST.part" &&
  mv -fT -- "$DEST.part" "$DEST"
~~~

Non utilizzare un file .part in Android. Per una build storica v2/v3 usare il percorso e il verificatore del branch/revisione corrispondente, non quello attuale v4.

In Windows sarà `C:\MotoGPS\MotoChatGPS-Italia.motopack`. Per aggiornare il telefono, copiare il file `.motopack` nella cartella **Download** del Samsung (per esempio collegando il telefono via USB, selezionando **Trasferimento file** e copiando il file con Esplora file). Poi interrompere la navigazione e aprire **Moto Chat GPS → Mappe offline → Importa MotoPack (.motopack)**, selezionando il file copiato. Non disinstallare l'app per importare le mappe; servono spazio e alimentazione sufficienti durante l'operazione.

**Dopo l'import v4:** Mappe offline mostra sei righe con presenza e dimensioni dei componenti: MotoMap, Valhalla, Photon, DEM, DNA turistico, DNA stradale. MotoMap conta i pacchetti ZIP, non le singole tile di contesto; le dimensioni sono quelle installate, non del MotoPack compresso. In Opzioni avanzate · componenti separati è possibile importare individualmente tutti e sei: MotoMap .motomap.zip, Valhalla .tar/.tar.zst, Photon SQLite, elevation-italy.zip (Skadi Italia), tourist-italy-v1.sqlite e road-dna-italy.sqlite. Non avviare più importazioni insieme o durante la navigazione. Il DEM singolo riusa l'installatore del pacchetto e riapre il motore Valhalla al prossimo calcolo; il DNA turistico viene verificato e sostituito come nel pacchetto. La finestra opzioni percorso non oscura più la mappa; il testo Touring/Panoramico descrive il costing nativo. Collaudare le nuove importazioni singole e lo stato dopo riavvio dell'app. Verifica integrità del pacchetto e installazione dei componenti sono operazioni distinte: conservare un backup valido.



### Interfaccia Android riorganizzata (branch di integrazione)

Nella schermata iniziale la ricerca destinazione è l'azione principale, seguita da **Crea tour**, **Tour salvati**, collegamento ESP32 e **Mappe offline**. Il tema giorno/notte resta nella barra superiore; **Altre opzioni** ospita diagnostica e registrazione replay GPS, esportazione log e informazioni/licenze. Non sono cambiati algoritmi GNSS/IMU, routing, BLE né firmware.

**Mappe offline:** il pulsante principale **Importa MotoPack (.motopack)** aggiorna MotoMap v4, Valhalla V5 e Photon v2 insieme. Le importazioni singole MotoMap ZIP, indice Photon SQLite e grafo Valhalla, oltre alle opzioni di eliminazione, restano disponibili tramite **Opzioni avanzate · componenti separati**. Controllare lo stato dei tre componenti prima di navigare; non disinstallare l'app per aggiornare le mappe.

**Salta prossima tappa:** disponibile durante **qualsiasi** navigazione con almeno una tappa intermedia ancora pendente, non soltanto nei tour circolari. Toccare il pulsante e confermare da fermi: la tappa corrente viene esclusa solo dopo che Valhalla ha restituito una nuova rotta valida; tappe successive e **destinazione finale** vengono conservate. Sui tour circolari si aggiorna anche il checkpoint di ripresa. Sui percorsi ordinari non si crea un checkpoint circolare. Se ci si dirige direttamente all'arrivo senza tappe intermedie, il pulsante non compare. Sul branch attuale di test è presente anche il pulsante ESP32 **blu `>>`**, con doppio tocco di conferma, visibile quando ci sono tappe residue; il salto tappa di una revisione precedente è stato provato dall'utente. La validazione completa dopo l'ultimo hardening resta pendente. Non attribuire automaticamente questo comportamento a un firmware `valhalla` più vecchio.

### Ricerca indirizzi e POI (offline prima, online come fallback)

**Nella baseline `valhalla`:** cercare una destinazione o una tappa interroga prima Photon SQLite v2 italiano; **se non restituisce risultati**, usa Photon online quando disponibile, anche per luoghi fuori Italia. I risultati offline sono ordinati con preferenza alle corrispondenze pertinenti vicine al GPS; quelli online richiedono fino a 30 candidati e applicano una preferenza geografica analoga, mostrando al massimo otto risultati. Quando il GPS è disponibile, la distanza mostrata è **in linea d'aria**, non chilometri di guida. Una città espressamente indicata (es. `Via Roma, Torino`) prevale sulla vicinanza.

**Verifica ancora richiesta su APK finale:** `Via Roma` vicino, `Via Roma, Torino`, località estera, GPS assente e rete assente. Il database Photon non è garantito come indice esaustivo di categorie POI: trovare un marchio di distributore non dimostra la ricerca di tutti i distributori entro un raggio. Questa modifica non richiede rigenerare MotoPack.

### Strade di contesto quando si naviga online senza MotoPack

Valhalla **online** calcola il percorso ma **non fornisce da solo** le strade grigie dell'ESP32. Nella schermata di anteprima, dopo il calcolo, premere **Avvia navigazione**: se mancano tile del corridoio, l'app propone **Prepara strade OpenFreeMap** e permette **Avvia e scarica** oppure **Avvia senza download**. Lo scaricamento è un'azione esplicita, non parte automaticamente dal GPS; i file restano in cache per gli utilizzi successivi. La rotta verde può partire subito, mentre le strade grigie compaiono dopo la disponibilità dei dati. Il download ha limiti documentati di **3.000 tile / 50 MB**.

**Bug riscontrato durante il test del 20/11 (senza MotoPack):** `MainActivity` non collegava i callback di conteggio tile e download, quindi il dialogo non compariva e il contesto restava vuoto. Corretto e integrato in `valhalla`; per verificare il caso specifico sul dispositivo Per una nuova prova controllare se la UI propone il corridoio e se la diagnostica registra `OFM_COVERAGE` e `OFM_CORRIDOR`; `OSM_CONTEXT segments=0` da solo non certifica un errore del routing.

**Larghezza del corridoio (integrata):** la fascia OpenFreeMap segue la geometria della rotta ed è stata ampliata a **sette tile z14 in totale**: la tile attraversata e tre tile adiacenti per lato, per mantenere strade grigie disponibili anche in caso di piccole deviazioni. Non è una modifica alla zona coperta dal MotoMap italiano. Il comportamento con MotoPack grandi e itinerari estesi resta da verificare sul campo. **Limiti invariati:** massimo 3.000 tile pianificate e 50 MiB scaricabili; una rotta troppo estesa può produrre l'avviso di corridoio troppo grande, senza download automatico in tranche. Il limite di pianificazione si applica prima della sottrazione delle tile già presenti, comportamento da migliorare solo dopo verifica del caso pratico.

**Rotonde con OpenFreeMap (fallback geometrico integrato, da collaudare):** il decoder MVT restituisce geometria reale ma non gli ID OSM originali; per questo il riconoscimento topologico di MotoMap continua a prevalere, mentre in assenza del suo focus viene tentato un riconoscimento geometrico conservativo di circuiti OpenFreeMap con estremi coincidenti e almeno tre bracci. Non si inventano nodi OSM e non si presume connettività quando due linee si incrociano. La diagnostica aggiunge l'evento `OFM_RING` con `edges`, `loops`, `rejected`, `focus`, `exits`. **Per il collaudo online:** installare il nuovo APK, partire senza MotoPack italiano (oppure fuori copertura), autorizzare il corridoio OpenFreeMap, registrare la diagnostica completa durante l'avvicinamento e il passaggio in una rotonda con più ingressi; controllare `OFM_RING focus=1`, l'anello intero e la presenza delle uscite. Eventi `focus=0` non garantiscono un bug: il candidato può essere ambiguo o non chiuso. La selezione delle strade non appartenenti all'anello può ancora variare durante il movimento; **non dichiarare raggiunta la parità online/offline finché la prova non è positiva**. Questa modifica è solo Android, non richiede rigenerazione MotoPack e non modifica il firmware ESP32.

**Copertura mista Italia/Francia:** se hai MotoMap Italia installato e calcoli un itinerario oltre confine, la logica del corridoio verifica **tutta la rotta**, esclude dal conteggio le tile già coperte dal MotoMap e propone di scaricare solo quelle ancora mancanti, anche francesi. È presente un test specifico; verificare comunque il comportamento su tratte reali. **Attenzione:** il download OpenFreeMap aggiunge solo strade di contesto grigie: non estende Valhalla V5 Italia, quindi i percorsi francesi necessitano di routing online salvo disponibilità di un grafo locale adeguato. Se il piano supera 3.000 tile o 50 MB, attualmente non esiste download automatico a tranche; suddividere il viaggio o predisporre dati offline appropriati. Il conteggio viene effettuato in anteprima e va verificata la fluidità su MotoMap grandi.

**Ricerca POI online per categoria (integrata, copertura provider da verificare):** quando la query coincide con una delle parole generiche documentate, Android cerca prima per categoria nel nuovo SQLite POI OSM; se indisponibile o privo di risultati, interroga Photon online con `include=osm.amenity.*` / `osm.tourism.*`, **senza `q` testuale** e con `bbox` limitata alla zona GPS (raggi progressivi 15, 50, 150 km; fino a otto risultati ordinati per distanza). Il risultato viene verificato nuovamente tramite `osm_key`/`osm_value` e distanza. Se non c'è fix GPS, o il server non supporta i filtri, la ricerca generica restituisce nessun risultato: **non vengono mostrate attività lontane perché contengono 'trattoria' o 'hotel' nel nome**. Query di indirizzo o nome proprio (es. `Trattoria da Mario`, `Via Roma, Torino`) restano ricerche testuali normali. Nessun Overpass, nessuna rigenerazione MotoPack richiesta per questa correzione: serve nuovo APK. **Compatibilità effettiva del filtro con il server pubblico Photon e test Android non ancora verificati su dispositivo.**

### POI offline: carburante, ristoranti, bar e alloggi

Nella versione integrata la procedura **unica** di rigenerazione crea ora un indice di punti di interesse direttamente dentro `photon-italy-v2.sqlite`, usando **`italy-latest.osm.pbf`**: nodi e perimetri OSM con tag `amenity=fuel/restaurant/fast_food/cafe/bar/pub` e `tourism=hotel/motel/guest_house/hostel/apartment/chalet`. L'indice contiene categoria, sottotipo, nome (o un'etichetta generica) e coordinate; **non richiede un quarto file nel MotoPack né cambia lo schema principale Photon v2**. Il generatore usa `pyosmium` già previsto negli strumenti WSL e un indice su disco per i nodi delle geometrie.

**Comando WSL (ambiente e PBF già configurati):**

```bash
cd ~/MotoGPS/moto-gps-waveshare
git switch valhalla
git pull --ff-only origin valhalla
source ~/valhalla-env/bin/activate
bash scripts/offline_map/rebuild_motopack_wsl.sh --threads 2
```

Lo script genera normalmente MotoMap, Photon + POI e Valhalla in staging, verifica il bundle e **sostituisce la cartella di output solo a lavoro completato**. Senza modifica del formato del MotoPack, `motopack.py verify` mantiene il controllo dei tre componenti. Per aggiungere i soli POI a **una nuova copia** di Photon v2 già pronta, senza ricostruire il resto, si può usare in alternativa:

```bash
python3 scripts/offline_map/add_poi_to_photon.py \
  --pbf /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf \
  --sqlite /percorso/alla/copia/photon-italy-v2.sqlite
```

**Non puntare questo comando al Photon attualmente installato sul telefono o a un file di produzione senza backup**: lo script modifica il file SQLite indicato e rifiuta di eseguire una seconda aggiunta allo stesso indice.

### Parole chiave per la ricerca POI offline

Inserire **una delle parole o frasi riportate esattamente nella tabella** nel campo di ricerca destinazione o tappa. Maiuscole e accenti vengono normalizzati. Le parole sono riconosciute come categoria solo quando la query contiene l'alias, **senza aggiungere città o altre parole** (esempio: `bar` è una ricerca di categoria, `Bar Centrale` è una ricerca per nome).

| Categoria | Parole chiave riconosciute nell'APK | Tipi OSM cercati |
| --- | --- | --- |
| **Carburante** | `distributore`, `distributori`, `benzinaio`, `benzinai`, `distributore benzina`, `distributori benzina`, `distributore carburante`, `distributori carburante`, `stazione di servizio`, `stazioni di servizio` | `amenity=fuel` |
| **Ristoranti** | `ristorante`, `ristoranti`, `trattoria`, `trattorie`, `osteria`, `osterie` | `amenity=restaurant`, `amenity=fast_food` |
| **Bar e caffetterie** | `bar`, `caffe`, `caffè`, `caffetteria`, `caffetterie`, `pub` | `amenity=bar`, `amenity=cafe`, `amenity=pub` |
| **Pernottamento** | `albergo`, `alberghi`, `hotel`, `motel`, `pensione`, `pensioni`, `affittacamere`, `ostello`, `ostelli` | `tourism=hotel`, `tourism=motel`, `tourism=guest_house`, `tourism=hostel`, `tourism=apartment`, `tourism=chalet` |

**Comportamento:** con **MotoPack rigenerato con l'indice POI**, l'APK aggiornato e un **fix GPS valido**, l'app cerca i POI della categoria nelle vicinanze e mostra fino a otto risultati per distanza geografica approssimata. Per esempio, cercare `distributore` restituisce tutti i `amenity=fuel` disponibili nell'indice, anche **senza marchio**, non un elenco fisso di Eni/IP/Q8. Cercare invece `Eni` o `Q8` resta una normale ricerca Photon per nome. I risultati possono essere scelti come destinazione o tappa; le distanze mostrate sono **in linea d'aria**.

**Compatibilità:** con il vecchio Photon SQLite v2 senza `poi_places`, o senza GPS valido, la ricerca torna al normale Photon per testo; **non** esegue più interrogazioni speciali ai marchi e non garantisce un elenco completo dei distributori. Se il motore locale non trova risultati, l'app può utilizzare il Photon pubblico quando è disponibile una connessione. La ricerca per categoria copre i POI OSM presenti nel **PBF Italia**; non è un elenco di attività verificate come aperte né una ricerca lungo il percorso. `trattoria` cerca tutti i ristoranti del gruppo, `hotel` include altre tipologie di alloggio. La nuova funzione richiede ancora collaudo di APK, MotoPack e tempi di query sul dataset italiano completo.

## 3. GitHub Actions e Android

### Uso quotidiano

Usare i comandi brevi in apertura. Android usa JAVA_HOME valido o JBR nella posizione standard di Android Studio; non occorre avviare l'IDE. Gli script Windows rifiutano modifiche locali tracciate e revisioni divergenti, aggiornano i submodule e interrompono installazione/flash se la build fallisce. Per procedure manuali vedere sotto.

[GitHub Actions — Project Build](https://github.com/thriller47/moto-gps-waveshare/actions/workflows/project-build.yml). I job `native`, `android` ed `esp32` sono selettivi; `skipped` non è equivalente a un test superato. Per avviare un solo job: pagina Project Build → **Run workflow** → branch `valhalla` → attivare solo la casella desiderata → **Run workflow**. **Non avviare workflow per questa revisione documentale.** Per il codice avviare **una sola CI consolidata alla fine**; una modifica al solo manuale non richiede build.

Gli artifact della run corretta possono includere il firmware `ESP32-Firmware` (`moto-gps-waveshare.bin`, bootloader e partizioni) e l'APK `Glimpse-MOTO-GPS-Android-Final.apk` (in alcuni casi dentro un archivio da estrarre). Controllare sempre **branch, commit e firma**: non installare a caso un APK di un branch diverso.

**Da PowerShell Windows, con GitHub CLI installata e autenticata** (sostituire `ID_RUN` con il numero della run mostrato nel sito):

```powershell
gh run list -R thriller47/moto-gps-waveshare -b valhalla -w project-build.yml -L 10
gh run download ID_RUN -R thriller47/moto-gps-waveshare -n ESP32-Firmware -D C:\MotoGPS\ESP32-Firmware
```

**Prima installazione Android Studio (solo nuovo PC):** scaricare Android Studio dal sito ufficiale Android Developers, completare la procedura iniziale, aprire **SDK Manager** e installare **Android SDK Platform 37 (pacchetto 37.0)**, **Platform-Tools** (include `adb`), **Build-Tools** e **NDK (Side by side) 29.0.14206865**. Aprire come progetto **`platforms/android`**, attendere la sincronizzazione Gradle e autorizzare eventuali download. Se `gradlew.bat` non parte, verificare di essere nella cartella `platforms/android`. Per il debug USB: sul telefono attivare *Opzioni sviluppatore → Debug USB*, collegare un cavo dati e confermare la finestra di autorizzazione RSA; `& $adb devices` deve mostrare il seriale con stato `device`, non `unauthorized`. Se il seriale cambia, usare quello visualizzato invece dell'esempio.

### Java 21 per la build locale (anche con Android Studio recente)

Il launcher richiede un JDK 21 completo (java.exe, javac.exe e versione nel file release). Cerca JAVA_HOME, JBR di Android Studio, directory standard Eclipse Adoptium/Microsoft/Java, .jdks dell'utente e Java nel PATH. Salta le versioni incompatibili e imposta JAVA_HOME per la sessione, passando anche org.gradle.java.home a Gradle. Non modifica il JBR di Android Studio o le variabili permanenti. Se manca JDK 21:

```powershell
winget install --id EclipseAdoptium.Temurin.21.JDK -e
```

Riaprire PowerShell e rilanciare moto-android NewUI (o il branch attivo). Per un JDK in posizione non standard impostare JAVA_HOME al suo percorso. Per la build manuale o Android Studio selezionare JDK 21 anche come Gradle JDK; verificare con gradlew.bat --version. Sul PC officina il 26/11 Java 25.0.4 ha causato 20 errori Mockito su 347 test: Byte Buddy supportava al massimo Java 22. L'utente ha confermato di aver risolto passando a JDK 21. Non disabilitare i test o usare il flag sperimentale Byte Buddy per aggirare il problema. La CI mantiene JDK 17.

### Errore SDK location not found su PC nuovo

Il launcher aggiornato individua l'SDK prima di Gradle: usa sdk.dir valido in local.properties, poi ANDROID_HOME, ANDROID_SDK_ROOT e infine la cartella standard dell'utente. Imposta entrambe le variabili nella sessione del launcher e usa lo stesso SDK per ADB. Non sovrascrive local.properties né modifica permanentemente le variabili Windows. Se sdk.dir è presente ma non valido, correggerlo esplicitamente; non viene ignorato.

Dopo aver aggiornato il repository, reinstallare i launcher:

```powershell
Set-Location C:\MotoGPS\moto-gps-waveshare
git switch NewUI
git pull --ff-only origin NewUI
.\install-moto-commands.ps1
```

Chiudere e riaprire PowerShell, quindi `moto-android NewUI`. Usare il branch attivo appropriato dopo l'integrazione.

Se l'SDK non viene trovato, completare SDK Manager in Android Studio e verificare il percorso indicato in Android SDK Location. Per il percorso standard, oppure sostituendo il valore di $sdk con quello effettivo:

```powershell
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
Test-Path (Join-Path $sdk 'platforms')
# Proseguire solo se True
[Environment]::SetEnvironmentVariable('ANDROID_HOME', $sdk, 'User')
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
```

Se local.properties contiene un vecchio sdk.dir, aprire il progetto in Android Studio e correggere la configurazione SDK oppure modificare soltanto quella riga nel file C:\MotoGPS\moto-gps-waveshare\platforms\android\local.properties (esempio sdk.dir=C:/Users/Utente/AppData/Local/Android/Sdk). Non cancellare altre proprietà locali. Il file è specifico del PC. La rilevazione non installa SDK Platform 37, NDK, CMake o licenze mancanti: completare SDK Manager se richiesto.

**Build Android manuale di recupero (PowerShell):** se si usa Android Studio, aprire `C:\MotoGPS\moto-gps-waveshare\platforms\android` (non la root). Versioni di riferimento per `valhalla`: JDK/JBR 21, Android SDK Platform **37**, Android Gradle Plugin **9.1.1**, Gradle wrapper **9.3.1** e CMake 3.22.1. Android Studio deve supportare AGP 9.1.1 (almeno Panda 3 Patch 1); in CI rimane JDK 17. **Su `valhalla` il NDK richiesto è `29.0.14206865`** per il supporto alle pagine da 16 KB; il vecchio NDK 27 rimane solo nei checkout non aggiornati.

### Alternativa manuale — aggiornare, testare, compilare e installare Android

Aprire PowerShell Windows; in alternativa usare il terminale PowerShell di Android Studio (Alt+F12). Collegare il Samsung via USB e autorizzare il debug. Copiare l'intero blocco seguente in PowerShell Windows, non in WSL. Si può lasciare in esecuzione la rigenerazione MotoPack in WSL: utilizzare il checkout Windows separato.

Il branch attivo al 24/11/2026 è `NewUI`; dopo il merge autorizzato sostituirlo con `valhalla`. Il blocco si interrompe in caso di errore Git, test/build o installazione, evitando di installare un APK precedente dopo una build fallita.

```powershell
& {
    $branch = "NewUI"
    Set-Location "C:\MotoGPS\moto-gps-waveshare" -ErrorAction Stop
    git switch $branch
    if ($LASTEXITCODE -ne 0) { throw "Cambio branch fallito" }
    git pull --ff-only origin $branch
    if ($LASTEXITCODE -ne 0) { throw "Aggiornamento Git fallito" }
    git log -1 --oneline

    Set-Location "C:\MotoGPS\moto-gps-waveshare\platforms\android" -ErrorAction Stop
    .\gradlew.bat testDebugUnitTest assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Build fallita: APK non installato" }

    $adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    if (-not (Test-Path $adb)) { throw "ADB non trovato: verificare Android SDK" }
    & $adb devices
    if ($LASTEXITCODE -ne 0) { throw "Errore ADB" }
    & $adb -s R5CXA3SF4QT install -r ".\app\build\outputs\apk\debug\app-debug.apk"
    if ($LASTEXITCODE -ne 0) { throw "Installazione APK fallita" }
}
```

Risultati attesi: commit corretto in Git, `BUILD SUCCESSFUL` da Gradle e `Success` da ADB. Se Git segnala modifiche locali in conflitto, fermarsi senza forzare il checkout. Se Android Studio richiede la sincronizzazione dopo il pull, usare **File → Sync Project with Gradle Files**. Non serve eseguire `clean` di routine. La procedura consolidata non è stata ancora verificata sulla nuova revisione NewUI.

**Installazione sul Samsung in uso (PowerShell):** il seriale ADB attuale è `R5CXA3SF4QT`. Il comando sopra è quello utilizzato dall’utente per aggiornare l’APK debug, dalla cartella `platforms/android`. La variabile `$adb` indica l’eseguibile ADB dell’Android SDK locale; se è già definita nella sessione PowerShell, non occorre ridefinirla. `-s` evita l’errore «more than one device/emulator» selezionando il telefono corretto; `-r` mantiene i dati dell’app quando firma e versionCode consentono l’aggiornamento. Controllare il seriale con `& $adb devices` se si cambia telefono. **Build Android e audit ELF 16 KiB:** confermati dall'utente il 22/11/2026 (sei librerie PASS, zero segmenti LOAD non validi); installazione e funzionamento su Samsung confermati dall'utente. I job native e Android della CI sono stati riferiti verdi dopo i fix del 22/11; il job ESP32 non è stato eseguito in questo ciclo. La verifica ZIP locale non è stata registrata separatamente.

### Verifica librerie Android a 16 KB (integrata in `valhalla`)

Se Android Studio segnala `Controllo allineamento ELF non riuscito` per `libmotogps_jni.so`, `libzstd-jni-*.so` o `libvalhalla-wrapper.so`, **non è un problema dei MotoPack**. Il linker del codice C++ deve produrre segmenti ELF `LOAD` allineati a 16 KB e anche le librerie precompilate devono essere compatibili. Nel branch di sviluppo sono configurati: NDK `29.0.14206865`; linker flags `-Wl,-z,max-page-size=16384` e `-Wl,-z,common-page-size=16384` per `motogps_jni`; `zstd-jni` 1.5.7-13 e `valhalla-mobile` 0.6.6. **Il fatto che il Gradle compili non prova che tutti i .so precompilati siano già conformi.**

In **Android Studio → Settings → Languages & Frameworks → Android SDK** installare **SDK Platform 37** e, nella scheda **SDK Tools**, il componente **NDK (Side by side)** versione `29.0.14206865` (eventualmente tramite *Show Package Details*). La libreria `zstd-jni` 1.5.7-13 richiede API 37 per compilare: `compileSdk` è 37, ma **`targetSdk` resta 35** e `minSdk` resta 26. AGP 9.1.1 usa Kotlin integrato; non riapplicare `org.jetbrains.kotlin.android`. Oppure installare dal terminale PowerShell con SDK command line tools:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\cmdline-tools\latest\bin\sdkmanager.bat" "platforms;android-37.0" "ndk;29.0.14206865"
Set-Location "C:\MotoGPS\moto-gps-waveshare\platforms\android"
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Dopo la compilazione, con Python 3 installato, controllare **tutte le librerie ELF 64-bit nel nuovo APK**:

```powershell
Set-Location "C:\MotoGPS\moto-gps-waveshare"
py -3 scripts\diagnostics\check_android_16k_elf.py platforms\android\app\build\outputs\apk\debug\app-debug.apk
```

**Verifica ZIP 16 KB (PowerShell, dopo la build):** individuare il proprio `zipalign.exe` in `$env:LOCALAPPDATA\Android\Sdk\build-tools\` e sostituire la versione del percorso se diversa:

```powershell
Set-Location "C:\MotoGPS\moto-gps-waveshare\platforms\android"
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\zipalign.exe" -c -P 16 -v 4 ".\app\build\outputs\apk\debug\app-debug.apk"
```

Risultato atteso: righe `PASS` per ogni `lib/arm64-v8a/*.so` e `0 invalid LOAD segments`; un `FAIL` identifica la libreria da correggere nel progetto o presso il suo distributore. Per la separata verifica ZIP/APK usare `zipalign.exe -c -P 16 -v 4` della cartella *build-tools* di Android SDK (versione 35+). La CI `Project Build` esegue **entrambe** le verifiche dopo la build; controllare che il job Android non sia saltato (`skipped`) e che la verifica sia `PASS`.

**Prova finale sul dispositivo:** eseguire `adb shell getconf PAGE_SIZE` (16384 su kernel con pagine da 16 KB), quindi testare avvio, caricamento MotoPack `.tar.zst`, ricalcolo offline Valhalla e BLE. Il componente Valhalla Mobile 0.6.6 usa un engine 3.9.2 anziché 3.9.1: controllare l'apertura dei grafi V5 precedenti prima di considerarlo validato. Non rigenerare il MotoPack come prima risposta a un semplice problema di allineamento ELF.

`adb install -r` aggiorna l'app soltanto con firma e versionCode compatibili. **Non disinstallare l'app per tentativi:** rischi di perdere mappe, database e checkpoint dei tour. Vedi [guida alla firma APK](android-apk-signing.md). Dopo un aggiornamento APK, ricontrollare lo stato delle tre mappe: installare codice nuovo non equivale a rigenerarle.



## 4. Ambiente ESP-IDF Windows, comando `moto`, compilazione locale

**Configurazione di riferimento del PC Windows:**
- Framework: `C:\Espressif\frameworks\esp-idf-v5.5.6`
- Strumenti e virtualenv: `C:\Espressif`
- Python usato da IDF: `C:\Espressif\python_env\idf5.5_py3.11_env\Scripts\python.exe` (Python 3.11.2)
- Repository: `C:\MotoGPS\moto-gps-waveshare`
- Firmware: `C:\MotoGPS\moto-gps-waveshare\platforms\esp32`

Usare **PowerShell** salvo dove indicato CMD. I percorsi degli strumenti possono variare se l'installer è stato configurato diversamente.

### A. Installazione e recupero degli strumenti

Installare Git for Windows e **ESP-IDF 5.5.6** con installer Windows Espressif (https://dl.espressif.com/dl/esp-idf/), abilitando ESP32-S3. Dopo l'installazione controllare da **PowerShell**:

~~~powershell
Test-Path "C:\Espressif\frameworks\esp-idf-v5.5.6\export.bat"
Test-Path "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts\python.exe"
& "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts\python.exe" --version
~~~

**Se `install.bat` non trova Python:** `.\install.bat esp32s3` rispondeva `The following tools are not installed in your environment: python`, anche se Python 3.11 esisteva. La **soluzione verificata** è aggiungere la cartella dell'ambiente virtuale al PATH **della stessa sessione PowerShell** e impostare `IDF_TOOLS_PATH`:

~~~powershell
$env:IDF_TOOLS_PATH = "C:\Espressif"
$env:Path = "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts;$env:Path"
python --version
cd C:\Espressif\frameworks\esp-idf-v5.5.6
.\install.bat esp32s3
~~~

Risultato ottenuto: `All done! You can now run: export.bat`. Non occorre ripetere `install.bat` a ogni avvio. Se il comando `python --version` fallisce, verificare innanzitutto il percorso dell'eseguibile; **non cancellare le toolchain**.

### B. Attivazione manuale e verifica

Sempre nella finestra PowerShell dove sono impostati **entrambi** `IDF_TOOLS_PATH` e `Path`:

~~~powershell
cmd.exe /k 'call "C:\Espressif\frameworks\esp-idf-v5.5.6\export.bat" && cd /d "C:\MotoGPS\moto-gps-waveshare\platforms\esp32"'
~~~

Il log di avvio riuscito conteneva:
- `Checking python version ... 3.11.2`
- `Checking python dependencies ... OK`
- `Establishing a new ESP-IDF environment ... OK`
- `Done! You can now compile ESP-IDF projects.`

Se dopo l'attivazione appare `Impossibile trovare il percorso specificato`, verificare la cartella del repository: **non è necessariamente un errore di ESP-IDF**. Se in CMD appare `"'call" non è riconosciuto`, il comando `cmd.exe /k '...'` è stato incollato **in CMD invece che in PowerShell**. In CMD, dopo l'attivazione, usare solo i comandi CMD indicati.

Nella finestra **CMD** aperta da `cmd.exe /k`:

~~~cmd
cd
idf.py --version
~~~

Il nome della versione atteso è `ESP-IDF v5.5.6`; il suffisso opzionale `-dirty` indica modifiche nel checkout Git del framework, non un errore dell'ambiente.

### C. Ricreare il comando breve moto dopo la reinstallazione

In una **nuova PowerShell** (non CMD), creare un backup del profilo e aggiungere la funzione. Il blocco seguente è quello **usato con successo**, aggiornato per Python 3.11 e la cartella MotoGPS. Se ripetuto, aggiunge una seconda definizione `moto`: per mantenerne una sola, usare una volta soltanto e controllare il backup prima di ripeterlo.

~~~powershell
New-Item -ItemType Directory -Force -Path (Split-Path $PROFILE) | Out-Null
if (Test-Path $PROFILE) {
    Copy-Item $PROFILE "$PROFILE.bak" -Force
}

@'
function moto {
    $env:IDF_TOOLS_PATH = "C:\Espressif"
    $env:Path = "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts;$env:Path"
    cmd.exe /k 'call "C:\Espressif\frameworks\esp-idf-v5.5.6\export.bat" && cd /d "C:\MotoGPS\moto-gps-waveshare\platforms\esp32"'
}
'@ | Add-Content -Path $PROFILE -Encoding UTF8
~~~

**Se PowerShell blocca il profilo:** `. $PROFILE` restituiva `PSSecurityException: L'esecuzione di script è disabilitata`. Per consentire l'esecuzione degli script locali **solo per l'utente corrente**:

~~~powershell
Get-ExecutionPolicy -List
Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned
. $PROFILE
Get-Command moto
moto
~~~

Confermare con `S` quando richiesto. La policy `RemoteSigned` consente gli script locali; quelli scaricati da Internet contrassegnati come remoti devono essere firmati o esplicitamente sbloccati dopo verifica. Se una policy aziendale o di gruppo prevale, **non forzarla**: usare l'attivazione manuale della sezione B.

Ora `moto` va digitato **in PowerShell** e apre CMD con IDF attivo nella cartella ESP32. Verificare con `idf.py --version`. L'attivazione dell'ambiente non equivale a un flash o a un test del dispositivo.

### D. Compilazione e flash manuali di recupero

Dopo `moto`, nella finestra CMD:

~~~cmd
idf.py --version
idf.py -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;sdkconfig.perf.defaults" build
~~~

Solo in caso di necessità di pulizia della build (verificare di essere nella cartella del firmware):

~~~cmd
idf.py fullclean
idf.py -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;sdkconfig.perf.defaults" build
~~~

Con scheda Waveshare connessa a COM3 e monitor seriale chiuso:

~~~cmd
idf.py -p COM3 flash monitor
~~~

**Nel firmware di riferimento sono abilitate le opzioni ESP32 CURVE_ZOOM, SUBPIXEL, MAP_DIRTY_TILES e PERF_TELEMETRY.** Anche le build CI di valhalla usano questi quattro flag e `sdkconfig.perf.defaults`. Per una build locale precedentemente configurata senza statistiche FreeRTOS, verificare le righe `CONFIG_FREERTOS_GENERATE_RUN_TIME_STATS` in `platforms\\esp32\\sdkconfig`: i nuovi defaults non sovrascrivono un sdkconfig già esistente. Se la configurazione rimane precedente, rigenerarla con cura (salvando eventuali impostazioni personalizzate), senza cancellare partizioni flash, mappe o NVS. La telemetria periodica aiuta la diagnosi LVGL ma non è di per sé una garanzia di fluidità.

**Recupero errore telemetria FreeRTOS / xCoreID:** verificare le quattro voci richieste in sdkconfig.perf.defaults. Da CMD ESP-IDF nella cartella firmware:

~~~cmd
findstr /B /C:"CONFIG_FREERTOS_GENERATE_RUN_TIME_STATS=" /C:"CONFIG_FREERTOS_RUN_TIME_STATS_USING_ESP_TIMER=" /C:"CONFIG_FREERTOS_RUN_TIME_COUNTER_TYPE_U64=" /C:"CONFIG_FREERTOS_VTASKLIST_INCLUDE_COREID=" sdkconfig
~~~

Devono essere tutte y. Il launcher tenta la migrazione mirata con backup datato; se fallisce usare menuconfig o confrontare il backup prima di rigenerare la configurazione. Non cancellare sdkconfig senza backup, non flashare dopo una build fallita.

**Versioni da non confondere:** il PC Windows usa ESP-IDF **5.5.6**; la job ESP32 GitHub Actions del repository utilizza l'immagine **5.5.5**. Non modificare il progetto per far coincidere automaticamente i due ambienti.

La riuscita del comando `moto` **non dimostra da sola** che compilazione, flash o prova su strada siano passati.

---

**Test sperimentale predizione curva ESP32 (19/11/2026, branch di test):** l'opzione CMake `MOTO_ESP_TURN_ASSIST_EXPERIMENT` è **ON per default** dopo il collaudo e l'integrazione in `valhalla`. La versione precedente A resta ottenibile esplicitamente con `OFF`. Per provare l'assistenza hardware curva mantenendo inalterato Android e il filtro IMU, da **PowerShell con ESP-IDF già attivo** e cartella `platforms\\esp32` lanciare `idf.py -DMOTO_ESP_TURN_ASSIST_EXPERIMENT=ON -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;sdkconfig.perf.defaults" build`, verificando che la configurazione CMake utilizzi realmente `ON`. Per tornare al firmware A, eseguire `idf.py -DMOTO_ESP_TURN_ASSIST_EXPERIMENT=OFF -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;sdkconfig.perf.defaults" build` e flashare la build precedente o la nuova build OFF. Nella CI standard di `valhalla` il flag è ON; per il rollback usare `-DMOTO_ESP_TURN_ASSIST_EXPERIMENT=OFF`. Non fare flash prima che il build ON sia verde. La modifica non replica C2 identico: non ricevendo nuovi fix GPS ad ogni render, corregge solo con nuovi ancoraggi BLE reali e mantiene uno scostamento eventualmente residuo durante la sosta fino al successivo anchor. Raccogliere il log diagnostico completo nel giro di prova, e confrontare il comportamento rispetto al firmware A precedente.

**Nota storica:** artifact Turn Assist del 19/11 e dettagli di confronto sono conservati nello [snapshot precedente](archive/MANUALE_OPERATIVO_PRE_AUTOMAZIONE_2026-11-24.md).

**Salto tappa nei percorsi non circolari e marcatori ESP32 (integrati in `valhalla`):** nel percorso normale con almeno una tappa intermedia, una volta avviata la navigazione, Android mostra **Salta prossima tappa**. Confermare per chiedere a Valhalla una rotta verso le tappe restanti o direttamente la destinazione finale. La destinazione non si può saltare e, se il calcolo fallisce, il percorso rimane invariato. L'ESP32 mostra **cerchi gialli numerati 1–8** sulla linea verde, solo per le tappe intermedie ancora da visitare nella finestra visibile; un marker fuori mappa non viene visualizzato. Il marker della tappa raggiunta/saltata scompare dopo la prossima finestra BLE, e la bandiera di arrivo resta separata. **Per testare** installare APK e firmware entrambi del branch di prova, perché il suffisso BLE opzionale con coordinate delle tappe non è gestito dalla vecchia versione ESP32. Verificare con diagnostica completa: salto prima tappa, salto ultima tappa intermedia, ricalcolo, BLE e arrivo finale; test su strada da eseguire prima del merge.

**Pulsante fisso Salta tappa >> su ESP32 (integrato in `valhalla`):** in navigazione con almeno una tappa intermedia ancora da visitare appare un badge rotondo `>>` sul lato sinistro, **speculare e della stessa dimensione del badge limite velocità** sulla destra. Il pulsante è presente anche quando il numero della tappa è ancora fuori dalla mappa visibile; i marcatori sulla linea verde restano solo informativi. Primo tocco: `TOCCA ANCORA >>`; secondo tocco entro **5 secondi**: invio `SALTO TAPPA RICHIESTO`. Solo Android ricalcola con Valhalla e preserva la destinazione finale; il messaggio conferma la richiesta, non ancora il successo del ricalcolo. Per evitare interazioni accidentali, effettuare i primi test da fermi. Il pulsante sparisce automaticamente quando non rimangono tappe intermedie. Installare APK e firmware dello stesso commit, poiché usano il nuovo bit `NavigationHasPendingWaypoints` nei flag BLE. **Dopo la correzione layout del 19/11:** il bordo del badge è blu (`#2D8CF0`); la distanza alla prossima svolta è sempre centrata sotto la distanza all'arrivo, anche senza tappe, per evitare sovrapposizioni. La distanza all'arrivo e il badge limite velocità non sono stati spostati.

**Arrivo sulla mappa ESP32 (integrato in `valhalla`):** il traguardo viene ora rappresentato da un **cerchio blu con A bianca** sulla linea verde, con le stesse regole di visibilità dei marker intermedi gialli: compare quando la destinazione finale entra nella finestra locale trasmessa da Android, anche su una rotta senza tappe. Non è interattivo e non sostituisce la destinazione finale del navigatore. La bandiera a scacchi laterale nella schermata di arrivo è ridotta del 20% (da 116 a 93 unità di layout) e mantiene il proprio centro. Richiesti APK e firmware del medesimo commit del branch per vedere il marker blu; collaudo da eseguire prima del merge.

## 5. Flash ESP32 — COM3 d'esempio

Scollegare monitor seriali/Arduino IDE prima di usare esptool: COM3 deve essere libera. Installare esptool, se necessario, oppure usare l'esptool.exe già disponibile.

**Flash completo di bootloader + tabella partizioni + applicazione** (prima installazione o aggiornamento partizioni):

~~~cmd
cd /d C:\MotoGPS\ESP32-Firmware
esptool.exe --chip esp32s3 -p COM3 -b 460800 write-flash 0x0 bootloader\bootloader.bin 0x8000 partition_table\partition-table.bin 0x20000 moto-gps-waveshare.bin
~~~

**Aggiornare solo l'applicazione** (se le partizioni sono già corrette):

~~~cmd
cd /d C:\MotoGPS\ESP32-Firmware
esptool.exe --chip esp32s3 -p COM3 -b 460800 write-flash 0x20000 moto-gps-waveshare.bin
~~~

Questi esempi usano i sottocomandi **esptool 5.x** (con trattino). Con **esptool 4.x**, sostituire **write-flash** con **write_flash**. Per verificare: esptool.exe version oppure esptool.exe --help.

Indirizzi di questo progetto (confermati in platforms/esp32/partitions.csv):

| Indirizzo flash | Contenuto |
| --- | --- |
| 0x0000 | Bootloader |
| 0x8000 | Tabella partizioni |
| 0x20000 | Applicazione ESP32 |
| 0x820000 | Storage |
| 0xC20000 | Partizione diagnostica da 256 KiB (storica; logger attualmente disattivato) |

**Mai usare erase-flash per un aggiornamento normale.** Cancellerebbe anche dati e configurazioni. In caso di difficoltà nel flash, verificare porta COM, cavo dati e modalità download/BOOT della scheda. Non modificare gli offset.

## 6. Diagnostica Android e monitor seriale ESP32

**Android — diagnostica unificata:** connettere ESP32 via BLE, aprire **Altre opzioni → Diagnostica e replay GPS**, scegliere **BASE** oppure **DEBUG** e toccare **Avvia diagnostica completa**. La stessa sessione acquisisce il replay GPS Android e gli eventi ESP32 via BLE. Senza ESP32 collegato la registrazione completa non parte. Se il BLE si interrompe, il GPS prosegue; l'app tenta di ripristinare i log ESP32 dopo la riconnessione, ma non può recuperare gli eventi persi durante la disconnessione. Ogni 45 minuti rinnova il livello ESP32, perché il firmware lo disabilita automaticamente dopo circa un'ora.

Al termine scegliere **Ferma diagnostica completa** oppure **Ferma ed esporta tutto (ZIP)**. L'unico file esportato è `motogps-diagnostica-completa.zip`, con le sottocartelle `logs/` e `gps/`:

```text
motogps-diagnostica-completa.zip
├── README.txt
├── logs/
│   ├── current.log              (Android, se presente)
│   ├── previous.log             (Android, se presente)
│   ├── esp32-current.log        (BLE, se presente)
│   └── esp32-previous.log       (BLE, se presente)
└── gps/
    ├── motogps-replay-part-00001.jsonl
    └── ...                     (oppure motogps-replay.jsonl)
```

**Privacy:** contiene coordinate, velocità, percorso e telemetria; condividere solo esplicitamente e non caricarlo su GitHub. I file GPS sono segmentati per sessioni lunghe: estrarre lo ZIP e riprodurre i `.jsonl` in ordine. Un nuovo **Avvia** sovrascrive la precedente sessione GPS non esportata; salvare lo ZIP prima del giro successivo. I log Android/ESP32 ruotano per limitare lo spazio. I vecchi replay individuali restano compatibili con gli strumenti di analisi.
**ESP32 sul PC:** per vedere la telemetria `LVGL_ROADS`, `display perf` e le statistiche di frame è utile il **log seriale USB**; il precedente logger nella partizione flash `diag` non è la fonte attuale. Con scheda collegata a COM3, **finestra CMD del comando `moto` / ESP-IDF attivo**:

```cmd
idf.py -p COM3 monitor
```

Oppure da **PowerShell Windows** con Python Launcher e PySerial:

```powershell
py -m pip install pyserial
py -m serial.tools.miniterm COM3 115200 --eol LF
```

Aprire **un solo monitor** per volta. Per il test in movimento, se il dispositivo è collegato al telefono e non al computer, non dare per scontato di poter acquisire contemporaneamente la seriale: usare la configurazione fisica consentita dall'hardware o affidarsi alla diagnostica Android via BLE. Non maneggiare cablaggi e telefono durante la guida.

## 7. Simulatore LVGL/WASM e server web in WSL

**Uso quotidiano da PowerShell Windows:** `moto-simulator NewUI`. Aggiorna il checkout WSL e i submodule, attiva emsdk, esegue il test Node delle fixture sintetiche se presente e Node disponibile, compila WASM, avvia HTTP locale sulla porta 4173 e apre il browser predefinito. Se Node manca il test viene dichiarato saltato. Con `-BuildOnly` non avvia il server. Per riavviare, fermare il launcher con Ctrl+C e ripetere il comando; Ctrl+F5 nel browser. Non termina server estranei sulla porta 4173. Il lock condiviso con moto-motopack resta attivo durante il server: fermarlo prima di rigenerare il pacchetto. Non avviare il simulatore mentre la rigenerazione manuale è in corso. L'avvio con apertura browser è confermato dall'utente. Ctrl+C interrompe il server; il launcher tratta il codice 130 come uscita volontaria, non come errore (nuova gestione da collaudare).

**Scenari PR #13 (NewUI):** nel menu Scenario sintetico selezionare la scena e premere Esempio sintetico: guida normale, deviazione/cambio token, gap GPS di 8 s, inversione, percorso lungo, perdita/ritorno link, oltre alla rotatoria originale. Fixture visuali, non test live BLE/GNSS/IMU/Valhalla. Test sorgente: `node --test platforms/web/simulator/synthetic_scenarios.test.cjs`. Dettagli nel [README del simulatore](../platforms/web/simulator/README.md).

### Alternativa manuale WSL

Il simulatore usa Emscripten già installato in `~/emsdk`. Lavorare nello **stesso checkout WSL** sia per build sia per avvio server, evitando il vecchio percorso misto `/mnt/c/...`. **Da WSL Ubuntu-24.04:**

```bash
cd ~/MotoGPS/moto-gps-waveshare
source ~/emsdk/emsdk_env.sh
command -v emcmake
./scripts/build_web.sh
```

Gli output reali LVGL vengono generati in `platforms/web/shell/runtime/moto-gps-device.js` e `moto-gps-device.wasm`. La CI standard non compila automaticamente questa variante Emscripten.

**Avvio / riavvio del server**: in un **secondo terminale WSL** (non chiudere quello del server durante le prove):

```bash
cd ~/MotoGPS/moto-gps-waveshare
python3 -m http.server 4173 --directory .
```

Aprire **http://127.0.0.1:4173/platforms/web/simulator/index.html** da Chrome/Edge Windows. Dopo modifica e ricompilazione premere **Ctrl+F5**. Per riavviare il server fermarlo nel suo terminale con **Ctrl+C** e ripetere il comando: **non** lanciare un secondo server sulla stessa porta. Se sono cambiati solo HTML/JS, non serve ricompilare il WASM; dopo modifiche C++/LVGL/Navigator sì.

**Replay GPS:** estrarre `gps/` da `motogps-diagnostica-completa.zip` e caricare i JSONL singoli in ordine cronologico; non caricare direttamente lo ZIP. Il browser non emula l'intera catena Android/GNSS/BLE/QMI8658; i numeri RAF/WASM/flush non sono misure dirette degli FPS fisici dell'ESP32.

**Confronto A/B/C/C2 predizione nelle rotonde (19/11/2026, solo simulatore):** il selettore `Predizione posizione` offre **A** (predittore originale ESP32), **B** (posizione GPS snapshot, OFF) e **C** (prototipo WASM con attenuazione del movimento in curva e riallineamento più pronto al GPS), più **C2** (ingresso curva anticipato, riallineamento all’uscita, reset durante sosta). Aprire un JSONL estratto dalla cartella `gps/` dello ZIP diagnostico completo, usare **Heading Originale**, riproduzione **1× dall'inizio** e confrontare lo stesso tratto in A/B/C. Il pannello mostra scarti in metri rispetto al GPS registrato e il CSV esporta anche scarti laterali/longitudinali di C. **Non** sono errori certificati rispetto alla strada: nessun campione QMI8658 raw né timing BLE effettivo è disponibile. Per attivare C è indispensabile ricompilare in WSL con `source ~/emsdk/emsdk_env.sh && ./scripts/build_web.sh` e aggiornare Chrome con Ctrl+F5. Nessuna modifica o nuovo flash ESP32; istruzioni dettagliate in `platforms/web/simulator/README.md`.

**Confronto di regressione A/B (solo se serve diagnosi):** `bash scripts/diagnostics/prepare_20261115_replay_ab.sh` prepara due simulatori isolati, baseline del 15/11 e branch test, su porte `4174` e `4175`. I dettagli delle scene e dei singoli bug sono in [diagnostica regressione](diagnostics/REGRESSION_BASELINE_20261115_VS_20261117.md), non in questa procedura quotidiana. Per verificare lo zoom sperimentale riprodurre lo stesso JSONL nelle due versioni e controllare gli interruttori A/B, normalmente OFF. Non confondere i due server A/B con quello quotidiano in porta 4173.

## 8. Registrazione GPS e analisi della progressione

**App Android su `valhalla`:** seguire **Altre opzioni → Diagnostica e replay GPS → BASE/DEBUG → Avvia diagnostica completa** prima del giro. Il comando unifica registrazione GPS e diagnostica ESP32; l'esportazione è unica, come nella sezione 6. Non si avvia automaticamente e richiede il BLE connesso. Non maneggiare il telefono durante la guida.

I replay sono estratti dalla sottocartella `gps/` dello ZIP completo. Se vengono registrate più parti, caricarle in ordine numerico. Una nuova sessione sostituisce le vecchie parti GPS locali: **esportare prima di ripartire**.
**Per verificare blocchi della progressione e manovre**, l'APK test recente può includere eventi `route_full` e `progress_debug`. I replay vecchi privi di tali eventi non si possono completare retroattivamente. In WSL, dopo aver copiato il proprio JSONL o ZIP in un percorso privato:

```bash
cd ~/MotoGPS/moto-gps-waveshare
python3 scripts/diagnostics/analyze_progress_replay.py \
  "$HOME/motogps-replay.jsonl" \
  --csv "$HOME/motogps-progress-analysis.csv"
```

Il parser accetta anche un ZIP multipart come input. I campi `match_mode`, `matched_progress_m`, `raw_remaining_m`, `guarded_remaining_m`, `next_type` e `turn_m` aiutano a distinguere stallo della progressione da scostamento della mappa. Conservare replay, ZIP e CSV privati, **non caricarli su GitHub**.



## 9. Radio Wi-Fi sperimentale (modalità isolata)

I comandi sono previsti da `platforms/esp32/main/signal_wifi_console.cpp` e `signal_radio_stream.cpp`, ma la radio resta **sperimentale**: la presenza del parser **non garantisce** che audio MP3, connettività Wi-Fi, touch e stabilità della riproduzione siano stati collaudati sul firmware corrente.

### Come entrare nella modalità radio

Il firmware di prova attuale definisce `MOTO_SIGNAL_MODE_SWITCH` in `platforms/esp32/main/CMakeLists.txt`. Nella pagina GPS, il pulsante rotondo con simbolo Wi-Fi a circa **ore 3** richiede un **riavvio software controllato in modalità radio**. GPS e BLE non lavorano contemporaneamente alla radio: durante il test il normale sistema di navigazione è disabilitato fino al ritorno alla modalità GPS. Non usare questa funzione durante la guida. La configurazione isolata `MOTO_SIGNAL_WIFI_LAB_BOOT` è una variante da laboratorio: non attivarla senza ricompilare intenzionalmente un firmware di test.

Per tornare alla navigazione usare il controllo **GPS** dell'interfaccia radio, se disponibile e funzionante. Altrimenti, interrompere il test e riavviare normalmente il dispositivo: un'accensione da spento torna alla modalità GPS predefinita. Non presumere che una semplice riconnessione BLE basti mentre è attiva la radio.

### Monitor seriale su Windows

Collegare la scheda via USB e identificare la porta corretta nel Gestione dispositivi (negli esempi **COM3**, che può variare). Il parser riceve righe sul terminale seriale USB ESP-IDF. Aprire **un solo programma seriale alla volta**, a **115200 baud** con fine riga **LF/Newline** (in genere è accettato anche CRLF). **Esempio da CMD**, con Python già installato:

~~~cmd
py -m pip install pyserial
py -m serial.tools.miniterm COM3 115200 --eol LF
~~~

Nel caso di monitor che non supportano input bidirezionale usare un terminale interattivo (ad esempio Arduino IDE Serial Monitor, con **Newline**). Per uscire da miniterm: **Ctrl+]**. I comandi qui sotto vanno digitati **dentro il monitor seriale, non nel CMD o PowerShell**.

### Configurare hotspot e avviare radio

Accendere un hotspot di prova **Wi-Fi 2,4 GHz** e annotarne nome e password. Nel monitor seriale, una riga alla volta:

~~~text
wifi help
wifi status
wifi set MotoGPS_Test|PasswordDiProva123
wifi test
wifi status
radio list
radio play 1
radio stop
wifi off
~~~

Il separatore `|` mantiene gli spazi nel nome rete: ad esempio `wifi set Hotspot di prova|PasswordDiProva123`. Sono accettate anche le varianti `wifi set SSID PASSWORD` e `wifi set "SSID con spazi" PASSWORD`. **SSID massimo 32 caratteri**; la password WPA2 deve avere normalmente **8–63 caratteri**. Le credenziali vengono salvate nella NVS e riutilizzate da `wifi test`, ma il salvataggio non dimostra la riuscita della connessione.

| Comando da digitare | Significato / limitazione |
| --- | --- |
| `wifi help` | Elenca la sintassi disponibile |
| `wifi set SSID`&#124;`PASSWORD` | Memorizza le credenziali (scrivere senza backtick né spazi attorno a `|`) |
| `wifi test` | Tenta connessione alla rete salvata; controllare `ESP_OK` nei log |
| `wifi status` | Mostra stato connessione |
| `wifi off` | Disconnette il Wi-Fi |
| `radio list` | Elenca le stazioni definite nel firmware |
| `radio play` / `radio play 1` | Avvia lo streaming della prima stazione, solo con Wi-Fi connesso |
| `radio play 2` | Avvia la stazione numero 2, se esiste |
| `radio stop` | Ferma la riproduzione **mentre è in esecuzione**; a riproduzione inattiva segnala che non sta suonando |
| `radio volume 20` | Durante lo streaming imposta il volume (range 0–100); non è comando principale del prompt inattivo |

**Diagnosi:** se `wifi status` non risponde, controllare la modalità radio attiva, la porta COM e il terminatore di linea. Se il Wi-Fi non si connette, verificare frequenza 2,4 GHz, password, copertura e messaggio `Wi-Fi connect result: ...`. Se `radio play` non produce suono, verificare i messaggi `HTTP status`, `MP3 decoder`, `Speaker opened` e memoria disponibile: il percorso decoder/audio è sperimentale e potrebbe non funzionare anche con risposta HTTP 200. Non cancellare NVS per tentativi, perché contiene credenziali e altre configurazioni.

**Sicurezza:** la console può mostrare in chiaro la password digitata, e le credenziali NVS potrebbero non essere cifrate. Per prove e screenshot/log usare solo una rete di test; non pubblicare password, SSID personali o log con dati sensibili. **Non eseguire streaming radio in parallelo alla navigazione.**

## 10. Funzioni Android di navigazione e tour

Le funzioni elencate sono integrate nel branch `valhalla`; la loro disponibilità sul telefono dipende dalla versione APK effettivamente installata. Alcune funzioni restano da validare in ogni scenario reale.

- **Panoramico / Touring moto:** in **Opzioni percorso** scegliere il profilo; Panoramico preferisce un itinerario relativamente più tortuoso, ma non certifica il paesaggio né garantisce una distanza precisa.
- **Tour circolare:** dalla ricerca aprire **Crea tour circolare**, impostare circa **30–300 km** e N/E/S/O, aggiungere eventuali luoghi obbligatori trovati con Photon (massimo otto), quindi **Calcola tour**. Con zero punti obbligatori il pianificatore propone tappe automatiche; con uno può aggiungere un punto laterale, con più punti rispetta il loro ordine. Verificare sempre la preview di Valhalla, il ritorno e le tappe prima di partire.
- **Salvare un tour:** nell'anteprima usare **Salva questo tour**. L'archivio locale **I miei tour salvati** permette **Partenza salvata** (pianificazione dall'origine originale) oppure **Da qui** (origine GPS attuale). La geometria viene ricalcolata, non conservata immutabile; i tour non sono sincronizzati sul cloud.
- **Pausa/ripresa:** durante un tour avviato usare **Pausa tour (riprendi più tardi)**, non **Termina navigazione**. Al ritorno aprire **Tour in pausa → Riprendi da qui**, verificare l'anteprima della tratta residua e avviare manualmente. L'app salva checkpoint locali; eliminarne i dati può farli perdere.
- **Salta prossima tappa:** nell'app, durante una navigazione con waypoint intermedi, scegliere **Salta prossima tappa** e confermare **solo da fermi e in sicurezza**. Ricalcola verso le tappe residue; non consente di saltare la destinazione finale. Nel firmware `valhalla` il pulsante touch ESP32 `>>` è implementato e richiede doppio tocco; collaudare la combinazione firmware/APK più recente prima di considerarla definitiva.

Le prove di routing, checkpoint e BLE/IMU non coincidono con un collaudo dell'intero nuovo script MotoPack del 18/11. Evitare di trasformare richieste future o esperimenti A/B in istruzioni della versione stabile; consultare `PROJECT_STATE.md` per test e limiti aperti.

### Audit IMU per uso motociclistico — da preparare, non eseguito

Il Waveshare è previsto **centrato sul manubrio e quasi orizzontale**; può essere acceso con la moto inclinata sul cavalletto laterale. L'attuale QMI8658 stima la verticale usando l'accelerometro e proietta il giroscopio su tale riferimento, ma il comportamento su una moto in piega **non è ancora validato**. Il simulatore GPS/LVGL esistente **non riproduce i sei assi raw della QMI8658**.

La prossima verifica consiste in **test nativi C++ con segnali sintetici coerenti accel/gyro sui tre assi**: cavalletto inclinato → raddrizzamento → rettilineo con ricalibrazione prudente → piega 15°/30°/45° → uscita dalla curva → frenata e vibrazioni → GNSS assente/ripristinato. Registrare errori di heading e bias prima di modificare la fusione. Solo se serve, estendere successivamente il replay WASM alla telemetria IMU reale. Dettagli, vincoli e criteri sono nella [roadmap dedicata](ROADMAP.md#priorità-1--audit-imu-qmi8658-per-uso-in-moto-da-testare).

**Stato:** audit proposto e documentato; test non implementati/eseguiti, nessuna modifica alla fusione e **nessuna build richiesta per ora**. Non fare prove di inclinazione/manipolazione del dispositivo mentre si guida.

## 11. Operazioni manuali eccezionali e riferimento rapido

**La rigenerazione ordinaria è quella unica della sezione 2.** Le utility separate servono solo per una riparazione mirata o per assemblare **componenti già pronti**, senza ricostruire i tre dataset. Non usare file MotoMap v2/v3, Photon v1 o grafi Valhalla di generazioni non coerenti.

- `scripts/offline_map/pbf_to_motomap.py`: converte `italy-latest.osm.pbf` + `italy.poly` in MotoMap v4; usare un nome output nuovo per evitare di sostituire un file valido.
- `scripts/offline_map/photon_to_sqlite.py`: converte il dump `photon-italy.jsonl.zst` in database SQLite v2; **non** usare il vecchio indice Photon/Lucene al posto del dump JSONL.
- `scripts/offline_map/build_valhalla_moto_v5.sh`: ricostruisce solo il grafo V5 da PBF; la directory destinazione deve essere nuova.
- `scripts/offline_map/build_motopack_wsl.sh`: builder integrale per una cartella **nuova**, con input e output espliciti; `--resume` riusa intermedi completi e quindi **non** è adatto a forzare un aggiornamento degli stessi componenti.
- `scripts/offline_map/motopack.py build/verify`: assembla e verifica un pacchetto con MotoMap, Photon e Valhalla già generati.

**Stato del pacchetto:** il `.motopack` ZIP64 contiene MotoMap, Photon, Valhalla e Tourist SQLite (Road DNA), più `manifest.json` con dimensioni e SHA-256. Il collaudo del pacchetto precedente del 15/11 è positivo secondo i test riportati; ciò non certifica ancora la nuova rigenerazione del 18/11.

| Operazione frequente | Dove | Comando o percorso |
| --- | --- | --- |
| Aggiornare e compilare Android | PowerShell | `moto-android NewUI` |
| Aggiornare e compilare ESP32 | PowerShell | `moto-esp32 NewUI` |
| Rigenerare MotoPack | PowerShell | `moto-motopack NewUI` |
| Copiare MotoPack pronto | PowerShell | `moto-motopack NewUI -CopyOnly` |
| Pacchetto Windows | Esplora file | `C:\MotoGPS\MotoChatGPS-Italia.motopack` |
| Flash sola app ESP32 (recupero) | CMD/esptool | offset `0x20000` (non `0x10000`) |
| Ricompilare e aprire simulatore | PowerShell | `moto-simulator NewUI` |
| Avviare / riavviare server | WSL | `python3 -m http.server 4173 --directory .` (fermare il precedente con Ctrl+C) |
| Avviare diagnostica unificata | Android | Altre opzioni → Diagnostica e replay GPS → BASE/DEBUG → Avvia diagnostica completa |
| Esportare GPS + ESP32 + Android | Android | Ferma ed esporta tutto (ZIP): `motogps-diagnostica-completa.zip` |

**Conservare come storico**, non come procedura corrente: [vecchio manuale](archive/MANUALE_OPERATIVO_PRE_CLEANUP_2026-11-15.md), [cronologia tecnica completa al 19/11](archive/PROJECT_STATE_PRE_CLEANUP_2026-11-19.md). Stato e attività aperte: [PROJECT_STATE.md](../PROJECT_STATE.md) e [ROADMAP.md](ROADMAP.md). Non cancellare source PBF o archivi validi per fare spazio senza averne un backup.

### Inventario sperimentale controlli velocità (26/11/2026)

Da WSL, checkout NewUI aggiornato e ambiente valhalla-env attivo:

```bash
python3 scripts/offline_map/inventory_speed_enforcement.py /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf > /mnt/c/MotoGPS/inventario-autovelox.json
```

Richiede pyosmium (modulo osmium, già usato dai generatori). Se assente: python -m pip install osmium. Legge il PBF senza modificarlo; il JSON contiene conteggi di oggetti, istogrammi tag, ruoli relazioni e indizi duplicati, non postazioni attive certificate. Nessun nuovo MotoPack richiesto. Nessuna associazione geometrica alla strada in questa fase.

### Database sperimentale autovelox (26/11/2026)

Da WSL, ambiente valhalla-env attivo e checkout NewUI aggiornato:

```bash
python3 scripts/offline_map/speed_cameras_to_sqlite.py /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf --output /mnt/c/MotoGPS/speed-cameras-italy.sqlite
```

Tre passaggi PBF senza indice globale delle coordinate. Associazione conservativa solo per nodo condiviso con unica strada; direzione relativa alla way OSM, non al percorso. Nessuna associazione geometrica di postazioni a bordo strada in questa versione. Candidati Tutor conservati separatamente, non utilizzabili per avvisi. Non sovrascrive file esistenti. Inviare il riepilogo JSON stampato. Import Android non ancora implementato; non rigenerare MotoPack.

### Autovelox V2 sperimentale

Eseguire lo stesso generatore con output distinto:

```bash
python3 scripts/offline_map/speed_cameras_to_sqlite.py /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf --output /mnt/c/MotoGPS/speed-cameras-italy-v2.sqlite
```

V2 aggiunge proiezione geometrica entro 30 m, indice locale e indice coordinate osmium flex_mem (RAM maggiore); associazione media geometrica solo senso unico entro 15 m, margine 12 m sul secondo candidato, senza indizi di separazione verticale o tag direzione non interpretati. Soglie sperimentali. Relazioni multi-way e dedup geografico non implementati. Inviare riepilogo e database. V1 conservata.

### Autovelox V3 sperimentale

Da WSL con valhalla-env attivo e NewUI aggiornato:

```bash
python3 scripts/offline_map/speed_cameras_to_sqlite.py /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf --output /mnt/c/MotoGPS/speed-cameras-italy-v3.sqlite
```

Conserva tutte le way candidate entro 30 m, proiezione, bearing, senso unico, separazione verticale, nodo condiviso e stato direzione distinto. Indizi duplicati entro 8 m senza fusione. Classificazione V2 invariata; nessun avviso automatico per candidati incerti. Relazioni multi-way e matching Valhalla ancora da implementare. Test sintetici: `python3 scripts/offline_map/test_speed_camera_candidates.py`. Inviare SQLite e riepilogo.


### SpeedPack sperimentale V1 (Italia, indipendente dal MotoPack)

Solo generazione e analisi dati, non importabile in Android per ora.
Usare **lo stesso PBF** impiegato per V3 (il nome è verificato, V3 non contiene
un hash originario). Copiare il GeoJSON italiano MapAtlas in C:\MotoGPS\PBF\IT.geojson.
Non includere dati esterni nel repository; verificare condizioni di riutilizzo
prima di distribuire il pack. Fonte dichiarata nel GeoJSON: CC BY 4.0,
MapAtlas https://mapatlas.eu, snapshot 2024-05-21. OSM ODbL.

Da WSL, con V3 già disponibile:

```bash
cd ~/MotoGPS/moto-gps-waveshare
git switch NewUI
git pull --ff-only origin NewUI
source ~/valhalla-env/bin/activate
python3 -m unittest discover -s scripts/offline_map -p 'test_speedpack_to_sqlite.py'
python3 scripts/offline_map/speedpack_to_sqlite.py \
  /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf \
  --osm-v3 /mnt/c/MotoGPS/speed-cameras-italy-v3.sqlite \
  --mapatlas /mnt/c/MotoGPS/PBF/IT.geojson \
  --output /mnt/c/MotoGPS/speedpack-italy-v1.sqlite
```

Il generatore non sovrascrive output esistenti, conserva V3 e produce un riepilogo JSON. Gli indizi di continuità e vicinanza non sono associazioni confermate; nessuna direzione dedotta da facingDeg, nessuna fusione automatica. Per una nuova prova scegliere un nome output diverso. I record signal/corridor restano archiviati, non trattati come autovelox puntuali. Non rigenerare il MotoPack. Procedura sperimentale, da validare sul PBF completo.

#### Importazione Android SpeedPack (sperimentale)

Copiare `speedpack-italy-v1.sqlite` sul telefono. In Mappe offline, scheda separata SPEEDPACK · ITALIA, premere Importa SpeedPack (.sqlite), selezionare il file e attendere lo stato Installato. Non importare durante navigazione o altre importazioni. Il MotoPack non viene sostituito; il contatore resta 6 componenti. L'importazione verifica formato e integrità e sostituisce atomicamente il precedente indice. Gli avvisi non sono ancora attivi. Procedura da collaudare dopo la build consolidata.

#### Analisi diagnostica SpeedPack

Con SpeedPack installato, in Mappe offline attivare Analisi sperimentale (senza avvisi). La preferenza è persistente e inizialmente disattivata. Avviare un itinerario Valhalla: l'analisi asincrona esamina la geometria completa e registra SPEEDPACK_MATCH con conteggi candidati, anche dopo ricalcolo o skip. Riaprire Mappe offline per leggere il riepilogo quando disponibile. Le corrispondenze sono indizi geometrici, non conferme della strada, e non sono deduplicate fra sorgenti. Nessuna trasmissione BLE, nessuna modifica ESP32, nessun avviso reale. Soglie sperimentali, test ancora da eseguire.

La diagnostica offline prova inoltre `trace_attributes` con `edge_walk`, soltanto sulle prime finestre candidate (massimo 16, ciascuna fino a 8 segmenti e 400 m). Il riepilogo distingue way coincidenti, diverse e non verificate; online rimane geometrico. La shape di risposta deve coincidere con quella di input e gli span degli edge devono essere completi. Nessun fallback map_snap, nessuna richiesta remota e nessun avviso. Prima prova su percorso breve; confrontare i log SPEEDPACK_MATCH (way_confirmed, way_different, way_unverified, trace_requests). Il controllo nativo è sperimentale, da validare sul dispositivo.

#### SpeedPack in Road DNA (anteprima diagnostica)

Aggiornare Android con `moto-android NewUI`, mantenere il file SpeedPack già installato. Calcolare un itinerario, aprire Road DNA, attivare Analisi sperimentale (senza avvisi). Sotto il profilo altimetrico compaiono i conteggi di record/passaggi candidati e delle way coincidenti, diverse e non verificate. Mostra controlli sulla mappa apre la mappa separata con filtri e marker sulle coordinate originali delle fonti (ambra, rosso, grigio); toccare un marker per vedere fonte, ID, way, distanza lungo il percorso e limite dichiarato se presente. Massimo 250 marker per filtro; record di più fonti non deduplicati. Ricalcola analisi SpeedPack ripete l'analisi. In modalità online verifica geometrica soltanto; i dati SpeedPack sono locali, le tile della mappa possono richiedere connessione. Nessun avviso reale o trasmissione BLE. Per il collaudo usare un percorso breve noto, in entrambe le direzioni, e confrontare il log SPEEDPACK_PREVIEW. Non serve flash ESP32 né rigenerare database.

**Diagnostica copertura SpeedPack:** Road DNA mostra anche i record puntuali originali entro 50 m dalla geometria che non hanno superato il matcher stradale (marker blu, filtro Solo vicinanza). Non sono avvisi e possono appartenere a strade parallele. I conteggi sono record/passaggi, non dispositivi unici; Tutor e signal esclusi. Se un punto noto manca anche in blu, controllare il percorso effettivo e la presenza nel database prima di cambiare soglie. Non occorre rigenerare SpeedPack.

**Aggiornamento diagnostica copertura (26/11):** il corridoio Road DNA è temporaneamente ampliato da 50 a 500 m per lato. Il riepilogo indica quanti record originali sono stati letti e quanti ricadono nel corridoio; toccare un marker per leggere la distanza minima della posizione originale dalla geometria completa della rotta (non la distanza lungo la rotta). La mappa è ordinata per distanza e, se necessario, paginata a 250 marker per filtro. Il marker blu resta solo diagnostico, non identifica la strada percorsa. Ripetere l'analisi sullo stesso percorso dopo `moto-android NewUI`. Nessuna rigenerazione SpeedPack o aggiornamento ESP32; il filtro stradale resta invariato.

**Revisione associazione Road DNA:** anteprima raw-first: prima tutti i record puntuali entro 500 m, poi tutte le way candidate memorizzate per record entro 50 m, senza escludere quelli ambigui. Un marker per record sorgente; toccarlo per vedere le alternative, ID, stato, classe, scostamento della proiezione e indicatori grade/direzione. Ambra significa solo ID coincidente sul segmento più vicino, non conferma di attività o direzione. La verifica può restare non disponibile; nessun avviso. Ripetere percorso Dalmazzi e verificare dettaglio alternative. Nessuna rigenerazione SpeedPack/flash ESP32.

**Piano avvisi SpeedPack (solo diagnostica):** Road DNA mantiene tutti i colori e mostra il numero di avvisi potenziali dopo deduplicazione. Solo way coincidenti; la direzione dichiarata non esclude. Le coppie reciproche OSM–MapAtlas vengono unite se stessa way e distanze originali e lungo rotta entro 20 m. Record originali invariati; nessuna fusione se manca prova. In navigazione Android elabora il piano e registra SPEEDPACK_MATCH / SPEEDPACK_NEXT, senza invio BLE né segnalazioni sul display. Per collaudo `moto-android NewUI`, ripetere percorso noto e leggere conteggi. Nessuna rigenerazione SpeedPack o flash ESP32.

#### Avvisi SpeedPack sul display (sperimentale, solo Italia)

Aggiornare con `moto-android NewUI` e `moto-esp32 NewUI COM4` (sostituire COM4 con la porta effettiva). SpeedPack invariato. In Mappe offline attivare Analisi sperimentale e separatamente Avvisi sul display · solo Italia; default spento. Road DNA mostra idonei al display (admin IT). Solo rotta Valhalla locale e way coincidente con finestra amministrativa IT verificata, direzione dichiarata non esclude; se il grafo non restituisce admin IT nessun avviso. Disattivare prima di uscire dall'Italia: controllo della posizione GPS nazionale non ancora implementato. Il dispositivo mostra la prossima postazione potenziale entro 550 m, camera ambra sulla linea quando è nella finestra, distanza nel box libero sotto arrivo, precedenza svolta/rotonda entro 200 m e arrivo. Nessuna rilevazione di attività dei dispositivi; rispettare limiti. Verificare cancellazione dopo superamento, stop, ricalcolo, fix perso e BLE reconnect. Non rigenerare SpeedPack. Per il simulatore `moto-simulator NewUI` (supporto replay del nuovo messaggio non ancora verificato).


### Collaudo SpeedPack — contesto locale navigazione (27/11/2026)

**Esito:** prova su strada positiva riferita dall'utente, inclusi ricalcoli, inversione con secondo passaggio e strada nuova. ZIP verificato: 40 elaborazioni, 528 ms iniziali, poi 5–62 ms (mediana 14 ms), nessun SPEEDPACK_ERROR. Copertura delle postazioni non garantita; restano candidati non verificati. La versione stabile è `valhalla`, NewUI resta per i test.

L'anteprima Road DNA continua ad analizzare l'intero itinerario. In navigazione offline Android indicizza una volta i record SpeedPack installati e usa una finestra di 2 km davanti al progresso GPS associato alla rotta (25 m dietro, selezione geografica 2,2 km); aggiorna ogni 400 m o dopo cambio rotta. Pubblica prima i candidati verificati entro 850 m e poi estende il contesto. L'avviso sul display resta entro 550 m, solo con way ID coincidente e admin IT verificato. Non è necessario rigenerare/importare SpeedPack né riflashare un ESP32 già compatibile. Le posizioni vicine fuori rotta non producono avvisi.

1. Da PowerShell eseguire `moto-android NewUI` (test, build, installazione). Verificare che MotoPack/SpeedPack siano installati, routing locale e switch diagnostica/avvisi dispositivo attivi.
2. Con dati mobili disattivati, avviare un percorso noto. Verificare avvisi e distanza, poi deviare per ottenere un ricalcolo; seguire la nuova rotta e ripassare sulla stessa strada in sicurezza, senza interagire col telefono in movimento.
3. Controllare i log `SPEEDPACK_CONTEXT_RESET`, `SPEEDPACK_CONTEXT` (phase near/full, token/generation, elapsed_ms, native_calls, way_confirmed, way_unverified, device_it), `SPEEDPACK_SEND`, `SPEEDPACK_NEXT`, `REROUTE`. Il contesto deve ricomparire col nuovo token; confrontare tempi prima/dopo. Nessun avviso durante ricalcolo o con GNSS non valido. Se manca un avviso, esportare lo ZIP diagnostico per distinguere verifica, progresso e invio BLE. Limiti trace e prestazioni restano da collaudare.

### E-INT2b.1 — zoom dinamico e ZIP

Ricompilare Android e firmware `moto-esp32 android-render-offload COM4 -RenderShadow`. Selezionare Offload 2D prova di parità, riconnettere, attivare diagnostica BASE (o DEBUG), navigazione da fermo >=30s. Esportare diagnostica completa prima di disattivare la raccolta; eventi 13–16 in `logs/esp32-current.log` con legenda README. `accepted>0` primo obiettivo; non benchmark energetico. Nessun cambio launcher/replay/clock; bit18 e prospettiva disattivi.

### E-INT2b.2a — profilo zoom ESP32

Dopo il primo collaudo con 62 frame accettati, lo stream Android usa il profilo zoom del firmware curve=1, senza il rilevatore local-bend extra della mappa Android. Per questa revisione è sufficiente `moto-android android-render-offload`; mantenere il firmware Shadow E-INT2b.1 già collaudato. Riconnettere in modalità parità, attivare BASE, ripetere lo stesso percorso da fermo 45–60s, esportare ZIP completo. Eventi 13–16 ora decodificati da Android. Nessuna modifica all'offload autonomo, clock o launcher.

### E-INT2c.1 — diagnosi dinamica

Il test mattutino in movimento ha mostrato parità insufficiente. Eventi 17/18 nello ZIP (BASE/DEBUG) distinguono camera assente/scaduta, confronto geometria a posa legacy e delta posa. Il confronto aggiuntivo è diagnostico, non sostituisce frame. Richiede Android e ESP32 aggiornati al checkpoint coordinato. Non eseguire Replay+RenderShadow embedded: prima serve l'adattatore replay. Non cambiare clock o tolleranze. Legenda README nello ZIP.

### E-INT2c.4a — replay parità ricostruito

`moto-esp32 android-render-offload COM4 -RenderShadow -BenchScene Replay -ReplayFile "C:\\MotoGPS\\replay\\motogps-diagnostica-completa (1)(3).zip" -ReplayMode Standard`

Usare percorso locale effettivo del primo ZIP mattutino. Attivare benchmark automatico e riavvio come E0 (TE OFF). Raccogliere seriale fino a REPLAY_PARITY_DONE/REPLAY_DONE. Non è replica del BLE reale/IMU: v1 non registra quei dati, origine strade sintetica, età fix da timestamp di registrazione, display legacy. Non usare dati per benchmark energia. Ripristinare firmware `moto-esp32 android-render-offload COM4 -RenderShadow` e aggiornare Android (`moto-android android-render-offload`) prima del successivo collaudo stradale. Nessun launcher nuovo. Non condividere firmware con fixture GPS privata.

### E-INT2c.2a
Ripetere identico comando Replay Standard + RenderShadow e confrontare REPLAY_PARITY_DONE con 168/4681. La percentuale normal ora misura geometria a posa condivisa, non due motori di movimento. Ripristinare firmware senza replay prima della strada. Nessuna reinstallazione launcher necessaria.


**E-INT2c.2b — geometry memo:** replay 75c033d: 3795/4120 (92.11%), 325 mismatches, 0 missing, 54/54 eligible aligned samples, 606/606 events, 32.95 FPS, projection+diagnostic 8415us. Separate static ordered geometry validation from dynamic pose validation. Render-task memo retains immutable scene shared ownership, route sequence, map mutation serial, basis/revision/counts; caches positive and negative geometric results only. Invalidates on replacement, no view, replay reset; freshness, navigation validity, pose bounds, full pixel comparator and handoff remain per frame. Replay uses same memo and emits REPLAY_GEOMETRY_MEMO checks/hits. No protocol change, no autonomous permission, no change to motion or scene cadence. Regression tests updated, not executed. Repeat identical Standard replay to quantify overhead reduction; no Android rebuild or launcher reinstall for replay. [skip ci].


**E-INT2c.3a — scene change scheduling:** c.2b replay 4307/4696 (91.72%), 216 checks/4480 hits, 4321us, 34.60 FPS, 606/606. Bit20 Android geometry changes (ordered route/markers or map content/basis) bypass 200ms camera-only offer throttle on next navigation offer. Same producer key deduplicates unchanged geometry. Sender stages newest matching camera before scene ACK, dispatches only after matching committed identity, clears staged camera on replacement/reset, retains fix age at actual send, legacy FIFO/control priority unchanged. Bit19 behavior unchanged. Replay bypasses camera throttle on route/map mutation serial change; retries bounded by cadence, same freshness and strict comparator. Reconstructed replay does not test actual BLE ACK latency. No new wire fields, no geometry truncation or tolerance changes, no autonomous mode. Tests added/updated, not run. Repeat Standard replay (ESP32 only), then update Android and flash non-replay ESP32 for live BASE test. Further wire revision synchronization/priority changes deferred until actual live evidence; no stable merge. [skip ci].


### E-INT2c.5a/5b — coordinated test
Build `moto-android android-render-offload` and `moto-esp32 android-render-offload COM4 -RenderShadow` (no replay for live test). Reconnect, choose Offload 2D parity and BASE, verify initial full scene then `RENDER_TX_DISPATCH scene_mode=3` for consecutive compatible scenes, mode1 for changed roads/gaps. Compare events 13/19/20/21 and total transmitted bytes, frame counts, ACK, freshness, reason 5 (real geometry) and 9 (anchor update). Keep prediction, clock, camera age and fallback unchanged. Test reconnect, route changes and stale GPS at bench before road. Offload-only benchmark is future bench-only work, not a feature in this build.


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
