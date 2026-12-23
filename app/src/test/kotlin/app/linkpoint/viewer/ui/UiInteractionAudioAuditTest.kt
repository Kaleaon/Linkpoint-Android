package app.linkpoint.viewer.ui

import app.linkpoint.core.UiInteractionAudioScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Zero-raw static audit guardrail ensuring every interactive control in
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/` routes through `Modifier.audioClickable`,
 * `Modifier.audioCombinedClickable`, `Modifier.audioSelectable`, `Modifier.audioToggleable`,
 * or shared `Themed*` audio primitives rather than raw `.clickable`, `.combinedClickable`,
 * `.selectable`, or `.toggleable`.
 */
class UiInteractionAudioAuditTest {

    @Test
    fun zeroRawClickableSelectableOrToggleableInUiScreens() {
        val uiRoot = UiInteractionAudioScanner.resolveUiRoot()
        val violations = UiInteractionAudioScanner.scanDirectory(uiRoot)

        assertTrue(
            "Raw .clickable/.combinedClickable/.selectable/.toggleable modifiers found in " +
                "app/src/main/kotlin/app/linkpoint/viewer/ui/ outside allowlisted audio primitives " +
                "(${UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES}):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsRawModifiersInUiScreensAndAcceptsAudioModifiersAndAllowlistedPrimitives() {
        val screenWithViolations =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.ui.Modifier
            fun SampleScreen() {
                val a = Modifier.clickable(role = Role.Button) { }
                val b = Modifier.combinedClickable(role = Role.Button, onClick = { }, onLongClick = { })
                val c = Modifier.selectable(selected = false, role = Role.Tab) { }
                val d = Modifier.toggleable(value = true, role = Role.Switch) { }
                val e = Modifier.audioClickable(role = Role.Button) { }
                val f = Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "Open",
                    onLongClickLabel = "Select",
                    onClick = { },
                    onLongClick = { },
                )
                val g = Modifier.audioSelectable(selected = false, role = Role.Tab) { }
                val h = Modifier.audioToggleable(value = true, role = Role.Switch) { }
                // Modifier.clickable { }
                // Modifier.combinedClickable(onClick = {})
                val literal = ".toggleable(value = false)"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleScreen.kt", screenWithViolations)
        assertEquals(
            listOf("clickable", "combinedClickable", "selectable", "toggleable"),
            violations.map { it.modifierName },
        )

        for (allowedFile in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
            assertTrue(
                "Allowlisted primitive $allowedFile must be exempt",
                UiInteractionAudioScanner.scanSource(allowedFile, screenWithViolations).isEmpty(),
            )
        }
    }

    @Test
    fun scannerRejectsRawSwitchAndClickableSurfaceWhileAllowingNonClickableSurfaceAndPrimitives() {
        val screenWithMaterialControls =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.material3.Surface
            import androidx.compose.material3.Switch
            import androidx.compose.ui.Modifier
            fun SampleControlsScreen() {
                Switch(
                    checked = true,
                    onCheckedChange = {},
                )
                Surface(
                    onClick = {},
                    modifier = Modifier,
                ) {
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.audioClickable(onClick = {}),
                ) {
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                ) {
                }
                ThemedSwitch(
                    checked = true,
                    onCheckedChange = {},
                )
                // Switch(checked = false, onCheckedChange = {})
                // Surface(onClick = {}) {}
                val literal = "Switch(checked = true) Surface(onClick = {})"
            }
            """.trimIndent()

        val violations = UiInteractionAudioScanner.scanSource("SampleControlsScreen.kt", screenWithMaterialControls)
        assertEquals(
            listOf(
                UiInteractionAudioScanner.RAW_SWITCH_VIOLATION,
                UiInteractionAudioScanner.CLICKABLE_SURFACE_VIOLATION,
            ),
            violations.map { it.modifierName },
        )

        val nonClickableSurfaceOnly =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.material3.Surface
            import androidx.compose.ui.Modifier
            fun DecorativeSurfaceScreen() {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.audioSelectable(selected = true, onClick = {}),
                ) {
                }
            }
            """.trimIndent()
        assertTrue(
            "Non-clickable Surface with audioSelectable modifier must not be flagged",
            UiInteractionAudioScanner.scanSource("DecorativeSurfaceScreen.kt", nonClickableSurfaceOnly).isEmpty(),
        )

        for (allowedFile in UiInteractionAudioScanner.ALLOWED_AUDIO_PRIMITIVE_FILES) {
            assertTrue(
                "Allowlisted primitive $allowedFile must be exempt from Switch/Surface checks",
                UiInteractionAudioScanner.scanSource(allowedFile, screenWithMaterialControls).isEmpty(),
            )
        }
    }
}
