package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Deterministic Roborazzi visual snapshot tests for the Winamp Classic layout pack
 * across compact portrait phone, compact landscape, and wide-rail tablet breakpoints.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35 and native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) to absorb sub-pixel font
 *   antialiasing differences across host JVMs while catching bevel, LED strip, transport dock,
 *   and panel chrome regressions.
 *
 * Local commands:
 * - Record / update Winamp golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*WinampVisualSnapshotTest" --dependency-verification=strict`
 * - Verify Winamp snapshots against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*WinampVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WinampVisualSnapshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val winampPack by lazy { LayoutPacks.WINAMP }
    private val winampPalette by lazy { Palettes.byKey("winamp_classic") }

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

    @Composable
    private fun WinampShellFixture(
        app: TestLinkpointApp,
        isWide: Boolean,
        selectedDestination: NavDestination = NavDestination.WORLD,
        title: String = "World",
        subtitle: String = "Ahern (128, 128)",
        content: @Composable () -> Unit,
    ) {
        LinkpointTheme(palette = winampPalette, layout = winampPack) {
            val layout = LocalLinkpointLayout.current
            val look = LocalLinkpointLook.current
            WinampClassicShell(
                state = ShellChromeState(
                    title = title,
                    subtitle = subtitle,
                    balance = "L$ 1,250",
                    isWide = isWide,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.CHAT to 3),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selectedDestination,
                    onSelectDestination = {},
                    layout = layout,
                    look = look,
                ),
                content = content,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampShell() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampShellFixture(app = app, isWide = false) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "Now Playing",
                        subtitle = "Parcel Audio Stream",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Station: SomaFM Groove Salad",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Bitrate: 128 kbps · Stereo · 44.1 kHz",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    fun compactLandscape640dpWinampShell() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampShellFixture(
                app = app,
                isWide = false,
                selectedDestination = NavDestination.CHAT,
                title = "Nearby Chat",
                subtitle = "Ahern Sandbox · 44kHz",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedToolPanel(
                        title = "Deck Monitor",
                        subtitle = "Compact Landscape Check",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "LED readout strip and transport dock stay clear of overflow.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpWideRailWinampShellAndPanelChrome() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampShellFixture(
                app = app,
                isWide = true,
                selectedDestination = NavDestination.INVENTORY,
                title = "Inventory",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ThemedToolPanel(
                        title = "Winamp Deck Chrome",
                        subtitle = "Beveled Panel & Playlist Rail",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Channel A: World Viewport & Spatial Audio",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Channel B: Inventory, Chat & Region Telemetry",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ThemedToolPanel(
                        title = "Equalizer Presets",
                        subtitle = "Canonical Winamp Classic LED Palette",
                        collapsible = true,
                        expanded = true,
                        onToggleExpanded = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Preamp +0.0 dB · 8-Band Spectrum Active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    private companion object {
        val SNAPSHOT_OPTIONS = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                changeThreshold = 0.01f,
            ),
        )
    }
}
