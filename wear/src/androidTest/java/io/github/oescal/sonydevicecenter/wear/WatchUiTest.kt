package io.github.oescal.sonydevicecenter.wear
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.wear.compose.material3.MaterialTheme
import io.github.oescal.sony.wear.*
import org.junit.*
class WatchUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun offlineMutationsAreDisabled() {
        compose.setContent { MaterialTheme {
            WatchControls("noise",WatchState(Snapshot(noise=NoiseMode.ANC)),{},{
                Command(id="fixture",target=null,createdAt=System.currentTimeMillis(),action=it)
            })
        } }
        compose.onNodeWithText("Noise cancelling").performScrollTo().assertIsSelected().assertIsNotEnabled()
    }
}
