# Implementation review and implementation record — 2026-12-11

Review baseline: `f494857` (`feat(wear): add headphone companion app and widgets`), with a clean working tree before implementation. The findings and implementation order below describe that baseline. F01–F12 and V01–V06 have since been implemented in this working tree, and O01 was evaluated separately. The implementation record at the end maps every item to code, validation, and remaining hardware checks. Changes retain secure RFCOMM, truthful readback confirmation, and no replay after an uncertain command.

The largest avoidable delays are the full sequential initialization before controls become available, repeated broad refreshes before watch/tile actions, and waiting for state publication before returning watch results. A warm phone noise command already sends its SET directly; its unconditional 120 ms sleep occurs **after** the SET/ACK and delays confirmation, not the initial physical command. Actual Bluetooth connection time and audible DSP response still require a headset trace.

No ADB device was attached. None of the following establishes physical-headset compatibility or measured hardware speed. Security review covered source, manifests, message validation, transport limits, storage, and release scripts; it was not a penetration test or a complete dependency-advisory audit.

**Original review validation (before implementation)**

- All 91 existing JVM/Robolectric tests passed across protocol, shared contract, phone, and watch. Nine release-tool tests passed: 100 existing tests total.
- Seven additional temporary characterization tests reproduced the behaviors described below. They assert the current problematic behavior; implementations should turn these scenarios into regression tests asserting the corrected behavior.
- Phone and watch debug/release lint completed successfully; all four XML reports contained no issues.
- Screenshot gallery validation passed for 13 images. Existing phone light, connected-device dark, and watch noise renders were visually inspected. These are sample-state renders, not device captures.
- Diagnostic sources are currently in `/tmp/sony-review-tests/`, with `/tmp/sony-review-init.gradle`. They were injected into test source sets without editing production or existing test sources. Their scenarios are specified below so this handoff does not depend on temporary files surviving.

**Priority meanings:** P1 = fix first because it affects core operation or truthful confirmation; P2 = fix next for reliability, latency, or bounded resource use; P3 = measured optimization or visual polish. “Reproduced” means a deterministic fake-transport test, not a physical headset.

| ID | Priority | Finding | Evidence |
| --- | --- | --- | --- |
| F01 | P1 | Optional discovery blocks connection readiness | Source + 2,000 ms virtual-time reproduction |
| F02 | P1 | Watch and tile actions read unrelated settings before writing | Source + duplicate battery GET reproduction |
| F03 | P1 | A reader-side ACK write can hang the session indefinitely | Reproduced |
| F04 | P1 | Unknown listening-effect state is treated as Standard/off | Reproduced |
| F05 | P1 | Successful or uncertain writes are misclassified as failures/rejections | Reproduced |
| F06 | P2 | Cold watch results can claim a closed connection is live | Reproduced + source tracing |
| F07 | P2 | Watch RPC completion waits for unrelated Data Item publication | Source-confirmed blocking dependency |
| F08 | P2 | Excess persistence/publication/widget work, including UI-thread disk writes | Source + Android callback contract |
| F09 | P2 | Watch service can silently drop an action during completion | Source-confirmed lifecycle window; add service regression |
| F10 | P2 | Adapter changes are not observed; active discovery is not handled | Source; discovery impact requires hardware measurement |
| F11 | P2 | Authenticated Wear requests have unbounded worker admission | Defensive availability hardening; not an unauthenticated exploit |
| F12 | P2 | Pending slider state resets and feedback is easy to miss | Source; visual/interaction acceptance needed |
| O01 | P3 | Release builds disable shrinking/optimization | Measured optimization opportunity, not proof of Bluetooth delay |

**F01 — Make essential controls ready before optional discovery finishes**

Locations: [SonyProtocol.kt:29](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonyProtocol.kt:29), [SonyProtocol.kt:87](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonyProtocol.kt:87), [HeadphoneController.kt:100](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:100), [DeviceCenterScreen.kt:137](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/ui/DeviceCenterScreen.kt:137).

`initialize()` reads generation/capabilities, model, firmware, every candidate feature, and the preset catalog sequentially. `CONNECTED` is set only after all of it completes; the UI hides controls until then. Every missing reply can cost the session's 2,000 ms timeout. An optional firmware GET alone added exactly 2,000 ms in a fake with otherwise immediate replies. The controller's overall action timeout is 40 seconds, including up to 12 seconds for opening RFCOMM.

Implement separate safe handshake/capability discovery, required-feature reads, and optional enrichment. Keep model reads required when they determine a safe packet layout. Firmware, presets, host lists, and auto-off option catalogs must not delay an unrelated ANC action. Track readiness per feature; a connected control socket and a fully loaded page are different states. Cache immutable capability/catalog results per session; invalidate any cross-session cache by verified model/firmware and never use a cache to authorize an unsafe generation probe. Keep transient failures distinct from unsupported features.

For visible phone initialization, expose confirmed primary controls while optional details load. Schedule optional reads one at a time through the same session owner, giving an explicit user action the next safe request boundary. Do not parallelize RFCOMM requests: `SonySession` supports one response waiter. Do not hold the user-operation gate across the entire optional discovery pass. Cancel pending enrichment on target/session change. If an unsent user action waits behind one read, bind it to that session, bound its lifetime, and discard it on disconnect; never persist it for reconnect.

Acceptance: delay firmware, preset, host-list, and auto-off capability responses independently. Noise readiness and first noise SET must not wait for those unrelated responses. Unsupported features stay unavailable, and all existing V1/V2 safety tests pass. A disconnected/replaced session must not publish old enrichment results.

**F02 — Read only the state needed by the requested action**

Locations: [HeadphoneController.kt:94](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:94), [HeadphoneController.kt:211](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:211), [HeadphoneController.kt:244](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:244), [SonyProtocol.kt:302](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonyProtocol.kt:302).

`remote()` calls full `refresh()` before every command, even when `ensureConnected()` has just initialized and refreshed everything. A cold watch ANC operation issued two battery GETs in the diagnostic. Cold manual Refresh also duplicates a full read. Tiles call `refreshModes()`, reading Noise, BGM, and Cinema even for a noise-only toggle. These requests delay the first SET. Warm phone commands do not follow this broad pre-refresh path.

Add an explicit required-feature set: Noise/ambient -> NOISE; Listening/room -> every supported listening effect; Host/playback -> DEVICES. Reuse reads completed during this same connection/action. An explicit full Refresh can still refresh the full supported state once. Keep fresh precondition reads for toggle widgets and for values such as ambient/wind that a SET must preserve. Keep full device-list validation before host mutations.

The fixed post-SET waits are 120 ms for ordinary features, 150 ms for listening, and 500 ms before the first host-list check. Prefer a valid, settled, post-write matching notification or an immediate bounded GET, followed by bounded backoff if DSP state is still changing. ACK alone is never confirmation. Do not remove transition validation or indiscriminately shorten the 2-second response timeout. Stop polling on confirmed success, rejection, transport failure, or deadline; avoid the redundant fourth read currently performed after three unsuccessful reads.

Acceptance: assert the command sequence, not wall-clock sleep alone. Cold and warm ANC paths must omit EQ/DSEE/host/catalog queries; listening must still verify both supported effects. With an immediate fake, there should be no mandatory 120/150/500 ms floor before a valid confirmation. Test interim noise notifications, delayed settling, rejected writes, and externally changed widget state. Every mutation is sent at most once.

**F03 — Bound reader-side ACK writes and fail the whole broken session**

Locations: [SonySession.kt:40](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonySession.kt:40), [SonySession.kt:53](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonySession.kt:53), [AndroidBluetooth.kt:56](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/AndroidBluetooth.kt:56).

The reader awaits `writeFrame(ACK)` outside any timeout. If that native write stalls, it owns `writes` indefinitely and never delivers the response. Timing out the requesting coroutine does not cancel this separate reader coroutine. In the diagnostic the request timed out, another 5 seconds elapsed, yet the transport was still open and `failure` was null. The app can remain apparently connected while future commands time out too.

Apply a bounded write deadline to ACKs and other transport writes. A transport write timeout must close the socket, mark the session terminal, fail all waiters, and publish an actionable failure. Handle a write-timeout exception as a transport failure: the current catch excludes every `CancellationException`, including `TimeoutCancellationException`, from `failure`. Preserve normal explicit-close cancellation behavior. Install failure observation as soon as the session exists and avoid publishing CONNECTED for a session already failed during initialization. Keep reader and writer able to run concurrently; replacing the pool with one blocking I/O thread would deadlock reads against writes.

Acceptance: a fake whose ACK `write()` never resumes must cause bounded closure and a non-null failure; pending commands complete, the controller becomes disconnected, and a fresh user Connect can work. Also test a blocked SET write, close during read, and a normal idle read that must remain valid.

**F04 — Do not infer Standard/off from a missing supported effect**

Locations: [Models.kt:70](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/Models.kt:70), [SonyProtocol.kt:328](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonyProtocol.kt:328), [SonyProtocol.kt:341](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonyProtocol.kt:341).

If BGM is advertised but its initial read fails, `bgm == null` and `unavailable` contains BGM. A successful `cinema == false` read nevertheless produces `listeningMode == STANDARD` and `listeningAvailable == true`. `setListening()` builds its required-feature list from non-null values, omitting BGM, and can report Standard confirmed after only disabling Cinema. The diagnostic reproduced this with zero BGM SETs. Selecting Cinema can similarly omit disabling an unknown active BGM effect. EQ guards also allow null/Standard without proving all supported effects are off.

Represent supported/unsupported/unknown-or-failed separately from on/off values. Compute a confirmed listening mode only when every supported relevant effect has a valid current value. An unsupported effect may be excluded; an advertised-but-unreadable effect must not be excluded. Reject or resolve the missing required reads before any transition. Enable EQ only after Standard is confirmed, except on profiles that genuinely lack listening effects. Handle the invalid both-enabled state explicitly.

Acceptance: advertised BGM + failed BGM read + Cinema=false must not display confirmed Standard, enable EQ writes, or confirm a transition that omits BGM. Test the symmetric Cinema failure, genuinely BGM-only/Cinema-only models, and legacy models with neither effect.

**F05 — Preserve the difference between confirmed, rejected, and unknown outcomes**

Locations: [SonyProtocol.kt:302](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonyProtocol.kt:302), [SonyProtocol.kt:346](/home/escaleira/Desktop/my_projects/sony-device-center-android/sony-protocol/src/main/kotlin/io/github/oescal/sony/protocol/SonyProtocol.kt:346), [HeadphoneController.kt:155](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:155), [HeadphoneController.kt:237](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:237).

The protocol catches a missing-ACK timeout, reads the actual setting, then rethrows even when readback matches the requested value. This was reproduced: ambient was confirmed by GET, but the operation still threw a timeout. Conversely, when SET was emitted and both ACK and readback were lost, `remote()` returned REJECTED rather than UNKNOWN. Boolean controller results discard the information needed to distinguish these cases. A post-confirmation preferences error can also turn a successful hardware operation into a reported failure.

Introduce typed operation results/errors with mutation-dispatch status and readback evidence. For a sent SET, successful authoritative readback can confirm the requested state despite a missing ACK. If the result cannot be established, return UNKNOWN and request a read-only refresh. Use REJECTED for precondition/validation failures, explicit device rejection, or authoritative failure to reach the desired state after the bounded settling window. Never continue remaining SETs in a multi-write transition after an uncertain earlier SET; read and report the full effect state. Treat persistence/publication failures separately from the already confirmed hardware result. Preserve durable receipts before mutation.

Acceptance: no ACK + matching readback -> CONFIRMED, exactly one SET; no ACK + no readback -> UNKNOWN, exactly one SET; explicit refusal -> REJECTED; failed validation -> no SET; successful write + failed local state persistence -> truthful hardware result with a separate persistence error. Apply these semantics consistently to phone, tiles, watch, listening transitions, and host actions. Do not claim a controlling-phone disconnect succeeded solely because the link disappeared.

**F06 — Separate captured values from current connection status and observation time**

Locations: [HeadphoneController.kt:233](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:233), [PhoneWearBridge.kt:12](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/wear/PhoneWearBridge.kt:12), [PhoneWearBridge.kt:35](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/wear/PhoneWearBridge.kt:35).

Capturing values before a temporary session closes is correct, but `RemoteReply` also captures CONNECTED. `perform()` then closes the session; the bridge subsequently assigns a newer revision to the captured CONNECTED state. The diagnostic returned CONNECTED while the actual controller was DISCONNECTED and the transport was closed. Depending on collector ordering, this can supersede the genuine disconnect publication. In addition, `observedAt` is set to the current time on every connected-state publication, including UI/pending/error changes unrelated to a new device reading.

Return captured confirmed feature values together with the actual final session status. Store real observation timestamps when data is received, independently from publication revision/time. Use feature timestamps where targeted refreshes create mixed-age snapshots; at minimum never label unrelated cached values newly observed. Ensure connection transitions and RPC results pass through one ordered snapshot publication path so an old capture cannot resurrect a closed session. Keep current values when transitioning to Saved.

Acceptance: after a cold watch operation, retain confirmed values and their observation times but set connected=false. Race the controller collector against RPC completion in both orders; neither order may publish a newer stale connected=true state. Pending/error-only changes must not advance observation time. Changing headphones clears values for the previous target.

**F07 — Return the watch receipt independently of Data Item publication**

Location: [PhoneWearBridge.kt:46](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/wear/PhoneWearBridge.kt:46), especially lines 71–76.

After the result receipt is persisted, `handle()` still awaits `publish(snapshot)` under the publication mutex. A slow/stalled `putDataItem().await()` or an earlier publication delays the RPC even though Bluetooth work is finished. It can exhaust the listener's 40-second deadline and present an uncertain result for an already confirmed operation. `runCatching` catches errors, not elapsed time.

Return the durable receipt promptly. Hand the latest snapshot to one bounded, coalescing, application-owned publisher with its own deadline. Preserve ordering from F06. Do not launch an unlimited coroutine per update, and do not move the pre-mutation receipt write off the required durability path. The RPC itself already carries the result snapshot, so delayed state dissemination must not delay acknowledgement to the initiating watch.

Acceptance: make the publisher block indefinitely while a fake headset confirms promptly. The RPC still returns the persisted confirmed result promptly, duplicate delivery returns the same receipt without another SET, and publication failure leaves no unbounded task backlog.

**F08 — Remove redundant state I/O and UI-thread persistence**

Locations: [SonyApplication.kt:17](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/SonyApplication.kt:17), [PhoneWearBridge.kt:35](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/wear/PhoneWearBridge.kt:35), [HeadphoneController.kt:116](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:116), [WearRepository.kt:41](/home/escaleira/Desktop/my_projects/sony-device-center-android/wear/src/main/java/io/github/oescal/sonydevicecenter/wear/WearRepository.kt:41), [WearRepository.kt:59](/home/escaleira/Desktop/my_projects/sony-device-center-android/wear/src/main/java/io/github/oescal/sonydevicecenter/wear/WearRepository.kt:59).

Every collected phone `AppState` creates a new revision, synchronous SharedPreferences commit, and urgent Data Item, including changes to EQ/firmware that are absent from the watch projection. The controller also saves noise/listening preferences for every full headphone snapshot and again after operations. On the watch, both an in-process DataClient listener and a listener service accept state; equality is not rejected because the revision check uses `<`, not duplicate suppression. Each accepted copy commits preferences and requests updates for all three widgets. The in-process listener uses the default main-thread callback and calls `accept()` directly, so its `commit()` blocks the UI. Android documents that default callback behavior in the [Data Layer overview](https://developer.android.com/training/wearables/data/overview).

Compare meaningful watch-visible content before generating a revision. Coalesce intermediate discovery updates while promptly publishing changed target, access, pending, result, and disconnect state. Keep synchronous durable request receipts separate from ordinary snapshot caching. Route watch decode/persistence through a bounded IO coroutine/worker, serialize updates, suppress identical origin/revision/content duplicates, and update widgets only when relevant presentation changes. Keep the highest revision under out-of-order delivery. Persist phone settings only when their per-device persisted projection changes; do not make UI state propagation wait for earlier disk writes.

Acceptance: an EQ-only change emits no watch snapshot; duplicate delivery causes one cache write/invalidation; a burst has a bounded work count and retains the latest snapshot. Use StrictMode or an injected storage seam to prove no listener disk writes run on the main thread. Ensure final pending=false/disconnect updates are not lost through conflation.

**F09 — Close the watch request-service completion race**

Locations: [WatchRequestService.kt:15](/home/escaleira/Desktop/my_projects/sony-device-center-android/wear/src/main/java/io/github/oescal/sonydevicecenter/wear/WatchRequestService.kt:15), [WearRepository.kt:100](/home/escaleira/Desktop/my_projects/sony-device-center-android/wear/src/main/java/io/github/oescal/sonydevicecenter/wear/WearRepository.kt:100), [wear MainActivity.kt:18](/home/escaleira/Desktop/my_projects/sony-device-center-android/wear/src/main/java/io/github/oescal/sonydevicecenter/wear/MainActivity.kt:18), [WatchApp.kt:27](/home/escaleira/Desktop/my_projects/sony-device-center-android/wear/src/main/java/io/github/oescal/sonydevicecenter/wear/WatchApp.kt:27).

The repository sets busy=false before awaiting its final widget updates. Until the service's coroutine returns and stops, its `running` flag remains true. A newly enabled button can start another command, and `onStartCommand()` silently returns without executing it or showing Busy. The initial screen also requests Refresh both from `onResume()` and `LaunchedEffect(screen)`; reachability can request a third refresh. Service start exceptions propagate from `launchRequest()` without UI recovery.

Use one request admission/ownership state across the service and repository. Make accepted/busy/failed-to-start outcomes explicit and keep controls consistent with it. Finish request ownership before enabling another action; ensure an old completion cannot stop a newer service request (use startId-aware stopping or an equivalent serialized owner). Coalesce duplicate read-only refresh triggers. Bound and catch foreground-service start failures and show a recoverable status. Preserve no persistent command queue and no automatic mutation retries.

Acceptance: pause final widget invalidation, submit a second command, and prove it is either explicitly Busy or executed exactly once after valid admission, never silently lost. Cover activity resume plus first composition, rapid widget taps, service start failure, service destruction, and timeout cleanup. All started Tasks/services must finish or stop within their documented budget.

**F10 — React to adapter state, and handle discovery without breaking permissions**

Locations: [AndroidBluetooth.kt:36](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/AndroidBluetooth.kt:36), [HeadphoneController.kt:57](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/HeadphoneController.kt:57), [MainActivity.kt:40](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/MainActivity.kt:40), [phone AndroidManifest.xml:4](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/AndroidManifest.xml:4).

Access/bonded-device state is refreshed on lifecycle entry or commands, with no adapter/bond event observer. Bluetooth toggled while the activity remains started can leave stale buttons/status; the session-failure path also closes without refreshing Access. `open()` never cancels discovery. Android states that discovery slows connection and increases latency, and recommends cancellation before connect. This factor is conditional: the source does not prove discovery was active during the user's delay. [BluetoothAdapter documentation](https://developer.android.com/reference/android/bluetooth/BluetoothAdapter#cancelDiscovery()).

Observe relevant adapter/bond changes with lifecycle-safe registration and feed them through the controller's single session owner. Update Access immediately, close on Bluetooth off or lost permission, refresh selection/paired state on relevant bond changes, and allow explicit recovery when ready. Do not replay a failed command after Bluetooth returns.

For discovery cancellation, account for Android 12+ `BLUETOOTH_SCAN`; currently only CONNECT is declared/requested. Add a narrowly explained optional SCAN permission flow if implementing cancellation, check it before calling the API, and preserve paired-device control when CONNECT is granted but SCAN is denied. Never add an unconditional protected call or use insecure RFCOMM/channel-number reflection as a speed workaround. Move socket creation/binder work to an appropriate dispatcher if profiling shows main-thread cost.

Acceptance: adapter off/on while activity remains started, permission denial/revocation, unpairing, and only-CONNECT-granted cases update correctly without SecurityException. Measure discovery-active versus discovery-idle connection times on actual hardware before claiming a speed improvement. Keep immediate session release as the baseline lifecycle policy; any short reconnect grace period needs separate battery/lifecycle measurements and must not become a permanent background connection.

**F11 — Bound authenticated peer workload and retain existing security boundaries**

Locations: [PhoneWearListenerService.kt:14](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/wear/PhoneWearListenerService.kt:14), [PhoneWearBridge.kt:66](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/wear/PhoneWearBridge.kt:66), [Contract.kt:54](/home/escaleira/Desktop/my_projects/sony-device-center-android/wear-shared/src/main/kotlin/io/github/oescal/sony/wear/Contract.kt:54), [AndroidBluetooth.kt:80](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/data/AndroidBluetooth.kt:80).

The phone listener uses `newCachedThreadPool()` and allocates/schedules work before decoding and reaching the bridge gate. A buggy or compromised matching watch can cause unbounded thread admission. Receipt storage is time-pruned but has no count bound, and pruning commits once per expired entry. The 64 KiB codec limit is useful but comes after worker admission. This is availability hardening within an authenticated trust relationship, not evidence that arbitrary apps can control headphones.

Use bounded admission and a bounded executor/structured scope, reject oversized input before scheduling expensive work, and return a completed Busy/error task when saturated. Do not put an unbounded queue behind a fixed-size pool. Bound retained receipt count without evicting valid-window tombstones: reject new work if the safe bound is exhausted. Batch expired receipt cleanup in one checked commit. Ensure the bounded Bluetooth transport still has independent reader/writer capacity and cancellation always closes blocked I/O. Align host/string/list decode limits with the shared codec, and reject malformed input before persistence or device mutation.

Retain secure RFCOMM, bonded-device selection, package/signature-scoped Data Layer, immutable PendingIntents, non-exported action services, privileged tile/widget binding permissions, backup exclusions, command age/target validation, and durable deduplication. No high-confidence unauthenticated command-injection or credential-leak issue was found in the inspected source. The exported WearableListenerService is not by itself a vulnerability: [Google documents matching package/signature enforcement](https://developer.android.com/training/wearables/data/overview). Do not break Data Layer by disabling its required exported listener or adding an unrelated permission.

Acceptance: oversized/malformed requests, concurrent floods, saturated admission, and receipt-limit exhaustion stay bounded and emit no unintended SETs. Duplicate requests after process recreation never replay. Confirm release manifests remain non-debuggable and backup rules continue to exclude identifiers. New diagnostic logs must redact device names/MACs, payloads, and host lists by default. Dependency-advisory checks can be added separately; do not claim clean CVEs from lint results.

**F12 — Keep requested UI values visible until the result is resolved**

Locations: [DeviceCenterScreen.kt:65](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/ui/DeviceCenterScreen.kt:65), [DeviceCenterScreen.kt:91](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/ui/DeviceCenterScreen.kt:91), [DeviceCenterScreen.kt:287](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/src/main/java/io/github/oescal/sonydevicecenter/ui/DeviceCenterScreen.kt:287).

`BandSlider` resets preview and `SliderState.value` whenever `enabled` changes. Sending any command sets global pending, making enabled=false and snapping the slider back to the old confirmed value. Later readback moves it again. Combined with a spinner/error only at the top of a long page, this can look like an ignored or slow change, especially in the EQ editor.

Keep confirmed value, editing draft, and pending requested value separate. Reset a draft on target/layout change or resolved confirmation/failure, not merely when disabled. Show the pending target and progress next to the affected slider/mode/switch while preserving truthful confirmed-state semantics. Keep the global summary compact and accessible, and present errors near the affected control or in a visible Snackbar with an appropriate refresh/recovery action. Never label the optimistic target Confirmed. Navigation, expansion, and reading other cards need not be disabled by an in-flight mutation; competing writes must still obey admission rules.

Acceptance: release ambient/EQ sliders, pause the transport, and verify the requested value stays visible with pending status. Test rejection rollback, uncertainty, external notifications, target change, large font, TalkBack, and a scrolled-away error. Releasing at the existing confirmed value should emit no unnecessary SET. Preserve the final value rather than emitting writes for every drag frame.

**O01 — Profile an optimized release build after fixing protocol latency**

Locations: [app/build.gradle.kts:43](/home/escaleira/Desktop/my_projects/sony-device-center-android/app/build.gradle.kts:43) and [wear/build.gradle.kts:25](/home/escaleira/Desktop/my_projects/sony-device-center-android/wear/build.gradle.kts:25).

Both release variants use `isMinifyEnabled = false`. Enable/test release R8 optimization and resource shrinking as a separate change, preserving required Glance, serialization, manifest-service, and reflection behavior. Compare startup/frame timing and APK size before/after; generate an app-specific Baseline Profile only with runnable benchmark coverage. This can improve app/UI cost, but does not remove RFCOMM/GET latency and is not a security substitute. [Android Compose performance guidance](https://developer.android.com/develop/ui/compose/performance).

**Visual improvements to implement**

| ID | Change | Concrete acceptance criterion |
| --- | --- | --- |
| V01 | Replace the always-visible marketing hero with a compact connected-device header. Keep the larger introduction only for initial setup. Show model, battery, and connection status; put firmware, change-device, and disconnect in a details/overflow area. | Noise controls appear in the first normal-size phone viewport. Maintain readable disconnect styling and reachable actions at large text sizes. |
| V02 | Order connected content as Noise control, Listening mode, Equalizer, Connected devices, and Audio features. Use direct headings instead of “Your surroundings”/“The finer details”; reduce decorative subtitles. | ANC/Ambient/Off are the first settings, with stable positions while other data loads. Preserve an adaptive two-column layout for expanded windows. |
| V03 | Show connection stages and feature-local pending/error states. Distinguish connecting, reading primary controls, ready, and loading optional settings. Provide cancellation while connecting without treating cancellation as a device rejection. | The user can see what is pending without scrolling to the top, and a stalled optional feature does not hide usable controls. Combine with F01/F12. |
| V04 | Give the EQ graph a marked 0 dB baseline and frequency/value labels; use a clear curve or centered bars. Put preset choice in a compact menu/selector when many presets exist. Keep the band editor expandable. | Zero gain looks neutral; positive and negative gains are distinguishable; all five/ten bands remain accessible on narrow/large-font layouts. |
| V05 | Simplify host rows: name, connection status, audio-source badge, and an explicit audio action. Put MAC addresses in optional details. Make mode controls proper single-selection groups and switch rows consistently accessible. | TalkBack announces group, selected state, label, and disabled reason. Use `selectableGroup`/correct selection semantics rather than only overriding RadioButton role on a ToggleButton. Retain at least existing 48 dp phone targets. [Android radio-button guidance](https://developer.android.com/develop/ui/compose/components/radio-button). |
| V06 | Replace hard-coded “Pixel” with “phone” or an actually resolved device name. Keep the watch header short, show feature-local progress, and avoid sending a command for the already-selected mode/room. Make stale age truthful as time passes. | Small round screens keep the primary action visible; watch status distinguishes phone reachability from a live headphone control session. Use a visible-screen minute ticker or an absolute last-read time; widgets must not show a permanently frozen relative age as if current. No periodic Bluetooth polling. |

Keep dynamic light/dark colors. Do not replace native controls with images or use color alone for selected/pending/error states. Move Quick Settings installation and licenses into a secondary setup/about area while preserving discoverability. Use resource strings with stable protocol enums rather than storing localized labels as identifiers. Keep current support for narrow/expanded phones and Wear OS 3+; Wear OS 7 widgets remain conditional.

**Original implementation order (followed for this implementation)**

1. Read the referenced files, existing tests, README, and hardware checklist. Check `git status` and preserve unrelated edits. Add focused regression tests for F03, F04, and F05 before modifying behavior. Do not rewrite wire layouts or generation detection.
2. Fix bounded transport failure handling (F03), explicit capability/availability modeling (F04), and typed operation outcomes (F05). Make source/enum changes compile through phone, tile, shared contract, and watch consumers. Keep existing wire fixtures unchanged unless a primary protocol reference and a new fixture justify a change.
3. Implement required-feature discovery/refresh (F01/F02), retaining one session and one request at a time. Add a testable monotonic timing hook for connect start/end, handshake, feature GET, SET dispatch, ACK, readback, controller result, and watch RPC result. Do not record private payloads or addresses. Use the measurements to tune bounded readback backoff.
4. Fix final snapshot status/time/order (F06), remove publication from the RPC critical path (F07), then coalesce/move state persistence off the UI thread (F08). Preserve durable receipt ordering and exactly-once mutation admission. Version/migrate the shared codec if snapshot/outcome representation changes; add backward/default-field tests.
5. Fix watch service admission/lifecycle (F09), adapter/permission recovery and optional discovery handling (F10), and bounded peer workload (F11). Add targeted service/controller tests; do not queue mutations for later connectivity.
6. Implement F12 and V01–V06 in small UI changes. Render phone light/dark, narrow/expanded, large-font, permission/offline/connecting/pending/error, ten/five-band EQ, and long host-name fixtures. Render small/large round watch screens and both widget sizes. Run interaction/semantics checks, not just screenshot-file existence checks. Update the gallery only after inspecting the new renders.
7. Evaluate O01 separately with release build/runtime checks. Do not mix dependency upgrades, packet changes, and UI redesign in one change. Keep warnings or unsupported renderer behavior explicit if release shrinking cannot yet be verified.
8. Run the existing verification and the new regressions. Update docs/VALIDATION.md with actual new results, recording hardware checks as Not tested until a device is available. Report remaining failures rather than marking this checklist complete merely because compilation passes.

**Required regression scenarios**

| Scenario | Expected fixed behavior |
| --- | --- |
| Optional firmware GET never answers; noise GET is immediate | Primary noise controls do not wait 2 seconds for firmware |
| Cold watch ANC command | One necessary initialization/read sequence; no duplicate full refresh/battery GET |
| Reader ACK write stalls | Bounded close, waiter failure, controller disconnected |
| BGM advertised but unreadable; Cinema=false | No confirmed Standard, unsafe listening transition, or EQ edit |
| SET applied; ACK missing; GET matches | CONFIRMED; one SET |
| SET sent; ACK and GET missing | UNKNOWN; one SET; refresh offered without replay |
| Cold operation completes and closes | Confirmed values retained; connected=false; real observation time retained |
| Data Item publisher stalls | RPC returns durable result independently; bounded background work |
| Same snapshot delivered through both listeners | One persistence/invalidation; no main-thread disk commit |
| New watch action arrives during final widget update | Explicit Busy or valid exactly-once admission; no silent drop |
| Adapter off/on while activity stays started | Accurate access/session state and explicit recovery without replay |
| Nearby CONNECT granted but SCAN denied | Paired controls remain usable; no protected-call crash |
| Flood/oversized/malformed/replayed watch requests | Bounded resources; no unintended or duplicate device mutations |
| Slider committed with slow readback | Pending requested value stays visible; truthful confirmation/rollback |

**Verification commands and hardware measurements**

Use JDK 21, the repository's SDK/tool versions, and writable caches. The following environment worked in this review; `/tmp` paths are environment-specific and should be checked before reuse:

```bash
export JAVA_HOME=/tmp/sony-jdk21/jdk-21.0.13.1+2
export ANDROID_HOME=/opt/android-sdk
export GRADLE_USER_HOME=/tmp/sony-android-gradle
export ANDROID_USER_HOME=/tmp/sony-android-user
./build.sh --console=plain --max-workers=2
python3 tools/update_screenshots.py --check
git diff --check
```

At the original review baseline, unit-test tasks, four lint tasks, release-tool tests, and the gallery check were run separately. During this implementation, the complete `build.sh` acceptance suite was subsequently run after the final code changes and passed, including APK and instrumentation APK assembly.

For hardware, record commit/APK, phone/watch OS, headset model/firmware, Classic/LE mode, multipoint peers, and whether discovery/another controller is active. Measure at least ten cold connections and twenty warm noise changes per relevant configuration; report median and p95 separately for socket connect, primary-control readiness, tap-to-SET, SET-to-readback, tap-to-watch-result, and audible effect if observable. Test phone UI, cold/warm tiles, and cold/warm watch independently. Include Bluetooth interruption, process death, competing controllers, and the supported legacy-model cases from `docs/HARDWARE_TESTING.md`. Do not claim an audible improvement from a fake clock or a screenshot.

**Implementation checklist and evidence**

| ID | Changed files | Local validation | Remaining hardware check |
| --- | --- | --- | --- |
| F01 | `SonySession.kt`, `SonyProtocol.kt`, `ControlTiming.kt`, `HeadphoneController.kt`, `DeviceCenterScreen.kt` | A simulated native write completes before the action proceeds. An unanswered optional GET adds no reply wait. The action sends a single SET. | Compare cold connection and primary-control readiness on supported headsets. |
| F02 | `SonyProtocol.kt`, `HeadphoneController.kt`, `MainActivity.kt` (phone), `PhoneWearBridge.kt` | Protocol/controller tests cover targeted cold/warm feature reads and watch operations without unrelated full refreshes. | Exercise cold/warm phone, tile, and watch commands over real RFCOMM. |
| F03 | `SonySession.kt`, `AndroidBluetooth.kt` | Protocol tests stall reader ACK/native writes and verify bounded failure, close, and waiter completion. | Interrupt and stall a real Bluetooth transport; confirm session release. |
| F04 | `Models.kt`, `SonyProtocol.kt`, `DeviceCenterScreen.kt` | Protocol/UI tests cover supported versus unknown listening effects and fail-closed EQ/mode controls. | Check legacy and current headset models, including unreadable BGM/Cinema combinations. |
| F05 | `SonyProtocol.kt`, `HeadphoneController.kt`, `PhoneWearBridge.kt` | HeadphoneControllerTest forces a second admission at gate release and verifies that the first UNKNOWN reply survives. Protocol tests cover readback and no replay. | Verify ACK loss and readback behavior on a headset; ensure retry is a read only. |
| F06 | `HeadphoneController.kt`, `Contract.kt`, `PhoneWearBridge.kt` | PhoneWearBridgeTest covers connecting with primary data, live to closed ordering, targeted listening and host captures, an empty host list, and retained observation times. | Verify snapshot order and connection truth across real Data Layer delivery and process recreation. |
| F07 | `PhoneWearBridge.kt`, `PhoneWearListenerService.kt` | A simulated Cinema command confirms despite a stalled publisher. A recreated bridge returns its durable receipt without opening a second session. | Exercise real Wear RPC while Data Layer publication is delayed or unavailable. |
| F08 | `PhoneWearBridge.kt`, `WearRepository.kt`, `WatchDataListenerService.kt` | WearRepositoryTest delivers revision 100 followed by 80 older deliveries and malformed input. The newest disconnected state survives cache recreation. Background callback and persistence dispatch checked in source. | Confirm callback, storage, and widget behavior on a physical phone/watch pair. |
| F09 | `WatchRequestService.kt`, `WearRepository.kt`, `WatchRequestAdmissionTest.kt` | Watch service/repository tests verify bounded admission and explicit Busy rather than a silently dropped action. | Test foreground-service lifetime, rapid taps, process death, and delivery on Wear OS. |
| F10 | `AndroidBluetooth.kt`, `AndroidManifest.xml`, `SonyApplication.kt`, `MainActivity.kt`, `HeadphoneController.kt` | Debug/release lint and controller tests pass; scan cancellation is permission-guarded and adapter/bond lifecycle is observed. | Test CONNECT-only permission, SCAN denial, discovery, adapter off/on, revocation, unpairing, and reconnection. |
| F11 | `PhoneWearListenerService.kt`, `PhoneWearBridge.kt`, `Contract.kt`, `PeripheralCommands.kt`, `AndroidBluetooth.kt` | Contract/bridge/controller tests cover size and field limits, bounded workers/receipts, duplicate suppression, and bounded Bluetooth I/O. | Flood and malformed-request checks against a real paired Data Layer service; confirm no unintended SET. |
| F12 | `DeviceCenterScreen.kt`, `UiRenderTest.kt` | Ambient and EQ tests verify the thumb and requested value during an external update, rollback on rejection or uncertainty, a target change, same-value release, and scrolled Refresh. | Test slow readback, rollback/unknown result, large text, TalkBack, and scrolled errors on device. |
| V01 | `DeviceCenterScreen.kt`, `UiRenderTest.kt`, `screenshots/phone-*.png` | Connected-device light/dark and detail renders inspected; gallery regenerated and checked. | Verify first viewport and large-font action reachability on physical phone sizes. |
| V02 | `DeviceCenterScreen.kt`, `UiRenderTest.kt`, `screenshots/phone-light.png`, `screenshots/phone-dark.png` | Noise-first order, section stability, and adaptive phone renders inspected. | Check narrow and expanded physical windows with live settings. |
| V03 | `DeviceCenterScreen.kt`, `HeadphoneController.kt`, `UiRenderTest.kt` | Connection cancellation releases the controller gate. Pending noise no longer shows EQ progress. Connecting, offline, pending and error fixtures rendered. | Confirm progress timing and cancellation under real connect/read stalls. |
| V04 | `DeviceCenterScreen.kt`, `UiRenderTest.kt`, `screenshots/phone-light.png` | Five- and ten-band EQ editors rendered at 320 dp and enlarged font sizes. Tests scroll to the lowest and highest bands and check the neutral baseline. | Verify five/ten-band models, value labels, and editing at large font on phone. |
| V05 | `DeviceCenterScreen.kt`, `UiRenderTest.kt` | Mode selection and switch reasons checked. A narrow, large-font host fixture verifies a long device name, explicit audio action, and hidden and revealed MAC address. | Verify TalkBack announcements and 48 dp targets on device. |
| V06 | `WatchApp.kt`, `HeadphoneWidgets.kt`, `WearRepository.kt`, `WatchRequestService.kt`, `MainActivity.kt` (watch), `strings.xml`, `WatchRenderTest.kt`, screenshots | A watch render test advances the displayed feature age by one minute without a request. Round and squircle widgets use compact calendar dates. | Test actual round/squircle launcher widgets, taps, rotary/TalkBack, and phone reachability versus headset-session status. |
| O01 | `app/build.gradle.kts`, `wear/build.gradle.kts` | R8 and resource shrinking enabled. Original size comparison and current build results are recorded in VALIDATION.md. | Measure startup/frame time on phone/watch; size results do not prove runtime speed or Bluetooth latency. |

The December 12 run passed 160 JVM, Robolectric and release-tool tests. The
[additional regression checks](VALIDATION.md#additional-regression-checks)
cover refresh outcomes, unknown models, slider rollback, firmware reads and
watch navigation. All four phone and watch debug and release lint reports
have zero issues. Debug, optimized release and instrumentation APKs compiled.
Native renders and the 13-image gallery passed checks. The
[December 12 fixes](VALIDATION.md#december-12-fixes) include the phone APK
capability check, tile recovery, XM6 EQ and collapsible cards. The updated
APKs still require live phone, watch and headset validation.

> Run the checks in `docs/HARDWARE_TESTING.md` using supported phone, Wear OS watch, and Sony headset models. Record OS/firmware and commit, then report separate median and p95 for cold socket connect, primary-control readiness, warm tap-to-SET, SET-to-readback, and watch RPC. Verify secure RFCOMM, truthful confirmation, and exactly-once behavior under dropped ACKs, app/process interruption, adapter changes, and duplicate Wear delivery. Do not replay an uncertain mutation or claim latency/audible improvement without measurements. Reopen only the checklist rows that fail and attach device evidence.
