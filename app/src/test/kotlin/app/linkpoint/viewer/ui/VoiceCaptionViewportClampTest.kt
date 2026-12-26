package app.linkpoint.viewer.ui

import android.content.SharedPreferences
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.voiceLiveCaptionsVerticalOffset
import app.linkpoint.viewer.ui.components.HingeSafeOverlayPaneMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCaptionViewportClampTest {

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
    }

    @Test
    fun portraitViewportPreservesFullDefaultTravelBounds() {
        val bounds = computeVoiceCaptionVerticalBounds(
            viewportHeightDp = 915.dp,
            topChromeClearanceDp = 64.dp,
            topBannerHeightDp = 48.dp,
            bottomChatBarHeightDp = 56.dp,
            captionHeightDp = 96.dp,
            bottomPaddingDp = 6.dp,
            interItemSpacingDp = 4.dp,
        )
        assertEquals(VOICE_CAPTION_MIN_OFFSET_DP, bounds.minOffsetDp, 0.01f)
        assertEquals(VOICE_CAPTION_MAX_OFFSET_DP, bounds.maxOffsetDp, 0.01f)
        assertTrue(bounds.minOffsetDp <= 0f)
        assertTrue(bounds.maxOffsetDp >= 0f)
    }

    @Test
    fun compactLandscapeViewportsKeepTopDetentBelowTopChromeAndBanner() {
        val topChrome = 64.dp
        val topBanner = 48.dp
        val chatBar = 56.dp
        val captionH = 96.dp
        val bottomPad = 6.dp
        val spacing = 4.dp
        val topSafeBoundary = topChrome.value + topBanner.value + HUD_SLOT_VERTICAL_GUTTER.value
        val bottomAnchor = bottomPad.value + chatBar.value + spacing.value

        for (viewportHeight in listOf(360.dp, 390.dp)) {
            val bounds = computeVoiceCaptionVerticalBounds(
                viewportHeightDp = viewportHeight,
                topChromeClearanceDp = topChrome,
                topBannerHeightDp = topBanner,
                bottomChatBarHeightDp = chatBar,
                captionHeightDp = captionH,
                bottomPaddingDp = bottomPad,
                interItemSpacingDp = spacing,
            )
            assertTrue("Expected non-inverted bounds for $viewportHeight", bounds.minOffsetDp <= bounds.maxOffsetDp)
            assertTrue("Expected upward travel clamped below -260dp on $viewportHeight", bounds.minOffsetDp > VOICE_CAPTION_MIN_OFFSET_DP)

            val defaultTopY = viewportHeight.value - bottomAnchor - captionH.value
            val maxUpwardTopY = defaultTopY + bounds.minOffsetDp
            assertTrue(
                "Caption top ($maxUpwardTopY) must remain >= top safe boundary ($topSafeBoundary) on $viewportHeight",
                maxUpwardTopY >= topSafeBoundary - 0.01f,
            )

            val detents = resolveVoiceCaptionDetentsPx(bounds.minOffsetDp, bounds.maxOffsetDp)
            assertEquals(bounds.minOffsetDp, detents[VoiceCaptionPositionDetent.TOP.ordinal], 0.01f)
            assertEquals(bounds.minOffsetDp / 2f, detents[VoiceCaptionPositionDetent.MIDDLE.ordinal], 0.01f)
            assertEquals(0f, detents[VoiceCaptionPositionDetent.DEFAULT.ordinal], 0.01f)
            assertEquals(bounds.maxOffsetDp, detents[VoiceCaptionPositionDetent.BOTTOM.ordinal], 0.01f)
        }
    }

    @Test
    fun zeroTravelViewportProducesNonInvertedBounds() {
        val bounds = computeVoiceCaptionVerticalBounds(
            viewportHeightDp = 240.dp,
            topChromeClearanceDp = 80.dp,
            topBannerHeightDp = 64.dp,
            bottomChatBarHeightDp = 56.dp,
            captionHeightDp = 110.dp,
            bottomPaddingDp = 0.dp,
            interItemSpacingDp = 0.dp,
        )
        assertEquals(0f, bounds.minOffsetDp, 0.001f)
        assertTrue(bounds.minOffsetDp <= bounds.maxOffsetDp)

        val zeroDownBounds = computeVoiceCaptionVerticalBounds(
            viewportHeightDp = 240.dp,
            topChromeClearanceDp = 80.dp,
            topBannerHeightDp = 64.dp,
            bottomChatBarHeightDp = 0.dp,
            captionHeightDp = 110.dp,
            bottomPaddingDp = 0.dp,
            interItemSpacingDp = 0.dp,
        )
        assertEquals(0f, zeroDownBounds.minOffsetDp, 0.001f)
        assertEquals(0f, zeroDownBounds.maxOffsetDp, 0.001f)

        val detents = resolveVoiceCaptionDetentsPx(zeroDownBounds.minOffsetDp, zeroDownBounds.maxOffsetDp)
        for (detent in detents) {
            assertEquals(0f, detent, 0.001f)
        }
    }

    @Test
    fun normalizedOffsetRoundTripsAcrossRotationAndSanitizesCorruptInputs() {
        val portraitMin = -260f
        val portraitMax = 24f
        val landscapeMin = -78f
        val landscapeMax = 24f

        val normalizedHalfUp = normalizeVoiceCaptionOffset(-130f, portraitMin, portraitMax)
        assertEquals(-0.5f, normalizedHalfUp, 0.0001f)

        // Rotating to compact landscape scales relative height inside the safe band.
        val landscapeOffset = denormalizeVoiceCaptionOffset(normalizedHalfUp, landscapeMin, landscapeMax)
        assertEquals(-39f, landscapeOffset, 0.01f)

        // Rotating back to portrait restores the original relative height.
        val restoredPortraitOffset = denormalizeVoiceCaptionOffset(normalizedHalfUp, portraitMin, portraitMax)
        assertEquals(-130f, restoredPortraitOffset, 0.01f)

        // Downward offset round-trip.
        val normalizedDown = normalizeVoiceCaptionOffset(12f, portraitMin, portraitMax)
        assertEquals(0.5f, normalizedDown, 0.0001f)
        assertEquals(12f, denormalizeVoiceCaptionOffset(normalizedDown, portraitMin, portraitMax), 0.01f)

        // Corrupt or out-of-range persisted values fall back to default bottom anchor (0f).
        assertEquals(0f, denormalizeVoiceCaptionOffset(Float.NaN, portraitMin, portraitMax), 0.001f)
        assertEquals(0f, denormalizeVoiceCaptionOffset(Float.POSITIVE_INFINITY, portraitMin, portraitMax), 0.001f)
        assertEquals(0f, denormalizeVoiceCaptionOffset(-2f, portraitMin, portraitMax), 0.001f)
        assertEquals(0f, denormalizeVoiceCaptionOffset(2f, portraitMin, portraitMax), 0.001f)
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
    fun postureVoiceCaptionVerticalBoundsClampUpwardTravelBeforeTabletopHinge() {
        val fullViewportHeight = 900.dp
        val topChrome = 64.dp
        val topBanner = 48.dp
        val chatBar = 56.dp
        val captionHeight = 96.dp
        val bottomPad = 6.dp
        val spacing = 6.dp

        val flatBounds = resolvePostureVoiceCaptionVerticalBounds(
            paneMetrics = null,
            viewportHeightDp = fullViewportHeight,
            topChromeClearanceDp = topChrome,
            topBannerHeightDp = topBanner,
            bottomChatBarHeightDp = chatBar,
            captionHeightDp = captionHeight,
            bottomPaddingDp = bottomPad,
            interItemSpacingDp = spacing,
        )
        assertEquals(VOICE_CAPTION_MIN_OFFSET_DP, flatBounds.minOffsetDp, 0.01f)

        // Tabletop lower pane height 300dp: upward travel must stop at the lower pane top (hinge boundary)
        val tabletopPane = HingeSafeOverlayPaneMetrics(
            safePanePx = ModalSafePanePx(
                leftPx = 0f,
                topPx = 460f,
                widthPx = 720f,
                heightPx = 300f,
                isConstrained = true,
                postureKind = DevicePostureKind.TABLETOP,
            ),
            paneWidthDp = 720.dp,
            paneHeightDp = 300.dp,
        )
        val tabletopBounds = resolvePostureVoiceCaptionVerticalBounds(
            paneMetrics = tabletopPane,
            viewportHeightDp = fullViewportHeight,
            topChromeClearanceDp = topChrome,
            topBannerHeightDp = topBanner,
            bottomChatBarHeightDp = chatBar,
            captionHeightDp = captionHeight,
            bottomPaddingDp = bottomPad,
            interItemSpacingDp = spacing,
        )
        assertTrue(
            "Tabletop upward travel must be clamped above -260dp (got ${tabletopBounds.minOffsetDp})",
            tabletopBounds.minOffsetDp > VOICE_CAPTION_MIN_OFFSET_DP,
        )
        val bottomAnchor = bottomPad.value + chatBar.value + spacing.value
        val maxUpwardTopInLowerPane = 300f - bottomAnchor - captionHeight.value + tabletopBounds.minOffsetDp
        assertTrue(
            "Caption top inside tabletop lower pane ($maxUpwardTopInLowerPane) must stay >= 0dp (below hinge)",
            maxUpwardTopInLowerPane >= -0.01f,
        )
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
