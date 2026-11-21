#!/usr/bin/env bash
set -euo pipefail

ADB="/home/aragao/Android/Sdk/platform-tools/adb"
APK="/home/aragao/VAB/app/build/outputs/apk/devSlim/debug/app-devSlim-debug.apk"
WHISPER_SRC="/home/aragao/VAB/app/src/demoBundled/assets/models/whisper-default.bin"
QWEN_SRC="/home/aragao/VAB/app/src/demoBundled/assets/models/qwen-default.gguf"
[ -f "$QWEN_SRC" ] && [ "$(stat -c%s "$QWEN_SRC" 2>/dev/null || echo 0)" -gt 900000000 ] || QWEN_SRC="/tmp/bench-models/Qwen3-1.7B-Q4_K_M.gguf"

echo "⏳ Aguardando Android VM responder no ADB..."
"$ADB" wait-for-device
until [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do
  sleep 1
done

echo "📦 Instalando VAB ($APK)..."
"$ADB" install -r "$APK"

echo "🔓 Concedendo permissões de microfone, notificações e bolha flutuante..."
"$ADB" shell pm grant com.aragao.vab android.permission.RECORD_AUDIO 2>/dev/null || true
"$ADB" shell pm grant com.aragao.vab android.permission.POST_NOTIFICATIONS 2>/dev/null || true
"$ADB" shell appops set com.aragao.vab SYSTEM_ALERT_WINDOW allow 2>/dev/null || true

MODEL_DIR="/sdcard/Android/data/com.aragao.vab/files/models"
"$ADB" shell mkdir -p "$MODEL_DIR"

if [ -f "$QWEN_SRC" ]; then
  LOCAL_SZ=$(stat -c%s "$QWEN_SRC")
  REMOTE_SZ=$("$ADB" shell stat -c%s "$MODEL_DIR/qwen3-1.7b-q4_k_m.gguf" 2>/dev/null | tr -d '\r' || echo 0)
  "$ADB" shell rm -f "$MODEL_DIR/qwen-1.5b-q4_k_m.gguf" "$MODEL_DIR/qwen-default.gguf" "$MODEL_DIR/whisper-small-q8_0.bin" 2>/dev/null || true
  if [ "$REMOTE_SZ" != "$LOCAL_SZ" ]; then
    echo "🧠 Enviando Qwen3 1.7B para a VM..."
    "$ADB" push "$QWEN_SRC" "$MODEL_DIR/qwen3-1.7b-q4_k_m.gguf"
  else
    echo "✅ Qwen3 1.7B já presente na VM."
  fi
fi

echo "🚀 Abrindo VAB na VM..."
"$ADB" shell am start -n com.aragao.vab/.MainActivity >/dev/null 2>&1 || "$ADB" shell monkey -p com.aragao.vab -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
echo "✅ Tudo pronto na Android VM!"
