# Changelog

## v0.7

### Novità e miglioramenti
- **Backup v2 ottimizzato per cambio versione (disinstallazione/reinstallazione):** ora include anche modalità di orientamento mappa, impostazioni di navigazione e sessione attiva del Video Studio (ricollegata automaticamente alla traccia importata). Ripristina le mappe personalizzate prima delle preferenze, seleziona automaticamente il backup più recente nella cartella collegata e applica tutto subito senza riavvio.
- **Persistenza stato al cambio app:** mappe scelte, opacità, posizione camera, scheda attiva e sessione del Video Editor vengono mantenute in modo affidabile quando si passa ad altre app e si rientra.
- **Video Studio:**
  - Gestione risoluzioni **1080p** e **720p** (rimosso 480p), con bitrate predefinito **720p a 3 Mbps**.
  - Zoom panoramico finale adattivo e indipendente dalla risoluzione (Preview / 720p / 1080p) e dallo zoom di inseguimento, calibrato sull'estensione reale della traccia.
  - Precaricamento tile sull'intero viewport (`9:16`, `1:1`, `16:9`) per evitare bordi vuoti durante le rotazioni e nella vista finale.
- **Mappe e affidabilità:**
  - Mantenuta la predisposizione per aggiungere mappe personalizzate con chiave API (`?apikey=`, es. Thunderforest) rimuovendo i preset non gratuiti.
  - Corretti rilascio executor GPS, pausa audio/loop del Video Editor in background e rinnovo orario del WakeLock per escursioni lunghe a schermo spento.
- **Documentazione:** aggiornato `README.md` con la procedura completa di aggiornamento per APK senza firma, elenco mappe e opzioni video aggiornate.

### Upgrade (APK senza firma)
Vedi la sezione *Upgrading Between Versions (Unsigned APK)* nel `README.md`: verifica/esporta il backup, disinstalla la versione precedente, installa la `v0.7` e ripristina da `Documents/Cairn` o dal file `.json`.
