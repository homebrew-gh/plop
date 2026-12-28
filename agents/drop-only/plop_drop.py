#!/usr/bin/env python3
"""Minimal stdlib-only CLI for isolated `drop_only` agents (e.g., Gemini).

Drop-only tokens carry only `["draft"]` scope and cannot connect to `/mcp` or
read any tags, jobs, or existing drops. This script strictly posts new documents
to POST /api/v1/households/{slug}/drops/agent and optionally streams binary/text
files to POST /api/v1/households/{slug}/drops/{id}/files (up to 64 MiB each).
"""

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
    parser = argparse.ArgumentParser(description="Leave a document on Plop's From Agents shelf (drop_only).")
    parser.add_argument("--title", required=True, help="Document title (<= 200 chars)")
    parser.add_argument("--summary", default="", help="Optional 1-2 line summary")
    parser.add_argument("--visibility", choices=["private", "household"], default="private")
    parser.add_argument("--household", help="Household slug (defaults to PLOP_HOUSEHOLD)")
    parser.add_argument("--file", dest="files", action="append", default=[], help="Local file path to upload (repeatable)")
    parser.add_argument("--stdin-name", help="Read UTF-8 text from stdin and attach inline as this filename")
    args = parser.parse_args()

    base_url = os.environ.get("PLOP_URL", "").strip().rstrip("/")
    token = (os.environ.get("PLOP_DROP_TOKEN") or os.environ.get("PLOP_TOKEN") or "").strip()
    slug = (args.household or os.environ.get("PLOP_HOUSEHOLD", "")).strip()
    if not base_url:
        die("PLOP_URL environment variable is required")
    if not token:
        die("PLOP_DROP_TOKEN (or PLOP_TOKEN) environment variable is required")
    if not slug:
        die("--household or PLOP_HOUSEHOLD environment variable is required")

    paths = [Path(f) for f in args.files]
    for p in paths:
        if not p.is_file():
            die(f"file not found: {p}")

    # Never send source_job_id from a drop_only client.
    body: dict = {
        "title": args.title,
        "summary": args.summary,
        "visibility": args.visibility,
    }
    if args.stdin_name:
        content = sys.stdin.read()
        if not content:
            die("stdin is empty")
        body["files"] = [{"name": args.stdin_name, "content": content}]

    drop_url = f"{base_url}/api/v1/households/{urllib.parse.quote(slug, safe='')}/drops/agent"
    created = post_json(drop_url, token, body)
    drop_id = created.get("id")
    if not drop_id:
        die("server response missing drop id")

    uploaded = [upload_file(base_url, token, slug, drop_id, p) for p in paths]
    all_files = list(created.get("files") or []) + uploaded
    print(json.dumps({
        "id": drop_id,
        "title": created.get("title"),
        "source_agent_mode": created.get("source_agent_mode"),
        "files": all_files,
    }))


if __name__ == "__main__":
    main()
