# Valhalla Next — pilot locale, 4 dicembre 2026

Il ramo parte da valhalla, non da display-adapter08. Non integra ancora street:
prima confronto motore contro baseline. Nessuna rigenerazione MotoPack, nessuna
modifica ai dati, al firmware o alle protezioni della navigazione.

## Provenienza e preparazione

Wrapper Rallista 0.6.6, motore upstream abbd278e78696df3ddb40388db770369ba7d7d19,
NDK Linux r29 29.0.14206865, vcpkg 9eec002df1cd109f8f104cd966a763daf9751489.
Le due librerie stripped sono nell'albero locale degli esperimenti WSL;
non vengono versionate. Lo script controlla gli SHA256 delle build testate,
scarica AAR e POM ufficiali 0.6.6, sostituisce le due entry JNI, verifica
byte per byte tutte le entry e conserva le dipendenze del POM. Il repository
Maven locale ha una versione distinta, non sovrascrive quella ufficiale.
Le altre ABI dell'AAR non vengono alterate ma sono escluse dal pilot Android.
Il download ufficiale e la risoluzione Gradle devono essere verificati sul PC.

Da WSL (anche senza cambiare checkout del repository Windows):

~~~bash
cd /mnt/c/MotoGPS/moto-gps-waveshare
git fetch origin valhalla-next
git show origin/valhalla-next:scripts/diagnostics/prepare_valhalla_next.py > "$HOME/MotoGPS/experiments/prepare_valhalla_next.py"
python3 "$HOME/MotoGPS/experiments/prepare_valhalla_next.py" \
  --artifacts "$HOME/MotoGPS/experiments/valhalla-mobile-street-hint/artifacts" \
  --output /mnt/c/MotoGPS/valhalla-next-maven
~~~

Da PowerShell, impostazione soltanto per la sessione corrente:

~~~powershell
$env:ORG_GRADLE_PROJECT_motoValhallaNextRepo = 'C:\MotoGPS\valhalla-next-maven'
moto-android valhalla-next -BuildOnly
~~~

Non installare ancora: verificare unit test, build, dipendenza risolta e APK.
Usare il percorso APK dal checkout Windows. Dalla root repository:

~~~powershell
cd C:\MotoGPS\moto-gps-waveshare
python scripts/diagnostics/check_android_16k_elf.py platforms/android/app/build/outputs/apk/debug/app-debug.apk
~~~

Controllare anche ZIP alignment con zipalign -c -P 16 -v 4 (SDK Build Tools).
Controllare che nell'APK esista una sola libvalhalla-wrapper.so per ABI,
che i due SHA corrispondano alle build stripped e che non siano presenti
altre ABI. Se l'AGP altera i byte, indagare prima dell'installazione.
Eseguire adb install -r con la stessa firma dell'APK attuale (non disinstallare
per aggirare un errore di firma). Il launcher normale permette l'aggiornamento
in-place e conserva mappe e dati, ma non deve sostituire l'audit iniziale.

## Rollback

~~~powershell
Remove-Item Env:ORG_GRADLE_PROJECT_motoValhallaNextRepo -ErrorAction SilentlyContinue
moto-android valhalla-next
~~~

Senza la proprietà Gradle usa Valhalla Mobile 0.6.6 ufficiale; nessuna modifica
della configurazione globale. Non usare il pilot in guida prima del collaudo.
Nessuna CI finché le librerie sperimentali sono locali; la CI ordinaria continua
a usare il motore ufficiale.

## Collaudo

Offline e senza hint: apertura grafo V6, auto/Touring/Panoramico, percorsi lunghi,
waypoint, anelli/Explorer, ricalcoli, esclusione traghetti, trace Road DNA,
altimetria, arrivi/snap e comandi BERTino. Confrontare tempi e geometrie rispetto
al motore ufficiale. Controllare logcat per JNI/crash e test anche x86_64 se
disponibile. Solo dopo esito positivo si introdurrà l'hint, con fallback selettivo
per gli indici rifiutati, verifica delle geometrie e mantenimento delle protezioni.
Il fallback upstream conserva il nome errato nella manovra di arrivo: non
considerarlo un fallback applicativo completo.

## Fase 2 — Street-name hint

Il pilot senza hint è stato confermato dall'utente, inclusi hash e audit 16 KiB.
Con la proprietà motoValhallaNextRepo attiva la nuova build abilita automaticamente
hint offline per soli risultati Photon di tipo strada/civico (nome canonico, non
query o indirizzo formattato); nessun hint sul GPS, POI, città o server HTTP.
Raggio 100 m, score minimo 0,6, guardia generale 300 m invariata. Si verifica
original_index, street_matched, score e endpoint reali; al massimo un retry,
conservando gli hint confermati. Errore motore: retry senza hint. Un secondo
risultato non confermato non viene accettato. Per le tappe entrambi gli endpoint
sono entro 100 m e tra loro entro 10 m. Il rilevamento arrivo e tappe mantiene
40/60 m ma usa l'accesso stradale solo se l'hint è stato validato. Il nome e
le coordinate originali restano nel piano; dati legacy senza hint compatibili.
Diagnostica VALHALLA_STREET_HINT contiene conteggi/indici, non nomi o coordinate.

Da PowerShell, con le librerie già preparate:

~~~powershell
$env:ORG_GRADLE_PROJECT_motoValhallaNextRepo = 'C:\MotoGPS\valhalla-next-maven'
moto-android valhalla-next -BuildOnly
~~~

Ripetere audit hash/ELF/zipalign e installazione in-place. Verificare indirizzi
reali cercati a mano e via voce, tappa e arrivo, ricalcolo e skip, tour salvati,
POI/città senza hint, assenza di traghetti, fallback e rollback. Per audit ELF
usare python3 da WSL se Python Windows non è disponibile. Nessun CI o merge
prima del collaudo esplicito; test JVM e compilazione ancora da eseguire.
