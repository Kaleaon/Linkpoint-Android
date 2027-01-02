package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class BuildStudioMediaComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun defaultTextureEntry(hasMedia: Boolean = false): TextureEntry = TextureEntry(
        FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            hasMedia = hasMedia,
        ),
        emptyMap(),
    )

    @Test
    fun textureModeToggleSwitchesToMediaAndLoadsExistingFaceEntry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val mediaEntry = MediaEntry(
            homeUrl = "https://shop.example.org/catalog",
            currentUrl = "https://shop.example.org/catalog/featured",
            autoPlay = true,
            autoScale = true,
            widthPx = 1024,
            heightPx = 512,
            firstClickInteract = true,
            controls = ObjectMedia.CONTROLS_STANDARD,
            permsInteract = ObjectMediaPlayback.PERM_OWNER,
            permsControl = ObjectMediaPlayback.PERM_OWNER,
        )
        val obj = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            textures = defaultTextureEntry(hasMedia = true),
            mediaEntries = listOf(mediaEntry),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = obj,
                    initialTab = BuildStudioTab.TEXTURE,
                    initialFaceIndex = 0,
                    onClose = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("build_texture_mode_legacy").assertExists()
        val _ = composeRule.onNodeWithTag("build_texture_mode_pbr").assertExists()
        val mediaTab = composeRule.onNodeWithTag("build_texture_mode_media")
        val _ = mediaTab.assertExists()
        val _ = mediaTab.performScrollTo()
        val _ = mediaTab.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_media_summary_card").assertExists()
        val _ = composeRule.onNodeWithTag("build_media_summary_title")
            .assertTextContains("1024", substring = true)
        val _ = composeRule.onNodeWithTag("build_media_home_url")
            .assertTextContains("https://shop.example.org/catalog", substring = true)
        val _ = composeRule.onNodeWithTag("build_media_current_url")
            .assertTextContains("https://shop.example.org/catalog/featured", substring = true)
    }

    @Test
    fun missingCapabilityOrNoModifyDisablesAuthoringAndShowsBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val obj = SimObject(
            localId = 102L,
            fullId = UUID.randomUUID(),
            textures = defaultTextureEntry(hasMedia = false),
            mediaEntries = emptyList(),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioMediaSection(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        liveObject = obj,
                        faceIdx = 0,
                        faceCount = 6,
                        textureEntry = defaultTextureEntry(hasMedia = false),
                        capabilities = emptyMap(),
                        isConnected = true,
                        canModifyObject = true,
                        readOnlyMsg = "Read-only",
                        onTextureEntryUpdated = { _, _ -> },
                        onStatus = { _, _ -> },
                        onSceneVersionRefresh = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_media_unavailable_banner")
            .assertExists()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("build_media_apply").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_media_remove").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_media_summary_title")
            .assertTextContains("No Shared Media", substring = true)
    }

    @Test
    fun invalidUrlAndOutOfRangeSizeShowInlineErrorWithoutLosingUnsavedInput() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val obj = SimObject(
            localId = 103L,
            fullId = UUID.randomUUID(),
            textures = defaultTextureEntry(hasMedia = true),
            mediaEntries = listOf(MediaEntry(homeUrl = "https://example.org", widthPx = 1024, heightPx = 512)),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioMediaSection(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        liveObject = obj,
                        faceIdx = 0,
                        faceCount = 6,
                        textureEntry = defaultTextureEntry(hasMedia = true),
                        capabilities = mapOf("ObjectMedia" to "https://sim.example.org/cap/ObjectMedia"),
                        isConnected = true,
                        canModifyObject = true,
                        readOnlyMsg = "Read-only",
                        onTextureEntryUpdated = { _, _ -> },
                        onStatus = { _, _ -> },
                        onSceneVersionRefresh = {},
                    )
                }
            }
        }

        val invalidUrlMsg = app.getString(R.string.world_build_studio_media_invalid_url_error)
        val invalidSizeMsg = app.getString(R.string.world_build_studio_media_invalid_size_error)
        val hasNoError = SemanticsMatcher.keyNotDefined(SemanticsProperties.Error)

        // Invalid URL shows assertive banner and inline URL field error while keeping typed text intact
        val urlField = composeRule.onNodeWithTag("build_media_home_url")
        val widthField = composeRule.onNodeWithTag("build_media_width")
        val heightField = composeRule.onNodeWithTag("build_media_height")
        val _ = urlField.performScrollTo()
        urlField.performTextReplacement("not-a-valid-url")
        val applyBtn = composeRule.onNodeWithTag("build_media_apply")
        val _ = applyBtn.performScrollTo()
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_media_validation_error")
            .assertExists()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = urlField
            .assertTextContains("not-a-valid-url", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, invalidUrlMsg))
        val _ = widthField.assert(hasNoError)
        val _ = heightField.assert(hasNoError)

        // Editing home URL clears inline URL error
        val _ = urlField.performScrollTo()
        urlField.performTextReplacement("https://shop.example.org")
        composeRule.waitForIdle()
        val _ = urlField.assert(hasNoError)

        // Valid URL + out-of-range pixel width (> 2048) shows assertive banner and inline size error
        val _ = widthField.performScrollTo()
        widthField.performTextReplacement("4096")
        val _ = applyBtn.performScrollTo()
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_media_validation_error")
            .assertExists()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = widthField
            .assertTextContains("4096", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, invalidSizeMsg))
        val _ = heightField.assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, invalidSizeMsg))
        val _ = urlField.assert(hasNoError)

        // Selecting a resolution preset clears inline size error
        val presetBtn = composeRule.onNodeWithTag("build_media_preset_1024x512")
        val _ = presetBtn.performScrollTo()
        val _ = presetBtn.performClick()
        composeRule.waitForIdle()
        val _ = widthField.assert(hasNoError)
        val _ = heightField.assert(hasNoError)

        // Align UV with invalid height sets inline size error, and editing height clears it
        val _ = heightField.performScrollTo()
        heightField.performTextReplacement("9999")
        val alignBtn = composeRule.onNodeWithTag("build_media_align_uv")
        val _ = alignBtn.performScrollTo()
        val _ = alignBtn.performClick()
        composeRule.waitForIdle()
        val _ = widthField.assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, invalidSizeMsg))
        val _ = heightField.assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, invalidSizeMsg))

        val _ = heightField.performScrollTo()
        heightField.performTextReplacement("512")
        composeRule.waitForIdle()
        val _ = widthField.assert(hasNoError)
        val _ = heightField.assert(hasNoError)
    }

    @Test
    fun accordionsExpandAndRemoveConfirmationDialogOpensWithAccessibleTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val obj = SimObject(
            localId = 104L,
            fullId = UUID.randomUUID(),
            textures = defaultTextureEntry(hasMedia = true),
            mediaEntries = listOf(MediaEntry(homeUrl = "https://shop.example.org", widthPx = 1024, heightPx = 512)),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioMediaSection(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        liveObject = obj,
                        faceIdx = 0,
                        faceCount = 6,
                        textureEntry = defaultTextureEntry(hasMedia = true),
                        capabilities = mapOf("ObjectMedia" to "https://sim.example.org/cap/ObjectMedia"),
                        isConnected = true,
                        canModifyObject = true,
                        readOnlyMsg = "Read-only",
                        onTextureEntryUpdated = { _, _ -> },
                        onStatus = { _, _ -> },
                        onSceneVersionRefresh = {},
                    )
                }
            }
        }

        // Verify >= 48.dp touch target height on action buttons and preset chips
        listOf(
            "build_media_apply",
            "build_media_align_uv",
            "build_media_remove",
            "build_media_preset_1024x1024",
            "build_media_preset_1280x720",
            "build_media_preset_1024x512",
        ).forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Expected $tag height >= 48.dp, was ${bounds.bottom - bounds.top}", (bounds.bottom - bounds.top) >= 48.dp)
        }

        // Expand Permissions & Controls accordion
        val permsAccordion = composeRule.onNodeWithTag("build_media_permissions_accordion")
        val _ = permsAccordion.performScrollTo()
        val _ = permsAccordion.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_media_controls_mini").assertExists()
        val _ = composeRule.onNodeWithTag("build_media_interact_owner").assertExists()
        val _ = composeRule.onNodeWithTag("build_media_control_anyone").assertExists()

        // Expand Security Whitelist accordion and add/remove a pattern
        val whitelistAccordion = composeRule.onNodeWithTag("build_media_whitelist_accordion")
        val _ = whitelistAccordion.performScrollTo()
        val _ = whitelistAccordion.performClick()
        composeRule.waitForIdle()
        val whitelistInput = composeRule.onNodeWithTag("build_media_whitelist_input")
        val _ = whitelistInput.performScrollTo()
        whitelistInput.performTextReplacement("https://shop.example.org/*")
        val addBtn = composeRule.onNodeWithTag("build_media_whitelist_add")
        val _ = addBtn.performScrollTo()
        val _ = addBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_media_whitelist_item_0")
            .assertTextContains("https://shop.example.org/*", substring = true)

        // Tap Remove and verify confirmation dialog opens
        val removeBtn = composeRule.onNodeWithTag("build_media_remove")
        val _ = removeBtn.performScrollTo()
        val _ = removeBtn.assertIsEnabled()
        val _ = removeBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_media_remove_dialog").assertExists()
        val _ = composeRule.onNodeWithTag("build_media_remove_confirm").assertExists()
        val _ = composeRule.onNodeWithTag("build_media_remove_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_media_remove_dialog").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "+es")
    fun compact360DpComfortableDensityAnd2xFontScaleWrapMediaActionsInsideCard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val obj = SimObject(
            localId = 105L,
            fullId = UUID.randomUUID(),
            textures = defaultTextureEntry(hasMedia = true),
            mediaEntries = listOf(MediaEntry(homeUrl = "https://shop.example.org", widthPx = 1024, heightPx = 512)),
        )
        val comfortableLayout = LayoutPacks.ALL.first { it.densityProfile == DensityProfile.COMFORTABLE }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = comfortableLayout) {
                    Box(modifier = Modifier.width(360.dp)) {
                        ThemedToolPanel(
                            title = "Media",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                BuildStudioMediaSection(
                                    backend = LiveSessionBuildBackend(
                                        session = app.host.session,
                                        disconnectedMessage = "Disconnected",
                                    ),
                                    liveObject = obj,
                                    faceIdx = 0,
                                    faceCount = 6,
                                    textureEntry = defaultTextureEntry(hasMedia = true),
                                    capabilities = mapOf("ObjectMedia" to "https://sim.example.org/cap/ObjectMedia"),
                                    isConnected = true,
                                    canModifyObject = true,
                                    readOnlyMsg = "Read-only",
                                    onTextureEntryUpdated = { _, _ -> },
                                    onStatus = { _, _ -> },
                                    onSceneVersionRefresh = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("build_media_summary_card").getUnclippedBoundsInRoot()
        val tags = listOf("build_media_apply", "build_media_align_uv", "build_media_remove")
        val boundsByTag = tags.associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val _ = node.assertIsDisplayed()
            assertButtonTextNotClippedOrEllipsized(tag, node)
            node.getUnclippedBoundsInRoot()
        }

        for ((tag, bounds) in boundsByTag) {
            assertTrue(
                "Expected $tag left (${bounds.left}) >= card left (${cardBounds.left})",
                bounds.left >= cardBounds.left - 0.5.dp,
            )
            assertTrue(
                "Expected $tag right (${bounds.right}) <= card right (${cardBounds.right})",
                bounds.right <= cardBounds.right + 0.5.dp,
            )
            assertTrue(
                "Expected $tag width >= 48.dp, was ${bounds.width}",
                bounds.width >= 48.dp,
            )
            assertTrue(
                "Expected $tag height >= 48.dp, was ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }

        val applyBounds = boundsByTag.getValue("build_media_apply")
        val alignBounds = boundsByTag.getValue("build_media_align_uv")
        val removeBounds = boundsByTag.getValue("build_media_remove")
        val pairs = listOf(
            "apply vs align" to (applyBounds to alignBounds),
            "apply vs remove" to (applyBounds to removeBounds),
            "align vs remove" to (alignBounds to removeBounds),
        )
        for ((name, pair) in pairs) {
            val (a, b) = pair
            val horizontalOverlap = a.left < b.right - 0.5.dp && b.left < a.right - 0.5.dp
            val verticalOverlap = a.top < b.bottom - 0.5.dp && b.top < a.bottom - 0.5.dp
            assertFalse("Expected no overlap for $name: a=$a, b=$b", horizontalOverlap && verticalOverlap)
        }

        assertTrue(
            "Expected media action buttons to wrap onto multiple rows at 360dp COMFORTABLE 2.0x " +
                "(card=$cardBounds, apply=$applyBounds, align=$alignBounds, remove=$removeBounds)",
            alignBounds.top >= applyBounds.bottom - 0.5.dp || removeBounds.top >= applyBounds.bottom - 0.5.dp,
        )
    }

    @Test
    fun accordionsSelectableGroupsAndWhitelistDeleteExposeSharedAccessibilitySemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val firstPattern = "https://shop.example.org/*"
        val secondPattern = "https://cdn.example.net/media/*"
        val obj = SimObject(
            localId = 106L,
            fullId = UUID.randomUUID(),
            textures = defaultTextureEntry(hasMedia = true),
            mediaEntries = listOf(
                MediaEntry(
                    homeUrl = "https://shop.example.org",
                    widthPx = 1024,
                    heightPx = 512,
                    whitelistEnable = true,
                    whitelist = listOf(firstPattern, secondPattern),
                ),
            ),
        )
        val collapsedLabel = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val expandedLabel = app.getString(UiComponentsR.string.a11y_state_expanded)
        val deleteActionLabel = app.getString(R.string.world_build_studio_media_whitelist_delete_cd)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioMediaSection(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        liveObject = obj,
                        faceIdx = 0,
                        faceCount = 6,
                        textureEntry = defaultTextureEntry(hasMedia = true),
                        capabilities = mapOf("ObjectMedia" to "https://sim.example.org/cap/ObjectMedia"),
                        isConnected = true,
                        canModifyObject = true,
                        readOnlyMsg = "Read-only",
                        onTextureEntryUpdated = { _, _ -> },
                        onStatus = { _, _ -> },
                        onSceneVersionRefresh = {},
                    )
                }
            }
        }

        // Resolution presets container exposes SelectableGroup semantics
        val presetNode = composeRule.onNodeWithTag("build_media_preset_1024x1024")
        val _ = presetNode.performScrollTo()
        val presetContainer = presetNode.fetchSemanticsNode().parent
        assertNotNull("Expected resolution preset chip parent container", presetContainer)
        assertTrue(
            "Expected resolution presets FlowRow to expose SelectableGroup semantics",
            presetContainer!!.config.contains(SemanticsProperties.SelectableGroup),
        )

        // Permissions accordion toggles stateDescription between Collapsed and Expanded
        val permsAccordion = composeRule.onNodeWithTag("build_media_permissions_accordion")
        val _ = permsAccordion.performScrollTo()
        val _ = permsAccordion.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel),
        )
        val _ = permsAccordion.performClick()
        composeRule.waitForIdle()
        val _ = permsAccordion.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel),
        )

        // Control bar style chips container exposes SelectableGroup, while multi-select permission rows do not
        val controlsChip = composeRule.onNodeWithTag("build_media_controls_standard")
        val _ = controlsChip.performScrollTo()
        val controlsContainer = controlsChip.fetchSemanticsNode().parent
        assertNotNull("Expected control bar style chip parent container", controlsContainer)
        assertTrue(
            "Expected control bar style FlowRow to expose SelectableGroup semantics",
            controlsContainer!!.config.contains(SemanticsProperties.SelectableGroup),
        )

        val interactOwnerChip = composeRule.onNodeWithTag("build_media_interact_owner")
        val _ = interactOwnerChip.performScrollTo()
        val interactContainer = interactOwnerChip.fetchSemanticsNode().parent
        assertNotNull("Expected interact permissions chip parent container", interactContainer)
        assertFalse(
            "Multi-select interact permissions FlowRow should not expose SelectableGroup",
            interactContainer!!.config.contains(SemanticsProperties.SelectableGroup),
        )

        val controlOwnerChip = composeRule.onNodeWithTag("build_media_control_owner")
        val _ = controlOwnerChip.performScrollTo()
        val controlContainer = controlOwnerChip.fetchSemanticsNode().parent
        assertNotNull("Expected control permissions chip parent container", controlContainer)
        assertFalse(
            "Multi-select control permissions FlowRow should not expose SelectableGroup",
            controlContainer!!.config.contains(SemanticsProperties.SelectableGroup),
        )

        // Collapse Permissions accordion back to Collapsed
        val _ = permsAccordion.performScrollTo()
        val _ = permsAccordion.performClick()
        composeRule.waitForIdle()
        val _ = permsAccordion.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel),
        )

        // Whitelist accordion toggles stateDescription and exposes pattern-scoped delete labels
        val whitelistAccordion = composeRule.onNodeWithTag("build_media_whitelist_accordion")
        val _ = whitelistAccordion.performScrollTo()
        val _ = whitelistAccordion.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel),
        )
        val _ = whitelistAccordion.performClick()
        composeRule.waitForIdle()
        val _ = whitelistAccordion.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel),
        )

        val deleteFirst = composeRule.onNodeWithTag("build_media_whitelist_remove_0")
        val _ = deleteFirst.performScrollTo()
        val firstDesc = deleteFirst.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue(
            "Expected first delete description to start with '$deleteActionLabel', was '$firstDesc'",
            firstDesc.startsWith(deleteActionLabel),
        )
        assertTrue(
            "Expected first delete description to include '$firstPattern', was '$firstDesc'",
            firstDesc.contains(firstPattern),
        )

        val deleteSecond = composeRule.onNodeWithTag("build_media_whitelist_remove_1")
        val _ = deleteSecond.performScrollTo()
        val secondDesc = deleteSecond.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" ")
            .orEmpty()
        assertTrue(
            "Expected second delete description to start with '$deleteActionLabel', was '$secondDesc'",
            secondDesc.startsWith(deleteActionLabel),
        )
        assertTrue(
            "Expected second delete description to include '$secondPattern', was '$secondDesc'",
            secondDesc.contains(secondPattern),
        )
        assertNotEquals("Each whitelist delete button must have a distinct accessible label", firstDesc, secondDesc)

        // Collapse Whitelist accordion back to Collapsed
        val _ = whitelistAccordion.performScrollTo()
        val _ = whitelistAccordion.performClick()
        composeRule.waitForIdle()
        assertEquals(
            collapsedLabel,
            whitelistAccordion.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun narrow320DpAnd2xFontScaleWrapSummaryActionsWithoutOverlap() {
        RuntimeEnvironment.setQualifiers("w320dp-h891dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val obj = SimObject(
            localId = 107L,
            fullId = UUID.randomUUID(),
            textures = defaultTextureEntry(hasMedia = true),
            mediaEntries = listOf(MediaEntry(homeUrl = "https://shop.example.org", widthPx = 1024, heightPx = 512)),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            BuildStudioMediaSection(
                                backend = LiveSessionBuildBackend(
                                    session = app.host.session,
                                    disconnectedMessage = "Disconnected",
                                ),
                                liveObject = obj,
                                faceIdx = 0,
                                faceCount = 6,
                                textureEntry = defaultTextureEntry(hasMedia = true),
                                capabilities = mapOf("ObjectMedia" to "https://sim.example.org/cap/ObjectMedia"),
                                isConnected = true,
                                canModifyObject = true,
                                readOnlyMsg = "Read-only",
                                onTextureEntryUpdated = { _, _ -> },
                                onStatus = { _, _ -> },
                                onSceneVersionRefresh = {},
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("build_media_summary_card").getUnclippedBoundsInRoot()
        val tags = listOf("build_media_apply", "build_media_align_uv", "build_media_remove")
        val boundsByTag = tags.associateWith { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val _ = node.assertIsDisplayed()
            assertButtonTextNotClippedOrEllipsized(tag, node)
            node.getUnclippedBoundsInRoot()
        }

        for ((tag, bounds) in boundsByTag) {
            assertTrue(
                "Expected $tag left (${bounds.left}) >= card left (${cardBounds.left})",
                bounds.left >= cardBounds.left - 0.5.dp,
            )
            assertTrue(
                "Expected $tag right (${bounds.right}) <= card right (${cardBounds.right})",
                bounds.right <= cardBounds.right + 0.5.dp,
            )
            assertTrue("Expected $tag height >= 48.dp, was ${bounds.height}", bounds.height >= 48.dp)
        }

        val applyBounds = boundsByTag.getValue("build_media_apply")
        val alignBounds = boundsByTag.getValue("build_media_align_uv")
        val removeBounds = boundsByTag.getValue("build_media_remove")
        assertTrue(
            "Expected media action buttons to wrap onto multiple rows at 320dp 2.0x " +
                "(apply=$applyBounds, align=$alignBounds, remove=$removeBounds)",
            alignBounds.top >= applyBounds.bottom - 0.5.dp || removeBounds.top >= applyBounds.bottom - 0.5.dp,
        )
    }

    private fun assertButtonTextNotClippedOrEllipsized(
        label: String,
        node: SemanticsNodeInteraction,
    ) {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        val layout = results.first()
        val lastLine = layout.lineCount - 1
        assertFalse(
            "Expected $label not to ellipsize or clip horizontally " +
                "(lines=${layout.lineCount}, size=${layout.size}, " +
                "lineRight=${layout.getLineRight(lastLine)}, " +
                "didOverflowHeight=${layout.didOverflowHeight}, " +
                "ellipsized=${layout.isLineEllipsized(lastLine)})",
            layout.isLineEllipsized(lastLine) ||
                layout.didOverflowHeight ||
                layout.getLineRight(lastLine) > layout.size.width.toFloat() + 0.5f,
        )
    }
}
