package io.github.oescal.sonydevicecenter

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.oescal.sony.protocol.ControlTiming
import io.github.oescal.sonydevicecenter.data.*
import kotlinx.coroutines.*

class SonyApplication : Application() {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val controlTiming = ControlTiming { stage, elapsedNanos ->
        Log.d("SonyControlTiming", "${stage.name} ${elapsedNanos / 1_000_000}ms")
    }
    val firmware by lazy { io.github.oescal.sonydevicecenter.firmware.FirmwareUpdates(this) }
    val controller by lazy { HeadphoneController(AndroidBluetooth(this), PreferencesStore(this), applicationScope, controlTiming) }
    val wearBridge by lazy { io.github.oescal.sonydevicecenter.wear.PhoneWearBridge(this, controller,
        scope = applicationScope, timing = controlTiming) }
    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            // Treat broadcasts only as invalidation hints; always read current adapter/bond state.
            applicationScope.launch { controller.onBluetoothChanged() }
        }
    }
    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(this, bluetoothReceiver, IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }, ContextCompat.RECEIVER_EXPORTED)
        applicationScope.launch {
            controller.load()
            applicationScope.launch { firmware.observe(controller.state, applicationScope) }
            controller.state.collect { runCatching { wearBridge.publish(it) } }
        }
    }
    override fun onTerminate() {
        runCatching { unregisterReceiver(bluetoothReceiver) }
        applicationScope.cancel(); super.onTerminate()
    }
}
