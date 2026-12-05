# Ichigo Translator API spec

Verified 2026-12-05 three ways:
- a real run in Chrome (01.zip, 2 images)
- the site's JS bundle (`/public/assets/index-201d9436.js`)
- the app's `TranslationE2ETest` passing against the live API, which covers login, `/metrics`, `/translate/models/upload`, init, chunk, complete, get and download

## 0. Base URL

- **`https://ichigo.moe`**. `ichigoreader.com` now redirects here.
- Auth is cookie-based: `access_cookie` and `refresh_token_cookie` (httpOnly, set by `/auth/login`).

## 1. Auth

### Login
`POST /auth/login`, JSON body `{"email": "...", "password": "..."}`

| Status | Meaning |
|---|---|
| 200 | Success |
| 400 | `detail.kind` = `emptyEmail` / `userNotFound` |
| 403 | Wrong password |

Response (200, verified 2026-12-05 with curl; unchanged from the old spec):
```
Server: uvicorn
Set-Cookie: _0d8a7=<hex>; Path=/
Set-Cookie: access_cookie=<jwt>; HttpOnly; Max-Age=31536000; Path=/; SameSite=lax; Secure
Set-Cookie: refresh_token_cookie=<jwt>; HttpOnly; Max-Age=31536000; Path=/; SameSite=lax; Secure
```
```json
{
  "user": { "email": "...", "dateCreated": "2025-07-29T17:04:38", "emailStatus": "unverified" },
  "tokens": { "accessToken": "<jwt>", "refreshToken": "<jwt>" },
  "subscription": {}
}
```
- The tokens in the body are the same values as the cookies, so the app's current approach (read `tokens` from the body and build a `Cookie` header) still works.
- The cookie `Max-Age` is 1 year, but the access token JWT itself can expire sooner. When that happens, recover with `/auth/refresh` (below).
- `_0d8a7` looks like a load-balancer sticky cookie. A client that keeps a cookie jar will send it automatically.

### Refresh
`POST /auth/refresh`, no body. Sends `refresh_token_cookie` and returns new cookies.

- 200: success. 401: refresh token is invalid too, so log in again.
- **Site behavior:** every authenticated request (`Ge` wrapper) that gets a 401 calls `/auth/refresh` once, then retries the original request.

### Other
- `POST /auth/logout` returns 204
- `POST /auth/handoff` `{redirectUri, codeChallenge}` returns `{code}`. Used for app SSO handoff.
- `GET /metrics?clientUuid=&fingerprint=` (header `Client-Version: 1.0.1`) returns current user info (email, subscriptionTier, ...)

## 2. Upload (chunked, resumable)

The old single multipart request `POST /translate/as-reader-format` is gone. It is now 3 steps.

### 2-1. init
`POST /translate/as-reader-format/upload/init`, JSON body:
```json
{
  "fileName": "01.zip",
  "fileSize": 879994,
  "lastModified": 1796400000000,
  "contentType": "application/zip",
  "targetLangCode": "ko",
  "translationModel": "gpt6.1-terra"
}
```
Response (shape confirmed by the E2E test decoding it):
```json
{ "uploadId": "e51f00c1-...", "chunkSize": <bytes>, "bytesReceived": 0 }
```
- `bytesReceived > 0` means you can resume an upload that was cut off partway.
- An error response's `detail.kind` is one of: `maxFileSizeExceeded`-style kinds, `fileUnsupported`, `noImages`, `zipCorrupt`, `zipPasswordProtected`, `imageCorrupt`, `imageTooLarge`, `pdfCorrupt`, ...

### 2-2. chunk
`POST /translate/as-reader-format/upload/{uploadId}`
- Headers: `Content-Type: application/octet-stream`, `Upload-Offset: <current bytesReceived>`
- Body: file bytes `[offset, offset + chunkSize)`
- Response: `{ "bytesReceived": <n> }`. Repeat until it reaches fileSize. The E2E test confirmed the final value equals the file size.
- 01.zip (~860 KB) went up in a single chunk.

**Site retry policy:**
- On failure, halve the chunk size (minimum 256 KiB). Give up after 10 retries.
- After 20 successes in a row, double the size again, up to chunkSize.

### 2-3. resume check (on failure)
`GET /translate/as-reader-format/upload/{uploadId}` returns `{ "bytesReceived": <n> }`. 404 means the upload session expired, so start again from init.

### 2-4. complete
`POST /translate/as-reader-format/upload/{uploadId}/complete`, JSON body `{"fingerprint": "<device fingerprint>"}`
- 200 returns a Job object (same shape as §3). `jobId` is required.
- 5xx: retry (the site retries 3 times). Other non-200: the error body has `detail.kind`.

> `fingerprint` is no longer the zip's SHA-1. It is a hash of a browser device fingerprint (WebGL, timezone, ...). The site also sends it to history, upload-limit, cancel and continue.

## 3. Status polling

`GET /translate/as-reader-format/get?jobId={jobId}`. The site polls about once a second with a 15 s timeout. A 404 means the job is gone.

### status values
| status | Class |
|---|---|
| `building-context`, `processing`, `translating`, `overlaying` | In progress |
| `complete` | Done |
| `partial-complete` | Partially done. If `canContinue: true`, call `/continue` (§5) |
| `error` | Failed |

Status transitions seen in this run: `translating(0/2)` → `complete(2/2)`, about 30 s.

### Progress display (what the site shows per status)

`translatedImageCount` stays at 0 through `building-context` and `translating`, so it is not a progress counter on its own. The upload page (checked in its bundled JS on 2026-12-05) shows a different counter for each phase:

| status | Site text (en / ko) | Counter |
|---|---|---|
| `processing` | Processing / 처리 중 | `translatedImageCount/totalImageCount` |
| `building-context` | Building context + glossary / 컨텍스트 + 용어집 구축 중 | `contextPageCount/totalImageCount` |
| `translating` | Translating (N words) / 번역 중 (N 단어) | `translationTokenCount`, no total |
| `overlaying` | Overlaying translations / 번역문 삽입 중 | `translatedImageCount/totalImageCount` |

A 4-image run (2026-12-05): `building-context` ctx 2/4 → `translating` tokens 40 → 1,620 (about 30 s, translated stays 0/4) → `overlaying` 3/4 → `complete` 4/4. The app's `JobStatusResponse.progressLabel` follows this table.

### Response (in progress)
```json
{
  "jobId": "64241adb-...",
  "totalImageCount": 2,
  "translatedImageCount": 0,
  "contextPageCount": 2,
  "translationTokenCount": 0,
  "status": "translating",
  "subscriptionTier": "tier-1",
  "targetLangCode": "ko",
  "translationModel": "gpt6.1-terra",
  "fileName": "01.zip",
  "contentType": "application/zip",
  "fileLocation": null,
  "internal": null,
  "imageLimit": 2,
  "createdAt": "2026-12-04T16:26:35.875908+00:00",
  "completedAt": null,
  "expiresAt": null,
  "cancelToken": "<token>"
}
```

### Response (complete)
```json
{
  "jobId": "64241adb-...",
  "totalImageCount": 2,
  "translatedImageCount": 2,
  "contextPageCount": 2,
  "translationTokenCount": 789,
  "status": "complete",
  "subscriptionTier": "tier-1",
  "targetLangCode": "ko",
  "translationModel": "gpt6.1-terra",
  "fileName": "01.zip",
  "contentType": "application/zip",
  "fileLocation": "local",
  "internal": "upload-result...",
  "imageLimit": 2,
  "createdAt": "2026-12-04T16:26:35.875908+00:00",
  "completedAt": "2026-12-04T16:27:07.177183+00:00",
  "expiresAt": "2026-12-04T17:27:07.177183+00:00",
  "expiresInSeconds": 3598
}
```
- The response may also contain `userId` (email). It was left out above.
- **The result expires 1 hour after completion** (`expiresAt`).
- `cancelToken` is only present while the job is in progress.
- Compared with the old response, these are new: `translationTokenCount`, `completedAt`, `expiresAt`, `expiresInSeconds`, `cancelToken`. `advancedOcrDisabled` is gone.

## 4. Download

`GET /translate/as-reader-format/download?jobId={jobId}` returns 200 with the result zip.

The site downloads it under the name `{targetLangCode}-{original file name}` (e.g. `ko-01.zip`).

## 5. Other endpoints

| Method | Path | Body | Response |
|---|---|---|---|
| POST | `/translate/as-reader-format/upload-limit` | `{clientUuid, fingerprint}` | `{remainingUploadLimit, uploadLimitResetMinutes}` |
| POST | `/translate/as-reader-format/history` | `{clientUuid, fingerprint}` | `{uploads: [...]}` |
| POST | `/translate/as-reader-format/cancel` | `{jobId, fingerprint, cancelToken?}` | `{cancelled: bool}` |
| POST | `/translate/as-reader-format/continue` | `{jobId, clientUuid, fingerprint}` | Continues a `partial-complete` job |
| GET | `/translate/models/upload` | none | Model list (below) |

`clientUuid` is a UUID the client generates once and keeps (the site stores it in localStorage).

### Translation models (`/translate/models/upload`)
```json
{
  "defaultFreeModel": "gpt6-luna",
  "defaultTier1Model": "gpt6.1-terra",
  "defaultTier2Model": "gpt6.1-sol",
  "models": [
    { "modelId": "gpt6-luna",    "displayName": "GPT-6 Luna",       "tier": "free" },
    { "modelId": "gemini-flash", "displayName": "Gemini 3.7 Flash", "tier": "tier-1" },
    { "modelId": "gpt6.1-terra", "displayName": "GPT-6.1 Terra",    "tier": "tier-1" },
    ...
  ]
}
```
The bundle also references `gemini-pro` and `gpt6.1-sol`.

## 6. Rate limiting

If a response is rate-limited, the site waits 0.8–1.5 s and retries once. It also reports the event to `POST /log/rate-limited`.
