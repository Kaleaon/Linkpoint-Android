package app.linkpoint.viewer.ui.components

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.StudioProjectStore
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.ui.BuildEditKind
import app.linkpoint.viewer.ui.BuildFeaturesSnapshot
import app.linkpoint.viewer.ui.BuildObjectFlagsSnapshot
import app.linkpoint.viewer.ui.BuildObjectSnapshot
import app.linkpoint.viewer.ui.BuildSaleSnapshot
import app.linkpoint.viewer.ui.BuildTextureSnapshot
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream
import java.util.UUID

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

    @Test
    fun constructorDoesNotReadJournalSynchronouslyAndHydrateRestoresSequenceAndStacksInOnePass() = runTest {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("undo-async-hydrate"))
        val writer = BuildStudioUndoJournal(store = store, debounceMs = 0L)
        val s0 = sampleSnapshot(x = 10f, hollow = 0f, kind = BuildEditKind.TRANSFORM)
        val s1 = sampleSnapshot(x = 20f, hollow = 0f, kind = BuildEditKind.TRANSFORM)
        val s2 = sampleSnapshot(x = 30f, hollow = 0.2f, kind = BuildEditKind.SHAPE)
        writer.appendTransition(localId = 101L, before = s0, after = s1)
        writer.appendTransition(localId = 102L, before = s1, after = s2)

        val dispatcher = StandardTestDispatcher(testScheduler)
        val relaunched = BuildStudioUndoJournal(
            store = store,
            ioDispatcher = dispatcher,
            debounceMs = 0L,
            maxTrackedObjects = 8,
        )
        // Constructor must not touch disk synchronously, so sequence starts at 0 before hydrate().
        assertEquals(0L, relaunched.currentSequence())

        val hydrated = relaunched.hydrate()
        assertEquals(2L, relaunched.currentSequence())
        assertEquals(setOf(101L, 102L), hydrated.keys)
        assertEquals(s1, hydrated.getValue(101L).current)
        assertEquals(s2, hydrated.getValue(102L).current)

        // Subsequent appends continue monotonically after the hydrated sequence.
        relaunched.appendTransition(localId = 102L, before = s2, after = s0)
        assertEquals(3L, relaunched.currentSequence())
        assertEquals(listOf(1L, 2L, 3L), store.readJournal().entries.map { it.sequence })
    }

    @Test
    fun boundedBuildHistoryCacheEnforcesLruCapMergesInPlaceAndTrimsNonActiveObjects() {
        val cache = BoundedBuildHistoryCache(maxTrackedObjects = 2)
        val s0 = sampleSnapshot(x = 1f, hollow = 0f, kind = BuildEditKind.TRANSFORM)
        val s1 = sampleSnapshot(x = 2f, hollow = 0f, kind = BuildEditKind.TRANSFORM)

        // Pre-create an empty stack for active object 10L (simulating Compose open before hydrate).
        val activeStack = cache.getOrCreate(10L)
        assertTrue(activeStack.isEmpty)

        val hydrated10 = EditHistoryStack<BuildObjectSnapshot>().apply { recordTransition(s0, s1) }
        val hydrated20 = EditHistoryStack<BuildObjectSnapshot>().apply { recordTransition(s0, s1) }
        val hydrated30 = EditHistoryStack<BuildObjectSnapshot>().apply { recordTransition(s0, s1) }

        cache.mergeHydrated(
            hydrated = linkedMapOf(10L to hydrated10, 20L to hydrated20, 30L to hydrated30),
            activeLocalId = 10L,
        )
        assertEquals(2, cache.size)
        assertTrue("Active object 10L must be preserved", 10L in cache.trackedObjectIds())
        assertFalse("Oldest non-active object 20L should be evicted by LRU cap", 20L in cache.trackedObjectIds())
        assertTrue("Active stack should be hydrated in place", activeStack.canUndo)
        assertEquals(s1, activeStack.current)

        // onTrimMemory trims all non-active stacks while preserving the selected object.
        val evicted = cache.trimNonActive(activeLocalId = 10L)
        assertEquals(1, evicted)
        assertEquals(setOf(10L), cache.trackedObjectIds())
        assertNull(cache.get(30L))
    }

    @Test
    fun dedicatedUndoJournalSurvivesLocalGridAutosaveAndParticipatesInStorageContributor() = runTest {
        val filesDir = tempFolder.newFolder("decoupled-undo-files")
        val undoStore = LocalGridRuntime.studioUndoJournalStore(filesDir, DeviceTierDefaults.STANDARD)
        val journal = BuildStudioUndoJournal(store = undoStore, debounceMs = 0L)

        val before = sampleSnapshot(x = 128f, hollow = 0f, kind = BuildEditKind.TRANSFORM)
        val after = sampleSnapshot(x = 136f, hollow = 0.25f, kind = BuildEditKind.SHAPE)
        journal.appendTransition(localId = 42L, before = before, after = after)
        assertTrue(undoStore.journalFile.isFile)

        // Periodic LocalGrid autosave clears the project store's recovery journal but must NOT touch undo history.
        val _ = LocalGridRuntime.autosaveProject(filesDir = filesDir, tierDefaults = DeviceTierDefaults.STANDARD)
        assertTrue("Dedicated undo journal must survive LocalGrid autosave", undoStore.journalFile.isFile)

        val relaunched = BuildStudioUndoJournal(
            store = LocalGridRuntime.studioUndoJournalStore(filesDir, DeviceTierDefaults.STANDARD),
            ioDispatcher = StandardTestDispatcher(testScheduler),
            debounceMs = 0L,
        )
        val hydrated = relaunched.hydrate()
        assertEquals(1, hydrated.size)
        assertEquals(after, hydrated.getValue(42L).current)
        assertEquals(before, hydrated.getValue(42L).undo())

        // Storage contributor accounts for and reclaims dedicated undo journal under disk pressure.
        val contributor = LocalGridRuntime.studioProjectStorageContributor(filesDir) { DeviceTierDefaults.STANDARD }
        val projectBytes = LocalGridRuntime.studioProjectStore(filesDir).totalBytesOnDisk()
        val undoBytes = undoStore.totalBytesOnDisk()
        assertTrue(undoBytes > 0L)
        assertEquals(projectBytes + undoBytes, contributor.bytesUsedProvider())

        val purge = contributor.reclaimer(Long.MAX_VALUE)
        assertTrue("Expected undo journal bytes to be reclaimed under disk pressure", purge.bytesFreed >= undoBytes)
        assertTrue(
            "Primary LocalGrid project.pfs must remain intact",
            LocalGridRuntime.studioProjectStore(filesDir).projectFile.isFile,
        )
        assertFalse("Undo journal should be reclaimed under extreme disk pressure", undoStore.journalFile.isFile)
    }

    @Test
    fun sculptInfoPersistsThroughUndoJournalRoundTrip() {
        val store = StudioProjectStore(projectDir = tempFolder.newFolder("undo-sculpt-journal"))
        val journal = BuildStudioUndoJournal(store = store, debounceMs = 0L)

        val sculptAssetId = UUID.randomUUID()
        val sculpt = SculptInfo(assetId = sculptAssetId, type = 2 or 0x80)
        val before = sampleSnapshot(x = 128f, hollow = 0f, kind = BuildEditKind.SHAPE, sculpt = null)
        val after = sampleSnapshot(x = 128f, hollow = 0f, kind = BuildEditKind.SHAPE, sculpt = sculpt)

        journal.appendTransition(localId = 88L, before = before, after = after)

        val restored = BuildStudioUndoJournal(store = store, debounceMs = 0L).restoreAllHistories()
        val stack = restored[88L]
        assertTrue("Expected restored stack for localId 88", stack != null)
        assertEquals(sculpt, stack!!.current?.sculpt)
        assertNull(stack.undo()?.sculpt)
    }

    private fun sampleSnapshot(
        x: Float,
        hollow: Float,
        kind: BuildEditKind,
        sculpt: SculptInfo? = null,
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
            reflectionProbe = ReflectionProbeParams(
                ambiance = 0.35f,
                clipDistance = 0.25f,
                isBox = true,
                isDynamic = true,
                isMirror = false,
            ),
            isAnimesh = true,
        ),
        flags = BuildObjectFlagsSnapshot(
            physics = false,
            temporary = false,
            phantom = false,
            castShadows = true,
        ),
        sale = BuildSaleSnapshot(saleType = 0, salePrice = 0),
        kind = kind,
        sculpt = sculpt,
    )
}
