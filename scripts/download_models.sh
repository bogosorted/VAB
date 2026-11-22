#!/usr/bin/env bash
set -euo pipefail

REPO_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ASSETS_MODELS_DIR="$REPO_DIR/app/src/demoBundled/assets/models"
mkdir -p "$ASSETS_MODELS_DIR"

WHISPER_URL="https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin"
WHISPER_SHA="ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"
WHISPER_TARGET="$ASSETS_MODELS_DIR/whisper-default.bin"

QWEN_URL="https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf"
QWEN_SHA="74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
QWEN_TARGET="$ASSETS_MODELS_DIR/qwen2.5-0.5b-instruct-q4_k_m.gguf"

echo "[1/2] Baixando Whisper PT-BR aprimorado (ggml-small-q5_1.bin, ~181 MB)..."
if [ ! -s "$WHISPER_TARGET" ] || ! echo "$WHISPER_SHA  $WHISPER_TARGET" | sha256sum -c --status -; then
  curl -fSL "$WHISPER_URL" -o "$WHISPER_TARGET.tmp"
  mv "$WHISPER_TARGET.tmp" "$WHISPER_TARGET"
else
  echo "Whisper atualizado ja presente em $WHISPER_TARGET"
fi

echo "[2/2] Baixando Qwen2.5 0.5B Instruct Q4_K_M..."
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
