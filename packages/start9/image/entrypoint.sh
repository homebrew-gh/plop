#!/bin/sh
# Run the Plop server CLI with the data folder on the package volume.
# `plop-run serve` is the daemon; StartOS actions use the same wrapper for
# bootstrap, reclaim, backup, and restore (server stopped).
set -eu
: "${PLOP_DATA:=/data/server}"
mkdir -p "$PLOP_DATA"
chmod 700 "$PLOP_DATA"
export PLOP_DATA
exec /usr/local/bin/plop "$@"
