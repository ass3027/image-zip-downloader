# Image Zip Downloader

Android app that automates the image translation workflow using the Ichigo translator API (ichigo.moe).

## Purpose

Replaces the manual process of zipping image folders, uploading to a translator, polling for completion, downloading results, and extracting them — all from a single Android app.

## Automated Workflow

1. User selects an image folder on device (optional file count limit: first N images by name)
2. App zips the folder's images
3. App picks the account tier's default translation model
4. App uploads the zip in chunks (init → chunks → complete)
5. App polls `status` until a terminal state: `complete` succeeds, `partial-complete` downloads what was translated, `error` fails
6. App downloads the result zip immediately (results expire about 1 hour after completion)
7. App extracts the result into a subfolder (named after the source folder) of the output directory
8. App deletes both the uploaded and the downloaded zip from cache, saves the job, and posts a completion notification

## Translator API

API spec is at `api-spec.md` (re-verified 2026-12-05). Base URL is `https://ichigo.moe` (`ichigoreader.com` redirects there).

| Step | Method | Endpoint |
|------|--------|----------|
| Login | POST | `/auth/login` (sets cookies) |
| Refresh | POST | `/auth/refresh` (on 401) |
| Upload init | POST | `/translate/as-reader-format/upload/init` |
| Upload chunk | POST | `/translate/as-reader-format/upload/{uploadId}` (`Upload-Offset` header) |
| Upload complete | POST | `/translate/as-reader-format/upload/{uploadId}/complete` (returns job) |
| Status | GET | `/translate/as-reader-format/get?jobId={id}` |
| Download | GET | `/translate/as-reader-format/download?jobId={id}` |

- Auth is cookie-based (`access_cookie`, `refresh_token_cookie`). `TranslatorApiService` keeps them in an OkHttp `CookieJar` and refreshes or re-logs in on 401.
- `fingerprint` is a per-install random ID (not a file hash), stored in `UserPreferences`.
- Status values: in progress `building-context` / `processing` / `translating` / `overlaying`; terminal `complete` / `partial-complete` / `error`
- Results expire about 1 hour after completion. Download right away.
- Target language: `ko` (Korean). The translation model is the tier default from `/translate/models/upload`.

## Tech Stack

- **Language**: Kotlin
- **UI**: Jetpack Compose with Material 3
- **Min SDK**: 24, Target SDK: 36
- **Build**: Gradle 9.3.1, AGP 9.1.0, Kotlin 2.2.10, with version catalogs (`gradle/libs.versions.toml`)
- **HTTP**: OkHttp + kotlinx.serialization
- **Images**: Coil (`coil-compose`) for the result viewer
- **Package**: `com.example.image_zip_downloader`

## Project Structure

```
app/src/main/java/com/example/image_zip_downloader/
├── MainActivity.kt          # Compose UI (login, bottom nav "번역"/"뷰어", translation screen, job list)
├── FolderPickerScreen.kt    # In-app subfolder picker (sort, search, translated marks)
├── ImageViewerScreen.kt     # In-app result viewer (RTL pager, tap left = next)
├── ViewerBrowserScreen.kt   # "뷰어" tab: browses result folders under the output directory
├── NaturalOrderComparator.kt # File/folder name order shared by picker and viewer
├── MainViewModel.kt         # Workflow orchestration (dependencies injected; app uses MainViewModel.Factory)
├── Dependencies.kt          # TranslatorApi / FileStore / TranslationNotifier interfaces + SafFileStore
├── TranslatorApiService.kt  # HTTP client (cookies, refresh, chunked upload)
├── FileOperations.kt        # SAF zip/unzip
├── JobRepository.kt         # Completed job history (SharedPreferences)
├── UserPreferences.kt       # Credentials, folders, fingerprint/clientUuid
├── NotificationHelper.kt    # Progress/completion notifications
├── UpdateChecker.kt         # In-app update from GitHub Releases (check on launch, download APK, system installer)
├── model/Models.kt          # API DTOs
├── ui/theme/                # Compose theme (Color, Type, Theme)
```

## UX Requirements

- Default paths should be preconfigured for both the image folder picker and the unzip output directory
  - Source folders are chosen in the in-app picker (`FolderPickerScreen.kt`), which lists the subfolders of a saved parent folder (names/dates only, in-memory sort and search) instead of the slow system picker
  - System pickers open at `Download` (parent folder) and `Pictures` (output) by default
  - The picker's sort order is saved in `UserPreferences`
  - The last chosen folders are saved in `UserPreferences` and restored on launch
- A bottom navigation bar switches between "번역" (translation screen) and "뷰어" (viewer tab); it is hidden on the login screen, the full-screen image viewer and the folder picker
  - The viewer tab browses the translation output directory by default (newest first, search, nested folders with "< Up"); "Change" picks another folder for the session, "Output" returns to the output directory
  - Tapping a folder of images with no subfolders opens it in the image viewer; otherwise the tab steps into it
  - Each folder row shows a thumbnail on the left: the folder's first image by name (or its first subfolder's, up to 2 levels down). It is looked up only for visible rows, cached per folder in `MainViewModel` (cleared by "Refresh"), limited to 4 lookups at a time, and decoded by Coil downsampled to the thumbnail size
- Completed jobs should be listed in the UI; tapping a job opens its result in the in-app viewer (`ImageViewerScreen.kt`), and its "Folder" button opens the output directory in the system file manager
  - The viewer sorts files by name ascending (natural order: `2.png` before `10.png`) and reads right-to-left: tap the left half or swipe right for the next page, tap the right half or swipe left for the previous page
  - A "View Result" button appears after a translation finishes
- Swiping a job or a viewer-tab folder left reveals a "Delete" button (`SwipeToReveal.kt`); a confirmation dialog then deletes the result folder through SAF together with its job history entry
  - The viewer-tab folder picker takes write permission so folders outside the output directory can be deleted too
- The app opens on the tabs without a login screen. "Start Translation" shows the login screen only when there is no session; a successful login then starts the translation, and "Cancel" or back drops it
- Saved credentials log in silently on launch; a failure shows no error until a translation asks for the login screen

## Build

```bash
./gradlew :app:assembleDebug
```

## Testing

`TranslationE2ETest` (instrumented) runs the full flow against the real ichigo.moe API: login, chunked upload, polling, download, extract.

1. Copy `e2e.properties.example` to `e2e.properties` (git-ignored) and fill in `email` / `password`
2. Start an emulator or connect a device
3. Run:

```bash
./gradlew :app:connectedDebugAndroidTest
```

Each run uses 4 images of the account's upload quota. It also checks the result download's progress reporting and logs the Content-Length under the `TranslationE2E` logcat tag.

UI tests (instrumented, no network, no quota):

- `FolderPickerScreenTest`, `ImageViewerScreenTest`: the screens are stateless (state + callbacks), and the `*Route` composables wire them to `MainViewModel`
- `MainScreenTest`: the real `MainScreen` + `MainViewModel` with fakes from `androidTest/.../Fakes.kt` (login, picker, translation run, job history, viewer, viewer tab). It uses separate SharedPreferences files (`test_user_prefs`, `test_jobs`)

To run them without the E2E test:

```bash
./gradlew :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.example.image_zip_downloader.MainScreenTest,com.example.image_zip_downloader.FolderPickerScreenTest,com.example.image_zip_downloader.ImageViewerScreenTest"
```

JVM unit tests (`./gradlew :app:testDebugUnitTest`) cover the file-name order.

Android 15+ devices need Espresso 3.7.0 or later. Older versions fail with `NoSuchMethodException: InputManager.getInstance`.

## Release

`release.sh` builds the signed release APK, tags `v<versionName>`, pushes the tag, and creates a GitHub release with `gh`. Signing reads `keystore.properties` (git-ignored: `storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Bump `versionName` and `versionCode` in `app/build.gradle.kts` before releasing; `release.sh` refuses a `versionCode` that is not above the last tag's.

The app checks `releases/latest` of `ass3027/image-zip-downloader` on launch. A newer tag with an `.apk` asset shows an update dialog, downloads the APK into `cache/updates/`, and opens the system installer through `FileProvider` (`REQUEST_INSTALL_PACKAGES`). Updates only install over a build signed with the same keystore.
