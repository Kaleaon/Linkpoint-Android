package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportOverlayRoleScannerTest {

    @Test
    fun monitoredViewportOverlayFilesHaveNoOuterColorCaptures() {
        val uiRoots = ViewportOverlayRoleScanner.resolveUiRoots()
        val violations = ViewportOverlayRoleScanner.scanDirectoriesForOuterColorCaptures(uiRoots)
        assertTrue(
            "Found outer color-token captures inside frosted viewport overlay lambdas:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun monitoredViewportOverlayFilesHaveNoUnallowlistedNonOverlayThemedSurfaceCalls() {
        val uiRoots = ViewportOverlayRoleScanner.resolveUiRoots()
        val violations = ViewportOverlayRoleScanner.scanDirectories(uiRoots)
        assertTrue(
            "Found unallowlisted raw ThemedSurface(...) calls omitting ThemedSurfaceRole.VIEWPORT_OVERLAY:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun migratedFloatingOverlayFilesAreMonitoredWithZeroCeiling() {
        val expectedZeroCeilingFiles = listOf(
            "MapInspectorUi.kt",
            "MaterialEditorDialog.kt",
            "NotificationCenterUi.kt",
            "PlacesDrawerModalOverlay.kt",
            "WardrobeHygieneDrawer.kt",
            "WorldTouchCockpit.kt",
            "WorldTouchCockpitTrackpad.kt",
        )
        for (fileName in expectedZeroCeilingFiles) {
            assertEquals(
                "Expected $fileName to be monitored with zero non-overlay ceiling",
                0,
                ViewportOverlayRoleScanner.MONITORED_FILES_ALLOWLIST[fileName],
            )
        }
    }

    @Test
    fun outerColorCaptureScannerRejectsSimulatedViolationsAndAllowsInnerCalibratedReads() {
        val sample =
            """
            package app.linkpoint.viewer.ui

            @Composable
            fun Sample() {
                val cs = MaterialTheme.colorScheme
                val bannerColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
                val fgColor = cs.onPrimaryContainer

                val badHelper: @Composable () -> Unit = {
                    Text("Bad helper", color = cs.error)
                }

                ThemedViewportOverlay(containerColor = cs.surfaceContainerHigh, contentColor = fgColor) {
                    val innerCs = MaterialTheme.colorScheme
                    Text("OK", color = innerCs.primary)
                }

                ThemedViewportOverlay(containerColor = cs.primaryContainer, contentColor = fgColor) {
                    Text("Bad primary", color = cs.primary)
                    Text("Bad fg", color = fgColor)
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = bannerColors.container,
                    contentColor = bannerColors.content,
                ) {
                    Text("Bad banner", color = bannerColors.content)
                    badHelper()
                }
            }
            """.trimIndent()

        val violations = ViewportOverlayRoleScanner.scanSourceForOuterColorCaptures("Simulated.kt", sample)
        val tokens = violations.map { it.token }
        assertEquals("Expected exactly 4 violations, got: $violations", 4, violations.size)
        assertTrue("cs.error" in tokens)
        assertTrue("cs.primary" in tokens)
        assertTrue("fgColor" in tokens)
        assertTrue("bannerColors.content" in tokens)
    }
}
