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
        var online=false; var wait=0L; var fail=false; val requests=mutableListOf<Command>()
        override suspend fun reachable()=if(online) "pixel" else null
        override suspend fun request(node:String,command:Command):OperationResult {
            requests+=command; delay(wait); if(fail) error("Connection lost after request")
            return OperationResult(id=command.id,outcome=Outcome.CONFIRMED,snapshot=Snapshot(revision=4))
        }
    }
    @Before fun clear() { context.getSharedPreferences("watch_state",0).edit().clear().commit() }
    @Test fun offlineStateSurvivesProcessRecreationButCommandsNeverQueue()=runTest {
        val link=Link()
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot)
        repo.request(repo.command(Action.NOISE,noise=NoiseMode.ANC))
        assertTrue(link.requests.isEmpty()); assertFalse(repo.state.value.canChange)
        val recreated=WearRepository(context,backgroundScope,link)
        assertEquals(snapshot,recreated.state.value.snapshot)
        assertFalse(recreated.state.value.busy); assertFalse(recreated.state.value.reachable)
        link.online=true
        recreated.reachabilityChanged(true); runCurrent()
        assertEquals(listOf(Action.REFRESH),link.requests.map { it.action })
    }
    @Test fun uncertainMutationIsNeverResentAndConcurrentRequestIsIgnored()=runTest {
        val link=Link().apply { online=true; wait=1000; fail=true }
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot)
        val first=async { repo.request(repo.command(Action.NOISE,noise=NoiseMode.ANC)) }; runCurrent()
        repo.request(repo.command(Action.LISTENING,listening=ListeningMode.CINEMA))
        assertEquals(1,link.requests.size)
        first.await(); assertFalse(repo.state.value.busy)
        assertEquals(1,link.requests.size)
        assertEquals(snapshot,repo.state.value.snapshot)
    }
    @Test fun timeoutEndsPendingAndStaleSnapshotsAreIgnored()=runTest {
        val link=Link().apply { online=true; wait=100_000 }
        val repo=WearRepository(context,backgroundScope,link)
        repo.accept(snapshot)
        repo.accept(snapshot.copy(revision=2,ambient=1))
        assertEquals(17,repo.state.value.snapshot.ambient)
        repo.request(repo.command(Action.REFRESH))
        assertFalse(repo.state.value.busy)
        assertTrue(repo.state.value.message!!.contains("No confirmation"))
        assertEquals(1,link.requests.size)
    }
    @Test fun permissionDenialAndPendingStateDisableChanges() {
        assertFalse(WatchState(snapshot.copy(accessError="Allow Nearby devices"),reachable=true).canChange)
        assertFalse(WatchState(snapshot.copy(pending="Updating"),reachable=true).canChange)
        assertFalse(WatchState(snapshot,reachable=true,busy=true).canChange)
    }
}
