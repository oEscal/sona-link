#!/usr/bin/env bash
# Full local verification and debug/release builds. Signing is optional here.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
command -v python3 >/dev/null || { echo 'Python 3 is required.' >&2; exit 1; }
python3 -m unittest discover -s "$ROOT/tools/tests" -v
if [[ -z "${ANDROID_HOME:-}" && -n "${ANDROID_SDK_ROOT:-}" ]]; then
  export ANDROID_HOME="$ANDROID_SDK_ROOT"
fi
if [[ -z "${ANDROID_HOME:-}" && ! -f "$ROOT/local.properties" ]]; then
  for candidate in "$HOME/Android/Sdk" "$HOME/Library/Android/sdk" /opt/android-sdk /usr/local/lib/android/sdk; do
    if [[ -d "$candidate/platforms" ]]; then export ANDROID_HOME="$candidate"; break; fi
  done
fi
if [[ -z "${ANDROID_HOME:-}" && ! -f "$ROOT/local.properties" ]]; then
  echo 'Set ANDROID_HOME or create local.properties with sdk.dir=/absolute/path/to/your/sdk.' >&2
  exit 1
fi
"$ROOT/gradlew" --project-dir "$ROOT" --no-daemon \
  :sony-protocol:test :app:testDebugUnitTest :app:lintDebug :app:lintRelease \
  :app:assembleDebugAndroidTest :app:assembleDebug :app:assembleRelease \
  :wear-shared:test :wear:testDebugUnitTest :wear:lintDebug :wear:lintRelease \
  :wear:assembleDebugAndroidTest :wear:assembleDebug :wear:assembleRelease "$@"

# The resource shrinker cannot see Play services' lookup by name. Check the
# actual release artifact, including unsigned local builds.
sdk="${ANDROID_HOME:-}"
if [[ -z "$sdk" ]]; then sdk="$(sed -n 's/^sdk.dir=//p' "$ROOT/local.properties")"; fi
apk="$ROOT/app/build/outputs/apk/release/app-release-unsigned.apk"
if [[ -n "${SONY_RELEASE_STORE_FILE:-}" ]]; then apk="$ROOT/app/build/outputs/apk/release/app-release.apk"; fi
if ! "$sdk/build-tools/37.0.0/aapt2" dump resources "$apk" |
    grep -A2 'array/android_wear_capabilities$' | grep -F '"sony_phone_v1"' >/dev/null; then
  echo 'Phone APK is missing the Wear OS capability sony_phone_v1.' >&2
  exit 1
fi
echo 'Verified phone APK Wear OS capability sony_phone_v1.'

# Glance routes updates by the concrete widget class. R8 merging any two
# classes makes the last update overwrite unrelated widget instances.
if [[ ! -s "$ROOT/wear/build/outputs/mapping/release/mapping.txt" ]]; then
  echo 'Gradle did not produce the release widget mapping.' >&2
  exit 1
fi
for area in Noise Listening Devices; do
  widget="io.github.oescal.sonydevicecenter.wear.${area}Widget"
  grep -Fxq "$widget -> $widget:" "$ROOT/wear/build/outputs/mapping/release/mapping.txt" || {
    echo "Missing distinct Wear widget class $widget in release mapping." >&2
    exit 1
  }
done
echo 'Verified separate Noise, Listening and Devices widget classes.'
