package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose regression tests verifying that Offline Build Studio hoists a
 * single [BuildStudioSectionState] across inspector tabs and resets it on screen disposal.
 */
@RunWith(RobolectricTestRunner::class)
class OfflineBuildStudioSectionStateComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.install(
            stringProvider = ViewerHostStringResourceProvider { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(), "string", app.packageName)
                if (id != 0) id else android.R.string.ok
            },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { 0 },
            mipmapProvider = ViewerHostMipmapResourceProvider { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else android.R.string.ok
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDownResourceBridge() {
        ViewerResourceBridge.install(
            stringProvider = ViewerHostStringResourceProvider { key -> 0x7F9A0000 + key.ordinal },
            pluralProvider = ViewerHostPluralResourceProvider { key -> 0x7F9B0000 + key.ordinal },
            drawableProvider = ViewerHostDrawableResourceProvider { key -> 0x7F9C0000 + key.ordinal },
            mipmapProvider = ViewerHostMipmapResourceProvider { key -> 0x7F9D0000 + key.ordinal },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun inspectorPanePreservesToggledAccordionSectionsAcrossTabSwitches() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val backend = OfflineSceneBuildBackend(state)
        lateinit var capturedScreenState: OfflineBuildStudioScreenState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                val screenState = rememberOfflineBuildStudioScreenState(
                    state = state,
                    accountScope = "agni:alice",
                    gridKey = GridCacheKey.DEFAULT,
                )
                capturedScreenState = screenState
                val prims = state.primsSnapshot()
                val propsMap: Map<UUID, ObjectInspectInfo> = remember(prims, state.revision) {
                    buildMap(prims.size) {
                        for (prim in prims) {
                            val uuid = prim.fullId ?: continue
                            val info = state.inspectInfoFor(prim.localId) ?: continue
                            put(uuid, info)
                        }
                    }
                }
                val selectedPrim = state.primarySelectedPrim()
                val selectedInspectInfo = selectedPrim?.let { state.inspectInfoFor(it.localId) }
                val posSizeDecimals = state.gridSettings.decimalPrecision
                val rotDecimals = if (posSizeDecimals == BuildGridSettings.DEFAULT_DECIMAL_PRECISION) 1 else posSizeDecimals
                val objectEditGuard = rememberOfflineBuildStudioObjectEditGuard(
                    state = state,
                    selectedPrim = selectedPrim,
                    posSizeDecimals = posSizeDecimals,
                    rotDecimals = rotDecimals,
                    onRequestExit = null,
                )
                val promotedRoots = state.promotedSelectedRoots()
                val anchorRootId = resolveAlignAnchorRootId(promotedRoots, state.primarySelectedId)
                val swatchSession = remember { BuildStudioMaterialSwatchSession() }
                val offlineMaterialEnv = remember { BuildMaterialEnvironment.Offline() }
                val snack = remember { SnackbarHostState() }

                OfflineBuildStudioInspectorPane(
                    modifier = Modifier,
                    ownVerticalScroll = true,
                    inspectorScrollState = rememberScrollState(),
                    state = state,
                    hasUnsavedChanges = false,
                    showRecoverAction = false,
                    backend = backend,
                    prims = prims,
                    propsMap = propsMap,
                    selectedPrim = selectedPrim,
                    selectedInspectInfo = selectedInspectInfo,
                    posSizeDecimals = posSizeDecimals,
                    rotDecimals = rotDecimals,
                    objectEditGuard = objectEditGuard,
                    promotedRoots = promotedRoots,
                    anchorRootId = anchorRootId,
                    undoRedoUi = OfflineBuildUndoRedoUiState(
                        canUndo = false,
                        canRedo = false,
                        undoContentDesc = "Undo",
                        redoContentDesc = "Redo",
                    ),
                    assetDisplayNames = emptyMap(),
                    offlineMaterialEnv = offlineMaterialEnv,
                    swatchSession = swatchSession,
                    snack = snack,
                    outboxStore = null,
                    normalizedAccountScope = "agni:alice",
                    hasSelectedAccount = true,
                    isProjectBusy = false,
                    isExportingCollada = false,
                    activeTab = screenState.activeTab,
                    onActiveTabChange = { screenState.activeTab = it },
                    sectionState = screenState.sectionState,
                    createPreset = screenState.createPreset,
                    onCreatePresetChange = { screenState.createPreset = it },
                    showWeightBreakdown = screenState.showWeightBreakdown,
                    onShowWeightBreakdownChange = { screenState.showWeightBreakdown = it },
                    showBudgetControls = screenState.showBudgetControls,
                    onShowBudgetControlsChange = { screenState.showBudgetControls = it },
                    customBudgetInput = screenState.customBudgetInput,
                    onCustomBudgetInputChange = { screenState.customBudgetInput = it },
                    statusBanner = screenState.statusBanner,
                    onStatusBannerChange = { screenState.statusBanner = it },
                    copiedFace = screenState.copiedFace,
                    onCopiedFaceChange = { screenState.copiedFace = it },
                    copiedShape = screenState.copiedShape,
                    onCopiedShapeChange = { screenState.copiedShape = it },
                    activeTransformClipboard = BuildTransformClipboard(),
                    onTransformClipboardChange = {},
                    onFocusCamera = { _, _ -> },
                    onShowLinearArray = {},
                    onShowColladaExportDialog = {},
                    openQueueOutboxDialog = {},
                    onRequestOpenPfs = {},
                    onRequestSavePfs = {},
                    onRequestRecoverPfs = {},
                    onOpenAssetPicker = { _, _, _, _, _ -> },
                    onStartFaceDropper = {},
                )
            }
        }

        composeRule.waitForIdle()
        assertFalse(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.CREATE_FOLIAGE))
        assertFalse(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.SHAPE_PATH_CUT))
        assertFalse(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.FEATURES_POINT_LIGHT))

        // Switch to Create tab and expand Foliage section (collapsed by default).
        composeRule.runOnIdle { capturedScreenState.activeTab = BuildStudioTab.CREATE }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.CREATE_FOLIAGE))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.CREATE_FOLIAGE))
        val _ = composeRule.onNodeWithTag("build_foliage_mode_tree").performScrollTo().assertIsDisplayed()

        // Switch to Shape tab and expand Path Cut section (tests OfflineBuildStudioShapeTabSection forwarding).
        composeRule.runOnIdle { capturedScreenState.activeTab = BuildStudioTab.SHAPE }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_PATH_CUT))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.SHAPE_PATH_CUT))

        // Switch to Features tab and expand Point Light section.
        composeRule.runOnIdle { capturedScreenState.activeTab = BuildStudioTab.FEATURES }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_POINT_LIGHT))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.FEATURES_POINT_LIGHT))

        // Switch back to Create tab: Foliage must remain expanded.
        composeRule.runOnIdle { capturedScreenState.activeTab = BuildStudioTab.CREATE }
        composeRule.waitForIdle()
        assertTrue(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.CREATE_FOLIAGE))
        val _ = composeRule.onNodeWithTag("build_foliage_mode_tree").performScrollTo().assertIsDisplayed()

        // Switch back to Shape and Features: overrides must still be intact.
        composeRule.runOnIdle { capturedScreenState.activeTab = BuildStudioTab.SHAPE }
        composeRule.waitForIdle()
        assertTrue(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.SHAPE_PATH_CUT))
        assertTrue(capturedScreenState.sectionState.isExpanded(BuildStudioSectionIds.FEATURES_POINT_LIGHT))
        assertEquals(3, capturedScreenState.sectionState.overrideCount)
    }

    @Test
    fun offlineBuildStudioScreenResetsAccordionSectionsOnDisposal() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val textureStore = LocalTextureRegistry()
        var showScreen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }) {
                if (showScreen) {
                    OfflineBuildStudioScreen(
                        state = state,
                        textureStore = textureStore,
                        accountScope = "agni:alice",
                        gridKey = GridCacheKey.DEFAULT,
                    )
                }
            }
        }

        composeRule.waitForIdle()

        // Switch to Create tab and expand Foliage section.
        val _ = composeRule.onNodeWithTag("offline_build_tab_create").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.CREATE_FOLIAGE))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_foliage_mode_tree").performScrollTo().assertIsDisplayed()

        // Dispose the screen and re-enter it.
        composeRule.runOnIdle { showScreen = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { showScreen = true }
        composeRule.waitForIdle()

        // Re-opening Create tab should show Foliage collapsed again.
        val _ = composeRule.onNodeWithTag("offline_build_tab_create").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_foliage_mode_tree").assertDoesNotExist()
    }
}
