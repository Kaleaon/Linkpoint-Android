package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.TimeZone
import java.util.UUID

/**
 * Shared specification for dedicated Material 3 Expressive Roborazzi visual snapshots enforced by
 * [CatalogVisualSnapshotCompletenessTest].
 */
object M3ExpressiveVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "M3ExpressiveVisualSnapshotTest"

    const val SNAPSHOT_PHONE_MATERIAL_DARK_SHELL = "m3_expressive_phone_360dp_material_dark_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_LIGHT_SHELL = "m3_expressive_phone_360dp_material_light_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_YOU_DARK_SHELL = "m3_expressive_phone_360dp_material_you_dark_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_YOU_LIGHT_SHELL = "m3_expressive_phone_360dp_material_you_light_shell.png"

    const val SNAPSHOT_TABLET_MATERIAL_DARK_SHELL = "m3_expressive_tablet_1024dp_material_dark_shell.png"
    const val SNAPSHOT_TABLET_MATERIAL_LIGHT_SHELL = "m3_expressive_tablet_1024dp_material_light_shell.png"
    const val SNAPSHOT_TABLET_MATERIAL_YOU_DARK_SHELL = "m3_expressive_tablet_1024dp_material_you_dark_shell.png"
    const val SNAPSHOT_TABLET_MATERIAL_YOU_LIGHT_SHELL = "m3_expressive_tablet_1024dp_material_you_light_shell.png"

    const val SNAPSHOT_PHONE_MATERIAL_DARK_WORLD_HUD = "m3_expressive_phone_360dp_material_dark_world_hud.png"
    const val SNAPSHOT_TABLET_MATERIAL_DARK_DESKTOP_WORKSPACE =
        "m3_expressive_tablet_1024dp_material_dark_desktop_workspace.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_SCROLLED_TOPBAR =
        "m3_expressive_phone_360dp_material_dark_scrolled_topbar.png"
    const val SNAPSHOT_LANDSCAPE_MATERIAL_DARK_COMPRESSED_RAIL =
        "m3_expressive_landscape_640dp_material_dark_compressed_rail.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_SHELL =
        "m3_expressive_phone_360dp_material_dark_high_contrast_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_LIGHT_HIGH_CONTRAST_SHELL =
        "m3_expressive_phone_360dp_material_light_high_contrast_shell.png"
    const val SNAPSHOT_TABLET_MATERIAL_DARK_HIGH_CONTRAST_DESKTOP_WORKSPACE =
        "m3_expressive_tablet_1024dp_material_dark_high_contrast_desktop_workspace.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_FONT_SCALE_200_SHELL =
        "m3_expressive_phone_360dp_material_dark_font_scale_200_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_YOU_DARK_HIGH_CONTRAST_SHELL =
        "m3_expressive_phone_360dp_material_you_dark_high_contrast_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_YOU_LIGHT_HIGH_CONTRAST_SHELL =
        "m3_expressive_phone_360dp_material_you_light_high_contrast_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_NATIVE_CONTROLS =
        "m3_expressive_phone_360dp_material_dark_native_controls.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_THEMED_DIALOG =
        "m3_expressive_phone_360dp_material_dark_themed_dialog.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_THEMED_BOTTOM_SHEET =
        "m3_expressive_phone_360dp_material_dark_themed_bottom_sheet.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_SNACKBAR_OVERLAY =
        "m3_expressive_phone_360dp_material_dark_snackbar_overlay.png"
    const val SNAPSHOT_TABLET_MATERIAL_LIGHT_DESKTOP_WORKSPACE =
        "m3_expressive_tablet_1024dp_material_light_desktop_workspace.png"
    const val SNAPSHOT_PHONE_412DP_MATERIAL_DARK_NAV_BAR =
        "m3_expressive_phone_412dp_material_dark_nav_bar.png"
    const val SNAPSHOT_PHONE_412DP_MATERIAL_DARK_HIGH_CONTRAST_NAV_BAR =
        "m3_expressive_phone_412dp_material_dark_high_contrast_nav_bar.png"
    const val SNAPSHOT_PHONE_MATERIAL_LIGHT_NATIVE_CONTROLS =
        "m3_expressive_phone_360dp_material_light_native_controls.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_NATIVE_CONTROLS =
        "m3_expressive_phone_360dp_material_dark_high_contrast_native_controls.png"
    const val SNAPSHOT_PHONE_MATERIAL_LIGHT_THEMED_DIALOG =
        "m3_expressive_phone_360dp_material_light_themed_dialog.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_THEMED_DIALOG =
        "m3_expressive_phone_360dp_material_dark_high_contrast_themed_dialog.png"
    const val SNAPSHOT_PHONE_MATERIAL_LIGHT_THEMED_BOTTOM_SHEET =
        "m3_expressive_phone_360dp_material_light_themed_bottom_sheet.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_THEMED_BOTTOM_SHEET =
        "m3_expressive_phone_360dp_material_dark_high_contrast_themed_bottom_sheet.png"
    const val SNAPSHOT_PHONE_MATERIAL_LIGHT_SNACKBAR_OVERLAY =
        "m3_expressive_phone_360dp_material_light_snackbar_overlay.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_SNACKBAR_OVERLAY =
        "m3_expressive_phone_360dp_material_dark_high_contrast_snackbar_overlay.png"
    const val SNAPSHOT_FOLDABLE_BOOK_720DP_MATERIAL_DARK_HIGH_CONTRAST_SHELL =
        "m3_expressive_foldable_book_720dp_material_dark_high_contrast_shell.png"
    const val SNAPSHOT_FOLDABLE_TABLETOP_720DP_MATERIAL_DARK_SHELL =
        "m3_expressive_foldable_tabletop_720dp_material_dark_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_RTL_SHELL =
        "m3_expressive_phone_360dp_material_dark_rtl_shell.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_ACCORDION_SECTIONS =
        "m3_expressive_phone_360dp_material_dark_accordion_sections.png"
    const val SNAPSHOT_PHONE_MATERIAL_LIGHT_ACCORDION_SECTIONS =
        "m3_expressive_phone_360dp_material_light_accordion_sections.png"
    const val SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_ACCORDION_SECTIONS =
        "m3_expressive_phone_360dp_material_dark_high_contrast_accordion_sections.png"

    val REQUIRED_SNAPSHOTS: List<String> = listOf(
        SNAPSHOT_PHONE_MATERIAL_DARK_SHELL,
        SNAPSHOT_PHONE_MATERIAL_LIGHT_SHELL,
        SNAPSHOT_PHONE_MATERIAL_YOU_DARK_SHELL,
        SNAPSHOT_PHONE_MATERIAL_YOU_LIGHT_SHELL,
        SNAPSHOT_TABLET_MATERIAL_DARK_SHELL,
        SNAPSHOT_TABLET_MATERIAL_LIGHT_SHELL,
        SNAPSHOT_TABLET_MATERIAL_YOU_DARK_SHELL,
        SNAPSHOT_TABLET_MATERIAL_YOU_LIGHT_SHELL,
        SNAPSHOT_PHONE_MATERIAL_DARK_WORLD_HUD,
        SNAPSHOT_TABLET_MATERIAL_DARK_DESKTOP_WORKSPACE,
        SNAPSHOT_PHONE_MATERIAL_DARK_SCROLLED_TOPBAR,
        SNAPSHOT_LANDSCAPE_MATERIAL_DARK_COMPRESSED_RAIL,
        SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_SHELL,
        SNAPSHOT_PHONE_MATERIAL_LIGHT_HIGH_CONTRAST_SHELL,
        SNAPSHOT_TABLET_MATERIAL_DARK_HIGH_CONTRAST_DESKTOP_WORKSPACE,
        SNAPSHOT_PHONE_MATERIAL_DARK_FONT_SCALE_200_SHELL,
        SNAPSHOT_PHONE_MATERIAL_YOU_DARK_HIGH_CONTRAST_SHELL,
        SNAPSHOT_PHONE_MATERIAL_YOU_LIGHT_HIGH_CONTRAST_SHELL,
        SNAPSHOT_PHONE_MATERIAL_DARK_NATIVE_CONTROLS,
        SNAPSHOT_PHONE_MATERIAL_DARK_THEMED_DIALOG,
        SNAPSHOT_PHONE_MATERIAL_DARK_THEMED_BOTTOM_SHEET,
        SNAPSHOT_PHONE_MATERIAL_DARK_SNACKBAR_OVERLAY,
        SNAPSHOT_TABLET_MATERIAL_LIGHT_DESKTOP_WORKSPACE,
        SNAPSHOT_PHONE_412DP_MATERIAL_DARK_NAV_BAR,
        SNAPSHOT_PHONE_412DP_MATERIAL_DARK_HIGH_CONTRAST_NAV_BAR,
        SNAPSHOT_PHONE_MATERIAL_LIGHT_NATIVE_CONTROLS,
        SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_NATIVE_CONTROLS,
        SNAPSHOT_PHONE_MATERIAL_LIGHT_THEMED_DIALOG,
        SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_THEMED_DIALOG,
        SNAPSHOT_PHONE_MATERIAL_LIGHT_THEMED_BOTTOM_SHEET,
        SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_THEMED_BOTTOM_SHEET,
        SNAPSHOT_PHONE_MATERIAL_LIGHT_SNACKBAR_OVERLAY,
        SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_SNACKBAR_OVERLAY,
        SNAPSHOT_FOLDABLE_BOOK_720DP_MATERIAL_DARK_HIGH_CONTRAST_SHELL,
        SNAPSHOT_FOLDABLE_TABLETOP_720DP_MATERIAL_DARK_SHELL,
        SNAPSHOT_PHONE_MATERIAL_DARK_RTL_SHELL,
        SNAPSHOT_PHONE_MATERIAL_DARK_ACCORDION_SECTIONS,
        SNAPSHOT_PHONE_MATERIAL_LIGHT_ACCORDION_SECTIONS,
        SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_ACCORDION_SECTIONS,
    )

    override val expectedSnapshotFileNames: List<String>
        get() = REQUIRED_SNAPSHOTS

    override val strictDesktopSnapshotFileNames: Set<String> = linkedSetOf(
        SNAPSHOT_TABLET_MATERIAL_DARK_DESKTOP_WORKSPACE,
        SNAPSHOT_TABLET_MATERIAL_DARK_HIGH_CONTRAST_DESKTOP_WORKSPACE,
        SNAPSHOT_TABLET_MATERIAL_LIGHT_DESKTOP_WORKSPACE,
    )

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith("m3_expressive_")
}

/**
 * Deterministic Roborazzi visual snapshot tests for Material 3 Expressive ([LayoutPacks.M3_EXPRESSIVE])
 * across:
 * - Compact phone (`w360dp-h800dp`) overflow dock, standard phone (`w412dp-h915dp-port`) native
 *   Material 3 `NavigationBar` (normal and high-contrast), and wide tablet (`w1024dp-h768dp-land`)
 *   shell chrome in explicit Material palettes (`material_design_dark`, `material_design`, and
 *   `Palettes.MATERIAL_YOU` with pinned `-night` and `-notnight` qualifiers).
 * - World HUD overlays on [NavDestination.WORLD] with [WorldMinimapOverlay], [VirtualTouchJoystick],
 *   and [WorldChatBar].
 * - Desktop workspace ([DesktopWorkspaceShell]) with a floating [ThemedToolPanel] on tablet landscape
 *   in dark, dark high-contrast, and light palettes.
 * - Scrolled [M3ExpressiveShell] `TopAppBar` state exercising `resolveM3ExpressiveScrolledTopBarColor`.
 * - Compact landscape rail (`w640dp-h360dp-land`, `isWide = true`, `isCompactHeight = true`)
 *   exercising `compactPolicy.mergeHeaderIntoRail`, [ShellCompactRailHeaderSection], and compressed
 *   rail metrics.
 * - Accessibility `2.0f` font scaling and Material You high-contrast shells (dark and light).
 * - M3 Expressive native control gallery (`M3_EXPRESSIVE_PILL`, `M3_EXPRESSIVE_BOX`,
 *   `M3_EXPRESSIVE_RING`, `M3_EXPRESSIVE_BAR`, `SegStyle.FILL`, and `CardStyle.TONAL`) in dark,
 *   light, and dark high-contrast variants.
 * - Tonal modal and transient overlays ([ThemedDialog], [ThemedBottomSheet], and [LinkpointSnackbarHost])
 *   in dark, light, and dark high-contrast variants.
 * - Foldable postures (`BOOK` high-contrast with leading-pane dock clamping and `TABLETOP`), compact
 *   RTL scrollable dock with overflow edge fades, and [ThemedAccordionSection] progressive disclosure
 *   states in dark, light, and dark high-contrast variants.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`), UTC timezone, reduced/disabled decorative motion,
 *   and a 1% perceptual diff threshold (`changeThreshold = 0.01f`).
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val m3ExpressivePack by lazy { LayoutPacks.M3_EXPRESSIVE }
    private val materialDarkPalette by lazy { Palettes.byKey("material_design_dark") }
    private val materialLightPalette by lazy { Palettes.byKey("material_design") }
    private val materialYouPalette by lazy { Palettes.MATERIAL_YOU }
    private lateinit var previousTimeZone: TimeZone
    private lateinit var previousPaletteKey: String

    @Before
    fun pinUtcTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        previousPaletteKey = host.palette.value
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(previousTimeZone)
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        if (::previousPaletteKey.isInitialized && host.palette.value != previousPaletteKey) {
            host.setPalette(previousPaletteKey)
        }
    }

    private fun advanceDeterministicFrames(
        frameCount: Int = 6,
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

    @OptIn(ExperimentalRoborazziApi::class)
    private fun snapshotOutputPath(fileName: String): String = File(
        roborazziSystemPropertyOutputDirectory(),
        fileName,
    ).path

    private fun captureRootSnapshot(
        fileName: String,
        frameCount: Int = 6,
        settleTimeMs: Long = 0L,
        useDialogRootIfPresent: Boolean = false,
        fontScale: Float? = null,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        hingeBoundsPx: HingeBoundsPx? = null,
        layoutDirection: LayoutDirection? = null,
        roborazziOptions: RoborazziOptions? = null,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = VisualSnapshotTestSupport.invariantConfigNameForSnapshot(fileName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            filePath = snapshotOutputPath(fileName),
            useDialogRootIfPresent = useDialogRootIfPresent,
            fontScale = fontScale,
            postureKind = postureKind,
            hingeBoundsPx = hingeBoundsPx,
            layoutDirection = layoutDirection,
            roborazziOptions = roborazziOptions
                ?: M3ExpressiveVisualSnapshotSpec.strictDesktopRoborazziOptionsOrNull(fileName),
        )
    }

    private fun seedOnlineHost(palette: PaletteDef): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette(palette.key)
        app.host.networkMonitor.setOnlineStatus(true)
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        return app.host
    }

    private fun buildWindowPostureState(
        postureKind: DevicePostureKind,
        hingeBoundsPx: HingeBoundsPx?,
    ): WindowPostureState = when (postureKind) {
        DevicePostureKind.BOOK -> WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = hingeBoundsPx,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )

        DevicePostureKind.TABLETOP -> WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = hingeBoundsPx,
            isSeparating = true,
        )

        DevicePostureKind.FLAT -> WindowPostureState(
            kind = DevicePostureKind.FLAT,
            hingeBoundsPx = hingeBoundsPx,
        )
    }

    @Composable
    private fun M3ExpressiveDeterministicFixture(
        palette: PaletteDef,
        fontScale: Float = 1.0f,
        highContrastOverride: Boolean? = null,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        hingeBoundsPx: HingeBoundsPx? = null,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        val posture = remember(postureKind, hingeBoundsPx) {
            buildWindowPostureState(
                postureKind = postureKind,
                hingeBoundsPx = hingeBoundsPx,
            )
        }
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            LocalLayoutDirection provides layoutDirection,
            LocalWindowPosture provides posture,
            LocalDecorativeMotionAllowed provides false,
            LocalReduceMotionPreference provides true,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = m3ExpressivePack,
                highContrastOverride = highContrastOverride,
            ) {
                content()
            }
        }
    }

    private fun renderM3ExpressiveShellWithSettings(
        palette: PaletteDef,
        qualifiers: String,
        isWide: Boolean,
        expectedIsLight: Boolean,
        fileName: String,
        highContrast: Boolean = false,
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        hingeBoundsPx: HingeBoundsPx? = null,
        viewportWidthDp: Dp? = null,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val host = seedOnlineHost(palette)
        var observedIsLight: Boolean? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = palette,
                fontScale = fontScale,
                highContrastOverride = if (highContrast) true else null,
                layoutDirection = layoutDirection,
                postureKind = postureKind,
                hingeBoundsPx = hingeBoundsPx,
            ) {
                observedIsLight = LocalLinkpoint.current.isLight
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Settings",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = isWide,
                    viewportWidthDp = viewportWidthDp,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.MORE,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = state) {
                    SettingsScreen(host = host)
                }
            }
        }
        captureRootSnapshot(
            fileName = fileName,
            fontScale = fontScale.takeIf { it != 1.0f },
            postureKind = postureKind,
            hingeBoundsPx = hingeBoundsPx,
            layoutDirection = layoutDirection.takeIf { it != LayoutDirection.Ltr },
        )
        assertEquals(
            "Expected ViewerHost palette=${palette.key} for qualifiers=$qualifiers",
            palette.key,
            host.palette.value,
        )
        assertEquals(
            "Expected LinkpointTheme isLight=$expectedIsLight for palette=${palette.key} qualifiers=$qualifiers",
            expectedIsLight,
            observedIsLight,
        )
    }

    @Composable
    private fun M3ExpressiveWorldHudContent(host: ViewerHost) {
        val nearbyAvatars = listOf(
            NearbyAvatar(
                id = AVATAR_RESIDENT_A_ID,
                name = "Ada Lovelace",
                x = 136,
                y = 140,
                z = 25,
                distance = 14.4,
            ),
            NearbyAvatar(
                id = AVATAR_RESIDENT_B_ID,
                name = "Grace Hopper",
                x = 116,
                y = 122,
                z = 25,
                distance = 13.4,
            ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(12.dp),
        ) {
            WorldMinimapOverlay(
                state = MiniMapState(visible = true, showChatRings = true),
                selfPos = Vec3(128f, 128f, 25f),
                selfId = AVATAR_SELF_ID,
                cameraYawRad = 0f,
                nearbyAvatars = nearbyAvatars,
                rlvaCanShowMinimap = true,
                rlvaCanShowLocation = true,
                onTapWalk = { _, _ -> },
                onLongPressTeleport = { _, _ -> },
                onCycleZoom = {},
                onToggleRotate = {},
                onClose = {},
                compact = false,
                modifier = Modifier.align(Alignment.TopEnd),
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                ) {
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = {},
                    )
                }
                WorldChatBar(
                    host = host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    compactLayout = true,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialDark() {
        renderM3ExpressiveShellWithSettings(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            isWide = false,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_SHELL,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialLight() {
        renderM3ExpressiveShellWithSettings(
            palette = materialLightPalette,
            qualifiers = "w360dp-h800dp-notnight",
            isWide = false,
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_LIGHT_SHELL,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialYouDark() {
        renderM3ExpressiveShellWithSettings(
            palette = materialYouPalette,
            qualifiers = "w360dp-h800dp-night",
            isWide = false,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_YOU_DARK_SHELL,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialYouLight() {
        renderM3ExpressiveShellWithSettings(
            palette = materialYouPalette,
            qualifiers = "w360dp-h800dp-notnight",
            isWide = false,
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_YOU_LIGHT_SHELL,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveShellMaterialDark() {
        renderM3ExpressiveShellWithSettings(
            palette = materialDarkPalette,
            qualifiers = "w1024dp-h768dp-land-night",
            isWide = true,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_DARK_SHELL,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveShellMaterialLight() {
        renderM3ExpressiveShellWithSettings(
            palette = materialLightPalette,
            qualifiers = "w1024dp-h768dp-land-notnight",
            isWide = true,
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_LIGHT_SHELL,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveShellMaterialYouDark() {
        renderM3ExpressiveShellWithSettings(
            palette = materialYouPalette,
            qualifiers = "w1024dp-h768dp-land-night",
            isWide = true,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_YOU_DARK_SHELL,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveShellMaterialYouLight() {
        renderM3ExpressiveShellWithSettings(
            palette = materialYouPalette,
            qualifiers = "w1024dp-h768dp-land-notnight",
            isWide = true,
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_YOU_LIGHT_SHELL,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveWorldHud() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        val host = seedOnlineHost(materialDarkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(palette = materialDarkPalette) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "128, 128 · World HUD",
                    balance = "L$ 2,500",
                    isWide = false,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = state) {
                    M3ExpressiveWorldHudContent(host = host)
                }
            }
        }
        captureRootSnapshot(fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_WORLD_HUD)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveDesktopFloaterWorkspace() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land-night")
        val host = seedOnlineHost(materialDarkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(palette = materialDarkPalette) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 2,500",
                    isWide = true,
                    isCompactHeight = false,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    telemetry = ShellTelemetrySummary(
                        fps = 60,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        regionMaturity = "G",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        clockText = "14:25",
                    ),
                )
                DesktopWorkspaceShell(state = state) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ThemedToolPanel(
                                title = "M3 Expressive Floater · Telemetry",
                                subtitle = "Ahern · Wide Workspace",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(0.55f),
                            ) {
                                Text(
                                    text = "Menu bar, taskbar, and floating Material 3 Expressive panel chrome.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_DARK_DESKTOP_WORKSPACE,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveScrolledTopBar() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        val host = seedOnlineHost(materialDarkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(palette = materialDarkPalette) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Local Chat",
                    subtitle = "Ahern · Scrolled Header",
                    balance = "L$ 2,500",
                    isWide = false,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.CHAT,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = state) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                            .testTag("m3_scroll_list"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(40) { index ->
                            Text(
                                text = "Message row $index · Material 3 Expressive scroll check",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp),
                            )
                        }
                    }
                }
            }
        }
        advanceDeterministicFrames(frameCount = 4)
        val _ = composeRule.onNodeWithTag("m3_scroll_list").performTouchInput { swipeUp() }
        captureRootSnapshot(
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_SCROLLED_TOPBAR,
            frameCount = 8,
            settleTimeMs = 300L,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpM3ExpressiveCompressedRail() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land-night")
        val host = seedOnlineHost(materialDarkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(palette = materialDarkPalette) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Comms",
                    subtitle = "Ahern Sandbox",
                    balance = "L$ 2,500",
                    isWide = true,
                    isCompactHeight = true,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.CHAT,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = state) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Compact Landscape Rail",
                            subtitle = "Header Merged into Start Rail",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Compressed M3 Expressive start rail and merged compact header fit cleanly.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_LANDSCAPE_MATERIAL_DARK_COMPRESSED_RAIL,
        )
        val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_m3_expressive_top_bar").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialDarkHighContrast() {
        renderM3ExpressiveShellWithSettings(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            isWide = false,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_SHELL,
            highContrast = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialLightHighContrast() {
        renderM3ExpressiveShellWithSettings(
            palette = materialLightPalette,
            qualifiers = "w360dp-h800dp-notnight",
            isWide = false,
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_LIGHT_HIGH_CONTRAST_SHELL,
            highContrast = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveDesktopFloaterWorkspaceHighContrast() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land-night")
        val host = seedOnlineHost(materialDarkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = materialDarkPalette,
                highContrastOverride = true,
            ) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 2,500",
                    isWide = true,
                    isCompactHeight = false,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    telemetry = ShellTelemetrySummary(
                        fps = 60,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        regionMaturity = "G",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        clockText = "14:25",
                    ),
                )
                DesktopWorkspaceShell(state = state) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ThemedToolPanel(
                                title = "M3 Expressive Floater · Telemetry",
                                subtitle = "Ahern · Wide Workspace",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(0.55f),
                            ) {
                                Text(
                                    text = "Menu bar, taskbar, and floating Material 3 Expressive panel chrome.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_DARK_HIGH_CONTRAST_DESKTOP_WORKSPACE,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialDarkFontScale200() {
        renderM3ExpressiveShellWithSettings(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            isWide = false,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_FONT_SCALE_200_SHELL,
            fontScale = 2.0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialYouDarkHighContrast() {
        renderM3ExpressiveShellWithSettings(
            palette = materialYouPalette,
            qualifiers = "w360dp-h800dp-night",
            isWide = false,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_YOU_DARK_HIGH_CONTRAST_SHELL,
            highContrast = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialYouLightHighContrast() {
        renderM3ExpressiveShellWithSettings(
            palette = materialYouPalette,
            qualifiers = "w360dp-h800dp-notnight",
            isWide = false,
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_YOU_LIGHT_HIGH_CONTRAST_SHELL,
            highContrast = true,
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpM3ExpressiveNavBarMaterialDark() {
        renderM3ExpressiveShellWithSettings(
            palette = materialDarkPalette,
            qualifiers = "w412dp-h915dp-port-night",
            isWide = false,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_412DP_MATERIAL_DARK_NAV_BAR,
        )
        composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpM3ExpressiveNavBarMaterialDarkHighContrast() {
        renderM3ExpressiveShellWithSettings(
            palette = materialDarkPalette,
            qualifiers = "w412dp-h915dp-port-night",
            isWide = false,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_412DP_MATERIAL_DARK_HIGH_CONTRAST_NAV_BAR,
            highContrast = true,
        )
        val _ = composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertIsDisplayed()
    }

    private fun renderM3ExpressiveNativeControls(
        palette: PaletteDef,
        qualifiers: String,
        expectedIsLight: Boolean,
        fileName: String,
        highContrast: Boolean = false,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val subViews = listOf(
            SubViewEntry(id = "tonal", label = "Tonal", shortLabel = "TONAL"),
            SubViewEntry(id = "motion", label = "Motion", shortLabel = "MOTION"),
            SubViewEntry(id = "shape", label = "Shape", shortLabel = "SHAPE"),
        )
        var observedIsLight: Boolean? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = palette,
                highContrastOverride = if (highContrast) true else null,
            ) {
                observedIsLight = LocalLinkpoint.current.isLight
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ThemedSegmentedSubViewBar(
                        entries = subViews,
                        selectedId = "tonal",
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ThemedToolPanel(
                        title = "M3 Expressive Native Controls",
                        subtitle = "M3_EXPRESSIVE_PILL · BOX · RING · BAR",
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
                                    title = "Tonal container elevation",
                                    selected = true,
                                    onClick = {},
                                )
                                ThemedRadioRow(
                                    title = "High-contrast surface outline",
                                    selected = false,
                                    onClick = {},
                                )
                            }
                            SkinSlider(
                                value = 0.65f,
                                onValueChange = {},
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(fileName = fileName)
        assertEquals(
            "Expected LinkpointTheme isLight=$expectedIsLight for palette=${palette.key} qualifiers=$qualifiers",
            expectedIsLight,
            observedIsLight,
        )
    }

    private fun renderM3ExpressiveThemedDialog(
        palette: PaletteDef,
        qualifiers: String,
        expectedIsLight: Boolean,
        fileName: String,
        highContrast: Boolean = false,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        var observedIsLight: Boolean? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = palette,
                highContrastOverride = if (highContrast) true else null,
            ) {
                observedIsLight = LocalLinkpoint.current.isLight
                ThemedDialog(
                    title = "Parcel Permissions",
                    subtitle = "Ahern Welcome Plaza · Tonal Modal",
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
                            Text("Apply")
                        }
                    },
                ) {
                    Text(
                        text = "Allow group members to rez objects and run scripts on this parcel.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        captureRootSnapshot(
            fileName = fileName,
            settleTimeMs = 300L,
            useDialogRootIfPresent = true,
        )
        assertEquals(
            "Expected LinkpointTheme isLight=$expectedIsLight for palette=${palette.key} qualifiers=$qualifiers",
            expectedIsLight,
            observedIsLight,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun renderM3ExpressiveThemedBottomSheet(
        palette: PaletteDef,
        qualifiers: String,
        expectedIsLight: Boolean,
        fileName: String,
        highContrast: Boolean = false,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        var observedIsLight: Boolean? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = palette,
                highContrastOverride = if (highContrast) true else null,
            ) {
                observedIsLight = LocalLinkpoint.current.isLight
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Region Telemetry",
                        subtitle = "Ahern · Tonal Bottom Sheet",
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
                                text = "Simulator dilation: 1.00 · Script time: 3.4 ms",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Material 3 Expressive bottom sheet renders with tonal surface hierarchy and generous rounded corners.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            fileName = fileName,
            settleTimeMs = 1000L,
            useDialogRootIfPresent = true,
        )
        assertEquals(
            "Expected LinkpointTheme isLight=$expectedIsLight for palette=${palette.key} qualifiers=$qualifiers",
            expectedIsLight,
            observedIsLight,
        )
    }

    private fun renderM3ExpressiveSnackbarOverlay(
        palette: PaletteDef,
        qualifiers: String,
        expectedIsLight: Boolean,
        fileName: String,
        highContrast: Boolean = false,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        var observedIsLight: Boolean? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = palette,
                highContrastOverride = if (highContrast) true else null,
            ) {
                observedIsLight = LocalLinkpoint.current.isLight
                val snack = remember { SnackbarHostState() }
                LaunchedEffect(Unit) {
                    val _ = snack.showSnackbar(
                        message = "Saved Material 3 Expressive preset",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Preset Manager",
                            subtitle = "Tonal Snackbar Overlay",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Active preset: Material 3 Expressive · Tonal",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    LinkpointSnackbarHost(
                        hostState = snack,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
        captureRootSnapshot(
            fileName = fileName,
            settleTimeMs = 500L,
        )
        assertEquals(
            "Expected LinkpointTheme isLight=$expectedIsLight for palette=${palette.key} qualifiers=$qualifiers",
            expectedIsLight,
            observedIsLight,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveNativeControls() {
        renderM3ExpressiveNativeControls(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_NATIVE_CONTROLS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveNativeControlsLight() {
        renderM3ExpressiveNativeControls(
            palette = materialLightPalette,
            qualifiers = "w360dp-h800dp-notnight",
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_LIGHT_NATIVE_CONTROLS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveNativeControlsHighContrast() {
        renderM3ExpressiveNativeControls(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_NATIVE_CONTROLS,
            highContrast = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveThemedDialog() {
        renderM3ExpressiveThemedDialog(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_THEMED_DIALOG,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveThemedDialogLight() {
        renderM3ExpressiveThemedDialog(
            palette = materialLightPalette,
            qualifiers = "w360dp-h800dp-notnight",
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_LIGHT_THEMED_DIALOG,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveThemedDialogHighContrast() {
        renderM3ExpressiveThemedDialog(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_THEMED_DIALOG,
            highContrast = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveThemedBottomSheet() {
        renderM3ExpressiveThemedBottomSheet(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_THEMED_BOTTOM_SHEET,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveThemedBottomSheetLight() {
        renderM3ExpressiveThemedBottomSheet(
            palette = materialLightPalette,
            qualifiers = "w360dp-h800dp-notnight",
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_LIGHT_THEMED_BOTTOM_SHEET,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveThemedBottomSheetHighContrast() {
        renderM3ExpressiveThemedBottomSheet(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_THEMED_BOTTOM_SHEET,
            highContrast = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveSnackbarOverlay() {
        renderM3ExpressiveSnackbarOverlay(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_SNACKBAR_OVERLAY,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveSnackbarOverlayLight() {
        renderM3ExpressiveSnackbarOverlay(
            palette = materialLightPalette,
            qualifiers = "w360dp-h800dp-notnight",
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_LIGHT_SNACKBAR_OVERLAY,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveSnackbarOverlayHighContrast() {
        renderM3ExpressiveSnackbarOverlay(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_SNACKBAR_OVERLAY,
            highContrast = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpM3ExpressiveDesktopFloaterWorkspaceLight() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land-notnight")
        val host = seedOnlineHost(materialLightPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(palette = materialLightPalette) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 2,500",
                    isWide = true,
                    isCompactHeight = false,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    telemetry = ShellTelemetrySummary(
                        fps = 60,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        regionMaturity = "G",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        clockText = "14:25",
                    ),
                )
                DesktopWorkspaceShell(state = state) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ThemedToolPanel(
                                title = "M3 Expressive Floater · Telemetry",
                                subtitle = "Ahern · Wide Workspace",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(0.55f),
                            ) {
                                Text(
                                    text = "Menu bar, taskbar, and floating Material 3 Expressive panel chrome.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_LIGHT_DESKTOP_WORKSPACE,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Composable
    private fun M3ExpressiveFoldableShellBody(
        title: String,
        subtitle: String,
        bodyText: String,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ThemedToolPanel(
                title = title,
                subtitle = subtitle,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = bodyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldableBook720dpM3ExpressiveShellMaterialDarkHighContrast() {
        RuntimeEnvironment.setQualifiers("w720dp-h900dp-port-night")
        val host = seedOnlineHost(materialDarkPalette)
        val hinge = HingeBoundsPx(left = 348, top = 0, right = 372, bottom = 900)
        val bookPosture = buildWindowPostureState(
            postureKind = DevicePostureKind.BOOK,
            hingeBoundsPx = hinge,
        )
        var observedIsLight: Boolean? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = materialDarkPalette,
                highContrastOverride = true,
                postureKind = DevicePostureKind.BOOK,
                hingeBoundsPx = hinge,
            ) {
                observedIsLight = LocalLinkpoint.current.isLight
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Settings",
                    subtitle = "Material 3 Expressive · Book",
                    balance = "L$ 0",
                    isWide = shouldUseWideNavChrome(availWidthDp = 720f, posture = bookPosture),
                    viewportWidthDp = 720.dp,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.MORE,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = state) {
                    M3ExpressiveFoldableShellBody(
                        title = "Foldable Book Posture",
                        subtitle = "High-Contrast Leading-Pane Clamping",
                        bodyText = "Bottom dock, top divider, and tool panel stay clear of the vertical hinge.",
                    )
                }
            }
        }
        captureRootSnapshot(
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_FOLDABLE_BOOK_720DP_MATERIAL_DARK_HIGH_CONTRAST_SHELL,
            postureKind = DevicePostureKind.BOOK,
            hingeBoundsPx = hinge,
        )
        assertEquals(
            "Expected ViewerHost palette=${materialDarkPalette.key} for foldable BOOK posture",
            materialDarkPalette.key,
            host.palette.value,
        )
        assertEquals(
            "Expected LinkpointTheme isLight=false for foldable BOOK posture",
            false,
            observedIsLight,
        )
        val _ = composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldableTabletop720dpM3ExpressiveShellMaterialDark() {
        RuntimeEnvironment.setQualifiers("w720dp-h900dp-port-night")
        val host = seedOnlineHost(materialDarkPalette)
        val hinge = HingeBoundsPx(left = 0, top = 438, right = 720, bottom = 462)
        val tabletopPosture = buildWindowPostureState(
            postureKind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = hinge,
        )
        var observedIsLight: Boolean? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = materialDarkPalette,
                postureKind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = hinge,
            ) {
                observedIsLight = LocalLinkpoint.current.isLight
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Settings",
                    subtitle = "Material 3 Expressive · Tabletop",
                    balance = "L$ 0",
                    isWide = shouldUseWideNavChrome(availWidthDp = 720f, posture = tabletopPosture),
                    viewportWidthDp = 720.dp,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.MORE,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = state) {
                    M3ExpressiveFoldableShellBody(
                        title = "Foldable Tabletop Posture",
                        subtitle = "Upper-Pane Tool Panel & Chrome",
                        bodyText = "Header chrome and content surface remain clear of the horizontal fold.",
                    )
                }
            }
        }
        captureRootSnapshot(
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_FOLDABLE_TABLETOP_720DP_MATERIAL_DARK_SHELL,
            postureKind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = hinge,
        )
        assertEquals(
            "Expected ViewerHost palette=${materialDarkPalette.key} for foldable TABLETOP posture",
            materialDarkPalette.key,
            host.palette.value,
        )
        assertEquals(
            "Expected LinkpointTheme isLight=false for foldable TABLETOP posture",
            false,
            observedIsLight,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveShellMaterialDarkRtl() {
        renderM3ExpressiveShellWithSettings(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            isWide = false,
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_RTL_SHELL,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    private fun renderM3ExpressiveAccordionSections(
        palette: PaletteDef,
        qualifiers: String,
        expectedIsLight: Boolean,
        fileName: String,
        highContrast: Boolean = false,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        var observedIsLight: Boolean? = null
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            M3ExpressiveDeterministicFixture(
                palette = palette,
                highContrastOverride = if (highContrast) true else null,
            ) {
                observedIsLight = LocalLinkpoint.current.isLight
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
                                    text = "Tonal M3 Expressive accordion body with progressive disclosure controls.",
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
        captureRootSnapshot(fileName = fileName)
        assertEquals(
            "Expected LinkpointTheme isLight=$expectedIsLight for palette=${palette.key} qualifiers=$qualifiers",
            expectedIsLight,
            observedIsLight,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveAccordionSections() {
        renderM3ExpressiveAccordionSections(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_ACCORDION_SECTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveAccordionSectionsLight() {
        renderM3ExpressiveAccordionSections(
            palette = materialLightPalette,
            qualifiers = "w360dp-h800dp-notnight",
            expectedIsLight = true,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_LIGHT_ACCORDION_SECTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpM3ExpressiveAccordionSectionsHighContrast() {
        renderM3ExpressiveAccordionSections(
            palette = materialDarkPalette,
            qualifiers = "w360dp-h800dp-night",
            expectedIsLight = false,
            fileName = M3ExpressiveVisualSnapshotSpec.SNAPSHOT_PHONE_MATERIAL_DARK_HIGH_CONTRAST_ACCORDION_SECTIONS,
            highContrast = true,
        )
    }

    private companion object {
        val AVATAR_SELF_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val AVATAR_RESIDENT_A_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val AVATAR_RESIDENT_B_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000003")
    }
}
