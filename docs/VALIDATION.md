# Local validation — 2026-12-11

Version 0.1.0, package `io.github.oescal.sonydevicecenter`. These results describe
the implementation in this working tree, not a published release.

## Passed

| Check | Result |
| --- | --- |
| Kotlin protocol tests | 33 passed |
| Controller tests | 11 passed |
| Tile state tests | 4 passed |
| Native Robolectric UI tests, Android API 35 | 9 passed |
| Release tooling tests | 9 passed |
| Android lint, debug and release | No issues found |
| Debug application APK | Built successfully |
| Unsigned release application APK | Built successfully |
| Instrumentation test APK | Compiled successfully |
| APK signature | Verified, APK Signature Scheme v2, debug signer |
| APK manifest | Minimum API 31, target API 37 |
| Bundled notices | GPL license, upstream notices and Nullpoint license/notice included as assets |
| Source whitespace | `git diff --check` passed |
| Release signing and export | Passed end to end using a disposable test key |

The protocol tests include literal packet assertions, V1 safety, XM6 EQ units,
listening-mode ordering/readback, alternate BGM/EQ subtypes, wind preservation,
rejected writes, notification handling and advertised auto-power-off options.
Controller tests cover access denial/revocation, Bluetooth off, unavailable or
unpaired devices, shared app/tile ownership, cache updates and reconnects without
replaying edits. The four tiles toggle ANC/Ambient off to Off and listening
effects off to Standard, preserve the ambient level/room, and keep each pair
mutually exclusive. Cold actions read actual modes before choosing the target.

Table 2 fixtures cover handshake gating, literal peripheral commands, classic
list fallback, both multipoint slots, the playback-right slot, connection and
playback selection, delayed/in-progress changes, rejected/unconfirmed writes,
notifications, truncated lists and reply matching by table/address/action.

The UI tests render sample state in light/dark themes, phone/expanded layouts,
large text, pending controls, EQ editing/locking, the dark-theme Disconnect button,
connected-host controls and all four tile-add actions. Screenshots in
`app/build/ui-previews/` were visually inspected. These are native test renders,
not screenshots from connected headphones.

Build environment: Linux, Temurin JDK 21, Gradle 9.9.4, AGP 9.5.3, bundled Kotlin
2.2.10, Compose BOM 2026.12.00, Material 3 1.5.0, compile SDK 37.1. Android lint
reports are generated at `app/build/reports/lint-results-debug.html`.

```sh
./build.sh --console=plain
```

The release command `./tools/build_release.sh --console=plain` was also run with
a newly generated temporary PKCS#12 test key. The actual APK signature matched
that key's certificate fingerprint, and the exported `dist/SHA256SUMS` matched
the exported APK. The temporary key and its APK outputs were then removed; an
unsigned release build was restored. No maintainer release key was supplied and
no distributable release APK is retained. Configure your own key using
[the release instructions](RELEASING.md).

The tooling tests cover file/base64 keystores, different key passwords, malformed
configuration, wrong/multiple signers, signature/build failures, stale outputs,
temporary-key cleanup and paths containing spaces. CI now runs `./build.sh`.

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

SHA-256:
`31d3388981c6a277f10e775319ce8fcb0f9b058d97ee791157010bbe67f5d870`

## Not yet verified

- No physical phone or headset was connected. XM6 firmware, audible effects,
  actual Bluetooth writes, power-off timing and legacy-model behavior remain
  hardware-unverified.
- Android 17 service/tile behavior, permission dialogs, lock-screen actions and
  physical TalkBack operation have not been exercised on a device.
- Instrumentation tests were compiled but not executed. This environment has no
  `/dev/kvm`; an isolated software emulator did not complete boot in useful time
  and was stopped. The user's existing AVDs were not modified.
- The GitHub workflow was added locally; no remote CI run or release publication
  was performed.

Use [the hardware checklist](HARDWARE_TESTING.md) to record model, firmware, phone,
Android version and observed results before claiming device compatibility.
