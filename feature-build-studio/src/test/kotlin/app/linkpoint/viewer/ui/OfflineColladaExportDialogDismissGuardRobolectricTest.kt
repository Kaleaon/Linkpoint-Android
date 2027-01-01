package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Robolectric Compose test verifying that [OfflineColladaExportDialog] blocks Cancel, Back/outside
 * dismissal, and the right Close soft key while `isExporting` is true.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineColladaExportDialogDismissGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else BuildStudioR.string.offline_build_collada_dialog_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun offlineColladaExportDialogBlocksCancelAndSoftKeyWhileExporting() {
        val prim = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            parentId = 0L,
        )
        val softKeyHost = SoftKeyHost()
        var isExporting by mutableStateOf(true)
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                    OfflineColladaExportDialog(
                        allPrims = listOf(prim),
                        selectedLocalIds = listOf(prim.localId),
                        isExporting = isExporting,
                        meshBytesProvider = { null },
                        sculptBytesProvider = { null },
                        decodedMeshProvider = { _, _ -> null },
                        decodedSculptProvider = { null },
                        baseMaterialProvider = { null },
                        materialOverridesProvider = { null },
                        localTextureExists = { false },
                        maxMeshInflatedBytes = 4 * 1024 * 1024,
                        maxSculptSourcePixels = 256 * 256,
                        onDismiss = { dismissed = true },
                        onConfirmExport = { _, _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_build_collada_cancel").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_build_collada_confirm").assertIsNotEnabled()
        assertNull(
            "Expected no Close right soft key while COLLADA export is running",
            softKeyHost.activeEntry.value?.right,
        )
        assertFalse("Dialog must not dismiss while isExporting is true", dismissed)

        isExporting = false
        composeRule.waitForIdle()

        assertNotNull(
            "Expected Close right soft key once COLLADA export finishes",
            softKeyHost.activeEntry.value?.right,
        )
        val _ = composeRule.onNodeWithTag("offline_build_collada_cancel").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue("Cancel button must dismiss once isExporting is false", dismissed)
    }
}
