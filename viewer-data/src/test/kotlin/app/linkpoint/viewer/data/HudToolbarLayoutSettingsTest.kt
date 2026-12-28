package app.linkpoint.viewer.data

import android.content.Context
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class HudToolbarLayoutSettingsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `json round trip preserves docks order and display modes`() {
        val custom = HudToolbarLayoutSettings(
            bottomButtons = listOf(
                HudToolbarActionIds.CORE_CAM,
                HudToolbarActionIds.CORE_FLY,
                HudToolbarActionIds.TOOL_PHOTOTOOLS,
                HudToolbarActionIds.TOOL_AO,
            ),
            leftButtons = listOf(
                HudToolbarActionIds.SHORTCUT_INVENTORY,
                HudToolbarActionIds.SHORTCUT_WORLD_MAP,
            ),
            rightButtons = listOf(
                HudToolbarActionIds.TOOL_PHOTOTOOLS,
                HudToolbarActionIds.TOOL_EEP,
                HudToolbarActionIds.TOOL_POSER,
                HudToolbarActionIds.SHORTCUT_SNAPSHOT,
            ),
            bottomDisplayMode = HudToolbarDisplayMode.ICONS_AND_LABELS,
            leftDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            rightDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
        )

        val encoded = custom.encodeJson()
        val decoded = HudToolbarLayoutSettings.decodeJson(encoded)

        assertEquals(custom.normalized(), decoded)
        assertFalse(decoded.isDefault)
    }

    @Test
    fun `normalization drops unknown ids deduplicates and clamps capacity`() {
        val raw = HudToolbarLayoutSettings(
            bottomButtons = listOf(
                "  CORE_CAM ",
                "unknown_evil_callback",
                HudToolbarActionIds.CORE_CAM,
                HudToolbarActionIds.CORE_FLY,
                HudToolbarActionIds.CORE_SIT,
                HudToolbarActionIds.CORE_POSTURE,
                HudToolbarActionIds.CORE_WORN_HUDS,
                HudToolbarActionIds.TOOL_PHOTOTOOLS,
                HudToolbarActionIds.TOOL_EEP,
                HudToolbarActionIds.TOOL_POSER,
                HudToolbarActionIds.TOOL_PLACES,
                HudToolbarActionIds.TOOL_OUTFITS,
                HudToolbarActionIds.TOOL_AO,
                HudToolbarActionIds.TOOL_GESTURES,
            ),
            leftButtons = HudToolbarActionIds.ALL_ORDERED,
            rightButtons = listOf("not_allowed", HudToolbarActionIds.SHORTCUT_SNAPSHOT, HudToolbarActionIds.SHORTCUT_SNAPSHOT),
        )

        val normalized = raw.normalized()

        assertEquals(HudToolbarLayoutSettings.MAX_BOTTOM_BUTTONS, normalized.bottomButtons.size)
        assertEquals(HudToolbarActionIds.CORE_CAM, normalized.bottomButtons.first())
        assertFalse("unknown_evil_callback" in normalized.bottomButtons)
        assertEquals(normalized.bottomButtons.distinct(), normalized.bottomButtons)

        assertEquals(HudToolbarLayoutSettings.MAX_SIDE_DOCK_BUTTONS, normalized.leftButtons.size)
        assertEquals(listOf(HudToolbarActionIds.SHORTCUT_SNAPSHOT), normalized.rightButtons)
    }

    @Test
    fun `corrupt blank or unsupported version json recovers safely to defaults`() {
        assertEquals(HudToolbarLayoutSettings.DEFAULT, HudToolbarLayoutSettings.decodeJson(null))
        assertEquals(HudToolbarLayoutSettings.DEFAULT, HudToolbarLayoutSettings.decodeJson(""))
        assertEquals(HudToolbarLayoutSettings.DEFAULT, HudToolbarLayoutSettings.decodeJson("{not-json"))
        assertEquals(HudToolbarLayoutSettings.DEFAULT, HudToolbarLayoutSettings.decodeJson("[]"))
        assertEquals(
            HudToolbarLayoutSettings.DEFAULT,
            HudToolbarLayoutSettings.decodeJson("""{"version": 0, "bottom": ["core_cam"]}"""),
        )
    }

    @Test
    fun `dock mutations add remove reorder and switch display modes`() {
        var settings = HudToolbarLayoutSettings.DEFAULT
            .addButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_PHOTOTOOLS)
            .addButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_EEP)
            .addButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_SNAPSHOT)
            .addButton(HudToolbarDockEdge.RIGHT, "invalid_action")

        assertEquals(
            listOf(
                HudToolbarActionIds.TOOL_PHOTOTOOLS,
                HudToolbarActionIds.TOOL_EEP,
                HudToolbarActionIds.SHORTCUT_SNAPSHOT,
            ),
            settings.rightButtons,
        )

        settings = settings.moveButtonUp(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.SHORTCUT_SNAPSHOT)
        assertEquals(
            listOf(
                HudToolbarActionIds.TOOL_PHOTOTOOLS,
                HudToolbarActionIds.SHORTCUT_SNAPSHOT,
                HudToolbarActionIds.TOOL_EEP,
            ),
            settings.rightButtons,
        )

        settings = settings.moveButtonDown(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_PHOTOTOOLS)
        assertEquals(
            listOf(
                HudToolbarActionIds.SHORTCUT_SNAPSHOT,
                HudToolbarActionIds.TOOL_PHOTOTOOLS,
                HudToolbarActionIds.TOOL_EEP,
            ),
            settings.rightButtons,
        )

        settings = settings
            .removeButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_PHOTOTOOLS)
            .withDisplayMode(HudToolbarDockEdge.RIGHT, HudToolbarDisplayMode.ICONS_ONLY)

        assertEquals(
            listOf(HudToolbarActionIds.SHORTCUT_SNAPSHOT, HudToolbarActionIds.TOOL_EEP),
            settings.rightButtons,
        )
        assertEquals(HudToolbarDisplayMode.ICONS_ONLY, settings.displayModeFor(HudToolbarDockEdge.RIGHT))
    }

    @Test
    fun `prefs persistence and key registry round trip and clear on default reset`() {
        assertFalse(PrefsKeyRegistry.isExcludedKey(KEY_HUD_TOOLBAR_LAYOUT))
        val spec = PrefsKeyRegistry.resolve(KEY_HUD_TOOLBAR_LAYOUT)
        assertNotNull("KEY_HUD_TOOLBAR_LAYOUT must be registered in PrefsKeyRegistry", spec)
        assertEquals(SettingsCategory.APPEARANCE_UI, spec?.category)

        val ctx = RuntimeEnvironment.getApplication()
        val sp = ctx.getSharedPreferences("hud_toolbar_layout_test", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp)

        assertEquals(HudToolbarLayoutSettings.DEFAULT, prefs.hudToolbarLayoutSettings)

        val custom = HudToolbarLayoutSettings.DEFAULT
            .addButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_PHOTOTOOLS)
            .withDisplayMode(HudToolbarDockEdge.RIGHT, HudToolbarDisplayMode.ICONS_ONLY)
        prefs.hudToolbarLayoutSettings = custom

        assertTrue(sp.contains(KEY_HUD_TOOLBAR_LAYOUT))
        assertEquals(custom, Prefs(sp).hudToolbarLayoutSettings)

        prefs.hudToolbarLayoutSettings = HudToolbarLayoutSettings.DEFAULT
        assertFalse(sp.contains(KEY_HUD_TOOLBAR_LAYOUT))
        assertEquals(HudToolbarLayoutSettings.DEFAULT, Prefs(sp).hudToolbarLayoutSettings)
    }
}
