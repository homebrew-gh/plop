#!/usr/bin/env python3
"""Attach a paystub PDF or image to a FiatLife paycheck draft using FIATLIFE_URL and FIATLIFE_TOKEN."""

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

MAX_PAYSTUB_BYTES = 10 * 1024 * 1024


def die(msg: str, code: int = 1) -> None:
    print(json.dumps({"error": msg}), file=sys.stderr)
    raise SystemExit(code)


def with_name(path: str, name: str | None) -> str:
    if not name:
        return path
    parsed = urllib.parse.urlsplit(path)
    qs = urllib.parse.parse_qs(parsed.query, keep_blank_values=True)
    qs["name"] = [name]
    new_query = urllib.parse.urlencode(qs, doseq=True)
    return urllib.parse.urlunsplit(("", "", parsed.path, new_query, ""))


def main() -> None:
    parser = argparse.ArgumentParser(description="Attach a paystub file to a FiatLife draft.")
    parser.add_argument("attach_path", help="Relative attach_paystub.path returned by submit_paycheck")
    parser.add_argument("file_path", help="Local PDF or image file path")
    parser.add_argument("--name", help="Optional original filename override")
    args = parser.parse_args()

    base_url = os.environ.get("FIATLIFE_URL", "").strip().rstrip("/")
    token = os.environ.get("FIATLIFE_TOKEN", "").strip()
    if not base_url:
        die("FIATLIFE_URL environment variable is required")
    if not token:
        die("FIATLIFE_TOKEN environment variable is required")

    raw_path = args.attach_path
    if not raw_path.startswith("/") or raw_path.startswith("//") or "://" in raw_path or "\\" in raw_path:
        die("attach_path must be a relative path starting with /")

    src = Path(args.file_path)
    if not src.is_file():
        die(f"file not found: {src}")
    size = src.stat().st_size
    if size == 0:
        die("paystub file is empty")
    if size > MAX_PAYSTUB_BYTES:
        die("paystub file exceeds FiatLife 10 MiB limit")

    path = with_name(raw_path, args.name)
    url = f"{base_url}{path}"
    mime = mimetypes.guess_type(args.name or src.name)[0] or "application/octet-stream"
    data = src.read_bytes()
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
        with urllib.request.urlopen(req, timeout=120) as resp:
            print(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as err:
        die(f"HTTP error {err.code} attaching paystub")
    except urllib.error.URLError as err:
        die(f"network error: {err.reason}")


if __name__ == "__main__":
    main()
