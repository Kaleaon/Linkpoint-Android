package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.HudTapMacroCodec
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class HudLoupeAndMacrosComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hudTapMacroCodecRoundTripsAndIgnoresMalformedJson() {
        val attachUuid = UUID.randomUUID()
        val objUuid = UUID.randomUUID()
        val childUuid = UUID.randomUUID()
        val macros = listOf(
            HudTapMacro(
                id = "m-attach",
                label = "AO Sit",
                hudKey = HudStableKey.AttachItem(attachUuid),
                hudLabel = "AO HUD",
                childFullId = childUuid,
                childName = "SitBtn",
                relativePosition = Vec3(0.1f, 0.2f, -0.05f),
                relativeRotation = Quat(0f, 0f, 0f, 1f),
                faceIndex = 3,
                hitPosition = Vec3(0.1f, 0.2f, 0f),
                uv = Vec3(0.25f, 0.75f, 0f),
                st = Vec3(0.25f, 0.75f, 0f),
                normal = Vec3(0f, 0f, 1f),
                binormal = Vec3(1f, 0f, 0f),
            ),
            HudTapMacro(
                id = "m-obj",
                label = "Alpha Feet",
                hudKey = HudStableKey.ObjectUuid(objUuid),
                hudLabel = "Body HUD",
            ),
        )

        val encoded = HudTapMacroCodec.encode(macros)
        val decoded = HudTapMacroCodec.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals("m-attach", decoded[0].id)
        assertEquals("AO Sit", decoded[0].label)
        assertEquals(HudStableKey.AttachItem(attachUuid), decoded[0].hudKey)
        assertEquals(childUuid, decoded[0].childFullId)
        assertEquals(3, decoded[0].faceIndex)
        assertEquals(HudStableKey.ObjectUuid(objUuid), decoded[1].hudKey)

        assertTrue(HudTapMacroCodec.decode("not-json").isEmpty())
        assertTrue(HudTapMacroCodec.decode("").isEmpty())
    }

    @Test
    fun prefsIsolatesHudTapMacrosPerAvatarAndGridScope() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(ctx)
        val avatarA = UUID.randomUUID()
        val avatarB = UUID.randomUUID()
        val macroA = HudTapMacro(
            id = "m-a",
            label = "Smile",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "Face HUD",
        )
        val macroB = HudTapMacro(
            id = "m-b",
            label = "Dance",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "Dance HUD",
        )

        prefs.saveHudTapMacros(avatarA, listOf(macroA), "secondlife")
        prefs.saveHudTapMacros(avatarB, listOf(macroB), "secondlife")
        prefs.saveHudTapMacros(avatarA, emptyList(), "osgrid")

        assertEquals(listOf("m-a"), prefs.loadHudTapMacros(avatarA, "secondlife").map { it.id })
        assertEquals(listOf("m-b"), prefs.loadHudTapMacros(avatarB, "secondlife").map { it.id })
        assertTrue(prefs.loadHudTapMacros(avatarA, "osgrid").isEmpty())
    }

    @Test
    fun computeHudLoupeCenterOffsetsAboveFingerAndFlipsNearTopEdge() {
        // Middle of viewport: loupe sits directly above finger.
        val (midX, midY) = computeHudLoupeCenterPx(
            fingerX = 500f,
            fingerY = 800f,
            viewportWidthPx = 1080f,
            viewportHeightPx = 1920f,
            loupeRadiusPx = 144f,
            offsetAboveFingerPx = 220f,
            edgeMarginPx = 24f,
            pillClearancePx = 112f,
        )
        assertEquals(500f, midX, 0.5f)
        assertEquals(580f, midY, 0.5f)

        // Near top edge: flips below finger so loupe stays inside viewport.
        val (_, topY) = computeHudLoupeCenterPx(
            fingerX = 500f,
            fingerY = 60f,
            viewportWidthPx = 1080f,
            viewportHeightPx = 1920f,
            loupeRadiusPx = 144f,
            offsetAboveFingerPx = 220f,
            edgeMarginPx = 24f,
            pillClearancePx = 112f,
        )
        assertTrue("Loupe near top edge must flip below finger", topY > 60f)
    }

    @Test
    fun hudPrecisionLoupeOverlayDisplaysReticleAndTogglesPinMacro() {
        var pinToggled = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HudPrecisionLoupeOverlay(
                    snapshotBitmap = null,
                    reticleX = 240f,
                    reticleY = 480f,
                    pinOnRelease = false,
                    onTogglePinOnRelease = { pinToggled++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_loupe_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_loupe_zoom_badge").assertIsDisplayed()
        composeRule.onNodeWithText("4x").assertIsDisplayed()
        composeRule.onNodeWithText("Release to Tap").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_loupe_pin_macro_btn").performClick()
        assertEquals(1, pinToggled)
    }

    @Test
    fun hudMacroStripOverlayTriggersMacrosAndControls() {
        val triggered = mutableListOf<String>()
        var recordToggled = 0
        var collapsed = 0
        val macros = listOf(
            HudTapMacro(
                id = "m1",
                label = "AO Sit",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "AO HUD",
            ),
            HudTapMacro(
                id = "m2",
                label = "Alpha: Feet",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "Body HUD",
            ),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                HudMacroStripOverlay(
                    macros = macros,
                    canShowHuds = true,
                    recordModeEnabled = false,
                    onTriggerMacro = { triggered += it.id },
                    onToggleRecordMode = { recordToggled++ },
                    onCollapse = { collapsed++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_macro_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_macro_chip_m1").performClick()
        composeRule.onNodeWithTag("world_hud_macro_chip_m2").performClick()
        composeRule.onNodeWithTag("world_hud_macro_strip_add").performClick()
        composeRule.onNodeWithTag("world_hud_macro_strip_collapse").performClick()

        assertEquals(listOf("m1", "m2"), triggered)
        assertEquals(1, recordToggled)
        assertEquals(1, collapsed)
    }

    @Test
    fun wornHudPanelExposesLoupeToggleAndMacroManagementActions() {
        var loupeToggled = 0
        var recordToggled = 0
        val triggered = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        val macro = HudTapMacro(
            id = "m1",
            label = "Smile",
            hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
            hudLabel = "Face HUD",
        )
        val worn = listOf(
            HudOption(
                localId = 100L,
                label = "Face HUD",
                pointId = 31,
                pointName = "HUD Center",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornHudPanel(
                    wornHuds = worn,
                    visibleHudIds = listOf(100L),
                    detachedHuds = emptyList(),
                    viewportHeightPx = 1920,
                    hudScaleFor = { 1f },
                    canReattach = { false },
                    hasSharedMedia = { false },
                    statusMessage = null,
                    statusIsError = false,
                    onShowAll = {},
                    onHideAll = {},
                    onOpenScaleAndPadding = {},
                    onToggleHudVisibility = {},
                    onOpenHudMedia = {},
                    onAdjustHud = {},
                    onDetachHud = {},
                    onReattachHud = {},
                    onClose = {},
                    loupeModeEnabled = false,
                    onToggleLoupeMode = { loupeToggled++ },
                    macroRecordModeEnabled = false,
                    onToggleMacroRecordMode = { recordToggled++ },
                    hudTapMacros = listOf(macro),
                    onTriggerMacro = { triggered += it.id },
                    onDeleteMacro = { deleted += it },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_loupe_toggle").performClick()
        composeRule.onNodeWithTag("world_hud_macro_record_toggle").performClick()
        composeRule.onNodeWithTag("world_hud_panel_macro_trigger_m1").performClick()
        composeRule.onNodeWithTag("world_hud_panel_macro_delete_m1").performClick()

        assertEquals(1, loupeToggled)
        assertEquals(1, recordToggled)
        assertEquals(listOf("m1"), triggered)
        assertEquals(listOf("m1"), deleted)
        assertFalse(deleted.isEmpty())
    }
}
