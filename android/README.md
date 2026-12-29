# Plop Android App (M4)

Native Kotlin + Jetpack Compose client for [Plop](../README.md), styled with the **Pond Courier** theme (`Koi & Lotus` palette and Soft Pond shapes) and bundling **on-device `whisper.cpp` voice dictation** (`ggml-base.en-q5_1.bin`, ~57 MB, stored uncompressed inside the APK).

## Features

- **Share Sheet receiver (`SharePlopActivity`):** Accepts `ACTION_SEND` and `ACTION_SEND_MULTIPLE` (plus plain-text notes). Copies incoming `content://` URIs immediately into app-private `filesDir/outbox/` storage (with 0-byte and 64 MiB checks), supports pinned tags, inline `+ New tag` creation, collapsible instructions preview, voice dictation, visibility toggle, and queues uploads via Room + `WorkManager`.
- **Offline-first atomic upload queue (`PlopUploadWorker`):** Drains pending Plops in FIFO order using `POST /households/{slug}/files` followed by `POST /households/{slug}/jobs` with `external_id` idempotency so agent wake webhooks never race file uploads.
- **Pond Courier 4-tab UI:**
  - **Queue:** Drop File, Quick Camera (`FileProvider`), Note Plop, offline outbox cards, status filters, search, pull-to-refresh, inline waiting-job note edit with dictation, Option A **Review in App** links, frozen instructions snapshot, and delete with Undo.
  - **From Agents:** `New` / `Kept` shelf with worker/drop-only source filter, search, **Pick Up & Keep** / **Move to New**, and delete with Undo.
  - **Tags:** Reusable playbooks with pinned-first ordering, one-click starter tags (Paycheck, Warranty, Summarize), visually separated **Saved Instructions** (sent to agents) and **Personal Notes** (human-only, never sent to agents), voice dictation on both fields, and **Inspect Agent Payload** preview.
  - **Safety:** Zero-key airlock banner, on-device Whisper status + **Test Mic**, scoped agent token minting (`worker` / `drop_only` + tag allowlist), wake webhooks (add/edit/pause/ping/delete with password step-up), Option A `app_urls`, household switcher, Display Name, Change Password, and Sign Out.
- **Safe in-app file viewer (`FileViewerScreen`):** Pure Compose Markdown AST renderer (no WebView, `http(s)` links only), RFC-4180 CSV table, pretty-printed JSON/text, image preview, and verified `%PDF-` header `PdfRenderer` paging with Save to `Downloads/Plop` (`MediaStore`) and Share via `FileProvider`.
- **Voice dictation (`voice/`):** Records 16 kHz mono PCM strictly in RAM (zero audio written to disk) and transcribes locally via `libplop_whisper.so` (`whisper.cpp v1.9.6` statically linked with `ggml`). Falls back to optional server `POST /api/v1/transcribe` only when bundled weights are absent and the server enables `PLOP_TRANSCRIBE_URL`.

## Prerequisites

- JDK 17+ (OpenJDK 21 supported)
- Android SDK (`compileSdk = 34`, `minSdk = 26`, `targetSdk = 34`)
- Android NDK `27.3.13750724` and CMake `3.31.6` (for bundling `libplop_whisper.so`)

## Build & Test

1. Fetch pinned `whisper.cpp` (`v1.9.6`) and quantized English model weights (`ggml-base.en-q5_1.bin`, gitignored):

   ```bash
   ./scripts/fetch-whisper.sh
   ```

2. Build the debug APK and run unit + live loopback integration tests (compile `server/` first so `PlopServerClientTest` exercises the live Rust binary):

   ```bash
   cargo build --manifest-path ../server/Cargo.toml
   ./gradlew testDebugUnitTest assembleDebug
   ```

   Output APK: `app/build/outputs/apk/debug/app-debug.apk`.

3. Verify native libs and uncompressed model weights:

   ```bash
   unzip -l app/build/outputs/apk/debug/app-debug.apk | grep -E "libplop_whisper\.so|ggml-base\.en-q5_1\.bin"
   ```

   `ggml-base.en-q5_1.bin` must appear as `Stored` (uncompressed) so Android can stream/map it directly from APK assets.

## Notes on Certificates & Local Dev

- **Release builds** enforce HTTPS (`cleartextTrafficPermitted="false"`) and trust both `system` and `user` CA stores so your installed Start9 root CA works out of the box.
- **Debug builds** additionally permit cleartext HTTP to `127.0.0.1`, `10.0.2.2`, and `localhost` for local loopback and emulator testing.
