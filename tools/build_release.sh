#!/usr/bin/env bash
# Use an existing maintainer key. Never generate a release key or use the debug key.
set -euo pipefail
umask 077
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ "${1:-}" == --help ]]; then
  cat <<'HELP'
Usage: tools/build_release.sh [Gradle options]

Runs tests, lint and APK builds; verifies the release signer; writes:
  dist/sony-device-center.apk
  dist/sony-device-center-wear.apk
  dist/SIGNING_CERTIFICATE.txt
  dist/WEAR_SIGNING_CERTIFICATE.txt
  dist/SHA256SUMS

Required environment: SONY_RELEASE_STORE_FILE (or SONY_RELEASE_KEYSTORE_BASE64),
SONY_RELEASE_STORE_PASSWORD, SONY_RELEASE_KEY_ALIAS, SONY_RELEASE_CERT_SHA256.
SONY_RELEASE_KEY_PASSWORD defaults to the store password. Set ANDROID_HOME to an
SDK with Build Tools 37.0.0. See docs/RELEASING.md for setup.
HELP
  exit 0
fi
command -v python3 >/dev/null || { echo 'Python 3 is required.' >&2; exit 1; }
for variable in SONY_RELEASE_STORE_PASSWORD SONY_RELEASE_KEY_ALIAS SONY_RELEASE_CERT_SHA256; do
  [[ -n "${!variable:-}" ]] || { echo "Missing $variable. See docs/RELEASING.md." >&2; exit 1; }
done
python3 "$ROOT/tools/verify_signer.py" --check-fingerprint
export SONY_RELEASE_KEY_PASSWORD="${SONY_RELEASE_KEY_PASSWORD:-$SONY_RELEASE_STORE_PASSWORD}"
RELEASE_TEMP="$(mktemp -d)"
trap 'rm -rf "$RELEASE_TEMP"' EXIT
if [[ -n "${SONY_RELEASE_KEYSTORE_BASE64:-}" ]]; then
  [[ -z "${SONY_RELEASE_STORE_FILE:-}" ]] || { echo 'Choose either a keystore file or base64 input.' >&2; exit 1; }
  export SONY_RELEASE_STORE_FILE="$RELEASE_TEMP/release.keystore"
  python3 - <<'PY'
import base64
import os
from pathlib import Path
import sys

try:
    data = base64.b64decode(os.environ["SONY_RELEASE_KEYSTORE_BASE64"], validate=True)
    if not data:
        raise ValueError("empty keystore")
    Path(os.environ["SONY_RELEASE_STORE_FILE"]).write_bytes(data)
except ValueError:
    sys.exit("SONY_RELEASE_KEYSTORE_BASE64 must contain a valid base64-encoded keystore.")
PY
  unset SONY_RELEASE_KEYSTORE_BASE64
fi
[[ -f "${SONY_RELEASE_STORE_FILE:-}" ]] || { echo 'Set SONY_RELEASE_STORE_FILE or SONY_RELEASE_KEYSTORE_BASE64.' >&2; exit 1; }
# Resolve relative keystore paths against the caller's directory before Gradle runs.
export SONY_RELEASE_STORE_FILE="$(python3 -c 'import os; print(os.path.abspath(os.environ["SONY_RELEASE_STORE_FILE"]))')"
SDK_PATH="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$SDK_PATH" ]] || { echo 'Set ANDROID_HOME to the Android SDK for signer verification.' >&2; exit 1; }
APKSIGNER="$SDK_PATH/build-tools/37.0.0/apksigner"
[[ -x "$APKSIGNER" ]] || { echo 'Install Android Build Tools 37.0.0 in ANDROID_HOME.' >&2; exit 1; }

# Only replace this tool's outputs, preserving other files in dist/.
mkdir -p "$ROOT/dist"
rm -f "$ROOT/dist/sony-device-center.apk" "$ROOT/dist/sony-device-center-wear.apk" \
  "$ROOT/dist/SIGNING_CERTIFICATE.txt" "$ROOT/dist/WEAR_SIGNING_CERTIFICATE.txt" "$ROOT/dist/SHA256SUMS"
APK="$ROOT/app/build/outputs/apk/release/app-release.apk"
WEAR_APK="$ROOT/wear/build/outputs/apk/release/wear-release.apk"
rm -f "$APK" "$APK.idsig" "$WEAR_APK" "$WEAR_APK.idsig"
"$ROOT/build.sh" "$@"
[[ -f "$APK" ]] || { echo 'Build did not produce a signed release APK.' >&2; exit 1; }
[[ -f "$WEAR_APK" ]] || { echo 'Build did not produce a signed watch release APK.' >&2; exit 1; }
"$APKSIGNER" verify --verbose --print-certs "$APK" > "$RELEASE_TEMP/SIGNING_CERTIFICATE.txt"
python3 "$ROOT/tools/verify_signer.py" "$RELEASE_TEMP/SIGNING_CERTIFICATE.txt"
"$APKSIGNER" verify --verbose --print-certs "$WEAR_APK" > "$RELEASE_TEMP/WEAR_SIGNING_CERTIFICATE.txt"
python3 "$ROOT/tools/verify_signer.py" "$RELEASE_TEMP/WEAR_SIGNING_CERTIFICATE.txt"
cp "$APK" "$RELEASE_TEMP/sony-device-center.apk"
cp "$WEAR_APK" "$RELEASE_TEMP/sony-device-center-wear.apk"
python3 - "$RELEASE_TEMP" <<'PY'
import hashlib
from pathlib import Path
import sys

directory = Path(sys.argv[1])
names = ("sony-device-center.apk", "sony-device-center-wear.apk")
(directory / "SHA256SUMS").write_text("".join(
    f"{hashlib.sha256((directory / name).read_bytes()).hexdigest()}  {name}\n" for name in names))
PY
mv "$RELEASE_TEMP/sony-device-center.apk" "$RELEASE_TEMP/sony-device-center-wear.apk" \
  "$RELEASE_TEMP/SIGNING_CERTIFICATE.txt" "$RELEASE_TEMP/WEAR_SIGNING_CERTIFICATE.txt" "$RELEASE_TEMP/SHA256SUMS" "$ROOT/dist/"
echo 'Phone and watch APKs verified against the same SONY_RELEASE_CERT_SHA256 in dist/.'
