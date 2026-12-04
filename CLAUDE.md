# Image Zip Downloader

Android app that automates the image translation workflow using the ichigoreader.com translator API.

## Purpose

Replaces the manual process of zipping image folders, uploading to a translator, polling for completion, downloading results, and extracting them — all from a single Android app.

## Automated Workflow

1. User selects an image folder on device
2. App zips the folder
3. App uploads the zip to the translator API
4. App polls for translation completion
5. App downloads the result zip
6. App extracts the downloaded zip to the output directory
7. App deletes the downloaded zip file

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
- **Build**: Gradle 9.2.1 with version catalogs (`gradle/libs.versions.toml`)
- **Package**: `com.example.image_zip_downloader`

## Project Structure

```
app/src/main/java/com/example/image_zip_downloader/
├── MainActivity.kt          # Compose UI (login, translation screen, job list)
├── MainViewModel.kt         # Workflow orchestration
├── TranslatorApiService.kt  # HTTP client (cookies, refresh, chunked upload)
├── FileOperations.kt        # SAF zip/unzip
├── JobRepository.kt         # Completed job history (SharedPreferences)
├── UserPreferences.kt       # Credentials, folders, fingerprint/clientUuid
├── NotificationHelper.kt    # Progress/completion notifications
├── model/Models.kt          # API DTOs
├── ui/theme/                # Compose theme (Color, Type, Theme)
```

## UX Requirements

- Default paths should be preconfigured for both the image folder picker and the unzip output directory
- Completed jobs should be listed in the UI; tapping a job navigates to its output directory

## Build

```bash
./gradlew :app:assembleDebug
```
