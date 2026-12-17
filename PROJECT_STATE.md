# Moto GPS — Project State

## STATO ATTUALE — RIPARTIRE DA QUI

**17/12/2026 — V9g.2 addestrato, confronto indipendente predisposto.**
Valhalla unica integrazione; ramo bertino-v9-unified (base 7b02cc0).
Report ricevuto e verificato: 162/195 full exact, 177/195 intent,
span F1 89,81%, preferenze F1 96,67%, 6/26 falsi intenti eseguibili
(raw, non esecuzione). Miglior stadio 3327, 2897,49 s optimizer.
Checkpoint V9g.2 pin 9683491e... e report 00338fad...; nessun altro
training. Confronto tre checkpoint B/12k/g2 su stessi originali e
normalizzati: 195 selection, 45 challenge, 5279 positivi legacy, moto64.
Nuovo export policy V9f.2 normalizzato: 72 scenari, 64 testi, 8 coppie
di stato, stessi pin e V9f.1 Kotlin, nessun cambio runtime.
34/34 test Python puri, smoke JVM gold normalizzato 72/72 (36 preview
corrette, 28 chiarimenti, 8 no-action, zero preview errate/indesiderate).
Smoke sintetico, non inferenza. Pesi/torch assenti qui; utenti WSL
eseguono il confronto reale. Nessun CI o build Android in questa fase;
V7.2 Android invariata, ultimo test strada positivo riportato 15/12.
Prossimo passo: pull e comando manuale WSL, condividere ZIP di 3
report testuali + 3 bundle emissioni, replay Kotlin qui. No tuning
sui holdout, nessuna promozione prima di verifica end-to-end.

## V9g.2 — Risultato matched e valutazione congelata (17/12/2026)

ZIP utente SHA256 1c380f9c7ade2983f3cb20460b97c7758f2ca52a96733e3e3af53c32a289448c;
training-report 00338fad734d339079dc402a51a4f2a59ef0fee67a5feefa2ad0b8347cc84;
best.pt 9683491e435bf3a76f9f93bba4af8617ded142459464082ddf7a788d6c728ef7.
Metadata/stadio e uguaglianza con validation-epoch-3 verificati dal
report, non dai pesi (non presenti). A 1109/2218/3327 update full exact
154/161/162, intent 174/179/177, span F1 86,03/87,91/89,81%,
pref F1 89,29/96,67/96,67%, falsi intenti 4/6/6 su 26.
Rispetto a g1 105/195 -> 162/195 con identico 4k; preferenze
TP 4 -> 29/30. Budget/schedule molto rilevanti; non prova generalizzazione.
Rispetto a 12k su normalizzato 165/195, 3 in meno. Target span >90%
e <=4/26 falsi intenti non raggiunti: non promuovere.

v9g2_candidate.py congela report e selected checkpoint; evaluate_v9g1.py
continua confronto originale/normalizzato con greedy/Viterbi e moto64.
Nuovo --normalized-checkpoint {baseline,12k,v9g2} su evaluate_v9e5.py
export/check solo con --v9f2; usa una copia normalizzata con span
rimappati, conserva originale, state pairs e aspettative; digest
d6f0c0fe4a74058daae9c8b42eb5d0284efdf5c4ace20503d401e5104e1a4e55.
Pin modello, corpus, annotazioni e view verificati; modalità storiche
raw intatte. Audit originale V9f.2 e disjoint normalizzato testo/struttura
contro tutti e tre i train e le validation verificati sui corpus ricostruiti.
34 test puri passati, incluse firme e rifiuto bundle sintetici come reali.
Compilato e riprodotto V9Pipeline con guard e legacy originali, JDK21
e kotlinc: gold sintetico normalizzato 72/72, 36 preview corrette,
0 errate, 0 indesiderate. Anche smoke raw V9e.5 regressione passato:
la preview indesiderata iniettata viene rilevata. Non dimostra
comportamento modello reale.
Non modificare guard, soglie, loss, dataset, pesi; prima confrontare
emissioni reali, separando qualità testo, operandi/preview e copertura.
Nessuna misura ONNX o Android in questa fase.

## V9g.2 — Verifica diagnostica e confronto matched (17/12/2026)

ZIP diagnostico utente SHA256
b129de29a39fa598c26938b622d469b47c0203b8302bb38fdf4bd844da1a9f99.
Il replay normalized greedy V9g.1 coincide esattamente con epoca 3
e training-report (best hash 8bf40961...); replay raw 12k coincide
con report originario. Validation195, non holdout: raw/normalized
full exact B 164/161, 12k 165/165, g1 105/105; F1 preferenze
95,08/93,33/22,86% rispettivamente su entrambi gli input.
G1 a 250/500/750 update: full exact 50/101/105, intenti 146/156/157,
span F1 40,36/75,14/76,62%, TP preferenze 4/3/4 su 30,
falsi intenti eseguibili 8/12/10 su 26. L'ultima finestra cosine
usa in media 10,6% di LR peak. Plateau non dimostra né sottoaddestramento
né causa unica dello sbilanciamento. Il confronto precedente variava
anche orizzonte LR e numero update; normalizzazione mantenuta.

V9g.2 isola il budget/schedule mantenendo identico candidate-v9g1
(train SHA256 7604cc33...; validation d68f58e9...; moto 8712d364...),
encoder iniziale B, head seed, batch 8 accum 2, seed47,
LR 2e-5/1e-4, AdamW e loss non pesate. Nessuna frase aggiunta.
Nuovo flag mutuamente esclusivo --v9g2, obbligatorio --budget matched;
stesse tre finestre di selezione di 12k e originale, 13,308 passaggi
equivalenti (14 toccati). Il campo storico best_epoch indica una
finestra/stadio, non una singola epoca sul corpus in questa modalità.
Riusa run_window e snapshot/resume con metadata esatti, nuovo output
train-v9g2; vietato riprendere g1 col nuovo schedule. Valutatore accetta
--checkpoint v9g2 e verifica hash, schedule e replay normalizzato.
31 test puri passati, compresi finestre a metà passaggio, metadati
incrociati e checkpoint errati; verificato il metadata V9g.1 reale.
PyTorch/transformers e pesi non disponibili qui. Test CPU reali e
training da eseguire su WSL; vedere manuale. Target diagnostici
>=80% full exact, >90% span/pref F1, <=4/26 falsi intenti eseguibili.
Non sono criteri di promozione: test indipendenti e policy successivi.
Se la testa preferenze resta insufficiente valutare loss pesata
come esperimento separato, non aggiungere frasi. Nessuna modifica runtime.

## V9g.1 — Corpus normalizzato e trainer opt-in (17/12/2026)

Audit completato sul V9 originale e 12k riprodotti con pin esatti. Il
normalizzatore Android NluText converte in minuscolo e spazi, inclusi
gli apostrofi; il precedente trainer passava il testo originario.
La nuova suite testuale (64 casi, 15 intenti, 8 negativi) è stata scritta
prima della selezione. Nessuna coincidenza esatta con i set storici;
le strutture semplici possono coincidere con vecchi benchmark (3 forme
mascherate), nessuna con il candidato. Non è STT registrato né blind
naturale, non selezionare checkpoint o correggere training usando i risultati.

prepare_v9g1.py seleziona per quote funzionali, brevità senza filler,
varietà di struttura, ruoli e maschere di supervisione; 40 correzioni
con REJECTED_LOCATION, 25 PREVIOUS_PLACE; 500 NO_ACTION/REJECT.
Scartati dal bacino 758 selettori STOP_NUMBER non riconosciuti da
V9Guard.ordinal (1..32, cardinali e ordinali supportati); non giudicare
invalida una tappa assoluta >8. Inseriti solo 72 esempi manuali
(34 servizi vicini, 19 anelli, 19 percorso diretto), nei 4000 totali.
60 servizi vicini, 11 anelli a km, 3216 strutture mascherate; presenza
15/15 intenti, 14/14 ruoli, 30/30 preferenze positive e negative note.
Riproduzione identica con PYTHONHASHSEED differente. Report aggregato
v9g1_summary.json, pin SHA256 7604cc33da73b459956784c370667df458956ac351112ecadb781b94a899c9db.

Il trainer --v9g1 riusa encoder B (V7.2), teste V9 nuove con fingerprint
immutato, batch 8 accum 2, seed 47, encoder LR 2e-5, teste 1e-4,
cosine 75 warmup, 3 epoche e 750 update, validazione a 250/500/750.
Smoke B soltanto, nessun checkpoint salvato; train con snapshot/resume
ridotto esistente. Originali e modalità precedenti non sovrascritti.
Il valutatore evaluate_v9g1.py confronta ogni checkpoint su input raw
storico e copia normalizzata (195, 45, 5279 positivi legacy) e 64 casi
moto. Non misura esecuzione o policy; export V9f.2 candidato da pin
successivo al training, niente integrazione automatica. Il budget minore
non è un confronto isolato a pari update. Non dedurre latenza Android.
Manuale aggiornato con comandi WSL. 26 test solo Python e riproduzione
corpus superati; reali tokenizzazione, optimizer, smoke, training,
confronto e verifica Android pendenti. Nessuna modifica runtime.

## V9f.5 — Ricezione training-report e valutatore (17/12/2026)

Report SHA256 a4acd139c6671b3219fff625fc98877f2010d57d949871a936e133202de4d042.
Best checkpoint SHA256 dichiarato 13ce8599c3f277f963cf034323c094e98b738676cec137481ab01dd61f1175df.
Hash train/validation, encoder, head seed, budget e versioni coerenti,
3327 update, 3399,04 s tempo optimizer riportato. Best raw 165/195
(84,62%) vs 164/195 (84,10%), intenti 177 vs 179, span F1 93,30%
vs 88,83%, BIO 3 vs 9, preferenze esatte 25/29 vs 26/29,
falsi eseguibili raw 4/26 entrambi. Test appaiato sulla validation
di selezione: 161 entrambi corretti, 27 entrambi errati, 4 solo 12k,
3 solo baseline. Non stabilisce superiorità o sicurezza indipendente.
La riduzione ha mantenuto la metrica aggregata a budget uguale,
non dimostra ancora risparmio di tempo o generalizzazione.
evaluate_v9e1.py e evaluate_v9e5.py accettano --reduced12k, pin
esplicito di report e checkpoint, modalità baseline invariata.
25/25 test Python locali, parità JVM sintetica 72/72 per il nuovo
percorso. Inferenza reale da eseguire sul PC WSL. Zero Actions sul
ramo prima del commit. Nessuna modifica runtime o modello esportato.

## V9f.4 — Stato precedente (16/12/2026)

**16/12/2026 — V9f.4, training ridotto predisposto.**
Valhalla unica integrazione, ramo bertino-v9-unified (base 6af64e7).
Trainer B con hash pin 12000/10000 e budget matched/epochs; 23/23
test Python senza PyTorch e sintassi verificati. Test reale dropout
resume da eseguire su WSL, pesi/torch/transformers assenti qui.
Zero Actions sul ramo prima del commit. Nessun training, export,
build, merge o nuovo collaudo hardware eseguito qui; V7.2 Android
invariata, ultimo test strada positivo riportato dall'utente 15/12.
Prossimo passo — eseguire comando WSL V9f.4 12000 matched e riportare
training-report.json. Nessuna suite riservata usata nella selezione.

## V9f.4 — Regime controllato (16/12/2026)

Primo candidato 12000 matched: 3327 update, warmup 332, tre
validazioni agli stessi update del V9-B (1109/2218/3327). Dataset
rimescolato per passaggio, ultimo parziale; 4,436 passaggi equivalenti.
Alternativa epochs: 2250 update, warmup 225, validazioni 750/1500/2250.
10000 disponibile con stessi budget (1875 update a tre epoche).
Encoder V7.2 e tokenizer originali con hash/architettura verificati,
nuove teste con fingerprint V9-B, seed 47/4901, AdamW LR 2e-5/1e-4,
batch 8 accum 2, clip 1 e cosine invariati. Checkpoint selection sulla
validation195, metrica e frequenza matched come V9d.2. Nessun riuso
di pesi V9-B, nessun accesso a holdout/challenge nel trainer.
Per matched, salvataggio RNG CPU anche a metà passaggio; restore
optimizer/scheduler e migliore snapshot identificato con hash. Test
toy reale incluso nei comandi WSL prima del training, non eseguito
qui. Snapshot separati per non sovrascrivere quello selezionato in
caso di interruzione. Report include best_update e tempo optimizer.
Il campo storico best_epoch indica lo stadio 1–3 di validazione.
Manuale operativo aggiornato. Confronto a epoche uguali e test
finali indipendenti ancora da fare, nessuna promozione.

## V9f.3 — Stato precedente (16/12/2026)

**16/12/2026 — V9f.3, riduzioni stratificate congelate.**
Valhalla unica integrazione, ramo bertino-v9-unified (base 8915029).
Generatori riproducibili 12000 e 10000, 19/19 test Python, hash
verificati su due esecuzioni e sottoinsiemi esatti annidati. Zero
Actions sul ramo prima del commit. Nessun training, export, build,
merge o nuovo collaudo hardware; ultimo test strada positivo riportato
dall'utente il 15/12, V7.2 Android invariata. Prossimo passo V9f.4 —
predisporre training controllato da encoder V7.2 e teste nuove, con
corpus e seed pin, confronto a budget di update fisso e a epoche uguali.

## V9f.3 — Riduzione del corpus (16/12/2026)

prepare_v9f3.py genera solo sottoinsiemi del train V9-B da 17729 righe.
Selezione senza consultare le predizioni di suite riservate, nessuna
frase nuova. 4077 righe protette per rarità, contrasto o provenienza;
4802 dopo copertura di ogni famiglia e combinazione di supervisione.
Quote gerarchiche fonte/intento/formato V7.2/ruoli-preferenze-mask
e categoria di revisione. Conservati tutti i 30 authored V9b1,
1120 contrasti V7.1/7.2, 2463 righe contrast V8, positivi con frequenza
<=120 e negativi noti <=50. Non aggiungere le 30 frasi personali.
Report aggregato v9f3_summary.json; hash output fissati nello script.
12000: 5378 V7.2, 6592 V8e, 30 authored, 7409/9683 strutture,
2488/3059 valori di entità distinti per ruolo. 10000: 4479 V7.2,
5491 V8e, 30 authored, 6205 strutture, 2238 valori. Entrambi preservano
3142 gruppi fonte/intento/famiglia e 319 firme fonte/intento/etichette.
Rapporto storico STT/naturale circa 60/40 mantenuto (metadati originali).
La copertura delle categorie non garantisce qualità predittiva né copertura
di tutte le formulazioni. Preferire 12000 come primo candidato conservativo,
10000 come secondo; nessun confronto empirico di accuratezza ancora.
Manuale aggiornato per generare sul PC WSL senza training.

## V9f.2 — Stato precedente (16/12/2026)

**16/12/2026 — V9f.2, baseline reale V9-B verificata.**
Valhalla unica integrazione, ramo bertino-v9-unified (base 59178f4).
ZIP WSL ricevuto e verificato, parità JVM 72/72. Raw exact 36/64,
semantica 56/72, anteprime corrette 26/36, 5 anteprime problematiche.
Suite congelata, policy e pesi invariati; nessuna build, CI o training.
Zero Actions sul ramo prima del commit. Ultimo test strada positivo
riportato dall'utente il 15/12, nessun nuovo collaudo hardware qui.
V7.2 Android invariata. Prossimo passo V9f.3 — preparare una riduzione
stratificata del corpus, con bilanciamento dei domini e protezione delle
etichette rare, senza usare V9f.2 per selezione o tuning.

## V9f.2 — Baseline WSL reale (16/12/2026)

ZIP SHA256 eccdb77fa90c7947bddc17e8dfd6329ef716d8e1a0138c8c8f5cd6d9c15fdf15.
Provenienza e manifest verificati, 64 inferenze, nessun overlap o errore
dei confini gold. Replay Kotlin V9f.1: 58/72 disposizioni, 56/72
semantica, 7/8 coppie complete. 36 richieste valide: 26 anteprime
corrette, 2 errate, 8 chiarimenti. 36 altri scenari: 3 anteprime
indesiderate, 30 disposizioni corrette, 2 chiarimenti al posto di NO_ACTION
e un NO_ACTION al posto di chiarimento.
Gruppi validi: route 10/18, context 16/18. Robustezza 8/8. Oracle
con etichette gold 72/72, nessuna prova di accuratezza su strada.
Una coppia di stato richiede chiarimento prudenziale anche se il
modello propone una sostituzione con meta precedente coincidente:
l'interpretazione dipende dall'azione desiderata. Conservare il gold
congelato e riportare la limitazione. Nessuna correzione ad hoc della suite.
Report privato salvato. Usare risultati per confronto finale fra candidati
già selezionati su validation; non scegliere i campioni in base agli errori
V9f.2. Manuale invariato, nessun cambio dei comandi.

## V9f.2 — Stato precedente (16/12/2026)

**16/12/2026 — V9f.2, suite di valutazione congelata.**
Valhalla unica integrazione, ramo bertino-v9-unified (base 11c3d7a).
72 scenari, 64 testi, 8 coppie di stato. Verifiche locali 15/15 Python,
replay JVM sintetico 72/72 con etichette attese. Manca la misura reale
su V9-B. Zero Actions sul ramo prima del commit, nessuna build o merge.
Ultimo test strada positivo riportato dall'utente il 15/12, nessun nuovo
collaudo hardware in questa sessione. V7.2 Android invariata.
Prossimo passo — esportare da WSL bertino-v9f2.zip con il checkpoint B
congelato e verificare le predizioni con V9f.1. Nessun training.

## V9f.2 — Valutazione separata prima della selezione del corpus (16/12/2026)

Aggiunti v9f2_cases.txt, v9f2.py e test. evaluate_v9e5.py accetta
--v9f2 per export e check. Le modalità precedenti restano disponibili.
Coperti i 15 intenti. Una struttura in comune con il training è stata
sostituita prima del congelamento. Zero coincidenze di testo normalizzato
o struttura con entità mascherate nei dieci insiemi verificati, incluso
il file privato escluso dal repository. La verifica non esclude parafrasi.
Gli archivi reali V9e.5 e V9e.7 superano ancora i controlli di lettura.
V9f.2 è sintetica, con annotazioni manuali. Riservarla alla valutazione
finale di candidati già selezionati su validation. Mai usarla per scegliere
frasi, soglie, dimensione o checkpoint. Non pubblicare le frasi personali.
Pesi V9-B assenti qui. Procedura e prerequisiti nel manuale.

## V9f.1 — Stato precedente (16/12/2026)

**16/12/2026 — V9f.1, controllo sperimentale delle anteprime.**
Valhalla unica integrazione, ramo bertino-v9-unified (base 0a8d766).
V9Guard.checkF1 attivabile solo nei replay con --v9f1. V9-B e Android
V7.2 invariati nel funzionamento. Test locali 26 nuovi casi JVM e 10
Python superati. Zero Actions sul ramo prima del commit, nessuna build,
merge o nuovo test hardware. Ultimo test strada positivo riportato
dall'utente il 15/12, parità ON ancora da verificare su strada.
Restano 9 chiarimenti su 25 richieste principali. Prossimo passo V9f.2
— congelare una suite indipendente per famiglia e stato prima di decidere
la dimensione del training. Nessun nuovo addestramento autorizzato qui.

## V9f.1 — Contratto e risultati (16/12/2026)

Il controllo può trattenere una proposta chiedendo chiarimenti. Non
cambia intento, pesi o itinerario. V9e.3 parità 243, 48/48 disposizioni,
28/28 anteprime sui campi noti. V9e.5 identico nei dettagli, 70/72
disposizioni e 34/36 anteprime corrette. V9e.7 ora diagnostico, con
stati ipotetici. Su 30 casi, le 16 anteprime corrette restano invariate,
3 errate e 3 indesiderate diventano chiarimenti. Grezzo 17/30 invariato.
Verificato su annotazioni di riferimento anche il blocco dei tre vincoli
fuori schema. Test JVM storici e parità BIO sintetica 500/500 superati.
Nessuna frase privata aggiunta al repository o ai dati. Mancano ancora
prove indipendenti, riconoscimento vocale e integrazione runtime.

[Snapshot del 3 dicembre](docs/archive/PROJECT_STATE_SNAPSHOT_2026-12-03.md),
righe 189–244. V6.1 15000, V7 8000 con composizione diversa, V7.1 e
V7.2 sostituiscono 480 e 640 righe. Novel normalizzato 76,44%, 81,11%,
83,11%, 87,33%. Suite già nota, altre metriche non monotone. V9f.1
estende audit_v9f.py senza scrivere split. Limitare a tre righe per
firma lascia 3831/7952 V7.2 contro 9034/9747 V8e. Il README descrive
la proposta di confronto stratificato che integra il piano V9f.

## V9f — Stato precedente (16/12/2026)

**16/12/2026 — V9f, audit completato.** Valhalla unica integrazione,
ramo bertino-v9-unified (base 86746eb). Aggiunti audit_v9f.py e test.
Ricostruzione verificata per hash, test locali 4/4 e replay JVM V9e.7
identico al report, parità 30/30. Zero Actions sul ramo prima del commit.
Nessun training, APK, merge o test hardware. Ultimo test strada positivo
riferito dall'utente il 15/12, parità ON ancora da verificare su strada.
V9-B resta sperimentale, V7.2 in Android. Due anteprime errate sulle
modifiche simulate e tre vincoli persi. Prossimo passo — definire e
testare il contratto di chiarimento e gestione dello stato prima del training.

## V9f — Risultati e decisione sperimentale (16/12/2026)

Export privato V9e.7 verificato con policy V9e.6. Sui 25 casi principali
15 esatti grezzi, 16 anteprime corrette sui campi noti, 7 richieste di
chiarimento, 2 anteprime errate. Tutte le 4 modifiche con stato simulato
diventano NEW_ROUTE. Anche con annotazioni di riferimento il guard propone
3/3 anteprime su vincoli fuori schema. Due casi interpretativi separati.
Nessuna frase personale trasferita nel repository o negli split.

Rigenerati in locale candidate-v9b, pilot-v9b1 e validation-v9d1 dagli
archivi originali. Hash esatti su train 17729 e validation 195. Due audit
identici. Il README V9 riporta limiti e protocollo proposto, il manuale
contiene il comando di sola lettura. Nessuna modifica runtime o ai pesi.

## V9e.7 — Stato precedente (16/12/2026)

**16/12/2026 — V9e.7, test personale in attesa di export.**
Valhalla unica integrazione, branch sperimentale bertino-v9-unified
(base 18b5c9d). Modello B, decoder e guard V9e.6 invariati.
Aggiunta opzione --personal al runner V9e.5. Le 30 frasi annotate
rimangono esterne al repository. JVM locale sintetica verificata,
replay reale V9e.5 identico a V9e.6. Zero Actions sul ramo prima
del commit. Nessun APK, training, merge o nuovo test su strada.
Stato hardware come V9e.2. Prossimo passo — export WSL V9e.7
e verifica JVM delle predizioni reali, senza ritoccare la policy.

## V9e.7 — Protocollo personale (16/12/2026)

Il file privato è identificato per SHA256 normalizzato UTF-8/LF.
Le 30 richieste sono distinte e senza sovrapposizioni normalizzate
con V9e.3 e V9e.5. L'export verifica train e validation sul PC.
25 casi principali prima delle esclusioni, 3 vincoli fuori schema
con chiarimento atteso e 2 interpretazioni soggettive separate.
Quattro modifiche assumono un itinerario attivo simulato. Il
risultato misura il testo fornito, senza riconoscimento vocale.
Non aggiungere le frasi personali al training o a Git.
Test Python 5/5, smoke JVM V9e.5 e V9e.7 sintetici, parità
30/30 e 25/25 anteprime principali con input gold. La policy
propone anteprime incomplete per tutti e tre i vincoli fuori schema
anche con input gold. Nessuna inferenza personale reale locale.
Replay V9e.5 reale con runner aggiornato identico byte per byte.
Manuale e README aggiornati.

## V9e.6 — Stato precedente

**16/12/2026 — V9e.6, replay reale su entrambi i benchmark.**
Integrazione valhalla 38232c7, android-render-offload b910a33
(ultimi ref noti), ramo bertino-v9-unified, base c1eecf9.
Guard Kotlin sperimentale aggiornato, checkpoint B e Viterbi invariati.
V9e.5 reale 70/72 esiti attesi, 34/36 preview valide concordanti,
zero indesiderate o discordanti. Due chiarimenti residui.
V9e.3 reale invariato su tutti i 48 scenari. JVM locale verificata,
nessuna build APK, CI (0 run V9 pre-commit), integrazione o nuova
prova su strada. Stato hardware come V9e.2. Suite ora nota e usata
per sviluppo. Prossima azione proposta — provare comandi vocali
inediti prima di collegare la policy al runtime.

## V9e.6 — Correzioni e misura su emissioni congelate (16/12/2026)

ZIP V9e.5 reale, 64 frasi distinte e 8 coppie di stato, zero
collisioni dichiarate. Prima delle correzioni 63/72 disposizioni,
27/36 richieste valide concordanti, 5 preview discordanti, 4
indesiderate, 4 chiarimenti su richieste valide. V9Guard ora
protegge mantenimento e negazione indiretta, blocca comandi
composti e meta incerta, tratta il consenso plurale allo sterrato.
Riparazioni limitate a indicatori espliciti per circuito con ritorno,
ricerca ristorante, metà strada, tempo di guida e urgenza.
V9Pipeline espone gli span effettivi opzionalmente, senza modificare
predizioni grezze. evaluate_v9e5 mantiene separato il raw (36/64).
Unico sconto di confine e5-036, articolo di STOP_SOON davanti a
prima possibile. Con questa metrica la baseline vale 28/36.
Il mapper legacy non riceve più credito per esclusioni perse.
Su 26 casi confrontabili V9 25/26 esiti contro 23/26 legacy,
con input V9 identico e confidence legacy 1.0, senza inferenza V7.2.

Risultato 70/72 esiti attesi, 34/36 preview corrette sui dati
annotati, 0 discordanti, 0 indesiderate, 8/8 stato e 8/8 limiti.
e5-004 manca Genova da evitare, e5-037 ambigua modifica a viaggio
attivo verso Nizza. CLARIFY in entrambi, nessuna modifica automatica.
Oracle 72/72 e 36/36. V9e.3 243/243 BIO e span, 48/48 esiti e
28/28 preview, stesso output di V9e.4. V9e.5 72/72 parità.
Eseguiti 5 test Python e smoke con errore iniettato rilevato,
102 test BIO, 500/500 parità sintetica, 22+66+22 contrasti guard.
Nessun training. Test su casi noti, non stima su parlato inedito.
Manuale verificato, stessi comandi e prerequisiti. Per ripetere
usare i due ZIP esistenti e nomi di report nuovi.

## V9e.5 — Stato prima dell’export reale

**16/12/2026 — V9e.5, benchmark nuovo e confronto mapper.**
Valhalla unica integrazione `38232c7`, android-render-offload
`b910a33`; stato strada/hardware invariato dall'handoff V9e.2.
Branch `bertino-v9-unified` (parent `14b0f99`): V9-B e policy
V9e.4 congelate. V9e.5 prepara 72 scenari annotati prima di
inferenza (64 frasi distinte, 8 contrasti di stato), verifica
collisioni esatte normalizzate con train/validation/V9e.3,
export logits reali CPU e confronto su stesso input tra V9Guard
e mapper route legacy NluIntentMapper (confidenza iniettata 1.0;
non è inferenza V7.2). Controlli locali: 4 test Python, compilazione
JVM reale e pipeline sintetica 72/72; oracle gold 72/72 esiti,
35/36 preview concordanti; scoperto caso e5-006, consenso plurale
alle strade bianche non recepito da entrambi i mapper. Errore
sintetico iniettato e5-027 rilevato come preview indesiderata
in entrambi. Nessun risultato neurale V9e.5 ancora disponibile.
V9e.4 ultimo replay reale 243/243, 48/48 esiti, 28/28 preview
concordanti; non modificato. Nessun training, APK, firmware, CI
(0 run nel ramo pre-commit) o merge. **Prossimo passo:** eseguire
export WSL su checkpoint B congelato e condividere
`C:\MotoGPS\bertino-v9e5.zip`; eseguire check JVM qui, analizzare
errori e confronto prima di modificare la policy o integrare.

## V9e.5 — Nuovo benchmark a policy congelata (16/12/2026)

v9e5_cases.txt: 18 route positive, 10 route negative, 18 contesti
positivi, 10 negativi contestuali, 8 coppie stato e 8 robustness
(4 route/4 contestuali). 64 frasi distinte, 72 stati. Gold intenti,
span, preferenze note, quantità tipizzate, indice residuo ed esito
fissati prima di inferenza reale. Zero collisioni esatte normalizzate
con 40 frasi V9e.3 già verificato; train/validation verificabili
in export WSL, escludere collisioni dalle metriche clean (non
asserire indipendenza semantica o speech reale). Non riusare i
nuovi casi come training. Non leggere challenge/legacy benchmark.

evaluate_v9e5.py export verifica SHA checkpoint B, train e
validation e metadata, carica strettamente encoder; inferenza
per ciascuna delle 64 frasi una volta sola (stato non input),
riusa emissioni per le 8 coppie. Tokenizzazione per inferenza
senza gold; segnala eventuali span gold non rappresentabili.
ZIP contiene TSV V9e.3 compatibile, records, manifest hash,
provenienza e collisioni; nessun peso. check esegue V9Pipeline
reale e V9e5Legacy.kt (NluIntentMapper, MotoNluCore, NluSimpleService,
MotoAiRouteParser, CircularTourPlanner e ValhallaRouteLocations
compilati davvero sul JVM con org.json 20240303). Legacy riceve
solo input route rappresentabili: NEW_ROUTE -> POINT_TO_POINT,
remap offset NluText senza perdita, confidence 1.0 esplicita sia
per gold sia per predetto. REJECT/azioni contestuali e ruoli non
supportati sono UNMAPPABLE, non rejection; report confronto
paired su stessi casi e conteggio esclusi. Non è benchmark
modelli V7.2/V8e, non è runtime/Android, nessuna mutazione.

Report separa raw exact distinto (esclude duplicati stato e
collisioni note), esiti, preview concordanti con valori annotati,
preview sbagliate/indesiderate, copertura persa, oracle gold,
confronto legacy route su pred/gold. Non conta semplicemente
PREVIEW come correttezza, non usa oracle come verità indipendente.
Strict no-wrong-preview è criterio diagnostico, non promozione
automatica; esaminare comunque copertura/clarify e limiti.

Test effettivi: 4 unittest, check Python sintassi, Kotlin 1.9.0/JRE21
+ org.json 20240303, test end-to-end sintetico marcato source
synthetic_smoke (il check normale lo rifiuta), 72/72 percorsi BIO
/span. Gold: 72/72 esiti, 35/36 preview concordanti, unica
incongruenza e5-006 ("vanno bene anche le strade bianche":
ASPHALT_ONLY mantenuto da entrambi nonostante consenso esplicito;
conservativo ma semanticamente discordante). Iniettato errore
NEW_ROUTE su domanda informativa e5-027: entrambi producono una
preview indesiderata, correttamente rilevata dal report. Non
modificare policy sulla suite prima di misurare output B reali.
Nessun train/export reale locale: checkpoint è sul PC utente.
Manuale e README aggiornati con export unico. V9Guard, decoder,
mapper legacy e modello invariati. Nessun APK/CI/merge.

## V9e.4 — Consolidamento guard Kotlin (16/12/2026)

Baseline reale `bertino-v9e3.zip` SHA256
`4cc9c1a2a0c4418177843f24e2cae351ae39848505bf5bde97f4c91da1578a6b`:
check Kotlin riprodotto con kotlinc 1.9.0/JRE21, report identico
al report utente. Normal 26/28 exact noto, 27/28 preview;
negativi realistici 7/8 esiti, 1 preview indesiderata; tutti gli
8 contrasti di stato e 4 robustness correttamente bloccati.

V9Guard.kt conserva predizioni/span grezzi. Su testo mascherato
(applicando offset UTF-16 validati), veto di azioni di edit
esplicitamente negate: NO_ACTION senza indice/parametri, o
CLARIFY se altra azione/condizione riconosciuta. Non usare
"non" come veto generico: "non so il nome" resta una richiesta
senza selettore, "non arriviamo più a X, sostituisci ..." resta
valida solo se lo stato corrisponde. Riparazione locale del ruolo
MAX_EXTRA_DISTANCE -> DURATION solo in ROUND_TRIP con un singolo
span km e sintassi esplicita di obiettivo del giro, non budget
di deviazione. Esporta quantità tipizzate TARGET_DISTANCE_KM
(30..300 da CircularTourPlanner), TARGET_DURATION_MIN, e
HIGHWAY_MAX_DURATION_MIN. Blocca quantità multiple/esplicite
non coperte, incompatibili, decimali o segni; niente inferenze
da numeri civici/nomi mascherati. Durata massima non equivale
a risparmio. Adatta vincoli di NluIntentMapper: asfalto di
default, permessi espliciti e non ambigui per sterrato/autostrada,
contraddizioni -> CLARIFY; alto livello curve solo se testo
esplicito e senza contrasto. Mapper stabile invariato; range
separato nel prototipo, verificato contro sorgente planner nel
runner; riconciliare in integrazione. Non è un parser generale
per tutte le negazioni, ore, quantità o comandi composti.

Risultato sullo stesso ZIP: 243/243 parità, 167/195 validation
exact grezzo, 41/48 scenari exact grezzo, 48/48 esiti guard
attesi; scenario-005 CURVY_HIGH e durata 120 min, scenario-028
TARGET_DISTANCE_KM=75, scenario-030 NO_ACTION explicit_edit_veto.
28/28 preview concordanti su intenti, span (incl. la riparazione
esplicita), preferenze annotate note e quantità/indice rispetto
all'oracle; 0 non volute, 0 richieste normali chiarite. Il campo
wrong_preview del report storico resta 2 perché misura il raw;
non confonderlo con accordo post-policy. I quattro gruppi restano
separati; gli 8 contrasti di stato sono tutti bloccati. Gli altri
errori grezzi non scompaiono. Nessun nuovo training/corpus e nessun
accesso challenge/legacy: correzioni tarate sui casi già noti,
non stima di generalizzazione. 66 test nuovi in V9e4Checks.kt
con predizioni iniettate (non frasi per training), 22 guard/102
BIO preesistenti, 500/500 sintetici, replay reale e gate
verify_v9e4.py eseguiti localmente, tutti passati. Manuale/README
aggiornati per ripetere sullo stesso ZIP senza inferenza. Nessuna
build Android o test dispositivo/BLE; PREVIEW non esegue nulla.

## V9e.3 — Benchmark pipeline separato per uso realistico (16/12/2026)

evaluate_v9e3.py export fissa checkpoint B e validation/train SHA,
verifica metadata e ricarica stretta, tokenizza e inferisce con
PyTorch CPU, senza salvare pesi né eseguire navigation. Replay
validation195 deve avere 167 esatti come V9e.1; verifica conteggio,
non equivalenza completa di ogni predizione del vecchio report.
Esporta logits entità e percorsi Python Viterbi, intenti/preferenze
argmax/soglia zero già decodificati in Python, span convertiti in
UTF-16, dati di scenario; hash interni ZIP. Checkpoint non nel ZIP.
Segnala collisioni testuali con train e validation, non prova
indipendenza semantica. Non legge challenge o legacy in questo test.

v9e3_cases.txt: 28 richieste normali (rotte, servizi, soste, tappe,
giri), 8 negazioni/ambiguità realistici, 8 casi stato incompatibile
che ripetono esattamente frasi normali con diverso stato, 4
robustezza. Totale 48 scenari scritti a mano (40 testi distinti).
Stato meta, tappe residue, completed/editable annotati separatamente.
Il modello non riceve lo stato; l'eventuale differenza numerica
tra due inferenze della stessa frase in batch diversi non è
effetto del contesto. Gold linguistico e disposizione attesa
fissati prima di vedere logits. Preferenze parziali, non inferire
negativi non noti. Non è gold naturale indipendente.

V9Pipeline.kt confronta percorso Viterbi e span effettivi Kotlin
con Python; per i 48 scenari esegue guard sia sulle predizioni
reali sia sulle annotazioni gold (oracle strutturale, non secondo
modello). Report per categoria: esattezza nota, disposizione
attesa, preview corrette sulle etichette note, preview sbagliate/
indesiderate, clarify/no-action e copertura persa; oracle
identifica eventuali limiti del guard a prescindere dal modello.
No-action/clarify distinti anche quando entrambi non mutano.
Non misura geocoding, routing, durata/distanza giro, conferma,
protezione completa negazioni/multipli, né effettiva esecuzione.
Nessuna nuova regola policy introdotta prima della misura.
Preferenze/intent logits non inclusi nella parità del decoder;
Android tokenizer non verificato qui. Niente APK.

Test locali effettivi: py_compile, parsing 48 casi, JVM con
48 predizioni sintetiche gold, tutti esiti attesi; test ZIP
completo 243/243 (195 dummy con emoji e nome accentato + 48
scenari) su stessi sorgenti pubblicati. Non usare 100% sintetico
come accuratezza neurale. Verifiche reali WSL e analisi report
pendenti. Per evitare installare kotlinc su PC utente, check può
essere eseguito qui con ZIP esportato; manuale e README aggiornati.

## V9e.2 — Stato precedente (16/12/2026)

**16/12/2026 — V9e.2, prototipo Kotlin decoder e guard di anteprima.**
Valhalla unica integrazione `38232c7`, android-render-offload `b910a33`
(ref verificati), correzione geometria/snapshot `c326b38` e ultimo
test strada positivo 15/12 riportato dall'utente, nuova prova parità
ON ancora pendente secondo handoff. Ramo `bertino-v9-unified`
(parent `2e8c667`): report WSL V9e.1 verificato, greedy/Viterbi
5197/5474 -> 5214/5474 full exact, +17, nessuna regressione,
41 -> 0 righe BIO irregolari. Validation195 164 -> 167.
V9-B pesi congelati, A conservato. V9e.2 aggiunge V9Bio.kt e V9Guard.kt
non collegati al runtime; decisioni solo NO_ACTION/CLARIFY/PREVIEW.
Test JVM reali locali con kotlinc 1.9.0/JRE21: 102 percorsi BIO
(100 ottimo esaustivo) e 22 scenari guard, parità esatta Python/Kotlin
500/500 sintetici a 29 etichette; blob confrontati. Nessun build APK,
test Android, modifica BLE/ESP32, CI o training; zero Actions sul
ramo prima del commit. Non ancora parità su logits reali né benchmark
policy su contesti indipendenti. **Prossimo passo:** V9e.3 testare
decoder su logits reali e guard su scenari di navigazione con stato
esplicito e copertura/clarify separati, adattare mapper esistente;
non attivare esecuzione o sostituire V7.2 prima dei gate.

## V9e.2 — Prototipo Kotlin e verifica JVM (16/12/2026)

Report V9e.1 utente (checkpoint B SHA256
2768a0090913389c047438e0728509cf95df626613261eec31d3eadb1892d7b7):
5197 corretti in entrambe, 260 errati in entrambe, 17 recuperati e
0 regressioni su 5474; BIO 41->0; validation 84,10->85,64%,
span F1 88,83->93,30%, FP span 27->14, intenti 179/195 invariati,
4/26 falsi intenti eseguibili grezzi invariati. Challenge esclusa.
Promosso Viterbi come baseline sperimentale, non runtime stabile.

V9Bio.kt implementa medesimo DP Python a logits Double, vincolo
I-role, special token, overlap e tie-break; non cambia intenti/pref.
V9Guard.kt è preflight puro JVM e non autorizza alcuna mutazione.
NO_ACTION scarta tutto; REJECT chiarisce; ruoli/cardinalità, offset
UTF-16 (convertire code point esterni), stato editabile, tappe
residue numerazione assoluta e nome univoco, limiti spostamento,
destinazione precedente, conflitti tra ruoli e preferenze.
Ignora TUTTE le preferenze grezze per comandi contestuali, che
non hanno supervisione preferenze completa. Quantità intere,
minuti/ore e km, limiti da SmartStopRequest.validate (1..600
min, 1..500 km, budget 1..60 min/1..50 km). Parser numerico
adattato da ContextualNlu, duplicazione temporanea per test isolato,
non modifica il legacy. Nessuna correzione silenziosa dei ruoli;
nessun default operativo inventato se manca una quantità.
PREVIEW non è permesso di eseguire: stato da ricontrollare
alla conferma, necessaria ancora mappatura nel runtime.
Guard incompleto: non verifica semantica negazioni/multipli,
completezza dei numeri omessi, timing SOON/HALF in linguaggio,
durata/distanza giro, autorizzazioni asfalto/autostrada o budget
su routing reale; recuperare NluIntentMapper e SmartStopBudget
prima di deployment. Nessuna soglia arbitraria di confidenza.
Non presumere che 22 scenari equivalgano ad affidabilità su strada.

Verifica locale effettiva: scripts/offline_nlu/verify_v9e2.py
compila solo 2 file Kotlin produzione e 2 harness con kotlinc
1.9.0/JRE21, 102 BIO path (100 brute-force optimum),
22 scenari guard, 500 fixture Python/Kotlin identiche
(29 label, tie/float/offset speciali e sovrapposti). Stesso codice
pubblicato, blob hash verificati. Non Android/Gradle, nessun accesso
checkpoint. Procedura facoltativa WSL se kotlinc/java in PATH.
Non installare tool solo per ripetere verifica già passata.
V9e.3: parità su logits reali, scenari con stato annotato separato
dal gold linguistico, misurare falsi intenti, chiarimenti e
perdita copertura, non confondere preview con esecuzione.
Priorità comandi naturali, non ottimizzazione su assurdità.
Manuale e README aggiornati. Nessun merge.

## V9e.1 — Stato precedente (16/12/2026)

**16/12/2026 — V9e.1, decoder BIO vincolato a pesi invariati.**
Valhalla unica integrazione (ultimo riferimento noto `38232c7`, solo AGENTS);
`android-render-offload` (ultimo riferimento noto `b910a33`) conserva
correzione geometria/snapshot `c326b38`, test con parità ON pendente
secondo ultimo handoff Android. Ramo `bertino-v9-unified` (parent `51cd07f`):
V9d.3 report utente conferma replay e challenge45, A/B 40/45 esatti,
positivi legacy 4835/5279 vs 5033/5279. V9-B baseline sperimentale,
A conservato; nessuna promozione. V9e.1 implementa Viterbi BIO puro
Python, senza vincoli dipendenti dall'intento o riaddestramento.
6/6 test locali reali (incluso confronto esaustivo su 50 sequenze);
blob core/test identici al codice testato. Nuovo valutatore su
validation195 e 5279 positivi legacy con stessi logits greedy/Viterbi,
replay greedy esatto richiesto. CLI su pesi reali non eseguita qui.
Audit Kotlin: esistono decoder, mapper conservativo, parser numerico,
risoluzione tappe residue e verifica budget, da adattare a V9.
Nessuna modifica Android/ESP32, build/CI, merge, export o training.
**Prossimo passo:** eseguire evaluate_v9e1.py su WSL e condividere
evaluation-v9e1/report.json; poi V9e.2 adattamento protetto della policy
e test di parità Python/Kotlin. Tenere challenge fuori dal tuning.

## V9e.1 — Decoder e priorità realistiche (16/12/2026)

Utente approva approccio ibrido e sottolinea che richieste assurde sono
improbabili. Separare qualità dei comandi naturali di guida, negazioni/
ripensamenti/STT realistici e robustezza a input impossibili o multipli.
Non ottimizzare sulla frequenza artificiale dei casi limite e non
rimuovere retroattivamente casi dai benchmark congelati: misurare a parte
rifiuti/chiarimenti, falsi comandi e perdita di copertura positiva.
Non basta il confidence threshold. V9-B candidato principale congelato
SHA256 2768a0090913389c047438e0728509cf95df626613261eec31d3eadb1892d7b7;
A conservato. V9d.3 legacy diagnostica, non gold naturale indipendente.
La challenge ha già evidenziato una negazione su cui B predice REMOVE_NEXT;
non introdurre regole ad hoc per quella frase.

v9_bio.py massimizza somma dei logits di un percorso BIO valido:
I-R ammesso solo dopo B-R/I-R dello stesso ruolo, senza attraversare
token speciali o offset sovrapposti; O imposto a token senza span.
Nessun parametro nuovo, costo O(T*L), backtracking deterministico.
Non impone cardinalità/compatibilità dei ruoli, non corregge semantica,
non cambia intenti o preferenze; una sequenza BIO valida può essere
semanticamente sbagliata. Test locali 6/6 con optimality brute-force
su 50 casi, percorso legale, speciale, ruolo errato, overlap,
input non finiti o schema errato. evaluate_v9e1.py carica solo B
con hash e metadata verificati, confronta greedy e Viterbi sullo
stesso forward (195 validation + 5279 positivi legacy); riporta
metriche, errori, esiti appaiati, percorsi modificati; verifica
confusion/preferenze immutate e zero problemi BIO. Greedy validation
deve coincidere con il report selezione. Non accede alla challenge
né valuta vecchi negativi come gold unificato. Timing Python solo
diagnostico, escluso dall'output semantico riproducibile.
Valutatore non eseguito con Transformers/checkpoint reali qui.

Audit sorgenti Kotlin al ref 51cd07f (ramo V9, non nuova integrazione):
MotoNluCore.kt gestisce normalizzazione, offset e decoder V7.2;
MotoNluEngine.kt verifica manifest/asset e fixture ONNX, ABI legacy;
NluIntentMapper.kt controlla confidence, cardinalità destinazione,
tappe, stop/durata, ancore escluse, categorie servizi, MIDPOINT,
HIGHWAY_THRESHOLD, contraddizioni asfalto/autostrada e range giro.
ContextualNlu.kt contiene parser numerico conservativo (rifiuta segni/
decimali, ordinale 1..32), validazione nomi/composti e resolve su tappe
residue con nome univoco; SmartStopBudget.kt verifica inserimento,
snap, deviazione e tempo/distanza di arrivo. Riutilizzare helper e
invarianti verificati, non riusare alla cieca soglia .70 legacy,
parser completo o ABI delle vecchie teste. V9e.2 dovrà validare
intento/ruoli, numeri dal testo originale e stato navigazione senza
inventare slot né eseguire modifiche ambigue. Test reali Android
ancora da fare; nessun sorgente Kotlin modificato in questo commit.
Manuale e README aggiornati.

## V9d.3 — Stato precedente (15/12/2026)

**15/12/2026 — V9d.3, addestramenti A/B completati, verifica congelata.**
Valhalla unica integrazione (`38232c7`, solo AGENTS);
`android-render-offload` `b910a33` conserva la correzione
geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
Ramo `bertino-v9-unified` (parent `facf69e`): ricevuti e analizzati
entrambi i training-report.json dall'utente, migliore epoca 3 per
entrambi, metadata identici eccetto variante e checkpoint sorgente.
Validation195: A 155/195 full exact, B 164/195; intenti 178/179;
preferenze esatte 22/29 e 26/29; BIO 4/9; falsi intenti eseguibili
4/26 ciascuno, stessi quattro casi. B candidato preferito provvisorio,
non promozione. V9d.3 aggiunge valutatore read-only per checkpoint
congelati, replay validation, challenge45 e 6349 legacy (5279 positivi
proiettati, 1070 negativi storici solo distribuzione grezza).
4/4 test locali pure Python passati; partizione verificata sui corpus
caricati con converter stub, sintassi verificata, inferenza reale non
eseguita qui (checkpoint e Transformers assenti). Nessun retraining,
export, CI/build, modifica Android/ESP32 o merge.
**Prossimo passo:** eseguire evaluate_v9d3.py su WSL e condividere
evaluation-v9d3/report.json. Poi audit errori, decoder/policy e
validazione naturale indipendente; non usare challenge per tuning.

## V9d.3 — Confronto A/B e verifica congelata (15/12/2026)

A best.pt SHA256 326fd73cf8a582fb4355f8e92816939791606183a431739b35ba1ebca0975949;
B best.pt SHA256 2768a0090913389c047438e0728509cf95df626613261eec31d3eadb1892d7b7.
Entrambi epoca3. A/B known_full_exact 79,49%/84,10%, macro F1 intent
91,24%/91,65%, span F1 89,07%/88,83%, preference F1 88,14%/95,08%.
Confronto appaiato: 149 entrambi corretti, 25 entrambi errati,
6 solo A corretti, 15 solo B corretti; +9 casi B. Test McNemar
esatto descrittivo p≈0,078 (validation di selezione, non prova
indipendente). Entrambi 13/13 NO_ACTION, quattro REJECT predetti
eseguibili (indecisione su meta/salta, modifica multipla tappe,
rimozione senza identificatore, cambio meta + due soste).
Non confondere raw intent con azione effettivamente eseguita.
Problemi comuni: NEW_ROUTE vs ADD_PLACE/REPLACE_DESTINATION, negazione
su preferenze autostrada, ruolo durata vs STOP_TIME, confini STOP_SOON.
B più errori BIO (9 vs 4); necessario decoder strutturale e policy
prima dell'integrazione. Non ritoccare annotazioni dopo aver visto
risultati per far salire score; una frase ridondante STOP_VIEWPOINT
ha due indicatori di prossimità, gold ne annota uno: limite da
documentare, non correzione retroattiva del confronto.

evaluate_v9d3.py fissa SHA checkpoint e dataset, verifica metadata
e replay validation esatto, carica best.pt con strict=True e inferenza
senza aggiornamenti. Challenge45 già congelata, non usare per tuning.
Legacy positivi tramite convert V9b, metriche per suite/split;
NO_ACTION/REJECT originali non hanno gold unificato, per questi si
riportano solo distribuzioni intent e confidence grezza. Le vecchie
validation non sono indipendenti dai checkpoint sorgenti; score
proiettato non confrontabile direttamente con score policy legacy.
Confronto appaiato per suite. Test locali 4/4 su helper esatti,
partizione reale 5279/1070 con converter stub; conversione completa,
tokenizzazione e inferenza checkpoint reali da verificare su WSL.
Nessuna calibrazione, nessun training o sostituzione di modelli.
Manuale e README aggiornati.

## V9d.2 — Stato precedente (15/12/2026)

**15/12/2026 — V9d.2, avvio confronto A/B.** Valhalla unica integrazione
(`38232c7`, solo AGENTS); `android-render-offload` `b910a33` conserva la
correzione geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
V9d.1 confermata dall'utente WSL: 195 validation (13 per intento, 26
non eseguibili), 29 righe/84 label preferenze note; nessuna collisione
esatta/skeleton nei controlli previsti. SHA validation
a255c864459ac489d7ea2a2deee557a4c719840095d39a09e0a782344cb9eb93.
Train 17.729 SHA aa82cd4b... e challenge45 invariati. Ramo
`bertino-v9-unified` (parent `3675966`): trainer ora richiede validation
estesa pin, rifiuta fallback pilot45 per training, conserva smoke e
protocollo A/B 3 epoche. Fingerprint iniziale teste verificato, report
checkpoint selezionato con hash e metriche. Quattro test nuovi forniti,
non ancora eseguiti in questo ambiente; smoke reale precedente verde.
**Prossimo passo:** eseguire test e training A/B sequenziali su WSL
in directory separate; condividere training-report.json di entrambi.
Nessun training completo avviato qui, CI/build, export o cambio Android/ESP32.

## V9d.2 — Training congelato (15/12/2026)

Stessi hyperparametri V9d.0, seed, ordine, orizzonte 3327 step,
warmup332, CPU FP32; unico fattore sperimentale origine encoder.
Validation195 per selezione macro-known-full-exact, spareggio falsi
intenti eseguibili e macro-F1. Challenge e diagnostica legacy non
lette dal trainer. Vecchio override pilot rimosso; directory output
separate dai corpus/checkpoint sorgente. Metadata include versione
Transformers e validation count; resume richiede identità e checkpoint
di fine epoca. Report finale ricarica best.pt, verifica score e registra
best_epoch/hash. Test di selezione file aggiunti, non eseguiti qui.
Resume completo e training reale ancora da verificare. Validation
scritta a mano, 13 casi/classe, preferenze parziali: non è gold
naturale blind né prova sufficiente per promozione Android. Prima
di integrazione valutare challenge, regressioni legacy con proiezione
compatibile e comandi naturali indipendenti; considerare seed multipli.
Manuale e README aggiornati. Nessun merge.

## V9d.1 — Stato precedente (15/12/2026)

**15/12/2026 — V9d.1, smoke A/B verde e validation estesa.**
Valhalla unica integrazione (`38232c7`, solo AGENTS);
`android-render-offload` `b910a33` conserva la correzione
geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
V9b.1 confermata dall'utente WSL; 17.729 train, SHA invariato.
Ramo `bertino-v9-unified` (parent `18390a8`): smoke optimizer reale
confermato dall'utente pass=true, quattro chiamate per variante
(tre con LR non nullo), pesi encoder/teste cambiati, gradienti finiti,
supervisione identica e LR finale zero. Nessun checkpoint salvato.
V9d.1 aggiunge 150 frasi annotate manualmente, 10 per intento, per
195 validation attese (13 per classe); nessuna modifica train/challenge.
Quattro test locali con funzioni di annotazione ricostruite dalle
sorgenti, verifica sintattica, blob identici; screening separato sui
quattro corpus caricati, 120 casi pilot e 630 storici senza collisioni
esatte/di struttura nei controlli eseguiti. CLI completa sui file
congelati ancora da verificare su WSL. Non è gold naturale indipendente.
**Prossimo passo:** eseguire prepare_v9d1.py e condividere report.json;
fissare hash della nuova validation e integrarla nel trainer A/B
prima di avviare le tre epoche. Challenge resta esclusa dalla selezione.
Nessun training completo, build/CI, export o cambio Android/ESP32.

## V9d.1 — Smoke e validation (15/12/2026)

Smoke WSL riportato dall'utente: A/B 3,93/3,90 s per quattro chiamate,
loss media non pesata per chiamata 6,877758/6,425528; gradient norm
massima pre-clipping 15,834757/16,343302. Test funzionale, non confronto
di generalizzazione; teste nuove, 64 esempi per variante. Raw validation
45: A 5/45 intenti, B 3/45; falsi intenti eseguibili 6/6 vs 1/6.
Nessun uso di tali risultati per scegliere il vincitore.
Nuovo v9d1_validation.txt (150 frasi; SHA256
edfd19d48640a97a1d0f9acc73d82466211eab43d1a039512b824fa5aea1bd93),
prepare_v9d1.py e test_prepare_v9d1.py. Riutilizza annotazioni V9b.1,
maschere e offset, controlla hash e conteggi dei file train/validation/
challenge pilot, legacy e V5/V2; rifiuta collisioni esatte e skeleton
con train/validation/challenge o duplicati nuovi. Controllo esatto
legacy/storici. Output separato validation.jsonl/report.json; non
scrive alcun file train o challenge. Test locali 4/4 con copia delle
funzioni necessarie, verifica sintattica dei due script; integrazione
con moduli reali e file congelati da verificare su PC utente.
Non confondere assenza di collisioni esatte/skeleton con assenza di
parafrasi o famiglie condivise; suite scritta a mano, non blind reale.
Trainer ancora vincolato a validation45; non usare train
--allow-pilot-selection per il confronto completo. Nessun merge.

## V9d.0 — Stato precedente (15/12/2026)

**15/12/2026 — V9d.0, trainer A/B e smoke optimizer.** Valhalla unica integrazione
(`38232c7`, solo AGENTS); `android-render-offload` `b910a33` conserva la
correzione geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
V9b.1 confermata dall'utente WSL; 17.729 train, 45 validation, SHA invariato.
Ramo `bertino-v9-unified` (parent `c18be0c`): preflight reale A/B confermato
dall'utente, 17.774 tokenizzazioni identiche, 67.633.226 parametri, hash
teste identico, gradienti OK. V9d.0 implementa trainer CPU FP32 con
AdamW, LR 2e-5/1e-4, microbatch8/accumulo2, cosine/warmup10%, clip1,
3 epoche (1109 chiamate optimizer/epoca, 3327 totali, warmup332).
Loss normalizzate sui conteggi supervisionati dell'intero gruppo.
Smoke A/B 4 chiamate per encoder, scheduler abbreviato 1/4, no checkpoint.
Cinque test PyTorch locali del nucleo optimizer passati (torch 2.10.0+cpu);
script CLI compilato sintatticamente, esecuzione reale non ancora
verificata (Transformers/pesi non disponibili qui). Trainer pilot
completo esplicitamente opt-in, salvataggi per epoca e resume; non
avviato, validazione45 insufficiente per promozione. Nessun training
reale, build/CI, export o cambio Android/ESP32.
**Prossimo passo:** eseguire smoke WSL e condividere report; ampliare
validazione indipendente prima del training A/B completo.

## V9d.0 — Trainer (15/12/2026)

v9_training.py: AdamW weight_decay .01 uniforme, seed ordine 47+epoca,
head seed da preflight, tutti i parametri addestrabili; somme CE/BCE
per microbatch divise per denominatori dell'intero gruppo, incluso
ultimo batch incompleto e maschere vuote. Clipping norm1; scheduler
cosine equivalente alla formula V7.2, step dopo optimizer. Primo LR
zero durante warmup previsto dalla convenzione LambdaLR. Nessuna
pesatura classi. 5/5 test sintetici: ordine/coda, equivalenza gradienti
batch intero (senza dropout), maschere vuote, scheduler/update,
parametri congelati rifiutati. Blob core/test identici al codice testato.
train_motonlu_v9.py integra eval raw e corpus/checkpoint hash pin,
tokenizzazione A/B, smoke sequenziale con hash encoder/teste prima/dopo,
4 chiamate optimizer su 64 esempi per modello (prima LR zero);
45 validation solo diagnostica. Nessun accesso challenge. Modalità
train richiede --allow-pilot-selection, variante e directory separata;
selezione provvisoria macro-known-full-exact, spareggio falsi intenti
eseguibili e macro-F1. best.pt e last.pt atomici, resume a fine epoca
con metadata identici e orizzonte fisso; non testati su checkpoint reali.
Non selezionare vincitore su 45 righe; serve gold naturale più ampio.
Nessuna modifica ai dati/modelli legacy. README/manuale aggiornati.

## V9c.2 — Stato precedente (15/12/2026)

**15/12/2026 — V9c.2, preflight A/B verde e metriche.** Valhalla unica integrazione
(`38232c7`, solo AGENTS); `android-render-offload` `b910a33` conserva la
correzione geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
V9b.1 confermata dall'utente WSL; 17.729 train, 45 validation, SHA invariato.
Sul ramo `bertino-v9-unified` (parent `7188754`) utente conferma preflight
reale pass=true: torch 2.7.1+cpu, transformers 4.52.4; 17.774/17.774 righe
tokenizzate senza errori, max38 token; entrambi DistilBERT 6/768/12/3072,
32.102 righe embeddings, 31.102 ID, 1.000 righe inutilizzate, 67.633.226
parametri, hash teste identico c6c217b9..., gradienti OK. Nessun training.
A/B smoke loss su 4 esempi 7,0571 vs 6,5197: non evidenza di superiorità.
V9c.2: evaluate_v9.py, decoder BIO diagnostico e metriche con maschere,
macro sulle classi supportate, confusion e falsi intenti eseguibili;
8/8 test sintetici eseguiti localmente, blob verificati. Non ancora
integrato nel trainer, non policy runtime. Nessun build/CI, export o
cambio Android/ESP32. **Prossimo passo:** ampliare gold di valutazione
indipendente, implementare trainer A/B con identico budget e smoke
optimizer, prima di training completo e scelta modello.

## V9c.2 — Preflight confermato e valutazione (15/12/2026)

Report WSL dell'utente: A/B architettura e teste iniziali identiche,
forward/backward senza NaN; original revision 90742427dedadb84c393de607c0d66785b59ef51,
checkpoint V7.2 37cdd1b9d6d46f3cf67a28454f5cf05a8751d3747c665e7404d226ccaf920f73.
I sei pesi originali MLM non utilizzati appartengono alla testa di
pretraining, non all'encoder. Non tagliare le 1.000 righe embedding in
baseline: risparmio teorico 768.000 parametri, circa 2,93 MiB FP32 o 0,73
MiB INT8, prima dei metadati. Max 38 token osservati non implica limite
futuro; mantenere 128 con padding dinamico.

Nuovo evaluate_v9.py: span exact e F1 con ruolo/offset, BIO illegale
segnalato, known_full_exact ignora solo annotazioni non supervisionate;
macro F1 e macro known-full-exact per intenti con supporto; matrice di
confusione; conta intenti eseguibili su NO_ACTION/REJECT e span grezzi
spurii separatamente. F1 non definita se denominatore zero.
Otto test pure Python passati localmente, nessuna predizione reale
V9 ancora disponibile. Non è un decoder operativo né calibrazione.
Non usare 45 validation come prova conclusiva; le validation legacy
V7.2 hanno già influito sulla selezione del checkpoint B, non sono
indipendenti per A/B. Challenge riservata alla verifica finale.
Proposta trainer: AdamW, encoder LR 2e-5, teste 1e-4, microbatch 8,
accumulo 2 (16 effettivo), warmup 10%, cosine, clipping norm1,
3 epoche iniziali stesso budget, seed/order e regole di selezione,
normalizzazione per conteggio supervisionato nell'intero gruppo di
accumulo. Parametri proposti, non eseguiti. Ripetere confronto su più
seed se margine esiguo; mantenere test naturale indipendente.
README/manuale aggiornati; nessun merge.

## V9c.1 — Stato precedente (15/12/2026)

**15/12/2026 — V9c.1, correzione preflight vocabolario.** Valhalla unica integrazione
(`38232c7`, solo AGENTS); `android-render-offload` `b910a33` conserva la
correzione geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
V9b.1 confermata dall'utente WSL; 17.729 train, 45 validation, SHA invariato.
Sul ramo `bertino-v9-unified` (parent `b15c3aa`) utente conferma 6 test V9c
OK; preflight reale supera confronto tokenizer/offset su 17.774 righe e
caricamento originale, poi si ferma sul requisito troppo stretto
config.vocab_size == len(tokenizer). Corretto con verifica reale della
tabella embeddings, tutti gli ID del vocabolario/speciali/padding e gli ID
osservati nei corpus; report dimensioni e righe inutilizzate, mantenuta
identità A/B. Vocab Android V7.2 verificato 31.102 ID contigui, dimensione
embeddings originale non ancora misurata sul PC utente. Sei nuovi test
sintetici del controllo vocabolario passati localmente; preflight completo
su checkpoint reali ancora da ripetere. Nessun ridimensionamento pesi,
cambio tokenizer, training, build/CI o modifica Android/ESP32.
**Prossimo passo:** ripetere preflight WSL e condividere JSON; poi completare
validazione V9 e trainer/evaluator prima del confronto A/B.

## V9c.1 — Correzione preflight (15/12/2026)

Il conteggio delle voci del tokenizer non deve coincidere con il numero
di righe embedding. Verificare invece dimensione effettiva contro config,
ID validi, speciali e padding, capacità posizionale e appartenenza degli
ID prodotti dal corpus al vocabolario. Non accettare ID fuori tabella,
non aggiungere/rimuovere righe. Sei test sintetici: righe extra, ID
fuori range anche con cardinalità uguale, ID negativo, config incoerente,
padding/speciali, posizioni/ID osservati. 6/6 in container. Helper/test
pubblicati con blob identici a quelli testati; integrazione preflight
su encoder reali non verificata qui. Il report reale resta necessario.

## V9c — Stato precedente (15/12/2026)

**15/12/2026 — BERTino V9c, modello e loss.** Valhalla unica integrazione
(`38232c7`, solo AGENTS); `android-render-offload` `b910a33` conserva la
correzione geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
Utente conferma fluidità 15/12, 240 MHz; obiettivo più strade/2.5D.
`bertino-v9-unified` da `smart-stops-bertino` `be552fb`; V7.2/V8e.1 congelati.
V9b.1 confermata dall'utente WSL, 17.729 train, 45 validation, 45 challenge,
773 diagnostici legacy; SHA train aa82cd4b324599f278593317f39aaf1f6514c5fcfd22f832993b950117bcb8d3.
V9c: UnifiedNLU encoder condiviso, Intent15/Entity29/Preference30, loss
mascherate, padding dinamico, seed isolato per teste A/B, nessun layer
congelato. Sei test PyTorch con encoder/tokenizer fittizi passati localmente;
blob verificati. Preflight su encoder reali originale e V7.2 e tokenizzazione
17.774 righe scritto, non eseguito qui (mancano Transformers e pesi reali).
Non avviato training, optimizer, build/CI, export o prova hardware V9.
**Prossimo passo:** eseguire test e preflight WSL nel worktree, condividere
output; ampliare validation/gold naturale e implementare trainer/evaluator
prima di selezionare A/B. Vedi scripts/offline_nlu/README_v9.md.

## V9c — Decisioni (15/12/2026)

Loss di baseline: somma non pesata di CE intento, CE sui token BIO
supervisionati e BCE sulle sole preferenze note; maschere vuote zero
differenziabile, non NaN. Non si penalizzano direttamente logit mascherati,
ma encoder condiviso/weight decay possono comunque modificare parametri.
Seed teste 4901 separato dal caricamento encoder, identiche inizializzazioni
A/B; embedding e sei layer adattabili. No troncamento oltre128, rifiuto
offset non rappresentabili (eventuali errori reali da risolvere, non
riallineare silenziosamente). Preflight verifica hash/revisione, vocab e
token/offset per train+validation, shape, forward/backward su batch misto,
gradienti embedding/ultimo layer, nessun optimizer step. Non valuta challenge.
Non ancora implementati trainer, scheduler, calibrazione, decoder,
arbitraggio e policy runtime. Validation45 resta pilota insufficiente
per promozione, 301 casi sospesi. Documentazione/manuale aggiornati;
nessun merge o build.

## V9b.1 — Stato precedente (15/12/2026)

**15/12/2026 — BERTino V9b.1, pilot contrasti.** Valhalla unica integrazione
(`38232c7`, solo AGENTS); `android-render-offload` `b910a33` conserva la
correzione geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
Utente conferma fluidità 15/12, 240 MHz; obiettivo più strade/2.5D.
`bertino-v9-unified` da `smart-stops-bertino` `be552fb`; V7.2/V8e.1 congelati.
Utente WSL conferma V9b 17.699 train, 6.349 legacy, 301 sospesi, screening
630 V5/V2 senza ulteriori collisioni, SHA identico. V9b.1 aggiunge 30
contrasti training, 45 validation e 45 challenge (pilot sintetico, non
blind indipendente) e 773 positivi legacy per diagnostica separata.
6/6 test unitari locali, conversione su corpus reali, nessuna collisione
testuale o template identico tra nuovi benchmark e train; controllo
storico testuale separato via GitHub 0/630, CLI WSL completa da eseguire.
Train previsto 17.729, SHA aa82cd4b324599f278593317f39aaf1f6514c5fcfd22f832993b950117bcb8d3.
301 casi ancora sospesi; policy runtime numeri/contesto non implementata.
A/B invariato: BERTino originale vs V7.2, sei layer, tre teste nuove,
tutti i layer adattabili, stessa configurazione. Nessun training/build/CI,
export o prova hardware V9. **Prossimo passo:** eseguire CLI V9b.1 nel
worktree e condividere report.json; ampliare validazione indipendente e
implementare modello/loss multitask V9c. Vedi scripts/offline_nlu/README_v9.md.

## V9b.1 — Decisioni (15/12/2026)

120 esempi annotati manualmente in v9b1_cases.txt, script e test con
hash dei corpus congelati, offset e ruoli, maschere preferenze anche
parziali, controllo testo/template. 15 intenti, due train e tre per ciascuna
suite di valutazione. Non dimostrata assenza parafrasi o famiglie legacy
condivise; pilot troppo piccolo per selezionare A/B da solo. 773 positivi
validation legacy mantenuti diagnostici; no vecchi negativi reinterpretati.
Contesto attivo, indici residui e conferme sono requisiti runtime futuri.
Parser Android attuale rifiuta decimali/segni, nessun cambio al contratto
in questa fase. Sbilanciamento intenti: misurare macro F1/errori per classe,
eventuale pesatura limitata solo in esperimento separato; non duplicare
meccanicamente. Manuale/README aggiornati. Nessun merge, build o CI.

## V9b — Stato precedente (15/12/2026)

**15/12/2026 — BERTino V9b, corpus candidato.** Valhalla unica integrazione
(`38232c7`, solo AGENTS); `android-render-offload` `b910a33` conserva la
correzione geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
Utente conferma fluidità su strada 15/12 e clock ESP32 fisso 240 MHz; priorità
più strade/2.5D. Ramo `bertino-v9-unified` da `smart-stops-bertino` `be552fb`;
V7.2/V8e.1 congelati, INT8 V2 non ha superato i gate. Audit V9a confermato
dall'utente: 18.000 train, 6.349 held-out, zero collisioni esatte rilevate.
V9b: generatore candidato con 15 intenti, 29 BIO (14 ruoli), 30 preferenze;
182 REJECT riclassificati NEW_ROUTE, 301 casi sospesi, 17.699 train candidati
prima dello screening storico V5/V2. Otto test unitari e conversione dei quattro
corpus reali caricati eseguiti con successo; collisione storica sintetica
iniettata correttamente esclusa. CLI WSL verifica anche 630 holdout storici
con blob pin, non ancora eseguita sui file Git reali. Nessun training,
build/CI, export o prova hardware V9. A/B concordato: BERTino originale
preaddestrato vs encoder V7.2, tre teste nuove, sei layer/768/12/3072,
tokenizer originale, tutti i layer adattabili, learning rate separati e
medesimo protocollo. Niente riduzione obbligatoria layer.
**Prossimo passo:** eseguire CLI V9b nel worktree, condividere corpus_report.json;
definire contrast/validation gold unificato e policy contesto/numeri prima
del training A/B. Vedi scripts/offline_nlu/README_v9.md.

## V9b — Decisioni e verifica (15/12/2026)

Corpus caricati e review negativa verificati tramite SHA256. Mantenute le
annotazioni dei benchmark originali, non trasformare REJECT legacy in gold
unificato. Conversione train: 7.300 positivi V7.2 + 7.350 positivi V8e +
182 route recuperate + 2.272 NO_ACTION + 595 REJECT; 301 sospesi:
157 limiti, 49 decimali, 48 annullamenti, 17 riordini multiposizione, 16
timing zero, 14 nomi ambigui. Queste sono scelte di corpus candidato,
non semantica runtime già validata. Preferenze V7.2 effettive/default,
non necessariamente esplicite; mascherate su altri esempi. Entity loss
mascherata sui non eseguibili. Contrasti, famiglia/parafrasi e gold V9
restano da definire. Script build_unified_v9.py e test_build_unified_v9.py,
manuale e README aggiornati. Nessun corpus privato pubblicato. Test locali
8/8, conversione completa dei quattro corpus prima dello screening V5/V2,
SHA train 1cb9c09f231cc89629facbd59267ce6bde2bd5a1cf67b108e65b84f930f51b90.
CLI con file storici reali da eseguire in WSL. Non modificati Android/ESP32,
nessun merge o build.

## V9a — stato precedente (15/12/2026)

**15/12/2026 — V9a Unified, audit iniziale.** Valhalla unica integrazione
(`38232c7`, solo AGENTS); `android-render-offload` `b910a33` conserva la
correzione geometria/snapshot `c326b38`, test mattutino con parità ON pendente.
Utente conferma fluidità su strada 15/12 e clock ESP32 fisso 240 MHz; priorità
più strade/2.5D, non riduzione clock. Ramo `bertino-v9-unified` da
`smart-stops-bertino` `be552fb` per conservare i tool NLU non ancora integrati:
eccezione motivata alla normale partenza da valhalla; nessun merge o
cancellazione. V7.2 e V8e.1 congelati; INT8 V2 non ha superato tutti i gate.
V9a: contratto tre teste (Intent, Entity BIO, Preference multilabel), sei
layer/768/12/3072 e tokenizer originale; audit read-only collisioni cross-domain
e leakage. Cinque test sintetici Python eseguiti con successo; full audit sui
corpus WSL non eseguito, nessuna build/CI, training, export o prova hardware V9.
Dimensione INT8 60–70 MiB obiettivo, non misura. Niente riduzione obbligatoria
dei layer. AGENTS aggiornato con confronto tecnico critico; manuale con comandi.
**Prossimo passo:** eseguire audit WSL e condividere corpus_audit.json; rivedere
negativi e conflitti, aggiungere controllo suite V5/V2 e famiglie prima di
produrre corpus armonizzato. Vedi scripts/offline_nlu/README_v9.md.

## Cronologia precedente (conservata)


**Aggiornato: 11 dicembre 2026.** [Repository](https://github.com/thriller47/moto-gps-waveshare) · [Manuale operativo](docs/MANUALE_OPERATIVO.md) · [Roadmap](docs/ROADMAP.md).
Questo documento contiene lo stato attuale; le diagnosi e istruzioni superate rimangono nello [snapshot integrale del 03/12](docs/archive/PROJECT_STATE_SNAPSHOT_2026-12-03.md).

## Priorità corrente — Android render offload e autonomia ESP32 (08/12/2026)

**Ripartire da questa sezione.** Valhalla resta l'unica stabile; nessun merge del renderer sperimentale autorizzato. Il ramo di lavoro è `android-render-offload`, base stabile riallineata con PR #83; `display-perspective-3d` è il riferimento del prototipo WASM. Branch verificati via GitHub il 08/12: soltanto questi tre. I riferimenti K/L/consolidated e gli altri rami citati più avanti sono storici (commit, non branch ancora esistenti).

### Stato implementazioni A–D

| Fase | Implementazione | Evidenza / da verificare |
| --- | --- | --- |
| A | JNI headless NavPresenter, anteprima sintetica (`c6c4af3`) | Utente: build/installazione riuscita. |
| B | Feed locale GPS/rotta/strade, indipendente dal BLE (`90afc8f`) | Utente: prova da fermo OK; heading GPS, non rotazione del telefono. |
| C | Navigazione autonoma full-screen, giorno/notte, distanze, limite e avviso SpeedPack; percorso completo; UI adattiva (`cc44de9`, `fe7f93d`, `01a0c73`, `6a9fe9f`, `3bb5700`, `0a3b6b9`) | Utente: schermata navigazione positiva; landscape navigation/preview migliorate. Collaudo complessivo su strada non documentato. |
| D0 | Dialoghi centrati, footer vincolato, Opzioni percorso nel pannello laterale, tastiera Tappe chiusa alla ricerca (`582d718`, `c53c089`) | Samsung: dopo secondo fix utente conferma «correzione ok». Non attribuire verifica a ogni singolo menu o font/accessibilità. |
| D1 | Interpolazione camera 160 ms, arco angolare breve, reset salto >55 m/cambio rotta/fix, nessuna estrapolazione (`5fe15ed`) | Compresa nel successivo «tre verdi» riferito dall'utente; ritardo e fluidità reali da misurare. |
| D2 | Viewport metrico nativo, cache strade originali distinta da BLE (±1,5 km, riuso 180 m/25 s), blocchi 64 segmenti, clipping, float subpixel (`b1e0d0a`, `9acdb0b`) | Compresa nei tre verdi riferiti; densità, cache e itinerari lunghi da collaudare. |
| D2.5 | `moto_render_core.hpp` con proiezione/clipping C++ condivisi, JNI a blocchi; quantizzazione legacy preservata (`0ac39a6`, `cfa95a9`) | Utente: «tre verdi» prima di D3/D4; run ID e log non verificati in questa sessione. Non dimostra comportamento su strada. |
| D3 | NavPresenter JNI persistente per worker, zoom 1–4×, geometria tornanti e mantenimento rotonde, interpolazione zoom/posa (`6aa731a`) | Implementato; build/CI e strada non ancora confermate. Finestra BLE solo input di policy, non vincolo visivo Android. |
| D4 | 2.5D Android, ottica ripresa da `display-perspective-3d` `3b6afef`, adattata al viewport; selettore 2D/200%/250%, default 200%, niente edifici/flatten allo zoom; query rotta fino a 6 km (`6aa731a`) | Implementato; build/CI, matrice prospettica Canvas, linea verde lontana, resa su Samsung da verificare. Contesto grigio resta limitato dalla cache stradale. ESP32 e simulatore non hanno ancora questa nuova implementazione integrata. |
| D5 | Benchmark Android e collaudo con ESP32 di riferimento | Aperto. |

Dettagli tecnici e storico in [ANDROID_RENDER_OFFLOAD.md](docs/ANDROID_RENDER_OFFLOAD.md). Il core condiviso non equivale ancora a renderer unificato end-to-end: interpolazione e rasterizzazione specifiche dei dispositivi; BLE invariato, firmware non alleggerito, prospettiva nuova soltanto Android. Nessuna rigenerazione MotoPack.

**Feedback strada 08/12 (D5):** ESP32 «ormai consolidato, a postissimo»; Android mappa buona, rotazione a scatti e qualche artefatto grigio rettilineo che attraversa la mappa. D3/D4 funzionano sul dispositivo secondo prova generale, ma collaudo Android non concluso. Non disponibili log/video né distinzione per modalità 2D/200/250. Prima correzione sperimentale: follower camera a clock display (tau posizione 55 ms, heading 160 ms, zoom 100 ms), nessun riavvio a snapshot ripetuti; clip segmenti nel piano prima della prospettiva in C++ e poi viewport, disegno linee 2D per bande di spessore. Resta rendering affine 2D. Ipotesi da verificare, non diagnosi certa; build/test e misure frame time/consumi pendenti. ESP32 stabile non modificato. E sospesa fino al retest Android.

**D5b (08/12):** ipotesi utente rotazione a scatti dovuta al solo GPS; aggiunta modalità Android opt-in GPS+IMU per telefono fissato alla moto, default GPS. TYPE_GAME_ROTATION_VECTOR richiesto a 100 Hz, differenze di yaw nel riferimento verticale, nessun magnetometro; riferimento assoluto solo course GPS accettato con timestamp, correzione sulla storia relativa e non sull'istante di consegna. Fallback GPS con sensore >250 ms o course >2,5 s, speed <2 m/s, stale/offroute/route change; listener solo mappa visibile e lifecycle resumed. Fuso senza secondo filtro heading 160 ms, posizione/zoom invariati. Diagnostica ANDROID_HEADING_SOURCE/ANDROID_HEADING; test JVM aggiunti non eseguiti. Verificare su Samsung, supporto fisso, segno/tilt/rotonde/ritardo; nessun intervento ESP32 o BLE. Non è confermata la causa degli scatti né risoluzione delle strisce.

**Feedback strada 09/12:** GPS+IMU OK per rotazioni; artefatti spariti in tutte le modalità 2D e 2.5D. Restano scatti longitudinali tra fix e zoom in/out/in prima di rotonde e svolte. D5c implementato: previsione solo camera con timestamp del fix, velocità e heading visuale fuso/GPS, limite 1,6 s/45 m dal fix, correzione residuo 320 ms, attenuazione in curva, reset salto/rotta/stale/offroute. D5d: inviluppo zoom Android sulla policy C++ esistente, peak per ID manovra, rilascio per progresso e hold 55 m rotonda/18 m svolta dopo cambio manovra, isteresi geometrica 25+55 m, reset rotta/fix. Test JVM aggiunti, non eseguiti. Nessun cambiamento firmware, BLE, routing o clipping. Verificare su strada ritardo incroci, stop, curva, ricalcoli e zoom. Non dichiarare causa zoom confermata senza log.

**Secondo collaudo strada 09/12:** utente conferma fluidità raggiunta durante navigazione guidata, zoom ancora da rendere più fluido; dopo arrivo, proseguendo, scatti di posizione e rotazione ricompaiono. Ispezione conferma due guardie `stateName == navigating` che disattivano predittore e fusion in arrived. D5e implementata: policy camera comune Android, GPS fresco e arrived mantengono tracking/fusion (velocità minima fusion invariata); offRoute non rilevante dopo fine itinerario, ma guardia resta durante navigazione. Non riattivare manovre/routing/avvisi post-arrivo. Zoom visuale in scala logaritmica, tau 300 ms ingresso/450 ms uscita, limite velocità relativa 2,4/1,8 log/s, nessun overshoot; target e isteresi D5d invariati. Nuovi test policy e zoom, build/test e strada ancora da verificare. ESP32, BLE, clipping, predittore e algoritmo IMU invariati.

**Studio navigazione libera (futura, non implementata):** separare produttore del frame camera (fix, timestamp, speed/course, contesto stradale, sessione di visualizzazione) dal piano di rotta opzionale (geometria verde, manovre, progresso e HUD). Modalità guidata, continuazione dopo arrivo e libera senza meta condividono camera/IMU e cache; modalità libera richiede feed autonomo dal loop `_isNavigating`, strade anche senza route, zoom base/manuale o policy velocità separata, UI Start/Stop, lifecycle e consumo. Non simulare itinerari fittizi o inviare route token falsi via BLE. Prima Android poi negoziare nel protocollo grafico E la modalità senza percorso; avvisi SpeedPack in libera richiedono nuova selezione per strada/direzione, non riuso automatico del corridoio precedente. Da progettare e collaudare, non blocca il fix post-arrivo.

**D5f (09/12):** richiesta utente eliminare il verde già percorso come su ESP32. Il feed Android porta il progresso esatto del RouteProgressMatcher sulla shape (non distanza rimanente Valhalla); l'indice taglia i blocchi e interpola il primo segmento, conservando tutta la parte futura anche nei loop. Ritaglio visuale locale sul prefisso contiguo in base alla camera predetta, limitato a 50 m e piccolo margine anticap; non altera routing/progresso. Verde nascosto subito in arrived, contesto grigio e camera restano. 2D/2.5D aggiornati, preview completa invariata. Test JVM aggiunti; build e collaudo non eseguiti. Verificare coda sotto marker, loop/tornanti, arrivo e ricalcolo.

**D5g (09/12):** utente segnala tempo residuo fermo al valore partenza salvo ricalcolo, distanza corretta. Confermato: updateManeuverAndDistance copiava remainingDistanceM ma non remainingDurationS. Adapter Valhalla locale/online conserva time e end_shape_index di ogni step, anche continue/uscite rotonda; profilo immutabile usa chainage della shape e tempi residui dei tratti, normalizzati al totale del nuovo itinerario. Fallback proporzionale alla distanza con totale originale per payload vecchi/incompleti; non countdown a parete o sulla velocità istantanea. Usa distanza già stabilizzata, non camera predetta; zero all'arrivo. Nessuna nuova chiamata routing o modifica BLE schema/firmware. Campo snapshot esistente aggiornato anche per BLE; verifica visualizzazione dispositivo. Test unitari aggiunti, non eseguiti. Verificare avanzamento, sosta, tappe, ricalcoli e tempo zero all'arrivo; stima del routing, non ETA dinamico traffico.

**D6a (09/12):** utente conferma compilazione e collaudo D5g OK, autorizza navigazione libera e GPS+IMU definitivo mantenendo selettore 2D/2.5D. Android: pulsante Navigazione libera nella home, feed locale autonomo separato da snapshot BLE, niente meta/rotta/Valhalla o route ID fittizi, policy camera free, stessa mappa offline e GPS+IMU automatico anche nella vista guidata, fallback GPS; selettore 2D/200/250 invariato. Free zoom 1–1,65x in funzione della velocità (20–85 km/h), limite da evidenza strada locale entro 50 m, niente distanza/tempo/manovre/autovelox di corridoio. Stop/back e sospensione refresh in background, guardie import e percorso, nessuna modifica firmware/protocollo. Parametri e posizione pulsante scelti per primo collaudo. Test JVM aggiunti, non eseguiti. D6a da validare senza BLE e offline, GPS assente/ripresa, day/night, rotazione schermo, stop, ritorno guida, limiti ambigui e consumi. D6b: eventuale matching direzionale/autovelox libera e transizione guidata→libera da progettare; ESP32 libera in E. Non assumere esiti D5e/f separati oltre conferma generale dell'utente.

**D6b (09/12):** segnalini Android guidata: tappe ambra numerate, arrivo blu A, autovelox attivo ambra dalla selezione BLE già verificata. Libera: spot SpeedPack entro 1,5 km azzurri informativi; ambra e distanza solo con impostazioni attive, due fix coerenti sulla stessa way MotoMap, GPS/course affidabile, nessuna way alternativa vicina, stesso frammento di way davanti entro 550 m, evidenza e trace Valhalla esatto con admin IT. Dedup solo hint reciproci esistenti, fallback informativo se grafo/trace/identità non disponibili. Query/trace in worker, max 4 trace per ciclo circa 1 s e cache positiva; non predice ramo a bivio né unisce way/tile. Simboli screen-space allineati alla camera 2D/2.5D, niente segnalini completati, niente alterazioni BLE/ESP32. Per libera SpeedPack usa opzioni esistenti; primo caricamento grafo può essere costoso, misurare consumi e latenza. Test aggiunti non eseguiti. Build e collaudo D6a/b pendenti.

**NLU-P0 (09/12):** segnalata lentezza dopo riconoscimento BERTino. Lettura codice conferma doppia validazione/risoluzione Photon e possibili ulteriori richieste POI/comparazione. Aggiunta profilazione soltanto, req ID, fase, tempi monotoni, lookup ripetuti senza cache effettiva, provider Valhalla. Nessuna modifica modello/risultati/firmware. Test A/B voce/testo, online/offline, export ZIP; ottimizzazione dopo misure. E rimandata dopo test libera; spegnimento schermo Android consentito solo con ESP32 operativo, da implementare in E.

**NLU-P0b:** utente prova frasi, segnala lentezza specifica "Portami in Corso Nizza a Cuneo" e diagnostica bloccata senza ESP32. Resolver cerca forma parlata prima di ripiegare su indirizzo con virgola (possibile costo fuzzy/online da misurare, non ottimizzato ancora). Rimosso prerequisito BLE per avviare replay; eventi ESP32 opzionali e ripresi su riconnessione. Nuova esportazione solo log Android sempre registrati, senza GPS replay e senza stop di eventuale sessione. Build/test pendenti.

**NLU-P1/P2 (09/12):** log utente confermano due timeout Photon online (~12 s ciascuno) per Corso Nizza a Cuneo, ricerca con virgola offline ~105 ms. P1 qualifica indirizzo prima con controllo esatto strada/comune/civico, fallback originale se necessario, memo risultati validati per richiesta (max 128, 5 min, bias esatto; conferma riusa anchor GPS se <=50m), skip rete non validata. P2 errore "Durata non riconosciuta" confermato per 100 km: campo targetDistanceKm, parser unità esplicite per ROUND_TRIP senza cambio modello, range planner 30–300 km, no conflitto durata, passaggio al planner/DNA/POI e anteprima indicativa, non espandere silenziosamente budget esplicito. Test scritti/non eseguiti. Misurare nuovo ZIP voce/testo, 100/150 km e due ore, tappe. ESP32 e MotoPack invariati.

**D6c (10/12):** collaudo libero utente positivo salvo autovelox sempre azzurri, guidata manca Salta tappa in fullscreen. Pulsante collegato all'esistente skipNextWaypoint con conferma, solo tappe pendenti, disabilitato durante ricalcolo. Free SpeedPack: filtro competitori allineati alla direzione (non incrocio perpendicolare); exact edge_walk mantenuto, fallback map_snap solo se shape non verificabile, tutti gli span stessa way OSM, admin IT, shape entro 8m/endpoint e copertura completa; max 4 trace per ciclo, nessun bypass per way diversa o paese straniero. Log FREE_SPEEDPACK motivazione e conteggi. Causa reale ambra ancora da verificare su log, stesso frammento/way e 550m avanti restano limite. Build e strada da ripetere; ESP32 invariato.

**D6d (11/12):** collaudo utente: navigazione libera e Salta tappa OK, tempo residuo OK; due postazioni presenti, prima intermittente e seconda attivata a circa 180 m. ZIP Android 12:10:02–12:11:14: 25 campioni FREE_SPEEDPACK, 3 spot, 4 ambiguous, 9 active=1; age dei risultati attivi fino a 1183 ms, zero rejected nei campioni. Mancavano identità e distanza per spot e stato HUD, quindi cause temporale e cambio way sono ipotesi, non conclusioni. Implementazione sperimentale: corridor forward fino a 550 m/max 128 edge, collegamenti solo nodo OSM reale condiviso e coordinate identiche, unica continuazione compatibile entro 35° (stop a fork, discontinuità/layer diverso/rotatoria nel cambio frammento). Verifica Valhalla delle due gambe ordinate del raccordo, exact edge_walk o map_snap con shape/way/admin IT coerenti; limiti 400 m per trace, 4 chiamate/ciclo, cache positiva limitata. Conserva continuità su seam già provata; hold max 1,8 s solo per camera già attiva e stessa way ancora migliore (margine 2 m, heading 25°), nessuna nuova acquisizione ambigua. Risultato HUD valido max 3 s/50 m con GPS/course/accuratezza e riproiezione reale sul corridor: distanza residua aggiornata e disattivazione al passaggio, niente predizione visuale. FREE_SPEEDPACK_SPOT (max 12/campione), FREE_SPEEDPACK_HUD sulle transizioni; ID camera/way pseudonimi per sessione, senza coordinate o ID OSM reali. Raggio 550 m, dedup, admin IT, guided/BLE/ESP32/MotoPack invariati. Test JVM sintetici aggiunti, non eseguiti localmente; una CI consolidata sul branch, esito da verificare. Raccordi troppo lunghi/shape non verificabile e bivi restano conservativamente azzurri. Ripetere stesso giro, controllare anticipo, continuità, passaggio, parallele/rotonde, inversione, eventuale OFF durante stop/fix stale; esportare ZIP Android e confrontare spot/HUD. Non promuovere valhalla o avviare E prima della verifica.

**Retest D6d (11/12, 17:46–17:49):** log HUD: c4 ambra da 17:47:35.705 (445 m) a 17:48:13.720 (38,0 s); c1 ambra da 17:48:43.134 (180 m) a 17:48:57.679 (14,5 s), senza transizioni intermedie a inattivo. c4 riconosciuta prima del passaggio da w14 a w5; c1 ancora no_corridor_evidence su w15 (17:48:33/36/39, corridor=1, exact=0/snap=0), attiva su w2. L'utente precisa che in navigazione guidata entrambe appaiono ambra sulla linea verde e sono segnalate al momento giusto. Stabilità D6d confermata per il giro, nessuna evidenza che il problema residuo sia il database, il worker/HUD o il percorso guidato. Motivo topologico preciso non presente nel log D6d. I due warning Kotlin sono stati rimossi in 0a5be1e, senza modifiche funzionali.

**D6e (11/12):** ultima correzione SpeedPack libera autorizzata prima di E. Caso aggiuntivo: unica uscita non di ritorno a nodo OSM condiviso con coordinate identiche, stessa classe stradale, angolo oltre 35° e fino a 70°; nessun altro ramo (neppure laterale), stesso layer, niente roundabout/circular, way valida. Richiede comunque la verifica ordinata del raccordo e delle way in Valhalla (exact/snap/admin IT); non connettere per sola prossimità, non allentare bivi o raggio, non modificare 1,8 s/3 s, HUD, guided, BLE, ESP32, MotoPack. Soglia 70° scelta per prova conservativa, non derivata da coordinate del test. Nuovo FREE_SPEEDPACK_CORRIDOR campionato ogni 3 s con stop, reach_m, legs, joins, curve_joins, options, min_angle, end_way/next (pseudonimi); distingue gap/nodo, fork, angolo, classe, layer, rotonda, limite. Quattro test JVM aggiunti (curva unica, prova grafo, rami/classe/layer/roundabout/nodo, svolta quasi ortogonale), non eseguiti localmente. Compilazione/CI e retest mirato stessi due spot pendenti; non garantire anticipo c1 finché non verificato. Se resta azzurra più a lungo, usare il nuovo motivo di stop senza ampliare indiscriminatamente il matching. Fase E0 prossimo passo concordato dopo questa correzione e verifica build/strada, mantenendo eventuale caso residuo documentato; nessun merge in valhalla senza consenso e tre job verdi.

**Prossimo test:** `moto-android android-render-offload`; ESP32 stabile già installato come riferimento (oppure `moto-esp32 android-render-offload COM4` solo se si vuole verificare anche il refactoring nativo, previa build/test). Stesso giro, stessi GPS e rotta, Android funziona anche senza BLE. Verificare a veicolo fermo prima della partenza configurazioni e UI: 2D/200/250, giorno/notte, portrait/landscape, menu centrati, ricerca zona offline riallineata, avvisi. Su strada: fluidità e frame pacing, freccia/incroci (160 ms possono aggiungere fino a circa 4 m a 90 km/h), svolte/tornanti/rotonde e mantenimento zoom, ricalcoli/tappe/arrivo, copertura e allineamento strade/rotta, GPS stale e ripresa, riconnessione. Non interagire con telefono durante guida; usare replay/diagnostica a banco per scenari indotti. Raccogliere log/FPS, tempi proiezione/draw, memoria, temperatura e batteria Android; nessuna misura nuova disponibile. Non promuovere in stabile prima del collaudo e tre job CI effettivi + consenso.

### Fase E — offload grafico e autonomia (decisione 08/12)

**Obiettivo concordato: 25–30 FPS stabili in movimento, cadenza regolare, minori consumi a parità di qualità e latenza. Non inseguire 60 FPS ESP32.** Da fermo cadenza adattiva. 240 MHz baseline, non abbassare il clock prima di isolare il vantaggio architetturale. I 31,25 FPS replay e 32,59 FPS medi strada del consolidato 06/12 sono riferimenti storici, non misure del nuovo offload. Proiezione replay storico 2485 µs media, non necessariamente il collo di bottiglia. Obiettivo sperimentale -70% costo proiezione, non risultato.

- E0: misurare baseline con replay privato identico, stesso profilo display/TE/clock/buffer/luminosità; frame time, pacing, projection/apply/flush/DMA, CPU0/1, heap, corrente media/energia, temperatura, BLE e latenza. Non sostituire misura corrente con utilizzo CPU. Non usare fixture durante guida.
- E1a/b: specificare estensione grafica negoziata e codec Kotlin/C++ con golden fixture. Riutilizzare frame/CRC/fragmentazione/ACK V1; un solo messaggio incompleto per direzione, gestire latenza e backpressure. Proposta (nomi/formato non congelati): RenderScene con coordinate locali 2D quantizzate, route/road spans/marker/stili/revision/identità; RenderCamera ~5 Hz legata a scena e route token/generation; RenderReset; delta solo dopo full scene stabile. Full scene atomica con ACK, camera latest-only, reject CRC/revision errata, timeout, reset/reconnect e fallback legacy. Nessun framebuffer BLE. Distinguere coordinate locali pre-prospettiche e camera; non trattare 2.5D come traslazione affine di una scena già deformata.
- E1c: Android prepara scena specifica 466×466 con guard-band, topologia e dettaglio sufficiente, semplificazione conservativa, camera/zoom/ottica calcolati sul telefono; invio al cambio geometria non a ogni frame. Verificare banda e ritardi, non assumere stime come misure. HUD/stato nav e comandi restano compatibili. Stima illustrativa 300 punti ×4 B +100 B, ogni 3 s, camera 40 B ×5 Hz: ~633 B/s payload grafico, esclusi overhead/ACK/retry/snapshot. I limiti reali UI attuali 24 route/192 road points e 24 spans vanno rispettati finché non estesi e testati.
- E2a–d: cache scena ESP atomica, modalità 2D, trasformazione locale float/fixed-point leggera e interpolazione, correzione IMU conservata; 2.5D dopo 2D, applicare ottica dopo movimento o interpolare geometrie compatibili. Evitare NavPresenter geografico completo a ogni motion frame in modalità offload; mantenere LVGL raster, touch, DMA, TE, gestione energia. Fallback senza scena valida o peer legacy; mai mostrare indicazioni obsolete come valide.
- E3: modalità A/B Legacy/Offload selezionabile senza riflash, default legacy fino a validazione; parità visiva, test culling/semplificazione e cap reali, stessa cadenza target ~30 FPS e stesso hardware/replay. Poi prove separate 240→160→80 MHz, DFS e light sleep solo se compatibili con radio/IMU/display; pacing 25–30 e idle, dirty region, PSRAM/BLE, non alterare contemporaneamente QSPI, LVGL, buffer, TE. Due impulsi TE come eventuale prova di pacing, **non** ripristinare il vecchio toggle Android 2TE scartato nella stabile.
- E4: consolidamento solo a parità di affidabilità (nessun artefatto, latenza/riconnessione non peggiorate), risparmio misurato e consenso. F: studio MotoPack dopo E; confrontare duplicazione geometrie e possibile riuso Valhalla senza perdere topologia OSM/compatibilità, nessuna promessa di riduzione.

**E0 avviata (11/12, su consenso utente):** D6e verrà provata domani, non blocca la raccolta baseline legacy. Procedura in [ESP32_E0_BASELINE.md](docs/ESP32_E0_BASELINE.md). Riutilizzo replay Standard privato 120 s storico (e53f4130…, 367106, 656 eventi), TE OFF automatico a banco, default consolidati 240 MHz/QSPI30/320x2/queue10, profiler OFF, condizioni controllate. Strumento Python analyze_esp_e0.py e cinque test sintetici: valida integrità, riassume DISPLAY/NAV/CORE/HEAP e lateness, controlla confronto hash/profilo loggato, integra eventuale CSV di potenza esterna. Test non eseguiti in questa sessione; nessuna nuova misurazione hardware o modifica firmware/protocollo, no CI per soli script/documentazione. Replay automatico non misura BLE reale, USB può includere ricarica, CPU non è energia. Prossimo: log completo E0, preferibili 3 run; corrente/temperatura solo se disponibili, ripristino firmware normale prima di guida. E1–F restano da implementare. Conservare il branch prospettico finché non si completa il confronto/recupero; nessuna cancellazione automatica.

**E0 baseline acquisita (11/12):** replay hash e53f4130ae8e1374574f57f95ae9e435241b9487561c6aa7eca14a0b44fc2747, 367106/120000 ms, 656/656 eventi, actual120074 ms, max late15 ms, zero late>100, DISPLAY3737/120068 ms=31,12 FPS, render29219/75317 us, DMA2381, flush1484, over34=933, TE timeout0; NAV4170/120075 ms=34,73 Hz, projection2490/6098 us, lock max94769, apply max2902, timeout0; SRAM min41320 B, DMA min33588 B. CPU240, brightness100%, TE OFF, swapped, 320x2, QSPI26,666 effettivo, IDF5.5.6; reboot e handshake BLE riusciti. Utente non dispone di misuratore USB: autonomia futura per durata batteria a condizioni uguali; nessuna energia misurata. Una sola nuova esecuzione, ripetizioni ancora aperte. D6e test domani.

**E1a (11/12):** specifica [Render Offload V1](docs/RENDER_OFFLOAD_V1.md) fissata per E1b; bit18 e tipi 0x16/17/18, coordinate locali 1/8 m, full scene 1020 B max, camera41 B, reset10 B, cap legacy, negotiation bilaterale, ACK post-commit, epoch/revision/serial e fallback. Identificati gap Android JNI ACK e coda logica, guard-band, progress trimming e associazione marker alert da provare prima di attivare. Nessun codec o firmware modificato; E1b prossimo, legacy resta default. Nessuna CI per specifica.

## Ricerca Road DNA offline — 07/12/2026 (storico, integrata)

**Aggiornamento 08/12:** PR #83 chiusa e integrata in valhalla (`92256be`), poi merge nella sperimentale (`a33bc96`). Conferma merge verificata via GitHub; Android PR verde, Native/ESP32 skipped per path filter (storico), non confondere con i tre verdi successivi riferiti dall'utente per D2.5. Branch sorgente eliminato dall'utente. Il paragrafo seguente conserva il diario pre-merge.

Ramo `road-dna-offline-poi` da valhalla `c02597d`; stabile invariata. Utente conferma ricerca testuale ristorante offline positiva ma Intorno a me negativa. Causa: RoadDnaAnalysis.nearby interroga solo Tourist v1 e filter esclude esplicitamente servizi; Photon v2 contiene poi_places. Adapter RoadDnaServiceSearch riusa searchExactCategory già invocato da MotoAiRouteMapper (destinazione, sosta, anello) e inserimento lungo rotta. Raggio zona fisso 1–20km, 60 pin, Haversine, deduplica; shortlist SQL estesa solo per richieste >16 risultati (BERTino 4/8 mantiene64). Ristoranti/Hotel preesistenti, nuove voci solo zona Bar e caffetterie/Distributori Photon-only (nessun nuovo provider); Geoapify integra Ristoranti/Hotel, deduplica omonimi entro150m, non cancella offline. Divertimenti non indicizzati, online con Geoapify; corridoio servizi non implementato. I punti servizi sono indicativi, non ingressi verificati; selezione esplicita con normale Valhalla come BERTino, guardie aree turistiche intatte. Consigliati offline: punteggio storico + penalità distanza max30 (1/700m), ripetizione18/categoria e cluster fino12 entro1km, area rappresentativa2; whitelist immutata, deduplica stessa categoria/nome entro150m, tie deterministico, nessuna quota rigida. Follow-up: riuso ranker morbido anche per Consigliati online nella ricerca zona (whitelist/provider score invariati, raggruppamento categorie prodotto); nessuna modifica al corridoio online. Geoapify saltato senza rete Android validata; risultati offline consultabili anche durante richiesta online, errore offline conservato. BERTino: NluSimpleService riusa la grammatica esplicita già usata per località (cerca/trova/cerco + servizio) su comandi interi affermativi nelle vicinanze; niente regole STT/fuzzy/negazioni, richieste con località e tappe non intercettate. Test JVM coprono cinque categorie, casi negativi e varietà online. Non cambia modello BERTino, logica routing, BLE, ESP32, dati o formato MotoPack. Test JVM scritti non ancora eseguiti. Collaudo locale `moto-android road-dna-offline-poi`; rete disattivata, GPS recente, categorie e raggio 1/5/20, mappa zona, marker/tappa, consigliati variegati, BERTino ristorante/bar/hotel/fuel e sosta lungo rotta. Utente 07/12 conferma «correzione perfetta», senza log o dettagli dei singoli casi; collaudo generale positivo, non attribuire pass individuali a BERTino/online/raggio/marker senza evidenza. Utente autorizza CI finale e successiva integrazione a esito positivo. La PR automatica esegue Android per path filter (Native/ESP32 invariati e normalmente skipped); per tre build effettive serve workflow_dispatch con tutte le opzioni true. Nessuna modifica firmware o workflow per forzare trigger. Non integrare prima di verifica degli esiti. PR #83 aperta; iniziale HEAD con [skip ci] non ha prodotto run PR alla verifica. Commit documentale senza skip ci per consentire il trigger synchronize, nessuna modifica codice o workflow. Workflow dispatch completo non disponibile tramite connettore.

## 1. Ripartire da qui

| Ramo attivo | Ruolo | Riferimento (prima dell'aggiornamento documentale) |
| --- | --- | --- |
| `valhalla` | Unica stabile, Valhalla Next + K3/L6/L8 + Road DNA offline PR #83 | `92256be` |
| `android-render-offload` | A–D4, sviluppo attuale | `6aa731a` |
| `display-perspective-3d` | Riferimento sperimentale WASM 2.5D | `3b6afef` |

Storico: K3 `6be508b`, K2 `ad6f29d`, K1 `94ec695`, L `e06d970`, consolidato `fc7a3d4` (codice collaudato `96296b7`), integrazione `7fc83955`, Next `fcc8a445`, J `90480e0`, A–D `a3cc261`, NewUI `239c4bb`. I branch corrispondenti sono stati eliminati; non usarli nei launcher come nomi attivi. Le istruzioni e gate riportati nella cronologia seguente descrivono lo stato di allora, non attività da ripetere automaticamente.

### Promozione stabile — 06/12/2026

PR [#82](https://github.com/thriller47/moto-gps-waveshare/pull/82) integrata con consenso esplicito dell'utente dopo verifica dei tre job Native/Android/ESP32 tutti success nel [run 47663557541](https://github.com/thriller47/moto-gps-waveshare/actions/runs/47663557541) sul head `fc7a3d4`. Merge commit `2f9cfd1c3898ae5a4797a22e4e2f50b08f82c822`, tree `602f4ddf2924439087414bdb3a08cddc9840380b` identico al head CI. Il [run post-merge 47664345891](https://github.com/thriller47/moto-gps-waveshare/actions/runs/47664345891) risulta completato con successo alla verifica 07/12; i tre verdi pre-merge restano documentati separatamente. Aggiornamento seguente solo documentale. Baseline precedente `4360e93`; branch K/L/consolidated conservati, nessuna cancellazione. Da ora build quotidiana `moto-esp32 valhalla COM4`, GRID senza fixture; Android immutato nel codice. Culling pixel-equivalence native superato, replay31,25 FPS, strada32,59 FPS, SRAM minima41.464B; pool2064KiB confermato. Nessun nuovo esperimento o intervento BLE. Caso BT telefono OFF/ON e consumi restano separati. Eventuale rollback della baseline precedente richiede operazione Git esplicita autorizzata, non basta ricompilare valhalla. Le sezioni successive registrano le fasi storiche prima della promozione.

### Consolidamento display — 06/12/2026

GitHub compare: valhalla4360e93 -> K3 6be508b (3 commit, behind0) -> L e06d970 (20 commit, behind0). Non occorre merge separato K/L: branch candidato display-consolidated da L. Valhalla e i due rami sorgente invariati. Default CMake/launcher/CI allineati: K3 16/16/1000/250, 320 righe x2 PSRAM, QSPI nominale30 effettivo26,666, queue10, swapped ON con protezioni runtime originali, round cull ON, IRAM swapped fill e masks ON, pool unico PSRAM 2064KiB (L8C sospeso dall'utente, PSRAM abbondante), O2, Tile1, NAV core0, worker0 priority2. L8E5 disarmo GPIO13 solo automatico TE OFF non paced, non esteso alla navigazione normale. L8E6A LockDiag ON (timestamp, log solo failure), L8E6B GpioIsrReuse ON. Nessun cambio Android, BLE, protocollo, BSP, LVGL submodule, qualità, toolchain. L3/L4B/L5/O3/L8D/E2/E3/E4 non attivabili nella build candidata (guardie CMake/launcher; sorgenti sperimentali dormienti restano per storico, non compilati); rollback esplicito split/reference e profilers mantenuti. La selezione launcher avviene dal marker CMake, non dal nome del branch; i vecchi branch conservano i loro default. Reinstallare launcher; build locale `moto-esp32 display-consolidated COM4`, Dense `-BenchScene Dense`, Replay `-BenchScene Replay -ReplayFile <ZIP/JSONL originale> -ReplayMode Standard` (verificare hash e source_start_ms367106). Test a banco, mai guidare con fixture. CI IDF5.5.5 invariato, parametri nuovi espliciti e check cache, Turn Assist ON per candidato e futura PR; nessuna CI/build avviata. Gate originario aggiornato dal collaudo finale sotto: replay/strada/reconnect/TE ON legacy positivi; 2TE escluso dai requisiti; pixel-equivalenza native e tre verdi CI pendenti. Test utente spegnimento e standby OK solo in prova spegnendo BT telefono; riconnessione manuale richiesta, da riprovare BT sempre attivo e confronto con valhalla se persiste; non attribuita al display. Nessun intervento BLE. Non promuovere prima dei collaudi e consenso esplicito.

### Collaudo finale consolidato — 06/12/2026

**Esito hardware positivo, candidato congelato:** utente conferma fluidità su strada, svolte, rotonde, ricalcoli e nessun artefatto. Diagnostica Android 13:48:22–14:09:18: tre ricalcoli Valhalla locale (142/128/72 ms, media114 ms), distanza dall'origine della nuova rotta 0/2/4 m. Telemetria ESP32 ricevuta: 197 finestre circa5s (circa16m29s, non tutta la sessione), 32239 frame, media ponderata32,59 FPS, mediana33,96, picco finestra43,43, 139/197 finestre >=30 FPS, render medio26,66ms/max66,16ms, DMA1,88ms/frame, flush1,53ms/frame, over34 17,87%, SRAM min40,60KiB, nessun timeout render lock/TE nei record ricevuti. Non è A/B rispetto ai replay. Android BLE ready13:47:39.842, utente conferma connessione automatica all'accensione; nessuna disconnessione nel log del giro. Touch/radio/WiFi e standby/spegnimento già confermati nelle condizioni provate. Caso separato BT smartphone OFF/ON con riconnessione manuale, non blocca la promozione, nessuna modifica BLE. TE ON legacy e OFF verificati; 2TE non più esposto su Android, utente e assistente concordano che non è requisito di merge. Non ripristinarlo.

**Replay finale:** ELF a566d23f1, IDF5.5.6, Standard hash e53f4130ae8e1374574f57f95ae9e435241b9487561c6aa7eca14a0b44fc2747, source_start_ms367106, duration120000ms, fixture98176B, 656 eventi (507 snapshot/116 route/33 scene). Confermati 16/16/1000/250, PSRAM2x320/queue10/direct, QSPI26666kHz, RGB565_SWAPPED, cull ON, fill/masks IRAM, single pool2113536B, LockDiag ON, touch GPIO11/TE13 service=reuse_touch, profiler OFF, TE OFF. Disarmo GPIO13 edges18 costante fino a fine, nessun timeout. BENCH_DISPLAY 3750/120012ms =31,25 FPS (+3,00% J30,34, +0,39% K3 31,13, -1,01% L6 31,57), render29078/75361us, DMA2363us/frame, flush1,97/frame 1472us/frame, over34 926/3750=24,69%, culls3076, line_calls219466. NAV4172/120046ms=34,75Hz, projection2485/13656us, lock max101545us, apply2908us, timeout0. REPLAY_DONE 656/656 actual120020ms max_late16ms late_over_100ms0 batch3. Heap inizio/fine SRAM115539 min41464 largest47104, DMA107807 min33732 largest47104, PSRAM3418500 largest3407872; pool peak40952 frag_bp2, stack min6208/6304. Nessuna riga ERROR, warning noti; BENCH_DONE/reboot normale TE probe attivo/handshake17857ms. Singolo run/config, nessuna prova di causalità o consumo. Rispetto L6 circa16KiB SRAM recuperata a costo FPS modesto; pool2064KiB confermato, L8C sospeso. Non pubblicare fixture privata o binario replay.

**Gate finale:** utente autorizza CI completa dopo replay/strada. Verifica native (inclusi culling geometrico e pixel equivalence, test registrati), Android, ESP32 con profilo GRID senza fixture; IDF CI5.5.5 invariato. Aprire PR verso valhalla per avviare i tre job; nessuna modifica codice di produzione in questo aggiornamento. Valhalla invariato fino a tre success e consenso esplicito al merge; nessuna dichiarazione CI verde prima del risultato. Non rilanciare 2TE né altri esperimenti. Consumi non misurati; test BT OFF/ON separato, non bloccante. Ripristinare firmware normale dopo replay: moto-esp32 display-consolidated COM4.

### CI PR #82 — prima esecuzione e correzione test, 06/12/2026

Run [47662457283](https://github.com/thriller47/moto-gps-waveshare/actions/runs/47662457283), head a419f3d: Android/ESP32 success, Native build riuscita e 15/16 CTest superati. Entrambi nav_ui_render_tests e nav_ui_render_dirty_tests verdi (incluso culling/pixel equivalence). Unico fallimento phone_nav_bridge_tests.cpp:654, motion_frames == 40: aspettativa storica 25ms (40Hz), non più coerente con K3 16ms (62 slot completi in 1000ms). Corretto solo test: costante comune + assert esplicito 16ms, 62 frame, nome aggiornato, jitter +1ms ogni quarto sample nominale 8ms e verifica cumulativa a ogni campione per rilevare perdita fase anche quando periodo16 è multiplo di8. Mantenute verifiche heading/manovra/distanza/course stale. Nessuna modifica firmware, Android, BLE o geometria; nessuna modifica alle soglie di qualità. Nuova CI PR richiesta dal push; risultati da verificare prima del merge. Valhalla invariato.

### K1 — pacing 25 ms, 05/12/2026

Il renderer precedente misurava 25 ms dalla fine di render_pending e aggiornava il clock anche quando non avveniva un apply. K1 usa un clock di sola proprietà del render task: per moto in movimento o benchmark, attesa residua da inizio dell'ultimo aggiornamento riuscito; per idle 250 ms dalla fine come prima. Esito bool di render_pending: false se nessuna richiesta, fase benchmark terminata o lock non acquisito; conserva retry esistente. Aggiorna heading/timestamp solo su apply riuscito. Nessuna modifica a IMU 125 Hz, motion tick 25 ms, LVGL refresh 25 ms, percorso critico RenderNavigation, TE, qualità, DMA, frequenza, memoria o Android. Nessun recupero a raffica di slot persi. Aggiunti test policy e retry/empty request. Build/test non eseguiti. Confronto A/B sullo stesso replay privato Standard (stessi hash, partenza, buffer320, queue10, QSPI30, RGB565 AUTO, profiler OFF, TE OFF, Dual Core); prima valhalla poi display-pacing-k, solo a banco. Verificare BENCH_NAV/DISPLAY/CORE, FPS, lock/timeout, over34, RAM, completamento replay e reboot/BLE; no guida con fixture privata. K1 build e primo confronto A/B effettuati dall'utente, vedi risultati sotto. Rollback completo: valhalla. Nessuna CI o merge in questa fase.

### K1 — risultati A/B 05/12

Stesso replay Standard privato hash e53f4130ae8e1374574f57f95ae9e435241b9487561c6aa7eca14a0b44fc2747, source_start_ms 367106, 656/656 eventi, 120 s, buffer 320, queue10, QSPI30, TE OFF, Dual Core, RGB565_SWAPPED, profiler OFF. J ELF 6458e009d vs K1 e66284159 (associazione secondo ordine dei due log forniti): FPS 30,34→30,74 (+1,32%), display frames 3643→3691, NAV frames 3211→3717 e Hz 26,75→30,95 (+15,70%), render medio 29,854→29,577 ms, flush 1,528→1,550 ms/frame, DMA 2,464→2,438 ms/frame, over34 1063/3643→959/3691 (29,18%→25,98%), lock max 65,819→96,244 ms, zero lock timeout, SRAM min26 KiB, replay max late25 ms entrambi, BENCH_DONE e reboot/BLE. Una singola run per configurazione, aumento FPS modesto; non prova latenza end-to-end né strada. K1 conservato per K2.

### K2 — 20 ms, implementato 05/12

Cadenza nominale moving 50 Hz: costante comune kMovingMotionPeriodMs=20 usata da policy, gating fase on_imu_sample e vTaskDelayUntil del motion task. LV_DEF_REFR_PERIOD=20 solo ESP_PLATFORM (host/Web 25), sdkconfig e defaults 20, guardie compile-time in app_main per LVGL/Kconfig/motion e tick FreeRTOS 1000 Hz, log MOTION_CADENCE. Aggiornata verifica CI del valore (CI non lanciata). Test policy 20 ms aggiunti, conservati i test matematici 25 ms e idle250; non eseguiti. K1 clock e retry immutati. Nessun cambio campionamento IMU125Hz/dt reale, pause 250ms, TE timeout 25ms, protezioni, geometria, AA, bus, buffer, frequenze, formato RGB565, BLE o Android. Timer LVGL globale ESP32 include UI non di navigazione; verificare anche power/standby/radio, touch e carico. Replay usa stesso hash/segmento, bench a banco: confrontare K1 con K2, non percentuali over-budget riferite a soglie diverse (usare over34); controllare MOTION_CADENCE period_ms=20 lvgl_refresh_ms=20 tick_hz=1000 idle_ms=250 e DISPLAY_PHASE refresh_ms=20, BENCH_NAV/DISPLAY/CORE, RAM, lock, replay e reboot. K2 compilato e testato dall'utente, vedi risultati sotto. Nessun merge. Commit K1 disponibile per rollback; valhalla immutato.

### K2 — risultati A/B 05/12

ELF b74375521, IDF 5.5.6, MOTION_CADENCE=20/20/1000/250, DISPLAY_PHASE refresh_ms=20. Stesso replay Standard privato hash e53f4130ae8e1374574f57f95ae9e435241b9487561c6aa7eca14a0b44fc2747, source_start_ms 367106, hardware e profili invariati rispetto K1. BENCH_DISPLAY: 3718 frame in 120095 ms, 30,96 FPS (+0,72% vs K1), render 29,367/75,448 ms medio/max, DMA 2,397 ms/frame, flush 1,528 ms/frame, over34 970/3718 (26,09%). BENCH_NAV 3937 aggiornamenti in 120099 ms, 32,78 Hz (+5,91% vs K1), projection avg/max 2444/5647 us, lock max102,062 ms, apply max3268 us, timeout0. REPLAY_DONE 656/656, 120101 ms, max late39 ms (K1 25), late_over_100ms=0, max_batch3. SRAM min26 KiB, BENCH_DONE e reboot, handshake BLE a 17838 ms dopo reboot. Picchi su finestre da circa 5 s: 40,5 FPS e 49 Hz NAV. Guadagno concentrato in scene leggere; render medio resta circa29 ms. Una run per configurazione; lock max e ritardo replay peggiorati, non prova latenza end-to-end o assenza tearing. K2 conservato per prova K3, scelta finale dopo confronto.

### K3 — 16 ms, implementato 05/12

Solo cadenza nominale moving 62,5 Hz: kMovingMotionPeriodMs=16 (policy, gate fase IMU, motion task già condivisi), LV_DEF_REFR_PERIOD=16 solo ESP32, sdkconfig/defaults16, controllo CI16 e guardie esistenti di coerenza/tick1000. Test policy attualizzati e casi residui 16ms aggiunti, conservati 20/25/250. Nessun cambio al clock start-to-start K1, timeout/retry, campionamento IMU125Hz, pacing idle250ms, TE timeout25ms, geometria/AA, QSPI30, queue10, PSRAM320, RGB565_SWAPPED, BLE, Android o refresh LVGL host/Web25ms. Timer globale ESP32 include UI non di navigazione: verificare touch/standby/power/radio e carico prima della promozione. Stesso replay Standard a banco, stesso hash e segmento; verificare MOTION_CADENCE period_ms=16 lvgl_refresh_ms=16 tick_hz=1000 idle_ms=250 e DISPLAY_PHASE refresh_ms=16. Confrontare BENCH_DISPLAY/NAV/CORE, over34, lock max/timeout, latenza replay e SRAM; nessuna guida con replay privato. Se il beneficio non compensa contesa/carico, ripristinare K2 o K1 con commit di rollback, senza riscrivere cronologia. K3 compilato e testato dall'utente, risultati sotto; nessuna CI né merge. Valhalla invariato.

### K3 — risultati e scelta sperimentale 05/12

ELF f4a000a35, IDF5.5.6, MOTION_CADENCE=16/16/1000/250, DISPLAY_PHASE refresh_ms=16. Replay Standard hash e53f4130ae8e1374574f57f95ae9e435241b9487561c6aa7eca14a0b44fc2747, source_start_ms367106, profilo identico J/K1/K2, profiler OFF. BENCH_DISPLAY 3737 frame/120029ms, 31,13 FPS (+0,55% K2, +2,60% J), render29,257/75,236ms, DMA2,383ms/frame, flush1,531ms/frame, over34=946/3737 (25,31%). BENCH_NAV 4162/120056ms, 34,67 Hz (+5,77% K2, +29,61% J), projection avg/max2487/6117us, lock_max94654us, apply_max3114us, timeout0. REPLAY_DONE 656/656, 120031ms, max late16ms, late_over_100ms=0, max_batch3. SRAM min26KiB; BENCH_DONE/reboot/BLE handshake17896ms. Picchi finestra5s 41,2 FPS/60 Hz NAV. Non dimostrata minore latenza end-to-end né minor consumo; singola esecuzione per config, differenze FPS piccole. Utente approva passaggio L: K3 riferimento sperimentale, conservato sul ramo display-pacing-k, non ancora promosso. Restano strada, touch, standby, radio e consumi.

### L1 — profilazione raster a byte order invariato, 05/12

Nuovo ramo display-render-l da K3. Prima di ottimizzare, misurare DENSE con profiler OFF poi ON, identici K3/16ms/TE OFF/QSPI30/queue10/PSRAM320/Dual Core/RGB565_SWAPPED, stessa scena e fasi. Il vecchio RasterProfile forzava RGB565 nativo: confronto non valido con K3. L1 aggiunge hook esclusivamente al call site lv_draw_sw_blend_color_to_rgb565_swapped(fill_dsc) in LVGL 9.6 pin 80ca777e, verificati header e caller; native e swapped inoltrano esattamente il rispettivo originale (anche non campionato). Nessuna modifica algoritmi, LVGL submodule, qualità, geometria o protezioni DMA. Contatori rgb_calls totali, rgb_swapped_calls sottoinsieme; log per core BENCH_RASTER/BENCH_DISPATCH, campionamento ~1/8 e budget statico <=256B mantenuti. CMake verifica entrambi i formati e call sites; AUTO non esclude più RasterProfile, restano guardie reference blend/PSRAM320/QSPI30/queue10 e runtime TE OFF/dual core. FlushProfile separato. Launcher aggiornato per On esplicito, compatibilità vecchi branch; Auto funziona anche con launcher precedente. Uso a banco (non guidare): `moto-esp32 display-render-l COM4 -BenchScene Dense -BufferRows 320 -RasterProfile Off -FlushProfile Off -SwappedRGB565 Auto`, poi stessa riga RasterProfile On. In Android Diagnostica e replay GPS > Test rendering ESP32 > TE OFF > Benchmark automatico > Riavvia per ciascuna build. Verificare actual RGB565_SWAPPED, refresh16, fasi identiche, BENCH_DISPLAY/ROAD_WORK/NAV/CORE, BENCH_RASTER/DISPATCH solo ON, rgb_swapped_calls>0, no timeout, heap, BENCH_DONE/reboot/BLE. CCOUNT include preemption e overhead, metriche annidate non sommare, non misura blend immagini o tutti i pixel; misurare overhead rispetto OFF. Poi profilare anche Replay stesso hash se utile. L2 culling conservativo solo dopo evidenza, test pixel-equivalenza e nessuna perdita dettaglio. Build e benchmark L0/L1 riusciti dall'utente, risultati sotto. Rollback display-pacing-k; valhalla intatto.

### L0/L1 — risultati Dense 05/12

ELF OFF 6874135bc / ON b064f7c7d, profilo identico K3 (16ms, 30/10/320, TE OFF, RGB565_SWAPPED), dense-v1 20 strade/160 punti/route16, 6 fasi. FPS dinamici OFF→ON: 24,96→24,46; 24,61→24,09; 24,70→24,18; 28,89→28,28; 38,38→37,93; media aritmetica28,308→27,788 (-1,84%). Dense1x media24,757→24,243 (-2,07%). Fase2 OFF 493 frame/20036ms, render38,913ms, callback1139027us/493, geometry23587us/493, line_calls51109; ON 482/20007ms render39,764ms, line_calls49976. Fase2 L1: 59672 linee, 7528 sampled, 58476 diagonali; mask cycles202850345 / line cycles680686768=29,80%, rgb cycles157735598=23,17%, rgb_calls=rgb_swapped_calls=308851. Dispatcher 129376 search, 66324 empty, cycles101850381 (~0,88ms/frame a240MHz). Stima mask px ~168k/frame con fattore8, non pixel realmente modificati. Cicli annidati, overhead/preemption e core in parallelo; non sommare come tempo frame. CPU0/1 ~91/89%, swdraw0/1~83/52%, dispatcher36%. SRAM min26KiB entrambi, differenza heap boot224B, lock max73,991→93,206ms, zero timeout, BENCH_DONE/reboot. Profiler validato, disabilitarlo per A/B prestazionale. Una run per configurazione, niente promessa di guadagno.

### L2 — culling circolare conservativo, implementato 05/12

Opzione MOTO_ESP_ROUND_ROAD_CULL OFF default, launcher RoundRoadCull Off/On esplicito (reinstallare comandi dopo pull). Solo segmenti strade grigie già accettati dal culling rettangolare; reference e cache. Coordinate assolute 466x466, centro232,5, raggio protetto240px (233 nominale +7), ulteriore width+4 per stroke/AA/caps, distanza segmento-centro con test estremi/proiezione/cross², nessuna sqrt/divisione, slack relativo0,001, coordinate anomale/nonfinite fail open. Scarta l'intero segmento, non lo accorcia; preserva round_start come nel precedente percorso rettangolare, RDP/ordine/classi/dirty/route verde/AA/banding/DMA invariati. Web OFF, native toggle solo test. Log LVGL_ROUND_ROAD_CULL e round_culls nei ROAD_WORK. Test geometrici, 10000 casi confronto double e frame LVGL OFF/ON per cache/reference: pixel nel disco protetto240 identici, differenze ammesse solo fuori, contatore >0 e ritorno OFF identico; aggiunti non eseguiti. Raggio fisico assunto centrato, margine ampio; confermare visivamente su dispositivo. A/B DENSE identico a L0, RasterProfile Off, FlushProfile Off, SwappedRGB565 Auto, BufferRows320; RoundRoadCull On, poi Off se serve nuovo riferimento. Log round_culls>0 nelle fasi dinamiche, FPS/line_calls normalizzate/frame, callback, lock/heap, over34, BENCH_DONE/reboot/BLE. Nessun test su strada con scena sintetica. Se beneficio trascurabile, disattivare/rimuovere; poi replay stesso hash e collaudo visivo prima di promozione. Nessun CI/build eseguito dall'assistente, K3 e valhalla immutati.

### L2 — risultati Dense 05/12

ELF 3bd7eadf6, culling ON, profiler OFF, RGB565_SWAPPED, K3 invariato. FPS dinamici L0→L2 24,96→24,94; 24,61→24,59; 24,70→24,69; 28,89→29,72; 38,38→38,74. Media aritmetica28,308→28,536 (+0,81%); 1x invariato. round_culls per fase 0/0/0/0/3083/2406, totale5489; 2x5,17 e 4x3,10/frame. Fase4 596 frame/20051ms, render31,982ms, over34 243/596, NAV29,69; fase5 775/20006ms render23,787ms, over34 1/775, NAV45,20. Zero lock/TE timeout, lock max88,751ms, SRAM min26KiB, BENCH_DONE/reboot/BLE handshake27782ms. L2 resta opt-in, test pixel e strada pendenti; disattivato per L3.

### L3 — wide masked RGB565_SWAPPED, implementato 05/12

Isolato hook ufficiale LV_DRAW_SW_COLOR_BLEND_TO_RGB565_SWAPPED_WITH_MASK nel TU LVGL 9.6 pin80ca777e, niente modifica vendor/submodule o altri blend. MOTO_ESP_SWAPPED_MASK16 OFF default, launcher SwappedMask16 Off/On esplicito, reinstallare launcher. Solo fill con mask e opa>=LV_OPA_MAX, width>=32 e stride/allineamento validi; narrow, immagini, no mask, mask+opacity e casi non supportati tornano al riferimento. Gruppi 16 mask pixel: tutti zero saltati senza dest read/write, tutti255 store 32bit allineati (head/tail), mixed4 e pixel con esatte macro LVGL (swap, PREPARE/MIX). No PIE/SIMD, LUT, approssimazione o modifiche AA. Autotest boot prima display register, 13 widths x8 offsets x2 pads x9 patterns=1872 casi, buffer PSRAM statici2560B, confronto intero buffer inclusi canary con upstream hook OFF, verifica eligibility diretta e ripristino PRNG per chiamata upstream hook ON; fallimento lascia OFF. Log LVGL_SWAPPED_MASK16 selftest=PASS cases=1872 mode=wide_mask16 o FAIL reference. CMake guarda call site, formato e incompatibilità native fast, profiler, L2, dual core OFF. Test L3 Dense OFF→ON stesso profilo K3, RoundRoadCull Off, Raster/Flush Off, SwappedRGB565 On, BufferRows320. Misurare fps per fase, render, line_calls/frame, CPU/lock/heap; nessun beneficio garantito, in particolare LVGL già ottimizza gruppi4 e vecchio PIE native aveva regressione. Boot PASS verifica equivalenza del kernel nei casi testati, non prova frame interi o hit rate reale. Se negativo mantenere OFF. Build/autotest/CI non eseguiti; K3 e valhalla intatti.

### L3 — risultati Dense 05/12

ELF a9563696d, mask16 ON, RoundRoadCull OFF, profiler OFF, RGB565_SWAPPED, K3 invariato. Boot selftest PASS 1872/1872 prima e dopo reboot, costo237ms. FPS dinamici L0→L3: 24,96→24,38; 24,61→24,01; 24,70→24,09; 28,89→28,19; 38,38→37,86. Media aritmetica28,308→27,706 (-2,13%); fase2 render38,913→39,951ms, line_calls/frame103,67→103,79. CPU0/1 91/89%, SRAM min26KiB, lock max130,198ms fase statica, zero timeout, BENCH_DONE/reboot/BLE handshake27421ms. Regressione coerente tutte le fasi; una run per config, nessuna misura isolata del costo hook. L3 non promosso, OFF; sorgente conservato solo per riproducibilità. L2 resta opt-in e OFF per L4.

### L4A — IRAM selettiva fill SWAPPED originale, implementato 05/12

MOTO_ESP_IRAM_SWAPPED_FILL OFF default, launcher IramBlend Off/On esplicito, reinstallare launcher. IDF5.5.6 schema noflash_text in components/esp_system/app.lf, linker fragment main/moto_iram_swapped_fill.lf mappa liblvgl.a, lv_draw_sw_blend_to_rgb565_swapped:lv_draw_sw_blend_color_to_rgb565_swapped; solo text/literal di un simbolo, non intera TU, image blend, line renderer, dispatcher, global FAST_MEM o modifiche vendor. Verificato sorgente LVGL9.6 pin80ca777e e schema IDF, non ancora compilato/linkato. Guardie per originale swapped, maschere IRAM già ON, parallel draw, L2/L3/profiler/native fast OFF e profilo J. Check runtime esp_ptr_in_iram su fill e image, log LVGL_IRAM_SWAPPED_FILL requested=IRAM actual=IRAM image=mapped (OFF reference/mapped/mapped); mismatch interrompe init per non misurare configurazione errata. Non rende le funzioni ISR/cache-off safe. A/B Dense OFF→ON, K3 16ms, TE OFF, QSPI30/10/PSRAM320, SwappedRGB565 On, RoundRoadCull/SwappedMask16/Raster/Flush Off. Launcher esegue idf.py size dopo build se IramBlend esplicito, conservare output entrambi; controllare map con simbolo e sezioni, memoria interna statica, heap boot e min26KiB, DMA largest, lock/timeouts, FPS/over34, reboot/BLE; rollback OFF se margine heap peggiora sensibilmente, errori init/link/BLE o beneficio trascurabile. L4B linee solo dopo A/B, non combinare con L4A prima di misurare. Build/CI/test non eseguiti; K3 e valhalla intatti.

### L4A — risultati A/B 05/12

OFF ELF ec2834e0e / ON f8e5af923, IDF5.5.6. Log reference/mapped/image=mapped → IRAM/IRAM/image=mapped; stesso dense-v1, K3 16ms, TE OFF, RGB565_SWAPPED, QSPI30/10/PSRAM320, L2/L3/profiler OFF. FPS OFF→ON fasi dinamiche 24,92→25,31; 24,57→24,94; 24,65→25,02; 28,88→29,40; 38,34→38,68. Media aritmetica28,272→28,670 (+1,41%); baseline L0 28,308, differenza OFF−0,13%. Render avg us 38376→37747; 38963→38334; 38861→38239; 32970→32335; 24214→23836. Fase2 492→500 frame, line_calls/frame 51035/492→51855/500, NAV24,56→24,89Hz. Fase4 over34 323/579→262/590 (55,79→44,41%); NAV28,83→29,27Hz. Fase5 NAV43,04→44,89Hz. Lock max80,737→99,313ms, timeout0, BENCH_DONE/reboot entrambi. OFF handshake27781ms, ON connected/MTU/TX notify OK ma log termina prima handshake ready. Size DIRAM218255→220307B (+2052), text143403→145455B, flash code1414128→1411936B (−2192), data/bss/vectors invariati, remain123505→121453. Heap app_main168043→165995B, regime101211→99163B, minimo26→24KiB, DMA largest dopo init47104 invariato. Candidato con riserva: piccolo guadagno sistematico, costo memoria misurato, una run per configurazione, strada/radio/touch/standby e BLE completo da verificare. L4A OFF per L4B.

### L4B — IRAM selettiva linee diagonali, implementato 05/12

MOTO_ESP_IRAM_LINE_SKEW OFF default, launcher IramLine Off/On esplicito, reinstallare launcher. Linker fragment main/moto_iram_line_skew.lf mappa liblvgl.a, lv_draw_sw_line:draw_line_skew (noflash_text). LVGL9.6 pin80ca777e: static draw_line_skew, nessuna modifica sorgenti/vendor, inlining, AA, funzioni orizzontali/verticali, blending, dati o dispatcher. L1 ~98% linee diagonali campionate, non 98% costo frame. K3/maschere IRAM invariate; vietati L4A/L2/L3/profiler/native fast ON, richiesti parallel draw/SwappedRGB565 profilo J. Check CMake firma sorgente; static symbol non accessibile da board: log LVGL_IRAM_LINE_SKEW requested=IRAM verification=external_ELF non prova placement. Launcher con IramLine esplicito esegue check_esp_iram_line.py (pyelftools ambiente IDF) sul file build/moto_gps_esp32.elf non stripped, richiede esattamente draw_line_skew e lv_draw_sw_line, verifica skew in .iram0.text ON/.flash.text OFF, caller e simboli hor/ver eventualmente presenti in .flash.text; clone/assenza/mismatch/skew inline bloccano flash, nessuna modifica forzata compiler. Se fallisce, conservare OFF e ispezionare ELF/map senza estendere mapping a intera TU. Log LVGL_IRAM_LINE_ELF symbol/section/size/address e verification=PASS, poi idf.py size. Verifica build prima flash via launcher, non runtime; non cache-off safe. A/B Dense IramBlend Off, IramLine Off→On, SwappedRGB565 On, RoundRoadCull/SwappedMask16/Raster/Flush Off, QSPI30/10/320, TE OFF; raccogliere size e log entrambi, controllare margine heap (baseline min26KiB), lock, over34, FPS, BLE handshake completo, reboot. L4B autonomo, combinazione solo dopo esito positivo e autorizzazione. Build/link/verifica ELF/CI non eseguiti. K3 e valhalla intatti.

### L4B — correzione dopo build 05/12

Commit iniziale 5616e19: build riuscita, flash bloccato correttamente dal controllo ELF (expected one exact draw_line_skew, got []). MAP fornito: .literal.lv_draw_sw_line a 0x4204be84 size0x8 (0xd4 prima relaxing); .text.lv_draw_sw_line a 0x420798fc size0x6ca (1738B, 0x726 prima relaxing); nessuna sezione separata skew/hor/ver nei risultati della ricerca. Coerente con inlining dei tre helper nel simbolo pubblico; non forzare noinline. Mapping corretto sul singolo lv_draw_sw_line (noflash_text), include quindi anche orizzontali/verticali e cap già inlined, non intera TU o funzioni chiamate separatamente; wcorr/rodata non spostati intenzionalmente. Mantiene chiave MOTO_ESP_IRAM_LINE_SKEW e parametro IramLine per compatibilità. Checker ELF richiede simbolo esatto pubblico in .iram0.text ON/.flash.text OFF, rifiuta helper separati o clone e verifica size>0; boot esp_ptr_in_iram, LVGL_IRAM_LINE requested=IRAM actual=IRAM symbol=lv_draw_sw_line, mismatch interrompe init. Nuovo test stesso comando IramBlend Off IramLine On; controllare size e benchmark, nessuna combinazione. 1738B è dimensione precedente del simbolo, non costo statico finale. Build/link della correzione, CI e test non eseguiti. K3 e valhalla intatti.

### L4B — risultati Dense 05/12

ELF 47ad3e435, boot/reboot LVGL_IRAM_LINE requested=IRAM actual=IRAM symbol=lv_draw_sw_line, swapped fill mapped, maschere IRAM, K3 16ms/TE OFF/QSPI30/10/320, L2/L3/profiler OFF, Tile1. FPS dinamici baseline L4A OFF→L4B 24,92→25,04; 24,57→24,66; 24,65→24,77; 28,88→29,00; 38,34→38,41. Media aritmetica28,272→28,376 (+0,37%); render us38179/38810/38617/32794/24113, fase2 risparmio153us vs OFF (L4A629us), 494 frame/20030ms, line_calls51221; NAV24,62Hz. Fase4 over34 306/582, NAV28,95; fase5 NAV43,87. Lock max76596us, zero timeout, BENCH_DONE/reboot/handshake27602ms. DIRAM220131B (+1876 rispetto precedente OFF, include correzione), text145279B, flash code1412440B; heap boot166251, regime99419B (−1792 vs OFF), min24KiB, DMA largest47104 invariato. Costo statico non isolato con stesso commit OFF; una run, beneficio marginale. L4B non promosso, OFF; salta L4C per margine SRAM, L4A candidato. Utente autorizza L5.

### L5A — partizionamento LVGL Tile1/Tile2, implementato 05/12

Prima prova di bilanciamento: usare opzione preesistente MOTO_ESP_LVGL_DRAW_TILES (default1), ora launcher DrawTiles 1/2, esplicito default1 a ogni build per evitare cache persistente; reinstallare launcher. LVGL9.6 pin80ca777e src/core/lv_refr.c calcola tile_count in base a area_buf_size e ideal_tile_size=buffer_size/max_tile_count; con Tile2 crea layer orizzontali disgiunti che condividono draw_buf, possono rendere disponibili task indipendenti ma duplicare callback e aumentare task/allocazioni. Tile2 è parametro massimo/configurazione, non garantisce due layer per ogni rettangolo. Nessuna modifica scheduler/vendor, AA, geometria, DMA, dirty4x4, band32/64/96, priorità worker0/1=2/3, producer CPU0 prio2, dispatcher CPU1, stack, timer16ms, maschere IRAM. CMake richiede riferimento swapped/parallel e L2/L3/L4/profiler/native fast OFF per Tile2; boot verifica get_tile_cnt e due workers. L5A A/B stessa build DENSE DrawTiles 1→2, SwappedRGB565 On, BufferRows320/QSPI30/queue10, RoundRoadCull/SwappedMask16/IramBlend/IramLine/Raster/Flush Off. TE OFF/Benchmark automatico/Riavvia a banco. Verificare LVGL_DRAW_TILES previous=2 active=1/2 software_workers=2; BENCH_DISPLAY/NAV/CORE, LVGL_DRAW_CORES, ROAD_WORK draw/line_calls/band_calls/callback_us normalizzati per frame, over34, lock e timeout, heap/largest DMA, reboot/handshake. Non confondere parità worker con miglioramento: CPU1 include dispatcher. Se Tile2 peggiora, rollback DrawTiles1, poi L5B valutare producer affinity o priorità solo su evidenza, senza sommare esperimenti. Nessuna promessa di guadagno, nessuna build/CI eseguita, valhalla e K3 invariati.

### L5A — risultati A/B 05/12

ELF Tile1 5b2b60517 / Tile2 3ac9bf201, boot/reboot active=1/2, due worker, stesso K3 16ms/TE OFF/QSPI30/10/PSRAM320/RGB565_SWAPPED, L2/L3/L4/profiler OFF. FPS dinamici Tile1→Tile2 24,98→24,80; 24,62→24,48; 24,71→24,55; 28,96→28,85; 38,36→38,42. Media aritmetica28,326→28,220 (−0,37%). Fase2 493→491 frame, render38892→39139us, draw494→982, line_calls51183→57469 (103,82→117,04/frame), callback1140361→1411389us (2,313→2,875ms/frame), band0. CPU0/1 circa91/89→90/96, swdraw0/1 83/52→82/55-56, dispatcher37→41%; maggiore occupazione non implica maggiore produttività. Fase4 line_calls40068/580→46430/578, fase5 25720/768→30530/770, NAV43,67→42,33Hz. Heap boot168043, regime101355, min26KiB, DMA largest47104 invariati; lock max80325→79226us, zero timeout, BENCH_DONE/reboot. Una run per config, differenza FPS marginale, duplicazione callback/lavoro documentata. Tile1 confermato, Tile2 OFF. L5B autorizzato.

### L5B — affinità producer NAV, implementato 05/12

MOTO_ESP_NAV_PRODUCER_CORE cache 0/1 default0, launcher NavCore 0/1 esplicito anche se omesso, reinstallare launcher. Solo PhoneNavBridge::start_renderer: profilo dual-core pin CPU0→CPU1, entrambi i percorsi xTaskCreatePinnedToCore(WithCaps), stack8KiB PSRAM (fallback interno invariato), prio2, handle publication/notify identici. Profili non dual-core restano tskNO_AFFINITY. Log NAV_RENDER_AFFINITY requested_core=1 dual_core=1 priority=2 e NAV_RENDER_STARTED actual_core=1 priority=2 (una volta a task entry, non hot loop); anche al reboot normale dual-core. Non cambiano swdraw0 CPU0 prio2, swdraw1 CPU1 prio3, dispatcher CPU1, IMU, BLE, lock, pacing16ms, geometria o AA. CMake e launcher isolano Tile1, originale swapped, L2/L3/L4/profiler OFF e parallel draw. A/B Dense NavCore0→1, DrawTiles1, SwappedRGB565 On, BufferRows320/QSPI30/queue10, TE OFF. Raccogliere BENCH_DISPLAY/NAV/CORE, LVGL_DRAW_CORES, NAV_RENDER_STARTED, lock max/timeouts, callback/frame, SRAM/stack e handshake post reboot. Priorità invariata: rischio ritardo producer sotto dispatcher e worker sul CPU1, non dedurre vantaggio dal solo FPS; NAV Hz/lock e replay reale essenziali prima di promozione. BENCH sintetico senza radio attiva non prova latenza BLE in navigazione. Rollback NavCore0 esplicito o default. Build/CI non eseguite, valhalla e K3 invariati.

### L5B — risultati Dense 05/12

ELF30c1a66ba, NAV_RENDER_AFFINITY requested_core=1 dual_core=1 priority=2, NAV_RENDER_STARTED actual_core=1 priority=2 anche al reboot. Tile1, K3 16ms/TE OFF/QSPI30/10/PSRAM320/RGB565_SWAPPED, L2/L3/L4/profiler OFF. FPS dinamici Tile1 L5A→L5B 24,98→24,86; 24,62→24,50; 24,71→24,59; 28,96→28,80; 38,36→38,38. Media28,326→28,226 (−0,35%); render us38533/39142/38991/33117/23951. NAV projection_avg us1639→7802;1620→7913;1621→7855;1622→6258;1860→4504. Fase2 apply max1061→9714us, NAV24,57→24,34Hz; fase4 28,97→28,51; fase5 43,67→39,75Hz. Lock max80325→122616us (+52,65%), zero lock/TE timeout; CPU0/1 circa91/89→87/93, worker83/52→83/51-52, dispatcher36-37. Tempi wall-clock includono preemption, non prova aumento costo aritmetico. Heap boot168043, regime101211 vs101355, min26KiB, DMA largest47104, BENCH_DONE/reboot/handshake ready27750ms. Una run per config, FPS differenza piccola ma forte regressione NAV; L5B scartato, NavCore0. Utente autorizza ultimo esperimento priorità L5C.

### L5C — priorità worker CPU0, implementato 05/12

Riusa MOTO_ESP_DRAW0_FAIR_PRIORITY del preesistente shim LVGL FreeRTOS: ON (default) cap worker0 a prio NAV2 se upstream maggiore; OFF restituisce priorità originale upstream (3 osservata), non forza aumento se upstream cambia. Option anticipata prima project() per disponibilità a main CMake anche da cache vuota. Nessuna modifica shim/scheduler/lifecycle/stack/affinità: swdraw0 CPU0 prio2→3, swdraw1 CPU1 prio3, producer CPU0 prio2, dispatcher CPU1. Launcher Draw0Priority 2/3 (mappa ON/OFF), default2 esplicito reset cache e ripristina ON anche su vecchio ramo con opzione; reinstallare launcher. Guardie CMake/launcher Tile1, NavCore0, parallel/swapped originale, L2/L3/L4/profiler/native fast OFF. Dense A/B Draw0Priority2→3, SwappedRGB565 On, BufferRows320/QSPI30/queue10, TE OFF. Boot atteso LVGL_DRAW_WORKER name=swdraw0 core=0 stack_internal_bytes=8192 prio=3 requested_prio=3, swdraw1 invariato; NAV_RENDER_STARTED actual_core=0 priority=2. Verificare anche reboot normale/handshake, NAV Hz/projection/lock/apply, eventuale starvation e timeout, heap/stack, oltre FPS. Rischio preemption del producer simile a L5B; evitare di promuovere solo per FPS. Benchmark sintetico a banco con BLE advertising sospeso, non dimostra latenza BLE reale. Ripristino Draw0Priority2. Ultima prova bilanciamento; dopo esito valutare consolidamento candidati K3+L2+L4A e replay, senza cumulare automaticamente guadagni né modificare valhalla. Build/CI non eseguite.

### L5C — risultati Dense 05/12

ELF d22225b8d, entrambi worker prio3, NAV CPU0 prio2 confermati anche dopo reboot; Tile1, K3 16ms/TE OFF/QSPI30/10/PSRAM320/RGB565_SWAPPED, L2/L3/L4/profiler OFF. FPS dinamici Tile1 L5A→L5C 24,98→25,10; 24,62→24,76; 24,71→24,83; 28,96→29,05; 38,36→38,62. Media aritmetica28,326→28,472 (+0,52%). Render avg us38024/38675/38546/32761/23689; phase2 497 frame, 51510 line_calls (~103,64/frame). NAV projection_avg us1639→4612;1620→4750;1621→5409;1622→6518;1860→7694 (4,14x in tornante). Lock max80325→75012us, NAV24,57→24,72Hz fase2, 28,97→28,88 fase4, 43,67→43,55 fase5; timeout0. Heap boot168043, regime101211, min26KiB, DMA largest47104, BENCH_DONE/reboot/handshake ready27632ms. Una run per config, aumento FPS marginale rispetto alla regressione latenza proiezione wall-clock (include preemption); L5C scartato, priorità worker0/1 2/3 e NAV CPU0 prio2 confermate. L5 chiuso. Utente autorizza consolidamento sperimentale e test.

### L6 — combinazione candidati K3 + L2 + L4A, 05/12

Consolidamento di prova sul branch display-render-l, non promozione stable. Abilitata esclusivamente la combinazione RoundRoadCull On + IramBlend On nel precedente guard CMake/launcher; nessun cambiamento kernel, culling, linker fragment o scheduler. I flag restano OFF per default per confronto e rollback, scelta esplicita nella build L6. Rimangono obbligatori RGB565_SWAPPED originale, parallel draw, maschere IRAM, PSRAM320/QSPI30/queue10, Tile1, NavCore0, Draw0Priority2, L3/L4B/Raster/Flush/native fast OFF (guardie preesistenti). Launcher verifica supporto del ramo e stampa L6; CMake stampa combinazione, boot conferma LVGL_ROUND_ROAD_CULL mode=on e LVGL_IRAM_SWAPPED_FILL requested=IRAM actual=IRAM image=mapped (più Tile1/worker2/3/NAV0). Reinstallazione launcher prudenziale. Dense prima, confrontare con L5A Tile1 28,326 FPS, L2/L4A individuali, NAV/lock/over34/round_culls/line_calls/frame, size e heap minimo (L4A24KiB vs OFF26), largest DMA47104; nessuna somma dei guadagni assunta. Poi Replay Standard identico hash e53f4130ae8e1374574f57f95ae9e435241b9487561c6aa7eca14a0b44fc2747, source_start_ms367106, duration120000, events656/snapshots507/routes116/scenes33, contro K3 31,13 FPS/34,67 Hz NAV, render29,257ms, over34 946/3737, lock max94,654ms/0 timeout, max late16ms. Stessa fixture originale, controllare hash/eventi e non usare un diverso percorso. Benchmark a banco (BLE advertising sospeso), controlli post reboot BLE, visivi/pixel culling L2 (test native ancora non eseguiti), strada/standby/power prima di stabile. Rollback entrambi OFF; test separati se regressione. Build/CI non eseguite, nessun merge, valhalla e K3 intatti.

### L6 — risultati Dense e replay 05/12

Dense ELF22b1bd2d6, L6 confermato boot/reboot (culling ON, fill IRAM, line/image mapped, maschere IRAM, Tile1, worker0/1 2/3, NAV CPU0 prio2, 16ms/TE OFF). FPS dinamici25,30/24,93/25,03/30,26/38,98, media28,900 (+2,03% vs L5A Tile1 28,326). Render avg us37784/38388/38245/31404/23487; rotonda 221/606 over34 (36,47%, L0 317/578=54,84%), round_culls3132+2423=5555, NAV fase2 24,93Hz projection1645us, fase4 30,15Hz, fase5 46,53Hz, lock max82214us. SRAM min24KiB, boot165995B, regime99163B, DMA largest47104; timeout0, BENCH_DONE/reboot/handshake27692ms. Replay ELF7b828de93, stesso hash e53f4130ae8e1374574f57f95ae9e435241b9487561c6aa7eca14a0b44fc2747, source_start367106, 120000ms, 656 eventi/507 snapshots/116 routes/33 scenes. 3789 frame/120005ms=31,57FPS (K3 31,13, +1,41%), render28766/75319us, dma2345us, flush1,97/frame e1519us/frame, over34 887/3789=23,41% (K3 946/3737=25,31%), round_culls3311, line_calls220891, callback4067508us. NAV4226/120033ms=35,21Hz (+1,56%), projection2472/6235us, lock96409us (+1,85%), apply3101us, timeout0; actual replay120007ms, 656/656, maxlate16ms, late>100ms0, maxbatch3. Heap boot165995, regime99163, min24KiB, PSRAM3485380B, largest DMA47104; BENCH_DONE/reboot/handshake17806ms. L6 candidato confermato a banco, guadagno F→L6 +15,73%, una run per configurazione, test visivo/native culling, strada, standby, consumi e CI pendenti. Nessuna promozione stable.

### L7A — compiler LVGL O3, implementato 05/12

Utente ha verificato sdkconfig CONFIG_COMPILER_OPTIMIZATION_PERF=y, ASSERTIONS_ENABLE=y, ASSERTION_LEVEL=2, compile_commands: line/mask/swapped blend/moto_nav_ui tutti -O2. Nuovo cache MOTO_ESP_LVGL_OPT O2/O3 default O2 (eredita IDF, non forza flag globali), launcher LvglOpt O2/O3 con reset cache e reinstallazione. Target PRIVATE COMPILE_LANGUAGE C,CXX -O3 esclusivamente componente LVGL dopo project(); niente fast-math, LTO, asserzioni/allocator/algoritmi/renderer NAV cambiati. Guardie richiedono L6 (culling+fill IRAM, maschere IRAM, parallel, original swapped, pool16KiB, Tile1/NavCore0/fair priority, altri esperimenti OFF) e IDF Performance/assertions. Checker prima build e dopo build: ultima -O per tutte TU C/C++ LVGL, nessun -O3/-Ofast fuori LVGL, quattro TU esatte (NAV -O2), rifiuta flag unsafe math nelle TU controllate; ELF simboli esatti e cloni con sezione prevista, mask_apply e swapped fill IRAM, image/line mapped, size>0; non impone vecchia ipotesi inlining L4B. Boot check placement preesistenti invariati. idf.py size prima flash. A/B Dense L6 LvglOpt O2→O3, stessi flag e TE OFF; raccogliere size e log, heap/stack, NAV/lock, over34, visual, replay identico L6 solo se promettente. Rollback O2. Nessuna build/CI eseguita, valhalla/K3 invariati. L7B eventuale solo dopo dati.

### L7A — risultati Dense 05/12

ELF e37f6b1f0, profilo L6 confermato a boot/reboot, O3 riferito dall'utente (output checker non allegato). FPS dinamici L6 O2→L7A O3 25,30→25,48; 24,93→25,10; 25,03→25,19; 30,26→30,43; 38,98→39,03, media28,900→29,046 (+0,51%). Render avg us37516/38140/37963/31185/23407, fase2 483/503 over34, NAV25,08Hz projection1653us. Heap boot165483, regime98651B (−512 vs L6), min24KiB (23 dopo reboot normale), DMA largest47104. Un errore adapter lock alla transizione fase4→5, contatori BENCH_NAV timeout0; non attribuire automaticamente al renderer. BENCH_DONE/reboot/handshake27706ms. Size DIRAM220799, text145947, flash code1482488, image2198907B; L4A O2 (revisione diversa) DIRAM220307/text145455/flash1411936, quindi confronto non isolato; size L6 O2 mancante. Una run per config, incremento marginale, O2 riferimento e O3 resta opt-in, niente replay O3 o promozione.

### L8A — diagnostica memoria LVGL, implementato 05/12

Nessuna modifica allocator, pool, Kconfig, launcher, vendor o rendering. In board_port_benchmark_phase (caller possiede lock LVGL, verificati call site Dense/Replay e drain draw tasks in lv_refr.c del pin80ca777e), solo auto_bench, campione iniziale e a ogni fine fase, dopo cattura elapsed precedente e prima reset timing successivo. lv_mem_monitor_core non prende mutex proprio: non campionare durante draw o da task arbitrario. BENCH_MEMORY phase=-1 next=0 iniziale, poi phase0..5 per Dense (0 solo Replay), total/free/largest/free_cnt/used_cnt/max_used (picco cumulativo)/used_pct/frag_pct upstream intero/frag_bp calcolato (10000*(free-largest)/free, 100bp=1%)/sample_us (letture, escluso log). BENCH_HEAP stessi confini: free/largest/min/free_blocks per internal8bit, internal DMA e PSRAM8bit; capability sovrapposte, non sommare; min cumulativi IDF, non min per fase. Misure istantanee a confini, non rilevano frammentazione transitoria durante raster; total TLSF può variare per overhead blocchi, due pool contribuiscono a frag. Nessun task, allocation intenzionale o misura per frame, nessun log in navigazione normale. Logging e letture ai confini possono alterare leggermente timing NAV/replay; non usare L8A per attribuire piccoli guadagni FPS. Test Dense L6 O2: moto-esp32 display-render-l COM4 -BenchScene Dense -BufferRows 320 -RasterProfile Off -FlushProfile Off -SwappedRGB565 On -RoundRoadCull On -IramBlend On -LvglOpt O2; TE OFF/Benchmark automatico/Riavvia a banco. Verificare 7 campioni, coerenza free>=largest, frag_bp, durata sample, heap e BLE/lock. Se serve durata lunga o transizioni reali, stesso replay Standard L6 con campioni iniziale/finale. Build/CI non eseguite, nessun merge. L8B solo dopo dati.

### L8A — risultati Dense 05/12

ELF e6becde8e, L6 O2, sette campioni. Pool iniziale benchmark total2109988/free2095080/largest2094704, finale total2109992/free2095076/largest2094648, free_cnt22→21, used_cnt330 invariato, frag_bp1→2 (0,01→0,02%, arrotondato per difetto; upstream frag_pct1). Max_used cumulativo19476/38516/39000/42280/42280/42280/42280B (41,29KiB, ~2% capacità), non comprende buffer display o altri heap. Tutti campioni IDF identici internal99163/largest47104/min25088, DMA91431/largest47104/min17356, PSRAM3583032/largest3538944/min3583032. Sample227–258us. FPS dinamici25,34/24,95/25,06/30,29/38,95 media28,918 vs L6 28,900; timeout0, BENCH_DONE/reboot/handshake5280ms. Size DIRAM220307/text145455/flash1412892/image2129251B. Nessuna frammentazione significativa osservata ai confini; non prova assenza di picchi transitori o capacità sufficiente per altre UI. L8B autorizzato.

### L8B — pool unico PSRAM, implementato 05/12

Opt-in MOTO_ESP_LVGL_SINGLE_PSRAM OFF default, launcher LvglPool Split/Psram, reinstallare launcher. Stessa capacità nominale 2064KiB; config ESP-only LV_MEM_SIZE=2064KiB, LV_MEM_ADR=0, LV_MEM_POOL_ALLOC hook ufficiale LVGL 9.6 pin80ca777e, macro expansion assente solo ON. Board riserva heap SPIRAM|8BIT prima adapter init, controlla estremi PSRAM, hook C linkage restituisce una sola volta il blocco preallocato (upstream non gestisce NULL), errore allocazione prima init, richiesta imprevista abort; durata intero boot, niente free dopo consegna, retry init richiede reboot. Verifica hook e probe lv_malloc/free 32B in PSRAM prima display. Non aggiunge secondo pool ON; Split identico salvo log. Log LVGL_POOL mode=single_psram bytes=2113536 allocation_probe=PSRAM; stage initial_pool e combined_pool devono avere stessa capacità ON. Config globale ESP quindi anche boot radio usa pool unico (non ancora testato); host/WASM invariati. TLSF metadata e piccole allocazioni passano in PSRAM, possibile regressione FPS. Guardie L6 O2, Tile1/NavCore0/prio2/3/maschere IRAM, altri esperimenti OFF, buffer320/queue10/clock30 via swapped guard. Dense stesso comando L8A aggiungendo -LvglPool Psram, confronto con L8A, idf.py size via LvglOpt O2 esplicito, sette BENCH_MEMORY/HEAP, boot/handshake, colori, lock/timeout, margine SRAM, eventuale replay e radio/standby prima promozione. Rollback -LvglPool Split (anche default reset cache). Non ridurre capacità o cambiare allocator in L8B. Nessuna build/CI/merge.

### L8B — risultati Dense 05/12

ELF ea65b5242, single_psram2113536 probe PSRAM confermato boot/reboot, initial/combined total2111364 identici. Size DIRAM203931 (−16376), bss13600 (−16376), IRAM145455 invariata, flash1412944, image2129415. Heap boot182371, regime115539, min41464 (+16376 su L8A); DMA107807/min33732 (+94,35% sul minimo), largest47104 invariato a regime; PSRAM3517384 (−65648, causa della differenza oltre 16KiB non verificata), largest3473408. Tutti sette campioni stabili; max_used42756B, final free2095100/largest2094672/frag_bp2/used_cnt329/free_cnt21; sample298–408us. FPS dinamici25,09/24,73/24,82/29,99/38,89 media28,704 vs L8A28,918 (−0,74%); render us38072/38691/38551/31629/23576; NAV fase2 24,62Hz, fase5 45,43Hz, lock max119223us (L8A78328), timeout0, BENCH_DONE/reboot/handshake27812ms. Candidato, non promosso; replay 30, radio, standby, visual e strada pendenti. Utente autorizza retest QSPI40 a banco per margine DMA recuperato.

### L8D — retest QSPI40 con L8B, implementato 05/12

Riusa QspiMHz40 e LvglPool Psram esistenti, solo eccezione stretta guardia swapped (ON esplicito, L8B guard L6 O2, PSRAM320/queue10, altri esperimenti OFF). MOTO_ESP_L8D_QSPI40 privato main; clock richiesto40 solo token automatico TE OFF/dual core/profile30, al normale reboot e altri profili 30; nessuna modifica token/BLE, formato, DMA direct/cache, buffer, timing o panel driver. Log L8D_QSPI40 active=1 requested_mhz=40 e LCD_QSPI requested_mhz=40 profile_mhz=30 override=40; dopo reboot active=0 requested_mhz=30 (override indica compile-time, non clock effettivo). Clock fisico non misurato. Precedenti 40/60 instabili; più heap non prova causa DMA. Solo a banco, interrompere se artefatti, errori SPI/DMA, crash o init failure; rollback QspiMHz30, pool Psram invariato. Prima replay Standard identico L6 a 30 con L8B, poi Dense40 e se stabile replay40 stesso hash. Confrontare Dense L8B28,704 e replay30 L8B, DMA/flush/frame, lock, NAV, late events, heap e visivo (colori/tearing), reboot/BLE. Nessun test strada a 40; nessuna promozione, build/CI non eseguite.

### L8D — esito negativo 05/12

Utente conferma boot normale30 funzionante, benchmark40 fallisce durante inizializzazione display prima di Dense: DMA TX underflow detected due volte, panel_io_spi_tx_param recycle spi transactions failed, co5300 draw command failed, adapter ESP_ERR_INVALID_STATE, lock timeout dopo PWR. Nessun dato FPS valido. Nonostante DMA min L8B33.732B, underflow non è ESP_ERR_NO_MEM. Ripristinare QspiMHz30, 40 solo storico esperimento a banco, nessun nuovo test40 autorizzato automaticamente. Launcher modificato L8D richiede reinstallazione anche senza nuovi parametri (errore vecchia guardia QSPI30 risolto reinstallando).

### L8E1 — clock e diagnosi DMA, implementato 05/12

Sorgenti IDF v5.5.6 verificati: spi_master.c spi_trans_dma_error_check rileva SPI_LL_INTR_OUT_EMPTY quando buffer TX in PSRAM, marca SPI_TRANS_DMA_TX_FAIL; setup_dma_priv_buffer sceglie PSRAM/internal per capacità/allineamento e mantiene esp_cache_msync; spi_common.c configura GDMA TX/RX burst32 access_ext_mem=true; clk_tree_defs ESP32S3 default APB, spi_ll_master_cal_clock usa divisori interi pre*n e minimo n2. Con APB80MHz, 30 nominale atteso26,666MHz, 40 nominale40MHz, nessun divisore intermedio; richieste32/33/34/35 possono arrotondare a26,666 o40, non usarle come gradino sicuro. Clock effettivo ancora da leggere. L8E1 solo pool unico L8B: forced include limitato a esp_lcd_panel_io_spi.c, controlla call site esatto, wrapper inline spi_bus_add_device chiama originale una volta e spi_device_get_actual_freq sul vero handle subito dopo successo, log LCD_SPI_CLOCK host/requested_hz/actual_khz/queue/result; errore lettura diagnostica non modifica risultato driver. Non accede layout privato, niente register writes, allocazioni o hook nel percorso frame. Conserva protezioni e 30MHz; nessun tentativo40 necessario. Log clock calcolato driver, non misura elettrica. Test Dense30 o replay Standard30 con L8B, poi valutare L8E2 staging SRAM a chunk limitati e ownership fino a completion, oppure GDMA priority solo dopo verifica contesa/handle API; non cambiare arbitraggio privato, burst o cache sync senza prova. Build/CI non eseguite.

### L8E1 — risultato clock 05/12

ELF ebd2d15c7, IDF5.5.6, LCD_SPI_CLOCK host1 requested_hz30000000 actual_khz26666 queue10 resultESP_OK: clock calcolato driver 26,666MHz, non misura elettrica. APB80/div3; 40 sarebbe +50% banda nominale, no gradino intermedio. Boot display OK, probe pool PSRAM2113536, IRAM invariata, heap boot182371, dispatcher99531, DMA largest47104, min40KiB, PSRAM3530552 dopo display (-152B vs L8B), BLE handshake6091ms. Nessun benchmark nuovo. L8E2 autorizzato.

### L8E2 — SRAM staging a QSPI30, implementato

MOTO_ESP_LCD_STAGING OFF default, launcher DmaStaging Off/On esplicito reset cache, reinstallare launcher. Solo L8B/L6 O2, QSPI30 (40 vietato), swapped ON, baseline PSRAM320/queue10, automatico TE OFF/dual core/profile30: in questa modalità riserva 2 x 4096B allineati32 in heap INTERNAL|DMA|8BIT dopo bus init prima panel IO, verifica capability, nessuna allocazione per chunk intenzionale. Normal boot/radio non allocano staging, direct queue10. Staged runtime queue2 per riusare i due descrittori e recycling upstream, limite trasferimento color4096 via hook su spi_bus_get_max_transaction_len; bus max_transfer_sz e LVGL buffer restano invariati. In IDF LCD SPI TU (forced include solo con L8B) wrapper queue copia dati esatti nel buffer libero, rimuove SPI_TRANS_DMA_USE_PSRAM, imposta SPI_TRANS_DMA_BUFFER_ALIGN_MANUAL (driver rifiuta bounce), mantiene flags CS_KEEP_ACTIVE, QIO, callback originale solo ultimo chunk. Slot associato al descrittore fino a spi_device_get_trans_result ESP_OK; nessun recycle da ISR, nessun accesso strutture private, nessun cambio cache/GDMA/panel. Errori queue/recycle/violazione ownership log L8E2_FAIL e reboot (token one-shot consumato); wait queue/recycle massimo 500ms per stage, non garantisce timeout del bus acquire interno. CMake controlla call sites pin IDF. Log L8E2_STAGING active=1/0 mode e queue, LCD_STAGING_READY, LCD_SPI_CLOCK; BENCH_STAGING cumulativo phase/next/chunks/bytes/recycled/pending/max_pending/copy_cycles/recycle_cycles (wall cycles, preemption inclusa, non sommare come tempo frame; pending indica descrittori non riciclati, non necessariamente DMA in corso). Counter letti con lock LVGL ai confini; non drenare extra. 2 buffer=8192B + overhead heap; atteso min ~32KiB non garantito. Prima Dense QspiMHz30, DmaStaging On vs Off L8B, controllo visivo e BENCH_DONE/reboot direct/BLE. Coda effettiva 2 e segmentazione sono parte del meccanismo, confronto non isola solo memcpy; costo copie/queue/CS gaps può superare guadagno futuro. Non tentare40 prima esito positivo e nuova autorizzazione. Nessuna build/CI/merge.

### L8E2 — risultato Dense 06/12

ELF8652c0a4d, actual26666kHz, 2x4096B SRAM/queue2, sei fasi complete, no underflow/ownership error/NAV timeout. FPS dinamici16,95/16,77/16,82/18,99/22,71 media18,448 vs L8B28,704 (-35,73%); render us57216/57891/57729/50994/42456, circa +19ms/frame. Fase2 delta chunks23168 bytes93877496 copy_cycles305126788 recycle_cycles1444826132, 336 frame; a240MHz ~3,78ms copy e17,92ms recycle/frame (wall cycles, preemption inclusa); flush22,256ms/frame, DMA wait0,011ms spostata nel callback. Totali da boot130248 chunks/527774376B/recycled130246/pending2; max_pending2. Heap regime107415/min33340, DMA99683/min25608/largest47104, PSRAM3517188, frag_bp2, picco TLSF42428. Lock max152073us (L8B119223), BENCH_DONE/reboot direct queue10, handshake27601ms. Staging funziona a30 ma blocca sovrapposizione render/trasmissione; scartato per prestazioni, DmaStaging Off. Nessuna prova40 o conferma visiva. Non promuovere.

### L8E3 — priorità GDMA TX, implementato 06/12

GdmaTxPriority 0/5 default0, reset cache esplicito, reinstallare launcher. Solo L8B/L6 O2, QSPI30, queue10, direct (DmaStaging Off), swapped ON. IDF5.5.6: esp_private/spi_common_internal.h dichiara spi_bus_get_dma_ctx(host) e tx_dma_chan/rx_dma_chan; spi_common.c restituisce contesto del bus inizializzato; gdma.h gdma_set_priority usa handle, range0..5 ESP32S3 (gdma_ll.h), default0 e round-robin a pari priorità. Nuovo TU C isolato, guard esatta IDF5.5.6 e target ESP32S3, nessuna modifica SDK/registri/layout ricostruito. Dopo spi_bus_initialize prima panel IO, solo automatico TE OFF/dual core/profile30: ricava handle TX del BSP_LCD_SPI_NUM, verifica non nullo e distinto da RX, legge group/channel ID, imposta5, controlla esito; log L8E3_GDMA active=1 host/group/channel priority=5 result=ESP_OK (esito API non readback registro). Boot normale non chiama API, priority=default; nessun cambiamento RX, altri canali, burst32, SPI ISR priority, CPU/PSRAM arbitration, cache sync, buffer, clock o TE. GDMA priorità fra canali, non prova precedenza sulle CPU/MSPI; potrebbe non cambiare nulla. 40 bloccato con priority5 in questa fase. Prima Dense30 rispetto L8B, visual/heap/lock/FPS/reboot/BLE; eventuale 40 con autorizzazione successiva e fallback normale30. Utente chiede verifica GPIO: gpio_install_isr_service duplicato ritorna ESP_ERR_INVALID_STATE prima allocazione (IDF gpio.c), TE installato prima touch, touch registrato OK; servizio condiviso non duplicato. ISR GPIO13 ANYEDGE ~120 fronti/s continua con TE OFF e usa critical section/semaforo; possibile overhead separato, non prova causa underflow. Valutare disarmo dopo probe, senza alterare touch o uninstall servizio globale, A/B distinto. Nessuna build/CI/merge.

### L8E3 — risultato Dense 06/12

ELF2f9ed5ddf, IDF5.5.6, L8E3_GDMA active1 host1 group0 channel0 priority5 ESP_OK, actual26666kHz/queue10/direct, sei fasi complete. FPS dinamici25,11/24,74/24,85/30,02/38,87 media28,718 vs L8B28,704 (+0,049%, nessun beneficio dimostrato). Render us38070/38674/38481/31630/23575, flush1111/1108/1111/1118/1109us/frame. Heap regime115539/min41464, DMA107807/min33732/largest47104, PSRAM3516908, frag_bp2, picco TLSF42428. Lock NAV max105937us, BENCH_NAV timeouts0, ma E esp_lv_adapter_lock(783) a33859ms 36ms dopo avvio fase2: possibile altro chiamante o timeout fuori finestra, non attribuito a GDMA; monitorare. BENCH_DONE/reboot, log troncato prima conferma BLE; avvio normale precedente priority default handshake6422ms. Warning: ESP NAV EXPERIMENT e BENCH_AUTO intenzionali, NimBLE IRK rc8 coerente con defaults NVS persist off (config runtime non verificata), I2C pullup nessun timeout nel log, CO5300 3Ah override intenzionale 0x55, gestures off, GPIO ISR duplicato non fatale touch OK. Non modificare per silenziare warning. L8E6 futuro log chiamante task/timeout solo su lock fallito (battery100ms, NAV250ms, power ecc.). Nessuna promozione priorità5.

### L8E4 — QSPI40 + GDMA TX5, implementato 06/12

Utente autorizza retest dopo L8E3. Estesa guardia GDMA solo per eccezione L8D già isolata (L8B/L6 O2, swapped ON, queue10, PSRAM320, DmaStaging Off). Stessi parametri launcher esistenti, ma guardia aggiornata: reinstallare. MOTO_ESP_L8E4_QSPI40 quando override40 e priority5; gate automatico TE OFF/dual core/profile30 uguale per clock e priorità, assert runtime fail closed se mismatch; prima set_priority riuscito, poi clock40. Log L8E3_GDMA active1 priority5 ESP_OK, L8E4_QSPI40 active1 requested_mhz40 tx_priority5, LCD_SPI_CLOCK actual_khz40000. Boot normale active0 requested_mhz30 tx_priority0 (default non scritto), actual26666. TE ISR invariata; nessun staging, cache, timing, protocollo, BSP o modifica SDK. Solo a banco; precedente L8D fallito prima Dense e può ripetersi anche ora; se underflow/artefatti/lock persistente interrompere e riavviare manualmente (one-shot consumato) o rollback QspiMHz30 GdmaTxPriority0. Nessuna garanzia di recovery automatico da underflow. Se completa confronto Dense L8E3 e L8B, conferma visiva/reboot/BLE, non promuovere senza ulteriori test. L8E5 TE disarmo separato a30, L8E6 timeout attribution separato. Nessuna build/CI/merge.

### L8E4 — esito negativo 06/12

Utente riferisce "niente da fare :("; nuovo log non fornito, errore esatto/fase non confermati. Nessuna prova valida di stabilità o beneficio QSPI40 + GDMA TX5. Archiviare, no ulteriori tentativi40/60 senza nuova evidenza, QspiMHz30 GdmaTxPriority0 DmaStaging Off. Non attribuire causalità certa alla PSRAM. Utente autorizza L8E5.

### L8E5 — disarmo IRQ TE dopo probe, implementato 06/12

TeIrqDisarm Off/On default Off, reset cache esplicito, reinstallare launcher. Solo L8B/L6 O2, QSPI30, direct PSRAM320 queue10, GDMA default0, swapped ON, nessuno staging. Guard runtime automatico TE OFF / non paced / dual core / profile30. IDF5.5.6 gpio_intr_disable(pin) disabilita solo IRQ pin, non disinstalla il servizio GPIO. Nel callback LV_EVENT_RENDER_START, dopo probe_stable/report_lock e fuori te_sync_lock, gpio_intr_disable(kLcdTeGpio=13); successo marca irq_disarmed sotto lock e snapshot edge_count. Non rimuove handler/semaforo (possibile ISR già in volo), non cambia ISR, touch CST9217, TE controller 35h, GPIO mode, gating, refresh, DMA, profili BLE o altri interrupt. Probe non stabile: nessun disarmo, test non valido; errore disable: log e probe attivo. Boot normale/TE ON/2TE non disarmano; cambio profilo già riavvia e re-installa handler. Log L8E5_TE_IRQ active1 disarmed0 waiting_for_probe1 poi disarmed1 edges/period/pulse ESP_OK; BENCH_TE_IRQ a confini con disarmed/edges/at_disarm (edge_count ISR originale non congelato; possibile ultimo fronte in volo, deve restare costante durante fasi). DISPLAY_PHASE phase_us=-1 n=0 dopo disarmo perché nessuna misura fase live; reset solo accumulatori fase al disarmo, resto timing e callback invariati. Effetto stimato ~120 fronti/s eliminati, non misura consumo o garanzia FPS. Confronto Dense30 L8B28,704 FPS, render/over34/lock/heap, BENCH_TE_IRQ stabile, visivo, BENCH_DONE/reboot normal active0, BLE; non promuovere prima replay/standby/radio/strada. Rollback TeIrqDisarm Off. L8E6 lock timeout attribution ancora separato. Nessuna build/CI/merge.

### L8E5 — risultato Dense 06/12

ELF0b118b97b, IDF5.5.6, actual26666kHz direct/queue10, disarmo GPIO13 a2613ms edges22 periodo16614us pulse614us, BENCH_TE_IRQ tutti sette campioni disarmed1 edges22 at_disarm22, phase_us=-1 n=0. FPS25,15/24,76/24,87/30,05/38,87 media28,740 vs L8B28,704 (+0,125%, trascurabile); render us37983/38647/38451/31613/23553. NAV lock max per fase71105/45377/70953/79467/63948/61465us, globale79467 vs119223 (-33,35%), non uniforme e una run, causalità non dimostrata. Nessun NAV/adapter lock timeout o underflow, heap regime115539/min41464, DMA107807/min33732/largest47104, PSRAM3516880, frag_bp2, picco TLSF42428, stack draw6304 entrambi. BENCH_DONE/reboot active0 probe attivo, handshake5613ms; GPIO duplicate ancora a entrambi gli avvii. Candidato L8E5, non promuovere prima replay/visual/touch/standby/radio/strada, consumo non misurato.

### L8E6 — diagnostica lock e ownership ISR, implementato 06/12

Due opzioni indipendenti default OFF, reset cache esplicito, reinstallare launcher. L8E6A LockDiag On: board_port_lock registra solo fallimenti del bsp_display_lock, task/core/timeout_ms/waited_us/phase/err, timestamp prima chiamata e secondo solo in errore; non modifica timeout, retry, contatori NAV, mutex, scheduling. Scope esplicito board_port_lock (NAV, batteria, power, ecc.); non intercetta chiamate dirette interne adapter, né display null prima di init. Se adapter error senza L8E6_LOCK_FAIL, investigare altri call sites; non prova owner o causa. Timer overhead piccolo non misurato. L8E6B GpioIsrReuse On: adapter 0.8.0 sorgente esp-iot-solution 60cbe7f src/input/esp_lv_adapter_input_touch.c delega esp_lcd_touch_register_interrupt_callback_with_data; esp-bsp upstream esp_lcd_touch.c chiama gpio_install_isr_service(0) e tollera INVALID_STATE, poi installa handler. Versione transitiva locale esp_lcd_touch non confermata, manifest 1.*. IDF5.5.6 intr_alloc.c default flag0 -> LOWMED se non shared, come attuale. Inizializza touch e registrazione adapter prima del probe TE; verifica handle e GPIO distinto da13, callback touch non-null e IRQ pin valido, poi initialize_te_probe(display,true) salta install globale e usa gpio_isr_handler_add GPIO13. Se touch polling/senza callback, percorso install originale. Errori handler propagati, nessuna soppressione log, no uninstall, no patch vendor, niente modifica callback touch/TE, semaphore o wakeup. Stesso task di boot, prima worker/reveal, ordine allocazioni/IRQ può cambiare. L8E5 rimane opt-in per automatico TE OFF; GpioIsrReuse e LockDiag operano anche al boot normale/radio board condivisa. Log L8E6_LOCK_DIAG enabled1 scope=board_port_lock, L8E6_GPIO service=reuse_touch e TE handler registered ESP_OK, verificare assenza duplicate, touch fisico, TE probe/disarmo, TE ON/2TE, reboot/BLE/standby/radio. Prima A LockDiag On GpioIsrReuse Off con TeIrqDisarm On; poi B stessa configurazione GpioIsrReuse On, isolare ordine init. Nessuna build/CI/merge.

### L8E6 — risultati 06/12

A ELFff25c59ca, lock diag ON/GPIO reuse OFF: Dense25,11/24,77/24,85/30,03/38,87 media28,726 (-0,049% vs E5), max NAV lock85,666ms, zero timeout/underflow; edges22, heap SRAM115539 min41464 DMA min33732 largest47104 PSRAM3516720, frag_bp2 max pool42756. Reboot BLE connesso e notifiche, log termina prima handshake. GPIO duplicate 2. B ELF8422bcc5c: touch GPIO11/TE13 service=reuse_touch, handler ESP_OK, zero GPIO duplicate e zero ERROR; Dense25,09/24,75/24,84/30,02/38,87 media28,714 (-0,042% vs A), NAV max89,761ms zero timeout, edges22, heap identico SRAM/DMA, PSRAM3516496 (-224B vs A), pool peak42428, frag_bp2, stack min6304/6208. BENCH_DONE/reboot probe attivo/handshake27783ms. TE ON legacy stesso ELF: runtime RGB565 (swapped guard), TE gate attivo, periodo16606us/pulse614us, disarmo inattivo, Dense19,87/19,77/19,79/20,14/29,54 media21,822 (-24,00% vs OFF, due variabili: swap e attesa TE), flush ~7,06 vs1,11ms, max NAV100,909ms, zero timeout TE/NAV/adapter e GPIO/underflow, memoria identica, BENCH_DONE/reboot normale handshake27633ms. Utente conferma touch, radio e WiFi funzionanti; standby/spegnimento OK nelle condizioni BT telefono disattivato, reconnect solo manuale, test BT attivo pendente. Nessuna causalità dimostrata tra TE disarm e assenza errori; diagnosi failure non ancora esercitata. TE ON 2TE/replay/strada/CI pendenti.

### L8 — memoria LVGL (roadmap successiva)

LVGL9.6 pin80ca777e lv_tlsf.c warning LV_MEM_POOL_EXPAND_SIZE deprecato, TLSF_MAX_POOL_SIZE=LV_MEM_SIZE+expand; macro dimensiona limite strutture TLSF, non espansioni dinamiche. Pool16KiB SRAM statico + 2MiB PSRAM allocato una volta e aggiunto prima display; boot L6 total2111352 free2109120 largest2097144 (frag teorica0,57%, anche regioni separate; frag_pct upstream intero). L8A misurare lv_mem_monitor frag_pct/free_cnt/free_biggest_size/free_size/max_used sotto lock fuori timing, anche heap IDF per capability; L8B eventuale pool unico PSRAM LV_MEM_POOL_ALLOC, verificare capacità, lifetime, performance, recupero SRAM, rollback e compatibilità host/WASM. Non rimuovere semplicemente macro né alzare LV_MEM_SIZE con array statico interno. Nessuna modifica allocator in L7A.

**Collaudo 04/12:** utente conferma 320 righe fluido su strada e senza artefatti. Default 30/10/320; 120 resta rollback esplicito. Non è dimostrato un guadagno FPS medio su strada (tragitti diversi). Dense 20/160 A/B semplificazione breve concluso, guadagno trascurabile: rimosso l'esperimento. Profilazione raster C completata; D fasce corte 16px negativo (-4,36% FPS medio relativo), rimosso dal nuovo branch. Migrazione BSP 3.0.1/adapter 0.8.0: E completato, compilazione senza errori e nessun artefatto grafico confermati dall'utente. Replay reale F completato (27,28 FPS); G vendor TE asincrona completato ma negativo (−32,33% FPS), rimosso; H profilazione flush completata (27,21 FPS, swap 69,79% del flush); I RGB565_SWAPPED completato e grafica confermata (30,23 FPS, +11,10% vs H); J promozione GPS normale implementata; collaudo su strada del 05/12 positivo (fluidità buona, nessun tearing, rotonde e svolte OK). Non misurati FPS/flush reali su strada. Integrazione autorizzata e conclusa: PR #81, merge `cbf08b7`; run 47500642041 su `7fc83955`, Native/Android/ESP32 tutti success. Albero del merge identico al commit verificato.

### Collaudo e integrazione — 05/12/2026

PR #81 integrata in valhalla dopo i tre verdi confermati dall'utente e da GitHub (run [47500642041](https://github.com/thriller47/moto-gps-waveshare/actions/runs/47500642041), head `7fc83955`, merge `cbf08b7`). Primo run 47497095033: Native fallito per tipo `lv_color_format_t` mancante nello stub host; corretto solo `tests/native/esp32_host_stubs/lvgl.h`, nessuna modifica runtime. Tree del merge `92b8e584d8aa22cfd86fd87afdedb6a360cf2ffd`, uguale al tree passato in CI. Rami sorgente preservati. La CI post-merge è distinta dalla verifica pre-merge; nessuna nuova build richiesta per il solo aggiornamento documentale. K1 avviato sul ramo separato display-pacing-k, vedi sopra.
Diagnostica mattutina: 5/5 richieste e 7/7 hint accettati offline, skip tappa da ESP32, due ricalcoli e arrivo riconosciuto. Conferma utente: nessun tearing, buona fluidità, rotonde e svolte OK. Restano raggiungimento naturale tappa, fallback hint errato, misure FPS/flush su strada, touch/standby/power e verifica layout meteo. Integrazione conserva i due rami e i pin binari, LVGL/BSP/adapter, UI profili e correzione meteo; CI verifica Native/Android/ESP32, bundle/ELF/ZIP e parametri ESP32. CI conserva IDF 5.5.5 già configurato (test locali 5.5.6); non è equivalenza bit-per-bit. K (pacing 25/20/16 ms) solo in ramo separato dopo consolidamento. Nessuna modifica pacing, antialiasing o protezioni.
 
### Anteprima percorsi e tour — correzione UI — 04/12/2026
Utente conferma installazione e funzionamento dell'APK Next; segnala che il meteo sottrae spazio alla selezione delle varianti nei percorsi e tour. Causa: numerose righe fisse sopra la lista pesata. Correzione: unico pannello verticale scorrevole con varianti in testa e strumenti sotto (opzioni, tappe, Road DNA, salvataggio), ingresso Meteo compatto che apre il dialogo esistente (caricamento esplicito, orari/cache/profili/avvisi invariati), CTA avvio/termine fissa separata, pausa/skip conservate. Nessuna modifica alle richieste meteo, geometria o routing. Da compilare e verificare visivamente sul Samsung (percorso singolo, varianti, Explorer/tour, meteo prima/dopo caricamento, font maggiorato, CTA, errori). Nessuna CI o merge.

### Valhalla Next — distribuzione congelata — 04/12/2026
Seconda correzione stage: verificati i checkout di test vtzero/test/mvt-fixtures a351144a7aa6ca4b826295cd4454cd4ce3a6f71f (ISC in package.json, nessun LICENSE separato) e vector-tile-spec annidato 452ef14841f3e1288de8b355f722682b63c1b13f. Esclusi soltanto questi due checkout non distribuiti, SHA registrati in provenance; nessun file MVT/spec copiato, licenze runtime vtzero/libosmium e pin JNI invariati. Ripetere stage/verify. Nessuna build/CI.
Correzione stage: il submodule annidato osm-testdata di libosmium alla revisione ecfdeb0d5ffcfcb60939651d517d5d7d1bb041a3 è un dataset di test non distribuito; il README upstream dichiara public domain. Copiato solo il README come avviso di licenza, eccezione limitata al percorso e SHA esatti; controlli su tutti gli altri notice invariati. Nessun binario modificato, nessuna build/CI. Ripetere stage e verify.
Diagnostica del Samsung: sessione successiva 22:10:57, 9/9 richieste hint accettate, 14/14 hint, nessun fallback, tutte offline; BERTino Corso Francia confermato, due tappe e avvio 18,121 km/559 punti; 19–153 ms tra request/accepted, mediana 35 ms (non benchmark comparativo). Fallback dispositivo, percorso senza hint nella stessa sessione, arrivo/tappe e ricalcolo su strada ancora da verificare. Predisposta distribuzione AAR/POM esatti del pilot come Maven versionato in third_party/valhalla-next, manifest SHA256 e pin JNI indipendenti, raccolta licenze/provenienza dagli alberi di build, asset avvisi inclusi nell'APK, audit CI e filtro cambiamenti. Default Next a bundle presente, assenza/alterazione bloccante; rollback esplicito motoValhallaOfficial=true. Bundle pubblicato dall'utente (c3acf650): 214 file + manifest, AAR 71.179.962 byte; 6/6 test OK. Build senza Maven locale, audit APK pin JNI e avvisi, ELF 10/10 e ZIP alignment 16 KiB riusciti; utente conferma installazione e funzionamento. Restano test su strada, regressioni e CI finale, merge solo con consenso. Nessuna modifica routing/Photon/BERTino/MotoPack/ESP32. Vedi docs/VALHALLA_NEXT.md.

### Valhalla Next — integrazione Street-name hint — 04/12/2026
Utente conferma build Android con test unitari, SHA256 esatti delle due .so nell'APK, audit ELF 10/10 (zero LOAD invalidi), zipalign 16 KiB e collaudo Samsung senza hint «tutto perfetto». Nessun benchmark comparativo. Integrati metadato canonico Photon limitato a street/house, persistenza opzionale nei tour, hint solo con build Next offline (100 m/0,6), origin GPS esclusa, retry selettivo su original_index, verifica match/score e shape reale, retry senza hint per errore nativo, massimo due tentativi per chiamata. Guardie esistenti 300 m/traghetti applicate a ogni risposta; rifiuto retry non confermato. Snap hint entro 100 m, continuità tappa arrivo/partenza entro 10 m. Coordinate originali immutate; per hint validi solo target GPS di raggiungimento e marker BLE seguono endpoint verificato, soglie arrivo 40 m/tappa 60 m invariate. Gestione preview/avvio, Explorer, ricalcolo/skip e tour; scarto ricalcolo se indice tappa cambiato. Nessuna modifica al motore ufficiale, server online, ranking Photon, BERTino, MotoPack o firmware. Test JVM aggiunti, NON eseguiti; build locale unica da fare con opt-in, audit e prova su dispositivo, nessuna CI né merge.

### Valhalla Next — 04/12/2026
Branch sperimentale separato da valhalla `33c2d8a`; display-adapter08 resta indipendente. Photon abbreviazioni accantonate dall'utente, nessun cambio Photon/BERTino/Road DNA/MotoPack/ESP32.
- WSL: Valhalla `abbd278e78696df3ddb40388db770369ba7d7d19` (versione stampata 3.9.3). Grafo Italia V6 originale, TAR 1.802.874.880 byte, 1580 tile. Auto Cuneo→Mondovì 27,164 km/1652,491 s; moto curve 3 28,131 km/2077,769 s. Warning traffic.tar atteso senza traffico live.
- Locate A/B/C/D: 8/8 Cuneo/Mondovì; Cuneo Nizza 0,2 m→Giolitti 12,5 m; Mondovì Statuto 6,2 m→Einaudi 58,6 m, match 1.0; nome inesistente match false/0.059, stesso way originale. Route A/B/D stessa shape hash 1ea23260ca57496a, snap 6,22 m; C/E (Einaudi/Einauidi) 28,408 km, hash 63cbbcb99893cb89, snap 58,57 m, score 1.0/0.764. Tutti cinque senza traghetti e sotto 300 m. Il nome errato rimane nell'istruzione di arrivo anche quando match false: ricalcolare senza hint rifiutato.
- Anello due tratte raggio 100 m: A 56,298 km, B entrambi match 56,647 km, C tappa errata+arrivo valido 56,312 km, D rimozione selettiva stesso 56,312 km e istruzione corretta. Nessuna prova esaustiva del grafo o accesso reale, hint sintetici. Proposta 100 m/0,6, non soglia definitiva, mantenere tutte le protezioni.
- Utente ha compilato wrapper 0.6.6 con NDK Linux r29 29.0.14206865, vcpkg/baseline 9eec002df1cd109f8f104cd966a763daf9751489 (2026.10.16), submodule motore abbd278e. ARM64 e x86_64: sette export JNI ciascuno, solo liblog/z/m/dl/c, tutti LOAD 0x4000, strip ARM64 da 130M a 7,7M. SHA256 strip ARM64 4dcb49f7c607919a19160925b6e5c0adb99764e9f7fbca02136f8e50ec07fb3c; x86_64 1a6cc12183a09183fb34c6295d2196fb5c7fc544d39d7832e3c8563bb0a7ff0e.
- Predisposto opt-in locale `motoValhallaNextRepo`: AAR ufficiale 0.6.6 con sostituzione delle sole due .so, POM dipendenze conservato sotto versione distinta, filtro ABI 64 bit solo nel pilot. Binari restano sul PC utente, non nel repo. Default ufficiale invariato; nessun pickFirst. Street hint NON ancora implementato. Preparazione AAR, Gradle, audit APK, test JNI e collaudo Android ancora da eseguire; nessuna CI né merge. Procedura in [docs/VALHALLA_NEXT.md](docs/VALHALLA_NEXT.md).

## 2. Display: configurazione, risultati e decisioni

- ESP32-S3 AMOLED 466×466, ESP-IDF 5.5.6, LVGL 9.6.0 (submodule 80ca777), BSP 3.0.1 e adapter 0.8.0 richiesti dal manifest (prima BSP 3.0.0/adapter 0.6.4; build e collaudo E riusciti; manifest pin, output solver non allegato), QSPI nominale 30 MHz, coda 10, DMA diretto, due buffer PSRAM. 320 righe approvate visivamente e nuovo default CMake/launcher sul branch; per le cache CMake esistenti usare launcher aggiornato o -D esplicito. Altri rami mantengono il proprio default.
- Boot normale TE OFF, Dual Core, dirty4x4, pacing originale, fine VBlank se TE ON. Token normale 5692, TE ON 4668, benchmark 38460; i token non codificano buffer/coda/override di clock. Clock effettivo non misurato (26,67 MHz solo ipotesi). QSPI40/60 storicamente non stabili, 80 non provato; L8D autorizzato solo a banco con pool unico L8B, non per guida.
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
- I (SwappedRGB565 On, opt-in): solo Replay + FlushProfile On, reference blend/RasterProfile Off, PSRAM320/QSPI30/queue10. LVGL9.6 già supporta RGB565_SWAPPED (sdkconfig CONFIG_LV_DRAW_SW_SUPPORT_RGB565_SWAPPED=y, upstream blend fill/image dedicate, reference screenshots); guard compile per entrambi i formati e no legacy LV_COLOR_16_SWAP. Adapter0.8.0 default partial chiama swap solo per RGB565 nativo, bytes/pixel cached resta 2. Cambio formato display dopo register e prima del primo refresh/worker, usando lv_display_set_color_format (aggiorna layer e header di entrambi i buffer); verifica PARTIAL, size, stride, cf, PSRAM e formato in app_main. Attivo solo boot one-shot automatico TE OFF/QSPI30/dual core, al normale reboot resta RGB565; log LVGL_DISPLAY_FORMAT. Nessun cambio a lv_conf, submodule, WASM, immagini/font/AA, geometria, cache sync, DMA, frequenza, memoria buffer o asset. Non garantisce equivalenza pixel o guadagno: upstream blending trasparenze/AA può aggiungere swap locale; controllare visivamente colori rosso/verde/blu, testo, AA, trasparenze/icone, artefatti, memoria e stabilità. H confrontabile con stesso hash e profiler: I atteso swap_calls=swap_px=swap_us=0, panel_calls=flushes, cache_calls>0/error=0, panel/cache bytes normalizzati per frame (dipendono dirty/numero frame), FPS e render totali, non sommare cache due volte. Build e collaudo I riusciti (fc36a9d, ELF c54821134, 04/12); grafica confermata dall'utente. Stesso hash F/H, 656/656 eventi, actual120091ms, max late35ms, zero oltre100ms. 3630 frame/120085ms=30,23 FPS (+11,10% H; +10,81% F), render29,986ms/max75,992ms, flush1,585ms/frame, DMA wait2,455ms, 2,01 flush/frame, over34=1068 (29,42%), NAV26,62Hz/proj2,466ms/lock max96,778ms/0 timeout. Flush profile 7288 flush/panel, swap_calls/px/us=0, panel_bytes=cache_bytes=844945432, cache_calls30247, cache_us4183495, panel_us5462742, flush_us5754584, error/unpaired=0; cache1,1525ms/frame, panel esclusa cache0,3524ms, residuo0,0804ms. SRAM min26KiB, internal101091B, PSRAM3485804B. BENCH_DONE, reboot native e handshake17,779s. Singola esecuzione per formato, non prova identità pixel né prestazioni su strada.
- J: nuovo CMake MOTO_ESP_SWAPPED_RGB565=AUTO/ON/OFF (default AUTO, ignora cache storica MOTO_ESP_SWAPPED_REPLAY), AUTO abilita solo reference blend/PSRAM320/queue10/clock override0/RasterProfile OFF; On rifiuta configurazioni build incompatibili, Off ripristina RGB565. A boot GPS (normale o benchmark) selezione prima del refresh, TE OFF/QSPI30/dual core richiesti; altrimenti fallback RGB565 anche con On. Radio resta nativa tramite board_port_init; GPS usa board_port_init_navigation, app_main verifica formato atteso con la stessa policy. FlushProfile non richiesto, OFF default e benchmark-only quando attivo; Replay non richiesto, Grid default. Launcher Auto/On/Off, inoltra anche Off esplicito, storico I preservato come opt-in. Al reboot GPS normale compatibile deve restare RGB565_SWAPPED. Nessun cambio a refresh25ms, task, geometria, LVGL config, asset, DMA/cache, BLE o Android. Build/strada/touch/standby/power/riconnessione J: strada e build confermate dall'utente il 05/12; restano touch/standby/power e FPS misurati. Dopo integrazione e CI, K: A/B pacing/refresh separato; L scene dense; M writeback solo con prova.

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
Riaprire PowerShell. `Get-Command moto-esp32 -Syntax` non compila. Il wrapper espone Branch, Port (COM3 default), BuildOnly, QspiMHz 30/40, QueueDepth 1/10, BufferRows 120/240/320/466 (omesso: 320 su branch aggiornato, 120 sugli altri), BenchScene Grid/Dense/Replay, RasterProfile Off/On e ShortBands Off/On (On solo nel vecchio branch), ReplayFile ZIP/JSONL, ReplayMode Quick/Standard/Full, ReplayStartSec -1/offset secondi, FlushProfile Off/On (non insieme a RasterProfile On), SwappedRGB565 Auto/On/Off (Auto default branch J, Off rollback; storico I solo Replay profilato). AsyncTE rimosso. Per il primo checkout e build del nuovo ramo usare il launcher già installato, che fa fetch/switch/merge ff-only e salva eventuale sdkconfig locale. Non serve reinstallarlo se è quello del test D. Per il riferimento precedente, se serve ricompilare:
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
| Valhalla | Grafo Italia V6; Next 0.6.6-moto-abbd278e (engine 3.9.3), bundle congelato, builder Python 3.9.3; fallback HTTP; rollback esplicito ufficiale |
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

- Solo GitHub per modifiche repository; verificare HEAD prima dei commit, niente clone/operazioni locali dell'assistente. Commit intermedi [skip ci]; build/CI consolidata al termine quando autorizzata. Mai merge in valhalla senza consenso esplicito. Distinguere implementazione, collaudo utente e verifica CI. Non modificare toolchain o protocollo senza prova e test incrociati. Non sacrificare antialiasing/qualità. Prospettiva stradale 2.5D esplicitamente autorizzata nella sperimentale; niente edifici. Nessuna credenziale nei file/log.
- Branch attivi verificati 08/12: valhalla, android-render-offload, display-perspective-3d. Riferimenti precedenti solo storico. Non cancellare branch automaticamente.
- Snapshot [03/12](docs/archive/PROJECT_STATE_SNAPSHOT_2026-12-03.md) integrale, [30/11](docs/archive/PROJECT_STATE_SNAPSHOT_2026-11-30.md), [22/11](docs/archive/PROJECT_STATE_SNAPSHOT_2026-11-22.md), [19/11](docs/archive/PROJECT_STATE_PRE_CLEANUP_2026-11-19.md), [15/11](docs/archive/PROJECT_STATE_PRE_CLEANUP_2026-11-15.md). Cronologia, non istruzioni attuali.
- [Road DNA design](docs/ROAD_DNA_DESIGN.md), [fonti](docs/ROAD_DNA_DATA_SOURCES.md), [review Photon](docs/PHOTON_ROAD_DNA_REVIEW.md).


**E1b (11/12):** codec C++ condiviso e Kotlin effettivo (non JNI storico), tipi 0x16–18 e capability18 riservata non pubblicizzata; validazioni strutturali, golden payload/frame20/182, ACK inbound Kotlin e policy RenderTxPolicy isolata con gate capability/MTU, ownership logica, coalescing, epoch, retry e fallback. Test native/JVM aggiunti ma non eseguiti. Policy non collegata a MotoBLEManager/GATT: priorità reale, fix age al send, callback finali, reset e verifica sessione consumer da integrare prima di attivare. Nessuna modifica alla navigazione o renderer. E1b implementazione base pubblicata, integrazione e build pendenti; D6e test separato.


**E1c prima parte (11/12):** RenderOffloadProducer isolato, costruisce candidati da LocalRenderFrame e finestre legacy già selezionate (non tutto MotoMap), quantizzazione locale 1/8 m, camera 466x466 e zoom fornito dal chiamante, scene revisionate e camera seriale, preserva span/marker, verifica identità e taglio chainage, alert esatto, fix age e budget. Coverage esplicita obbligatoria: radiusM legacy500 non dimostra copertura; guard band conservativo richiede più di 700 m circa, prova sorgente reale ancora da integrare. Solo guided 2D; nessun invio, nessuna capability, nessuna modifica a VM/GATT o ESP32. Quattro test JVM sintetici aggiunti non eseguiti. Restano integrazione feed/zoom, prova copertura, cadenza e backpressure/ACK, parità progress/marker sul consumer; nessuna affermazione di offload funzionante. E2a può sviluppare cache indipendente.


**E2a (11/12):** cache ricevitore isolata `render_scene_cache.hpp` con mutex, commit atomico per move, snapshot posseduto, gate sessione/capability/abilitazione, epoch/reset idempotente, revision/serial, verifica snapshot legacy, scadenza camera 1500 ms inclusa età fix, invalidazione cambio rotta/GPS/disconnessione, rifiuto camera fuori envelope o prospettiva non supportata. Test native registrato in CMake, non eseguito. Cache non collegata a PhoneNavBridge né pubblicizzata; E2b deve evitare copie vettori per frame e serializzare handoff LVGL con invalidazioni. Marker alert e progress parity restano gate prima dell'attivazione. Nessuna modifica firmware attivo, BLE, clock o UI; commit intermedio skip CI.


**E2b base (11/12):** `render_local_2d.hpp` converte scene metriche locali 1/8 m in pixel con scala Q12, anchor Q4, sin/cos float una volta per frame, span separati, marker e snap alert alla route con soglia legacy 6 px. Nessuna allocazione nella proiezione, niente trig per punto, niente conversioni geografiche. `NavPresenter::update_hud_only` riusa mapping HUD senza hash geografico/zoom legacy; `update` legacy conserva percorso esistente. Cache passa a shared_ptr<const RenderScene>: copia solo camera/handle a ogni lettura, scena immutabile e controllo generazione connessione; allocazione a commit scena, non per frame. Proiezione richiede prova copertura/progress/tappe/alert fornita dal futuro bridge, non deducibile dal payload; niente attivazione automatica. Test nativi trasformazione, allineamento strade/route, marker, confronto shared geographic su sei heading, gate fallback e handle cache; non eseguiti. Restano E2c interpolazione e lifecycle, E2d prospettiva, integrazione PhoneNavBridge/GATT, verifica copertura e parity, build/CI e replay. Legacy default, capability non pubblicizzata, nessun cambio clock. Commit intermedio skip CI.


**E2c base (11/12):** `render_local_motion.hpp`, follower metrica render-task owned senza allocazioni né GPS geografico. Posizione/heading/scala con coefficienti razionali dt/(tau+dt) 55/160/300-450 ms; heading shortest arc, correzione IMU relativa da MotionHeadingFusion esistente (riferimento catturato a receipt, sample <=160 ms, stesso anchor generation/connection/camera serial, max45°, niente nuova fusione o finto GPS). Predizione solo dopo due misure allineate e speed fresco 1.5–35 m/s, no zoom/curva o turn incerto, max350 ms / 7 m non cumulativa. Stop/gap/cambio basis/route reset, stale camera 1500 ms complessivi, guard envelope fallback persistente per serial; recheck cache al render e ancora necessario al publication. Output display-only, non usare come fix, non muta progress/HUD. Test native CMake scritto (wrap nord, stale IMU, anchor, stop, prediction, cambio basis, envelope, disconnect); non eseguito. Soglie iniziali da validare con replay, quantizzazione 1/8 m mantenuta. Nessun collegamento al PhoneNavBridge: cattura riferimenti IMU, incremento anchor generation ad ogni nuovo corso o discontinuità IMU, timestamp speed, lifecycle e serializzazione handoff da integrare; capability off, legacy attivo, nessun clock change. E2d prospettiva prossima; prima di A/B completare tutte le integrazioni e gate parity E1b–E2d. Commit skip CI.


**E2d base (11/12):** `render_local_perspective.hpp` applica le ottiche condivise moto_render_core 200/250% dopo trasformazione camera locale (east/south 1/8 m, heading/zoom interpolati E2c); clipping piano prima del divide w>=0.55 e viewport +12 px, segmenti indipendenti, classe e width_factor per segmento, marker fuori campo nascosti e snap alert soltanto a segmenti route visibili con prova identità. Buffer scratch fisso riutilizzabile (23 route + 191 road edge max), zero heap per proiezione; nessuna ricostruzione di polilinee attraverso clipping/gap. Gate esplicito perspective_coverage distinto da 2D; cache accetta 200/250 solo con opt-in per connessione, default 2D. Test native CMake scritti: confronto con shared metric optics su heading diversi/translation/scale, 200/250, behind clipping, discontinuità, capacità, alert/marker, default cache/reconnect; non eseguiti. LVGL attuale usa polilinee e larghezze fisse: adapter segmenti/width_factor e invalidazione dirty/raster ancora da integrare e verificare; nessuna modifica al raster attivo. Producer E1c ancora 2D, finestra legacy550 m e road radius500 insufficienti per far field, int16 1/8 m ha range circa +/-4096 m per asse: occorre coverage/range/budget reale e non promettere la finestra Android 6 km con V1. Non attivare 2.5D fino a proof e parità. Prossimo: checkpoint integrazione E1b–E2d (prima 2D end-to-end con shadow e fallback, poi prospettiva), build/test consolidati e replay A/B prima di clock/autonomia. Legacy default, no capability advertisement, no merge. Commit skip CI.


**E-INT1 (11/12):** integrazione diagnostica shadow end-to-end implementata, non collaudata. Capability separata bit19 (bit18 live NON pubblicizzato). ESP build opt-in `-RenderShadow`, default OFF esplicito nel launcher; Android Diagnostica e replay GPS > Offload shadow BLE, riconnessione richiesta. MotoBLEManager collega RenderShadowStream/RenderTxPolicy alla FIFO, serializza encode/enqueue e acquisizione START, offre stream solo a coda legacy vuota, 200 ms tick, ACK post-commit, retry e final write callback, età GPS ricalcolata a dispatch, gate sessione/MTU>=100. Producer shadow riusa finestre legacy, zoom fisso 1x, envelope diagnostico +/-120 m max, NON prova di copertura/taglio progress. PhoneNavBridge riceve e valida Reset/Scene/Camera con cache, connessione Starting/Ready e nav lifecycle; render task usa follower locale/IMU e proietta vertici in probe, senza pubblicare coordinate a LVGL. RENDER_SHADOW Android (messages/bytes/queue/reason), RENDER_SHADOW_RX e RENDER_SHADOW_PROBE seriale (frames/avg_us/vertices). Probe NON misura un frame offload completo, traffico aggiuntivo, non usare per A/B energia. Test Android stream (ACK, fix age dispatch, no cap/MTU, niente reset storm), test bridge native senza sostituzione UI; non eseguiti. Restano build/test (anche macro ESP), verifica effettiva traffico e handshake, prova copertura, progress e marker, zoom Android reale, gate handoff e LVGL/selector E3a. Prospettiva e navigazione libera ESP non attive. Commit intermedio skip CI; no merge/clock change. D6e test separato.

**Launcher E-INT1 (11/12):** corretto `install-moto-commands.ps1`: switch RenderShadow nel blocco profilo e inoltro solo se richiesto. Wrapper CMD già pass-through `%*`, script ESP32 già gestisce ON/OFF. Verifica statica di corrispondenza parametri e inoltro; PowerShell Windows/build non eseguiti. Manuale aggiornato con reinstallazione da android-render-offload, riapertura profilo e verifica parametro. Commit skip CI.


**E-INT2a (11/12):** collegamento sperimentale 2D a LVGL con prova di parità frame per frame, non offload autonomo. Capability bit20 `RenderParityTrial` distinta e mutuamente esclusiva lato telefono da bit19 Shadow (mai visualizzato); bit18 live resta riservato. Firmware già opt-in `-RenderShadow`, nessun nuovo parametro launcher. Diagnostica Android selettore Legacy (default), Shadow BLE, Offload 2D prova di parità; riconnessione richiesta al cambio modalità, stop stream immediato e camera scade entro freshness budget. Producer diagnostico riutilizzato (1x, envelope nominale senza proof). `prepare_parity_trial` separa validazione strutturale da proof semantica, genera geometria locale e confronta con frame legacy completo: conteggi, ordine, ogni vertice route/road (<=1 px/asse, <=0.5 px subpixel se abilitato), classi/span, marker/indici, visibilità alert, zoom. Mantiene HUD, heading e signature legacy. Render task seleziona scratch locale soltanto se coincide e nuova verifica sessione/cache/route/map al lock LVGL via try_lock state_mutex (mai in attesa, nessuna chiamata LVGL sotto state_mutex); invalidazioni concorrenti mantengono semantica del fallback legacy, non è ancora handoff autonomo. Altrimenti applica legacy. Log `RENDER_PARITY accepted/fallback/last/applied/camera` ogni 2s; result 0 ok,1 invalid,2 counts,3 route,4 roads,5 spans,6 waypoint,7 alert,8 zoom; last0 con applied0 = confronto OK ma handoff rifiutato. Test native positive/mismatch e handshake + Kotlin capability aggiunti, NON compilati/eseguiti. Shadow bit19 continua solo probe. Mancano copertura/trim/alert/zoom e handoff indipendente per bit18, raster prospettico e A/B reale; questa prova calcola entrambi i frame quindi non è misura del risparmio. Prossimo checkpoint: build/test consolidati e qualifica BLE/2D, poi E-INT2b live proof. Utente conferma reinstallazione launcher completata. Nessun flash, clock change, merge o CI intermedia.

**Prima build E-INT2a (11/12):** Android OK riferito dall'utente; ESP32 fallisce in moto_perf_telemetry.cpp (#error runtime stats e TaskStatus_t.xCoreID). Trovato sdkconfig versionato con trace/stats disabilitati nonostante perf defaults; la causa precisa della divergenza post-reconfigure sul PC non è osservabile dal repo. Allineati sdkconfig e sdkconfig.perf.defaults alle sei opzioni richieste (trace, formatting, generate, ESP_TIMER, U64, COREID); controllate dipendenze nel Kconfig ESP-IDF v5.5.6. Nessun cambio clock/render/telemetria/launcher. Verifica statica dei sei setting, ricompilazione Windows pendente. Se persiste verificare build/config/sdkconfig.h e cache SDKCONFIG prima di pulire build. Commit skip CI.


**E-INT2b.1 (11/12):** build Android/ESP OK; primo test seriale bit20 RX status0 ready1, camera7/17/27 ~5 Hz, age539/541/587 ms, last8 zoom, accepted0. Legacy3.58x vs producer1x. Utente conferma riconnessioni forzate. Collegato ZoomSession JNI esistente al RenderShadowStream, usa finestra BLE e flag vero del NavPresenter, no stabilizzatore extra UI Android, rilascio sessione su invalidazione/disconnessione, JNI assente => fallback; cadenza200ms invariata. Test JVM con factory iniettata (3.58x Q12, 1x flag attivo, rilascio e unavailable), non eseguiti. Eventi RAM/BLE 13 parity,14 RX,15 probe,16 zoom aggiunti in BASE/DEBUG (stessa ABI, niente flash); legenda ZIP, contatori guidata sola, ultimo codice non istogramma. Zoom target/local Q12 e legacy x100; no coordinate nuove. Confronto ancora doppio: possibili differenze cadenza/pose/hold/route window; nessuna tolleranza allentata. Bit18, proof coverage/progress/alert e 2.5D pendenti. Nessuna modifica heartbeat, clock, launcher o stabile. Prossimo: rebuild entrambi, BASE e modalità parità dopo reconnect; navigazione attiva da fermo 30s e ZIP completo. Commit skip CI.

**Collaudo E-INT2b.1 (11/12):** seriale 28 finestre parity: 62 accettati, 285 fallback; ultime 5 finestre 62/62 (10s), applied1. 21 finestre last3, una last4, una iniziale last1; last è ultimo risultato, non istogramma. Inizialmente legacy3.46x vs Android4x (Q12=9332), poi legacy3.55x e Android3.55x (Q12=8282) e parità. Flags7 già coerenti, nessun last8. ZIP BASE contiene legenda ma nessun evento13–16: decoder Kotlin filtrava 1..12. Esteso a1..16 mantenendo reserved0; test aggiunto per eventi nuovi/invalidi, non eseguito. Solo Android da ricompilare per fix diagnostica; firmware invariato. Zoom stateful ancora da allineare, niente offload autonomo/clock. Commit skip CI.

**E-INT2b.2a (11/12) — allineamento profilo zoom:** causa concreta di divergenza trovata nel codice: `app_main.cpp` ESP32 attiva curve zoom (boot curve=1) ma non `geometry_aware_zoom_enabled`; il JNI Android attivava entrambi (local_bend Nov17 può aumentare a4x). Primo test b.1: legacy3.46 vs telefono4x, 62 frame accepted finali dopo convergenza 3.55x. JNI `nativeCreateZoom(geometryAware)` separa i profili, `ZoomSession()` mantiene default true per UI Android, `NativeRenderStreamZoom` false per firmware qualificato (curve=true), usa origin esatta della RouteGeometry BLE per zoom invece della posizione LocalRenderFrame, lascia camera/fix/motion invariati. Sintetico 90° a24m, distanza manovra18m, test native distingue 3.46x embedded e zoom superiore Android; non eseguito. Nessuna modifica firmware, wire, fallback o tolleranza; non pretende uguaglianza dei hold/pose, resta differenza cadenza/predizione/IMU. Profilo specifico al firmware corrente curve=1; per altre configurazioni futura negoziazione profilo. Accorpata correzione decoder f528efb. Prossimo: solo Android, mantenere ESP32 60497b9 già installato, BASE, Offload 2D reconnect, ripetere percorso da fermo 45–60s e ZIP. Se ancora rifiuti analizzare scala e posa, prima di proof/autonomia. No CI/merge.

**12/12 — E-INT2c.1, separazione geometria/posa:** report collaudo b.2a da fermo 405/425 accettati (97.8% a regime), zoom sincronizzato; report mattutino in movimento 11/31649, fallback regolare, nessun passaggio autonomo. Aggiunto probe diagnostico su ultima elaborazione della finestra parity ~2s, solo BASE/DEBUG e fallback, dopo unlock LVGL; candidato normale/criteri/handoff immutati. Retain origine/revisione MapScene legacy e copia con render_snapshot; scena V1 non porta origine, verifica compatibilità di TUTTI punti stradali ordinati e span con quantizzazione 1/8m prima di ricostruire posa comune. Nessuna deduzione se map basis non verificabile; quantized match non prova provenienza o copertura. Probe usa centro legacy predetto, heading fused, scala/flag/anchor legacy quantizzati, stesso comparatore, scratch non pubblicato; raw_route counts/points/match, delta posizione cm (modulo), heading cdeg e scala Q12. Cache ViewStatus distingue no scena/attesa/expiry mantenendo gate identico; expiry reason persistente fino a nuova scena/camera. Eventi RAM/BLE 17/18, legenda ZIP e decoder Android 1..18, nessun wire change/coordinate log/flash. Aggiunti test native pose vs scene, missing basis e cache status e test Kotlin decoder; non eseguiti. Campioni non istogrammi e logging ring non lossless. Prossimo: c.1 collaudo e adattatore replay da log mattutino prima di cambiare predictor o churn; launcher Replay+Shadow attualmente incompatibili, non chiedere replay ESP embedded non adattato. Nessun cambio clock, zoom, BLE scheduling, 2.5D, stable o bit18. Commit skip CI.

**12/12 — E-INT2c.4a replay parity adapter:** dal ZIP mattutino verificati localmente 814 fix, 3112 snapshot, 604 route, 139 scene, tempi monotoni, max24 route points/147 road points/20 spans, 3110/3112 snapshot con ultimo fix-event age<=1500ms, stima conservativa fixture intera 508552B (<1MiB). Replay-v1 NON contiene origine MapScene, veri messaggi offload, IMU grezza, marker/alert completi o esatti timestamp GNSS/BLE. Generatore aggiunge età relativa all'ultimo fix-event, sentinel65535 se sconosciuta; hash fixture cambia. Combinazione opt-in -BenchScene Replay -RenderShadow ora abilita MOTO_ESP_REPLAY_PARITY, cache separata, producer C++ diagnostico ricostruito (non vero producer Kotlin) a max5Hz, origine sintetica stabile per revisione da route anchor, stessi punti ordinati, envelope +/-120m, zoom profilo embedded, LocalCameraMotion senza IMU, nessun GATT/ACK/ritardo link simulato. Replay usa tempo reale playback; non bit-exact determinismo scheduling. Parità normale ogni frame elaborato e aligned ogni ~2s, contatori cumulativi e REPLAY_PARITY_DONE, display sempre legacy, nessun risparmio misurato. Test native/fixture aggiunti, non compilati/eseguiti. Solo fixture privata nel build ignorato, mai commit GPS; dopo replay ripristinare firmware normale Shadow. Prima di strada compilare anche Android per decoder17/18. Commit skip CI. Non modifica predictor, clock, tolleranze, stable, autonomous. Prossimo: eseguire replay Standard stesso ZIP, seriale completo; confrontare normal/aligned e successivamente test fisico rigido con BASE.


**E-INT2c.2a — shared pose trial (12/12):** replay fdbf454: 168/4681 independent, 57/59 aligned, zero missing, 606/606 events, 120021ms. Bit20 now uses the existing ESP32 predicted origin, fused heading and applied legacy zoom; received camera is still freshness/identity gate, all ordered roads/basis and raw route match required, strict pixel comparator and handoff unchanged. Bit19 independent probe unchanged. Replay adapter uses same shared-pose policy, no independent motion follower; display remains legacy. Event17 now reports shared-pose result, event18 no longer emitted in bit20. No wire or Android change. Full legacy projection and per-frame basis checks remain in this qualification step; not autonomous nor a performance benchmark. Future separate pose/zoom from projection, validate scene at commit, preserve fallback. Replay reconstructed, no actual BLE or IMU. Native bridge regression uses deliberately different phone pose; tests not executed. Repeat same Standard replay, then rebuild non-replay ESP32 and Android for road BASE. No stable merge, skip CI.


**E-INT2c.2b — geometry memo:** replay 75c033d: 3795/4120 (92.11%), 325 mismatches, 0 missing, 54/54 eligible aligned samples, 606/606 events, 32.95 FPS, projection+diagnostic 8415us. Separate static ordered geometry validation from dynamic pose validation. Render-task memo retains immutable scene shared ownership, route sequence, map mutation serial, basis/revision/counts; caches positive and negative geometric results only. Invalidates on replacement, no view, replay reset; freshness, navigation validity, pose bounds, full pixel comparator and handoff remain per frame. Replay uses same memo and emits REPLAY_GEOMETRY_MEMO checks/hits. No protocol change, no autonomous permission, no change to motion or scene cadence. Regression tests updated, not executed. Repeat identical Standard replay to quantify overhead reduction; no Android rebuild or launcher reinstall for replay. [skip ci].


**E-INT2c.3a — scene change scheduling:** c.2b replay 4307/4696 (91.72%), 216 checks/4480 hits, 4321us, 34.60 FPS, 606/606. Bit20 Android geometry changes (ordered route/markers or map content/basis) bypass 200ms camera-only offer throttle on next navigation offer. Same producer key deduplicates unchanged geometry. Sender stages newest matching camera before scene ACK, dispatches only after matching committed identity, clears staged camera on replacement/reset, retains fix age at actual send, legacy FIFO/control priority unchanged. Bit19 behavior unchanged. Replay bypasses camera throttle on route/map mutation serial change; retries bounded by cadence, same freshness and strict comparator. Reconstructed replay does not test actual BLE ACK latency. No new wire fields, no geometry truncation or tolerance changes, no autonomous mode. Tests added/updated, not run. Repeat Standard replay (ESP32 only), then update Android and flash non-replay ESP32 for live BASE test. Further wire revision synchronization/priority changes deferred until actual live evidence; no stable merge. [skip ci].


**E-INT2c.3b — handoff diagnostics (12/12):** live road results supplied by user: 7570/23352 and 9985/30173 accepted, 32.42% and 33.09%; second device fixed, median FPS 36.76, heap min 40.22 KiB, no TE timeout reported. Replay 100% reported separately. First failing handoff guard now counted per reporting window (event 19), cache current check exposes invalid/scene/camera/clock/expiry with identical predicates; event 20 samples fix age at RX/view/handoff for owned camera. BASE/DEBUG export decoder and legend updated. No thresholds, fallback, pose, protocol geometry or scheduling changes. Android UI mode, BLE stage timing and predicted displacement remain follow-up instrumentation. No build/test run. Roadmap priority: 240 MHz baseline, richer roads and longer route, 2.5D roads only 200–250%, target stable 30 FPS, autonomy measured later; 160/80 MHz optional. No merge to valhalla.


**E-INT2c.3c/3d (12/12):** diagnostic event 21 samples measured-to-predicted displacement (cm) and signed scene margins (1/8 m) only for quantizable poses with checked road basis; no change to predictor. Android logs producer build time (sampled), offer-to-dispatch age (includes preparation), write duration and matching ACK latency (early ACK marked -1 for write-to-ACK), plus actual LiveRenderOffload perspective on entry/change. Scene/reset timings logged per dispatch, camera sampled every 3 s. Retry queue age unknown (-1). No change to scheduling, ACK policy, freshness, rendering, wire geometry or stable branch. Compile/test pending; compare same route in 2D and 250% with BASE, fixed device and normal non-replay firmware. No energy claims. [skip ci].


**E-INT2c.3e Android build follow-up (13/12):** user reports compile successful with three redundant safe-call warnings, 563/564 unit tests passing; renderDiagnosticEventsSurviveDecode fails because old fixture still rejects event 19. Test now explicitly covers events 19–21, rejects 0/22 and nonzero reserved (including event 21). Removed redundant safe calls in LiveRenderOffload, relying on the compiler-confirmed sameRoute smart casts. No change to decoder, rendering behavior, ESP32 or wire format. Rerun Android build/tests before road trial. Fix not compiled in this session. [skip ci].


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
