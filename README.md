<div align="center">

<img src="docs/icon.png" width="128" alt="Icona di D Gallery">

# D Gallery

**Le tue foto e i tuoi video, in un posto bellissimo.**

Una galleria nativa per Android, per telefono e tablet: veloce, originale, piena di animazioni. Fa parte della famiglia D, con [D Music](https://github.com/carellice/d-music), [D Note](https://github.com/carellice/d-note) e [D Home](https://github.com/carellice/hommaterial). Open source.

<a href="https://github.com/carellice/d-gallery/releases/latest"><img src="https://img.shields.io/github/v/release/carellice/d-gallery?label=Scarica%20APK&style=for-the-badge&color=FF6A88&labelColor=07051A" alt="Scarica l'APK"></a>

<img src="https://img.shields.io/badge/Android-8.0%2B-FFC15E?style=flat-square&labelColor=07051A" alt="Android 8.0+">
<img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-4DE1FF?style=flat-square&labelColor=07051A" alt="Kotlin e Jetpack Compose">
<img src="https://img.shields.io/badge/Telefono%20e%20tablet-%E2%9C%93-FF6A88?style=flat-square&labelColor=07051A" alt="Telefono e tablet">

</div>

<p align="center">
  <img src="docs/screenshots/foto.jpg" width="31%" alt="Foto">
  <img src="docs/screenshots/album.jpg" width="31%" alt="Album">
  <img src="docs/screenshots/visore.jpg" width="31%" alt="Visore">
</p>
<p align="center">
  <img src="docs/screenshots/tablet.jpg" width="95%" alt="D Gallery su tablet">
</p>

## Cosa fa

- **Foto e video per giorno**, dal più recente. Con due dita le miniature si allargano o si stringono (da 2 a 6 colonne); con tante colonne i giorni diventano mesi.
- **Ricordi**: le foto di oggi negli anni passati ("Un anno fa", "3 anni fa"), in card grandi che scorrono da sole con l'effetto Ken Burns. Se non ce ne sono, i mesi più ricchi.
- **Filtro** Tutto · Foto · Video.
- **Album**: le cartelle del telefono, più un album con tutti i video.
- **Preferiti**: il cuore su una foto o un video la ritrova qui.
- **Visore a tutto schermo** che si apre crescendo dalla miniatura e ci torna dentro quando lo chiudi. Si sfoglia di lato, si chiude trascinando in giù, si ingrandisce con due dita o con un doppio tocco (con la versione ad alta risoluzione che arriva mentre ingrandisci).
- **Video** con play/pausa, barra di avanzamento e tempo.
- **Dettagli**: data, nome, album, risoluzione, megapixel, peso, durata.
- **Selezione multipla** con una pressione lunga: condividi, aggiungi ai preferiti, elimina.
- **Elimina** sposta nel cestino di sistema (Android 11+), da cui si recupera.
- **Scorrimento veloce**: la maniglia a destra mostra il giorno mentre la trascini.
- **Telefono e tablet**: su schermi larghi la barra di navigazione diventa verticale e le colonne aumentano. Ruota liberamente.
- **Aggiornamenti dall'app**: tocca il logo in alto → Controlla aggiornamenti.

Tutto resta sul telefono: niente account, niente cloud. Funziona anche con l'accesso limitato a poche foto (Android 14+).

## Animazioni

La D del logo che si disegna all'apertura mentre il diaframma ruota e si apre, nebulose di sfondo che derivano, miniature che entrano a cascata e si riposizionano a molla quando cambi le colonne, ricordi in prospettiva 3D con le foto che si muovono piano, indicatori a gradiente che scivolano a molla, visore che cresce dalla miniatura, cuore che pulsa, pressioni a molla ovunque.

## Installazione

Scarica `DGallery-x.y.z.apk` dall'[ultima release](https://github.com/carellice/d-gallery/releases/latest) e aprilo sul telefono o sul tablet (Android 8.0 o successivo).

## Compilare

Serve JDK 17 e Android SDK. `gradlew assembleRelease` firma con la chiave indicata in `keystore.properties` (escluso da git); senza quel file firma con la chiave di debug. Gli aggiornamenti dall'app funzionano solo se ogni release è firmata con la stessa chiave.

| Percorso | Contenuto |
|---|---|
| `app/src/main/java/app/dgallery/Media.kt` | Lettura di foto e video da MediaStore, album, ricordi, date |
| `app/src/main/java/app/dgallery/Hub.kt` | Stato dell'app: schede, selezione, preferiti, eliminazione, aggiornamenti |
| `app/src/main/java/app/dgallery/Grid.kt` | Griglia per giorni, pizzico per le colonne, scorrimento veloce |
| `app/src/main/java/app/dgallery/Screens.kt` | Foto, ricordi, album, preferiti, navigazione, informazioni |
| `app/src/main/java/app/dgallery/Viewer.kt` | Visore, zoom, video, dettagli |
| `app/src/main/java/app/dgallery/Ui.kt` | Colori, logo animato, sfondo, componenti |
| `app/src/main/java/app/dgallery/Update.kt` | Aggiornamenti dalle release GitHub |

## Licenza

MIT
