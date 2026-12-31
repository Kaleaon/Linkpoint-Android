package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.PersonaChatRange
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle
import app.linkpoint.viewer.ui.components.resolveThemedInlineStatusBannerSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PressQuietChipsBannersRowsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }
    private val boxPack by lazy { LayoutPacks.ALL.first { it.look.card == CardStyle.BOX } }

    @Test
    fun pressInlineBannersAndCardRowsRouteToQuietEditorialRulesWhileBoxedPackStaysBoxed() {
        for (palette in Palettes.ALL) {
            val pressCs = buildLinkpointColorScheme(palette, pressPack)
            val pressExtra = buildLinkpointExtraColors(palette, pressPack)
            val pressLook = LookResolver.resolve(pressPack, pressCs, pressExtra)

            assertFalse("${palette.key}: Press must disable boxed chips", pressLook.chipsEnabled)
            assertEquals(CardStyle.QUIET, pressLook.look.card)

            for (tone in StatusBadgeTone.entries) {
                val bannerStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                    tone = tone,
                    look = pressLook,
                    colorScheme = pressCs,
                    linkpointColors = pressExtra,
                )
                assertEquals("${palette.key}/$tone: Press banner must route to CARD role", ThemedSurfaceRole.CARD, bannerStyle.role)

                val resolvedSurface = resolveThemedSurfaceStyle(
                    look = pressLook,
                    colorScheme = pressCs,
                    role = bannerStyle.role,
                    shape = bannerStyle.shape,
                    containerColor = bannerStyle.containerColor,
                    contentColor = pressCs.onSurface,
                    border = null,
                    borderColor = bannerStyle.borderColor,
                    useDefaultBorder = true,
                )
                assertNull("${palette.key}/$tone: Press CARD banner must omit 4-sided border", resolvedSurface.border)

                val ruleStyle = resolveThemedCardRuleStyle(
                    look = pressLook,
                    accentBarColor = null,
                    colorScheme = pressCs,
                    border = null,
                    borderColor = bannerStyle.borderColor,
                )
                assertEquals("${palette.key}/$tone: Press CARD banner must draw 1dp bottom rule", 1.dp, ruleStyle.bottomRuleWidth)
            }

            val boxCs = buildLinkpointColorScheme(palette, boxPack)
            val boxExtra = buildLinkpointExtraColors(palette, boxPack)
            val boxLook = LookResolver.resolve(boxPack, boxCs, boxExtra)
            assertTrue("${palette.key}: Boxed pack must keep chips enabled", boxLook.chipsEnabled)

            val boxBannerStyle = resolveThemedInlineStatusBannerSurfaceStyle(
                tone = StatusBadgeTone.ERROR,
                look = boxLook,
                colorScheme = boxCs,
                linkpointColors = boxExtra,
            )
            assertEquals("${palette.key}: Boxed banner must stay TILE role", ThemedSurfaceRole.TILE, boxBannerStyle.role)

            val boxRowSurface = resolveThemedSurfaceStyle(
                look = boxLook,
                colorScheme = boxCs,
                role = ThemedSurfaceRole.CARD,
                containerColor = boxCs.surfaceContainerLow,
                contentColor = boxCs.onSurface,
                border = null,
                borderColor = null,
                useDefaultBorder = true,
            )
            assertNotEquals(
                "${palette.key}: Boxed CARD row must retain non-transparent fill",
                Color.Transparent,
                boxRowSurface.containerColor,
            )

            val pressRowSurface = resolveThemedSurfaceStyle(
                look = pressLook,
                colorScheme = pressCs,
                role = ThemedSurfaceRole.CARD,
                containerColor = null,
                contentColor = pressCs.onSurface,
                border = null,
                borderColor = null,
                useDefaultBorder = true,
            )
            assertEquals("${palette.key}: Press CARD row must use transparent fill", Color.Transparent, pressRowSurface.containerColor)
            assertNull("${palette.key}: Press CARD row must omit 4-sided border", pressRowSurface.border)
            assertTrue(
                "${palette.key}: Press quiet rule must meet WCAG AA chrome contrast",
                ColorContrast.contrastRatio(pressLook.headerDividerColor, pressCs.surface) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun pressMigratedCustomChipsPreserveTouchTargetsSemanticsAndCallbacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var severityClicks = 0
        var safetyClicks = 0
        var presenceClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Column {
                    GridConsoleSeverityToggleChip(
                        label = "Errors",
                        selected = true,
                        activeContainerColor = Color.Red,
                        activeContentColor = Color.White,
                        inactiveContainerColor = Color.DarkGray,
                        inactiveContentColor = Color.LightGray,
                        testTag = "test_severity_chip",
                        onClick = { severityClicks++ },
                    )
                    WorldToolSafetyPill(
                        label = "Stop Animations",
                        icon = LinkpointIcons.Status.Warning,
                        isDestructive = true,
                        onClick = { safetyClicks++ },
                        modifier = Modifier.testTag("test_safety_pill"),
                    )
                    PresenceStatusChip(
                        host = app.host,
                        onClick = { presenceClicks++ },
                    )
                    GroupRoleAbilityChips(
                        powers = GroupPowers.MEMBER_INVITE or GroupPowers.MEMBER_EJECT or GroupPowers.GP_LAND_DEED or GroupPowers.GP_LAND_FIND_PLACES,
                        maxChips = 2,
                    )
                    PersonaMetadataChip(
                        text = "Active Persona",
                        highlighted = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("test_severity_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("test_safety_pill")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("presence_status_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("group_role_abilities_overflow_chip")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Active Persona")
            .assertIsDisplayed()

        assertEquals(1, severityClicks)
        assertEquals(1, safetyClicks)
        assertEquals(1, presenceClicks)
    }

    @Test
    fun pressInlineStatusBannerLeadingContentAndMigratedBannersPreserveTagsAndLiveRegions() {
        var retryClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Column {
                    ThemedInlineStatusBanner(
                        message = "Syncing assets…",
                        tone = StatusBadgeTone.PRIMARY,
                        icon = null,
                        leadingContent = {
                            CrystalLoader(
                                modifier = Modifier
                                    .size(16.dp)
                                    .testTag("test_banner_leading_loader"),
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                        },
                        modifier = Modifier.testTag("test_leading_content_banner"),
                    )
                    MediaErrorBanner(
                        message = "Media stream failed",
                        testTag = "test_media_error_banner",
                    )
                    AppearanceEditorSyncStatusBanner(
                        syncState = AppearanceSyncState.Failed(
                            failureReason = AppearanceSyncFailureReason.ShapeSyncFailed(detail = "Timeout"),
                            retryable = true,
                        ),
                        errorMessage = "Shape sync timed out",
                        isConnected = true,
                        selectedSlot = WearableType.SHAPE,
                        onSaveAsNewShape = {},
                        onRetry = { retryClicks++ },
                    )
                    AppearanceEditorSyncStatusBanner(
                        syncState = AppearanceSyncState.Succeeded(),
                        errorMessage = null,
                        isConnected = true,
                        selectedSlot = WearableType.SHAPE,
                        onSaveAsNewShape = {},
                        onRetry = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("test_leading_content_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithTag("test_banner_leading_loader", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_media_error_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("shape_sync_error_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("shape_sync_retry_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("shape_sync_success_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        assertEquals(1, retryClicks)
    }

    @Test
    fun pressInlineStatusBannerTitleHeadingAndBoundedMessageAcrossPalettes() {
        for (palette in Palettes.ALL) {
            val pressCs = buildLinkpointColorScheme(palette, pressPack)
            val pressExtra = buildLinkpointExtraColors(palette, pressPack)
            val pressLook = LookResolver.resolve(pressPack, pressCs, pressExtra)
            for (tone in listOf(
                StatusBadgeTone.ERROR,
                StatusBadgeTone.WARNING,
                StatusBadgeTone.PRIMARY,
                StatusBadgeTone.NEUTRAL,
            )) {
                val style = resolveThemedInlineStatusBannerSurfaceStyle(
                    tone = tone,
                    look = pressLook,
                    colorScheme = pressCs,
                    linkpointColors = pressExtra,
                )
                assertEquals("${palette.key}/$tone: Press banner role", ThemedSurfaceRole.CARD, style.role)
                assertEquals("${palette.key}/$tone: Press banner shape", RectangleShape, style.shape)
                val ruleStyle = resolveThemedCardRuleStyle(
                    look = pressLook,
                    accentBarColor = null,
                    colorScheme = pressCs,
                    border = null,
                    borderColor = style.borderColor,
                )
                assertEquals("${palette.key}/$tone: Press banner bottom rule", 1.dp, ruleStyle.bottomRuleWidth)
            }
        }

        var clearClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Column {
                    ThemedInlineStatusBanner(
                        title = "Re-enable Do Not Disturb override",
                        message = "Open each channel in Android settings to turn Override Do Not Disturb back on.",
                        tone = StatusBadgeTone.WARNING,
                        liveRegionMode = LiveRegionMode.Assertive,
                        markTitleAsHeading = true,
                        modifier = Modifier.testTag("test_titled_heading_banner"),
                    )
                    ThemedInlineStatusBanner(
                        title = "Start destination selected",
                        titleStyle = MaterialTheme.typography.labelSmall,
                        message = "Second Life Main Grid — Sandcastle Island (128, 128, 24)",
                        messageMaxLines = 1,
                        tone = StatusBadgeTone.PRIMARY,
                        icon = null,
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier.testTag("test_bounded_destination_banner"),
                        trailingAction = {
                            ThemedButton(
                                onClick = { clearClicks++ },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier.testTag("test_bounded_destination_clear"),
                            ) {
                                Text("Clear")
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val headingBanner = composeRule.onNodeWithTag("test_titled_heading_banner")
        val _ = headingBanner
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        assertTrue(
            "Expected Heading semantics on titled banner when markTitleAsHeading = true",
            composeRule.onNodeWithText("Re-enable Do Not Disturb override")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.Heading) != null,
        )

        val destinationBanner = composeRule.onNodeWithTag("test_bounded_destination_banner")
        val _ = destinationBanner
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithText("Start destination selected").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_bounded_destination_clear")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, clearClicks)
    }

    @Test
    fun metroMetadataListsRenderNonSemanticInlineDelimitersAndOmitSingleItemDelimiters() {
        val metroPack = CanonicalLayoutPacks.METRO
        var activePack by mutableStateOf(metroPack)
        var abilityPowers by mutableStateOf(
            GroupPowers.MEMBER_INVITE or
                GroupPowers.MEMBER_EJECT or
                GroupPowers.GP_LAND_DEED or
                GroupPowers.GP_LAND_FIND_PLACES,
        )
        var maxAbilityChips by mutableStateOf<Int?>(2)
        var profileGroups by mutableStateOf(
            listOf(
                ProfileGroupDisplayItem(
                    groupId = UUID.fromString("10000000-0000-0000-0000-000000000001"),
                    groupName = "Builders Collective",
                    isShared = true,
                ),
                ProfileGroupDisplayItem(
                    groupId = UUID.fromString("10000000-0000-0000-0000-000000000002"),
                    groupName = "Photo Club",
                    isShared = false,
                ),
                ProfileGroupDisplayItem(
                    groupId = UUID.fromString("10000000-0000-0000-0000-000000000003"),
                    groupName = "Music Lounge",
                    isShared = false,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                Column {
                    GroupRoleAbilityChips(
                        powers = abilityPowers,
                        maxChips = maxAbilityChips,
                    )
                    ProfileGroupsCard(groups = profileGroups)
                }
            }
        }
        composeRule.waitForIdle()

        // Multiple abilities + overflow in Metro: 1 separator between 2 visible abilities + 1 before overflow.
        val _ = composeRule.onNodeWithTag("group_role_ability_separator_0", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("group_role_ability_separator_1", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_role_ability_overflow_separator", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_role_abilities_overflow_chip", useUnmergedTree = true).assertIsDisplayed()

        // Multiple profile groups in Metro: 2 separators between 3 groups, preserving labels and shared badge.
        val _ = composeRule.onNodeWithTag("profile_group_label_0", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_group_shared_badge_0", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_group_label_1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_group_label_2", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_group_separator_0", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_group_separator_1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("profile_group_separator_2", useUnmergedTree = true).assertDoesNotExist()

        // Decorative middot separators must be excluded from text semantics for screen readers.
        composeRule.onNodeWithText("·", useUnmergedTree = true).assertDoesNotExist()

        // Single-item edge case: no leading, trailing, or standalone separator.
        composeRule.runOnIdle {
            abilityPowers = GroupPowers.MEMBER_INVITE
            maxAbilityChips = null
            profileGroups = profileGroups.take(1)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("group_role_ability_separator_0", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("group_role_ability_overflow_separator", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("profile_group_separator_0", useUnmergedTree = true).assertDoesNotExist()

        // Boxed pack (chipsEnabled == true): no inline separators, restores BADGE surface.
        composeRule.runOnIdle {
            activePack = boxPack
            abilityPowers = GroupPowers.MEMBER_INVITE or GroupPowers.MEMBER_EJECT or GroupPowers.GP_LAND_DEED
            maxAbilityChips = 2
            profileGroups = listOf(
                ProfileGroupDisplayItem(
                    groupId = UUID.fromString("10000000-0000-0000-0000-000000000001"),
                    groupName = "Builders Collective",
                    isShared = true,
                ),
                ProfileGroupDisplayItem(
                    groupId = UUID.fromString("10000000-0000-0000-0000-000000000002"),
                    groupName = "Photo Club",
                    isShared = false,
                ),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("group_role_ability_separator_0", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("group_role_ability_overflow_separator", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("profile_group_separator_0", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("profile_group_badge_0", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun metroPersonaCardRendersNonSemanticInlineMetadataDelimitersAndOmitsInBoxedPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-555555555555")
        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking")
        selfIdField.isAccessible = true
        selfIdField.set(host.session, avatarId)
        val stateField = host.session.javaClass.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED
        host.loadRoleplayPersonasForAvatar(avatarId)

        val persona = RoleplayPersona(
            id = "metro-persona",
            displayName = "Metro Character",
            outfitFolderId = UUID.fromString("20000000-0000-0000-0000-000000000001"),
            outfitFolderName = "Noir Trench",
            aoSetId = "ao-noir",
            aoSetName = "Noir AO",
            titlerChannel = 42,
            titlerCommand = "title Noir",
            defaultChatRange = PersonaChatRange.SAY,
            oocBracketStyle = OocBracketStyle.DOUBLE_PAREN,
        )
        host.saveRoleplayPersona(persona)
        host.activateRoleplayPersona(persona)

        var activePack by mutableStateOf(CanonicalLayoutPacks.METRO)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                PersonaStudioSheet(
                    host = host,
                    onOpenIcLogExport = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // 4 visible metadata entries (outfit, AO, titler+range, OOC brackets) -> 3 inline separators in Metro.
        val _ = composeRule.onNodeWithTag("persona_metadata_separator_${persona.id}_0", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persona_metadata_separator_${persona.id}_1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persona_metadata_separator_${persona.id}_2", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("persona_metadata_separator_${persona.id}_3", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("·", useUnmergedTree = true).assertDoesNotExist()

        // Boxed pack (chipsEnabled == true) omits inline separators.
        composeRule.runOnIdle { activePack = boxPack }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("persona_metadata_separator_${persona.id}_0", useUnmergedTree = true).assertDoesNotExist()
    }
}
