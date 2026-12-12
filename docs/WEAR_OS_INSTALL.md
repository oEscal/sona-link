# Watch installation and widgets

The watch requires a paired Android phone running Sony Device Center. Bluetooth
control and headphone selection stay on the phone. The watch does not connect
directly to the headset. Google Play services and Wear OS Data Layer must work
between the phone and watch; both applications must have the same package name
and signing certificate. See [Data Layer requirements](https://developer.android.com/training/wearables/data/overview).

## Install

1. Build both debug applications with `./build.sh`, or build both releases with
   `./tools/build_release.sh`. Install matching debug/debug or release/release
   APKs. Do not mix certificates.
2. Install the phone APK, grant Nearby devices, pair in Android Bluetooth settings,
   select the headphones and confirm that the phone controls work.
3. Enable developer options and wireless debugging on the watch. Pair ADB using
   the pairing address/port shown by the watch, then connect using its debugging
   address/port. These ports can differ.

```sh
adb pair WATCH_IP:PAIRING_PORT
adb connect WATCH_IP:DEBUGGING_PORT
adb devices
adb -s PHONE_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s WATCH_SERIAL install -r wear/build/outputs/apk/debug/wear-debug.apk
```

For release builds, substitute `dist/sony-device-center.apk` and
`dist/sony-device-center-wear.apk`. Replacing a different signing identity requires
uninstalling that installation first, removing its local settings.

Open Sony Device Center on the watch and choose Noise control, Listening mode or
Connected devices. Each detail screen checks its own reading on entry or
reconnection. It skips automatic reads for available values up to 30 seconds
old. Home uses the latest published state. Pull down at the top to check all watch
controls and the battery immediately. A partial refresh means some settings
could not be read. Check the warning on the affected screen.

Scroll with the crown, bezel or touch. Swipe back to return to the previous
screen. Ambient +/- changes the local preview. Apply sends the level. Host
switches connect or disconnect a saved host. Play on selects its playback
rights. Selecting headphones remains on the phone.

## Add widgets on Wear OS 7

The watch app supports Wear OS 3+ (API 30), but its three Glance widgets require
Wear OS 7 (API 37) with renderer
`com.google.android.wearable.protolayout.renderer` version **1.6.1+**. They use
Glance Wear **1.0.0-alpha24**, currently alpha, with Remote Compose alpha25 and
Wear Remote Material3 alpha17. On older OS versions the widget services are
disabled; the watch app remains available without legacy watch tiles.

Check the renderer:

```sh
adb -s WATCH_SERIAL shell dumpsys package com.google.android.wearable.protolayout.renderer
```

Update the renderer through Google Play, or use a Wear OS 7 emulator. Add Noise,
Listening mode and Devices from the watch's widget picker; choose SMALL or LARGE.
The widgets request LARGE by default and use the actual space the watch grants.
A tall slot gets circular buttons even if the launcher reports SMALL. On Noise and Listening mode, tap the
shortcut below the round buttons for the full controls. It also shows sync
status and saved dates. Tap Devices in either size to open device controls.

For development, Google's widget debug interface uses the underlying tile
infrastructure. This does not make these legacy TileService implementations:

```sh
adb -s WATCH_SERIAL shell am broadcast \
  -a com.google.android.wearable.app.DEBUG_SURFACE \
  --es operation add-tile \
  --ecn component io.github.oescal.sonydevicecenter/io.github.oescal.sonydevicecenter.wear.NoiseWidgetService \
  --ei type 2
adb -s WATCH_SERIAL shell am broadcast \
  -a com.google.android.wearable.app.DEBUG_SYSUI --es operation show-tile --ei index 0
```

Type 2 is SMALL and type 1 is LARGE. Substitute ListeningWidgetService or
DevicesWidgetService to inspect the others.
[Official widget setup and renderer guidance](https://developer.android.com/training/wearables/widgets/get_started).

## Connection and safety of edits

Phone-authored Data Items supply saved state and the latest completed watch
request receipt. A tap sends a single MessageClient request. A direct reply or
a phone receipt for the same request ID and target can complete it. The watch
waits up to 18 seconds for an action and 30 seconds for a full refresh. It
can spend one more second checking reachability after a failure. A remote
progress flag expires after six seconds without releasing the phone operation
gate. The foreground service has an outer safety limit of 55 seconds. The bound phone listener allows at most
40 seconds and shares the existing controller gate with the phone UI and tiles.
No permanent Bluetooth connection or periodic polling is started by the watch.

The app shows saved readings when the phone is unreachable. The display allows
five seconds of clock difference. If the phone time is further ahead, the watch
shows “Saved reading” without guessing its age. Request expiry checks are unchanged.
The phone APK must include the named `android_wear_capabilities` array with
`sony_phone_v1`. The build checks the optimized APK for this entry. If you have
an older release missing the resource, update the phone first with the same
signing certificate. Reopen the watch app to refresh capability discovery.
Pull down at the top of the watch screen to read current values. The watch
checks reachability again while visible. Widget taps can rediscover the phone
before sending a request. Missing readings trigger a read-only sync. Commands are never queued or
automatically replayed. A timed-out mutation may have reached the headphones:
refresh before trying again. Durable phone receipts prevent the same request ID
from issuing a second write after delivery duplication or process recreation.

Widget toggles include the mode displayed when the widget was rendered. If it
changed elsewhere, the phone returns updated state and requires another tap.
Room and ambient level remain on the headphones when switching modes.
Disconnecting the controlling phone can end the Bluetooth session; refresh or
reconnect from the phone to recover.

Builds and renderer previews do not prove paired transport or headset behavior.
Complete [hardware acceptance](HARDWARE_TESTING.md) with the actual Pixel/watch/XM6
and record OS, renderer and firmware versions before claiming compatibility.
