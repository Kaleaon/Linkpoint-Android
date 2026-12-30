package app.linkpoint.core.scene

import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

class LocalScenePrimMapperTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun simObjectToLocalScenePrimAndBackPreservesAllMappedFields() {
        val fullId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val face0Tex = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val matId = UUID.fromString("99999999-8888-7777-6666-555555555555")
        val sculptId = UUID.fromString("12345678-1234-5678-1234-567812345678")

        val original = SimObject(
            localId = 1042L,
            fullId = fullId,
            parentId = 1001L,
            pcode = PCode.PRIM,
            clickAction = ClickAction.SIT,
            scale = Vec3(1.5f, 2.25f, 0.75f),
            position = Vec3(128.5f, 64.25f, 30.0f),
            rotation = Quat(0.1f, 0.2f, 0.3f, 0.92736185f),
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 5,
                pathBegin = 0.1f,
                pathEnd = 0.9f,
                profileHollow = 0.35f,
                twist = 0.25f,
                taperX = -0.2f,
                taperY = 0.4f,
            ),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(0.8f, 0.6f, 0.4f, 0.9f),
                    repeatU = 2.0f,
                    repeatV = 3.0f,
                    offsetU = 0.1f,
                    offsetV = -0.2f,
                    rotation = 0.5f,
                    glow = 0.25f,
                    fullbright = true,
                    shininess = 2,
                    bumpiness = 5,
                    texGen = FaceAppearance.TEX_GEN_PLANAR,
                ),
                faces = mapOf(
                    0 to FaceAppearance(
                        textureId = face0Tex,
                        color = floatArrayOf(0.2f, 0.9f, 0.3f, 1.0f),
                        repeatU = 4.0f,
                        repeatV = 1.5f,
                        glow = 0.5f,
                    ),
                ),
            ),
            materialIds = listOf(matId),
            light = LightParams(
                colorR = 1f,
                colorG = 0.8f,
                colorB = 0.5f,
                intensity = 0.9f,
                radius = 12f,
                falloff = 0.5f,
                cutoff = 0.05f,
            ),
            sculpt = SculptInfo(assetId = sculptId, type = 1),
            hasFlexible = true,
            flexible = FlexibleParams(
                softness = 2,
                gravity = 0.3f,
                drag = 2.0f,
                wind = 0.5f,
                tension = 1.2f,
                force = Vec3(0.1f, 0f, 0f),
            ),
            isAnimesh = true,
            text = "Bench Marker",
            textColor = 0xFF00FF88.toInt(),
            updateFlags = 0x00000010L,
        )

        val mapped = original.toLocalScenePrim(name = "Custom Prim", linkOrder = 2)
        val restored = mapped.toSimObject()

        assertEquals(original.localId, restored.localId)
        assertEquals(original.fullId, restored.fullId)
        assertEquals(original.parentId, restored.parentId)
        assertEquals(original.pcode, restored.pcode)
        assertEquals(original.clickAction, restored.clickAction)
        assertEquals(original.scale, restored.scale)
        assertEquals(original.position, restored.position)
        assertEquals(original.rotation, restored.rotation)
        assertEquals(original.params, restored.params)
        assertEquals(original.textures, restored.textures)
        assertEquals(original.materialIds, restored.materialIds)
        assertEquals(original.light, restored.light)
        assertEquals(original.sculpt, restored.sculpt)
        assertEquals(true, restored.hasFlexible)
        assertEquals(original.flexible, restored.flexible)
        assertEquals(original.isAnimesh, restored.isAnimesh)
        assertEquals(original.text, restored.text)
        assertEquals(original.textColor, restored.textColor)
        assertEquals(original.updateFlags, restored.updateFlags)
    }

    @Test
    fun localTextureAssetsBundleIntoPfsAndReRegisterWithPreservedSyntheticUuid() {
        val sourceStore = StudioLocalAssetStore(
            projectDir = tempFolder.newFolder("source-assets"),
            pngCodec = MinimalRgbaPngCodec,
            autoLoad = false,
        )
        val rgba = ByteArray(4 * 4 * 4) { idx ->
            when (idx % 4) {
                0 -> 0xCC.toByte()
                1 -> 0x44.toByte()
                2 -> 0x88.toByte()
                else -> 0xFF.toByte()
            }
        }
        val (registeredEntry, _) = sourceStore.register(
            displayName = "Brick Swatch",
            width = 4,
            height = 4,
            rgbaBottomUp = rgba,
            hasAlpha = false,
        )
        val expectedPng = sourceStore.readPngBytes(registeredEntry.id)
        assertNotNull(expectedPng)

        val prim = SimObject(
            localId = 1001L,
            fullId = UUID(0L, 1001L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = registeredEntry.id,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        ).toLocalScenePrim()

        val bundled = LocalScenePrimMapper.collectReferencedLocalTextureAssets(
            prims = listOf(prim),
            textureStore = sourceStore,
        )
        assertEquals(setOf(registeredEntry.id), bundled.keys)
        assertEquals(PfsAssetKind.TEXTURE, bundled.getValue(registeredEntry.id).kind)
        assertEquals("png", bundled.getValue(registeredEntry.id).extension)
        assertArrayEquals(expectedPng, bundled.getValue(registeredEntry.id).bytes)

        val archiveBytes = ByteArrayOutputStream()
        val exportResult = PrimforgeProjectCodec.write(
            project = PrimforgeProject(
                manifest = PfsManifest(projectName = "Textured Scene"),
                regionName = "Textured Scene",
                prims = listOf(prim),
                assets = bundled,
            ),
            output = archiveBytes,
        )
        assertEquals(1, exportResult.primCount)
        assertEquals(1, exportResult.assetCount)

        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(archiveBytes.toByteArray()))
        assertEquals(1, imported.project.prims.size)
        assertTrue(imported.missingAssetIds.isEmpty())

        val targetStore = StudioLocalAssetStore(
            projectDir = tempFolder.newFolder("target-assets"),
            pngCodec = MinimalRgbaPngCodec,
            autoLoad = false,
        )
        val restoredCount = LocalScenePrimMapper.restoreBundledLocalTextures(
            project = imported.project,
            assetStore = targetStore,
        )
        assertEquals(1, restoredCount)
        assertTrue(targetStore.contains(registeredEntry.id))
        assertArrayEquals(expectedPng, targetStore.readPngBytes(registeredEntry.id))
        assertNotNull(targetStore.resolveTextureData(registeredEntry.id))
    }

    @Test
    fun toLocalScenePrimAndRestoreSceneSnapshotPreserveNameMediaInspectInventoryAndOverrides() {
        val fullId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val media = listOf(
            null,
            MediaEntry(homeUrl = "https://studio.local/display", currentUrl = "https://studio.local/display", autoPlay = true),
        )
        val inspect = ObjectInspectInfo(
            objectId = fullId,
            baseMask = InventoryPermissions.PERM_ALL,
            ownerMask = InventoryPermissions.PERM_ALL,
            name = "Display Pillar",
            description = "Main hall exhibit",
            saleType = 2,
            salePrice = 50,
        )
        val scripts = listOf(
            TaskInventoryItem(
                itemId = UUID.fromString("22222222-3333-4444-8555-666666666666"),
                parentId = fullId,
                assetId = UUID.fromString("33333333-4444-4555-8666-777777777777"),
                name = "Exhibit.lsl",
                description = "Rotates display",
                assetType = 10,
                invType = 10,
            ),
        )
        val overrides = mapOf(
            0 to MaterialOverride(metallicFactor = 0.9f, roughnessFactor = 0.1f, doubleSided = true),
        )
        val simObj = SimObject(
            localId = 1005L,
            fullId = fullId,
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 2f),
            mediaEntries = media,
        )

        val mapped = LocalScenePrimMapper.toLocalScenePrim(
            obj = simObj,
            inspectInfo = inspect,
            taskInventory = scripts,
            faceMaterialOverrides = overrides,
        )
        assertEquals("Display Pillar", mapped.name)
        assertEquals(media, mapped.mediaEntries)
        assertEquals(inspect, mapped.inspectInfo)
        assertEquals(scripts, mapped.taskInventory)
        assertEquals(overrides, mapped.faceMaterialOverrides)

        val restored = LocalScenePrimMapper.restoreSceneSnapshot(listOf(mapped))
        assertEquals(1, restored.objects.size)
        assertEquals(media, restored.objects.single().mediaEntries)
        assertEquals(mapOf(1005L to inspect), restored.inspectInfoByLocalId)
        assertEquals(mapOf(1005L to scripts), restored.taskInventoryByLocalId)
        assertEquals(mapOf(1005L to overrides), restored.faceMaterialOverridesByLocalId)
    }

    @Test
    fun collectReferencedLocalTextureAssetsScansFacesLightImageSculptParticlesOverridesAndPbrMaterials() {
        val store = StudioLocalAssetStore(
            projectDir = tempFolder.newFolder("all-sources-assets"),
            pngCodec = MinimalRgbaPngCodec,
            autoLoad = false,
        )
        fun registerSwatch(label: String, byteVal: Int): UUID {
            val rgba = ByteArray(4 * 4 * 4) { byteVal.toByte() }
            val (entry, _) = store.register(
                displayName = label,
                width = 4,
                height = 4,
                rgbaBottomUp = rgba,
                hasAlpha = false,
            )
            return entry.id
        }

        val defaultFaceTex = registerSwatch("Default Face", 0x11)
        val explicitFaceTex = registerSwatch("Explicit Face", 0x22)
        val lightImageTex = registerSwatch("Light Projector", 0x33)
        val sculptTex = registerSwatch("Sculpt Map", 0x44)
        val particleTex = registerSwatch("Particle Sprite", 0x55)
        val overrideTex = registerSwatch("Override Base", 0x66)
        val pbrMaterialTex = registerSwatch("PBR Normal", 0x77)
        val remoteGridTex = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val pbrMatId = UUID.fromString("99999999-8888-4777-8666-555555555555")

        val prim = SimObject(
            localId = 1010L,
            fullId = UUID(0L, 1010L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = defaultFaceTex,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = mapOf(
                    1 to FaceAppearance(
                        textureId = explicitFaceTex,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                    2 to FaceAppearance(
                        textureId = remoteGridTex,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                ),
            ),
            lightImage = LightImageParams(texture = lightImageTex, fov = 1f, focus = 0f, ambiance = 0f),
            sculpt = SculptInfo(assetId = sculptTex, type = 1),
            particles = ParticleParams(
                partFlags = 0L,
                pattern = 1,
                maxAge = 1f,
                startAge = 0f,
                innerAngle = 0f,
                outerAngle = 0f,
                burstRate = 0.1f,
                burstRadius = 0.5f,
                burstSpeedMin = 0.1f,
                burstSpeedMax = 0.5f,
                burstPartCount = 4,
                angularVelocity = Vec3.ZERO,
                partAcceleration = Vec3.ZERO,
                textureId = particleTex,
                targetId = FaceAppearance.NULL_ID,
                dataFlags = 0L,
                partMaxAge = 1f,
                startColor = floatArrayOf(1f, 1f, 1f, 1f),
                endColor = floatArrayOf(1f, 1f, 1f, 0f),
                startScaleX = 0.5f,
                startScaleY = 0.5f,
                endScaleX = 0.5f,
                endScaleY = 0.5f,
            ),
        ).toLocalScenePrim(
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(textures = listOf(overrideTex, remoteGridTex)),
            ),
        )
        val pbrMaterials = mapOf(
            pbrMatId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.NORMAL to pbrMaterialTex,
                    TextureSlot.BASE_COLOR to remoteGridTex,
                ),
            ),
        )

        val bundled = LocalScenePrimMapper.collectReferencedLocalTextureAssets(
            prims = listOf(prim),
            textureStore = store,
            pbrMaterials = pbrMaterials,
        )
        assertEquals(
            setOf(
                defaultFaceTex,
                explicitFaceTex,
                lightImageTex,
                sculptTex,
                particleTex,
                overrideTex,
                pbrMaterialTex,
            ),
            bundled.keys,
        )
    }

    @Test
    fun toLocalScenePrimRestoreSnapshotAndCollectAssetsHandleLegacyMaterialsAndMaps() {
        val store = StudioLocalAssetStore(
            projectDir = tempFolder.newFolder("legacy-map-assets"),
            pngCodec = MinimalRgbaPngCodec,
            autoLoad = false,
        )
        fun registerSwatch(label: String, byteVal: Int): UUID {
            val rgba = ByteArray(4 * 4 * 4) { byteVal.toByte() }
            val (entry, _) = store.register(
                displayName = label,
                width = 4,
                height = 4,
                rgbaBottomUp = rgba,
                hasAlpha = false,
            )
            return entry.id
        }

        val localNormTex = registerSwatch("Local Normal", 0x80)
        val localSpecTex = registerSwatch("Local Specular", 0xC0)
        val remoteTex = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val face0Legacy = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = localNormTex,
            normTransform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.5f),
            specMap = localSpecTex,
            specTransform = TextureTransform(offsetU = -0.1f, offsetV = 0.4f, scaleU = 1.5f, scaleV = 2.5f, rotation = -0.25f),
            specColorR = 0.9f,
            specColorG = 0.7f,
            specColorB = 0.5f,
            specColorA = 1f,
            specExp = 90,
            envIntensity = 48,
        )
        val face1Legacy = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.NONE,
            normMap = remoteTex,
            specMap = null,
        )
        val simObj = SimObject(
            localId = 2020L,
            fullId = UUID(0L, 2020L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
        )
        val legacyMap = mapOf(0 to face0Legacy, 1 to face1Legacy)
        val mapped = simObj.toLocalScenePrim(faceLegacyMaterials = legacyMap)
        assertEquals(legacyMap, mapped.faceLegacyMaterials)

        val restored = LocalScenePrimMapper.restoreSceneSnapshot(listOf(mapped))
        assertEquals(mapOf(2020L to legacyMap), restored.faceLegacyMaterialsByLocalId)

        val bundled = LocalScenePrimMapper.collectReferencedLocalTextureAssets(
            prims = listOf(mapped),
            textureStore = store,
        )
        assertEquals(setOf(localNormTex, localSpecTex), bundled.keys)
    }

    @Test
    fun simObjectAndLocalScenePrimPreserveAndMaskPhysicalMaterial() {
        val rawMetal = SimObject(
            localId = 3001L,
            fullId = UUID(0L, 3001L),
            physicalMaterial = 0xF0 or PhysicalMaterial.METAL,
        )
        val mapped = rawMetal.toLocalScenePrim(name = "Metal Beam")
        assertEquals(PhysicalMaterial.METAL, mapped.physicalMaterial)
        val restored = mapped.toSimObject()
        assertEquals(PhysicalMaterial.METAL, restored.physicalMaterial)

        val unmaskedPrim = mapped.copy(physicalMaterial = 0xA0 or PhysicalMaterial.GLASS)
        assertEquals(PhysicalMaterial.GLASS, unmaskedPrim.toSimObject().physicalMaterial)
    }

    @Test
    fun restoreSceneSnapshotPreservesLinkOrderAndBarePrimNamesWithoutInspectInfo() {
        val root = SimObject(
            localId = 4001L,
            fullId = UUID(0L, 4001L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(2f, 2f, 2f),
        ).toLocalScenePrim(name = "Tower Base", linkOrder = 0, inspectInfo = null)
        val childA = SimObject(
            localId = 4002L,
            fullId = UUID(0L, 4002L),
            parentId = 4001L,
            position = Vec3(0f, 0f, 2f),
            scale = Vec3(1f, 1f, 1f),
        ).toLocalScenePrim(name = "Upper Spire", linkOrder = 3, inspectInfo = null)
        val childB = SimObject(
            localId = 4003L,
            fullId = UUID(0L, 4003L),
            parentId = 4001L,
            position = Vec3(0f, 0f, 1f),
            scale = Vec3(1.5f, 1.5f, 1f),
        ).toLocalScenePrim(name = "Middle Ring", linkOrder = 1, inspectInfo = null)

        val restored = LocalScenePrimMapper.restoreSceneSnapshot(listOf(root, childA, childB))

        assertEquals(mapOf(4002L to 3, 4003L to 1), restored.linkOrderByLocalId)
        assertEquals(
            mapOf(4001L to "Tower Base", 4002L to "Upper Spire", 4003L to "Middle Ring"),
            restored.primNameByLocalId,
        )
        assertTrue(restored.inspectInfoByLocalId.isEmpty())
    }

    @Test
    fun restoreSceneSnapshotExtractsLinkOrderAndStandalonePrimNamesWithoutSyntheticInspectInfo() {
        val root = SimObject(
            localId = 4001L,
            fullId = UUID(0L, 4001L),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(2f, 2f, 1f),
        ).toLocalScenePrim(name = "Archway Root", linkOrder = 1)
        val childA = SimObject(
            localId = 4002L,
            fullId = UUID(0L, 4002L),
            parentId = 4001L,
            position = Vec3(0f, 1f, 1f),
            scale = Vec3(0.5f, 0.5f, 2f),
        ).toLocalScenePrim(name = "Left Column", linkOrder = 3)
        val childB = SimObject(
            localId = 4003L,
            fullId = UUID(0L, 4003L),
            parentId = 4001L,
            position = Vec3(0f, -1f, 1f),
            scale = Vec3(0.5f, 0.5f, 2f),
        ).toLocalScenePrim(name = "Right Column", linkOrder = 2)
        val unlinked = SimObject(
            localId = 4004L,
            fullId = UUID(0L, 4004L),
            position = Vec3(132f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
        ).toLocalScenePrim(name = "Loose Crate", linkOrder = 0)

        val restored = LocalScenePrimMapper.restoreSceneSnapshot(listOf(root, childA, childB, unlinked))

        assertEquals(4, restored.objects.size)
        assertTrue(restored.inspectInfoByLocalId.isEmpty())
        assertEquals(mapOf(4001L to 1, 4002L to 3, 4003L to 2), restored.linkOrderByLocalId)
        assertEquals(
            mapOf(
                4001L to "Archway Root",
                4002L to "Left Column",
                4003L to "Right Column",
                4004L to "Loose Crate",
            ),
            restored.primNameByLocalId,
        )

        val reExported = restored.objects.map { obj ->
            LocalScenePrimMapper.toLocalScenePrim(
                obj = obj,
                name = restored.primNameByLocalId[obj.localId],
                linkOrder = restored.linkOrderByLocalId[obj.localId] ?: 0,
                inspectInfo = restored.inspectInfoByLocalId[obj.localId],
            )
        }
        val reExportedById = reExported.associateBy { it.localId }
        assertEquals(listOf(4003L, 4002L), reExported.filter { it.parentId == 4001L }.sortedBy { it.linkOrder }.map { it.localId })
        assertEquals("Archway Root", reExportedById.getValue(4001L).name)
        assertEquals(1, reExportedById.getValue(4001L).linkOrder)
        assertNull(reExportedById.getValue(4001L).inspectInfo)
        assertEquals("Left Column", reExportedById.getValue(4002L).name)
        assertEquals(3, reExportedById.getValue(4002L).linkOrder)
        assertNull(reExportedById.getValue(4002L).inspectInfo)
        assertEquals("Right Column", reExportedById.getValue(4003L).name)
        assertEquals(2, reExportedById.getValue(4003L).linkOrder)
        assertNull(reExportedById.getValue(4003L).inspectInfo)
        assertEquals("Loose Crate", reExportedById.getValue(4004L).name)
        assertEquals(0, reExportedById.getValue(4004L).linkOrder)
        assertNull(reExportedById.getValue(4004L).inspectInfo)
    }

    @Test
    fun collectReferencedLocalTextureAssetsIncludesPbrExtensionTextureSlots() {
        val store = StudioLocalAssetStore(
            projectDir = tempFolder.newFolder("pbr-ext-local-assets"),
            pngCodec = MinimalRgbaPngCodec,
            autoLoad = false,
        )
        fun registerSwatch(label: String, byteVal: Int): UUID {
            val rgba = ByteArray(2 * 2 * 4) { byteVal.toByte() }
            val (entry, _) = store.register(
                displayName = label,
                width = 2,
                height = 2,
                rgbaBottomUp = rgba,
                hasAlpha = false,
                pngBytes = MinimalRgbaPngCodec.encodePng(rgba, 2, 2),
            )
            return entry.id
        }

        val specTexId = registerSwatch("spec.png", 10)
        val specColorTexId = registerSwatch("spec-color.png", 20)
        val transTexId = registerSwatch("trans.png", 30)
        val thickTexId = registerSwatch("thick.png", 40)
        val matId = UUID.randomUUID()
        val pbrMaterial = GltfMaterial(
            specularTextureId = specTexId,
            specularColorTextureId = specColorTexId,
            transmissionTextureId = transTexId,
            thicknessTextureId = thickTexId,
        )

        val bundled = LocalScenePrimMapper.collectReferencedLocalTextureAssets(
            prims = emptyList(),
            textureStore = store,
            pbrMaterials = mapOf(matId to pbrMaterial),
        )
        assertEquals(setOf(specTexId, specColorTexId, transTexId, thickTexId), bundled.keys)
    }

    @Test
    fun toLocalScenePrimToSimObjectAndRestoreSceneSnapshotPreserveFoliageTreeSpecies() {
        val pineTree = SimObject(
            localId = 5001L,
            fullId = UUID(0L, 5001L),
            pcode = PCode.TREE,
            treeSpecies = 0,
            position = Vec3(120f, 128f, 25f),
            scale = Vec3(3f, 3f, 6f),
        )
        val oakNewTree = SimObject(
            localId = 5002L,
            fullId = UUID(0L, 5002L),
            pcode = PCode.NEW_TREE,
            treeSpecies = 4,
            position = Vec3(124f, 128f, 25f),
            scale = Vec3(4f, 4f, 7f),
        )
        val tallGrass = SimObject(
            localId = 5003L,
            fullId = UUID(0L, 5003L),
            pcode = PCode.GRASS,
            treeSpecies = 2,
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(2f, 2f, 1f),
        )
        val standardPrim = SimObject(
            localId = 5004L,
            fullId = UUID(0L, 5004L),
            pcode = PCode.PRIM,
            position = Vec3(132f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
        )

        val mapped = listOf(
            pineTree.toLocalScenePrim(name = "Pine Tree"),
            oakNewTree.toLocalScenePrim(name = "Oak Tree"),
            tallGrass.toLocalScenePrim(name = "Tall Grass"),
            standardPrim.toLocalScenePrim(name = "Stone Block"),
        )
        assertEquals(0, mapped[0].treeSpecies)
        assertEquals(4, mapped[1].treeSpecies)
        assertEquals(2, mapped[2].treeSpecies)
        assertNull(mapped[3].treeSpecies)

        val directRestored = mapped.map { it.toSimObject() }
        assertEquals(PCode.TREE, directRestored[0].pcode)
        assertEquals(0, directRestored[0].treeSpecies)
        assertEquals(PCode.NEW_TREE, directRestored[1].pcode)
        assertEquals(4, directRestored[1].treeSpecies)
        assertEquals(PCode.GRASS, directRestored[2].pcode)
        assertEquals(2, directRestored[2].treeSpecies)
        assertEquals(PCode.PRIM, directRestored[3].pcode)
        assertNull(directRestored[3].treeSpecies)

        val snapshot = LocalScenePrimMapper.restoreSceneSnapshot(mapped)
        val byId = snapshot.objects.associateBy { it.localId }
        assertEquals(0, byId.getValue(5001L).treeSpecies)
        assertEquals(4, byId.getValue(5002L).treeSpecies)
        assertEquals(2, byId.getValue(5003L).treeSpecies)
        assertNull(byId.getValue(5004L).treeSpecies)
    }
}
