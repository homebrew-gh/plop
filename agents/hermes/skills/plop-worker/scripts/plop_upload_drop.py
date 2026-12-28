#!/usr/bin/env python3
"""Create a Plop drop and upload one or more binary/text files (up to 64 MiB each)."""

from __future__ import annotations

import argparse
import json
import mimetypes
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

MAX_FILE_BYTES = 64 * 1024 * 1024


def die(msg: str, code: int = 1) -> None:
    print(json.dumps({"error": msg}), file=sys.stderr)
    raise SystemExit(code)


def post_json(url: str, token: str, payload: dict) -> dict:
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=data,
        method="POST",
        headers={
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as err:
        die(f"HTTP error {err.code} creating drop")
    except urllib.error.URLError as err:
        die(f"network error: {err.reason}")


def upload_file(base_url: str, token: str, slug: str, drop_id: str, file_path: Path) -> dict:
    size = file_path.stat().st_size
    if size == 0:
        die(f"file is empty: {file_path.name}")
    if size > MAX_FILE_BYTES:
        die(f"file exceeds 64 MiB limit: {file_path.name}")

    mime = mimetypes.guess_type(file_path.name)[0] or "application/octet-stream"
    if file_path.suffix.lower() in {".md", ".markdown"}:
        mime = "text/markdown"
    elif file_path.suffix.lower() == ".csv":
        mime = "text/csv"

    query = urllib.parse.urlencode({"name": file_path.name, "mime": mime})
    url = f"{base_url}/api/v1/households/{urllib.parse.quote(slug, safe='')}/drops/{urllib.parse.quote(drop_id, safe='')}/files?{query}"
    data = file_path.read_bytes()
    req = urllib.request.Request(
        url,
        data=data,
        method="POST",
        headers={
            "Authorization": f"Bearer {token}",
            "Content-Type": mime,
            "Content-Length": str(len(data)),
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=180) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as err:
        die(f"HTTP error {err.code} uploading {file_path.name}")
    except urllib.error.URLError as err:
        die(f"network error uploading {file_path.name}: {err.reason}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Create a Plop drop and upload files.")
    parser.add_argument("--title", required=True, help="Drop title (<= 200 chars)")
    parser.add_argument("--summary", default="", help="Optional short summary")
    parser.add_argument("--visibility", choices=["private", "household"], default="private")
    parser.add_argument("--source-job-id", help="Optional triggering Plop job UUID (worker tokens only)")
    parser.add_argument("--household", help="Household slug (defaults to PLOP_HOUSEHOLD)")
    parser.add_argument("--file", dest="files", action="append", required=True, help="File path to upload (repeatable)")
    args = parser.parse_args()

    base_url = os.environ.get("PLOP_URL", "").strip().rstrip("/")
    token = os.environ.get("PLOP_TOKEN", "").strip()
    slug = (args.household or os.environ.get("PLOP_HOUSEHOLD", "")).strip()
    if not base_url:
        die("PLOP_URL environment variable is required")
    if not token:
        die("PLOP_TOKEN environment variable is required")
    if not slug:
        die("--household or PLOP_HOUSEHOLD environment variable is required")

    paths = [Path(f) for f in args.files]
    for p in paths:
        if not p.is_file():
            die(f"file not found: {p}")

    body: dict = {
        "title": args.title,
        "summary": args.summary,
        "visibility": args.visibility,
    }
    if args.source_job_id:
        body["source_job_id"] = args.source_job_id

    drop_url = f"{base_url}/api/v1/households/{urllib.parse.quote(slug, safe='')}/drops/agent"
    created = post_json(drop_url, token, body)
    drop_id = created.get("id")
    if not drop_id:
        die("server response missing drop id")

    uploaded = [upload_file(base_url, token, slug, drop_id, p) for p in paths]
    print(json.dumps({"id": drop_id, "title": created.get("title"), "files": uploaded}))


if __name__ == "__main__":
    main()
