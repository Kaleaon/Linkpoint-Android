package app.linkpoint.viewer.ui

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialEdit
import app.linkpoint.core.scene.MaterialFaceState
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.resolveEditorState
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildStudioTextureLogicTest {

    private val materialId = UUID.fromString("a4f8c210-9b3e-41d2-8f7a-2c1e90b4d312")
    private val tex1 = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val tex2 = UUID.fromString("22222222-3333-4444-5555-666666666666")
    private val tex3 = UUID.fromString("33333333-4444-5555-6666-777777777777")
    private val tex4 = UUID.fromString("44444444-5555-6666-7777-888888888888")

    @Test
    fun legacyRotationDegreesRadiansRoundTripAndSerialization() {
        assertEquals(0f, BuildStudioTextureLogic.radiansToNormalizedDegrees(0f), 0.01f)
        assertEquals(90f, BuildStudioTextureLogic.radiansToNormalizedDegrees((Math.PI / 2.0).toFloat()), 0.01f)
        assertEquals(-90f, BuildStudioTextureLogic.radiansToNormalizedDegrees((3.0 * Math.PI / 2.0).toFloat()), 0.01f)
        assertEquals(180f, BuildStudioTextureLogic.radiansToNormalizedDegrees(Math.PI.toFloat()), 0.01f)

        val rad90 = BuildStudioTextureLogic.degreesToRadians(90f)
        val face = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            rotation = rad90,
        )
        val serialized = TextureEntry(face, emptyMap()).serialize()
        val parsed = TextureEntry.parse(serialized)
        assertNotNull(parsed)
        assertEquals(90f, BuildStudioTextureLogic.radiansToNormalizedDegrees(parsed!!.default.rotation), 0.25f)
    }

    @Test
    fun resolveTargetFacesExpandsAllFacesToNonNegativeIndices() {
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), BuildStudioTextureLogic.resolveTargetFaces(-1))
        assertTrue(BuildStudioTextureLogic.resolveTargetFaces(-1).all { it >= 0 })
        assertEquals(listOf(2), BuildStudioTextureLogic.resolveTargetFaces(2))
    }

    @Test
    fun resolveInspectionFaceIndexPicksFirstAssignedFaceForAllFaces() {
        val ids = listOf(Llsd.NIL_UUID, Llsd.NIL_UUID, materialId)
        assertEquals(2, BuildStudioTextureLogic.resolveInspectionFaceIndex(-1, ids))
        assertEquals(0, BuildStudioTextureLogic.resolveInspectionFaceIndex(-1, emptyList()))
        assertEquals(5, BuildStudioTextureLogic.resolveInspectionFaceIndex(5, ids))
    }

    @Test
    fun resolveFaceMaterialIdTreatsNilAsNull() {
        val ids = listOf(Llsd.NIL_UUID, materialId)
        assertNull(BuildStudioTextureLogic.resolveFaceMaterialId(ids, 0))
        assertEquals(materialId, BuildStudioTextureLogic.resolveFaceMaterialId(ids, 1))
        assertNull(BuildStudioTextureLogic.resolveFaceMaterialId(ids, 4))
    }

    @Test
    fun capabilityAndInFlightAndEditableGuardsBlockCommits() {
        val noMat = resolveEditorState(null, null, null)
        val blankMat = resolveEditorState(null, null, BLANK_MATERIAL_ASSET_ID)
        val baseMat = resolveEditorState(GltfMaterial(), null, materialId)

        assertEquals(MaterialFaceState.NO_MATERIAL, noMat.faceState)
        assertEquals(MaterialFaceState.BLANK, blankMat.faceState)
        assertFalse(BuildStudioTextureLogic.canCommitPbrEdit(noMat, hasCapability = true, commitInFlight = false))
        assertFalse(BuildStudioTextureLogic.canCommitPbrEdit(blankMat, hasCapability = true, commitInFlight = false))
        assertFalse(BuildStudioTextureLogic.canCommitPbrEdit(baseMat, hasCapability = false, commitInFlight = false))
        assertFalse(BuildStudioTextureLogic.canCommitPbrEdit(baseMat, hasCapability = true, commitInFlight = true))
        assertTrue(BuildStudioTextureLogic.canCommitPbrEdit(baseMat, hasCapability = true, commitInFlight = false))

        assertEquals(
            PbrCommitPlan.Blocked(PbrBlockReason.IN_FLIGHT),
            BuildStudioTextureLogic.preparePbrCommit(baseMat, MaterialEdit.MetallicFactor(0.5f), hasCapability = true, commitInFlight = true),
        )
        assertEquals(
            PbrCommitPlan.Blocked(PbrBlockReason.MISSING_CAPABILITY),
            BuildStudioTextureLogic.preparePbrCommit(baseMat, MaterialEdit.MetallicFactor(0.5f), hasCapability = false, commitInFlight = false),
        )
        assertEquals(
            PbrCommitPlan.Blocked(PbrBlockReason.NOT_EDITABLE),
            BuildStudioTextureLogic.preparePbrCommit(blankMat, MaterialEdit.MetallicFactor(0.5f), hasCapability = true, commitInFlight = false),
        )
    }

    @Test
    fun allTwelveMaterialEditsPrepareMergedOverrideAndPreserveTransforms() {
        val existingTransform = TextureTransform(offsetU = 0.25f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val initialOverride = MaterialOverride(
            transforms = mapOf(TextureSlot.NORMAL to existingTransform),
        )
        var state = resolveEditorState(GltfMaterial(), initialOverride, materialId)
        assertEquals(MaterialFaceState.OVERRIDE, state.faceState)

        val edits = listOf<MaterialEdit>(
            MaterialEdit.BaseColor(floatArrayOf(0.72f, 0.52f, 0.32f)),
            MaterialEdit.Transparency(20f),
            MaterialEdit.BaseColorTexture(tex1),
            MaterialEdit.MetallicFactor(0.75f),
            MaterialEdit.RoughnessFactor(0.32f),
            MaterialEdit.MetallicRoughnessTexture(tex2),
            MaterialEdit.EmissiveColor(floatArrayOf(0.1f, 0.2f, 0.3f)),
            MaterialEdit.EmissiveTexture(tex3),
            MaterialEdit.NormalTexture(tex4),
            MaterialEdit.DoubleSided(true),
            MaterialEdit.AlphaMode(AlphaMode.MASK),
            MaterialEdit.AlphaCutoff(0.42f),
        )

        var lastDoc: GltfMaterial? = null
        for (edit in edits) {
            val plan = BuildStudioTextureLogic.preparePbrCommit(state, edit, hasCapability = true, commitInFlight = false)
            assertTrue("Expected Ready plan for $edit", plan is PbrCommitPlan.Ready)
            plan as PbrCommitPlan.Ready
            state = plan.nextState
            lastDoc = plan.document
        }

        val doc = lastDoc!!
        assertArrayEquals(floatArrayOf(0.72f, 0.52f, 0.32f, 0.80f), doc.baseColor, 0.001f)
        assertEquals(0.75f, doc.metallicFactor, 0.001f)
        assertEquals(0.32f, doc.roughnessFactor, 0.001f)
        assertArrayEquals(floatArrayOf(0.1f, 0.2f, 0.3f), doc.emissive, 0.001f)
        assertEquals(tex1, doc.textures[TextureSlot.BASE_COLOR])
        assertEquals(tex2, doc.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(tex3, doc.textures[TextureSlot.EMISSIVE])
        assertEquals(tex4, doc.textures[TextureSlot.NORMAL])
        assertTrue(doc.doubleSided)
        assertEquals(AlphaMode.MASK, doc.alphaMode)
        assertEquals(0.42f, doc.alphaCutoff, 0.001f)
        // UV transforms must remain untouched.
        assertEquals(existingTransform, doc.transforms[TextureSlot.NORMAL])
    }

    @Test
    fun uuidParsingHandlesRequiredOptionalAndMalformedValues() {
        assertEquals(materialId, BuildStudioTextureLogic.parseRequiredUuid("  $materialId  "))
        assertNull(BuildStudioTextureLogic.parseRequiredUuid(""))
        assertNull(BuildStudioTextureLogic.parseRequiredUuid("not-a-uuid"))

        assertEquals(null, BuildStudioTextureLogic.parseOptionalUuid("   ").getOrThrow())
        assertEquals(tex1, BuildStudioTextureLogic.parseOptionalUuid(tex1.toString()).getOrThrow())
        assertTrue(BuildStudioTextureLogic.parseOptionalUuid("bad-uuid").isFailure)
    }

    @Test
    fun hasModifyMaterialCapabilityChecksCapPresence() {
        assertFalse(BuildStudioTextureLogic.hasModifyMaterialCapability(emptyMap()))
        assertFalse(BuildStudioTextureLogic.hasModifyMaterialCapability(mapOf("ModifyMaterialParams" to "")))
        assertTrue(
            BuildStudioTextureLogic.hasModifyMaterialCapability(
                mapOf("ModifyMaterialParams" to "https://sim.example.com/cap/1234"),
            ),
        )
    }
}
