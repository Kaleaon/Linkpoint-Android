package app.linkpoint.core

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.GLOW_DEFAULT
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SHADOW_DETAIL_DEFAULT
import app.linkpoint.core.sim.LocalGridIarCodec
import app.linkpoint.core.sim.LocalGridOarCodec
import app.linkpoint.core.sim.LocalGridServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTierTest {

    @Test
    fun `isLowRamDevice always classifies as CONSTRAINED even with high RAM or performance class`() {
        val profile = DeviceHardwareProfile(
            isLowRamDevice = true,
            totalRamBytes = 12L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 512,
            largeMemoryClassMb = 1024,
            maxHeapBytes = 1024L * DeviceTierThresholds.BYTES_PER_MIB,
            mediaPerformanceClass = 34,
            glesMajor = 3,
            glesMinor = 2,
            vulkanSupported = true,
            vulkanMajor = 1,
            vulkanMinor = 3,
            gpuRenderer = "Adreno (TM) 740",
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(profile))
    }

    @Test
    fun `totalRamBytes at or below 4 GiB classifies as CONSTRAINED and above 4 GiB as STANDARD`() {
        val exactFourGib = DeviceHardwareProfile(
            totalRamBytes = 4L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 256,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            glesMajor = 3,
            glesMinor = 2,
            vulkanSupported = true,
            vulkanMajor = 1,
            vulkanMinor = 1,
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(exactFourGib))

        val threeGib = DeviceHardwareProfile(
            totalRamBytes = 3L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 256,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(threeGib))

        val justAboveFourGib = DeviceHardwareProfile(
            totalRamBytes = 4L * DeviceTierThresholds.BYTES_PER_GIB + 1L,
            memoryClassMb = 256,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
        )
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(justAboveFourGib))
    }

    @Test
    fun `memoryClassMb at or below 192 MiB classifies as CONSTRAINED even with largeHeap and 6 GiB RAM`() {
        val lowMemoryClassWithLargeHeap = DeviceHardwareProfile(
            isLowRamDevice = false,
            totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 192,
            largeMemoryClassMb = 512,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(lowMemoryClassWithLargeHeap))

        val lowMemoryClassBeatsHighEndSignals = DeviceHardwareProfile(
            isLowRamDevice = false,
            totalRamBytes = 12L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 128,
            largeMemoryClassMb = 512,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            mediaPerformanceClass = 34,
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(lowMemoryClassBeatsHighEndSignals))

        val aboveMemoryClassThreshold = lowMemoryClassWithLargeHeap.copy(memoryClassMb = 193)
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(aboveMemoryClassThreshold))

        val missingMemoryClass = lowMemoryClassWithLargeHeap.copy(memoryClassMb = 0)
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(missingMemoryClass))

        val negativeMemoryClass = lowMemoryClassWithLargeHeap.copy(memoryClassMb = -1)
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(negativeMemoryClass))
    }

    @Test
    fun `maxHeapBytes at or below 256 MiB classifies as CONSTRAINED including 192 MiB bug report`() {
        val bugReport192Mib = DeviceHardwareProfile(
            isLowRamDevice = false,
            totalRamBytes = 4L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 192,
            largeMemoryClassMb = 192,
            maxHeapBytes = 192L * DeviceTierThresholds.BYTES_PER_MIB,
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(bugReport192Mib))

        val exact256Mib = DeviceHardwareProfile(
            totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
            maxHeapBytes = 256L * DeviceTierThresholds.BYTES_PER_MIB,
            mediaPerformanceClass = 34,
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(exact256Mib))

        val justAbove256Mib = DeviceHardwareProfile(
            totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
            maxHeapBytes = 256L * DeviceTierThresholds.BYTES_PER_MIB + 1L,
        )
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(justAbove256Mib))
    }

    @Test
    fun `OpenGL ES 2x and weak or software GPU renderers classify as CONSTRAINED`() {
        val gles2HighRam = DeviceHardwareProfile(
            totalRamBytes = 8L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 512,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            mediaPerformanceClass = 34,
            glesMajor = 2,
            glesMinor = 0,
            vulkanSupported = false,
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(gles2HighRam))

        val weakRenderers = listOf(
            "PowerVR Rogue GE8320",
            "SwiftShader Device (Subzero)",
            "Mali-G72 MP3",
            "Mali-T830",
            "Adreno (TM) 506",
            "Adreno 430",
            "llvmpipe (LLVM 15.0.7)",
        )
        for (renderer in weakRenderers) {
            val profile = DeviceHardwareProfile(
                totalRamBytes = 8L * DeviceTierThresholds.BYTES_PER_GIB,
                memoryClassMb = 512,
                maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
                glesMajor = 3,
                glesMinor = 2,
                vulkanSupported = true,
                vulkanMajor = 1,
                vulkanMinor = 1,
                gpuRenderer = renderer,
            )
            assertEquals("Expected CONSTRAINED for $renderer", DeviceTier.CONSTRAINED, classifyDeviceTier(profile))
        }

        val capableMidRange = DeviceHardwareProfile(
            totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 256,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            glesMajor = 3,
            glesMinor = 2,
            vulkanSupported = true,
            vulkanMajor = 1,
            vulkanMinor = 1,
            gpuRenderer = "Adreno (TM) 642L",
        )
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(capableMidRange))
    }

    @Test
    fun `budget Mali, Adreno, and IMG GPUs classify 6 GiB and 8 GiB profiles as CONSTRAINED without false positives`() {
        val budgetRenderers = listOf(
            "Mali-T720 MP2",
            "Mali-G31",
            "Mali-G51",
            "Mali-G52 MC2",
            "Mali-G57 MC1",
            "Mali-G57  MC1",
            "Adreno (TM) 308",
            "Adreno 308",
            "Adreno (TM) 610",
            "Adreno 610",
            "Adreno (TM) 612",
            "Adreno 612",
            "Adreno(TM) 612",
            "Adreno (TM) 613",
            "Adreno 613",
            "Adreno (TM) 702",
            "Adreno 702",
            "IMG BXM",
            "IMG BXM-8-256",
            "IMG BXE",
            "IMG BXE-2-32",
        )
        val ramSizesGib = listOf(6L, 8L)
        for (ramGib in ramSizesGib) {
            for (renderer in budgetRenderers) {
                val profile = DeviceHardwareProfile(
                    totalRamBytes = ramGib * DeviceTierThresholds.BYTES_PER_GIB,
                    memoryClassMb = 256,
                    maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
                    glesMajor = 3,
                    glesMinor = 2,
                    vulkanSupported = true,
                    vulkanMajor = 1,
                    vulkanMinor = 1,
                    gpuRenderer = renderer,
                )
                assertTrue("Expected weak GPU match for $renderer", isWeakOrSoftwareGpuRenderer(renderer))
                assertEquals(
                    "Expected CONSTRAINED for $renderer with $ramGib GiB RAM",
                    DeviceTier.CONSTRAINED,
                    classifyDeviceTier(profile),
                )
            }
        }

        // Boundary checks: entry-level tokens must never match higher-tier GPUs or longer model suffixes.
        val nonMatchingBoundaryRenderers = listOf(
            "Mali-G57 MC2",
            "Mali-G57 MC3",
            "Mali-G57 MC4",
            "Mali-G57 MC10",
            "Adreno (TM) 6120",
            "Adreno 6130",
            "Adreno 7020",
            "IMG BXMA",
            "IMG BXE2",
        )
        for (renderer in nonMatchingBoundaryRenderers) {
            assertFalse("Expected boundary check to exclude $renderer", isWeakOrSoftwareGpuRenderer(renderer))
        }

        // Lower-midrange and mid-range GPUs stay STANDARD at 6 GiB and 8 GiB unless mediaPerformanceClass >= 33.
        val midRangeRenderers = listOf(
            "Adreno (TM) 618",
            "Adreno (TM) 619",
            "Adreno 619",
            "Adreno (TM) 642L",
            "Mali-G57 MC2",
            "Mali-G57 MC3",
            "Mali-G57 MC4",
            "Mali-G68 MC4",
        )
        for (renderer in midRangeRenderers) {
            assertFalse("Expected mid-range GPU not to match weak list: $renderer", isWeakOrSoftwareGpuRenderer(renderer))
            assertFalse("Expected mid-range GPU not to match flagship list: $renderer", isFlagshipGpuRenderer(renderer))
            val sixGibProfile = DeviceHardwareProfile(
                totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
                memoryClassMb = 256,
                maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
                glesMajor = 3,
                glesMinor = 2,
                vulkanSupported = true,
                vulkanMajor = 1,
                vulkanMinor = 1,
                gpuRenderer = renderer,
            )
            assertEquals(
                "Expected STANDARD for $renderer with 6 GiB RAM",
                DeviceTier.STANDARD,
                classifyDeviceTier(sixGibProfile),
            )
            val eightGibProfile = sixGibProfile.copy(totalRamBytes = 8L * DeviceTierThresholds.BYTES_PER_GIB)
            assertEquals(
                "Expected STANDARD for non-flagship $renderer with 8 GiB RAM",
                DeviceTier.STANDARD,
                classifyDeviceTier(eightGibProfile),
            )
            val eightGibPerfClass33 = eightGibProfile.copy(mediaPerformanceClass = 33)
            assertEquals(
                "Expected HIGH_END for $renderer with mediaPerformanceClass 33",
                DeviceTier.HIGH_END,
                classifyDeviceTier(eightGibPerfClass33),
            )
        }

        // Verified flagship GPUs classify as STANDARD at 6 GiB (perfClass < 33) and HIGH_END at 8 GiB.
        val flagshipRenderers = listOf(
            "Adreno (TM) 650",
            "Adreno (TM) 740",
            "Adreno 740",
            "Adreno (TM) 830",
            "Mali-G76",
            "Mali-G78 MP20",
            "Mali-G710 MC10",
            "Immortalis-G715 MC11",
            "Samsung Xclipse 940",
        )
        for (renderer in flagshipRenderers) {
            assertFalse("Expected flagship GPU not to match weak list: $renderer", isWeakOrSoftwareGpuRenderer(renderer))
            assertTrue("Expected flagship GPU match for $renderer", isFlagshipGpuRenderer(renderer))
            val sixGibProfile = DeviceHardwareProfile(
                totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
                memoryClassMb = 256,
                maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
                glesMajor = 3,
                glesMinor = 2,
                vulkanSupported = true,
                vulkanMajor = 1,
                vulkanMinor = 1,
                gpuRenderer = renderer,
            )
            assertEquals(
                "Expected STANDARD for flagship $renderer with 6 GiB RAM",
                DeviceTier.STANDARD,
                classifyDeviceTier(sixGibProfile),
            )
            val eightGibProfile = sixGibProfile.copy(totalRamBytes = 8L * DeviceTierThresholds.BYTES_PER_GIB)
            assertEquals(
                "Expected HIGH_END for flagship $renderer with 8 GiB RAM",
                DeviceTier.HIGH_END,
                classifyDeviceTier(eightGibProfile),
            )
        }
    }

    @Test
    fun `Vulkan driver denylist stays decoupled from newer entry-level graphics-tier GPUs`() {
        val vulkanCapableBudgetTokens = listOf(
            "adreno (tm) 612",
            "adreno 612",
            "adreno (tm) 613",
            "adreno 613",
            "adreno (tm) 702",
            "adreno 702",
            "mali-g57 mc1",
            "img bxm",
            "img bxe",
        )
        for (token in vulkanCapableBudgetTokens) {
            assertTrue(
                "Expected $token in graphics-tier WEAK_OR_SOFTWARE_GPU_TOKENS",
                token in DeviceTierThresholds.WEAK_OR_SOFTWARE_GPU_TOKENS,
            )
            assertFalse(
                "Expected $token excluded from VULKAN_DRIVER_DENYLIST_TOKENS",
                token in DeviceTierThresholds.VULKAN_DRIVER_DENYLIST_TOKENS,
            )
        }
    }

    @Test
    fun `isVulkanDriverDenylistedHardware normalizes trademark spacing and enforces word boundaries`() {
        val denylistedRenderers = listOf(
            "Adreno(TM) 506",
            "Adreno(TM) 610",
            "Adreno (TM)  530",
            "Adreno 430",
            "PowerVR Rogue GE8320",
            "Mali-G71 MP20",
            "Mali-G72",
            "SwiftShader Device (Subzero)",
        )
        for (renderer in denylistedRenderers) {
            assertTrue(
                "Expected Vulkan denylist match for renderer $renderer",
                isVulkanDriverDenylistedHardware(gpuRenderer = renderer),
            )
        }

        val emulatorBoards = listOf("goldfish", "goldfish_x86", "goldfish_x86_64", "ranchu")
        for (board in emulatorBoards) {
            assertTrue(
                "Expected Vulkan denylist match for emulator board $board",
                isVulkanDriverDenylistedHardware(gpuRenderer = "", deviceModel = "", board = board),
            )
        }

        // Boundary checks: unrelated model/board substrings, higher-tier Mali GPUs,
        // cross-field split tokens, and blank fields must not match.
        assertFalse(
            "Expected Edge8 Pro model not to match ge8",
            isVulkanDriverDenylistedHardware(gpuRenderer = "Adreno (TM) 740", deviceModel = "Edge8 Pro"),
        )
        assertFalse(
            "Expected bridge8 board not to match ge8",
            isVulkanDriverDenylistedHardware(gpuRenderer = "Adreno (TM) 740", board = "bridge8"),
        )
        assertFalse(
            "Expected Mali-G710 MC10 not to match mali-g71",
            isVulkanDriverDenylistedHardware(gpuRenderer = "Mali-G710 MC10"),
        )
        assertFalse(
            "Expected Mali-G720 not to match mali-g72",
            isVulkanDriverDenylistedHardware(gpuRenderer = "Mali-G720"),
        )
        assertFalse(
            "Expected cross-field tokens not to match across gpuRenderer and deviceModel",
            isVulkanDriverDenylistedHardware(gpuRenderer = "Adreno", deviceModel = "506"),
        )
        assertFalse(
            "Expected blank fields not to match",
            isVulkanDriverDenylistedHardware(gpuRenderer = "", deviceModel = "   ", board = "\t"),
        )
    }

    @Test
    fun `unsupported Vulkan classifies non-high-end hardware as CONSTRAINED while preserving high-end`() {
        val midRangeNoVulkan = DeviceHardwareProfile(
            totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 256,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            glesMajor = 3,
            glesMinor = 1,
            vulkanSupported = false,
            gpuRenderer = "Adreno (TM) 610",
        )
        assertEquals(DeviceTier.CONSTRAINED, classifyDeviceTier(midRangeNoVulkan))

        val highEndNoVulkan = DeviceHardwareProfile(
            totalRamBytes = 8L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 512,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            glesMajor = 3,
            glesMinor = 2,
            vulkanSupported = false,
            gpuRenderer = "Adreno (TM) 740",
        )
        assertEquals(DeviceTier.HIGH_END, classifyDeviceTier(highEndNoVulkan))

        val perfClassHighEndNoVulkan = DeviceHardwareProfile(
            totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 256,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            mediaPerformanceClass = 33,
            glesMajor = 3,
            glesMinor = 2,
            vulkanSupported = false,
        )
        assertEquals(DeviceTier.HIGH_END, classifyDeviceTier(perfClassHighEndNoVulkan))
    }

    @Test
    fun `mid-range and unpopulated profiles classify as STANDARD`() {
        val midRange = DeviceHardwareProfile(
            isLowRamDevice = false,
            totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
            memoryClassMb = 256,
            largeMemoryClassMb = 512,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            mediaPerformanceClass = 31,
            glesMajor = 3,
            glesMinor = 2,
            vulkanSupported = true,
            vulkanMajor = 1,
            vulkanMinor = 1,
        )
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(midRange))

        val unknownMetrics = DeviceHardwareProfile()
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(unknownMetrics))
    }

    @Test
    fun `HIGH_END requires mediaPerformanceClass 33+ or flagship GPU alongside 8 GiB RAM`() {
        val eightGibUnknownGpu = DeviceHardwareProfile(
            isLowRamDevice = false,
            totalRamBytes = 8L * DeviceTierThresholds.BYTES_PER_GIB,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            mediaPerformanceClass = 0,
        )
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(eightGibUnknownGpu))

        val eightGibFlagshipGpu = eightGibUnknownGpu.copy(gpuRenderer = "Adreno (TM) 740")
        assertEquals(DeviceTier.HIGH_END, classifyDeviceTier(eightGibFlagshipGpu))

        val perfClass33 = DeviceHardwareProfile(
            isLowRamDevice = false,
            totalRamBytes = 6L * DeviceTierThresholds.BYTES_PER_GIB,
            maxHeapBytes = 512L * DeviceTierThresholds.BYTES_PER_MIB,
            mediaPerformanceClass = 33,
        )
        assertEquals(DeviceTier.HIGH_END, classifyDeviceTier(perfClass33))

        val perfClass32 = perfClass33.copy(mediaPerformanceClass = 32)
        assertEquals(DeviceTier.STANDARD, classifyDeviceTier(perfClass32))
    }

    @Test
    fun `DeviceTierDefaults provides safe budgets for CONSTRAINED and preserves flagship defaults`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        assertEquals(DeviceTier.CONSTRAINED, constrained.tier)
        assertEquals(0, constrained.shadowDetail)
        assertEquals("off", constrained.ssaoQualityKey)
        assertFalse(constrained.glowOn)
        assertFalse(constrained.dynamicSkyIbl)
        assertEquals(64f, constrained.drawDistanceMeters, 0.001f)
        assertEquals(350, constrained.maxDrawnObjects)
        assertEquals(64, constrained.vramBudgetMb)
        assertEquals(256, constrained.maxTextureDimension)
        assertEquals(0.75f, constrained.lodFactor, 0.001f)
        assertEquals(35_000, constrained.maxAvatarComplexity)
        assertEquals("none", constrained.antiAliasingModeKey)
        assertEquals(0.5f, constrained.shadowResolutionScale, 0.001f)
        assertEquals("30", constrained.frameRateCapKey)
        assertFalse(constrained.predictiveTexturePreloading)
        assertFalse(constrained.keepWorldSceneInBackground)
        assertFalse(constrained.auroraGodRaysEnabled)
        assertFalse(constrained.auroraSkyEnabled)
        assertFalse(constrained.pbrMaterialsEnabled)
        assertFalse(constrained.crtEffectsEnabled)
        assertFalse(constrained.glassEffectsEnabled)
        assertEquals(512, constrained.cacheTotalLimitMb)
        assertEquals("low", constrained.recommendedGraphicsPresetKey)
        assertEquals(6, constrained.maxFilamentLocalLights)
        assertEquals(4, constrained.maxGlesLocalLights)
        assertEquals(256, constrained.maxParticles)
        assertEquals(256, constrained.maxWeatherDrops)
        assertEquals(128, constrained.mapBlocksCacheCap)
        assertEquals(32, constrained.mapItemsCacheCap)
        assertEquals(16, constrained.taskInventoryCacheCap)
        assertEquals(48, constrained.areaSearchPrefetchMaxRequests)
        assertEquals(24, constrained.worldMapTileBitmapCacheEntries)
        assertEquals(6, constrained.worldMapRenderHalfSpan)
        assertEquals(DeviceTierDefaults.CONSTRAINED_CHAT_LOG_MAX_BYTES, constrained.chatLogMaxBytes)
        assertEquals(DeviceTierDefaults.CONSTRAINED_MAX_CHAT_ENTRIES, constrained.maxChatEntries)
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
            constrained.maxGroupChatEntriesPerSession,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_MAX_RETAINED_GROUP_CHAT_SESSIONS,
            constrained.maxRetainedGroupChatSessions,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
            constrained.maxRetainedConferenceChatSessions,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
            constrained.maxTotalGroupAndConferenceChatEntries,
        )
        assertFalse(constrained.inventoryAutoCrawlAllFolders)
        assertEquals(DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_ITEMS, constrained.inventoryMaxLoadedItems)
        assertEquals(DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS, constrained.inventoryMaxLoadedFolders)
        assertEquals(DeviceTierDefaults.CONSTRAINED_INVENTORY_MAX_KNOWN_IDS, constrained.inventoryMaxKnownIds)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val defaults = DeviceTierDefaults.forTier(tier)
            val expectedShadowDetail = if (tier == DeviceTier.STANDARD) 1 else SHADOW_DETAIL_DEFAULT
            val expectedShadowScale = if (tier == DeviceTier.STANDARD) 0.75f else 1.0f
            assertEquals(tier, defaults.tier)
            assertEquals(expectedShadowDetail, defaults.shadowDetail)
            assertEquals("medium", defaults.ssaoQualityKey)
            assertEquals(GLOW_DEFAULT, defaults.glowOn)
            assertTrue(defaults.dynamicSkyIbl)
            assertEquals(128f, defaults.drawDistanceMeters, 0.001f)
            assertEquals(1000, defaults.maxDrawnObjects)
            assertEquals(256, defaults.vramBudgetMb)
            assertEquals(512, defaults.maxTextureDimension)
            assertEquals(1.25f, defaults.lodFactor, 0.001f)
            assertEquals(AvatarComplexity.DEFAULT_MAX_COMPLEXITY, defaults.maxAvatarComplexity)
            assertEquals("fxaa", defaults.antiAliasingModeKey)
            assertEquals(expectedShadowScale, defaults.shadowResolutionScale, 0.001f)
            assertEquals("auto", defaults.frameRateCapKey)
            assertTrue(defaults.predictiveTexturePreloading)
            assertTrue(defaults.keepWorldSceneInBackground)
            assertTrue(defaults.auroraGodRaysEnabled)
            assertTrue(defaults.auroraSkyEnabled)
            assertTrue(defaults.pbrMaterialsEnabled)
            assertTrue(defaults.crtEffectsEnabled)
            assertTrue(defaults.glassEffectsEnabled)
            assertEquals(AssetCacheManager.DEFAULT_TOTAL_CACHE_MB, defaults.cacheTotalLimitMb)
            assertEquals(64, defaults.worldMapTileBitmapCacheEntries)
            assertEquals(12, defaults.worldMapRenderHalfSpan)
            assertTrue(defaults.mapBlocksCacheCap > constrained.mapBlocksCacheCap)
            assertTrue(defaults.mapItemsCacheCap > constrained.mapItemsCacheCap)
            assertTrue(defaults.taskInventoryCacheCap > constrained.taskInventoryCacheCap)
            assertTrue(defaults.areaSearchPrefetchMaxRequests > constrained.areaSearchPrefetchMaxRequests)
            assertEquals(DeviceTierDefaults.DEFAULT_CHAT_LOG_MAX_BYTES, defaults.chatLogMaxBytes)
            assertEquals(DeviceTierDefaults.DEFAULT_MAX_CHAT_ENTRIES, defaults.maxChatEntries)
            assertEquals(
                DeviceTierDefaults.DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
                defaults.maxGroupChatEntriesPerSession,
            )
            assertEquals(
                DeviceTierDefaults.DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS,
                defaults.maxRetainedGroupChatSessions,
            )
            assertEquals(
                DeviceTierDefaults.DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
                defaults.maxRetainedConferenceChatSessions,
            )
            assertEquals(
                DeviceTierDefaults.DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
                defaults.maxTotalGroupAndConferenceChatEntries,
            )
            assertTrue(defaults.inventoryAutoCrawlAllFolders)
        }
        assertEquals("mid", DeviceTierDefaults.STANDARD.recommendedGraphicsPresetKey)
        assertEquals(16, DeviceTierDefaults.STANDARD.maxFilamentLocalLights)
        assertEquals(12, DeviceTierDefaults.STANDARD.maxGlesLocalLights)
        assertEquals(1024, DeviceTierDefaults.STANDARD.maxParticles)
        assertEquals(640, DeviceTierDefaults.STANDARD.maxWeatherDrops)

        assertEquals("high", DeviceTierDefaults.HIGH_END.recommendedGraphicsPresetKey)
        assertEquals(24, DeviceTierDefaults.HIGH_END.maxFilamentLocalLights)
        assertEquals(24, DeviceTierDefaults.HIGH_END.maxGlesLocalLights)
        assertEquals(1536, DeviceTierDefaults.HIGH_END.maxParticles)
        assertEquals(1024, DeviceTierDefaults.HIGH_END.maxWeatherDrops)
        assertTrue(DeviceTierDefaults.CONSTRAINED.inventoryMaxLoadedItems < DeviceTierDefaults.STANDARD.inventoryMaxLoadedItems)
        assertTrue(DeviceTierDefaults.STANDARD.inventoryMaxLoadedItems < DeviceTierDefaults.HIGH_END.inventoryMaxLoadedItems)
        assertTrue(DeviceTierDefaults.CONSTRAINED.inventoryMaxLoadedFolders < DeviceTierDefaults.STANDARD.inventoryMaxLoadedFolders)
        assertTrue(DeviceTierDefaults.STANDARD.inventoryMaxLoadedFolders < DeviceTierDefaults.HIGH_END.inventoryMaxLoadedFolders)
        assertTrue(DeviceTierDefaults.CONSTRAINED.inventoryMaxKnownIds < DeviceTierDefaults.STANDARD.inventoryMaxKnownIds)
        assertTrue(DeviceTierDefaults.STANDARD.inventoryMaxKnownIds < DeviceTierDefaults.HIGH_END.inventoryMaxKnownIds)

        assertEquals(DeviceTierDefaults.CONSTRAINED_MAX_WEBVIEW_PROFILES, DeviceTierDefaults.CONSTRAINED.maxWebViewProfiles)
        assertEquals(DeviceTierDefaults.STANDARD_MAX_WEBVIEW_PROFILES, DeviceTierDefaults.STANDARD.maxWebViewProfiles)
        assertEquals(DeviceTierDefaults.HIGH_END_MAX_WEBVIEW_PROFILES, DeviceTierDefaults.HIGH_END.maxWebViewProfiles)
        assertTrue(DeviceTierDefaults.CONSTRAINED.maxWebViewProfiles < DeviceTierDefaults.STANDARD.maxWebViewProfiles)
        assertTrue(DeviceTierDefaults.STANDARD.maxWebViewProfiles < DeviceTierDefaults.HIGH_END.maxWebViewProfiles)

        assertEquals(DeviceTierDefaults.CONSTRAINED_MAX_TRANSLATION_MODELS, DeviceTierDefaults.CONSTRAINED.maxTranslationModels)
        assertEquals(DeviceTierDefaults.STANDARD_MAX_TRANSLATION_MODELS, DeviceTierDefaults.STANDARD.maxTranslationModels)
        assertEquals(DeviceTierDefaults.HIGH_END_MAX_TRANSLATION_MODELS, DeviceTierDefaults.HIGH_END.maxTranslationModels)
        assertTrue(DeviceTierDefaults.CONSTRAINED.maxTranslationModels < DeviceTierDefaults.STANDARD.maxTranslationModels)
        assertTrue(DeviceTierDefaults.STANDARD.maxTranslationModels < DeviceTierDefaults.HIGH_END.maxTranslationModels)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB,
            DeviceTierDefaults.CONSTRAINED.minFreeDiskForModelDownloadMb,
        )
        assertEquals(
            DeviceTierDefaults.STANDARD_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB,
            DeviceTierDefaults.STANDARD.minFreeDiskForModelDownloadMb,
        )
        assertEquals(
            DeviceTierDefaults.HIGH_END_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB,
            DeviceTierDefaults.HIGH_END.minFreeDiskForModelDownloadMb,
        )
        assertTrue(DeviceTierDefaults.CONSTRAINED.minFreeDiskForModelDownloadMb > DeviceTierDefaults.STANDARD.minFreeDiskForModelDownloadMb)
        assertTrue(DeviceTierDefaults.STANDARD.minFreeDiskForModelDownloadMb > DeviceTierDefaults.HIGH_END.minFreeDiskForModelDownloadMb)

        assertFalse(DeviceTierDefaults.CONSTRAINED.systemSearchIndexingEnabled)
        assertTrue(DeviceTierDefaults.STANDARD.systemSearchIndexingEnabled)
        assertTrue(DeviceTierDefaults.HIGH_END.systemSearchIndexingEnabled)
        assertEquals(DeviceTierDefaults.CONSTRAINED_APPSEARCH_MAX_LANDMARKS, DeviceTierDefaults.CONSTRAINED.appSearchMaxLandmarks)
        assertEquals(DeviceTierDefaults.STANDARD_APPSEARCH_MAX_LANDMARKS, DeviceTierDefaults.STANDARD.appSearchMaxLandmarks)
        assertEquals(DeviceTierDefaults.HIGH_END_APPSEARCH_MAX_LANDMARKS, DeviceTierDefaults.HIGH_END.appSearchMaxLandmarks)
        assertTrue(DeviceTierDefaults.CONSTRAINED.appSearchMaxLandmarks < DeviceTierDefaults.STANDARD.appSearchMaxLandmarks)
        assertTrue(DeviceTierDefaults.STANDARD.appSearchMaxLandmarks < DeviceTierDefaults.HIGH_END.appSearchMaxLandmarks)
        assertEquals(DeviceTierDefaults.CONSTRAINED_APPSEARCH_MAX_FRIENDS, DeviceTierDefaults.CONSTRAINED.appSearchMaxFriends)
        assertEquals(DeviceTierDefaults.STANDARD_APPSEARCH_MAX_FRIENDS, DeviceTierDefaults.STANDARD.appSearchMaxFriends)
        assertEquals(DeviceTierDefaults.HIGH_END_APPSEARCH_MAX_FRIENDS, DeviceTierDefaults.HIGH_END.appSearchMaxFriends)
        assertTrue(DeviceTierDefaults.CONSTRAINED.appSearchMaxFriends < DeviceTierDefaults.STANDARD.appSearchMaxFriends)
        assertTrue(DeviceTierDefaults.STANDARD.appSearchMaxFriends < DeviceTierDefaults.HIGH_END.appSearchMaxFriends)
    }

    @Test
    fun `DeviceTierDefaults defines constrained Phototools capture caps and preserves STANDARD and HIGH_END ceilings`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertFalse(constrained.allowHiRes2kSnapshot)
        assertEquals(DeviceTierDefaults.CONSTRAINED_PANORAMA_FACE_SIZE_PX, constrained.panoramaFaceSizePx)
        assertEquals(DeviceTierDefaults.CONSTRAINED_PANORAMA_OUTPUT_WIDTH, constrained.panoramaOutputWidth)
        assertEquals(DeviceTierDefaults.CONSTRAINED_PANORAMA_OUTPUT_HEIGHT, constrained.panoramaOutputHeight)
        assertEquals(256, constrained.panoramaFaceSizePx)
        assertEquals(1024, constrained.panoramaOutputWidth)
        assertEquals(512, constrained.panoramaOutputHeight)
        assertEquals(DeviceTierDefaults.CONSTRAINED_MAX_VIDEO_PRESET_KEY, constrained.maxVideoPresetKey)
        assertEquals(DeviceTierDefaults.CONSTRAINED_VIDEO_MAX_FPS, constrained.videoMaxFps)
        assertEquals(DeviceTierDefaults.CONSTRAINED_VIDEO_MAX_DURATION_MS, constrained.videoMaxDurationMs)
        assertEquals(DeviceTierDefaults.CONSTRAINED_VIDEO_MAX_TEMP_FILE_BYTES, constrained.videoMaxTempFileBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_VIDEO_MIN_FREE_DISK_MB, constrained.videoMinFreeDiskMb)

        for (defaults in listOf(standard, highEnd)) {
            assertTrue(defaults.allowHiRes2kSnapshot)
            assertEquals(512, defaults.panoramaFaceSizePx)
            assertEquals(2048, defaults.panoramaOutputWidth)
            assertEquals(1024, defaults.panoramaOutputHeight)
            assertEquals("1080p", defaults.maxVideoPresetKey)
            assertEquals(30, defaults.videoMaxFps)
            assertTrue(defaults.videoMaxDurationMs > constrained.videoMaxDurationMs)
            assertTrue(defaults.videoMaxTempFileBytes > constrained.videoMaxTempFileBytes)
            assertTrue(defaults.videoMinFreeDiskMb > 0)
        }
        assertTrue(highEnd.videoMaxDurationMs >= standard.videoMaxDurationMs)
        assertTrue(highEnd.videoMaxTempFileBytes >= standard.videoMaxTempFileBytes)
    }

    @Test
    fun `RenderTierPolicy caps PBR terrain arrays and slice cache on CONSTRAINED and preserves STANDARD and HIGH_END`() {
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val standard = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val highEnd = RenderTierPolicy.forTier(DeviceTier.HIGH_END)

        assertEquals(256, constrained.terrainPbrArrayDimension)
        assertEquals(4, constrained.maxTerrainPbrSliceCacheEntries)
        assertEquals(
            RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
            constrained.terrainPbrArrayDimension,
        )
        assertEquals(
            RenderTierPolicy.CONSTRAINED_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES,
            constrained.maxTerrainPbrSliceCacheEntries,
        )

        for (policy in listOf(standard, highEnd)) {
            assertEquals(512, policy.terrainPbrArrayDimension)
            assertEquals(8, policy.maxTerrainPbrSliceCacheEntries)
            assertEquals(
                RenderTierPolicy.STANDARD_TERRAIN_PBR_ARRAY_DIMENSION,
                policy.terrainPbrArrayDimension,
            )
            assertEquals(
                RenderTierPolicy.STANDARD_MAX_TERRAIN_PBR_SLICE_CACHE_ENTRIES,
                policy.maxTerrainPbrSliceCacheEntries,
            )
        }
    }

    @Test
    fun `DeviceTierDefaults defines tier-aware group roster and initial name lookup caps`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(2, constrained.groupRosterCacheGroupsCap)
        assertEquals(4, standard.groupRosterCacheGroupsCap)
        assertEquals(8, highEnd.groupRosterCacheGroupsCap)

        assertEquals(1_000, constrained.groupRosterMaxMembersPerGroup)
        assertEquals(2_500, standard.groupRosterMaxMembersPerGroup)
        assertEquals(5_000, highEnd.groupRosterMaxMembersPerGroup)

        assertEquals(50, constrained.groupRosterInitialNameLookupCap)
        assertEquals(50, standard.groupRosterInitialNameLookupCap)
        assertEquals(50, highEnd.groupRosterInitialNameLookupCap)
    }

    @Test
    fun `DeviceTierDefaults defines tighter app-private disk caps on CONSTRAINED and preserves STANDARD and HIGH_END`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(DeviceTierDefaults.CONSTRAINED_BUG_REPORTS_MAX_BYTES, constrained.bugReportsMaxBytes)
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_INBOUND_SHARE_BATCH_MAX_BYTES,
            constrained.inboundShareBatchMaxBytes,
        )
        assertEquals(40L * 1024L * 1024L, constrained.inboundShareBatchMaxBytes)
        assertEquals(DeviceTierDefaults.CONSTRAINED_FILAMAT_CACHE_MAX_BYTES, constrained.filamatCacheMaxBytes)
        assertEquals(DeviceTierDefaults.CONSTRAINED_OUTFIT_LOOKBOOK_MAX_BYTES, constrained.outfitLookbookMaxBytes)
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
            constrained.outfitLookbookMaxFilesPerAccount,
        )
        assertEquals(DeviceTierDefaults.CONSTRAINED_CHAT_LOG_GLOBAL_MAX_BYTES, constrained.chatLogGlobalMaxBytes)

        for (defaults in listOf(standard, highEnd)) {
            assertEquals(DeviceTierDefaults.DEFAULT_BUG_REPORTS_MAX_BYTES, defaults.bugReportsMaxBytes)
            assertEquals(
                DeviceTierDefaults.DEFAULT_INBOUND_SHARE_BATCH_MAX_BYTES,
                defaults.inboundShareBatchMaxBytes,
            )
            assertEquals(100L * 1024L * 1024L, defaults.inboundShareBatchMaxBytes)
            assertEquals(DeviceTierDefaults.DEFAULT_FILAMAT_CACHE_MAX_BYTES, defaults.filamatCacheMaxBytes)
            assertEquals(DeviceTierDefaults.DEFAULT_OUTFIT_LOOKBOOK_MAX_BYTES, defaults.outfitLookbookMaxBytes)
            assertEquals(
                DeviceTierDefaults.DEFAULT_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
                defaults.outfitLookbookMaxFilesPerAccount,
            )
            assertEquals(DeviceTierDefaults.DEFAULT_CHAT_LOG_GLOBAL_MAX_BYTES, defaults.chatLogGlobalMaxBytes)
            assertTrue(defaults.bugReportsMaxBytes > constrained.bugReportsMaxBytes)
            assertTrue(defaults.inboundShareBatchMaxBytes > constrained.inboundShareBatchMaxBytes)
            assertTrue(defaults.filamatCacheMaxBytes > constrained.filamatCacheMaxBytes)
            assertTrue(defaults.outfitLookbookMaxBytes > constrained.outfitLookbookMaxBytes)
            assertTrue(defaults.outfitLookbookMaxFilesPerAccount > constrained.outfitLookbookMaxFilesPerAccount)
            assertTrue(defaults.chatLogGlobalMaxBytes > constrained.chatLogGlobalMaxBytes)
        }
    }

    @Test
    fun `DeviceTierDefaults defines tier-scaled caps for live rosters, land accounting, and auxiliary session maps`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        val caps = listOf(
            Triple(constrained.groupSessionRosterGroupsCap, standard.groupSessionRosterGroupsCap, highEnd.groupSessionRosterGroupsCap),
            Triple(
                constrained.groupSessionRosterMaxParticipantsPerGroup,
                standard.groupSessionRosterMaxParticipantsPerGroup,
                highEnd.groupSessionRosterMaxParticipantsPerGroup,
            ),
            Triple(
                constrained.groupLandAccountingCacheGroupsCap,
                standard.groupLandAccountingCacheGroupsCap,
                highEnd.groupLandAccountingCacheGroupsCap,
            ),
            Triple(constrained.avatarGroupsCacheCap, standard.avatarGroupsCacheCap, highEnd.avatarGroupsCacheCap),
            Triple(constrained.experienceSummaryCacheCap, standard.experienceSummaryCacheCap, highEnd.experienceSummaryCacheCap),
            Triple(constrained.groupProfilesCacheCap, standard.groupProfilesCacheCap, highEnd.groupProfilesCacheCap),
            Triple(constrained.groupTitlesCacheCap, standard.groupTitlesCacheCap, highEnd.groupTitlesCacheCap),
            Triple(
                constrained.groupNoticeSummariesCacheCap,
                standard.groupNoticeSummariesCacheCap,
                highEnd.groupNoticeSummariesCacheCap,
            ),
            Triple(constrained.scriptRunningStatesCacheCap, standard.scriptRunningStatesCacheCap, highEnd.scriptRunningStatesCacheCap),
        )

        for ((c, s, h) in caps) {
            assertTrue("CONSTRAINED cap must be positive", c > 0)
            assertTrue("Expected CONSTRAINED ($c) < STANDARD ($s)", c < s)
            assertTrue("Expected STANDARD ($s) < HIGH_END ($h)", s < h)
        }
    }

    @Test
    fun `DeviceTierDefaults defines tier-aware server DM prefetch and retention caps`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SERVER_DM_INITIAL_PREFETCH_THREADS,
            constrained.serverDmInitialPrefetchThreads,
        )
        assertEquals(DeviceTierDefaults.CONSTRAINED_SERVER_DM_PAGE_LIMIT, constrained.serverDmPageLimit)
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SERVER_DM_MAX_RETAINED_PEERS,
            constrained.serverDmMaxRetainedPeers,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SERVER_DM_MAX_MESSAGES_PER_PEER,
            constrained.serverDmMaxMessagesPerPeer,
        )
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SERVER_DM_MAX_TOTAL_MESSAGES,
            constrained.serverDmMaxTotalMessages,
        )

        assertTrue(constrained.serverDmInitialPrefetchThreads < standard.serverDmInitialPrefetchThreads)
        assertTrue(constrained.serverDmPageLimit < standard.serverDmPageLimit)
        assertTrue(constrained.serverDmMaxRetainedPeers < standard.serverDmMaxRetainedPeers)
        assertTrue(constrained.serverDmMaxMessagesPerPeer < standard.serverDmMaxMessagesPerPeer)
        assertTrue(constrained.serverDmMaxTotalMessages < standard.serverDmMaxTotalMessages)

        assertTrue(standard.serverDmInitialPrefetchThreads <= highEnd.serverDmInitialPrefetchThreads)
        assertTrue(standard.serverDmPageLimit <= highEnd.serverDmPageLimit)
        assertTrue(standard.serverDmMaxRetainedPeers < highEnd.serverDmMaxRetainedPeers)
        assertTrue(standard.serverDmMaxMessagesPerPeer < highEnd.serverDmMaxMessagesPerPeer)
        assertTrue(standard.serverDmMaxTotalMessages < highEnd.serverDmMaxTotalMessages)

        for (defaults in listOf(constrained, standard, highEnd)) {
            assertTrue(defaults.serverDmInitialPrefetchThreads <= defaults.serverDmMaxRetainedPeers)
            assertTrue(defaults.serverDmPageLimit <= defaults.serverDmMaxMessagesPerPeer)
        }
    }

    @Test
    fun `DeviceTierDefaults defines tier-scaled live translator, translation cache, and message state caps`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(2, constrained.maxLiveTranslators)
        assertEquals(4, standard.maxLiveTranslators)
        assertEquals(6, highEnd.maxLiveTranslators)

        assertEquals(64, constrained.translationCacheMaxEntries)
        assertEquals(128, standard.translationCacheMaxEntries)
        assertEquals(256, highEnd.translationCacheMaxEntries)

        assertEquals(300, constrained.maxTranslationMessageStates)
        assertEquals(1_000, standard.maxTranslationMessageStates)
        assertEquals(1_000, highEnd.maxTranslationMessageStates)
        assertEquals(constrained.maxChatEntries, constrained.maxTranslationMessageStates)
        assertEquals(standard.maxChatEntries, standard.maxTranslationMessageStates)
        assertEquals(highEnd.maxChatEntries, highEnd.maxTranslationMessageStates)
    }

    @Test
    fun `DeviceTierDefaults gates native ML Kit chat AI off on CONSTRAINED and scales tracked-thread caps`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertFalse(constrained.chatAiNativeMlKitEnabled)
        assertTrue(standard.chatAiNativeMlKitEnabled)
        assertTrue(highEnd.chatAiNativeMlKitEnabled)

        assertEquals(DeviceTierDefaults.CONSTRAINED_CHAT_AI_MAX_TRACKED_THREADS, constrained.chatAiMaxTrackedThreads)
        assertEquals(DeviceTierDefaults.STANDARD_CHAT_AI_MAX_TRACKED_THREADS, standard.chatAiMaxTrackedThreads)
        assertEquals(DeviceTierDefaults.HIGH_END_CHAT_AI_MAX_TRACKED_THREADS, highEnd.chatAiMaxTrackedThreads)
        assertTrue(constrained.chatAiMaxTrackedThreads > 0)
        assertTrue(constrained.chatAiMaxTrackedThreads < standard.chatAiMaxTrackedThreads)
        assertTrue(standard.chatAiMaxTrackedThreads < highEnd.chatAiMaxTrackedThreads)
    }

    @Test
    fun `DeviceTierDefaults defines tier-scaled caps for snapshot journal, linden ledger, notecard drafts, and offline outbox`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(DeviceTierDefaults.CONSTRAINED_SNAPSHOT_JOURNAL_MAX_BYTES, constrained.snapshotJournalMaxBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_SNAPSHOT_JOURNAL_MAX_BYTES, standard.snapshotJournalMaxBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_SNAPSHOT_JOURNAL_MAX_BYTES, highEnd.snapshotJournalMaxBytes)
        assertTrue(constrained.snapshotJournalMaxBytes < standard.snapshotJournalMaxBytes)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
            constrained.snapshotJournalMaxEntriesPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
            standard.snapshotJournalMaxEntriesPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
            highEnd.snapshotJournalMaxEntriesPerAccount,
        )
        assertTrue(constrained.snapshotJournalMaxEntriesPerAccount < standard.snapshotJournalMaxEntriesPerAccount)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT,
            constrained.lindenLedgerMaxRecordsPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT,
            standard.lindenLedgerMaxRecordsPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT,
            highEnd.lindenLedgerMaxRecordsPerAccount,
        )
        assertTrue(constrained.lindenLedgerMaxRecordsPerAccount < standard.lindenLedgerMaxRecordsPerAccount)

        assertEquals(DeviceTierDefaults.CONSTRAINED_LINDEN_LEDGER_MAX_BYTES, constrained.lindenLedgerMaxBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_LINDEN_LEDGER_MAX_BYTES, standard.lindenLedgerMaxBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_LINDEN_LEDGER_MAX_BYTES, highEnd.lindenLedgerMaxBytes)
        assertTrue(constrained.lindenLedgerMaxBytes < standard.lindenLedgerMaxBytes)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
            constrained.notecardDraftMaxDraftsPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
            standard.notecardDraftMaxDraftsPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
            highEnd.notecardDraftMaxDraftsPerAccount,
        )
        assertTrue(constrained.notecardDraftMaxDraftsPerAccount < standard.notecardDraftMaxDraftsPerAccount)

        assertEquals(DeviceTierDefaults.CONSTRAINED_NOTECARD_DRAFT_MAX_BYTES, constrained.notecardDraftMaxBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_NOTECARD_DRAFT_MAX_BYTES, standard.notecardDraftMaxBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_NOTECARD_DRAFT_MAX_BYTES, highEnd.notecardDraftMaxBytes)
        assertTrue(constrained.notecardDraftMaxBytes < standard.notecardDraftMaxBytes)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
            constrained.offlineOutboxMaxCachedPeersPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
            standard.offlineOutboxMaxCachedPeersPerAccount,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
            highEnd.offlineOutboxMaxCachedPeersPerAccount,
        )
        assertTrue(constrained.offlineOutboxMaxCachedPeersPerAccount < standard.offlineOutboxMaxCachedPeersPerAccount)

        assertEquals(DeviceTierDefaults.CONSTRAINED_OFFLINE_OUTBOX_MAX_BYTES, constrained.offlineOutboxMaxBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_MAX_BYTES, standard.offlineOutboxMaxBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_MAX_BYTES, highEnd.offlineOutboxMaxBytes)
        assertTrue(constrained.offlineOutboxMaxBytes < standard.offlineOutboxMaxBytes)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES,
            constrained.offlineOutboxStagedBuildsMaxBytes,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES,
            standard.offlineOutboxStagedBuildsMaxBytes,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES,
            highEnd.offlineOutboxStagedBuildsMaxBytes,
        )
        assertTrue(constrained.offlineOutboxStagedBuildsMaxBytes < standard.offlineOutboxStagedBuildsMaxBytes)
        assertTrue(constrained.offlineOutboxStagedBuildsMaxBytes > constrained.offlineOutboxMaxBytes)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
            constrained.offlineOutboxBuildsMaxBytes,
        )
        assertEquals(
            DeviceTierDefaults.STANDARD_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
            standard.offlineOutboxBuildsMaxBytes,
        )
        assertEquals(
            DeviceTierDefaults.HIGH_END_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
            highEnd.offlineOutboxBuildsMaxBytes,
        )
        assertTrue(constrained.offlineOutboxBuildsMaxBytes < standard.offlineOutboxBuildsMaxBytes)
        assertTrue(standard.offlineOutboxBuildsMaxBytes < highEnd.offlineOutboxBuildsMaxBytes)

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
            constrained.offlineOutboxBuildsMinFreeDiskBytes,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
            standard.offlineOutboxBuildsMinFreeDiskBytes,
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
            highEnd.offlineOutboxBuildsMinFreeDiskBytes,
        )

        assertEquals(
            DeviceTierDefaults.CONSTRAINED_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES,
            constrained.studioBuildSyncManifestMaxBytes,
        )
        assertEquals(
            DeviceTierDefaults.STANDARD_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES,
            standard.studioBuildSyncManifestMaxBytes,
        )
        assertEquals(
            DeviceTierDefaults.HIGH_END_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES,
            highEnd.studioBuildSyncManifestMaxBytes,
        )
        assertTrue(constrained.studioBuildSyncManifestMaxBytes < standard.studioBuildSyncManifestMaxBytes)
        assertTrue(standard.studioBuildSyncManifestMaxBytes < highEnd.studioBuildSyncManifestMaxBytes)
    }

    @Test
    fun `DeviceTierDefaults scales metadata, name, landmark, display name, and bounded session caps on CONSTRAINED while preserving STANDARD and HIGH_END defaults`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(DeviceTierDefaults.CONSTRAINED_OBJECT_PROPERTIES_CACHE_CAP, constrained.objectPropertiesCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_OBJECT_OWNERS_CACHE_CAP, constrained.objectOwnersCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_GROUP_OWNED_OBJECTS_CACHE_CAP, constrained.groupOwnedObjectsCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_REQUESTED_OBJECT_PROPS_CACHE_CAP, constrained.requestedObjectPropsCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_LANDMARK_ASSET_CACHE_CAP, constrained.landmarkAssetCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_RESOLVED_LANDMARKS_CACHE_CAP, constrained.resolvedLandmarksCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_KNOWN_NAMES_CACHE_CAP, constrained.knownNamesCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_REQUESTED_NAMES_CACHE_CAP, constrained.requestedNamesCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_GROUP_NAMES_CACHE_CAP, constrained.groupNamesCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_REQUESTED_GROUP_NAMES_CACHE_CAP, constrained.requestedGroupNamesCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_DISPLAY_NAME_CACHE_CAP, constrained.displayNameCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_PAY_PRICES_CACHE_CAP, constrained.payPricesCacheCap)
        assertEquals(DeviceTierDefaults.CONSTRAINED_SEEN_OFFLINE_IM_KEYS_CAP, constrained.seenOfflineImKeysCap)
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_CONFIRMED_MISSING_INVENTORY_ITEM_IDS_CAP,
            constrained.confirmedMissingInventoryItemIdsCap,
        )

        val pairs = listOf(
            Triple(constrained.objectPropertiesCacheCap, standard.objectPropertiesCacheCap, highEnd.objectPropertiesCacheCap),
            Triple(constrained.objectOwnersCacheCap, standard.objectOwnersCacheCap, highEnd.objectOwnersCacheCap),
            Triple(constrained.groupOwnedObjectsCacheCap, standard.groupOwnedObjectsCacheCap, highEnd.groupOwnedObjectsCacheCap),
            Triple(constrained.requestedObjectPropsCacheCap, standard.requestedObjectPropsCacheCap, highEnd.requestedObjectPropsCacheCap),
            Triple(constrained.landmarkAssetCacheCap, standard.landmarkAssetCacheCap, highEnd.landmarkAssetCacheCap),
            Triple(constrained.resolvedLandmarksCacheCap, standard.resolvedLandmarksCacheCap, highEnd.resolvedLandmarksCacheCap),
            Triple(constrained.knownNamesCacheCap, standard.knownNamesCacheCap, highEnd.knownNamesCacheCap),
            Triple(constrained.requestedNamesCacheCap, standard.requestedNamesCacheCap, highEnd.requestedNamesCacheCap),
            Triple(constrained.groupNamesCacheCap, standard.groupNamesCacheCap, highEnd.groupNamesCacheCap),
            Triple(constrained.requestedGroupNamesCacheCap, standard.requestedGroupNamesCacheCap, highEnd.requestedGroupNamesCacheCap),
            Triple(constrained.displayNameCacheCap, standard.displayNameCacheCap, highEnd.displayNameCacheCap),
            Triple(constrained.payPricesCacheCap, standard.payPricesCacheCap, highEnd.payPricesCacheCap),
            Triple(constrained.seenOfflineImKeysCap, standard.seenOfflineImKeysCap, highEnd.seenOfflineImKeysCap),
            Triple(
                constrained.confirmedMissingInventoryItemIdsCap,
                standard.confirmedMissingInventoryItemIdsCap,
                highEnd.confirmedMissingInventoryItemIdsCap,
            ),
        )
        for ((c, s, h) in pairs) {
            assertTrue("CONSTRAINED cap must be positive", c > 0)
            assertTrue("Expected CONSTRAINED ($c) < STANDARD ($s)", c < s)
            assertEquals("STANDARD ($s) and HIGH_END ($h) must match existing defaults", s, h)
        }
    }

    @Test
    fun `build studio persistence budgets and PfsReadLimits scale monotonically by device tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertTrue(constrained.buildStudioMaxBackups in 1 until standard.buildStudioMaxBackups)
        assertTrue(standard.buildStudioMaxBackups < highEnd.buildStudioMaxBackups)

        assertTrue(constrained.buildStudioJournalMaxBytes in 1L until standard.buildStudioJournalMaxBytes)
        assertTrue(standard.buildStudioJournalMaxBytes < highEnd.buildStudioJournalMaxBytes)

        assertTrue(constrained.buildStudioJournalMaxEntries in 1 until standard.buildStudioJournalMaxEntries)
        assertTrue(standard.buildStudioJournalMaxEntries < highEnd.buildStudioJournalMaxEntries)

        assertTrue(constrained.buildStudioMaxTrackedUndoObjects in 1 until standard.buildStudioMaxTrackedUndoObjects)
        assertTrue(standard.buildStudioMaxTrackedUndoObjects < highEnd.buildStudioMaxTrackedUndoObjects)

        assertTrue(constrained.pfsReadLimits.maxEntries < standard.pfsReadLimits.maxEntries)
        assertTrue(standard.pfsReadLimits.maxEntries < highEnd.pfsReadLimits.maxEntries)
        assertTrue(constrained.pfsReadLimits.maxEntryBytes < standard.pfsReadLimits.maxEntryBytes)
        assertTrue(standard.pfsReadLimits.maxEntryBytes < highEnd.pfsReadLimits.maxEntryBytes)
        assertTrue(constrained.pfsReadLimits.maxTotalUncompressedBytes < standard.pfsReadLimits.maxTotalUncompressedBytes)
        assertTrue(standard.pfsReadLimits.maxTotalUncompressedBytes < highEnd.pfsReadLimits.maxTotalUncompressedBytes)
        assertTrue(constrained.pfsReadLimits.maxPrims < standard.pfsReadLimits.maxPrims)
        assertTrue(standard.pfsReadLimits.maxPrims < highEnd.pfsReadLimits.maxPrims)
    }

    @Test
    fun `bulk upload spool byte and queue item caps scale by device tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(DeviceTierDefaults.CONSTRAINED_INBOUND_SHARE_BATCH_MAX_BYTES, constrained.bulkUploadMaxSpoolBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_INBOUND_SHARE_BATCH_MAX_BYTES, standard.bulkUploadMaxSpoolBytes)
        assertEquals(DeviceTierDefaults.DEFAULT_INBOUND_SHARE_BATCH_MAX_BYTES, highEnd.bulkUploadMaxSpoolBytes)
        assertTrue(constrained.bulkUploadMaxSpoolBytes < standard.bulkUploadMaxSpoolBytes)

        assertEquals(DeviceTierDefaults.CONSTRAINED_BULK_UPLOAD_MAX_QUEUE_ITEMS, constrained.bulkUploadMaxQueueItems)
        assertEquals(DeviceTierDefaults.DEFAULT_BULK_UPLOAD_MAX_QUEUE_ITEMS, standard.bulkUploadMaxQueueItems)
        assertEquals(DeviceTierDefaults.DEFAULT_BULK_UPLOAD_MAX_QUEUE_ITEMS, highEnd.bulkUploadMaxQueueItems)
        assertTrue(constrained.bulkUploadMaxQueueItems in 2 until standard.bulkUploadMaxQueueItems)
    }

    @Test
    fun `environmental acoustics and binaural source limits are gated by device tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertFalse(constrained.environmentAcousticsEnabled)
        assertEquals(8, constrained.maxBinauralAudioSources)

        assertTrue(standard.environmentAcousticsEnabled)
        assertEquals(16, standard.maxBinauralAudioSources)

        assertTrue(highEnd.environmentAcousticsEnabled)
        assertEquals(16, highEnd.maxBinauralAudioSources)

        assertEquals(64, constrained.voiceCaptionMaxStoredSegments)
        assertEquals(32 * 1024, constrained.voiceCaptionRingBufferBytes)
        assertEquals(200, standard.voiceCaptionMaxStoredSegments)
        assertEquals(64 * 1024, standard.voiceCaptionRingBufferBytes)
        assertEquals(200, highEnd.voiceCaptionMaxStoredSegments)
        assertEquals(64 * 1024, highEnd.voiceCaptionRingBufferBytes)
        assertTrue(constrained.voiceCaptionMaxStoredSegments < standard.voiceCaptionMaxStoredSegments)
        assertTrue(constrained.voiceCaptionRingBufferBytes < standard.voiceCaptionRingBufferBytes)
    }

    @Test
    fun `oxp read limits and export byte caps scale monotonically by device tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(2_048, constrained.oxpReadLimits.maxEntries)
        assertEquals(4L * 1024L * 1024L, constrained.oxpReadLimits.maxEntryBytes)
        assertEquals(16L * 1024L * 1024L, constrained.oxpReadLimits.maxTotalUncompressedBytes)
        assertEquals(4_096, constrained.oxpReadLimits.maxPrims)
        assertEquals(16L * 1024L * 1024L, constrained.oxpExportMaxBytes)

        assertEquals(32L * 1024L * 1024L, standard.oxpReadLimits.maxTotalUncompressedBytes)
        assertEquals(32L * 1024L * 1024L, standard.oxpExportMaxBytes)

        assertEquals(64L * 1024L * 1024L, highEnd.oxpReadLimits.maxTotalUncompressedBytes)
        assertEquals(64L * 1024L * 1024L, highEnd.oxpExportMaxBytes)

        assertTrue(constrained.oxpReadLimits.maxEntries < standard.oxpReadLimits.maxEntries)
        assertTrue(standard.oxpReadLimits.maxEntries < highEnd.oxpReadLimits.maxEntries)
        assertTrue(constrained.oxpReadLimits.maxEntryBytes < standard.oxpReadLimits.maxEntryBytes)
        assertTrue(standard.oxpReadLimits.maxEntryBytes < highEnd.oxpReadLimits.maxEntryBytes)
        assertTrue(constrained.oxpReadLimits.maxTotalUncompressedBytes < standard.oxpReadLimits.maxTotalUncompressedBytes)
        assertTrue(standard.oxpReadLimits.maxTotalUncompressedBytes < highEnd.oxpReadLimits.maxTotalUncompressedBytes)
        assertTrue(constrained.oxpReadLimits.maxPrims < standard.oxpReadLimits.maxPrims)
        assertTrue(standard.oxpReadLimits.maxPrims < highEnd.oxpReadLimits.maxPrims)
        assertTrue(constrained.oxpExportMaxBytes < standard.oxpExportMaxBytes)
        assertTrue(standard.oxpExportMaxBytes < highEnd.oxpExportMaxBytes)
    }

    @Test
    fun `OAR read limits and local grid server configs scale monotonically by device tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertTrue(constrained.oarReadLimits.maxEntries < standard.oarReadLimits.maxEntries)
        assertTrue(standard.oarReadLimits.maxEntries < highEnd.oarReadLimits.maxEntries)
        assertTrue(constrained.oarReadLimits.maxEntryBytes < standard.oarReadLimits.maxEntryBytes)
        assertTrue(standard.oarReadLimits.maxEntryBytes < highEnd.oarReadLimits.maxEntryBytes)
        assertTrue(constrained.oarReadLimits.maxTotalDecompressedBytes < standard.oarReadLimits.maxTotalDecompressedBytes)
        assertTrue(standard.oarReadLimits.maxTotalDecompressedBytes < highEnd.oarReadLimits.maxTotalDecompressedBytes)
        assertTrue(constrained.oarReadLimits.maxPrims < standard.oarReadLimits.maxPrims)
        assertTrue(standard.oarReadLimits.maxPrims < highEnd.oarReadLimits.maxPrims)

        assertEquals(LocalGridOarCodec.MAX_TAR_ENTRIES, highEnd.oarReadLimits.maxEntries)
        assertEquals(LocalGridOarCodec.MAX_ENTRY_BYTES, highEnd.oarReadLimits.maxEntryBytes)
        assertEquals(LocalGridOarCodec.MAX_TOTAL_DECOMPRESSED_BYTES, highEnd.oarReadLimits.maxTotalDecompressedBytes)
        assertEquals(LocalGridOarCodec.MAX_IMPORT_PRIMS, highEnd.oarReadLimits.maxPrims)

        assertTrue(constrained.localGridServerConfig.maxHttpWorkers < standard.localGridServerConfig.maxHttpWorkers)
        assertTrue(standard.localGridServerConfig.maxHttpWorkers < highEnd.localGridServerConfig.maxHttpWorkers)
        assertTrue(constrained.localGridServerConfig.maxHttpQueueCapacity < standard.localGridServerConfig.maxHttpQueueCapacity)
        assertTrue(standard.localGridServerConfig.maxHttpQueueCapacity < highEnd.localGridServerConfig.maxHttpQueueCapacity)
        assertTrue(constrained.localGridServerConfig.maxHttpBodyBytes < standard.localGridServerConfig.maxHttpBodyBytes)
        assertTrue(standard.localGridServerConfig.maxHttpBodyBytes < highEnd.localGridServerConfig.maxHttpBodyBytes)
        assertTrue(constrained.localGridServerConfig.udpSocketBufferBytes < standard.localGridServerConfig.udpSocketBufferBytes)
        assertTrue(standard.localGridServerConfig.udpSocketBufferBytes < highEnd.localGridServerConfig.udpSocketBufferBytes)
        assertTrue(constrained.localGridServerConfig.maxImportedAssetBytes < standard.localGridServerConfig.maxImportedAssetBytes)
        assertTrue(standard.localGridServerConfig.maxImportedAssetBytes < highEnd.localGridServerConfig.maxImportedAssetBytes)
        assertTrue(constrained.localGridServerConfig.maxSavedLinksetSnapshots < standard.localGridServerConfig.maxSavedLinksetSnapshots)
        assertTrue(standard.localGridServerConfig.maxSavedLinksetSnapshots < highEnd.localGridServerConfig.maxSavedLinksetSnapshots)

        assertEquals(16L * 1024L * 1024L, constrained.localGridServerConfig.maxImportedAssetBytes)
        assertEquals(32L * 1024L * 1024L, standard.localGridServerConfig.maxImportedAssetBytes)
        assertEquals(64L * 1024L * 1024L, highEnd.localGridServerConfig.maxImportedAssetBytes)
        assertEquals(64, constrained.localGridServerConfig.maxSavedLinksetSnapshots)
        assertEquals(128, standard.localGridServerConfig.maxSavedLinksetSnapshots)
        assertEquals(LocalGridServer.MAX_SAVED_PRIM_SNAPSHOTS, highEnd.localGridServerConfig.maxSavedLinksetSnapshots)

        assertEquals(LocalGridServer.MAX_HTTP_WORKERS, highEnd.localGridServerConfig.maxHttpWorkers)
        assertEquals(LocalGridServer.MAX_HTTP_QUEUE_CAPACITY, highEnd.localGridServerConfig.maxHttpQueueCapacity)
        assertEquals(LocalGridServer.DEFAULT_MAX_BODY_BYTES, highEnd.localGridServerConfig.maxHttpBodyBytes)
        assertEquals(LocalGridServer.DEFAULT_UDP_SOCKET_BUFFER_BYTES, highEnd.localGridServerConfig.udpSocketBufferBytes)
        assertEquals(LocalGridServer.DEFAULT_MAX_IMPORTED_ASSET_BYTES, highEnd.localGridServerConfig.maxImportedAssetBytes)
        assertEquals(LocalGridServer.MAX_SAVED_PRIM_SNAPSHOTS, highEnd.localGridServerConfig.maxSavedLinksetSnapshots)
    }

    @Test
    fun `IAR read limits scale monotonically by device tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(DeviceTierDefaults.CONSTRAINED_IAR_READ_LIMITS, constrained.iarReadLimits)
        assertEquals(DeviceTierDefaults.STANDARD_IAR_READ_LIMITS, standard.iarReadLimits)
        assertEquals(DeviceTierDefaults.HIGH_END_IAR_READ_LIMITS, highEnd.iarReadLimits)

        assertEquals(4L * 1024L * 1024L, constrained.iarReadLimits.maxEntryBytes)
        assertEquals(16L * 1024L * 1024L, constrained.iarReadLimits.maxTotalDecompressedBytes)
        assertEquals(8L * 1024L * 1024L, standard.iarReadLimits.maxEntryBytes)
        assertEquals(32L * 1024L * 1024L, standard.iarReadLimits.maxTotalDecompressedBytes)
        assertEquals(16L * 1024L * 1024L, highEnd.iarReadLimits.maxEntryBytes)
        assertEquals(64L * 1024L * 1024L, highEnd.iarReadLimits.maxTotalDecompressedBytes)

        assertTrue(constrained.iarReadLimits.maxEntries < standard.iarReadLimits.maxEntries)
        assertTrue(standard.iarReadLimits.maxEntries < highEnd.iarReadLimits.maxEntries)
        assertTrue(constrained.iarReadLimits.maxEntryBytes < standard.iarReadLimits.maxEntryBytes)
        assertTrue(standard.iarReadLimits.maxEntryBytes < highEnd.iarReadLimits.maxEntryBytes)
        assertTrue(constrained.iarReadLimits.maxTotalDecompressedBytes < standard.iarReadLimits.maxTotalDecompressedBytes)
        assertTrue(standard.iarReadLimits.maxTotalDecompressedBytes < highEnd.iarReadLimits.maxTotalDecompressedBytes)
        assertTrue(constrained.iarReadLimits.maxFolders < standard.iarReadLimits.maxFolders)
        assertTrue(standard.iarReadLimits.maxFolders < highEnd.iarReadLimits.maxFolders)
        assertTrue(constrained.iarReadLimits.maxItems < standard.iarReadLimits.maxItems)
        assertTrue(standard.iarReadLimits.maxItems < highEnd.iarReadLimits.maxItems)

        assertEquals(LocalGridIarCodec.MAX_TAR_ENTRIES, highEnd.iarReadLimits.maxEntries)
        assertEquals(LocalGridIarCodec.MAX_ENTRY_BYTES, highEnd.iarReadLimits.maxEntryBytes)
        assertEquals(LocalGridIarCodec.MAX_TOTAL_DECOMPRESSED_BYTES, highEnd.iarReadLimits.maxTotalDecompressedBytes)
        assertEquals(LocalGridIarCodec.MAX_IMPORT_FOLDERS, highEnd.iarReadLimits.maxFolders)
        assertEquals(LocalGridIarCodec.MAX_IMPORT_ITEMS, highEnd.iarReadLimits.maxItems)
    }

    @Test
    fun `legacy bake concurrency and strict decode limits scale by device tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(1, constrained.legacyBakeCompositeConcurrency)
        assertEquals(2, constrained.legacyBakeFetchConcurrency)
        assertEquals(2, constrained.legacyBakeUploadConcurrency)
        assertEquals(512, constrained.legacyBakeDecodeTargetPx)
        assertTrue(constrained.legacyBakeStrictDecodeBound)

        assertTrue(standard.legacyBakeCompositeConcurrency > 1)
        assertTrue(highEnd.legacyBakeCompositeConcurrency > 1)
        assertEquals(DeviceTierDefaults.STANDARD_LEGACY_BAKE_COMPOSITE_CONCURRENCY, standard.legacyBakeCompositeConcurrency)
        assertEquals(DeviceTierDefaults.HIGH_END_LEGACY_BAKE_COMPOSITE_CONCURRENCY, highEnd.legacyBakeCompositeConcurrency)
        assertEquals(DeviceTierDefaults.STANDARD_LEGACY_BAKE_FETCH_CONCURRENCY, standard.legacyBakeFetchConcurrency)
        assertEquals(DeviceTierDefaults.HIGH_END_LEGACY_BAKE_FETCH_CONCURRENCY, highEnd.legacyBakeFetchConcurrency)
        assertEquals(DeviceTierDefaults.STANDARD_LEGACY_BAKE_UPLOAD_CONCURRENCY, standard.legacyBakeUploadConcurrency)
        assertEquals(DeviceTierDefaults.HIGH_END_LEGACY_BAKE_UPLOAD_CONCURRENCY, highEnd.legacyBakeUploadConcurrency)
        assertEquals(1024, standard.legacyBakeDecodeTargetPx)
        assertEquals(1024, highEnd.legacyBakeDecodeTargetPx)
        assertFalse(standard.legacyBakeStrictDecodeBound)
        assertFalse(highEnd.legacyBakeStrictDecodeBound)
    }

    @Test
    fun `maxCompanionSessions is 1 on CONSTRAINED and 2 on STANDARD and HIGH_END`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(1, constrained.maxCompanionSessions)
        assertEquals(2, standard.maxCompanionSessions)
        assertEquals(2, highEnd.maxCompanionSessions)
        assertEquals(DeviceTierDefaults.CONSTRAINED_MAX_COMPANION_SESSIONS, constrained.maxCompanionSessions)
        assertEquals(DeviceTierDefaults.STANDARD_MAX_COMPANION_SESSIONS, standard.maxCompanionSessions)
        assertEquals(DeviceTierDefaults.HIGH_END_MAX_COMPANION_SESSIONS, highEnd.maxCompanionSessions)
    }

    @Test
    fun `single-asset upload ingestion caps scale conservatively on constrained tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(50L * 1024L * 1024L, standard.uploadMaxMeshBytes)
        assertEquals(20L * 1024L * 1024L, standard.uploadMaxImageBytes)
        assertEquals(10L * 1024L * 1024L, standard.uploadMaxAnimationBytes)
        assertEquals(20L * 1024L * 1024L, standard.uploadMaxSoundBytes)
        assertEquals(2L * 1024L * 1024L, standard.uploadMaxMaterialBytes)
        assertEquals(2L * 1024L * 1024L, standard.uploadMaxTextBytes)

        assertEquals(standard.uploadMaxMeshBytes, highEnd.uploadMaxMeshBytes)
        assertEquals(standard.uploadMaxImageBytes, highEnd.uploadMaxImageBytes)
        assertEquals(standard.uploadMaxAnimationBytes, highEnd.uploadMaxAnimationBytes)
        assertEquals(standard.uploadMaxSoundBytes, highEnd.uploadMaxSoundBytes)
        assertEquals(standard.uploadMaxMaterialBytes, highEnd.uploadMaxMaterialBytes)
        assertEquals(standard.uploadMaxTextBytes, highEnd.uploadMaxTextBytes)

        assertTrue(constrained.uploadMaxMeshBytes in 1L until standard.uploadMaxMeshBytes)
        assertTrue(constrained.uploadMaxImageBytes in 1L until standard.uploadMaxImageBytes)
        assertTrue(constrained.uploadMaxAnimationBytes in 1L until standard.uploadMaxAnimationBytes)
        assertTrue(constrained.uploadMaxSoundBytes in 1L until standard.uploadMaxSoundBytes)
        assertTrue(constrained.uploadMaxMaterialBytes in 1L until standard.uploadMaxMaterialBytes)
        assertTrue(constrained.uploadMaxTextBytes in 1L until standard.uploadMaxTextBytes)
    }

    @Test
    fun `assetBatchConcurrency and metadataBatchConcurrency are 2 on CONSTRAINED and 4 on STANDARD and HIGH_END`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(2, constrained.assetBatchConcurrency)
        assertEquals(2, constrained.metadataBatchConcurrency)
        assertEquals(4, standard.assetBatchConcurrency)
        assertEquals(4, standard.metadataBatchConcurrency)
        assertEquals(4, highEnd.assetBatchConcurrency)
        assertEquals(4, highEnd.metadataBatchConcurrency)

        assertEquals(DeviceTierDefaults.CONSTRAINED_ASSET_BATCH_CONCURRENCY, constrained.assetBatchConcurrency)
        assertEquals(DeviceTierDefaults.STANDARD_ASSET_BATCH_CONCURRENCY, standard.assetBatchConcurrency)
        assertEquals(DeviceTierDefaults.HIGH_END_ASSET_BATCH_CONCURRENCY, highEnd.assetBatchConcurrency)
        assertEquals(DeviceTierDefaults.CONSTRAINED_METADATA_BATCH_CONCURRENCY, constrained.metadataBatchConcurrency)
        assertEquals(DeviceTierDefaults.STANDARD_METADATA_BATCH_CONCURRENCY, standard.metadataBatchConcurrency)
        assertEquals(DeviceTierDefaults.HIGH_END_METADATA_BATCH_CONCURRENCY, highEnd.metadataBatchConcurrency)
    }

    @Test
    fun `script revision, merchant reply template, and SAF pending action caps scale by device tier`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(8, constrained.scriptRevisionMaxRevisionsPerScript)
        assertEquals(2L * 1024L * 1024L, constrained.scriptRevisionMaxBytes)
        assertEquals(256L * 1024L, constrained.merchantReplyTemplateMaxBytes)
        assertEquals(8L * 1024L * 1024L, constrained.safPendingActionMaxBytes)

        assertEquals(20, standard.scriptRevisionMaxRevisionsPerScript)
        assertEquals(16L * 1024L * 1024L, standard.scriptRevisionMaxBytes)
        assertEquals(1L * 1024L * 1024L, standard.merchantReplyTemplateMaxBytes)
        assertEquals(32L * 1024L * 1024L, standard.safPendingActionMaxBytes)

        assertEquals(standard.scriptRevisionMaxRevisionsPerScript, highEnd.scriptRevisionMaxRevisionsPerScript)
        assertEquals(standard.scriptRevisionMaxBytes, highEnd.scriptRevisionMaxBytes)
        assertEquals(standard.merchantReplyTemplateMaxBytes, highEnd.merchantReplyTemplateMaxBytes)
        assertEquals(standard.safPendingActionMaxBytes, highEnd.safPendingActionMaxBytes)
    }

    @Test
    fun `soundStudioMaxDurationSec caps CONSTRAINED tier at 60s and preserves 300s for STANDARD and HIGH_END`() {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val highEnd = DeviceTierDefaults.forTier(DeviceTier.HIGH_END)

        assertEquals(60.0f, constrained.soundStudioMaxDurationSec, 0.001f)
        assertEquals(300.0f, standard.soundStudioMaxDurationSec, 0.001f)
        assertEquals(300.0f, highEnd.soundStudioMaxDurationSec, 0.001f)
        assertEquals(DeviceTierDefaults.CONSTRAINED_SOUND_STUDIO_MAX_DURATION_SEC, constrained.soundStudioMaxDurationSec, 0.001f)
        assertEquals(DeviceTierDefaults.DEFAULT_SOUND_STUDIO_MAX_DURATION_SEC, standard.soundStudioMaxDurationSec, 0.001f)
        assertEquals(DeviceTierDefaults.DEFAULT_SOUND_STUDIO_MAX_DURATION_SEC, highEnd.soundStudioMaxDurationSec, 0.001f)
    }
}
