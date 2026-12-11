package io.github.oescal.sonydevicecenter.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.oescal.sony.protocol.*
import io.github.oescal.sonydevicecenter.data.*
import io.github.oescal.sonydevicecenter.tiles.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Presentation preview only: this is explicitly not an Android System UI capture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class,qualifiers="w412dp-h360dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TileGalleryRenderTest {
    @get:Rule val compose=createComposeRule()
    @Test fun fourQuickSettingsPresentations() {
        val state=AppState(access=Access.READY,connection=Connection.CONNECTED,
            headphone=HeadphoneState(noise=Noise(NoiseMode.ANC,17),bgm=false,cinema=true))
        compose.setContent { DeviceCenterTheme(dark=true,dynamic=false) {
            Surface {
                Column(Modifier.fillMaxSize().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("Quick Settings · presentation preview",style=MaterialTheme.typography.titleMedium)
                    HeadphoneToggle.entries.chunked(2).forEach { pair ->
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            pair.forEach { toggle ->
                                val p=toggle.presentation(state)
                                Surface(modifier=Modifier.weight(1f).height(104.dp),shape=RoundedCornerShape(28.dp),
                                    color=if(p.status==TileStatus.ACTIVE) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.Center) {
                                        Text(toggle.label,style=MaterialTheme.typography.titleMedium)
                                        Text(p.subtitle)
                                    }
                                }
                            }
                        }
                    }
                    Text("Fixture: ANC + Cinema. Each pair is mutually exclusive.",style=MaterialTheme.typography.bodySmall)
                }
            }
        } }
        compose.onNodeWithText("Ambient").assertExists()
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        val directory=File("build/ui-previews").apply { mkdirs() }
        File(directory,"phone-quick-settings-preview.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
}
