package io.github.oescal.sony.protocol

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class PeripheralTest {
    @Test fun literalDeviceCommandsUseExtendedParamAndAsciiAddresses() {
        val commands = PeripheralCommands()
        assertContentEquals(bytes(0x36, 2), commands.get())
        assertContentEquals(bytes(0x3c, 2, 1) + LAPTOP.toByteArray(), commands.connect(LAPTOP.lowercase(), true))
        assertContentEquals(bytes(0x3c, 2, 0) + PHONE.toByteArray(), commands.connect(PHONE, false))
        assertContentEquals(bytes(0x3c, 1) + LAPTOP.toByteArray(), commands.playback(LAPTOP))
        assertFails { commands.connect("not-an-address!!!", true) }
    }
    @Test fun slotsAndPlaybackAreDecodedIndependentlyOfListOrderAndEmptyNames() {
        val hosts = listOf(ConnectedHost(OTHER, "", 0), ConnectedHost(LAPTOP, "Laptop", 2), ConnectedHost(PHONE, "Phone", 1))
        val decoded = PeripheralCommands().decode(listPayload(hosts, 2))
        assertEquals(OTHER, decoded[0].name)
        assertTrue(decoded[1].connected)
        assertTrue(decoded[1].playback)
        assertFalse(decoded[2].playback)
        assertEquals(2, decoded[1].slot)
        assertEquals(emptyList(), PeripheralCommands().decode(bytes(0x37, 2, 0, 0)))
    }
    @Test fun truncatedAndMalformedListsAreRejected() {
        val valid = listPayload(listOf(ConnectedHost(PHONE, "Phone", 1)), 1)
        for (invalid in listOf(valid.dropLast(1).toByteArray(), valid.copyOf().apply { this[2] = 2 }, bytes(0x37, 2, 0))) {
            assertFailsWith<IllegalArgumentException> { PeripheralCommands().decode(invalid) }
        }
    }
    @Test fun powerRequiresAdvertisementAndAnAckDoesNotConfirmShutdown() = runTest {
        for (supported in listOf(false, true)) {
            val wire = PeripheralWire().apply { power = supported }
            val protocol = wire.protocol(backgroundScope)
            protocol.initialize()
            if (supported) {
                val error = assertFailsWith<ProtocolOperationException> { protocol.powerOff() }
                assertEquals(ChangeOutcome.UNKNOWN, error.outcome)
            } else assertFailsWith<IllegalArgumentException> { protocol.powerOff() }
            val writes = wire.sent.filter { it.type == 12 && it.payload[0].u() == 0x24 }
            assertEquals(if (supported) 1 else 0, writes.size)
            if (supported) assertContentEquals(bytes(0x24, 3, 1), writes.single().payload)
            protocol.session.close()
        }
    }

    @Test fun pairingPreflightAndReadbackOnTableTwoOnly() = runTest {
        val wire = PeripheralWire()
        val protocol = wire.protocol(backgroundScope)
        protocol.initialize()
        wire.pairingDisabled = true
        assertFails { protocol.setPairing(true) }
        wire.pairingDisabled = false
        protocol.setPairing(true)
        assertEquals(true, protocol.state.value.pairing)
        protocol.setPairing(true)
        wire.ignoreWrites = true
        assertFailsWith<ProtocolOperationException> { protocol.setPairing(false) }
        assertEquals(true, protocol.state.value.pairing)
        val writes = wire.sent.filter { it.type == 14 && it.payload[0].u() == 0x34 }
        assertEquals(2, writes.size)
        assertContentEquals(bytes(0x34, 2, 1, 0), writes[0].payload)
        assertContentEquals(bytes(0x34, 2, 0, 0), writes[1].payload)
        protocol.session.close()
    }

    @Test fun table2IsNeverProbedWithoutHandshakeSupport() = runTest {
        val wire = PeripheralWire(table2 = false)
        val protocol = wire.protocol(backgroundScope)
        protocol.initialize()
        assertNull(protocol.state.value.hosts)
        assertTrue(wire.sent.none { it.type == 14 })
        assertFailsWith<IllegalArgumentException> { protocol.setHostConnected(LAPTOP, true) }
        assertTrue(wire.sent.none { it.type == 14 })
        protocol.session.close()
    }
    @Test fun validListsAllowConnectingDisconnectingAndMovingAudioWithReadback() = runTest {
        val wire = PeripheralWire()
        val protocol = wire.protocol(backgroundScope)
        protocol.initialize()
        assertEquals(2, protocol.state.value.hosts!!.size)
        protocol.setHostConnected(LAPTOP, true)
        assertTrue(protocol.state.value.hosts!!.first { it.address == LAPTOP }.connected)
        protocol.setPlaybackHost(LAPTOP)
        assertEquals(LAPTOP, protocol.state.value.hosts!!.single { it.playback }.address)
        assertTrue(protocol.state.value.hosts!!.all { it.connected })
        protocol.setHostConnected(PHONE, false)
        assertFalse(protocol.state.value.hosts!!.first { it.address == PHONE }.connected)
        val mutations = wire.sent.filter { it.type == 14 && it.payload[0].u() == 0x3c }
        assertEquals(3, mutations.size)
        assertContentEquals(bytes(0x3c, 2, 1) + LAPTOP.toByteArray(), mutations[0].payload)
        protocol.session.close()
    }
    @Test fun refusedConnectionsAndCallsNeverBecomeSuccessfulWrites() = runTest {
        val wire = PeripheralWire().apply { refuse = true }
        val protocol = wire.protocol(backgroundScope)
        protocol.initialize()
        assertFailsWith<IllegalStateException> { protocol.setHostConnected(LAPTOP, true) }
        assertFalse(protocol.state.value.hosts!!.first { it.address == LAPTOP }.connected)
        wire.refuse = false
        protocol.setHostConnected(LAPTOP, true)
        wire.call = true
        val error = assertFailsWith<IllegalStateException> { protocol.setPlaybackHost(LAPTOP) }
        assertTrue(error.message!!.contains("during a call"))
        assertEquals(PHONE, protocol.state.value.hosts!!.single { it.playback }.address)
        assertEquals(3, wire.sent.count { it.type == 14 && it.payload[0].u() == 0x3c })
        protocol.session.close()
    }
    @Test fun inProgressNeedsConfirmedReadbackAndAFalseSuccessDoesNotPass() = runTest {
        val wire = PeripheralWire().apply { inProgress = true; settleAfterReads = 9 }
        val protocol = wire.protocol(backgroundScope)
        protocol.initialize()
        protocol.setHostConnected(LAPTOP, true)
        assertTrue(protocol.state.value.hosts!!.first { it.address == LAPTOP }.connected)
        wire.ignoreWrites = true
        assertFailsWith<IllegalStateException> { protocol.setHostConnected(LAPTOP, false) }
        assertTrue(protocol.state.value.hosts!!.first { it.address == LAPTOP }.connected)
        assertEquals(2, wire.sent.count { it.type == 14 && it.payload[0].u() == 0x3c })
        protocol.session.close()
    }
    @Test fun classicListFallbackReusesItsSubtypeForWrites() = runTest {
        val wire = PeripheralWire().apply { classic = true }
        val protocol = wire.protocol(backgroundScope)
        protocol.initialize()
        protocol.setHostConnected(LAPTOP, true)
        assertTrue(wire.sent.any { it.type == 14 && it.payload.contentEquals(bytes(0x3c, 0, 1) + LAPTOP.toByteArray()) })
        assertTrue(protocol.state.value.hosts!!.first { it.address == LAPTOP }.connected)
        protocol.session.close()
    }
    @Test fun notificationsAreAcknowledgedAndMalformedUpdatesPreserveTheLastList() = runTest {
        val wire = PeripheralWire()
        val protocol = wire.protocol(backgroundScope)
        protocol.initialize()
        val actual = listOf(ConnectedHost(LAPTOP, "Work laptop", 2))
        wire.inject(Frame(14, 1, listPayload(actual, 2, command = 0x39)))
        runCurrent()
        assertEquals("Work laptop", protocol.state.value.hosts!!.single().name)
        assertTrue(protocol.state.value.hosts!!.single().playback)
        wire.inject(Frame(14, 1, listPayload(actual, 2, type = 0, command = 0x39)))
        runCurrent()
        protocol.setHostConnected(LAPTOP, false)
        assertTrue(wire.sent.any { it.type == 14 && it.payload.contentEquals(bytes(0x3c, 2, 0) + LAPTOP.toByteArray()) })
        val beforeMalformed = protocol.state.value.hosts
        wire.inject(Frame(14, 0, bytes(0x39, 2, 2)))
        runCurrent()
        assertEquals(beforeMalformed, protocol.state.value.hosts)
        assertEquals(1, wire.sent.last().type)
        protocol.session.close()
    }
    @Test fun sessionMatchesTableAddressAndActionBeforeAcceptingAResult() = runTest {
        val wire = PeripheralWire(automatic = false)
        val session = SonySession(wire, backgroundScope, 100)
        val commands = PeripheralCommands()
        val request = async {
            session.request(commands.connect(LAPTOP, true), 0x3d, 2, dataType = 14) {
                commands.matchesResult(it, LAPTOP, true)
            }
        }
        runCurrent()
        val correct = bytes(0x3d, 2, 1, 0x10) + LAPTOP.toByteArray()
        wire.inject(Frame(12, 0, correct))
        wire.inject(Frame(14, 0, bytes(0x3d, 2, 1, 0x11) + PHONE.toByteArray()))
        wire.inject(Frame(14, 0, bytes(0x3d, 2, 0, 0) + LAPTOP.toByteArray()))
        runCurrent()
        assertFalse(request.isCompleted)
        wire.inject(Frame(14, 1, correct))
        runCurrent()
        assertContentEquals(correct, request.await())
        session.close()
    }
}

private const val PHONE = "AA:BB:CC:DD:EE:01"
private const val LAPTOP = "AA:BB:CC:DD:EE:02"
private const val OTHER = "AA:BB:CC:DD:EE:03"
private fun listPayload(hosts: List<ConnectedHost>, playback: Int, type: Int = 2, command: Int = 0x37): ByteArray {
    var payload = bytes(command, type, hosts.size)
    for (host in hosts) {
        val name = host.name.toByteArray(Charsets.UTF_8)
        payload += host.address.toByteArray() + bytes(host.slot)
        if (type == 2) payload += bytes(0x0c, 1, 4)
        payload += bytes(name.size) + name
    }
    return payload + bytes(playback)
}
private class PeripheralWire(private val table2: Boolean = true, private val automatic: Boolean = true) : ByteTransport {
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    val sent = mutableListOf<Frame>()
    var power = false
    var pairingDisabled = false
    private var pairing = 0
    var refuse = false
    var call = false
    var inProgress = false
    var settleAfterReads = 0
    var ignoreWrites = false
    var classic = false
    private var laptopConnected = false
    private var phoneConnected = true
    private var playbackSlot = 1
    private var pendingChange: Pair<String, Boolean>? = null
    fun protocol(scope: CoroutineScope) = SonyProtocol(SonySession(this, scope, 30), Profile.named("WH-1000XM6")!!)
    suspend fun inject(frame: Frame) { incoming.send(Framing.encode(frame)) }
    override suspend fun read() = incoming.receiveCatching().getOrNull() ?: byteArrayOf()
    override suspend fun write(bytes: ByteArray) {
        val frame = Framing.decode(bytes)
        sent += frame
        if (!automatic || frame.type == 1) return
        inject(Frame(1, 1 - frame.sequence, byteArrayOf()))
        val p = frame.payload
        val reply = if (frame.type == 12) when (p[0].u()) {
            0 -> bytes(1, 0, 0, 0, 2, 0, 0, if (table2) 0 else 1)
            6 -> if (power) bytes(7, 0, 2, 0x20, 0, 0x23, 0) else bytes(7, 0, 1, 0x20, 0)
            4 -> bytes(5, p[1].u(), 0)
            0x22 -> bytes(0x23, 0, 82, 0)
            else -> null
        } else when (p[0].u()) {
            0x32 -> bytes(0x33, p[1].u(), pairing, if (pairingDisabled) 1 else 0)
            0x34 -> { if (!ignoreWrites) pairing = p[2].u(); null }
            0x36 -> if (classic && p[1].u() != 0) null else {
                pendingChange?.let { (address, connected) ->
                    if (settleAfterReads-- <= 0) {
                        if (address == LAPTOP) laptopConnected = connected else phoneConnected = connected
                        pendingChange = null
                    }
                }
                listPayload(listOf(
                    ConnectedHost(PHONE, "Phone", if (phoneConnected) 1 else 0),
                    ConnectedHost(LAPTOP, "Laptop", if (laptopConnected) 2 else 0)
                ), playbackSlot, p[1].u())
            }
            0x3c -> {
                val address = p.takeLast(17).toByteArray().toString(Charsets.US_ASCII)
                if (p[1].u() == 1) {
                    if (!call && !ignoreWrites) playbackSlot = if (address == PHONE) 1 else 2
                    bytes(0x3d, 1, if (call) 2 else 0) + address.toByteArray()
                } else {
                    if (!refuse && !ignoreWrites) {
                        if (inProgress) pendingChange = address to (p[2].u() == 1)
                        else if (address == LAPTOP) laptopConnected = p[2].u() == 1 else phoneConnected = p[2].u() == 1
                    }
                    bytes(0x3d, p[1].u(), p[2].u(), (p[2].u() shl 4) or (if (refuse) 1 else if (inProgress) 2 else 0)) + address.toByteArray()
                }
            }
            else -> null
        }
        if (reply != null) inject(Frame(frame.type, frame.sequence, reply))
    }
    override fun close() { incoming.close() }
}
