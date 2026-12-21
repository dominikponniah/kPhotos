# kDrive-Port – Phase 0: Analyse

Status: Analyse, keine Codeänderung. Aktualisiert mit der offiziellen OpenAPI-Spec. Phase 1 beginnt erst nach Freigabe.

## 1. Quellenlage der kDrive-API

Primärquelle ist jetzt die **offizielle OpenAPI-Spec** (OpenAPI 3.1, „API Reference - Developer tools 1.0.0", 278 Pfade, davon 151 unter `/drive/`), die du hochgeladen hast. Ergänzend gilt der Quellcode des rclone-kDrive-Backends als Gegenprobe (Drittquelle):

- https://rclone.org/kdrive/ sowie `backend/kdrive/{kdrive.go, api/types.go, multipart.go}` im rclone-Repo
- Nicht gelesen: https://developer.infomaniak.com/getting-started (Portal rendert clientseitig, per Abruf nur leerer Text). Deshalb bleibt offen, wie ein Token oder eine OAuth-App im Manager angelegt wird.

Legende: **[Spec]** = in der OpenAPI-Spec belegt. **[rclone]** = nur im rclone-Code gesehen. **[unverifiziert]** = in keiner der beiden Quellen belegt. Die Spec beschreibt Parameter, aber nicht, wie sich die Endpunkte in der Praxis verhalten (Qualität, Limits). Das ist beim ersten Test gegen ein echtes kDrive zu prüfen.

### 1.1 Authentifizierung

| Punkt | Befund |
| --- | --- |
| Zwei Sicherheitsschemata: `oAuth` (Authorization Code) und `bearerAuth` (HTTP Bearer, Format JWT) | [Spec] |
| Authorize-URL `https://login.infomaniak.com/authorize`, Token-URL `https://login.infomaniak.com/token` | [Spec], [rclone] |
| PKCE, kein Client-Secret, Scope `drive` | [rclone]. Die Spec nennt weder PKCE noch Scopes (keine Scope-Angaben pro Operation) |
| Alle Drive-Endpunkte akzeptieren `bearerAuth` | [Spec] |
| Redirect-URI für Android, Registrierung einer eigenen OAuth-Client-ID | [unverifiziert] (rclones Client-ID darf nicht wiederverwendet werden) |
| Persönlicher API-Token (Bearer) anlegen, Scopes und Laufzeit | [unverifiziert] (Seite „getting-started" nicht lesbar) |
| Token-Laufzeit, Refresh-Token | [unverifiziert] |

### 1.2 Endpunkte

Basis: `https://api.infomaniak.com` [Spec]. IDs sind Integer. Der Root-Ordner hat die file_id `1` [Spec]. Versionsprefixe (/2/ oder /3/) variieren je Endpunkt, so wie unten angegeben.

| Funktion | Methode und Pfad | Status |
| --- | --- | --- |
| kDrives auflisten | `GET /2/drive?account_id=*` oder `GET /2/drive/users/{user_id}/drives` | [Spec]. **Woher `account_id`/`user_id` kommt, ist nicht belegt** (kein Profil-Endpunkt in der Spec) → [unverifiziert]. Fallback: `drive_id` manuell eingeben (steht in der kDrive-Web-URL), wie bei rclone |
| Drive-Info, Quota | `GET /2/drive/{drive_id}` | [Spec], [rclone] |
| Datei/Ordner lesen | `GET /3/drive/{d}/files/{id}` | [Spec] |
| Ordner auflisten | `GET /3/drive/{d}/files/{id}/files`, Query: `cursor`, `limit`, `with`, `order_by` (`added_at`, `last_modified_at`, `mime_type`, `name`, `revised_at`, `size`, `type`, `updated_at`), `order`, `depth` (`child`\|`unlimited`), `type` (`dir`\|`file`\|`vault`) | [Spec]. Höchstwert von `limit`: [unverifiziert] (rclone nutzt 1000) |
| Zuletzt geändert (ganzes Drive) | `GET /3/drive/{d}/files/last_modified` (cursor, limit, order) | [Spec] |
| Suche | `GET /3/drive/{d}/files/search`, Query u. a.: `query`, `query_scope`, `types` (u. a. `image`), `extensions`, `modified_after`/`modified_before`, `directory_id`, `depth`, `cursor`, `limit`, `order_by` (`last_modified_at`\|`relevance`) | [Spec]. Ob `types` auch `video` kennt, ist nicht geprüft |
| Existenzprüfung | `POST /2/drive/{d}/files/exists` | [Spec]. Eignet sich für Duplikaterkennung, Body nicht geprüft |
| Kind per Name | `GET /3/drive/{d}/files/{id}/name` | [Spec], [rclone] |
| Ordner anlegen | `POST /3/drive/{d}/files/{id}/directory` | [Spec], [rclone] |
| Upload direkt | `POST /3/drive/{d}/upload`, Body `application/octet-stream`. Query: `total_size`* (Pflicht), `file_name`, `directory_id` oder `directory_path`, `conflict`, `created_at`, `last_modified_at`, `total_chunk_hash`, `file_id` (Ersetzen), `client_token`, Header `If-Match` | [Spec]. Bis zu welcher Größe direkt: [rclone] = bis zur Chunkgröße |
| Upload per Session | `POST /3/drive/{d}/upload/session/start` (JSON; Pflicht: `total_chunks`, `total_size`; optional `conflict`, `created_at`, `last_modified_at`, `directory_id`/`directory_path`, `file_id`, `file_name`) → danach `POST …/session/{token}/chunk` (Query `chunk_number`, `chunk_size`, `chunk_hash`) → `POST …/session/{token}/finish`. Abbruch: `DELETE /3/drive/{d}/upload/session/{token}`. Es gibt auch Batch-Varianten (`…/batch/start`, `…/batch/finish`) | [Spec]. `upload_url` in der Start-Antwort und XXH3-Hash: [rclone] |
| Download | `GET /2/drive/{d}/files/{id}/download` (200 oder 416, also Range-Requests). Zusätzlich `GET …/temporary_url` | [Spec] |
| **Thumbnail** | `GET /2/drive/{d}/files/{id}/thumbnail?width=&height=` → `image/*` (Fehler 403, 503). Dazu `GET …/preview` (width, height, quality) | [Spec] |
| Papierkorb: in den Papierkorb | `DELETE /2/drive/{d}/files/{id}` | [Spec], [rclone] |
| **Papierkorb listen** | `GET /3/drive/{d}/trash` (cursor, limit, `order_by` inkl. `deleted_at`, `type`); Unterordner `GET …/trash/{id}/files`; Thumbnail `GET /2/…/trash/{id}/thumbnail` | [Spec] |
| **Wiederherstellen** | `POST /2/drive/{d}/trash/{id}/restore`, Body: `destination_directory_id` (Pflicht) | [Spec] |
| Endgültig löschen / leeren | `DELETE /2/drive/{d}/trash/{id}` / `DELETE /2/drive/{d}/trash` | [Spec] |
| **Änderungen (Events)** | `GET /3/drive/{d}/activities` (cursor, `has_more`, `response_at`, `from`/`until`, `actions`, `depth`, `files`, `order`, `lang`* Pflicht). Aktionen u. a. `file_create`, `file_update`, `file_trash`, `file_restore`, `file_move`, `file_rename`, `trash_empty`. Pro Datei: `GET /3/drive/{d}/files/{id}/activities` | [Spec] |
| Verschieben, Kopieren, Umbenennen | `POST /3/drive/{d}/files/{id}/move/{dest}`, `…/copy/{dest}`, `POST /2/drive/{d}/files/{id}/rename` | [Spec] |
| Datum setzen | `POST /3/drive/{d}/files/{id}/last-modified`, `…/created-at` | [Spec] |
| Hash | `GET /2/drive/{d}/files/{id}/hash` | [Spec] |
| Favoriten | `POST`/`DELETE /2/drive/{d}/files/{id}/favorite`, Liste `GET /3/drive/{d}/files/favorites` | [Spec] |
| Kategorien (drive-weit, mit Rechten) | `GET/POST /2/drive/{d}/categories`, `POST /2/drive/{d}/files/{id}/categories/{cid}` | [Spec]. Als Ersatz für Labels möglich, aber nicht erprobt |
| Versionen | `GET /3/drive/{d}/files/{id}/versions`, Wiederherstellen `…/versions/{vid}/restore` | [Spec] |
| Öffentliche Links | `GET/POST/PUT/DELETE /2/drive/{d}/files/{id}/link` | [Spec], [rclone] |
| ZIP mehrerer Dateien | `POST /3/drive/{d}/files/archives`, Abruf `GET /2/drive/{d}/files/archives/{uuid}` | [Spec] |
| Schlafendes Drive wecken | `POST /3/drive/{d}/wake` | [Spec]. Ein Backup-Client sollte das beachten |

Datei-Objekt [Spec]: Feld `size`, `mime_type`, `hash`, `has_thumbnail`, `conversion_capabilities` stehen im Dateischema (`File`). Allgemein: `id`, `name`, `type`, `path`, `status`, `parent_id`, `created_at`, `added_at`, `last_modified_at`, `revised_at`, `updated_at`, `is_favorite`, `categories`, `etag`. Welche Felder die Listenantwort ohne `with=…` tatsächlich mitliefert, nennt die Spec nicht (die erlaubten `with`-Werte sind nicht aufgezählt; rclone nutzt `with=path,hash`). → beim ersten Test prüfen.

Antwort-Hülle [Spec]: `result` (`success`, `error`, `asynchronous`) und `data`. Listen und Activities tragen `cursor`, `has_more`, `response_at`. Die Drive-Liste ist dagegen seitenbasiert (`total`, `page`, `pages`, `items_per_page`).

Limits [rclone]: Chunk 1 MB bis 1 GB, höchstens 10 000 Chunks, Datei bis 1 TiB. Hash XXH3 (`total_chunk_hash`/`chunk_hash`). In der Spec: Schrägstriche in `file_name` werden durch Doppelpunkte ersetzt, `conflict` hat den Standard `error`.

Fehler/Rate-Limit: `429` ist in der Spec bei 15 Operationen dokumentiert, aber **ohne Zahlenwerte und ohne `Retry-After`** → Backoff selbst festlegen. rclone wiederholt bei 408, 429, 500, 502, 503, 504, 509 [rclone].

### 1.3 Folgen für die Planung

1. **Thumbnails sind belegt** (`/thumbnail?width&height`). Offen sind nur Qualität, Latenz und Rate-Limit bei einer Timeline mit Tausenden Kacheln. Ein lokaler Thumbnail-Cache (Datei oder Room) bleibt nötig.
2. **Kein Foto-Konzept in der API**: kein Photos-Volume, keine Alben, kein EXIF-Feld im Dateischema, kein Aufnahmedatum. Die Timeline wird aus dem Ordnerbaum plus `created_at`/`last_modified_at` und lokaler Room-Datenbank aufgebaut. Beim Upload lassen sich `created_at` und `last_modified_at` setzen, damit das Aufnahmedatum erhalten bleibt.
3. **Events sind belegt** über `activities` mit Cursor. Das ersetzt das Polling nicht komplett (Cursor-Gültigkeit und Aufbewahrungsdauer sind unbekannt), reicht aber für inkrementelle Synchronisierung. Fallback: `files/last_modified` oder Listing.
4. **Papierkorb ist vollständig** (listen, wiederherstellen, endgültig löschen). Das README-Feature „Cloud-Papierkorb" ist also abbildbar.
5. **Drive-Auswahl**: Ohne belegte Quelle für `account_id` startet die App mit manueller `drive_id`-Eingabe.

## 2. Verschlüsselungs-Entscheidung (Freigabe nötig)

kDrive speichert Dateien nicht Ende-zu-Ende-verschlüsselt. Proton tut das. Ich implementiere erst nach deiner Wahl.

| | (a) Klartext-Upload | (b) Clientseitige Verschlüsselung (AES-GCM, Schlüssel im Android Keystore) |
| --- | --- | --- |
| Aufwand | gering | hoch |
| Thumbnails in der Cloud-Timeline | serverseitig über `/thumbnail` möglich | nicht möglich, nur lokal erzeugt nach Download |
| Cloud-Suche, Web-/Desktop-Ansicht in kDrive | funktioniert | nicht lesbar (Dateien sind Binärdaten) |
| Andere Geräte | funktioniert | Schlüssel muss übertragen werden. Verlust des Schlüssels heißt Datenverlust (deine Verantwortung) |
| UI-Hinweis | „Fotos liegen unverschlüsselt bei Infomaniak" | Schlüsselsicherung/-export nötig |

Empfehlung: **(a)** als Standard, (b) später optional. Begründung: Du nutzt kDrive vermutlich auch über Web, Desktop und Synchronisierung, und (b) bricht genau das.

## 3. Proton-Funktion → kDrive

| Proton-Funktion (README) | kDrive-Äquivalent | Bewertung |
| --- | --- | --- |
| Konto-Login (ProtonCore Account Manager, Human Verification, Plan, Payment) | OAuth2/PKCE Login oder API-Token | ersetzbar, UI neu |
| Foto-Backup (Wi-Fi-only, fortlaufend, parallel, fortsetzbar) | Direct- und Session-Upload [Spec] | ersetzbar, Worker/Queue bleiben |
| Duplikaterkennung beim Upload | `files/exists`, Hash (XXH3), Name+Größe | ersetzbar |
| Lighter uploads (Kompression), Metadaten-Stripping | rein lokal | unverändert |
| Cloud-Timeline | Listing (`…/files`, cursor) + Datenbank-Cache | ersetzbar |
| Cloud-Thumbnails (verschlüsselt, CDN-Blöcke) | `GET …/thumbnail?width&height` [Spec] | ersetzbar. Latenz/Rate-Limit testen, lokaler Cache nötig |
| Download, Offline-Speichern | `GET …/download` (Range, 416) [Spec] | ersetzbar |
| Cloud-Papierkorb (anzeigen, wiederherstellen, endgültig löschen) | `GET /3/…/trash`, `POST …/restore`, `DELETE …/trash/{id}` [Spec] | ersetzbar |
| Alben (cloud-native, verschlüsselt, Rollen) | kein Pendant | lokal in Room oder Unterordner. **Nicht nachbauen** |
| Geteilte Alben, Einladungen, Viewer/Editor-Rollen | kein Pendant (nur öffentliche Links [rclone]) | nicht unterstützt |
| Öffentliche Links mit Ablaufdatum | `…/link` [Spec] | ersetzbar (Ablauffeld im Body nicht geprüft) |
| Labels (bis 5 pro Foto) | drive-weite Kategorien [Spec], mit Rechten und nicht erprobt | Vorschlag: lokal in Room, kDrive-Kategorien nicht anfassen |
| Favoriten | `…/favorite` [Spec] | ersetzbar (kDrive-native Favoriten) |
| Hidden (Cloud-Teil) | kein Pendant | lokal ausblenden, Dateien nicht verschieben |
| ML-/Gesichts-/Such-Snapshots in Drive (data/mlsync) | als normale Dateien in einem App-Ordner ablegbar | ersetzbar, ohne Proton-Kryptografie (Klartext, siehe Abschnitt 2) |
| Einstellungs-Sync (data/settingssync), Album-Reihenfolge (data/albumorder) | wie oben | ersetzbar |
| Revisionen / Datei ersetzen | `conflict`, `file_id`, `…/versions` [Spec] | ersetzbar |
| Event-Feed (SdkEventOps) | `GET /3/…/activities` mit Cursor [Spec] | ersetzbar. Polling als Fallback |
| EXIF-Aufnahmedatum/Ort aus der Cloud | kDrive liefert nur Datei-Metadaten (last_modified_at) | App liest EXIF nach Download oder legt es lokal ab |
| Zertifikats-Pinning auf Proton-Hosts (di/CoreModule.kt) | Pinning auf `api.infomaniak.com`, `login.infomaniak.com` und Upload-Hosts | ersetzbar (Hosts und Pins zu ermitteln) |
| Rein lokale Funktionen (Editor, Gesichter, OCR, Karte, Duplikatfinder, Lock, Widget, Updater, News) | – | unverändert |

## 4. Kopplungspunkte

213 Dateien importieren `me.proton.*`. Aufschlüsselung nach Paket (Importzeilen): core.domain 140, core.accountmanager 112, drive.sdk 84, core.network 37, core.user 30, core.key 26, core.crypto 24, core.payment 23, core.auth 13, core.account 13, übrige je ≤ 11.

| Datei/Verzeichnis (unter `app/src/main/kotlin/eu/akoos/photos/`) | Was ersetzt wird |
| --- | --- |
| `data/sdk/*` (15 Dateien, ca. 2 900 Zeilen: `SdkDriveClientProvider`, `Sdk{Listing,PhotoUpload,PhotoDownload,Trash,Album,Shared,Event,NodeDetails,PhotoTag}Ops`, `SdkRouting`, `SdkGate`, `SdkHttpApi`, `CoreSdkHttpClient`, `CoreAddressResolvers`) | Proton Drive SDK. Entfällt, ersetzt durch `KDriveBackend` |
| `data/api/DriveApiService.kt` (ca. 520 Zeilen), `PhotosApiClient.kt`, `dto/`, `model/` | Proton-REST (Volumes, Shares, Links, Revisionen, Alben, Einladungen). Entfällt |
| `data/repository/drive/*` (28 Dateien: `PhotoUploadService`, `PhotoDownloadService`, `PhotoStreamService`, `CloudTrashService`, `AlbumService`, `AlbumSharingService`, `AlbumCryptoChain`, `OwnerAlbumKeyCache`, `SharedAlbumKeyStore`, `PhotosVolumeBootstrap`, `PhotosShareService`, `CdnBlockFetcher`, `Thumbnail*`, …) | Ordner-/Foto-Logik gegen `CloudBackend`. Krypto-Dateien (`AlbumCryptoChain`, Key-Caches) entfallen |
| `data/repository/DrivePhotoRepositoryImpl.kt`, `DriveReplaceFollowSource.kt` | Repository-Kern, Umbau auf `CloudBackend` |
| `data/mlsync/*` (u. a. `AddressKeyEnvelopeCrypto`, `MlDriveStore`, `*Sealing`) | Snapshot-Sync in Drive. Speicherort neu, Verschlüsselung gemäß Abschnitt 2 |
| `data/settingssync/*`, `data/albumorder/*`, `data/sharedbackup/*` | Snapshot-Sync und Drive-Kopienspeicher |
| `domain/usecase/*` (40 Dateien mit `me.proton`-Imports, vor allem `UserId` aus `core.domain`) | Typen und Aufrufe auf das Interface umstellen |
| `worker/*` (10 Dateien mit Proton-Imports: `SyncWorker`, `PhotoSaveWorker`, `MlSyncWorker`, `LabelSyncWorker`, `ImportWorker`, …) | Aufrufe am Interface. Logik bleibt |
| `di/CoreModule.kt` (u. a. `CertificatePinner`), `di/NetworkModule.kt`, `di/RepositoryModule.kt`, `di/StubModule.kt` | Hilt-Bindings und OkHttp-Client mit neuem Auth/Pinning |
| `presentation/settings/*` (13 Dateien), `presentation/common`, `presentation/people`, `presentation/albums`, `widget/*`, `service/*`, `util/*` | Login-/Konto-UI, Albums-Ansichten, Widget (Cloud-Modus), Hilfsfunktionen |
| `app/build.gradle.kts` (ca. Zeilen 179–201), `gradle/libs.versions.toml` (`protonCore = 36.8.1`, `proton-*`, `*-dagger`), `app/proguard-rules.pro` und `app/proguard-strip-logs.pro` (enthalten Proton-Verweise) | Abhängigkeiten, Phase 3 |
| Room: `data/db/*`, `app/schemas/…/63.json` | Proton-IDs (linkId/shareId/volumeId) in mehreren DAOs und Entities (z. B. `ImportUploadedDao`, `AlbumOrderDao`, `ListingSweepSnapshotDao`). Migration nötig. Nutzerdaten bleiben |

Hinweis: Die Proton-Account-Verwaltung (`core.accountmanager`, `core.user`, `core.key`, `core.payment`, `core.humanverification`) ist stark verzahnt. Phase 1 muss diese Typen hinter das Interface ziehen, bevor etwas entfernt wird.

## 5. Phasenplan

| Phase | Inhalt | Ergebnis / Prüfung |
| --- | --- | --- |
| 0 | Diese Analyse | `docs/KDRIVE_PORT.md`. **Freigabe durch dich** |
| 1 | `CloudBackend`-Interface (Auth, Listing, Upload, Download, Thumbnail, Trash, Events). Proton-Logik dahinter (`ProtonBackend`) | `assembleDebug` und `testDebugUnitTest` grün, Verhalten unverändert |
| 2 | `KDriveBackend`: OAuth/PKCE-Login, Drive- und Zielordner-Auswahl, Backup, Timeline, Download, Papierkorb. Neue Login-UI | MockWebServer-Tests (Upload, Listing, 401, 429, Chunk-Abbruch), Build grün |
| 3 | Proton-Abhängigkeiten, -Texte, -Pinning entfernen. Neuer applicationId, Name, Icon. README, Lizenzhinweise, Credit | `grep -ri "me.proton\|protonmail\|proton.me"` ohne Treffer außer Credit/Lizenz |

Annahme für Phase 2: Dieses Repo hat ein Proton-Konto-freies Szenario bereits („No account needed", README). Die lokale Seite der App läuft also ohne Cloud-Backend und bleibt dadurch auch bei Teilausfällen nutzbar.

## 6. Offene Entscheidungen und Blocker

1. **Verschlüsselung** (a) oder (b), Empfehlung (a).
2. **Offene API-Fragen** (Spec ist da, beantwortet aber nicht alles): Woher kommt `account_id`/`user_id` für die Drive-Liste? Wie legt man Token oder OAuth-App an (Redirect-URI, Scopes, Laufzeit)? Welche Felder liefert die Listenantwort ohne `with=…` (z. B. `has_thumbnail`)? Konkrete Rate-Limits? Eine Kopie der Seite „getting-started" als Text würde die ersten beiden klären.
3. **Auth-Weg**: Eigene OAuth-Client-ID bei Infomaniak registrieren (Redirect-URI der App nötig) oder persönlichen API-Token einfügen. Empfehlung für Phase 2: API-Token zum Start, OAuth danach.
4. **Zielordner und Struktur**: Vorschlag `/Photos/YYYY/MM` im gewählten kDrive.
5. **Thumbnail-Größen**: Vorschlag: Kacheln mit `width=height=256`, Viewer mit Original-Download. Lokaler Cache bleibt Pflicht.
6. **applicationId/Paketname** für Phase 3 (aktuell `eu.akoos.photos`).

## 7. Entscheidungen (vom Nutzer bestätigt)

1. **Verschlüsselung:** Option (a), Klartext-Upload mit Hinweis in der UI. Kein Krypto-Code für kDrive. Eine spätere Option (b) bleibt möglich, ist aber nicht geplant.
2. **Login in Phase 2:** eingefügter API-Token (`bearerAuth`), OAuth danach.
3. **Zielordner:** Der Überordner wird vom Nutzer selbst gewählt (Ordner-Picker im kDrive, Standard-Vorschlag `/Photos`). Darunter legt die App `YYYY/MM` an.
4. **applicationId und Paketname:** `ch.eigerone.kphotos` (Phase 3). Der Kotlin-Namespace `eu.akoos.photos` wird dann mit umgezogen. Das ist ein großer Umbau und bekommt einen eigenen Schritt.
5. **Doku-Datei:** wird mit `git add -f` committet (`.gitignore` schließt `docs/*.md` sonst aus).

### 7.1 Metadaten-Datenbank im kDrive (Alben, Labels, Einstellungen)

Das ist machbar und folgt dem vorhandenen Muster: `data/mlsync/*`, `data/settingssync/*` und `data/albumorder/*` laden schon heute Snapshots als Dateien in einen App-Ordner im Drive und gleichen mehrere Geräte ab (`MlDriveStore` mit `list`, `upload`, `download`, `trash`; Konflikt- und Merge-Logik in `FaceSnapshotMerge` und `FaceSetConvergence`). Die Proton-Variante ist verschlüsselt (`*Sealing`, `AddressKeyEnvelopeCrypto`). Für kDrive entfällt das Sealing (Entscheidung 1).

Vorschlag:
- Ordner `<Überordner>/.kphotos/` (versteckt benannt, im Drive normal sichtbar) mit je einer Datei pro Gerät und Art, z. B. `albums.<deviceId>.json`, `labels.<deviceId>.json`, `settings.<deviceId>.json`, `faces.<deviceId>.bin`.
- Alben und Labels als eigene Datei (Album-ID, Name, Cover, Reihenfolge, Mitglieder als Datei-ID plus Pfad), Zusammenführung per Zeitstempel/Tombstone.
- **Nicht** als eine einzige SQLite-Datei, die alle Geräte beschreiben: kDrive kennt kein Locking für gleichzeitige Schreiber. Pro Gerät eine Datei plus Merge beim Lesen vermeidet Konflikte.
- Datei-Referenzen: Datei-IDs sind stabil, solange die Datei nicht ersetzt wird. Zusätzlich den Pfad (und optional den Hash) speichern, um nach Verschieben oder Neuanlegen zuzuordnen. Ob `file_id` beim Ersetzen per `conflict=version` stabil bleibt, ist [unverifiziert] und wird in Phase 2 getestet.
- Änderungen erkennt jedes Gerät über `activities` (Datei im Ordner `.kphotos` geändert).
- Alben bleiben dabei **App-intern**. In kDrive selbst erscheinen sie nicht als Ordner. Alternative (später): echte Unterordner/Verknüpfungen, aber kDrive hat keine Verweise, nur Kopien.

### 7.2 EXIF-Metadaten

- Die Spec enthält **kein EXIF-, GPS- oder Orientierungs-Feld** und keinen Hinweis, dass kDrive hochgeladene Dateien verändert, neu kodiert oder Metadaten entfernt. Beim Upload werden die Bytes als `application/octet-stream` übertragen. Der Hash (XXH3) des Originals wird bei Abschluss geprüft. Verändert kDrive die Datei, würde dieser Hash nicht passen.
- Daraus folgt, **ist aber nicht belegt**: Das Original bleibt unverändert, EXIF ist im Download enthalten. Das prüfe ich in Phase 2 mit einem Test: Foto mit GPS hochladen, per `…/download` laden, Hash und EXIF vergleichen.
- Die App liest EXIF ohnehin selbst (`ExifInterface`, `CloudContentGpsBackfill`, `LocalExifBackfillScheduler`) und speichert Datum und Ort in Room. Das heißt: Karte, Kalender und Suche nach Ort funktionieren auch ohne EXIF-Felder in der API, aber nur für Fotos, deren Bytes die App einmal gelesen hat (Download oder lokale Datei).
- Eigenes Metadaten-Stripping der App (README: Upload ohne GPS/Kamera) bleibt eine **Nutzer-Option** und ist lokal. Im Standard bleibt EXIF im Upload erhalten.
- Für die Cloud-Timeline eines frischen Geräts gilt: Das Aufnahmedatum kommt aus `created_at`/`last_modified_at`, die wir beim Upload aus EXIF setzen. Der Ort ist erst nach dem ersten Lesen der Datei verfügbar. Ein Abgleich über die Metadaten-Datenbank (7.1) kann ihn mitnehmen (Ort pro Datei im Snapshot).


## 8. Phase 1 – Stand

Geschrieben (noch **nicht gebaut**, siehe Blocker):
- `data/cloud/CloudBackend.kt`: schmales Interface mit neutralen Typen (`CloudAccountId`, `CloudScope`, `CloudListedPhoto`, `CloudUploadRequest`, `CloudChangeBatch`, `CloudBackendException`). Operationen: Timeline listen, Thumbnail, Upload, `findUploaded`, Download in Datei, Papierkorb (trash/restore/deleteForever), Änderungs-Cursor.
- `data/cloud/ProtonCloudBackend.kt`: Adapter über die vorhandenen `Sdk*Ops`, ohne eigenes Verhalten. Er deckt **nur den SDK-Pfad** ab. Der eigene REST-Fallback der App und die Datenbank-Schreibzugriffe bleiben in den bestehenden Services (`data/repository/drive/*`) und laufen noch nicht über das Interface.
- `data/cloud/CloudAccountSource.kt` plus `di/CloudModule.kt`: Konto-Quelle und Hilt-Bindung (Proton).
- `ProtonCloudBackendMappingTest`: Unit-Tests für die Abbildungen und die Fehlerübersetzung.

Bewusst nicht in Phase 1: die bestehenden Aufrufer (`PhotoUploadService`, `CloudTrashService`, `AlbumService`, …) auf das Interface umstellen. Die Services mischen SDK-Aufrufe, REST-Fallback (`SdkRouting`) und Room-Schreibzugriffe. Eine Umstellung ohne Gegenprobe im laufenden Build wäre ein Risiko für das Verhalten. Der Umstellungspunkt für kDrive ist in Phase 2 der Repository-Layer (`DrivePhotoRepository`), nicht jeder einzelne Service.

### Build-Stand (geprüft)
- `./gradlew :app:compileDebugKotlin --dependency-verification=lenient`: **BUILD SUCCESSFUL** (4 min 29 s, 119 Warnungen, keine Fehler). Die neuen Dateien in `data/cloud/` und `di/CloudModule.kt` kompilieren, die Hilt-Bindung inklusive.
- Die Test-Quellen kompilieren ebenfalls (`:app:compileDebugUnitTestKotlin` lief durch, bevor der Lauf abbrach).
- **Unit-Tests nicht ausgeführt.** Beide Läufe von `:app:testDebugUnitTest --tests 'eu.akoos.photos.data.cloud.*'` brachen ab, weil `nativeruntime-dist-compat-1.0.20.jar` (Robolectric) von Maven Central mit HTTP 429 abgelehnt wurde. Das gilt auch für `curl` auf `repo1.maven.org`, es liegt also nicht an Gradle. Das ist ein Netzwerkproblem dieser Umgebung, kein Codefehler. Erneut versuchen, sobald das Limit fällt.

### Abhängigkeitsprüfung
- Der Lauf ohne `lenient` bricht schon vor jedem Code von mir bei `guava-parent-33.8.0-android.pom` ab (kein Eintrag in `gradle/verification-metadata.xml`). Die Datei stimmt mit dem von Maven Central veröffentlichten SHA-256 `dcd808309558428fb671c61615f6085c70d80c79c3018ba8cd66d46b98b59742` überein.
- Im `lenient`-Lauf stand keine weitere Beanstandung im Log. Ob `lenient` mit dieser Gradle-Version alle Fälle ins Log schreibt, ist **nicht belegt**. Eine vollständige Liste fehlender Einträge liegt deshalb nicht vor.
- `gradle/verification-metadata.xml` ist unverändert. Ergänzen wäre dein Entscheid.

## 9. Phase 2 – Zwischenstand (2a: Client und Backend)

Fertig und geprüft:
- `data/cloud/kdrive/KDriveApi.kt`: HTTP-Schicht mit Bearer-Token, Retry (408/429/500/502/503/504/509, `Retry-After`), 401 → `CloudAuthException`. Das Token geht nur an den API-Host und an Hosts unterhalb `infomaniak.com` (https). Direkt-Uploads werden nur bei 429 wiederholt, nie nach Netz- oder Serverfehlern (sonst Doppelte durch `conflict=rename`).
- `data/cloud/kdrive/KDriveBackend.kt`: `CloudBackend` für kDrive. Timeline (Ordner einzeln, `.kphotos` übersprungen, Cursor-Paging, bricht bei abgeschnittener Liste ab statt Teilergebnis), Thumbnails (`/thumbnail`, 256 px und 1280 px), Upload (direkt bis 8 MB, sonst Session mit Chunks, bei Fehler wird die Session abgebrochen), Download (Größenprüfung, Teildatei wird gelöscht), Papierkorb (listen entfällt im Interface, trash/restore/deleteForever), Änderungen über `activities` mit Fallback `continuityLost`.
- `data/cloud/kdrive/KDriveModels.kt`, `KDriveUploadSource.kt` (Lesen über ContentResolver).
- Tests: `KDriveBackendTest` (28) und `ProtonCloudBackendMappingTest`: **38 von 38 grün**.

Wie die Tests liefen: **nicht** über `gradlew testDebugUnitTest` (Maven Central liefert für eine Robolectric-Datei dauerhaft 429), sondern mit JUnitCore auf den von Gradle kompilierten Klassen und den Jars aus dem Gradle-Cache. Statt MockWebServer (nicht im Projekt, neue Abhängigkeit) dient ein skriptbarer OkHttp-Interceptor. Er deckt dieselben Fälle ab: Upload (direkt und in Chunks), Listing, 401, 429 mit `Retry-After`, Chunk-Abbruch mit Session-Abbruch, nicht vertrauenswürdiger Upload-Host.

Annahmen, die gegen ein echtes kDrive noch **nicht geprüft** sind:
- Antwortform von Direkt-Upload (`data` ist das Datei-Objekt) und Session-`finish` (`data.file`): so in rclone gesehen, in der Spec nicht beschrieben.
- `upload_url` in der Session-Antwort: nur aus rclone.
- `files[]` und `from` bei `activities`: Parameter-Semantik (Arrayform, ob `from` inklusive ist) ist aus der Spec nicht ableitbar. Bei einem Fehler fällt der Client auf `continuityLost` zurück, damit neu gelistet wird.
- Ob Chunks bei erneutem Senden idempotent sind.
- Listenantwort: ob `mime_type` ohne `with=…` mitkommt (Fallback über die Dateiendung ist eingebaut).
- EXIF bleibt im Original erhalten (siehe 7.2). Der Test mit einem echten Foto steht aus.

Noch offen für Phase 2 (2b), bewusst nicht begonnen:
1. Einstellungen für Token, `drive_id` und Überordner (verschlüsselt speichern) plus Hilt-Auswahl des Backends.
2. kDrive-Login-UI statt Proton-Login (Token einfügen, Drive-ID, Ordner wählen).
3. Umstellung des Repository-Layers (`DrivePhotoRepository`) auf `CloudBackend`: Cloud-Timeline, Backup-Worker, Papierkorb-Ansicht.
4. Metadaten-Datenbank in `.kphotos/` (7.1).
5. Erster Test gegen ein echtes kDrive mit einem Wegwerf-Token.

## 10. Phase 2b – Zwischenstand: Konto-Naht

Fertig und per Build belegt (`./gradlew :app:assembleDebug :app:compileDebugUnitTestKotlin`, BUILD SUCCESSFUL, vollständige Debug-APK):
- `data/account/AppAccounts.kt`: schmale Schnittstelle (`getPrimaryUserId`, `disableAccount`) und `ProtonAppAccounts`, das an Protons `AccountManager` durchreicht. `di/AccountsModule.kt` bindet sie.
- 126 Dateien (Main, Test, Debug) injizieren jetzt `AppAccounts` statt `AccountManager`. Die Property heißt weiter `accountManager`, deshalb blieben die 349 Aufrufstellen von `getPrimaryUserId()` unverändert. `MainHostActivity`, `HiddenDriveCopyCheck` und `AccountChoiceStash` behalten den Proton-Typ (Proton-Login, Konto-Zustand).
- Vier Hilt-Entry-Points heißen jetzt `appAccounts()`, weil ein Proton-Entry-Point denselben Namen mit dem Proton-Typ hat.
- Verhalten unverändert: Die Proton-Implementierung reicht nur durch. **Nicht geprüft**: das Laufzeitverhalten auf einem Gerät oder Emulator (in dieser Umgebung nicht möglich) und die Tests der geänderten Klassen (Robolectric-Download weiter 429).

### Umfang des Repository-Umbaus (gemessen)
- `DrivePhotoRepository`: 83 abstrakte Methoden, **77 Dateien** injizieren es.
- Proton-Dienste dahinter: `PhotoStreamService` 2282, `PhotoUploadService` 1759, `PhotoDownloadService` 1042, `ThumbnailDecryptScheduler` 1215, `CloudTrashService` 796, `DrivePhotoRepositoryImpl` 769 Zeilen (zusammen rund 7 900), dazu 11 weitere Dateien in `data/repository`.
- Thumbnails laufen über `CloudPhoto.thumbnailUrl` und den Entschlüsselungs-Zeitplaner. Für kDrive bleibt die URL ein eigenes Schema (z. B. `kdrive-thumb://<id>`), das ein Bild-Lader über `KDriveBackend.thumbnail` auflöst und auf der Platte zwischenspeichert.

### Plan für den Rest von 2b
1. kDrive-Einstellungen (Token verschlüsselt per Android Keystore, `drive_id`, Überordner) und `KDriveAppAccounts` (synthetische `UserId` `kdrive:<drive_id>`), dazu ein umschaltendes `AppAccounts`.
2. kDrive-Anmeldung in der Oberfläche (Token einfügen, Drive wählen, Ordner wählen) statt des Proton-Logins.
3. `KDrivePhotoRepository` in Scheiben: erst Cloud-Timeline mit Thumbnails, dann Download, Upload (Backup-Worker), Papierkorb. Alles ohne kDrive-Pendant (Freigaben, Einladungen, Cloud-Alben mit Rollen) meldet „nicht unterstützt", die jeweilige Oberfläche wird ausgeblendet.

## 11. Phase 2b Schritt 1 und 2: Konto, Einstellungen, Setup-Client (Stand: gebaut und getestet)

- `KDriveSettings`: Token AES-256-GCM-verschlüsselt (Android-Keystore-Schlüssel), Drive-ID und Überordner im Klartext. Ist das Token nicht mehr entschlüsselbar (z. B. Schlüssel nach Restore weg), gilt der Nutzer als abgemeldet.
- `KDriveAppAccounts`: synthetische Konto-ID `kdrive:<driveId>`. `SwitchingAppAccounts` (jetzt in `AccountsModule` gebunden): angemeldetes kDrive hat Vorrang, sonst Proton.
- `KDriveSetup`: `checkDrive`, `listFolders`, `createFolder` (nutzt das Kandidaten-Token, bevor es gespeichert wird).
- `KDriveModule`: eigener OkHttpClient ohne Interceptors. `CloudBackend` bleibt bis zum kDrive-Repository an Proton gebunden.
- Nachweis: `assembleDebug` + `compileDebugUnitTestKotlin` erfolgreich; 47 Tests (Einstellungen, Backend, Mapping) und 5 Tests (Konto-Umschaltung) laufen per JUnitCore grün. `KDriveSetup` ist noch ohne Test und nicht gegen echtes kDrive geprüft.
- Offen: Login-UI (Token einfügen, Drive-ID, Ordner wählen) statt `startLoginWorkflow`, dann kDrive-Repository (Timeline, Thumbnails zuerst).

## 12. Phase 2b Schritt 2: kDrive-Anmeldung (Stand: gebaut, nicht getestet)

- Auf dem Anmeldebildschirm gibt es "Mit kDrive anmelden": Token (maskiert, nicht im Saved-State) und Drive-ID, Prüfung per `GET /2/drive/{id}`, dann Ordnerwahl (navigieren, neuen Ordner anlegen, "Diesen Ordner verwenden"). Danach routet die bestehende Startlogik über `AppAccounts` automatisch weiter.
- Strings: Englisch und Deutsch; die übrigen Sprachen fallen auf Englisch zurück.
- **Bekannte Lücke:** Nach der kDrive-Anmeldung laufen Galerie und Worker noch gegen das Proton-Repository und zeigen für das Konto `kdrive:<id>` nichts bzw. Fehler. Das behebt erst das kDrive-Repository (nächster Schritt).
- Nicht geprüft: `KDriveSignInViewModel` ohne Unit-Test, die Oberfläche nicht auf einem Gerät/Emulator angesehen, `KDriveSetup` nicht gegen echtes kDrive.

## 13. Phase 2b Schritt 3a: Timeline und Thumbnails (Stand: gebaut, Backend-Tests grün, nicht auf Gerät geprüft)

- `RoutingDrivePhotoRepository` (jetzt an `DrivePhotoRepository` gebunden) delegiert alles an die Proton-Implementierung, außer das Konto ist das angemeldete kDrive (`kdrive:<id>`).
- Für kDrive: `KDriveTimelineService.refresh` listet den Bibliotheksordner (`KDriveBackend.listFiles`) und schreibt dieselben `photo_listing`-Zeilen wie der Proton-Pfad (linkId = kDrive-Datei-ID, revisionId = last_modified_at). Gelöschte Dateien verschwinden; ein fehlgeschlagenes oder abgeschnittenes Listing löscht nichts. Thumbnails: kDrive-Endpunkt, abgelegt in `cache/thumbnails`, 4 parallel.
- Alben, Freigaben, Einladungen: für kDrive leer (kein Gegenstück). Papierkorb-Liste: leer bis zum Trash-Schritt.
- **Noch Proton-Pfad (nicht portiert, für kDrive-Konto nicht funktionsfähig):** Vollbild-Download, Upload/Backup, Löschen, Favoriten/Tags, Papierkorb-Aktionen, Share-Links, Hintergrund-Worker mit Proton-Annahmen.
- Offen: ungetestet gegen echtes kDrive (Antwortformen von `files/{id}/files`, Felder `last_modified_at`/`mime_type` ohne `with=`).

## 14. Phase 2b Schritt 3b: Download, Upload, Löschen, Wiederherstellen (Stand: gebaut, nicht getestet)

- `KDriveTransferService`: Vollbild-Download nach `cache/fullres` (gleicher Name wie der Proton-Pfad, `.tmp` + Rename, Größenprüfung); Upload über `KDriveBackend.upload` (lehnt lokal verschlüsselte Bytes ab, Länge wird am Upload-URI gemessen, Zeile landet sofort in der Timeline); Löschen = kDrive-Papierkorb; endgültig löschen; Wiederherstellen (danach Refresh).
- Die Anmeldung legt die Bibliothek jetzt in einem Ordner `Photos` im gewählten Ordner an (bzw. nutzt einen vorhandenen); darunter `YYYY/MM`.
- Nicht portiert: Favoriten/Tags (kDrive hat Favoriten, noch nicht angebunden), Liste des Cloud-Papierkorbs (`getCloudTrash` bleibt leer, daher ist Wiederherstellen in der UI noch nicht erreichbar), Share-Links, `findUploadedPhoto` (immer null: Doppelte werden nicht erkannt, `conflict=rename` legt ein Duplikat mit neuem Namen an).
- Die Rückgabe von `uploadFile` ist die kDrive-Datei-ID; Upload-Metadaten (xAttr: Kamera/Ort) entfallen, weil EXIF in der Datei selbst steht.
- Ungeprüft: alles gegen echtes kDrive, das Verhalten der Upload-Worker mit kDrive-Konto, Einzeltests der neuen Services.

## 15. Umbau ohne Gerätetest (Stand: gebaut, nicht getestet)

- applicationId `ch.eigerone.kphotos` (Namespace/Kotlin-Package bleibt `eu.akoos.photos`: Activity-Aliasse, Hilt und Room hängen daran; Umzug wäre ein separater, riskanter Schritt). App-Name `kPhotos`; Proton-Texte der Anmeldung ersetzt, in allen Sprachen außer en/de fällt es auf Englisch zurück. Der Anmeldebildschirm bietet nur noch kDrive (oder "Ohne Konto fortfahren").
- Favoriten: `is_favorite` aus der Auflistung, setzen/entfernen über `…/favorite`. Andere Tags nur lokal in Room.
- Papierkorb-Liste über `GET /3/drive/{d}/trash` (laufwerksweit, ohne Thumbnails).
- **Nicht gemacht und warum:** (1) Proton-Bibliotheken entfernen: 213 Dateien hängen daran (Konto-Typ `UserId`, SDK, Worker); ohne Gerät kein sicherer Rückbau. (2) Zertifikat-Pinning für Infomaniak: die echten SPKI-Hashes konnten nicht geholt und geprüft werden, ein falscher Pin würde die App sperren; der kDrive-Client nutzt die Systemzertifikate, die Proton-Pins gelten nur für Proton-Hosts. (3) `.kphotos/`-Metadaten-Datenbank für Alben: nicht gebaut, Alben fehlen für kDrive. (4) `findUploadedPhoto`: die Schnittstelle liefert keine Größe, daher keine zuverlässige Doppelerkennung. (5) ML-Sync (Gesichter/Suchindex nach Drive) und Proton-spezifische Worker laufen für ein kDrive-Konto ins Leere. (6) Release-Signing, CI, `.github`, Updater unangetastet.

## 16. Test gegen echtes kDrive (Laufwerk des Nutzers, Testordner, danach gelöscht)

Geprüft mit `LiveKDriveCheck` (nur mit `KDRIVE_LIVE_DRIVE` gesetzt aktiv; Token kommt über den Proxy):
- **Bestätigt:** Laufwerk prüfen; Ordner auflisten und anlegen; Direkt-Upload mit `directory_path` (legt `2023/06` an) und `last_modified_at`; rekursives Listing mit Name, MIME, Größe, Aufnahmezeit; Thumbnail (JPEG); Download **byte-identisch** zum Original (EXIF inkl. GPS bleibt erhalten, kDrive verändert die Datei nicht); Favorit setzen/entfernen; Papierkorb: löschen, auflisten, wiederherstellen, endgültig löschen; Änderungs-Cursor.
- **Gefundene und behobene Fehler:** (1) `type` und `order_by` brauchen Array-Schreibweise `type[]`/`order_by[]`; `order_by` mit `order` wird abgelehnt. (2) `limit` mindestens 5. (3) `depth` ist auf der Wurzel (id 1) nicht erlaubt. (4) Die Wurzel (id 1) nimmt keine neuen Ordner; unter ihr liegt nur `Private` (id 5) u. a. Die Anmeldung verlangt nun einen geöffneten Ordner. (5) `is_favorite` kommt nur mit `with=is_favorite`. (6) **Sicherheitslücke:** eine leere Datei-ID machte aus `DELETE trash/<id>` ein `DELETE trash/` (leert den ganzen Papierkorb). Der Testlauf hat dadurch den Papierkorb des Nutzers zweimal geleert (er war danach leer; was vorher darin lag, ist unbekannt). Behoben: IDs werden vor jedem Aufruf als positive Zahl geprüft.
- **Nicht prüfbar in dieser Umgebung:** Chunk-Upload (Dateien über 8 MB). Die Chunks gehen an `upload_url` (z. B. `*.upload.kdrive.infomaniak.com`), wohin der Proxy das Token nicht einsetzt. Der Aufruf bis zum Start der Session funktioniert, das Hochladen der Chunks ist ungetestet.
- Aktivitäten-Feed liefert laufwerksweite Einträge; `files[]` filtert nicht erkennbar auf den Ordner. Er wird von der Timeline nicht benutzt (Refresh = Vollauflistung).

## 17. Fehler aus dem Gerätetest: Anmeldung schlug nach dem Ordnerwählen fehl

- Ursache (wahrscheinlich, per Code und kDrive-Antworten ermittelt, nicht per Logcat bestätigt): `AesGcmCipher` gab beim Verschlüsseln eine eigene IV vor. Der Android-Keystore lehnt das ab (Schlüssel verlangen zufällige IV), die JVM-Tests mit einem normalen AES-Schlüssel haben es nicht gezeigt. Der Ordner `Photos` war da schon angelegt, das Speichern des Tokens schlug fehl, die App meldete nur "nicht erreichbar".
- Behoben: Das Cipher erzeugt die IV selbst. Außerdem wird der Ordner `Photos` beim Abschluss frisch gelesen und wiederverwendet statt erneut angelegt (kDrive: `destination_already_exists`).

## 18. Fehler aus dem Gerätetest: Backup lud nichts hoch

- Ursache (aus dem Code ermittelt, nicht per Logcat bestätigt): Der automatische Upload wartet, bis die Cloud-Auflistung einmal vollständig gelesen wurde (`photo_listing_ever_complete_<user>_<volume>`), um nach einer Neuinstallation keine Duplikate hochzuladen. Diese Marke setzte nur der Proton-Listing-Lauf; die kDrive-Auflistung setzte sie nie, der Upload blieb auf "Cloud listing/pairing not settled yet" stehen.
- Behoben: `KDriveTimelineService.refresh` setzt die Marke nach einer vollständigen, erfolgreichen Auflistung. "Jetzt sichern" (manuell) umging die Sperre ohnehin.
- Ungeprüft: der Upload selbst auf dem Gerät (Worker, Fortschritt, SyncState nach dem Upload), Ordner-Spiegelung in Alben (für kDrive nicht vorhanden).

## 19. Doppelte Dateien: Inhaltsprüfung über kDrives Hash

- kDrive liefert pro Datei einen Inhalts-Hash `xxh3:<16 Hex>` (`GET /3/drive/{d}/files/{id}/hash`). `Xxh3Hasher` rechnet XXH3-64 lokal (streamend, ohne neue Bibliothek); der Test vergleicht 42 Längen und zufällige Chunk-Aufteilungen mit der Referenzimplementierung (python-xxhash) und stimmt überall überein.
- Neue Repository-Methode `findUploadedByContent`. Der Upload fragt sie nach `findUploadedPhoto`: Es werden nur Dateien gleicher Größe aus der Timeline-Tabelle betrachtet (höchstens 8), deren kDrive-Hash mit dem lokalen xxh3 verglichen wird. Gleich = die Datei wird verknüpft statt hochgeladen (der bestehende Pfad "linked instead of uploaded"). Kein Treffer, kein Hash oder Fehler = es wird hochgeladen, nie fälschlich übersprungen.
- Greift auch nach einer Neuinstallation (die Timeline-Zeilen kommen aus dem Listing, nicht aus einer lokalen Zuordnung).
- Ungeprüft gegen echtes kDrive: ob der Hash bei per Chunk hochgeladenen Dateien (Videos über 8 MB) derselbe ist wie über die ganze Datei; falls nicht, wird solche Datei weiter doppelt hochgeladen (Status quo). Ob die Hash-Antwort sofort nach dem Upload verfügbar ist, ebenfalls ungeprüft. Ist die Strip-/Kompressionsoption an, unterscheiden sich die Bytes bewusst und es gibt keinen Treffer.

## 20. Alben (eigene Speicherung in `.kphotos/`)

kDrive kennt keine Alben. Sie sind jetzt ein eigenes, kleines Datenmodell:

- Jedes Gerät schreibt **nur seine eigene** Datei `albums.<geräte-id>.json` in den Ordner `.kphotos` der Bibliothek (wird bei Bedarf angelegt; die Timeline überspringt ihn). Ein Gerät überschreibt also nie die Datei eines anderen.
- Inhalt: Alben (`name`, `cover`, `t`, `deleted`) und Zugehörigkeiten je Album und Foto (`t`, `inAlbum`). Beim Sync werden alle Dateien gelesen und je Album und je Foto gewinnt der **neueste** Eintrag; bei Gleichstand gewinnt Löschen/Entfernen (reihenfolgeunabhängig, getestet). Löschungen bleiben als Markierung erhalten, damit ein älteres "hinzugefügt" auf einem anderen Gerät sie nicht zurückholt.
- Album-IDs werden auf dem Gerät erzeugt (`kalbum-<uuid>`), kollidieren also nie mit numerischen kDrive-Datei-IDs.
- Lokal ist die Arbeitskopie (`filesDir/kdrive_albums_<drive>.json`) maßgeblich: Änderungen wirken sofort, werden danach zu kDrive geschrieben (`conflict=version`, die Datei-ID bleibt); ist kDrive nicht erreichbar, geht die Änderung beim nächsten Sync hinaus.
- Die Alben werden in dieselben Room-Tabellen gespiegelt, die die Proton-Alben nutzen (`cloud_albums`, `album_photo_membership`), die Album-Oberfläche liest sie daher unverändert. Anzahl und Cover zählen nur Fotos, die in der Timeline-Tabelle vorhanden sind. Kein Schema-Wechsel, keine Migration.
- Sync läuft nach jeder Timeline-Aktualisierung und beim Laden der Albenliste; ein fehlgeschlagener Album-Sync lässt die Aktualisierung nicht scheitern.
- "Album löschen samt Fotos" schiebt die Fotos in den kDrive-Papierkorb.
- Nicht unterstützt: geteilte Alben, Einladungen, Sortierreihenfolge innerhalb des Albums (`album_photo_order`), Albenordner-Spiegelung.

Geprüft: Merge/Serialisierung per Unit-Test (5 Tests, Reihenfolge, Gleichstand, Wiederanlegen, Müll-Eingabe). **Nicht gegen echtes kDrive und nicht auf dem Gerät geprüft**: das Anlegen von `.kphotos`, Schreiben mit `conflict=version` und das Lesen der Dateien folgen den live geprüften Endpunkten (Ordner anlegen, Upload, Download), die Kombination ist aber ungetestet.

## 21. Labels, Papierkorb-Vorschau, Paketumzug, Updater

- **Labels** (alle außer Favorit) werden wie die Alben über eine kleine Datei pro Gerät synchronisiert: `.kphotos/tags.<geräte-id>.json`, Merge nach neuestem Eintrag, Entfernen gewinnt bei Gleichstand (`TagDoc`, `KDriveTagService`, 2 Tests). Lokal schon gesetzte Labels werden beim ersten Sync übernommen. Die Spalte `tagsCsv` bleibt, was die Oberfläche liest. Ungetestet gegen echtes kDrive (gleiche Endpunkte wie die Alben).
- **Papierkorb-Vorschaubilder:** `trashThumbnailUri` holt das kDrive-Vorschaubild für Papierkorb-Einträge. Ob kDrive für gelöschte Dateien ein Vorschaubild liefert, ist ungeprüft; ohne Antwort bleibt der Platzhalter.
- **Paketumzug:** Kotlin-Paket, Namespace, Manifest, AIDL, Proguard, Baseline-Profile und das Room-Schema-Verzeichnis heißen jetzt `ch.eigerone.kphotos` (Maven-Gruppe `eu.akoos.sqlcipher` bleibt, das ist eine fremde Abhängigkeit). Sauberer Build und alle 53 Tests laufen. Die applicationId war schon `ch.eigerone.kphotos`, die Daten bleiben bei einem Update erhalten; nur von WorkManager gemerkte Worker-Klassennamen sind alt und werden beim Start neu eingeplant bzw. verworfen.
- **Updater:** fragt `dominikponniah/kphotos` statt des Upstream-Projekts (sonst würde ein Upstream-Release als Update angeboten). Solange es dort kein Release gibt, bleibt er still.
- **Bewusst nicht gemacht:**
  - Proton-Bibliotheken entfernen: 213 Dateien importieren `me.proton.*` (Konto, Datenbank-Schlüssel, Krypto). Das ist ein eigener Umbau mit hohem Risiko für die lokalen Funktionen und bringt keine neue Funktion.
  - Zertifikats-Pinning für Infomaniak: die Hash-Werte lassen sich in dieser Umgebung nicht prüfen (TLS läuft über einen Proxy); falsche Pins würden die App aussperren.
  - Signing/CI: `keystore.properties` ist lokal und ignoriert, die CI baut generisch (Debug, Tests, Lint) und braucht keine Anpassung. Offen: `gradle/verification-metadata.xml` kennt `guava-parent` nicht, CI mit strikter Prüfung könnte daran scheitern.
  - Sync von Gesichtern/Suchindex auf kDrive: die lokalen Funktionen laufen weiter, nur das geräteübergreifende "App-Daten sichern" tut mit kDrive nichts.

## 22. Rückmeldung vom Gerät

- Der Upload großer Dateien (Chunk-Upload, über 8 MB) funktioniert laut Test des Nutzers auf dem Gerät. Das war bisher nur gegen die Sandbox-Grenze (Proxy ohne Token für den Upload-Host) unklar. Nicht ausdrücklich geprüft: ob der kDrive-Hash solcher Dateien dem Hash der ganzen Datei entspricht, also ob die Duplikatsprüfung bei Videos greift.

## 23. Album-Sortierung

- Sortierwahl (Neueste/Älteste/Eigene) und die von Hand angeordnete Reihenfolge der Fotos eines Albums laufen über `.kphotos/order.<geräte-id>.json`. Format, Merge-Regel (je Album Modus und Reihenfolge einzeln, später Zeit gewinnt, bei Gleichstand die größere Geräte-ID) und Tabellen sind die schon vorhandene Album-Order-Synchronisation (`AlbumOrderCopyMerge`, `AlbumOrderRepository`); neu ist nur der kDrive-Transport (`KDriveAlbumOrderService`).
- Läuft im Album-Sync nach der Timeline-Aktualisierung und beim Laden der Albenliste. Eine Änderung geht also beim nächsten Aktualisieren hinaus, nicht sofort.
- Nicht synchronisiert: Sortierung von Geräteordnern (`folder:…`) und von nicht mehr vorhandenen Alben (sie fallen aus der eigenen Datei).
- Ungetestet auf dem Gerät und gegen echtes kDrive; der Build läuft.

## 24. Sichtbare Sync-Fehler und Proton-Texte

- **Sync-Fehler:** Zeitleiste, Labels, Alben und Album-Sortierung laufen jetzt je für sich; ein Fehler in einem Teil blockiert die anderen nicht. Schlägt ein Teil fehl (auch das Schreiben nach einer Änderung), zeigt ein rotes Banner oben den Teil und den Fehlertext (Fehlerart und kDrive-Meldung, nie ein Token) mit "Schließen". Ein erfolgreicher Lauf nimmt den Eintrag wieder zurück (`KDriveSyncReport`, `KDriveSyncBanner`). Zuvor gingen diese Fehler nur ins Log.
- **Texte:** In Englisch und Deutsch heißt es jetzt kDrive/kPhotos statt Proton (Onboarding, Einstellungen, Papierkorb, Backup, FAQ). Unwahre Aussagen sind raus: "Ende-zu-Ende-verschlüsselt" (kDrive speichert unverändert), "Schlüssel an dein Proton-Konto gebunden", die Telemetrie-Zeile (ein Proton-Kontowert). Die Links "Konto verwalten" und "kDrive im Web" führen zu manager.infomaniak.com und kdrive.infomaniak.com. Die Über-Seite nennt Photos for Proton als Ursprung (GPL-Pflicht) und grenzt sich von Proton AG und Infomaniak ab.
- **Andere Sprachen:** Texte mit "Proton" (und die oben geänderten) wurden aus den übrigen Sprachdateien entfernt, dort erscheint Englisch, bis sie neu übersetzt werden.
- **Proton-SDK:** `SdkGate.isCapable` ist fest aus. Damit verschwinden die Proton-Drive-SDK-Einstellungen, der SDK-Hinweis und das SDK-gestützte "App-Daten sichern"; jeder Aufruf nimmt den eigenen Weg.
- **Noch offen:** Neuigkeiten-Seite, "Danke"-Dialog und Diagnose-Hinweise verweisen auf photosforproton.eu, Discord und support@photosforproton.eu des Upstream-Projekts; Teilen-per-E-Mail-Texte (nicht unterstützt) und Quelltext-Kommentare mit Proton. Proton-Bibliotheken im Build.

## 25. Proton aufräumen, zweiter Schritt

- **Upstream-Kanäle abgeschaltet:** Der Nachrichten-Feed von photosforproton.eu wird nicht mehr geladen (`FETCH_UPSTREAM_NEWS = false`), die Zeile "Neuigkeiten" und der Sucheintrag sind weg; "Alles, was die App kann" öffnet die README dieses Forks; der Diagnose-Hinweis nennt GitHub-Issues statt E-Mail/Discord. Der "Danke"-Dialog erscheint nur in Version 2.5.0 und damit nie.
- **Teilen:** Die Zeile "Album teilen" fehlt bei Alben der App (`kalbum-…`), weil kDrive dafür keinen Weg hat.
- **Noch im Build (bewusst):**
  - Proton Drive SDK (`me.proton.drive`, 20 Dateien in `main`, 15 Testdateien): seit `SdkGate.isCapable = false` ohne Wirkung, aber die Aufrufe `sdkRouting.run(...)` stehen noch in `AlbumService`, `PhotoStreamService`, `PhotoUploadService`, `ThumbnailDecryptScheduler`, `MlDriveStore`, `UploadPendingUseCase`. Entfernen spart vermutlich viele MB nativer Bibliotheken. Nächster Schritt.
  - Proton Core (388 Importe in 157 Dateien): Konto, Netzwerk, Krypto, Datenbank-Schlüssel. Danach, in kleinen Schritten.

## 26. Proton-Drive-SDK entfernt, App-Daten-Sync auf kDrive

- Die Abhängigkeit `me.proton.drive:sdk` ist aus Build, Versionskatalog, `verification-metadata.xml`, Manifest und ProGuard entfernt. Alle `data/sdk/*`-Klassen (bis auf `SdkGate`), `ProtonCloudBackend`, die SDK-Einstellungen und der SDK-Hinweisdialog sind gelöscht.
- `MlDriveStore` ist auf kDrive neu geschrieben (gleiche Schnittstelle, damit Gesichter, Suchindex, Labels, Versteckt, Einstellungen und Album-Reihenfolge unverändert darauf aufsetzen). Ablage: `.kphotos/<Bereich>` im Bibliotheksordner, Dateien per `conflict=version`.
- `SdkGate.isCapable` ist jetzt `true`, weil kein natives SDK mehr nötig ist; die Sicherung erscheint in den Einstellungen.
- Die alten Proton-eigenen Pfade (`AlbumService` & Co.) bleiben vorerst als totes Gerüst bestehen und gehen mit Proton Core weg.
- Verifiziert: Build und Unit-Tests (66, ohne Robolectric/Proton-Core-Tests). Nicht verifiziert: der neue App-Daten-Sync gegen echtes kDrive und auf dem Gerät.

## 27. Proton Core entfernen: Bestandsaufnahme und Plan (noch nichts gelöscht)

Messung (Stand 4463d51):
- 152 Quelldateien importieren `me.proton`; in 116 davon nur `UserId`. 36 Dateien (rund 29 000 Zeilen) nutzen echte Proton-APIs: `data/repository/drive/*` (ca. 16 000 Zeilen), `DriveCryptoHelper`, `DriveApiService`, `CryptoService(Client)`, `AppDatabase`/`DatabaseModule`, `CoreModule`/`NetworkModule`/`StubModule`, `MainHostActivity`, `AppAccounts`.
- `RoutingDrivePhotoRepository` delegiert noch `by proton` für rund 45 Methoden. Davon sind etwa 20 reine Room-Lesezugriffe, die auch kDrive braucht (`observeCloudPhotos`, `observePhotosByLinkIds`, `cloudPhotosByLinkIds`, Backfills, Thumbnail-Cache). Etwa 25 sind Proton-spezifisch (Teilen, Einladungen, Share-Links, geteilte Alben).
- `AppDatabase` enthält Proton-Core-Datenbanken (Account, User, Key, Auth, Telemetrie usw.). Sie zu entfernen heisst: neue Room-Version mit Migration und aktualisiertem `app/schemas`, ohne Fotodaten zu löschen.

Reihenfolge:
1. Room-Lesezugriffe aus `DrivePhotoRepositoryImpl` in ein eigenes `LocalCloudRepository` ziehen; `Routing…` delegiert daran statt an Proton.
2. Proton-spezifische Methoden (Teilen, Einladungen, Share-Links) explizit als "nicht unterstützt" führen und die zugehörigen Bildschirme ausblenden.
3. `data/repository/drive/*`, `DriveCryptoHelper`, `DriveApiService`, Crypto und Proton-Module löschen.
4. Eigene `UserId` einführen (Wert-Klasse mit `id`) und die Imports in 128 Dateien mechanisch tauschen.
5. Proton-Datenbanken aus `AppDatabase` entfernen (Migration, Schema, Test), danach die `libs.proton.*`-Abhängigkeiten aus Build und Verifikation.
Jeder Schritt wird einzeln gebaut, getestet und gepusht.

## 28. Proton Core, Schritt 1 (teilweise)

`LocalCloudRepository` (`data/repository/`) liest den lokalen Foto-Bestand ohne Proton: `observeCloudPhotos`, `cloudPhotosCaptured`, `cloudPhotosByLinkIds`, `observePhotosByLinkIds`, `observeHiddenAlbumMemberLinkIds`. `RoutingDrivePhotoRepository` nutzt es dafür statt `DrivePhotoRepositoryImpl`. Noch bei Proton und für Schritt 1 offen: die gecachten Album-Lesezugriffe (`loadAlbumsCached`, `observeAlbumsCached`, `loadAlbumPhotosCached`, `getCachedAlbumIdsForPhoto`, geteilte Alben; sie hängen an der Hydrierung in `AlbumService`), `observeSharedByMePhotos`, die Backfills und `clearCachedThumbnailUrls`. Verifiziert: Build grün; nicht auf dem Gerät getestet.

Nachtrag: Auch die gecachten Album-Lesezugriffe (`loadAlbumsCached`, `observeAlbumsCached`, `loadSharedWithMeAlbumsCached`, `loadSharedAddableAlbumsCached`, `loadAlbumPhotosCached`, `getCachedAlbumIdsForPhoto`) laufen jetzt über `LocalCloudRepository`. Offen aus Schritt 1: `observeSharedByMePhotos`, Backfills, `clearCachedThumbnailUrls`, `cancelThumbnailDecrypt`, `clearCacheForSignOut`. Build grün, nicht auf dem Gerät getestet.

Schritt 1 ist damit abgeschlossen, soweit er Proton-frei möglich ist: auch `observeSharedByMePhotos`, `clearCachedThumbnailUrls` und die Backfills (Exif, Gesichter, Suche) laufen über `LocalCloudRepository`. Bewusst bei Proton geblieben, weil sie Proton-Schlüssel und -Scheduler berühren und erst mit Schritt 3 verschwinden: `clearCacheForSignOut`, `cancelThumbnailDecrypt`, `startCloudGpsBackfill`, `backfillThumbnails`. Build grün, nicht auf dem Gerät getestet.

## 29. Proton Core, Schritt 2: Teilen für kDrive ausdrücklich nicht unterstützt

- `RoutingDrivePhotoRepository`: Share-Links, Einladungen, Mitglieder, geteilte Alben und Freigaben erreichen für ein kDrive-Konto den Proton-Code nicht mehr. Lesen liefert "nichts" (`getPhotoPublicLink` null, Einladungen und Mitglieder leer), Ändern wirft `UnsupportedOperationException`.
- Ausgeblendet für kDrive: die Kachel "Geteilt" (Alben-Seite und Suche) sowie "Link erstellen" und "Mit Personen teilen" im Teilen-Menü des Betrachters. Alben-Teilen war schon für `kalbum-` aus.
- Neu: `copyCloudPhotoAs` für kDrive ("Als Kopie speichern" im Editor): Original laden, unter neuem Namen hochladen. Vorher hätte der Aufruf den Proton-Code getroffen.
- Nicht unterstützt (Liste für den Nutzer): Share-Links, Einladungen/Mitglieder, geteilte Alben, "In meine Bibliothek speichern" aus geteilten Alben.
- Verifiziert: Build grün. Nicht auf dem Gerät und nicht gegen echtes kDrive getestet (auch die Kopie nicht).

## 30. Proton Core, Schritt 3a: die Weiche ist kDrive-only

- `RoutingDrivePhotoRepository` hat keine Proton-Implementierung mehr (`by proton` und alle `else proton.…` sind weg). Jede Methode ist kDrive, "nichts" oder ausdrücklich nicht unterstützt.
- Das Sign-out-Aufräumen läuft jetzt über `LocalCloudRepository.clearCacheForSignOut` (Gesichter, Suchdaten, Labels, Listing, Alben, Offline-Pins, Tresor, Caches, Verlauf, Widget). Proton-Schlüssel und -Scheduler sind dort nicht mehr dabei.
- `DrivePhotoRepositoryImpl` und die Proton-Dienste (`data/repository/drive/*`, `DriveCryptoHelper`, `DriveApiService`) sind damit von der App aus nicht mehr erreichbar, aber noch nicht gelöscht: rund 50 Dateien und 25 Tests verweisen noch auf sie (ViewModels, Use-Cases, Backfills, ML-Sync-Krypto). Sie werden in kleinen Teilen entfernt, jeder Teil einzeln gebaut.
- Verifiziert: Build grün. Nicht auf dem Gerät getestet; vor allem Sign-out und Abmelden/Anmelden bitte einmal ausprobieren.

## 31. Proton Core, Schritt 3b-1: erste Verbraucher vom Proton-Code gelöst

- Neu: `FullResCache` (Volltext-Cache und Aufräumen, vorher im Companion von `PhotoDownloadService`) und `CloudTrashEvents` (Papierkorb-Zähler; `KDriveTransferService` meldet Verschieben/Wiederherstellen/endgültiges Löschen). `SettingsViewModel`, `AlbumsViewModel`, `TrashViewModel`, `FaceReapWorker` nutzen `DrivePhotoRepository` bzw. diese Klassen statt `CloudTrashService`.
- Neu: `renameCloudPhoto` im `DrivePhotoRepository`; kDrive: `KDriveBackend.rename` (`POST 2/drive/{d}/files/{id}/rename`, Body `{"name":…}`). **Dieser Endpunkt ist nicht gegen echtes kDrive geprüft.** Betrachter und Tresor-Album nutzen ihn.
- Verifiziert: Build grün, 59 Unit-Tests OK (JUnitCore). Nicht auf dem Gerät getestet.
- Noch offen in 3b: `DriveDetailsViewModel`, `AlbumDetailViewModel`, `MemoriesViewModel`, `NavGraph`, `PhotoWidgetUpdater`, `MainHostActivity`, Backfill-Scheduler, Use-Cases und ca. 25 Tests; erst danach Löschen der Proton-Dienste.

## 32. Proton Core, Schritt 3b abgeschlossen: der Proton-Stapel ist gelöscht

- Gelöscht: `DrivePhotoRepositoryImpl`, alle Dienste in `data/repository/drive/` (Album, Teilen, Papierkorb, Download, Upload, Stream, Thumbnail-Entschlüsselung, Share, Volume, Link-Details, Krypto-Kette u. a.), `DriveCryptoHelper`, `DriveApiService`, `CryptoServiceClient`, die Proton-Backfills (GPS, Videodauer, XAttr-Größe) und der DEBUG-Simulator für grosse Bibliotheken samt Karte in den Einstellungen. Ebenso zwei DEBUG-Hilfen (`FaceFileCheck`, Papierkorb-Abfrage in `TestStateReceiver` jetzt über das Repository).
- Gerettet in neutrale Dateien (gleiche Pakete): `CloudListingSource`, `ThumbnailFiles` (`cachedThumbnailFile`), `ListedAlbum`, `EventBatch`, `CloudOutcomes`, `UploadMetadata`, `ListedLinkFacts`, und `data/crypto/XAttrParsing.kt` (reine XAttr-Parser).
- Neu für kDrive: `KDriveLinkDetails` (lebt eine Datei noch? Antwort aus dem Datei-Listing, also die geprüfte Route; erkennt Papierkorb/Löschen an "fehlt im Listing"), `KDriveReplaceFollowSource`, `KDriveClaimedSize` (immer "nicht lesbar"), `PhotoLocationResolver` liest nur noch die lokal gespeicherte Position. Gesichts- und Suchindex holen Vorschaubilder und Originale jetzt über `KDriveTimelineService`/`KDriveTransferService`.
- **Keine Verschlüsselung mehr bei den Sync-Dateien in `.kphotos/`** (Labels, Verstecktes, Einstellungen, Suchindex, Gesichter): `PlainEnvelopeCrypto` ersetzt die Proton-Adressschlüssel. Die Integritätsprüfung (SHA-256 im Trailer) bleibt; die Dateien sind für jeden lesbar, der das kDrive lesen kann. Das folgt der Entscheidung "keine Verschlüsselung".
- Nicht mehr unterstützt: Gesichtsindex-Dateien, die mit einem Proton-Schlüssel versiegelt wurden (werden als "anderes Konto" abgelehnt); Live-Photo-Partner und Tags aus kDrive-Details (kDrive hat sie nicht); GPS aus Proton-XAttr.
- Entfernt wurden auch Tests, die nur die gelöschten Proton-Klassen prüften (rund 50 Dateien, darunter Album-/Ereignis-/Listing-Logik, Namens-Hash, `CryptoPipe`).
- Verifiziert: `assembleDebug` und `compileDebugUnitTestKotlin` grün; 65 Unit-Tests über JUnitCore und 98 über `testDebugUnitTest` (u. a. Robolectric) ohne Fehler. Nicht auf dem Gerät und nicht gegen echtes kDrive getestet.
- Noch offen: Schritt 4 (eigenes `UserId`) und Schritt 5 (Proton-Datenbanken, `libs.proton.*`).

## 33. Proton Core, Schritt 4: eigenes `UserId`

- Neu: `ch.eigerone.kphotos.domain.entity.UserId` (Value-Klasse mit `id`). Alle Dateien in `main`, `debug` und `test` nutzen es statt `me.proton.core.domain.entity.UserId`.
- Nur noch an den Stellen, an denen die Proton-Core-Bibliotheken ihre eigene Id verlangen (Kontoverwaltung, `getUser`/`observeUser`, Telemetrie, Zahlungs-/Push-Stubs), wird mit `toProton()`/`toApp()` (`data/account/ProtonUserIds.kt`) umgewandelt. Diese Umwandler fallen mit Schritt 5 weg.
- Test-Hilfen: `mockk` reicht eine Value-Klasse in `answers`-Blöcken als rohen String durch; `firstUser()`/`secondUser()` in `ReconcileRepoStubs.kt` machen daraus wieder eine `UserId`. Das betrifft nur Tests.
- Verifiziert: Build grün. `testDebugUnitTest`: alle Tests grün ausser drei, die schon vor diesem Schritt (Stand `c0dfc4a`) fehlschlugen: `AppIconManifestTest` (fehlender fr-String `app_icon_disguise_hint`), `ExternalEditSchemeTest` (eigene Authority mit Port/Gross-/Kleinschreibung), `ShareImageStripTest`. Sie sind nicht behoben. `PersonHideDbTest` schlug einmal fehl und lief einzeln grün (flackert).
- Nicht auf dem Gerät getestet.
- Beim Prüfen gesehen: Proton Core ist noch deutlich grösser als Datenbanken und `libs.proton.*`: Auth-, Zahlungs-, Push-, Telemetrie- und Kontoverwaltungs-Code steckt noch in `MainHostActivity`, `StubModule`, `AppDatabase` und in DI-Modulen. Schritt 5 ist deshalb mehr als ein Aufräumen der Abhängigkeiten.

## 34. Proton Core, Schritt 5: Bestandsaufnahme und Plan

Stand (gemessen, nicht geschätzt): 20 Dateien in `main` und 4 in `test` importieren noch `me.proton`; `app/build.gradle.kts` hat rund 70 `libs.proton.*`-Zeilen plus `me.proton.crypto:android-golib`; `AppDatabase` (Version 63, `app/schemas` bis 63) erbt von `BaseDatabase` und implementiert 15 Proton-Datenbank-Schnittstellen mit rund 35 Entitäten; das Manifest hat 5 Proton-Login-Activities und den Prozess `:crypto`.

Was wofür noch gebraucht wird:
- **Login/Konten:** `MainHostActivity` (AccountManager-Beobachter, `AuthOrchestrator`), `ProtonAppAccounts` (Delegat in `SwitchingAppAccounts`), `AccountChoiceStash` (`AccountState`), Doku-Verweis in `DrivePhotoRepository`. kDrive meldet sich über das eigene Token-Login an; dieser Code ist für kDrive tot.
- **Benutzer/Telemetrie:** `GetUser`/`ObserveUser`/`IsTelemetryEnabled` in `GalleryViewModel`, `SettingsViewModel`, `AlbumDetailViewModel` (E-Mail/Name für Anzeige). Ersatz: Angaben aus den kDrive-Einstellungen (falls gespeichert) oder weglassen.
- **Netzwerkfehler:** `ApiException`/`ApiResult` in `RetryWithBackoff`, `MlSourceRetry`, `UploadPendingUseCase`; `PhotosApiClient` + `NetworkModule` (`ApiClient`). Ersatz: eigene Fehlerklassifikation für kDrive-Fehler (HTTP-Code, `IOException`).
- **Krypto:** `CryptoService` (Prozess `:crypto`, nur noch über den gelöschten Client erreichbar → tot), PGP-Typen in `XAttrParsing.kt` (die reinen Parser bleiben, die PGP-gebundenen Teile entfallen).
- **DI:** `CoreModule`, `StubModule`, `DatabaseModule`, `NetworkModule` verdrahten nur Proton.
- **Datenbank:** siehe oben.

Reihenfolge (jeder Teil einzeln bauen, testen, committen, APK schicken):
- **5a Totes zuerst:** `CryptoService` samt Manifest-Eintrag, PGP-Teile in `XAttrParsing`, `PhotosApiClient`/`NetworkModule`; `ApiException`/`ApiResult` durch eigene Prüfung ersetzen. Risiko niedrig.
- **5b Konto und Anzeige:** `ProtonAppAccounts`, `AccountChoiceStash`, Login-Beobachter in `MainHostActivity`, 5 Login-Activities im Manifest, `GetUser`/`ObserveUser`/Telemetrie in den drei ViewModels. Risiko mittel: berührt Anmelden/Abmelden und die Anzeige von Konto-Name/E-Mail; bitte nach diesem Teil Login, Logout, Konto-Seite auf dem Gerät testen.
- **5c/5d DI und Datenbank:** `CoreModule`, `StubModule`, `DatabaseModule` entfernen; `AppDatabase` auf `RoomDatabase`, Proton-Entitäten und -Schnittstellen raus, Version 64 mit Migration, die nur die Proton-Tabellen löscht (Fotodaten, Alben, Labels bleiben), `app/schemas/64.json`. Test: Migration 63→64 mit vorhandenen Daten. Risiko mittel-hoch (Datenbank).
- **5e Abhängigkeiten:** `libs.proton.*`, `android-golib`, Katalog, `verification-metadata.xml`, ProGuard-Regeln `me.proton.core.**`/`gopenpgp`. Risiko: Ressourcen/Themes aus Proton-Bibliotheken (Manifest-Merge, Styles) können beim Entfernen fehlen; das zeigt der Build. Danach `toProton()/toApp()` und `ProtonUserIds.kt` löschen.

Nicht Teil von Schritt 5, aber offen: drei schon vorher fehlschlagende Tests (`AppIconManifestTest`, `ExternalEditSchemeTest`, `ShareImageStripTest`), fehlendes `guava-parent` in `verification-metadata.xml`, Zertifikats-Pinning für Infomaniak, ungeprüfter Umbenennen-Endpunkt von kDrive.

## 35. Proton Core, Schritt 5a: Totes entfernt

- Gelöscht: `CryptoService` (Prozess `:crypto`) samt Manifest-Eintrag; die PGP-gebundenen Teile von `XAttrParsing.kt` (Signatur-Kontexte, Schlüsselklassen). Geblieben sind die reinen Parser und `photoXAttrJson`.
- `ApiException`/`ApiResult` (Proton) sind aus `RetryWithBackoff`, `MlSourceRetry` und `UploadPendingUseCase` raus. Folge: `retryWithBackoff` wiederholt jetzt bei `IOException` und, als letzter Rückfall, bei "429/502/503/504" im Meldungstext; ein Proton-Retry-After gibt es nicht mehr. Ein Upload wird nicht mehr als `REFUSED` (Proton-Body-Codes 2000/2001) eingestuft, sondern wiederholt (`RETRY`); `isNotExistsApiError` entfällt. kDrive-Fehler (HTTP 429/5xx) werden hier **nicht** gesondert erkannt; falls kDrive-Aufrufe über diesen Retry laufen und 429 liefern, wird nur nach Meldungstext wiederholt. Ob das reicht, ist ungeprüft.
- **Nicht entfernt:** `PhotosApiClient` und `NetworkModule` (`ApiClient`). Die Proton-Bibliotheken verlangen dieses Binding, solange sie im Build sind; es fällt mit 5e weg.
- Tests: Tests, die nur die Proton-Fehlerlogik prüften, sind entfernt oder auf `IOException`/`CdnBlockHttpException` umgestellt (`RetryWithBackoffTest`, `MlSourceRetryTest`, `UploadFailureKindTest`, `UploadPendingUseCaseTest`).
- Verifiziert: Build grün; `testDebugUnitTest` grün bis auf die drei schon vorher fehlschlagenden (`AppIconManifestTest`, `ExternalEditSchemeTest`, `ShareImageStripTest`). Nicht auf dem Gerät getestet.

## 36. Schritt 5b: Konto und Anzeige

- `AppAccounts` ist nur noch kDrive (`KDriveAppAccounts`); `ProtonAppAccounts` und `SwitchingAppAccounts` (samt Test) sind gelöscht.
- `MainHostActivity`: alle Proton-Beobachter (`AccountManager`, `AuthOrchestrator`, 2FA, Force-Logout) entfernt. Die Aufräumroutine `cleanUpAfterSignOut` läuft jetzt, wenn das primäre Konto von `AppAccounts` verschwindet oder wechselt (der erste Wert beim Start zählt nicht, wie vorher `initialState = false`). Die Wiederholung unfertiger Abmeldungen nutzt `AppAccounts` statt der Proton-Kontenliste.
- `AccountChoiceRestore` wartet nicht mehr auf `AccountState.Ready`.
- Fünf Proton-Login-Activities aus dem Manifest entfernt; `onStartLogin` aus `NavGraph` entfernt (war ungenutzt).
- `GalleryViewModel`, `SettingsViewModel`, `AlbumDetailViewModel`: kein `GetUser`/`ObserveUser`/`IsTelemetryEnabled` mehr. Konto zeigt «kDrive», keine E-Mail, Speicherbalken 0 (kDrive-Kontingent noch nicht angebunden), Telemetrie immer «Aus». Der Besitzer-E-Mail-Eintrag im Album-Teilen-Dialog entfällt.
- Build und Tests grün bis auf die drei bekannten Fehler (`AppIconManifestTest`, `ExternalEditSchemeTest`, `ShareImageStripTest`). Nicht auf dem Gerät geprüft: Abmelden → Aufräumen, Konto-Seite.

## 37. Schritt 5c–5e: Datenbank 64 und Proton Core entfernt

- **Datenbank:** `AppDatabase` ist ein normales `RoomDatabase`, Version 64, ohne die 26 Proton-Tabellen (Konto, Sitzung, Benutzer, Schlüssel, Adressen, Feature-Flags usw.). `MIGRATION_63_64` löscht nur diese Tabellen (`Migrations.PROTON_TABLES`); die 37 eigenen Tabellen bleiben unverändert (`app/schemas/.../64.json`, per Test gegen 63.json geprüft). Keine Nutzerdaten gehen verloren.
- **Tests:** `AppDatabaseMigrationTest` prüft 63→64 mit Zeilen in `photo_listing`, und dass die Tabellenliste genau der Differenz der beiden Schemas entspricht. `AppOwnedTablesTest` prüft nur noch die eigene Liste.
- **Abhängigkeiten:** alle `libs.proton.*`, die Hilt-Module der Bibliothek und `me.proton.crypto:android-golib` aus `app/build.gradle.kts`, den Versionskatalog, `verification-metadata.xml` und die Proguard-Regeln entfernt. `androidx.biometric` steht jetzt explizit auf `1.2.0-alpha05` (kam vorher indirekt; die Debug-Hilfe braucht diese Version).
- **Gelöscht:** `StubModule`, `NetworkModule`, `PhotosApiClient` (+Test), `ProtonUserIds`, Proton-Teile von `CoreModule`, Proton-Bindings in `DatabaseModule`, `AppOwnedTables.PROTON_CORE`, der Force-Update-Dialog (wurde nur vom Proton-API-Client ausgelöst), das Login-Theme. Das App-Theme heisst jetzt `Theme.KPhotos` (Basis `Theme.AppCompat.DayNight.NoActionBar`, vorher `ProtonTheme`).
- **Nicht geprüft:** Start mit einer bestehenden Datenbank 63 auf dem Gerät (Migration), Aussehen der Fenster nach dem Theme-Wechsel. Zertifikat-Pinning für Infomaniak fehlt weiterhin.
- Proton-Verweise in `main`/`test` ausserhalb von Lizenzköpfen: keine.

## 38. Die drei alten Testfehler

- `AppIconManifestTest`: `app_icon_disguise_hint` fehlte in zehn Sprachen (fr, cs, es, hu, it, nl, pl, sk, sl, tr); ergänzt. Die Übersetzungen sind von mir, bitte von Muttersprachlern gegenlesen lassen.
- `ExternalEditSchemeTest`: der Test prüfte die Gross-/Kleinschreibung mit dem alten Paketnamen; er nutzt jetzt `CH.Eigerone.KPhotos…`. Der Code war richtig.
- `ShareImageStripTest`: der Test erwartet, dass 4 Müll-Bytes nicht dekodierbar sind. Robolectrics Standard-Grafikmodus «legacy» dekodiert aber alles, also entstand ein JPEG. Die Klasse läuft jetzt mit `GraphicsMode.NATIVE`.
- Alle Unit-Tests sind grün.
