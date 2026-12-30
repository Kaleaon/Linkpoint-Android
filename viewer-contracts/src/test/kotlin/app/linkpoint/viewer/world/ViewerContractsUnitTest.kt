package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.CustomThemeJsonCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerContractsUnitTest {
    @Test
    fun renderSettingBoundsClampsValuesDeterministically() {
        assertEquals(128, RenderSettingBounds.clampMaxTextureDimension(0))
        assertEquals(256, RenderSettingBounds.clampMaxTextureDimension(200))
        assertEquals(512, RenderSettingBounds.clampMaxTextureDimension(512))
        assertEquals(1024, RenderSettingBounds.clampMaxTextureDimension(4096))

        assertEquals(RenderSettingBounds.MIN_DRAW_DISTANCE_METERS, RenderSettingBounds.clampDrawDistance(10f), 0.001f)
        assertEquals(RenderSettingBounds.MAX_DRAW_DISTANCE_METERS, RenderSettingBounds.clampDrawDistance(999f), 0.001f)
        assertEquals(192f, RenderSettingBounds.clampDrawDistance(192f), 0.001f)

        assertEquals(32f, RenderSettingBounds.PROGRESSIVE_DRAW_DISTANCE_START_METERS, 0.001f)
        assertEquals(
            RenderSettingBounds.MIN_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
            RenderSettingBounds.clampProgressiveDrawDistanceIntervalSeconds(0),
        )
        assertEquals(
            RenderSettingBounds.MIN_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
            RenderSettingBounds.clampProgressiveDrawDistanceIntervalSeconds(-5),
        )
        assertEquals(20, RenderSettingBounds.clampProgressiveDrawDistanceIntervalSeconds(20))
        assertEquals(
            RenderSettingBounds.MAX_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
            RenderSettingBounds.clampProgressiveDrawDistanceIntervalSeconds(60),
        )

        assertEquals(RenderSettingBounds.MIN_DRAWN_OBJECTS, RenderSettingBounds.clampMaxObjects(1))
        assertEquals(RenderSettingBounds.MAX_DRAWN_OBJECTS, RenderSettingBounds.clampMaxObjects(99_999))

        assertEquals(RenderSettingBounds.MIN_LOD_FACTOR, RenderSettingBounds.clampLodFactor(0.1f), 0.001f)
        assertEquals(RenderSettingBounds.MAX_LOD_FACTOR, RenderSettingBounds.clampLodFactor(5.0f), 0.001f)

        assertEquals(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED, RenderSettingBounds.clampMaxAvatarComplexity(-10))
        assertEquals(RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED, RenderSettingBounds.clampMaxAvatarComplexity(0))
        assertEquals(RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY, RenderSettingBounds.clampMaxAvatarComplexity(1))
        assertEquals(RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY, RenderSettingBounds.clampMaxAvatarComplexity(10_000))
        assertEquals(RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY, RenderSettingBounds.clampMaxAvatarComplexity(15_000))
        assertEquals(120_000, RenderSettingBounds.clampMaxAvatarComplexity(120_000))
        assertEquals(RenderSettingBounds.MAX_MAX_AVATAR_COMPLEXITY, RenderSettingBounds.clampMaxAvatarComplexity(350_000))
        assertEquals(RenderSettingBounds.MAX_MAX_AVATAR_COMPLEXITY, RenderSettingBounds.clampMaxAvatarComplexity(500_000))

        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO, RenderSettingBounds.clampMaxNonImpostorAvatars(-10))
        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO, RenderSettingBounds.clampMaxNonImpostorAvatars(-1))
        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED, RenderSettingBounds.clampMaxNonImpostorAvatars(0))
        assertEquals(RenderSettingBounds.MIN_MAX_NON_IMPOSTOR_AVATARS, RenderSettingBounds.clampMaxNonImpostorAvatars(1))
        assertEquals(12, RenderSettingBounds.clampMaxNonImpostorAvatars(12))
        assertEquals(RenderSettingBounds.MAX_MAX_NON_IMPOSTOR_AVATARS, RenderSettingBounds.clampMaxNonImpostorAvatars(65))
        assertEquals(RenderSettingBounds.MAX_MAX_NON_IMPOSTOR_AVATARS, RenderSettingBounds.clampMaxNonImpostorAvatars(999))
    }

    @Test
    fun savedGraphicsPresetCodecRoundTripsAndSanitizes() {
        val original =
            SavedGraphicsPreset(
                name = "Outdoor Ultra",
                snapshot =
                GraphicsQualitySnapshot(
                    drawDistanceMeters = 192f,
                    maxDrawnObjects = 1500,
                    lodFactor = 1.5f,
                    dynamicResolutionEnabled = true,
                    shadowDetail = 2,
                    shadowResolutionScale = 1.25f,
                    glowOn = true,
                    dynamicSkyIbl = true,
                    gpuSkinningEnabled = true,
                    vramBudgetMb = 512,
                    maxAvatarComplexity = 150_000,
                    antiAliasingMode = AntiAliasingMode.TAA,
                    ssaoQuality = SsaoQuality.HIGH,
                    maxTextureDimension = 1024,
                    maxNonImpostorAvatars = 18,
                ),
            )

        val encoded = SavedGraphicsPresetCodec.encode(listOf(original))
        val decoded = SavedGraphicsPresetCodec.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals(original, decoded.single())
        assertEquals(18, decoded.single().snapshot.maxNonImpostorAvatars)
        assertTrue(SavedGraphicsPresetCodec.decode("not valid json").isEmpty())

        val unlimitedPreset = original.copy(
            name = "Unlimited ARC",
            snapshot = original.snapshot.copy(maxAvatarComplexity = RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED),
        )
        val minArcPreset = original.copy(
            name = "Min ARC",
            snapshot = original.snapshot.copy(maxAvatarComplexity = RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY),
        )
        val roundTrippedBounds = SavedGraphicsPresetCodec.decode(
            SavedGraphicsPresetCodec.encode(listOf(unlimitedPreset, minArcPreset)),
        )
        assertEquals(2, roundTrippedBounds.size)
        assertEquals(
            RenderSettingBounds.MAX_AVATAR_COMPLEXITY_UNLIMITED,
            roundTrippedBounds[0].snapshot.maxAvatarComplexity,
        )
        assertEquals(
            RenderSettingBounds.MIN_MAX_AVATAR_COMPLEXITY,
            roundTrippedBounds[1].snapshot.maxAvatarComplexity,
        )
    }

    @Test
    fun savedGraphicsPresetCodecDecodesLegacyJsonWithoutMaxNonImpostorAvatarsAsAuto() {
        val legacyJson = """[{"name":"Legacy Club","draw":128.0,"objs":1000,"lod":1.25,"arc":120000}]"""
        val decoded = SavedGraphicsPresetCodec.decode(legacyJson)
        assertEquals(1, decoded.size)
        assertEquals("Legacy Club", decoded.single().name)
        assertEquals(
            RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO,
            decoded.single().snapshot.maxNonImpostorAvatars,
        )
    }

    @Test
    fun snapshotSlurlFormatterAndMetadataBuildExpectedWebSlurl() {
        val slurl = SnapshotSlurlFormatter.buildSlurl("Ahern Plaza", x = 128, y = 64, z = 30)
        assertEquals("https://maps.secondlife.com/secondlife/Ahern%20Plaza/128/64/30", slurl)
        assertNull(SnapshotSlurlFormatter.buildSlurl("   "))

        val meta =
            SnapshotMetadata(
                regionName = "Ahern Plaza",
                parcelName = "Welcome Area",
                x = 128,
                y = 64,
                z = 30,
                includeLocation = true,
            )
        assertEquals("https://maps.secondlife.com/secondlife/Ahern%20Plaza/128/64/30", meta.effectiveSlurl())
        assertEquals("Welcome Area", meta.effectiveParcelName())

        val hidden = meta.copy(includeLocation = false)
        assertNull(hidden.effectiveSlurl())
        assertNull(hidden.effectiveRegionName())
    }

    @Test
    fun stereoPcmRingBufferWritesAndReadsSamplesInOrder() {
        val ring = StereoPcmRingBuffer(capacityFrames = 8)
        assertEquals(0, ring.availableFrames())

        val accepted = ring.offer(shortArrayOf(10, -10, 20, -20, 30, -30))
        assertEquals(6, accepted)
        assertEquals(3, ring.availableFrames())

        val out = ShortArray(4)
        val drained = ring.drain(out)
        assertEquals(4, drained)
        assertEquals(10, out[0].toInt())
        assertEquals(-10, out[1].toInt())
        assertEquals(20, out[2].toInt())
        assertEquals(-20, out[3].toInt())
        assertEquals(1, ring.availableFrames())

        ring.clear()
        assertEquals(0, ring.availableFrames())
    }

    @Test
    fun memoryBudgetProfileUsesContractRenderMemoryBudget() {
        val mib = 1024L * 1024L
        val constrained =
            MemoryBudgetProfile.forDevice(
                maxHeapBytes = 256L * mib,
                totalDeviceRamBytes = 3072L * mib,
                isLowRamDevice = true,
                deviceTier = DeviceTier.CONSTRAINED,
            )
        val standard =
            MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * mib,
                totalDeviceRamBytes = 8192L * mib,
                isLowRamDevice = false,
                deviceTier = DeviceTier.STANDARD,
            )

        assertEquals(DeviceTier.CONSTRAINED, constrained.deviceTier)
        assertEquals(DeviceTier.STANDARD, standard.deviceTier)
        assertTrue(constrained.totalJvmHeapCacheBytes < standard.totalJvmHeapCacheBytes)
        assertTrue(constrained.totalGpuGeometryCacheBytes < standard.totalGpuGeometryCacheBytes)
    }

    @Test
    fun memoryBudgetProfileIncludesOrmRepackCacheAndStaysWithin55PercentCeiling() {
        val mib = 1024L * 1024L
        val gib = 1024L * mib
        val cases = listOf(
            Triple(128L * mib, 2L * gib, true),
            Triple(192L * mib, 2L * gib, false),
            Triple(256L * mib, 3L * gib, false),
            Triple(384L * mib, 4L * gib, false),
            Triple(448L * mib, 6L * gib, false),
        )
        for ((expectedEffectiveHeap, ramBytes, isLowRam) in cases) {
            val profile = MemoryBudgetProfile.forDevice(
                maxHeapBytes = 512L * mib,
                totalDeviceRamBytes = ramBytes,
                vramBudgetMb = 256,
                isLowRamDevice = isLowRam,
                deviceTier = if (ramBytes <= 4L * gib) DeviceTier.CONSTRAINED else DeviceTier.STANDARD,
            )
            val expectedSum = profile.textureDecodedCacheBytes +
                profile.textureMipCacheBytes +
                profile.textureStagedRawBytes +
                profile.meshRawCacheBytes +
                profile.meshDecodedCacheBytes +
                profile.meshPhysicsCacheBytes +
                profile.materialCacheBytes +
                profile.sculptCacheBytes +
                profile.animCacheBytes +
                profile.legacyMaterialCacheBytes +
                profile.backgroundPendingWriteBytes +
                profile.soundRawCacheBytes +
                profile.settingsAssetCacheBytes +
                profile.soundPcmCacheBytes +
                profile.coilMemoryCacheBytes +
                profile.mapTileCacheBytes +
                profile.localTextureCacheBytes +
                profile.localMeshCacheBytes +
                profile.sharedTexturePoolBytes +
                profile.sharedGeometryPoolBytes +
                profile.splitSpecularPackCacheBytes +
                profile.splitTransmissionThicknessPackCacheBytes +
                profile.ormRepackPackCacheBytes
            assertEquals(expectedSum, profile.totalJvmHeapCacheBytes)
            assertTrue(
                "Total JVM heap cache (${profile.totalJvmHeapCacheBytes}) must be <= 55% of $expectedEffectiveHeap",
                profile.totalJvmHeapCacheBytes <= (expectedEffectiveHeap * 55L) / 100L,
            )
        }
    }

    @Test
    fun viewerContractStringBridgeResolvesFallbackWithoutAppBridge() {
        val resId = ViewerContractStringBridge.stringRes(ViewerContractStringKey.ENUM_SNAPSHOT_FORMAT_JPEG)
        assertTrue(resId != 0)
        assertEquals(resId, SnapshotFormat.JPEG.labelRes)
    }

    @Test
    fun customThemeCodecRoundTripsCompactAndPrettyJsonWithExactKeys() {
        val theme = CustomTheme(
            version = CustomThemeJsonCodec.SCHEMA_VERSION,
            active = true,
            name = "  Midnight Teal  ",
            colors = mapOf(
                "pri" to "#0f8",
                "sec" to "#ffbd58",
                "sec2" to "#00e477",
                "bg" to "#0a0f0e",
                "surf" to "#181d1b",
                "surf2" to "#262b2a",
                "ink" to "#dfe3e1",
                "ink2" to "#b9cbb9",
                "ok" to "#61ff97",
                "warn" to "#ffba4b",
                "err" to "#ffb4ab",
                "ignored_invalid" to "not-a-color",
            ),
        )
        val compact = CustomThemeJsonCodec.toJsonString(theme, pretty = false)
        assertFalse(compact.contains("\n"))
        assertTrue(compact.startsWith("""{"version":1,"active":true,"name":"Midnight Teal","colors":{"""))
        assertFalse(compact.contains("ignored_invalid"))

        val pretty = CustomThemeJsonCodec.toJsonString(theme, pretty = true)
        assertTrue(pretty.contains("\n  \"version\": 1,"))
        val validated = CustomThemeJsonCodec.validateThemeJson(pretty)
        assertTrue(validated.errors.joinToString(), validated.valid)
        assertEquals("#00FF88", validated.theme?.colors?.get("pri"))
        assertEquals("Midnight Teal", validated.theme?.name)
    }
}
