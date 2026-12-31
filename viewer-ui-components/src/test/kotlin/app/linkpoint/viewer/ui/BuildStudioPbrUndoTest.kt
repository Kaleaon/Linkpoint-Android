package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ui.components.BuildStudioUndoJournal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BuildStudioPbrUndoTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val baseMatA = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
    private val baseMatB = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")

    private fun baseSnapshot(
        te: TextureEntry,
        pbrMaterial: BuildPbrMaterialSnapshot = BuildPbrMaterialSnapshot(),
        kind: BuildEditKind = BuildEditKind.PBR_MATERIAL,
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
        pbrMaterial = pbrMaterial,
    )

    @Test
    fun undoJournalRoundTripsPbrMaterialSnapshotAndDecodesLegacyJsonWithoutPbrField() {
        val te = TextureEntry(
            FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        )
        val override0 = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.3f, 0.2f, 0.9f),
            metallicFactor = 0.85f,
            roughnessFactor = 0.15f,
            emissive = floatArrayOf(0.1f, 0.05f, 0f),
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.45f,
            doubleSided = true,
        )
        val pbrSnap = BuildPbrMaterialSnapshot(
            baseMaterialIds = mapOf(0 to baseMatA, 2 to baseMatB),
            overrides = mapOf(0 to override0),
        )
        val snapshot = baseSnapshot(te = te, pbrMaterial = pbrSnap)

        val encoded = BuildStudioUndoJournal.encodeSnapshot(snapshot)
        val decoded = BuildStudioUndoJournal.decodeSnapshot(encoded)
        assertNotNull(decoded)
        assertEquals(BuildEditKind.PBR_MATERIAL, decoded!!.kind)
        assertEquals(baseMatA, decoded.pbrMaterial.baseMaterialIds[0])
        assertEquals(baseMatB, decoded.pbrMaterial.baseMaterialIds[2])
        val decodedOverride = decoded.pbrMaterial.overrides[0]
        assertNotNull(decodedOverride)
        assertEquals(0.85f, decodedOverride!!.metallicFactor, 1e-4f)
        assertEquals(0.15f, decodedOverride.roughnessFactor, 1e-4f)
        assertEquals(AlphaMode.MASK, decodedOverride.alphaMode)
        assertEquals(0.45f, decodedOverride.alphaCutoff, 1e-4f)
        assertTrue(decodedOverride.doubleSided)

        // Backwards compatibility: older journal JSON without `pbrMaterial` decodes cleanly with empty snapshot.
        val legacyJsonWithoutPbr = encoded.replace(Regex(""",\s*"pbrMaterial"\s*:\s*\{.*\}\s*\}\s*$"""), "}")
        val decodedLegacy = BuildStudioUndoJournal.decodeSnapshot(legacyJsonWithoutPbr)
        assertNotNull(decodedLegacy)
        assertTrue(decodedLegacy!!.pbrMaterial.baseMaterialIds.isEmpty())
        assertTrue(decodedLegacy.pbrMaterial.overrides.isEmpty())
    }

    @Test
    fun replayBuildPbrMaterialSnapshotRestoresAndClearsBaseMaterialsAndOverrides() = runBlocking {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)
        val te = prim.textures!!

        val overrideMat = GltfMaterial(
            baseColor = floatArrayOf(0.2f, 0.8f, 0.4f, 1.0f),
            metallicFactor = 0.75f,
            roughnessFactor = 0.3f,
        )

        val beforeSnap = baseSnapshot(
            te = te,
            pbrMaterial = BuildPbrMaterialSnapshot(),
        )
        val afterSnap = baseSnapshot(
            te = te,
            pbrMaterial = BuildPbrMaterialSnapshot(
                baseMaterialIds = mapOf(0 to baseMatA, 1 to baseMatB),
                overrides = mapOf(0 to overrideMat),
            ),
        )

        val errors = mutableListOf<String>()

        val primFullId = requireNotNull(prim.fullId)
        // Forward replay (redo): applies face base material UUIDs and face 0 glTF override
        assertTrue(
            replayBuildPbrMaterialSnapshot(
                backend = backend,
                localId = prim.localId,
                objectId = primFullId,
                from = beforeSnap,
                target = afterSnap,
                onDisconnected = { errors += it },
            ),
        )
        assertTrue(errors.isEmpty())
        val afterObj = state.scene.get(prim.localId)!!
        assertEquals(baseMatA, BuildStudioTextureLogic.resolveFaceMaterialId(afterObj.materialIds, 0))
        assertEquals(baseMatB, BuildStudioTextureLogic.resolveFaceMaterialId(afterObj.materialIds, 1))
        assertEquals(0.75f, state.scene.overridesFor(prim.localId)?.get(0)?.metallicFactor ?: -1f, 1e-4f)

        // Reverse replay (undo): clears base materials and removes face 0 glTF override
        assertTrue(
            replayBuildPbrMaterialSnapshot(
                backend = backend,
                localId = prim.localId,
                objectId = primFullId,
                from = afterSnap,
                target = beforeSnap,
                onDisconnected = { errors += it },
            ),
        )
        assertTrue(errors.isEmpty())
        val undoneObj = state.scene.get(prim.localId)!!
        assertNull(BuildStudioTextureLogic.resolveFaceMaterialId(undoneObj.materialIds, 0))
        assertNull(BuildStudioTextureLogic.resolveFaceMaterialId(undoneObj.materialIds, 1))
        assertNull(state.scene.overridesFor(prim.localId)?.get(0))
    }
}
