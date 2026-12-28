# Plop

Self-hosted two-way airlock and dispatch tray between humans (Android / Web) and AI agents (Hermes on a Framework desktop, plus optional cloud agents in isolated `drop_only` mode). Built on [`homebrew-server`](https://github.com/homebrew-gh/homebrew-server) alongside FiatLife and CypherLog.

- **Zero external app keys:** Plop never holds FiatLife, CypherLog, email, or cloud drive credentials.
- **Human-only playbooks:** Agents cannot create, edit, or delete tags; personal tag `notes` are never sent to agents.
- **Isolated `drop_only` mode:** Cloud agents can leave documents on the **From Agents** shelf without reading jobs, tags, or household files.
- **Wake-and-Claim:** Signed content-free webhooks wake online agents while sleeping desktops catch up via FIFO polling.

## Docs

- [`SCHEMA.md`](SCHEMA.md) — Tables, HTTP routes, Wake-and-Claim protocol, and MCP tools.
- [`INVARIANTS.md`](INVARIANTS.md) — Crate and Plop security invariants (P1–P10).
- [`PROPOSALS.md`](PROPOSALS.md) — Confirmed decisions (D1–D7) and PL1–PL3 notes.
- [`MILESTONES.md`](MILESTONES.md) — Build milestones (M1–M4).
- [`docs/openapi.json`](docs/openapi.json) — Machine-readable route manifest checked by `openapi_drift`.

## Agents (M2)

- [`agents/hermes/`](agents/hermes/README.md) — Hermes Agent skills (`plop-worker`, `fiatlife-paycheck`, `cypherlog-warranty`), `config.snippet.yaml`, `env.example`, and `install.sh` for the Framework desktop.
- [`agents/drop-only/`](agents/drop-only/README.md) — Minimal stdlib-only Python CLI (`plop_drop.py`) for isolated `drop_only` cloud agents (e.g., Gemini).

## Development (Server — M1)

```bash
# Run all tests (unit, P1-P10 invariants, crate sweeps, OpenAPI drift, M2 integration)
cargo test --manifest-path server/Cargo.toml

# Regenerate docs/openapi.json after route changes
PLOP_WRITE_OPENAPI=1 cargo test --manifest-path server/Cargo.toml --test openapi

# Lint with warnings denied
cargo clippy --manifest-path server/Cargo.toml --all-targets -- -D warnings
```
