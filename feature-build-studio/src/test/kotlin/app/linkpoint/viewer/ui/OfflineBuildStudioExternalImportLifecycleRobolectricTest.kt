package app.linkpoint.viewer.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.OfflineBuildStudioController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class OfflineBuildStudioExternalImportLifecycleRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun screenStateSynchronizesExternalImportFlagWithControllerLifecycle() {
        val tempDir = Files.createTempDirectory("external_import_lifecycle_ctrl").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val controller = OfflineBuildStudioController(
                filesDir = tempDir,
                studioLocalAssetStore = StudioLocalAssetStore(
                    projectDir = Files.createTempDirectory("external_import_assets").toFile(),
                    pngCodec = MinimalRgbaPngCodec,
                    autoLoad = false,
                ),
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = scope,
                ioDispatcher = Dispatchers.Unconfined,
                mainDispatcher = Dispatchers.Unconfined,
                autosaveDebounceMs = 60_000L,
            )
            val externalProject = PrimforgeProject(
                manifest = PfsManifest(projectId = "ext-screen-sync", projectName = "Imported Screen Build"),
                prims = listOf(
                    LocalScenePrim(localId = 1L, name = "Box", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
                ),
            )
            val archiveBytes = ByteArrayOutputStream().also { PrimforgeProjectCodec.write(externalProject, it) }.toByteArray()

            lateinit var screenState: OfflineBuildStudioScreenState
            composeRule.setContent {
                val persistenceState by controller.persistenceState.collectAsStateWithLifecycle()
                screenState = rememberOfflineBuildStudioScreenState(
                    state = controller.state,
                    accountScope = "agni:alice",
                    gridKey = GridCacheKey.DEFAULT,
                )
                LaunchedEffect(controller, persistenceState.isExternallyImportedProject) {
                    screenState.importedFromExternalPfs = persistenceState.isExternallyImportedProject
                }
            }

            composeRule.waitForIdle()
            assertFalse(screenState.importedFromExternalPfs)

            runBlocking {
                val _ = controller.importPfs(ByteArrayInputStream(archiveBytes))
            }
            composeRule.waitForIdle()
            assertTrue(controller.isExternallyImportedProject())
            assertTrue(screenState.importedFromExternalPfs)

            runBlocking {
                controller.startNewLocalProject("Local Replacement")
            }
            composeRule.waitForIdle()
            assertFalse(controller.isExternallyImportedProject())
            assertFalse(screenState.importedFromExternalPfs)

            runBlocking {
                val _ = controller.importPfs(ByteArrayInputStream(archiveBytes))
            }
            composeRule.waitForIdle()
            assertTrue(screenState.importedFromExternalPfs)

            composeRule.runOnIdle {
                controller.state.replaceSceneObjects(emptyList(), clearHistory = true, notifyMutation = false)
            }
            composeRule.waitForIdle()
            assertFalse(controller.isExternallyImportedProject())
            assertFalse(screenState.importedFromExternalPfs)
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun controllerlessScreenStateResetsExternalImportFlagWhenSceneIsReplaced() {
        val state = OfflineBuildStudioState()
        lateinit var screenState: OfflineBuildStudioScreenState
        composeRule.setContent {
            screenState = rememberOfflineBuildStudioScreenState(
                state = state,
                accountScope = "agni:alice",
                gridKey = GridCacheKey.DEFAULT,
            )
            DisposableEffect(state) {
                state.setOnSceneReplacedListener {
                    screenState.resetExternalImportState()
                }
                onDispose {
                    state.setOnSceneReplacedListener(null)
                }
            }
        }

        composeRule.runOnIdle {
            screenState.importedFromExternalPfs = true
        }
        composeRule.waitForIdle()
        assertTrue(screenState.importedFromExternalPfs)

        composeRule.runOnIdle {
            state.replaceSceneObjects(emptyList(), clearHistory = true, notifyMutation = false)
        }
        composeRule.waitForIdle()
        assertFalse(screenState.importedFromExternalPfs)
    }
}
