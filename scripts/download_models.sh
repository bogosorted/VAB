#!/usr/bin/env bash
set -euo pipefail

ASSETS_MODELS_DIR="/home/aragao/VAB/app/src/demoBundled/assets/models"
mkdir -p "$ASSETS_MODELS_DIR"

USE_QWEN_1_5B="${USE_QWEN_1_5B:-0}"
for arg in "$@"; do
  if [ "$arg" = "--qwen-1.5b" ]; then
    USE_QWEN_1_5B=1
  fi
done

WHISPER_URL="https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin"
WHISPER_SHA="ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"
WHISPER_TARGET="$ASSETS_MODELS_DIR/whisper-default.bin"

if [ "$USE_QWEN_1_5B" = "1" ]; then
  QWEN_URL="https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf"
  QWEN_SHA="b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897"
  QWEN_LABEL="Qwen3-1.7B Q4_K_M Thinking (~1.03 GiB)"
else
  QWEN_URL="https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf"
  QWEN_SHA="b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897"
  QWEN_LABEL="Qwen3-1.7B Q4_K_M Thinking (~1.03 GiB)"
fi
QWEN_TARGET="$ASSETS_MODELS_DIR/qwen-default.gguf"

echo "[1/2] Baixando Whisper PT-BR aprimorado (ggml-small-q5_1.bin, ~181 MB)..."
if [ ! -s "$WHISPER_TARGET" ] || ! echo "$WHISPER_SHA  $WHISPER_TARGET" | sha256sum -c --status -; then
  curl -fSL "$WHISPER_URL" -o "$WHISPER_TARGET.tmp"
  mv "$WHISPER_TARGET.tmp" "$WHISPER_TARGET"
else
  echo "Whisper atualizado ja presente em $WHISPER_TARGET"
fi

echo "[2/2] Baixando $QWEN_LABEL (qwen-default.gguf)..."
if [ ! -s "$QWEN_TARGET" ] || ! echo "$QWEN_SHA  $QWEN_TARGET" | sha256sum -c --status -; then
  curl -fSL "$QWEN_URL" -o "$QWEN_TARGET.tmp"
  mv "$QWEN_TARGET.tmp" "$QWEN_TARGET"
else
  echo "Qwen atualizado ja presente em $QWEN_TARGET"
fi

ls -lh "$ASSETS_MODELS_DIR"

echo "Verificando integridade criptografica SHA-256 contra os repositorios oficiais..."
echo "$QWEN_SHA  $QWEN_TARGET" | sha256sum -c -
echo "$WHISPER_SHA  $WHISPER_TARGET" | sha256sum -c -

echo "Modelos verificados e prontos para empacotar no APK demoBundled!"
