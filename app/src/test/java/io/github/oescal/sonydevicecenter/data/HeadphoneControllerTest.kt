package io.github.oescal.sonydevicecenter.data

import io.github.oescal.sony.protocol.*
import io.github.oescal.sony.wear.Action
import io.github.oescal.sony.wear.Outcome
import io.github.oescal.sony.wear.RefreshScope
import io.github.oescal.sonydevicecenter.tiles.TileStatus
import io.github.oescal.sonydevicecenter.tiles.presentation
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HeadphoneControllerTest {
    private fun watch(action: io.github.oescal.sony.wear.Action = io.github.oescal.sony.wear.Action.NOISE) =
        io.github.oescal.sony.wear.Command(id="request-1",target=headphones.address,createdAt=System.currentTimeMillis(),
            action=action,noise=io.github.oescal.sony.wear.NoiseMode.ANC)
    @Test fun watchColdOperationCapturesConfirmedStateBeforeSessionCloses() = runTest {
        val wire=BatteryOnlyWire(modes=true)
        val controller=modeController(wire,backgroundScope)
        val reply=controller.remote(watch())
        assertEquals(io.github.oescal.sony.wear.Outcome.CONFIRMED,reply.outcome)
        assertEquals(NoiseMode.ANC,reply.state.headphone.noise?.mode)
        assertNull(reply.state.headphone.battery)
        assertEquals(2,wire.payloads.count { it[0].toInt() and 255 == 0x66 })
        assertTrue(wire.payloads.none { it[0].toInt() and 255 == 0x22 })
        assertEquals(Connection.DISCONNECTED,reply.state.connection)
        assertTrue(reply.state.headphone.observedAt>0)
        assertEquals(Connection.DISCONNECTED,controller.state.value.connection)
        assertTrue(wire.closed)
    }
    @Test fun staleWidgetReturnsActualStateWithoutWriting() = runTest {
        val wire=BatteryOnlyWire(modes=true).apply { noiseMode=NoiseMode.AMBIENT }
        val reply=modeController(wire,backgroundScope).remote(watch().copy(displayedNoise=io.github.oescal.sony.wear.NoiseMode.OFF))
        assertEquals(io.github.oescal.sony.wear.Outcome.CONFLICT,reply.outcome)
        assertEquals(NoiseMode.AMBIENT,reply.state.headphone.noise?.mode)
        assertTrue(wire.payloads.none { it[0].toInt() and 255 == 0x68 })
    }
    @Test fun watchRejectsChangedTargetWithoutOpeningBluetooth() = runTest {
        val access=FakeAccess(Access.READY)
        val reply=HeadphoneController(access,MemoryStore(),backgroundScope).remote(watch().copy(target="different"))
        assertEquals(io.github.oescal.sony.wear.Outcome.REJECTED,reply.outcome)
        assertEquals(0,access.opens)
    }
    @Test fun watchAndPhoneShareGateAndDoNotQueue() = runTest {
        val access=FakeAccess(Access.READY).apply { connectionDelay=1000 }
        val controller=HeadphoneController(access,MemoryStore(),backgroundScope)
        val first=async { controller.connect() }; runCurrent()
        assertEquals(io.github.oescal.sony.wear.Outcome.BUSY,controller.remote(watch()).outcome)
        first.await()
        assertEquals(1,access.opens)
    }
    @Test fun watchPermissionsTimeoutAndUnsupportedAreRejectedWithoutSet() = runTest {
        for(access in listOf(Access.PERMISSION,Access.BLUETOOTH_OFF)) {
            val device=FakeAccess(access)
            assertEquals(io.github.oescal.sony.wear.Outcome.REJECTED,
                HeadphoneController(device,MemoryStore(),backgroundScope).remote(watch()).outcome)
            assertEquals(0,device.opens)
        }
        val wire=BatteryOnlyWire()
        assertEquals(io.github.oescal.sony.wear.Outcome.REJECTED,
            modeController(wire,backgroundScope).remote(watch(io.github.oescal.sony.wear.Action.LISTENING).copy(
                noise=null,listening=io.github.oescal.sony.wear.ListeningMode.CINEMA)).outcome)
        assertTrue(wire.payloads.none { it[0].toInt() and 255 == 0xe8 })
        val slow=FakeAccess(Access.READY).apply { connectionDelay=50_000 }
        assertEquals(io.github.oescal.sony.wear.Outcome.REJECTED,
            HeadphoneController(slow,MemoryStore(),backgroundScope).remote(watch()).outcome)
    }
    @Test fun deniedPermissionNeverOpensBluetoothOrDiscardsSelection() = runTest {
        val access = FakeAccess(Access.PERMISSION)
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        assertEquals(Access.PERMISSION, controller.state.value.access)
        assertEquals(0, access.opens)
        assertNotNull(controller.state.value.selected)
        assertFalse(controller.toggle(HeadphoneToggle.NOISE_CANCELLING))
        assertEquals(0, access.opens)
        assertEquals(Connection.DISCONNECTED, controller.state.value.connection)
    }
    @Test fun bluetoothOffLeavesCachedTileValuesAvailable() = runTest {
        val access = FakeAccess(Access.BLUETOOTH_OFF)
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        assertEquals("Ambient", controller.state.value.savedNoise)
        assertEquals(0, access.opens)
        assertEquals(Access.BLUETOOTH_OFF, controller.state.value.access)
    }
    @Test fun unavailableHeadphonesProduceRetryableError() = runTest {
        val access = FakeAccess(Access.READY)
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        assertEquals(1, access.opens)
        assertEquals(Connection.DISCONNECTED, controller.state.value.connection)
        assertEquals("Headphones unavailable", controller.state.value.error)
        assertNull(controller.state.value.pending)
        controller.connect()
        assertEquals(2, access.opens)
    }
    @Test fun simultaneousAppAndTileRequestsShareOneOperationGate() = runTest {
        val access = FakeAccess(Access.READY).apply { connectionDelay = 1000 }
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        val first = async { controller.connect() }
        runCurrent()
        assertFalse(controller.toggle(HeadphoneToggle.CINEMA))
        assertEquals(1, access.opens)
        assertEquals("Connecting", controller.state.value.pending)
        first.await()
        assertNull(controller.state.value.pending)
    }
    @Test fun revokedPermissionIsCheckedAgainBeforeConnection() = runTest {
        val access = FakeAccess(Access.READY)
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.load()
        access.available = Access.PERMISSION
        assertFalse(controller.connect())
        assertEquals(0, access.opens)
        assertEquals(Access.PERMISSION, controller.state.value.access)
    }
    @Test fun adapterOffClosesSessionAndReturningOnWaitsForExplicitReconnect() = runTest {
        val access=object:DeviceAccess {
            var available=Access.READY
            var opens=0
            val wires=mutableListOf<BatteryOnlyWire>()
            override fun access()=available
            override suspend fun paired()=listOf(headphones)
            override suspend fun open(device:PairedHeadphone):Pair<Profile,ByteTransport> {
                opens++
                val wire=BatteryOnlyWire().also { wires+=it }
                return Profile.named("WH-1000XM6")!! to wire
            }
        }
        val controller=HeadphoneController(access,MemoryStore(),backgroundScope)
        controller.onVisible()
        val first=access.wires.single()
        access.available=Access.BLUETOOTH_OFF
        controller.onBluetoothChanged()
        assertEquals(Connection.DISCONNECTED,controller.state.value.connection)
        assertEquals(Access.BLUETOOTH_OFF,controller.state.value.access)
        assertTrue(first.closed)
        access.available=Access.READY
        controller.onBluetoothChanged()
        assertEquals(1,access.opens)
        assertEquals(Connection.DISCONNECTED,controller.state.value.connection)
        assertTrue(controller.connect())
        assertEquals(2,access.opens)
        controller.onHidden()
    }
    @Test fun unpairedDeviceCannotBeOpenedAndCanBeReplaced() = runTest {
        val access = FakeAccess(Access.READY).apply { pairedDevices = emptyList() }
        val store = MemoryStore()
        val controller = HeadphoneController(access, store, backgroundScope)
        assertFalse(controller.connect())
        assertEquals(0, access.opens)
        assertTrue(controller.state.value.error!!.contains("no longer paired"))
        val replacement = PairedHeadphone("22:33:44:55:66:77", "WH-1000XM4")
        access.pairedDevices = listOf(replacement)
        controller.connect(replacement)
        assertEquals(replacement, store.value.selected)
    }
    @Test fun noSelectedHeadphonesRequiresSetupBeforeTileAction() = runTest {
        val store = MemoryStore().apply { value = SavedSettings() }
        val access = FakeAccess(Access.READY)
        val controller = HeadphoneController(access, store, backgroundScope)
        assertFalse(controller.toggle(HeadphoneToggle.NOISE_CANCELLING))
        assertEquals(0, access.opens)
        assertTrue(controller.state.value.error!!.contains("Select"))
    }
    @Test fun visibleSessionIsSharedAndHiddenSessionReconnectsWithoutReplayingEdits() = runTest {
        val wires = mutableListOf<BatteryOnlyWire>()
        val access = object : DeviceAccess {
            override fun access() = Access.READY
            override suspend fun paired() = listOf(headphones)
            override suspend fun open(device: PairedHeadphone): Pair<Profile, ByteTransport> {
                val wire = BatteryOnlyWire().also { wires += it }
                return Profile.named("WH-1000XM6")!! to wire
            }
        }
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        assertEquals(Connection.CONNECTED, controller.state.value.connection)
        assertNull(controller.state.value.headphone.battery)
        assertFalse(controller.toggle(HeadphoneToggle.CINEMA)) // Unsupported features never issue a SET.
        assertEquals(1, wires.size)
        assertEquals(Connection.CONNECTED, controller.state.value.connection)
        wires[0].notifyNoiseOff()
        runCurrent()
        assertEquals("Off", controller.state.value.savedNoise)
        controller.onHidden()
        assertTrue(wires[0].closed)
        assertEquals(Connection.DISCONNECTED, controller.state.value.connection)
        controller.onVisible()
        assertEquals(2, wires.size)
        assertEquals(Connection.CONNECTED, controller.state.value.connection)
        val opcodes=wires.flatMap { it.payloads }.map { it[0].toInt() and 255 }
        assertTrue(opcodes.contains(0x66)) // Targeted primary Noise read.
        assertFalse(opcodes.contains(0x68)) // No mutation is replayed during reconnection.
        controller.onHidden()
    }
    @Test fun cancellingConnectionReleasesGateWithoutRejection()=runTest {
        val access=FakeAccess(Access.READY).apply { connectionDelay=5000 }
        val controller=HeadphoneController(access,MemoryStore(),backgroundScope)
        val opening=launch { controller.onVisible() }
        runCurrent()
        assertEquals(Connection.CONNECTING, controller.state.value.connection)
        controller.cancelPending()
        opening.join()
        assertFalse(controller.busy)
        assertNull(controller.state.value.error)
        assertNull(controller.state.value.pending)
        assertEquals(Connection.DISCONNECTED, controller.state.value.connection)
    }
    @Test fun userActionFinishesNativeWriteButDoesNotWaitForOptionalReply()=runTest {
        val wire=BatteryOnlyWire(modes=true).apply { stallFirmware=true; firmwareWriteMillis=30 }
        val controller=modeController(wire,backgroundScope)
        controller.onVisible()
        wire.firmwareReadStarted.await()
        val start=currentTime
        val change=async { controller.noise(NoiseMode.ANC) }
        runCurrent()
        assertFalse(change.isCompleted)
        assertTrue(change.await())
        assertEquals(30L,currentTime-start)
        assertFalse(wire.closed)
        assertEquals(1,wire.payloads.count { it[0].toInt() and 255 == 0x68 })
        controller.onHidden()
    }
    @Test fun stalledOptionalEnrichmentDoesNotDelayNoiseAction() = runTest {
        val wire=BatteryOnlyWire(modes=true).apply { stallFirmware=true }
        val controller=modeController(wire,backgroundScope)
        controller.onVisible()
        runCurrent()
        wire.firmwareReadStarted.await()
        assertEquals(Connection.CONNECTED,controller.state.value.connection)
        assertNotNull(controller.state.value.headphone.noise)
        val start=currentTime
        assertTrue(controller.toggle(HeadphoneToggle.NOISE_CANCELLING))
        assertEquals(start,currentTime)
        assertEquals(NoiseMode.ANC,controller.state.value.headphone.noise?.mode)
        assertEquals(1,wire.payloads.count { it[0].toInt() and 255 == 0x68 })
        controller.onHidden()
    }
    @Test fun noiseTogglesEnableOneModeAndDisableToOffPreservingAmbientLevel() = runTest {
        val wire = BatteryOnlyWire(modes = true)
        val controller = modeController(wire, backgroundScope)
        controller.onVisible()
        assertTrue(controller.toggle(HeadphoneToggle.NOISE_CANCELLING))
        assertEquals(NoiseMode.ANC, controller.state.value.headphone.noise?.mode)
        assertTrue(controller.toggle(HeadphoneToggle.AMBIENT))
        assertEquals(NoiseMode.AMBIENT, controller.state.value.headphone.noise?.mode)
        assertEquals(17, controller.state.value.headphone.noise?.level)
        assertTrue(controller.toggle(HeadphoneToggle.AMBIENT))
        assertEquals(NoiseMode.OFF, controller.state.value.headphone.noise?.mode)
        assertTrue(controller.toggle(HeadphoneToggle.NOISE_CANCELLING))
        assertTrue(controller.toggle(HeadphoneToggle.NOISE_CANCELLING))
        assertEquals(NoiseMode.OFF, controller.state.value.headphone.noise?.mode)
        controller.onHidden()
    }
    @Test fun listeningTogglesDisableTheOtherEffectAndReturnToStandard() = runTest {
        val controller = modeController(BatteryOnlyWire(modes = true), backgroundScope)
        controller.onVisible()
        assertTrue(controller.toggle(HeadphoneToggle.BACKGROUND_MUSIC))
        assertEquals(ListeningMode.BACKGROUND, controller.state.value.headphone.listeningMode)
        assertEquals(Room.CAFE, controller.state.value.headphone.room)
        assertTrue(controller.toggle(HeadphoneToggle.CINEMA))
        assertEquals(false, controller.state.value.headphone.bgm)
        assertEquals(true, controller.state.value.headphone.cinema)
        assertTrue(controller.toggle(HeadphoneToggle.CINEMA))
        assertEquals(ListeningMode.STANDARD, controller.state.value.headphone.listeningMode)
        assertTrue(controller.toggle(HeadphoneToggle.BACKGROUND_MUSIC))
        assertEquals(Room.CAFE, controller.state.value.headphone.room)
        assertTrue(controller.toggle(HeadphoneToggle.BACKGROUND_MUSIC))
        assertEquals(ListeningMode.STANDARD, controller.state.value.headphone.listeningMode)
        controller.onHidden()
    }
    @Test fun coldTileReadsCurrentModeRatherThanTrustingItsSavedValue() = runTest {
        val store = MemoryStore() // Cached Ambient, actual ANC.
        val wire = BatteryOnlyWire(modes = true).apply { noiseMode = NoiseMode.ANC }
        val controller = modeController(wire, backgroundScope, store)
        assertTrue(controller.toggle(HeadphoneToggle.NOISE_CANCELLING))
        assertEquals("Off", controller.state.value.savedNoise)
        assertEquals(Connection.DISCONNECTED, controller.state.value.connection)
        assertEquals(1, wire.payloads.count { it[0].toInt() and 255 == 0x68 })
        assertTrue(wire.closed)
    }
    @Test fun laterRejectionCannotReplaceUnknownResultAfterGateRelease()=runTest {
        val wire=BatteryOnlyWire(modes=true).apply { acknowledgeMutation=false; loseReadbackAfterWrite=true }
        lateinit var controller: HeadphoneController
        var second: RemoteReply? = null
        var started=false
        controller=modeController(wire,backgroundScope,timing=ControlTiming { stage,_ ->
            if (stage==ControlStage.CONTROLLER_RESULT && !started) {
                started=true
                // Force the next admission between releasing the gate and returning to the caller.
                second=runBlocking { controller.remote(watch().copy(id="second",target="AA:BB:CC:DD:EE:02")) }
            }
        })
        val first=controller.remote(watch())
        assertEquals(io.github.oescal.sony.wear.Outcome.REJECTED,second?.outcome)
        assertEquals(io.github.oescal.sony.wear.Outcome.UNKNOWN,first.outcome)
        assertNotEquals(first.message,second?.message)
        assertEquals(1,wire.payloads.count { it[0].toInt() and 255 == 0x68 })
    }
    @Test fun uncertainWatchNoiseWriteIsUnknownAndNeverReplayed() = runTest {
        val wire=BatteryOnlyWire(modes=true).apply { acknowledgeMutation=false; loseReadbackAfterWrite=true }
        val reply=modeController(wire,backgroundScope).remote(watch())
        assertEquals(io.github.oescal.sony.wear.Outcome.UNKNOWN,reply.outcome)
        assertEquals(1,wire.payloads.count { it[0].toInt() and 255 == 0x68 })
        assertTrue(wire.closed)
    }
    @Test fun consecutiveCinemaAndNoiseTilesStayTappableAcrossTemporarySessions() = runTest {
        val wires = mutableListOf<BatteryOnlyWire>()
        val controller = HeadphoneController(object : DeviceAccess {
            override fun access() = Access.READY
            override suspend fun paired() = listOf(headphones)
            override suspend fun open(device: PairedHeadphone) = Profile.named(device.name)!! to
                BatteryOnlyWire(true).also { wires += it }
        }, MemoryStore(), backgroundScope)
        val tiles = listOf(HeadphoneToggle.CINEMA, HeadphoneToggle.NOISE_CANCELLING)
        val updates = mutableListOf<AppState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.state.collect { updates += it }
        }
        for (tile in tiles + tiles.reversed()) {
            assertTrue(controller.toggle(tile))
            val saved = controller.state.value
            assertTrue(wires.last().closed)
            assertEquals(Connection.DISCONNECTED, saved.connection)
            assertEquals(TileStatus.ACTIVE, tile.presentation(saved).status)
        }
        assertEquals(4, wires.size)
        assertTrue(updates.any { it.pending != null })
        assertTrue(updates.all { state -> tiles.all { it.presentation(state).status != TileStatus.UNAVAILABLE } })
    }

    private class ReopenAccess(private val failSecondHandshake: Boolean = false) : DeviceAccess {
        val sockets = mutableListOf<BatteryOnlyWire>()
        override fun access() = Access.READY
        override suspend fun paired() = listOf(headphones)
        override suspend fun open(device: PairedHeadphone): Pair<Profile, ByteTransport> {
            val previous = sockets.lastOrNull()
            val wire = BatteryOnlyWire(true)
            if (previous != null) {
                wire.noiseMode = previous.noiseMode
                wire.cinema = previous.cinema
                if (failSecondHandshake && sockets.size == 1) wire.dropOpcodes = setOf(0)
            }
            sockets += wire
            return Profile.named(device.name)!! to wire
        }
    }

    @Test fun appliedButSilentModeChangesRecoverWithoutReplayingOrLeavingTheApp() = runTest {
        for (cinema in listOf(false, true)) {
            val access = ReopenAccess()
            val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
            controller.onVisible()
            runCurrent()
            val first = access.sockets.single()
            first.dropOpcodes = setOf(0x66, 0xe6)
            val success = if (cinema) controller.listening(ListeningMode.CINEMA) else controller.noise(NoiseMode.ANC)
            assertFalse(success) // The original transaction still has no confirmation.
            runCurrent()
            assertTrue(first.closed)
            assertEquals(2, access.sockets.size)
            val state = controller.state.value
            assertEquals(Connection.CONNECTED, state.connection)
            assertNull(state.pending)
            assertNull(state.error)
            assertTrue(state.headphone.unavailable.isEmpty())
            assertEquals(82, state.headphone.battery?.main)
            if (cinema) assertEquals(ListeningMode.CINEMA, state.headphone.listeningMode)
            else assertEquals(NoiseMode.ANC, state.headphone.noise?.mode)
            assertTrue(access.sockets.last().payloads.none { it[0].toInt() and 255 in setOf(0x68, 0xe8) })
            assertTrue(controller.noise(NoiseMode.AMBIENT))
            controller.onHidden()
        }
    }

    @Test fun oneMissedModeReadRecoversOnTheSameSocketWithoutAnError() = runTest {
        for (cinema in listOf(false, true)) {
            val access = ReopenAccess()
            val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
            controller.onVisible()
            runCurrent()
            val wire = access.sockets.single()
            wire.missNextModeRead = true
            val start = currentTime
            if (cinema) assertTrue(controller.listening(ListeningMode.CINEMA))
            else assertTrue(controller.noise(NoiseMode.ANC))
            assertTrue(currentTime - start < 1000)
            assertEquals(1, access.sockets.size)
            assertNull(controller.state.value.error)
            assertTrue(controller.state.value.headphone.unavailable.isEmpty())
            assertEquals(1, wire.payloads.count { if (cinema) it[0] == 0xe8.toByte() && it[1].toInt() == 4 else it[0].toInt() == 0x68 })
            controller.onHidden()
        }
    }

    @Test fun partialCinemaSilenceReopensQuietlyWithoutStackingTimeouts() = runTest {
        val access = ReopenAccess()
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        runCurrent()
        access.sockets.single().dropCinemaReads = true
        val start = currentTime
        assertFalse(controller.listening(ListeningMode.CINEMA))
        runCurrent()
        assertTrue(currentTime - start <= 2000)
        assertEquals(2, access.sockets.size)
        assertEquals(ListeningMode.CINEMA, controller.state.value.headphone.listeningMode)
        assertNull(controller.state.value.error)
        assertTrue(access.sockets.last().payloads.none { it[0] == 0xe8.toByte() })
        controller.onHidden()
    }

    @Test fun linkClosedAfterAncWriteDoesNotFlashAnErrorOrReopenTwice() = runTest {
        val access = ReopenAccess()
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        runCurrent()
        val errors = mutableListOf<String>()
        backgroundScope.launch { controller.state.collect { it.error?.let(errors::add) } }
        access.sockets.single().closeAfterNoiseWrite = true
        assertFalse(controller.noise(NoiseMode.ANC))
        advanceTimeBy(15_000)
        assertTrue(errors.toString(), errors.isEmpty())
        assertEquals(2, access.sockets.size)
        assertEquals(NoiseMode.ANC, controller.state.value.headphone.noise?.mode)
        assertEquals(1, access.sockets.flatMap { it.payloads }.count { it[0].toInt() == 0x68 })
        controller.onHidden()
    }

    @Test fun watchResultStaysUnknownWhenVisiblePhoneSilentlyRestoresTheReading() = runTest {
        val access = ReopenAccess()
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        runCurrent()
        access.sockets.single().loseReadbackAfterWrite = true
        val reply = controller.remote(watch())
        assertEquals(Outcome.UNKNOWN, reply.outcome)
        assertNull(controller.state.value.error)
        assertEquals(NoiseMode.ANC, reply.state.headphone.noise?.mode)
        assertEquals(1, access.sockets.flatMap { it.payloads }.count { it[0].toInt() == 0x68 })
        controller.onHidden()
    }

    @Test fun failedAutomaticRecoveryLeavesRefreshUsableAndNeverRepeatsTheWrite() = runTest {
        val access = ReopenAccess(failSecondHandshake = true)
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        runCurrent()
        access.sockets.single().dropOpcodes = setOf(0x66)
        assertFalse(controller.noise(NoiseMode.ANC))
        advanceTimeBy(16_000)
        assertEquals(2, access.sockets.size)
        assertTrue(access.sockets.all { it.closed })
        assertNull(controller.state.value.pending)
        assertEquals(Connection.DISCONNECTED, controller.state.value.connection)
        assertNotNull(controller.state.value.error)
        assertTrue(controller.refresh())
        assertEquals(3, access.sockets.size)
        assertEquals(NoiseMode.ANC, controller.state.value.headphone.noise?.mode)
        assertEquals(1, access.sockets.flatMap { it.payloads }.count { it[0].toInt() and 255 == 0x68 })
        controller.onHidden()
    }

    @Test fun refreshReplacesASilentButOpenSessionOnlyOnce() = runTest {
        val access = ReopenAccess()
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        runCurrent()
        assertTrue(controller.refresh())
        val first = access.sockets.single()
        first.noiseMode = NoiseMode.ANC
        first.dropOpcodes = setOf(0x66, 0xe6, 0x22)
        assertTrue(controller.refresh())
        assertTrue(first.closed)
        assertEquals(2, access.sockets.size)
        assertEquals(NoiseMode.ANC, controller.state.value.headphone.noise?.mode)
        assertTrue(access.sockets.flatMap { it.payloads }.none { it[0].toInt() and 255 in setOf(0x68, 0xe8) })
        controller.onHidden()
    }

    @Test fun failedWarmRefreshCannotConfirmCachedReadings() = runTest {
        val wire = BatteryOnlyWire(true)
        val controller = modeController(wire, backgroundScope)
        controller.onVisible()
        runCurrent()
        val prior = controller.state.value.headphone
        assertTrue(prior.noiseObservedAt > 0)
        wire.dropOpcodes = setOf(0x66, 0x22, 0xe6)
        val reply = controller.remote(watch(Action.REFRESH))
        assertEquals(Outcome.REJECTED, reply.outcome)
        assertTrue(reply.message!!.contains("Refresh failed"))
        assertEquals(prior.noiseObservedAt, reply.state.headphone.noiseObservedAt)
        assertTrue(Feature.NOISE in reply.state.headphone.unavailable)
        assertFalse(controller.refresh())
        controller.onHidden()
    }

    @Test fun partialColdRefreshReportsMissingControlsAndSkipsPhoneOnlyFeatures() = runTest {
        val wire = BatteryOnlyWire(true).apply { dropOpcodes = setOf(0x66); advertiseEq = true }
        val reply = modeController(wire, backgroundScope).remote(watch(Action.REFRESH))
        assertEquals(Outcome.UNKNOWN, reply.outcome)
        assertTrue(reply.message!!.contains("Partial refresh"))
        assertEquals(82, reply.state.headphone.battery?.main)
        assertTrue(Feature.NOISE in reply.state.headphone.unavailable)
        assertEquals(1, wire.payloads.count { it[0].toInt() == 0x66 })
        assertTrue(wire.payloads.none { it[0].toInt() in setOf(4, 0x50, 0x56, 0x68) })
    }

    @Test fun scopedWatchRefreshOnlyReadsItsOwnGroupColdAndWarm() = runTest {
        for (warm in listOf(false, true)) {
            for (scope in RefreshScope.entries) {
                val wire = BatteryOnlyWire(true)
                val controller = modeController(wire, backgroundScope)
                if (warm) { controller.onVisible(); runCurrent(); wire.payloads.clear() }
                val reply = controller.remote(watch(Action.REFRESH).copy(refreshScope = scope))
                val gets = wire.payloads.map { it[0].toInt() and 255 }.filterNot { it == 0 || it == 6 }
                when (scope) {
                    RefreshScope.MODES -> assertEquals(listOf(0x66, 0xe6, 0xe6), gets)
                    RefreshScope.NOISE -> assertEquals(listOf(0x66), gets)
                    RefreshScope.LISTENING -> assertEquals(listOf(0xe6, 0xe6), gets)
                    RefreshScope.DEVICES -> assertTrue(gets.isEmpty()) // No table 2 on this fixture.
                }
                assertEquals(if (scope == RefreshScope.DEVICES) Outcome.REJECTED else Outcome.CONFIRMED, reply.outcome)
                controller.onHidden()
            }
        }
    }

    @Test fun unknownV2ModelUsesAdvertisedCapabilitiesForPrimaryAndFullReads() = runTest {
        for (full in listOf(false, true)) {
            val wire = BatteryOnlyWire(true).apply { model = "WH-NEWTEST"; noiseMode = NoiseMode.ANC }
            val controller = modeController(wire, backgroundScope,
                profile = Profile.select("Renamed", setOf(Generation.V2.service)))
            val state = if (full) controller.remote(watch(Action.REFRESH)).state else {
                controller.onVisible()
                controller.state.value
            }
            assertEquals(NoiseMode.ANC, state.headphone.noise?.mode)
            assertEquals("WH-NEWTEST", state.headphone.model)
            assertEquals(1, wire.payloads.count { it[0].toInt() == 6 })
            assertTrue(wire.payloads.none { it[0].toInt() == 0x68 })
            controller.onHidden()
        }
    }

    @Test fun unknownModelWithoutCapabilitiesCannotProbeOrSetNoise() = runTest {
        val wire = BatteryOnlyWire(true).apply { model = "WH-NEWTEST"; dropOpcodes = setOf(6) }
        val controller = modeController(wire, backgroundScope,
            profile = Profile.select("Renamed", setOf(Generation.V2.service)))
        assertEquals(Outcome.REJECTED, controller.remote(watch()).outcome)
        assertEquals(listOf(0,6,4),wire.payloads.map { it[0].toInt() })
        assertTrue(wire.closed)
    }

    @Test fun notificationDuringFirmwareQueryDoesNotRepeatBluetoothIo() = runTest {
        val wire = BatteryOnlyWire(true).apply { notifyDuringFirmware = true; noiseMode = NoiseMode.ANC }
        val controller = modeController(wire, backgroundScope)
        controller.onVisible()
        runCurrent()
        assertEquals(NoiseMode.OFF, controller.state.value.headphone.noise?.mode)
        assertEquals("3.1.5", controller.state.value.headphone.firmware)
        assertEquals(1, wire.payloads.count { it.take(2) == listOf<Byte>(4, 2) })
        controller.onHidden()
    }

    @Test fun sliderBelongsOnlyToAdmittedOperationAndClearsOnCancellation() = runTest {
        val wire = BatteryOnlyWire(true).apply { acknowledgeMutation = false }
        val controller = modeController(wire, backgroundScope)
        controller.onVisible()
        val operation = launch { controller.noise(NoiseMode.AMBIENT, 12) }
        runCurrent()
        assertFalse(controller.noise(NoiseMode.AMBIENT, 15))
        assertEquals(SliderRequest.Ambient(12), controller.state.value.sliderRequest)
        operation.cancelAndJoin()
        assertNull(controller.state.value.sliderRequest)
        assertEquals(1, wire.payloads.count { it[0].toInt() == 0x68 })
        controller.onHidden()
    }

    @Test fun shadeReadsBothModesOnceAndFollowsPhysicalChangesUntilLastTileHides() = runTest {
        val wire = BatteryOnlyWire(true).apply { noiseMode = NoiseMode.ANC; cinema = true }
        val controller = modeController(wire, backgroundScope)
        repeat(4) { controller.tileShown() }
        advanceTimeBy(250)
        assertEquals(listOf(0, 6, 0x66, 0xe6, 0xe6), wire.payloads.map { it[0].toInt() and 255 })
        val anc = HeadphoneToggle.NOISE_CANCELLING
        val cinema = HeadphoneToggle.CINEMA
        fun status(tile: HeadphoneToggle) = tile.presentation(controller.state.value).status
        assertEquals(TileStatus.ACTIVE, status(anc))
        assertEquals(TileStatus.ACTIVE, status(cinema))
        repeat(3) { controller.tileHidden() }
        wire.notifyNoiseOff()
        runCurrent()
        assertEquals(TileStatus.INACTIVE, status(anc))
        assertEquals(TileStatus.ACTIVE, status(cinema))
        wire.notifyCinema(false)
        runCurrent()
        assertEquals(TileStatus.INACTIVE, status(cinema))
        controller.tileHidden()
        assertTrue(wire.closed)
        assertEquals("Standard", controller.state.value.savedListening)
        assertEquals("Off", controller.state.value.savedNoise)
    }

    @Test fun tapDuringVisibilityCheckUsesTheSameSocketAndOnlyWritesOnce() = runTest {
        val wire = BatteryOnlyWire(true)
        var opens = 0
        val access = object : DeviceAccess {
            override fun access() = Access.READY
            override suspend fun paired() = listOf(headphones)
            override suspend fun linked(device: PairedHeadphone) = true
            override suspend fun open(device: PairedHeadphone): Pair<Profile, ByteTransport> {
                opens++
                delay(500)
                return Profile.named(device.name)!! to wire
            }
        }
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.tileShown()
        advanceTimeBy(250)
        assertFalse(controller.busy)
        val tap = async { controller.toggle(HeadphoneToggle.CINEMA) }
        runCurrent()
        assertFalse(controller.toggle(HeadphoneToggle.NOISE_CANCELLING))
        assertTrue(tap.await())
        assertEquals(1, opens)
        assertEquals(1, wire.payloads.count { it.first() == 0xe8.toByte() })
        assertEquals(TileStatus.ACTIVE, HeadphoneToggle.CINEMA.presentation(controller.state.value).status)
        controller.tileHidden()
        assertTrue(wire.closed)
    }

    @Test fun passiveModeChecksCannotWakeDisconnectedHeadphones() = runTest {
        val access = FakeAccess(Access.READY)
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.tileShown()
        advanceTimeBy(250)
        controller.remote(watch(Action.REFRESH).copy(refreshScope = RefreshScope.MODES))
        assertEquals(0, access.opens)
        controller.tileHidden()
    }

    @Test fun cinemaSkipsInactiveMusicAndMovesToReadbackOnLostAck() = runTest {
        val wire = BatteryOnlyWire(true).apply { acknowledgeMutation = false }
        val controller = modeController(wire, backgroundScope)
        val before = testScheduler.currentTime
        assertTrue(controller.toggle(HeadphoneToggle.CINEMA))
        assertTrue(testScheduler.currentTime - before <= 250)
        assertEquals("Cinema", controller.state.value.savedListening)
        val writes = wire.payloads.filter { it[0] == 0xe8.toByte() }
        assertArrayEquals(byteArrayOf(0xe8.toByte(), 4, 0), writes.single())
        assertEquals(2, wire.payloads.count { it[0] == 0xe6.toByte() && it[1].toInt() == 4 })
    }

    @Test fun disconnectRetainsDisplayAndStopsBackgroundReopenAcrossRestart() = runTest {
        val store = MemoryStore()
        val controller = modeController(BatteryOnlyWire(true), backgroundScope, store)
        controller.onVisible()
        runCurrent()
        assertTrue(controller.disconnect())
        assertNull(controller.state.value.headphone.noise)
        assertEquals(82, controller.state.value.retained.battery?.main)
        assertEquals(NoiseMode.OFF, controller.state.value.retained.noise?.mode)
        val wire = BatteryOnlyWire(true)
        val next = modeController(wire, backgroundScope, store)
        next.onVisible()
        next.tileShown()
        advanceTimeBy(250)
        next.tileHidden()
        assertEquals(Outcome.REJECTED, next.remote(watch(Action.REFRESH).copy(refreshScope=RefreshScope.MODES)).outcome)
        val reply = next.remote(watch(Action.REFRESH).copy(refreshScope=RefreshScope.NOISE))
        assertEquals(Outcome.REJECTED, reply.outcome)
        assertTrue(wire.payloads.isEmpty())
        assertTrue(next.connect())
        assertFalse(store.value.paused)
        next.onHidden()
    }

    @Test fun droppingThisPhoneDuringHostDisconnectKeepsReadingsAndNeverRedials() = runTest {
        val store = MemoryStore()
        val wire = BatteryOnlyWire(true).apply { hostSupport = true }
        val controller = modeController(wire, backgroundScope, store)
        controller.onVisible()
        runCurrent()
        val address = controller.state.value.headphone.hosts!!.single().address
        assertFalse(controller.hostConnection(address, false)) // closed before readback
        runCurrent()
        assertTrue(store.value.paused)
        assertEquals(Connection.DISCONNECTED, controller.state.value.connection)
        assertEquals(82, controller.state.value.retained.battery?.main)
        assertEquals(address, controller.state.value.retained.hosts!!.single().address)
        val sent = wire.payloads.size
        controller.onVisible()
        controller.remote(watch(Action.REFRESH).copy(refreshScope=RefreshScope.DEVICES))
        advanceTimeBy(15_000)
        assertEquals(sent, wire.payloads.size)
        assertEquals(1, wire.payloads.count { it[0].toInt() == 0x3c })
    }

    @Test fun unexpectedDropRestoresAReadOnlySession() = runTest {
        val wires = mutableListOf<BatteryOnlyWire>()
        val controller = HeadphoneController(object : DeviceAccess {
            override fun access() = Access.READY
            override suspend fun paired() = listOf(headphones)
            override suspend fun open(device: PairedHeadphone) =
                Profile.named(device.name)!! to BatteryOnlyWire(true).also { wires += it }
        }, MemoryStore(), backgroundScope)
        controller.onVisible()
        runCurrent()
        wires.first().close()
        runCurrent()
        assertNotNull(controller.state.value.retained.noise)
        advanceTimeBy(1_100)
        assertEquals(2, wires.size)
        assertEquals(Connection.CONNECTED, controller.state.value.connection)
        assertTrue(wires.last().payloads.none { it[0].toInt() and 255 in setOf(0x68, 0xe8, 0x3c) })
        controller.onHidden()
    }

    private fun modeController(wire: BatteryOnlyWire, scope: CoroutineScope, store: MemoryStore = MemoryStore(),
                               timing: ControlTiming = ControlTiming.None, profile: Profile = Profile.named("WH-1000XM6")!!) =
        HeadphoneController(object : DeviceAccess {
            override fun access() = Access.READY
            override suspend fun paired() = listOf(headphones)
            override suspend fun linked(device: PairedHeadphone) = true
            override suspend fun open(device: PairedHeadphone) = profile to wire
        }, store, scope, timing)
}
private val headphones = PairedHeadphone("11:22:33:44:55:66", "WH-1000XM6")
private class FakeAccess(var available: Access) : DeviceAccess {
    var opens = 0
    var connectionDelay = 0L
    var pairedDevices = listOf(headphones)
    override fun access() = available
    override suspend fun paired() = pairedDevices
    override suspend fun open(device: PairedHeadphone): Pair<Profile, ByteTransport> {
        opens++
        delay(connectionDelay)
        error("Headphones unavailable")
    }
}
private class MemoryStore : SettingsStore {
    var value = SavedSettings(headphones, 17, "Ambient", "Standard")
    override suspend fun pauseReconnect(device: PairedHeadphone, paused: Boolean) { value = value.copy(paused = paused) }
    override suspend fun load() = value
    override suspend fun select(device: PairedHeadphone) { value = SavedSettings(device) }
    override suspend fun saveState(device: PairedHeadphone, state: HeadphoneState) {
        value = value.copy(ambient = state.noise?.level ?: value.ambient,
            noise = state.noise?.mode?.label ?: value.noise,
            listening = state.listeningMode?.label ?: value.listening)
    }
}
internal class BatteryOnlyWire(private val modes: Boolean = false) : ByteTransport {
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    val payloads = mutableListOf<ByteArray>()
    var closed = false
    var noiseMode = NoiseMode.OFF
    var acknowledgeMutation = true
    var loseReadbackAfterWrite = false
    var missNextModeRead = false
    var dropCinemaReads = false
    var closeAfterNoiseWrite = false
    var stallFirmware = false
    var model = "WH-1000XM6"
    var notifyDuringFirmware = false
    var advertiseEq = false
    var hostSupport = false
    var dropOpcodes = emptySet<Int>()
    var firmwareWriteMillis = 0L
    val firmwareReadStarted=CompletableDeferred<Unit>()
    private var bgm = false
    var cinema = false
    private var room = 2
    suspend fun notifyCinema(active: Boolean) {
        incoming.send(Framing.encode(Frame(12, 1, byteArrayOf(0xe9.toByte(), 4, if (active) 0 else 1))))
    }
    suspend fun notifyNoiseOff() {
        incoming.send(Framing.encode(Frame(12, 1, byteArrayOf(0x69, 0x19, 1, 0, 0, 0, 0, 0, 0))))
    }
    override suspend fun read() = incoming.receiveCatching().getOrNull() ?: byteArrayOf()
    override suspend fun write(bytes: ByteArray) {
        val frame = Framing.decode(bytes)
        if (hostSupport && frame.type == 14) {
            payloads += frame.payload
            when (frame.payload.first().toInt()) {
                0x36 -> incoming.send(Framing.encode(Frame(14, frame.sequence,
                    byteArrayOf(0x37, 2, 1) + "22:33:44:55:66:77".toByteArray() + byteArrayOf(1, 0, 0, 0, 0, 1))))
                0x32 -> incoming.send(Framing.encode(Frame(14, frame.sequence, byteArrayOf(0x33, 2, 0, 0))))
                0x3c -> close()
            }
            return
        }
        if (frame.type != 12) return
        val p = frame.payload
        payloads += p
        if ((p[0].toInt() and 255) in dropOpcodes) return
        if (dropCinemaReads && p[0] == 0xe6.toByte() && p[1].toInt() == 4) return
        if (missNextModeRead && (p[0].toInt() and 255) in setOf(0x66, 0xe6)) {
            missNextModeRead = false
            return
        }
        if (notifyDuringFirmware && p.take(2) == listOf<Byte>(4, 2)) {
            notifyDuringFirmware = false
            notifyNoiseOff()
        }
        fun b(vararg values: Int) = values.map(Int::toByte).toByteArray()
        if (acknowledgeMutation || (p[0].toInt() and 255) !in setOf(0x68, 0xe8))
            incoming.send(Framing.encode(Frame(1, 1 - frame.sequence, byteArrayOf())))
        if (p[0].toInt() and 255 == 0x68) {
            noiseMode = if (p[3].toInt() == 0) NoiseMode.OFF else if (p[4].toInt() == 1) NoiseMode.AMBIENT else NoiseMode.ANC
            if (closeAfterNoiseWrite) close()
            return
        }
        if (p[0].toInt() and 255 == 0xe8) {
            if (p[1].toInt() == 9) { bgm = p[2].toInt() == 0; room = p[3].toInt() }
            else cinema = p[2].toInt() == 0
            return
        }
        if (p[0].toInt() and 255 == 4 && p[1].toInt() and 255 == 2 && stallFirmware) {
            firmwareReadStarted.complete(Unit)
            try { delay(firmwareWriteMillis) }
            catch (e: CancellationException) { close(); throw e }
            return // Completed native write, missing reply.
        }
        val result = when (p[0].toInt() and 255) {
            0 -> b(1, 0, 0, 0, 2, 0, 0, if (hostSupport) 0 else 1)
            6 -> when {
                advertiseEq -> b(7, 0, 5, 0x20, 0, 0x6d, 0, 0xeb, 0, 0xe5, 0, 0x54, 0)
                modes -> b(7, 0, 4, 0x20, 0, 0x6d, 0, 0xeb, 0, 0xe5, 0)
                else -> b(7, 0, 1, 0x20, 0)
            }
            4 -> if (p[1].toInt() == 1) b(5, 1, model.length) + model.toByteArray() else b(5, 2, 5) + "3.1.5".toByteArray()
            0x22 -> b(0x23, 0, 82, 0)
            0x66 -> if (loseReadbackAfterWrite && payloads.any { it[0].toInt() and 255 == 0x68 }) return else
                b(0x67, 0x19, 1, if (noiseMode == NoiseMode.OFF) 0 else 1, if (noiseMode == NoiseMode.AMBIENT) 1 else 0, 0, 17, 0, 0)
            0xe6 -> if (p[1].toInt() == 9) b(0xe7, 9, if (bgm) 0 else 1, room) else b(0xe7, 4, if (cinema) 0 else 1)
            else -> error("Unexpected feature request")
        }
        incoming.send(Framing.encode(Frame(12, frame.sequence, result)))
    }
    override fun close() { closed = true; incoming.close() }
}
