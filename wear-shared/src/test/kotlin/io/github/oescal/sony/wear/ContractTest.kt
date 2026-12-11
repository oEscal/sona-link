package io.github.oescal.sony.wear
import kotlin.test.*
import org.junit.Test
class ContractTest {
    private fun command() = Command(id="request-1", target="AA:BB:CC:DD:EE:FF", createdAt=100_000, action=Action.NOISE, noise=NoiseMode.ANC)
    @Test fun roundTrips() {
        val c=command(); assertEquals(c, WearCodec.command(WearCodec.encode(c)))
        val s=Snapshot(target=Headphone(c.target!!,"WH-1000XM6"), noise=NoiseMode.AMBIENT, ambient=7,
            listening=ListeningMode.BACKGROUND, room=Room.CAFE, hosts=listOf(Host("11:22:33:44:55:66","Fictional laptop",true,true)), revision=4, observedAt=123)
        assertEquals(s,WearCodec.snapshot(WearCodec.encode(s)))
        val r=OperationResult(id=c.id,outcome=Outcome.CONFIRMED,snapshot=s)
        assertEquals(r,WearCodec.result(WearCodec.encode(r)))
    }
    @Test fun rejectsVersionsMalformedOversizeAndInvalidLevels() {
        assertFails { WearCodec.command(WearCodec.encode(command().copy(version=2))) }
        assertFails { WearCodec.snapshot(ByteArray(65537)) }
        assertFails { WearCodec.snapshot("{".encodeToByteArray()) }
        assertFails { WearCodec.snapshot(WearCodec.encode(Snapshot(ambient=21))) }
        assertFails { command().copy(action=Action.AMBIENT_LEVEL,level=0).validate(100_000) }
    }
    @Test fun rejectsExpiredFutureAndMissingTargets() {
        assertFails { command().validate(161_000) }
        assertFails { command().validate(90_000) }
        assertFails { command().copy(target=null).validate(100_000) }
        command().copy(action=Action.REFRESH,target=null).validate(100_000)
    }
    @Test fun widgetExclusivityAndOffTransitions() {
        assertEquals(NoiseMode.OFF,noiseToggle(NoiseMode.ANC,NoiseMode.ANC))
        assertEquals(NoiseMode.AMBIENT,noiseToggle(NoiseMode.ANC,NoiseMode.AMBIENT))
        assertEquals(ListeningMode.STANDARD,listeningToggle(ListeningMode.CINEMA,ListeningMode.CINEMA))
        assertEquals(ListeningMode.BACKGROUND,listeningToggle(ListeningMode.CINEMA,ListeningMode.BACKGROUND))
    }
}
