# Photobooth Android Client

Native Android client for **Photobooth** — a self-hosted, original-resolution photo and video library built with **Kotlin**, **Jetpack Compose**, **Material 3**, **WorkManager**, **Room**, and **Media3 ExoPlayer**.

---

## Demo

- **16:9 Showcase (GitHub & LinkedIn Feed):** [`docs/media/photobooth_demo_landscape.mp4`](docs/media/photobooth_demo_landscape.mp4)
- **9:16 Vertical (Reels / Shorts / Mobile):** [`docs/media/photobooth_demo_vertical.mp4`](docs/media/photobooth_demo_vertical.mp4)

https://github.com/rrwadodkar/PhotoboothMobileApp/raw/main/docs/media/photobooth_demo_landscape.mp4

*(Tip: GitHub renders relative MP4 uploads cleanly when dragged into the web editor, or play directly via the files in `docs/media/`.)*

---

## Key Features

### 1. Original-Quality Backup & Resumable Chunked Uploads (up to 4 GiB)
- **Zero Recompression:** Streams raw bytes directly from Android `MediaStore` (`MediaStore.setRequireOriginal` with `ACCESS_MEDIA_LOCATION`) so original image bytes and EXIF GPS data remain intact.
- **Photos & Videos (`MP4`, `MOV`, `M4V`, `WebM`, `MKV`, `3GP`, `AVI`):**
  - Files `<= 16 MB` upload via `POST /api/v1/albums/{id}/photos`.
  - Large files `> 16 MB` (up to 4 GiB) compute a streamed SHA-256 digest and upload via resumable chunked sessions (`/api/v1/uploads/sessions`), persisting active `upload_id`s in Room for clean recovery on network interruption and skipping duplicates on `409 Conflict`.
- **Live Progress & Controls:** Per-file `MB / %` progress in Settings and Device Gallery, Pause/Resume Sync (cancelling active sessions cleanly), optional Wi-Fi-only / Charging constraints, and safe local space reclamation using `MediaStore.createDeleteRequest`.
- **Lightweight Metadata Sync:** Background `MetadataSyncWorker` patches EXIF/MediaStore `gps` (`lat`, `lng`, `alt`), RFC3339 `taken_at`, `camera`, `make`, `width`, `height`, and `aspect_ratio` via `PATCH /api/v1/photos/{id}`.

### 2. Mobile Folder Mirroring & Device Gallery
- **Device Gallery Screen:** Browse local phone media grouped by folder (`Camera`, `WhatsApp Video`, `Screenshots`, etc.) with per-photo **Synced / Pending / Failed / >4GB** badges.
- **Selective Sync & Album Mirroring:** Choose which mobile folders to sync or exclude; mirror folder names directly as server albums (`Camera` → `Camera Roll`, other folders → matching server album names).

### 3. Smart Library Tools (Photobooth v1.2 APIs)
- **Smart Spam Album:** Automatically flags receipts, screenshots, memes, documents, and 0-face photos; review badges, trigger immediate scans (`POST /api/v1/albums/spam/scan`), auto-categorize after backups, whitelist (`Not Spam`), or move to Trash.
- **SHA-256 Duplicate Check:** Scan the library (`POST /api/v1/photos/duplicates/scan`), compare each group's keeper vs. redundant copies, and trash redundant duplicates safely.
- **Auto-Organize Albums:** Preview (`POST /api/v1/albums/organize/preview`) and apply server-side album organization by `place`, `month`, or `place_month`.
- **Trips by Date Range:** Preview matching photo counts, auto-create trip albums (`start_date` – `end_date`), sync new photos into existing trips, and remove trip wrappers without losing photos.

### 4. Browsing, Streaming & AI Recognition
- **Albums & Downloads:** Default Albums home with public read-only share links and background downloads (`AlbumDownloadWorker`) saved under `Pictures/Photobooth/<Album>` and `Movies/Photobooth/<Album>`.
- **Timeline:** Responsive grid with pinch-to-zoom and `Day` / `Month` / `Year` grouping chips, tag/place search, and Favorites filtering.
- **Video Thumbnails & Seeking:** Server-generated video thumbnails (`?size=thumb`) with duration badges and native HTTP `Range` (`206 Partial Content`) playback in **Media3 ExoPlayer** (`GET /api/v1/photos/{id}`).
- **People, Families & Memories:** Detected face boxes on photos, one-tap person assignment, unidentified cluster tagging, Family / Family Group views, and AI Memory video playback.
- **Trash Recovery:** Deleting an album removes only the album wrapper; deleting a photo moves it to **Trash** with Restore and Empty Trash controls.

### 5. Zero-Config LAN & Tailscale Discovery
- Combines **LAN mDNS** (Android `NsdManager`, including Android 17 `ACCESS_LOCAL_NETWORK`) and **Tailscale** (`MagicDNS` hostname / Tailscale interface & peer probing) so the app switches endpoints automatically between home Wi-Fi and mobile data.

---

## Tech Stack

| Layer | Libraries & Versions |
| --- | --- |
| **Language & Build** | Kotlin `2.2.10`, AGP `9.5.3`, KSP `2.3.6`, `compileSdk 37`, `minSdk 26` |
| **UI** | Jetpack Compose (BOM `2024.11.00`), Material 3, Navigation Compose `2.8.4` |
| **DI & Async** | Hilt `2.61`, Kotlin Coroutines `1.9.0`, WorkManager `2.10.0` |
| **Networking** | Retrofit `2.11.0`, OkHttp `4.12.0`, Kotlinx Serialization `1.7.3` |
| **Media** | Coil `2.7.0`, AndroidX Media3 ExoPlayer `1.4.1` (`OkHttpDataSource`), ExifInterface `1.4.2` |
| **Storage** | Room `2.8.5` (with schema migrations), DataStore Preferences `1.1.1`, Security Crypto `1.1.0-alpha06` |
| **Testing** | JUnit `4.13.2`, MockWebServer `4.12.0`, Coroutines Test `1.9.0` |

---

## Project Structure

```text
app/src/main/java/com/photobooth/client/
├── data/
│   ├── api/            # Retrofit ApiService, AuthInterceptor, DynamicBaseUrlInterceptor, MediaUrlBuilder, DTOs
│   ├── discovery/      # LanMdnsDiscoverer, ServerDiscoveryManager, TailscaleUtils
│   ├── local/          # TokenStore, BackupSettingsStore, DiscoverySettingsStore, Room DB & DAOs
│   └── repository/     # Auth, Albums/Trips, Photos/Duplicates/Spam, People, Memories & Settings repositories
├── di/                 # Hilt NetworkModule & DatabaseModule (Room v1 -> v3 migrations)
├── ui/
│   ├── albums/         # AlbumsScreen, AlbumDetailScreen, AlbumsViewModel
│   ├── auth/           # LoginScreen, RegisterScreen, AuthViewModel
│   ├── device/         # DeviceGalleryScreen (local folder explorer & upload badges)
│   ├── favorites/      # FavoritesScreen, SpamScreen, TrashScreen
│   ├── memories/       # MemoriesScreen (suggestions, auto-generate, playback)
│   ├── navigation/     # PhotoboothNavGraph
│   ├── people/         # People, Face Clusters, Families & Family Groups
│   ├── settings/       # SettingsScreen (discovery, backup, folder picker, server scanner, AI vision)
│   ├── tags/           # Tags & Places discovery
│   ├── timeline/       # Pinch-zoom Day/Month/Year TimelineScreen
│   ├── tools/          # DuplicatesScreen, AutoOrganizeScreen, TripsScreen
│   └── viewer/         # PhotoViewerScreen (zoomable viewer, face boxes, Media3 video player, EXIF editor)
└── worker/             # PhotoBackupWorker, ResumableUploadManager, MetadataSyncWorker, AlbumDownloadWorker, MediaStoreScanner
```

---

## Getting Started

### Prerequisites
- Android Studio (with AGP `9.5+` / JDK 17+)
- Android 8.0+ (`minSdk 26`) device or emulator
- A running **Photobooth** backend server (`<server>/api/v1`) reachable over LAN, Tailscale, or `http://10.0.2.2:3000` (Android emulator host)

### Build & Run Tests

```bash
# Build debug APK
./gradlew :app:assembleDebug

# Run unit tests
./gradlew :app:testDebugUnitTest --rerun-tasks
```

On Windows PowerShell:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest --rerun-tasks
```
