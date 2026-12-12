package io.github.oescal.sony.protocol

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ProtocolTest {
    @Test fun literalFrameAndEscaping() {
        assertContentEquals(hex("3e0c000000000266198d3c"), Framing.encode(Frame(12, 0, bytes(0x66, 0x19))))
        val escaped = hex("3e0c01000000033d2c3d2d3d2ec73c")
        assertContentEquals(escaped, Framing.encode(Frame(12, 1, bytes(0x3c, 0x3d, 0x3e))))
        assertContentEquals(bytes(0x3c, 0x3d, 0x3e), Framing.decode(escaped).payload)
    }
    @Test fun fragmentedCorruptAndConcatenatedFramesResynchronise() {
        val decoder = FrameDecoder()
        val valid = hex("3e0c000000000266198d3c")
        assertTrue(decoder.feed(bytes(0x11, 0x22) + valid.take(4).toByteArray()).isEmpty())
        assertEquals(1, decoder.feed(valid.drop(4).toByteArray()).size)
        val bad = valid.copyOf().apply { this[lastIndex - 1] = 0 }
        assertEquals(2, decoder.feed(bad + valid + valid).size)
        assertTrue(decoder.feed(bytes(0x3e) + ByteArray(Framing.MAX_FRAME + 1) { 2 }).isEmpty())
        assertEquals(1, decoder.feed(valid).size)
    }
    @Test fun invalidLengthAndEscapeAreRejected() {
        assertFails { Framing.decode(hex("3e0c000000000366198d3c")) }
        assertFails { Framing.decode(hex("3e3d003c")) }
    }
    @Test fun generationSelectionCannotProbeAnUnknownDevice() {
        assertFails { Profile.select("Renamed headphones", emptySet()) }
        assertEquals(Generation.V1, Profile.select("WH-1000XM4", setOf(Generation.V2.service)).generation)
        assertEquals(Generation.V2, Profile.select("Renamed headphones", setOf(Generation.V2.service.uppercase())).generation)
        assertContentEquals(bytes(0x10, 0), Commands(Profile.named("WH-1000XM4")!!).batteryGet())
    }
    @Test fun xm6TenBandUnitsAndCustomPayload() {
        val command = Commands(Profile.named("WH-1000XM6")!!)
        val eq = command.decodeEq(bytes(0x57, 4, 0xa0, 10, 0, 1, 2, 3, 4, 5, 6, 8, 10, 12))
        assertEquals(listOf(-6, -5, -4, -3, -2, -1, 0, 2, 4, 6), eq.bands)
        assertContentEquals(bytes(0x58, 4, 0xa0, 10, 0, 1, 2, 3, 4, 5, 6, 8, 10, 12), command.eqSet(eq))
        assertFails { command.eqSet(eq.copy(bands = List(5) { 0 })) }
    }
    @Test fun v1FiveBandUnitsAndSpeakConfiguration() {
        val command = Commands(Profile.named("WH-1000XM4")!!)
        val eq = command.decodeEq(bytes(0x57, 1, 0xa0, 6, 12, 0, 5, 10, 15, 20))
        assertEquals(2, eq.clearBass)
        assertEquals(listOf(-10, -5, 0, 5, 10), eq.bands)
        assertContentEquals(bytes(0x58, 1, 0xff, 6, 12, 0, 5, 10, 15, 20), command.eqSet(eq))
        val writes = command.speakWrites(true)
        assertContentEquals(bytes(0xfc, 5, 0, 0, 0, 1), writes[0])
        assertContentEquals(bytes(0xf8, 5, 1, 1), writes[1])
    }
    @Test fun wfXm4PreservesWindByte() {
        val command = Commands(Profile.named("WF-1000XM4")!!)
        val noise = command.decodeNoise(bytes(0x67, 0x15, 1, 1, 1, 2, 1, 16))
        assertContentEquals(bytes(0x68, 0x15, 1, 1, 1, 2, 1, 16), command.noiseSet(noise))
        assertFails { command.noiseSet(noise.copy(wind = null)) }
    }
    @Test fun listeningTransitionsDisableOutgoingEffectFirst() {
        val command = Commands(Profile.named("WH-1000XM6")!!)
        val cinema = command.listeningWrites(ListeningMode.CINEMA, Room.CAFE, true, true)
        assertContentEquals(bytes(0xe8, 9, 1, 2), cinema[0])
        assertContentEquals(bytes(0xe8, 4, 0), cinema[1])
        val bgm = command.listeningWrites(ListeningMode.BACKGROUND, Room.MY_ROOM, true, true)
        assertContentEquals(bytes(0xe8, 4, 1), bgm[0])
        assertContentEquals(bytes(0xe8, 9, 0, 0), bgm[1])
        val standard = command.listeningWrites(ListeningMode.STANDARD, Room.LIVING_ROOM, true, true)
        assertContentEquals(bytes(0xe8, 9, 1, 1), standard[0])
        assertContentEquals(bytes(0xe8, 4, 1), standard[1])
    }
    @Test fun sessionAcknowledgesNotificationsAndMatchesSubtype() = runTest {
        val wire = FakeWire(automatic = false)
        val session = SonySession(wire, backgroundScope, 100)
        val seen = mutableListOf<ByteArray>()
        session.onPayload = { seen += it }
        val request = async { session.request(bytes(0x66, 0x19), 0x67, 0x19) }
        runCurrent()
        wire.inject(Frame(12, 0, bytes(0x67, 0x17, 1, 1, 0, 0, 10)))
        runCurrent()
        assertFalse(request.isCompleted)
        wire.inject(Frame(12, 1, bytes(0x69, 0x19, 1, 1, 0, 0, 10, 0, 0)))
        wire.inject(Frame(12, 0, bytes(0x67, 0x19, 1, 1, 0, 0, 10, 0, 0)))
        runCurrent()
        assertEquals(0x19, request.await()[1].u())
        assertEquals(listOf(1, 0, 1), wire.sent.filter { it.type == 1 }.map { it.sequence })
        assertEquals(3, seen.size)
        session.close()
    }
    @Test fun readerAckWriteTimeoutFailsAndClosesWholeSession() = runTest {
        val wire = FakeWire(automatic = false).apply { stallAckWrites = true }
        val session = SonySession(wire, backgroundScope, 25)
        val request = async { runCatching { session.request(bytes(0x66, 0x19), 0x67, 0x19) } }
        runCurrent()
        wire.inject(Frame(12, 0, bytes(0x67, 0x19, 1, 0, 0, 0, 0, 0, 0)))
        runCurrent()
        advanceTimeBy(26)
        runCurrent()
        assertTrue(request.await().isFailure)
        assertNotNull(session.failure.value)
        assertTrue(wire.closed)
    }
    @Test fun stalledSetTransportWriteTerminatesSessionAndIsNotReplayed() = runTest {
        val wire = FakeWire().apply { stallNoiseSetWrites = true }
        val session = SonySession(wire, backgroundScope, 25)
        val protocol = SonyProtocol(session, Profile.named("WH-1000XM6")!!)
        protocol.initialize(setOf(Feature.NOISE), includeMetadata = false, includePresets = false)
        val error = assertFailsWith<ProtocolOperationException> { protocol.setNoise(NoiseMode.ANC) }
        assertEquals(ChangeOutcome.UNKNOWN, error.outcome)
        assertNotNull(session.failure.value)
        assertTrue(wire.closed)
        assertEquals(1, wire.sent.count { it.payload.firstOrNull()?.u() == 0x68 })
    }
    @Test fun deviceDrivenSequenceAndAckAreNotAcknowledged() = runTest {
        val wire = FakeWire()
        val session = SonySession(wire, backgroundScope, 100)
        session.send(bytes(0xe8, 1, 1))
        session.send(bytes(0xe8, 1, 0))
        assertEquals(listOf(0, 1), wire.sent.map { it.sequence })
        session.close()
    }
    @Test fun malformedResponsesDoNotBecomeConfirmedControls() = runTest {
        val wire = FakeWire().apply { responses["e601"] = bytes(0xe7, 1, 0xff) }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        assertNull(protocol.state.value.dsee)
        assertTrue(Feature.DSEE in protocol.state.value.unavailable)
        assertFailsWith<IllegalArgumentException> { protocol.setDsee(true) }
        assertTrue(wire.sent.none { it.payload.contentEquals(bytes(0xe8, 1, 1)) })
        protocol.session.close()
    }
    @Test fun ambientLevelSurvivesAncAndOffReadback() = runTest {
        val wire = FakeWire().apply { noise = bytes(0x67, 0x19, 1, 1, 1, 0, 17, 0, 0) }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        protocol.setNoise(NoiseMode.ANC)
        protocol.setNoise(NoiseMode.OFF)
        protocol.setNoise(NoiseMode.AMBIENT)
        assertEquals(17, protocol.state.value.noise?.level)
        assertContentEquals(bytes(0x68, 0x17, 1, 1, 1, 0, 17), wire.sent.last { it.payload.firstOrNull()?.u() == 0x68 }.payload)
        protocol.session.close()
    }
    @Test fun rejectedWriteRestoresActualStateAndDoesNotReplay() = runTest {
        val wire = FakeWire().apply { acceptWrites = false }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        assertFailsWith<IllegalStateException> { protocol.setDsee(true) }
        assertEquals(false, protocol.state.value.dsee)
        assertEquals(1, wire.sent.count { it.payload.contentEquals(bytes(0xe8, 1, 1)) })
        protocol.session.close()
    }
    @Test fun missingAckWithMatchingReadbackConfirmsWithoutReplayingSet() = runTest {
        val wire = FakeWire().apply { acknowledgeWrites = false }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize(setOf(Feature.NOISE), includeMetadata = false, includePresets = false)
        protocol.setNoise(NoiseMode.ANC)
        assertEquals(NoiseMode.ANC, protocol.state.value.noise?.mode)
        assertEquals(1, wire.sent.count { it.payload.firstOrNull()?.u() == 0x68 })
        protocol.session.close()
    }
    @Test fun missingAckAndReadbackIsUnknownWithoutReplayingSet() = runTest {
        val wire = FakeWire().apply { acknowledgeWrites = false }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 20), Profile.named("WH-1000XM6")!!)
        protocol.initialize(setOf(Feature.NOISE), includeMetadata = false, includePresets = false)
        wire.dropNoiseReads = true
        val error = assertFailsWith<ProtocolOperationException> { protocol.setNoise(NoiseMode.ANC) }
        assertEquals(ChangeOutcome.UNKNOWN, error.outcome)
        assertEquals(1, wire.sent.count { it.payload.firstOrNull()?.u() == 0x68 })
        protocol.session.close()
    }
    @Test fun advertisedUnreadableListeningEffectNeverLooksStandardOrAllowsEq() = runTest {
        val wire = FakeWire().apply { responses.remove("e609") }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 20), Profile.named("WH-1000XM6")!!)
        protocol.initialize(includeMetadata = false, includePresets = false)
        assertNull(protocol.state.value.listeningMode)
        assertFalse(protocol.state.value.listeningAvailable)
        assertFailsWith<IllegalArgumentException> { protocol.setListening(ListeningMode.CINEMA) }
        assertFailsWith<IllegalStateException> {
            protocol.setEqualizer(protocol.state.value.equalizer!!.copy(bands = List(10) { 0 }))
        }
        assertTrue(wire.sent.none { it.type == Framing.DATA && it.payload.firstOrNull()?.u() == 0xe8 })
        protocol.session.close()
    }
    @Test fun unreadableCinemaAlsoBlocksStandardAndEq() = runTest {
        val wire = FakeWire().apply { responses.remove("e604") }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 20), Profile.named("WH-1000XM6")!!)
        protocol.initialize(includeMetadata = false, includePresets = false)
        assertNull(protocol.state.value.listeningMode)
        assertFalse(protocol.state.value.listeningAvailable)
        assertFailsWith<IllegalStateException> {
            protocol.setEqualizer(protocol.state.value.equalizer!!.copy(bands = List(10) { 0 }))
        }
        assertTrue(wire.sent.none { it.type == Framing.DATA && it.payload.firstOrNull()?.u() == 0xe8 })
        protocol.session.close()
    }
    @Test fun supportedListeningModesConfirmReadbackAndLockEq() = runTest {
        val wire = FakeWire()
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        protocol.setListening(ListeningMode.BACKGROUND, Room.CAFE)
        assertEquals(ListeningMode.BACKGROUND, protocol.state.value.listeningMode)
        assertEquals(Room.CAFE, protocol.state.value.room)
        assertFailsWith<IllegalStateException> { protocol.setPreset(0) }
        protocol.setListening(ListeningMode.CINEMA)
        assertEquals(false, protocol.state.value.bgm)
        assertEquals(true, protocol.state.value.cinema)
        protocol.setListening(ListeningMode.STANDARD)
        assertEquals(ListeningMode.STANDARD, protocol.state.value.listeningMode)
        protocol.session.close()
    }
    @Test fun alternateBackgroundSubtypeIsReusedForWrites() = runTest {
        val wire = FakeWire().apply {
            responses.remove("0600")
            responses.remove("e609")
            responses["e603"] = bytes(0xe7, 3, 1, 1)
        }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        protocol.setListening(ListeningMode.BACKGROUND, Room.MY_ROOM)
        assertTrue(wire.sent.any { it.payload.contentEquals(bytes(0xe8, 3, 0, 0)) })
        protocol.session.close()
    }
    @Test fun capabilityBitmapPreventsUnadvertisedProbes() = runTest {
        val wire = FakeWire().apply { responses["0600"] = bytes(7, 0, 1, 0x20, 0) }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        assertNotNull(protocol.state.value.battery)
        assertTrue(wire.sent.none { it.payload.firstOrNull()?.u() in listOf(0xe6, 0xf6, 0x66, 0x56) })
        protocol.session.close()
    }
    @Test fun presetsDecodeNamesAndRejectTruncation() {
        val command = Commands(Profile.named("WH-1000XM6")!!)
        assertEquals(listOf(Preset(0, "Off"), Preset(0x31, "Clear")), command.decodePresets(bytes(0x51, 4, 10, 13, 2, 0, 3) + "Off".toByteArray() + bytes(0x31, 5) + "Clear".toByteArray()))
        assertFails { command.decodePresets(bytes(0x51, 4, 10, 13, 1, 0, 20)) }
    }
    @Test fun closingSessionUnblocksOutstandingRequest() = runTest {
        val wire = FakeWire(automatic = false)
        val session = SonySession(wire, backgroundScope, 200)
        val request = async { runCatching { session.request(bytes(0x66, 0x19), 0x67, 0x19) } }
        runCurrent(); session.close(); runCurrent()
        assertTrue(request.await().isFailure)
    }
    @Test fun legacyInitializationNeverSendsV2BatteryOrFeatureProbes() = runTest {
        val wire = FakeWire().apply {
            responses["1000"] = bytes(0x11, 0, 76, 0)
            responses["6602"] = bytes(0x67, 2, 0x11, 1, 2, 1, 0, 0)
            responses["5601"] = bytes(0x57, 1, 0xa0, 6, 10, 10, 10, 10, 10, 10)
            responses["f605"] = bytes(0xf7, 5, 1, 0)
        }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM4")!!)
        protocol.initialize()
        assertEquals(76, protocol.state.value.battery?.main)
        assertNotNull(protocol.state.value.equalizer)
        assertEquals(emptySet(), protocol.state.value.listeningFeatures)
        assertEquals(false, protocol.state.value.speak)
        assertTrue(wire.sent.filter { it.type == 12 }.none { it.payload[0].u() in listOf(0, 6, 0x22, 0x26, 0xe6) })
        protocol.session.close()
    }
    @Test fun missingAckDoesNotRetryMutation() = runTest {
        val wire = FakeWire().apply { acknowledgeWrites = false }
        val session = SonySession(wire, backgroundScope, 30)
        assertFailsWith<TimeoutCancellationException> { session.send(bytes(0xe8, 1, 1)) }
        assertEquals(1, wire.sent.count { it.payload.contentEquals(bytes(0xe8, 1, 1)) })
        session.close()
    }
    @Test fun missingOptionalFirmwareDoesNotDelayNoiseReadiness() = runTest {
        val wire = FakeWire().apply { responses.remove("0402") }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 2000), Profile.named("WH-1000XM6")!!)
        protocol.initialize(setOf(Feature.NOISE), includeMetadata = false, includePresets = false)
        assertNotNull(protocol.state.value.noise)
        assertTrue(wire.sent.none { it.payload.contentEquals(bytes(4, 2)) })
        protocol.session.close()
    }
    @Test fun timingHookReportsMonotonicControlPhasesWithoutPayloads() = runTest {
        val events=mutableListOf<Pair<ControlStage,Long>>()
        val timing=ControlTiming { stage,nanos -> events+=stage to nanos }
        val wire=FakeWire()
        val protocol=SonyProtocol(SonySession(wire,backgroundScope,30),Profile.named("WH-1000XM6")!!,timing=timing)
        protocol.initialize(setOf(Feature.NOISE),includeMetadata=false,includePresets=false)
        protocol.setNoise(NoiseMode.ANC)
        assertTrue(events.any { it.first==ControlStage.HANDSHAKE })
        assertTrue(events.any { it.first==ControlStage.FEATURE_GET })
        assertTrue(events.any { it.first==ControlStage.SET_ACK })
        assertTrue(events.any { it.first==ControlStage.READBACK })
        assertTrue(events.all { it.second>=0 })
        protocol.session.close()
    }
    @Test fun autoPowerOffPreservesTimerAndRestrictsOptions() = runTest {
        val wire = FakeWire().apply {
            responses["2005"] = bytes(0x21, 5, 3, 0x11, 0x10, 1)
            responses["2605"] = bytes(0x27, 5, 0x11, 1)
        }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        assertEquals(AutoPowerOff.NEVER, protocol.state.value.autoOff)
        assertEquals(setOf(AutoPowerOff.NEVER, AutoPowerOff.WHEN_REMOVED, AutoPowerOff.THIRTY_MIN), protocol.state.value.autoOffOptions.toSet())
        assertFailsWith<IllegalArgumentException> { protocol.setAutoOff(AutoPowerOff.THREE_HOURS) }
        protocol.setAutoOff(AutoPowerOff.WHEN_REMOVED)
        assertTrue(wire.sent.any { it.payload.contentEquals(bytes(0x28, 5, 0x10, 1)) })
        protocol.session.close()
    }
    @Test fun xm6PresetOnlyResponseKeepsOptionsButCannotWriteUnknownBands() = runTest {
        val wire = FakeWire().apply {
            responses["0600"] = bytes(7, 0, 1, 0x50, 0)
            responses["5600"] = bytes(0x57, 0, 0, 0)
        }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        val state = protocol.state.value
        assertTrue(state.equalizer!!.bands.isEmpty())
        assertEquals(listOf("Off", "Heavy", "Clear", "Hard", "Soft", "Custom"), state.presets.map { it.name })
        assertTrue(wire.sent.none { it.payload.key() == "5604" })
        assertFailsWith<IllegalStateException> { protocol.setPreset(0xa0) }
        assertFailsWith<IllegalStateException> { protocol.setEqualizer(Equalizer(0xa0, List(10) { 0 }, true)) }
        assertTrue(wire.sent.none { it.payload.firstOrNull()?.u() == 0x58 })
        wire.responses["5600"] = bytes(0x57, 0, 0x31, 10) + ByteArray(10) { 6 }
        protocol.setPreset(0x31)
        assertEquals(10,protocol.state.value.equalizer!!.bands.size)
        assertEquals(1,wire.sent.count { it.payload.key() == "58003100" })
        protocol.session.close()
    }

    @Test fun xm6ExplicitRecoveryReadsEqWithoutTrustingAnIncompleteBitmap() = runTest {
        val wire = FakeWire().apply {
            responses["0600"] = bytes(7, 0, 1, 0x20, 0)
            responses["500401"] = bytes(0x51, 4, 10, 13, 2, 0, 0, 0x30, 0)
        }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        assertNull(protocol.state.value.equalizer)
        protocol.refreshEqualizer()
        assertEquals(10,protocol.state.value.equalizer!!.bands.size)
        assertEquals(listOf("Off","Heavy"), protocol.state.value.presets.map { it.name })
        assertTrue(wire.sent.none { it.payload.firstOrNull()?.u() == 0x58 })
        protocol.session.close()
    }

    @Test fun xm6CanUseTenBandLayoutOnAlternateEqSubtype() = runTest {
        val wire = FakeWire().apply {
            responses.remove("5604")
            responses["5600"] = bytes(0x57, 0, 0xa0, 10) + ByteArray(10) { 6 }
        }
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        assertEquals(true, protocol.state.value.equalizer?.tenBand)
        assertEquals(0, protocol.commands.eqType)
        protocol.session.close()
    }
    @Test fun interimNoiseNotificationDoesNotReplaceSettledState() = runTest {
        val wire = FakeWire()
        val protocol = SonyProtocol(SonySession(wire, backgroundScope, 30), Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        wire.inject(Frame(12, 1, bytes(0x69, 0x19, 0, 1, 1, 0, 17, 0, 0)))
        runCurrent()
        assertEquals(NoiseMode.ANC, protocol.state.value.noise?.mode)
        protocol.session.close()
    }
    @Test fun cancellingReadbackLeavesMutationMarkedUncertain() = runTest {
        val wire=FakeWire()
        val protocol=SonyProtocol(SonySession(wire,backgroundScope,2000),Profile.named("WH-1000XM6")!!)
        protocol.initialize()
        wire.stallNoiseReads=true
        val change=launch { runCatching { protocol.setNoise(NoiseMode.ANC) } }
        runCurrent()
        wire.noiseReadStarted.await()
        change.cancelAndJoin()
        assertTrue(protocol.mutationPendingConfirmation)
        assertEquals(1,wire.sent.count { it.payload.firstOrNull()?.u()==0x68 })
        protocol.session.close()
    }
}

private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun ByteArray.key() = joinToString("") { "%02x".format(it.u()) }
private class FakeWire(val automatic: Boolean = true) : ByteTransport {
    val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    val sent = mutableListOf<Frame>()
    var acceptWrites = true
    var acknowledgeWrites = true
    var stallAckWrites = false
    var dropNoiseReads = false
    var stallNoiseSetWrites = false
    var stallNoiseReads = false
    val noiseReadStarted = CompletableDeferred<Unit>()
    var closed = false
    var noise = bytes(0x67, 0x19, 1, 1, 0, 0, 0, 0, 0)
    val responses = mutableMapOf(
        "0000" to bytes(1, 0, 0, 0, 2, 0, 0, 1),
        "0600" to bytes(7, 0, 9, 0x20, 0, 0x6d, 0, 0x54, 0, 0xe2, 0, 0xfc, 0, 0xfa, 0, 0x25, 0, 0xeb, 0, 0xe5, 0),
        "0401" to (bytes(5, 1, 10) + "WH-1000XM6".toByteArray()),
        "0402" to (bytes(5, 2, 5) + "3.1.5".toByteArray()),
        "2200" to bytes(0x23, 0, 82, 0),
        "5604" to (bytes(0x57, 4, 0xa0, 10) + ByteArray(10) { 6 }),
        "e601" to bytes(0xe7, 1, 0), "f60c" to bytes(0xf7, 0x0c, 1),
        "f60a" to bytes(0xf7, 0x0a, 1), "2605" to bytes(0x27, 5, 0x10, 0),
        "e609" to bytes(0xe7, 9, 1, 1), "e604" to bytes(0xe7, 4, 1)
    )
    suspend fun inject(frame: Frame) { incoming.send(Framing.encode(frame)) }
    override suspend fun read(): ByteArray = incoming.receiveCatching().getOrNull() ?: byteArrayOf()
    override suspend fun write(bytes: ByteArray) {
        val frame = Framing.decode(bytes)
        sent += frame
        if (frame.type == Framing.ACK && stallAckWrites) {
            kotlinx.coroutines.awaitCancellation()
        }
        if (!automatic || frame.type == 1) return
        if (acknowledgeWrites) inject(Frame(1, 1 - frame.sequence, byteArrayOf()))
        val p = frame.payload
        if (stallNoiseSetWrites && frame.type == Framing.DATA && p.firstOrNull()?.u() == 0x68)
            kotlinx.coroutines.awaitCancellation()
        if (p[0].u() == 0x68 && acceptWrites) noise = p.copyOf().let { bytes(0x67, 0x19, 1, it[3].u(), it[4].u(), it[5].u(), if (it[4].u() == 1) it[6].u() else 0, 0, 0) }
        if (p[0].u() == 0xe8 && acceptWrites) responses["e6%02x".format(p[1].u())] = p.copyOf().apply { this[0] = 0xe7.toByte() }
        if (p[0].u() == 0x28 && acceptWrites) responses["2605"] = p.copyOf().apply { this[0] = 0x27 }
        if (p.key() == "6619" && stallNoiseReads) {
            noiseReadStarted.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        }
        val reply = if (p.key() == "6619") noise.takeUnless { dropNoiseReads } else responses[p.key()]
        if (reply != null) inject(Frame(12, frame.sequence, reply))
    }
    override fun close() { closed = true; incoming.close() }
}
