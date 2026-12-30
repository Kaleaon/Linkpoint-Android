package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiInteractionAudioScanner
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Per-module UI interaction audio audit for `:viewer-ui-components`.
 *
 * Scoped strictly to this module's `src/main/kotlin/app/linkpoint/viewer` directory to remain
 * compatible with Gradle Project Isolation (`-Dorg.gradle.unsafe.isolated-projects=true`).
 */
class UiInteractionAudioAuditTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun zeroRawInteractiveControlsOrDriftedPrimitiveMarkersInViewerUiComponents() {
        val viewerRoot = UiInteractionAudioScanner.resolveLocalViewerRoot()
        val violations = UiInteractionAudioScanner.scanDirectory(viewerRoot)

        assertTrue(
            "UI interaction audio violations found in viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }
}
