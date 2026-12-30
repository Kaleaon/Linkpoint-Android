package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.TextureTransformOverride
import app.linkpoint.core.scene.Vec3
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PrimforgeProjectCodecTest {

    @Test
    fun roundTripMultiPartLinksetPreservesAllTwelvePrimDataGroupsAndAssets() {
        val rootFullId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val childFullId = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val bundledTexId = UUID.fromString("20000000-0000-4000-8000-000000000010")
        val faceTexId = UUID.fromString("20000000-0000-4000-8000-000000000011")
        val missingExternalTexId = UUID.fromString("20000000-0000-4000-8000-000000000099")
        val sculptAssetId = UUID.fromString("30000000-0000-4000-8000-000000000020")
        val lightProjTexId = UUID.fromString("40000000-0000-4000-8000-000000000030")
        val particleTexId = UUID.fromString("50000000-0000-4000-8000-000000000040")
        val particleTargetId = UUID.fromString("50000000-0000-4000-8000-000000000041")
        val legacyMatId = UUID.fromString("60000000-0000-4000-8000-000000000050")
        val pbrMatId = UUID.fromString("70000000-0000-4000-8000-000000000060")
        val pbrNormalTexId = UUID.fromString("70000000-0000-4000-8000-000000000061")

        val rootTextures = TextureEntry(
            default = FaceAppearance(
                textureId = bundledTexId,
                color = floatArrayOf(0.85f, 0.72f, 0.55f, 0.95f),
                repeatU = 2.5f,
                repeatV = 3.0f,
                glow = 0.15f,
                offsetU = 0.125f,
                offsetV = -0.25f,
                rotation = 0.7853982f,
                fullbright = true,
                materialId = legacyMatId,
                bumpiness = 7,
                shininess = 2,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
                hasMedia = true,
                mediaReservedFlags = 0x10,
            ),
            faces = mapOf(
                2 to FaceAppearance(
                    textureId = faceTexId,
                    color = floatArrayOf(0.2f, 0.4f, 0.9f, 1f),
                    repeatU = 1.5f,
                    repeatV = 1.5f,
                    glow = 0.35f,
                    offsetU = 0.05f,
                    offsetV = 0.1f,
                    rotation = 1.5707964f,
                    fullbright = false,
                    materialId = FaceAppearance.NULL_ID,
                    bumpiness = 3,
                    shininess = 1,
                    texGen = FaceAppearance.TEX_GEN_DEFAULT,
                    hasMedia = false,
                    mediaReservedFlags = 0,
                ),
            ),
        )

        val rootPrim = LocalScenePrim(
            localId = 101L,
            name = "Observatory Dome Root",
            x = 128.5f,
            y = 132.25f,
            z = 31.75f,
            sx = 6.5f,
            sy = 6.5f,
            sz = 4.25f,
            fullId = rootFullId,
            parentId = 0L,
            linkOrder = 1,
            rotation = Quat(0.1f, 0.2f, 0.3f, 0.92736185f).normalized(),
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0x15,
                pathBegin = 0.05f,
                pathEnd = 0.92f,
                pathScaleX = 0.85f,
                pathScaleY = 0.65f,
                shearX = 0.12f,
                shearY = -0.08f,
                twist = 0.45f,
                twistBegin = -0.15f,
                radiusOffset = 0.22f,
                taperX = 0.3f,
                taperY = -0.2f,
                revolutions = 2.5f,
                skew = 0.18f,
                profileBegin = 0.1f,
                profileEnd = 0.85f,
                profileHollow = 0.42f,
            ),
            textures = rootTextures,
            materialIds = listOf(pbrMatId, FaceAppearance.NULL_ID, pbrMatId),
            light = LightParams(
                colorR = 0.95f,
                colorG = 0.8f,
                colorB = 0.6f,
                intensity = 0.9f,
                radius = 12.5f,
                falloff = 0.65f,
                cutoff = 0.25f,
            ),
            lightImage = LightImageParams(
                texture = lightProjTexId,
                fov = 1.1f,
                focus = 0.35f,
                ambiance = 0.2f,
            ),
            flexible = FlexibleParams(
                softness = 3,
                gravity = 0.45f,
                drag = 1.8f,
                wind = 0.75f,
                tension = 1.25f,
                force = Vec3(0.1f, -0.2f, 0.3f),
            ),
            physicsData = ObjectPhysicsData(
                physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
                density = 1250f,
                friction = 0.75f,
                restitution = 0.35f,
                gravityMultiplier = 0.8f,
            ),
            sculpt = SculptInfo(assetId = sculptAssetId, type = 5),
            reflectionProbe = ReflectionProbeParams(
                ambiance = 0.75f,
                clipDistance = 0.5f,
                isBox = true,
                isDynamic = true,
                isMirror = false,
            ),
            textureAnim = TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
                face = 2,
                sizeX = 4,
                sizeY = 2,
                start = 0.25f,
                length = 6f,
                rate = 1.5f,
            ),
            particles = ParticleParams(
                partFlags = 0x05L,
                pattern = 4,
                maxAge = 12.5f,
                startAge = 0.5f,
                innerAngle = 0.2f,
                outerAngle = 0.8f,
                burstRate = 0.1f,
                burstRadius = 0.5f,
                burstSpeedMin = 0.4f,
                burstSpeedMax = 1.6f,
                burstPartCount = 8,
                angularVelocity = Vec3(0.1f, 0.2f, 0.3f),
                partAcceleration = Vec3(0f, 0f, 0.5f),
                textureId = particleTexId,
                targetId = particleTargetId,
                dataFlags = 0x123L,
                partMaxAge = 4.5f,
                startColor = floatArrayOf(1f, 0.8f, 0.2f, 0.9f),
                endColor = floatArrayOf(0.2f, 0.1f, 0.9f, 0f),
                startScaleX = 0.2f,
                startScaleY = 0.3f,
                endScaleX = 0.8f,
                endScaleY = 0.9f,
                startGlow = 0.25f,
                endGlow = 0.05f,
            ),
            isAnimesh = true,
            pcode = PCode.PRIM,
            clickAction = ClickAction.SIT,
            updateFlags = 0x00000401L,
            text = "Observatory",
            textColor = 0xFF88CCFF.toInt(),
        )

        val childPrim = LocalScenePrim(
            localId = 102L,
            name = "Dome Lantern Child",
            x = 0.5f,
            y = -0.25f,
            z = 2.0f,
            sx = 0.75f,
            sy = 0.75f,
            sz = 1.25f,
            fullId = childFullId,
            parentId = rootPrim.localId,
            linkOrder = 2,
            rotation = Quat.aroundZ(0.75f),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = missingExternalTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )

        val pbrMaterial = GltfMaterial(
            baseColor = floatArrayOf(0.9f, 0.85f, 0.75f, 1f),
            metallicFactor = 0.75f,
            roughnessFactor = 0.3f,
            emissive = floatArrayOf(0.1f, 0.05f, 0f),
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.4f,
            doubleSided = true,
            textures = mapOf(
                TextureSlot.BASE_COLOR to bundledTexId,
                TextureSlot.NORMAL to pbrNormalTexId,
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to TextureTransform(0.1f, 0.2f, 2f, 2f, 0.5f),
            ),
            normalScale = 1.25f,
            occlusionStrength = 0f,
            emissiveStrength = 2.0f,
        )

        val texBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20, 0x11, 0x22)
        val faceTexBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val meshBytes = byteArrayOf(0x4C, 0x4C, 0x4D, 0x45, 0x53, 0x48, 0x01, 0x02)
        val lightProjBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val particleBytes = byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D)
        val pbrNormalBytes = byteArrayOf(0x55, 0x66, 0x77, 0x88.toByte())
        val legacyMatBytes = byteArrayOf(0x21, 0x22, 0x23)

        val assets = mapOf(
            bundledTexId to PfsBundledAsset(bundledTexId, "j2k", texBytes, PfsAssetKind.TEXTURE),
            faceTexId to PfsBundledAsset(faceTexId, "png", faceTexBytes, PfsAssetKind.TEXTURE),
            sculptAssetId to PfsBundledAsset(sculptAssetId, "llmesh", meshBytes, PfsAssetKind.MESH),
            lightProjTexId to PfsBundledAsset(lightProjTexId, "j2k", lightProjBytes, PfsAssetKind.TEXTURE),
            particleTexId to PfsBundledAsset(particleTexId, "j2k", particleBytes, PfsAssetKind.TEXTURE),
            pbrNormalTexId to PfsBundledAsset(pbrNormalTexId, "j2k", pbrNormalBytes, PfsAssetKind.TEXTURE),
            legacyMatId to PfsBundledAsset(legacyMatId, "bin", legacyMatBytes, PfsAssetKind.BINARY),
        )

        val manifest = PfsManifest(
            schemaVersion = PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION,
            createdAtUtc = "2026-12-21T10:00:00Z",
            updatedAtUtc = "2026-12-21T10:05:00Z",
            generatorVersion = "Linkpoint-Android/test",
            projectId = "99999999-0000-4000-8000-000000000001",
            projectName = "Observatory Project",
        )
        val project = PrimforgeProject(
            manifest = manifest,
            regionName = "PrimForge Sandbox",
            prims = listOf(rootPrim, childPrim),
            pbrMaterials = mapOf(pbrMatId to pbrMaterial),
            assets = assets,
        )

        val out = ByteArrayOutputStream()
        val exportResult = PrimforgeProjectCodec.write(project, out)
        assertEquals(2, exportResult.primCount)
        assertEquals(assets.size + 1, exportResult.assetCount) // +1 for bundled glTF material
        assertTrue(exportResult.bytesWritten > 0L)

        val importResult = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertTrue(importResult.appliedMigrations.isEmpty())
        assertEquals(setOf(missingExternalTexId), importResult.missingAssetIds)

        val loaded = importResult.project
        assertEquals("PrimForge Sandbox", loaded.regionName)
        assertEquals(manifest.projectId, loaded.manifest.projectId)
        assertEquals(manifest.projectName, loaded.manifest.projectName)
        assertEquals(manifest.createdAtUtc, loaded.manifest.createdAtUtc)
        assertEquals(manifest.updatedAtUtc, loaded.manifest.updatedAtUtc)
        assertEquals(manifest.generatorVersion, loaded.manifest.generatorVersion)
        assertEquals(2, loaded.prims.size)
        assertEquals(rootPrim, loaded.prims[0])
        assertEquals(childPrim, loaded.prims[1])

        // Verify bundled asset byte arrays match exactly.
        for ((id, expectedAsset) in assets) {
            val actualAsset = loaded.assets[id]
            assertEquals("Expected asset $id", expectedAsset, actualAsset)
            assertArrayEquals(expectedAsset.bytes, actualAsset!!.bytes)
        }

        // Verify PBR glTF material round-tripped faithfully.
        val loadedMat = loaded.pbrMaterials[pbrMatId]!!
        assertTrue(
            "Expected PBR material to round-trip faithfully",
            PrimforgeProjectCodec.materialsEqual(
                pbrMaterial.copy(
                    transforms = TextureSlot.entries.associateWith { slot ->
                        pbrMaterial.transforms[slot] ?: TextureTransform()
                    },
                ),
                loadedMat,
            ),
        )
    }

    @Test
    fun roundTripFiveHundredPrimsSucceedsWithZeroDataLoss() {
        val prims = List(500) { idx ->
            LocalScenePrim(
                localId = (idx + 1).toLong(),
                name = "Module_$idx",
                x = 10f + (idx % 25) * 2f,
                y = 10f + (idx / 25) * 2f,
                z = 22f + (idx % 5) * 0.5f,
                sx = 1.5f,
                sy = 1.5f,
                sz = 2.0f,
                parentId = if (idx == 0) 0L else 1L,
                linkOrder = idx + 1,
                rotation = Quat.aroundZ(idx * 0.05f),
                params = PrimParams(profileHollow = 0.25f, twist = 0.1f),
            )
        }
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "500 Prim Stress"),
            regionName = "Stress Sandbox",
            prims = prims,
        )
        val out = ByteArrayOutputStream()
        val exportResult = PrimforgeProjectCodec.write(project, out)
        assertEquals(500, exportResult.primCount)

        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(500, imported.project.prims.size)
        assertEquals(prims, imported.project.prims)
    }

    @Test
    fun schemaMigrationPipelineRunsForwardAndToleratesUnknownOptionalFields() {
        val manifestJson = """
            {
              "schemaVersion": 1,
              "createdAtUtc": "2026-01-01T00:00:00Z",
              "updatedAtUtc": "2026-01-01T00:00:00Z",
              "generatorVersion": "Linkpoint-Android/0.9",
              "projectId": "aaaaaaaa-0000-4000-8000-000000000001",
              "projectName": "Legacy Build",
              "assetIndex": {},
              "futureOptionalHeader": { "nested": true }
            }
        """.trimIndent()
        val sceneJson = """
            {
              "regionName": "Legacy Region",
              "futureSceneMetadata": "ignored-safely",
              "prims": [
                {
                  "localId": 7,
                  "name": "Legacy Pillar",
                  "position": { "x": 128.0, "y": 128.0, "z": 25.0 },
                  "scale": { "x": 2.0, "y": 2.0, "z": 4.0 },
                  "unknownFuturePrimField": 42
                }
              ]
            }
        """.trimIndent()

        val zipBytes = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to manifestJson.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to sceneJson.toByteArray(Charsets.UTF_8),
        )

        // 1. Version 1 fixture automatically migrates to v4 via DEFAULT_MIGRATIONS with unknown optional fields ignored.
        val defaultMigrated = PrimforgeProjectCodec.read(ByteArrayInputStream(zipBytes))
        assertEquals(listOf(2, 3, 4), defaultMigrated.appliedMigrations)
        assertEquals(4, defaultMigrated.project.manifest.schemaVersion)
        assertEquals(null, defaultMigrated.project.workspaceSettings)
        assertEquals("Legacy Build", defaultMigrated.project.manifest.projectName)
        assertEquals(1, defaultMigrated.project.prims.size)
        assertEquals("Legacy Pillar", defaultMigrated.project.prims[0].name)
        assertTrue(defaultMigrated.project.prims[0].mediaEntries.isEmpty())
        assertEquals(null, defaultMigrated.project.prims[0].inspectInfo)
        assertTrue(defaultMigrated.project.prims[0].taskInventory.isEmpty())
        assertTrue(defaultMigrated.project.prims[0].faceMaterialOverrides.isEmpty())
        assertTrue(defaultMigrated.project.prims[0].faceLegacyMaterials.isEmpty())
        assertEquals(null, defaultMigrated.project.workspaceSettings)

        // 2. Registered custom forward migration v1 -> v2 runs in order.
        val v1ToV2 = object : PfsSchemaMigration {
            override val fromVersion: Int = 1
            override val toVersion: Int = 2
            override fun migrate(manifest: JsonObject, scene: JsonObject): Pair<JsonObject, JsonObject> {
                val upgradedManifest = JsonObject(
                    manifest.toMutableMap().apply {
                        val oldName = manifest["projectName"]?.jsonPrimitive?.content.orEmpty()
                        put("projectName", JsonPrimitive("$oldName (v2)"))
                    },
                )
                return upgradedManifest to scene
            }
        }
        val v2Loaded = PrimforgeProjectCodec.read(
            input = ByteArrayInputStream(zipBytes),
            migrations = listOf(v1ToV2),
            targetSchemaVersion = 2,
        )
        assertEquals(listOf(2), v2Loaded.appliedMigrations)
        assertEquals(2, v2Loaded.project.manifest.schemaVersion)
        assertEquals("Legacy Build (v2)", v2Loaded.project.manifest.projectName)
    }

    @Test
    fun roundTripSchemaV2PreservesMetadataMediaTaskInventoryAndFaceMaterialOverrides() {
        val objId = UUID.fromString("10000000-0000-4000-8000-000000000101")
        val creatorId = UUID.fromString("10000000-0000-4000-8000-000000000201")
        val ownerId = UUID.fromString("10000000-0000-4000-8000-000000000202")
        val groupId = UUID.fromString("10000000-0000-4000-8000-000000000203")
        val lastOwnerId = UUID.fromString("10000000-0000-4000-8000-000000000204")
        val scriptItemId = UUID.fromString("10000000-0000-4000-8000-000000000301")
        val scriptAssetId = UUID.fromString("10000000-0000-4000-8000-000000000302")
        val overrideTexId = UUID.fromString("10000000-0000-4000-8000-000000000401")

        val inspectInfo = ObjectInspectInfo(
            objectId = objId,
            creatorId = creatorId,
            ownerId = ownerId,
            groupId = groupId,
            lastOwnerId = lastOwnerId,
            baseMask = InventoryPermissions.PERM_ALL,
            ownerMask = InventoryPermissions.PERM_ALL,
            groupMask = InventoryPermissions.PERM_COPY,
            everyoneMask = InventoryPermissions.PERM_TRANSFER,
            nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
            saleType = 2,
            salePrice = 250,
            name = "Gallery Kiosk",
            description = "Interactive display prim",
            touchName = "Open Menu",
            sitName = "Inspect",
            creationDate = 1_735_689_600_123L,
        )
        val taskInventory = listOf(
            TaskInventoryItem(
                itemId = scriptItemId,
                parentId = objId,
                assetId = scriptAssetId,
                name = "KioskController.lsl",
                description = "Handles kiosk media",
                assetType = 10,
                invType = 10,
                flags = 0x1L,
                ownerMask = InventoryPermissions.PERM_ALL,
                nextOwnerMask = InventoryPermissions.PERM_COPY,
                ownerId = ownerId,
                baseMask = InventoryPermissions.PERM_ALL,
                groupMask = InventoryPermissions.PERM_COPY,
                everyoneMask = 0L,
                groupId = groupId,
                creatorId = creatorId,
                lastOwnerId = lastOwnerId,
                saleType = 2,
                salePrice = 125,
                creationDate = 1_735_689_500,
                groupOwned = true,
            ),
        )
        val mediaEntries = listOf(
            null,
            MediaEntry(
                homeUrl = "https://example.org/home",
                currentUrl = "https://example.org/page2",
                autoLoop = true,
                autoPlay = true,
                autoScale = true,
                autoZoom = false,
                controls = 1,
                widthPx = 1024,
                heightPx = 512,
                altImageEnable = true,
                firstClickInteract = true,
                whitelistEnable = true,
                whitelist = listOf("https://example.org/*"),
                permsInteract = 0x05,
                permsControl = 0x01,
            ),
        )
        val faceOverrides = mapOf(
            0 to MaterialOverride(
                baseColor = floatArrayOf(0.8f, 0.4f, 0.2f, 0.95f),
                emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
                metallicFactor = 0.75f,
                roughnessFactor = 0.25f,
                alphaMode = AlphaMode.MASK,
                alphaCutoff = 0.45f,
                doubleSided = true,
                textures = listOf(overrideTexId, null),
                transforms = mapOf(
                    TextureSlot.BASE_COLOR to TextureTransformOverride(
                        offsetU = 0.1f,
                        offsetV = 0.2f,
                        scaleU = 2.0f,
                        scaleV = 3.0f,
                        rotation = 0.5f,
                    ),
                ),
                ior = 1.45f,
                specularFactor = 0.6f,
                specularColorFactor = floatArrayOf(0.9f, 0.8f, 0.7f),
            ),
        )
        val prim = LocalScenePrim(
            localId = 1001L,
            name = "Gallery Kiosk",
            x = 128f,
            y = 128f,
            z = 26f,
            sx = 2f,
            sy = 1f,
            sz = 3f,
            fullId = objId,
            mediaEntries = mediaEntries,
            inspectInfo = inspectInfo,
            taskInventory = taskInventory,
            faceMaterialOverrides = faceOverrides,
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "V2 Metadata Project"),
            regionName = "V2 Region",
            prims = listOf(prim),
            assets = mapOf(
                overrideTexId to PfsBundledAsset(
                    id = overrideTexId,
                    extension = "png",
                    bytes = byteArrayOf(0x01, 0x02, 0x03),
                    kind = PfsAssetKind.TEXTURE,
                ),
            ),
        )

        val out = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(project, out)
        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))

        assertEquals(PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION, imported.project.manifest.schemaVersion)
        assertTrue(imported.appliedMigrations.isEmpty())
        assertTrue(imported.missingAssetIds.isEmpty())
        val restored = imported.project.prims.single()
        assertEquals(prim, restored)
        assertEquals("Gallery Kiosk", restored.name)
        assertEquals(mediaEntries, restored.mediaEntries)
        assertEquals(inspectInfo, restored.inspectInfo)
        assertEquals(taskInventory, restored.taskInventory)
        assertEquals(faceOverrides, restored.faceMaterialOverrides)
    }

    @Test
    fun securityDefensesRejectPathTraversalOversizedEntriesAndExcessiveCounts() {
        val traversalPaths = listOf(
            "../manifest.json",
            "assets/../../evil.txt",
            "/etc/passwd",
            "C:/windows/system32/cmd.exe",
            "assets\\escape.bin",
        )
        for (badPath in traversalPaths) {
            val badZip = buildZip(badPath to "x".toByteArray(Charsets.UTF_8))
            assertThrowsIllegalArgument("Expected path traversal rejection for '$badPath'") {
                PrimforgeProjectCodec.read(ByteArrayInputStream(badZip))
            }
        }

        // Excessive single-entry uncompressed size.
        val largeEntryZip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to ByteArray(2048) { ' '.code.toByte() },
        )
        assertThrowsIllegalArgument("Expected oversized single entry rejection") {
            PrimforgeProjectCodec.read(
                input = ByteArrayInputStream(largeEntryZip),
                limits = PfsReadLimits(maxEntryBytes = 512L, maxTotalUncompressedBytes = 10_000L),
            )
        }

        // Excessive total uncompressed size across entries.
        val largeTotalZip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to ByteArray(400) { 'a'.code.toByte() },
            PrimforgeProjectCodec.SCENE_ENTRY to ByteArray(400) { 'b'.code.toByte() },
        )
        assertThrowsIllegalArgument("Expected oversized total archive rejection") {
            PrimforgeProjectCodec.read(
                input = ByteArrayInputStream(largeTotalZip),
                limits = PfsReadLimits(maxEntryBytes = 1024L, maxTotalUncompressedBytes = 600L),
            )
        }

        // Excessive entry count.
        val manyEntriesZip = buildZip(
            "a.txt" to byteArrayOf(1),
            "b.txt" to byteArrayOf(2),
            "c.txt" to byteArrayOf(3),
            "d.txt" to byteArrayOf(4),
        )
        assertThrowsIllegalArgument("Expected excessive entry count rejection") {
            PrimforgeProjectCodec.read(
                input = ByteArrayInputStream(manyEntriesZip),
                limits = PfsReadLimits(maxEntries = 3),
            )
        }
    }

    @Test
    fun writeStreamsDirectlyWithoutClosingCallerStreamAndReportsExactByteCount() {
        val assetId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val assetPayload = ByteArray(16_384) { idx -> (idx * 31).toByte() }
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "Streaming Parity"),
            regionName = "Streaming Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 42L,
                    name = "Streamed Box",
                    x = 128f,
                    y = 128f,
                    z = 24f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
            assets = mapOf(
                assetId to PfsBundledAsset(
                    id = assetId,
                    extension = "j2k",
                    bytes = assetPayload,
                    kind = PfsAssetKind.TEXTURE,
                ),
            ),
        )

        var closed = false
        var flushed = false
        val sink = ByteArrayOutputStream()
        val nonClosingProbe = object : java.io.OutputStream() {
            override fun write(b: Int) = sink.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = sink.write(b, off, len)
            override fun flush() {
                flushed = true
                sink.flush()
            }

            override fun close() {
                closed = true
            }
        }

        val exportResult = PrimforgeProjectCodec.write(project, nonClosingProbe)
        assertTrue("Expected write() to flush caller stream", flushed)
        assertFalse("write() must not close caller OutputStream", closed)

        val zipBytes = sink.toByteArray()
        assertEquals(zipBytes.size.toLong(), exportResult.bytesWritten)
        assertEquals(1, exportResult.primCount)
        assertEquals(1, exportResult.assetCount)

        val imported = PrimforgeProjectCodec.read(
            input = ByteArrayInputStream(zipBytes),
            limits = app.linkpoint.core.DeviceTierDefaults.CONSTRAINED.pfsReadLimits,
        )
        assertEquals("Streaming Parity", imported.project.manifest.projectName)
        assertEquals(1, imported.project.prims.size)
        assertTrue(assetPayload.contentEquals(imported.project.assets.getValue(assetId).bytes))
    }

    @Test
    fun roundTripSchemaV3PreservesLegacyMaterialsMigratesV2AndDetectsMissingMaps() {
        val normMapId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val specMapId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val face0Legacy = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 142,
            normMap = normMapId,
            normTransform = TextureTransform(
                offsetU = 0.25f,
                offsetV = -0.125f,
                scaleU = 3.5f,
                scaleV = 2.0f,
                rotation = 0.75f,
            ),
            specMap = specMapId,
            specTransform = TextureTransform(
                offsetU = -0.5f,
                offsetV = 0.375f,
                scaleU = 4.0f,
                scaleV = 1.25f,
                rotation = -1.2f,
            ),
            specColorR = 0.85f,
            specColorG = 0.45f,
            specColorB = 0.2f,
            specColorA = 0.9f,
            specExp = 180,
            envIntensity = 96,
        )
        val face2Legacy = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
            alphaMaskCutoff = 0,
            normMap = FaceAppearance.NULL_ID,
            specMap = FaceAppearance.BLANK_ID,
            specColorR = 0.1f,
            specColorG = 0.2f,
            specColorB = 0.3f,
            specColorA = 0.4f,
            specExp = 12,
            envIntensity = 255,
        )
        val prim = LocalScenePrim(
            localId = 301L,
            name = "Blinn-Phong Prim",
            x = 128f,
            y = 128f,
            z = 26f,
            sx = 1f,
            sy = 2f,
            sz = 1f,
            faceLegacyMaterials = linkedMapOf(
                2 to face2Legacy,
                0 to face0Legacy,
            ),
        )

        // 1. Round-trip with unbundled normMap/specMap reports them as missing while ignoring NULL_ID/BLANK_ID.
        val unbundledOut = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "Legacy Material Missing Check"),
                regionName = "Legacy Region",
                prims = listOf(prim),
            ),
            unbundledOut,
        )
        val unbundledBytes = unbundledOut.toByteArray()
        val unbundledImport = PrimforgeProjectCodec.read(ByteArrayInputStream(unbundledBytes))
        assertEquals(PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION, unbundledImport.project.manifest.schemaVersion)
        assertTrue(unbundledImport.appliedMigrations.isEmpty())
        assertEquals(prim, unbundledImport.project.prims.single())
        assertEquals(setOf(normMapId, specMapId), unbundledImport.missingAssetIds)

        // 2. Older v2-only client rejects v3 archive with a clear schema version error.
        assertThrowsIllegalArgument("Expected v2 client to reject v3 archive") {
            PrimforgeProjectCodec.read(
                input = ByteArrayInputStream(unbundledBytes),
                targetSchemaVersion = 2,
            )
        }

        // 3. Bundling both normMap and specMap clears missingAssetIds.
        val bundledOut = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "Legacy Material Bundled"),
                regionName = "Legacy Region",
                prims = listOf(prim),
                assets = mapOf(
                    normMapId to PfsBundledAsset(normMapId, "png", byteArrayOf(1, 2, 3), PfsAssetKind.TEXTURE),
                    specMapId to PfsBundledAsset(specMapId, "png", byteArrayOf(4, 5, 6), PfsAssetKind.TEXTURE),
                ),
            ),
            bundledOut,
        )
        val bundledImport = PrimforgeProjectCodec.read(ByteArrayInputStream(bundledOut.toByteArray()))
        assertTrue(bundledImport.missingAssetIds.isEmpty())
        assertEquals(prim, bundledImport.project.prims.single())

        // 4. Single-prim JSON encoding sorts face keys deterministically and round-trips losslessly.
        val primJson = PrimforgeProjectCodec.encodePrimJson(prim)
        assertTrue(primJson.indexOf("\"0\"") < primJson.indexOf("\"2\""))
        assertEquals(prim, PrimforgeProjectCodec.decodePrimJson(primJson))

        // 5. Schema v2 archive migrates cleanly to v4 with empty faceLegacyMaterials and null workspaceSettings.
        val v2Manifest = """
            {
              "schemaVersion": 2,
              "createdAtUtc": "2026-06-01T00:00:00Z",
              "updatedAtUtc": "2026-06-01T00:00:00Z",
              "generatorVersion": "Linkpoint-Android/1.0",
              "projectId": "bbbbbbbb-0000-4000-8000-000000000002",
              "projectName": "V2 Build",
              "assetIndex": {}
            }
        """.trimIndent()
        val v2Scene = """
            {
              "regionName": "V2 Region",
              "prims": [
                {
                  "localId": 9,
                  "name": "V2 Prim",
                  "position": { "x": 10.0, "y": 20.0, "z": 30.0 },
                  "scale": { "x": 1.0, "y": 1.0, "z": 1.0 }
                }
              ]
            }
        """.trimIndent()
        val v2Zip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to v2Manifest.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to v2Scene.toByteArray(Charsets.UTF_8),
        )
        val v2Migrated = PrimforgeProjectCodec.read(ByteArrayInputStream(v2Zip))
        assertEquals(listOf(3, 4), v2Migrated.appliedMigrations)
        assertEquals(4, v2Migrated.project.manifest.schemaVersion)
        assertTrue(v2Migrated.project.prims.single().faceLegacyMaterials.isEmpty())
        assertEquals(null, v2Migrated.project.workspaceSettings)
    }

    @Test
    fun roundTripSchemaV4WorkspaceSettingsMigratesV3AndSanitizesOutOfRangeValues() {
        val workspace = PfsWorkspaceSettings(
            gridSettings = BuildGridSettings(
                frame = BuildCoordinateFrame.LOCAL,
                snapEnabled = true,
                gridUnitMeters = 0.25f,
                snapToSubUnits = true,
                rotationStepDegrees = 22.5f,
                decimalPrecision = 4,
                stretchBothSides = false,
                stretchTextures = true,
                selectOwnedOnly = true,
                selectMovableOnly = true,
                limitSelectDistance = false,
                maxSelectDistanceMeters = 96.0f,
            ),
            targetParcelBudget = 1250,
            copySelectionKeepTool = true,
            copySelectionCenterCopy = false,
            copySelectionRotateCopy = false,
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "v4-workspace", projectName = "V4 Workspace"),
            regionName = "V4 Workspace",
            prims = listOf(
                LocalScenePrim(
                    localId = 1001L,
                    name = "Bench",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
            workspaceSettings = workspace,
        )
        val out = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(project, out)
        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(4, imported.project.manifest.schemaVersion)
        assertTrue(imported.appliedMigrations.isEmpty())
        assertEquals(workspace, imported.project.workspaceSettings)

        // Schema v3 archive migrates cleanly to v4 with null workspaceSettings.
        val v3Manifest = """
            {
              "schemaVersion": 3,
              "projectId": "v3-to-v4",
              "projectName": "V3 Legacy",
              "assetIndex": {}
            }
        """.trimIndent()
        val v3Scene = """{"regionName":"V3 Legacy","prims":[]}"""
        val v3Zip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to v3Manifest.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to v3Scene.toByteArray(Charsets.UTF_8),
        )
        val v3Migrated = PrimforgeProjectCodec.read(ByteArrayInputStream(v3Zip))
        assertEquals(listOf(4), v3Migrated.appliedMigrations)
        assertEquals(4, v3Migrated.project.manifest.schemaVersion)
        assertEquals(null, v3Migrated.project.workspaceSettings)

        // Untrusted schema v4 archive with out-of-range grid settings, unknown frame, and non-positive parcel budget is sanitized.
        val v4Manifest = """
            {
              "schemaVersion": 4,
              "projectId": "v4-sanitize",
              "projectName": "V4 Sanitize",
              "assetIndex": {}
            }
        """.trimIndent()
        val untrustedScene = """
            {
              "regionName": "V4 Sanitize",
              "prims": [],
              "workspaceSettings": {
                "gridSettings": {
                  "frame": "UNKNOWN_FRAME",
                  "snapEnabled": true,
                  "gridUnitMeters": 99.0,
                  "snapToSubUnits": true,
                  "rotationStepDegrees": -15.0,
                  "decimalPrecision": 42,
                  "maxSelectDistanceMeters": 0.1
                },
                "targetParcelBudget": -50,
                "copySelectionKeepTool": true,
                "copySelectionCenterCopy": false,
                "copySelectionRotateCopy": true
              }
            }
        """.trimIndent()
        val untrustedZip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to v4Manifest.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to untrustedScene.toByteArray(Charsets.UTF_8),
        )
        val sanitized = PrimforgeProjectCodec.read(ByteArrayInputStream(untrustedZip)).project.workspaceSettings!!
        assertEquals(BuildCoordinateFrame.WORLD, sanitized.gridSettings.frame)
        assertEquals(BuildGridSettings.MAX_GRID_UNIT_METERS, sanitized.gridSettings.gridUnitMeters, 1e-6f)
        assertEquals(BuildGridSettings.MIN_ROTATION_STEP_DEGREES, sanitized.gridSettings.rotationStepDegrees, 1e-6f)
        assertEquals(BuildGridSettings.MAX_DECIMAL_PRECISION, sanitized.gridSettings.decimalPrecision)
        assertEquals(BuildGridSettings.MIN_MAX_SELECT_DISTANCE_METERS, sanitized.gridSettings.maxSelectDistanceMeters, 1e-6f)
        assertEquals(null, sanitized.targetParcelBudget)
        assertTrue(sanitized.copySelectionKeepTool)
        assertFalse(sanitized.copySelectionCenterCopy)
        assertTrue(sanitized.copySelectionRotateCopy)
    }

    @Test
    fun legacyMaterialDeserializationClampsOutOfRangeValuesAndRejectsInvalidUuids() {
        val manifestJson = """
            {
              "schemaVersion": 3,
              "createdAtUtc": "2026-06-01T00:00:00Z",
              "updatedAtUtc": "2026-06-01T00:00:00Z",
              "generatorVersion": "Linkpoint-Android/1.0",
              "projectId": "cccccccc-0000-4000-8000-000000000003",
              "projectName": "Untrusted Clamping",
              "assetIndex": {}
            }
        """.trimIndent()
        val clampedScene = """
            {
              "regionName": "Untrusted",
              "prims": [
                {
                  "localId": 1,
                  "name": "Clamped Prim",
                  "faceLegacyMaterials": {
                    "0": {
                      "diffuseAlphaMode": "UNKNOWN_FUTURE_MODE",
                      "alphaMaskCutoff": 999,
                      "specColorR": -0.5,
                      "specColorG": 2.5,
                      "specColorB": 0.5,
                      "specColorA": 4.0,
                      "specExp": -20,
                      "envIntensity": 500
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val clampedZip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to manifestJson.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to clampedScene.toByteArray(Charsets.UTF_8),
        )
        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(clampedZip))
        val mat = imported.project.prims.single().faceLegacyMaterials.getValue(0)
        assertEquals(LegacyAlphaMode.BLEND, mat.diffuseAlphaMode)
        assertEquals(255, mat.alphaMaskCutoff)
        assertEquals(0f, mat.specColorR, 1e-6f)
        assertEquals(1f, mat.specColorG, 1e-6f)
        assertEquals(0.5f, mat.specColorB, 1e-6f)
        assertEquals(1f, mat.specColorA, 1e-6f)
        assertEquals(0, mat.specExp)
        assertEquals(255, mat.envIntensity)

        val badUuidScene = """
            {
              "regionName": "Bad UUID",
              "prims": [
                {
                  "localId": 1,
                  "name": "Invalid Map",
                  "faceLegacyMaterials": {
                    "0": {
                      "normMap": "not-a-valid-uuid"
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val badUuidZip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to manifestJson.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to badUuidScene.toByteArray(Charsets.UTF_8),
        )
        assertThrowsIllegalArgument("Expected invalid normMap UUID rejection") {
            PrimforgeProjectCodec.read(ByteArrayInputStream(badUuidZip))
        }
    }

    @Test
    fun roundTripPhysicalMaterialMasksHighBitsAndDefaultsLegacyJsonToWood() {
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "phys-mat-test", projectName = "Physical Material"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Glass Pane",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    physicalMaterial = 0xF0 or PhysicalMaterial.GLASS,
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "Stone Block",
                    x = 129f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    physicalMaterial = PhysicalMaterial.STONE,
                ),
            ),
        )
        val out = ByteArrayOutputStream()
        PrimforgeProjectCodec.write(project, out)
        val restored = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray())).project
        assertEquals(PhysicalMaterial.GLASS, restored.prims[0].physicalMaterial)
        assertEquals(PhysicalMaterial.STONE, restored.prims[1].physicalMaterial)

        val manifestJson = """{"schemaVersion":3,"projectId":"legacy-mat","projectName":"Legacy"}"""
        val legacyScene = """
            {
              "regionName": "Legacy",
              "prims": [
                {
                  "localId": 10,
                  "name": "No Material Field"
                },
                {
                  "localId": 11,
                  "name": "High Bits Material",
                  "physicalMaterial": 165
                }
              ]
            }
        """.trimIndent()
        val legacyZip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to manifestJson.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to legacyScene.toByteArray(Charsets.UTF_8),
        )
        val importedLegacy = PrimforgeProjectCodec.read(ByteArrayInputStream(legacyZip)).project
        assertEquals(PhysicalMaterial.WOOD, importedLegacy.prims[0].physicalMaterial)
        assertEquals(PhysicalMaterial.PLASTIC, importedLegacy.prims[1].physicalMaterial)
    }

    @Test
    fun unindexedAssetWithCollidingUuidDoesNotOverwriteVerifiedIndexedAssetOrMaterial() {
        val texId = UUID.fromString("11111111-aaaa-4bbb-8ccc-000000000001")
        val matId = UUID.fromString("22222222-aaaa-4bbb-8ccc-000000000002")
        val extraUnindexedId = UUID.fromString("33333333-aaaa-4bbb-8ccc-000000000003")

        val verifiedTexBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50)
        val tamperedTexBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val verifiedMaterial = GltfMaterial(metallicFactor = 0.85f, roughnessFactor = 0.2f)
        val verifiedMatBytes = verifiedMaterial.toGltfJson().toByteArray(Charsets.UTF_8)
        val tamperedMaterial = GltfMaterial(metallicFactor = 0.05f, roughnessFactor = 0.95f)
        val tamperedMatBytes = tamperedMaterial.toGltfJson().toByteArray(Charsets.UTF_8)
        val extraBytes = byteArrayOf(0x42, 0x43, 0x44)

        val texPath = "assets/$texId.j2k"
        val matPath = "assets/$matId.gltf"
        val manifestJson = """
            {
              "schemaVersion": 3,
              "projectId": "collision-guard",
              "projectName": "Collision Guard",
              "assetIndex": {
                "$texId": {
                  "path": "$texPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(verifiedTexBytes)}",
                  "sizeBytes": ${verifiedTexBytes.size},
                  "kind": "TEXTURE"
                },
                "$matId": {
                  "path": "$matPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(verifiedMatBytes)}",
                  "sizeBytes": ${verifiedMatBytes.size},
                  "kind": "GLTF_MATERIAL"
                }
              }
            }
        """.trimIndent()
        val sceneJson = """{"regionName":"Collision Guard","prims":[]}"""

        val zipBytes = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to manifestJson.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to sceneJson.toByteArray(Charsets.UTF_8),
            texPath to verifiedTexBytes,
            "assets/$texId.png" to tamperedTexBytes,
            matPath to verifiedMatBytes,
            "assets/$matId.glb" to tamperedMatBytes,
            "assets/$extraUnindexedId.bin" to extraBytes,
        )

        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(zipBytes)).project
        val restoredTex = imported.assets[texId]
        assertEquals("j2k", restoredTex?.extension)
        assertEquals(PfsAssetKind.TEXTURE, restoredTex?.kind)
        assertArrayEquals(verifiedTexBytes, restoredTex?.bytes)

        val restoredMatAsset = imported.assets[matId]
        assertEquals("gltf", restoredMatAsset?.extension)
        assertArrayEquals(verifiedMatBytes, restoredMatAsset?.bytes)
        assertEquals(0.85f, imported.pbrMaterials[matId]?.metallicFactor ?: -1f, 1e-4f)
        assertEquals(0.2f, imported.pbrMaterials[matId]?.roughnessFactor ?: -1f, 1e-4f)

        assertArrayEquals(extraBytes, imported.assets[extraUnindexedId]?.bytes)
    }

    @Test
    fun collectLiveAssetReferencesPrunesOrphanedPbrMaterialsAndTheirTextures() {
        val faceTexId = UUID.fromString("aaaaaaaa-1111-4222-8333-000000000001")
        val liveMatId = UUID.fromString("aaaaaaaa-1111-4222-8333-000000000002")
        val livePbrTexId = UUID.fromString("aaaaaaaa-1111-4222-8333-000000000003")
        val orphanMatId = UUID.fromString("aaaaaaaa-1111-4222-8333-000000000004")
        val orphanPbrTexId = UUID.fromString("aaaaaaaa-1111-4222-8333-000000000005")
        val scriptAssetId = UUID.fromString("aaaaaaaa-1111-4222-8333-000000000006")
        val objId = UUID.fromString("aaaaaaaa-1111-4222-8333-000000000007")

        val prim = LocalScenePrim(
            localId = 1L,
            name = "LivePrim",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            fullId = objId,
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = faceTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
            materialIds = listOf(liveMatId),
            taskInventory = listOf(
                TaskInventoryItem(
                    itemId = UUID.fromString("aaaaaaaa-1111-4222-8333-000000000008"),
                    parentId = objId,
                    assetId = scriptAssetId,
                    name = "Helper.lsl",
                    description = "",
                    assetType = 10,
                    invType = 10,
                ),
            ),
        )

        val liveMaterial = GltfMaterial(textures = mapOf(TextureSlot.BASE_COLOR to livePbrTexId))
        val orphanMaterial = GltfMaterial(textures = mapOf(TextureSlot.BASE_COLOR to orphanPbrTexId))
        val allMaterials = mapOf(
            liveMatId to liveMaterial,
            orphanMatId to orphanMaterial,
        )

        val liveWithInventory = PrimforgeProjectCodec.collectLiveAssetReferences(
            prims = listOf(prim),
            pbrMaterials = allMaterials,
        )
        assertEquals(setOf(liveMatId), liveWithInventory.pbrMaterials.keys)
        assertTrue(faceTexId in liveWithInventory.referencedAssetIds)
        assertTrue(liveMatId in liveWithInventory.referencedAssetIds)
        assertTrue(livePbrTexId in liveWithInventory.referencedAssetIds)
        assertTrue(scriptAssetId in liveWithInventory.referencedAssetIds)
        assertFalse(orphanMatId in liveWithInventory.referencedAssetIds)
        assertFalse(orphanPbrTexId in liveWithInventory.referencedAssetIds)

        val liveWithoutInventory = PrimforgeProjectCodec.collectLiveAssetReferences(
            prims = listOf(prim),
            pbrMaterials = allMaterials,
            includeTaskInventory = false,
        )
        assertFalse(scriptAssetId in liveWithoutInventory.referencedAssetIds)
        assertTrue(livePbrTexId in liveWithoutInventory.referencedAssetIds)
    }

    @Test
    fun roundTripSchemaV4WorkspaceSettingsAndMigratesV3AndSanitizesOutOfRangeValues() {
        val customSettings = PfsWorkspaceSettings(
            gridSettings = BuildGridSettings(
                frame = BuildCoordinateFrame.LOCAL,
                snapEnabled = true,
                gridUnitMeters = 0.25f,
                snapToSubUnits = true,
                rotationStepDegrees = 45f,
                decimalPrecision = 4,
                stretchBothSides = false,
                stretchTextures = true,
                selectOwnedOnly = true,
                selectMovableOnly = true,
                limitSelectDistance = false,
                maxSelectDistanceMeters = 64f,
            ),
            targetParcelBudget = 750,
            copySelectionKeepTool = true,
            copySelectionCenterCopy = false,
            copySelectionRotateCopy = false,
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "Schema V4 Studio"),
            regionName = "Schema V4 Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 11L,
                    name = "V4 Prim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
            workspaceSettings = customSettings,
        )
        val out = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(project, out)
        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(4, imported.project.manifest.schemaVersion)
        assertTrue(imported.appliedMigrations.isEmpty())
        assertEquals(customSettings, imported.project.workspaceSettings)

        // Schema v3 archive migrates cleanly to v4 with null workspaceSettings.
        val v3Manifest = """
            {
              "schemaVersion": 3,
              "createdAtUtc": "2026-07-01T00:00:00Z",
              "updatedAtUtc": "2026-07-01T00:00:00Z",
              "generatorVersion": "Linkpoint-Android/1.0",
              "projectId": "dddddddd-0000-4000-8000-000000000004",
              "projectName": "V3 Build",
              "assetIndex": {}
            }
        """.trimIndent()
        val v3Scene = """
            {
              "regionName": "V3 Region",
              "prims": [
                {
                  "localId": 12,
                  "name": "V3 Prim",
                  "position": { "x": 128.0, "y": 128.0, "z": 25.0 },
                  "scale": { "x": 1.0, "y": 1.0, "z": 1.0 }
                }
              ]
            }
        """.trimIndent()
        val v3Zip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to v3Manifest.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to v3Scene.toByteArray(Charsets.UTF_8),
        )
        val v3Migrated = PrimforgeProjectCodec.read(ByteArrayInputStream(v3Zip))
        assertEquals(listOf(4), v3Migrated.appliedMigrations)
        assertEquals(4, v3Migrated.project.manifest.schemaVersion)
        assertEquals(null, v3Migrated.project.workspaceSettings)

        // Untrusted schema v4 archive sanitizes out-of-range grid settings and rejects non-positive budgets.
        val v4Manifest = """
            {
              "schemaVersion": 4,
              "createdAtUtc": "2026-08-01T00:00:00Z",
              "updatedAtUtc": "2026-08-01T00:00:00Z",
              "generatorVersion": "Linkpoint-Android/1.0",
              "projectId": "eeeeeeee-0000-4000-8000-000000000005",
              "projectName": "Untrusted Workspace",
              "assetIndex": {}
            }
        """.trimIndent()
        val untrustedScene = """
            {
              "regionName": "Untrusted Workspace",
              "prims": [],
              "workspaceSettings": {
                "gridSettings": {
                  "frame": "INVALID_FRAME",
                  "snapEnabled": true,
                  "gridUnitMeters": 999.0,
                  "snapToSubUnits": true,
                  "rotationStepDegrees": -10.0,
                  "decimalPrecision": 99,
                  "stretchBothSides": false,
                  "stretchTextures": true,
                  "selectOwnedOnly": false,
                  "selectMovableOnly": false,
                  "limitSelectDistance": true,
                  "maxSelectDistanceMeters": 0.1
                },
                "targetParcelBudget": -50,
                "copySelectionKeepTool": true,
                "copySelectionCenterCopy": false,
                "copySelectionRotateCopy": true
              }
            }
        """.trimIndent()
        val untrustedZip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to v4Manifest.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to untrustedScene.toByteArray(Charsets.UTF_8),
        )
        val sanitizedImport = PrimforgeProjectCodec.read(ByteArrayInputStream(untrustedZip))
        val ws = sanitizedImport.project.workspaceSettings!!
        assertEquals(BuildCoordinateFrame.WORLD, ws.gridSettings.frame)
        assertEquals(BuildGridSettings.MAX_GRID_UNIT_METERS, ws.gridSettings.gridUnitMeters, 1e-6f)
        assertEquals(BuildGridSettings.MIN_ROTATION_STEP_DEGREES, ws.gridSettings.rotationStepDegrees, 1e-6f)
        assertEquals(BuildGridSettings.MAX_DECIMAL_PRECISION, ws.gridSettings.decimalPrecision)
        assertEquals(BuildGridSettings.MIN_MAX_SELECT_DISTANCE_METERS, ws.gridSettings.maxSelectDistanceMeters, 1e-6f)
        assertEquals(null, ws.targetParcelBudget)
        assertTrue(ws.copySelectionKeepTool)
        assertFalse(ws.copySelectionCenterCopy)
        assertTrue(ws.copySelectionRotateCopy)

        val zeroBudgetScene = untrustedScene.replace("\"targetParcelBudget\": -50", "\"targetParcelBudget\": 0")
        val zeroBudgetZip = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to v4Manifest.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to zeroBudgetScene.toByteArray(Charsets.UTF_8),
        )
        assertEquals(null, PrimforgeProjectCodec.read(ByteArrayInputStream(zeroBudgetZip)).project.workspaceSettings?.targetParcelBudget)
    }

    @Test
    fun roundTripPreservesIridescenceDiffuseTransmissionAndDispersionMaterials() {
        val matId = UUID.fromString("eeeeeeee-0001-4000-8000-000000000001")
        val iridTexId = UUID.fromString("eeeeeeee-0002-4000-8000-000000000002")
        val dtColorTexId = UUID.fromString("eeeeeeee-0003-4000-8000-000000000003")
        val iridXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.4f)
        val material = GltfMaterial(
            baseColor = floatArrayOf(0.75f, 0.85f, 0.95f, 1f),
            metallicFactor = 0f,
            roughnessFactor = 0.12f,
            textures = linkedMapOf(
                TextureSlot.IRIDESCENCE to iridTexId,
                TextureSlot.DIFFUSE_TRANSMISSION_COLOR to dtColorTexId,
            ),
            transforms = mapOf(TextureSlot.IRIDESCENCE to iridXform),
            iridescenceFactor = 0.9f,
            iridescenceIor = 1.4f,
            iridescenceThicknessMinimum = 180f,
            iridescenceThicknessMaximum = 520f,
            diffuseTransmissionFactor = 0.7f,
            diffuseTransmissionColorFactor = floatArrayOf(0.25f, 0.85f, 0.35f),
            dispersion = 0.8f,
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "Modern PBR Extensions"),
            regionName = "PBR Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "PrismLeaf",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(matId),
                ),
            ),
            pbrMaterials = mapOf(matId to material),
        )
        val out = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(project, out)
        val loaded = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray())).project.pbrMaterials[matId]
        assertTrue(
            "Expected iridescence, diffuse transmission, and dispersion fields to survive PFS round-trip",
            loaded != null && PrimforgeProjectCodec.materialsEqual(
                material.copy(
                    transforms = TextureSlot.entries.associateWith { slot ->
                        material.transforms[slot] ?: TextureTransform()
                    },
                ),
                loaded,
            ),
        )
    }

    @Test
    fun collectLiveAssetReferencesAndPfsRoundTripRetainPbrExtensionTexturesAndMissingAssetChecks() {
        val defaultMatId = UUID.fromString("aaaaaaaa-0001-4000-8000-000000000001")
        val faceMatId = UUID.fromString("aaaaaaaa-0002-4000-8000-000000000002")
        val primMatId = UUID.fromString("aaaaaaaa-0003-4000-8000-000000000003")
        val specTexId = UUID.fromString("aaaaaaaa-0011-4000-8000-000000000011")
        val specColorTexId = UUID.fromString("aaaaaaaa-0012-4000-8000-000000000012")
        val transTexId = UUID.fromString("aaaaaaaa-0013-4000-8000-000000000013")
        val thickTexId = UUID.fromString("aaaaaaaa-0014-4000-8000-000000000014")
        val missingTransTexId = UUID.fromString("aaaaaaaa-0015-4000-8000-000000000015")

        val prim = LocalScenePrim(
            localId = 10L,
            name = "PBR Ext Prim",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            textures = TextureEntry(
                default = FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f, materialId = defaultMatId),
                faces = mapOf(
                    2 to FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f, materialId = faceMatId),
                ),
            ),
            materialIds = listOf(primMatId),
        )
        assertEquals(
            setOf(defaultMatId, faceMatId, primMatId),
            PrimforgeProjectCodec.collectReferencedMaterialIds(listOf(prim)),
        )

        val defaultMat = GltfMaterial(
            specularFactor = 0.8f,
            specularTextureId = specTexId,
            specularColorTextureId = specColorTexId,
        )
        val faceMat = GltfMaterial(
            transmissionFactor = 0.6f,
            transmissionTextureId = transTexId,
            thicknessFactor = 0.4f,
            thicknessTextureId = thickTexId,
        )
        val primMat = GltfMaterial(
            transmissionFactor = 0.5f,
            transmissionTextureId = missingTransTexId,
        )

        val liveRefs = PrimforgeProjectCodec.collectLiveAssetReferences(
            prims = listOf(prim),
            pbrMaterials = mapOf(
                defaultMatId to defaultMat,
                faceMatId to faceMat,
                primMatId to primMat,
            ),
        )
        assertTrue(specTexId in liveRefs.referencedAssetIds)
        assertTrue(specColorTexId in liveRefs.referencedAssetIds)
        assertTrue(transTexId in liveRefs.referencedAssetIds)
        assertTrue(thickTexId in liveRefs.referencedAssetIds)
        assertTrue(missingTransTexId in liveRefs.referencedAssetIds)

        val bundledAssets = mapOf(
            specTexId to PfsBundledAsset(specTexId, "j2k", byteArrayOf(1, 2), PfsAssetKind.TEXTURE),
            specColorTexId to PfsBundledAsset(specColorTexId, "j2k", byteArrayOf(3, 4), PfsAssetKind.TEXTURE),
            transTexId to PfsBundledAsset(transTexId, "j2k", byteArrayOf(5, 6), PfsAssetKind.TEXTURE),
            thickTexId to PfsBundledAsset(thickTexId, "j2k", byteArrayOf(7, 8), PfsAssetKind.TEXTURE),
        )
        val out = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(
            project = PrimforgeProject(
                manifest = PfsManifest(projectName = "PBR Ext Export"),
                regionName = "PBR Ext Export",
                prims = listOf(prim),
                pbrMaterials = mapOf(
                    defaultMatId to defaultMat,
                    faceMatId to faceMat,
                    primMatId to primMat,
                ),
                assets = bundledAssets,
            ),
            output = out,
        )
        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertTrue(specTexId in imported.project.assets)
        assertTrue(specColorTexId in imported.project.assets)
        assertTrue(transTexId in imported.project.assets)
        assertTrue(thickTexId in imported.project.assets)
        assertEquals(setOf(missingTransTexId), imported.missingAssetIds)
    }

    @Test
    fun materialsEqualDetectsDifferencesInPbrExtensionProperties() {
        val base = GltfMaterial(
            ior = 1.5f,
            specularFactor = 0.8f,
            specularColorFactor = floatArrayOf(1f, 0.9f, 0.8f),
            specularTextureId = UUID.fromString("bbbbbbbb-0001-4000-8000-000000000001"),
            transmissionFactor = 0.5f,
            transmissionTextureId = UUID.fromString("bbbbbbbb-0002-4000-8000-000000000002"),
            thicknessFactor = 0.3f,
            thicknessTextureId = UUID.fromString("bbbbbbbb-0003-4000-8000-000000000003"),
            clearcoatFactor = 0.4f,
            sheenColorFactor = floatArrayOf(0.5f, 0.5f, 0.5f),
            anisotropyStrength = 0.25f,
            attenuationDistance = 3.0f,
            attenuationColor = floatArrayOf(0.3f, 0.6f, 0.9f),
        )
        assertTrue(PrimforgeProjectCodec.materialsEqual(base, base.copy()))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(ior = 1.33f)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(specularFactor = 0.2f)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(specularColorFactor = floatArrayOf(0.5f, 0.9f, 0.8f))))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(specularTextureId = null)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(transmissionFactor = 0.9f)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(transmissionTextureId = null)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(thicknessFactor = 0.8f)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(thicknessTextureId = null)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(clearcoatFactor = 0.9f)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(sheenColorFactor = floatArrayOf(0.1f, 0.5f, 0.5f))))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(anisotropyStrength = 0.75f)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(attenuationDistance = 1.0f)))
        assertFalse(PrimforgeProjectCodec.materialsEqual(base, base.copy(attenuationColor = floatArrayOf(0.9f, 0.6f, 0.9f))))
    }

    @Test
    fun readClassifiesGlbAsMeshAndHandlesLegacyGlbManifestAlongsideValidMaterials() {
        val indexedGlbId = UUID.fromString("cccccccc-0001-4000-8000-000000000001")
        val legacyGlbId = UUID.fromString("cccccccc-0002-4000-8000-000000000002")
        val fallbackKindGlbId = UUID.fromString("cccccccc-0003-4000-8000-000000000003")
        val unindexedGlbId = UUID.fromString("cccccccc-0004-4000-8000-000000000004")
        val validMatId = UUID.fromString("cccccccc-0005-4000-8000-000000000005")

        // Binary GLB 2.0 header ("glTF", version 2, length 12) + dummy payload.
        val glbBytes = byteArrayOf(0x67, 0x6C, 0x54, 0x46, 0x02, 0x00, 0x00, 0x00, 0x0C, 0x00, 0x00, 0x00)
        val unindexedGlbBytes = byteArrayOf(0x67, 0x6C, 0x54, 0x46, 0x02, 0x00, 0x00, 0x00, 0x10, 0x00, 0x00, 0x00, 0x01, 0x02, 0x03, 0x04)
        val validMaterial = GltfMaterial(metallicFactor = 0.7f, roughnessFactor = 0.35f)
        val validMatBytes = validMaterial.toGltfJson().toByteArray(Charsets.UTF_8)

        val indexedGlbPath = "assets/$indexedGlbId.glb"
        val legacyGlbPath = "assets/$legacyGlbId.glb"
        val fallbackKindGlbPath = "assets/$fallbackKindGlbId.glb"
        val validMatPath = "assets/$validMatId.gltf"
        val manifestJson = """
            {
              "schemaVersion": 4,
              "projectId": "glb-mesh-test",
              "projectName": "GLB Mesh Project",
              "assetIndex": {
                "$indexedGlbId": {
                  "path": "$indexedGlbPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(glbBytes)}",
                  "sizeBytes": ${glbBytes.size},
                  "kind": "MESH"
                },
                "$legacyGlbId": {
                  "path": "$legacyGlbPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(glbBytes)}",
                  "sizeBytes": ${glbBytes.size},
                  "kind": "GLTF_MATERIAL"
                },
                "$fallbackKindGlbId": {
                  "path": "$fallbackKindGlbPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(glbBytes)}",
                  "sizeBytes": ${glbBytes.size},
                  "kind": "UNKNOWN_LEGACY_KIND"
                },
                "$validMatId": {
                  "path": "$validMatPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(validMatBytes)}",
                  "sizeBytes": ${validMatBytes.size},
                  "kind": "GLTF_MATERIAL"
                }
              }
            }
        """.trimIndent()
        val sceneJson = """{"regionName":"GLB Mesh Project","prims":[]}"""

        val zipBytes = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to manifestJson.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to sceneJson.toByteArray(Charsets.UTF_8),
            indexedGlbPath to glbBytes,
            legacyGlbPath to glbBytes,
            fallbackKindGlbPath to glbBytes,
            "assets/$unindexedGlbId.glb" to unindexedGlbBytes,
            validMatPath to validMatBytes,
        )

        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(zipBytes)).project

        assertEquals(PfsAssetKind.MESH, imported.assets[indexedGlbId]?.kind)
        assertArrayEquals(glbBytes, imported.assets[indexedGlbId]?.bytes)
        assertNull(imported.pbrMaterials[indexedGlbId])

        assertEquals(PfsAssetKind.GLTF_MATERIAL, imported.assets[legacyGlbId]?.kind)
        assertArrayEquals(glbBytes, imported.assets[legacyGlbId]?.bytes)
        assertNull(imported.pbrMaterials[legacyGlbId])

        assertEquals(PfsAssetKind.MESH, imported.assets[fallbackKindGlbId]?.kind)
        assertArrayEquals(glbBytes, imported.assets[fallbackKindGlbId]?.bytes)
        assertNull(imported.pbrMaterials[fallbackKindGlbId])

        assertEquals(PfsAssetKind.MESH, imported.assets[unindexedGlbId]?.kind)
        assertEquals("glb", imported.assets[unindexedGlbId]?.extension)
        assertArrayEquals(unindexedGlbBytes, imported.assets[unindexedGlbId]?.bytes)
        assertNull(imported.pbrMaterials[unindexedGlbId])

        assertEquals(PfsAssetKind.GLTF_MATERIAL, imported.assets[validMatId]?.kind)
        assertEquals(0.7f, imported.pbrMaterials[validMatId]?.metallicFactor ?: -1f, 1e-4f)
        assertEquals(0.35f, imported.pbrMaterials[validMatId]?.roughnessFactor ?: -1f, 1e-4f)
    }

    @Test
    fun readDegradesGracefullyOnCorruptOrBinaryGltfEntriesWhileLoadingValidMaterials() {
        val corruptIndexedId = UUID.fromString("dddddddd-0001-4000-8000-000000000001")
        val binaryWithGltfExtId = UUID.fromString("dddddddd-0002-4000-8000-000000000002")
        val corruptUnindexedId = UUID.fromString("dddddddd-0003-4000-8000-000000000003")
        val emptyMaterialsId = UUID.fromString("dddddddd-0004-4000-8000-000000000004")
        val validIndexedMatId = UUID.fromString("dddddddd-0005-4000-8000-000000000005")
        val validUnindexedMatId = UUID.fromString("dddddddd-0006-4000-8000-000000000006")

        val corruptJsonBytes = "{not valid json".toByteArray(Charsets.UTF_8)
        val binaryGlbHeaderBytes = byteArrayOf(0x67, 0x6C, 0x54, 0x46, 0x02, 0x00, 0x00, 0x00)
        val emptyMaterialsBytes = """{"asset":{"version":"2.0"},"materials":[]}""".toByteArray(Charsets.UTF_8)
        val validIndexedMat = GltfMaterial(metallicFactor = 0.9f, roughnessFactor = 0.1f)
        val validIndexedMatBytes = validIndexedMat.toGltfJson().toByteArray(Charsets.UTF_8)
        val validUnindexedMat = GltfMaterial(metallicFactor = 0.25f, roughnessFactor = 0.8f)
        val validUnindexedMatBytes = validUnindexedMat.toGltfJson().toByteArray(Charsets.UTF_8)

        val corruptIndexedPath = "assets/$corruptIndexedId.gltf"
        val binaryWithGltfExtPath = "assets/$binaryWithGltfExtId.gltf"
        val validIndexedMatPath = "assets/$validIndexedMatId.gltf"
        val manifestJson = """
            {
              "schemaVersion": 4,
              "projectId": "corrupt-gltf-guard",
              "projectName": "Corrupt glTF Guard",
              "assetIndex": {
                "$corruptIndexedId": {
                  "path": "$corruptIndexedPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(corruptJsonBytes)}",
                  "sizeBytes": ${corruptJsonBytes.size},
                  "kind": "GLTF_MATERIAL"
                },
                "$binaryWithGltfExtId": {
                  "path": "$binaryWithGltfExtPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(binaryGlbHeaderBytes)}",
                  "sizeBytes": ${binaryGlbHeaderBytes.size},
                  "kind": "GLTF_MATERIAL"
                },
                "$validIndexedMatId": {
                  "path": "$validIndexedMatPath",
                  "sha256": "${PrimforgeProjectCodec.sha256Hex(validIndexedMatBytes)}",
                  "sizeBytes": ${validIndexedMatBytes.size},
                  "kind": "GLTF_MATERIAL"
                }
              }
            }
        """.trimIndent()
        val sceneJson = """{"regionName":"Corrupt glTF Guard","prims":[]}"""

        val zipBytes = buildZip(
            PrimforgeProjectCodec.MANIFEST_ENTRY to manifestJson.toByteArray(Charsets.UTF_8),
            PrimforgeProjectCodec.SCENE_ENTRY to sceneJson.toByteArray(Charsets.UTF_8),
            corruptIndexedPath to corruptJsonBytes,
            binaryWithGltfExtPath to binaryGlbHeaderBytes,
            validIndexedMatPath to validIndexedMatBytes,
            "assets/$corruptUnindexedId.gltf" to corruptJsonBytes,
            "assets/$emptyMaterialsId.gltf" to emptyMaterialsBytes,
            "assets/$validUnindexedMatId.gltf" to validUnindexedMatBytes,
        )

        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(zipBytes)).project

        assertArrayEquals(corruptJsonBytes, imported.assets[corruptIndexedId]?.bytes)
        assertNull(imported.pbrMaterials[corruptIndexedId])

        assertArrayEquals(binaryGlbHeaderBytes, imported.assets[binaryWithGltfExtId]?.bytes)
        assertNull(imported.pbrMaterials[binaryWithGltfExtId])

        assertArrayEquals(corruptJsonBytes, imported.assets[corruptUnindexedId]?.bytes)
        assertNull(imported.pbrMaterials[corruptUnindexedId])

        assertArrayEquals(emptyMaterialsBytes, imported.assets[emptyMaterialsId]?.bytes)
        assertNull(imported.pbrMaterials[emptyMaterialsId])

        assertEquals(0.9f, imported.pbrMaterials[validIndexedMatId]?.metallicFactor ?: -1f, 1e-4f)
        assertEquals(0.1f, imported.pbrMaterials[validIndexedMatId]?.roughnessFactor ?: -1f, 1e-4f)
        assertEquals(0.25f, imported.pbrMaterials[validUnindexedMatId]?.metallicFactor ?: -1f, 1e-4f)
        assertEquals(0.8f, imported.pbrMaterials[validUnindexedMatId]?.roughnessFactor ?: -1f, 1e-4f)
    }

    @Test
    fun encodeDecodePrimJsonAndJournalReplayPreserveInspectCreationDateAndTaskInventoryProvenance() {
        val objId = UUID.fromString("11000000-0000-4000-8000-000000000101")
        val creatorId = UUID.fromString("11000000-0000-4000-8000-000000000201")
        val ownerId = UUID.fromString("11000000-0000-4000-8000-000000000202")
        val groupId = UUID.fromString("11000000-0000-4000-8000-000000000203")
        val lastOwnerId = UUID.fromString("11000000-0000-4000-8000-000000000204")
        val itemId = UUID.fromString("11000000-0000-4000-8000-000000000301")
        val assetId = UUID.fromString("11000000-0000-4000-8000-000000000302")

        val prim = LocalScenePrim(
            localId = 404L,
            name = "Journaled Vendor",
            x = 128f,
            y = 128f,
            z = 30f,
            sx = 1f,
            sy = 1f,
            sz = 2f,
            fullId = objId,
            inspectInfo = ObjectInspectInfo(
                objectId = objId,
                creatorId = creatorId,
                ownerId = ownerId,
                groupId = groupId,
                lastOwnerId = lastOwnerId,
                name = "Journaled Vendor",
                creationDate = 1_735_700_000_987L,
            ),
            taskInventory = listOf(
                TaskInventoryItem(
                    itemId = itemId,
                    parentId = objId,
                    assetId = assetId,
                    name = "Vendor.lsl",
                    description = "Handles sales",
                    assetType = 10,
                    invType = 10,
                    ownerId = ownerId,
                    groupId = groupId,
                    creatorId = creatorId,
                    lastOwnerId = lastOwnerId,
                    saleType = 3,
                    salePrice = 499,
                    creationDate = 1_735_699_999,
                    groupOwned = true,
                ),
            ),
        )

        val encoded = PrimforgeProjectCodec.encodePrimJson(prim)
        val decoded = PrimforgeProjectCodec.decodePrimJson(encoded)
        assertEquals(prim, decoded)

        val replayed = StudioProjectStore.replayJournalEntries(
            project = PrimforgeProject(
                manifest = PfsManifest(projectName = "Journal Replay"),
                regionName = "Journal Region",
                prims = emptyList(),
            ),
            entries = listOf(
                StudioJournalEntry(
                    sequence = 1L,
                    localId = prim.localId,
                    editKind = "CREATE",
                    beforeJson = "",
                    afterJson = encoded,
                    sessionId = "session-1",
                ),
            ),
        )
        val replayedPrim = replayed.project?.prims?.single()
        assertEquals(prim, replayedPrim)
        assertEquals(1_735_700_000_987L, replayedPrim?.inspectInfo?.creationDate)
        val replayedItem = replayedPrim?.taskInventory?.single()
        assertEquals(creatorId, replayedItem?.creatorId)
        assertEquals(lastOwnerId, replayedItem?.lastOwnerId)
        assertEquals(3, replayedItem?.saleType)
        assertEquals(499, replayedItem?.salePrice)
        assertEquals(1_735_699_999, replayedItem?.creationDate)
        assertEquals(true, replayedItem?.groupOwned)
    }

    @Test
    fun legacySchemasV2ThroughV4MissingNewInspectAndTaskInventoryFieldsDefaultCleanly() {
        val objId = "12000000-0000-4000-8000-000000000101"
        val ownerId = "12000000-0000-4000-8000-000000000202"
        val itemId = "12000000-0000-4000-8000-000000000301"
        val legacyPrimJson = """
            {
              "localId": 77,
              "fullId": "$objId",
              "name": "Legacy Prim",
              "position": { "x": 10.0, "y": 20.0, "z": 30.0 },
              "scale": { "x": 1.0, "y": 1.0, "z": 1.0 },
              "inspectInfo": {
                "objectId": "$objId",
                "ownerId": "$ownerId",
                "name": "Legacy Prim"
              },
              "taskInventory": [
                {
                  "itemId": "$itemId",
                  "parentId": "$objId",
                  "name": "LegacyScript.lsl",
                  "description": "Pre-provenance item",
                  "assetType": 10,
                  "invType": 10,
                  "ownerId": "$ownerId"
                }
              ]
            }
        """.trimIndent()

        // Legacy journal payload without the new keys decodes cleanly with model defaults.
        val decodedJournalPrim = PrimforgeProjectCodec.decodePrimJson(legacyPrimJson)
        assertEquals(0L, decodedJournalPrim?.inspectInfo?.creationDate)
        val decodedJournalItem = decodedJournalPrim?.taskInventory?.single()
        assertNull(decodedJournalItem?.creatorId)
        assertNull(decodedJournalItem?.lastOwnerId)
        assertEquals(0, decodedJournalItem?.saleType)
        assertEquals(0, decodedJournalItem?.salePrice)
        assertEquals(0, decodedJournalItem?.creationDate)
        assertEquals(false, decodedJournalItem?.groupOwned)

        // Legacy v2, v3, and v4 .pfs archives without the new keys migrate/load cleanly with defaults.
        for (version in 2..4) {
            val manifest = """
                {
                  "schemaVersion": $version,
                  "createdAtUtc": "2026-06-01T00:00:00Z",
                  "updatedAtUtc": "2026-06-01T00:00:00Z",
                  "generatorVersion": "Linkpoint-Android/1.0",
                  "projectId": "12000000-0000-4000-8000-00000000000$version",
                  "projectName": "Legacy V$version",
                  "assetIndex": {}
                }
            """.trimIndent()
            val scene = """{"regionName":"Legacy Region","prims":[$legacyPrimJson]}"""
            val zip = buildZip(
                PrimforgeProjectCodec.MANIFEST_ENTRY to manifest.toByteArray(Charsets.UTF_8),
                PrimforgeProjectCodec.SCENE_ENTRY to scene.toByteArray(Charsets.UTF_8),
            )
            val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(zip))
            assertEquals(PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION, imported.project.manifest.schemaVersion)
            val prim = imported.project.prims.single()
            assertEquals(0L, prim.inspectInfo?.creationDate)
            val item = prim.taskInventory.single()
            assertNull(item.creatorId)
            assertNull(item.lastOwnerId)
            assertEquals(0, item.saleType)
            assertEquals(0, item.salePrice)
            assertEquals(0, item.creationDate)
            assertFalse(item.groupOwned)
        }
    }

    @Test
    fun invalidTaskInventoryCreatorIdAndLastOwnerIdRejectArchiveImportAndReturnNullOnPrimJsonDecode() {
        val objId = "13000000-0000-4000-8000-000000000101"
        val itemId = "13000000-0000-4000-8000-000000000301"
        val manifest = """
            {
              "schemaVersion": 4,
              "createdAtUtc": "2026-06-01T00:00:00Z",
              "updatedAtUtc": "2026-06-01T00:00:00Z",
              "generatorVersion": "Linkpoint-Android/1.0",
              "projectId": "13000000-0000-4000-8000-000000000001",
              "projectName": "Invalid UUID Project",
              "assetIndex": {}
            }
        """.trimIndent()

        for (badField in listOf("creatorId", "lastOwnerId")) {
            val badPrimJson = """
                {
                  "localId": 88,
                  "fullId": "$objId",
                  "name": "Corrupt Task Inventory Prim",
                  "position": { "x": 1.0, "y": 2.0, "z": 3.0 },
                  "scale": { "x": 1.0, "y": 1.0, "z": 1.0 },
                  "taskInventory": [
                    {
                      "itemId": "$itemId",
                      "parentId": "$objId",
                      "name": "BadScript.lsl",
                      "assetType": 10,
                      "invType": 10,
                      "$badField": "not-a-valid-uuid"
                    }
                  ]
                }
            """.trimIndent()

            assertNull(
                "Expected decodePrimJson to return null for invalid $badField",
                PrimforgeProjectCodec.decodePrimJson(badPrimJson),
            )

            val badZip = buildZip(
                PrimforgeProjectCodec.MANIFEST_ENTRY to manifest.toByteArray(Charsets.UTF_8),
                PrimforgeProjectCodec.SCENE_ENTRY to """{"regionName":"Bad Region","prims":[$badPrimJson]}""".toByteArray(Charsets.UTF_8),
            )
            assertThrowsIllegalArgument("Expected archive import to reject invalid $badField") {
                val _ = PrimforgeProjectCodec.read(ByteArrayInputStream(badZip))
            }
        }
    }

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun assertThrowsIllegalArgument(message: String, block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(message, threw)
    }
}
