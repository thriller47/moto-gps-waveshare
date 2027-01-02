# RC6 — compatibilità online, solo Android

Base RC5 af268d6bd504fefe917c127901d3231427bd7fe3; valhalla invariato.
Nessuna variazione al firmware RC5, bonding, protocollo, modelli, mappe,
wrapper o lettore Next-only. APK standard: 1.0.2-C7b6.5-RC6.
Non serve ricompilare o riflashare ESP32. Nessun merge o CI durante il gate.

## 1. Prima di cambiare APK (PowerShell)

Fermi, navigazione e download terminati, ZIP RC5 già esportato. Se il
test precedente online-only è ancora isolato, recuperare gli originali
**prima** di installare RC6:

~~~powershell
Set-Location C:\MotoGPS\moto-gps-waveshare
.\online-only.ps1 Stato
# Soltanto se isolamento attivo o parziale:
# .\online-only.ps1 Ripristina
.\online-only.ps1 Stato
~~~

Richiesti NORMALE su entrambi i volumi, pacchetti riconosciuti e una
verifica di routing offline da fermi. Se il ripristino fallisce, inviare
output e non cambiare APK, non cancellare journal. Se si proviene da
MN13, recuperare V4 con mn09.ps1 Ripristina solo se trattenuta, poi
mn09.ps1 V4 prima dell'APK standard. Con RC5 standard non serve cambiare
flag Next.

~~~powershell
moto-android debug-gemini
Set-Location C:\MotoGPS\moto-gps-waveshare
.\online-only.ps1 Isola
.\online-only.ps1 Stato
~~~

Il launcher esegue testDebugUnitTest e assembleDebug prima di installare;
conservare log build. Richiesti ISOLAMENTO COMPLETO e tutti i percorsi
attivo=no sui due volumi prima di riaprire app. Lasciare rete attiva,
legacy attivo, shadow/offload OFF. Il firmware resta RC5 già provato.

## 2. Da fermo

- Ricerca vocale di un distributore vicino, un bar/caffè in una località,
  un ristorante. Verificare elenco per categoria, distanza e selezione
  corretti anche su zona non consultata. Un riferimento esplicito vicino
  conserva 1/3/5 km; la ricerca ordinaria 15/30 km. Niente allargamento
  indiscriminato. Nei log AI_POI_CATEGORY index=false online=OK,
  candidates>0 per un risultato valido; AI_POI_RESULT error=false.
  Zero risultati realmente vuoti non significa rete guasta.
- Staccare Internet mantenendo BLE, da fermi: una nuova ricerca senza
  cache non deve mostrare un POI inventato o confondere l'assenza dei
  dati con una destinazione valida. Ripristinare la rete e ripetere.
  AI_POI_CATEGORY online=UNAVAILABLE quando la richiesta categoriale
  fallisce dopo avere confermato il centro; un errore precedente di
  geocodifica è distinto.
- Avviare libera in zona senza tile preesistenti. GPS fresco e da fermo:
  premere **Scarica zona**. Verificare comparsa progressiva delle strade
  e delle strade su ESP32; OFM_FREE_AREA phase=start, complete, numero
  tile <=49; nessun caricamento automatico dai fix GPS. Provare di nuovo
  a stessa posizione: tile già presenti non si riscaricano. Se si prova
  annullamento, usare il pulsante da fermi; le tile già salvate restano
  valide. Ripetere dopo ritorno della rete. Cache condivisa con il
  corridoio guidato; nessuna modifica a MotoMap/Next.
- SpeedPack non installato e preferenza diagnostica attiva: lasciare
  libera aperta almeno 30 s; atteso FREE_SPEEDPACK_UNAVAILABLE
  reason=pack_missing una volta per sessione foreground, zero
  FREE_SPEEDPACK_ERROR per assenza del file, nessun falso avviso.
- Verificare layout verticale/orizzontale, tasti Termina, Giorno/Notte.
  Scarica zona non disponibile Next-only; nessuna richiesta automatica.

## 3. Breve strada ed esito

Solo se banco positivo: navigazione libera entro area scaricata, poi
guidata con tappa, ricalcolo voluto, salto Android/ESP32 e arrivo.
Per una zona nuova fermarsi e scaricarla; non operare lo schermo in marcia.
Scaricare solo su richiesta è deliberato: i [termini OpenFreeMap del
19/12/2026](https://openfreemap.org/tos/) prevedono aree offline avviate
dall'utente, massimo 3.000 tile/50 MB e massimo quattro richieste parallele.
RC6 usa al massimo 49 tile, 50 MB e una richiesta alla volta; non cerca
di aggirare i limiti con prefetch automatici. Per un percorso esteso
usare il corridoio o il MotoPack. Strade, limiti e avvisi dipendono
dall'effettiva disponibilità dei dati.

Soste intelligenti temporali con verifiche di deviazione, DEM, RoadDNA,
SpeedPack e Explorer offline non diventano dati online per effetto di RC6;
sono limiti/gate separati. Non dichiarare parità completa senza mappe.

Esportare ZIP da fermi prima del ripristino:

~~~powershell
.\online-only.ps1 Ripristina
.\online-only.ps1 Stato
~~~

NORMALE su entrambi i volumi, pacchetti e percorso offline verificati
da fermi. Solo successivamente eventuale build MN13 con -Mn06 e
mn09.ps1 Next; preflight e prova separati. Non cambiare APK/flag
durante isolamento.

Verificati 11 test JVM host con sorgenti reali delle unità POI/area,
slice del mapper e stub Android/JUnit senza HTTP; 9 fixture shell.
Non verificati build Gradle/Compose, PowerShell RC6, Android reale,
rete reale né release. Restano tutti i gate RC5 non chiusi; nessuna
integrazione automatica in valhalla.
