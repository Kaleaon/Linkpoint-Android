package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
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
        assertEquals(76, preview.unchangedCount)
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
    fun buildImportDiffPreviewExcludesOppositeSexSlidersForSameSexImport() {
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val femaleOnlyIds = setOf(105, 507, 649, 684)
        val maleOnlyIds = setOf(678, 685, 879)
        val sexRestrictedSpecs = VisualParams.EDITABLE_SLIDERS.filter { it.id in femaleOnlyIds || it.id in maleOnlyIds }

        val femaleCurrent = VisualParams.defaultParams().also { params ->
            params[maleSpec.paramIndex] = 0.toByte()
            params[heightSpec.paramIndex] = 100.toByte()
            for (spec in sexRestrictedSpecs) {
                params[spec.paramIndex] = 64.toByte()
            }
        }
        val maleCurrent = femaleCurrent.copyOf().also { params ->
            params[maleSpec.paramIndex] = 255.toByte()
        }

        val imported = buildMap {
            put(heightSpec.id, VisualParams.normalizedToWearableFloat(heightSpec, 0.85f))
            for (spec in sexRestrictedSpecs) {
                put(spec.id, VisualParams.normalizedToWearableFloat(spec, 0.90f))
            }
        }

        // Female target: 80 applicable sliders (76 unisex + 4 female-only).
        val femalePreview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "female_shape.xml",
            archetypeName = "Female",
            currentParams = femaleCurrent,
            importedParams = imported,
        )
        assertFalse(femalePreview.sexChanges)
        assertFalse(femalePreview.afterIsMale)
        assertEquals(5, femalePreview.totalChangedCount)
        assertEquals(75, femalePreview.unchangedCount)
        assertFalse("Legs should not contain male-only slider 879 for female avatar", "Legs" in femalePreview.changedByCategory)
        assertEquals(femaleOnlyIds, femalePreview.changedByCategory["Torso"].orEmpty().map { it.spec.id }.toSet())
        val femaleFiltered = BodyShapeEditorLogic.filterImportedParamsByCategories(
            femalePreview,
            femalePreview.changedByCategory.keys,
        )
        assertEquals(femaleOnlyIds + heightSpec.id, femaleFiltered.keys)

        // Male target: 79 applicable sliders (76 unisex + 3 male-only).
        val malePreview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "male_shape.xml",
            archetypeName = "Male",
            currentParams = maleCurrent,
            importedParams = imported,
        )
        assertFalse(malePreview.sexChanges)
        assertTrue(malePreview.afterIsMale)
        assertEquals(4, malePreview.totalChangedCount)
        assertEquals(75, malePreview.unchangedCount)
        assertEquals(setOf(678, 685), malePreview.changedByCategory["Torso"].orEmpty().map { it.spec.id }.toSet())
        assertEquals(setOf(879), malePreview.changedByCategory["Legs"].orEmpty().map { it.spec.id }.toSet())
        val maleFiltered = BodyShapeEditorLogic.filterImportedParamsByCategories(
            malePreview,
            malePreview.changedByCategory.keys,
        )
        assertEquals(maleOnlyIds + heightSpec.id, maleFiltered.keys)
    }

    @Test
    fun crossSexImportWithBodyCheckedVsUncheckedFiltersByEffectiveSex() {
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val torsoUnisexSpec = VisualParams.EDITABLE_SLIDERS.first {
            it.category == "Torso" && VisualParams.matchesAvatarSex(it, isMale = true) && VisualParams.matchesAvatarSex(it, isMale = false)
        }
        val femaleOnlyIds = setOf(105, 507, 649, 684)
        val maleOnlyIds = setOf(678, 685, 879)
        val sexRestrictedSpecs = VisualParams.EDITABLE_SLIDERS.filter { it.id in femaleOnlyIds || it.id in maleOnlyIds }

        val femaleCurrent = VisualParams.defaultParams().also { params ->
            params[maleSpec.paramIndex] = 0.toByte()
            params[torsoUnisexSpec.paramIndex] = 80.toByte()
            for (spec in sexRestrictedSpecs) {
                params[spec.paramIndex] = 64.toByte()
            }
        }
        val toMaleImported = buildMap {
            put(maleSpec.id, 1.0f)
            put(torsoUnisexSpec.id, VisualParams.normalizedToWearableFloat(torsoUnisexSpec, 0.85f))
            for (spec in sexRestrictedSpecs) {
                put(spec.id, VisualParams.normalizedToWearableFloat(spec, 0.90f))
            }
        }

        val toMalePreview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "to_male.xml",
            archetypeName = "Male Shape",
            currentParams = femaleCurrent,
            importedParams = toMaleImported,
        )
        assertTrue(toMalePreview.sexChanges)
        assertFalse(toMalePreview.beforeIsMale)
        assertTrue(toMalePreview.afterIsMale)
        assertEquals(5, toMalePreview.totalChangedCount) // Gender + Torso unisex + 678 + 685 + 879
        assertEquals(74, toMalePreview.unchangedCount) // 79 - 5

        // Body checked -> effective sex is Male, male-only sliders included.
        val allSelected = setOf("Body", "Torso", "Legs")
        assertTrue(BodyShapeEditorLogic.effectiveIsMale(toMalePreview, allSelected))
        assertTrue(BodyShapeEditorLogic.effectiveSexChanges(toMalePreview, allSelected))
        assertEquals(
            setOf(maleSpec.id, torsoUnisexSpec.id, 678, 685, 879),
            BodyShapeEditorLogic.filterImportedParamsByCategories(toMalePreview, allSelected).keys,
        )

        // Body unchecked -> effective sex reverts to Female, male-only sliders excluded, Legs hidden.
        val withoutBody = setOf("Torso", "Legs")
        assertFalse(BodyShapeEditorLogic.effectiveIsMale(toMalePreview, withoutBody))
        assertFalse(BodyShapeEditorLogic.effectiveSexChanges(toMalePreview, withoutBody))
        val effectiveWithoutBody = BodyShapeEditorLogic.effectiveChangedByCategory(toMalePreview, withoutBody)
        assertTrue("Body must remain visible so user can re-check it", "Body" in effectiveWithoutBody)
        assertFalse("Legs has only male-only slider 879 and must be omitted", "Legs" in effectiveWithoutBody)
        assertEquals(listOf(torsoUnisexSpec.id), effectiveWithoutBody["Torso"].orEmpty().map { it.spec.id })
        assertEquals(
            setOf(torsoUnisexSpec.id),
            BodyShapeEditorLogic.filterImportedParamsByCategories(toMalePreview, withoutBody).keys,
        )

        // Male -> Female import with Body unchecked excludes female-only sliders (105, 507, 649, 684).
        val maleCurrent = femaleCurrent.copyOf().also { it[maleSpec.paramIndex] = 255.toByte() }
        val toFemaleImported = toMaleImported + (maleSpec.id to 0.0f)
        val toFemalePreview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "to_female.xml",
            archetypeName = "Female Shape",
            currentParams = maleCurrent,
            importedParams = toFemaleImported,
        )
        assertTrue(toFemalePreview.sexChanges)
        assertTrue(toFemalePreview.beforeIsMale)
        assertFalse(toFemalePreview.afterIsMale)
        assertEquals(6, toFemalePreview.totalChangedCount) // Gender + Torso unisex + 105 + 507 + 649 + 684
        assertEquals(74, toFemalePreview.unchangedCount) // 80 - 6

        assertTrue(BodyShapeEditorLogic.effectiveIsMale(toFemalePreview, setOf("Torso")))
        assertFalse(BodyShapeEditorLogic.effectiveSexChanges(toFemalePreview, setOf("Torso")))
        assertEquals(
            setOf(torsoUnisexSpec.id),
            BodyShapeEditorLogic.filterImportedParamsByCategories(toFemalePreview, setOf("Torso")).keys,
        )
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

    @Test
    fun composeCrossSexImportUncheckingBodyHidesBannerAndSexRestrictedDiffsAndRestoresOnRecheck() {
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val torsoUnisexSpec = VisualParams.EDITABLE_SLIDERS.first {
            it.category == "Torso" && VisualParams.matchesAvatarSex(it, isMale = true) && VisualParams.matchesAvatarSex(it, isMale = false)
        }
        val pectoralsSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 685 }
        val packageSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == 879 }

        val current = VisualParams.defaultParams().also {
            it[maleSpec.paramIndex] = 0.toByte()
            it[torsoUnisexSpec.paramIndex] = 80.toByte()
            it[pectoralsSpec.paramIndex] = 64.toByte()
            it[packageSpec.paramIndex] = 64.toByte()
        }
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "cross_sex_male.xml",
            archetypeName = "Male Shape",
            currentParams = current,
            importedParams = mapOf(
                maleSpec.id to 1.0f,
                torsoUnisexSpec.id to VisualParams.normalizedToWearableFloat(torsoUnisexSpec, 0.85f),
                pectoralsSpec.id to VisualParams.normalizedToWearableFloat(pectoralsSpec, 0.90f),
                packageSpec.id to VisualParams.normalizedToWearableFloat(packageSpec, 0.90f),
            ),
        )

        var appliedCategories: Set<String>? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ShapeXmlImportPreviewSheet(
                    preview = preview,
                    onDismiss = {},
                    onApply = { appliedCategories = it },
                )
            }
        }
        composeRule.waitForIdle()

        // Initially Body is checked -> sex change banner, Legs card, and all 4 diffs are active.
        val _ = composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply")
            .assertIsEnabled()
            .assertTextContains("4", substring = true)
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_card_Legs"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_card_Legs").assertIsDisplayed()

        // Scroll back to Body and uncheck it -> banner hides, Legs card disappears, Apply count drops to 1.
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_checkbox_Body"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("shape_import_cat_card_Legs").assertDoesNotExist()
        composeRule.onNodeWithTag("shape_import_diff_row_685").assertDoesNotExist()
        composeRule.onNodeWithTag("shape_import_diff_row_879").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply")
            .assertIsEnabled()
            .assertTextContains("1", substring = true)

        // Re-check Body -> banner, Legs card (still selected), and full count of 4 are restored.
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply")
            .assertIsEnabled()
            .assertTextContains("4", substring = true)
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_card_Legs"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_card_Legs").assertIsDisplayed()

        // Uncheck Body again and Apply -> filtered params exclude Gender and male-only sliders.
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_checkbox_Body"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply").performClick()
        composeRule.waitForIdle()

        assertNotNull(appliedCategories)
        val appliedParams = BodyShapeEditorLogic.filterImportedParamsByCategories(preview, appliedCategories!!)
        assertEquals(setOf(torsoUnisexSpec.id), appliedParams.keys)
    }
}
