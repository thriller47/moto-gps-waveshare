# Valhalla Next — distribuzione congelata

## Stato e provenienza

Ramo valhalla-next da valhalla, separato da display-adapter08. Il pilot locale
senza hint è stato collaudato sul Samsung; il secondo APK con hint registra
9/9 richieste, 14/14 hint, tutte offline, nessun fallback. Restano le prove di
fallback sul dispositivo, percorso senza hint nella stessa sessione, arrivi,
tappe e ricalcolo su strada. Nessun aggiornamento MotoPack o firmware.

Wrapper [0.6.6](https://github.com/Rallista/valhalla-mobile/tree/0.6.6);
motore [abbd278e78696df3ddb40388db770369ba7d7d19](https://github.com/valhalla/valhalla/tree/abbd278e78696df3ddb40388db770369ba7d7d19);
NDK Linux r29 29.0.14206865, vcpkg 2026.10.16/baseline
9eec002df1cd109f8f104cd966a763daf9751489. SHA256 native stripped:
ARM64 4dcb49f7c607919a19160925b6e5c0adb99764e9f7fbca02136f8e50ec07fb3c;
x86_64 1a6cc12183a09183fb34c6295d2196fb5c7fc544d39d7832e3c8563bb0a7ff0e.

## Fase 3: acquisire il pacchetto già collaudato (una sola volta)

Il bundle è stato pubblicato sul ramo valhalla-next (c3acf650). 214 file
verificati più manifest, 6/6 test. Build autonoma, hash JNI e avvisi APK,
ELF 10/10, zipalign 16 KiB, installazione e funzionamento confermati.
I comandi di acquisizione sotto sono solo per riprodurre il pacchetto in
un checkout senza bundle; non sovrascrivere quello pubblicato. Il default
fallisce esplicitamente se il bundle è assente o non coincide con
SHA256SUMS; niente fallback silenzioso.
Il pacchetto Maven è in third_party/valhalla-next/maven, versione
0.6.6-moto-abbd278e, con POM del pilot. Non si rigenera l'AAR né si
ricompila il motore. Sono inclusi gli avvisi di wrapper, Valhalla,
submodule, vcpkg target e NDK dagli alberi esatti di build, più provenance.
Lo script raccoglie avvisi, non costituisce una certificazione legale:
verificare la completezza rispetto alle dipendenze effettivamente collegate
e alle licenze prima della distribuzione. Gli avvisi sono anche asset APK.

Da PowerShell, con checkout pulito (salvare eventuali modifiche):
~~~powershell
cd C:\MotoGPS\moto-gps-waveshare
git fetch origin
git switch valhalla-next
git merge --ff-only origin/valhalla-next
wsl
~~~

Da WSL:
~~~bash
cd /mnt/c/MotoGPS/moto-gps-waveshare
python3 scripts/diagnostics/valhalla_next_bundle.py stage \
  --experiment "$HOME/MotoGPS/experiments/valhalla-mobile-street-hint" \
  --local-maven /mnt/c/MotoGPS/valhalla-next-maven \
  --ndk "$HOME/android-sdk/ndk/android-ndk-r29"
python3 scripts/diagnostics/valhalla_next_bundle.py verify
du -sh third_party/valhalla-next
git status --short
~~~

Lo script non sovrascrive un bundle esistente e non esegue git add/commit.
In caso di errore sui notice, non aggirare il controllo: verificare i
file originali. Per il solo submodule libosmium/test/data-tests/osm-testdata
al commit ecfdeb0d5ffcfcb60939651d517d5d7d1bb041a3, il README originale
dichiara i file public domain e costituisce l’avviso di licenza. Viene
copiato soltanto il README, non il dataset di test. Sono esclusi anche i soli
checkout di test vtzero/test/mvt-fixtures (a351144a7aa6ca4b826295cd4454cd4ce3a6f71f)
e il suo submodule vector-tile-spec (452ef14841f3e1288de8b355f722682b63c1b13f).
mvt-fixtures è una suite di fixture MVT (ISC dichiarata nel package.json);
include tile reali, quindi non ne vengono copiati file. Le tre revisioni
esatte restano nella provenance; nessuna esclusione generica di directory
test. Le licenze di vtzero e libosmium rimangono obbligatorie. Le altre
librerie e revisioni restano soggette al controllo ordinario. Dopo revisione dei file e consenso a pubblicare, aggiungere
soltanto third_party/valhalla-next e fare push con [skip ci]; controllare
prima dimensioni e assenza di dati estranei. Nessuna CI finché autorizzata.
Il manifest e i due pin JNI vengono verificati in Gradle; la CI verifica
inoltre l'APK, avvisi inclusi, insieme agli audit ELF/zipalign già presenti.

## Build normale su qualsiasi PC (dopo pubblicazione dei binari)

~~~powershell
Remove-Item Env:ORG_GRADLE_PROJECT_motoValhallaNextRepo -ErrorAction SilentlyContinue
Remove-Item Env:ORG_GRADLE_PROJECT_motoValhallaOfficial -ErrorAction SilentlyContinue
moto-android valhalla-next -BuildOnly
~~~

Da WSL per l'audit dell'APK:
~~~bash
cd /mnt/c/MotoGPS/moto-gps-waveshare
python3 scripts/diagnostics/valhalla_next_bundle.py verify --apk platforms/android/app/build/outputs/apk/debug/app-debug.apk
python3 scripts/diagnostics/check_android_16k_elf.py platforms/android/app/build/outputs/apk/debug/app-debug.apk
~~~
Eseguire anche zipalign -c -P 16 -v 4 da SDK Windows. Installare con adb
install -r e stessa firma, senza disinstallare né cancellare le mappe.
La CI ordinaria usa Next per default e controlla i pin nell'APK. Non
pubblicare una build con bundle incompleto.

## Rollback esplicito (solo build locale)

~~~powershell
$env:ORG_GRADLE_PROJECT_motoValhallaOfficial = 'true'
moto-android valhalla-next -BuildOnly
Remove-Item Env:ORG_GRADLE_PROJECT_motoValhallaOfficial
~~~

Il rollback usa la dipendenza Maven Central 0.6.6 e disabilita l'hint;
la proprietà precedente motoValhallaNextRepo non è più usata. Nessun
cambio dei dati. Non cambiare i pin per aggirare un errore.

## Logica Street-name hint

Solo Next offline per risultati Photon di tipo strada/civico (nome
canonico senza civico), nessun hint sul GPS, POI, città o server HTTP.
Raggio 100 m, score minimo 0,6, guardia generale 300 m invariata.
Verifica original_index, street_matched, score e endpoint reali; massimo
un retry mantenendo gli hint confermati; errore nativo retry senza hint.
Un secondo risultato non confermato non viene accettato. Per le tappe
entrambi gli endpoint entro 100 m e tra loro entro 10 m. Soglie 40/60 m
invariate, applicate all'accesso validato solo per hint confermati.
Coordinate originali immutate; tour legacy compatibili. Diagnostica
VALHALLA_STREET_HINT senza coordinate o nomi.

## Riproduzione delle librerie (solo per nuove revisioni)

Clonare valhalla-mobile tag 0.6.6, inizializzare src/valhalla, checkout
detached del commit sopra e aggiornare i submodule dall'interno di
src/valhalla. NON aggiornare il submodule principale dal wrapper dopo il
checkout. Installare NDK r29 Linux, vcpkg tag 2026.10.16, bootstrap.
Impostare ANDROID_NDK_HOME, ANDROID_NDK_ROOT, VCPKG_ROOT e
VCPKG_MAX_CONCURRENCY=4. Eseguire ./build.sh --android arm64-v8a e
./build.sh --android x86_64, strip --strip-unneeded su copie e verificare
JNI, ELF LOAD, dipendenze e hash. Conservare log e originali di debug.
Lo script prepare_valhalla_next.py ricava dal Maven ufficiale AAR/POM
del pilot, sostituendo soltanto le due JNI e verificando ogni entry.
Non promettiamo build bit-riproducibili fra toolchain/host diversi:
la distribuzione usa i byte esatti già collaudati; aggiornare con nuova
versione e nuovi pin solo dopo collaudo. Nessun merge senza consenso.
