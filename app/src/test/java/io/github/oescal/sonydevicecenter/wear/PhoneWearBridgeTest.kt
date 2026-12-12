package io.github.oescal.sonydevicecenter.wear
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.oescal.sony.wear.*
import io.github.oescal.sonydevicecenter.data.*
import io.github.oescal.sony.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneWearBridgeTest {
    private val selected=PairedHeadphone("AA:BB:CC:DD:EE:01","WH-1000XM6")
    private val store=object:SettingsStore {
        override suspend fun load()=SavedSettings(selected)
        override suspend fun select(device:PairedHeadphone) {}
        override suspend fun saveState(device:PairedHeadphone,state:HeadphoneState) {}
    }
    private var opens=0
    private var delayOpen=0L
    private val devices=object:DeviceAccess {
        override fun access()=Access.READY
        override suspend fun paired()=listOf(selected)
        override suspend fun open(device:PairedHeadphone):Pair<Profile,ByteTransport> { opens++; delay(delayOpen); error("Unavailable") }
    }
    private fun command(id:String="request-1")=Command(id=id,target=selected.address,createdAt=System.currentTimeMillis(),action=Action.REFRESH)
    private fun context():Context=ApplicationProvider.getApplicationContext<Application>()
    @Before fun clear() { context().getSharedPreferences("wear_bridge",0).edit().clear().commit() }
    @Test fun widgetModeReadReturnsBothIndicatorsAfterTemporarySocketCloses() = runTest {
        val wire = BatteryOnlyWire(true).apply {
            noiseMode = io.github.oescal.sony.protocol.NoiseMode.ANC
            cinema = true
        }
        val linked = object : DeviceAccess by devices {
            override suspend fun linked(device: PairedHeadphone) = true
            override suspend fun open(device: PairedHeadphone) = Profile.named(device.name)!! to wire
        }
        val bridge = PhoneWearBridge(context(), HeadphoneController(linked,store,backgroundScope), {}, backgroundScope)
        val result = bridge.handle(command().copy(refreshScope=RefreshScope.MODES))
        assertEquals(Outcome.CONFIRMED, result.outcome)
        assertTrue(wire.closed)
        assertFalse(result.snapshot.connected)
        assertEquals(io.github.oescal.sony.wear.NoiseMode.ANC, result.snapshot.noise)
        assertEquals(io.github.oescal.sony.wear.ListeningMode.CINEMA, result.snapshot.listening)
        assertTrue(result.snapshot.noiseObservedAt > 0 && result.snapshot.listeningObservedAt > 0)
    }
    @Test fun publishedReceiptIsCorrelatedAndSurvivesTemporaryDisconnect() = runTest {
        val updates = mutableListOf<Snapshot>()
        val wire = BatteryOnlyWire(true)
        val access = object : DeviceAccess by devices {
            override suspend fun open(device: PairedHeadphone) = Profile.named(device.name)!! to wire
        }
        val controller = HeadphoneController(access, store, backgroundScope)
        val bridge = PhoneWearBridge(context(), controller, { updates += it }, backgroundScope)
        val tap = command().copy(action = Action.NOISE, noise = io.github.oescal.sony.wear.NoiseMode.ANC)
        val result = bridge.handle(tap)
        bridge.publish(controller.state.value)
        runCurrent()
        val pushed = WearCodec.snapshot(WearCodec.encode(updates.last()))
        assertEquals(Outcome.CONFIRMED, result.outcome)
        assertEquals(WatchReceipt(tap.id, result.outcome), pushed.receipt)
        assertEquals(tap.noise, pushed.noise)
        assertFalse(pushed.connected)
        assertNull(bridge.capture(AppState()).receipt)
    }

    @Test fun duplicateRejectedRequestSurvivesProcessRecreationWithoutReplay()=runTest {
        val controller=HeadphoneController(devices,store,backgroundScope)
        val first=PhoneWearBridge(context(),controller,{})
        val c=command()
        val r=first.handle(c)
        assertEquals(Outcome.REJECTED,r.outcome); assertEquals(1,opens)
        assertEquals(r,PhoneWearBridge(context(),controller,{}).handle(c))
        assertEquals(1,opens)
    }
    @Test fun unfinishedRequestNeverReplaysAndExpiredRequestNeverConnects()=runTest {
        val c=command()
        context().getSharedPreferences("wear_bridge",0).edit().putString("request_"+c.id,"started").commit()
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{})
        assertEquals(Outcome.UNKNOWN,bridge.handle(c).outcome)
        assertEquals(Outcome.REJECTED,bridge.handle(command("expired").copy(createdAt=1)).outcome)
        assertEquals(0,opens)
    }
    @Test fun concurrentDeliveryReturnsBusy()=runTest {
        delayOpen=1000
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{})
        val first=async { bridge.handle(command()) }; runCurrent()
        assertEquals(Outcome.BUSY,bridge.handle(command("second")).outcome)
        first.await(); assertEquals(1,opens)
    }
    @Test fun savedSnapshotRetainsConfirmedValuesAndObservationTimeWhenDisconnected()=runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{})
        val live=AppState(selected=selected,connection=Connection.CONNECTED,headphone=HeadphoneState(
            noise=Noise(io.github.oescal.sony.protocol.NoiseMode.AMBIENT,17),observedAt=12345))
        val a=bridge.capture(live)
        val b=bridge.capture(live.copy(connection=Connection.DISCONNECTED,headphone=HeadphoneState()))
        assertEquals(a.noise,b.noise); assertEquals(17,b.ambient); assertEquals(a.observedAt,b.observedAt)
        assertEquals(12345,b.observedAt)
        assertFalse(b.connected); assertTrue(b.revision>a.revision)
        val denied=bridge.capture(live.copy(access=Access.PERMISSION,connection=Connection.DISCONNECTED,headphone=HeadphoneState()))
        assertTrue(denied.accessError!!.contains("Nearby"))
        assertEquals(17,denied.ambient)
        val changed=bridge.capture(AppState(selected=selected.copy(address="AA:BB:CC:DD:EE:02")))
        assertNull(changed.noise); assertEquals(0L,changed.observedAt)
    }
    @Test fun scopedLiveSessionKeepsOtherGroupsSavedUntilRead() = runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{})
        val live=AppState(selected=selected,connection=Connection.CONNECTED,sessionId="old",
            headphone=HeadphoneState(battery=Battery(main=70),batteryObservedAt=1234))
        bridge.capture(live)
        val next=bridge.capture(live.copy(sessionId="new",headphone=HeadphoneState()))
        assertEquals(70,next.battery)
        assertEquals(1234L,next.batteryObservedAt)
        assertTrue("BATTERY" in next.unavailable)
        val updated=bridge.capture(live.copy(sessionId="new"))
        assertFalse("BATTERY" in updated.unavailable)
    }
    @Test fun uiOnlyAndEqualizerChangesDoNotCreateWatchRevisions()=runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{})
        val base=AppState(selected=selected,connection=Connection.CONNECTED,headphone=HeadphoneState(
            noise=Noise(io.github.oescal.sony.protocol.NoiseMode.ANC,10),observedAt=555))
        val first=bridge.capture(base)
        val same=bridge.capture(base.copy(headphone=base.headphone.copy(
            equalizer=Equalizer(0,List(5){0},false))))
        assertEquals(first.revision,same.revision)
        assertEquals(first.observedAt,same.observedAt)
        assertTrue(bridge.capture(base.copy(pending="Updating noise control")).revision>same.revision)
    }
    @Test fun partialRefreshDoesNotAdvanceAgeOfOtherFeatures() {
        val state=AppState(selected=selected,connection=Connection.CONNECTED,headphone=HeadphoneState(
            battery=Battery(main=80),noise=Noise(io.github.oescal.sony.protocol.NoiseMode.ANC,10),
            listeningFeatures=setOf(Feature.BGM,Feature.CINEMA),bgm=false,cinema=false,
            batteryObservedAt=100,noiseObservedAt=300,listeningObservedAt=200,observedAt=300))
        val snapshot=state.watchSnapshot(1)
        assertEquals(100L,snapshot.batteryObservedAt)
        assertEquals(300L,snapshot.noiseObservedAt)
        assertEquals(200L,snapshot.listeningObservedAt)
        assertEquals(100L,snapshot.observedAt)
    }
    @Test fun connectingWithPrimaryDataCanBecomeConnected()=runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{},backgroundScope)
        val connecting=AppState(selected=selected,connection=Connection.CONNECTING,sessionId="session-1",
            headphone=HeadphoneState(noise=Noise(io.github.oescal.sony.protocol.NoiseMode.ANC,10),noiseObservedAt=500,observedAt=500))
        assertFalse(bridge.capture(connecting).connected)
        assertTrue("Genuine CONNECTED was discarded",bridge.capture(connecting.copy(connection=Connection.CONNECTED)).connected)
    }
    @Test fun disconnectedTargetedListeningCaptureKeepsConfirmedListeningValue()=runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{},backgroundScope)
        bridge.capture(AppState(selected=selected))
        val result=bridge.capture(AppState(selected=selected,connection=Connection.DISCONNECTED,sessionId="session-2",
            headphone=HeadphoneState(listeningFeatures=setOf(Feature.BGM,Feature.CINEMA),bgm=false,cinema=true,
                listeningObservedAt=600,observedAt=600)))
        assertEquals("Confirmed listening capture was discarded",io.github.oescal.sony.wear.ListeningMode.CINEMA,result.listening)
        assertEquals(600L,result.listeningObservedAt)
    }
    @Test fun partialListeningReadPreservesLastCompleteSavedModeAndItsAge()=runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{},backgroundScope)
        val prior=AppState(selected=selected,sessionId="old",headphone=HeadphoneState(
            listeningFeatures=setOf(Feature.BGM,Feature.CINEMA),bgm=false,cinema=true,listeningObservedAt=500))
        bridge.capture(prior)
        val partial=bridge.capture(prior.copy(sessionId="new",headphone=prior.headphone.copy(
            bgm=true,cinema=null,listeningObservedAt=800,unavailable=mapOf(Feature.CINEMA to "No reply"))))
        assertEquals(io.github.oescal.sony.wear.ListeningMode.CINEMA,partial.listening)
        assertEquals(500L,partial.listeningObservedAt)
        assertTrue("CINEMA" in partial.unavailable)
        val recovered=bridge.capture(prior.copy(sessionId="another",headphone=prior.headphone.copy(
            bgm=true,cinema=false,listeningObservedAt=900)))
        assertTrue(recovered.unavailable.isEmpty())
        assertEquals(900L,recovered.listeningObservedAt)
    }
    @Test fun disconnectedTargetedHostCaptureKeepsConfirmedHostValues()=runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{},backgroundScope)
        bridge.capture(AppState(selected=selected))
        val result=bridge.capture(AppState(selected=selected,connection=Connection.DISCONNECTED,sessionId="session-3",
            headphone=HeadphoneState(hosts=listOf(ConnectedHost("AA:BB:CC:DD:EE:02","phone",1)),devicesObservedAt=700,observedAt=700)))
        assertEquals("Confirmed host capture was discarded",1,result.hosts?.size)
        assertEquals(700L,result.hostsObservedAt)
    }
    @Test fun targetedSessionMergesOnlyObservedGroupsAndCanClearHosts()=runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{},backgroundScope)
        val live=AppState(selected=selected,connection=Connection.CONNECTED,sessionId="first",
            headphone=HeadphoneState(noise=Noise(io.github.oescal.sony.protocol.NoiseMode.ANC,10),
                hosts=listOf(ConnectedHost("AA:BB:CC:DD:EE:02","phone",1)),noiseObservedAt=100,devicesObservedAt=110))
        bridge.capture(live)
        val next=live.copy(connection=Connection.DISCONNECTED,sessionId="second",headphone=HeadphoneState())
        bridge.capture(next) // The controller's final empty state can arrive before the RPC.
        val result=bridge.capture(next.copy(headphone=HeadphoneState(hosts=emptyList(),devicesObservedAt=300)))
        assertTrue(result.hosts!!.isEmpty())
        assertEquals(300L,result.hostsObservedAt)
        assertEquals(100L,result.noiseObservedAt)
        assertEquals(100L,result.observedAt)
        assertEquals(result,bridge.capture(next))
        assertEquals(result,bridge.capture(live))
    }
    @Test fun staleConnectedSnapshotCannotResurrectClosedSession() = runTest {
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{})
        val live=AppState(selected=selected,connection=Connection.CONNECTED,sessionId="session-old",
            headphone=HeadphoneState(noise=Noise(io.github.oescal.sony.protocol.NoiseMode.ANC,10),
                observedAt=500,noiseObservedAt=500))
        val connected=bridge.capture(live)
        val disconnected=bridge.capture(live.copy(connection=Connection.DISCONNECTED,headphone=HeadphoneState()))
        assertTrue(connected.connected)
        assertEquals("session-old",connected.sessionId)
        assertFalse(disconnected.connected)
        assertEquals(500L,disconnected.noiseObservedAt)
        assertEquals(disconnected.revision,bridge.capture(live).revision)
        assertFalse(bridge.capture(live).connected)
        val newSession=bridge.capture(live.copy(sessionId="session-new"))
        assertTrue(newSession.connected)
        assertEquals("session-new",newSession.sessionId)
        assertTrue(newSession.revision>disconnected.revision)
        val stale=bridge.capture(live)
        assertTrue(stale.connected)
        assertEquals("session-new",stale.sessionId)
    }
    @Test fun stalledPublisherDoesNotDelayDurableRpcOrDuplicateResult()=runTest {
        val wire=BatteryOnlyWire(modes=true)
        val access=object: DeviceAccess {
            override fun access()=Access.READY
            override suspend fun paired()=listOf(selected)
            override suspend fun open(device: PairedHeadphone):Pair<Profile,ByteTransport> {
                opens++
                return Profile.named(selected.name)!! to wire
            }
        }
        val controller=HeadphoneController(access,store,backgroundScope)
        val events=mutableListOf<Pair<io.github.oescal.sony.protocol.ControlStage,Long>>()
        val timing=io.github.oescal.sony.protocol.ControlTiming { stage,nanos -> events+=stage to nanos }
        val bridge=PhoneWearBridge(context(),controller,{ kotlinx.coroutines.awaitCancellation() },backgroundScope,timing)
        bridge.capture(AppState(selected=selected))
        val c=command().copy(action=Action.LISTENING,listening=io.github.oescal.sony.wear.ListeningMode.CINEMA)
        val start=currentTime
        val result=bridge.handle(c)
        runCurrent()
        assertEquals(start,currentTime)
        assertEquals(Outcome.CONFIRMED,result.outcome)
        assertFalse(result.snapshot.connected)
        assertEquals(c.listening,result.snapshot.listening)
        assertTrue(result.snapshot.listeningObservedAt>0)
        assertTrue(wire.closed)
        assertTrue(events.any { it.first==io.github.oescal.sony.protocol.ControlStage.WATCH_RPC && it.second>=0 })
        val recreated=PhoneWearBridge(context(),controller,{},backgroundScope)
        assertEquals(result,recreated.handle(c))
        assertEquals(1,opens)
    }
    @Test fun receiptHistoryIsBoundedWithoutEvictingLiveTombstones()=runTest {
        val prefs=context().getSharedPreferences("wear_bridge",0)
        val editor=prefs.edit()
        repeat(512) { index -> editor.putString("request_saved-$index","started").putLong("time_saved-$index",System.currentTimeMillis()) }
        editor.commit()
        val bridge=PhoneWearBridge(context(),HeadphoneController(devices,store,backgroundScope),{})
        assertEquals(Outcome.BUSY,bridge.handle(command()).outcome)
        assertEquals(0,opens)
        assertTrue(prefs.contains("request_saved-0"))
    }
}
