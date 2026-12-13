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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.oescal.sony.protocol.FirmwareCatalogue
import io.github.oescal.sonydevicecenter.data.*
import io.github.oescal.sonydevicecenter.tiles.*
import io.github.oescal.sonydevicecenter.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val controller get() = (application as SonyApplication).controller
    private val firmware get() = (application as SonyApplication).firmware
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { firmware.render() }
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
            val status by firmware.status.collectAsStateWithLifecycle()
            val selected = status?.takeIf { it.address == state.selected?.address }
            LaunchedEffect(selected?.address, state.connection, state.pending) {
                if (Build.VERSION.SDK_INT >= 33 && selected != null && !selected.notifications &&
                    state.connection == Connection.CONNECTED && state.pending == null &&
                    !getPreferences(MODE_PRIVATE).getBoolean("askedFirmware", false)) {
                    requestAlerts()
                }
            }
            DeviceCenterTheme { DeviceCenterScreen(state, ::handle, target, selected) }
        }
    }
    override fun onStart() {
        super.onStart()
        (application as SonyApplication).applicationScope.launch {
            firmware.awaitReady()
            firmware.render()
            firmware.refresh()
        }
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
    private fun requestAlerts() {
        val prefs = getPreferences(MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && (!prefs.getBoolean("askedFirmware", false) ||
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            prefs.edit { putBoolean("askedFirmware", true) }
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun open(intent: Intent) {
        try { startActivity(intent) }
        catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, "No app can open this link.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun handle(action: UiAction) {
        when (action) {
            is UiAction.DiscardFirmware -> firmware.discard(action.shown)
            UiAction.CheckFirmware -> (application as SonyApplication).applicationScope.launch { firmware.refresh(force = true) }
            UiAction.EnableAlerts -> requestAlerts()
            UiAction.SoundConnect -> open(packageManager.getLaunchIntentForPackage("com.sony.songpal.mdr")
                ?: Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=com.sony.songpal.mdr".toUri()))
            is UiAction.ReleaseNotes -> {
                val model = FirmwareCatalogue.model(action.model) ?: return
                val slug = if (model == "WF-LS900N") "linkbuds-s" else model.lowercase()
                open(Intent(Intent.ACTION_VIEW, "https://www.sony.co.uk/electronics/support/wireless-headphones-bluetooth-headphones/$slug/downloads".toUri()))
            }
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
