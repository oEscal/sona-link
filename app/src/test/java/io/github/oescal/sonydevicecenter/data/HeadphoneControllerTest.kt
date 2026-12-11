package io.github.oescal.sonydevicecenter.data

import io.github.oescal.sony.protocol.*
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
        assertEquals(82,reply.state.headphone.battery?.main)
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
            modeController(wire,backgroundScope).remote(watch()).outcome)
        assertTrue(wire.payloads.none { it[0].toInt() and 255 == 0x68 })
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
        assertEquals(82, controller.state.value.headphone.battery?.main)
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
        assertTrue(wires.flatMap { it.payloads }.all { (it[0].toInt() and 255) in listOf(0, 4, 6, 0x22) })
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
    private fun modeController(wire: BatteryOnlyWire, scope: CoroutineScope, store: MemoryStore = MemoryStore()) =
        HeadphoneController(object : DeviceAccess {
            override fun access() = Access.READY
            override suspend fun paired() = listOf(headphones)
            override suspend fun open(device: PairedHeadphone) = Profile.named("WH-1000XM6")!! to wire
        }, store, scope)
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
    override suspend fun load() = value
    override suspend fun select(device: PairedHeadphone) { value = SavedSettings(device) }
    override suspend fun saveState(device: PairedHeadphone, state: HeadphoneState) {
        value = value.copy(ambient = state.noise?.level ?: value.ambient,
            noise = state.noise?.mode?.label ?: value.noise,
            listening = state.listeningMode?.label ?: value.listening)
    }
}
private class BatteryOnlyWire(private val modes: Boolean = false) : ByteTransport {
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    val payloads = mutableListOf<ByteArray>()
    var closed = false
    var noiseMode = NoiseMode.OFF
    private var bgm = false
    private var cinema = false
    private var room = 2
    suspend fun notifyNoiseOff() {
        incoming.send(Framing.encode(Frame(12, 1, byteArrayOf(0x69, 0x19, 1, 0, 0, 0, 0, 0, 0))))
    }
    override suspend fun read() = incoming.receiveCatching().getOrNull() ?: byteArrayOf()
    override suspend fun write(bytes: ByteArray) {
        val frame = Framing.decode(bytes)
        if (frame.type != 12) return
        val p = frame.payload
        payloads += p
        fun b(vararg values: Int) = values.map(Int::toByte).toByteArray()
        incoming.send(Framing.encode(Frame(1, 1 - frame.sequence, byteArrayOf())))
        if (p[0].toInt() and 255 == 0x68) {
            noiseMode = if (p[3].toInt() == 0) NoiseMode.OFF else if (p[4].toInt() == 1) NoiseMode.AMBIENT else NoiseMode.ANC
            return
        }
        if (p[0].toInt() and 255 == 0xe8) {
            if (p[1].toInt() == 9) { bgm = p[2].toInt() == 0; room = p[3].toInt() }
            else cinema = p[2].toInt() == 0
            return
        }
        val result = when (p[0].toInt() and 255) {
            0 -> b(1, 0, 0, 0, 2, 0, 0, 1)
            6 -> if (modes) b(7, 0, 4, 0x20, 0, 0x6d, 0, 0xeb, 0, 0xe5, 0) else b(7, 0, 1, 0x20, 0)
            4 -> if (p[1].toInt() == 1) b(5, 1, 10) + "WH-1000XM6".toByteArray() else b(5, 2, 5) + "3.1.5".toByteArray()
            0x22 -> b(0x23, 0, 82, 0)
            0x66 -> b(0x67, 0x19, 1, if (noiseMode == NoiseMode.OFF) 0 else 1, if (noiseMode == NoiseMode.AMBIENT) 1 else 0, 0, 17, 0, 0)
            0xe6 -> if (p[1].toInt() == 9) b(0xe7, 9, if (bgm) 0 else 1, room) else b(0xe7, 4, if (cinema) 0 else 1)
            else -> error("Unexpected feature request")
        }
        incoming.send(Framing.encode(Frame(12, frame.sequence, result)))
    }
    override fun close() { closed = true; incoming.close() }
}
