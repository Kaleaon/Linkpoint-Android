package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class BodyShapeStudioTest {

    private fun readAppSource(relativePath: String): String {
        val direct = File(relativePath)
        val file = if (direct.exists()) direct else File("app/$relativePath")
        assertTrue("Expected source file to exist: ${file.path}", file.exists())
        return file.readText()
    }

    @Test
    fun editorStateHydratesWhenAppearanceArrivesAndPreservesUnsavedEdits() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }

        // Starts unhydrated when AvatarAppearance has not arrived yet.
        var state = BodyShapeEditorState.initial(null)
        assertFalse("Must start unhydrated when appearance is null", state.hydrated)
        assertFalse("Must not allow revert before hydration", state.canRevert)

        // Arrival of authoritative AvatarAppearance hydrates params and captures baseline snapshot.
        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 190.toByte()
            it[VisualParams.IDX_TORSO_LENGTH] = 160.toByte()
        }
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = serverParams,
                revision = 1L,
            ),
        )
        assertTrue("Must hydrate once non-empty visualParams arrive", state.hydrated)
        assertFalse("Freshly hydrated state must not be dirty", state.dirty)
        assertFalse("Freshly hydrated state must not enable Revert yet", state.canRevert)
        assertEquals(190.toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertEquals(160.toByte(), state.params[VisualParams.IDX_TORSO_LENGTH])

        // Clean state refreshes if an external rebake arrives before the user touches a slider.
        val rebakedParams = serverParams.copyOf().also { it[VisualParams.IDX_HEIGHT] = 205.toByte() }
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = rebakedParams,
                revision = 2L,
            ),
        )
        assertEquals(205.toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertEquals(205.toByte(), state.baselineParams!![VisualParams.IDX_HEIGHT])

        // Once the user edits a slider, subsequent appearance updates must NOT clobber unsaved edits.
        state = state.onSliderChanged(heightSpec, 0.15f)
        assertTrue(state.dirty)
        assertTrue(state.canRevert)
        val editedHeightByte = state.params[VisualParams.IDX_HEIGHT]
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = serverParams,
                revision = 3L,
            ),
        )
        assertEquals("Unsaved user edit must survive external appearance update", editedHeightByte, state.params[VisualParams.IDX_HEIGHT])

        // Reset Neutral changes params to neutral defaults while keeping baseline so Revert still works.
        state = state.onResetNeutral()
        assertEquals(VisualParams.defaultParams()[VisualParams.IDX_HEIGHT], state.params[VisualParams.IDX_HEIGHT])
        assertTrue("Revert must remain available after Reset Neutral", state.canRevert)

        // Revert restores the pre-edit baseline snapshot (205), not neutral defaults.
        state = state.onRevert()
        assertFalse(state.dirty)
        assertFalse(state.canRevert)
        assertEquals(205.toByte(), state.params[VisualParams.IDX_HEIGHT])
        assertEquals(160.toByte(), state.params[VisualParams.IDX_TORSO_LENGTH])

        // Edit + Sync to Grid advances the baseline to the synced values.
        state = state.onSliderChanged(torsoSpec, 0.90f)
        assertTrue(state.canRevert)
        val syncedTorsoByte = state.params[VisualParams.IDX_TORSO_LENGTH]
        state = state.onSyncedToGrid()
        assertFalse(state.dirty)
        assertFalse(state.canRevert)
        assertNotNull(state.baselineParams)
        assertEquals(syncedTorsoByte, state.baselineParams!![VisualParams.IDX_TORSO_LENGTH])
    }

    @Test
    fun filterShapeSlidersMatchesByLabelAndCategoryCaseInsensitively() {
        val allGrouped = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "")
        assertEquals(VisualParams.EDITABLE_SLIDERS.size, allGrouped.values.sumOf { it.size })

        val torsoMatches = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "torso")
        assertTrue("Category/label match must include Torso Length", torsoMatches.values.flatten().any { it.paramIndex == VisualParams.IDX_TORSO_LENGTH })
        assertTrue("Category match must include Shoulder Width in Torso", torsoMatches.values.flatten().any { it.paramIndex == VisualParams.IDX_SHOULDER_WIDTH })

        val heightMatches = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "  HEIGHT ")
        assertTrue(heightMatches.values.flatten().any { it.paramIndex == VisualParams.IDX_HEIGHT })
        val hoverMatches = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "  HOVER ")
        assertTrue(hoverMatches.values.flatten().any { it.paramIndex == VisualParams.IDX_HOVER })

        val emptyMatches = filterShapeSliders(VisualParams.EDITABLE_SLIDERS, "zzzz-nonexistent")
        assertTrue(emptyMatches.isEmpty())
    }

    @Test
    fun uiContractsPreserveTestTagsUseBodyAttachmentsAndWireLivePreviewSheet() {
        val studioSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/BodyShapeStudio.kt")
        val outfitsSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt")
        val bomDialogsSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitBomDialogs.kt")
        val worldSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")

        assertTrue("Must keep shape_reset_defaults testTag", studioSrc.contains("\"shape_reset_defaults\""))
        assertTrue("Must keep shape_sync_grid testTag", studioSrc.contains("\"shape_sync_grid\""))
        assertTrue("Must keep shape_slider_<id> testTag", studioSrc.contains("\"shape_slider_\${spec.id}\""))
        assertTrue("Must expose shape_revert testTag", studioSrc.contains("\"shape_revert\""))
        assertTrue("Must expose shape_slider_search testTag", studioSrc.contains("\"shape_slider_search\""))
        assertTrue("Must preserve shape_category_row testTag", studioSrc.contains("\"shape_category_row\""))
        assertTrue("Must preserve shape_cat_chip_<category> testTag", studioSrc.contains("\"shape_cat_chip_\$category\""))
        assertTrue("Search field must wire worldTextInputFocus", studioSrc.contains(".worldTextInputFocus(host.worldInput)"))
        assertTrue("Sync button must be gated on editorState.hydrated", studioSrc.contains("enabled = editorState.hydrated"))

        assertTrue(
            "OutfitsAppearanceScreen must expose 48dp Live 3D Preview launcher to BODY_SHAPE",
            outfitsSrc.contains("shape_open_live_preview") && outfitsSrc.contains("worldTool = \"BODY_SHAPE\""),
        )
        assertFalse("OutfitsAppearanceScreen must remove BodyShapeSlidersTab", outfitsSrc.contains("BodyShapeSlidersTab"))
        assertFalse("OutfitsAppearanceScreen must remove BodyShapeStudioTab", outfitsSrc.contains("BodyShapeStudioTab"))
        assertTrue("BomWearablesStatusCard must use SceneStore.bodyAttachmentsOf", bomDialogsSrc.contains("bodyAttachmentsOf(me.localId)"))
        assertFalse("BomWearablesStatusCard must not scan snapshot().filter { it.parentId == me.localId }", bomDialogsSrc.contains("snapshot().filter { it.parentId == me.localId }"))

        assertTrue("WorldScreen must register ActiveWorldTool.BODY_SHAPE", worldSrc.contains("BODY_SHAPE"))
        assertTrue("WorldScreen must host BodyShapeStudioSheet", worldSrc.contains("BodyShapeStudioSheet("))
        assertTrue("WorldScreen tools menu must expose world_body_shape_chip", worldSrc.contains("\"world_body_shape_chip\""))
    }

    @Test
    fun syncGatingDisablesWhenDisconnectedUnhydratedOrInProgress() {
        assertFalse(canSyncBodyShapeToGrid(hydrated = false, isConnected = true, syncState = AppearanceSyncState.Idle))
        assertFalse(canSyncBodyShapeToGrid(hydrated = true, isConnected = false, syncState = AppearanceSyncState.Idle))
        assertFalse(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Uploading()))
        assertFalse(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Baking()))
        assertTrue(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Idle))
        assertTrue(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Succeeded()))
        assertTrue(canSyncBodyShapeToGrid(hydrated = true, isConnected = true, syncState = AppearanceSyncState.Failed("Bake failed")))
    }

    @Test
    fun bodyShapeStudioWiresSyncStateUndoSnackbarAnd48dpTouchTargets() {
        val studioSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/BodyShapeStudio.kt")
        val outfitsSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt")
        val buyLandSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/BuyLandModal.kt")

        // Real appearanceSyncState & connection state wiring (no optimistic syncedMessage).
        assertTrue("BodyShapeStudio must collect appearanceSyncState", studioSrc.contains("host.session.appearanceSyncState.collectAsState()"))
        assertTrue("BodyShapeStudio must collect session state", studioSrc.contains("host.session.state.collectAsState()"))
        assertTrue("BodyShapeStudio must render Succeeded banner", studioSrc.contains("AppearanceSyncState.Succeeded") && studioSrc.contains("shape_sync_success_banner"))
        assertTrue("BodyShapeStudio must render Failed banner with Retry", studioSrc.contains("AppearanceSyncState.Failed") && studioSrc.contains("shape_sync_retry_button"))
        assertFalse("BodyShapeStudio must not use optimistic syncedMessage", studioSrc.contains("syncedMessage"))

        // 5-second Undo snackbar on Reset Neutral restoring previous state & scene preview.
        assertTrue("BodyShapeStudio must wrap Reset Neutral with showUndoSnackbar", studioSrc.contains("showUndoSnackbar("))
        assertTrue("BodyShapeStudio must restore previousState on Undo", studioSrc.contains("editorState = previousState") && studioSrc.contains("applyParamsToScene(previousState.params)"))

        // 48dp minimum touch targets (no 40.dp / 44.dp sub-48dp chips/buttons).
        val sub48MinHeight = Regex("""minHeight\s*=\s*4[0-7]\.dp""")
        assertFalse("BodyShapeStudio must not have sub-48dp minHeight", sub48MinHeight.containsMatchIn(studioSrc))
        assertFalse("OutfitsAppearanceScreen must not have sub-48dp minHeight", sub48MinHeight.containsMatchIn(outfitsSrc))
        assertFalse("BuyLandModal must not have sub-48dp minHeight", sub48MinHeight.containsMatchIn(buyLandSrc))
    }
}
