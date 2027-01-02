# RC5 — collaudo consolidato Android/ESP32

> Per RC6 usare [il piano RC6](RC6_COLLAUDO.md); questa procedura RC5 resta il riferimento per gate hardware e storico.

Base RC4 `db7581b5ebe1361f468fefe518b95fbc9da5b5d1`. Verificare HEAD RC5 annunciato prima delle build. `valhalla` invariato. APK RC5 e firmware RC5 devono essere provati **insieme**, non usare l'ordine RC4 di test con vecchio firmware: l'APK RC5 richiede bonding e il firmware precedente ha SMP disabilitato. Nessun cambiamento ai pacchetti o modelli. Nessun merge, CI o promozione durante il collaudo.

## Prerequisiti e comandi (PowerShell)

Da fermo: esportare ZIP diagnostico precedente, salvare APK/firmware e backup mappe, verificare V4 effettivamente presente. Se V4 isolata, eseguire `mn09.ps1 Ripristina` come nel [piano RC4 §1](RC4_COLLAUDO.md); non ripristinare se già presente. Prima di sostituire APK MN13: `mn09.ps1 V4` mentre l'APK MN13 è ancora attivo. Shadow/offload OFF e BERTino standard. Non disinstallare né cancellare NVS / mappe / Flash.

~~~powershell
Set-Location C:\MotoGPS\moto-gps-waveshare
git status --short
git fetch origin
git switch debug-gemini
git merge --ff-only origin/debug-gemini
git rev-parse HEAD
moto-android debug-gemini -BuildOnly
moto-esp32 debug-gemini -BuildOnly
~~~

Verifica dopo ogni comando: HEAD RC5, unit test Gradle, versione APK standard `1.0.2-C7b6.5-RC5` (versionCode invariato), config ESP32 CPU/PSRAM standard, `CONFIG_BT_NIMBLE_SECURITY_ENABLE=y`, `CONFIG_BT_NIMBLE_SM_SC=y`, `CONFIG_BT_NIMBLE_NVS_PERSIST=y`, legacy pairing disattivato. Non sovrascrivere sdkconfig locale: il launcher preserva il backup. Se config/build fallisce, inviare log completo. Eseguire anche release e verifiche bundle/ELF/zipalign/firma come [RC4 §2](RC4_COLLAUDO.md); non installare unsigned. Flash firmware con il normale ESP-IDF sul device/porta verificati, installa APK aggiornato con `adb install -r`, senza erase. Sconnettere il vecchio APK prima del flash, aprire quello nuovo dopo entrambe le installazioni.

## Gate a banco PRIMA della strada

1. Accendi ESP32, apri RC5 e connetti; accetta la richiesta di associazione Android. Verifica log ESP `link encryption ready` e Android `phase=ready`, navigazione e ricezione diagnostica. Just Works cifra ma non autentica il proprietario o il peer contro MITM. In caso di timeout o bond desincronizzato, salva log e fermati; non rimuovere soltanto uno dei due bond, non erasure NVS/Flash. L'ownership e il recupero selettivo restano da collaudare. Nessun dato di navigazione accettato prima della cifratura.
2. Verifica 3 riconnessioni automatiche (distacco breve, riavvio ESP32 e app), senza nuova richiesta di pairing sui bond validi; profilo display riconosciuto/diagnostica FPS, rotazione app. Controlla che la pausa caffè/closing e l'avviso tappa seguito dallo spegnimento funzionino; log `POWER_STACK` a riposo e prima power-off. Se no connessione stabile, niente strada.
3. Da fermo/replay: salto tappa da ESP32, secondo comando legittimo, ricontrollo dopo reconnect; nessun salto doppio. Preferenze + salvataggio/rotazione/ripresa, badge noto→ignoto→noto, giro manuale con snap documentato (P1-07). Radio 5 stop immediati e trend fino a 100 start/stop; 10 switch BERTino/C7 e ritorno BERTino, shadow OFF; misurare PSRAM/PSS come RC4.
4. Mappe: solo su copie controllate e con backup, verificare cancellazione/download/import/recovery DEM interrotto; nessuna manipolazione dei pacchetti attivi in strada. MotoPack non atomico resta gate aperto. Registrare PASS/FAIL/NON ESEGUITO.
5. Solo dopo pairing e prova da fermo positivi, breve percorso ordinario libero e guidato con tappe, rotonde, ricalcoli voluti, autovelox, badge, arrivo, fluidità. Fermarsi per comandi, reconnect provocati o esportazione. Salva uno ZIP diagnostico completo ed eventuale log seriale del banco. Non cambiare offload/shadow o MN13 durante la baseline; test MN13 separato dopo baseline (versione `-MN13-C7b6.5-RC5`).

## Consegna

HEAD, log build debug/release/ESP32 (incl. unit test), log primo pairing e reconnect, diagnostica completa, esito visivo e tabella dei test da fermo non eseguiti. Nessun merge automatico; audit finale sul delta RC5 e gate aperti. Se rollback, usare entrambi gli artefatti RC4 conservati, senza erase/disinstallazione; non considerare rollback di SMP un'azione ordinaria.

## Gate solo online senza pacchetti

Obiettivo: comportamento di una prima installazione senza MotoPack, SpeedPack e
cache stradale locale, mantenendo impostazioni, bond e modelli vocali. Eseguire
da fermi, con Internet disponibile e senza navigazione/importazioni/download in
corso. Esportare prima il precedente ZIP completo. Nessun erase, disinstallazione
o cancellazione dati. La prova non promuove MN13 o C7.

1. Prima di cambiare APK, se V4 è trattenuta (v4_held=true) ripristinarla con
   mn09.ps1 Ripristina. Se già attiva, non ripetere Ripristina. Selezionare V4,
   quindi installare il debug **standard** RC5 (senza -Mn06), mantenendo
   firmware RC5 già flashato e bond. Non usare Next-only: senza grafo non è
   una baseline online. Da PowerShell:

   ~~~powershell
   Set-Location C:\MotoGPS\moto-gps-waveshare
   .\mn09.ps1 Stato
   # Solo se v4_held=true:
   # .\mn09.ps1 Ripristina
   .\mn09.ps1 V4
   moto-android debug-gemini
   Set-Location C:\MotoGPS\moto-gps-waveshare
   .\online-only.ps1 Stato
   .\online-only.ps1 Isola
   .\online-only.ps1 Stato
   ~~~

2. Richiesti versione 1.0.2-C7b6.5-RC5, ISOLAMENTO COMPLETO e
   ISOLATO su entrambi i volumi; prima di riaprire, tutti i percorsi
   elencati devono avere attivo=no. Se errore, fermarsi, eseguire Stato
   e Ripristina; non avviare app con isolamento parziale.
3. Riaprire con rete attiva, legacy attivo, offload e shadow disabilitati.
   Verificare Mappe offline: nessun pack/routing/Photon/DNA/SpeedPack
   installato (cache OpenFreeMap vuota prima di una nuova richiesta).
   Verificare ricerca indirizzo con civico e POI in una zona non consultata,
   rotta semplice e con tappa, anteprima e ricalcolo, via testo e voce con
   il motore abituale. Controllare che ricerca e routing siano realmente
   online nel log: la sola mappa di anteprima non dimostra l'origine dei dati.
   Provare anello e sosta se i servizi rispondono. RoadDNA stradale offline,
   DEM e SpeedPack assenti: niente pretesa di parità per dati non installati.
   Verificare assenza di falsi badge/avvisi e degradazione comprensibile.
4. A banco: scollegare/ripristinare temporaneamente Internet mantenendo BLE
   attivo, verificare messaggi e recupero; nessun itinerario nuovo deve essere
   dichiarato calcolato offline senza grafo. Rete ripristinata e prova da
   fermo positiva prima di partire. Su strada: navigazione libera e guidata,
   strade grigie su Android/ESP32 (anche a una deviazione), ricalcolo voluto,
   salto tappa/arrivo, fluidità e BLE. Operare lo schermo solo da fermi.
   Annotare se il download OFM della rotta è richiesto: è una cache creata
   online durante la prova, non un pacchetto preesistente; non importare mappe.
5. Fermarsi, esportare ZIP diagnostico completo, quindi recuperare i dati:

   ~~~powershell
   Set-Location C:\MotoGPS\moto-gps-waveshare
   .\online-only.ps1 Ripristina
   .\online-only.ps1 Stato
   ~~~

   Stato NORMALE sui due volumi. Riaprire e verificare pack e percorso
   offline (rete disattivata solo da fermi). Per tornare dopo a MN13:
   moto-android debug-gemini -Mn06, poi .\mn09.ps1 Next e riavvio app,
   attendendo preflight. Non cambiare APK/flag mentre il test è isolato.

**Nota tecnica:** i dati originali sono rinominati, non copiati o cancellati,
sullo stesso volume; dopo il ripristino le cache generate durante la prova
sono conservate separatamente in .moto-online-retained-TIMESTAMP/generated
nel volume interno/esterno. Tenerle fino alla verifica del ripristino.
Lo script controlla i percorsi osmdroid noti e rifiuta una cache custom/condivisa
esplicitamente configurata; non manipola cartelle condivise con altre app.
Una eventuale cache di anteprima esterna non identificata non dimostra un
routing offline. Nessuna nuova installazione, importazione o operazione
pm clear durante l'isolamento. In caso di conflitto, non rinominare/eliminare
manualmente le cartelle di backup: inviare Stato e l'errore.
Verificato su 9 fixture host; PowerShell, ADB e filesystem Android da
collaudare sul dispositivo. Usare -Serial / -Adb se diversi dai default.
