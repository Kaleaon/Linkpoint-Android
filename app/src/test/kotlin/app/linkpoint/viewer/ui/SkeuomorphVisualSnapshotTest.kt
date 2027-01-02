package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedCircularProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.TimeZone

object SkeuomorphVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "SkeuomorphVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpSkeuomorphAccordionSectionsDark",
        "compactPhone360dpSkeuomorphAccordionSectionsHighContrastDark",
        "compactPhone360dpSkeuomorphAccordionSectionsHighContrastLight",
        "compactPhone360dpSkeuomorphAccordionSectionsLight",
        "compactPhone360dpSkeuomorphNativeControlsDark",
        "compactPhone360dpSkeuomorphNativeControlsHighContrastDark",
        "compactPhone360dpSkeuomorphNativeControlsHighContrastLight",
        "compactPhone360dpSkeuomorphNativeControlsLight",
        "compactPhone360dpSkeuomorphThemedBottomSheetDark",
        "compactPhone360dpSkeuomorphThemedBottomSheetHighContrastDark",
        "compactPhone360dpSkeuomorphThemedBottomSheetHighContrastLight",
        "compactPhone360dpSkeuomorphThemedBottomSheetLight",
        "compactPhone360dpSkeuomorphThemedDialogDark",
        "compactPhone360dpSkeuomorphThemedDialogHighContrastDark",
        "compactPhone360dpSkeuomorphThemedDialogHighContrastLight",
        "compactPhone360dpSkeuomorphThemedDialogLight",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Skeuomorph ([LayoutPacks.SKEUOMORPH])
 * covering native tactile controls ([ThemedSwitch] / `SkinSwitchIndicator`,
 * [ThemedCheckbox] / `SkinCheckboxIndicator`, [ThemedRadioRow] / `SkinRadioIndicator`,
 * [SkinSlider], [ThemedLinearProgressIndicator], [ThemedCircularProgressIndicator],
 * [ThemedButton]), [ThemedDialog], [ThemedBottomSheet], and [ThemedAccordionSection] on compact
 * phone (`w360dp-h800dp`) across dark, daylight (`cassette`), high-contrast dark, and
 * high-contrast light modes.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned `1.0f` font
 *   scale, UTC timezone, reduced motion, and native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses the canonical 1% perceptual diff threshold (`changeThreshold = 0.01f`) to absorb sub-pixel
 *   font antialiasing differences across host JVMs while catching bevel clipping, recessed well
 *   contrast, and tactile surface regressions.
 *
 * Local commands:
 * - Record / update ONLY Skeuomorph golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*SkeuomorphVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed Skeuomorph golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*SkeuomorphVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkeuomorphVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val skeuomorphPack by lazy { LayoutPacks.SKEUOMORPH }
    private val darkPalette: PaletteDef by lazy { Palettes.ALL.first { !it.light } }
    private val lightPalette: PaletteDef by lazy { Palettes.byKey("cassette") }
    private lateinit var previousTimeZone: TimeZone

    @Before
    fun pinUtcTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(previousTimeZone)
    }

    private fun advanceDeterministicFrames(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
    ) {
        if (settleTimeMs > 0L) {
            composeRule.mainClock.advanceTimeBy(settleTimeMs)
        }
        repeat(frameCount) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureRootSnapshot(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = SkeuomorphVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = true,
        )
    }

    @Composable
    private fun SkeuomorphDeterministicFixture(
        palette: PaletteDef = darkPalette,
        highContrastOverride: Boolean? = null,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
            LocalReduceMotionPreference provides true,
            LocalDecorativeMotionAllowed provides false,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = skeuomorphPack,
                highContrastOverride = highContrastOverride,
            ) {
                content()
            }
        }
    }

    private fun renderSkeuomorphNativeControls(
        palette: PaletteDef = darkPalette,
        highContrastOverride: Boolean? = null,
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SkeuomorphDeterministicFixture(
                palette = palette,
                highContrastOverride = highContrastOverride,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ThemedToolPanel(
                        title = "Skeuomorph Tactile Controls",
                        subtitle = "GROOVE · WELL · KNOB · BEVEL",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedSwitch(checked = true, onCheckedChange = {})
                                ThemedSwitch(checked = false, onCheckedChange = {})
                                ThemedCheckbox(checked = true, onCheckedChange = {})
                                ThemedCheckbox(checked = false, onCheckedChange = {})
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectableGroup(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ThemedRadioRow(
                                    title = "Tactile recessed well",
                                    selected = true,
                                    onClick = {},
                                )
                                ThemedRadioRow(
                                    title = "Soft bevel chrome",
                                    selected = false,
                                    onClick = {},
                                )
                            }
                            SkinSlider(
                                value = 0.65f,
                                onValueChange = {},
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedLinearProgressIndicator(
                                    progress = { 0.65f },
                                    modifier = Modifier.weight(1f),
                                )
                                ThemedCircularProgressIndicator(
                                    progress = { 0.65f },
                                )
                            }
                        }
                    }
                    ThemedToolPanel(
                        title = "Disabled States & Actions",
                        subtitle = "Recessed & Raised Bevel Contrast",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedSwitch(checked = true, onCheckedChange = {}, enabled = false)
                                ThemedSwitch(checked = false, onCheckedChange = {}, enabled = false)
                                ThemedCheckbox(checked = true, onCheckedChange = {}, enabled = false)
                                ThemedCheckbox(checked = false, onCheckedChange = {}, enabled = false)
                            }
                            SkinSlider(
                                value = 0.35f,
                                onValueChange = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedButton(
                                    onClick = {},
                                    variant = ThemedButtonVariant.PRIMARY,
                                    playInteractionSound = false,
                                ) {
                                    Text("Apply")
                                }
                                ThemedButton(
                                    onClick = {},
                                    variant = ThemedButtonVariant.OUTLINED,
                                    playInteractionSound = false,
                                ) {
                                    Text("Reset")
                                }
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    private fun renderSkeuomorphThemedDialog(
        palette: PaletteDef = darkPalette,
        highContrastOverride: Boolean? = null,
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SkeuomorphDeterministicFixture(
                palette = palette,
                highContrastOverride = highContrastOverride,
            ) {
                ThemedDialog(
                    title = "Deck Calibration",
                    subtitle = "Welcome Island · Tactile Hardware",
                    onDismissRequest = {},
                    playTransitionSound = false,
                    dismissButton = {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.OUTLINED,
                            playInteractionSound = false,
                        ) {
                            Text("Cancel")
                        }
                    },
                    confirmButton = {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                            playInteractionSound = false,
                        ) {
                            Text("Confirm")
                        }
                    },
                ) {
                    Text(
                        text = "Verify Skeuomorph rounded bevel frames, recessed header contrast, and raised button actions.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun renderSkeuomorphThemedBottomSheet(
        palette: PaletteDef = darkPalette,
        highContrastOverride: Boolean? = null,
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SkeuomorphDeterministicFixture(
                palette = palette,
                highContrastOverride = highContrastOverride,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Region Controls",
                        subtitle = "Welcome Island · Tactile Drawer",
                        sheetState = sheetState,
                        playTransitionSound = false,
                        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Parcel Telemetry · 128, 128",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Skeuomorph compact bottom sheet frames controls with soft tactile depth and crisp bevel rims.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 1000L)
    }

    private fun renderSkeuomorphAccordionSections(
        palette: PaletteDef = darkPalette,
        highContrastOverride: Boolean? = null,
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SkeuomorphDeterministicFixture(
                palette = palette,
                highContrastOverride = highContrastOverride,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedAccordionSection(
                        title = "Region Visibility",
                        summary = "Draw distance and avatar impostor budget",
                        count = 4,
                        expanded = false,
                        onToggle = {},
                    ) {
                        Text(
                            text = "Collapsed section body",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    ThemedAccordionSection(
                        title = "Atmosphere & Lighting",
                        summary = "Parcel sky preset and shadow bias",
                        count = 3,
                        expanded = true,
                        onToggle = {},
                    ) {
                        ThemedAccordionBodyContainer { contentPadding ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(contentPadding),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Recessed Skeuomorph accordion body framed with tactile depth and radio options.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                ThemedRadioRow(
                                    title = "Use parcel environment",
                                    selected = true,
                                    onClick = {},
                                )
                            }
                        }
                    }
                    ThemedAccordionSection(
                        title = "Phototools Overrides",
                        summary = "Custom lens and exposure calibration",
                        count = 5,
                        activeCount = 2,
                        hasActiveOverride = true,
                        expanded = false,
                        onToggle = {},
                    ) {
                        Text(
                            text = "Active override section body",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    ThemedAccordionSection(
                        title = "Parcel Reset & Purge",
                        summary = "Clear local cache and return scripted objects",
                        count = 2,
                        isDanger = true,
                        expanded = false,
                        onToggle = {},
                    ) {
                        Text(
                            text = "Danger section body",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphNativeControlsDark() {
        renderSkeuomorphNativeControls(palette = darkPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphNativeControlsLight() {
        renderSkeuomorphNativeControls(palette = lightPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphNativeControlsHighContrastDark() {
        renderSkeuomorphNativeControls(palette = darkPalette, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphNativeControlsHighContrastLight() {
        renderSkeuomorphNativeControls(palette = lightPalette, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphThemedDialogDark() {
        renderSkeuomorphThemedDialog(palette = darkPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphThemedDialogLight() {
        renderSkeuomorphThemedDialog(palette = lightPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphThemedDialogHighContrastDark() {
        renderSkeuomorphThemedDialog(palette = darkPalette, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphThemedDialogHighContrastLight() {
        renderSkeuomorphThemedDialog(palette = lightPalette, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphThemedBottomSheetDark() {
        renderSkeuomorphThemedBottomSheet(palette = darkPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphThemedBottomSheetLight() {
        renderSkeuomorphThemedBottomSheet(palette = lightPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphThemedBottomSheetHighContrastDark() {
        renderSkeuomorphThemedBottomSheet(palette = darkPalette, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphThemedBottomSheetHighContrastLight() {
        renderSkeuomorphThemedBottomSheet(palette = lightPalette, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphAccordionSectionsDark() {
        renderSkeuomorphAccordionSections(palette = darkPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphAccordionSectionsLight() {
        renderSkeuomorphAccordionSections(palette = lightPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphAccordionSectionsHighContrastDark() {
        renderSkeuomorphAccordionSections(palette = darkPalette, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSkeuomorphAccordionSectionsHighContrastLight() {
        renderSkeuomorphAccordionSections(palette = lightPalette, highContrastOverride = true)
    }
}
