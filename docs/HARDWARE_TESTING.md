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
4. In Standard, select every advertised EQ preset, then edit all ten bands at the
   limits and centre. Sound Connect should show −6, 0 and +6 dB as appropriate.
   Background Music/Cinema should lock editing without overwriting the curve.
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
