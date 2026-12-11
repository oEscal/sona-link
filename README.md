# Sony Device Center for Android

A native Kotlin / Jetpack Compose controller for Sony headphones. Designed around
the **WH-1000XM6**, with conservative V1/V2 compatibility for other Sony models.
Android **12 or newer** is required. No account or network connection is needed.

## Controls

- Noise cancelling, Ambient and Off; adjustable ambient level remembered per device.
- Standard, Background Music and Cinema listening modes. Background Music includes
  My Room, Living Room and Café. Equalizer editing is disabled outside Standard.
- XM6 ten-band EQ (−6…+6 dB), and legacy five-band EQ with Clear Bass. Presets are
  read from the headphones; a small model-appropriate fallback is used if their
  preset catalogue cannot be read. Custom writes always include the curve.
- DSEE Extreme Auto/Off, Speak-to-Chat, Adaptive Volume and advertised auto-power-off
  options, where the headphones confirm support. Adaptive Volume is the desktop
  app's hardware toggle, not activity/location automation or Auto Ambient Sound.
- Four Quick Settings toggles: Noise cancelling, Ambient, Background music and
  Cinema. Turning NC/Ambient off sets noise control to Off; turning either
  listening effect off restores Standard. Enabling one turns its counterpart off.
  A cold tile connects, reads, changes and confirms the setting, then releases the
  control channel. `Saved · …` labels distinguish cached values. Long-press opens
  the corresponding app controls. Previously added tiles become NC and Background.
- Connected devices: read the headphone's own paired-host list, connect/disconnect
  a phone or computer, and select a connected host for audio. Available only after
  V2 Table 2 support and a valid device list are confirmed. Switching audio keeps
  both hosts connected. Disconnecting the controlling phone closes its session.

The app reads settings on connection and confirms writes through device readback.
It does not reapply old settings on reconnect. A failed or rejected change reports
the headphone's actual state rather than treating an ACK as success.

## Getting started

1. Pair the headphones using Android's Bluetooth settings.
2. Install the debug APK, open Device Center and allow **Nearby devices**.
3. Choose the paired headphones. Renamed headphones can be selected from the full
   paired-device list when Android has cached their Sony service UUID.
4. Optionally add the four tiles using the buttons at the bottom of the main screen.
   On Android 12, add them using the Quick Settings panel's Edit action.

The app keeps its control connection while visible. Tile actions use a temporary
`connectedDevice` foreground service with an updating notification. It does not
run a permanent background connection. Phone audio routing remains Android's job.

## Build

Use JDK **21** for the full build and test suite, Android SDK platform
**37.1**, and SDK Build Tools **36.0.0 or newer**. Configure `ANDROID_HOME` or an
untracked `local.properties` containing `sdk.dir=/absolute/path/to/your/sdk`.

```sh
./build.sh
```

This runs build-tool checks, protocol/app tests, debug/release lint and builds both
variants plus the instrumentation test APK. The debug APK is at
`app/build/outputs/apk/debug/app-debug.apk`. For the final signed APK, configure
your signing environment and run `./tools/build_release.sh`; it verifies the
certificate and writes `dist/sony-device-center.apk` with a checksum. See
[release build instructions](docs/RELEASING.md) and
[the signing environment example](tools/release.env.example).

The wrapper downloads
checksum-pinned Gradle 9.9.4. AGP 9.5.3 uses its bundled Kotlin 2.2.10, with the
matching Compose compiler plugin; Compose BOM 2026.12.00 and Material 3 **1.5.0**
provide the Expressive theme, toggle buttons, shapes, sliders and motion.
The compile SDK is 37.1; the runtime target remains API 37 and minimum API 31.
APK compilation was also checked with JDK 27. The full verification suite uses
JDK 21. Its isolated Robolectric cache lives under `app/build/test-home`.

In a restricted environment, point caches at writable directories:

```sh
GRADLE_USER_HOME=/tmp/sony-gradle ANDROID_USER_HOME=/tmp/sony-android \
  ./build.sh
```

## Architecture and compatibility

`sony-protocol` is a pure Kotlin/JVM module containing framing, session ownership,
typed settings, model profiles and readback verification. `app` contains the
Android RFCOMM transport, shared controller, per-device DataStore preferences,
Compose UI and tile services. All entry points share one operation gate/session.
Bluetooth connection, reading and writing happen away from the UI thread. Table 2
device requests use their own frame type; replies match the table, subtype,
address and action so an unrelated notification cannot confirm a write.

| Models | Protocol reference | Intended coverage |
| --- | --- | --- |
| WH-1000XM6 | V2, 10-band EQ, NC read `0x19` / write `0x17` | Primary target; listening modes and all advertised controls |
| WH-1000XM5 | V2 | Noise control, legacy EQ and advertised audio features |
| WH-1000XM4 | V1 | Battery, noise control, EQ/Clear Bass and Speak-to-Chat |
| WH-1000XM3 | V1 | Battery and noise control |
| WF-1000XM4/5/6, LinkBuds S | V2 | Reported capabilities, L/R/case battery; WF-XM4 wind byte preserved |
| WH-CH720N, ULT WEAR | V2 | Reported capabilities and supported standard layouts |
| Other / renamed | Recognised Sony SDP service required | Conservative discovery; unsupported layouts remain unavailable |

This table describes implementation intent, **not hardware certification**.
Features are gated by advertised capabilities and valid replies. An unavailable
setting is distinct from an off setting. Unknown devices never receive a V2
battery probe unless their service has already established that generation:
opcode `0x22` powers off a V1 device.

These commands use Sony's **Bluetooth Classic RFCOMM** control service. LE Audio
only connections may not expose it. If connection fails, verify Classic Audio is
available and retry after closing another headphone controller. Multipoint audio
does not guarantee that multiple apps can simultaneously own the control channel.
The app neither changes codecs nor disables other hosts to obtain control.

## Verification

Unit tests cover framing, ACK/sequence handling, request matching, literal V1/V2
packets, EQ units, listening transitions, alternate BGM subtypes, rejected writes,
capability gating, ambient preservation and controller access/concurrency rules.
Native Robolectric rendering tests exercise the phone and expanded UI on API 35
and write sample-state screenshots to `app/build/ui-previews` without an emulator.

With a connected emulator or phone:

```sh
./gradlew :app:connectedDebugAndroidTest
```

The Compose tests exercise setup, listening controls, room selection, locked EQ,
band editing and large-text/pending states. They also save screenshots under the
target app's external files directory. These tests use sample state, not Bluetooth.
For runtime/device acceptance, follow [the hardware checklist](docs/HARDWARE_TESTING.md).
The completed local checks and remaining device checks are recorded in
[local validation](docs/VALIDATION.md).

Independent project; not affiliated with Sony. See [LICENSE](LICENSE) and
[upstream attribution](THIRD_PARTY_NOTICES.md).
