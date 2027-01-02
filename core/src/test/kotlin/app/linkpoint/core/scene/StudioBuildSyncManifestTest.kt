package app.linkpoint.core.scene

import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.sim.LocalScenePrim
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class StudioBuildSyncManifestTest {
    private val testJson = Json { ignoreUnknownKeys = true }

    @Test
    fun computeProjectPrimHashInvalidatesOnDescriptionPbrOverrideLegacyMaterialAndMediaEdits() {
        val pos = Vec3(10f, 20f, 30f)
        val basePrim = LocalScenePrim(
            localId = 1L,
            name = "Panel",
            x = 10f,
            y = 20f,
            z = 30f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            inspectInfo = ObjectPropertiesInfo(
                objectId = UUID(0L, 1L),
                name = "Panel",
                description = "Initial",
            ),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(metallicFactor = 0.2f, roughnessFactor = 0.8f),
            ),
            faceLegacyMaterials = mapOf(
                0 to LegacyMaterial(specExp = 51, envIntensity = 10),
            ),
            mediaEntries = listOf(
                MediaEntry(homeUrl = "https://example.invalid/a", autoPlay = true),
            ),
        )

        val baseHash = computeProjectPrimHash(basePrim, pos)

        val descEdited = basePrim.copy(
            inspectInfo = basePrim.inspectInfo?.copy(description = "Changed"),
        )
        assertNotEquals(baseHash, computeProjectPrimHash(descEdited, pos))

        val overrideEdited = basePrim.copy(
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(metallicFactor = 0.9f, roughnessFactor = 0.8f),
            ),
        )
        assertNotEquals(baseHash, computeProjectPrimHash(overrideEdited, pos))

        val legacyEdited = basePrim.copy(
            faceLegacyMaterials = mapOf(
                0 to LegacyMaterial(specExp = 120, envIntensity = 10),
            ),
        )
        assertNotEquals(baseHash, computeProjectPrimHash(legacyEdited, pos))

        val mediaEdited = basePrim.copy(
            mediaEntries = listOf(
                MediaEntry(homeUrl = "https://example.invalid/b", autoPlay = true),
            ),
        )
        assertNotEquals(baseHash, computeProjectPrimHash(mediaEdited, pos))

        // Trailing null media entries normalize identically.
        val trailingNullMedia = basePrim.copy(
            mediaEntries = listOf(
                MediaEntry(homeUrl = "https://example.invalid/a", autoPlay = true),
                null,
                null,
            ),
        )
        assertEquals(baseHash, computeProjectPrimHash(trailingNullMedia, pos))
    }

    @Test
    fun computeProjectPrimHashResolvesPromotedTexturesInOverridesAndLegacyMaterials() {
        val localTex = UUID.fromString("4c504c54-4c54-4000-8000-000000000042")
        val promotedTex = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-000000000042")
        val pos = Vec3(1f, 2f, 3f)

        val localPrim = LocalScenePrim(
            localId = 1L,
            name = "Textured",
            x = 1f,
            y = 2f,
            z = 3f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            faceMaterialOverrides = mapOf(0 to MaterialOverride(textures = listOf(localTex))),
            faceLegacyMaterials = mapOf(0 to LegacyMaterial(normMap = localTex, specMap = localTex)),
        )
        val promotedPrim = LocalScenePrim(
            localId = 1L,
            name = "Textured",
            x = 1f,
            y = 2f,
            z = 3f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            faceMaterialOverrides = mapOf(0 to MaterialOverride(textures = listOf(promotedTex))),
            faceLegacyMaterials = mapOf(0 to LegacyMaterial(normMap = promotedTex, specMap = promotedTex)),
        )

        assertEquals(
            computeProjectPrimHash(localPrim, pos, promotedTextures = mapOf(localTex to promotedTex)),
            computeProjectPrimHash(promotedPrim, pos),
        )
    }

    @Test
    fun computeLiveObjectHashDetectsDescriptionOverrideLegacyMaterialAndMediaDrift() {
        val scene = SceneStore()
        val fullId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val baseObj = SimObject(
            localId = 10L,
            fullId = fullId,
            position = Vec3(10f, 20f, 30f),
        )
        val baseProps = ObjectPropertiesInfo(objectId = fullId, name = "Live", description = "v1")
        val baseHash = computeLiveObjectHash(baseObj, scene, baseProps)

        // Description drift.
        val changedProps = baseProps.copy(description = "v2")
        assertNotEquals(baseHash, computeLiveObjectHash(baseObj, scene, changedProps))

        // Media drift.
        val mediaObj = baseObj.copy(
            mediaEntries = listOf(MediaEntry(homeUrl = "https://example.invalid/live")),
        )
        assertNotEquals(baseHash, computeLiveObjectHash(mediaObj, scene, baseProps))

        // PBR override drift.
        scene.setLocalFaceOverride(10L, 0, MaterialOverride(metallicFactor = 0.75f))
        assertNotEquals(baseHash, computeLiveObjectHash(baseObj, scene, baseProps))
        scene.setLocalFaceOverride(10L, 0, null)
        assertEquals(baseHash, computeLiveObjectHash(baseObj, scene, baseProps))

        // Legacy material drift.
        scene.setLocalLegacyMaterial(10L, 0, LegacyMaterial(specExp = 150))
        assertNotEquals(baseHash, computeLiveObjectHash(baseObj, scene, baseProps))
    }

    @Test
    fun appendPhysicsNormalizesNullAndDefaultIdentically() {
        val pos = Vec3(10f, 20f, 30f)
        val nullPhysicsPrim = LocalScenePrim(
            localId = 1L,
            name = "Block",
            x = 10f,
            y = 20f,
            z = 30f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            physicsData = null,
        )
        val defaultPhysicsPrim = nullPhysicsPrim.copy(physicsData = ObjectPhysicsData.DEFAULT)
        val customPhysicsPrim = nullPhysicsPrim.copy(
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
        )

        assertEquals(
            computeProjectPrimHash(nullPhysicsPrim, pos),
            computeProjectPrimHash(defaultPhysicsPrim, pos),
        )
        assertNotEquals(
            computeProjectPrimHash(nullPhysicsPrim, pos),
            computeProjectPrimHash(customPhysicsPrim, pos),
        )

        val scene = SceneStore()
        val fullId = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val liveNull = SimObject(localId = 11L, fullId = fullId, position = pos, physicsData = null)
        val liveDefault = liveNull.copy(physicsData = ObjectPhysicsData.DEFAULT)
        assertEquals(
            computeLiveObjectHash(liveNull, scene, null),
            computeLiveObjectHash(liveDefault, scene, null),
        )
    }

    @Test
    fun syncHashesTrackMaskedPhysicalMaterialAndRetainV2Compatibility() {
        val pos = Vec3(10f, 20f, 30f)
        val primWood = LocalScenePrim(
            localId = 1L,
            name = "Block",
            x = 10f,
            y = 20f,
            z = 30f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            physicalMaterial = PhysicalMaterial.WOOD,
        )
        val primMetal = primWood.copy(physicalMaterial = PhysicalMaterial.METAL)
        val primMetalHighBits = primWood.copy(physicalMaterial = 0xE0 or PhysicalMaterial.METAL)
        assertNotEquals(computeProjectPrimHash(primWood, pos), computeProjectPrimHash(primMetal, pos))
        assertEquals(computeProjectPrimHash(primMetal, pos), computeProjectPrimHash(primMetalHighBits, pos))

        val scene = SceneStore()
        val liveWood = SimObject(localId = 20L, fullId = UUID(0L, 20L), position = pos, physicalMaterial = PhysicalMaterial.WOOD)
        val liveGlass = liveWood.copy(physicalMaterial = PhysicalMaterial.GLASS)
        val liveGlassHighBits = liveWood.copy(physicalMaterial = 0xC0 or PhysicalMaterial.GLASS)
        assertNotEquals(computeLiveObjectHash(liveWood, scene), computeLiveObjectHash(liveGlass, scene))
        assertEquals(computeLiveObjectHash(liveGlass, scene), computeLiveObjectHash(liveGlassHighBits, scene))

        // Legacy v2 hash excludes physicalMaterial so pre-v3 manifests reconcile cleanly.
        assertEquals(computeLiveObjectHashV2(liveWood, scene), computeLiveObjectHashV2(liveGlass, scene))
        assertNotEquals(computeLiveObjectHash(liveWood, scene), computeLiveObjectHashV2(liveWood, scene))

        // Current v5 hash tracks both name and description, while legacy v3 hash excludes name.
        val propsA = ObjectPropertiesInfo(objectId = liveWood.fullId!!, name = "Alpha", description = "Desc")
        val propsB = propsA.copy(name = "Beta")
        assertNotEquals(computeLiveObjectHash(liveWood, scene, propsA), computeLiveObjectHash(liveWood, scene, propsB))
        assertEquals(computeLiveObjectHashV3(liveWood, scene, propsA), computeLiveObjectHashV3(liveWood, scene, propsB))
        assertNotEquals(computeLiveObjectHash(liveWood, scene, propsA), computeLiveObjectHashV3(liveWood, scene, propsA))
    }

    @Test
    fun syncHashesTrackNormalizedSculptStateAndRetainV4Compatibility() {
        val pos = Vec3(10f, 20f, 30f)
        val sculptUuidA = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val sculptUuidB = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        val primPlain = LocalScenePrim(
            localId = 1L,
            name = "Sculpted",
            x = 10f,
            y = 20f,
            z = 30f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            sculpt = null,
        )
        val primSculptA = primPlain.copy(sculpt = SculptInfo(assetId = sculptUuidA, type = 1))
        val primSculptAHighBits = primPlain.copy(sculpt = SculptInfo(assetId = sculptUuidA, type = 0x101))
        val primSculptATorus = primPlain.copy(sculpt = SculptInfo(assetId = sculptUuidA, type = 2))
        val primSculptB = primPlain.copy(sculpt = SculptInfo(assetId = sculptUuidB, type = 1))

        assertNotEquals(computeProjectPrimHash(primPlain, pos), computeProjectPrimHash(primSculptA, pos))
        assertEquals(computeProjectPrimHash(primSculptA, pos), computeProjectPrimHash(primSculptAHighBits, pos))
        assertNotEquals(computeProjectPrimHash(primSculptA, pos), computeProjectPrimHash(primSculptATorus, pos))
        assertNotEquals(computeProjectPrimHash(primSculptA, pos), computeProjectPrimHash(primSculptB, pos))

        val scene = SceneStore()
        val livePlain = SimObject(localId = 30L, fullId = UUID(0L, 30L), position = pos, sculpt = null)
        val liveSculptA = livePlain.copy(sculpt = SculptInfo(assetId = sculptUuidA, type = 1))
        val liveSculptB = livePlain.copy(sculpt = SculptInfo(assetId = sculptUuidB, type = 1))
        val props = ObjectPropertiesInfo(objectId = livePlain.fullId!!, name = "Sculpted", description = "")

        assertNotEquals(computeLiveObjectHash(livePlain, scene, props), computeLiveObjectHash(liveSculptA, scene, props))
        assertNotEquals(computeLiveObjectHash(liveSculptA, scene, props), computeLiveObjectHash(liveSculptB, scene, props))

        // Legacy v4 hash omits sculpt state so pre-v5 manifests reconcile without false remote drift.
        assertEquals(computeLiveObjectHashV4(livePlain, scene, props), computeLiveObjectHashV4(liveSculptA, scene, props))
        assertNotEquals(computeLiveObjectHash(livePlain, scene, props), computeLiveObjectHashV4(livePlain, scene, props))
    }

    @Test
    fun syncHashesTrackCanonicalFoliagePCodeSpeciesAndRetainV5Compatibility() {
        val pos = Vec3(10f, 20f, 30f)
        val primTreeOak = LocalScenePrim(
            localId = 1L,
            name = "Park Tree",
            x = 10f,
            y = 20f,
            z = 30f,
            sx = 4f,
            sy = 4f,
            sz = 8f,
            pcode = PCode.TREE,
            treeSpecies = 1,
        )
        val primNewTreeOak = primTreeOak.copy(pcode = PCode.NEW_TREE, treeSpecies = 1)
        val primTreePine = primTreeOak.copy(pcode = PCode.TREE, treeSpecies = 0)
        val primTreeUnknownSpecies = primTreeOak.copy(pcode = PCode.TREE, treeSpecies = 999)
        val primGrass = primTreeOak.copy(pcode = PCode.GRASS, treeSpecies = 0)
        val primBox = primTreeOak.copy(pcode = PCode.PRIM, treeSpecies = null)
        val primBoxStaleSpecies = primTreeOak.copy(pcode = PCode.PRIM, treeSpecies = 5)

        // TREE and NEW_TREE normalize identically; unknown species collapses onto default.
        assertEquals(computeProjectPrimHash(primTreeOak, pos), computeProjectPrimHash(primNewTreeOak, pos))
        assertEquals(computeProjectPrimHash(primTreePine, pos), computeProjectPrimHash(primTreeUnknownSpecies, pos))
        assertEquals(computeProjectPrimHash(primBox, pos), computeProjectPrimHash(primBoxStaleSpecies, pos))

        // Species and pcode changes invalidate the project hash.
        assertNotEquals(computeProjectPrimHash(primTreeOak, pos), computeProjectPrimHash(primTreePine, pos))
        assertNotEquals(computeProjectPrimHash(primTreePine, pos), computeProjectPrimHash(primGrass, pos))
        assertNotEquals(computeProjectPrimHash(primTreePine, pos), computeProjectPrimHash(primBox, pos))

        val scene = SceneStore()
        val fullId = UUID(0L, 40L)
        val props = ObjectPropertiesInfo(objectId = fullId, name = "Park Tree", description = "")
        val liveTreeOak = SimObject(
            localId = 40L,
            fullId = fullId,
            position = pos,
            scale = Vec3(4f, 4f, 8f),
            pcode = PCode.TREE,
            treeSpecies = 1,
        )
        val liveNewTreeOak = liveTreeOak.copy(pcode = PCode.NEW_TREE, treeSpecies = 1)
        val liveTreePine = liveTreeOak.copy(pcode = PCode.TREE, treeSpecies = 0)
        val liveGrass = liveTreeOak.copy(pcode = PCode.GRASS, treeSpecies = 0)

        assertEquals(computeLiveObjectHash(liveTreeOak, scene, props), computeLiveObjectHash(liveNewTreeOak, scene, props))
        assertNotEquals(computeLiveObjectHash(liveTreeOak, scene, props), computeLiveObjectHash(liveTreePine, scene, props))
        assertNotEquals(computeLiveObjectHash(liveTreePine, scene, props), computeLiveObjectHash(liveGrass, scene, props))

        // Legacy v5 hash omits pcode and treeSpecies so persisted v5 manifests do not trigger false drift.
        assertEquals(computeLiveObjectHashV5(liveTreeOak, scene, props), computeLiveObjectHashV5(liveTreePine, scene, props))
        assertEquals(computeLiveObjectHashV5(liveTreeOak, scene, props), computeLiveObjectHashV5(liveGrass, scene, props))
        assertNotEquals(computeLiveObjectHash(liveTreeOak, scene, props), computeLiveObjectHashV5(liveTreeOak, scene, props))
    }

    @Test
    fun provenanceTokenVerificationAndLegacyManifestDeserialization() {
        // Legacy on-disk manifest JSON without provenanceToken deserializes cleanly with "".
        val legacyJson = """
            {
              "schemaVersion": 2,
              "accountScope": "acct-1",
              "projectId": "proj-legacy",
              "projectName": "Legacy Build",
              "regionId": "region-1"
            }
        """.trimIndent()
        val legacyManifest = testJson.decodeFromString<StudioBuildSyncManifest>(legacyJson)
        assertEquals("", legacyManifest.provenanceToken)
        assertFalse(legacyManifest.matchesProvenance(StudioBuildManifestProvenance.UntrustedExternal))
        assertFalse(legacyManifest.matchesProvenance(StudioBuildManifestProvenance.VerifiedToken("")))
        assertFalse(legacyManifest.matchesProvenance(StudioBuildManifestProvenance.VerifiedToken("any")))
        assertTrue(legacyManifest.matchesProvenance(StudioBuildManifestProvenance.UserConfirmedBinding))

        // Generated tokens are 64-char hex, unique, and match only via VerifiedToken or UserConfirmedBinding.
        val tokenA = StudioBuildSyncManifest.generateProvenanceToken()
        val tokenB = StudioBuildSyncManifest.generateProvenanceToken()
        assertEquals(64, tokenA.length)
        assertTrue(tokenA.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(tokenA, tokenB)

        val tokenizedManifest = legacyManifest.copy(provenanceToken = tokenA)
        assertFalse(tokenizedManifest.matchesProvenance(StudioBuildManifestProvenance.UntrustedExternal))
        assertFalse(tokenizedManifest.matchesProvenance(StudioBuildManifestProvenance.VerifiedToken(tokenB)))
        assertTrue(tokenizedManifest.matchesProvenance(StudioBuildManifestProvenance.VerifiedToken(tokenA)))
        assertTrue(tokenizedManifest.matchesProvenance(StudioBuildManifestProvenance.UserConfirmedBinding))
    }

    @Test
    fun computeProjectPrimHashTracksResolvedLinksetTopologyAndLegacyRecordDeserializesCleanly() {
        val root = LocalScenePrim(localId = 1L, name = "Root", x = 10f, y = 20f, z = 30f, sx = 1f, sy = 1f, sz = 1f, parentId = 0L, linkOrder = 99)
        val childA = LocalScenePrim(localId = 2L, name = "ChildA", x = 11f, y = 20f, z = 30f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L, linkOrder = 10)
        val childB = LocalScenePrim(localId = 3L, name = "ChildB", x = 12f, y = 20f, z = 30f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L, linkOrder = 20)
        val grandchildC = LocalScenePrim(localId = 4L, name = "GrandchildC", x = 13f, y = 20f, z = 30f, sx = 1f, sy = 1f, sz = 1f, parentId = 2L, linkOrder = 15)

        val topo = resolveProjectLinksetTopologies(listOf(root, childA, childB, grandchildC))
        assertEquals(ProjectPrimLinksetTopology(rootProjectId = 1L, childOrderIndex = 0), topo[1L])
        assertEquals(ProjectPrimLinksetTopology(rootProjectId = 1L, childOrderIndex = 1), topo[2L])
        assertEquals(ProjectPrimLinksetTopology(rootProjectId = 1L, childOrderIndex = 2), topo[4L])
        assertEquals(ProjectPrimLinksetTopology(rootProjectId = 1L, childOrderIndex = 3), topo[3L])

        // Re-numbering linkOrder values without changing relative order yields identical normalized topology & hash.
        val renumbered = resolveProjectLinksetTopologies(
            listOf(
                root.copy(linkOrder = 0),
                childA.copy(linkOrder = 1),
                childB.copy(linkOrder = 3),
                grandchildC.copy(linkOrder = 2),
            ),
        )
        assertEquals(topo, renumbered)

        val pos = Vec3(11f, 20f, 30f)
        val hashOrder1 = computeProjectPrimHash(
            prim = childA,
            targetPosition = pos,
            linksetRootProjectId = topo.getValue(2L).rootProjectId,
            linkOrderIndex = topo.getValue(2L).childOrderIndex,
        )
        val hashOrder1Renumbered = computeProjectPrimHash(
            prim = childA.copy(linkOrder = 1),
            targetPosition = pos,
            linksetRootProjectId = renumbered.getValue(2L).rootProjectId,
            linkOrderIndex = renumbered.getValue(2L).childOrderIndex,
        )
        val hashOrder2 = computeProjectPrimHash(
            prim = childA,
            targetPosition = pos,
            linksetRootProjectId = 1L,
            linkOrderIndex = 2,
        )
        val hashDifferentRoot = computeProjectPrimHash(
            prim = childA,
            targetPosition = pos,
            linksetRootProjectId = 99L,
            linkOrderIndex = 1,
        )
        assertEquals(hashOrder1, hashOrder1Renumbered)
        assertNotEquals(hashOrder1, hashOrder2)
        assertNotEquals(hashOrder1, hashDifferentRoot)

        // Legacy StudioBuildSyncPrimRecord JSON without topology fields deserializes with null defaults.
        val legacyRecordJson = """
            {
              "localPrimId": 2,
              "gridFullId": "00000000-0000-0000-0000-000000000002",
              "lastSyncedPropertyHash": "legacy-v4-hash",
              "isLinksetRoot": false
            }
        """.trimIndent()
        val legacyRecord = testJson.decodeFromString<StudioBuildSyncPrimRecord>(legacyRecordJson)
        assertEquals(null, legacyRecord.lastSyncedLinksetRootProjectId)
        assertEquals(null, legacyRecord.lastSyncedLinkOrderIndex)
    }
}
