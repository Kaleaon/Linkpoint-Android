package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests verifying that `NotecardEditorDialog`,
 * `CameraColorEyedropperDialog`, `WorldObjectDetailsDialog`, `LocalTexturePickerSheet`, and
 * `ProfileExtrasDialog` adopt [app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype.CREATIVE_STUDIO]
 * with two-column tablet/desktop layouts and single-column phone/compact-height fallbacks, and that
 * `ReportAbuseDialog` keeps its `540.dp` width under the Press layout pack.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CreativeStudioTwoColumnDialogsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotion() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreOsReducedMotion() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    private fun fakeResumedLifecycleOwner(): LifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    private fun samplePickHit(app: TestLinkpointApp): PickHit {
        val obj = SimObject(
            localId = 4242L,
            fullId = UUID.fromString("00000000-0000-4000-8000-000000004242"),
            parentId = 0L,
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            textures = TextureEntry(
                FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            ),
        )
        app.host.session.scene.putForTest(obj)
        return PickHit(
            obj = obj,
            distance = 4f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = obj.fullId,
        )
    }

    private fun assertSideBySidePanes(primary: DpRect, secondary: DpRect, label: String) {
        assertTrue(
            "Expected $label panes side by side (secondary.left=${secondary.left} >= primary.right=${primary.right} - 1.dp)",
            secondary.left >= primary.right - 1.dp,
        )
        assertTrue(
            "Expected $label panes horizontally aligned (|primary.top=${primary.top} - secondary.top=${secondary.top}| < 32.dp)",
            kotlin.math.abs((primary.top - secondary.top).value) < 32f,
        )
    }

    private fun assertStackedPanes(primary: DpRect, secondary: DpRect, label: String) {
        assertTrue(
            "Expected $label panes stacked vertically (secondary.top=${secondary.top} >= primary.bottom=${primary.bottom} - 1.dp)",
            secondary.top >= primary.bottom - 1.dp,
        )
    }

    @Test
    fun notecardEditorDialogExpandsAndUsesTwoColumnsOnWideTabletInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.Create(folderId = UUID.randomUUID()),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("notecard_editor_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected NotecardEditorDialog width (${dialogBounds.width}) > 560.dp and <= 860.dp in Press",
            dialogBounds.width > 560.dp && dialogBounds.width <= 860.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("notecard_editor_body_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("notecard_editor_metadata_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(primary, secondary, "NotecardEditorDialog")
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun notecardEditorDialogUsesTablet720dpWidthAndTwoColumnsInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.Create(folderId = UUID.randomUUID()),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("notecard_editor_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected NotecardEditorDialog tablet width (${dialogBounds.width}) > 560.dp and <= 720.dp in Press",
            dialogBounds.width > 560.dp && dialogBounds.width <= 720.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("notecard_editor_body_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("notecard_editor_metadata_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(primary, secondary, "NotecardEditorDialog (800dp)")
    }

    @Test
    fun cameraColorEyedropperDialogExpandsAndUsesTwoColumnsOnWideTabletInPress() {
        val lifecycleOwner = fakeResumedLifecycleOwner()
        val stubBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, onBound, _ ->
            onBound(
                object : CameraColorSessionHandle {
                    override val hasTorch: Boolean = false
                    override fun setTorchEnabled(enabled: Boolean) = Unit
                },
            )
            ({})
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    CameraColorEyedropperDialog(
                        hasCameraHardware = true,
                        cameraPermissionGranted = true,
                        cameraPermissionDenied = false,
                        onRequestCameraPermission = {},
                        onColorSelected = {},
                        onDismiss = {},
                        cameraSessionBinder = stubBinder,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("camera_color_eyedropper_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected CameraColorEyedropperDialog width (${dialogBounds.width}) > 560.dp and <= 860.dp in Press",
            dialogBounds.width > 560.dp && dialogBounds.width <= 860.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("camera_eyedropper_viewfinder_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("camera_eyedropper_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(primary, secondary, "CameraColorEyedropperDialog")
    }

    @Test
    fun worldObjectDetailsDialogExpandsAndUsesTwoColumnsOnWideTabletInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hit = samplePickHit(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ObjectDetailsDialog(
                    host = app.host,
                    hit = hit,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("world_object_details_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected WorldObjectDetailsDialog width (${dialogBounds.width}) > 560.dp and <= 860.dp in Press",
            dialogBounds.width > 560.dp && dialogBounds.width <= 860.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("object_dialog_summary_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("object_dialog_actions_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(primary, secondary, "WorldObjectDetailsDialog")
    }

    @Test
    fun localTexturePickerSheetExpandsAndUsesTwoColumnsOnWideTabletInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val registry = LocalTextureRegistry()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                LocalTexturePickerSheet(
                    host = app.host,
                    onApplyLocalTexture = { true },
                    onPromoteToUpload = null,
                    onDismiss = {},
                    textureStore = registry,
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("local_texture_picker_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected LocalTexturePickerSheet width (${sheetBounds.width}) > 560.dp and <= 860.dp in Press",
            sheetBounds.width > 560.dp && sheetBounds.width <= 860.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("local_texture_picker_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("local_texture_picker_previews_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(primary, secondary, "LocalTexturePickerSheet")
    }

    @Test
    fun profileExtrasDialogExpandsAndUsesTwoColumnsOnWideTabletInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val residentId = UUID.fromString("20000000-0000-4000-8000-000000000099")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ProfileExtrasDialog(
                    host = app.host,
                    id = residentId,
                    name = "Test Resident",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("profile_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ProfileExtrasDialog width (${dialogBounds.width}) > 560.dp and <= 860.dp in Press",
            dialogBounds.width > 560.dp && dialogBounds.width <= 860.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("profile_tab_content_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("profile_actions_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(primary, secondary, "ProfileExtrasDialog")
    }

    @Test
    fun reportAbuseDialogKeeps540dpWidthInPressWithoutClampingTo520dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val target = ViewerHost.AbuseReportTarget(
            abuserId = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            abuserName = "Griefer Resident",
            regionName = "Sandbox",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ReportAbuseDialog(
                    host = app.host,
                    target = target,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("report_abuse_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ReportAbuseDialog width (${dialogBounds.width}) > 520.dp and <= 540.dp in Press",
            dialogBounds.width > 520.dp + 1.dp && dialogBounds.width <= 540.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun creativeStudioDialogsFallBackToSingleColumnOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hit = samplePickHit(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ObjectDetailsDialog(
                    host = app.host,
                    hit = hit,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("world_object_details_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected phone dialog width (${dialogBounds.width}) <= 460.dp",
            dialogBounds.width <= 460.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("object_dialog_summary_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("object_dialog_actions_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(primary, secondary, "WorldObjectDetailsDialog (phone)")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun creativeStudioDialogsFallBackToSingleColumnOnCompactHeight() {
        val lifecycleOwner = fakeResumedLifecycleOwner()
        val stubBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, onBound, _ ->
            onBound(
                object : CameraColorSessionHandle {
                    override val hasTorch: Boolean = false
                    override fun setTorchEnabled(enabled: Boolean) = Unit
                },
            )
            ({})
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    CameraColorEyedropperDialog(
                        hasCameraHardware = true,
                        cameraPermissionGranted = true,
                        cameraPermissionDenied = false,
                        onRequestCameraPermission = {},
                        onColorSelected = {},
                        onDismiss = {},
                        cameraSessionBinder = stubBinder,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("camera_color_eyedropper_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected compact-height dialog width (${dialogBounds.width}) <= 460.dp",
            dialogBounds.width <= 460.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("camera_eyedropper_viewfinder_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("camera_eyedropper_controls_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(primary, secondary, "CameraColorEyedropperDialog (compact height)")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun notecardEditorDialogFallsBackToSingleColumnOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                NotecardEditorDialog(
                    host = app.host,
                    mode = NotecardEditMode.Create(folderId = UUID.randomUUID()),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("notecard_editor_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected phone NotecardEditorDialog width (${dialogBounds.width}) <= 460.dp",
            dialogBounds.width <= 460.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("notecard_editor_body_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("notecard_editor_metadata_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(primary, secondary, "NotecardEditorDialog (phone)")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun localTexturePickerSheetFallsBackToSingleColumnOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val registry = LocalTextureRegistry()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                LocalTexturePickerSheet(
                    host = app.host,
                    onApplyLocalTexture = { true },
                    onPromoteToUpload = null,
                    onDismiss = {},
                    textureStore = registry,
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("local_texture_picker_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected phone LocalTexturePickerSheet width (${sheetBounds.width}) <= 460.dp",
            sheetBounds.width <= 460.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("local_texture_picker_controls_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("local_texture_picker_previews_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(primary, secondary, "LocalTexturePickerSheet (phone)")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun profileExtrasDialogFallsBackToSingleColumnOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val residentId = UUID.fromString("20000000-0000-4000-8000-000000000099")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ProfileExtrasDialog(
                    host = app.host,
                    id = residentId,
                    name = "Test Resident",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("profile_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected phone ProfileExtrasDialog width (${dialogBounds.width}) <= 460.dp",
            dialogBounds.width <= 460.dp + 1.dp,
        )

        val primary = composeRule.onNodeWithTag("profile_tab_content_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("profile_actions_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(primary, secondary, "ProfileExtrasDialog (phone)")
    }
}
