package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ui.components.BuildStudioUndoJournal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BuildStudioLegacyMaterialUndoTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val normId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val specId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val diffuseId = UUID.fromString("99999999-8888-7777-6666-555555555555")

    private fun baseSnapshot(
        te: TextureEntry,
        legacyFaces: Map<Int, LegacyMaterial> = emptyMap(),
        kind: BuildEditKind = BuildEditKind.LEGACY_MATERIAL,
    ): BuildObjectSnapshot = BuildObjectSnapshot(
        position = Vec3(128f, 128f, 25f),
        rotationEulerDeg = Vec3(0f, 0f, 0f),
        scale = Vec3(1f, 1f, 1f),
        params = PrimParams(),
        texture = BuildTextureSnapshot.from(te),
        features = BuildFeaturesSnapshot(null, null, null, null),
        flags = BuildObjectFlagsSnapshot(false, false, false, false),
        sale = BuildSaleSnapshot(0, 0),
        kind = kind,
        legacyMaterial = BuildLegacyMaterialSnapshot(faces = legacyFaces),
    )

    @Test
    fun undoJournalRoundTripsLegacyMaterialSnapshotAndDecodesOlderSnapshotsWithoutField() {
        val mat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 160,
            normMap = normId,
            normTransform = TextureTransform(
                offsetU = 0.1f,
                offsetV = -0.2f,
                scaleU = 2.0f,
                scaleV = 3.0f,
                rotation = 0.5f,
            ),
            specMap = specId,
            specTransform = TextureTransform(
                offsetU = -0.3f,
                offsetV = 0.4f,
                scaleU = 1.5f,
                scaleV = 2.5f,
                rotation = -0.25f,
            ),
            specColorR = 0.8f,
            specColorG = 0.4f,
            specColorB = 0.2f,
            specColorA = 1.0f,
            specExp = 192,
            envIntensity = 72,
        )
        val te = TextureEntry(
            FaceAppearance(diffuseId, floatArrayOf(1f, 1f, 1f, 1f), 2f, 2f, 0.1f),
            emptyMap(),
        )
        val snapshot = baseSnapshot(te = te, legacyFaces = mapOf(0 to mat, 2 to mat))

        val encoded = BuildStudioUndoJournal.encodeSnapshot(snapshot)
        val decoded = BuildStudioUndoJournal.decodeSnapshot(encoded)
        assertNotNull(decoded)
        assertEquals(BuildEditKind.LEGACY_MATERIAL, decoded!!.kind)
        assertEquals(snapshot.legacyMaterial, decoded.legacyMaterial)
        assertEquals(snapshot.texture, decoded.texture)

        // Backwards compatibility: older journal entries lacking `legacyMaterial` decode with empty faces.
        val legacyJsonWithoutField = encoded.replace(Regex(""",\s*"legacyMaterial"\s*:\s*\{.*\}\s*\}\s*$"""), "}")
        val decodedLegacy = BuildStudioUndoJournal.decodeSnapshot(legacyJsonWithoutField)
        assertNotNull(decodedLegacy)
        assertTrue(decodedLegacy!!.legacyMaterial.faces.isEmpty())
    }

    @Test
    fun replayBuildLegacyMaterialSnapshotRestoresBothDiffuseTextureEntryAndPerFaceLegacyMaterial() = runBlocking {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)

        val beforeTe = prim.textures!!
        val afterFace = beforeTe.default.copy(
            textureId = diffuseId,
            repeatU = 3f,
            repeatV = 2f,
            glow = 0.25f,
        )
        val afterTe = TextureEntry(afterFace, emptyMap())
        val afterMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
            normMap = normId,
            specMap = specId,
            specExp = 200,
            envIntensity = 80,
        )

        val beforeSnap = baseSnapshot(te = beforeTe, legacyFaces = emptyMap())
        val afterSnap = baseSnapshot(te = afterTe, legacyFaces = mapOf(0 to afterMat, 1 to afterMat))

        // Forward replay (apply / redo)
        val errors = mutableListOf<String>()
        assertTrue(
            replayBuildLegacyMaterialSnapshot(
                backend = backend,
                localId = prim.localId,
                from = beforeSnap,
                target = afterSnap,
                onDisconnected = { errors += it },
            ),
        )
        assertTrue(errors.isEmpty())
        assertEquals(diffuseId, state.scene.get(prim.localId)?.textures?.default?.textureId)
        assertEquals(3f, state.scene.get(prim.localId)?.textures?.default?.repeatU)
        assertEquals(afterMat, state.scene.localLegacyMaterialsFor(prim.localId)?.get(0))
        assertEquals(afterMat, state.scene.localLegacyMaterialsFor(prim.localId)?.get(1))

        // Reverse replay (undo) restores both diffuse TextureEntry and clears legacy materials.
        assertTrue(
            replayBuildLegacyMaterialSnapshot(
                backend = backend,
                localId = prim.localId,
                from = afterSnap,
                target = beforeSnap,
                onDisconnected = { errors += it },
            ),
        )
        assertTrue(errors.isEmpty())
        assertEquals(beforeTe.default.textureId, state.scene.get(prim.localId)?.textures?.default?.textureId)
        assertEquals(beforeTe.default.repeatU, state.scene.get(prim.localId)?.textures?.default?.repeatU)
        assertNull(state.scene.localLegacyMaterialsFor(prim.localId)?.get(0))
        assertNull(state.scene.localLegacyMaterialsFor(prim.localId)?.get(1))
    }

    @Test
    fun offlineBuildStudioStateUndoRedoTracksLegacyMaterialCommitsAndDuplication() = runBlocking {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)
        val mat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 110,
            normMap = normId,
            specExp = 150,
            envIntensity = 45,
        )

        assertTrue(
            backend.commitLegacyMaterialEdit(
                localId = prim.localId,
                faceIndices = listOf(0, 2),
                material = mat,
                onError = {},
            ),
        )
        assertEquals(mat, state.scene.localLegacyMaterialsFor(prim.localId)?.get(0))
        assertEquals(mat, state.scene.localLegacyMaterialsFor(prim.localId)?.get(2))
        assertTrue(state.canUndo)

        // Undo removes the legacy material from the scene.
        assertNotNull(state.undo())
        assertNull(state.scene.localLegacyMaterialsFor(prim.localId)?.get(0))
        assertTrue(state.canRedo)

        // Redo restores the legacy material.
        assertNotNull(state.redo())
        assertEquals(mat, state.scene.localLegacyMaterialsFor(prim.localId)?.get(0))
        assertEquals(mat, state.scene.localLegacyMaterialsFor(prim.localId)?.get(2))
        assertFalse(state.canRedo)

        // Duplicating the prim preserves its local legacy materials on the clone.
        assertTrue(backend.duplicateObject(prim.localId, onError = {}))
        val dupId = state.primsSnapshot().first { it.localId != prim.localId }.localId
        assertEquals(mat, state.scene.localLegacyMaterialsFor(dupId)?.get(0))
        assertEquals(mat, state.scene.localLegacyMaterialsFor(dupId)?.get(2))
    }
}
