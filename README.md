# Sony Device Center for Android

A native Kotlin / Jetpack Compose controller for Sony headphones. Designed around
the **WH-1000XM6**, with conservative V1/V2 compatibility for other Sony models.
Android **12 or newer** is required on the phone. Headphone control works locally
without an account. The optional Wear OS companion uses Google Play services'
Data Layer through a paired phone.

## Protocol sources

The primary reference is **[marconvcm/sony-device-center](https://github.com/marconvcm/sony-device-center)**,
inspected at [revision 897022b041b7b312f6ccbd6956e5f0c6e6e76b57](https://github.com/marconvcm/sony-device-center/tree/897022b041b7b312f6ccbd6956e5f0c6e6e76b57).
Its desktop protocol library and tests supplied the framing, checksums, ACKs,
V1/V2 commands, model profiles, noise control and EQ behavior ported into Kotlin.
See its [protocol sources](https://github.com/marconvcm/sony-device-center/tree/897022b041b7b312f6ccbd6956e5f0c6e6e76b57/libs/sony-protocol).

- [SonyHub](https://github.com/gst537/SonyHub/tree/ed5b3ccf69ea60d7b10429c3c04b704b327ddf15)
  contributed the XM6 listening-mode packet layouts, inverted enable flags,
  effect-switching order, room behavior and EQ restrictions.
- [SonyHeadphonesClient](https://github.com/mos9527/SonyHeadphonesClient) provided
  protocol definitions used to cross-check capabilities, presets and power-off options.
- [Nullpoint](https://github.com/mehrshaad/nullpoint/tree/a8411be30560cc86e215e39c89494c668d26fab2)
  supplied additional XM6 audio/EQ references and Table 2 device-management
  layouts, connection slots, playback rights and packet tests.

These are community reverse-engineered references. This app does not use a Sony
SDK. The existing GPL-3.0 license and retained upstream notices remain in
[LICENSE](LICENSE), [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and the APK assets.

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

## Wear OS companion

The watch app supports **Wear OS 3+** and controls Noise, Listening mode and
Connected devices **through the paired Pixel**. The phone owns headphone selection,
Bluetooth permissions and the single RFCOMM session. EQ and audio-feature controls
remain on the phone. Ambient level is previewed on the watch, then committed with
Apply; mode and host actions are immediate and require confirmed readback.

Three separate **Wear OS 7 widgets**—Noise, Listening mode and Devices—each support
SMALL and LARGE sizes. ANC/Ambient and Background Music/Cinema toggle pairs are
exclusive; switching the active toggle off restores Off or Standard. Devices
shows the connected-host count and audio source and opens the full controls.
Larger widgets add state, room/level information and a heading shortcut.

The widgets use **Glance Wear 1.0.0-alpha24** and the documented Remote Compose
dependency set. This API is alpha. Wear OS 7 and renderer APK
`com.google.android.wearable.protolayout.renderer` **1.6.1+** are required;
older watches use the watch app without legacy watch tiles. Phone Quick Settings
tiles are unchanged. See [Google's widget setup](https://developer.android.com/training/wearables/widgets/get_started).

When the Pixel is unreachable, the watch labels saved readings with their age
and disables changes. No command is queued for reconnection. Opening a screen,
manual Refresh, or restored phone reachability requests fresh state. An uncertain
write is never automatically repeated. A stale widget tap refreshes the display
and requires another tap before changing an externally changed mode.

Install both APKs with the **same package name and certificate**. Watch setup,
ADB installation and widget setup are in [the watch installation guide](docs/WEAR_OS_INSTALL.md).

## Gallery

Clickable native test renders use fictional devices. Watch widgets are actual
Glance/Remote Compose **renderer previews**. The Quick Settings image is a
**presentation preview**, not a System UI capture. No screenshot establishes
physical-headset compatibility. See [capture details and reproduction](screenshots/README.md).

<table>
<tr><th>Phone · light</th><th>Phone · dark</th><th>Connected devices</th></tr>
<tr>
<td><a href="screenshots/phone-light.png"><img src="screenshots/phone-light.png" width="210" alt="Phone controls in light theme with WH-1000XM6 sample state"></a><br><sub>Listening and noise controls; native test render.</sub></td>
<td><a href="screenshots/phone-dark.png"><img src="screenshots/phone-dark.png" width="210" alt="Dark phone controls with a readable red Disconnect button"></a><br><sub>Dark theme and filled Disconnect button.</sub></td>
<td><a href="screenshots/phone-devices.png"><img src="screenshots/phone-devices.png" width="210" alt="Phone connected-host switches and playback-source controls with fictional devices"></a><br><sub>Host connections and audio-source selection.</sub></td>
</tr>
</table>

<a href="screenshots/phone-quick-settings-preview.png"><img src="screenshots/phone-quick-settings-preview.png" width="420" alt="Presentation preview of all four phone Quick Settings tiles: noise cancelling, ambient, background music and cinema"></a><br>
<sub>All four phone tiles; presentation preview using the production tile-state logic. ANC and Cinema are active in this fixture.</sub>

<table>
<tr><th>Watch · Noise</th><th>Watch · Listening</th><th>Watch · Devices</th></tr>
<tr>
<td><a href="screenshots/watch-noise.png"><img src="screenshots/watch-noise.png" width="190" alt="Watch noise controls with Ambient selected"></a><br><sub>ANC, Ambient and Off; level and Apply appear below.</sub></td>
<td><a href="screenshots/watch-listening.png"><img src="screenshots/watch-listening.png" width="190" alt="Watch listening controls with Background music selected"></a><br><sub>Standard, Background Music, Cinema and rooms.</sub></td>
<td><a href="screenshots/watch-devices.png"><img src="screenshots/watch-devices.png" width="190" alt="Watch connected-device switches and current audio source for fictional hosts"></a><br><sub>Saved hosts, connections and playback source.</sub></td>
</tr>
<tr><th>Noise widget</th><th>Listening widget</th><th>Devices widget</th></tr>
<tr>
<td><a href="screenshots/widget-noise-small.png"><img src="screenshots/widget-noise-small.png" width="210" alt="Small Noise Glance widget renderer preview with mutually exclusive ANC and Ambient toggles"></a></td>
<td><a href="screenshots/widget-listening-small.png"><img src="screenshots/widget-listening-small.png" width="210" alt="Small Listening Glance widget renderer preview with Music and Cinema toggles"></a></td>
<td><a href="screenshots/widget-devices-small.png"><img src="screenshots/widget-devices-small.png" width="210" alt="Small Devices Glance widget renderer preview showing two hosts and an audio source"></a></td>
</tr>
<tr><td><sub>SMALL · Ambient on.</sub></td><td><sub>SMALL · Background Music on.</sub></td><td><sub>SMALL · Opens device controls.</sub></td></tr>
<tr>
<td><a href="screenshots/widget-noise-large.png"><img src="screenshots/widget-noise-large.png" width="210" alt="Large Noise Glance widget renderer preview showing ambient level and detailed-control shortcut"></a></td>
<td><a href="screenshots/widget-listening-large.png"><img src="screenshots/widget-listening-large.png" width="210" alt="Large Listening Glance widget renderer preview showing Café room and detailed-control shortcut"></a></td>
<td><a href="screenshots/widget-devices-large.png"><img src="screenshots/widget-devices-large.png" width="210" alt="Large Devices Glance widget renderer preview showing host count and current audio-source name"></a></td>
</tr>
<tr><td><sub>LARGE · Ambient level.</sub></td><td><sub>LARGE · Preserved Café room.</sub></td><td><sub>LARGE · Audio source and status.</sub></td></tr>
</table>

## Build

Use JDK **21** for the full build and test suite, Android SDK platform
**37.1**, and SDK Build Tools **37.0.0**. Configure `ANDROID_HOME` or an
untracked `local.properties` containing `sdk.dir=/absolute/path/to/your/sdk`.

```sh
./build.sh
```

This runs build-tool checks, protocol/shared/phone/watch tests, debug/release lint
and builds both applications and their instrumentation test APKs. Debug APKs are
`app/build/outputs/apk/debug/app-debug.apk` and
`wear/build/outputs/apk/debug/wear-debug.apk`. For final signed APKs, configure
your signing environment and run `./tools/build_release.sh`; it verifies the
both certificates and writes `dist/sony-device-center.apk` and
`dist/sony-device-center-wear.apk` with signing reports and checksums. See
[release build instructions](docs/RELEASING.md) and
[the signing environment example](tools/release.env.example).

The wrapper downloads
checksum-pinned Gradle 9.9.4. AGP 9.5.3 uses its bundled Kotlin 2.2.10, with the
matching Compose compiler plugin; Compose BOM 2026.12.00 and Material 3 **1.5.0**
provide the Expressive theme, toggle buttons, shapes, sliders and motion.
Wear Compose Material 3 **1.7.2** supplies the watch's Expressive controls.
Shared version metadata lives in the root `build.gradle.kts`.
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

`wear-shared` contains the versioned Kotlin codec, snapshots, commands and results.
`wear` contains the watch app, cache, bounded request service and Glance widgets.
Phone-authored Data Items distribute state; MessageClient RPCs carry immediate
commands/results. The bound phone listener has a 40-second budget. A user-triggered
watch `dataSync` foreground service stops on completion or after 55 seconds.
Persistent request receipts prevent replay after phone process death; concurrent
operations return Busy. Temporary connections capture confirmed values before
closing. There is no periodic polling or permanent background Bluetooth session.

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
