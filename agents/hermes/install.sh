#!/usr/bin/env bash
set -euo pipefail

DEST="${HERMES_HOME:-$HOME/.hermes}/skills"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dest)
      if [[ $# -lt 2 ]]; then
        echo "error: --dest requires a directory argument" >&2
        exit 1
      fi
      DEST="$2"
      shift 2
      ;;
    -h|--help)
      echo "Usage: install.sh [--dest <skills-dir>]"
      echo "Defaults to \${HERMES_HOME:-\$HOME/.hermes}/skills"
      exit 0
      ;;
    *)
      echo "error: unknown argument: $1" >&2
      exit 1
      ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SRC="$SCRIPT_DIR/skills"

mkdir -p "$DEST"
for skill in plop-worker fiatlife-paycheck cypherlog-warranty; do
  rm -rf "$DEST/$skill"
  cp -R "$SRC/$skill" "$DEST/$skill"
  if [[ -d "$DEST/$skill/scripts" ]]; then
    find "$DEST/$skill/scripts" -type f -name '*.py' -exec chmod +x {} +
  fi
done

cat <<EOF
Installed Plop Hermes skills to: $DEST
  - plop-worker
  - fiatlife-paycheck
  - cypherlog-warranty

Next steps on your Framework desktop:
  1. Add placeholders from agents/hermes/env.example to ~/.hermes/.env
  2. Merge agents/hermes/config.snippet.yaml into ~/.hermes/config.yaml
  3. On Start9, add your desktop IP:8644 to PLOP_OUTBOUND_ALLOW
  4. Create the fallback sweep cron job (runs every 5 min when awake):
       hermes cron add --name plop-worker --schedule "*/5 * * * *" \\
         --skills plop-worker,fiatlife-paycheck,cypherlog-warranty \\
         --prompt "Follow the plop-worker skill to drain any waiting jobs in Plop."
  5. Restart Hermes, register the wake webhook in Plop (matching PLOP_WEBHOOK_SECRET),
     and click Test Ping to verify HTTP 200 (signature verified, ping ignored).
EOF
