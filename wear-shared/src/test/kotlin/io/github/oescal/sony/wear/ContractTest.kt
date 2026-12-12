package io.github.oescal.sony.wear
import kotlin.test.*
import org.junit.Test
class ContractTest {
    private fun command() = Command(id="request-1", target="AA:BB:CC:DD:EE:FF", createdAt=100_000, action=Action.NOISE, noise=NoiseMode.ANC)
    @Test fun roundTrips() {
        val c=command(); assertEquals(c, WearCodec.command(WearCodec.encode(c)))
        val s=Snapshot(target=Headphone(c.target!!,"WH-1000XM6"), noise=NoiseMode.AMBIENT, ambient=7,
            listening=ListeningMode.BACKGROUND, room=Room.CAFE, hosts=listOf(Host("11:22:33:44:55:66","Fictional laptop",true,true)), revision=4, observedAt=123,
            noiseObservedAt=123,batteryObservedAt=120,listeningObservedAt=119,hostsObservedAt=118)
        assertEquals(s,WearCodec.snapshot(WearCodec.encode(s)))
        val r=OperationResult(id=c.id,outcome=Outcome.CONFIRMED,snapshot=s)
        assertEquals(r,WearCodec.result(WearCodec.encode(r)))
    }
    @Test fun scopesAreReadOnlyAndLegacyRefreshStillDecodes() {
        val c=command().copy(action=Action.REFRESH,noise=null,refreshScope=RefreshScope.DEVICES)
        assertEquals(c,WearCodec.command(WearCodec.encode(c)))
        assertFails { command().copy(refreshScope=RefreshScope.NOISE).validate(100_000) }
        val old="""{"id":"legacy","target":null,"createdAt":100000,"action":"REFRESH"}"""
        assertNull(WearCodec.command(old.encodeToByteArray()).refreshScope)
    }
    @Test fun oldSnapshotsDefaultPerFeatureObservationTimes() {
        val snapshot=WearCodec.snapshot("{\"version\":1}".encodeToByteArray())
        assertEquals(0L,snapshot.noiseObservedAt)
        assertNull(snapshot.sessionId)
        assertNull(snapshot.receipt)
    }
    @Test fun receiptMustCarryABoundedRequestIdAndMessage() {
        val s = Snapshot(receipt = WatchReceipt("request-1", Outcome.UNKNOWN, "No confirmation"))
        assertEquals(s, WearCodec.snapshot(WearCodec.encode(s)))
        assertFails { WearCodec.encode(s.copy(receipt = WatchReceipt("bad id", Outcome.CONFIRMED))) }
        assertFails { WearCodec.encode(s.copy(receipt = WatchReceipt("r", Outcome.UNKNOWN, "x".repeat(257)))) }
    }
    @Test fun rejectsVersionsMalformedOversizeAndInvalidLevels() {
        assertFails { WearCodec.command(WearCodec.encode(command().copy(version=2))) }
        assertFails { WearCodec.snapshot(ByteArray(65537)) }
        assertFails { WearCodec.snapshot("{".encodeToByteArray()) }
        assertFails { WearCodec.snapshot(WearCodec.encode(Snapshot(ambient=21))) }
        assertFails { WearCodec.snapshot(WearCodec.encode(Snapshot(sessionId="bad id"))) }
        assertFails { command().copy(action=Action.AMBIENT_LEVEL,level=0).validate(100_000) }
    }
    @Test fun rejectsExpiredFutureAndMissingTargets() {
        assertFails { command().validate(161_000) }
        assertFails { command().validate(90_000) }
        assertFails { command().copy(target=null).validate(100_000) }
        command().copy(action=Action.REFRESH,target=null).validate(100_000)
    }
    @Test fun rejectsUnboundedSnapshotFieldsAndMalformedAddresses() {
        assertFails { command().copy(target="not-a-mac").validate(100_000) }
        assertFails { WearCodec.snapshot(WearCodec.encode(Snapshot(target=Headphone("bad","Sony")))) }
        assertFails { WearCodec.snapshot(WearCodec.encode(Snapshot(target=Headphone("AA:BB:CC:DD:EE:FF","x".repeat(249))))) }
        assertFails { WearCodec.snapshot(WearCodec.encode(Snapshot(hosts=List(65) {
            Host("11:22:33:44:55:${"%02X".format(it)}","Host",false,false)
        }))) }
    }
    @Test fun widgetExclusivityAndOffTransitions() {
        assertEquals(NoiseMode.OFF,noiseToggle(NoiseMode.ANC,NoiseMode.ANC))
        assertEquals(NoiseMode.AMBIENT,noiseToggle(NoiseMode.ANC,NoiseMode.AMBIENT))
        assertEquals(ListeningMode.STANDARD,listeningToggle(ListeningMode.CINEMA,ListeningMode.CINEMA))
        assertEquals(ListeningMode.BACKGROUND,listeningToggle(ListeningMode.CINEMA,ListeningMode.BACKGROUND))
    }
}
