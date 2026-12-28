#!/usr/bin/env python3
"""Download a Plop job attachment using PLOP_URL and PLOP_TOKEN from the environment."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path


def die(msg: str, code: int = 1) -> None:
    print(json.dumps({"error": msg}), file=sys.stderr)
    raise SystemExit(code)


def main() -> None:
    parser = argparse.ArgumentParser(description="Fetch a Plop job attachment.")
    parser.add_argument("download_path", help="Relative path starting with / (from claim_job or get_job_file_url)")
    parser.add_argument("output_file", help="Destination path for the downloaded bytes")
    parser.add_argument("--expect-sha256", help="Optional expected SHA-256 hex digest")
    args = parser.parse_args()

    base_url = os.environ.get("PLOP_URL", "").strip().rstrip("/")
    token = os.environ.get("PLOP_TOKEN", "").strip()
    if not base_url:
        die("PLOP_URL environment variable is required")
    if not token:
        die("PLOP_TOKEN environment variable is required")

    path = args.download_path
    if not path.startswith("/") or path.startswith("//") or "://" in path or "\\" in path:
        die("download_path must be a relative path starting with /")

    url = f"{base_url}{path}"
    req = urllib.request.Request(url, method="GET", headers={"Authorization": f"Bearer {token}"})

    dest = Path(args.output_file)
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_name(f".{dest.name}.part.{os.getpid()}")

    digest = hashlib.sha256()
    total = 0
    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
            if resp.status < 200 or resp.status >= 300:
                die(f"unexpected HTTP status {resp.status}")
            fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(fd, "wb") as out:
                while True:
                    chunk = resp.read(65536)
                    if not chunk:
                        break
                    out.write(chunk)
                    digest.update(chunk)
                    total += len(chunk)
    except urllib.error.HTTPError as err:
        if tmp.exists():
            tmp.unlink(missing_ok=True)
        die(f"HTTP error {err.code}")
    except urllib.error.URLError as err:
        if tmp.exists():
            tmp.unlink(missing_ok=True)
        die(f"network error: {err.reason}")
    except Exception:
        if tmp.exists():
            tmp.unlink(missing_ok=True)
        raise

    got_sha = digest.hexdigest()
    if args.expect_sha256 and got_sha.lower() != args.expect_sha256.strip().lower():
        tmp.unlink(missing_ok=True)
        die("sha256 mismatch")

    os.replace(tmp, dest)
    os.chmod(dest, 0o600)
    print(json.dumps({"path": str(dest), "bytes": total, "sha256": got_sha}))


if __name__ == "__main__":
    main()
