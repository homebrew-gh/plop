# Releasing Plop

One GitHub release publishes the StartOS 0.4 packages (`plop_x86_64.s9pk` and `plop_aarch64.s9pk`) and the signed Android APK (`plop-v<version>.apk`, with bundled on-device `whisper.cpp` `ggml-base.en-q5_1.bin`), together with `SHA256SUMS`. It is built by [`.github/workflows/release.yml`](../.github/workflows/release.yml) and only runs when manually triggered.

## Publish

1. Merge everything going into the release to `main`, with CI green (`server`, `web`, `android`, and `scripts`).
2. On GitHub: **Actions → Release → Run workflow**, with branch **`main`**:
   - **Which part of the version to raise:** `patch` for fixes, `minor` for new features, `major` for breaking changes. An unreleased version on `main` (no `v<version>` tag yet) is kept as-is.
   - **Include the signed Android app:** leave checked to build and sign the APK, or uncheck to publish the StartOS packages alone (useful before Android secrets are configured).
   - **Release notes:** leave blank to auto-list merged pull requests since the last tag. Notes go into both the GitHub release and StartOS `current.ts`. A new `plop_XXXX` migration in `server/src/schema.rs` automatically prepends a backup warning.
   - **Pre-release:** optionally mark the GitHub release as a pre-release.
3. If every build and verification succeeds, the workflow tags `v<version>` and publishes the release. If anything fails, nothing is tagged or published; fix the issue and re-run (it reuses the version already raised on `main`).

To word the StartOS release notes by hand, run `node scripts/raise-version.mjs minor` in a PR and edit `packages/start9/startos/versions/current.ts` before merging.

## Version Locations

One semver number covers the release. `scripts/raise-version.mjs` bumps all of these and `scripts/release-version.sh true` checks they match:

| File | Field |
| --- | --- |
| `server/Cargo.toml` (and `Cargo.lock`) | `version` |
| `docs/openapi.json` | `info.version` |
| `web/package.json` (and `web/package-lock.json`) | `version` |
| `packages/start9/startos/versions/current.ts` | `version: 'X.Y.Z:0'` and `en_US` release notes |
| `android/app/build.gradle.kts` | `versionName` and `versionCode` + 1 |

## Secrets (Set Once)

GitHub: **Settings → Secrets and variables → Actions** (repository owner only).

| Secret | What it is |
| --- | --- |
| `PLOP_STARTOS_DEV_KEY` | Full contents of `~/.startos/developer.key.pem` (including `BEGIN` and `END` lines). StartOS refuses updates signed by a different key. |
| `PLOP_RELEASE_KEYSTORE_BASE64` | Android release keystore (`.jks`), encoded via `base64 -w0 yeschef.jks` (or a new Plop keystore). |
| `PLOP_RELEASE_STORE_PASSWORD` | Keystore password. |
| `PLOP_RELEASE_KEY_ALIAS` | Key alias inside the keystore. |
| `PLOP_RELEASE_KEY_PASSWORD` | Key password. |

Optional repository variable: `START_CLI_VERSION` (pins a `Start9Labs/start-technologies` release tag; defaults to newest).

### Sharing keys with FiatLife / CypherLog
- **StartOS:** You can reuse the same `~/.startos/developer.key.pem` already saved for FiatLife/CypherLog so one developer identity signs all three StartOS packages.
- **Android:** You can reuse the shared `yeschef.jks` keystore (matching FiatLife and CypherLog) or generate a dedicated one with `keytool`. Back up the keystore and its passwords outside the repository — Android cannot upgrade an installed app across different signing keys.

### First release checklist (0.1.0)
- `0.1.0` currently has no `v0.1.0` tag, so running **Release → Run workflow** the first time publishes `0.1.0` as-is without bumping to `0.1.1`.
- Release APKs refuse `CN=Android Debug` signatures (`apksigner` check in `release.yml`), and verify that `lib/arm64-v8a/libplop_whisper.so`, `lib/x86_64/libplop_whisper.so`, and uncompressed `Stored` `assets/models/ggml-base.en-q5_1.bin` are packaged.

## Local Builds & Smoke Tests

```bash
# Version checks
node --test scripts/raise-version.test.mjs
bash scripts/release-version.sh true

# StartOS package + container smoke test
cd packages/start9 && npm ci && make x86-import && ./scripts/test-image.sh

# Signed Android release APK (requires SIGNING_* env vars; falls back to debug key locally)
cd android
./scripts/fetch-whisper.sh
cargo build --manifest-path ../server/Cargo.toml --locked
./gradlew :app:testDebugUnitTest :app:assembleRelease --no-daemon
```
