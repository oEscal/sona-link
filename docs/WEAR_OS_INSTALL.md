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
Connected devices. Screens refresh when opened. Scroll with the crown/bezel or
touch; swipe back returns to the previous screen. Ambient +/- changes the local
preview; Apply sends the level. Host switches connect/disconnect a saved host;
Play on selects its playback rights. Selecting headphones remains on the phone.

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
The exact picker arrangement depends on the watch. LARGE headings open the
corresponding full controls. SMALL Devices also opens the device controls.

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

Phone-authored Data Items supply saved state; immediate MessageClient RPCs carry
requests and results. The watch starts a user-triggered dataSync foreground service,
stopping on completion or at 55 seconds. The bound phone listener allows at most
40 seconds and shares the existing controller gate with the phone UI and tiles.
No permanent Bluetooth connection or periodic polling is started by the watch.

An unreachable Pixel shows saved readings with their age and disables changes.
Reconnect or tap Refresh to read current values. Commands are never queued or
automatically replayed. A timed-out mutation may have reached the headphones:
refresh before trying again. Durable phone receipts prevent the same request ID
from issuing a second write after delivery duplication or process recreation.

Widget toggles include the mode displayed when the widget was rendered. If it
changed elsewhere, the phone returns updated state and requires another tap.
Room and ambient level remain on the headphones when switching modes.
Disconnecting the controlling Pixel can end the Bluetooth session; refresh or
reconnect from the phone to recover.

Builds and renderer previews do not prove paired transport or headset behavior.
Complete [hardware acceptance](HARDWARE_TESTING.md) with the actual Pixel/watch/XM6
and record OS, renderer and firmware versions before claiming compatibility.
