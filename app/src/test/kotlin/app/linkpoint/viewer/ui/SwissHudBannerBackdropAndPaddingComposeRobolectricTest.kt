package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.CrowdDietSessionState
import app.linkpoint.viewer.CrowdDietShedItem
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.SafeArrivalOverrideState
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class SwissHudBannerBackdropAndPaddingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleCrowdDietState(): CrowdDietSessionState = CrowdDietSessionState(
        active = true,
        shedItems = listOf(
            CrowdDietShedItem(
                itemId = UUID.fromString("20000000-0000-4000-8000-000000000010"),
                localId = 10L,
                name = "Feathered Wings",
                pointId = 9,
                pointLabel = "Spine",
                arcScore = 72_400,
                scriptMemoryBytes = 0L,
            ),
        ),
        estimatedArcSaved = 72_400,
    )

    private fun sampleIncident(): GriefGuardIncident = GriefGuardIncident(
        id = 11L,
        targetId = UUID.fromString("20000000-0000-4000-8000-000000000011"),
        targetType = AssetBlacklistType.AVATAR,
        offenderId = UUID.fromString("20000000-0000-4000-8000-000000000012"),
        offenderName = "Griefer Resident",
        objectId = UUID.fromString("20000000-0000-4000-8000-000000000013"),
        objectName = "Crasher Emitter",
        reason = GriefGuardAnomalyKind.AVATAR_CRASHER_ARC,
        detail = GriefGuardIncidentDetail.AvatarCrasherArc(
            arcScore = 420_000,
            attachmentCount = 18,
        ),
        timestampMs = 123_456L,
        regionName = "Sandcastle",
        position = Vec3(128f, 64f, 24f),
    )

    private fun extractModifiers(layoutNode: Any): List<Modifier> {
        val modifierInfoMethod = layoutNode.javaClass.methods.firstOrNull {
            it.name == "getModifierInfo" && it.parameterCount == 0
        }
        val modifierInfos = modifierInfoMethod?.invoke(layoutNode) as? List<*> ?: return emptyList()
        return modifierInfos.mapNotNull { entry ->
            if (entry == null) return@mapNotNull null
            val modMethod = entry.javaClass.methods.firstOrNull {
                it.name == "getModifier" && it.parameterCount == 0
            }
            modMethod?.invoke(entry) as? Modifier
        }
    }

    private fun extractBackgroundColors(layoutNode: Any): List<Color> = extractModifiers(layoutNode).mapNotNull { modifier ->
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

    private fun extractBorderWidthsDp(layoutNode: Any): List<Dp> = extractModifiers(layoutNode).mapNotNull { modifier ->
        if (!modifier.javaClass.simpleName.contains("Border")) return@mapNotNull null
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field ->
                field.name.startsWith("width") &&
                    (field.type == Float::class.javaPrimitiveType || field.type == Float::class.javaObjectType)
            }
            ?.let { field ->
                field.isAccessible = true
                (field.get(modifier) as? Float)?.dp
            }
    }

    @Test
    fun hudBannersPreserveBackdropBorderAndDensityPaddingAcrossSwissRuleRailAndDefault() {
        var activePack by mutableStateOf(LayoutPacks.SWISS)
        var griefPanicActive by mutableStateOf(false)
        var expectedCardPaddingDp by mutableFloatStateOf(0f)
        var expectedHasViewportBorder by mutableStateOf(false)

        val crowdDiet = sampleCrowdDietState()
        val safeArrival = SafeArrivalOverrideState(
            active = true,
            targetRegionName = "Ahern",
        )
        val incident = sampleIncident()
        val griefState = GriefGuardState(
            incidents = listOf(incident),
            latestBannerIncident = incident,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = activePack,
            ) {
                val currentLook = LocalLinkpointLook.current
                expectedCardPaddingDp = currentLook.densityTokens.cardPadding.value
                expectedHasViewportBorder = currentLook.viewportOverlayBorder != null
                Column(modifier = Modifier.width(360.dp)) {
                    CrowdDietHudBanner(
                        crowdDietState = crowdDiet,
                        onRestoreOutfit = {},
                    )
                    SafeArrivalHudBanner(
                        safeArrivalState = safeArrival,
                        onRestoreNormalVisuals = {},
                    )
                    GriefGuardHudBanner(
                        panicShield = GriefPanicShieldState(active = griefPanicActive),
                        griefGuardState = griefState,
                        onOpenQuarantineTray = {},
                        onTurnOffPanicShield = {},
                        onUndoIncident = {},
                        onDismissBanner = {},
                    )
                }
            }
        }

        val packs = listOf(LayoutPacks.SWISS, LayoutPacks.RULE_RAIL, LayoutPacks.DEFAULT)
        for (pack in packs) {
            activePack = pack
            griefPanicActive = false
            composeRule.waitForIdle()

            if (pack == LayoutPacks.SWISS || pack == LayoutPacks.RULE_RAIL) {
                assertTrue("${pack.key} must define a viewportOverlayBorder", expectedHasViewportBorder)
            }

            // CrowdDietHudBanner
            val crowdDietNode = composeRule.onNodeWithTag("world_crowd_diet_banner")
            crowdDietNode.assertIsDisplayed()
            crowdDietNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            val crowdDietLayout = crowdDietNode.fetchSemanticsNode().layoutInfo
            val crowdDietBgs = extractBackgroundColors(crowdDietLayout)
            assertTrue(
                "${pack.key} CrowdDietHudBanner must render an opaque/scene-safe HUD backdrop (found=$crowdDietBgs)",
                crowdDietBgs.any { it.alpha >= HUD_OVERLAY_SURFACE_ALPHA - 0.01f },
            )
            val crowdDietBorders = extractBorderWidthsDp(crowdDietLayout)
            if (expectedHasViewportBorder) {
                assertTrue(
                    "${pack.key} CrowdDietHudBanner must attach a visible viewport overlay border (found=$crowdDietBorders)",
                    crowdDietBorders.any { it > 0.dp },
                )
            }
            val crowdDietBounds = crowdDietNode.getUnclippedBoundsInRoot()
            val crowdDietRestoreNode = composeRule.onNodeWithTag("world_crowd_diet_restore_button")
            crowdDietRestoreNode.assertHeightIsAtLeast(48.dp)
            val crowdDietRestoreBounds = crowdDietRestoreNode.getUnclippedBoundsInRoot()
            assertEquals(
                "${pack.key} CrowdDietHudBanner must preserve density.cardPadding horizontal inset",
                expectedCardPaddingDp,
                (crowdDietBounds.right - crowdDietRestoreBounds.right).value,
                2.5f,
            )

            // SafeArrivalHudBanner
            val safeArrivalNode = composeRule.onNodeWithTag("world_safe_arrival_banner")
            safeArrivalNode.assertIsDisplayed()
            safeArrivalNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            val safeArrivalLayout = safeArrivalNode.fetchSemanticsNode().layoutInfo
            val safeArrivalBgs = extractBackgroundColors(safeArrivalLayout)
            assertTrue(
                "${pack.key} SafeArrivalHudBanner must render an opaque backdrop (found=$safeArrivalBgs)",
                safeArrivalBgs.any { it.alpha == 1f },
            )
            val safeArrivalBorders = extractBorderWidthsDp(safeArrivalLayout)
            if (expectedHasViewportBorder) {
                assertTrue(
                    "${pack.key} SafeArrivalHudBanner must attach a visible viewport overlay border (found=$safeArrivalBorders)",
                    safeArrivalBorders.any { it > 0.dp },
                )
            }
            val safeArrivalBounds = safeArrivalNode.getUnclippedBoundsInRoot()
            val safeArrivalRestoreNode = composeRule.onNodeWithTag("world_safe_arrival_restore_button")
            safeArrivalRestoreNode.assertHeightIsAtLeast(48.dp)
            val safeArrivalRestoreBounds = safeArrivalRestoreNode.getUnclippedBoundsInRoot()
            assertEquals(
                "${pack.key} SafeArrivalHudBanner must preserve density.cardPadding horizontal inset",
                expectedCardPaddingDp,
                (safeArrivalBounds.right - safeArrivalRestoreBounds.right).value,
                2.5f,
            )

            // GriefGuardHudBanner (incident mode + panic mode)
            for (panicMode in listOf(false, true)) {
                griefPanicActive = panicMode
                composeRule.waitForIdle()

                val griefNode = composeRule.onNodeWithTag("world_grief_guard_banner")
                griefNode.assertIsDisplayed()
                griefNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                val griefLayout = griefNode.fetchSemanticsNode().layoutInfo
                val griefBgs = extractBackgroundColors(griefLayout)
                assertTrue(
                    "${pack.key} GriefGuardHudBanner (panic=$panicMode) must render an opaque backdrop (found=$griefBgs)",
                    griefBgs.any { it.alpha == 1f },
                )
                val griefBorders = extractBorderWidthsDp(griefLayout)
                if (expectedHasViewportBorder) {
                    assertTrue(
                        "${pack.key} GriefGuardHudBanner (panic=$panicMode) must attach a visible viewport overlay border (found=$griefBorders)",
                        griefBorders.any { it > 0.dp },
                    )
                }
                val griefBounds = griefNode.getUnclippedBoundsInRoot()
                val trailingActionTag = if (panicMode) {
                    "world_grief_guard_disable_shield_button"
                } else {
                    "world_grief_guard_dismiss_button"
                }
                val trailingActionNode = composeRule.onNodeWithTag(trailingActionTag)
                trailingActionNode.assertHeightIsAtLeast(48.dp)
                val trailingActionBounds = trailingActionNode.getUnclippedBoundsInRoot()
                assertEquals(
                    "${pack.key} GriefGuardHudBanner (panic=$panicMode) must preserve density.cardPadding horizontal inset",
                    expectedCardPaddingDp,
                    (griefBounds.right - trailingActionBounds.right).value,
                    2.5f,
                )
            }
        }
    }

    @Test
    fun griefGuardQuarantineTrayAppliesOpaqueAwarePaddingAcrossSwissRuleRailAndDefault() {
        var activePack by mutableStateOf(LayoutPacks.SWISS)
        var panicShieldActive by mutableStateOf(true)
        var expectedCardPaddingDp by mutableFloatStateOf(0f)

        val incident = sampleIncident()
        val griefState = GriefGuardState(
            incidents = listOf(incident),
            latestBannerIncident = incident,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = activePack,
            ) {
                expectedCardPaddingDp = LocalLinkpointLook.current.densityTokens.cardPadding.value
                Column(modifier = Modifier.width(360.dp)) {
                    GriefGuardQuarantineTraySheet(
                        panicShield = GriefPanicShieldState(active = panicShieldActive),
                        griefGuardState = griefState,
                        onSetPanicShieldActive = {},
                        onRestoreIncident = {},
                        onPromotePermanent = {},
                        onReportAbuse = {},
                    )
                }
            }
        }

        val packExpectations = listOf(
            Triple(LayoutPacks.SWISS, true, 2f),
            Triple(LayoutPacks.RULE_RAIL, true, 2f),
            Triple(LayoutPacks.DEFAULT, false, 12f),
        )
        for ((pack, isRulePack, expectedTransparentInset) in packExpectations) {
            activePack = pack

            // Active filled errorContainer panic card keeps density.cardPadding
            panicShieldActive = true
            composeRule.waitForIdle()
            val trayBoundsActive = composeRule.onNodeWithTag("grief_guard_quarantine_tray").getUnclippedBoundsInRoot()
            val panicSwitchActive = composeRule.onNodeWithTag("grief_guard_tray_panic_switch")
            panicSwitchActive.assertHeightIsAtLeast(48.dp)
            val panicSwitchBoundsActive = panicSwitchActive.getUnclippedBoundsInRoot()
            assertEquals(
                "${pack.key} active filled panic card must preserve density.cardPadding horizontal inset",
                expectedCardPaddingDp,
                (panicSwitchBoundsActive.left - trayBoundsActive.left).value,
                2.5f,
            )

            // Inactive panic card uses 2.dp under CardStyle.RULE and density.cardPadding in DEFAULT
            panicShieldActive = false
            composeRule.waitForIdle()
            val trayBoundsInactive = composeRule.onNodeWithTag("grief_guard_quarantine_tray").getUnclippedBoundsInRoot()
            val panicSwitchBoundsInactive = composeRule.onNodeWithTag("grief_guard_tray_panic_switch").getUnclippedBoundsInRoot()
            val expectedInactiveInset = if (isRulePack) expectedTransparentInset else expectedCardPaddingDp
            assertEquals(
                "${pack.key} inactive panic card horizontal inset mismatch",
                expectedInactiveInset,
                (panicSwitchBoundsInactive.left - trayBoundsInactive.left).value,
                2.5f,
            )

            // Incident card keeps 2.dp under CardStyle.RULE and density.cardPadding in DEFAULT
            val incidentCardBounds = composeRule.onNodeWithTag("grief_guard_incident_card_11").getUnclippedBoundsInRoot()
            val restoreBtnBounds = composeRule.onNodeWithTag("grief_guard_restore_11").getUnclippedBoundsInRoot()
            assertEquals(
                "${pack.key} incident card horizontal inset mismatch",
                expectedInactiveInset,
                (restoreBtnBounds.left - incidentCardBounds.left).value,
                2.5f,
            )
        }
    }
}
