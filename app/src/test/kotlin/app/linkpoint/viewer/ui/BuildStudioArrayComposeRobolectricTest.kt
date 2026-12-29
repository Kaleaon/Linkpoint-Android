package app.linkpoint.viewer.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.ProceduralArrayConfig
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.core.scene.ProceduralArrayMode
import app.linkpoint.core.scene.ProceduralArraySolver
import app.linkpoint.core.scene.ProceduralArraySourceMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BuildStudioArrayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun batchCreationHistoryRecordsUndoesAndEnforcesDepth() {
        val history = BuildBatchCreationHistory(maxDepth = 2)
        assertFalse(history.canUndo)
        history.record(BuildBatchCreationEntry(emptyList(), ProceduralArrayMode.LINEAR, false))
        assertFalse(history.canUndo)

        history.record(BuildBatchCreationEntry(listOf(1L, 2L), ProceduralArrayMode.LINEAR, true))
        history.record(BuildBatchCreationEntry(listOf(3L, 4L), ProceduralArrayMode.RADIAL, true))
        history.record(BuildBatchCreationEntry(listOf(5L, 6L), ProceduralArrayMode.ARCH, false))
        assertEquals(2, history.depth)

        val firstUndo = history.undo()
        assertEquals(listOf(5L, 6L), firstUndo?.createdLocalIds)
        val secondUndo = history.undo()
        assertEquals(listOf(3L, 4L), secondUndo?.createdLocalIds)
        assertNull(history.undo())
    }

    @Test
    fun resolveBuildUndoRedoUiStatePrioritizesBatchCreationOnArrayTab() {
        val resources = ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val ui = resolveBuildUndoRedoUiState(
            resources = resources,
            activeTab = BuildStudioTab.ARRAY,
            hasSelectedObject = false,
            canUndoBuild = false,
            canRedoBuild = false,
            canUndoBatch = false,
            canRedoBatch = false,
            lastEditWasBatch = false,
            nextUndoKindLabel = null,
            nextRedoKindLabel = null,
            canUndoBatchCreation = true,
        )
        assertTrue(ui.canUndo)
        assertTrue(ui.preferBatchCreationUndo)
        assertFalse(ui.preferBatchUndo)
    }

    @Test
    fun offlineArrayTabPublishesGhostPreviewAndCommitsWithSingleUndo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val initialCount = state.scene.size
        var latestPreview: ProceduralArrayGhostPreview? = null
        var lastStatus: Pair<String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineBuildStudioArrayTabHost(
                    backend = backend,
                    selectedPrim = state.scene.snapshot().firstOrNull(),
                    onUpdateArrayGhostPreview = { latestPreview = it },
                    onStatus = { msg, err -> lastStatus = msg to err },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        // Initial ghost preview published without mutating the scene
        composeRule.waitForIdle()
        assertNotNull(latestPreview)
        assertEquals(initialCount, state.scene.size)

        // Switch through all 5 modes and confirm >= 48dp touch targets & zero scene mutation
        for (mode in ProceduralArrayMode.entries) {
            val tag = "build_array_mode_${mode.name.lowercase()}"
            composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(initialCount, state.scene.size)
            assertNotNull(latestPreview)
        }

        // Now on ARCH mode: trigger Generate and verify atomic commit + single undo
        val expectedGenerated = latestPreview!!.instances.size
        composeRule.onNodeWithTag("build_array_generate_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(initialCount + expectedGenerated, state.scene.size)
        assertEquals(false, lastStatus?.second)

        // Single undo reverts entire generated array
        assertNotNull(state.undo())
        assertEquals(initialCount, state.scene.size)
    }

    @Test
    fun preflightBlockersDisableGenerateButtonAndShowBanners() {
        val solution = ProceduralArraySolver.solve(
            origin = Vec3(128f, 128f, 25f),
            config = ProceduralArrayConfig(mode = ProceduralArrayMode.RADIAL, count = 12, radius = 6f),
        )
        val parcel = ParcelInfo(
            localId = 1,
            name = "Small Parcel",
            description = "",
            areaSqm = 512,
            ownerId = null,
            maxPrims = 100,
            totalPrims = 95,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val connectedPreflight = ProceduralArraySolver.evaluatePreflight(
            solution = solution,
            autoLink = true,
            isLiveSession = true,
            isConnected = true,
            rlvaAllowsRez = false,
            sourceObjectModifiable = true,
            parcel = parcel,
            selfId = UUID.randomUUID(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioArrayTab(
                    config = ProceduralArrayConfig(mode = ProceduralArrayMode.RADIAL, count = 12, radius = 6f),
                    onConfigChange = {},
                    sourceMode = ProceduralArraySourceMode.PRESET,
                    onSourceModeChange = {},
                    selectedPreset = PrimPreset.BOX,
                    onSelectedPresetChange = {},
                    hasSelectedPrim = false,
                    autoLink = true,
                    onAutoLinkChange = {},
                    solution = solution,
                    preflight = connectedPreflight,
                    isGenerating = false,
                    progress = null,
                    partialCreatedLocalIds = emptyList(),
                    onGenerate = {},
                    onCancelGenerate = {},
                    onCleanupPartial = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeRule.onNodeWithTag("build_array_blocker_rlva").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("build_array_blocker_parcel_capacity").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("build_array_generate_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun disconnectedLivePreflightBlocksGenerateAndShowsBanner() {
        val solution = ProceduralArraySolver.solve(
            origin = Vec3(128f, 128f, 25f),
            config = ProceduralArrayConfig(mode = ProceduralArrayMode.RADIAL, count = 12, radius = 6f),
        )
        val disconnectedPreflight = ProceduralArraySolver.evaluatePreflight(
            solution = solution,
            autoLink = true,
            isLiveSession = true,
            isConnected = false,
            rlvaAllowsRez = true,
            sourceObjectModifiable = true,
            parcel = null,
            selfId = UUID.randomUUID(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioArrayTab(
                    config = ProceduralArrayConfig(mode = ProceduralArrayMode.RADIAL, count = 12, radius = 6f),
                    onConfigChange = {},
                    sourceMode = ProceduralArraySourceMode.PRESET,
                    onSourceModeChange = {},
                    selectedPreset = PrimPreset.BOX,
                    onSelectedPresetChange = {},
                    hasSelectedPrim = false,
                    autoLink = true,
                    onAutoLinkChange = {},
                    solution = solution,
                    preflight = disconnectedPreflight,
                    isGenerating = false,
                    progress = null,
                    partialCreatedLocalIds = emptyList(),
                    onGenerate = {},
                    onCancelGenerate = {},
                    onCleanupPartial = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeRule.onNodeWithTag("build_array_blocker_disconnected").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("build_array_generate_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun arrayPreflightAndBlockerPluralsFormatSingularAndPluralCounts() {
        val resources = ApplicationProvider.getApplicationContext<android.content.Context>().resources

        assertEquals(
            "Requested 1 prim exceeds the 0 remaining parcel prims.",
            resources.getQuantityString(R.plurals.world_build_array_blocker_parcel_capacity, 1, 1, 0),
        )
        assertEquals(
            "Requested 12 prims exceeds the 5 remaining parcel prims.",
            resources.getQuantityString(R.plurals.world_build_array_blocker_parcel_capacity, 12, 12, 5),
        )
        assertEquals(
            "Requested 1 prim exceeds the 256 prim limit.",
            resources.getQuantityString(R.plurals.world_build_array_blocker_too_many_prims, 1, 1, 256),
        )
        assertEquals(
            "Requested 300 prims exceeds the 256 prim limit.",
            resources.getQuantityString(R.plurals.world_build_array_blocker_too_many_prims, 300, 300, 256),
        )
        assertEquals(
            "Parcel capacity remaining: 1 prim",
            resources.getQuantityString(R.plurals.world_build_array_parcel_capacity, 1, 1),
        )
        assertEquals(
            "Parcel capacity remaining: 5 prims",
            resources.getQuantityString(R.plurals.world_build_array_parcel_capacity, 5, 5),
        )
        assertEquals(
            "1 / 256 prim · 0.0 m max span · Ready",
            resources.getQuantityString(R.plurals.world_build_array_preflight_summary, 1, 1, 256, "0.0", "Ready"),
        )
        assertEquals(
            "12 / 256 prims · 6.0 m max span · Ready",
            resources.getQuantityString(R.plurals.world_build_array_preflight_summary, 12, 12, 256, "6.0", "Ready"),
        )
    }
}
