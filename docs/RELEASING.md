# Building and releasing the phone and watch APKs

## GitHub releases

[Android verification](../.github/workflows/android.yml) runs on branch pushes,
pull requests, merge queues, non-version tags and manual runs. It checks source
files, secrets, the Gradle wrapper, screenshots, release tooling, tests, lint
and builds. Emulator jobs cover Android APIs 31 and 36 and Wear OS APIs 30 and
37, including small and large round watches. Download the reports and debug
builds from the Actions run for troubleshooting.

[Release APKs](../.github/workflows/release.yml) runs the same checks on the
commit behind a `v*` tag before signing. Only the signing job uses the
`release` environment. Only the publication job receives `contents: write`.
The built-in GitHub token publishes the release.

### One-time GitHub configuration

1. In **Settings → Environments**, create `release`. Restrict access to trusted
   releases and reviewers where your GitHub plan permits. Protect `v*` tags
   from unauthorized creation or changes. A tagged commit controls the code
   that runs in the signing job.
2. Keep the existing Android release key and alias after the Sona Link rename.
   Configure the following environment secrets and variable. If environments are unavailable, repository Actions
   settings support the same names. Only grant write access to trusted maintainers.

| Name | Type | Value |
| --- | --- | --- |
| `SONY_RELEASE_KEYSTORE_BASE64` | Secret | Existing signing keystore encoded as a single line of Base64 |
| `SONY_RELEASE_STORE_PASSWORD` | Secret | Keystore password |
| `SONY_RELEASE_KEY_ALIAS` | Secret | Signing key alias |
| `SONY_RELEASE_KEY_PASSWORD` | Optional secret | Key password if different from the store password |
| `SONY_RELEASE_CERT_SHA256` | Variable | SHA-256 of the signing certificate from `keytool`, as described below |

With GitHub CLI authenticated in this repository, the following commands
read the local keystore and prompt for the other values. Skip the key
password command if it matches the store password. Never commit signing material.

```sh
base64 < /absolute/private/path/sona-link.p12 | tr -d '\r\n' | gh secret set SONY_RELEASE_KEYSTORE_BASE64 --env release
gh secret set SONY_RELEASE_STORE_PASSWORD --env release
gh secret set SONY_RELEASE_KEY_ALIAS --env release
gh secret set SONY_RELEASE_KEY_PASSWORD --env release
gh variable set SONY_RELEASE_CERT_SHA256 --env release --body 'REPLACE_WITH_CERTIFICATE_SHA256'
```

### Publish a version

1. In [build.gradle.kts](../build.gradle.kts), set `sonyVersionName` and
   increase `sonyVersionCode` for every update, including prereleases. Both
   APKs share these values. Update [the release notes](RELEASE_NOTES.md),
   including the tagged installation link and source archive name. Run
   `./build.sh`, review the diff, commit and push to `master`.
2. Wait for **Android verification** to pass on that commit. Complete the
   [hardware checks](HARDWARE_TESTING.md) on the devices available to you.
   With a clean checkout of the tested commit, create and validate the tag.

```sh
git tag -a v1.0.0 -m "Sona Link 1.0.0"
python3 tools/prepare_release.py --check-ref refs/tags/v1.0.0
git show --no-patch v1.0.0
```

3. If the checks pass and the commit matches, push just that tag. This
   **publishes a public release automatically** after verification and signing.
   GitHub Actions builds both APKs from the tag. Local files in `dist/` are
   never uploaded.

```sh
git push origin refs/tags/v1.0.0
```

4. Check **Actions → Release APKs**. Approve the signing environment if
   configured. The workflow verifies the tag, package name, device type,
   version and signing certificate. Under **Releases → Assets**, expect both
   APKs, two signing reports, `sona-link-v1.0.0-source.tar.gz` and
   `SHA256SUMS`. The archive contains the tagged source. Download and check
   the published files in a fresh directory.

```sh
gh release view v1.0.0 --web
release_dir=$(mktemp -d)
gh release download v1.0.0 --dir "$release_dir" &&
  (cd "$release_dir" && sha256sum --check --strict SHA256SUMS)
```

Use `v1.0.0-alpha.1`, `v1.0.0-beta.1` or `v1.0.0-rc.1` for prereleases.
The tag must match the shared version name, allowing these suffixes on a plain
version. Prefer including the suffix in the version name for testing updates.

The branch and tag have independent verification runs. If a repository
download fails, retry the failed jobs in the affected run. Keep the tag on
GitHub throughout verification, signing and publication. If the tag disappears,
check `git ls-remote --tags origin refs/tags/v1.0.0` and compare
`git rev-parse 'v1.0.0^{commit}'` with the commit verified in the release log.
If the tag is absent remotely and you intend to resume the release, pushing
the original local tag again starts a new release run. Never force-push it.

For an **existing tag**, you can
also choose **Actions → Release APKs → Run workflow** and
enter the tag. Manual runs default to a draft. Clear the draft option to
publish. A retry can refresh assets on a draft. Published versions are
protected against replacement, so use a new version for corrections.

## Local release builds

### Prerequisites

- JDK 21, Python 3 and Bash; Gradle is downloaded by the checksum-pinned wrapper.
- Android SDK platform `platforms;android-37.1` and Build Tools `build-tools;37.0.0`.
- An existing signing keystore (PKCS#12 `.p12` or JKS) kept outside the repository.
  Keep using the same key for future updates and keep a backup.

```sh
sdkmanager 'platforms;android-37.1' 'build-tools;37.0.0'
export JAVA_HOME=/absolute/path/to/jdk-21
export ANDROID_HOME=/absolute/path/to/android-sdk
```

### Configure signing once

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
  -keystore /absolute/private/path/sona-link.p12 \
  -alias sona-link -keyalg RSA -keysize 4096 -validity 10000
```

Keytool prompts for the password and certificate details. Keep this key and its
password backed up; a different key will not update existing installations.

### Build

From the repository root:

```sh
source /absolute/path/to/sona-link-release.env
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
| `dist/sona-link.apk` | Signed release APK to install or distribute |
| `dist/sona-link-wear.apk` | Signed watch companion APK |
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

### Verification without signing credentials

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
