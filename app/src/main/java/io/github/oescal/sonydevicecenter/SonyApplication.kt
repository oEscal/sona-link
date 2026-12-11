package io.github.oescal.sonydevicecenter

import android.app.Application
import android.content.ComponentName
import android.service.quicksettings.TileService
import io.github.oescal.sonydevicecenter.data.*
import io.github.oescal.sonydevicecenter.tiles.ListeningTile
import io.github.oescal.sonydevicecenter.tiles.NoiseTile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChangedBy

class SonyApplication : Application() {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val controller by lazy { HeadphoneController(AndroidBluetooth(this), PreferencesStore(this), applicationScope) }
    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            controller.state.distinctUntilChangedBy { state ->
                listOf(state.connection, state.access, state.selected?.address, state.pending,
                    state.savedNoise, state.savedListening, state.headphone.noise?.mode,
                    state.headphone.listeningMode, state.headphone.unavailable.keys)
            }.collect {
                // Active tiles are not rebound merely because the shade opens.
                // Request an update for app changes, physical-button notifications,
                // and disconnects so a previously live label becomes Saved.
                for (tile in listOf(NoiseTile::class.java, ListeningTile::class.java)) {
                    runCatching { TileService.requestListeningState(this@SonyApplication, ComponentName(this@SonyApplication, tile)) }
                }
            }
        }
    }
    override fun onTerminate() { applicationScope.cancel(); super.onTerminate() }
}
