package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.ShoppingWishlistBudgetCalculator
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ContactSheetTile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NarrowPhoneResponsiveHelpersComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertPositiveUnclippedWidth(
        node: SemanticsNodeInteraction,
        viewportWidth: Dp,
        label: String,
    ) {
        val bounds = node.getBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue("$label should have positive width, was $width", width > 0.dp)
        assertTrue(
            "$label right bound (${bounds.right}) should stay within viewport ($viewportWidth)",
            bounds.right <= viewportWidth + 1.dp,
        )
    }

    @Test
    fun pspXmbShellCompactTabsKeepActiveAndInactiveBadgesUnclippedAt1xAnd2x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var widthDp by mutableStateOf(320.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(widthDp).height(640.dp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Region",
                                balance = "L$ 0",
                                isWide = false,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                destinationBadges = mapOf(
                                    NavDestination.CHAT to 150,
                                    NavDestination.FRIENDS to 120,
                                ),
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.CHAT,
                                onSelectDestination = {},
                            ),
                        ) {
                            Text("World")
                        }
                    }
                }
            }
        }

        for (w in listOf(320.dp, 360.dp)) {
            for (scale in listOf(1.0f, 2.0f)) {
                composeRule.runOnUiThread {
                    widthDp = w
                    fontScale = scale
                }
                composeRule.waitForIdle()

                for (dest in listOf(NavDestination.CHAT, NavDestination.FRIENDS)) {
                    val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getBoundsInRoot()
                    val glyphBounds = composeRule.onNodeWithTag(
                        "nav_tab_icon_glyph_${dest.testTagKey}",
                        useUnmergedTree = true,
                    ).getBoundsInRoot()
                    val badgeBounds = composeRule.onNodeWithTag(
                        "nav_tab_badge_${dest.testTagKey}",
                        useUnmergedTree = true,
                    ).getBoundsInRoot()

                    assertTrue(
                        "PspXmbShell ${dest.name} glyph ($glyphBounds) must fit inside tab ($tabBounds) at $w / ${scale}x",
                        glyphBounds.left >= tabBounds.left - 1.dp &&
                            glyphBounds.right <= tabBounds.right + 1.dp &&
                            glyphBounds.top >= tabBounds.top - 1.dp &&
                            glyphBounds.bottom <= tabBounds.bottom + 1.dp,
                    )
                    assertTrue(
                        "PspXmbShell ${dest.name} 99+ badge ($badgeBounds) must fit inside tab ($tabBounds) at $w / ${scale}x",
                        badgeBounds.left >= tabBounds.left - 1.dp &&
                            badgeBounds.right <= tabBounds.right + 1.dp &&
                            badgeBounds.top >= tabBounds.top - 1.dp &&
                            badgeBounds.bottom <= tabBounds.bottom + 1.dp,
                    )
                }
            }
        }
    }

    @Test
    fun pspXmbShellStartRailTabsKeepActiveAndInactiveBadgesUnclippedAt1xAnd2x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var heightDp by mutableStateOf(720.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                    Box(Modifier.width(960.dp).height(heightDp)) {
                        PspXmbShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Region",
                                balance = "L$ 0",
                                isWide = true,
                                viewportWidthDp = 960.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                destinationBadges = mapOf(
                                    NavDestination.CHAT to 150,
                                    NavDestination.FRIENDS to 120,
                                ),
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.CHAT,
                                onSelectDestination = {},
                                layout = LayoutPacks.PSP_XMB,
                            ),
                        ) {
                            Text("World")
                        }
                    }
                }
            }
        }

        // Standard (720.dp) and compressed landscape (380.dp) rail heights at 1x and 2x font scale.
        for (h in listOf(720.dp, 380.dp)) {
            for (scale in listOf(1.0f, 2.0f)) {
                composeRule.runOnUiThread {
                    heightDp = h
                    fontScale = scale
                }
                composeRule.waitForIdle()

                for (dest in listOf(NavDestination.CHAT, NavDestination.FRIENDS)) {
                    val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getBoundsInRoot()
                    val glyphNode = composeRule.onNodeWithTag(
                        "nav_tab_icon_glyph_${dest.testTagKey}",
                        useUnmergedTree = true,
                    )
                    val badgeNode = composeRule.onNodeWithTag(
                        "nav_tab_badge_${dest.testTagKey}",
                        useUnmergedTree = true,
                    )
                    val glyphBounds = glyphNode.getBoundsInRoot()
                    val glyphUnclippedBounds = glyphNode.getUnclippedBoundsInRoot()
                    val badgeBounds = badgeNode.getBoundsInRoot()
                    val badgeUnclippedBounds = badgeNode.getUnclippedBoundsInRoot()

                    assertTrue(
                        "PspXmbShell start rail ${dest.name} glyph ($glyphBounds) must not be clipped ($glyphUnclippedBounds) at $h / ${scale}x",
                        glyphBounds.left <= glyphUnclippedBounds.left + 1.dp &&
                            glyphBounds.right >= glyphUnclippedBounds.right - 1.dp &&
                            glyphBounds.top <= glyphUnclippedBounds.top + 1.dp &&
                            glyphBounds.bottom >= glyphUnclippedBounds.bottom - 1.dp,
                    )
                    assertTrue(
                        "PspXmbShell start rail ${dest.name} 99+ badge ($badgeBounds) must not be clipped ($badgeUnclippedBounds) at $h / ${scale}x",
                        badgeBounds.left <= badgeUnclippedBounds.left + 1.dp &&
                            badgeBounds.right >= badgeUnclippedBounds.right - 1.dp &&
                            badgeBounds.top <= badgeUnclippedBounds.top + 1.dp &&
                            badgeBounds.bottom >= badgeUnclippedBounds.bottom - 1.dp,
                    )
                    assertTrue(
                        "PspXmbShell start rail ${dest.name} glyph ($glyphBounds) must fit inside tab ($tabBounds) at $h / ${scale}x",
                        glyphBounds.left >= tabBounds.left - 1.dp &&
                            glyphBounds.right <= tabBounds.right + 1.dp &&
                            glyphBounds.top >= tabBounds.top - 1.dp &&
                            glyphBounds.bottom <= tabBounds.bottom + 1.dp,
                    )
                    assertTrue(
                        "PspXmbShell start rail ${dest.name} 99+ badge ($badgeBounds) must fit inside tab ($tabBounds) at $h / ${scale}x",
                        badgeBounds.left >= tabBounds.left - 1.dp &&
                            badgeBounds.right <= tabBounds.right + 1.dp &&
                            badgeBounds.top >= tabBounds.top - 1.dp &&
                            badgeBounds.bottom <= tabBounds.bottom + 1.dp,
                    )
                }
            }
        }
    }

    @Test
    fun contactSheetGridPreviewHoistsSelectedTileActionsAcrossPresets() {
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.ORBIT_360_8, rig.captureRailAnchorPose())
        val bitmaps = List(plan.angles.size) { Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888) }
        val allTiles = plan.angles.mapIndexed { idx, angle ->
            ContactSheetTile(
                index = angle.index,
                label = angle.label,
                pose = angle,
                bitmap = bitmaps[idx],
            )
        }
        var preset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
        var selectedTile by mutableIntStateOf(0)
        var widthDp by mutableStateOf(320.dp)
        var fontScale by mutableFloatStateOf(1.0f)
        var retakenIndex: Int? = null
        var swappedIndex: Int? = null

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                val activeTiles = allTiles.take(preset.columns * preset.rows)
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(Modifier.width(widthDp)) {
                            Column {
                                ContactSheetGridPreview(
                                    tiles = activeTiles,
                                    preset = preset,
                                    studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                                    showAngleLabels = true,
                                    selectedTileIndex = selectedTile,
                                    swapSourceIndex = null,
                                    retakingTileIndex = null,
                                    controlsEnabled = true,
                                    onTileTap = { selectedTile = it },
                                    onRetakeTile = { retakenIndex = it },
                                    onToggleSwapTile = { swappedIndex = it },
                                )
                                ContactSheetGridSelectorRow(
                                    selectedPreset = preset,
                                    enabled = true,
                                    onSelectPreset = { preset = it },
                                )
                            }
                        }
                    }
                }
            }

            for (p in TurnaroundPreset.entries) {
                for (scale in listOf(1.0f, 2.0f)) {
                    composeRule.runOnUiThread {
                        preset = p
                        selectedTile = 1
                        widthDp = 320.dp
                        fontScale = scale
                    }
                    composeRule.waitForIdle()

                    val barNode = composeRule.onNodeWithTag("contact_sheet_selected_tile_actions")
                    val _ = barNode.assertIsDisplayed()
                    val retakeNode = composeRule.onNodeWithTag("contact_sheet_retake_tile_1")
                    val swapNode = composeRule.onNodeWithTag("contact_sheet_swap_tile_1")
                    val _ = retakeNode.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    val _ = swapNode.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    assertPositiveUnclippedWidth(retakeNode, 320.dp, "Retake Angle (${p.name} ${scale}x)")
                    assertPositiveUnclippedWidth(swapNode, 320.dp, "Swap (${p.name} ${scale}x)")

                    for (gridPreset in TurnaroundPreset.entries) {
                        val gridPill = composeRule.onNodeWithTag("contact_sheet_grid_${gridPreset.name.lowercase()}")
                        val _ = gridPill.assertHeightIsAtLeast(48.dp)
                        assertPositiveUnclippedWidth(gridPill, 320.dp, "Grid pill ${gridPreset.name}")
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("contact_sheet_retake_tile_1").performClick()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_tile_1").performClick()
            assertEquals(1, retakenIndex)
            assertEquals(1, swappedIndex)
        } finally {
            bitmaps.forEach { it.recycle() }
        }
    }

    @Test
    fun narrowPhoneComponentsKeepLabelsUnclippedAnd48dpTouchTargets() {
        val modTargetId = UUID.randomUUID()
        val speakerId = UUID.randomUUID()
        val outlinerParts = listOf(
            BuildStudioOutlinerPart(
                localId = 101L,
                fullId = UUID.randomUUID(),
                linkIndex = 1,
                isRoot = true,
                isChildInLinkset = false,
                groupRootLocalId = 101L,
                groupSize = 3,
                name = "Victorian Chandelier Root Prim",
                isScripted = true,
                isLocked = true,
                propertiesLoaded = true,
            ),
        )
        val wishlistItems = listOf(
            ShoppingWishlistItem(
                id = "dress-1",
                title = "Midnight Silk Dress",
                creatorName = "Velvet Atelier",
                priceLinden = 299,
                storeSlurl = "secondlife://Velvet/128/64/25",
                category = "Dresses",
                decision = WishlistDecision.BUY,
                linkedDemoId = "00000000-0000-0000-0000-0000000000aa",
                linkedDemoName = "Midnight Silk DEMO",
                createdAtMs = 1_000L,
                updatedAtMs = 1_000L,
            ),
            ShoppingWishlistItem(
                id = "dress-2",
                title = "Starlight Gown",
                creatorName = "Luna Couture",
                priceLinden = 450,
                storeSlurl = "secondlife://Luna/40/210/28",
                category = "Dresses",
                decision = WishlistDecision.CONSIDERING,
                createdAtMs = 2_000L,
                updatedAtMs = 2_000L,
            ),
        )
        val budgetRollup = ShoppingWishlistBudgetCalculator.calculate(
            items = wishlistItems,
            ledger = emptyList(),
            config = LindenSpendGuardrailConfig(dailyCapLinden = 1_000),
            nowMs = 5_000L,
        )
        var widthDp by mutableStateOf(320.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(Modifier.width(widthDp)) {
                        BuildStudioLinksetOutliner(
                            outlinerKey = "test-outliner",
                            parts = outlinerParts,
                            selectedLocalIds = setOf(101L),
                            canDelink = true,
                            onSelectPart = {},
                            onFocusPart = {},
                            onDelinkPart = {},
                            showGroupCollapseToggles = true,
                        )
                        ParticipantMixerRow(
                            participant = VoiceParticipant(
                                agentId = speakerId,
                                speaking = true,
                                muted = false,
                                level = 0.7f,
                            ),
                            displayName = "Alexandria Nightingale",
                            volume = 0.8f,
                            onVolumeChange = {},
                            onToggleMute = {},
                            canModerate = true,
                            onModeratorToggleMute = {},
                        )
                        GroupRosterPanel(
                            groupName = "Builders Guild",
                            participants = listOf(
                                GroupRosterParticipant(
                                    id = modTargetId,
                                    name = "Cassandra Sterling",
                                    isOnline = true,
                                    isNearby = true,
                                    isFriend = true,
                                    isSavedContact = false,
                                    isBlocked = false,
                                    isModerator = false,
                                    isOwner = false,
                                    isSelf = false,
                                    isTextMuted = false,
                                    isVoiceMuted = false,
                                    isVoiceSpeaking = true,
                                    isLiveSessionMember = true,
                                    messageCount = 2,
                                    roleTitle = "Architect",
                                ),
                            ),
                            onClose = {},
                            onOpenProfile = { _, _ -> },
                            onToggleBlock = { _, _, _ -> },
                            canModerate = true,
                            onToggleGroupMute = { _, _, _ -> },
                        )
                        ShoppingWishlistDrawerContent(
                            items = wishlistItems,
                            budgetRollup = budgetRollup,
                            statusMessage = null,
                            onWearDemo = {},
                            onOpenDemoPicker = {},
                            onTeleport = {},
                            onToggleDecision = { _, _ -> },
                            onRemoveItem = {},
                            onLaunchBuyTour = {},
                            onRequestTrashSkipped = {},
                        )
                    }
                }
            }
        }

        for (w in listOf(320.dp, 360.dp)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    widthDp = w
                    fontScale = scale
                }
                composeRule.waitForIdle()

                // BuildStudioLinksetOutliner
                assertPositiveUnclippedWidth(
                    composeRule.onNodeWithText("Victorian Chandelier Root Prim", useUnmergedTree = true),
                    w,
                    "Outliner prim name ($w ${scale}x)",
                )
                val _ = composeRule.onNodeWithTag("build_linkset_outliner_focus_101")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("build_linkset_outliner_delink_101")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)

                // VoiceParticipantMixerRow
                assertPositiveUnclippedWidth(
                    composeRule.onNodeWithText("Alexandria Nightingale", useUnmergedTree = true),
                    w,
                    "Voice speaker name ($w ${scale}x)",
                )
                val _ = composeRule.onNodeWithTag("voice_moderate_speaker_$speakerId")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)

                // GroupRosterPanel
                assertPositiveUnclippedWidth(
                    composeRule.onNodeWithText("Cassandra Sterling", useUnmergedTree = true),
                    w,
                    "Group roster member name ($w ${scale}x)",
                )
                val _ = composeRule.onNodeWithTag("group_roster_mute_text_$modTargetId")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("group_roster_mute_voice_$modTargetId")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)

                // ShoppingWishlistDrawerContent single-column at 320dp & 360dp
                val demo1 = composeRule.onNodeWithTag("shopping_wishlist_demo_dress-1")
                val demo2 = composeRule.onNodeWithTag("shopping_wishlist_demo_dress-2")
                val _ = demo1.assertHeightIsAtLeast(48.dp)
                val _ = demo2.assertHeightIsAtLeast(48.dp)
                assertPositiveUnclippedWidth(demo1, w, "Wishlist Wear Demo ($w ${scale}x)")
                assertPositiveUnclippedWidth(demo2, w, "Wishlist Link Demo ($w ${scale}x)")
                assertTrue(
                    "Wishlist cards must stay single-column at $w / ${scale}x",
                    demo2.getBoundsInRoot().top >= demo1.getBoundsInRoot().bottom - 1.dp,
                )
            }
        }
    }

    @Test
    fun scriptDebugConsoleComposerControlsStayUnclippedAt320dpAnd2x() {
        var widthDp by mutableStateOf(320.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.width(widthDp).height(640.dp)) {
                        ScriptDebugConsoleSheet(
                            state = ScriptDebugState(),
                            selectedObjectId = null,
                            onSelectObjectTab = {},
                            canInspectObject = { false },
                            onInspectObject = {},
                            onMuteObject = { _, _ -> },
                            onClearObject = {},
                            onClearAll = {},
                            mirrorToLocalChat = false,
                            onToggleMirrorToLocalChat = {},
                            clearOnClose = false,
                            onToggleClearOnClose = {},
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }

        for (w in listOf(320.dp, 360.dp)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    widthDp = w
                    fontScale = scale
                }
                composeRule.waitForIdle()

                for (tag in listOf("script_debug_history_prev", "script_debug_history_next", "script_debug_send_button")) {
                    val node = composeRule.onNodeWithTag(tag)
                    if (scale >= 1.5f) {
                        val _ = node.performScrollTo()
                    }
                    val _ = node.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    assertPositiveUnclippedWidth(node, w, "$tag ($w ${scale}x)")
                }
            }
        }
    }

    @Test
    fun phototoolsDomainChipsAndVenueProfileSummaryRowsStayUnclipped() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var widthDp by mutableStateOf(320.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(Modifier.width(widthDp)) {
                        PhototoolsScenePresetsStrip(
                            host = app.host,
                            cameraRig = null,
                            onSyncCameraSliders = {},
                            onCameraChanged = {},
                        )
                        ParcelVenueProfileSheet(
                            host = app.host,
                            onClose = {},
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_scene_preset_save_toggle").performClick()
        composeRule.waitForIdle()

        for (w in listOf(320.dp, 360.dp)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    widthDp = w
                    fontScale = scale
                }
                composeRule.waitForIdle()

                for (domain in listOf("sky", "look", "quality", "camera")) {
                    val chip = composeRule.onNodeWithTag("phototools_scene_include_$domain")
                    val _ = chip.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    assertPositiveUnclippedWidth(chip, w, "Phototools domain chip $domain ($w ${scale}x)")
                }

                for (tag in listOf("venue_profile_value_graphics", "venue_profile_value_complexity")) {
                    val valueNode = composeRule.onNodeWithTag(tag)
                    assertPositiveUnclippedWidth(valueNode, w, "Venue profile $tag ($w ${scale}x)")
                }
            }
        }
    }

    @Test
    fun alphaBodyMapControlsKeep48dpTargetsAndStayUnclippedAt320dpAnd2x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var widthDp by mutableStateOf(320.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.width(widthDp).height(640.dp)) {
                        AlphaBodyMapSheet(
                            host = app.host,
                            onDismiss = {},
                            onPushAlphaPreviewMasks = {},
                            onClearAlphaPreviewMasks = {},
                        )
                    }
                }
            }
        }

        for (w in listOf(320.dp, 360.dp)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    widthDp = w
                    fontScale = scale
                }
                composeRule.waitForIdle()

                for (tag in listOf("alpha_body_map_view_front", "alpha_body_map_view_back", "alpha_body_map_mirror_toggle")) {
                    val node = composeRule.onNodeWithTag(tag)
                    val _ = node.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                    assertPositiveUnclippedWidth(node, w, "AlphaBodyMap $tag ($w ${scale}x)")
                }
            }
        }
    }
}
