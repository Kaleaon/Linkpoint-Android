package app.linkpoint.viewer.ui

import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BuildStudioMaterialSwatchLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val diffuseTexA = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val diffuseTexB = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val normTexId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val specTexId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val pbrBaseId = UUID.fromString("55555555-5555-5555-5555-555555555555")
    private val mediaMaterialId = UUID.fromString("66666666-6666-6666-6666-666666666666")

    private fun sampleSwatch(
        label: String,
        pinned: Boolean = false,
        legacyMaterial: LegacyMaterial? = null,
        pbrBaseMaterialId: UUID? = null,
        pbrOverride: GltfMaterial? = null,
        diffuseTex: UUID = diffuseTexA,
    ): MaterialSwatch = MaterialSwatch(
        label = label,
        pinned = pinned,
        faceAppearance = CopiedFaceParameters(
            textureId = diffuseTex,
            color = floatArrayOf(0.8f, 0.4f, 0.2f, 0.9f),
            repeatU = 3f,
            repeatV = 2f,
            offsetU = 0.25f,
            offsetV = -0.15f,
            rotation = 0.5f,
            glow = 0.2f,
            fullbright = true,
            bumpiness = 3,
            shininess = 3,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        ),
        legacyMaterial = legacyMaterial,
        pbrBaseMaterialId = pbrBaseMaterialId,
        pbrOverride = pbrOverride,
        sourceObjectName = "Box",
        sourceFaceIndex = 1,
    )

    @Test
    fun accountGridAndDisconnectNeverReuseOldSwatchTray() {
        val registry = BuildStudioSwatchSessionRegistry()
        val accountA = requireNotNull(ChatSessionScope.ofOrNull("grid-a", UUID.randomUUID()))
        val otherAccountId = UUID.randomUUID()
        val accountB = requireNotNull(ChatSessionScope.ofOrNull("grid-a", otherAccountId))
        val otherGrid = requireNotNull(ChatSessionScope.ofOrNull("grid-b", otherAccountId))
        val first = registry.bind(accountA)
        val _ = first.add(sampleSwatch("Private account A"))
        assertTrue(first === registry.bind(accountA))
        val second = registry.bind(accountB)
        assertTrue(first.swatches.value.isEmpty())
        assertTrue(second.swatches.value.isEmpty())
        // A late callback holding the old instance cannot publish to the current account.
        val _ = first.add(sampleSwatch("Late A"))
        assertTrue(second.swatches.value.isEmpty())
        val _ = second.add(sampleSwatch("Grid A"))
        assertTrue(registry.bind(otherGrid).swatches.value.isEmpty())
        val _ = registry.bind(null)
        assertTrue(registry.bind(accountA).swatches.value.isEmpty())
    }

    @Test
    fun faceDropperRejectsRecycledOrMissingGlobalIdentity() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        assertEquals(prim.fullId, BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(state.scene, prim)?.fullId)
        assertNull(BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(state.scene, prim.copy(fullId = UUID.randomUUID())))
        assertNull(BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(state.scene, prim.copy(fullId = null)))
        assertNull(BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(SceneStore(), prim))
    }

    @Test
    fun addSwatchEnforcesMaxCapacityAndEvictsOldestUnpinnedWhilePreservingPinned() {
        var list = emptyList<MaterialSwatch>()
        for (i in 1..BuildStudioMaterialSwatchLogic.MAX_SWATCHES) {
            val res = BuildStudioMaterialSwatchLogic.addSwatch(list, sampleSwatch("S$i"))
            assertTrue(res is SwatchAddResult.Added)
            list = (res as SwatchAddResult.Added).swatches
        }
        assertEquals(BuildStudioMaterialSwatchLogic.MAX_SWATCHES, list.size)
        // Oldest is at the end ("S1"). Pin "S1" so "S2" becomes the oldest unpinned entry.
        val oldestId = list.last().id
        assertEquals("S1", list.last().label)
        list = BuildStudioMaterialSwatchLogic.togglePin(list, oldestId)
        assertTrue(list.last().pinned)

        val added13 = BuildStudioMaterialSwatchLogic.addSwatch(list, sampleSwatch("S13"))
        assertTrue(added13 is SwatchAddResult.Added)
        val after13 = (added13 as SwatchAddResult.Added).swatches
        assertEquals(BuildStudioMaterialSwatchLogic.MAX_SWATCHES, after13.size)
        assertEquals("S13", after13.first().label)
        assertTrue(after13.any { it.label == "S1" && it.pinned })
        assertFalse(after13.any { it.label == "S2" })

        // Pin all 12 entries; adding a 13th returns TrayFullAllPinned without mutating list.
        val allPinned = after13.map { it.copy(pinned = true) }
        val blocked = BuildStudioMaterialSwatchLogic.addSwatch(allPinned, sampleSwatch("S14"))
        assertTrue(blocked is SwatchAddResult.TrayFullAllPinned)
        assertEquals(allPinned, (blocked as SwatchAddResult.TrayFullAllPinned).swatches)

        // clearUnpinned removes only unpinned entries; removeSwatch removes by ID.
        val cleared = BuildStudioMaterialSwatchLogic.clearUnpinned(after13)
        assertEquals(1, cleared.size)
        assertEquals("S1", cleared.single().label)
        assertTrue(BuildStudioMaterialSwatchLogic.removeSwatch(cleared, oldestId).isEmpty())
    }

    @Test
    fun mergeFaceAppearanceAppliesSelectedChannelsAndPreservesSharedMediaFlags() {
        val target = FaceAppearance(
            textureId = diffuseTexB,
            color = floatArrayOf(0.1f, 0.2f, 0.3f, 1.0f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            fullbright = false,
            bumpiness = 0,
            shininess = 0,
            texGen = FaceAppearance.TEX_GEN_DEFAULT,
            materialId = mediaMaterialId,
            hasMedia = true,
            mediaReservedFlags = 0x1A,
        )
        val swatch = sampleSwatch("Painted")

        // Diffuse only: color/texture/glow/fullbright/bump/shiny updated, UV/Scale & Shared Media untouched
        val diffuseOnly = BuildStudioMaterialSwatchLogic.mergeFaceAppearance(
            target = target,
            swatch = swatch,
            channels = MaterialSwatchApplyChannels(diffuse = true, blinnPhong = false, pbrMaterial = false, uvScale = false),
        )
        assertEquals(diffuseTexA, diffuseOnly.textureId)
        assertEquals(0.2f, diffuseOnly.glow, 1e-4f)
        assertTrue(diffuseOnly.fullbright)
        assertEquals(1f, diffuseOnly.repeatU, 1e-4f)
        assertEquals(FaceAppearance.TEX_GEN_DEFAULT, diffuseOnly.texGen)
        assertTrue(diffuseOnly.hasMedia)
        assertEquals(0x1A, diffuseOnly.mediaReservedFlags)
        assertEquals(mediaMaterialId, diffuseOnly.materialId)

        // UV / Scale only: repeats/offsets/rotation/texGen updated, diffuse & Shared Media untouched
        val uvOnly = BuildStudioMaterialSwatchLogic.mergeFaceAppearance(
            target = target,
            swatch = swatch,
            channels = MaterialSwatchApplyChannels(diffuse = false, blinnPhong = false, pbrMaterial = false, uvScale = true),
        )
        assertEquals(diffuseTexB, uvOnly.textureId)
        assertFalse(uvOnly.fullbright)
        assertEquals(3f, uvOnly.repeatU, 1e-4f)
        assertEquals(2f, uvOnly.repeatV, 1e-4f)
        assertEquals(0.25f, uvOnly.offsetU, 1e-4f)
        assertEquals(FaceAppearance.TEX_GEN_PLANAR, uvOnly.texGen)
        assertTrue(uvOnly.hasMedia)
        assertEquals(0x1A, uvOnly.mediaReservedFlags)
        assertEquals(mediaMaterialId, uvOnly.materialId)
    }

    @Test
    fun checkCapabilitiesGatesLivePbrAndBlinnPhongWritesAndAllowsOffline() {
        val legacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = normTexId,
            specMap = specTexId,
        )
        val pbrMat = GltfMaterial(
            baseColor = floatArrayOf(0.5f, 0.7f, 0.9f, 1f),
            metallicFactor = 0.8f,
            roughnessFactor = 0.25f,
        )
        val swatch = sampleSwatch(
            label = "Hybrid",
            legacyMaterial = legacyMat,
            pbrBaseMaterialId = pbrBaseId,
            pbrOverride = pbrMat,
        )
        val allChannels = MaterialSwatchApplyChannels()

        // Live session with empty capabilities blocks both ModifyMaterialParams and RenderMaterials
        val missingBoth = BuildStudioMaterialSwatchLogic.checkCapabilities(
            isLiveSession = true,
            capabilities = emptyMap(),
            swatch = swatch,
            channels = allChannels,
        )
        assertTrue(missingBoth is SwatchCapabilityCheck.MissingCapabilities)
        val missingList = (missingBoth as SwatchCapabilityCheck.MissingCapabilities).missing
        assertTrue(BuildStudioTextureLogic.MODIFY_MATERIAL_PARAMS_CAP in missingList)
        assertTrue(BuildStudioTextureLogic.RENDER_MATERIALS_CAP in missingList)

        // Live session with both capabilities succeeds
        val allowedLive = BuildStudioMaterialSwatchLogic.checkCapabilities(
            isLiveSession = true,
            capabilities = mapOf(
                BuildStudioTextureLogic.MODIFY_MATERIAL_PARAMS_CAP to "https://sim.example/modify",
                BuildStudioTextureLogic.RENDER_MATERIALS_CAP to "https://sim.example/render",
            ),
            swatch = swatch,
            channels = allChannels,
        )
        assertEquals(SwatchCapabilityCheck.Allowed, allowedLive)

        // Offline session always allows even with empty capabilities
        val allowedOffline = BuildStudioMaterialSwatchLogic.checkCapabilities(
            isLiveSession = false,
            capabilities = emptyMap(),
            swatch = swatch,
            channels = allChannels,
        )
        assertEquals(SwatchCapabilityCheck.Allowed, allowedOffline)
    }

    @Test
    fun sampleFaceToSwatchAndApplySwatchToTargetRoundTripAcrossOfflineScene() = runBlocking {
        val state = OfflineBuildStudioState()
        val sourcePrim = state.createPrim()
        val targetPrim = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)

        val legacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
            normMap = normTexId,
            specMap = specTexId,
            specExp = 180,
            envIntensity = 60,
        )
        val pbrMat = GltfMaterial(
            baseColor = floatArrayOf(0.25f, 0.65f, 0.85f, 1.0f),
            metallicFactor = 0.9f,
            roughnessFactor = 0.2f,
            alphaMode = AlphaMode.OPAQUE,
            doubleSided = true,
        )

        // Populate source prim face 0 with diffuse, UV, Blinn-Phong, and PBR base+override
        val sourceTe = TextureEntry(
            FaceAppearance(
                textureId = diffuseTexA,
                color = floatArrayOf(0.9f, 0.8f, 0.7f, 1f),
                repeatU = 4f,
                repeatV = 3f,
                glow = 0.15f,
            ),
            emptyMap(),
        )
        assertTrue(backend.updateObjectTextureEntry(sourcePrim.localId, sourceTe, onError = {}))
        assertTrue(backend.commitLegacyMaterialEdit(sourcePrim.localId, listOf(0), legacyMat, onError = {}))
        val sourceFullId = requireNotNull(sourcePrim.fullId)
        assertTrue(backend.applyBaseMaterial(sourcePrim.localId, sourceFullId, listOf(0), pbrBaseId, onError = {}))
        assertTrue(backend.commitFacesMaterialEdit(sourcePrim.localId, sourceFullId, listOf(0), pbrMat, onError = {}))

        // Sample source prim face 0 into a MaterialSwatch
        val liveSource = state.scene.get(sourcePrim.localId)!!
        val sampled = BuildStudioMaterialSwatchLogic.sampleFaceToSwatch(
            obj = liveSource,
            faceIndex = 0,
            scene = state.scene,
            label = "Chrome (Face 0)",
            sourceObjectName = "Chrome",
        )
        assertEquals(diffuseTexA, sampled.faceAppearance.textureId)
        assertEquals(4f, sampled.faceAppearance.repeatU, 1e-4f)
        assertEquals(legacyMat, sampled.legacyMaterial)
        assertEquals(pbrBaseId, sampled.pbrBaseMaterialId)
        assertNotNull(sampled.pbrOverride)
        assertEquals(0.9f, sampled.pbrOverride!!.metallicFactor, 1e-4f)
        assertTrue(sampled.hasPbr)
        assertTrue(sampled.hasLegacyMaterial)

        // Apply swatch onto targetPrim face 1 with all channels enabled
        val liveTarget = state.scene.get(targetPrim.localId)!!
        val outcome = BuildStudioMaterialSwatchLogic.applySwatchToTarget(
            backend = backend,
            targetObject = liveTarget,
            currentTextureSnapshot = BuildTextureSnapshot.from(liveTarget.textures!!),
            currentLegacyMaterialSnapshot = BuildLegacyMaterialSnapshot(
                faces = state.scene.localLegacyMaterialsFor(liveTarget.localId).orEmpty(),
            ),
            currentPbrMaterialSnapshot = BuildPbrMaterialSnapshot.from(
                obj = liveTarget,
                faceOverrides = state.scene.overridesFor(liveTarget.localId),
            ),
            faceIdx = 1,
            faceCount = 6,
            swatch = sampled,
            channels = MaterialSwatchApplyChannels(),
            capabilities = emptyMap(),
        )
        assertTrue(outcome is SwatchApplyOutcome.Applied)
        val applied = outcome as SwatchApplyOutcome.Applied
        assertTrue(applied.appliedTexture)
        assertTrue(applied.appliedLegacyMaterial)
        assertTrue(applied.appliedPbr)

        val updatedTarget = state.scene.get(targetPrim.localId)!!
        assertEquals(diffuseTexA, updatedTarget.textures!!.face(1).textureId)
        assertEquals(4f, updatedTarget.textures!!.face(1).repeatU, 1e-4f)
        assertEquals(legacyMat, state.scene.localLegacyMaterialsFor(targetPrim.localId)?.get(1))
        assertEquals(pbrBaseId, BuildStudioTextureLogic.resolveFaceMaterialId(updatedTarget.materialIds, 1))
        val targetPbrOverride = state.scene.overridesFor(targetPrim.localId)?.get(1)
        assertNotNull(targetPbrOverride)
        assertEquals(0.9f, targetPbrOverride!!.metallicFactor!!, 1e-4f)
        assertNull(state.scene.overridesFor(targetPrim.localId)?.get(0))
    }

    @Test
    fun lateLegacyFailureRetainsSuccessfulTextureSnapshotForUndo() = runBlocking {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backing = OfflineSceneBuildBackend(state)
        val backend = object : BuildMutationBackend by backing {
            override suspend fun commitLegacyMaterialEdit(
                localId: Long,
                faceIndices: Collection<Int>,
                material: LegacyMaterial?,
                onError: (String) -> Unit,
            ): Boolean {
                onError("Legacy material rejected")
                return false
            }
        }
        val original = BuildTextureSnapshot.from(requireNotNull(prim.textures))
        val outcome = BuildStudioMaterialSwatchLogic.applySwatchToTarget(
            backend = backend,
            targetObject = prim,
            currentTextureSnapshot = original,
            currentLegacyMaterialSnapshot = BuildLegacyMaterialSnapshot(),
            currentPbrMaterialSnapshot = BuildPbrMaterialSnapshot(),
            faceIdx = 0,
            faceCount = 6,
            swatch = sampleSwatch("Partial", legacyMaterial = LegacyMaterial(normMap = normTexId)),
            channels = MaterialSwatchApplyChannels(),
            capabilities = emptyMap(),
        )
        assertTrue(outcome is SwatchApplyOutcome.Applied)
        val partial = outcome as SwatchApplyOutcome.Applied
        assertTrue(partial.partialFailure)
        assertTrue(partial.appliedTexture)
        assertFalse(partial.appliedLegacyMaterial)
        assertEquals("Legacy material rejected", partial.errorMessage)
        assertEquals(diffuseTexA, partial.nextTextureSnapshot.toTextureEntry().face(0).textureId)
        assertEquals(diffuseTexA, state.scene.get(prim.localId)!!.textures!!.face(0).textureId)
    }

    @Test
    fun pbrWithoutObjectUuidBlocksBeforeApplyingDiffuse() = runBlocking {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backing = OfflineSceneBuildBackend(state)
        val original = BuildTextureSnapshot.from(requireNotNull(prim.textures))
        val outcome = BuildStudioMaterialSwatchLogic.applySwatchToTarget(
            backend = backing,
            targetObject = prim.copy(fullId = null),
            currentTextureSnapshot = original,
            currentLegacyMaterialSnapshot = BuildLegacyMaterialSnapshot(),
            currentPbrMaterialSnapshot = BuildPbrMaterialSnapshot(),
            faceIdx = 0,
            faceCount = 6,
            swatch = sampleSwatch("Missing UUID", pbrBaseMaterialId = pbrBaseId),
            channels = MaterialSwatchApplyChannels(),
            capabilities = emptyMap(),
        )
        assertTrue(outcome is SwatchApplyOutcome.Blocked)
        assertEquals(original, BuildTextureSnapshot.from(requireNotNull(state.scene.get(prim.localId)?.textures)))
    }

    @Test
    fun encodeAndDecodeSwatchesJsonRoundTripsLegacyAndPbrFields() {
        val legacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 140,
            normMap = normTexId,
            normTransform = TextureTransform(offsetU = 0.1f, offsetV = -0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.4f),
            specMap = specTexId,
            specExp = 192,
            envIntensity = 75,
        )
        val pbrMat = GltfMaterial(
            baseColor = floatArrayOf(0.4f, 0.5f, 0.6f, 1.0f),
            metallicFactor = 0.7f,
            roughnessFactor = 0.35f,
            emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
        )
        val swatches = listOf(
            sampleSwatch("Alloy", pinned = true, legacyMaterial = legacyMat, pbrBaseMaterialId = pbrBaseId, pbrOverride = pbrMat),
            sampleSwatch("Simple", pinned = false),
        )

        val encoded = BuildStudioMaterialSwatchLogic.encodeSwatchesJson(swatches)
        val decoded = BuildStudioMaterialSwatchLogic.decodeSwatchesJson(encoded)
        assertEquals(2, decoded.size)
        assertEquals("Alloy", decoded[0].label)
        assertTrue(decoded[0].pinned)
        assertEquals(legacyMat, decoded[0].legacyMaterial)
        assertEquals(pbrBaseId, decoded[0].pbrBaseMaterialId)
        assertNotNull(decoded[0].pbrOverride)
        assertEquals(0.7f, decoded[0].pbrOverride!!.metallicFactor, 1e-4f)
        assertEquals("Simple", decoded[1].label)
        assertFalse(decoded[1].pinned)
        assertNull(decoded[1].pbrOverride)
    }

    @Test
    fun sampleFaceToSwatchWorksOnEmptySceneStoreWithoutCrashing() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val emptyScene = SceneStore()
        val swatch = BuildStudioMaterialSwatchLogic.sampleFaceToSwatch(
            obj = prim,
            faceIndex = 0,
            scene = emptyScene,
            label = "   ",
        )
        assertEquals("", swatch.label)
        assertEquals(0, swatch.sourceFaceIndex)
        assertFalse(swatch.hasPbr)
        assertFalse(swatch.hasLegacyMaterial)
    }

    @Test
    fun applySwatchToTargetReturnsTypedBlockReasonsWithoutEnglishLiterals() = runBlocking {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)
        val liveTarget = state.scene.get(prim.localId)!!
        val pbrSwatch = sampleSwatch("Metal", pbrBaseMaterialId = pbrBaseId)

        val noChannelsOutcome = BuildStudioMaterialSwatchLogic.applySwatchToTarget(
            backend = backend,
            targetObject = liveTarget,
            currentTextureSnapshot = BuildTextureSnapshot.from(liveTarget.textures!!),
            currentLegacyMaterialSnapshot = BuildLegacyMaterialSnapshot(),
            currentPbrMaterialSnapshot = BuildPbrMaterialSnapshot(),
            faceIdx = 0,
            faceCount = 6,
            swatch = pbrSwatch,
            channels = MaterialSwatchApplyChannels(
                diffuse = false,
                blinnPhong = false,
                pbrMaterial = false,
                uvScale = false,
            ),
            capabilities = emptyMap(),
        )
        assertEquals(
            SwatchApplyOutcome.Blocked(reason = SwatchApplyBlockReason.NO_CHANNELS_SELECTED),
            noChannelsOutcome,
        )

        val targetWithoutUuid = liveTarget.copy(fullId = null)
        val missingUuidOutcome = BuildStudioMaterialSwatchLogic.applySwatchToTarget(
            backend = backend,
            targetObject = targetWithoutUuid,
            currentTextureSnapshot = BuildTextureSnapshot.from(liveTarget.textures!!),
            currentLegacyMaterialSnapshot = BuildLegacyMaterialSnapshot(),
            currentPbrMaterialSnapshot = BuildPbrMaterialSnapshot(),
            faceIdx = 0,
            faceCount = 6,
            swatch = pbrSwatch,
            channels = MaterialSwatchApplyChannels(
                diffuse = false,
                blinnPhong = false,
                pbrMaterial = true,
                uvScale = false,
            ),
            capabilities = emptyMap(),
        )
        assertEquals(
            SwatchApplyOutcome.Blocked(reason = SwatchApplyBlockReason.OBJECT_UUID_UNAVAILABLE),
            missingUuidOutcome,
        )
    }

    @Test
    fun removeWithSnapshotAndRestorePreservesIndexAndRespectsPinnedCapacity() {
        val session = BuildStudioMaterialSwatchSession()
        val first = sampleSwatch("First")
        val second = sampleSwatch("Second")
        val third = sampleSwatch("Third")
        val _ = session.add(first)
        val _ = session.add(second)
        val _ = session.add(third)
        // add() prepends: [third, second, first]
        assertEquals(listOf(third.id, second.id, first.id), session.swatches.value.map { it.id })

        // Removing middle swatch captures index 1 and restores it back to index 1.
        val snapshot = requireNotNull(session.removeWithSnapshot(second.id))
        assertEquals(1, snapshot.index)
        assertEquals(second.id, snapshot.swatch.id)
        assertEquals(listOf(third.id, first.id), session.swatches.value.map { it.id })

        assertTrue(session.restore(snapshot))
        assertEquals(listOf(third.id, second.id, first.id), session.swatches.value.map { it.id })

        // Removing missing ID returns null.
        assertEquals(null, session.removeWithSnapshot(UUID.randomUUID()))

        // When tray is full with all pinned swatches, restore refuses to evict pinned entries.
        session.clearAll()
        repeat(BuildStudioMaterialSwatchSession.MAX_SWATCHES) { i ->
            val _ = session.add(sampleSwatch("Pinned $i", pinned = true))
        }
        assertFalse(session.restore(snapshot))
        assertEquals(BuildStudioMaterialSwatchSession.MAX_SWATCHES, session.swatches.value.size)
        assertFalse(session.swatches.value.any { it.id == second.id })
    }
}
