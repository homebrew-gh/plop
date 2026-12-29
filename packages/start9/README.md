# Plop StartOS Package (0.4.x)

StartOS 0.4.x wrapper for [Plop](../../README.md), using `@start9labs/start-sdk` `1.5.2`.

## Structure

- `startos/` — StartOS SDK manifest, main daemon, backup/restore hooks, and actions:
  - **Create First Account** (`create-admin`, stopped only)
  - **Choose Link Address** (`choose-address`)
  - **Configure Outbound & Voice** (`configure-network` — `PLOP_OUTBOUND_ALLOW`, optional `PLOP_TRANSCRIBE_URL`, optional `PLOP_UNKEPT_DROP_EXPIRE_DAYS`)
  - **Reset an Account** (`reclaim-account`, stopped only)
- `image/Dockerfile` — multi-stage build (Node 22 `web/dist` + Rust `plop` binary + Debian bookworm runtime).
- `image/Dockerfile.runtime` + `scripts/` — local Docker import flow (`make x86-import`) without `docker buildx`.
- `icon.svg` — copied from `brand/icon.svg`.

## Development & checks

```bash
cd packages/start9
npm install
npm run check     # tsc --noEmit
npm test          # node --test tests/*.test.ts
npm run build     # ncc build startos/index.ts -o ./javascript
```

## Packing an `.s9pk`

Requires `start-cli` 0.4+, Docker, `squashfs-tools`, and `squashfs-tools-ng`:

```bash
make x86-import   # builds web/dist on host, builds local image, packs plop_x86_64.s9pk
make arm-import   # packs plop_aarch64.s9pk
make verify       # inspects plop_x86_64.s9pk manifest
```
