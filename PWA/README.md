# D Gallery sul tuo server (PWA per CasaOS)

La galleria di D Gallery nel browser, con le foto e i video sul tuo server di casa (CasaOS, Docker).
L'app Android salva il telefono sul server; poi puoi liberare lo spazio del telefono e continuare a
vedere tutto, dall'app e da qualunque browser. Si installa come app dal browser.

> **Una copia sola non è un backup.** Quando liberi il telefono, gli originali restano solo sul disco
> del server: tienine una seconda copia su un altro disco.

## Installazione

Sul server CasaOS (via SSH o dal terminale di CasaOS), con un processore a 64 bit:

```bash
curl -fsSL https://raw.githubusercontent.com/carellice/d-gallery/main/PWA/casaos/installa.sh | sudo bash
```

L'installazione guidata chiede:

- **cartella per account e miniature**, predefinita `/DATA/AppData/dgallery`;
- **cartella di foto e video**, predefinita `/DATA/Media/DGallery`: scegli il disco più capiente;
- **codice di invito**: serve per creare un account, dallo solo a chi vuoi far entrare;
- **porta** (predefinita 8098) e fuso orario;
- **aggiornamenti automatici** ogni notte.

D Gallery compare tra le app della dashboard di CasaOS.

### HTTPS con Tailscale

Per installarla come app, e per vedere le foto fuori casa, serve HTTPS. Installa **Tailscale**
dall'App Store di CasaOS (e attiva *HTTPS Certificates* nel pannello di Tailscale, sezione DNS) prima di
lanciare lo script: l'installer collega D Gallery a un indirizzo
`https://<server>.<rete>.ts.net[:porta]`, raggiungibile da tutti i tuoi dispositivi con Tailscale.
Senza Tailscale D Gallery funziona in HTTP nella rete di casa: password e foto passano in chiaro.

## Backup dal telefono Android

Serve D Gallery 4.0.0 o successiva ([scarica l'APK](https://github.com/carellice/d-gallery/releases/latest)).
Apri le opzioni e tocca **Backup sul tuo NAS**: indirizzo del server, nome utente e password (o crea
l'account col codice di invito), poi scegli le cartelle, o **Tutte le cartelle**. La fotocamera c'è sempre.

- Il backup parte ogni ora e quando apri l'app, solo in Wi-Fi. Dalle opzioni puoi permettere i dati mobili.
- **Metti in pausa il backup** (nelle opzioni, o *Pausa* nella notifica) lo ferma finché non lo riprendi.
- I file arrivano **identici**, luogo e data compresi. Un file vale come salvato solo quando il server lo
  ha riletto dal suo disco e la sua impronta SHA-256 è quella del file sul telefono.
- Un invio interrotto riprende da dove era arrivato.
- **Libera spazio sul telefono** toglie dal telefono solo i file che il server conferma, in quel momento,
  di avere sul disco. Android chiede conferma. Restano nella stessa griglia, con una nuvoletta.
- **Elimina** su una foto che sta in tutti e due chiede: solo dal telefono, o dal telefono e dal NAS.
- **Scarica** riporta sul telefono l'originale di ciò che sta solo sul NAS.
- Quello che elimini dal NAS non viene rimandato dal backup. Per salvarlo di nuovo: Dettagli → *Salva sul NAS*.

## Foto e video sul server

Gli originali stanno in `<cartella>/<nome utente>/<album>/<file>`, con i loro nomi: si leggono anche senza
D Gallery, tranne quelli della [sezione protetta](#sezione-protetta). Puoi copiarci file a mano (dalla condivisione di rete di CasaOS): ogni cartella diventa un album.
Il server rilegge la cartella all'avvio e ogni ora; per farlo subito, Opzioni → *Rileggi la cartella*.

- Foto: jpg, png, gif, webp, avif, heic, bmp, tiff, dng. Video: mp4, m4v, mov, 3gp, mkv, webm, avi, mpg, mts, wmv.
- Dal browser puoi caricare file con il pulsante **Carica** o trascinandoli nella pagina. Trascinando una
  cartella si caricano le foto e i video che contiene, anche nelle sottocartelle: ognuna diventa un album.
- Il **cestino** tiene foto e video per 30 giorni.
- Gli **screenshot** si riconoscono da soli (nome, cartella o ciò che scrive l'iPhone) e stanno in una pagina loro, in Album, fuori
  dalla galleria.
- **Persone e animali** li riconosce l'app Android, con *Persone e animali* attivo; il server tiene gruppi e nomi uguali
  per tutti i dispositivi. Dal browser si vedono in Album, tutti insieme con *Vedi tutti*, e si possono rinominare, anche
  con il nome di un contatto del telefono se il browser lo permette (Chrome su Android). In una foto aperta il tasto
  *Volti* mostra chi è stato trovato e dove: toccando un volto si corregge di chi è. Serve l'app 4.2.0 o successiva.
- **Testo**, su una foto aperta, evidenzia le parole che contiene: toccane una o trascina, poi *Copia* o *Condividi*. Senza scelta si
  prende tutto. Legge l'alfabeto latino, anche in foto storte o capovolte. Lo fa il server, con [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR):
  nessuna foto esce da casa. Non vale per i video, il cestino e la sezione protetta.
- **Cerca** trova anche il testo scritto nelle foto e negli screenshot. Il server le legge in sottofondo, una alla volta e dalla più
  recente, quando non ha altro da fare: con molte foto la prima volta può servire più di un giorno. Il testo resta nel database
  dell'account. Si cancella quando la foto è eliminata per sempre o va nella sezione protetta; può restare nelle ultime cinque copie
  dei database, fatte prima di ogni aggiornamento.
- **Luoghi**, in Album, raggruppa foto e video per il posto in cui sono stati fatti. Il nome viene da un elenco sul
  server ([GeoNames](https://www.geonames.org), CC BY 4.0): nessuna posizione esce da casa.
- **Pulizia**, in Album, mette insieme le foto quasi uguali e propone la migliore da tenere. Le altre vanno nel cestino
  solo quando lo dici tu.
- I video si vedono come sono, senza conversione: se il browser non conosce il formato, si scaricano.
- Se il disco delle foto non è collegato, la libreria resta com'è e il server rifiuta gli invii.

## Sezione protetta

Foto e video che si aprono solo con un PIN, o con l'impronta e il volto dei dispositivi che scegli. Si attiva da
Opzioni → *Sezione protetta*, dal browser o dall'app Android 4.2.0, e poi sta in Album, nella pagina **Protetta**.

- **Proteggi**, su una foto aperta o su una selezione, la toglie dalla galleria e dagli album di tutti i dispositivi. Dentro
  la sezione puoi anche caricare direttamente dal browser. **Togli da qui** riporta tutto in galleria.
- I file stanno in `<cartella>/<nome utente>/.protetti`, cifrati con AES-256: né chi apre la condivisione di rete né chi
  smonta il disco può leggerli. La chiave è nel database dell'account, chiusa a sua volta con il PIN.
- Si richiude da sola dopo cinque minuti che non la usi, quando lasci la pagina o quando il browser va in secondo piano. Dopo alcuni PIN
  sbagliati bisogna aspettare, ogni volta di più.
- **Il PIN non si recupera.** Chi lo dimentica può solo eliminare la sezione, con la password dell'account, e ricominciare.
- L'impronta e il volto nel browser funzionano solo in HTTPS, con un nome e non un indirizzo numerico, e se il browser lo permette
  (estensione PRF delle passkey). Altrimenti resta il PIN.
- **Usa HTTPS.** In HTTP il PIN e le foto attraversano la rete in chiaro, e chi la controlla può leggerli.
- Per una seconda copia servono **tutte e due le cartelle**: i file cifrati stanno con le foto, la chiave con gli account.
  Una senza l'altra non si apre.
- Mentre la sezione è aperta la chiave sta nella memoria del server: chi lo amministra e lo modifica apposta può arrivarci.
  Un file eliminato può essere ancora recuperabile dal disco con strumenti da laboratorio.

## Account

Ogni persona ha il suo account, la sua libreria e la sua cartella. Dalle opzioni si cambia la password, si
esce o si elimina l'account: i file restano sul server, in una cartella rinominata.

## Aggiornamenti

Con gli aggiornamenti automatici, ogni notte verso le 4 il server controlla se su GitHub c'è una versione
nuova, salva una copia dei database e la installa; se non parte, torna a quella di prima. A mano:

```bash
sudo dgallery-aggiorna             # aggiorna se c'è una versione nuova
sudo dgallery-aggiorna --controlla # dice solo se c'è
```

La copia riguarda account e libreria, **non** foto e video.

## Differenze dall'app Android

- L'editor (ritaglio, rotazione, taglio dei video) c'è solo nell'app Android.
- La ricerca di volti e animali la fa solo l'app Android; la PWA mostra ciò che ha trovato.
- Il testo nelle foto lo legge il server, non il telefono: dopo aver toccato *Testo* serve qualche secondo.
  Nell'app Android il tasto compare da solo dove c'è qualcosa da leggere.
- Il backup automatico lo fa solo l'app Android: un browser non può leggere le foto del telefono da solo.
- Senza rete la PWA mostra la libreria e le immagini già viste, mai quelle protette.
- Dentro la sezione protetta l'app Android blocca le schermate; un browser non può farlo.

## Sviluppo

- `shared/`: modello, date e testi (TypeScript, usato da server e web).
- `server/`: Node 24 che esegue TypeScript direttamente, `node:http` + `node:sqlite`; `sharp` e
  `heic-decode` per le immagini, `ffmpeg` per i video. Un database per account in `data/users/<id>/dgallery.db`.
- `tools/luoghi.mjs`: rifà l'elenco dei luoghi (`shared/luoghi/luoghi.bin`) dai file di GeoNames.
- `web/`: React 18 + Vite + framer-motion; la build finisce in `server/public`.

```bash
cd PWA/web && npm ci && npm run build
cd ../server && npm ci
DATA_DIR=./data MEDIA_DIR=./media INVITE_CODE=prova PORT=8098 node src/main.ts
```

Controlli: `npx tsc -p .` e `npm test` in `server/` (serve `ffmpeg`), `npm run build` in `web/`.

**Rilasciare una versione**: aumenta `version` in `server/package.json` e fai push su `main`: i server si
aggiornano la notte successiva. Un push senza cambio di versione non viene installato.

L'inventario della conversione è in [PORTING.md](PORTING.md).
