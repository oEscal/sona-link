# Sona Link

**Your headphones, your sound.**

Sona Link is an **unofficial, open-source app for Sony headphones** on Android
and Wear OS. It is independently developed and has no affiliation with or
endorsement from Sony.

Control noise cancellation, listening modes and equalizer settings locally
on **Android 12 or later**, without an account. The optional Wear OS companion
uses Google Play services' Data Layer through your paired phone.

**Have a different model?** I built this around the **WH-1000XM6** and welcome
testers with any other Sony headphones or earbuds, including models missing
from the [compatibility table](#architecture-and-compatibility).
[Open an issue](https://github.com/oEscal/sony-device-center-android/issues/new)
with your model, firmware, Android and app versions, and which controls worked
or failed. A successful connection report helps too. Please leave out Bluetooth
addresses, device names and serial numbers.

[![Android verification](https://github.com/oEscal/sony-device-center-android/actions/workflows/android.yml/badge.svg)](https://github.com/oEscal/sony-device-center-android/actions/workflows/android.yml)

## Rationale

I decided to create this app because the official one (Sound Connect) wasn't meeting my needs.
It's slow and often takes ages to connect to my headphones. It's also cluttered with unnecessary stuff, and it's huge (version 13.4.0 took up more than 200 MB on my phone).

So, through vibe coding (mainly with GPT-6.3 Astra), I built this little app (just over 3 MB), which is fast, meets my needs, and even has Wear OS support.

## Download and install

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/sony-device-center-android"><img src="docs/assets/badge_obtainium.png" alt="Get Sona Link on Obtainium" height="72"></a>

Choose **both APKs from the same [GitHub release](https://github.com/oEscal/sony-device-center-android/releases)**.
The watch app is optional and installs separately.

| Device | Latest stable download | Requirements |
| --- | --- | --- |
| Phone | [sona-link.apk](https://github.com/oEscal/sony-device-center-android/releases/latest/download/sona-link.apk) | Android 12+ |
| Watch | [sona-link-wear.apk](https://github.com/oEscal/sony-device-center-android/releases/latest/download/sona-link-wear.apk) | Wear OS 3+ with a paired Android phone and Google Play services. Widgets require Wear OS 7. |

### Phone

- **Obtainium** · Install [Obtainium](https://obtainium.imranr.dev/), open the button above on your phone,
  and choose **Add app**. Set the APK filter to `^sona-link\.apk$` so
  updates select the phone APK. If you already track this app, update your
  existing filter to match the new filename. Tap **Install** and approve the Android prompt.
- **Manual install** · Download `sona-link.apk` and `SHA256SUMS` from
  the release. Compare the APK's SHA-256 with its entry, then open the APK.
  If prompted, allow your browser or file manager to install apps from this source.

Open Sona Link, allow **Nearby devices**, and select your [paired headphones](#getting-started).

### Wear OS watch

1. Download `sona-link-wear.apk` and `SHA256SUMS` from the same release
   on your computer. Verify the watch APK checksum and install
   [Android SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools).
2. Connect your computer and watch to the same Wi-Fi network. On the watch,
   enable **Developer options → ADB debugging → Wireless debugging**, then
   choose **Pair new device**. See the [watch guide](docs/WEAR_OS_INSTALL.md#install)
   for setup and older watches.
3. In the download folder, replace the placeholders below with the watch's
   addresses and ports. Enter the pairing code when prompted. Use the main
   Wireless debugging screen for the connection port. Copy the watch identifier
   from `adb devices` for `WATCH_SERIAL`.

```sh
adb pair WATCH_IP:PAIRING_PORT
adb connect WATCH_IP:DEBUGGING_PORT
adb devices
adb -s WATCH_SERIAL install -r sona-link-wear.apk
adb disconnect WATCH_IP:DEBUGGING_PORT
```

4. Turn off wireless debugging and open Sona Link on the watch.
   When Obtainium updates the phone, install the matching watch APK using
   the same steps. Both apps must use the same signing certificate.

## Headphone firmware alerts

After Sona Link reads a supported headset’s firmware over Bluetooth, the
phone checks for a newer version in the background about once a week. Android
may defer the check until the phone has a network connection. You can also
expand **Firmware** and tap **Check for updates** at any time.

The [firmware catalogue workflow](.github/workflows/firmware.yml) runs on
Mondays at 05:17 UTC. The phone follows its own seven-day schedule.

- **Android notification** · Allow notifications when prompted on Android 13
  or later. Tap the alert to open Sona Link. To turn alerts back on, use
  **Firmware → Enable notifications**.
- **In-app banner** · A newer version appears at the top even if Android
  notifications are off. **View update** shows the last version read from the
  headset, the listed version, the release date and a link to Sony’s notes.
- **Discard** clears the banner and Android alert for this headset and release.
  The Firmware card stays available. A newer release can notify you again.

<a href="screenshots/firmware-notification.png"><img src="screenshots/firmware-notification.png" width="424" alt="Expanded Android notification listing firmware 3.1.5 for a WH-1000XM6 last seen on 3.0.0"></a>

<table>
<tr><th>Update available</th><th>Firmware card after Discard</th></tr>
<tr>
<td><a href="screenshots/firmware-banner.png"><img src="screenshots/firmware-banner.png" width="210" alt="Sona Link banner above the headphone controls with Discard and View update"></a></td>
<td><a href="screenshots/firmware-details.png"><img src="screenshots/firmware-details.png" width="210" alt="Expanded Firmware card with version comparison, release date, Sound Connect and manual check"></a></td>
</tr>
</table>

## Protocol sources

The primary reference is **[marconvcm/sony-device-center](https://github.com/marconvcm/sony-device-center)**.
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

## Gallery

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

<a href="screenshots/watch-home.png"><img src="screenshots/watch-home.png" width="190" alt="Watch home with battery gauge and control shortcuts"></a>

<table>
<tr><th>Watch · Noise</th><th>Watch · Listening</th><th>Watch · Devices</th></tr>
<tr>
<td><a href="screenshots/watch-noise.png"><img src="screenshots/watch-noise.png" width="190" alt="Watch noise controls with Ambient selected"></a><br><sub>ANC, Ambient and Off; level and Apply appear below.</sub></td>
<td><a href="screenshots/watch-listening.png"><img src="screenshots/watch-listening.png" width="190" alt="Watch listening controls with Background music selected"></a><br><sub>Standard, Background Music, Cinema and rooms.</sub></td>
<td><a href="screenshots/watch-devices.png"><img src="screenshots/watch-devices.png" width="190" alt="Watch connected-device switches and current audio source for fictional hosts"></a><br><sub>Saved hosts, connections and playback source.</sub></td>
</tr>
<tr><th colspan="3">ANC and Cinema active together</th></tr>
<tr>
<td><a href="screenshots/widget-active-anc.png"><img src="screenshots/widget-active-anc.png" width="210" alt="Noise widget with ANC checked and highlighted"></a></td>
<td><a href="screenshots/widget-active-cinema.png"><img src="screenshots/widget-active-cinema.png" width="210" alt="Listening widget with Cinema checked and highlighted"></a></td>
<td>Both modes can stay on independently.</td>
</tr>
<tr><th>Noise widget</th><th>Listening widget</th><th>Devices widget</th></tr>
<tr>
<td><a href="screenshots/widget-noise-small.png"><img src="screenshots/widget-noise-small.png" width="210" alt="Small Noise Glance widget renderer preview with mutually exclusive ANC and Ambient toggles"></a></td>
<td><a href="screenshots/widget-listening-small.png"><img src="screenshots/widget-listening-small.png" width="210" alt="Small Listening Glance widget renderer preview with Music and Cinema toggles"></a></td>
<td><a href="screenshots/widget-devices-small.png"><img src="screenshots/widget-devices-small.png" width="210" alt="Small Devices Glance widget renderer preview showing two hosts and an audio source"></a></td>
</tr>
<tr><td><sub>SMALL · Ambient on.</sub></td><td><sub>SMALL · Background Music on.</sub></td><td><sub>SMALL · Opens device controls.</sub></td></tr>
<tr>
<td><a href="screenshots/widget-noise-large.png"><img src="screenshots/widget-noise-large.png" width="210" alt="Large Noise Glance widget renderer preview showing Ambient and detailed-control shortcut"></a></td>
<td><a href="screenshots/widget-listening-large.png"><img src="screenshots/widget-listening-large.png" width="210" alt="Large Listening Glance widget renderer preview showing Background music and detailed-control shortcut"></a></td>
<td><a href="screenshots/widget-devices-large.png"><img src="screenshots/widget-devices-large.png" width="210" alt="Large Devices Glance widget renderer preview showing host count and current audio-source name"></a></td>
</tr>
<tr><td><sub>LARGE · Ambient.</sub></td><td><sub>LARGE · Background music.</sub></td><td><sub>LARGE · Audio source and status.</sub></td></tr>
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
your signing environment and run `./tools/build_release.sh`. It verifies
both certificates and writes `dist/sona-link.apk` and
`dist/sona-link-wear.apk` with signing reports and checksums. See
[release build instructions](docs/RELEASING.md) and
[the signing environment example](tools/release.env.example).

GitHub checks branch pushes and pull requests, including phone and watch
emulator tests. A version tag runs the same checks before signing and attaching
both APKs to a GitHub Release. See [publishing a version](docs/RELEASING.md#github-releases).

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
Phone-authored Data Items distribute state and the latest watch request receipt.
The watch sends each request once through MessageClient. A matching receipt can
finish the wait if the direct reply is lost. The watch waits up to 18 seconds for
an action or 30 seconds for a full refresh. The bound phone listener has a
40-second budget. The watch service has a 55-second safety limit.
Persistent request receipts prevent replay after phone process death. Concurrent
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

Sony is a registered trademark of Sony Group Corporation.
See [LICENSE](LICENSE) and [upstream attribution](THIRD_PARTY_NOTICES.md).
