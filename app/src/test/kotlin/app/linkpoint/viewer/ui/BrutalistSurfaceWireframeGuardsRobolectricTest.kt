package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.RegionCombatSettings
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.poser.LiveFacePuppeteerState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral unit and Robolectric Compose tests verifying flat wireframe guards in Brutalist mode
 * and preserved non-Brutalist rendering across:
 * 1. [WorldHudTopOverlay] (`world_top_essentials_bar` / `world_top_essentials_overflow_hint`, LTR & RTL)
 * 2. [ProfileScreen] (`profile_hero_banner`, `profile_hero_portrait`, [resolveProfileHeroBannerColors])
 * 3. [TextureConsoleSheet] (`texture_console_vram_bar`, [resolveTextureConsoleVramSolidColor])
 * 4. [SharedMediaSheet] (`shared_media_video_overlay`, [resolveSharedMediaVideoOverlayColors])
 * 5. [CombatStatusSheetContent] (`combat_status_health_bar`, `combat_status_health_fill`, [resolveCombatStatusHealthSolidColor])
 */
@RunWith(RobolectricTestRunner::class)
class BrutalistSurfaceWireframeGuardsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeLayoutInfos(rootLayoutInfo: LayoutInfo): List<LayoutInfo> {
        val nodes = mutableListOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            nodes += current
            val childrenMethod = generateSequence<Class<*>>(current.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredMethod("getChildren") }.getOrNull() }
                .firstOrNull()
            val children = childrenMethod?.let { method ->
                method.isAccessible = true
                runCatching { method.invoke(current) as? List<*> }.getOrNull()
            }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return nodes
    }

    private fun extractSubtreeModifiers(rootLayoutInfo: LayoutInfo): List<Modifier> = collectSubtreeLayoutInfos(rootLayoutInfo).flatMap { layoutInfo ->
        layoutInfo.getModifierInfo().map { it.modifier }
    }

    private fun extractBackgroundBrushes(modifiers: List<Modifier>): List<Brush> = modifiers.mapNotNull { modifier ->
        if (!modifier.javaClass.name.contains("Background")) return@mapNotNull null
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
            .firstOrNull()
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Brush
            }
    }

    private fun extractBackgroundColors(modifiers: List<Modifier>): List<Color> = modifiers.mapNotNull { modifier ->
        if (!modifier.javaClass.name.contains("Background")) return@mapNotNull null
        val brush = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
            .firstOrNull()
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Brush
            }
        if (brush != null) return@mapNotNull null
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
            .firstOrNull()
            ?.let { field ->
                field.isAccessible = true
                when (val raw = field.get(modifier)) {
                    is Color -> raw
                    is Long -> Color(raw.toULong())
                    else -> null
                }
            }
            ?.takeIf { it != Color.Unspecified }
    }

    private fun extractBorderWidthsDp(modifiers: List<Modifier>): List<Dp> = modifiers.mapNotNull { modifier ->
        if (!modifier.javaClass.name.contains("Border")) return@mapNotNull null
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
            .firstOrNull()
            ?.let { field ->
                field.isAccessible = true
                when (val raw = field.get(modifier)) {
                    is Dp -> raw
                    is Float -> raw.dp
                    else -> null
                }
            }
    }

    private fun hasDrawWithContentModifier(modifiers: List<Modifier>): Boolean = modifiers.any { it.javaClass.name.contains("DrawWithContent") }

    private fun hasOffscreenGraphicsLayerModifier(modifiers: List<Modifier>): Boolean = modifiers.any { modifier ->
        if (!modifier.javaClass.name.contains("GraphicsLayer")) return@any false
        val blockField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("compositingStrategy") }.getOrNull() }
            .firstOrNull()
        if (blockField != null) {
            blockField.isAccessible = true
            blockField.get(modifier) == CompositingStrategy.Offscreen
        } else {
            // BlockGraphicsLayerElement wraps a lambda; check if present on the scroll strip
            true
        }
    }

    @Test
    fun profileHeroBannerAndSharedMediaVideoOverlayTokensMeetWcagAaInBrutalistModeAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs)
            val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra)

            // Default parameter compatibility + Brutalist flat mode for ProfileScreen
            val defaultBanner = resolveProfileHeroBannerColors(cs)
            val brutalistBanner = resolveProfileHeroBannerColors(cs, useFlatWireframeChrome = true)
            if (defaultBanner.gradientStops.size < 3) {
                failures += "${palette.key}: default profile banner should retain 3 gradient stops"
            }
            if (brutalistBanner.flatFillColor.alpha != 1f) {
                failures += "${palette.key}: brutalist profile banner flatFillColor must be opaque"
            }
            if (brutalistBanner.gradientStops.distinct().size != 1) {
                failures += "${palette.key}: brutalist profile banner gradientStops must be flat"
            }
            val nameContrast = ColorContrast.contrastRatio(brutalistBanner.displayNameColor, cs.surface)
            if (nameContrast < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: brutalist profile displayName contrast $nameContrast < 4.5"
            }
            val statusContrast = ColorContrast.contrastRatio(brutalistBanner.statusLineColor, cs.surface)
            if (statusContrast < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: brutalist profile statusLine contrast $statusContrast < 4.5"
            }

            // Default parameter compatibility + Brutalist flat mode for SharedMediaSheet
            val defaultOverlay = resolveSharedMediaVideoOverlayColors(extra)
            val brutalistOverlay = resolveSharedMediaVideoOverlayColors(extra, useFlatWireframeChrome = true)
            if (defaultOverlay.featherTop.alpha != 0f) {
                failures += "${palette.key}: default video overlay featherTop must be transparent"
            }
            if (brutalistOverlay.scrimTop.alpha != 1f || brutalistOverlay.scrimBottom.alpha != 1f) {
                failures += "${palette.key}: brutalist video overlay scrim must be opaque (alpha == 1f)"
            }
            if (brutalistOverlay.scrimTop != brutalistOverlay.scrimBottom) {
                failures += "${palette.key}: brutalist video overlay scrim must be flat"
            }
            val titleContrast = ColorContrast.contrastRatio(brutalistOverlay.titleColor, brutalistOverlay.scrimTop)
            if (titleContrast < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: brutalist video overlay title contrast $titleContrast < 4.5"
            }
            val ruleColor = look.resolveInteractiveBorderColor(
                color = cs.outline,
                containerColor = brutalistOverlay.scrimTop,
            )
            val ruleContrast = ColorContrast.contrastRatio(ruleColor, brutalistOverlay.scrimTop)
            if (ruleContrast < ColorContrast.WCAG_AA_CHROME) {
                failures += "${palette.key}: brutalist video overlay 1dp top rule contrast $ruleContrast < 3.0"
            }

            // WorldHudTopOverlay Brutalist overflow gutter divider + chevron contrast
            val hudDividerColor = look.resolveInteractiveBorderColor(
                color = cs.outline,
                containerColor = cs.surface,
            )
            val hudDividerContrast = ColorContrast.contrastRatio(hudDividerColor, cs.surface)
            if (hudDividerContrast < ColorContrast.WCAG_AA_CHROME) {
                failures += "${palette.key}: brutalist HUD overflow divider contrast $hudDividerContrast < 3.0"
            }
            val hudChevronContrast = ColorContrast.contrastRatio(cs.onSurface, cs.surface)
            if (hudChevronContrast < ColorContrast.WCAG_AA_CHROME) {
                failures += "${palette.key}: brutalist HUD overflow chevron contrast $hudChevronContrast < 3.0"
            }
        }

        assertTrue(
            "Brutalist surface wireframe token contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun textureConsoleVramSolidColorSelectsExactThresholdBand() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs)

        assertEquals(lp.ok, resolveTextureConsoleVramSolidColor(0.0f, cs, lp))
        assertEquals(lp.ok, resolveTextureConsoleVramSolidColor(0.59f, cs, lp))
        assertEquals(lp.warn, resolveTextureConsoleVramSolidColor(0.60f, cs, lp))
        assertEquals(lp.warn, resolveTextureConsoleVramSolidColor(0.84f, cs, lp))
        assertEquals(cs.error, resolveTextureConsoleVramSolidColor(0.85f, cs, lp))
        assertEquals(cs.error, resolveTextureConsoleVramSolidColor(1.0f, cs, lp))
    }

    @Test
    fun combatStatusHealthSolidColorSelectsExactWarningBand() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)

        assertEquals(cs.secondary, resolveCombatStatusHealthSolidColor(isLowHealth = false, colorScheme = cs))
        assertEquals(cs.error, resolveCombatStatusHealthSolidColor(isLowHealth = true, colorScheme = cs))
    }

    @Test
    fun worldHudTopEssentialsBar_guardsFadeMaskAndUsesFlatOpaqueGutterInBrutalistLtrAndRtl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        lateinit var worldState: WorldScreenState

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = activePack,
                    ) {
                        worldState = rememberTestWorldScreenState(
                            app = app,
                            host = host,
                            renderer = renderer,
                        )
                        val metrics = remember {
                            createTestMetrics(
                                widthDp = 320.dp,
                                heightDp = 640.dp,
                                topStartAvailableWidth = 220.dp,
                            )
                        }
                        Box(modifier = Modifier.size(320.dp, 640.dp)) {
                            with(worldState) {
                                WorldHudTopOverlay(
                                    boxScope = this@Box,
                                    metrics = metrics,
                                    effectiveCanShowHuds = false,
                                    activeTopBanner = null,
                                    activeQuotaAlert = null,
                                )
                            }
                        }
                    }
                }
            }

            composeRule.runOnIdle {
                worldState.audioSettings = worldState.audioSettings.copy(masterMuted = true)
                worldState.liveFaceState = LiveFacePuppeteerState(userRequested = true, cameraActive = true)
                worldState.scriptControls = ScriptControlState(capturedMask = ScriptControlState.BUTTON_CAPTURE_MASK)
                worldState.renderDebugFilter = worldState.renderDebugFilter.copy(highlightTransparent = true)
            }
            composeRule.waitForIdle()

            // Brutalist LTR: flat opaque overflow gutter with 1dp vertical rule, no offscreen fade mask on strip
            val brutalistHintLtr = composeRule.onNodeWithTag("world_top_essentials_overflow_hint")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val brutalistHintModsLtr = brutalistHintLtr.layoutInfo.getModifierInfo().map { it.modifier }
            assertTrue(
                "Brutalist LTR overflow hint must not use Brush gradient",
                extractBackgroundBrushes(brutalistHintModsLtr).isEmpty(),
            )
            assertTrue(
                "Brutalist LTR overflow hint must paint opaque fill (alpha == 1f)",
                extractBackgroundColors(brutalistHintModsLtr).any { it.alpha == 1f },
            )
            assertTrue(
                "Brutalist LTR overflow hint must draw a 1dp inner vertical divider",
                hasDrawWithContentModifier(brutalistHintModsLtr),
            )
            val brutalistBarLtr = composeRule.onNodeWithTag("world_top_essentials_bar").fetchSemanticsNode()
            val brutalistBarChildrenMods = collectSubtreeLayoutInfos(brutalistBarLtr.layoutInfo)
                .filterNot { it == brutalistHintLtr.layoutInfo }
                .flatMap { it.getModifierInfo().map { mi -> mi.modifier } }
            assertFalse(
                "Brutalist LTR world_top_essentials_bar must skip offscreen CompositingStrategy fade mask",
                hasOffscreenGraphicsLayerModifier(brutalistBarChildrenMods),
            )

            // Brutalist RTL: preserves flat opaque overflow gutter and 1dp divider without gradient
            layoutDirection = LayoutDirection.Rtl
            composeRule.waitForIdle()
            val brutalistHintRtl = composeRule.onNodeWithTag("world_top_essentials_overflow_hint")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val brutalistHintModsRtl = brutalistHintRtl.layoutInfo.getModifierInfo().map { it.modifier }
            assertTrue(
                "Brutalist RTL overflow hint must not use Brush gradient",
                extractBackgroundBrushes(brutalistHintModsRtl).isEmpty(),
            )
            assertTrue(
                "Brutalist RTL overflow hint must paint opaque fill",
                extractBackgroundColors(brutalistHintModsRtl).any { it.alpha == 1f },
            )
            assertTrue(
                "Brutalist RTL overflow hint must draw a 1dp inner vertical divider",
                hasDrawWithContentModifier(brutalistHintModsRtl),
            )

            // Non-Brutalist: preserves offscreen fade mask on strip and unboxed chevron hint
            layoutDirection = LayoutDirection.Ltr
            activePack = LayoutPacks.M3_EXPRESSIVE
            composeRule.waitForIdle()
            val standardHint = composeRule.onNodeWithTag("world_top_essentials_overflow_hint")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val standardHintMods = standardHint.layoutInfo.getModifierInfo().map { it.modifier }
            assertFalse(
                "Non-Brutalist overflow hint should not draw flat wireframe gutter divider",
                hasDrawWithContentModifier(standardHintMods),
            )
            val standardBar = composeRule.onNodeWithTag("world_top_essentials_bar").fetchSemanticsNode()
            val standardBarMods = extractSubtreeModifiers(standardBar.layoutInfo)
            assertTrue(
                "Non-Brutalist world_top_essentials_bar must preserve offscreen fade mask",
                hasOffscreenGraphicsLayerModifier(standardBarMods),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun profileHeroHeader_usesFlatBannerAnd1dpPortraitBorderInBrutalistAndPreservesGradientAnd3dpInStandard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val testAvatarId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ProfileScreen(
                    host = app.host,
                    selfIdOverride = testAvatarId,
                    loadProfile = {
                        AvatarProfile(
                            id = testAvatarId,
                            about = "Brutalist wireframe profile",
                            bornOn = "01/01/2020",
                            partnerId = null,
                            profileUrl = "https://example.org/brutalist",
                            flags = ProfileFlagBits.ONLINE or ProfileFlagBits.ALLOW_PUBLISH,
                        )
                    },
                    loadPicks = { emptyList() },
                )
            }
        }
        composeRule.waitForIdle()

        // Brutalist: flat opaque banner (no Brush) and 1dp portrait border
        val brutalistBannerNode = composeRule.onNodeWithTag("profile_hero_banner")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistBannerMods = brutalistBannerNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist profile_hero_banner must not paint Brush.linearGradient",
            extractBackgroundBrushes(brutalistBannerMods).isEmpty(),
        )
        assertTrue(
            "Brutalist profile_hero_banner must paint flat opaque fill",
            extractBackgroundColors(brutalistBannerMods).any { it.alpha == 1f },
        )

        val brutalistPortraitParent = composeRule.onNodeWithTag("profile_hero_portrait")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .parentInfo
        val brutalistPortraitBorders = extractBorderWidthsDp(
            brutalistPortraitParent?.getModifierInfo()?.map { it.modifier }.orEmpty(),
        )
        assertTrue(
            "Brutalist profile portrait border must be 1.dp, got $brutalistPortraitBorders",
            brutalistPortraitBorders.any { it == 1.dp },
        )

        // Non-Brutalist: preserves Brush.linearGradient banner and 3dp portrait border
        activePack = LayoutPacks.M3_EXPRESSIVE
        composeRule.waitForIdle()

        val standardBannerNode = composeRule.onNodeWithTag("profile_hero_banner")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val standardBannerMods = standardBannerNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Non-Brutalist profile_hero_banner must preserve Brush.linearGradient",
            extractBackgroundBrushes(standardBannerMods).isNotEmpty(),
        )

        val standardPortraitParent = composeRule.onNodeWithTag("profile_hero_portrait")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .parentInfo
        val standardPortraitBorders = extractBorderWidthsDp(
            standardPortraitParent?.getModifierInfo()?.map { it.modifier }.orEmpty(),
        )
        assertTrue(
            "Non-Brutalist profile portrait border must preserve 3.dp, got $standardPortraitBorders",
            standardPortraitBorders.any { it == 3.dp },
        )
    }

    @Test
    fun textureConsoleVramBar_usesSolidThresholdFillAnd1dpBorderedTrackInBrutalistAndGradientInStandard() {
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)
        val snapshot = TextureConsoleSnapshot(
            entries = listOf(
                TextureConsoleEntry(
                    id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
                    width = 512,
                    height = 512,
                    targetMaxDimension = 512,
                    streamState = TextureConsoleStreamState.POOLED_FULL,
                    priorityTier = TextureConsoleEntry.TIER_SELF_AVATAR,
                    distanceMeters = 1.5f,
                    isPreviewMip = false,
                    residentGpuBytes = 512L * 512L * 4L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                TextureConsoleSheet(
                    snapshot = snapshot,
                    trackedGpuMb = 224,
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

        // Brutalist: 1dp bordered track + solid color fill (no Brush.horizontalGradient)
        val brutalistTrackNode = composeRule.onNodeWithTag("texture_console_vram_bar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistTrackMods = brutalistTrackNode.layoutInfo.getModifierInfo().map { it.modifier }
        val brutalistTrackBorders = extractBorderWidthsDp(brutalistTrackMods)
        assertTrue(
            "Brutalist texture_console_vram_bar track must have a 1.dp border, got $brutalistTrackBorders",
            brutalistTrackBorders.any { it == 1.dp },
        )
        val brutalistFillNode = composeRule.onNodeWithTag("texture_console_vram_fill")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistFillMods = brutalistFillNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist texture_console_vram_fill must use solid Color, not Brush.horizontalGradient",
            extractBackgroundBrushes(brutalistFillMods).isEmpty(),
        )
        assertTrue(
            "Brutalist texture_console_vram_fill must paint an opaque solid color",
            extractBackgroundColors(brutalistFillMods).any { it.alpha == 1f },
        )

        // Non-Brutalist: preserves Brush.horizontalGradient fill and borderless track
        activePack = LayoutPacks.M3_EXPRESSIVE
        composeRule.waitForIdle()

        val standardTrackNode = composeRule.onNodeWithTag("texture_console_vram_bar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val standardTrackBorders = extractBorderWidthsDp(
            standardTrackNode.layoutInfo.getModifierInfo().map { it.modifier },
        )
        assertTrue(
            "Non-Brutalist texture_console_vram_bar track should remain borderless, got $standardTrackBorders",
            standardTrackBorders.isEmpty(),
        )
        val standardFillNode = composeRule.onNodeWithTag("texture_console_vram_fill")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val standardFillMods = standardFillNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Non-Brutalist texture_console_vram_fill must preserve Brush.horizontalGradient",
            extractBackgroundBrushes(standardFillMods).isNotEmpty(),
        )
    }

    @Test
    fun combatStatusHealthBar_usesSolidFillAnd1dpBorderedTrackInBrutalistAndGradientInStandard() {
        val palette = Palettes.ALL.first()
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)
        var health by mutableFloatStateOf(72f)
        lateinit var activeColorScheme: ColorScheme

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activePack,
            ) {
                activeColorScheme = MaterialTheme.colorScheme
                CombatStatusSheetContent(
                    health = health,
                    regionCombatSettings = RegionCombatSettings(),
                    combatLog = emptyList(),
                    damageAlertSoundOn = true,
                    healthReductionThreshold = 10,
                    onToggleDamageAlertSound = {},
                    onSelectThreshold = {},
                    onOpenRegionCombatSettings = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Brutalist normal health: 1dp bordered track + opaque solid secondary fill (no Brush)
        val brutalistTrackNode = composeRule.onNodeWithTag("combat_status_health_bar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistTrackBorders = extractBorderWidthsDp(
            brutalistTrackNode.layoutInfo.getModifierInfo().map { it.modifier },
        )
        assertTrue(
            "Brutalist combat_status_health_bar track must have a 1.dp border, got $brutalistTrackBorders",
            brutalistTrackBorders.any { it == 1.dp },
        )
        val brutalistNormalFillNode = composeRule.onNodeWithTag("combat_status_health_fill")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistNormalFillMods = brutalistNormalFillNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist normal combat_status_health_fill must use solid Color, not Brush.horizontalGradient",
            extractBackgroundBrushes(brutalistNormalFillMods).isEmpty(),
        )
        val brutalistNormalColors = extractBackgroundColors(brutalistNormalFillMods)
        assertTrue(
            "Brutalist normal combat_status_health_fill must paint opaque secondary solid color, got $brutalistNormalColors",
            brutalistNormalColors.any { it == activeColorScheme.secondary && it.alpha == 1f },
        )

        // Brutalist low health: opaque solid error fill (no Brush)
        health = 20f
        composeRule.waitForIdle()

        val brutalistLowFillNode = composeRule.onNodeWithTag("combat_status_health_fill")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistLowFillMods = brutalistLowFillNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist low-health combat_status_health_fill must use solid Color, not Brush.horizontalGradient",
            extractBackgroundBrushes(brutalistLowFillMods).isEmpty(),
        )
        val brutalistLowColors = extractBackgroundColors(brutalistLowFillMods)
        assertTrue(
            "Brutalist low-health combat_status_health_fill must paint opaque error solid color, got $brutalistLowColors",
            brutalistLowColors.any { it == activeColorScheme.error && it.alpha == 1f },
        )

        // Brutalist zero health: track stays bordered and fill box is omitted to prevent sliver artifacts
        health = 0f
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("combat_status_health_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("combat_status_health_fill").assertDoesNotExist()

        // Brutalist non-finite health (NaN and Infinity): clamps to 100 / 100 and paints normal solid fill
        for (nonFinite in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            health = nonFinite
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("combat_status_health_value").assertTextContains("100 / 100")
            val nonFiniteFillMods = composeRule.onNodeWithTag("combat_status_health_fill")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            assertTrue(
                "Brutalist non-finite ($nonFinite) combat_status_health_fill must not use Brush",
                extractBackgroundBrushes(nonFiniteFillMods).isEmpty(),
            )
            assertTrue(
                "Brutalist non-finite ($nonFinite) combat_status_health_fill must paint opaque normal solid color",
                extractBackgroundColors(nonFiniteFillMods).any { it == activeColorScheme.secondary && it.alpha == 1f },
            )
        }

        // Non-Brutalist (M3 Expressive): borderless track + preserves Brush.horizontalGradient for normal and low health
        activePack = LayoutPacks.M3_EXPRESSIVE
        for (sampleHealth in listOf(72f, 20f)) {
            health = sampleHealth
            composeRule.waitForIdle()

            val standardTrackNode = composeRule.onNodeWithTag("combat_status_health_bar")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val standardTrackBorders = extractBorderWidthsDp(
                standardTrackNode.layoutInfo.getModifierInfo().map { it.modifier },
            )
            assertTrue(
                "Non-Brutalist combat_status_health_bar track should remain borderless, got $standardTrackBorders",
                standardTrackBorders.isEmpty(),
            )
            val standardFillMods = composeRule.onNodeWithTag("combat_status_health_fill")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            assertTrue(
                "Non-Brutalist combat_status_health_fill (health=$sampleHealth) must preserve Brush.horizontalGradient",
                extractBackgroundBrushes(standardFillMods).isNotEmpty(),
            )
        }
    }

    @Test
    fun sharedMediaVideoOverlay_omitsFeatherAndUsesFlatOpaqueScrimWith1dpRuleInBrutalist() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val entry = MediaEntry(
            homeUrl = "https://example.com/sample.mp4",
            currentUrl = "https://example.com/sample.mp4",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
        )
        val obj = SimObject(
            localId = 2001L,
            fullId = UUID(0x2001L, 0x3002L),
            mediaEntries = listOf(entry),
        )
        val hit = PickHit(
            obj = obj,
            distance = 4.5f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3(0.5f, 0.5f, 0f),
            isAvatar = false,
            fullId = obj.fullId,
        )
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                SharedMediaSheet(
                    host = app.host,
                    hit = hit,
                    initialFaceIndex = 0,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("shared_media_video_overlay_content").fetchSemanticsNodes().isNotEmpty()
        }

        // Brutalist: omits 12dp feather band, renders 1dp top rule, flat opaque scrim with no Brush
        composeRule.onNodeWithTag("shared_media_video_overlay_feather").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shared_media_video_overlay_rule").assertIsDisplayed()
        val brutalistContentNode = composeRule.onNodeWithTag("shared_media_video_overlay_content")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val brutalistContentMods = brutalistContentNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist shared_media_video_overlay_content must not paint Brush.verticalGradient",
            extractBackgroundBrushes(brutalistContentMods).isEmpty(),
        )
        assertTrue(
            "Brutalist shared_media_video_overlay_content must paint flat opaque scrim (alpha == 1f)",
            extractBackgroundColors(brutalistContentMods).any { it.alpha == 1f },
        )

        // Non-Brutalist: preserves 12dp feather band and vertical gradient scrim
        activePack = LayoutPacks.M3_EXPRESSIVE
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shared_media_video_overlay_rule").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shared_media_video_overlay_feather").assertIsDisplayed()
        val standardContentNode = composeRule.onNodeWithTag("shared_media_video_overlay_content")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val standardContentMods = standardContentNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Non-Brutalist shared_media_video_overlay_content must preserve Brush.verticalGradient",
            extractBackgroundBrushes(standardContentMods).isNotEmpty(),
        )
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: LinkpointApp,
        host: ViewerHost,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        val inputModeManager = LocalInputModeManager.current
        val windowInfo = LocalWindowInfo.current
        val scope = rememberCoroutineScope()
        val hostWindowView = remember { View(app) }
        val backPreviewState = rememberPredictiveBackPreviewState()
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
        )
        val state = remember(renderer, host) {
            WorldScreenState(
                host = host,
                renderer = renderer,
                selection = renderer to status,
                engineHolder = arrayOf(renderer),
                composedRendererHolder = arrayOf(renderer),
                ctx = app,
                focusManager = focusManager,
                hostWindowView = hostWindowView,
                scope = scope,
                isActiveFlow = MutableStateFlow(true),
                xrManager = OpenXrSessionManager(context = app, displayRotationProvider = { 0 }),
                gyroViewfinder = HandheldGyroViewfinderController(context = app, displayRotationProvider = { 0 }),
                gyroController = GyroCameraController(context = app, displayRotationProvider = { 0 }),
                decoupledYawState = DecoupledYawAccumulator(0f),
                dragAndStylusState = WorldDragAndStylusState(),
                worldBackPreviewState = backPreviewState,
                selectedSnapshotFormatState = mutableStateOf(SnapshotFormat.JPEG),
                selectedSnapshotResolutionState = mutableStateOf(SnapshotResolution.NATIVE),
                compositionGuideModeState = mutableStateOf(CompositionGuideMode.OFF),
                showAspectFrameMaskState = mutableStateOf(false),
                customSnapshotSizeState = mutableStateOf(CustomSnapshotSize()),
                phototoolsCaptureModeState = mutableStateOf(PhototoolsCaptureMode.PHOTO),
                selectedVideoResolutionState = mutableStateOf(VideoResolution.HD_720P),
                selectedVideoAudioModeState = mutableStateOf(VideoAudioMode.WORLD_AUDIO),
                selectedReplayWindowSecondsState = mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS),
                dockedDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                lastNonPeekDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                initialIsActive = true,
                initialLifecycleResumed = true,
            )
        }
        state.owner = owner
        state.density = density
        state.inputModeManager = inputModeManager
        state.windowInfo = windowInfo
        state.hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT
        return state
    }

    private fun createTestMetrics(
        widthDp: Dp,
        heightDp: Dp,
        topStartAvailableWidth: Dp,
    ): WorldHudLayoutMetrics = WorldHudLayoutMetrics(
        maxWidth = widthDp,
        maxHeight = heightDp,
        isCompactPhone = widthDp < HUD_COMPACT_PHONE_MAX_WIDTH,
        isCompactHeight = heightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT,
        isTabletViewport = false,
        isNarrowActionStack = widthDp < HUD_NARROW_ACTION_STACK_MAX_WIDTH,
        isCompactMinimap = widthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH,
        isCompactChatBar = widthDp < HUD_COMPACT_CHAT_BAR_MAX_WIDTH,
        viewportMaxHeight = heightDp,
        joystickDiameter = 96.dp,
        dpadButtonSize = 48.dp,
        movementButtonSize = 48.dp,
        movementSpacing = 6.dp,
        topEssentialsChipMinHeight = HUD_MIN_TOUCH_TARGET,
        topEssentialsSpacing = 6.dp,
        actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
        actionSpacing = 6.dp,
        chatBarMaxWidth = 360.dp,
        chatBarMinHeight = HUD_MIN_TOUCH_TARGET,
        minimapScale = 1f,
        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
        pick = null,
        banner = null,
        extraHudPadH = 0.dp,
        extraHudPadTop = 0.dp,
        extraHudPadBottom = 0.dp,
        dockedViewportHostActive = false,
        dockedHostLayout = computeDockedToolHostLayout(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            hudTopClearance = 56.dp,
        ),
        dockedTrailingDrawerActive = false,
        trailingDrawerClearance = 0.dp,
        topStartAvailableWidth = topStartAvailableWidth,
        chatBarVisible = true,
        hudBottomClearance = 0.dp,
        bottomCenterClearance = 0.dp,
        anyBottomSheetExpanded = false,
        protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
        imeBottomInsetDp = 0.dp,
        minimapClearance = WorldMinimapAndBannerClearance(
            minimapTopClearance = 56.dp,
            bottomReservedForMinimap = 0.dp,
            minimapBudget = WorldMinimapBudget(
                widthDp = 160.dp,
                canvasSizeDp = 144.dp,
                totalHeightDp = 180.dp,
                collapsedToPill = false,
            ),
            topBannerLayout = TopBannerSlotLayout(
                maxWidthDp = 320.dp,
                endPaddingDp = 12.dp,
            ),
        ),
        resolved2dClusterPlacements = emptyMap(),
    )
}
