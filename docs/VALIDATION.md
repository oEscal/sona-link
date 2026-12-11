# Local validation — 2026-12-11

Version 0.1.0; phone and watch package `io.github.oescal.sonydevicecenter`.
Results describe this local working tree, not a published release.

## Automated checks

| Check | Result |
| --- | --- |
| Sony protocol JVM tests | 33 passed |
| Wear shared codec/transition tests | 4 passed |
| Phone controller tests | 16 passed |
| Phone bridge/receipt tests | 4 passed |
| Phone tile presentation tests | 4 passed |
| Native phone UI/gallery renders | 10 passed |
| Watch repository/lifecycle tests | 4 passed |
| Native watch UI/widget renders | 16 passed |
| Release tooling tests | 9 passed |
| Total | **100 tests passed** |
| Phone/watch debug and release lint | Passed |
| Phone/watch debug APKs | Built |
| Phone/watch unsigned release APKs | Built |
| Phone/watch instrumentation APKs | Compiled; not executed |
| Gallery | 13 PNGs, clickable links, alt text and captions checked |
| Widget picker images | Six actual renderer previews bundled as drawable resources |
| Source whitespace | `git diff --check` passed |

Run the full suite with JDK 21, SDK 37.1 and Build Tools 37.0.0:

```sh
./build.sh --console=plain --max-workers=2
python3 tools/update_screenshots.py --check
```

The full build passed; subsequent widget contrast/accessibility edits were checked
with the watch tests, both watch lint variants and both APK variants again.

## What the tests establish

Protocol fixtures cover literal V1/V2 frames, checksums, fragmented/corrupt input,
ACKs, reply matching, model boundaries, XM6 EQ units, ambient preservation,
listening-mode ordering and alternate BGM subtypes, rejected writes and Table 2
host-slot/playback behavior.

Controller/bridge tests cover cold watch requests, confirmed-state capture before
temporary session closure, stale widget preconditions, changed targets, shared
phone/tile/watch contention, denied/revoked access, Bluetooth off, unavailable
headphones, timeouts, unsupported controls and durable duplicate-request handling.
An unfinished receipt returns Unknown and never repeats a mutation.

Watch tests cover saved cache after process recreation, offline mutations without
a queue, refresh after reconnection, uncertain writes without replay, contention,
timeouts, stale snapshot rejection and phone access denial. UI tests exercise
mode actions, ambient preview/Apply, host switches, rooms, disabled controls and
large text. Remote Compose previews cover all six size/area combinations plus
round and squircle containers and offline/pending states.

Native phone captures use Robolectric API 35. Watch control captures use Wear
Compose on API 35 with small/large round configurations. Widget previews use the
actual Glance Wear/Remote Compose preview renderer and its official container
parameters. The Quick Settings gallery image is a **presentation preview using
production tile-state logic**, not Android System UI. See
[gallery provenance](../screenshots/README.md).

Build stack: JDK 21, Gradle 9.9.4, AGP 9.5.3, bundled Kotlin 2.2.10, Compose BOM
2026.12.00, phone Material 3 1.5.0, Wear Compose Material 3 1.7.2, Glance Wear
1.0.0-alpha24, Remote Compose alpha25 and Wear Remote Material3 alpha17.

## APKs and release tooling

Fresh debug builds:

- `app/build/outputs/apk/debug/app-debug.apk` — minimum API 31, target API 37.
- `wear/build/outputs/apk/debug/wear-debug.apk` — minimum API 30, target API 37.

Both APKs have the same application ID, version and debug signing certificate.
The GPL license, third-party notices and Nullpoint license/notice are bundled in
both applications. The watch has no direct Bluetooth permission.

Release tooling tests exercise both APK exports, matching certificate pinning,
a mismatched watch signer, missing watch output, build/signature failures, stale
outputs, file/base64 keystores, temporary-file cleanup and paths containing spaces.
The production release command exports both APKs only after both pass the same
certificate check, with two signing reports and a checksum file covering both.

No maintainer signing environment was configured for this run, so no current
signed release pair was exported. Existing `dist/` artifacts were preserved.
Use [the release instructions](RELEASING.md) to build the current pair with your
existing release certificate. Earlier phone-only signing validation does not
establish a current watch release.

## Device and transport checks still pending

No ADB device was connected. No physical Pixel, watch or headset was tested.
This environment has no `/dev/kvm`; no booted emulator was available.

- Paired Data Layer RPC/background delivery and actual WearableListenerService
  binding/lifecycle remain unverified.
- Wear OS 7 launcher rendering, renderer APK 1.6.1+ behavior, real widget taps,
  foreground-service lifecycle and watch process termination remain unverified.
- Pixel permission dialogs, Bluetooth lifecycle, lock-screen phone tiles,
  disconnecting the controlling Pixel, rotary input, swipe-back and physical
  TalkBack use require device acceptance.
- WH-1000XM6 firmware, audible effects, Bluetooth writes, host connections,
  playback selection and legacy-headset behavior remain hardware-unverified.
- Instrumentation APKs were compiled only. CI configuration was updated locally;
  no remote workflow run or publication was performed.

Record Pixel/watch model and OS versions, renderer version, XM6 firmware,
certificate fingerprints and actual observations using
[the hardware checklist](HARDWARE_TESTING.md). Builds, fixture tests, rendering,
paired transport and headset acceptance are distinct results.
