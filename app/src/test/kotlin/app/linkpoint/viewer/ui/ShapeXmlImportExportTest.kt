package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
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
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShapeXmlImportExportTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

        // Body checked -> effective sex is Male, male-only sliders included and female-only excluded.
        val allSelected = setOf("Body", "Torso", "Legs")
        assertTrue(BodyShapeEditorLogic.effectiveIsMale(toMalePreview, allSelected))
        assertTrue(BodyShapeEditorLogic.effectiveSexChanges(toMalePreview, allSelected))
        val effectiveToMaleWithBody = BodyShapeEditorLogic.effectiveChangedByCategory(toMalePreview, allSelected)
        assertEquals(
            setOf(torsoUnisexSpec.id, 678, 685),
            effectiveToMaleWithBody["Torso"].orEmpty().map { it.spec.id }.toSet(),
        )
        assertEquals(
            setOf(879),
            effectiveToMaleWithBody["Legs"].orEmpty().map { it.spec.id }.toSet(),
        )
        assertEquals(
            setOf(maleSpec.id, torsoUnisexSpec.id, 678, 685, 879),
            BodyShapeEditorLogic.filterImportedParamsByCategories(toMalePreview, allSelected).keys,
        )

        // Body unchecked -> effective sex reverts to Female: male-only sliders & Legs hidden,
        // while current-sex female-only Torso sliders (105, 507, 649, 684) appear and apply.
        val withoutBody = setOf("Torso", "Legs")
        assertFalse(BodyShapeEditorLogic.effectiveIsMale(toMalePreview, withoutBody))
        assertFalse(BodyShapeEditorLogic.effectiveSexChanges(toMalePreview, withoutBody))
        val effectiveWithoutBody = BodyShapeEditorLogic.effectiveChangedByCategory(toMalePreview, withoutBody)
        assertTrue("Body must remain visible so user can re-check it", "Body" in effectiveWithoutBody)
        assertFalse("Legs has only male-only slider 879 and must be omitted", "Legs" in effectiveWithoutBody)
        assertEquals(
            femaleOnlyIds + torsoUnisexSpec.id,
            effectiveWithoutBody["Torso"].orEmpty().map { it.spec.id }.toSet(),
        )
        assertEquals(
            femaleOnlyIds + torsoUnisexSpec.id,
            BodyShapeEditorLogic.filterImportedParamsByCategories(toMalePreview, withoutBody).keys,
        )

        // Male -> Female import: Body checked hides Legs (only 879) and male-only sliders;
        // Body unchecked reveals Legs (879) and male-only Torso sliders (678, 685) while excluding female-only sliders.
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

        // Body checked -> effective sex is Female: Legs hidden, female-only Torso sliders included.
        assertFalse(BodyShapeEditorLogic.effectiveIsMale(toFemalePreview, allSelected))
        assertTrue(BodyShapeEditorLogic.effectiveSexChanges(toFemalePreview, allSelected))
        val effectiveToFemaleWithBody = BodyShapeEditorLogic.effectiveChangedByCategory(toFemalePreview, allSelected)
        assertFalse("Legs has only male-only slider 879 and must be hidden while Body is checked", "Legs" in effectiveToFemaleWithBody)
        assertEquals(
            femaleOnlyIds + torsoUnisexSpec.id,
            effectiveToFemaleWithBody["Torso"].orEmpty().map { it.spec.id }.toSet(),
        )
        assertEquals(
            femaleOnlyIds + maleSpec.id + torsoUnisexSpec.id,
            BodyShapeEditorLogic.filterImportedParamsByCategories(toFemalePreview, allSelected).keys,
        )

        // Body unchecked -> effective sex reverts to Male: Legs (879) and male-only Torso (678, 685) appear and apply.
        assertTrue(BodyShapeEditorLogic.effectiveIsMale(toFemalePreview, withoutBody))
        assertFalse(BodyShapeEditorLogic.effectiveSexChanges(toFemalePreview, withoutBody))
        val effectiveToFemaleWithoutBody = BodyShapeEditorLogic.effectiveChangedByCategory(toFemalePreview, withoutBody)
        assertTrue("Legs must appear when Body is unchecked for a Male avatar", "Legs" in effectiveToFemaleWithoutBody)
        assertEquals(
            setOf(879),
            effectiveToFemaleWithoutBody["Legs"].orEmpty().map { it.spec.id }.toSet(),
        )
        assertEquals(
            setOf(torsoUnisexSpec.id, 678, 685),
            effectiveToFemaleWithoutBody["Torso"].orEmpty().map { it.spec.id }.toSet(),
        )
        assertEquals(
            maleOnlyIds + torsoUnisexSpec.id,
            BodyShapeEditorLogic.filterImportedParamsByCategories(toFemalePreview, withoutBody).keys,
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

        val _ = composeRule.onNodeWithTag("shape_header_overflow_button").assertIsDisplayed().performClick()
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

        val _ = composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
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

        val _ = composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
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
        val femaleOnlyIds = setOf(105, 507, 649, 684)
        val maleOnlyIds = setOf(678, 685, 879)
        val femaleOnlySpecs = VisualParams.EDITABLE_SLIDERS.filter { it.id in femaleOnlyIds }
        val maleOnlySpecs = VisualParams.EDITABLE_SLIDERS.filter { it.id in maleOnlyIds }

        val current = VisualParams.defaultParams().also { params ->
            params[maleSpec.paramIndex] = 0.toByte()
            params[torsoUnisexSpec.paramIndex] = 80.toByte()
            for (spec in femaleOnlySpecs + maleOnlySpecs) {
                params[spec.paramIndex] = 64.toByte()
            }
        }
        val importedParams = buildMap {
            put(maleSpec.id, 1.0f)
            put(torsoUnisexSpec.id, VisualParams.normalizedToWearableFloat(torsoUnisexSpec, 0.85f))
            for (spec in femaleOnlySpecs + maleOnlySpecs) {
                put(spec.id, VisualParams.normalizedToWearableFloat(spec, 0.90f))
            }
        }
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "cross_sex_male.xml",
            archetypeName = "Male Shape",
            currentParams = current,
            importedParams = importedParams,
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

        // Initially Body is checked -> sex change banner, Legs card, and 5 male-target diffs are active;
        // female-only sliders (105, 507, 649, 684) are hidden.
        val _ = composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply")
            .assertIsEnabled()
            .assertTextContains("5", substring = true)
        for (id in femaleOnlyIds) {
            composeRule.onNodeWithTag("shape_import_diff_row_$id").assertDoesNotExist()
        }
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_card_Legs"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_card_Legs").assertIsDisplayed()

        // Scroll back to Body and uncheck it -> banner and male-only diffs/Legs hide, while
        // female-only sliders (105, 507, 649, 684) appear and Apply count stays at 5 (1 unisex + 4 female-only).
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_checkbox_Body"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("shape_import_cat_card_Legs").assertDoesNotExist()
        for (id in maleOnlyIds) {
            composeRule.onNodeWithTag("shape_import_diff_row_$id").assertDoesNotExist()
        }
        for (id in femaleOnlyIds) {
            val _ = composeRule.onNodeWithTag("shape_import_preview_list")
                .performScrollToNode(hasTestTag("shape_import_diff_row_$id"))
            val _ = composeRule.onNodeWithTag("shape_import_diff_row_$id").assertIsDisplayed()
        }
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply")
            .assertIsEnabled()
            .assertTextContains("5", substring = true)

        // Re-check Body -> banner, Legs card (still selected), and male-only diffs restore while female-only hide.
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_checkbox_Body"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertIsDisplayed()
        for (id in femaleOnlyIds) {
            composeRule.onNodeWithTag("shape_import_diff_row_$id").assertDoesNotExist()
        }
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply")
            .assertIsEnabled()
            .assertTextContains("5", substring = true)
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_card_Legs"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_card_Legs").assertIsDisplayed()

        // Uncheck Body again and Apply -> filtered params exclude Gender & male-only sliders and include female-only sliders.
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_checkbox_Body"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply").performClick()
        composeRule.waitForIdle()

        assertNotNull(appliedCategories)
        val appliedParams = BodyShapeEditorLogic.filterImportedParamsByCategories(preview, appliedCategories!!)
        assertEquals(femaleOnlyIds + torsoUnisexSpec.id, appliedParams.keys)
    }

    @Test
    fun composeMaleToFemaleImportUncheckingBodyRevealsCheckedLegsAndMaleOnlySliders() {
        val maleSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_MALE }
        val femaleOnlyIds = setOf(105, 507, 649, 684)
        val maleOnlyIds = setOf(678, 685, 879)
        val femaleOnlySpecs = VisualParams.EDITABLE_SLIDERS.filter { it.id in femaleOnlyIds }
        val maleOnlySpecs = VisualParams.EDITABLE_SLIDERS.filter { it.id in maleOnlyIds }

        val maleCurrent = VisualParams.defaultParams().also { params ->
            params[maleSpec.paramIndex] = 255.toByte()
            for (spec in femaleOnlySpecs + maleOnlySpecs) {
                params[spec.paramIndex] = 64.toByte()
            }
        }
        val toFemaleParams = buildMap {
            put(maleSpec.id, 0.0f)
            for (spec in femaleOnlySpecs + maleOnlySpecs) {
                put(spec.id, VisualParams.normalizedToWearableFloat(spec, 0.90f))
            }
        }
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "cross_sex_female.xml",
            archetypeName = "Female Shape",
            currentParams = maleCurrent,
            importedParams = toFemaleParams,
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

        // Initially Body is checked -> Legs (only male-only 879) and male-only sliders are hidden;
        // Apply shows 5 (Gender + 4 female-only Torso sliders).
        val _ = composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("shape_import_cat_card_Legs").assertDoesNotExist()
        for (id in maleOnlyIds) {
            composeRule.onNodeWithTag("shape_import_diff_row_$id").assertDoesNotExist()
        }
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply")
            .assertIsEnabled()
            .assertTextContains("5", substring = true)

        // Uncheck Body -> Legs card appears checked & expanded with 879, male-only Torso (678, 685) appear,
        // female-only sliders disappear, and Apply shows 3 (678, 685, 879).
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_checkbox_Body"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shape_import_preview_sex_change_banner").assertDoesNotExist()
        for (id in femaleOnlyIds) {
            composeRule.onNodeWithTag("shape_import_diff_row_$id").assertDoesNotExist()
        }
        for (id in maleOnlyIds) {
            val _ = composeRule.onNodeWithTag("shape_import_preview_list")
                .performScrollToNode(hasTestTag("shape_import_diff_row_$id"))
            val _ = composeRule.onNodeWithTag("shape_import_diff_row_$id").assertIsDisplayed()
        }
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_card_Legs"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_card_Legs").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply")
            .assertIsEnabled()
            .assertTextContains("3", substring = true)

        // Apply -> all 3 male-only sliders (678, 685, 879) are included and female-only + Gender are excluded.
        val _ = composeRule.onNodeWithTag("shape_import_preview_apply").performClick()
        composeRule.waitForIdle()

        assertNotNull(appliedCategories)
        val appliedParams = BodyShapeEditorLogic.filterImportedParamsByCategories(preview, appliedCategories!!)
        assertEquals(maleOnlyIds, appliedParams.keys)
    }

    @Test
    fun composeImportPreviewExposesCategoryCheckboxLabelsHeadingsAndMergedSpokenDiffRows() {
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val headSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEAD_SIZE }

        val current = VisualParams.defaultParams().also { params ->
            params[heightSpec.paramIndex] = 128.toByte()
            params[hoverSpec.paramIndex] = 128.toByte() // 0.00 m
            params[headSpec.paramIndex] = 100.toByte()
        }
        val imported = mapOf(
            heightSpec.id to VisualParams.normalizedToWearableFloat(heightSpec, 0.80f),
            hoverSpec.id to VisualParams.normalizedToWearableFloat(hoverSpec, 0.75f), // +1.00 m
            headSpec.id to VisualParams.normalizedToWearableFloat(headSpec, 0.20f),
        )
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "accessible_shape.xml",
            archetypeName = "Accessible Shape",
            currentParams = current,
            importedParams = imported,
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

        // Category checkboxes expose Role.Checkbox and localized category contentDescription.
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertContentDescriptionEquals("Include Body")
        val bodyHeading = composeRule.onNode(isHeading() and hasText("Body (2 changed)"))
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(bodyHeading.config.getOrNull(SemanticsProperties.Heading))

        // Slider diff rows merge into a single spoken stop without raw "→" glyph,
        // covering both percentage sliders and signed meter hover values.
        val heightDiffNode = composeRule.onNodeWithTag("shape_import_diff_row_${heightSpec.id}")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val heightCd = heightDiffNode.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull()
        assertNotNull("Expected merged contentDescription on percentage diff row", heightCd)
        assertTrue("Expected slider label in spoken diff: $heightCd", heightCd!!.startsWith("${heightSpec.label}: "))
        assertTrue("Expected ' to ' spoken transition in percentage diff: $heightCd", heightCd.contains("% to "))
        assertFalse("Spoken diff must not contain raw arrow glyph: $heightCd", heightCd.contains("→"))
        val heightMergedText = heightDiffNode.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
        assertFalse("Merged diff semantics text must not expose raw arrow glyph", heightMergedText.contains("→"))

        val hoverDiffNode = composeRule.onNodeWithTag("shape_import_diff_row_${hoverSpec.id}")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val hoverCd = hoverDiffNode.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull()
        assertNotNull("Expected merged contentDescription on hover diff row", hoverCd)
        val expectedHoverLabel = visualParamLabel(ApplicationProvider.getApplicationContext(), hoverSpec)
        assertTrue("Expected hover label in spoken diff: $hoverCd", hoverCd!!.startsWith("$expectedHoverLabel: "))
        assertTrue("Expected signed meter values in spoken hover diff: $hoverCd", hoverCd.contains("m to ") && hoverCd.endsWith("m"))
        assertFalse("Spoken hover diff must not contain raw arrow glyph: $hoverCd", hoverCd.contains("→"))

        // Scroll to Head category and verify its checkbox label and heading semantics too.
        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_card_Head"))
        val _ = composeRule.onNodeWithTag("shape_import_cat_checkbox_Head")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertContentDescriptionEquals("Include Head")
        val headHeading = composeRule.onNode(isHeading() and hasText("Head (1 changed)"))
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(headHeading.config.getOrNull(SemanticsProperties.Heading))
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun composeImportPreviewReflowsHeadersAndDiffRowsWithoutClippingAt320dpAnd2xFontScale() {
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val current = VisualParams.defaultParams().also { params ->
            params[heightSpec.paramIndex] = 128.toByte()
            params[hoverSpec.paramIndex] = 128.toByte()
        }
        val imported = mapOf(
            heightSpec.id to VisualParams.normalizedToWearableFloat(heightSpec, 0.85f),
            hoverSpec.id to VisualParams.normalizedToWearableFloat(hoverSpec, 0.75f),
        )
        val preview = BodyShapeEditorLogic.buildImportDiffPreview(
            fileName = "very_long_creator_shape_import_preview_filename.xml",
            archetypeName = "Compact Shape",
            currentParams = current,
            importedParams = imported,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    ShapeXmlImportPreviewSheet(
                        preview = preview,
                        onDismiss = {},
                        onApply = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_cat_card_Body"))
        val checkboxBounds = composeRule.onNodeWithTag("shape_import_cat_checkbox_Body")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val headingBounds = composeRule.onNode(isHeading() and hasText("Body (2 changed)"))
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val toggleBounds = composeRule.onNodeWithTag("shape_import_cat_toggle_Body")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected category checkbox ($checkboxBounds), heading ($headingBounds), and toggle ($toggleBounds) to fit within 320.dp",
            checkboxBounds.right <= 320.dp + 1.dp &&
                headingBounds.right <= 320.dp + 1.dp &&
                toggleBounds.right <= 320.dp + 1.dp,
        )
        assertTrue(
            "Expected category heading to retain positive readable width at 320.dp / 2.0x, got ${headingBounds.width}",
            headingBounds.width >= 80.dp,
        )

        val _ = composeRule.onNodeWithTag("shape_import_preview_list")
            .performScrollToNode(hasTestTag("shape_import_diff_row_${hoverSpec.id}"))
        val hoverRowBounds = composeRule.onNodeWithTag("shape_import_diff_row_${hoverSpec.id}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected diff row ($hoverRowBounds) to stay within 320.dp width without horizontal clipping",
            hoverRowBounds.left >= -1.dp && hoverRowBounds.right <= 320.dp + 1.dp,
        )
    }
}
