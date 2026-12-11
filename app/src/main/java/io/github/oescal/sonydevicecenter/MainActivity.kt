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
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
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
            component?.className?.endsWith("ListeningTile") == true -> "listening"
            component?.className?.endsWith("NoiseTile") == true -> "noise"
            else -> ""
        }
    }
    private fun handle(action: UiAction) {
        when (action) {
            UiAction.Permission -> permission.launch(Manifest.permission.BLUETOOTH_CONNECT)
            UiAction.BluetoothSettings -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            is UiAction.AddTile -> addTile(action.listening)
            else -> lifecycleScope.launch {
                when (action) {
                    UiAction.Connect -> controller.connect()
                    UiAction.Disconnect -> controller.disconnect()
                    UiAction.Refresh -> controller.refresh()
                    UiAction.DismissError -> controller.clearError()
                    is UiAction.Select -> controller.connect(action.device)
                    is UiAction.Noise -> controller.noise(action.mode, action.level)
                    is UiAction.Listening -> controller.listening(action.mode, action.room)
                    is UiAction.Eq -> controller.equalizer(action.value)
                    is UiAction.Preset -> controller.preset(action.id)
                    is UiAction.Dsee -> controller.dsee(action.enabled)
                    is UiAction.Speak -> controller.speak(action.enabled)
                    is UiAction.Adaptive -> controller.adaptive(action.enabled)
                    is UiAction.AutoOff -> controller.autoOff(action.value)
                    else -> Unit
                }
            }
        }
    }
    private fun addTile(listening: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, if (listening) ListeningTile::class.java else NoiseTile::class.java),
                if (listening) "Listening mode" else "Noise control",
                Icon.createWithResource(this, if (listening) R.drawable.ic_listening else R.drawable.ic_noise),
                mainExecutor
            ) { }
        } else {
            android.widget.Toast.makeText(this, "Open Quick Settings, tap Edit, then add Noise control and Listening mode.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
