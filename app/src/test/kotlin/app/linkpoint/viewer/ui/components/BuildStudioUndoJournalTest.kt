package app.linkpoint.viewer.ui.components

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.StudioProjectStore
import app.linkpoint.viewer.ui.BuildEditKind
import app.linkpoint.viewer.ui.BuildFeaturesSnapshot
import app.linkpoint.viewer.ui.BuildObjectFlagsSnapshot
import app.linkpoint.viewer.ui.BuildObjectSnapshot
import app.linkpoint.viewer.ui.BuildSaleSnapshot
import app.linkpoint.viewer.ui.BuildTextureSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream

class BuildStudioUndoJournalTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun editTransitionsPersistToJournalAndRestoreIntoFreshEditHistoryStackAfterCrash() {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("undo-journal"))
        val journal = BuildStudioUndoJournal(store = store, debounceMs = 0L)

        val baseline = sampleSnapshot(x = 128f, hollow = 0f, kind = BuildEditKind.TRANSFORM)
        val moved = sampleSnapshot(x = 132.5f, hollow = 0f, kind = BuildEditKind.TRANSFORM)
        val hollowed = sampleSnapshot(x = 132.5f, hollow = 0.45f, kind = BuildEditKind.SHAPE)

        journal.appendTransition(localId = 77L, before = baseline, after = moved)
        journal.appendTransition(localId = 77L, before = moved, after = hollowed)

        // Simulate a crash leaving a truncated trailing line in journal.jsonl.
        FileOutputStream(store.journalFile, true).use { fos ->
            fos.write("""{"sequence":3,"localId":77,"editKind":"SHAPE","beforeJson":"{""".toByteArray(Charsets.UTF_8))
        }

        // Rehydrate into a fresh journal & EditHistoryStack after relaunch.
        val relaunchedJournal = BuildStudioUndoJournal(store = store, debounceMs = 0L)
        val restoredByObject = relaunchedJournal.restoreAllHistories()
        val stack = restoredByObject[77L]
        assertTrue("Expected restored EditHistoryStack for localId 77", stack != null)
        assertEquals(2, stack!!.undoCount)
        assertEquals(hollowed, stack.current)
        assertEquals(moved, stack.undo())
        assertEquals(baseline, stack.undo())
    }

    private fun sampleSnapshot(
        x: Float,
        hollow: Float,
        kind: BuildEditKind,
    ): BuildObjectSnapshot = BuildObjectSnapshot(
        position = Vec3(x, 128f, 24f),
        rotationEulerDeg = Vec3(0f, 0f, 45f),
        scale = Vec3(2f, 2f, 2f),
        params = PrimParams(profileHollow = hollow),
        texture = BuildTextureSnapshot(
            default = FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            explicitFaces = emptyMap(),
        ),
        features = BuildFeaturesSnapshot(
            light = LightParams.DEFAULT,
            lightImage = null,
            flexible = FlexibleParams(),
            physicsData = ObjectPhysicsData.DEFAULT,
        ),
        flags = BuildObjectFlagsSnapshot(
            physics = false,
            temporary = false,
            phantom = false,
            castShadows = true,
        ),
        sale = BuildSaleSnapshot(saleType = 0, salePrice = 0),
        kind = kind,
    )
}
