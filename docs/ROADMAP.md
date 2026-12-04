# Moto Chat GPS — Roadmap operativa

**Aggiornata:** 30 novembre 2026 · **Stabile:** `valhalla` · **Ramo attuale:** `offline-ai` · **Test permanente:** `NewUI`.

Attività aperte, non diario dei commit. Stato implementato e verifiche in [PROJECT_STATE.md](../PROJECT_STATE.md), procedure in [MANUALE_OPERATIVO.md](MANUALE_OPERATIVO.md). Versione precedente in [archivio 30/11](archive/ROADMAP_2026-11-30.md). Le priorità proposte non autorizzano nuovi sviluppi o merge; implementato non equivale a collaudo integrale.

## P0 — Valhalla Next (ramo separato)
- [x] WSL abbd278e: grafo V6, auto/moto, locate A/B/C/D, route A–E, anello e fallback selettivo sperimentale.
- [x] Build native ARM64/x86_64 utente, strip, JNI, LOAD 16 KiB.
- [x] AAR locale, APK ELF/zipalign, hash e collaudo utente motore senza hint.
- [x] Implementazione hint canonici Photon, gating Next offline, fallback limitato, target stradali separati; test JVM scritti, non eseguiti.
- [x] Pilot Android: build/installazione e diagnostica 9/9 richieste, 14/14 hint, due tappe e BERTino.
- [ ] Fallback su Samsung, percorso senza hint, arrivo/tappe, ricalcoli e regressioni su strada.
- [x] Bundle Maven congelato pubblicato: 214 file verificati, 6/6 test, build senza Maven locale, hash APK e avvisi, ELF 10/10, zipalign 16 KiB, installazione e funzionamento confermati dall'utente.
- [ ] CI finale e merge solo autorizzati; nessuna modifica Photon abbreviazioni, BERTino, MotoPack o ESP32. Vedi [procedura](VALHALLA_NEXT.md).

## P0 — Consolidamento offline-ai

- [x] Gemma locale, STT Android/fallback audio, diagnostica JSON.
- [x] Preflight geografico e rifiuto destinazioni inesistenti (Passo di Paperopoli confermato).
- [x] Limite Touring offline 5.000 km (Reggio Calabria confermato).
- [x] Recupero accessi stradali e ricerca parcheggi (Venezia confermata).
- [ ] STT: rumore e pause, cutoff 2 s, 3 segmenti/15 s, dismiss e callback tardive, modalità aereo e altri dispositivi.
- [ ] Batteria frasi: negazioni, ripensamenti, omonimi qualificati, località inesistenti, soste esplicite/a metà, giri con sosta, durata 1h45, più tappe, non-travel e assenza GPS/rete. Verificare scelta condizionata autostrada e soglia 5 min; schema oggi a singolo POI.
- [ ] Verificare percorso effettivo dopo enrichment, durata/tappe, notifiche BLE; nessun avvio con percorso non valido.
- [ ] Accessi: destinazione finale e tappe multiple, offline senza Geoapify, assenza geometria, reale fuori copertura, cambio/annullamento, borghi pedonali, laghi/spiagge e POI AI. Allineare requiresRoadAccess nei flussi turistici/giri non ancora unificati. Conservare 300 m e conferma esplicita.
- [ ] Misurare RAM, termica, tempi cold/warm e motorcycle lungo; verifica download/interruzione modello, revisione immutabile/hash e licenze prima della distribuzione.
- [ ] Confrontare offline-ai con valhalla/NewUI, preservare meteo e correzioni senza sovrascrivere sviluppi altrui; una build/test consolidata Android/Native/ESP32 quando autorizzata. Collaudo APK/hardware, merge solo con consenso.

## P1 — Meteo, Road DNA ed Explorer

- [x] Explorer 2.0 e DNA V2 implementati, varietà itinerari confermata.
- [x] Meteo facoltativo per tutte le anteprime in NewUI e offline-ai, icone Explorer confermate.
- [ ] Correzione anteprima percorsi/tour su valhalla-next: pannello unico scorrevole, varianti in testa, meteo compatto in dialogo, CTA fissa; verificare build e layout su dispositivo anche con meteo caricato e font grandi.
- [ ] Test meteo singolo, circolare, tappe, salvato, online e lungo; orari, cache, aereo, dati parziali/confronto; nessuna richiesta durante guida. Soglie indicative, non garanzia.
- [ ] Confrontare profili Curve/Panorami/Touring con/senza DNA V2, qualità tratti, fondo, ampiezza/corsie, tappe obbligatorie, salvataggio/ripresa, assenza DEM e prestazioni. Calibrare MotoScore su dati reali.
- [ ] Migliorare passi, belvedere, turismo e soste; interesse turistico non equivale a panorama visibile. Dedup e accessi reali, non centroidi. Valutare inventario tracktype, motorcycle/conditional, maxspeed conditional, hazard, traffic_calming, barriere, passaggi a livello; copertura prima di usare, tag mancanti sconosciuti.
- [ ] Regressione gestione mappe/import singoli, riavvio, annullamento, DEM/turismo.

## P1 — SpeedPack: perfezionamento, non nuova implementazione

- [x] Inventario, indice separato, MapAtlas, Android Road DNA e BLE/ESP32 integrati; ricalcolo/inversione verificati dall'utente.
- [ ] Falsi avvisi su parallele, cavalcavia, anelli, direzione incerta, arrivo/tappa, GPS perso, BLE riconnesso e dati mancanti. Mantenere ambra potenziali sul percorso anche con direzione incerta.
- [ ] Misurare trace native, latenza/heap nei ricalcoli, copertura e duplicati reali. Nessuna query continua esterna.
- [ ] Valutare controllo paese e disattivazione per normativa locale; switch attuale default off e admin IT non equivalgono a geofence completa.
- [ ] Tutor/velocità media solo con ingresso/uscita, tratto e direzione affidabili. Eventuale preferenza «Evita autovelox» da discutere nel rispetto della normativa e della sicurezza; non autorizzata qui.

## P1 — Hardware: IMU, zoom, autonomia

- [ ] Audit QMI8658 in moto, cavalletto, raddrizzamento, rettilineo, pieghe 15/30/45°, transizioni, frenata, vibrazioni, perdita/ripresa GNSS. Misurare yaw, verticale, bias, deriva/convergenza con test coerenti a sei assi. Non assumere difetto; precedenti test soprattutto in auto.
- [ ] Zoom rotonde/tornanti/U-turn/svincoli: migliorare solo casi riproducibili, conservare contesto, rotonde complete, niente frecce di svolta ordinarie.
- [ ] Verificare ritaglio verde 7 px, heap, FPS, warning, radio, tappe e ricalcoli; base freccia, standby e spegnimento già collaudati, ripetere su revisione consolidata.
- [ ] Misurare autonomia navigazione/standby/pausa caffè (30 s, timeout 1–30 min); ottimizzare dopo misure. Replay IMU grezzo solo se necessario.
- Riferimenti: motion_heading_sensor.cpp, motion_heading_axis.hpp, motion_heading_fusion.hpp, phone_nav_bridge.cpp, motion_heading_fusion_tests.cpp.

## P2 — Servizi lungo rotta e Garage/GPX

- [x] Photon offline/online carburante, ristorazione, bar/caffè, hotel; offline-ai prima selezione servizi AI su geometria preliminare e nei giri.
- [ ] Estendere selezione manuale lungo percorso a servizi, officine moto, parcheggi, acqua/toilette; deviazione effettiva su rete, accessibilità, direzione, scelta esplicita come tappa. Niente icone superflue ESP32.
- [ ] Valutare AI con più servizi, ordine e località esplicite; distinguere sosta e meta.
- [ ] Garage: raccolta percorsi, preferiti, cronologia, classificazione Road DNA, estendendo salvataggio/ripresa esistenti.
- [ ] Import/export GPX: distinguere itinerario pianificato, traccia percorsa e replay diagnostico; definire geometria, tappe, ricalcolo e offline.

## P2 — Internazionale e mappe

- [x] Ricerca ibrida Photon e validazione Valhalla internazionale consolidate; Paris/Barcelonnette con mappe attive confermate.
- [ ] Italia/Francia con copertura mista MotoMap/OpenFreeMap, fallback routing online, modalità aereo, tappe, ricalcoli, traghetti esclusi. Non promettere offline estero senza grafo.
- [ ] Rotonde OpenFreeMap (OFM_RING, replay sei bracci), strade grigie e isteresi, download esplicito corridoio 7 tile; valutare limiti 3000 tile/50 MiB, pianificazione per sezioni, ripresa, stima spazio/rete e tetto dopo esclusione tile già coperte.
- [ ] Se richiesto, pianificare pack di altre regioni/paesi e gestione copertura; misurare spazio e compatibilità.

## Regole

Valhalla unica baseline, NewUI permanente, offline-ai attuale. Solo GitHub, controllo HEAD, commit intermedi [skip ci], una build/CI consolidata quando autorizzata, nessuna build per documentazione. Nessun merge senza consenso. Collaudi utente non sostituiscono CI e viceversa. Non riproporre come novità quanto già implementato.

Riferimenti storici: [roadmap 21/11](archive/ROADMAP_2026-11-21.md), [Road DNA design](ROAD_DNA_DESIGN.md), [fonti dati](ROAD_DNA_DATA_SOURCES.md), [review Photon](PHOTON_ROAD_DNA_REVIEW.md).
