package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Deterministic Roborazzi visual snapshot tests for Material 3 Expressive ([LayoutPacks.M3_EXPRESSIVE])
 * across compact phone and wide tablet form factors in both dark and light palettes.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35 and native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) to absorb sub-pixel font
 *   antialiasing differences across host JVMs while catching layout clipping, spacing, and tonal
 *   surface regressions.
 *
 * Local commands:
 * - Record / update ONLY M3 Expressive golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*M3ExpressiveVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*M3ExpressiveVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class M3ExpressiveVisualSnapshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val darkPalette by lazy { Palettes.ALL.first { !it.light } }
    private val lightPalette by lazy { Palettes.ALL.first { it.light } }

    private fun advanceDeterministicFrames(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
    ) {
        if (settleTimeMs > 0L) {
            composeRule.mainClock.advanceTimeBy(settleTimeMs)
        }
        repeat(frameCount) {
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureRootSnapshot(settleTimeMs: Long = 0L) {
        advanceDeterministicFrames(settleTimeMs = settleTimeMs)
        composeRule.onRoot().captureRoboImage(roborazziOptions = SNAPSHOT_OPTIONS)
    }

    private fun renderM3ExpressiveShellWithSettings(
        isWide: Boolean,
        light: Boolean,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = if (light) lightPalette else darkPalette
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.M3_EXPRESSIVE) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Settings",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = isWide,
                    snack = snack,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.MORE,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                M3ExpressiveShell(state = state) {
                    SettingsScreen(host = app.host)
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellDark() {
        renderM3ExpressiveShellWithSettings(isWide = false, light = false)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellLight() {
        renderM3ExpressiveShellWithSettings(isWide = false, light = true)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveShellDark() {
        renderM3ExpressiveShellWithSettings(isWide = true, light = false)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveShellLight() {
        renderM3ExpressiveShellWithSettings(isWide = true, light = true)
    }

    private companion object {
        val SNAPSHOT_OPTIONS = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                changeThreshold = 0.01f,
            ),
        )
    }
}
