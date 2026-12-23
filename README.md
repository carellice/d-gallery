<img src="docs/icon.png" width="100" alt="Icona di D Gallery">

# D Gallery

La galleria Android della famiglia D. Aprila per vedere gli ultimi scatti, sfogliare le cartelle e riprodurre i video del dispositivo.

[Scarica l’APK](https://github.com/carellice/d-gallery/releases/latest) · Android 8 o successivo

<img src="docs/screenshots/foto.png" width="31%" alt="Galleria per giorno"> <img src="docs/screenshots/album.png" width="31%" alt="Album e ricordi"> <img src="docs/screenshots/visore.png" width="31%" alt="Visore fotografico">

## Al primo avvio

La guida animata mostra la griglia, i gesti del visore e i preferiti usando illustrazioni di esempio. Compare una volta, anche al primo avvio dopo un aggiornamento dalla 2.0. Puoi saltarla e riaprirla dalle opzioni con **Rivedi la guida**. Se devi ancora scegliere le foto e i video da mostrare, la richiesta di accesso arriva dopo la guida.

<img src="docs/screenshots/guida.png" width="31%" alt="La griglia nella guida"> <img src="docs/screenshots/gesti.png" width="31%" alt="I gesti del visore"> <img src="docs/screenshots/ricordi.png" width="31%" alt="Album e preferiti">

Sul telefono la barra fluttuante permette di passare tra Galleria, Album e Preferiti. Quando selezioni più elementi, al suo posto trovi le azioni disponibili.

## Trova una foto

- **Galleria** mostra gli scatti per giorno. Scegli Tutto, Foto o Video. Tocca la griglia o usa due dita per cambiare la dimensione delle miniature.
- **Album** raccoglie le cartelle e i ricordi degli ultimi dodici mesi con foto.
- **Preferiti** raccoglie le foto e i video contrassegnati con il cuore.
- **Cerca** filtra per nome del file, album o mese. Nella pagina Album cerca tra i nomi delle cartelle.

Quando la griglia contiene più giorni e supera lo schermo, trascina la maniglia a destra. Durante lo scorrimento appare la data completa.

## Modifica una copia

Apri una foto o un video e tocca la matita. Trascina gli angoli per ritagliare, sposta il riquadro dal centro, scegli il formato quadrato o ruota di 90°. Nei video puoi anche regolare inizio e fine con i due cursori e togliere l’audio. **Salva copia** crea un nuovo file. Le foto vengono esportate come JPEG o PNG statici, i video come MP4 secondo i codec del dispositivo. L’originale conserva i suoi metadati.

## Presentazione

Tocca **Presentazione** accanto alla ricerca per avviare tutta la galleria, la cartella aperta o i preferiti. Tocca lo schermo per i comandi e scorri lateralmente per cambiare diapositiva. Nelle impostazioni del lettore scegli contenuti, durata, ordine, transizioni, audio e aspetto.

Il lettore locale in `app/src/main/assets/slides` deriva da [D Slideshow](https://github.com/carellice/slideshower/tree/8192f05/app). Usa il motore e le transizioni originali. D Gallery fornisce direttamente la raccolta autorizzata, senza selettore di cartelle separato.

## Sfoglia e condividi

Tocca una miniatura per aprirla. Alla chiusura, la foto o il video rientra nella miniatura corrente se è ancora visibile. Scorri di lato o scegli un fotogramma nella striscia di anteprime. Usa due dita o un doppio tocco per ingrandire una foto. Trascinala verso il basso per chiudere. Per un video premi Play e usa la barra per spostarti nel filmato.

Tieni premuta una miniatura per selezionare più elementi. Puoi condividerli, aggiungerli ai preferiti o eliminarli. Da Android 11 l’app richiede lo spostamento nel cestino di sistema. Su Android 8–10 l’eliminazione è definitiva e richiede conferma.

## Sul tablet

La barra laterale offre le tre sezioni e scorciatoie per le cartelle principali. La griglia regola il numero di colonne in base allo spazio disponibile. La grafica segue il design system Dueffe: solo tema scuro, testo avorio e accento oro.

<img src="docs/screenshots/tablet.png" width="60%" alt="Galleria su tablet">

Le schermate mostrano illustrazioni di prova. L’app legge i contenuti autorizzati tramite MediaStore. Funziona offline e non carica i file su un server. Il controllo degli aggiornamenti da GitHub si avvia dalle opzioni.

## Compilazione

Servono JDK 17 e Android SDK 36. Esegui `./gradlew :app:assembleDebug` e, con un emulatore di prova, `./gradlew :app:connectedDebugAndroidTest`. Su Windows usa `gradlew.bat`. Per firmare una release con la tua chiave configura localmente `keystore.properties`. In sua assenza la build usa la firma di debug.

## Licenza

[MIT](LICENSE). I font Bricolage Grotesque e Inter sono distribuiti con licenza [SIL OFL 1.1](https://openfontlicense.org).
