package io.github.oescal.sonydevicecenter.wear
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.oescal.sony.wear.*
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
class WearRepositoryTest {
    private val context get()=ApplicationProvider.getApplicationContext<Application>() as Context
    private val snapshot=Snapshot(target=Headphone("AA:BB:CC:DD:EE:01","WH-1000XM6"),noise=NoiseMode.AMBIENT,
        ambient=17,listening=ListeningMode.BACKGROUND,room=Room.CAFE,revision=3,observedAt=100_000)
    private class Link:PhoneLink {
        var response=Snapshot(revision=4)
        var online=false; var wait=0L; var fail=false; val requests=mutableListOf<Command>()
        override suspend fun reachable()=if(online) "pixel" else null
        override suspend fun request(node:String,command:Command):OperationResult {
            requests+=command; delay(wait); if(fail) error("Connection lost after request")
            return OperationResult(id=command.id,outcome=Outcome.CONFIRMED,snapshot=response)
        }
    }
    @Before fun clear() { context.getSharedPreferences("watch_state",0).edit().clear().commit() }
    @Test fun bothWidgetsShareOnePassiveReadAndReceiveBothModes() = runTest {
        val link=Link().apply {
            online=true
            response=snapshot.copy(revision=4,noise=NoiseMode.ANC,listening=ListeningMode.CINEMA)
        }
        val repo=WearRepository(context,backgroundScope,link)
        repo.widgetVisible(WidgetArea.NOISE)
        repo.widgetVisible(WidgetArea.LISTENING,fromEvent=true)
        advanceTimeBy(250)
        assertEquals(Action.REFRESH,link.requests.single().action)
        assertEquals(RefreshScope.MODES,link.requests.single().refreshScope)
        assertEquals(NoiseMode.ANC,repo.state.value.snapshot.noise)
        assertEquals(ListeningMode.CINEMA,repo.state.value.snapshot.listening)
        repo.widgetVisible(WidgetArea.LISTENING)
        advanceTimeBy(250)
        assertEquals(1,link.requests.size)
        assertFalse(repo.state.value.busy)
    }
    @Test fun recheckingCapabilityOnResumeRecoversWithoutAHeadsetCommand()=runTest {
        val link=Link()
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot)
        runCurrent()
        repo.refreshReachability()
        assertFalse(repo.state.value.canChange)
        link.online=true
        repo.refreshReachability()
        assertTrue(repo.state.value.canChange)
        link.online=false
        repo.refreshReachability()
        assertFalse(repo.state.value.canChange)
        assertTrue(link.requests.isEmpty())
    }
    @Test fun widgetFindsALatePhoneBeforeDispatchAndDoesNotReplayFailedDelivery()=runTest {
        val link=Link().apply { fail=true }
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot)
        runCurrent()
        val intent=android.content.Intent().putExtra("area","NOISE").putExtra("target",snapshot.target!!.address)
            .putExtra("displayedNoise","AMBIENT").putExtra("button","ANC")
        val request=async { repo.request(widgetCommand(intent,repo)) }
        advanceTimeBy(200)
        link.online=true
        request.await()
        assertEquals(NoiseMode.ANC,link.requests.single().noise)
        assertEquals(NoiseMode.AMBIENT,link.requests.single().displayedNoise)
        val read=widgetCommand(intent.putExtra("readOnly",true),repo)
        assertEquals(Action.REFRESH,read.action)
        assertEquals(RefreshScope.NOISE,read.refreshScope)
    }
    @Test fun matchingPhoneReceiptFinishesLostReplyWithoutReplayingAnc() = runTest {
        val link = Link().apply { online = true; wait = 100_000 }
        val repo = WearRepository(context, backgroundScope, link)
        repo.accept(snapshot)
        runCurrent()
        val tap = repo.command(Action.NOISE, noise = NoiseMode.ANC)
        val work = launch { repo.request(tap) }
        runCurrent()
        assertTrue(repo.state.value.updating(WidgetArea.NOISE))
        assertFalse(repo.state.value.updating(WidgetArea.LISTENING))
        assertFalse(repo.state.value.updating(WidgetArea.DEVICES))
        val changed = snapshot.copy(revision = 4, noise = NoiseMode.ANC,
            receipt = WatchReceipt("unrelated", Outcome.CONFIRMED))
        repo.accept(changed)
        runCurrent()
        assertTrue(repo.state.value.busy)
        repo.accept(changed.copy(revision = 5, receipt = WatchReceipt(tap.id, Outcome.UNKNOWN)))
        runCurrent()
        assertTrue(work.isCompleted)
        assertFalse(repo.state.value.busy)
        assertEquals("unknown", repo.state.value.message)
        assertEquals(NoiseMode.ANC, repo.state.value.snapshot.noise)
        assertEquals(listOf(tap), link.requests)
    }

    @Test fun progressUpdatesCannotExtendTheWaitAndLocalTimeoutReleasesControls() = runTest {
        val link = Link().apply { online = true; wait = 100_000 }
        val repo = WearRepository(context, backgroundScope, link)
        repo.accept(snapshot.copy(pending = "Connecting"))
        runCurrent()
        advanceTimeBy(4_000)
        repo.accept(snapshot.copy(revision = 4, pending = "Updating"))
        runCurrent()
        advanceTimeBy(2_001)
        assertNull(repo.state.value.snapshot.pending)
        val work = launch { repo.request(repo.command(Action.NOISE, noise = NoiseMode.ANC)) }
        advanceTimeBy(17_000)
        repo.accept(snapshot.copy(revision = 5, pending = "Updating"))
        runCurrent()
        advanceTimeBy(1_100)
        assertTrue(work.isCompleted)
        assertTrue(repo.state.value.canChange)
        assertTrue(repo.state.value.message!!.contains("No confirmation"))
        assertEquals(1, link.requests.size)
    }

    @Test fun slightlyAheadPhoneReadingIsFreshButFarFutureIsOnlySaved() {
        val now = 100_000L
        val recent = snapshot.copy(noiseObservedAt = now + 800)
        assertNull(recent.staleScope("noise", now))
        assertEquals("Saved just now", readingAge(now + 800, now))
        assertEquals("Saved reading", readingAge(now + 120_000, now))
        assertEquals("Saved reading", savedWidgetStatus(now + 120_000, now))
        assertEquals(RefreshScope.NOISE, recent.staleScope("noise", now - 120_000))
    }

    @Test fun droppedFinalPublicationExpiresBusyWithoutResendingAnything()=runTest {
        val link=Link()
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot.copy(connected=true,pending="Updating"))
        runCurrent()
        assertNotNull(repo.state.value.snapshot.pending)
        advanceTimeBy(55_001)
        assertNull(repo.state.value.snapshot.pending)
        assertFalse(repo.state.value.snapshot.connected)
        assertEquals(snapshot.noise,repo.state.value.snapshot.noise)
        assertTrue(link.requests.isEmpty())
    }
    @Test fun offlineStateSurvivesProcessRecreationButCommandsNeverQueue()=runTest {
        val link=Link()
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot)
        runCurrent()
        repo.request(repo.command(Action.NOISE,noise=NoiseMode.ANC))
        assertTrue(link.requests.isEmpty()); assertFalse(repo.state.value.canChange)
        val recreated=WearRepository(context,backgroundScope,link)
        assertEquals(snapshot,recreated.state.value.snapshot)
        assertFalse(recreated.state.value.busy); assertFalse(recreated.state.value.reachable)
        link.online=true
        recreated.reachabilityChanged(true); runCurrent()
        assertTrue(recreated.state.value.reachable)
        assertTrue(link.requests.isEmpty()) // No background headset connection on reachability alone.
    }
    @Test fun onlyStaleVisibleFeaturesTriggerAutomaticReads() {
        val now=100_000L
        val fresh=snapshot.copy(noiseObservedAt=now, listeningObservedAt=now-30_000,
            hosts=emptyList(),hostsObservedAt=now)
        assertNull(snapshot.staleScope("home",now))
        assertNull(fresh.staleScope("noise",now))
        assertNull(fresh.staleScope("listening",now))
        assertNull(fresh.staleScope("devices",now))
        assertEquals(RefreshScope.NOISE,snapshot.staleScope("noise",now))
        assertEquals(RefreshScope.LISTENING,fresh.staleScope("listening",now+1))
        assertEquals(RefreshScope.DEVICES,fresh.staleScope("devices",now+30_001))
        assertEquals(RefreshScope.NOISE,fresh.copy(unavailable=mapOf("NOISE" to "Missing")).staleScope("noise",now))
    }
    @Test fun automaticCooldownDoesNotSuppressAnotherScreenOrManualRefresh()=runTest {
        val link=Link().apply { online=true }
        val repo=WearRepository(context,backgroundScope,link)
        val automatic=repo.command(Action.REFRESH).copy(refreshScope=RefreshScope.NOISE)
        repo.request(automatic)
        repo.request(automatic.copy(id="duplicate"))
        assertNull(repo.state.value.message)
        repo.request(automatic.copy(id="other",refreshScope=RefreshScope.LISTENING))
        repo.request(repo.command(Action.REFRESH))
        assertEquals(listOf(RefreshScope.NOISE,RefreshScope.LISTENING,null),link.requests.map { it.refreshScope })
        assertEquals("Refreshed",repo.state.value.message)
    }
    @Test fun uncertainMutationIsNeverResentAndConcurrentRequestIsIgnored()=runTest {
        val link=Link().apply { online=true; wait=1000; fail=true }
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot)
        runCurrent()
        val first=async { repo.request(repo.command(Action.NOISE,noise=NoiseMode.ANC)) }; runCurrent()
        repo.request(repo.command(Action.LISTENING,listening=ListeningMode.CINEMA))
        assertEquals(1,link.requests.size)
        assertTrue(repo.state.value.message!!.contains("finishing"))
        first.await(); assertFalse(repo.state.value.busy)
        assertEquals(1,link.requests.size)
        assertEquals(snapshot,repo.state.value.snapshot)
    }
    @Test fun timeoutEndsPendingAndStaleSnapshotsAreIgnored()=runTest {
        val link=Link().apply { online=true; wait=100_000 }
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot)
        repo.accept(snapshot.copy(revision=2,ambient=1))
        runCurrent()
        assertEquals(17,repo.state.value.snapshot.ambient)
        repo.request(repo.command(Action.REFRESH))
        assertFalse(repo.state.value.busy)
        assertTrue(repo.state.value.message!!.contains("No confirmation"))
        assertEquals(1,link.requests.size)
    }
    @Test fun outOfOrderBurstKeepsNewestValidReadingAndFinalDisconnectedStatus()=runTest {
        val repo=WearRepository(context,backgroundScope,Link())
        val latest=snapshot.copy(revision=100,connected=false,pending=null)
        repo.acceptBytes(WearCodec.encode(latest))
        for(revision in 1L..40L) {
            val older=snapshot.copy(revision=revision,connected=true,pending="Waiting")
            repo.accept(older)
            repo.acceptBytes(WearCodec.encode(older))
        }
        repo.acceptBytes(byteArrayOf(0xff.toByte()))
        assertEquals(0L,repo.state.value.snapshot.revision)
        runCurrent()
        assertEquals(latest,repo.state.value.snapshot)
        assertEquals(latest,WearRepository(context,backgroundScope,Link()).state.value.snapshot)
    }
    @Test fun sameOrOlderRevisionCannotOverwriteCachedState()=runTest {
        val repo=WearRepository(context,backgroundScope,Link())
        repo.accept(snapshot); runCurrent()
        repo.accept(snapshot.copy(ambient=3)); runCurrent()
        repo.accept(snapshot.copy(revision=2,ambient=1)); runCurrent()
        assertEquals(17,repo.state.value.snapshot.ambient)
        assertEquals(snapshot.revision,repo.state.value.snapshot.revision)
    }
    @Test fun permissionDenialAndPendingStateDisableChanges() {
        assertFalse(WatchState(snapshot.copy(accessError="Allow Nearby devices"),reachable=true).canChange)
        assertFalse(WatchState(snapshot.copy(pending="Updating"),reachable=true).canChange)
        assertFalse(WatchState(snapshot,reachable=true,busy=true).canChange)
    }
}
