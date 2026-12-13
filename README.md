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

## Download and install

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/sony-device-center-android"><img src="docs/assets/badge_obtainium.png" alt="Get Sona Link on Obtainium" height="72"></a>

Choose **both APKs from the same [GitHub release](https://github.com/oEscal/sony-device-center-android/releases)**.
The watch app is optional and installs separately.

| Device | Latest stable download | Requirements |
| --- | --- | --- |
| Phone | [sona-link.apk](https://github.com/oEscal/sony-device-center-android/releases/latest/download/sona-link.apk) | Android 12+ |
| Watch | [sona-link-wear.apk](https://github.com/oEscal/sony-device-center-android/releases/latest/download/sona-link-wear.apk) | Wear OS 3+ with a paired Android phone and Google Play services. Widgets require Wear OS 7. |

These links work after the first stable release. For a private repository,
sign in with an account that has access. If Obtainium cannot access the release,
download the APKs from GitHub in your browser. Before the first release you can
[build from source](#build).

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
phone checks for a newer version in the background about once a day. You can
also expand **Firmware** and tap **Check for updates**. Android may defer
background checks until the phone has a network connection.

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

These [Android test renders](screenshots/README.md) use a sample WH-1000XM6
running 3.0.0. The expanded notification uses Android’s own layout. Its
appearance varies by phone.

**Installation** · Choose **Open Sound Connect** to check eligibility and
install through [Sony | Sound Connect](https://play.google.com/store/apps/details?id=com.sony.songpal.mdr).
If the app is missing, its Google Play listing opens. Sona Link only
checks release information. It never downloads or flashes firmware. Release
dates and availability can vary by region.

**Source and privacy** · The [GitHub workflow](.github/workflows/firmware.yml)
checks [Sony Japan’s headphone update index](https://www.sony.jp/headphone/update/)
daily at 05:17 UTC and publishes a small version list on the `firmware` branch.
It also runs manually under **Actions → Firmware catalogue**. If the list is
private, missing, invalid or more than three days old, the phone checks
[Sony’s index](https://www.sony.jp/headphone/update/xml/update.xml) directly.
Every phone requests the same files over HTTPS. The headset address, name,
installed version and dismissal history stay on the phone. Headphone controls
continue to work offline.

## How big is the app?

In a local Sona Link 0.1.0 release build signed with a test key, the
**phone APK measured 2.82 MiB**. The optional watch APK measured 3.07 MiB
and installs separately.

For comparison, [Sony | Sound Connect 13.3.1 on APKMirror](https://www.apkmirror.com/apk/sony-corporation/sony-headphones-connect/sony-sound-connect-13-3-1-release/sony-sound-connect-13-3-1-android-apk-download/)
lists a 99.94 MiB base APK and a 111.92 MiB bundle including device-specific
files. Our phone APK is about **97% smaller than the base APK**. These figures
compare package files. Google Play downloads vary by device, installed storage
can differ, and the two apps offer different features.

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

## Controls

- Noise cancelling, Ambient and Off; adjustable ambient level remembered per device.
- Standard, Background Music and Cinema listening modes. Background Music includes
  My Room, Living Room and Café. Equalizer editing is disabled outside Standard.
- XM6 ten-band EQ (−6…+6 dB), and legacy five-band EQ with Clear Bass. Presets are
  read from the headphones; a small model-appropriate fallback is used if their
  preset catalogue cannot be read. On WH-1000XM6 the fallback includes Off,
  Heavy, Clear, Hard, Soft and Custom. A preset-only reply leaves editing and
  Custom disabled until the headset returns a curve. Use **Read equalizer** to
  retry without changing the preset.
- DSEE Extreme Auto/Off, Speak-to-Chat, Adaptive Volume and advertised auto-power-off
  options, where the headphones confirm support. Adaptive Volume is the desktop
  app's hardware toggle, not activity/location automation or Auto Ambient Sound.
- Four Quick Settings toggles: Noise cancelling, Ambient, Background music and
  Cinema. Turning NC/Ambient off sets noise control to Off; turning either
  listening effect off restores Standard. Enabling one turns its counterpart off.
  Opening Quick Settings checks both modes on the linked headphones. The tiles
  share one connection while listening for physical changes. ANC and Cinema can
  both be highlighted. Tapping still reads the current mode before changing it. `Saved · …` labels distinguish cached values. Long-press opens
  the corresponding app controls. Previously added tiles become NC and Background.
- Connected devices: read the headphone's own paired-host list, connect/disconnect
  a phone or computer, and select a connected host for audio. Available only after
  V2 Table 2 support and a valid device list are confirmed. Switching audio keeps
  both hosts connected. After a host disconnect, automatic reconnection is
  paused for that headset. Use Connect or pull down to resume.
- **Pair new device** in Connected devices makes supported headphones discoverable
  to a new phone or computer. Confirm, then choose the headphones on that device.
  Use **Stop pairing** to leave discovery early.
- Use the power icon and confirm **Turn off** on supported V2 headphones.
  A shutdown can close the link, so the app reports the request as unconfirmed.
  Use the hardware power button to turn the headphones on again.

Pull down at the top to refresh. Cards stay in place for the selected headset.
Saved readings remain visible during reconnect, with editing gated on current
device readings. A dropped control connection can recover while the app is visible.

The app reads settings on connection and confirms writes through device readback.
It does not reapply old settings on reconnect. A failed or rejected change reports
the headphone's actual state rather than treating an ACK as success.

## Getting started

1. Pair the headphones using Android's Bluetooth settings.
2. [Install the phone app](#phone), open Sona Link and allow **Nearby devices**.
3. Choose the paired headphones. Renamed headphones can be selected from the full
   paired-device list when Android has cached their Sony service UUID.
4. Tap a card heading to expand or collapse its controls. Noise control opens
   by default. Expand the headphones card to access **Device details**.
5. Optionally expand **Quick Settings** to add the four tiles.
   On Android 12, add them using the Quick Settings panel's Edit action.

If a mode reading times out after a change, the app asks for that reading
once more. If the headphones still do not answer, the foreground app reopens
the control connection and displays the actual settings without a popup.
The interrupted command remains unconfirmed and is never repeated automatically.
Pull down if the connection cannot be restored.

The phone releases its control connection after the app and tiles are hidden
and any active operation finishes. Tile actions use a temporary
`connectedDevice` foreground service with an updating notification. It does not
run a permanent background connection. Phone audio routing remains Android's job.

## Wear OS companion

The watch app supports **Wear OS 3+** and controls Noise, Listening mode and
Connected devices **through the paired phone**. The phone owns headphone selection,
Bluetooth permissions and the single RFCOMM session. EQ and audio-feature controls
remain on the phone. Ambient level is previewed on the watch, then committed with
Apply; mode and host actions are immediate and require confirmed readback.

Three separate **Wear OS 7 widgets**—Noise, Listening mode and Devices—each support
SMALL and LARGE sizes. ANC/Ambient and Background Music/Cinema toggle pairs are
exclusive; switching the active toggle off restores Off or Standard. Devices
shows the connected-host count and audio source and opens the full controls.
When Wear OS requests the mode widgets or reports visibility, they share a
read-only check of ANC and Cinema. Selected modes show a check mark and
highlight. Both mode icons remain visible while updating or showing saved readings.
The layout follows the height supplied by the watch. Wear OS may delay visibility events.
The picker prefers LARGE. On round watches the two circular mode buttons sit
above a Controls shortcut, which also shows sync or saved status. SMALL keeps
both buttons available in a single row. Tap Devices to manage audio sources.

The widgets use **Glance Wear 1.0.0-alpha24** and the documented Remote Compose
dependency set. This API is alpha. Wear OS 7 and renderer APK
`com.google.android.wearable.protolayout.renderer` **1.6.1+** are required;
older watches use the watch app without legacy watch tiles. Phone Quick Settings
tiles are unchanged. See [Google's widget setup](https://developer.android.com/training/wearables/widgets/get_started).

The watch shows phone reachability and a battery gauge. It looks for the phone
again while visible and on widget taps. Missing widget readings trigger a
read-only sync. No command is queued for reconnection. On entry or
reconnection, the visible detail screen requests its own readings if missing,
unavailable or more than 30 seconds old. Home uses the phone's published state.
Pulling down at the top requests all watch controls and battery status. An uncertain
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
