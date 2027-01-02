package app.linkpoint.viewer.ui.components

import android.view.WindowManager
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.theme.BackdropBlurController
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.EventReminderPickerDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Behavioral Robolectric Compose tests verifying that every shared modal primitive
 * ([ThemedDialog], [ThemedModalDialog], [AccessibleModalOverlayHost], [ThemedBottomSheet],
 * [ThemedAlertDialog], and [EventReminderPickerDialog]) synchronizes `isAppearanceLightStatusBars`
 * and `isAppearanceLightNavigationBars` on its dialog window with `LocalLinkpoint.current.isLight`,
 * including when OS dark mode is active, when switching palettes live, and under custom light themes.
 */
@RunWith(RobolectricTestRunner::class)
class DialogWindowSystemBarsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val lightPalette: PaletteDef = Palettes.ALL.first { it.light }
    private val darkPalette: PaletteDef = Palettes.ALL.first { !it.light }

    private fun assertLatestModalWindowBars(expectedLight: Boolean, label: String) {
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull("$label must present an Android Dialog window", dialog)
        val window = dialog!!.window
        assertNotNull("$label Dialog must have a Window", window)
        val controller = WindowCompat.getInsetsController(window!!, window.decorView)
        assertEquals(
            "$label isAppearanceLightStatusBars mismatch",
            expectedLight,
            controller.isAppearanceLightStatusBars,
        )
        assertEquals(
            "$label isAppearanceLightNavigationBars mismatch",
            expectedLight,
            controller.isAppearanceLightNavigationBars,
        )
    }

    @Test
    fun themedDialogSyncsSystemBarsAcrossLightAndDarkPalettesAndLiveSwitch() {
        var activePalette by mutableStateOf(lightPalette)

        composeRule.setContent {
            LinkpointTheme(palette = activePalette) {
                ThemedDialog(
                    title = "Script Editor",
                    onDismissRequest = {},
                    properties = DialogProperties(
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false,
                    ),
                    playTransitionSound = false,
                ) {
                    Text("Script body")
                }
            }
        }

        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "ThemedDialog (light)")

        composeRule.runOnUiThread { activePalette = darkPalette }
        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = false, label = "ThemedDialog (switched to dark)")

        composeRule.runOnUiThread { activePalette = lightPalette }
        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "ThemedDialog (switched back to light)")
    }

    @Test
    fun themedModalDialogSyncsSystemBarsInLightAndDarkPalettes() {
        var activePalette by mutableStateOf(lightPalette)

        composeRule.setContent {
            LinkpointTheme(palette = activePalette) {
                ThemedModalDialog(
                    onDismissRequest = {},
                    paneTitle = "System Bars Modal",
                    playTransitionSound = false,
                ) {
                    Text("Modal content")
                }
            }
        }

        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "ThemedModalDialog (light)")

        composeRule.runOnUiThread { activePalette = darkPalette }
        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = false, label = "ThemedModalDialog (dark)")
    }

    @Test
    fun themedModalDialogDecouplesBlurBackdropFromNativeDimming() {
        var showDialog by mutableStateOf(true)
        var dimBehind by mutableStateOf(false)
        var blurBackdrop by mutableStateOf(true)
        var capturedBlurController: BackdropBlurController? = null

        composeRule.setContent {
            LinkpointTheme(palette = darkPalette) {
                capturedBlurController = LocalBackdropBlurController.current
                if (showDialog) {
                    ThemedModalDialog(
                        onDismissRequest = { showDialog = false },
                        paneTitle = "Decoupled Blur Modal",
                        dimBehind = dimBehind,
                        blurBackdrop = blurBackdrop,
                        playTransitionSound = false,
                    ) {
                        Text("Modal content")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val window = ShadowDialog.getLatestDialog()?.window
        assertNotNull("ThemedModalDialog must present a Dialog window", window)
        assertEquals(
            "ThemedModalDialog with dimBehind = false must clear FLAG_DIM_BEHIND",
            0,
            window!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertEquals(
            "ThemedModalDialog with dimBehind = false must set dimAmount to 0f",
            0f,
            window.attributes.dimAmount,
            0.001f,
        )
        val controller = capturedBlurController
        assertNotNull("LinkpointTheme must provide LocalBackdropBlurController", controller)
        assertTrue(
            "ThemedModalDialog with blurBackdrop = true must activate backdrop blur even when dimBehind = false",
            controller!!.hasActiveOverlay,
        )

        // Turning off blurBackdrop (e.g. transparent HUD scrim) deactivates backdrop blur while keeping dim cleared.
        composeRule.runOnUiThread { blurBackdrop = false }
        composeRule.waitForIdle()
        assertEquals(
            "ThemedModalDialog must keep FLAG_DIM_BEHIND cleared when blurBackdrop = false",
            0,
            window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertEquals(
            "ThemedModalDialog must keep dimAmount at 0f when blurBackdrop = false",
            0f,
            window.attributes.dimAmount,
            0.001f,
        )
        assertFalse(
            "ThemedModalDialog with blurBackdrop = false must deactivate backdrop blur",
            controller.hasActiveOverlay,
        )

        // Re-enabling blurBackdrop reactivates backdrop blur without re-enabling native dimming.
        composeRule.runOnUiThread { blurBackdrop = true }
        composeRule.waitForIdle()
        assertEquals(
            "ThemedModalDialog must keep FLAG_DIM_BEHIND cleared when blurBackdrop re-enables",
            0,
            window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertTrue(
            "Re-enabling blurBackdrop must reactivate backdrop blur",
            controller.hasActiveOverlay,
        )

        // Dynamic resize from tablet (dimBehind = false) to phone (dimBehind = true) restores native dimming.
        composeRule.runOnUiThread { dimBehind = true }
        composeRule.waitForIdle()
        assertTrue(
            "Transitioning dimBehind from false to true must restore FLAG_DIM_BEHIND",
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
        assertTrue(
            "Transitioning dimBehind from false to true must restore positive dimAmount",
            window.attributes.dimAmount > 0f,
        )
        assertTrue(
            "Backdrop blur must remain active when dimBehind transitions to true",
            controller.hasActiveOverlay,
        )

        // Resizing back to tablet (dimBehind = false) clears native dimming again while keeping blur active.
        composeRule.runOnUiThread { dimBehind = false }
        composeRule.waitForIdle()
        assertEquals(
            "Transitioning dimBehind back to false must clear FLAG_DIM_BEHIND",
            0,
            window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertEquals(
            "Transitioning dimBehind back to false must reset dimAmount to 0f",
            0f,
            window.attributes.dimAmount,
            0.001f,
        )
        assertTrue(
            "Backdrop blur must remain active after dimBehind transitions back to false",
            controller.hasActiveOverlay,
        )

        // Dismissing releases backdrop blur.
        composeRule.runOnUiThread { showDialog = false }
        composeRule.waitForIdle()
        assertFalse(
            "Dismissing ThemedModalDialog must release backdrop blur",
            controller.hasActiveOverlay,
        )
    }

    @Test
    fun themedModalDialogDefaultsBlurBackdropToDimBehind() {
        var dimBehind by mutableStateOf(true)
        var capturedBlurController: BackdropBlurController? = null

        composeRule.setContent {
            LinkpointTheme(palette = darkPalette) {
                capturedBlurController = LocalBackdropBlurController.current
                ThemedModalDialog(
                    onDismissRequest = {},
                    paneTitle = "Default Blur Modal",
                    dimBehind = dimBehind,
                    playTransitionSound = false,
                ) {
                    Text("Modal content")
                }
            }
        }

        composeRule.waitForIdle()
        val window = ShadowDialog.getLatestDialog()?.window
        assertNotNull("ThemedModalDialog must present a Dialog window", window)
        val controller = capturedBlurController
        assertNotNull("LinkpointTheme must provide LocalBackdropBlurController", controller)
        assertTrue(
            "Default ThemedModalDialog (dimBehind = true) must keep FLAG_DIM_BEHIND enabled",
            (window!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
        )
        assertTrue(
            "Default ThemedModalDialog (dimBehind = true) must default blurBackdrop to true",
            controller!!.hasActiveOverlay,
        )

        composeRule.runOnUiThread { dimBehind = false }
        composeRule.waitForIdle()
        assertEquals(
            "ThemedModalDialog with dimBehind = false must clear FLAG_DIM_BEHIND",
            0,
            window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertEquals(
            "ThemedModalDialog with dimBehind = false must set dimAmount to 0f",
            0f,
            window.attributes.dimAmount,
            0.001f,
        )
        assertFalse(
            "ThemedModalDialog with dimBehind = false and omitted blurBackdrop must default blurBackdrop to false",
            controller.hasActiveOverlay,
        )
    }

    @Test
    fun accessibleModalOverlayHostSyncsSystemBarsInLightAndDarkPalettes() {
        var activePalette by mutableStateOf(lightPalette)

        composeRule.setContent {
            LinkpointTheme(palette = activePalette) {
                AccessibleModalOverlayHost(
                    paneTitle = "Places Drawer",
                    onDismiss = {},
                    playTransitionSound = false,
                ) { _, _ ->
                    Text("Overlay content")
                }
            }
        }

        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "AccessibleModalOverlayHost (light)")

        composeRule.runOnUiThread { activePalette = darkPalette }
        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = false, label = "AccessibleModalOverlayHost (dark)")
    }

    @Test
    fun accessibleModalOverlayHostClearsNativeDimProvidesModalWindowAndTracksBackdropBlur() {
        var showOverlay by mutableStateOf(true)
        var scrimColor by mutableStateOf(Color.Black.copy(alpha = 0.55f))
        var capturedInsideModalWindow: Boolean? = null
        var capturedBlurController: BackdropBlurController? = null

        composeRule.setContent {
            LinkpointTheme(palette = darkPalette) {
                capturedBlurController = LocalBackdropBlurController.current
                if (showOverlay) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Places Drawer",
                        onDismiss = { showOverlay = false },
                        scrimColor = scrimColor,
                        playTransitionSound = false,
                    ) { _, _ ->
                        capturedInsideModalWindow = LocalInsideModalWindow.current
                        Text("Overlay content")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val scrimmedWindow = ShadowDialog.getLatestDialog()?.window
        assertNotNull("Scrimmed AccessibleModalOverlayHost must present a Dialog window", scrimmedWindow)
        assertEquals(
            "AccessibleModalOverlayHost must clear FLAG_DIM_BEHIND on scrimmed overlays",
            0,
            scrimmedWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertEquals(
            "AccessibleModalOverlayHost must set dimAmount to 0f on scrimmed overlays",
            0f,
            scrimmedWindow.attributes.dimAmount,
            0.001f,
        )
        assertEquals(
            "AccessibleModalOverlayHost must provide LocalInsideModalWindow = true",
            true,
            capturedInsideModalWindow,
        )
        val controller = capturedBlurController
        assertNotNull("LinkpointTheme must provide LocalBackdropBlurController", controller)
        assertTrue(
            "Scrimmed AccessibleModalOverlayHost must activate backdrop blur",
            controller!!.hasActiveOverlay,
        )

        // Switching to Color.Transparent (e.g. SoundRadarQuickMutePopover or predictive-back fade to 0f)
        // must deactivate backdrop blur while keeping native dialog dim cleared.
        composeRule.runOnUiThread { scrimColor = Color.Transparent }
        composeRule.waitForIdle()
        val transparentWindow = ShadowDialog.getLatestDialog()?.window
        assertNotNull("Transparent AccessibleModalOverlayHost must keep its Dialog window", transparentWindow)
        assertEquals(
            "AccessibleModalOverlayHost must clear FLAG_DIM_BEHIND on transparent overlays",
            0,
            transparentWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertEquals(
            "AccessibleModalOverlayHost must set dimAmount to 0f on transparent overlays",
            0f,
            transparentWindow.attributes.dimAmount,
            0.001f,
        )
        assertFalse(
            "Transparent AccessibleModalOverlayHost must not activate backdrop blur",
            controller.hasActiveOverlay,
        )

        // Re-scrimming reactivates backdrop blur and dismissing releases it.
        composeRule.runOnUiThread { scrimColor = Color.Black.copy(alpha = 0.55f) }
        composeRule.waitForIdle()
        assertTrue(
            "Re-scrimmed AccessibleModalOverlayHost must reactivate backdrop blur",
            controller.hasActiveOverlay,
        )

        composeRule.runOnUiThread { showOverlay = false }
        composeRule.waitForIdle()
        assertFalse(
            "Dismissing AccessibleModalOverlayHost must release backdrop blur",
            controller.hasActiveOverlay,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetSyncsSystemBarsInLightAndDarkPalettes() {
        var activePalette by mutableStateOf(lightPalette)

        composeRule.setContent {
            LinkpointTheme(palette = activePalette) {
                ThemedBottomSheet(
                    title = "Appearance",
                    onDismissRequest = {},
                    playTransitionSound = false,
                ) {
                    Text("Sheet body")
                }
            }
        }

        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "ThemedBottomSheet (light)")

        composeRule.runOnUiThread { activePalette = darkPalette }
        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = false, label = "ThemedBottomSheet (dark)")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun themedBottomSheetAdaptiveDialogHostDecouplesBlurBackdropFromNativeDimming() {
        var archetype by mutableStateOf(AdaptiveSheetArchetype.CONTENT_READER)
        var showSheet by mutableStateOf(true)
        var capturedBlurController: BackdropBlurController? = null

        composeRule.setContent {
            LinkpointTheme(palette = darkPalette) {
                capturedBlurController = LocalBackdropBlurController.current
                if (showSheet) {
                    ThemedBottomSheet(
                        title = "Adaptive Sheet",
                        onDismissRequest = { showSheet = false },
                        archetype = archetype,
                        playTransitionSound = false,
                    ) {
                        Text("Adaptive sheet body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val scrimmedWindow = ShadowDialog.getLatestDialog()?.window
        assertNotNull("Adaptive ThemedBottomSheet must present an Android Dialog window", scrimmedWindow)
        assertEquals(
            "Adaptive ThemedBottomSheet must clear FLAG_DIM_BEHIND when painting its own Compose scrim",
            0,
            scrimmedWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertEquals(
            "Adaptive ThemedBottomSheet must set dimAmount to 0f",
            0f,
            scrimmedWindow.attributes.dimAmount,
            0.001f,
        )
        val controller = capturedBlurController
        assertNotNull("LinkpointTheme must provide LocalBackdropBlurController", controller)
        assertTrue(
            "Scrimmed adaptive ThemedBottomSheet must activate backdrop blur",
            controller!!.hasActiveOverlay,
        )

        composeRule.runOnUiThread { archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER }
        composeRule.waitForIdle()
        val transparentWindow = ShadowDialog.getLatestDialog()?.window
        assertNotNull("Transparent adaptive ThemedBottomSheet must keep its Dialog window", transparentWindow)
        assertEquals(
            "Transparent adaptive ThemedBottomSheet must keep FLAG_DIM_BEHIND cleared",
            0,
            transparentWindow!!.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        )
        assertFalse(
            "Transparent WORLD_HUD_DRAWER ThemedBottomSheet must not activate backdrop blur",
            controller.hasActiveOverlay,
        )

        composeRule.runOnUiThread { showSheet = false }
        composeRule.waitForIdle()
        assertFalse(
            "Dismissing adaptive ThemedBottomSheet must leave backdrop blur inactive",
            controller.hasActiveOverlay,
        )
    }

    @Test
    fun themedAlertDialogSyncsSystemBarsInLightAndDarkPalettes() {
        var activePalette by mutableStateOf(lightPalette)

        composeRule.setContent {
            LinkpointTheme(palette = activePalette) {
                ThemedAlertDialog(
                    onDismissRequest = {},
                    title = { Text("Confirm") },
                    text = { Text("Proceed with action?") },
                    confirmButton = {
                        ThemedButton(onClick = {}) {
                            Text("OK")
                        }
                    },
                    playTransitionSound = false,
                )
            }
        }

        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "ThemedAlertDialog (light)")

        composeRule.runOnUiThread { activePalette = darkPalette }
        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = false, label = "ThemedAlertDialog (dark)")
    }

    @Test
    fun eventReminderPickerDialogSyncsSystemBarsInLightAndDarkPalettes() {
        var activePalette by mutableStateOf(lightPalette)
        val draft = CalendarEventDraft(
            id = "evt-1",
            title = "Live Music Night",
            description = "Community concert",
            startTimeUtcMs = 1_800_000_000_000L,
            endTimeUtcMs = 1_800_003_600_000L,
            regionName = "Sandbox",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Sandbox/128/128/25",
            webSlurl = "https://maps.secondlife.com/secondlife/Sandbox/128/128/25",
        )

        composeRule.setContent {
            LinkpointTheme(palette = activePalette) {
                EventReminderPickerDialog(
                    draft = draft,
                    existingReminder = null,
                    onSelectLeadTime = {},
                    onCancelReminder = {},
                    onDismiss = {},
                    hasNotificationPermission = true,
                )
            }
        }

        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "EventReminderPickerDialog (light)")

        composeRule.runOnUiThread { activePalette = darkPalette }
        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = false, label = "EventReminderPickerDialog (dark)")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "+night")
    fun themedBottomSheetFollowsLightPaletteEvenWhenOsDarkModeIsActive() {
        composeRule.setContent {
            LinkpointTheme(palette = lightPalette) {
                ThemedBottomSheet(
                    title = "Theme Studio",
                    onDismissRequest = {},
                    playTransitionSound = false,
                ) {
                    Text("Light sheet under OS dark mode")
                }
            }
        }

        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "ThemedBottomSheet (light palette + OS night)")
    }

    @Test
    @Config(qualifiers = "+night")
    fun customLightThemeOverDarkBasePaletteSyncsLightBarsOnModalDialog() {
        val customLightTheme = CustomTheme(
            active = true,
            name = "Daylight Custom",
            colors = mapOf(
                "bg" to "#FAFAFA",
                "surf" to "#FFFFFF",
                "ink" to "#111111",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = darkPalette,
                customTheme = customLightTheme,
            ) {
                ThemedDialog(
                    title = "Custom Theme Preview",
                    onDismissRequest = {},
                    playTransitionSound = false,
                ) {
                    Text("Custom light theme dialog")
                }
            }
        }

        composeRule.waitForIdle()
        assertLatestModalWindowBars(expectedLight = true, label = "ThemedDialog (custom light theme + OS night)")
    }
}
