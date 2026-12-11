# Building the final APK

The workflow follows CP Companion's `build.sh` and `tools/build_release.sh`:
verify the project, build the APK, and check its signer against a known SHA-256
certificate fingerprint before placing it in `dist/`.

## Prerequisites

- JDK 21, Python 3 and Bash; Gradle is downloaded by the checksum-pinned wrapper.
- Android SDK platform `platforms;android-37.1` and Build Tools `build-tools;37.0.0`.
- An existing signing keystore (PKCS#12 `.p12` or JKS) kept outside the repository.
  Keep using the same key for future updates and keep a backup.

```sh
sdkmanager 'platforms;android-37.1' 'build-tools;37.0.0'
export JAVA_HOME=/absolute/path/to/jdk-21
export ANDROID_HOME=/absolute/path/to/android-sdk
```

## Configure signing once

Copy [tools/release.env.example](../tools/release.env.example) outside the
repository, fill it in, and restrict it to your user (`chmod 600`). The release
tool reads exported environment variables; it does not automatically source files.
The example is Bash syntax, so quote passwords containing shell characters.

To inspect an existing keystore's alias and certificate fingerprint:

```sh
keytool -list -v -storetype PKCS12 -keystore /absolute/path/to/key.p12
```

For JKS, use `-storetype JKS` instead. Enter the password at the prompt. Set
`SONY_RELEASE_CERT_SHA256` to the certificate's **SHA256** fingerprint, with or
without colons. `SONY_RELEASE_KEY_PASSWORD` is optional and defaults to the store
password. The script never creates a key or falls back to the debug key.

If this is your first release and you do not have a signing key, create one
yourself outside the repository, then inspect it with the command above:

```sh
keytool -genkeypair -v -storetype PKCS12 \
  -keystore /absolute/private/path/sony-device-center.p12 \
  -alias sony-device-center -keyalg RSA -keysize 4096 -validity 10000
```

Keytool prompts for the password and certificate details. Keep this key and its
password backed up; a different key will not update existing installations.

## Build

From the repository root:

```sh
source /absolute/path/to/sony-release.env
./tools/build_release.sh
```

The release command runs the Python build-tool checks, protocol and app unit/UI
tests, debug and release lint, and debug, release and instrumentation APK builds.
It then runs `apksigner verify` and checks that there is exactly one signer with
the expected certificate fingerprint. Any failed check stops the export.
Additional Gradle options can be appended, for example `--offline`.

Successful output:

| File | Purpose |
| --- | --- |
| `dist/sony-device-center.apk` | Signed release APK to install or distribute |
| `dist/sony-device-center-wear.apk` | Signed watch companion APK |
| `dist/SIGNING_CERTIFICATE.txt` | Verified APK signature and certificate report |
| `dist/WEAR_SIGNING_CERTIFICATE.txt` | Verified watch signature, checked against the same certificate |
| `dist/SHA256SUMS` | APK checksum; check with `cd dist && sha256sum -c SHA256SUMS` |

These five outputs are cleared when a configured build starts, so a failed
build cannot leave an older APK presented as its result. Other files in `dist/`
are preserved. No publication, Git tag, commit, or device installation is performed.
An APK signed with your release key cannot update an installation signed with
the debug key; uninstall that debug installation first (this removes app data).

For CI, `SONY_RELEASE_KEYSTORE_BASE64` can replace `SONY_RELEASE_STORE_FILE`.
Provide a single-line base64 string as a secret, never both inputs. Its temporary
decoded file is deleted when the script exits. This repository's regular CI uses
unsigned release builds and does not require signing secrets.

## Verification without signing credentials

```sh
./build.sh
```

With all signing variables unset, this runs the same checks and builds
`app/build/outputs/apk/debug/app-debug.apk` and
`app/build/outputs/apk/release/app-release-unsigned.apk`. The unsigned release APK
is not installable. No final APK is exported to `dist/` by this command.
Partially configured signing is rejected to avoid accidentally building with a
different identity. Run the signed release command once credentials are ready.

If caches must stay inside writable directories, export `GRADLE_USER_HOME` and
`ANDROID_USER_HOME` before either command. Use JDK 21 for Robolectric tests.
Both applications share version metadata in the root `build.gradle.kts`;
increase `sonyVersionCode` before distributing an update. Both release APKs must
pass signer verification against the same expected certificate before either is
exported. Their application IDs match for Data Layer communication.
The watch debug/unsigned release APKs are under `wear/build/outputs/apk/`.

Build and signature verification do not establish headset compatibility. Follow
[hardware acceptance](HARDWARE_TESTING.md) separately before a public release.
