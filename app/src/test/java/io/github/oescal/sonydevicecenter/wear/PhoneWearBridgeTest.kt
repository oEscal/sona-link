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
        val live=AppState(selected=selected,connection=Connection.CONNECTED,headphone=HeadphoneState(noise=Noise(io.github.oescal.sony.protocol.NoiseMode.AMBIENT,17)))
        val a=bridge.capture(live)
        val b=bridge.capture(live.copy(connection=Connection.DISCONNECTED,headphone=HeadphoneState()))
        assertEquals(a.noise,b.noise); assertEquals(17,b.ambient); assertEquals(a.observedAt,b.observedAt)
        assertFalse(b.connected); assertTrue(b.revision>a.revision)
        val denied=bridge.capture(live.copy(access=Access.PERMISSION,connection=Connection.DISCONNECTED,headphone=HeadphoneState()))
        assertTrue(denied.accessError!!.contains("Nearby"))
        assertEquals(17,denied.ambient)
        val changed=bridge.capture(AppState(selected=selected.copy(address="AA:BB:CC:DD:EE:02")))
        assertNull(changed.noise); assertEquals(0L,changed.observedAt)
    }
}
