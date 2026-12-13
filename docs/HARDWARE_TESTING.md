# Headphone acceptance checklist

Record app commit/APK SHA-256, phone model, Android version, headphone model and
firmware, Classic/LE Audio mode, and any multipoint connections. Close competing
controllers before the baseline test. Pair using Android settings.

## WH-1000XM6

1. Grant Nearby devices, select the paired headset, connect and compare battery,
   model and firmware with Sony Sound Connect. Deny/revoke the permission and turn
   Bluetooth off/on: the UI should explain the problem and permit recovery.
2. Cycle Noise Cancelling → Ambient → Off → Ambient. Change ambient level to 17;
   verify it returns at 17 after ANC/Off, app close/reopen and tile actions.
3. Select Standard, Background Music and Cinema. Verify both audibly and with
   Sound Connect, opening the two controllers sequentially if they compete.
   Check My Room, Living Room and Café. Returning to Standard disables both effects.
   Keep the app in the foreground and alternate ANC and Cinema. If audio changes
   and a reply goes missing, check that the app reads the setting again and
   reconnects only if necessary. A successful recovery should keep both cards
   in place without a red warning or bottom message. Verify that no command
   repeats, that the selected mode agrees with the headset and that the next
   control works.
   If reconnection also fails, restore range and pull down without leaving the
   app. Compare the restored settings with the headset.
4. In Standard, select every advertised EQ preset, then edit all ten bands at the
   limits and centre. Sound Connect should show −6, 0 and +6 dB as appropriate.
   Background Music/Cinema should lock editing without overwriting the curve.
   Expand Equalizer and use Switch to Standard. If the card shows no curve,
   test Read equalizer. Check the fallback presets against the headset and
   confirm no band values appear before a valid read.
5. Toggle DSEE Extreme and Speak-to-Chat; compare settings and actual behavior.
   Test Adaptive Volume only if advertised. Its absence is not an off value.
   Exercise each advertised auto-power-off option, including Never and When taken
   off. Preserve the headset's last timer when switching to/from these options.
6. Add all four tiles. Test with the app visible, app closed, process killed and phone
   locked. Unlock should precede a change. Cached labels must say Saved; actions
   should refresh first and end their temporary service/notification afterward.
   NC and Ambient must be mutually exclusive; tapping the active tile sets Off.
   Background Music and Cinema must be mutually exclusive; tapping the active
   tile restores Standard. Keep the saved ambient level and Background room.
   With Sona Link closed, alternate Cinema and Noise cancelling four
   times. Close the shade during a request and reopen it. Both tiles should
   remain tappable without opening the app. Repeat after a failed read.
   Enable ANC and Cinema outside Sona Link. Open Quick Settings with the
   app closed, then open both watch widgets. Check that both indicators become
   active without a tap. Switch ANC off on the headset while the shade stays
   open. Cinema should remain active. Repeat with Cinema off and ANC on.
   Record the delay until each surface updates, including cached watch widgets.
   Repeat after a deliberate host disconnect. Simply viewing either surface
   must not reconnect the headphones or send any SET.
7. Rapidly tap app controls and all tiles. Only one operation should run at once.
   Turn off the headset mid-update, interrupt the link and reconnect. No old edit
   should replay, and a rejected write must not appear accepted.
8. Change noise mode using the headset button while the app is visible. Confirm
   the UI follows device notifications. Test with another multipoint host and a
   competing controller; connection failures should be bounded and retryable.
9. In Connected devices, compare the headphone's paired-host list, both connected
   slots and the audio-source badge with Sound Connect. Connect a saved computer,
   disconnect it, and switch playback while both hosts remain connected. Try a
   powered-off host, a full connection list, and a call in progress: rejected or
   unconfirmed changes must show the actual state. Disconnecting the controlling
   phone may close the control session; reconnect manually to continue testing.

## Firmware alerts

1. Connect a supported headset and compare **Firmware → Last read** with
   Sound Connect. A matching or newer installed version must produce no alert.
   Disconnect the headset and run **Check for updates**. The check must leave
   the Bluetooth connection closed and use the last reading.
2. With a headset on older firmware, check the top banner on Android 12 and
   Android 13 or later. Deny notification permission on the latter and verify
   the banner still works. Enable notifications in the Firmware card and tap
   the system alert. Check that Sona Link opens at the banner.
3. Use **View update** to verify the model, versions, date and Sony links.
   Check the Sound Connect handoff with the official app installed and absent.
   No firmware installation is needed for this test.
4. Choose **Discard**, restart the phone and check again. The card should
   remain available without repeating the banner or notification. Check a
   second headset separately. Verify a later version creates a fresh alert.
5. Disable network access and repeat a manual check. Verify the app labels
   saved data, leaves controls usable and can refresh when connectivity returns.

## Legacy and UI

- On an available WH-1000XM4: verify V1 battery, noise control, five-band/Clear Bass
  EQ and Speak-to-Chat. Enabling Speak-to-Chat must retain its standard timeout.
- On an available WF-1000XM4: check L/R/case battery and verify changing ANC/Ambient
  preserves the wind setting. Mark other model checks individually, never inferred.
- Check a narrow phone and expanded/tablet window, portrait/landscape, light/dark
  themes, large font/display size, TalkBack labels/selected states and slider values.
  Verify the filled Disconnect button has readable text in dark and dynamic themes.
- A successful APK build, emulator run or protocol fixture test does not establish
  a successful hardware command, audible DSP effect, store release or signing.

Use a results table with **Pass / Fail / Not tested**, the observed value, and the
test environment. Keep hardware-unverified features explicitly marked Not tested.

## Paired Pixel, Wear OS 7 and widgets

Record Pixel Android version, watch model/OS, renderer package version (1.6.1+),
both APK certificate fingerprints, XM6 firmware and APK checksums. These checks
remain separate from JVM tests, rendering and compilation:

1. Install matching phone/watch packages and certificates. With the phone app
   closed, open each watch screen and refresh. Confirm bound background RPC
   delivery and phone permission/Bluetooth-off messages. Revoke permission and
   recover from the phone. The watch must not request direct Bluetooth access.
   Return to Noise within 30 seconds of a good reading and verify no automatic
   RPC. After 30 seconds, reopen Noise and verify only noise is requested.
   Tap ANC immediately on entry and check that the automatic read yields to
   the tap. Compare reconnects on Home and on a stale detail screen. Interrupt
   a manual refresh and verify that missing replies never show “Confirmed”.
   Check that failed ambient and EQ adjustments return to the last reading.
2. Test ANC/Ambient/Off and level 1/20 with Apply, all listening modes and rooms,
   saved-host switches and playback selection against Sound Connect. Verify the
   controlling Pixel's disconnect reports loss/uncertainty without fabricating a
   confirmed write; reconnect manually.
3. Add all three widgets in both sizes. Verify exclusivity, Off/Standard
   transitions, ambient/room preservation, pending states, failures and the
   Controls shortcut. Check the LARGE circular targets and check marks on the
   smallest round screen, and check both SMALL buttons near the bezel. Change the mode on the phone, then tap an old widget: it must
   return updated state and require another tap.
4. Lose phone reachability, kill/recreate the watch process and tap controls.
   Saved state must show its age, changes must be disabled and no mutation must
   replay after reconnect. Kill the phone during an operation and retry delivery
   of the same request: read actual state, never issue a second SET.
5. Race a watch action, phone UI action and phone tile. Only one shared operation
   may proceed; others return Busy. Interrupt transport mid-write and confirm
   timeout behavior, no persistent FGS and no automatic retry.
6. Check small/large round screens, font scaling, TalkBack selected/disabled
   labels, swipe-back and crown/bezel navigation. Inspect both widget container
   shapes with the real renderer and capture actual launcher/System UI surfaces.
7. Test a Wear OS 3–6 watch separately: the app should work through the phone,
   with no legacy watch tiles or unavailable Wear OS 7 widget services exposed.

## Watch sync and clock checks

- With the phone app closed, tap ANC on the watch. Check both icons while the
  request runs and after the temporary connection closes. Verify the watch
  does not show a clock warning or leave other widgets showing progress.
- Check both compact and tall slots on the actual launcher. Verify all button
  labels, icons, selected states and tap targets with saved data.
- Interrupt delivery just after a tap. Verify a matching receipt finishes the
  wait or the request becomes unconfirmed. Verify a single write on the phone.
  A delayed earlier result must never confirm a different tap.
- Try both apps after a watch process restart. Watch for stale pending states
  and check that no command runs until a new explicit tap.

## Follow-up acceptance on matched, optimized builds

- Compare Standard → Cinema and Background music → Cinema on warm and cold
  tiles. Time audible change, final GET and tile color separately. Drop an ACK
  and check that each effect receives at most one SET and color follows readback.
- Disconnect the laptop, then the controlling phone in separate trials. Leave
  the watch on Devices and reopen the phone app. Check for saved cards and no
  automatic redial by the app. Distinguish an independent peer reconnect.
  Pull down to reconnect, then interrupt an ordinary connection unexpectedly.
  Verify recovery without repeating the previous write.
- Confirm power-off only on an advertising headset. Check shutdown physically
  and verify no automatic reconnect. Cancel the confirmation in a second trial.
- Start discovery from Connected devices. Verify visibility from another host,
  stop pairing and check the headset leaves discovery. Repeat with a successful
  pairing and check the host list. Verify disabled states on unsupported models.
- Install over the old optimized watch build. Keep all three existing widgets,
  cycle screens and sizes, disconnect and reconnect the phone, then tap ANC
  and Cinema. Neither control may turn into the Devices shortcut. Check cold
  taps, missing values, conflicts and no replay after interrupted delivery.
- Check battery fill at low and high levels. Pull down at the top on each app.
  Check normal scrolling, watch swipe-back, rotary input and TalkBack refresh.
