# Local validation

## Sona Link 1.0.0 release candidate — 2026-12-13

Both optimized APKs report `io.github.oescal.sonydevicecenter`, version
`1.0.0` and code `2`. The phone requires API 31 and the watch requires API 30.
Both target API 37. The watch feature appears only in the watch APK.

| Local check | Result |
| --- | --- |
| JDK 21, `./build.sh --offline --continue --max-workers=2 --console=plain` | 217 passed across protocol (49), shared (8), phone (100), watch (45) and release tools (15) |
| Phone and watch lint | Zero issues in all four debug and release reports |
| APKs | Debug, optimized release and instrumentation APKs built for both devices |
| Optimized Wear integration | Phone capability and three distinct watch widget classes verified |
| Gallery | All 19 images matched the test renders. Links, alt text and widget resources passed validation |
| Firmware | The phone loader fetched the live catalogue from the renamed repository and matched the generated index |
| Release preflight | Source checks, actionlint, Gitleaks and whitespace checks passed |
| Isolated signing rehearsal | Both APKs built with one disposable key. The tag, signatures, package metadata and all five checksums passed verification |
| Simulated publication | Created and refreshed draft releases and tested the public release path. Rejected modified assets and replacement of a published release |

The configured release certificate fingerprint matches the two previously
signed 0.1.0 APKs. Production signing and publication run on GitHub Actions.
Instrumentation tests were compiled locally. Run the GitHub emulator jobs
on the release commit and complete the [hardware checklist](HARDWARE_TESTING.md)
on a paired phone, watch and headphones.

## Previous validation — 2026-12-12

Version 0.1.0 uses package `io.github.oescal.sonydevicecenter` on phone and watch.
The signed files in `dist/` predated these checks. The release APKs were
unsigned. Neither device was updated.

## Automated checks

| Check | Result |
| --- | --- |
| Sony protocol JVM tests | 46 passed |
| Wear shared contract tests | 8 passed |
| Phone controller, bridge, tiles and UI tests | 92 passed |
| Watch repository, service admission and renders | 45 passed |
| Release tooling tests | 10 passed |
| Total | **201 passed, 0 failed** |
| Phone/watch debug and release lint | Passed; all four reports have 0 issues |
| Phone/watch debug APKs | Built |
| Phone/watch R8-shrunk release APKs | Built unsigned in the module output directories |
| Phone Wear OS discovery | Verified `array/android_wear_capabilities` contains `sony_phone_v1` in the optimized phone APK |
| Phone/watch instrumentation APKs | Compiled; not executed |
| Native test renders | 19 phone and 23 watch/widget PNGs |
| Gallery | 16 PNGs, links, alt text and widget resource copies checked |
| Source whitespace | `git diff --check` passed |

The current build and visual checks use the project wrapper and local SDK.

~~~sh
./build.sh --continue --console=plain --max-workers=2
python3 tools/update_screenshots.py
python3 tools/update_screenshots.py --check
git diff --check
~~~

## Follow-up device controls and watch UI

| Change | Files | Local evidence | Physical check |
| --- | --- | --- | --- |
| Watch progress and clock warnings | Contract.kt, PhoneWearBridge.kt, WearRepository.kt, WatchApp.kt, HeadphoneWidgets.kt | A simulated lost reply completes through a matching receipt. Unrelated receipts cannot confirm a tap. Progress expires across multiple revisions. Rendered saved ANC and pending Ambient with icons. | Test paired delivery, temporary socket closure and launcher caching on both widget sizes. |
| Quiet phone recovery | HeadphoneController.kt, SonyProtocol.kt, SonySession.kt, DeviceCenterScreen.kt, HeadphoneTiles.kt, HeadphoneControllerTest.kt, UiRenderTest.kt | Simulated a missed ANC or Cinema GET, a silent Cinema feature, Bluetooth closure after a write and failed reconnection. A single missed response recovered on the same connection in under one second of virtual time. A replacement session only reads settings. The original watch result stays UNKNOWN. The quiet-reconnect render keeps both sections open. | Alternate modes on XM6 without leaving the phone app. Check the real delay, fresh selection and recovery after a failed reconnect. |
| Round watch widgets | HeadphoneWidgets.kt, widget provider XML, WatchRenderTest.kt, picker and gallery images | Rendered round mode buttons, both active states, pending and offline states, a long device name and compact alternatives. | Check the physical bezel, shortcut taps, text scaling and picker sizes. |
| ANC and Cinema indicators | HeadphoneTiles.kt, TilePresentation.kt, HeadphoneController.kt, AndroidBluetooth.kt, Contract.kt, PhoneWearBridge.kt, HeadphoneWidgets.kt, WearRepository.kt | Four tile listeners share one mode read. Test notifications turn ANC off while Cinema remains active. A passive watch request captures both readings before teardown. Widget renders show both selections. | Compare actual shade and watch refresh timing after external changes. Verify the app leaves intentionally disconnected headphones alone. |
| Cinema feedback | SonyProtocol.kt, SonySession.kt, HeadphoneController.kt, TilePresentation.kt | With Background Music already off and the final ACK dropped, the simulated tile sends one SET and reaches matching readback within 250 ms of virtual time. Active color can appear before persistence. | Measure audio and actual Android tile color separately. |
| Shutdown and discovery | Models.kt, PeripheralCommands.kt, SonyProtocol.kt, phone MainActivity.kt and DeviceCenterScreen.kt | Fixtures check the V2 function gate, user shutdown bytes, unconfirmed shutdown, pairing status preflight, readback and failed confirmation. Both phone dialogs require confirmation. | Verify shutdown, discoverability, pairing timeout and exit on XM6. |
| Host disconnect and retained cards | PreferencesStore.kt, HeadphoneController.kt, DisplayReadings.kt, DeviceCenterScreen.kt, PhoneWearBridge.kt | A dropped host connection produces a single disconnect write. Automatic reads stay paused. A separate unexpected drop recovers via GETs. Missing groups keep their previous values and stay marked as saved. | Distinguish phone redial from independent reconnects by a laptop or headset. |
| Watch widgets and reachability | HeadphoneWidgets.kt, WearRepository.kt, watch MainActivity.kt, build.sh, test_release_checks.py | The old optimized mapping merged the three widget implementations. The new build checks for three unique class identities. A delayed phone route, failed delivery and stale pending state are covered. | Update over an existing paired install and test each widget and size. |
| Visual controls and refresh | DeviceCenterScreen.kt, ic_power.xml, both ChargeIcon.kt files, WatchApp.kt, UiRenderTest.kt, WatchRenderTest.kt | Native fixture renders show charge levels and selected states. Pull gestures dispatch one refresh per app. | Verify rotary, round-screen edges, swipe-back and TalkBack. |

The protocol reference for the new controls is SonyHeadphonesClient
[Table 1](https://github.com/mos9527/SonyHeadphonesClient/blob/master/src/ProtocolV2T1.h)
and [Table 2](https://github.com/mos9527/SonyHeadphonesClient/blob/master/src/ProtocolV2T2.h).
Wire fixtures do not establish firmware support.

The follow-up audit added permanent tests for cases missed by the first 125
tests. Six new tests failed before the production fixes. They covered a tap
during a native firmware write, a valid connection transition, cold listening
and host snapshots, retaining other readings when the host list becomes empty,
and an out-of-order burst on the watch.

The Bluetooth fake closes on cancelled writes. In virtual time, a noise action
waited for the remaining 30 ms of the simulated write, skipped the missing
firmware response, and sent one SET. A separate test starts a new operation at
gate release and checks that its rejection cannot change the prior UNKNOWN
reply. The bridge test confirms a cold Cinema command, stalls publication and
checks the durable receipt after recreating the bridge.

## December 12 fixes

| Report | Implementation | Checks |
| --- | --- | --- |
| Tiles stayed disabled after a tap | `AndroidManifest.xml`, `SonyApplication.kt`, `HeadphoneTiles.kt`, `TilePresentation.kt` | Standard listening follows the visible shade. Four simulated Cinema and ANC taps in both orders reopen temporary sessions. Busy and missing readings stay tappable. Unsupported features remain disabled. |
| WH-1000XM6 EQ missing | `Commands.kt`, `SonyProtocol.kt`, `HeadphoneController.kt`, phone `MainActivity.kt` and `DeviceCenterScreen.kt` | Exercised both query layouts, preset-only replies, catalogue selection, fallback options and explicit GET recovery. Unknown curves cannot authorize Custom writes. |
| Cards too cluttered | `DeviceCenterScreen.kt`, `UiRenderTest.kt`, phone gallery | Tested independent disclosures, current summaries, pending status, entry to device details and EQ controls, narrow screens and slider drags. |
| Watch could not find the phone | `sony_wear_keep.xml`, `WearRepository.kt`, watch `MainActivity.kt`, `build.sh`, `test_release_checks.py` | Compared installed and rebuilt resource tables. Tested foreground capability recovery without dispatching a headset command. A missing capability blocks release export. |

## Additional regression checks

The next review reproduced four failures with temporary tests. All five
diagnostic cases now pass, including the full-discovery comparison. Permanent
tests also cover scoped watch reads and navigation.

| Finding | Changed implementation | Local evidence | Hardware follow-up |
| --- | --- | --- | --- |
| Refresh confirmation | `SonyProtocol.kt`, `HeadphoneController.kt`, `PhoneWearBridge.kt`, `WearRepository.kt` | Dropped every warm reply and one cold feature. Failed reads no longer confirm. Partial readings retain the last complete saved listening mode and its timestamp. | Interrupt real refreshes and check messages and saved ages. |
| Unfamiliar model | `SonyProtocol.kt` | A V2 service with an unrecognized model and a capability bitmap supplies ANC on both discovery paths. Without a bitmap the fake receives no noise GET or SET. | Test an unfamiliar model advertising a recognized Sony service. |
| Slider rollback | `MainActivity.kt` (phone), `HeadphoneController.kt`, `DeviceCenterScreen.kt` | Ambient and EQ roll back without an intermediate pending frame. A competing adjustment cannot replace an admitted one. Cancellation clears the target. | Try rapid adjustments, backgrounding and disconnection on a phone. |
| Repeated firmware GET | `SonyProtocol.kt` | An unsolicited noise notification during enrichment changes the mode and leaves the firmware GET count at one. | Trace setup while using the headset's physical controls. |
| Watch navigation | `WatchApp.kt`, `WearRepository.kt`, `Contract.kt`, `HeadphoneController.kt` | Tested cold and warm scopes, immediate taps, fresh re-entry, legacy refresh decoding and manual cooldown bypass. No background reconnect read. | Measure watch RPC count and tap latency on a paired phone and watch. |

The app waits 400 ms before starting an automatic detail read to allow a quick
tap to take priority. It uses a 30-second per-feature freshness window. Both
are UI scheduling choices. A mutation still needs its own precondition checks.
Once a scoped request has started, Bluetooth work stays serialized. Concurrent
commands are never queued for replay.

## Visual review

Native Compose/Glance renders were inspected before updating the gallery. The
review covered connected phone controls in light and dark themes, device details,
host rows, five- and ten-band EQ editors, pending and large-font states, watch noise
and device screens, and small/large round and squircle widgets. The 320 dp phone
fixtures include Bluetooth off, a long host name and both EQ layouts at enlarged
font sizes. Interaction tests cover slider state during an external update,
rejection and uncertainty, switching targets, releasing at the same value,
and using Refresh in a scrolled error message. Watch screens show the age of
recent readings while widgets use a compact absolute date.
The gallery checker validated all 16 clickable entries and that all six widget
picker images match their source renders. The Quick Settings gallery image is a
presentation preview using production tile-state logic, not Android System UI;
see [gallery provenance](../screenshots/README.md).

## Release optimization evaluation (O01)

Both release variants enable R8 and resource shrinking. The original O01
comparison below measured the same sources with both options off and on
before the follow-up audit fixes.

| APK | Unminified, unshrunk | R8 and resource shrinking | Size reduction |
| --- | ---: | ---: | ---: |
| Phone | 29,202,078 bytes | 2,840,511 bytes | 90.27% |
| Watch | 46,751,541 bytes | 3,146,290 bytes | 93.27% |

The earlier December 12 signed APKs were 2,865,235 bytes for the phone and 3,174,962
bytes for the watch. Those artifacts predate the current worktree.
At the earlier check both had one valid signer matching the certificate previously observed on
the phone and watch. Gradle reported deprecated features that need attention
before upgrading to Gradle 10. Size changes alone do not measure startup,
frame time or Bluetooth latency.

## What the tests establish

Protocol fixtures cover V1/V2 frames, checksums, fragmented/corrupt input, ACK
write stalls, terminal transport failures, missing ACKs, confirmed/missing
readback, no mutation replay, supported-versus-unknown listening effects, and
targeted cold feature reads. Controller and bridge tests cover delayed optional
enrichment, cold/warm watch operations, readback outcomes, stale session
snapshots, durable duplicate receipts, bounded receipt history, and publication
independent of the RPC result. Watch tests cover asynchronous cache ingestion,
revision ordering, request contention/admission, offline saved state, and
native control/widget renders.

These are local fixture tests, not device tests. A successful ACK alone is never
treated as confirmation; successful hardware changes require matching readback.
Commands whose results remain uncertain are not replayed. Lint is not a
dependency-vulnerability audit or penetration test.

## Device and transport checks still pending

On December 12, read-only ADB inspection of a Pixel 9a and Pixel Watch 5
confirmed the same app ID and signing certificate. The phone APK inspected
then matched the earlier signed `dist/` copy byte for byte. Its resource table lacked
`array/android_wear_capabilities`. Bluetooth permissions were granted. The
phone had both tiles configured. The new build still needs the following hardware checks.

- Actual secure RFCOMM connection and audible ANC/ambient/listening/EQ effects,
  especially tap-to-SET and tap-to-readback latency across cold and warm runs.
- Android Bluetooth permission dialogs, SCAN denied with CONNECT granted,
  active discovery, adapter interruption, pairing loss and recovery.
- Paired Wear Data Layer RPC/background binding, foreground-service lifetime,
  phone/watch process death, duplicate delivery, and real widget taps.
- Legacy WH-1000XM4/WF-1000XM4 controls, multipoint host changes, and competing
  controllers.
- Physical TalkBack, large font/rotary input, Wear OS launcher rendering, and
  the real widget renderer/System UI surface.

Use the [hardware checklist](HARDWARE_TESTING.md) to record device/headset model,
OS and firmware, Bluetooth mode, competing peers, and observed outcomes. Measure
socket connect, primary-control readiness, tap-to-SET, SET-to-readback,
watch-result latency, and audible effect separately; do not infer them from
virtual clocks or screenshots.
