#!/usr/bin/env bash
set -euo pipefail

export ANDROID_SDK_ROOT="/home/aragao/Android/Sdk"
export ANDROID_HOME="/home/aragao/Android/Sdk"
export QT_QPA_PLATFORM="xcb"
export QT_AUTO_SCREEN_SCALE_FACTOR="0"

EMULATOR="$ANDROID_SDK_ROOT/emulator/emulator"
AVD_NAME="VAB_A54_VM"
AVD_DIR="$HOME/.android/avd/${AVD_NAME}.avd"
CFG="$AVD_DIR/config.ini"
USER_INI="$AVD_DIR/emulator-user.ini"

# Encerra instância anterior travada se existir
pkill -9 -x qemu-system-x86_64 2>/dev/null || true

# Configura janela normal com barra de título do KDE (arrastável e com botão X), GPU, microfone e 4 núcleos
if [ -f "$CFG" ]; then
  sed -i '/^hw\.audioInput=/d;/^hw\.audioOutput=/d;/^hw\.keyboard=/d;/^hw\.ramSize=/d;/^hw\.cpu\.ncore=/d;/^disk\.dataPartition\.size=/d;/^showDeviceFrame=/d;/^skin\.path=/d;/^skin\.name=/d;/^skin\.dynamic=/d;/^hw\.gpu\.enabled=/d;/^hw\.gpu\.mode=/d' "$CFG"
  cat >> "$CFG" <<EOF
hw.audioInput=yes
hw.audioOutput=yes
hw.keyboard=yes
hw.ramSize=4096
hw.cpu.ncore=4
disk.dataPartition.size=8192M
hw.gpu.enabled=yes
hw.gpu.mode=auto
showDeviceFrame=no
skin.dynamic=yes
skin.name=1080x2400
skin.path=_no_skin
EOF
fi

# Calcula centro exato do monitor PRINCIPAL (corrige offset Y em dual-monitor vertical+horizontal)
MON_GEOM=$(xrandr --current 2>/dev/null | awk '/ connected primary/{for(i=1;i<=NF;i++) if($i ~ /^[0-9]+x[0-9]+\+[0-9]+\+[0-9]+$/){print $i; exit}}')
if [ -z "$MON_GEOM" ]; then
  MON_GEOM=$(xrandr --current 2>/dev/null | awk '/ connected/{for(i=1;i<=NF;i++) if($i ~ /^[0-9]+x[0-9]+\+[0-9]+\+[0-9]+$/){print $i; exit}}')
fi

MON_W=1920; MON_H=1080; MON_X=0; MON_Y=0
if [[ "$MON_GEOM" =~ ^([0-9]+)x([0-9]+)\+([0-9]+)\+([0-9]+)$ ]]; then
  MON_W="${BASH_REMATCH[1]}"
  MON_H="${BASH_REMATCH[2]}"
  MON_X="${BASH_REMATCH[3]}"
  MON_Y="${BASH_REMATCH[4]}"
fi

TARGET_H=$(( MON_H * 72 / 100 ))
SCALE=$(awk -v th="$TARGET_H" 'BEGIN { s = th / 2400.0; if (s < 0.25) s = 0.25; if (s > 0.60) s = 0.60; printf "%.3f", s }')
WIN_W=$(awk -v s="$SCALE" 'BEGIN { printf "%d", 1080 * s + 52 }')
WIN_H=$(awk -v s="$SCALE" 'BEGIN { printf "%d", 2400 * s + 40 }')
POS_X=$(( MON_X + (MON_W - WIN_W) / 2 ))
POS_Y=$(( MON_Y + (MON_H - WIN_H) / 2 ))
[ "$POS_Y" -lt $(( MON_Y + 48 )) ] && POS_Y=$(( MON_Y + 48 ))

cat > "$USER_INI" <<EOF
window.x = $POS_X
window.y = $POS_Y
window.scale = $SCALE
posture = 0
EOF

# Garante instalação/atualização automática do VAB + modelos assim que a VM concluir o boot
if [ -f "/home/aragao/VAB/scripts/install_vab_on_vm.sh" ]; then
  ( bash /home/aragao/VAB/scripts/install_vab_on_vm.sh >/tmp/vab_vm_install.log 2>&1 ) &
fi

echo "🚀 Iniciando VM Android ($AVD_NAME) centralizada em ${POS_X},${POS_Y} (escala ${SCALE})..."
exec "$EMULATOR" -avd "$AVD_NAME" \
  -gpu auto \
  -cores 4 \
  -memory 4096 \
  -no-skin \
  -no-boot-anim \
  -no-snapshot-load
