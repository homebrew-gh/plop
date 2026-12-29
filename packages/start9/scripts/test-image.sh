#!/usr/bin/env bash
# Run the Plop StartOS image the way StartOS does on throwaway data:
# bootstrap sam, verify web UI, multi-origin auth/writes, cross-origin 403,
# atomic file upload + job create, backup/restore (+ 410 reload signal),
# data dir mode 700, reclaim link + session revocation, and `plop check`.
# Usage: test-image.sh [image]
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE="${1:-start9/plop/main:local}"
NAME="plop-image-test-$$"
VOL="$NAME"
TMP="$(mktemp -d)"
PASSWORD="a made-up test password"
PORT=18199
docker() { "$HERE/docker.sh" "$@"; }
trap 'docker rm -f "$NAME" >/dev/null 2>&1 || true; docker volume rm "$VOL" >/dev/null 2>&1 || true; rm -rf "$TMP"' EXIT

ok() { echo "ok    $1"; }
fail() { echo "FAIL  $1" >&2; docker logs --tail 20 "$NAME" >&2 2>/dev/null || true; exit 1; }
is() { [[ "$2" == "$3" ]] && ok "$1" || fail "$1: got '$2', want '$3'"; }

MAIN="https://plop.local:49443"
OTHERS=("https://192.168.1.50:49443" "https://10.59.0.2:49443" "https://plop.example.com" "http://abcdefexample.onion")
ALSO="$(IFS=,; echo "${OTHERS[*]}")"
ENV=(-e PLOP_PUBLIC_URL="$MAIN" -e PLOP_ALSO_URLS="$ALSO" -e PLOP_TIMEZONE=America/New_York)

run() { docker run --rm -i -v "$VOL:/data" "${ENV[@]}" "$IMAGE" "$@"; }
shell() { docker run --rm -v "$VOL:/data" "${ENV[@]}" --entrypoint /bin/sh "$IMAGE" -c "$1"; }
start() {
  docker run -d --name "$NAME" -v "$VOL:/data" -p "127.0.0.1:$PORT:3000" "${ENV[@]}" "$IMAGE" serve >/dev/null
  for _ in $(seq 60); do curl -fsS "http://127.0.0.1:$PORT/api/v1/health" >/dev/null 2>&1 && return; sleep 0.5; done
  fail "the server started"
}
stop() { docker stop -t 20 "$NAME" >/dev/null; docker rm "$NAME" >/dev/null; }
call() {
  local at="$1" method="$2" path="$3"; shift 3
  curl -sS -X "$method" -H "Origin: $at" -w '\n%{http_code}' "$@" "http://127.0.0.1:$PORT/api/v1$path" > "$TMP/out"
  code="$(tail -1 "$TMP/out")"; body="$(sed '$d' "$TMP/out")"
}
login() {
  local status
  status="$(curl -sS -o /dev/null -D "$TMP/head" -w '%{http_code}' -H "Origin: $1" -H 'Content-Type: application/json' \
    -d "{\"username\":\"sam\",\"password\":\"$PASSWORD\",\"remember_device\":false}" "http://127.0.0.1:$PORT/api/v1/auth/login")"
  # Cookies carry Secure for HTTPS origins; forward manually over loopback HTTP.
  sed -n 's/^[Ss]et-[Cc]ookie: \([^;]*\).*/\1/p' "$TMP/head" | paste -sd';' | sed 's/^/Cookie: /' > "$TMP/cookies"
  AUTH=(-H "@$TMP/cookies")
  is "sign in at $1" "$status" 200
}

docker volume create "$VOL" >/dev/null
echo "$PASSWORD" | run bootstrap --username sam --password-stdin --household home --title Home >/dev/null
ok "create the first account"

start
is "the web app is served" "$(curl -s "http://127.0.0.1:$PORT/app" | grep -c '<div id="root"')" 1

n=0
for at in "$MAIN" "${OTHERS[@]}"; do
  login "$at"; n=$((n + 1))
  call "$at" POST /households/home/tags "${AUTH[@]}" -H 'Content-Type: application/json' \
    -d "{\"slug\":\"tag-$n\",\"name\":\"Tag $n\",\"instructions\":\"Check item $n\"}"
  is "save a tag at $at" "$code" 201
done

call "https://evil.example" POST /households/home/tags "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d '{"slug":"evil","name":"No"}'
is "another website can't save" "$code" 403

# Atomic pre-upload: POST /files then POST /jobs
printf '%%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%%%EOF\n' > "$TMP/sample.pdf"
call "$MAIN" POST /households/home/files "${AUTH[@]}" -H 'Content-Type: application/pdf' --data-binary "@$TMP/sample.pdf"
is "upload blob" "$code" 201
sha="$(jq -r .sha256 <<< "$body")"
call "$MAIN" POST /households/home/jobs "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d "{\"note\":\"smoke test\",\"visibility\":\"private\",\"external_id\":\"smoke-1\",\"files\":[{\"sha256\":\"$sha\",\"name\":\"sample.pdf\",\"display_mime\":\"application/pdf\"}]}"
is "create atomic job" "$code $(jq -r '.files | length' <<< "$body")" "201 1"

call "$MAIN" GET "/households/home/changes?limit=1" "${AUTH[@]}"
cursor="$(jq -r .next_cursor <<< "$body")"
stop

# Backup and restore matching startos/backups.ts
shell 'set -e; mkdir -p /data/server/backups; p=$(/usr/local/bin/plop-run backup); mv -f "$p" /data/server/backups/startos-backup.db'
ok "back up"
start; login "$MAIN"
call "$MAIN" POST /households/home/tags "${AUTH[@]}" -H 'Content-Type: application/json' \
  -d '{"slug":"after-backup","name":"After Backup","instructions":"Should vanish"}'
is "create post-backup tag" "$code" 201
stop

run restore --from /data/server/backups/startos-backup.db >/dev/null
start; login "$MAIN"
call "$MAIN" GET "/households/home/tags?limit=200" "${AUTH[@]}"
is "post-backup tag is gone after restore" "$(jq '[.tags[] | select(.slug == "after-backup")] | length' <<< "$body")" 0
call "$MAIN" GET "/households/home/changes?limit=1&cursor=$cursor" "${AUTH[@]}"
is "devices are told to reload" "$code" 410
stop

is "the data folder is private" "$(shell 'stat -c %a /data/server')" 700
link="$(run reclaim sam | grep -o 'https://[^ ]*' | head -1)"
[[ "$link" == "$MAIN"/* ]] && ok "an account reset gives a link at the chosen address" || fail "reset link: $link"

start
status="$(curl -sS -o /dev/null -w '%{http_code}' -H "Origin: $MAIN" -H "@$TMP/cookies" "http://127.0.0.1:$PORT/api/v1/me/profile")"
is "and signs the account out" "$status" 401
stop

run check >/dev/null && ok "the server's own check passes"
echo "all ok"
