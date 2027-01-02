package app.linkpoint.viewer.ui

import android.os.Looper
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleSortOrder
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceRuleStyle
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextureConsoleComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val fullId = UUID.fromString("a4f9c2e1-0000-0000-0000-000000000001")
    private val previewId = UUID.fromString("7b12d08a-0000-0000-0000-000000000002")
    private val failedId = UUID.fromString("9f04a311-0000-0000-0000-000000000003")
    private val liveAddedId = UUID.fromString("deadbeef-0000-0000-0000-000000000004")

    private fun sampleSnapshot(): TextureConsoleSnapshot = TextureConsoleSnapshot(
        entries = listOf(
            TextureConsoleEntry(
                id = fullId,
                width = 1024,
                height = 1024,
                targetMaxDimension = 1024,
                streamState = TextureConsoleStreamState.POOLED_FULL,
                priorityTier = TextureConsoleEntry.TIER_SELF_AVATAR,
                distanceMeters = 1.2f,
                isPreviewMip = false,
                residentGpuBytes = 4L * 1024L * 1024L,
            ),
            TextureConsoleEntry(
                id = previewId,
                width = 512,
                height = 512,
                targetMaxDimension = 1024,
                streamState = TextureConsoleStreamState.POOLED_PREVIEW,
                priorityTier = TextureConsoleEntry.TIER_WORLD_NEAR,
                distanceMeters = 6.4f,
                isPreviewMip = true,
                residentGpuBytes = 1024L * 1024L,
            ),
            TextureConsoleEntry(
                id = failedId,
                width = 0,
                height = 0,
                targetMaxDimension = 512,
                streamState = TextureConsoleStreamState.FAILED,
                priorityTier = TextureConsoleEntry.TIER_WORLD_DISTANT,
                distanceMeters = 28.0f,
                isPreviewMip = false,
                residentGpuBytes = 0L,
            ),
        ),
        totalResidentCount = 2,
        totalTrackedCount = 3,
        totalResidentGpuBytes = 5L * 1024L * 1024L,
        truncated = false,
    )

    @Test
    fun sheetRendersSummaryFilterSortSearchFreezeCopyAndEvictWithAccessibleTouchTargets() {
        var snapshot by mutableStateOf(sampleSnapshot())
        var isFrozen by mutableStateOf(false)
        val copiedUuids = mutableListOf<String>()
        val evictedIds = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("material_design_dark")) {
                TextureConsoleSheet(
                    snapshot = snapshot,
                    trackedGpuMb = 184,
                    vramBudgetMb = 256,
                    assetTelemetry = AssetPipelineTelemetry(
                        textures = AssetFetcherTelemetry(
                            ramHits = 82,
                            diskHits = 14,
                            misses = 4,
                        ),
                    ),
                    streamerStats = TextureStreamerTelemetry(
                        queuedCount = 4,
                        activeCount = 2,
                    ),
                    isFrozen = isFrozen,
                    onToggleFreeze = { isFrozen = !isFrozen },
                    onEvictTexture = { evictedIds += it },
                    onDismiss = {},
                    onCopyText = { copiedUuids += it },
                )
            }
        }

        // Verify Firestorm-style VRAM summary & cache stats
        composeRule.onNodeWithTag("texture_console_vram_text")
            .assertIsDisplayed()
            .assertTextContains("184", substring = true)
            .assertTextContains("256", substring = true)
            .assertTextContains("72%", substring = true)
        composeRule.onNodeWithTag("texture_console_cache_text")
            .assertIsDisplayed()
            .assertTextContains("RAM", substring = true)
            .assertTextContains("Disk", substring = true)

        // Verify >= 48dp touch targets on key interactive controls
        composeRule.onNodeWithTag("texture_console_freeze_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("texture_console_sort_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("texture_console_filter_ALL").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("texture_console_copy_$fullId").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("texture_console_evict_$fullId").assertHeightIsAtLeast(48.dp)

        // Freeze updates and mutate incoming snapshot — frozen view must keep original rows
        composeRule.onNodeWithTag("texture_console_freeze_button").performClick()
        assertTrue(isFrozen)
        snapshot = snapshot.copy(
            entries = snapshot.entries + TextureConsoleEntry(
                id = liveAddedId,
                width = 512,
                height = 512,
                targetMaxDimension = 512,
                streamState = TextureConsoleStreamState.POOLED_FULL,
                residentGpuBytes = 2L * 1024L * 1024L,
            ),
            totalResidentCount = 3,
            totalTrackedCount = 4,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("texture_console_row_$liveAddedId").assertDoesNotExist()

        // While frozen, Copy UUID, filter chips, and search stay responsive
        composeRule.onNodeWithTag("texture_console_copy_$fullId").performClick()
        assertEquals(listOf(fullId.toString()), copiedUuids)

        composeRule.onNodeWithTag("texture_console_filter_FAILED").performClick()
        composeRule.onNodeWithTag("texture_console_row_$failedId").assertIsDisplayed()
        composeRule.onNodeWithTag("texture_console_row_$fullId").assertDoesNotExist()

        // Evict action fires with the row UUID
        composeRule.onNodeWithTag("texture_console_evict_$failedId").performClick()
        assertEquals(listOf(failedId), evictedIds)

        // Reset filter to All, test UUID prefix search
        composeRule.onNodeWithTag("texture_console_filter_ALL").performClick()
        composeRule.onNodeWithTag("texture_console_search_input").performTextInput("7b12")
        composeRule.onNodeWithTag("texture_console_row_$previewId").assertIsDisplayed()
        composeRule.onNodeWithTag("texture_console_row_$fullId").assertDoesNotExist()
        composeRule.onNodeWithTag("texture_console_clear_search_button").performClick()

        // Resume restores live updates and shows the newly added texture
        composeRule.onNodeWithTag("texture_console_freeze_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("texture_console_list")
            .performScrollToNode(hasTestTag("texture_console_row_$liveAddedId"))
        composeRule.onNodeWithTag("texture_console_row_$liveAddedId").assertIsDisplayed()
    }

    @Test
    fun performanceOverlayAssetSectionExposesQuickOpenTextureConsoleAction() {
        var opened = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("material_design_dark")) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 60, frameTimeMs = 16.6f),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = true,
                    onDisableOverlay = {},
                    telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    onOpenTextureConsole = { opened = true },
                )
            }
        }

        composeRule.onNodeWithTag("world_perf_overlay_asset_toggle").performClick()
        composeRule.onNodeWithTag("world_perf_overlay_open_texture_console_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(opened)
    }

    @Test
    fun developerSettingsPerfPanelLaunchesTextureConsoleSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("material_design_dark")) {
                DeveloperSettingsScreen(
                    host = app.host,
                )
            }
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("dev_open_texture_console_button"))
        composeRule.onNodeWithTag("dev_open_texture_console_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.onNodeWithTag("texture_console_sheet").assertIsDisplayed()
    }

    @Test
    fun cyberpunkAndHighContrastUseChamferedTokensAndCompactSingleRowBadges() {
        var observedLook: ResolvedLook? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_dark"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = true,
            ) {
                observedLook = LocalLinkpointLook.current
                TextureConsoleSheet(
                    snapshot = sampleSnapshot(),
                    trackedGpuMb = 184,
                    vramBudgetMb = 256,
                    assetTelemetry = null,
                    streamerStats = null,
                    isFrozen = false,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                )
            }
        }

        val look = requireNotNull(observedLook)
        val expectedCyberpunkCompactChamfer = CutCornerShape(
            topStart = 0.dp,
            topEnd = 4.dp,
            bottomEnd = 0.dp,
            bottomStart = 4.dp,
        )
        assertEquals(expectedCyberpunkCompactChamfer, look.chipShape)
        assertEquals(expectedCyberpunkCompactChamfer, look.progressTrackShape)
        assertEquals(expectedCyberpunkCompactChamfer, look.badgeShape)
        assertTrue(look.highContrast)
        assertEquals(2.dp, look.controlBorderWidth)

        composeRule.onNodeWithTag("texture_console_freeze_button").assertIsDisplayed()
        composeRule.onNodeWithTag("texture_console_vram_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("texture_console_row_state_$fullId").assertIsDisplayed()
        composeRule.onNodeWithTag("texture_console_row_state_$previewId").assertIsDisplayed()
        composeRule.onNodeWithTag("texture_console_row_state_$failedId").assertIsDisplayed()

        // UUID, status badge, and VRAM size must stay on one compact row
        val uuidBounds = composeRule.onNodeWithTag("texture_console_row_uuid_$fullId").getUnclippedBoundsInRoot()
        val badgeBounds = composeRule.onNodeWithTag("texture_console_row_state_$fullId").getUnclippedBoundsInRoot()
        val vramBounds = composeRule.onNodeWithTag("texture_console_row_vram_$fullId").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected badge ($badgeBounds) to sit to the right of UUID ($uuidBounds)",
            badgeBounds.left >= uuidBounds.right,
        )
        assertTrue(
            "Expected VRAM ($vramBounds) to sit to the right of badge ($badgeBounds)",
            vramBounds.left >= badgeBounds.right,
        )
        assertTrue(
            "Expected UUID ($uuidBounds) and badge ($badgeBounds) to share one row vertically",
            badgeBounds.top < uuidBounds.bottom && uuidBounds.top < badgeBounds.bottom,
        )
    }

    @Test
    fun rowStateBadgesMeetWcagAaAndHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, highContrast = highContrast)
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (state in TextureConsoleStreamState.entries) {
                    val tone = textureConsoleStateBadgeTone(state)
                    val colors = AccessibleControlsDefaults.resolveStatusBadgeColors(
                        tone = tone,
                        surface = cs.surfaceContainer,
                        surfaceVariant = cs.surfaceVariant,
                        onSurface = cs.onSurface,
                        onSurfaceVariant = cs.onSurfaceVariant,
                        primary = cs.primary,
                        error = cs.error,
                        ok = lp.ok,
                        warn = lp.warn,
                        outlineVariant = cs.outlineVariant,
                        highContrast = highContrast,
                    )
                    val tag = "${palette.key}(hc=$highContrast,$state)"
                    val textRatio = ColorContrast.contrastRatio(colors.textTint, colors.effectiveBackground)
                    val borderOuterRatio = ColorContrast.contrastRatio(colors.borderColor, cs.surfaceContainer)
                    val borderInnerRatio = ColorContrast.contrastRatio(colors.borderColor, colors.effectiveBackground)
                    if (textRatio < textFloor - 0.05) {
                        failures += "$tag text=${"%.2f".format(textRatio)}:1 < $textFloor"
                    }
                    if (borderOuterRatio < chromeFloor - 0.05) {
                        failures += "$tag borderOuter=${"%.2f".format(borderOuterRatio)}:1 < $chromeFloor"
                    }
                    if (borderInnerRatio < chromeFloor - 0.05) {
                        failures += "$tag borderInner=${"%.2f".format(borderInnerRatio)}:1 < $chromeFloor"
                    }
                }
            }
        }

        assertTrue(
            "TextureConsoleRowCard badge contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsLayoutPackRendersSheetHeaderControlsAndRowsWithAccessibleTags() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedTitle = SettingsThemeStyle.formatTitle(
            app.getString(R.string.texture_console_title),
            LayoutPacks.LCARS,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                TextureConsoleSheet(
                    snapshot = sampleSnapshot(),
                    trackedGpuMb = 184,
                    vramBudgetMb = 256,
                    assetTelemetry = AssetPipelineTelemetry(
                        textures = AssetFetcherTelemetry(ramHits = 82, diskHits = 14, misses = 4),
                    ),
                    streamerStats = TextureStreamerTelemetry(queuedCount = 4, activeCount = 2),
                    isFrozen = false,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_console_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_console_close_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_console_freeze_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("texture_console_vram_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_console_row_$fullId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_console_row_state_$fullId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_console_copy_$fullId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("texture_console_evict_$fullId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun narrow320dpAt2xFontScaleStacksSearchSortAndCardActionsWithoutClipping() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    TextureConsoleSheet(
                        snapshot = sampleSnapshot(),
                        trackedGpuMb = 184,
                        vramBudgetMb = 256,
                        assetTelemetry = null,
                        streamerStats = null,
                        isFrozen = false,
                        onToggleFreeze = {},
                        onEvictTexture = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val searchBounds = composeRule.onNodeWithTag("texture_console_search_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val sortBounds = composeRule.onNodeWithTag("texture_console_sort_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected UUID search field to retain usable width >= 200.dp on 320dp screen, got ${searchBounds.width}",
            searchBounds.width >= 200.dp,
        )
        assertTrue(
            "Expected Sort button ($sortBounds) to stack below Search input ($searchBounds) at 320dp/2.0x",
            sortBounds.top >= searchBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected Sort button ($sortBounds) to stay within 320.dp width",
            sortBounds.right <= 320.dp + 1.dp,
        )

        composeRule.onNodeWithTag("texture_console_evict_$fullId").performScrollTo()
        val uuidBounds = composeRule.onNodeWithTag("texture_console_row_uuid_$fullId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val badgeBounds = composeRule.onNodeWithTag("texture_console_row_state_$fullId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val vramBounds = composeRule.onNodeWithTag("texture_console_row_vram_$fullId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected VRAM ($vramBounds) to stack below UUID ($uuidBounds) and badge ($badgeBounds) at 320dp/2.0x",
            vramBounds.top >= uuidBounds.bottom - 1.dp && vramBounds.top >= badgeBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected UUID ($uuidBounds), badge ($badgeBounds), and VRAM ($vramBounds) to stay unclipped within 320.dp",
            uuidBounds.right <= 320.dp + 1.dp &&
                badgeBounds.right <= 320.dp + 1.dp &&
                vramBounds.right <= 320.dp + 1.dp,
        )

        val metaBounds = composeRule.onNodeWithTag("texture_console_row_meta_$fullId")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val copyBounds = composeRule.onNodeWithTag("texture_console_copy_$fullId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val evictBounds = composeRule.onNodeWithTag("texture_console_evict_$fullId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Copy ($copyBounds) to stack below metadata ($metaBounds) on narrow 320dp/2.0x card",
            copyBounds.top >= metaBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected Copy ($copyBounds) and Evict ($evictBounds) to stay unclipped within 320.dp",
            copyBounds.right <= 320.dp + 1.dp && evictBounds.right <= 320.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscapeCompactHeightUsesUnifiedScrollWithoutNestedLazyColumnTrap() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
                ) {
                    TextureConsoleSheet(
                        snapshot = sampleSnapshot(),
                        trackedGpuMb = 184,
                        vramBudgetMb = 256,
                        assetTelemetry = null,
                        streamerStats = null,
                        isFrozen = false,
                        onToggleFreeze = {},
                        onEvictTexture = {},
                        onDismiss = {},
                        modifier = Modifier.heightIn(max = 260.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_console_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_console_row_$fullId").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_console_row_$previewId").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("texture_console_row_$failedId").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun controlsExposeAccessibleRolesStatesSelectableGroupAndPoliteLiveRegions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val fullShortUuid = fullId.toString().substring(0, 8)
        val expectedCopyCd = app.getString(R.string.texture_console_action_copy_cd, fullShortUuid)
        val expectedCopiedCd = app.getString(R.string.texture_console_action_copied_cd, fullShortUuid)

        var isFrozen by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("material_design_dark")) {
                TextureConsoleSheet(
                    snapshot = sampleSnapshot().copy(
                        totalTrackedCount = 10,
                        truncated = true,
                    ),
                    trackedGpuMb = 184,
                    vramBudgetMb = 256,
                    assetTelemetry = null,
                    streamerStats = null,
                    isFrozen = isFrozen,
                    onToggleFreeze = { isFrozen = !isFrozen },
                    onEvictTexture = {},
                    onDismiss = {},
                    onCopyText = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Freeze button exposes Role.Button and ToggleableState
        composeRule.onNodeWithTag("texture_console_freeze_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("texture_console_freeze_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        // Sort button exposes Role.Button and collapsed/expanded StateDescription; dropdown items expose Selected
        composeRule.onNodeWithTag("texture_console_sort_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("texture_console_sort_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        composeRule.onNodeWithTag("texture_console_sort_option_${TextureConsoleSortOrder.VRAM.name}")
            .assertIsSelected()
        composeRule.onNodeWithTag("texture_console_sort_option_${TextureConsoleSortOrder.STATE.name}")
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("texture_console_sort_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))

        // Filter row exposes SelectableGroup and filter chips expose Selected state
        composeRule.onNodeWithTag("texture_console_filter_row")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
        composeRule.onNodeWithTag("texture_console_filter_ALL").assertIsSelected()
        composeRule.onNodeWithTag("texture_console_filter_FAILED").assertIsNotSelected()

        // Truncated notice exposes polite live region
        composeRule.onNodeWithTag("texture_console_truncated_notice")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Copy button scopes polite live region to copied state and updates contentDescription with shortUuid
        val copyBefore = composeRule.onNodeWithTag("texture_console_copy_$fullId")
            .assertContentDescriptionEquals(expectedCopyCd)
            .fetchSemanticsNode()
        assertNull(
            "Expected copy button to omit LiveRegion before copy activation",
            copyBefore.config.getOrNull(SemanticsProperties.LiveRegion),
        )
        composeRule.onNodeWithTag("texture_console_copy_$fullId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("texture_console_copy_$fullId")
            .assertContentDescriptionEquals(expectedCopiedCd)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Empty state exposes polite live region when filter yields no matches
        composeRule.onNodeWithTag("texture_console_filter_STREAMING").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("texture_console_empty_state")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun shouldStackTextureConsoleRowHeaderHonorsWidthAndFontScaleThresholds() {
        assertFalse(shouldStackTextureConsoleRowHeader(availableWidth = 360.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldStackTextureConsoleRowHeader(availableWidth = 400.dp, effectiveFontScale = 1.49f))
        assertTrue(shouldStackTextureConsoleRowHeader(availableWidth = 359.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldStackTextureConsoleRowHeader(availableWidth = 400.dp, effectiveFontScale = 1.5f))
    }

    @Test
    fun hostSheetDoesNotBlockInitialCompositionAndKeepsFrozenStateStableDuringBackgroundRefreshes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialSnapshot = sampleSnapshot()
        val updatedSnapshot = initialSnapshot.copy(
            entries = initialSnapshot.entries + TextureConsoleEntry(
                id = liveAddedId,
                width = 512,
                height = 512,
                targetMaxDimension = 512,
                streamState = TextureConsoleStreamState.POOLED_FULL,
                residentGpuBytes = 2L * 1024L * 1024L,
            ),
            totalResidentCount = 3,
            totalTrackedCount = 4,
        )

        val activeSnapshot = AtomicReference(initialSnapshot)
        val firstSnapshotEntered = CountDownLatch(1)
        val releaseFirstSnapshot = CountDownLatch(1)
        val snapshotCalls = AtomicInteger(0)
        val calledOnMainThread = AtomicBoolean(false)

        val fakeEngine = Proxy.newProxyInstance(
            WorldRenderEngine::class.java.classLoader,
            arrayOf(WorldRenderEngine::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "textureConsoleSnapshot" -> {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        calledOnMainThread.set(true)
                    }
                    if (snapshotCalls.incrementAndGet() == 1) {
                        firstSnapshotEntered.countDown()
                        val _ = releaseFirstSnapshot.await(5, TimeUnit.SECONDS)
                    }
                    activeSnapshot.get()
                }

                "equals" -> proxy === args?.firstOrNull()

                "hashCode" -> System.identityHashCode(proxy)

                "toString" -> "FakeTextureConsoleWorldRenderEngine"

                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    java.lang.Void.TYPE -> Unit
                    else -> null
                }
            }
        } as WorldRenderEngine

        host.registerActiveRenderEngine(fakeEngine)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("material_design_dark")) {
                    TextureConsoleHostSheet(
                        host = host,
                        onDismiss = {},
                    )
                }
            }

            // Initial composition must complete and render the sheet while the first snapshot call is still blocked.
            val _ = composeRule.onNodeWithTag("texture_console_sheet").assertIsDisplayed()
            assertTrue(
                "Expected background polling to invoke host.textureConsoleSnapshot()",
                firstSnapshotEntered.await(5, TimeUnit.SECONDS),
            )
            assertFalse(
                "Expected textureConsoleSnapshot() to run off the main thread",
                calledOnMainThread.get(),
            )

            releaseFirstSnapshot.countDown()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("texture_console_row_$fullId"))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("texture_console_row_$fullId").assertIsDisplayed()

            // Freeze and update the backing snapshot; frozen state must stay stable across poll intervals and eviction.
            composeRule.onNodeWithTag("texture_console_freeze_button").performClick()
            composeRule.waitForIdle()
            activeSnapshot.set(updatedSnapshot)
            composeRule.onNodeWithTag("texture_console_evict_$fullId").performClick()
            composeRule.mainClock.advanceTimeBy(TEXTURE_CONSOLE_POLL_INTERVAL_MS + 150L)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("texture_console_row_$fullId").assertIsDisplayed()
            composeRule.onNodeWithTag("texture_console_row_$liveAddedId").assertDoesNotExist()
            assertFalse(
                "Expected all textureConsoleSnapshot() calls to stay off the main thread",
                calledOnMainThread.get(),
            )
        } finally {
            releaseFirstSnapshot.countDown()
            host.unregisterActiveRenderEngine(fakeEngine)
        }
    }

    @Test
    fun vramMeterExposesProgressBarRangeInfoAndLocalizedSeverityBadgeAcrossTiers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedCd = app.getString(FeatureWorldToolsR.string.texture_console_vram_bar_cd)
        val normalLabel = app.getString(FeatureWorldToolsR.string.texture_console_vram_tier_normal)
        val warningLabel = app.getString(FeatureWorldToolsR.string.texture_console_vram_tier_warning)
        val criticalLabel = app.getString(FeatureWorldToolsR.string.texture_console_vram_tier_critical)

        var trackedGpuMb by mutableIntStateOf(100)
        var vramBudgetMb by mutableIntStateOf(256)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("material_design_dark")) {
                TextureConsoleSheet(
                    snapshot = sampleSnapshot(),
                    trackedGpuMb = trackedGpuMb,
                    vramBudgetMb = vramBudgetMb,
                    assetTelemetry = null,
                    streamerStats = null,
                    isFrozen = false,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Normal tier (< 60%)
        val normalBar = composeRule.onNodeWithTag("texture_console_vram_bar")
        val _ = normalBar
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expectedCd)
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 100f / 256f, range = 0f..1f))
        val normalState = normalBar.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertTrue("Expected Normal tier in stateDescription, got: $normalState", normalState?.contains(normalLabel) == true)
        val _ = composeRule.onNodeWithTag("texture_console_vram_tier_badge")
            .assertIsDisplayed()
            .assertTextContains(normalLabel)

        // Warning tier (>= 60%, < 85%)
        composeRule.runOnUiThread { trackedGpuMb = 184 }
        composeRule.waitForIdle()

        val warningBar = composeRule.onNodeWithTag("texture_console_vram_bar")
        val _ = warningBar
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expectedCd)
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 184f / 256f, range = 0f..1f))
        val warningState = warningBar.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertTrue("Expected Warning tier in stateDescription, got: $warningState", warningState?.contains(warningLabel) == true)
        val _ = composeRule.onNodeWithTag("texture_console_vram_tier_badge")
            .assertIsDisplayed()
            .assertTextContains(warningLabel)

        // Critical tier (>= 85%)
        composeRule.runOnUiThread { trackedGpuMb = 224 }
        composeRule.waitForIdle()

        val criticalBar = composeRule.onNodeWithTag("texture_console_vram_bar")
        val _ = criticalBar
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expectedCd)
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 224f / 256f, range = 0f..1f))
        val criticalState = criticalBar.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertTrue("Expected Critical tier in stateDescription, got: $criticalState", criticalState?.contains(criticalLabel) == true)
        val _ = composeRule.onNodeWithTag("texture_console_vram_tier_badge")
            .assertIsDisplayed()
            .assertTextContains(criticalLabel)

        // Zero budget clamps safely to 0f without NaN
        composeRule.runOnUiThread { vramBudgetMb = 0 }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("texture_console_vram_bar")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0f, range = 0f..1f))
        val _ = composeRule.onNodeWithTag("texture_console_vram_tier_badge")
            .assertIsDisplayed()
            .assertTextContains(normalLabel)
    }

    @Test
    fun swissGridSortSelectorKeepsNeutralFillAndFourSidedOutlineWithoutTopOnlyRule() {
        lateinit var capturedLook: ResolvedLook
        lateinit var capturedCs: ColorScheme

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.SWISS) {
                capturedLook = LocalLinkpointLook.current
                capturedCs = MaterialTheme.colorScheme
                TextureConsoleSheet(
                    snapshot = sampleSnapshot(),
                    trackedGpuMb = 128,
                    vramBudgetMb = 256,
                    assetTelemetry = null,
                    streamerStats = null,
                    isFrozen = false,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sortButton = composeRule.onNodeWithTag("texture_console_sort_button")
        val _ = sortButton.assertIsDisplayed()

        // Collapsed state: neutral surfaceContainer fill + 4-sided outlineVariant border, no top-only rule.
        val collapsedNode = sortButton.fetchSemanticsNode()
        assertTrue(
            "Swiss Grid sort selector collapsed must keep surfaceContainer fill",
            collapsedNode.observedBackgroundColors().contains(capturedCs.surfaceContainer),
        )
        val collapsedBorder = capturedLook.borderStroke(color = capturedCs.outlineVariant)
        assertEquals(
            "Swiss Grid sort selector collapsed must draw 4-sided outlineVariant border",
            listOf(ObservedBorder(width = collapsedBorder.width, color = capturedCs.outlineVariant, shape = capturedLook.inputShape)),
            collapsedNode.observedBorders(),
        )

        val (collapsedStyle, collapsedPolicy) = resolveThemedSurfacePolicy(
            look = capturedLook,
            colorScheme = capturedCs,
            glassEnabled = false,
            role = ThemedSurfaceRole.TILE,
            shape = capturedLook.inputShape,
            containerColor = capturedCs.surfaceContainer,
            border = collapsedBorder,
            allowRuleBorderRouting = false,
            allowNeutralCardFillNormalization = false,
        )
        val collapsedRule = resolveThemedSurfaceRuleStyle(
            look = capturedLook,
            role = ThemedSurfaceRole.TILE,
            useDefaultBorder = true,
            border = collapsedBorder,
            borderColor = null,
            containerColor = capturedCs.surfaceContainer,
            colorScheme = capturedCs,
            allowRuleBorderRouting = false,
        )
        assertEquals(capturedCs.surfaceContainer, collapsedStyle.containerColor)
        assertEquals(collapsedBorder, collapsedPolicy.surfaceBorder)
        assertEquals(0.dp, collapsedRule.topRuleWidth)
        assertEquals(0.dp, collapsedRule.bottomRuleWidth)

        // Expanded state: neutral fill + 4-sided primary border.
        val _ = sortButton.performClick()
        composeRule.waitForIdle()
        val expandedNode = sortButton.fetchSemanticsNode()
        val expandedBorder = capturedLook.borderStroke(color = capturedCs.primary)
        assertTrue(
            "Swiss Grid sort selector expanded must keep surfaceContainer fill",
            expandedNode.observedBackgroundColors().contains(capturedCs.surfaceContainer),
        )
        assertEquals(
            "Swiss Grid sort selector expanded must draw 4-sided primary border",
            listOf(ObservedBorder(width = expandedBorder.width, color = capturedCs.primary, shape = capturedLook.inputShape)),
            expandedNode.observedBorders(),
        )
    }

    @Test
    fun tonalSortSelectorStaysBorderlessWhenNotHighContrast() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                TextureConsoleSheet(
                    snapshot = sampleSnapshot(),
                    trackedGpuMb = 128,
                    vramBudgetMb = 256,
                    assetTelemetry = null,
                    streamerStats = null,
                    isFrozen = false,
                    onToggleFreeze = {},
                    onEvictTexture = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sortButton = composeRule.onNodeWithTag("texture_console_sort_button")
        val _ = sortButton.assertIsDisplayed()
        assertTrue(
            "Material tonal sort selector must stay borderless when collapsed",
            sortButton.fetchSemanticsNode().observedBorders().isEmpty(),
        )
        val _ = sortButton.performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Material tonal sort selector must stay borderless when expanded",
            sortButton.fetchSemanticsNode().observedBorders().isEmpty(),
        )
    }
}
