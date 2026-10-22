#!/usr/bin/env bash
# Build / deploy / debug helper for the Sony Bravia.
#   tools/dev.sh connect 192.168.1.50     adb over the network (remembers the IP)
#   tools/dev.sh deploy                   build + install + launch
#   tools/dev.sh build | install | launch | stop
#   tools/dev.sh logs [lines]             app + libVLC log since the last launch
#   tools/dev.sh screenshot               saves tools/queue/screen.png
#   tools/dev.sh key DPAD_DOWN [...]      press remote keys
#   tools/dev.sh ls /storage              list a folder on the TV
#   tools/dev.sh info                     TV build + display modes
set -uo pipefail
cd "$(dirname "$0")/.."
[[ -f tools/env.sh ]] && source tools/env.sh
mkdir -p tools/queue

PKG=dev.discplayer
SERIAL="$(cat .tv-ip 2>/dev/null || true)"
adbs() { if [[ -n "$SERIAL" ]]; then adb -s "$SERIAL" "$@"; else adb "$@"; fi; }

cmd="${1:-help}"; shift || true
case "$cmd" in
  connect)
    ip="${1:?TV IP address}"; [[ "$ip" == *:* ]] || ip="$ip:5555"
    echo "$ip" > .tv-ip
    adb connect "$ip"
    echo "If the TV shows 'Allow USB debugging?', tick 'Always allow' and choose OK, then run connect again."
    adb devices -l ;;
  devices) adb devices -l ;;
  build) ./gradlew assembleDebug ;;
  install) adb connect "$SERIAL" >/dev/null 2>&1; adbs install -r -g app/build/outputs/apk/debug/app-debug.apk ;;
  launch)
    adbs logcat -c
    adbs shell am start -n "$PKG/.ui.MainActivity" ;;
  stop) adbs shell am force-stop "$PKG" ;;
  deploy)
    ./gradlew assembleDebug || exit 1
    adb connect "$SERIAL" >/dev/null 2>&1
    adbs install -r -g app/build/outputs/apk/debug/app-debug.apk || exit 1
    adbs shell am force-stop "$PKG"
    adbs logcat -c
    adbs shell am start -n "$PKG/.ui.MainActivity" ;;
  logs)
    n="${1:-400}"
    adbs logcat -d -v time | grep -E "BDP|VLC|libvlc|AndroidRuntime|FATAL|DEBUG  |$PKG|MediaCodec|ACodec" | tail -n "$n" ;;
  screenshot)
    adbs exec-out screencap -p > tools/queue/screen.png && echo "saved tools/queue/screen.png" ;;
  key)
    for k in "$@"; do adbs shell input keyevent "KEYCODE_$k"; sleep 0.4; done ;;
  ls) adbs shell ls -la "${1:-/storage}" ;;
  info)
    adbs shell getprop ro.product.model; adbs shell getprop ro.build.version.release
    adbs shell getprop ro.build.fingerprint
    adbs shell dumpsys display | grep -E "mode|DisplayDeviceInfo|hdr" | head -40 ;;
  *) sed -n '2,12p' "$0" ;;
esac
