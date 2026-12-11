package io.github.oescal.sonydevicecenter

import android.app.Application
import android.content.ComponentName
import android.service.quicksettings.TileService
import io.github.oescal.sonydevicecenter.data.*
import io.github.oescal.sonydevicecenter.tiles.serviceClass
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChangedBy

class SonyApplication : Application() {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val controller by lazy { HeadphoneController(AndroidBluetooth(this), PreferencesStore(this), applicationScope) }
    val wearBridge by lazy { io.github.oescal.sonydevicecenter.wear.PhoneWearBridge(this, controller) }
    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            controller.load()
            controller.state.collect { runCatching { wearBridge.publish(it) } }
        }
        applicationScope.launch {
            controller.state.distinctUntilChangedBy { state ->
                listOf(state.connection, state.access, state.selected?.address, state.pending,
                    state.savedNoise, state.savedListening, state.headphone.noise?.mode,
                    state.headphone.listeningMode, state.headphone.unavailable.keys)
            }.collect {
                // Active tiles are not rebound merely because the shade opens.
                // Request an update for app changes, physical-button notifications,
                // and disconnects so a previously live label becomes Saved.
                for (tile in HeadphoneToggle.entries) {
                    runCatching { TileService.requestListeningState(this@SonyApplication, ComponentName(this@SonyApplication, tile.serviceClass())) }
                }
            }
        }
    }
    override fun onTerminate() { applicationScope.cancel(); super.onTerminate() }
}
