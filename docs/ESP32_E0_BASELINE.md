# E0 — baseline ESP32, prima dell'offload

Obiettivo: confronto a pari qualità/cadenza, non massimizzare FPS. E0 misura
il firmware legacy sul branch android-render-offload, **senza modificare
firmware, clock, BLE, Android o MotoPack**. La correzione D6e può essere
collaudata separatamente. Nessuna promozione in valhalla.

## 1. Replay di riferimento (solo a banco)

Usare lo stesso file privato dei test del 6 dicembre, se ancora disponibile:

~~~powershell
moto-esp32 android-render-offload COM4 -BenchScene Replay -ReplayFile "C:\MotoGPS\replay\motogps-diagnostica-completa(9).zip" -ReplayMode Standard
~~~

Verificare il percorso prima del comando; se manca, usare il file originale
conservato altrove. Non sostituire silenziosamente la fixture: il riferimento
storico è hash e53f4130… (confrontare hash completo fra le nuove prove),
source_start_ms=367106, 120000 ms, 656 eventi, 31,25 FPS, internal_min=41464 B.
Se non è recuperabile, congelare un nuovo replay e registrare il nuovo hash;
nessun confronto diretto con il dato storico. Non committare file, log
privati, header generati, CSV o firmware con fixture.

Dal telefono: Diagnostica e replay GPS > Test rendering ESP32 > TE OFF >
Benchmark automatico > Riavvia. Conservare output seriale dal boot
del profilo automatico fino a REPLAY_DONE, BENCH_DONE e reboot/handshake.
Una sola esecuzione per file di log. Se possibile ripetere tre volte senza
ricompilare (riattivare benchmark dal profilo normale dopo il riavvio),
a temperatura iniziale comparabile, stessa luminosità, orientamento, radio,
Wi-Fi, volume, alimentazione e carica batteria. COM4 è il riferimento
storico; cambiare solo se il dispositivo è su altra porta.

Controllare boot: CPU 240 MHz (sdkconfig), QSPI richiesto 30 MHz / effettivo
26,666 MHz, 2x320 PSRAM, queue10, LVGL pool unico 2064 KiB, O2, RGB565_SWAPPED
attivo nel benchmark, round cull, IRAM fill, TE OFF, dual core, cadence 16 ms;
profiler flush/raster OFF. Annotare anche luminosità e temperatura ambiente
(o non disponibile), commit, versione IDF e impostazioni effettive.
Non cambiare la cadenza in questa raccolta: il confronto E3 dovrà essere
a cadenza equivalente 25–30 FPS, da definire e misurare separatamente.

## 2. Analisi ripetibile

Da root repository, con i log salvati localmente (nomi esemplificativi):

~~~powershell
python scripts/diagnostics/analyze_esp_e0.py "C:\MotoGPS\replay\E0-A.log"
python scripts/diagnostics/analyze_esp_e0.py "C:\MotoGPS\replay\E0-A.log" | Set-Content -Encoding UTF8 "C:\MotoGPS\replay\E0-A.json"
python scripts/diagnostics/analyze_esp_e0.py "C:\MotoGPS\replay\E0-B.log" --compare "C:\MotoGPS\replay\E0-A.json"
~~~

Lo script verifica unico REPLAY_BEGIN/DONE, BENCH_DONE, hash, eventi
applicati/previsti, finestre DISPLAY/NAV e due boundary heap. Riporta
FPS e NAV Hz dai conteggi/tempi effettivi, render/proiezione/lock/apply,
flush/DMA/TE, over34 (conteggio, non percentile), heap minimo e minore
largest ai due boundary, campioni CPU per core e media aritmetica (non
energia). Segnala timeout, lateness >100 ms ed errori nel run. Il flag
technical_gate non dimostra parità visiva, profilo elettrico identico,
assenza di tutti i tipi di errore o handshake. Il flag reboot_observed
rileva soltanto i marcatori di boot: verificare BLE effettivo nel log.
Confronto automatico: stesso hash/window/eventi, stesso profilo display
registrato e gate tecnico positivo; confermare manualmente clock,
luminosità, temperatura, alimentazione, configurazioni non stampate.
Exit 0 = gate tecnico positivo, 1 = dati presenti ma gate negativo,
2 = log incompleto/incoerente o confronto rifiutato.

Test sintetici:
~~~powershell
python -m unittest discover -s scripts/diagnostics -p test_analyze_esp_e0.py
~~~

## 3. Corrente, potenza, energia (solo se misurabili)

Il replay automatico disabilita advertising BLE; non rappresenta
l'intero consumo in navigazione con telefono collegato. Per E0 si
misura prima il carico locale del display/renderer. In seguito eseguire
un secondo A/B con BLE reale e percorso/traffico equivalente, includendo
il costo lato Android. Nessuna stima di autonomia dalla percentuale CPU.

Se disponibile uno strumento di misura USB, mantenere identiche
alimentazione, tensione, batteria/stato di carica e configurazione fra A/B.
USB può includere ricarica e perdite del regolatore: registrare il punto
di misura, non chiamarlo consumo batteria. Evitare di modificare cablaggi
o celle. Se non è disponibile un misuratore, E0 tecnico resta valido,
E0 energetico resta aperto. Annotare valore e precisione dello strumento.

Per misure esportate, CSV (secondi relativi a REPLAY_BEGIN; campioni
fino a REPLAY_DONE incluso, V e mA):
~~~csv
t_s,voltage_v,current_ma
0,5.0,100
1,5.0,100
~~~
Righe puramente illustrative, non dati misurati. Il CSV reale deve
coprire tutto il replay effettivo. Il parser integra potenza e corrente
con trapezi, riporta media, mWh, mAh e massimo intervallo campioni.
Non confrontare campioni troppo radi o non sincronizzati.

~~~powershell
python scripts/diagnostics/analyze_esp_e0.py "C:\MotoGPS\replay\E0-A.log" --power-csv "C:\MotoGPS\replay\E0-A-power.csv"
~~~

## 4. Gate E0 → E1

- Ripetibilità: stesso replay e condizioni, nessun evento mancante,
  nessun timeout/errore, latenza non peggiorata e reboot/BLE normali.
- Conservare almeno una baseline tecnica completa; tre run preferibili.
- Confrontare qualità visiva e frame pacing; i 31,25 FPS del 06/12
  sono solo riferimento storico. Nessun vantaggio E ancora misurato.
- E1a può essere specificata senza misure energetiche, ma non abbassare
  il clock né dichiarare risparmio fino ad A/B energetico valido.
- Prima della guida, rimuovere fixture compilando e flashando Grid:
~~~powershell
moto-esp32 android-render-offload COM4
~~~
Il riavvio automatico da solo non rimuove le coordinate dalla build.
