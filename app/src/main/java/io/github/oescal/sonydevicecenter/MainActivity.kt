package io.github.oescal.sonydevicecenter

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import io.github.oescal.sonydevicecenter.data.*
import io.github.oescal.sonydevicecenter.tiles.*
import io.github.oescal.sonydevicecenter.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val controller get() = (application as SonyApplication).controller
    private val section = MutableStateFlow("")
    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        lifecycleScope.launch { controller.onVisible() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        readSection(intent)
        setContent {
            val state by controller.state.collectAsStateWithLifecycle()
            val target by section.collectAsStateWithLifecycle()
            DeviceCenterTheme { DeviceCenterScreen(state, ::handle, target) }
        }
    }
    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { controller.onVisible() }
    }
    override fun onStop() { if (!isChangingConfigurations) controller.onHidden(); super.onStop() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); readSection(intent) }
    private fun readSection(intent: Intent) {
        @Suppress("DEPRECATION")
        val component = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
            else intent.getParcelableExtra<ComponentName>(Intent.EXTRA_COMPONENT_NAME)
        section.value = intent.getStringExtra("section") ?: when {
            component?.className?.let { it.endsWith("ListeningTile") || it.endsWith("CinemaTile") } == true -> "listening"
            component?.className?.let { it.endsWith("NoiseTile") || it.endsWith("AmbientTile") } == true -> "noise"
            else -> ""
        }
    }
    private fun handle(action: UiAction) {
        when (action) {
            UiAction.Permission -> permission.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN))
            UiAction.BluetoothSettings -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            is UiAction.AddTile -> addTile(action.toggle)
            else -> lifecycleScope.launch {
                when (action) {
                    UiAction.Connect -> controller.connect()
                    UiAction.PowerOff -> controller.powerOff()
                    is UiAction.Pairing -> controller.pairing(action.enabled)
                    UiAction.Disconnect -> controller.disconnect()
                    UiAction.Cancel -> controller.cancelPending()
                    UiAction.Refresh -> controller.refresh()
                    UiAction.ReadEqualizer -> controller.readEqualizer()
                    UiAction.DismissError -> controller.clearError()
                    is UiAction.Select -> controller.connect(action.device)
                    is UiAction.Noise -> controller.noise(action.mode, action.level)
                    is UiAction.Listening -> controller.listening(action.mode, action.room)
                    is UiAction.Eq -> controller.equalizer(action.value, action.band)
                    is UiAction.Preset -> controller.preset(action.id)
                    is UiAction.Dsee -> controller.dsee(action.enabled)
                    is UiAction.Speak -> controller.speak(action.enabled)
                    is UiAction.Adaptive -> controller.adaptive(action.enabled)
                    is UiAction.AutoOff -> controller.autoOff(action.value)
                    is UiAction.HostConnection -> controller.hostConnection(action.address, action.connected)
                    is UiAction.PlaybackHost -> controller.playbackHost(action.address)
                    else -> Unit
                }
            }
        }
    }
    private fun addTile(toggle: HeadphoneToggle) {
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, toggle.serviceClass()), toggle.label,
                Icon.createWithResource(this, toggle.icon()),
                mainExecutor
            ) { }
        } else {
            android.widget.Toast.makeText(this, "Open Quick Settings, tap Edit, then add ${toggle.label}.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
