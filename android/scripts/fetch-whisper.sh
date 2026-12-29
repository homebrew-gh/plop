#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
WHISPER_TAG="v1.9.6"
WHISPER_DIR="$ANDROID_DIR/third_party/whisper.cpp"
MODEL_DIR="$ANDROID_DIR/app/src/main/assets/models"
MODEL_FILE="$MODEL_DIR/ggml-base.en-q5_1.bin"
MODEL_URL="https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en-q5_1.bin"

SOURCE_ONLY=false
if [[ "${1:-}" == "--source-only" ]]; then
  SOURCE_ONLY=true
fi

mkdir -p "$ANDROID_DIR/third_party" "$MODEL_DIR"

if [[ ! -f "$WHISPER_DIR/CMakeLists.txt" ]]; then
  echo "Cloning whisper.cpp ($WHISPER_TAG)..."
  rm -rf "$WHISPER_DIR"
  git clone --depth 1 --branch "$WHISPER_TAG" https://github.com/ggml-org/whisper.cpp.git "$WHISPER_DIR"
else
  echo "whisper.cpp source already present at $WHISPER_DIR"
fi

if [[ "$SOURCE_ONLY" == "true" ]]; then
  echo "Skipping model download (--source-only)."
  exit 0
fi

if [[ ! -f "$MODEL_FILE" ]]; then
  echo "Downloading ggml-base.en-q5_1.bin..."
  tmp="$MODEL_FILE.tmp"
  rm -f "$tmp"
  curl -fL --retry 3 --output "$tmp" "$MODEL_URL"
  mv "$tmp" "$MODEL_FILE"
else
  echo "Model already present at $MODEL_FILE"
fi

size=$(wc -c < "$MODEL_FILE" | tr -d ' ')
echo "Model size: $size bytes"
if (( size < 40000000 )); then
  echo "ERROR: $MODEL_FILE is smaller than 40 MB ($size bytes)." >&2
  exit 1
fi
echo "Done."
