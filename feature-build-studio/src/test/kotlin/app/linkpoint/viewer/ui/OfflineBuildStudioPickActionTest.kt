package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.shared.GizmoMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests for [resolveOfflineBuildStudioPickAction], verifying that Copy Selection
 * misses (empty sky or beyond-horizon floor taps) preserve the active selection just like
 * Face Dropper and Measure mode, while normal viewport taps still clear or change selection.
 */
class OfflineBuildStudioPickActionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun copySelectionMissKeepsActiveSelectionIntact() {
        assertEquals(
            OfflineBuildStudioPickAction.NONE,
            resolveOfflineBuildStudioPickAction(
                faceDropperActive = false,
                copySelectionEnabled = true,
                gizmoMode = GizmoMode.TRANSLATE,
                hasSelection = true,
                hasHit = false,
            ),
        )
    }

    @Test
    fun copySelectionHitDuplicatesOntoSurface() {
        assertEquals(
            OfflineBuildStudioPickAction.COPY_SELECTION_TO_SURFACE,
            resolveOfflineBuildStudioPickAction(
                faceDropperActive = false,
                copySelectionEnabled = true,
                gizmoMode = GizmoMode.TRANSLATE,
                hasSelection = true,
                hasHit = true,
            ),
        )
    }

    @Test
    fun faceDropperAndMeasureMissesKeepActiveSelectionIntact() {
        assertEquals(
            OfflineBuildStudioPickAction.NONE,
            resolveOfflineBuildStudioPickAction(
                faceDropperActive = true,
                copySelectionEnabled = false,
                gizmoMode = GizmoMode.TRANSLATE,
                hasSelection = true,
                hasHit = false,
            ),
        )
        assertEquals(
            OfflineBuildStudioPickAction.NONE,
            resolveOfflineBuildStudioPickAction(
                faceDropperActive = false,
                copySelectionEnabled = false,
                gizmoMode = GizmoMode.MEASURE,
                hasSelection = true,
                hasHit = false,
            ),
        )
    }

    @Test
    fun normalViewportMissClearsSelectionAndHitSelectsPrim() {
        assertEquals(
            OfflineBuildStudioPickAction.CLEAR_SELECTION,
            resolveOfflineBuildStudioPickAction(
                faceDropperActive = false,
                copySelectionEnabled = false,
                gizmoMode = GizmoMode.TRANSLATE,
                hasSelection = true,
                hasHit = false,
            ),
        )
        assertEquals(
            OfflineBuildStudioPickAction.NONE,
            resolveOfflineBuildStudioPickAction(
                faceDropperActive = false,
                copySelectionEnabled = false,
                gizmoMode = GizmoMode.TRANSLATE,
                hasSelection = false,
                hasHit = false,
            ),
        )
        assertEquals(
            OfflineBuildStudioPickAction.SELECT_PRIM,
            resolveOfflineBuildStudioPickAction(
                faceDropperActive = false,
                copySelectionEnabled = false,
                gizmoMode = GizmoMode.TRANSLATE,
                hasSelection = true,
                hasHit = true,
            ),
        )
    }
}
