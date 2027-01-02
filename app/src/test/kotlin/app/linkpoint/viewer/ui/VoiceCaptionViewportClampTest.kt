package app.linkpoint.viewer.ui

import android.content.SharedPreferences
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.voiceLiveCaptionsVerticalOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCaptionViewportClampTest {

    @Test
    fun promotedCaptionDefaultLaneClearsMeasuredChatAndIgnoresStaleHiddenMeasurements() {
        assertEquals(74.dp, computePromotedVoiceCaptionBottomPadding(true, 56.dp, 0.dp, 0.dp, 6.dp))
        assertEquals(114.dp, computePromotedVoiceCaptionBottomPadding(true, 56.dp, 96.dp, 70.dp, 6.dp))
        assertEquals(198.dp, computePromotedVoiceCaptionBottomPadding(true, 56.dp, 96.dp, 180.dp, 6.dp))
        assertEquals(18.dp, computePromotedVoiceCaptionBottomPadding(false, 56.dp, 96.dp, 180.dp, 6.dp))
    }

    @Test
    fun liveCaptionsVisibilityGatesOnZenCamControls2dEditAndDockedTools() {
        assertTrue(
            shouldShowLiveCaptionsOverlay(
                supported = true,
                enabled = true,
                voiceConnected = true,
                hasTranscript = false,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = false,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
            ),
        )
        assertTrue(
            shouldShowLiveCaptionsOverlay(
                supported = true,
                enabled = true,
                voiceConnected = false,
                hasTranscript = true,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = false,
                activeToolPresentationMode = WorldToolPresentationMode.MODAL_SHEET,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsOverlay(
                supported = true,
                enabled = true,
                voiceConnected = true,
                hasTranscript = true,
                zenMode = true,
                camControlsExpanded = false,
                hud2dEditLayoutMode = false,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsOverlay(
                supported = true,
                enabled = true,
                voiceConnected = true,
                hasTranscript = true,
                zenMode = false,
                camControlsExpanded = true,
                hud2dEditLayoutMode = false,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
            ),
        )
        assertTrue(
            shouldShowLiveCaptionsOverlay(
                supported = true,
                enabled = true,
                voiceConnected = true,
                hasTranscript = true,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsOverlay(
                supported = true,
                enabled = true,
                voiceConnected = true,
                hasTranscript = true,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = false,
                activeToolPresentationMode = WorldToolPresentationMode.DOCKED_VIEWPORT,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsOverlay(
                supported = true,
                enabled = true,
                voiceConnected = true,
                hasTranscript = true,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = false,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                allowVoiceCaptions = false,
            ),
        )
    }

    @Test
    fun effectiveBottomClearanceAccountsForHeightAndVerticalOffsetWithoutPhantomSpace() {
        // Hidden caption card -> 0 clearance.
        assertEquals(0, computeEffectiveLiveCaptionBottomClearancePx(captionHeightPx = 0, offsetYPx = 0))
        assertEquals(0, computeEffectiveLiveCaptionBottomClearancePx(captionHeightPx = 0, offsetYPx = -120))

        // Visible at default bottom anchor -> full height.
        assertEquals(96, computeEffectiveLiveCaptionBottomClearancePx(captionHeightPx = 96, offsetYPx = 0))

        // Partially moved upward -> reduced bottom occupation.
        assertEquals(48, computeEffectiveLiveCaptionBottomClearancePx(captionHeightPx = 96, offsetYPx = -48))

        // Moved upward past card height -> 0 bottom occupation (no phantom space).
        assertEquals(0, computeEffectiveLiveCaptionBottomClearancePx(captionHeightPx = 96, offsetYPx = -130))
        assertEquals(0, computeEffectiveLiveCaptionBottomClearancePx(captionHeightPx = 96, offsetYPx = -260))

        // Moved slightly downward -> reduced height above chat bar.
        assertEquals(72, computeEffectiveLiveCaptionBottomClearancePx(captionHeightPx = 96, offsetYPx = 24))

        // Verify computeMeasuredBottomHudHeight drops caption space when moved upward.
        val atDefault = computeMeasuredBottomHudHeight(
            liveCaptionHeightDp = computeEffectiveLiveCaptionBottomClearancePx(96, 0).dp,
            chatInputBarHeightDp = 56.dp,
            extraBottomPadding = 0.dp,
        )
        val movedUp = computeMeasuredBottomHudHeight(
            liveCaptionHeightDp = computeEffectiveLiveCaptionBottomClearancePx(96, -130).dp,
            chatInputBarHeightDp = 56.dp,
            extraBottomPadding = 0.dp,
        )
        val chatBarOnly = computeMeasuredBottomHudHeight(
            liveCaptionHeightDp = 0.dp,
            chatInputBarHeightDp = 56.dp,
            extraBottomPadding = 0.dp,
        )
        assertTrue(atDefault > chatBarOnly)
        assertEquals(chatBarOnly, movedUp)
    }

    @Test
    fun prefsKeyRegistryAndSanitizedPersistenceRoundTripVerticalOffset() {
        val resolved = PrefsKeyRegistry.resolve("voice_live_captions_vertical_offset")
        assertNotNull(resolved)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, resolved?.category)
        assertEquals(PrefValueType.FLOAT, resolved?.valueType)

        val backing = LinkedHashMap<String, Any?>()
        val sp = object : SharedPreferences {
            override fun getAll(): MutableMap<String, *> = LinkedHashMap(backing)
            override fun getString(key: String?, defValue: String?): String? = (backing[key] as? String) ?: defValue

            @Suppress("UNCHECKED_CAST")
            override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (backing[key] as? Set<String>)?.toMutableSet() ?: defValues
            override fun getInt(key: String?, defValue: Int): Int = (backing[key] as? Int) ?: defValue
            override fun getLong(key: String?, defValue: Long): Long = (backing[key] as? Long) ?: defValue
            override fun getFloat(key: String?, defValue: Float): Float {
                if (!backing.containsKey(key)) return defValue
                return backing[key] as? Float ?: throw ClassCastException("Expected Float")
            }
            override fun getBoolean(key: String?, defValue: Boolean): Boolean = (backing[key] as? Boolean) ?: defValue
            override fun contains(key: String?): Boolean = backing.containsKey(key)
            override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
                private val staged = LinkedHashMap<String, Any?>()
                private val removals = HashSet<String>()
                override fun putString(key: String, value: String?) = apply { if (value == null) removals += key else staged[key] = value }
                override fun putStringSet(key: String, values: MutableSet<String>?) = apply { if (values == null) removals += key else staged[key] = values.toSet() }
                override fun putInt(key: String, value: Int) = apply { staged[key] = value }
                override fun putLong(key: String, value: Long) = apply { staged[key] = value }
                override fun putFloat(key: String, value: Float) = apply { staged[key] = value }
                override fun putBoolean(key: String, value: Boolean) = apply { staged[key] = value }
                override fun remove(key: String) = apply {
                    staged.remove(key)
                    removals += key
                }
                override fun clear() = apply {
                    backing.clear()
                    staged.clear()
                    removals.clear()
                }
                override fun commit(): Boolean {
                    apply()
                    return true
                }
                override fun apply() {
                    for (k in removals) backing.remove(k)
                    backing.putAll(staged)
                }
            }
            override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
            override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        }
        val prefs = Prefs(sp)
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        prefs.voiceLiveCaptionsVerticalOffset = -0.75f
        assertEquals(-0.75f, Prefs(sp).voiceLiveCaptionsVerticalOffset, 0.0001f)

        backing["voice_live_captions_vertical_offset"] = Float.NaN
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        backing["voice_live_captions_vertical_offset"] = 3.5f
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)

        backing["voice_live_captions_vertical_offset"] = "corrupt"
        assertEquals(0f, prefs.voiceLiveCaptionsVerticalOffset, 0.0001f)
    }

    @Test
    fun liveCaptionsPlaceholderRespectsSupportZenOneHandedCamControlsAndDockedTools() {
        assertTrue(
            shouldShowLiveCaptionsPlaceholder(
                supported = true,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                isOneHandedActive = false,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsPlaceholder(
                supported = true,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = false,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                isOneHandedActive = false,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsPlaceholder(
                supported = false,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                isOneHandedActive = false,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsPlaceholder(
                supported = true,
                zenMode = true,
                camControlsExpanded = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                isOneHandedActive = false,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsPlaceholder(
                supported = true,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                isOneHandedActive = true,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsPlaceholder(
                supported = true,
                zenMode = false,
                camControlsExpanded = true,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                isOneHandedActive = false,
            ),
        )
        assertFalse(
            shouldShowLiveCaptionsPlaceholder(
                supported = true,
                zenMode = false,
                camControlsExpanded = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.DOCKED_VIEWPORT,
                isOneHandedActive = false,
            ),
        )
    }
}
