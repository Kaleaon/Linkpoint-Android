package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests verifying that wide studio sheets, inner tool panels,
 * and [LslScriptEditorDialog] opt out of the Press layout pack's 520dp reading measure on tablet
 * viewports while prose reader sheets and standard dialogs keep their 520dp cap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class TabletStudioSheetReadingMeasureComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val pressPack by lazy { LayoutPacks.byKey("press") }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun titledCreativeStudioSheetExceedsPressReadingMeasureWhileContentReaderCapsAt520dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Studio Workspace",
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("studio_sheet_body"),
                    ) {
                        Text("Studio Controls")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val studioWidth = composeRule.onNodeWithTag("studio_sheet_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected titled CREATIVE_STUDIO sheet body ($studioWidth) to exceed Press 520.dp measure",
            studioWidth > 520.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun titledContentReaderSheetKeepsPressReadingMeasureCap() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Notecard Reader",
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("reader_sheet_body"),
                    ) {
                        Text("Prose Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val readerWidth = composeRule.onNodeWithTag("reader_sheet_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected titled CONTENT_READER sheet body ($readerWidth) to stay within Press 520.dp measure",
            readerWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun buildStudioSheetInsideCreativeStudioUsesFullStudioWidthInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val obj = SimObject(
            localId = 901L,
            fullId = UUID(0L, 901L),
            parentId = 0L,
            position = Vec3(128f, 128f, 24f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            textures = TextureEntry(
                FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            ),
        )
        app.host.session.scene.putForTest(obj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Build Studio",
                    delegateHeaderFocus = true,
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                ) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = obj,
                        initialTab = BuildStudioTab.OBJECT,
                        embeddedInSheet = true,
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val tabRowWidth = composeRule.onNodeWithTag("build_studio_tab_row", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected BuildStudioSheet inner body ($tabRowWidth) to exceed Press 520.dp measure",
            tabRowWidth > 520.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun shapeXmlImportPreviewSheetCapsAtPress520dpMeasure() {
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }
        val current = VisualParams.defaultParams().also {
            it[headSpec.paramIndex] = 128.toByte()
        }
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "studio_shape.xml",
            archetypeName = "Studio Shape",
            currentParams = current,
            importedParams = mapOf(
                headSpec.id to VisualParams.normalizedToWearableFloat(headSpec, 0.45f),
            ),
            wornShapeModifiable = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ShapeXmlImportPreviewSheet(
                    preview = preview,
                    onDismiss = {},
                    onApply = {},
                )
            }
        }
        composeRule.waitForIdle()

        val listWidth = composeRule.onNodeWithTag("shape_import_preview_list", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected ShapeXmlImportPreviewSheet CONTENT_READER body ($listWidth) to stay within Press 520.dp measure",
            listWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun snapshotPreviewSheetUsesFullStudioWidthInPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                    SnapshotPreviewSheet(
                        host = app.host,
                        rawBitmap = bitmap,
                        selectedFormat = SnapshotFormat.PNG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val sheetWidth = composeRule.onNodeWithTag("snapshot_preview_sheet", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .width
            assertTrue(
                "Expected SnapshotPreviewSheet CREATIVE_STUDIO body ($sheetWidth) to exceed Press 520.dp measure",
                sheetWidth > 520.dp,
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun creativeStudioThemedDialogExceedsPress520dpMeasure() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedDialog(
                    title = "Creative Studio Dialog",
                    onDismissRequest = {},
                    archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("studio_dialog_body"),
                    ) {
                        Text("Studio Dialog Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogBodyWidth = composeRule.onNodeWithTag("studio_dialog_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected CREATIVE_STUDIO ThemedDialog body ($dialogBodyWidth) to exceed Press 520.dp measure and respect 860.dp cap",
            dialogBodyWidth > 520.dp && dialogBodyWidth <= 860.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lslScriptEditorDialogExceedsPressMeasureWhileStandardDialogCapsAt520dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scriptItem = InventoryItem(
            id = UUID.fromString("11111111-2222-4333-8444-555555555555"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            name = "Wide Tablet Script",
            assetType = 10,
            invType = 10,
            description = "",
            assetId = null,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = scriptItem,
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val editorWidth = composeRule.onNodeWithTag("lsl_source_input", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected LslScriptEditorDialog source editor ($editorWidth) to exceed Press 520.dp measure and respect 920.dp cap",
            editorWidth > 520.dp && editorWidth <= 920.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun standardThemedDialogStillCapsAtPress520dpMeasure() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                ThemedDialog(
                    title = "Standard Dialog",
                    onDismissRequest = {},
                    maxWidth = 920.dp,
                    widthFraction = 0.96f,
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .testTag("standard_dialog_body"),
                    ) {
                        Text("Standard Dialog Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogBodyWidth = composeRule.onNodeWithTag("standard_dialog_body", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Expected standard ThemedDialog body ($dialogBodyWidth) to remain capped within Press 520.dp measure",
            dialogBodyWidth <= 520.dp + 1.dp,
        )
    }
}
