package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeXmlCodec
import app.linkpoint.core.scene.ShapeXmlImportResult
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
class ShapeXmlImportExportTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun onImportShapeParamsAppliesAtomicallyWithSingleUndoStepAndUpdatesDraftWearable() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555599")
        val itemId = UUID.fromString("22222222-3333-4444-5555-666666666600")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }
        val baseline = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 100.toByte()
            it[headSpec.paramIndex] = 110.toByte()
        }
        val wearable = LLWearable.createDefault(
            wearableType = WearableType.SHAPE,
            name = "Starter Shape",
            seedVisualParams = baseline,
        )

        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = baseline,
                revision = 1L,
            ),
        ).onWearableLoaded(WearableType.SHAPE, wearable, itemId = itemId)

        assertFalse(state.dirty)
        assertTrue(state.undoStack.isEmpty())

        val newHeightFloat = VisualParams.normalizedToWearableFloat(heightSpec, 0.85f)
        val newHeadFloat = VisualParams.normalizedToWearableFloat(headSpec, 0.25f)
        val imported = mapOf(
            heightSpec.id to newHeightFloat,
            headSpec.id to newHeadFloat,
        )

        state = state.onImportShapeParams(imported, itemId = itemId)
        assertTrue("Shape slot must be marked dirty after import", state.isSlotDirty(WearableType.SHAPE, itemId))
        assertTrue(state.dirty)
        assertEquals("Bulk import must push exactly one undo step", 1, state.undoStack.size)
        assertTrue(state.redoStack.isEmpty())
        assertEquals(VisualParams.writeSlider(baseline, heightSpec, 0.85f)[heightSpec.paramIndex], state.params[heightSpec.paramIndex])
        assertEquals(VisualParams.writeSlider(baseline, headSpec, 0.25f)[headSpec.paramIndex], state.params[headSpec.paramIndex])
        val draft = state.activeWearableFor(WearableType.SHAPE, itemId)
        assertNotNull(draft)
        assertEquals(newHeightFloat, draft!!.parameters.getValue(heightSpec.wearableParamId), 1e-5f)
        assertEquals(newHeadFloat, draft.parameters.getValue(headSpec.wearableParamId), 1e-5f)

        // Single undo restores the exact pre-import state.
        val undone = state.onUndo()
        assertFalse("Undo must clear dirty flag when returning to pre-import clean state", undone.dirty)
        assertEquals(100.toByte(), undone.params[heightSpec.paramIndex])
        assertEquals(110.toByte(), undone.params[headSpec.paramIndex])
        assertEquals(0, undone.undoStack.size)
        assertEquals(1, undone.redoStack.size)
    }

    @Test
    fun buildImportDiffPreviewDetectsSexChangeNoModifyAndFiltersCategories() {
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }

        val current = VisualParams.defaultParams().also {
            it[maleSpec.paramIndex] = 0.toByte() // Female
            it[heightSpec.paramIndex] = 128.toByte()
            it[headSpec.paramIndex] = 128.toByte()
        }
        val imported = mapOf(
            maleSpec.id to 1.0f, // Male -> sex change!
            heightSpec.id to VisualParams.normalizedToWearableFloat(heightSpec, 0.80f),
            headSpec.id to VisualParams.normalizedToWearableFloat(headSpec, 0.20f),
        )

        val noModifyWearable = LLWearable.createDefault(WearableType.SHAPE).copy(
            permissions = WearablePermissions(
                baseMask = WearablePermissions.PERM_COPY,
                ownerMask = WearablePermissions.PERM_COPY,
            ),
        )
        assertFalse(BodyShapeEditorLogic.isWornShapeModifiable(noModifyWearable, sessionCanModify = true))
        assertTrue(BodyShapeEditorLogic.isWornShapeModifiable(LLWearable.createDefault(WearableType.SHAPE), sessionCanModify = true))
        assertFalse(BodyShapeEditorLogic.isWornShapeModifiable(LLWearable.createDefault(WearableType.SHAPE), sessionCanModify = false))

        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "lelutka_evo_head.xml",
            archetypeName = "Lelutka Evo",
            currentParams = current,
            importedParams = imported,
            skippedNonShapeCount = 2,
            wornShapeModifiable = false,
        )

        assertEquals(3, preview.totalChangedCount)
        assertEquals(80, preview.unchangedCount)
        assertTrue("Sex change from Female to Male must be detected", preview.sexChanges)
        assertFalse(preview.beforeIsMale)
        assertTrue(preview.afterIsMale)
        assertFalse(preview.wornShapeModifiable)
        assertTrue("Body" in preview.changedByCategory)
        assertTrue("Head" in preview.changedByCategory)

        // Unchecking Body leaves only Head parameters in the filtered map.
        val headOnly = BodyShapeEditorLogic.filterImportedParamsByCategories(preview, setOf("Head"))
        assertEquals(setOf(headSpec.id), headOnly.keys)
    }

    @Test
    fun composeOfflineExportWorksWithoutMutatingDirtyOrUndoAndButtonsMeet48dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.randomUUID()
        val baseline = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 170.toByte()
        }
        host.appearanceDraft.reset(
            selfId = host.session.selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId,
                visualParams = baseline,
                revision = 1L,
            ),
        )

        var exportedXml: String? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioContent(
                    host = host,
                    exportXmlOverride = { xml -> exportedXml = xml },
                )
            }
        }
        composeRule.waitForIdle()

        val exportBtn = composeRule.onNodeWithTag("shape_export_xml")
        val importBtn = composeRule.onNodeWithTag("shape_import_xml")
        val _ = exportBtn.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = importBtn.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)

        val _ = exportBtn.performClick()
        composeRule.waitForIdle()

        assertNotNull("Export XML must produce an XML payload even while offline", exportedXml)
        val parsed = ShapeXmlCodec.importXml(exportedXml!!)
        assertTrue(parsed is ShapeXmlImportResult.Success)
        assertEquals(83, (parsed as ShapeXmlImportResult.Success).parameters.size)
        assertTrue("Export must never mutate dirtySlots", host.appearanceDraft.state.value.dirtySlots.isEmpty())
        assertTrue("Export must never mutate undoStack", host.appearanceDraft.state.value.undoStack.isEmpty())
    }

    @Test
    fun composeImportDiffPreviewAppliesSelectedCategoriesAndSingleUndoRestoresPreImportState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }
        val baseline = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 128.toByte()
            it[headSpec.paramIndex] = 128.toByte()
        }
        host.appearanceDraft.reset(
            selfId = host.session.selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId,
                visualParams = baseline,
                revision = 1L,
            ),
        )

        val targetParams = baseline.copyOf().also {
            it[heightSpec.paramIndex] = 220.toByte() // Body category
            it[headSpec.paramIndex] = 40.toByte() // Head category
        }
        val importXmlBytes = ShapeXmlCodec.exportXml(targetParams, archetypeName = "Creator Head").toByteArray(Charsets.UTF_8)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioContent(
                    host = host,
                    importXmlOverride = { deliver -> deliver("creator_head.xml", importXmlBytes) },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_import_xml").performClick()
        composeRule.waitForIdle()

        // Diff preview sheet is open with file summary and both Body and Head categories.
        val _ = composeRule.onNodeWithTag("shape_import_preview_file_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("creator_head.xml").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Head").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Uncheck Body so only Head changes apply.
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        composeRule.waitForIdle()

        val applyBtn = composeRule.onNodeWithTag("shape_import_preview_apply")
        val _ = applyBtn.assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        // Body (Height) remained untouched; Head (Head Size) updated; single undo step recorded.
        val afterImport = host.appearanceDraft.state.value
        assertEquals("Unchecked Body category must stay unchanged", 128.toByte(), afterImport.params[heightSpec.paramIndex])
        assertEquals("Checked Head category must update", 40.toByte(), afterImport.params[headSpec.paramIndex])
        assertEquals(1, afterImport.undoStack.size)

        // Tapping Undo in BodyShapeHistoryBar restores exact pre-import state.
        val _ = composeRule.onNodeWithTag("shape_undo").performClick()
        composeRule.waitForIdle()

        val afterUndo = host.appearanceDraft.state.value
        assertEquals(128.toByte(), afterUndo.params[heightSpec.paramIndex])
        assertEquals(128.toByte(), afterUndo.params[headSpec.paramIndex])
        assertFalse(afterUndo.dirty)
    }

    @Test
    fun composeMalformedXmlShowsErrorBannerAndLeavesStateUntouched() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.randomUUID()
        val baseline = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 140.toByte()
        }
        host.appearanceDraft.reset(
            selfId = host.session.selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId,
                visualParams = baseline,
                revision = 1L,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioContent(
                    host = host,
                    importXmlOverride = { deliver -> deliver("broken.xml", "<linden_genepool><broken".toByteArray()) },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_import_xml").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_xml_error_banner").assertIsDisplayed()
        assertEquals(140.toByte(), host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])
        assertFalse(host.appearanceDraft.state.value.dirty)
        assertTrue(host.appearanceDraft.state.value.undoStack.isEmpty())
    }

    @Test
    fun composeImportPreviewShowsNoModifyAndSexChangeBannersAndDisablesApplyWhenAllUnchecked() {
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val current = VisualParams.defaultParams().also {
            it[maleSpec.paramIndex] = 0.toByte()
            it[headSpec.paramIndex] = 128.toByte()
        }
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "lelutka_evo_head.xml",
            archetypeName = "Lelutka Evo",
            currentParams = current,
            importedParams = mapOf(
                maleSpec.id to 1.0f,
                headSpec.id to VisualParams.normalizedToWearableFloat(headSpec, 0.40f),
            ),
            wornShapeModifiable = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ShapeXmlImportPreviewSheet(
                    preview = preview,
                    onDismiss = {},
                    onApply = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_import_preview_no_modify_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply").assertIsEnabled()

        // Uncheck both categories -> Apply to Draft becomes disabled.
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Head").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_import_preview_apply").assertIsNotEnabled()
    }
}
