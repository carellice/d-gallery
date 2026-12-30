# D Gallery · port to PWA

Checklist of the conversion from the Android app (Kotlin + Jetpack Compose). Status: `verified` = compared
in the browser with the native app; `done` = written, not compared side by side; `omitted` = Android only.

Native sources: `app/src/main/java/app/dgallery/`. Web files: `PWA/web/src/`.

## Where the files come from (the big difference)

| Native | PWA |
|---|---|
| MediaStore of the phone (`MediaStoreRepo.load`) | Server scans `MEDIA_DIR/<username>/`: every folder is an album |
| Files taken by the camera | Backup from the Android app (`Backup.kt`), uploads from the browser, files copied by hand |
| MediaStore columns | `sharp` / `heic-decode` / `ffprobe`: size, date taken, duration (`server/src/media.ts`) |
| `_ID` | row id in the account database; identity is the SHA-256 of the bytes |
| `content://` uri | `GET /api/media/<id>/file` (HTTP Range), `/preview` (2048 or 4096 px JPEG), `/thumb` |
| Android trash, 30 days | `trashedAt` in the database, purged by the server after 30 days |
| Favorites in SharedPreferences | `favorite` in the database, shared by phone and browser |

## Screens

| Screen | Native file | Web file | Status |
|---|---|---|---|
| Welcome → login / registration | Ui.kt `Welcome` | `screens/Login.tsx` | verified |
| Animated guide, 3 pages | Guide.kt | `screens/Guide.tsx` | verified |
| Timeline by day, tile sizes, pinch, long press, date handle | Grid.kt `Timeline`, `Tile`, `DateHandle` | `screens/Timeline.tsx` | verified |
| Header, search, Tutto/Foto/Video, sidebar on wide screens, floating bar, selection actions | Screens.kt | `screens/Library.tsx` | verified |
| Albums: trash, memories, folders | Grid.kt `Folders`, `Shelf` | `screens/Folders.tsx` | verified |
| Trash: days left, restore, erase, empty | Screens.kt `TrashActions` | `screens/Library.tsx` | verified |
| Viewer: swipe, zoom, pull down, filmstrip, video, details | Viewer.kt | `screens/Viewer.tsx` | verified |
| Slideshow (D Slideshow player) | Slides.kt, `assets/slides` | `screens/Slides.tsx` | verified |
| Options | Ui.kt `Options` | `screens/Options.tsx` + account, upload, rescan | verified |
| Toast, dialogs, sheets, aurora background | Ui.kt | `components/` | verified |
| Photo and video editor | Editor.kt, Export.kt | | omitted |
| People and animals: rows in Album, page with everyone, names, whose face it is in a photo | Grid.kt `Face`, `PeoplePage`, Screens.kt `NameDialog`, Viewer.kt `Frames`, `Assign` | `screens/Folders.tsx`, `App.tsx` `NameForm`, `screens/Faces.tsx` | verified; the phones look for the faces, `server/src/faces.ts` keeps the groups |
| Places | Grid.kt `PlacesPage`, Places.kt | `screens/Folders.tsx` `Places`, `server/src/places.ts` | verified |
| Cleanup: similar photos, the best one | Cleanup.kt | `screens/Cleanup.tsx`, `server/src/look.ts`, `similar()` in `shared/media.ts` | verified; the same rules are written twice, with the same test in both |
| Protected section | Protected.kt, Vault.kt | `screens/Protected.tsx`, `lib/vault.ts`, `server/src/vault.ts` | verified; Android blocks screenshots there and can also keep a section on the phone alone |

## Android app on the server (4.0.0)

| What | File |
|---|---|
| HTTP client, session in the Android Keystore, copy of the library, phone + server merge | `Server.kt` |
| Backup: what to send, hashing of the original bytes, resumable upload, WorkManager, live check before deleting | `Backup.kt` |
| Connection, folders, state, free space | `ServerScreen.kt` |
| Tests, including a full round trip with a real server | `androidTest/ServerTest.kt`, `androidTest/VaultTest.kt` |

Rules that protect the originals:

1. A file is "on the NAS" only if its SHA-256, computed from the original bytes, is on the server.
2. The server answers `ok` to `/api/check` only after looking at the file on its disk.
3. "Libera spazio" asks again right before deleting, and skips files changed since they were read.
4. An unmounted disk never empties the library, and never receives uploads.
