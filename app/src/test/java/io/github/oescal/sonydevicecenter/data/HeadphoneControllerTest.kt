package io.github.oescal.sonydevicecenter.data

import io.github.oescal.sony.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HeadphoneControllerTest {
    @Test fun deniedPermissionNeverOpensBluetoothOrDiscardsSelection() = runTest {
        val access = FakeAccess(Access.PERMISSION)
        val controller = HeadphoneController(access, MemoryStore(), backgroundScope)
        controller.onVisible()
        assertEquals(Access.PERMISSION, controller.state.value.access)
        assertEquals(0, access.opens)
        assertNotNull(controller.state.value.selected)
        assertFalse(controller.cycle(false))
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
        assertFalse(controller.cycle(true))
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
        assertFalse(controller.cycle(false))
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
        assertFalse(controller.cycle(true)) // Unsupported features never issue a SET.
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
private class BatteryOnlyWire : ByteTransport {
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    val payloads = mutableListOf<ByteArray>()
    var closed = false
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
        val result = when (p[0].toInt() and 255) {
            0 -> b(1, 0, 0, 0, 2, 0, 0, 1)
            6 -> b(7, 0, 1, 0x20, 0)
            4 -> if (p[1].toInt() == 1) b(5, 1, 10) + "WH-1000XM6".toByteArray() else b(5, 2, 5) + "3.1.5".toByteArray()
            0x22 -> b(0x23, 0, 82, 0)
            else -> error("Unexpected feature request")
        }
        incoming.send(Framing.encode(Frame(12, frame.sequence, result)))
    }
    override fun close() { closed = true; incoming.close() }
}
