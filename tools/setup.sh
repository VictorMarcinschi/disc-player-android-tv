#!/usr/bin/env bash
# One-time setup on macOS: JDK 17, Android SDK, Gradle wrapper, Android Studio.
# Usage: tools/setup.sh            (installs Android Studio too)
#        tools/setup.sh --no-studio
set -euo pipefail
cd "$(dirname "$0")/.."

if ! command -v brew >/dev/null; then
  echo "Homebrew is required: https://brew.sh" >&2
  exit 1
fi

echo "==> Installing JDK 17, Gradle and Android command-line tools"
brew install openjdk@17 gradle
brew install --cask android-commandlinetools
command -v adb >/dev/null || brew install --cask android-platform-tools

if [[ "${1:-}" != "--no-studio" ]]; then
  echo "==> Installing Android Studio"
  brew install --cask android-studio || echo "(Android Studio install skipped/failed — not needed for command-line builds)"
fi

JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
ANDROID_HOME="$HOME/Library/Android/sdk"   # same location Android Studio uses
export JAVA_HOME ANDROID_HOME
mkdir -p "$ANDROID_HOME"

SDKMANAGER="$(brew --prefix)/share/android-commandlinetools/cmdline-tools/latest/bin/sdkmanager"
echo "==> Android SDK licences (review and accept with 'y')"
"$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses
echo "==> Installing SDK packages"
# libVLC 3.7.6 requires compileSdk 36. The emulator + Android TV image are for debugging
# without the TV (tools/dev.sh emulator); there's no arm64 Android 10 TV image, 12 is closest.
"$SDKMANAGER" --sdk_root="$ANDROID_HOME" "platforms;android-36" "build-tools;36.0.0" "platform-tools" \
  "emulator" "system-images;android-31;android-tv;arm64-v8a"
[[ -d "$HOME/.android/avd/bdp_tv.avd" ]] || echo no | "$(dirname "$SDKMANAGER")/avdmanager" create avd -n bdp_tv \
  -k "system-images;android-31;android-tv;arm64-v8a" -d tv_1080p
# Room for a few real disc backups (pushed with adb).
sed -i '' 's/^disk.dataPartition.size=.*/disk.dataPartition.size=64G/' "$HOME/.android/avd/bdp_tv.avd/config.ini" 2>/dev/null || true

echo "sdk.dir=$ANDROID_HOME" > local.properties
cat > tools/env.sh <<EOF
export JAVA_HOME="$JAVA_HOME"
export ANDROID_HOME="$ANDROID_HOME"
export PATH="\$JAVA_HOME/bin:\$ANDROID_HOME/platform-tools:\$ANDROID_HOME/emulator:\$PATH"
EOF

echo "==> Generating Gradle wrapper"
[[ -x gradlew ]] || gradle wrapper --gradle-version 8.13 --distribution-type bin

echo "==> First build (downloads libVLC and the Android Gradle plugin; takes a few minutes)"
source tools/env.sh
./gradlew --no-daemon assembleDebug

echo
echo "Done. APK: app/build/outputs/apk/debug/app-debug.apk"
echo "Next: tools/dev.sh connect <TV-IP>   then   tools/dev.sh deploy"
