package io.github.oescal.sonydevicecenter.wear
import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oescal.sony.wear.*
class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf("home")
    private var opening by mutableIntStateOf(0)
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        screen=intent.getStringExtra("screen") ?: "home"
        opening++
    }
    override fun onResume() {
        super.onResume()
        val repository=(application as WearApplication).repository
        launchRequest(this,repository.command(Action.REFRESH))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen=intent.getStringExtra("screen") ?: "home"
        val repository=(application as WearApplication).repository
        setContent {
            val state by repository.state.collectAsStateWithLifecycle()
            key(opening) {
                WatchApp(state, initialScreen=screen,
                    onCommand={ launchRequest(this,it) }, command={ action -> repository.command(action) })
            }
        }
    }
}
