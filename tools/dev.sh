#!/usr/bin/env bash
# Build / deploy / debug helper for the Sony Bravia.
#   tools/dev.sh connect 192.168.1.50     adb over the network (remembers the IP)
#   tools/dev.sh deploy                   build + install + launch
#   tools/dev.sh build | install | launch | stop
#   tools/dev.sh logs [lines]             app + libVLC log since the last launch
#   tools/dev.sh screenshot               saves tools/queue/screen.png
#   tools/dev.sh key DPAD_DOWN [...]      press remote keys (only while the app is in front; BDP_FORCE_KEYS=1 overrides)
#   tools/dev.sh focus                    which window and which card/view has focus
#   tools/dev.sh ui                       texts on screen (reads the UI without a screenshot)
#   tools/dev.sh layers                   what the compositor is showing (video vs app window)
#   tools/dev.sh ls /storage              list a folder on the TV
#   tools/dev.sh info                     TV build + display modes
#   tools/dev.sh emulator                 boot the Android TV emulator (then use BDP_SERIAL=emulator-5554)
set -uo pipefail
cd "$(dirname "$0")/.."
[[ -f tools/env.sh ]] && source tools/env.sh
mkdir -p tools/queue

PKG=dev.discplayer
# BDP_SERIAL=emulator-5554 targets the emulator instead of the TV.
SERIAL="${BDP_SERIAL:-$(cat .tv-ip 2>/dev/null || true)}"
adbs() { if [[ -n "$SERIAL" ]]; then adb -s "$SERIAL" "$@"; else adb "$@"; fi; }
focused_window() { adbs shell dumpsys window | grep -m1 mCurrentFocus | sed 's/.* u0 //; s/}$//'; }
app_in_front() { focused_window | grep -q "^$PKG/"; }
# Start the app; after an install the TV's launcher (Projectivy) can take over a moment later, so check and retry.
start_app() {
  for _ in 1 2 3; do
    adbs shell am start -n "$PKG/.ui.MainActivity" >/dev/null
    sleep 5
    app_in_front && { echo "in front: $(focused_window)"; return 0; }
  done
  echo "app not in front: $(focused_window)" >&2; return 1
}
ui_dump() { adbs shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adbs shell cat /sdcard/ui.xml; }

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
    start_app ;;
  stop) adbs shell am force-stop "$PKG" ;;
  deploy)
    ./gradlew assembleDebug || exit 1
    adb connect "$SERIAL" >/dev/null 2>&1
    adbs install -r -g app/build/outputs/apk/debug/app-debug.apk || exit 1
    adbs shell am force-stop "$PKG"
    adbs logcat -c
    start_app ;;
  logs)
    n="${1:-400}"
    adbs logcat -d -v time | grep -E "BDP|VLC|libvlc|AndroidRuntime|FATAL|DEBUG  |$PKG|MediaCodec|ACodec" | grep -v "MediaCodecInfo.getCapabilitiesForType" | tail -n "$n" ;;
  screenshot)
    adbs exec-out screencap -p > tools/queue/screen.png && echo "saved tools/queue/screen.png" ;;
  key)
    # The TV is shared: a key sent while another app is in front acts on that app (an OK once opened YouTube).
    for k in "$@"; do
      if [[ "${BDP_FORCE_KEYS:-}" != 1 ]] && ! app_in_front; then
        echo "refused $k: app not in front ($(focused_window))" >&2; exit 3
      fi
      adbs shell input keyevent "KEYCODE_$k"; sleep 0.4
    done ;;
  focus)
    echo "window: $(focused_window)"
    ui_dump | grep -o '<node [^>]*focused="true"[^>]*>' | tail -1 \
      | sed -E 's/.*text="([^"]*)".*resource-id="([^"]*)".*content-desc="([^"]*)".*/view: \2 text="\1" desc="\3"/' ;;
  ui)
    ui_dump | grep -oE '(text|content-desc)="[^"]+"' | sed -E 's/^[a-z-]+="(.*)"$/\1/' | awk '!seen[$0]++' ;;
  layers)
    # Only "SurfaceView" listed means the app window isn't composited (seen with views that move into place).
    adbs shell dumpsys SurfaceFlinger | sed -n '/Display 0 HWC layers/,/^$/p' | grep -E '^ [A-Za-z]' ;;
  ls) adbs shell ls -la "${1:-/storage}" ;;
  emulator)
    # Play Protect blocks sideloading this targetSdk-29 app on Google TV images; turn that off on the emulator.
    (emulator -avd bdp_tv -no-snapshot-save -no-audio -gpu host >/dev/null 2>&1 &)
    adb -s emulator-5554 wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done'
    adb -s emulator-5554 shell settings put global verifier_verify_adb_installs 0
    adb -s emulator-5554 shell settings put global package_verifier_enable 0
    echo "Emulator ready. Use: BDP_SERIAL=emulator-5554 tools/dev.sh deploy" ;;
  info)
    adbs shell getprop ro.product.model; adbs shell getprop ro.build.version.release
    adbs shell getprop ro.build.fingerprint
    adbs shell dumpsys display | grep -E "mode|DisplayDeviceInfo|hdr" | head -40 ;;
  *) sed -n '2,17p' "$0" ;;
esac
