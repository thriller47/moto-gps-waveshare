# Moto Chat GPS — Manuale operativo

**Aggiornato:** 2 gennaio 2027 · **Repository:** thriller47/moto-gps-waveshare · **Stabile:** valhalla · **Esperimento corrente:** debug-gemini.

Guida pratica per ricreare gli ambienti su un PC nuovo, aggiornare i checkout, compilare, installare, generare i dati offline e raccogliere diagnostica. Per decisioni, risultati e collaudi consultare [PROJECT_STATE.md](../PROJECT_STATE.md) e [ROADMAP.md](ROADMAP.md). Le procedure di laboratorio stanno in [MOTOMAP_NEXT.md](MOTOMAP_NEXT.md), [VALHALLA_NEXT.md](VALHALLA_NEXT.md), [ANDROID_RENDER_OFFLOAD.md](ANDROID_RENDER_OFFLOAD.md) e [ESP32_E0_BASELINE.md](ESP32_E0_BASELINE.md). Il [manuale precedente integrale (19/12)](https://github.com/thriller47/moto-gps-waveshare/blob/591df2864995cd8fcd8e37cc89347b5edfff65e9/docs/MANUALE_OPERATIVO.md) conserva i comandi e i risultati storici rimossi da questa guida.

**RC6 pre-merge:** seguire [collaudo RC6](RC6_COLLAUDO.md). APK RC6 solo Android, compatibile con firmware RC5 già flashato; nessun nuovo flash. Standard senza MN06, shadow/offload disabilitati. Prima di cambiare APK ripristinare un eventuale isolamento online-only e V4 trattenuta. [RC5](RC5_COLLAUDO.md) mantiene i gate hardware e pairing cifrato: non usare firmware pre-RC5, niente erase, disinstallazione o cancellazione mappe.

## 1. Comandi quotidiani e configurazione di riferimento

Aprire **PowerShell Windows** (prompt PS), non CMD o Ubuntu. I launcher aggiornano il checkout selezionato e interrompono la procedura se un passaggio fallisce.

| Operazione | PowerShell Windows |
| --- | --- |
| Android stabile: test, build, installazione | moto-android valhalla |
| Android MN13 / C7b.6.5 (debug) | moto-android debug-gemini -Mn06 |
| RC6 soltanto build Android standard (prima scelta) | moto-android debug-gemini -BuildOnly |
| Soltanto build Android sperimentale MN13 | moto-android debug-gemini -Mn06 -BuildOnly |
| ESP32 stabile: build, flash e monitor | moto-esp32 valhalla COM4 |
| RC5 soltanto build ESP32 standard | moto-esp32 debug-gemini -BuildOnly |
| Soltanto build ESP32 stabile | moto-esp32 valhalla -BuildOnly |
| Generazione MotoPack stabile | moto-motopack valhalla |
| Ripresa MotoPack (stesso branch/ambiente) | moto-motopack valhalla -Resume |
| Verifica e copia MotoPack già pronto | moto-motopack valhalla -CopyOnly |
| Simulatore WASM + server/browser | moto-simulator valhalla |
| Soltanto build WASM | moto-simulator valhalla -BuildOnly |
| Apertura CMD con ESP-IDF attivo | moto (se configurato, §4) |

| Elemento | Riferimento |
| --- | --- |
| Checkout Windows | C:\MotoGPS\moto-gps-waveshare |
| Checkout Linux separato | ~/MotoGPS/moto-gps-waveshare |
| WSL | Ubuntu-24.04, WSL 2 |
| Ambiente Python cartografico | ~/valhalla-env, pyvalhalla 3.9.3 |
| Sorgenti cartografiche | C:\MotoGPS\PBF = /mnt/c/MotoGPS/PBF in WSL |
| Output temporanei Linux | ~/motogps-build |
| Java Android locale | JDK 21 |
| Android | SDK 37, NDK 29.0.14206865, AGP 9.1.1, Gradle 9.3.1 |
| Firmware | ESP-IDF 5.5.6 (Windows), target esp32s3 |
| Scheda | Waveshare ESP32-S3-Touch-AMOLED-1.75C |
| Telefono di riferimento | Samsung, seriale ADB R5CXA3SF4QT |
| Porta seriale | COM4 sul PC di casa; default launcher COM3 |

I percorsi sono esempi del nostro ambiente; adattare utente Linux, SDK, porta e seriale al PC effettivo. Eseguire i comandi nell'ordine indicato, fermandosi su errori; i blocchi di installazione e recupero non sono tutti da eseguire ogni volta. Il checkout Windows serve ad Android/ESP32; il clone Linux serve a MotoPack, test host e simulatore. Per il wrapper Android sperimentale, Gradle usa anche WSL (§7). Non avviare build concorrenti nello stesso checkout e non aggiornare il clone Linux durante la generazione delle mappe.

## 2. Windows da zero: Git, repository, launcher

Installare Git for Windows (https://git-scm.com/download/win), preferibilmente con Git Credential Manager, e riaprire PowerShell. Facoltativamente installare Python 3 e GitHub CLI per gli strumenti diagnostici.

~~~powershell
winget install --id Git.Git -e
git --version
New-Item -ItemType Directory -Force "C:\MotoGPS" | Out-Null
Set-Location C:\MotoGPS
git clone --recurse-submodules --branch valhalla https://github.com/thriller47/moto-gps-waveshare.git
Set-Location C:\MotoGPS\moto-gps-waveshare
git branch --show-current
git submodule status --recursive
.\install-moto-commands.ps1
~~~

Eseguire il clone una sola volta, dopo aver installato Git. Se un comando fallisce, fermarsi. Autenticarsi quando richiesto; non mettere token nei comandi. Per lavorare su MotoMap Next, aggiornare il checkout come sotto. Non usare o ricreare main. Il clone non installa SDK, toolchain, mappe o modelli esterni.

### Aggiornare checkout e reinstallare launcher

Da PowerShell, con checkout pulito (cambiare il valore di branch per valhalla o un ramo di test autorizzato):

~~~powershell
& {
    $branch = "debug-gemini"
    Set-Location C:\MotoGPS\moto-gps-waveshare -ErrorAction Stop
    git status --short
    git fetch origin --prune
    if ($LASTEXITCODE -ne 0) { throw "Fetch fallito" }
    git switch $branch
    if ($LASTEXITCODE -ne 0) { throw "Cambio branch fallito" }
    git merge --ff-only "origin/$branch"
    if ($LASTEXITCODE -ne 0) { throw "Aggiornamento fallito" }
    if ((git rev-parse HEAD) -ne (git rev-parse "origin/$branch")) { throw "HEAD diverso da origin" }
    git submodule update --init --recursive
    if ($LASTEXITCODE -ne 0) { throw "Submodule falliti" }
    .\install-moto-commands.ps1
}
~~~

Chiudere e riaprire PowerShell. L'installer copia i launcher in %LOCALAPPDATA%\MotoGPS\launchers, salva il profilo e sostituisce il suo blocco, senza duplicarlo. Non compila nulla. Reinstallarlo dopo modifiche ai launcher, non a ogni build.

~~~powershell
Get-Command moto-android,moto-esp32,moto-motopack,moto-simulator
[System.IO.Ports.SerialPort]::GetPortNames()
~~~

Se l'esecuzione di script locali è bloccata, verificare la policy:

~~~powershell
Get-ExecutionPolicy -List
Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned
~~~

Solo se consentito dalla propria organizzazione: non aggirare policy di gruppo. Riaprire PowerShell.

I launcher Android/ESP32 ammettono solo una semplice modifica non in staging di platforms/esp32/sdkconfig: ne salvano una copia verificata in %LOCALAPPDATA%\MotoGPS\sdkconfig-backups e ripristinano la versione Git. Altre modifiche tracciate o revisioni divergenti bloccano il lavoro. Prima di un aggiornamento manuale esaminare git status; non usare reset --hard, git clean o cancellare sdkconfig senza backup. Non cancellare i dati del telefono per risolvere una build.

### Opzioni dei launcher

- Android: -Serial SERIAL seleziona un altro dispositivo, -BuildOnly non installa.
- ESP32: porta COM come secondo argomento, -BuildOnly non flasha. Chiudere prima i monitor; controllare la porta. I flag sperimentali vanno usati soltanto sul ramo che li supporta.
- MotoPack: -Threads 4 (default 2; verificare RAM), -Resume e -CopyOnly sono alternativi e richiedono lo stesso branch e checkout WSL della generazione.
- Simulator: -BuildOnly non avvia il server. MotoPack e simulatore accettano -Distro Ubuntu-24.04 (default).

## 3. Android: ambiente Windows, compilazione e installazione

### Prima configurazione

1. Installare Android Studio dal sito Android Developers, con supporto AGP 9.1.1 (Panda 3 Patch 1 o compatibile). Aprire **platforms/android**, non la root.
2. In SDK Manager installare SDK Platform 37, Platform-Tools (ADB), Build-Tools (35+ per zipalign), NDK Side by side 29.0.14206865 e CMake 3.22.1. Accettare le licenze richieste. Se necessario installare Android SDK Command-line Tools.
3. Installare JDK 21 completo, anche se Android Studio dispone di un JBR più recente; il launcher cerca JAVA_HOME, JBR e installazioni standard, poi imposta Java solo per la propria sessione. In Android Studio scegliere anche **Gradle JDK 21**. La CI usa JDK 17; non cambiare versioni per aggirare errori Mockito/Byte Buddy.

~~~powershell
winget install --id EclipseAdoptium.Temurin.21.JDK -e
~~~

Se JDK 21 si trova in una posizione personalizzata, impostare JAVA_HOME al suo percorso effettivo. Riaprire PowerShell. Il Gradle wrapper del progetto legge la versione 9.3.1: non installare Gradle separatamente.

### SDK e ADB

~~~powershell
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
Test-Path "$sdk\platforms"
Test-Path "$sdk\ndk\29.0.14206865"
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$adb = "$sdk\platform-tools\adb.exe"
& $adb devices
~~~

Se SDK personalizzato, sostituire $sdk. Il launcher privilegia sdk.dir valido in platforms/android/local.properties, poi ANDROID_HOME/ANDROID_SDK_ROOT, poi SDK standard. Correggere sdk.dir se punta a un vecchio PC; non cancellare altre proprietà. Per conservare ANDROID_HOME per l'utente: [Environment]::SetEnvironmentVariable('ANDROID_HOME', $sdk, 'User').

Sul Samsung abilitare Opzioni sviluppatore → Debug USB, usare un cavo dati e confermare la richiesta RSA. In adb devices deve comparire device (non unauthorized). Usare il seriale realmente visualizzato.

### Compilazione ordinaria

~~~powershell
moto-android valhalla
# Per il ramo sperimentale, invece:
# moto-android debug-gemini -Mn06
~~~

Il launcher esegue test/build e installa soltanto se tutto riesce. Android Studio può fare la stessa build debug; attendere Sync Project with Gradle Files. Per motomap-next predisporre anche l'ambiente WSL speciale (§7): non basta il solo SDK Windows.

### Recupero manuale (PowerShell)

Dopo l'aggiornamento Git del branch desiderato (§2), con JDK 21 e SDK configurati:

~~~powershell
& {
    Set-Location C:\MotoGPS\moto-gps-waveshare\platforms\android -ErrorAction Stop
    .\gradlew.bat --version
    if ($LASTEXITCODE -ne 0) { throw "Gradle non disponibile" }
    .\gradlew.bat testDebugUnitTest assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Build fallita: non installare" }
    $adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
    & $adb devices
    if ($LASTEXITCODE -ne 0) { throw "ADB fallito" }
    & $adb -s R5CXA3SF4QT install -r ".\app\build\outputs\apk\debug\app-debug.apk"
    if ($LASTEXITCODE -ne 0) { throw "Installazione fallita" }
}
~~~

Se la build è già eseguita e serve soltanto reinstallare un APK verificato, dalla cartella platforms/android:

~~~powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb -s R5CXA3SF4QT install -r ".\app\build\outputs\apk\debug\app-debug.apk"
~~~

Per un SDK personalizzato adattare anche $adb. Attendere BUILD SUCCESSFUL e Success. Non eseguire clean di routine. -r conserva le mappe e i dati con firma/versionCode compatibili: in caso di errore di firma consultare [guida firma APK](android-apk-signing.md), non disinstallare alla cieca.

### Verifica ELF/ZIP 16 KiB

L'APK usa compileSdk 37, targetSdk 35, minSdk 26, NDK r29 e zstd-jni 1.5.7-13. Il bundle Valhalla frozen 0.6.6-moto-abbd278e è versionato: per build stabili non rigenerarlo. Errori di allineamento ELF non si risolvono rigenerando il MotoPack.

Da PowerShell con Python 3 installato:

~~~powershell
Set-Location C:\MotoGPS\moto-gps-waveshare
py -3 scripts\diagnostics\check_android_16k_elf.py platforms\android\app\build\outputs\apk\debug\app-debug.apk
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\zipalign.exe" -c -P 16 -v 4 "platforms\android\app\build\outputs\apk\debug\app-debug.apk"
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" -s R5CXA3SF4QT shell getconf PAGE_SIZE
~~~

Adattare versione build-tools e percorso SDK. Attesi PASS per ogni ELF 64 bit, zero LOAD non validi, zipalign riuscito. L'audit frozen per la build stabile è descritto in [VALHALLA_NEXT.md](VALHALLA_NEXT.md); non applicare il pin ARM64 frozen all'APK debug MN06/MN08, che contiene volutamente una JNI sperimentale.

Per RC4 e successive verifiche consolidate ripetere su APK **release** (build
standard, non MN06). Da PowerShell, nella root repo, senza installare nulla:
~~~powershell
Push-Location platforms\android
.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease
$buildExit = $LASTEXITCODE
Pop-Location
if ($buildExit -ne 0) { throw "Build RC4 fallita: $buildExit" }
$release = "platforms\android\app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $release)) {
    $release = "platforms\android\app\build\outputs\apk\release\app-release-unsigned.apk"
}
if (-not (Test-Path $release)) { throw "APK release mancante" }
py -3 scripts\offline_nlu\verify_android_bundle.py --apk $release
if ($LASTEXITCODE -ne 0) { throw "Bundle BERTino non valido" }
py -3 scripts\diagnostics\check_android_16k_elf.py $release
if ($LASTEXITCODE -ne 0) { throw "ELF release non valido" }
py -3 scripts\diagnostics\valhalla_next_bundle.py verify --apk $release
if ($LASTEXITCODE -ne 0) { throw "Bundle Valhalla non valido" }
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\zipalign.exe" -c -P 16 -v 4 $release
if ($LASTEXITCODE -ne 0) { throw "ZIP release non allineato" }
~~~
Un APK unsigned serve solo alla verifica strutturale, non all'installazione.
Il collaudo installazione release richiede la firma compatibile con l'APK
già installato; non disinstallare per aggirarla. **Ripristinare V4 prima
di cambiare build/flag o tentare rollback** (sezione MN13). I controlli
release sono da eseguire in RC4, non già superati dal preflight host.
Per evitare duplicazioni dopo il launcher BuildOnly eseguire soltanto
assembleRelease con i flag standard espliciti come nel [piano RC4](RC4_COLLAUDO.md).


## 4. ESP32: ambiente Windows e firmware

### Installazione ESP-IDF 5.5.6

Installare ESP-IDF tramite installer Windows Espressif (https://dl.espressif.com/dl/esp-idf/), target ESP32-S3. Percorsi di riferimento, da PowerShell:

~~~powershell
Test-Path "C:\Espressif\frameworks\esp-idf-v5.5.6\export.bat"
Test-Path "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts\python.exe"
& "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts\python.exe" --version
~~~

Se install.bat non trova Python, soluzione già usata sul PC Windows:

~~~powershell
$env:IDF_TOOLS_PATH = "C:\Espressif"
$env:Path = "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts;$env:Path"
python --version
Set-Location C:\Espressif\frameworks\esp-idf-v5.5.6
.\install.bat esp32s3
~~~

Non ripetere install.bat a ogni avvio. Il launcher ordinario moto-esp32 attiva l'ambiente, compila il profilo di riferimento, flasha e apre il monitor. La CI utilizza IDF 5.5.5; non modificare l'ambiente locale solo per uniformarlo alla CI.

### Uso e recupero

Da PowerShell:

~~~powershell
[System.IO.Ports.SerialPort]::GetPortNames()
moto-esp32 valhalla COM4
~~~

Per aprire manualmente CMD con ambiente IDF:

~~~powershell
$env:IDF_TOOLS_PATH = "C:\Espressif"
$env:Path = "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts;$env:Path"
cmd.exe /k 'call "C:\Espressif\frameworks\esp-idf-v5.5.6\export.bat" && cd /d "C:\MotoGPS\moto-gps-waveshare\platforms\esp32"'
~~~

Da qui in poi il terminale è **CMD**, non PowerShell. Verificare idf.py --version; selezionare la versione ESP-IDF corretta.

Per avere il comando breve moto anche su un nuovo PC, preparare e aprire il profilo PowerShell (con backup), aggiungere questa funzione una sola volta e riaprire PowerShell:

~~~powershell
New-Item -ItemType Directory -Force (Split-Path $PROFILE) | Out-Null
if (Test-Path $PROFILE) { Copy-Item $PROFILE "$PROFILE.bak" -Force }
notepad $PROFILE
~~~

~~~powershell
function moto {
    $env:IDF_TOOLS_PATH = "C:\Espressif"
    $env:Path = "C:\Espressif\python_env\idf5.5_py3.11_env\Scripts;$env:Path"
    cmd.exe /k 'call "C:\Espressif\frameworks\esp-idf-v5.5.6\export.bat" && cd /d "C:\MotoGPS\moto-gps-waveshare\platforms\esp32"'
}
~~~

Salvare una copia del profilo prima di modificarlo. Per la normale build usare il launcher: i default CMake sperimentali e la migrazione sdkconfig dipendono dal branch. Per il recupero manuale, con checkout e sdkconfig appropriati, nel CMD aperto con moto:

~~~cmd
idf.py --version
idf.py -DSDKCONFIG_DEFAULTS="sdkconfig.defaults;sdkconfig.perf.defaults" build
~~~

Solo dopo build riuscita, con porta giusta e monitor chiuso:

~~~cmd
idf.py -p COM4 flash monitor
~~~

Se solo il flash era fallito, ripetere flash monitor senza ricompilare. fullclean soltanto per diagnosi della build, non tocca il telefono ma elimina gli output intermedi. I default non sovrascrivono un sdkconfig già esistente. Per errori telemetria/xCoreID verificare le quattro voci in sdkconfig.perf.defaults:

~~~cmd
findstr /B /C:"CONFIG_FREERTOS_GENERATE_RUN_TIME_STATS=" /C:"CONFIG_FREERTOS_RUN_TIME_STATS_USING_ESP_TIMER=" /C:"CONFIG_FREERTOS_RUN_TIME_COUNTER_TYPE_U64=" /C:"CONFIG_FREERTOS_VTASKLIST_INCLUDE_COREID=" sdkconfig
~~~

Tutte devono essere y nel profilo prestazionale. Conservare il backup prima di modificarlo.

### Flash dei binari già compilati (recupero da artifact)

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

## 5. GitHub Actions

[Project Build](https://github.com/thriller47/moto-gps-waveshare/actions/workflows/project-build.yml). Una sola CI consolidata a fine lavorazione quando autorizzata; mai per ogni commit. I job sono native, android, esp32; skipped non equivale a passed. Le modifiche solo Markdown/docs non richiedono build. Il push su motomap-next non è tra i trigger attuali.

Gli artifact ordinari includono ESP32-Firmware e Glimpse-MOTO-GPS-Android-Final.apk. Per avvio manuale autorizzato, pagina Project Build → Run workflow → branch esatto → caselle dei job desiderati. Artifact: controllare commit, branch e firma. Per scaricare da PowerShell con GitHub CLI installata e autenticata:

~~~powershell
gh run list -R thriller47/moto-gps-waveshare -b valhalla -w project-build.yml -L 10
# Sostituire ID_RUN con il numero effettivo:
gh run download ID_RUN -R thriller47/moto-gps-waveshare -n ESP32-Firmware -D C:\MotoGPS\ESP32-Firmware
~~~

## 6. WSL Ubuntu 24.04 da zero

### Installazione Windows (PowerShell amministratore)

~~~powershell
wsl --list --verbose
wsl --set-default-version 2
# Solo se Ubuntu-24.04 non è presente:
wsl --install -d Ubuntu-24.04
~~~

Riavviare se richiesto, avviare Ubuntu e creare l'utente Linux. Per entrare in WSL da PowerShell:

~~~powershell
wsl -d Ubuntu-24.04
~~~

### Ubuntu: strumenti base, clone separato e Python

~~~bash
sudo apt update
sudo apt install -y \
  python3 python3-venv python3-pip python3-dev \
  build-essential cmake pkg-config git zstd \
  libffi-dev libssl-dev
~~~


Non usare sudo pip o --break-system-packages. Per il simulatore installare anche nodejs e npm; per build native wrapper installare almeno ninja-build, curl, unzip, zip, tar, openjdk-21-jdk (oltre agli strumenti base); i requisiti di vcpkg possono dipendere dalla versione. Sono prerequisiti di partenza, non certificazione di una configurazione completa su PC nuovo.

~~~bash
sudo apt install -y nodejs npm ninja-build curl unzip zip tar openjdk-21-jdk
mkdir -p ~/MotoGPS
cd ~/MotoGPS
git clone --recurse-submodules --branch valhalla https://github.com/thriller47/moto-gps-waveshare.git
cd ~/MotoGPS/moto-gps-waveshare
git branch --show-current
git submodule status --recursive
~~~

Il clone si fa solo la prima volta. Mantenere compilazioni e dati intermedi nel filesystem Linux, non in /mnt/c. Per aggiornare in una nuova sessione (fermare prima generazioni/server):

~~~bash
cd ~/MotoGPS/moto-gps-waveshare
git status --short
# Se ci sono modifiche locali, fermarsi prima di continuare.
git fetch origin --prune
git switch valhalla
git pull --ff-only origin valhalla
git submodule update --init --recursive
git log -1 --oneline
~~~

Selezionare esplicitamente debug-gemini per il laboratorio MN10. Credenziali Git Windows e Linux possono essere distinte.

### Ambiente valhalla-env

Per nuova installazione, da WSL. Non cancellare un venv esistente e funzionante.

~~~bash
python3 --version
if [ ! -e "$HOME/valhalla-env" ]; then
  python3 -m venv "$HOME/valhalla-env"
fi
source "$HOME/valhalla-env/bin/activate"
python -m pip install --upgrade pip wheel
python -m pip install "pyvalhalla==3.9.3" osmium shapely
~~~

Per gli ambienti già configurati, riattivare e controllare prima di ogni generazione:

~~~bash
source ~/valhalla-env/bin/activate
which python3
python -m pip show pyvalhalla osmium shapely
python -c "import osmium, shapely, valhalla; print('Valhalla / osmium / Shapely: OK')"
for tool in valhalla_build_config valhalla_build_tiles valhalla_build_extract zstd; do
  command -v "$tool" || echo "MANCANTE: $tool"
done
~~~

I tool valhalla_build_* devono essere nel PATH. Diagnosi ulteriore: python -m valhalla valhalla_build_tiles -h. Non modificare la versione del pacchetto mentre il builder lavora o durante --resume. Se manca osmium/shapely, installarli nello stesso venv.

### Test host C++ e Python (solo se richiesti)

Da root del clone Linux, toolchain CMake/C++ attiva:

~~~bash
cmake -S . -B build/native -DMOTO_BUILD_WEB=OFF -DMOTO_BUILD_TESTS=ON
cmake --build build/native --parallel 4
ctest --test-dir build/native --output-on-failure
source ~/valhalla-env/bin/activate
python3 -m unittest discover -s scripts/offline_map -p 'test_*.py' -v
~~~

Sono test host, non sostituiscono Android/ESP-IDF o il collaudo sul Samsung.

### Ambiente NLU Python separato (solo ricerca, non necessario per l'APK)

La build normale usa gli asset V7.2 già congelati; C7b.6.5 è Kotlin e non richiede un addestramento. Per ricreare l'ambiente BERTino storico, senza eseguire generate/train/export, in Ubuntu 24.04, da un checkout coerente con l'esperimento:

~~~bash
sudo apt install -y python3.12 python3.12-venv
cd ~/MotoGPS/moto-gps-waveshare
# Solo se ~/motonlu-bertino-env non è già configurato:
bash scripts/offline_nlu/run_motonlu.sh setup
source ~/motonlu-bertino-env/bin/activate
python -m pip check
python -c "import torch, transformers, onnxruntime; print(torch.__version__, transformers.__version__, onnxruntime.__version__)"
~~~

Lo script setup fissa PyTorch CPU 2.7.1 e usa requirements.txt (Transformers 4.52.4, ONNX Runtime 1.22.1). Non usare valhalla-env per BERTino. Procedure e training precedenti: [README NLU](../scripts/offline_nlu/README.md), riferimenti ai branch storici da leggere come tali. Non alterare pesi congelati o benchmark indipendenti.

## 7. Ambiente nativo Valhalla Next / MN06–MN10 (debug-gemini)

Nella build stabile Android il bundle frozen è nel repository: nessuna compilazione Valhalla in WSL necessaria. Con -Mn06, Gradle avvia prepareMn06Wrapper: richiede un precedente albero Valhalla Mobile ARM64 già configurato con vcpkg e NDK Linux, distinto dal checkout Windows. Non usare un NDK Windows dentro WSL.

**Ricostruzione ambiente su PC nuovo (da verificare localmente):** riferimento [VALHALLA_NEXT.md](VALHALLA_NEXT.md), [MOTOMAP_NEXT.md §1](MOTOMAP_NEXT.md#1--build-android-col-launcher-abituale), script [prepare_mn06_wrapper.sh](../scripts/diagnostics/motomap_next/native/prepare_mn06_wrapper.sh). Il preflight pretende i pin sotto. Se l'ambiente esiste, saltare clone e build iniziale, non cancellare cache.

Installare NDK **Linux** r29, 29.0.14206865, nella cartella ~/android-sdk/ndk/android-ndk-r29 (archivio Linux dal sito Android Developers). Verificare source.properties e binario clang. In WSL:

~~~bash
mkdir -p ~/MotoGPS/experiments
cd ~/MotoGPS/experiments
git clone --branch 0.6.6 https://github.com/Rallista/valhalla-mobile.git valhalla-mobile-street-hint
cd valhalla-mobile-street-hint
git checkout --detach d03c3f51925f9e0211013a6e90a69dd216654810
git submodule update --init src/valhalla
git -C src/valhalla checkout --detach abbd278e78696df3ddb40388db770369ba7d7d19
git -C src/valhalla submodule update --init --recursive
# Non riallineare il submodule principale dal wrapper dopo il checkout.
~~~

Predisporre vcpkg al pin del bundle (tag 2026.10.16). Da WSL nella root del wrapper; se la cartella è già presente, ispezionarla prima di cambiare revisione.

~~~bash
cd ~/MotoGPS/experiments/valhalla-mobile-street-hint
# Solo se vcpkg non esiste:
git clone https://github.com/microsoft/vcpkg.git vcpkg
git -C vcpkg checkout --detach 9eec002df1cd109f8f104cd966a763daf9751489
./vcpkg/bootstrap-vcpkg.sh
~~~

~~~bash
export ANDROID_NDK_HOME="$HOME/android-sdk/ndk/android-ndk-r29"
export ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
export VCPKG_ROOT="$PWD/vcpkg"
export VCPKG_MAX_CONCURRENCY=4
grep Pkg.Revision "$ANDROID_NDK_HOME/source.properties"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" --version
git rev-parse HEAD
git -C src/valhalla rev-parse HEAD
git -C vcpkg rev-parse HEAD
./build.sh --android arm64-v8a
~~~

Solo dopo esito positivo controllare build/android/arm64-v8a/wrapper/CMakeCache.txt e vcpkg_installed (o percorso VCPKG_INSTALLED_DIR indicato nella cache). MN06 non scarica le dipendenze mancanti; crea un albero separato ~/motogps-build/MN06-wrapper-arm64. Non modificare l'AAR frozen e non ricostruire il TAR per risolvere un errore vcpkg. Se l'ambiente è in altri percorsi, prima della build debug da PowerShell impostare i percorsi Linux effettivi:

~~~powershell
# Esempio: sostituire /home/mod con il proprio HOME WSL
$env:MOTO_MN06_WRAPPER_ROOT = "/home/mod/MotoGPS/experiments/valhalla-mobile-street-hint"
$env:MOTO_MN06_NDK = "/home/mod/android-sdk/ndk/android-ndk-r29"
moto-android debug-gemini -Mn06
~~~

Non impostarli se i default funzionano. L'IDE e il launcher usano lo stesso task Gradle. Se il task si ferma, conservare il log da MN06, non solo il riepilogo. La ricostruzione completa di questo ambiente non è stata rieseguita durante la revisione del manuale.

## 8. MotoPack stabile e dati offline (WSL + PowerShell)

### Sorgenti e preparazione

La procedura ordinaria v4 rigenera i sei componenti coerenti dallo stesso estratto: MotoMap v4, Valhalla grafo V6, Photon SQLite v2, DEM, DNA turistico e DNA stradale. Nome MotoPack v4 e versione dei singoli componenti sono distinti. MotoMap Next V7/MN05d è un laboratorio a parte (§9), non va inserito nel pacchetto stabile.

Predisporre in C:\MotoGPS\PBF: italy-latest.osm.pbf, italy.poly (corrispondente all'estratto) e photon-italy.jsonl.zst (dump JSONL, non Lucene). Il builder non scarica questi tre input; non riusa il vecchio TAR Valhalla. Verificare provenienza, spazio su Windows e WSL.

~~~bash
source ~/valhalla-env/bin/activate
cd ~/MotoGPS/moto-gps-waveshare
ls -lh /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf \
       /mnt/c/MotoGPS/PBF/italy.poly \
       /mnt/c/MotoGPS/PBF/photon-italy.jsonl.zst
df -h "$HOME" /mnt/c
~~~

Servono spazio temporaneo per staging e vecchia build; salvare il vecchio pack se necessario per rollback. Non cambiare branch, input, venv o output durante una generazione.

### Generazione automatica (PowerShell)

~~~powershell
moto-motopack valhalla
~~~

Per altro numero di thread usare -Threads 4 se la RAM lo consente. In caso di interruzione, stesso branch e numero di thread:

~~~powershell
moto-motopack valhalla -Resume
~~~

Se completata ma la copia Windows non è riuscita:

~~~powershell
moto-motopack valhalla -CopyOnly
~~~

Il launcher verifica il pacchetto e lo copia confrontando i byte; il risultato è C:\MotoGPS\MotoChatGPS-Italia.motopack. Il builder mantiene il vecchio output fino alla verifica del nuovo; non sovrascrive i sorgenti. Non avviare due generazioni o il simulatore contemporaneamente.

### Alternativa manuale WSL

Da clone Linux già aggiornato sul branch valhalla:

~~~bash
cd ~/MotoGPS/moto-gps-waveshare
source ~/valhalla-env/bin/activate
bash scripts/offline_map/rebuild_motopack_wsl.sh \
  --src /mnt/c/MotoGPS/PBF \
  --threads 2 \
  --out "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v4"
~~~

In caso di errore ripetere solo il comando con --resume, stessi input e percorso; non fare git pull. Non riutilizzare staging di v2/v3. Aprire la cartella Linux da Windows:

~~~bash
explorer.exe "$(wslpath -w "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v4")"
~~~

Copia manuale verificata, solo dopo generazione conclusa:

~~~bash
PACK="$HOME/motogps-build/ItaliaUnificata-RoadDNA-v4/MotoChatGPS-Italia.motopack"
DEST=/mnt/c/MotoGPS/MotoChatGPS-Italia.motopack
python3 scripts/offline_map/motopack.py verify "$PACK" &&
  cp -- "$PACK" "$DEST.part" &&
  cmp -- "$PACK" "$DEST.part" &&
  mv -fT -- "$DEST.part" "$DEST"
~~~

Conservare il precedente file Windows altrove se necessario. Non importare .part.

### Importare sul Samsung

Aggiornare prima Android con moto-android valhalla. Copiare il .motopack in Download via USB (Trasferimento file), fermare la navigazione e aprire Mappe offline → Importa MotoPack. Attendere il completamento, controllare tutti e sei i componenti e un itinerario in modalità aereo. Non disinstallare, non flashare ESP32. L'importazione dei singoli componenti in Opzioni avanzate è possibile: .motomap.zip, Valhalla .tar/.tar.zst, Photon SQLite, elevation-italy.zip, tourist-italy-v1.sqlite, road-dna-italy.sqlite. Non mescolare grafi/indici di estratti diversi, non importare durante navigazione.

### Ricostruzione mirata e Road DNA

Preferire sempre il builder integrato. Per rigenerare un componente senza rifare tutto, dalla root Linux con venv attivo usare --help dell'utility corrispondente; output nuovo, verificare i file prima dell'import.

| Script in scripts/offline_map/ | Funzione |
| --- | --- |
| pbf_to_motomap.py | MotoMap ZIP |
| photon_to_sqlite.py, add_poi_to_photon.py | Photon SQLite e POI |
| prepare_elevation_zip.py | DEM |
| tourist_to_sqlite.py | DNA turistico |
| road_dna_to_sqlite.py | DNA stradale |
| build_valhalla_moto_v5.sh | Grafo moto con DEM (usato dal builder, nome storico) |
| build_valhalla_graph.sh | Grafo generico, non sostituto del grafo MotoPack |
| motopack.py build / verify | Assemblaggio e verifica componenti |

Per rigenerare soltanto Road DNA stradale (stesso PBF e DEM installati):

~~~bash
cd ~/MotoGPS/moto-gps-waveshare
source ~/valhalla-env/bin/activate
OUT="$HOME/motogps-build/RoadDNA-Italia"
mkdir -p "$OUT"
python3 scripts/offline_map/road_dna_to_sqlite.py \
  /mnt/c/MotoGPS/PBF/italy-latest.osm.pbf \
  --output "$OUT/road-dna-italy-v2.sqlite" \
  --elevation "$HOME/motogps-build/ItaliaUnificata-RoadDNA-v4/elevation-italy.zip"
~~~

Se DEM manca adattare il percorso o omettere il parametro (rilievo non disponibile). Il generatore rifiuta output esistente: scegliere nome nuovo o salvare il precedente. Solo dopo esito positivo:

~~~bash
cp "$OUT/road-dna-italy-v2.sqlite" /mnt/c/MotoGPS/
~~~

Copiare sul telefono e importare da Mappe offline → Opzioni avanzate → Importa DNA stradale SQLite.

### SpeedPack Italia (separato dal MotoPack)

Dati per avvisi e limiti, non certificazione della presenza/attività delle postazioni. Conservare il pack installato, non serve rigenerarlo per ogni APK. Si ricrea solo su richiesta, usando lo stesso PBF e sorgenti autorizzate; preservare gli output precedenti. Il generatore SpeedPack accetta il DB OSM V3 più il GeoJSON MapAtlas IT.geojson (provenienza e licenza da verificare prima di distribuire).

~~~bash
cd ~/MotoGPS/moto-gps-waveshare
source ~/valhalla-env/bin/activate
SRC=/mnt/c/MotoGPS/PBF
OUT="$HOME/motogps-build/SpeedPack-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT"
python3 scripts/offline_map/speed_cameras_to_sqlite.py \
  "$SRC/italy-latest.osm.pbf" --output "$OUT/speed-cameras-italy-v3.sqlite" &&
python3 scripts/offline_map/speedpack_to_sqlite.py \
  "$SRC/italy-latest.osm.pbf" \
  --osm-v3 "$OUT/speed-cameras-italy-v3.sqlite" \
  --mapatlas "$SRC/IT.geojson" \
  --output "$OUT/speedpack-italy-v1.sqlite" &&
cp "$OUT/speedpack-italy-v1.sqlite" /mnt/c/MotoGPS/
~~~

Importare il SQLite da Mappe offline → SpeedPack Italia, senza altre importazioni/navigazione. Il nome file V1 del pacchetto aggregato non è il DB intermedio V3. [Dettagli e limiti](SPEEDPACK_INTEGRATION.md). Nessun nuovo MotoPack richiesto.

### Road DNA online, chiavi e meteo

Nessuna chiave per navigazione o Road DNA offline. Per i servizi facoltativi ottenere chiavi personali Geoapify/OpenTripMap dai rispettivi portali; nell'app menu API Road DNA, salvare e verificare. Non mettere chiavi o log sensibili nel repository. La ricerca online richiede rete e invia coordinate solo per la ricerca richiesta. Il meteo lungo percorso si carica in anteprima via rete: la mancanza di dati non significa assenza rischio.

## 9. MN13, Home compatta e C7b.6.5 · debug ARM64

Usare il launcher globale già configurato con il checkout principale. Da PowerShell, anche fuori dal repository, basta il comando seguente.

~~~powershell
moto-android debug-gemini -Mn06
~~~

Aggiorna il branch in fast-forward, prepara il wrapper WSL, esegue testDebugUnitTest e assembleDebug e installa via ADB sul telefono configurato. Per evitare l'installazione aggiungere -BuildOnly. Se il launcher non accetta -Mn06, reinstallare i comandi dal checkout aggiornato seguendo la sezione iniziale. Non occorrono ZIP o patch. Un vecchio messaggio del launcher può menzionare MN08. Controllare la versione installata dopo l'avvio.

Per la diagnostica facoltativa, dal checkout aggiornato eseguire da fermo

~~~powershell
Set-Location C:\MotoGPS\moto-gps-waveshare
.\mn09.ps1 Stato
~~~

**MN13 sperimentale, da verificare sul telefono.** Usare lo script nel
checkout aggiornato. Conservare TAR, delta MN08c e MotoMap V4 installati.
Controllare il suffisso MN13-C7b6.5 e attendere preflight MN13,
`mode=next_only` e `ready`. Controllare ora e processo. La versione debug
ARM64 con -Mn06 sceglie Next automaticamente salvo marker V4. Avviare la
diagnostica completa con Offload Parity disattivata e provare da fermo.
Verificare strade sul telefono e sul display collegato e `selected=next`.
Stato verifica che il preflight MN10–MN13 appartenga alla versione installata e al PID corrente prima di mostrare l'ultima richiesta. Un avviso di log precedente richiede un nuovo preflight; non interpretare il vecchio ready come valido. Nello ZIP i nomi restano
`mn09/mn09.jsonl` e `mn09/mn09.previous.jsonl` per compatibilità.

Per android e ble_context il controllo diretto confronta la cache con
il lettore nativo, sulle prime due letture completate, validate e non vuote, e ogni decima per sorgente.
Verificare `direct_exact=true` sui campioni controllati, nessun campo
`legacy_ms` e nessuna qualifica V4. Conservare il controllo
`drawable_keys + zero_length_skipped = next_keys`. In caso di `selected=none`
non è arrivato nuovo contesto. In MN12 timeout e busy non bloccano
Next da soli: una lettura tardiva termina senza essere cancellata e la
richiesta successiva può ripartire. `request_id` associa il timeout a
`late_completion`; `reuse_exact=true` indica una lettura già accettata,
della stessa finestra e sorgente, vecchia al massimo 10 s. Su una finestra
diversa può restare visibile soltanto la scena precedente. Un errore reale
o una discordanza, anche tardivi, bloccano Next; dal prossimo render Android rimuove il contesto stradale obsoleto senza cancellare la polilinea. Se il lettore resta
occupato senza termine o il preflight fallisce, fermarsi in sicurezza,
esportare e riavviare/ripristinare V4. Non partire con contesto assente
o bloccato.

MN13 sfalsa la richiesta Android di 60 ms per lasciare precedenza
a BLE; ritenta ogni 20 ms entro 160 ms senza occupare il lettore durante
l'attesa. BLE non attende. Il timeout della lettura resta 250 ms.
Nel log confrontare `admission_wait_ms`, `admission_attempts`,
`admission_recovered`, `reason` e sequenze `selected=next` per sorgente.
`dispatch_ms` include l'ammissione. Verificare assenza di lacune grigie
anche dopo deviazioni, BLE invariato e audit esatti. Non serve cambiare
archivi, firmware ESP32 o marker già configurati.

**MN11/MN12/MN13 · prova facoltativa senza archivi attivi.** Da fermo salvare
lo ZIP precedente. Avviare MN13 e attendere ready. Se V4 è già isolata
(v4_dir=false, v4_held=true), non ripetere Isola. Altrimenti, dal checkout aggiornato

~~~powershell
Set-Location C:\MotoGPS\moto-gps-waveshare
.\mn09.ps1 Stato
.\mn09.ps1 Isola
~~~

Isola arresta l'app e rinomina files/maps/.osm_packages in files/.mn11-packages
tramite run-as. Include tutti i pacchetti compressi. Non disinstallare,
cancellare dati o importare mappe durante la prova. TAR, delta, Photon,
tile locali e cache OpenFreeMap restano presenti. MN11.1 verifica
la copertura Next al pulsante Avvia, senza usare V4: verifica campionata
ogni 1 km, fino a 96 campioni e circa 4 s. Se tutti positivi, avvia
senza dialogo download. Se un campione manca o la prova è incerta
(lettore occupato, oltre budget o non pronto), compare avviso e scelta
manuale per preparare la cache V4. Le tile OFM non sono fallback del
lettore Next-only. Evitare download durante il confronto.

In Mappe offline → Avanzate → Cache stradale OpenFreeMap:
controllare numero e spazio; espandere elenco, cestino per singola
tile oppure Svuota cache con conferma. Da fermo e fuori da navigazione
libera/guidata, calcolo, download o importazioni. Verificare il messaggio
rimosse/non rimosse e aggiornamento conteggi. La pulizia non tocca
pacchetti V4, archivi Next, Valhalla, Photon, DNA o altri dati.

Riaprire l'app e ripetere Stato. Richiesti v4_dir=false, v4_held=true,
ready e strade visibili su entrambi i display. Provare anteprima, modalità
libera e guidata. Esportare lo ZIP completo da fermo. queue_ms misura
l'attesa dopo l'invio, worker_ms comprende next_ms e direct_ms, handoff_ms
misura la restituzione al chiamante. Non sommare tempi inclusi nel worker.
Per ripristinare tutti i pacchetti, anche se la prova fallisce

~~~powershell
.\mn09.ps1 Ripristina
~~~

Ripristina arresta l'app e riposiziona la cartella, senza cambiare lettore.
Se ci sono due cartelle non sovrascrivere nulla. In caso di conflitto
conservare entrambe per la verifica. Solo dopo il ripristino usare V4.
Test Linux della parte shell dalla radice con `python3 test_mn11.py`.

**Ripristino manuale.** A navigazione ferma esportare prima lo ZIP,
arrestare l'app dalle impostazioni Android, eseguire dalla radice del
checkout PowerShell `./mn09.ps1 V4` e riaprire l'app. Per tornare a Next
ripetere con `./mn09.ps1 Next`. Il marker storico `mn08-shadow.disabled`
ha precedenza e non viene rimosso dal comando. La release e le build
senza -Mn06 mantengono il lettore ordinario. La prova riguarda le due
sorgenti live, non la rimozione degli archivi dal dispositivo.

**Prova di rotazione MN09a.1.** Con Offload Parity disattivata, avviare la
diagnostica completa e attendere un fix stabile da fermo. In navigazione
ruotare il telefono 4–5 volte, attendere qualche secondo e scegliere
**Ferma ed esporta tutto (ZIP)**. Confrontare gli eventi `ACTIVITY_SCREEN`
e `GPS_LISTENERS` con gli intervalli tra fix e `gnss_stale`. A servizio
attivo e permessi invariati ci si aspetta `reuse` agli avvii ripetuti.
Verificare a parte un ricalcolo in sicurezza. Solo il testo di attesa delle
geometrie è differito di 250 ms. Un fix scaduto resta segnalato subito.


Da fermo scegliere **Ferma ed esporta tutto (ZIP)** prima di riavviare
l'app. Per il solo log corrente resta facoltativo `./mn09.ps1 Esporta`.

Selezionare C7 per i comandi vocali. Verificare la differenza tra «andiamo a torino fermandoci a fossano» e «andiamo a torino fermandoci per un caffè a fossano». Il primo comando aggiunge una tappa, il secondo cerca un servizio. Usare l'editor per il riordino delle tappe.

**C9.4 · Limiti e conferme** (collaudo Android pendente)

Selezionare C7. In Soste intelligenti i valori sono massimi aggiuntivi
sull'intero tragitto. Devono essere rispettati sia il tempo sia la distanza.

| Categoria | Km extra | Minuti extra | Raggio massimo iniziale in km |
|---|---:|---:|---:|
| Benzina e caffè | 5 | 10 | 5 |
| Pranzo e belvedere | 10 | 15 | 8 |
| Pernottamento, castelli e cultura | 20 | 30 | 15 |
| Laghi, spiagge, natura e altre mete turistiche | 25 | 40 | 15 |

Da C9.4.1 la ricerca segue la geometria della rotta nella fascia richiesta.
La ricerca parte entro 4 km dalla rotta. Se non trova risultati compatibili
passa al raggio di categoria. Con un centro indicato per nome i raggi sono
1, 3 e 5 km dal centro. Usare «Memorizza limiti» per conservare i due valori
per categoria sul telefono. «Amplia ricerca» riprova con i valori mostrati
senza salvarli. Anche se hai già trovato una sosta vicina, il pulsante
fa esaminare la fascia esterna e ricontrollare i risultati precedenti.
Lungo la rotta si verificano fino a 16 candidati per ricerca. I risultati
possono restare uguali se nessuna nuova sosta supera i controlli.
Aumenta di 5 km e 10 minuti entro 50 km e 60 minuti,
e di 5 km il raggio lungo il percorso fino a 20 km. Un limite dettato
esplicitamente resta bloccato. Provare «andiamo a Reggio Calabria fermandoci
a metà strada per dormire con una deviazione massima di 10 km e 15 minuti».

Dopo un errore, se il riconoscitore ha restituito alternative in un unico
segmento, toccare una delle due proposte disponibili per riesaminare il testo.
Per gli omonimi controllare la zona e le coordinate prima di scegliere.
La scelta richiede ancora la conferma dell'anteprima.

**C9.4.2 · Ricerche turistiche dirette e meteo**

Con C7 attivo, fuori dalla modifica itinerario, provare «cerca una spiaggia
a Savona», «cerca un castello vicino ad Alba» e «trova un lago in zona».
Per una città serve Photon offline. Per «in zona» serve un fix recente.
Controllare la località, scegliere la ricerca e poi «Mostra sulla mappa».
Il raggio Road DNA iniziale è 5 km, regolabile da 1 a 20 km.

MotoPack usa l'indice Tourist. Con chiave e rete, Geoapify riceve il centro
per le categorie supportate. Il pulsante aggiuntivo OpenTripMap invia il
centro anche a questo servizio per la singola ricerca, fino a 25 risultati
entro il minore tra raggio scelto e 2 km. Ripetendo dalla mappa si torna
alla ricerca standard, senza OpenTripMap. Laghi e cascate usano Tourist
e, a richiesta, OpenTripMap. Le coordinate online di spiagge e laghi sono
indicative. Cercare un accesso con Geoapify o scegliere un punto stradale
separatamente. Nessuna sosta viene aggiunta automaticamente.

Provare «giro di 100 km con bel tempo» e «andiamo a Cuneo senza pioggia».
Controllare la preferenza meteo in anteprima. È la preferenza esistente
di mitigazione del maltempo, senza garanzia di sole o soglie vento.
Indicare una meta oppure una distanza o durata per il giro.

**C9.3.1 · Soste offline** (JVM verificata, collaudo telefono pendente)

Selezionare C7 e provare da fermo. In alternativa aprire Soste intelligenti
e scegliere la categoria nel menu. Esempi vocali

- «Andiamo a Reggio Calabria fermandoci a metà strada per dormire»
- «Portami a Torino fermandoci a metà strada per visitare un castello»
- «Andiamo a Savona fermandoci a metà strada per una spiaggia»
- Nell'editor «aggiungi una sosta per un lago tra 30 km»

Pernottamento usa l'indice POI Photon e può includere più tipi di alloggio.
Non verifica disponibilità o prenotazioni. Le categorie turistiche richiedono
Tourist Road DNA. Un risultato “sosta stradale” indica un punto sul percorso
vicino alla zona, senza garanzia di parcheggio, accesso o visibilità.
Verificare il punto sulla mappa prima di confermare. Se mancano risultati,
controllare gli indici e i margini di deviazione. Per una destinazione
specifica pronunciare il nome completo, ad esempio «portami al lago di Garda».

Prove C9.3 da fermo, verificate su JVM e da confermare sul telefono.
Il suffisso della build resta invariato. Controllare il commit installato dal launcher.

- «Portami in via Verdi numero 6 a Novara» deve mantenere il civico nella ricerca.
- «Andiamo a Pinerolo passando prima da Saluzzo e poi da Busca» deve conservare entrambe le tappe in ordine.
- «Usa il profilo touring moto» propone il cambio di profilo. Confermare solo se desiderato.
- «Portami a Torino evitando» deve chiedere cosa evitare. Per saltare una tappa usare «salta la prossima tappa» nell'editor.

### Shadow 1.5 C10.6.2 — sola osservazione (debug)

Provare anche indirizzi diretti senza verbo (con e senza civico);
verificare comune/civico in anteprima. Rifiuto sintattico: AI_NLU_CLARIFY.

Dopo l'aggiornamento con `moto-android debug-gemini -Mn06`, avviare l'app
almeno una volta, selezionare **C7** e provare da fermo. Nessun cambio
di mappe, pacchetti o firmware. Senza marker la shadow è OFF; la release
è sempre inerte. Per attivarla usare PowerShell con il telefono collegato:

~~~powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices
$serial = "R5CXA3SF4QT"  # sostituire se diverso
$pkg = "com.motogps.android"

# CRF: C10.6.2 senza BERTino; operativamente sempre C7
& $adb -s $serial shell am force-stop $pkg
& $adb -s $serial shell "run-as $pkg sh -c 'echo crf > files/c1062-shadow.mode'"
~~~

Riaprire l'app normalmente. Per il confronto ibrido sulla stessa frase:

~~~powershell
& $adb -s $serial shell am force-stop $pkg
& $adb -s $serial shell "run-as $pkg sh -c 'echo hybrid > files/c1062-shadow.mode'"
~~~

Riaprire l'app, mantenere C7. Il primo comando può caricare e verificare
V7.2, senza bloccare C7: in caso di budget superato rimane un dato cold,
non una decisione valida. Il budget 3 s è cooperativo, non interrompe
un'inferenza nativa in corso; una nuova richiesta può essere saltata se
il worker è occupato. Non cambiare motore durante la prova.
Sempre da fermo, per tornare OFF:

~~~powershell
& $adb -s $serial shell am force-stop $pkg
& $adb -s $serial shell run-as $pkg rm -f files/c1062-shadow.mode
~~~

Riaprire l'app. Il marker viene letto all'avvio, non dalla schermata.
Non disinstallare l'app o cancellare dati. Il force-stop interrompe la
navigazione: usare questi comandi solo a moto ferma e navigazione terminata.

Prova: prima 5–10 richieste di controllo OFF, poi 15–20 CRF e 25–40
HYBRID. Frasi normali, non casi linguistici artificiosi; es. «andiamo a
Torino», «andiamo a Torino passando da Alba», «cerca un bar vicino a
Fossano», «cerca un museo a Torino», «cerca un distributore in zona»,
«portami in via Roma a Cuneo», «andiamo ad Alba fermandoci per un caffè
a Fossano», «giro ad anello di due ore». Verificare che l'app mostri sempre
la decisione C7. Attendere qualche secondo tra utteranze per la fase
hybrid, senza confermare percorsi sbagliati. Aggiungere comandi in editor
solo se normalmente utilizzati.

Per leggere le sole righe dell'osservatore (es. dopo ogni modalità):

~~~powershell
& $adb -s $serial shell run-as $pkg cat files/diagnostics/previous.log 2>$null |
    Select-String "C1062Shadow" | Out-File -Encoding utf8 .\C1062-shadow.txt
& $adb -s $serial shell run-as $pkg cat files/diagnostics/current.log |
    Select-String "C1062Shadow" | Out-File -Append -Encoding utf8 .\C1062-shadow.txt
~~~

Rinominare il file per ogni sessione. Le righe contengono sample anonimo,
mode, crf_ms, hybrid_ms, bert_ms, cold, PSS prima/dopo, compare, ablation,
gps_conflict, chiarimenti, timeout, errori, busy, baseline_unavailable e cancellazioni.
`unresolved` indica evidenza geografica non disponibile; non è errore
di comprensione. `equal` indica parità di proposta, non prova del luogo
o della correttezza di entrambi gli interpreti. Nessun testo personale,
nome luogo, coordinate o risultato viene aggiunto dalla shadow.
PSS è dell'intero processo, non misura isolata del modello. Lo ZIP
diagnostico ordinario resta distinto e può contenere dati consueti.
Non promuovere C10.6.2 operativo in base a questa sola prova.

**Revisione 1.4 (26/12).** Stessi launcher e marker, attendere
`C1062Shadow mode=hybrid start revision=1.5`. Con Valhalla offline
installato e da fermo provare «giro ad anello di 2 ore dove c'è bel tempo»,
«giro ad anello di 2 ore verso est dove c'è bel tempo» e «giro ad anello
di 2 ore dove c'è bel tempo verso ovest». Controllare varianti, direzioni,
durata e avviso meteo per opzione. `ROAD_DNA_EXPLORER_WEATHER` indica
numero finalisti, previsioni disponibili e livello migliore. Ripetere
senza rete: avviso meteo non verificato e nessuna garanzia di bel tempo.
Il confronto usa un batch con massimo 19 punti, non previsione continua
lungo ogni metro di strada; i risultati rimangono indicativi. Ripetere
anche anelli normali e con tappe obbligatorie.

**Revisione 1.3 (26/12).** Stessi launcher e marker; verificare
`C1062Shadow mode=hybrid start revision=1.3`. Da fermo confrontare
«giro ad anello di due ore verso est» con «giro ad anello verso est
di due ore»; poi «giro ad anello passando da Dogliani Murazzano e
Montezemolo» con la versione separata da «e». Controllare le tre
tappe in ordine e che «Bastia Mondovì» rimanga un unico nome.
La segmentazione richiede riscontri univoci nell'indice Photon locale:
in presenza di ambiguità, pronunciare separatamente le località o
specificarle meglio. Ripetere anche la prova costiera 1.2.

**Revisione 1.2 (26/12).** Stessi comandi marker e launcher. Attendere
`C1062Shadow mode=hybrid start revision=1.2` prima di misurare.
Da fermo provare «giro ad anello passando da Ceriale» e altre località
costiere, «giro ad anello verso sud», «giro ad anello verso nord»,
«giro ad anello di 100 km verso est senza autostrade» e anelli liberi.
Controllare sulla mappa la conservazione della tappa, la chiusura del
percorso e le preferenze. `CIRCULAR_TOUR_RETRY` segnala ri-generazione
solo su mismatch della tappa automatica: massimo due alternative,
`outcome=accepted` solo se Valhalla ha accettato il nuovo piano.
`AI_ROUTE_INTENT` registra orientamento esplicito e Explorer.
Ripetere i controlli POI, esportare entrambi i log e non mescolare
metriche revisioni diverse. L'esito reale va confermato sul dispositivo;
non rimuovere i dati offline né disattivare i controlli di accesso.

**Revisione 1.1 (26/12).** Comandi marker invariati: dopo il launcher
verificare in log `C1062Shadow mode=hybrid start revision=1.1`.
`bert_abstains=1` indica una previsione decodificata ma semanticamente
ambigua; non è un confronto hybrid completato e non spegne il modello.
Inviare una richiesta valida successiva e verificare un nuovo
`ablation`. Un vero errore tecnico rimane `error=1 stage=...`.
Non sommare campioni abstain al conteggio confronti hybrid.
Controllare anche `AI_POI_RESULT` (near, pinned, candidates, selected,
index, error) e `AI_ROUTE_INTENT`/ `ROAD_DNA_EXPLORER`.
Provare gli anelli senza durata (default 100 km, indicativo), con una
tappa esplicita e due/tre richieste libere successive a stesso GPS:
con grafo offline Explorer propone alternative classificate e varia
l'orientamento della ricerca per sessione; non impone POI RoadDNA.
Confrontare distanze reali, tappe e varietà, senza dare per scontato che
ogni regione abbia tre anelli distinti. «Cerca un ristorante vicino a
Saluzzo» / «a Saluzzo» devono mostrare centro ricerca e servizio scelto
separati; senza servizio disponibile il pulsante resta disabilitato.
Se ci sono omonimi scegliere il centro corretto. I raggi diversi restano
validi (vicino = più stretto). Ripetere per altre categorie supportate.
Esportare current.log e previous.log via adb anche senza ESP32 come
descritto per Shadow 1; nessuna nuova registrazione necessaria.


### Test RC6 solo online senza mappe caricate

Usare [la procedura completa RC6](RC6_COLLAUDO.md). Il precedente gate RC5 è
documentato nel [piano RC5](RC5_COLLAUDO.md#gate-solo-online-senza-pacchetti).
mn09.ps1 Isola NON è una prova online-only: conserva Valhalla, Photon, DNA,
Next e cache. Prima di cambiare APK ripristinare qualsiasi isolamento attivo,
recuperare V4 se trattenuta, selezionare V4 e installare APK debug RC6 standard
senza -Mn06; firmware RC5 invariato. Da fermo esportare lo ZIP precedente.

~~~powershell
Set-Location C:\MotoGPS\moto-gps-waveshare
.\online-only.ps1 Stato
# Solo se isolamento attivo:
# .\online-only.ps1 Ripristina
# Controllare Stato NORMALE su entrambi i volumi.
moto-android debug-gemini
Set-Location C:\MotoGPS\moto-gps-waveshare
.\online-only.ps1 Isola
.\online-only.ps1 Stato
# Riaprire app soltanto dopo ISOLAMENTO COMPLETO e verifica dei due volumi.
# Rete attiva: effettuare il collaudo, esportare ZIP da fermo.
.\online-only.ps1 Ripristina
.\online-only.ps1 Stato
~~~

Navigazione libera: da fermo con GPS fresco, premere **Scarica zona**, se
le strade non sono in cache. Una richiesta esplicita prepara al massimo 49
tile z14 entro 50 MB, saltando quelle già coperte. Si può annullare.
Non avviare download o interazioni durante la guida; oltre la copertura
occorre fermarsi e scaricare una nuova zona. In MN13 Next-only la voce
Scarica zona non è proposta: il lettore non usa quel fallback.
Ricerca vocale POI servizio usa Photon online filtrato se manca l'indice.
Le soste intelligenti temporali con vincoli di rotta continuano a richiedere
gli indici e il grafo previsti.

Il journal su ciascun volume conserva gli originali, e il ripristino separa
le nuove cache senza sovrascriverli. Non cambiare APK, disinstallare, usare
pm clear o importare pack mentre il test è attivo. Se l'operazione fallisce
non avviare la app; usare Stato e Ripristina. Non rimuovere journal o
archivi a mano. Verificare a fine prova pacchetti e routing offline.
Fixture shell host PASS, isolamento RC5 su telefono riferito riuscito;
ripristino e prova RC6 in attesa.

## 10. Simulatore LVGL/WASM in WSL

### Prima installazione Emscripten

In Ubuntu WSL, con strumenti base (§6) e nodejs per i test fixture. Se ~/emsdk esiste già e funziona, non sostituirlo. Per un ambiente nuovo:

~~~bash
cd ~
git clone https://github.com/emscripten-core/emsdk.git
cd ~/emsdk
./emsdk install latest
./emsdk activate latest
source ./emsdk_env.sh
emcc --version
node --version
~~~

Il repository non documenta un pin emsdk verificato: questa è una procedura iniziale da collaudare, annotare la versione realmente funzionante per riprodurla.

### Uso ordinario (PowerShell)

~~~powershell
moto-simulator valhalla
~~~

Per ricompilare senza server: moto-simulator valhalla -BuildOnly. Il server usa la porta 4173; uscire con Ctrl+C prima di una nuova sessione e aggiornare browser con Ctrl+F5. Non avviare mentre MotoPack è in corso.

### Alternativa WSL

~~~bash
cd ~/MotoGPS/moto-gps-waveshare
source ~/emsdk/emsdk_env.sh
command -v emcmake
node --test platforms/web/simulator/synthetic_scenarios.test.cjs
./scripts/build_web.sh
~~~

Se Node non è disponibile il test fixture è saltato, non passato. Runtime in platforms/web/shell/runtime/ (JS/WASM). Dopo build valida, avviare il server dal medesimo clone:

~~~bash
python3 -m http.server 4173 --bind 127.0.0.1 --directory .
~~~

Aprire http://127.0.0.1:4173/platforms/web/simulator/index.html da Windows. Per riavviare, interrompere con Ctrl+C. Replay: estrarre i JSONL GPS dallo ZIP e caricarli in ordine. Il simulatore non emula tutta la catena BLE, GNSS, IMU né l'effettivo display; i suoi FPS non sono quelli fisici. [README simulatore](../platforms/web/simulator/README.md).

## 11. Diagnostica Android, ESP32 e replay

**Android — diagnostica unificata:** connettere ESP32 via BLE, aprire **Altre opzioni → Diagnostica e replay GPS**, scegliere **BASE** oppure **DEBUG** e toccare **Avvia diagnostica completa**. La stessa sessione acquisisce il replay GPS Android e gli eventi ESP32 via BLE. Senza ESP32 collegato la registrazione completa non parte. Se il BLE si interrompe, il GPS prosegue; l'app tenta di ripristinare i log ESP32 dopo la riconnessione, ma non può recuperare gli eventi persi durante la disconnessione. Ogni 45 minuti rinnova il livello ESP32, perché il firmware lo disabilita automaticamente dopo circa un'ora.

Al termine scegliere **Ferma diagnostica completa** oppure **Ferma ed esporta tutto (ZIP)**. L'unico file esportato è `motogps-diagnostica-completa.zip`, con i log, il replay e in debug le tracce MN09 disponibili:

```text
motogps-diagnostica-completa.zip
├── README.txt
├── logs/
│   ├── current.log              (Android, se presente)
│   ├── previous.log             (Android, se presente)
│   ├── esp32-current.log        (BLE, se presente)
│   └── esp32-previous.log       (BLE, se presente)
├── mn09/                      (facoltativa, solo debug)
│   ├── mn09.jsonl             (ultima sessione inizializzata)
│   └── mn09.previous.jsonl    (sessione precedente, se presente)
└── gps/
    ├── motogps-replay-part-00001.jsonl
    └── ...                     (oppure motogps-replay.jsonl)
```

MN09a salva orario, fase, stack limitato, funzione e riga quando disponibili per gli errori del lettore, tempi V4 e contatori geometrici disponibili. I due log ruotano a ogni preflight riuscito, indipendentemente dal replay GPS. Confrontare started_ms e wall_ms. Dopo due riavvii la sessione può essere sovrascritta. Sono esportate solo righe terminate, massimo 4 MiB per file. Consultare README.txt per omissioni. Nessun log MN09 nello ZIP solo Android o in release.

**Privacy:** contiene coordinate, velocità, percorso e telemetria; condividere solo esplicitamente e non caricarlo su GitHub. I file GPS sono segmentati per sessioni lunghe: estrarre lo ZIP e riprodurre soltanto i `.jsonl` di `gps/` in ordine. Un nuovo **Avvia** sovrascrive la precedente sessione GPS non esportata; salvare lo ZIP prima del giro successivo. I log Android/ESP32 ruotano per limitare lo spazio. I vecchi replay individuali restano compatibili con gli strumenti di analisi.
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

Per analizzare la progressione GPS, da root WSL con JSONL o ZIP privato:

~~~bash
python3 scripts/diagnostics/analyze_progress_replay.py \
  "$HOME/motogps-replay.jsonl" \
  --csv "$HOME/motogps-progress-analysis.csv"
~~~

Per log Android via ADB, PowerShell:

~~~powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb -s R5CXA3SF4QT logcat -d > C:\MotoGPS\android-logcat.txt
~~~

Conservare i file privati, non caricarli in repository. Logcat può includere dati personali di altre app. Esportare prima di iniziare una nuova sessione; non usare telefono o cablaggi in movimento.

### Offload ESP32 — laboratorio separato

Per il collaudo E-INT2c.5g.5 usare motomap-next, che contiene tutti i commit di android-render-offload. Installare il launcher aggiornato da motomap-next e verificare la disponibilità dei flag RenderShadow e LiveProtected; comando previsto, da validare a banco con Android compatibile:

~~~powershell
moto-esp32 motomap-next COM4 -RenderShadow -LiveProtected
~~~

TE OFF, 240 MHz, benchmark automatico OFF, Offload Parity ON e BASE + esportazione ZIP. Da fermo verificare scene, alert, tappe, ricalcoli, stop e reconnect. Solo dopo esito positivo prova strada; analizzare eventi 23/24, 19/20, audit, fallback, FPS e heap. Per ripristinare parità normale rimuovere -LiveProtected. Per benchmark sintetico Dense e replay embedded (solo a banco):

~~~powershell
moto-esp32 valhalla COM4 -BenchScene Dense
# Solo con fixture privata effettiva, mai usare questo firmware su strada:
# moto-esp32 valhalla COM4 -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\diagnostica.zip" -ReplayMode Standard
~~~

Ripristinare firmware normale dopo ogni replay. Non combinare flag di replay e Shadow salvo specifica procedura del ramo. Le misure e la storia dei singoli esperimenti sono nel Project State e nel manuale precedente.

### Radio Wi-Fi (facoltativa, solo a banco)

Nel firmware che supporta la modalità radio, entrare tramite il controllo Wi-Fi dell'interfaccia; la modalità GPS/BLE è separata e non funziona in contemporanea. Per tornare alla navigazione usare il controllo GPS o riavviare normalmente. Se necessario aprire il monitor USB a 115200 baud con LF, un solo monitor alla volta. Questi sono comandi **del monitor seriale**, non PowerShell/CMD:

~~~text
wifi help
wifi status
wifi set SSID_DI_PROVA|PASSWORD_DI_PROVA
wifi test
radio list
radio play 1
radio stop
wifi off
~~~

Usare una rete 2,4 GHz di prova, non pubblicare password o log con credenziali. Il successo della connessione non dimostra lo streaming; verificare log decoder e speaker. Non cancellare NVS. Non eseguire streaming durante la navigazione.

#### FW01 · confronto sperimentale radio su debug-gemini

Procedura da validare sul dispositivo. Prima del flash raccogliere il log
di riferimento se è installata la 2.6.2. Conservare il firmware precedente
e una copia del lock locale per il confronto. Usare stesso hotspot, stazioni,
volume, alimentazione, versione IDF e opzioni di build per entrambe le prove.

Da PowerShell, con monitor chiuso e COM4 sostituita dalla porta effettiva

~~~powershell
[System.IO.Ports.SerialPort]::GetPortNames()
moto-esp32 debug-gemini -BuildOnly
~~~

Verificare nel riepilogo di riconfigurazione la voce
`espressif/esp_audio_codec (2.7.0)` e confrontare le altre versioni con
il riferimento. In caso di conflitto o altre variazioni fermarsi prima del
flash e conservare il log. Se la build è riuscita e il confronto è pulito,
eseguire da PowerShell

~~~powershell
moto-esp32 debug-gemini COM4
~~~

Ripetere la stessa sequenza per ciascuna versione, con monitor seriale attivo

1. Minuti 0–10, riproduzione continua di una stazione MP3.
2. Minuti 10–15, alternare due stazioni disponibili, fermando la precedente con `radio stop` prima di ogni cambio.
3. Minuti 15–20, interrompere l'hotspot per 30 secondi e ripristinarlo. Annotare tempo di recupero ed eventuale riavvio manuale della radio.
4. Minuti 20–30, tre cicli di stop e riavvio seguiti da ascolto continuo. Fermare la radio, tornare in modalità GPS e verificare la riconnessione BLE.

Conservare le righe `Radio buffering`, gli errori MP3 e i dati disponibili
di heap interno, blocco libero massimo e PSRAM. Distinguere le interruzioni
indotte dagli underrun a rete stabile. Segnare come assenti le misure
non emesse. In caso di reset, blocco, mancata riconnessione o peggioramento
ripetibile sospendere la promozione e ripristinare il firmware di riferimento
prima della prova su strada. Non cancellare NVS.

#### FW01.1 · ripresa dopo perdita hotspot, prova da banco pendente

Usare i comandi PowerShell FW01 con la stessa porta e le stesse versioni.
Conservare il log seriale. Il primo collegamento Wi-Fi resta manuale.
Per ripetere il test della logica su host, dalla radice del progetto in WSL

~~~bash
g++ -std=c++17 -Wall -Wextra -Werror platforms/esp32/tools/test_radio_recovery.cpp -o /tmp/test_radio_recovery
/tmp/test_radio_recovery
~~~

1. Avviare una stazione, annotare il volume e attendere audio stabile.
2. Spegnere l'hotspot per 30 s. Attendere «Riconnessione...», riaccendere
   l'hotspot e lasciare intatti i comandi. Verificare nuovo IP, HTTP 200,
   audio della stessa stazione allo stesso volume e ritorno a ON AIR.
3. Ripetere per 90 s cambiando stazione e volume durante l'attesa. Devono
   valere le ultime scelte. I tentativi attendono 1, 2, 4, 8, poi 15 s tra
   fallimenti, oltre al tempo di rete. Il limite per associazione e DHCP
   è 15 s per tentativo automatico.
4. Ripetere premendo stop durante l'attesa. Ripristinare la rete e verificare
   per 45 s che l'audio resti fermo. Riprovare uscendo verso GPS durante
   l'attesa e verificare la normale riconnessione BLE.
5. Confrontare `Radio recovery`, `Radio Wi-Fi connected`, `Stream HTTP`,
   `Before network task` e `Radio buffering`. Una richiesta HTTP già
   avviata può impiegare tempo per terminare. Nessuna nuova riproduzione
   deve partire dopo stop. Non condividere credenziali o dati di rete.

## 12. Regole di recupero

- Git: conservare modifiche locali, niente force/reset distruttivi; valhalla è l'unico ramo di integrazione. Merge e cancellazioni di branch richiedono verifica e autorizzazione.
- Android: aggiornare con install -r; non cancellare dati o disinstallare per tentativi. Verificare fonte e firma dell'APK.
- ESP32: porta corretta, monitor chiuso prima del flash, niente erase-flash ordinario. Firmware sperimentale/replay non equivale al firmware stabile.
- WSL: non cancellare venv, cache CMake/vcpkg, dati intermedi o sorgenti durante le prove; riprendere la stessa generazione con --resume.
- Mappe: vecchio pacchetto e database validi come rollback. Conservare hash/provenienza e usare input coerenti; testare import e routing.
- CI e hardware: nessun test o collaudo è implicito nella sola documentazione o compilazione.

**Riferimenti tecnici:** [AGENTS.md](../AGENTS.md) · [PROJECT_STATE.md](../PROJECT_STATE.md) · [ROADMAP.md](ROADMAP.md) · [MotoMap Next](MOTOMAP_NEXT.md) · [Valhalla Next](VALHALLA_NEXT.md) · [SpeedPack](SPEEDPACK_INTEGRATION.md).
