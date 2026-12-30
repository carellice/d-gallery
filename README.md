<img src="docs/icon.png" width="100" alt="Icona di D Gallery">

# D Gallery

La galleria Android della famiglia D. Aprila per vedere gli ultimi scatti, sfogliare le cartelle e riprodurre i video del dispositivo. Se hai un NAS con CasaOS, salva lì le tue foto e libera spazio sul telefono.

[Scarica l’APK](https://github.com/carellice/d-gallery/releases/latest) · Android 8 o successivo

<img src="docs/screenshots/foto.png" width="31%" alt="Galleria per giorno"> <img src="docs/screenshots/album.png" width="31%" alt="Album e ricordi"> <img src="docs/screenshots/visore.png" width="31%" alt="Visore fotografico">

## Al primo avvio

La guida animata mostra la griglia, i gesti del visore e i preferiti usando illustrazioni di esempio. Compare una volta, anche al primo avvio dopo un aggiornamento dalla 2.0. Puoi saltarla e riaprirla dalle opzioni con **Rivedi la guida**. Se devi ancora scegliere le foto e i video da mostrare, la richiesta di accesso arriva dopo la guida.

<img src="docs/screenshots/guida.png" width="31%" alt="La griglia nella guida"> <img src="docs/screenshots/gesti.png" width="31%" alt="I gesti del visore"> <img src="docs/screenshots/ricordi.png" width="31%" alt="Album e preferiti">

Sul telefono la barra fluttuante permette di passare tra Galleria, Album e Preferiti. Quando selezioni più elementi, al suo posto trovi le azioni disponibili.

## Backup sul tuo NAS

D Gallery ha una versione per [CasaOS](PWA/README.md), da installare sul tuo server di casa con un comando:

```bash
curl -fsSL https://raw.githubusercontent.com/carellice/d-gallery/main/PWA/casaos/installa.sh | sudo bash
```

Poi, nelle opzioni dell’app, tocca **Backup sul tuo NAS**. Le foto e i video della fotocamera, e delle cartelle che scegli, vanno sul server da soli quando c’è il Wi-Fi. Con **Tutte le cartelle** le salvi tutte, anche quelle che nasceranno dopo. **Metti in pausa il backup**, nelle opzioni o con **Pausa** nella notifica, lo ferma finché non lo riprendi. **Libera spazio sul telefono** toglie dal telefono solo gli originali che il server conferma di avere in quel momento. Li ritrovi nella stessa griglia, con una nuvoletta, e da qualunque browser. **Scarica** li riporta sul telefono.

Dopo aver liberato il telefono, gli originali stanno solo sul disco del server: tienine una seconda copia.

## Trova una foto

- **Galleria** mostra gli scatti per giorno. Scegli Tutto, Foto o Video. Tocca la griglia o usa due dita per cambiare la dimensione delle miniature.
- **Album** raccoglie il cestino, gli screenshot, i luoghi, la pulizia, la sezione protetta, i ricordi degli ultimi dodici mesi con foto, le persone, gli animali e le cartelle.
- **Preferiti** raccoglie le foto e i video contrassegnati con il cuore.
- **Cerca** filtra per nome del file, album, luogo, mese o testo scritto nella foto. Dalla Galleria trova anche gli screenshot che contengono quel testo. Nella pagina Album cerca tra i nomi delle cartelle, delle persone e degli animali.

Quando la griglia contiene più giorni e supera lo schermo, trascina la maniglia a destra. Durante lo scorrimento appare la data completa.

## Screenshot

Le schermate catturate si riconoscono da sole, dal nome del file o dalla cartella. Non si mescolano alle foto: escono dalla Galleria e dai ricordi e si trovano tutte in **Album**, nella pagina **Screenshot**. Tra i preferiti restano visibili. Il backup non cambia: se avevi scelto la loro cartella, continua a salvarla.

## Luoghi

In **Album**, la pagina **Luoghi** raggruppa le foto e i video per il posto in cui sono stati fatti: Roma, Saturnia, Parigi. Il posto viene dalla posizione scritta dalla fotocamera nel file, e si vede anche nei dettagli. Il nome si trova con un elenco dentro l’app e dentro il server: le coordinate non vanno a nessun servizio esterno. Foto e video senza posizione restano fuori dalla pagina.

## Pulizia

In **Album**, la pagina **Pulizia** mette insieme le foto quasi uguali: gli scatti della stessa scena fatti a pochi minuti l’uno dall’altro e le copie della stessa foto, anche rimpicciolite. In ogni gruppo propone la **Migliore**, cioè la più nitida e grande; una foto tra i preferiti viene sempre tenuta. Tocca le miniature per decidere cosa resta, oppure **Confronta** per guardarle a schermo intero. **Elimina** toglie le altre del gruppo, **Tieni solo le migliori** fa lo stesso con tutti i gruppi, **Tieni tutte** nasconde un gruppo che ti va bene così. Quello che elimini passa dal cestino, come sempre. Screenshot e video restano fuori.

Il confronto avviene sul telefono e, per le foto sul NAS, sul tuo server.

## Persone e animali

Nella pagina Album tocca **Persone e animali** per attivare il riconoscimento, spento finché non lo scegli. D Gallery cerca i volti e gli animali nelle foto e raggruppa quelli che si somigliano. Chi compare in almeno due foto ha la sua cartella. Aprila e tocca la matita per darle un nome: scrivilo, oppure tocca **Scegli dai contatti** e prendi quello di un contatto del telefono. D Gallery vede solo il contatto che scegli, non la rubrica. Se la stessa persona finisce in due gruppi, dai a entrambi lo stesso nome: diventano uno solo. **Vedi tutti** apre una pagina con tutte le persone e gli animali insieme, da filtrare o cercare per nome.

Se in una foto aperta c’è un volto riconosciuto, in alto compare il tasto **Volti**: mostra chi è stato trovato, con un riquadro e il nome. Tocca un riquadro per correggerlo: scegli la persona giusta, scrivi un nome nuovo o indica che è qualcun altro. Se la persona giusta era già nella stessa foto, i due volti si scambiano. Vale solo per quella foto.

La ricerca avviene sul telefono, mentre l’app è aperta, e riprende da dove era rimasta. Dei video guarda il primo fotogramma. Gli animali si riconoscono dall’aspetto complessivo, quindi due animali molto simili possono finire insieme. Volti e nomi restano fuori dai backup di Android. Dalle opzioni puoi spegnere il riconoscimento o usare **Cancella volti e nomi**.

Se il NAS è collegato, gruppi e nomi stanno lì e sono uguali su tutti i tuoi dispositivi, anche nel browser: un nome dato da una parte compare dappertutto. Basta un telefono con il riconoscimento attivo. In Wi-Fi guarda anche le foto che stanno solo sul NAS, caricate dal browser o da un altro telefono, in una versione ridotta. Al NAS vanno i vettori dei volti, cioè i numeri che dicono chi somiglia a chi, e la loro posizione nella foto. **Cancella volti e nomi** li toglie anche da lì.

## Testo nelle foto

Apri una foto in cui c’è scritto qualcosa, come un cartello, uno scontrino o un foglio: in alto compare il tasto **Testo**. Toccalo e le parole si evidenziano sulla foto. Tocca una parola o trascina il dito fino a dove ti serve, poi scegli **Copia** o **Condividi**. Se non scegli niente, **Copia tutto** prende tutto il testo. Con due dita puoi ingrandire anche mentre scegli.

La lettura avviene sul telefono, anche senza rete, e la foto non esce da lì. Riconosce l’alfabeto latino, anche se la foto è storta o di traverso. Non legge i video, le foto nel cestino e quelle nella sezione protetta.

Il testo entra nella **ricerca**: scrivi “panificio” o “13,30” e trovi lo scontrino. Vale una parola o una frase come si legge nella foto, senza badare a maiuscole e a capo. Le foto si leggono in sottofondo, dalla più recente: quelle che stanno solo sul telefono le legge l’app mentre è aperta, le altre il NAS, con il server 1.7.0 o successivo. Con molte foto la prima volta può servire più di un giorno. Il testo resta sul telefono e sul tuo server. Quando elimini per sempre una foto o la metti nella sezione protetta, si cancella.

Il tasto **Testo** c’è anche nel [browser](PWA/README.md#foto-e-video-sul-server), con il server 1.6.0 o successivo: lì la lettura la fa il tuo NAS.

## Sezione protetta

Nelle opzioni tocca **Sezione protetta** e scegli un PIN da 6 a 12 cifre. Poi apri una foto o un video, o selezionane più d’uno, e tocca **Proteggi**: escono dalla galleria, dagli album, dalle persone, dai luoghi e dalla ricerca, e si ritrovano solo in **Album**, nella pagina **Protetta**. Si apre con il PIN oppure, se lo attivi dalle sue opzioni, con l’impronta o il volto. Si richiude da sola quando lasci la pagina o l’app. Dentro le schermate e le registrazioni sono bloccate, e l’anteprima tra le app recenti resta nera. **Togli da qui** riporta la foto in galleria, **Elimina per sempre** non passa dal cestino.

Se il NAS è collegato, la sezione sta lì, cifrata, ed è la stessa anche nel [browser](PWA/README.md#sezione-protetta). Serve il server 1.2.0 o successivo. Senza NAS sta sul telefono, cifrata: chi copia i file della memoria non li legge.

Da sapere prima di usarla:

- **Il PIN non si recupera.** Senza PIN e senza impronta le foto protette non le apre nessuno: si può solo eliminare la sezione e ricominciare.
- Dopo alcuni PIN sbagliati bisogna aspettare, ogni volta di più.
- La sezione sul telefono sparisce se disinstalli l’app o ne cancelli i dati, e non entra nei backup di Android.
- Quando proteggi una foto del telefono, alla fine Android chiede di eliminare l’originale: conferma. Se rifiuti, l’originale resta leggibile dalle altre app e la sezione te lo ricorda.
- D Gallery protegge la sua copia. Quelle già inviate, salvate in altre app o in altri cloud restano dove sono. Un file eliminato può essere ancora recuperabile dal disco con strumenti da laboratorio.

## Modifica una copia

Apri una foto o un video e tocca la matita. Trascina gli angoli per ritagliare, sposta il riquadro dal centro, scegli il formato quadrato o ruota di 90°. Nei video puoi anche regolare inizio e fine con i due cursori e togliere l’audio. **Salva copia** crea un nuovo file. Le foto vengono esportate come JPEG o PNG statici, i video come MP4 secondo i codec del dispositivo. L’originale conserva i suoi metadati.

## Presentazione

Tocca **Presentazione** accanto alla ricerca per avviare tutta la galleria, la cartella aperta o i preferiti. Tocca lo schermo per i comandi e scorri lateralmente per cambiare diapositiva. Nelle impostazioni del lettore scegli contenuti, durata, ordine, transizioni, audio e aspetto.

Il lettore locale in `app/src/main/assets/slides` deriva da [D Slideshow](https://github.com/carellice/slideshower/tree/8192f05/app). Usa il motore e le transizioni originali. D Gallery fornisce direttamente la raccolta autorizzata, senza selettore di cartelle separato.

## Sfoglia e condividi

Tocca una miniatura per aprirla. Alla chiusura, la foto o il video rientra nella miniatura corrente se è ancora visibile. Scorri di lato o scegli un fotogramma nella striscia di anteprime. Usa due dita o un doppio tocco per ingrandire una foto. Trascinala verso il basso per chiudere. Per un video premi Play e usa la barra per spostarti nel filmato.

Tieni premuta una miniatura per selezionare più elementi. Puoi condividerli, aggiungerli ai preferiti o eliminarli. Da Android 11 finiscono nel **Cestino**, in cima alla pagina Album: ci restano 30 giorni, poi Android li elimina. Ogni miniatura mostra i giorni rimasti, e da lì puoi ripristinare, eliminare per sempre o svuotare tutto. Su Android 8–10 l’eliminazione dal telefono è definitiva e richiede conferma. Se il NAS è collegato, il cestino mostra anche quello del server, su ogni versione.

## Sul tablet

La barra laterale offre le tre sezioni e scorciatoie per le cartelle principali. La griglia regola il numero di colonne in base allo spazio disponibile. La grafica segue il design system Dueffe: solo tema scuro, testo avorio e accento oro.

<img src="docs/screenshots/tablet.png" width="60%" alt="Galleria su tablet">

Le schermate mostrano illustrazioni di prova. L’app legge i contenuti autorizzati tramite MediaStore. Funziona offline e non carica i file su alcun server, tranne il tuo NAS se lo colleghi. Il controllo degli aggiornamenti da GitHub si avvia dalle opzioni.

## Compilazione

Servono JDK 17 e Android SDK 36. Esegui `./gradlew :app:assembleDebug` e, con un emulatore di prova, `./gradlew :app:connectedDebugAndroidTest`. `ServerTest` e `VaultTest` provano anche il giro completo con un server avviato sul computer: aggiungi `-Pandroid.testInstrumentationRunnerArguments.server=http://10.0.2.2:8098 -Pandroid.testInstrumentationRunnerArguments.invite=<codice>`. Su Windows usa `gradlew.bat`. Per firmare una release con la tua chiave configura localmente `keystore.properties`. In sua assenza la build usa la firma di debug.

## Licenza

[MIT](LICENSE). Il riconoscimento usa [ONNX Runtime](https://onnxruntime.ai) (MIT) e i modelli [YuNet](https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_yunet) (MIT), [SFace](https://github.com/opencv/opencv_zoo/tree/main/models/face_recognition_sface), [YOLOX-nano](https://github.com/Megvii-BaseDetection/YOLOX) e [DINOv2-small](https://huggingface.co/onnx-community/dinov2-small) (Apache 2.0). Il testo nelle foto lo legge [ML Kit](https://developers.google.com/ml-kit/vision/text-recognition/v2) di Google, sul telefono e senza l’invio di statistiche; nel browser i modelli PP-OCRv5 di [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) (Apache 2.0) sul server. I nomi dei luoghi vengono da [GeoNames](https://www.geonames.org) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)), ridotti da `PWA/tools/luoghi.mjs`. I font Bricolage Grotesque e Inter sono distribuiti con licenza [SIL OFL 1.1](https://openfontlicense.org).
