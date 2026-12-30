package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.TimeZone
import java.util.UUID

object ResponsiveLayoutsVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "ResponsiveLayoutsVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone320dpAppearanceBottomSheet",
        "compactPhone320dpInventoryCreateMenuBottomSheet",
        "compactPhone320dpNotecardBottomSheet",
        "compactPhone360dpAppearanceBottomSheet",
        "compactPhone360dpFontScale200AppearanceBottomSheet",
        "compactPhone360dpFontScale200InventoryCreateMenuBottomSheet",
        "compactPhone360dpFontScale200NotecardBottomSheet",
        "compactPhone360dpInventoryCreateMenuBottomSheet",
        "compactPhone360dpMoreScreen",
        "compactPhone360dpNotecardBottomSheet",
        "compactPhone360dpSettingsScreen",
        "desktop1440dpWideSplitHostSettingsScreen",
        "desktop1440dpWorkspaceWithCanonicalFloaters",
        "foldable600dpTabletopPostureBothHorizontalSplitHost",
        "foldable720dpBookPostureSplitHost",
        "foldable720dpTabletopPostureCockpitPane",
        "phone320dp_appearance_sheet",
        "phone320dp_inventory_create_menu_sheet",
        "phone320dp_notecard_reader_sheet",
        "phone320dp_radar_alerts_sheet",
        "phone360dpFontScale200_appearance_sheet",
        "phone360dpFontScale200_inventory_create_menu_sheet",
        "phone360dpFontScale200_notecard_reader_sheet",
        "phone360dpFontScale200_radar_alerts_sheet",
        "phone360dp_appearance_sheet",
        "phone360dp_inventory_create_menu_sheet",
        "phone360dp_notecard_reader_sheet",
        "phone360dp_radar_alerts_sheet",
        "standardPhone412dpAppearanceBottomSheet",
        "standardPhone412dpNotecardBottomSheet",
        "tablet1024dpFontScale150SettingsScreen",
        "tablet1024dpFontScale150WideSplitHost",
        "tablet1024dpNotecardCenteredModal",
        "tablet1024dpPressSettingsScreen",
        "tablet1024dpWideSplitHostRadarMapPane",
        "tablet1280dpNoticesScreen",
        "tablet1280dpSettingsScreen",
        "tablet1280dpWideSplitHostChatScreen",
        "tabletPortrait800dpChatScreen",
        "tabletPortrait800dpSettingsScreen",
        "tabletPortrait840dpNoticesScreen",
        "tabletPortrait840dpWideSplitHost",
    ) + ModalSheetVisualSnapshotSpec.REQUIRED_PHONE_BUCKETS.flatMap { bucket ->
        ModalSheetVisualSnapshotSpec.REQUIRED_SHEETS.map { sheetId ->
            "${bucket}_$sheetId"
        }
    },
)

/**
 * Shared specification for modal bottom sheet Roborazzi snapshots and layout invariant coverage
 * across phone viewports (`320dp`, `360dp`, and `360dp` at `2.0x` font scale).
 */
object ModalSheetVisualSnapshotSpec {
    const val SNAPSHOT_PREFIX = "app.linkpoint.viewer.ui.ResponsiveLayoutsVisualSnapshotTest"

    const val SHEET_NOTECARD_READER = "notecard_reader_sheet"
    const val SHEET_APPEARANCE = "appearance_sheet"
    const val SHEET_INVENTORY_CREATE_MENU = "inventory_create_menu_sheet"
    const val SHEET_RADAR_ALERTS = "radar_alerts_sheet"

    const val BUCKET_PHONE_320DP = "phone320dp"
    const val BUCKET_PHONE_360DP = "phone360dp"
    const val BUCKET_PHONE_360DP_FONT_SCALE_200 = "phone360dpFontScale200"

    val REQUIRED_SHEETS: List<String> = listOf(
        SHEET_NOTECARD_READER,
        SHEET_APPEARANCE,
        SHEET_INVENTORY_CREATE_MENU,
        SHEET_RADAR_ALERTS,
    )

    val REQUIRED_PHONE_BUCKETS: List<String> = listOf(
        BUCKET_PHONE_320DP,
        BUCKET_PHONE_360DP,
        BUCKET_PHONE_360DP_FONT_SCALE_200,
    )

    fun snapshotFileName(bucket: String, sheetId: String): String = "$SNAPSHOT_PREFIX.${bucket}_$sheetId.png"
}

/**
 * Deterministic Roborazzi visual snapshot tests across phone, foldable, and tablet form factors.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35 and native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) for phone/tablet captures and
 *   the strict 0.2% desktop threshold (`changeThreshold = 0.002f`) for `1440x900` desktop captures
 *   to absorb sub-pixel font antialiasing differences while catching layout clipping, spacing,
 *   posture, and desktop chrome regressions.
 *
 * Local commands:
 * - Record / update golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResponsiveLayoutsVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private lateinit var previousTimeZone: TimeZone

    private val pressPack by lazy { LayoutPacks.byKey("press") }

    @Before
    fun pinUtcTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreTimeZone() {
        RuntimeEnvironment.setFontScale(1.0f)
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
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureRootSnapshot(settleTimeMs: Long = 0L) {
        advanceDeterministicFrames(settleTimeMs = settleTimeMs)
        val configName = ResponsiveLayoutsVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = true,
        )
    }

    private fun captureAndAssertModalSheetInvariants(
        surfaceId: String,
        surfaceDisplayName: String,
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float = 1.0f,
        settleTimeMs: Long = 1000L,
    ) {
        advanceDeterministicFrames(settleTimeMs = settleTimeMs)
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = surfaceId,
            surfaceDisplayName = surfaceDisplayName,
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
            useDialogRootIfPresent = true,
        )
        assertTrue(
            "Expected zero layout invariant violations on $surfaceId ($configName), got ${violations.size}:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.isEmpty(),
        )
        composeRule.onRoot().captureRoboImage(
            roborazziOptions = VisualSnapshotTestSupport.DEFAULT_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSettingsScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMoreScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MoreScreen(host = app.host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpNotecardBottomSheet() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-1",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world from Linkpoint responsive snapshot coverage.",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        captureAndAssertModalSheetInvariants(
            surfaceId = "notecard_reader_sheet",
            surfaceDisplayName = "NotecardReaderBottomSheet",
            configName = "standard_phone_412dp_notecard_sheet",
            viewportWidthDp = 412f,
            viewportHeightDp = 915f,
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpAppearanceBottomSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        captureAndAssertModalSheetInvariants(
            surfaceId = "appearance_sheet",
            surfaceDisplayName = "AppearanceBottomSheet",
            configName = "standard_phone_412dp_appearance_sheet",
            viewportWidthDp = 412f,
            viewportHeightDp = 915f,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactPhone320dpNotecardBottomSheet() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-320",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world from Linkpoint responsive snapshot coverage.",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        captureAndAssertModalSheetInvariants(
            surfaceId = "notecard_reader_sheet",
            surfaceDisplayName = "NotecardReaderBottomSheet",
            configName = "compact_phone_320dp_notecard_sheet",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactPhone320dpAppearanceBottomSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        captureAndAssertModalSheetInvariants(
            surfaceId = "appearance_sheet",
            surfaceDisplayName = "AppearanceBottomSheet",
            configName = "compact_phone_320dp_appearance_sheet",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactPhone320dpInventoryCreateMenuBottomSheet() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryCreateMenuBottomSheet(
                    folderId = UUID(0L, 1L),
                    folderName = "Clothing",
                    initialPage = InventoryCreateMenuPage.ROOT,
                    onDismiss = {},
                    onNewFolder = {},
                    onNewNotecard = {},
                    onNewScript = {},
                    onCreateWearable = { _, _ -> },
                    onUploadLocalAsset = {},
                )
            }
        }
        captureAndAssertModalSheetInvariants(
            surfaceId = "inventory_create_menu_sheet",
            surfaceDisplayName = "InventoryCreateMenuBottomSheet",
            configName = "compact_phone_320dp_inventory_create_menu_sheet",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpNotecardBottomSheet() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-360",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world from Linkpoint responsive snapshot coverage.",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        captureAndAssertModalSheetInvariants(
            surfaceId = "notecard_reader_sheet",
            surfaceDisplayName = "NotecardReaderBottomSheet",
            configName = "compact_phone_360dp_notecard_sheet",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAppearanceBottomSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        captureAndAssertModalSheetInvariants(
            surfaceId = "appearance_sheet",
            surfaceDisplayName = "AppearanceBottomSheet",
            configName = "compact_phone_360dp_appearance_sheet",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpInventoryCreateMenuBottomSheet() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryCreateMenuBottomSheet(
                    folderId = UUID(0L, 1L),
                    folderName = "Clothing",
                    initialPage = InventoryCreateMenuPage.ROOT,
                    onDismiss = {},
                    onNewFolder = {},
                    onNewNotecard = {},
                    onNewScript = {},
                    onCreateWearable = { _, _ -> },
                    onUploadLocalAsset = {},
                )
            }
        }
        captureAndAssertModalSheetInvariants(
            surfaceId = "inventory_create_menu_sheet",
            surfaceDisplayName = "InventoryCreateMenuBottomSheet",
            configName = "compact_phone_360dp_inventory_create_menu_sheet",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpFontScale200NotecardBottomSheet() {
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        NotecardReaderBottomSheet(
                            notecardKey = "note-360-2x",
                            title = "Welcome Note",
                            loading = false,
                            error = null,
                            body = "Hello world from Linkpoint responsive snapshot coverage.",
                            embeddedItems = emptyList(),
                            canEdit = false,
                            onDismiss = {},
                            onRetryLoad = {},
                            onEdit = {},
                            onTeleportSlurl = {},
                            onCopyItem = {},
                        )
                    }
                }
            }
            captureAndAssertModalSheetInvariants(
                surfaceId = "notecard_reader_sheet",
                surfaceDisplayName = "NotecardReaderBottomSheet",
                configName = "compact_phone_360dp_font_scale_2.0x_notecard_sheet",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 2.0f,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpFontScale200AppearanceBottomSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        AppearanceBottomSheet(host = app.host, onDismiss = {})
                    }
                }
            }
            captureAndAssertModalSheetInvariants(
                surfaceId = "appearance_sheet",
                surfaceDisplayName = "AppearanceBottomSheet",
                configName = "compact_phone_360dp_font_scale_2.0x_appearance_sheet",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 2.0f,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpFontScale200InventoryCreateMenuBottomSheet() {
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        InventoryCreateMenuBottomSheet(
                            folderId = UUID(0L, 1L),
                            folderName = "Clothing",
                            initialPage = InventoryCreateMenuPage.ROOT,
                            onDismiss = {},
                            onNewFolder = {},
                            onNewNotecard = {},
                            onNewScript = {},
                            onCreateWearable = { _, _ -> },
                            onUploadLocalAsset = {},
                        )
                    }
                }
            }
            captureAndAssertModalSheetInvariants(
                surfaceId = "inventory_create_menu_sheet",
                surfaceDisplayName = "InventoryCreateMenuBottomSheet",
                configName = "compact_phone_360dp_font_scale_2.0x_inventory_create_menu_sheet",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 2.0f,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldable720dpBookPostureSplitHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val snack = remember { SnackbarHostState() }
                    val activeLayout = LocalLinkpointLayout.current
                    val activeLook = LocalLinkpointLook.current
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isWide = shouldUseWideNavChrome(
                            availWidthDp = maxWidth.value,
                            posture = bookPosture,
                        )
                        val chromeState = ShellChromeState(
                            title = "Inventory",
                            subtitle = "Resident",
                            balance = "L$ 0",
                            isWide = isWide,
                            snack = snack,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.INVENTORY,
                            onSelectDestination = {},
                            layout = activeLayout,
                            look = activeLook,
                        )
                        LinkpointNavChromeShell(
                            navChrome = activeLayout.navChrome,
                            state = chromeState,
                        ) {
                            var containerOrigin by remember { mutableStateOf(Offset.Zero) }
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { coords ->
                                        containerOrigin = coords.positionInWindow()
                                    },
                            ) {
                                NonWorldSplitHost(
                                    host = app.host,
                                    destination = NavDestination.INVENTORY,
                                    splitMode = SplitCockpitMode.BOOK,
                                    posture = bookPosture,
                                    containerOriginInWindow = containerOrigin,
                                    containerWidthPx = constraints.maxWidth.toFloat(),
                                    containerHeightPx = constraints.maxHeight.toFloat(),
                                    paneMode = PersistentSidePaneMode.BOTH,
                                    onCyclePaneMode = {},
                                    onSelectPaneMode = {},
                                    sidePaneVisible = true,
                                ) {
                                    Text("Inventory Primary")
                                }
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldable600dpTabletopPostureBothHorizontalSplitHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.FRIENDS,
                        splitMode = SplitCockpitMode.TABLETOP,
                        posture = tabletopPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 600f,
                        containerHeightPx = 800f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Text("Friends Primary Tabletop")
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldable720dpTabletopPostureCockpitPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AdaptiveSplitCockpitPane(
                        host = app.host,
                        selected = SplitCockpitPane.CHAT,
                        onSelect = {},
                        onCollapse = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPressSettingsScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                SettingsScreen(host = app.host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpWideSplitHostRadarMapPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.MORE,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                ) {
                    Text("Primary More Pane")
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpNotecardCenteredModal() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "note-1",
                    title = "Welcome Note",
                    loading = false,
                    error = null,
                    body = "Hello world from Linkpoint responsive snapshot coverage.",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpSettingsScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpChatScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host = app.host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpWideSplitHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.MORE,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 840f,
                    containerHeightPx = 1200f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                ) {
                    SettingsScreen(host = app.host)
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpNoticesScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NoticesScreen(host = app.host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun tablet1280dpWideSplitHostChatScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.CHAT,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1280f,
                    containerHeightPx = 800f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                ) {
                    ChatScreen(host = app.host)
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun tablet1280dpSettingsScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun tablet1280dpNoticesScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NoticesScreen(host = app.host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpFontScale150SettingsScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SettingsScreen(host = app.host)
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpFontScale150WideSplitHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.MORE,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 1024f,
                        containerHeightPx = 768f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        NoticesScreen(host = app.host)
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun verifyAndSnapshotModalSheetsForPhoneConfig(
        bucket: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sheets = ModalSheetVisualSnapshotSpec.REQUIRED_SHEETS
        val deterministicFolderId = UUID.fromString("00000000-0000-0000-0000-000000000042")
        RuntimeEnvironment.setFontScale(fontScale)
        try {
            composeRule.mainClock.autoAdvance = false

            var activeSheet by mutableStateOf(sheets.first())
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                    LocalReduceMotionPreference provides true,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        key(activeSheet) {
                            when (activeSheet) {
                                ModalSheetVisualSnapshotSpec.SHEET_NOTECARD_READER -> {
                                    NotecardReaderBottomSheet(
                                        notecardKey = "note-1",
                                        title = "Welcome Note",
                                        loading = false,
                                        error = null,
                                        body = "Hello world from Linkpoint responsive snapshot coverage.",
                                        embeddedItems = emptyList(),
                                        canEdit = false,
                                        onDismiss = {},
                                        onRetryLoad = {},
                                        onEdit = {},
                                        onTeleportSlurl = {},
                                        onCopyItem = {},
                                    )
                                }

                                ModalSheetVisualSnapshotSpec.SHEET_APPEARANCE -> {
                                    AppearanceBottomSheet(host = app.host, onDismiss = {})
                                }

                                ModalSheetVisualSnapshotSpec.SHEET_INVENTORY_CREATE_MENU -> {
                                    InventoryCreateMenuBottomSheet(
                                        folderId = deterministicFolderId,
                                        folderName = "My Inventory",
                                        initialPage = InventoryCreateMenuPage.ROOT,
                                        onDismiss = {},
                                        onNewFolder = {},
                                        onNewNotecard = {},
                                        onNewScript = {},
                                        onCreateWearable = { _, _ -> },
                                        onUploadLocalAsset = {},
                                    )
                                }

                                ModalSheetVisualSnapshotSpec.SHEET_RADAR_ALERTS -> {
                                    RadarPresenceAlertsBottomSheet(
                                        chatRangeEnabled = true,
                                        onChatRangeChange = {},
                                        drawDistanceEnabled = true,
                                        onDrawDistanceChange = {},
                                        regionEnabled = false,
                                        onRegionChange = {},
                                        localChatEnabled = true,
                                        onLocalChatChange = {},
                                        toastEnabled = true,
                                        onToastChange = {},
                                        soundEnabled = false,
                                        onSoundChange = {},
                                        backgroundEnabled = false,
                                        onBackgroundChange = {},
                                        onDismiss = {},
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val allViolations = mutableListOf<String>()
            for ((index, sheetId) in sheets.withIndex()) {
                if (index > 0) {
                    composeRule.runOnUiThread { activeSheet = sheetId }
                }
                ShadowLooper.idleMainLooper()
                advanceDeterministicFrames(frameCount = 4)
                ShadowLooper.idleMainLooper()
                advanceDeterministicFrames(frameCount = 6, settleTimeMs = 1500L)
                ShadowLooper.idleMainLooper()

                val config = FormFactorMatrixConfig(
                    name = bucket,
                    viewportWidthDp = viewportWidthDp,
                    viewportHeightDp = viewportHeightDp,
                    postureKind = DevicePostureKind.FLAT,
                    fontScale = fontScale,
                    useSplitHost = false,
                )
                val rootTag = when (sheetId) {
                    ModalSheetVisualSnapshotSpec.SHEET_INVENTORY_CREATE_MENU -> "inventory_create_menu_sheet"
                    ModalSheetVisualSnapshotSpec.SHEET_RADAR_ALERTS -> "radar_alerts_sheet"
                    else -> null
                }
                val violations = LayoutInvariantChecker.collectViolationsForStandaloneRoot(
                    composeRule = composeRule,
                    screenId = sheetId,
                    screenDisplayName = sheetId,
                    config = config,
                    rootTag = rootTag,
                )
                for (v in violations) {
                    allViolations += v.formatMessage()
                }

                val snapshotFile = File(
                    roborazziSystemPropertyOutputDirectory(),
                    ModalSheetVisualSnapshotSpec.snapshotFileName(bucket = bucket, sheetId = sheetId),
                )
                composeRule.onRoot().captureRoboImage(
                    file = snapshotFile,
                    roborazziOptions = VisualSnapshotTestSupport.DEFAULT_SNAPSHOT_OPTIONS,
                )
            }

            assertTrue(
                "Expected zero layout invariant violations for modal bottom sheets in bucket '$bucket'; got ${allViolations.size}:\n" +
                    allViolations.joinToString("\n"),
                allViolations.isEmpty(),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun phone320dpModalBottomSheetsRespectInvariantsAndSnapshot() {
        verifyAndSnapshotModalSheetsForPhoneConfig(
            bucket = ModalSheetVisualSnapshotSpec.BUCKET_PHONE_320DP,
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dpModalBottomSheetsRespectInvariantsAndSnapshot() {
        verifyAndSnapshotModalSheetsForPhoneConfig(
            bucket = ModalSheetVisualSnapshotSpec.BUCKET_PHONE_360DP,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dpFontScale200ModalBottomSheetsRespectInvariantsAndSnapshot() {
        verifyAndSnapshotModalSheetsForPhoneConfig(
            bucket = ModalSheetVisualSnapshotSpec.BUCKET_PHONE_360DP_FONT_SCALE_200,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 2.0f,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpWorkspaceWithCanonicalFloaters() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            desktopHost.updateLayoutViewport(1440, 828)
            for (def in LpLayoutModel.REGISTRY) {
                if (!def.bridgeExtra && def.id != "world_3d") {
                    desktopHost.closeLayoutPanel(def.id)
                }
            }
            desktopHost.floatLayoutPanel("friends", LpRect(xDp = 16, yDp = 16, widthDp = 340, heightDp = 380))
            desktopHost.floatLayoutPanel("chat", LpRect(xDp = 16, yDp = 420, widthDp = 460, heightDp = 320))
            desktopHost.floatLayoutPanel("radar", LpRect(xDp = 520, yDp = 16, widthDp = 340, heightDp = 340))
            desktopHost.floatLayoutPanel("inventory", LpRect(xDp = 1056, yDp = 16, widthDp = 346, heightDp = 400))
            desktopHost.floatLayoutPanel("diagnostics", LpRect(xDp = 1056, yDp = 432, widthDp = 346, heightDp = 360))

            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    val layoutState by desktopHost.layoutState.collectAsStateWithLifecycle()
                    val floaters = remember(layoutState) {
                        buildDesktopFloatersFromLayout(layoutState = layoutState)
                    }
                    val chromeState = ShellChromeState(
                        title = "Ahern",
                        subtitle = "Resident",
                        balance = "L$ 2,500",
                        isWide = true,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = desktopHost,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        telemetry = ShellTelemetrySummary(
                            fps = 60,
                            simStatus = "SIM OK",
                            regionName = "Ahern",
                            regionMaturity = "G",
                            connectionState = ConnectionState.CONNECTED,
                        ),
                        desktopChrome = DesktopChromeState(
                            enabled = true,
                            floaters = floaters,
                            clockText = "14:25",
                        ),
                        splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                    )
                    DesktopWorkspaceShell(state = chromeState) {
                        DesktopFloatersHost(
                            host = desktopHost,
                            mountWorldViewport = true,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.background),
                                )
                            },
                            showMinimisedTray = false,
                            panelContentOverride = { panelId ->
                                Text(
                                    text = "Desktop Floater: $panelId",
                                    modifier = Modifier.padding(12.dp),
                                )
                            },
                        )
                    }
                }
            }
            captureRootSnapshot()
        } finally {
            desktopHost.close()
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpWideSplitHostSettingsScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NonWorldSplitHost(
                    host = app.host,
                    destination = NavDestination.MORE,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1440f,
                    containerHeightPx = 900f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                ) {
                    SettingsScreen(host = app.host)
                }
            }
        }
        captureRootSnapshot()
    }
}
