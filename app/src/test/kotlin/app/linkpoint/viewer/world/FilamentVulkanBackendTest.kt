package app.linkpoint.viewer.world

import com.google.android.filament.filamat.MaterialBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests covering Filament Vulkan backend capability probing, driver denylist filtering,
 * user preference overrides (`Auto`, `Vulkan`, `OpenGL ES`), native Vulkan -> OpenGL ES fallback,
 * `WorldStats.engineLabel` reporting, and `MobileMaterialCompiler` disk cache key isolation
 * between `TargetApi.VULKAN` and `TargetApi.OPENGL`.
 */
class FilamentVulkanBackendTest {

    private fun vkVersion(major: Int, minor: Int, patch: Int = 0): Int = (major shl 22) or (minor shl 12) or patch

    private fun vulkanCapability(
        major: Int,
        minor: Int,
        patch: Int = 0,
        hardwareLevel: Int = 1,
        sdkInt: Int = 33,
        gpuRenderer: String = "Adreno (TM) 740",
        deviceModel: String = "Pixel 8",
        board: String = "shiba",
    ): VulkanCapabilityInfo = VulkanCapabilityInfo(
        supported = major > 0,
        versionRaw = if (major > 0) vkVersion(major, minor, patch) else 0,
        major = major,
        minor = minor,
        patch = patch,
        hardwareLevel = hardwareLevel,
        sdkInt = sdkInt,
        gpuRenderer = gpuRenderer,
        deviceModel = deviceModel,
        board = board,
    )

    private fun sampleMatSource(name: String): String = """
        material {
            name : $name,
            shadingModel : unlit,
            blending : opaque,
        }
        fragment {
            void material(inout MaterialInputs material) {
                prepareMaterial(material);
                material.baseColor = vec4(1.0);
            }
        }
    """.trimIndent()

    @Test
    fun `decodeVulkanVersion unpacks VK_MAKE_VERSION major minor patch accurately`() {
        assertEquals(Triple(1, 0, 0), RenderBackendProbe.decodeVulkanVersion(vkVersion(1, 0, 0)))
        assertEquals(Triple(1, 1, 0), RenderBackendProbe.decodeVulkanVersion(RenderBackendProbe.VULKAN_1_1_VERSION))
        assertEquals(Triple(1, 3, 250), RenderBackendProbe.decodeVulkanVersion(vkVersion(1, 3, 250)))
        assertEquals(Triple(0, 0, 0), RenderBackendProbe.decodeVulkanVersion(0))
        assertEquals(Triple(0, 0, 0), RenderBackendProbe.decodeVulkanVersion(-1))
    }

    @Test
    fun `evaluatePreFlight selects Vulkan in Auto mode on verified Vulkan 1_1+ Android 11+ devices`() {
        val vk11 = vulkanCapability(major = 1, minor = 1, hardwareLevel = 0, sdkInt = 30)
        val status11 = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vk11,
        )
        assertEquals(RenderEngineBackend.FILAMENT, status11.activeBackend)
        assertEquals(FilamentBackendApi.VULKAN, status11.activeFilamentApi)
        assertEquals("Filament (Vulkan)", status11.activeGraphicsApiLabel)
        assertFalse(status11.fallbackOccurred)
        assertNull(status11.fallbackReason)
        assertTrue(status11.detectedGpuLabel.contains("Vulkan 1.1.0"))

        val vk13 = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 35)
        val status13 = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vk13,
        )
        assertEquals(FilamentBackendApi.VULKAN, status13.activeFilamentApi)
        assertFalse(status13.fallbackOccurred)
    }

    @Test
    fun `evaluatePreFlight stays on OpenGL ES in Auto mode for Vulkan 1_0, Android 10 or older, and missing hardware level`() {
        // Vulkan 1.0 device -> OpenGL ES
        val vk10 = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vulkanCapability(major = 1, minor = 0, hardwareLevel = 1, sdkInt = 33),
        )
        assertEquals(RenderEngineBackend.FILAMENT, vk10.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, vk10.activeFilamentApi)
        assertEquals("Filament (OpenGL ES)", vk10.activeGraphicsApiLabel)
        assertFalse(vk10.fallbackOccurred)
        assertNull(vk10.fallbackReason)

        // Vulkan 1.1 on Android 10 (API 29 < API 30) -> OpenGL ES in Auto mode
        val api29 = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vulkanCapability(major = 1, minor = 1, hardwareLevel = 1, sdkInt = 29),
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, api29.activeFilamentApi)
        assertFalse(api29.fallbackOccurred)

        // Vulkan 1.1 without verified hardware level -> OpenGL ES
        val noLevel = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vulkanCapability(major = 1, minor = 1, hardwareLevel = -1, sdkInt = 33),
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, noLevel.activeFilamentApi)
        assertFalse(noLevel.fallbackOccurred)
    }

    @Test
    fun `evaluatePreFlight blocks denylisted Vulkan drivers in Auto mode`() {
        val denylistedConfigs = listOf(
            vulkanCapability(major = 1, minor = 1, gpuRenderer = "Mali-G71 MP20"),
            vulkanCapability(major = 1, minor = 1, gpuRenderer = "Mali-G72"),
            vulkanCapability(major = 1, minor = 1, gpuRenderer = "PowerVR Rogue GE8320"),
            vulkanCapability(major = 1, minor = 1, gpuRenderer = "Adreno (TM) 530"),
            vulkanCapability(major = 1, minor = 3, gpuRenderer = "SwiftShader Device (Subzero)"),
            vulkanCapability(major = 1, minor = 3, gpuRenderer = "", deviceModel = "sdk_gphone64_x86_64", board = "goldfish_x86_64"),
        )
        for (cap in denylistedConfigs) {
            assertTrue("Expected denylisted: $cap", RenderBackendProbe.isVulkanDriverDenylisted(cap))
            val status = RenderBackendProbe.evaluatePreFlight(
                requested = RenderEngineBackend.FILAMENT,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.AUTO,
                vulkanCapability = cap,
            )
            assertEquals("Denylisted driver must select OpenGL ES in Auto mode: $cap", FilamentBackendApi.OPENGL_ES, status.activeFilamentApi)
            assertFalse(status.fallbackOccurred)
        }
    }

    @Test
    fun `evaluatePreFlight honors forced OpenGL ES override and handles explicit Vulkan on unsupported hardware`() {
        val vk13 = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 35)
        val forcedGles = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            vulkanCapability = vk13,
        )
        assertEquals(RenderEngineBackend.FILAMENT, forcedGles.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, forcedGles.activeFilamentApi)
        assertEquals("Filament (OpenGL ES)", forcedGles.activeGraphicsApiLabel)
        assertFalse(forcedGles.fallbackOccurred)
        assertNull(forcedGles.fallbackReason)

        // Explicit Vulkan preference on Vulkan 1.0 device falls back cleanly with VulkanUnsupported
        val forcedVkOn10 = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            vulkanCapability = vulkanCapability(major = 1, minor = 0, hardwareLevel = 0, sdkInt = 33),
        )
        assertEquals(RenderEngineBackend.FILAMENT, forcedVkOn10.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, forcedVkOn10.activeFilamentApi)
        assertTrue(forcedVkOn10.fallbackOccurred)
        assertEquals(RenderFallbackReason.VulkanUnsupported(1, 0), forcedVkOn10.fallbackReason)
    }

    @Test
    fun `createFilamentEngineWithFallback initializes Vulkan and falls back cleanly to OpenGL ES on native init error`() {
        val attempts = mutableListOf<FilamentBackendApi>()
        val okVulkan = createFilamentEngineWithFallback(
            requestedApi = FilamentBackendApi.VULKAN,
            createEngine = { api ->
                attempts += api
                "engine-${api.name}"
            },
        )
        assertEquals("engine-VULKAN", okVulkan.engine)
        assertEquals(FilamentBackendApi.VULKAN, okVulkan.activeApi)
        assertEquals("Filament (Vulkan)", okVulkan.activeApi.engineLabel)
        assertNull(okVulkan.fallbackReason)
        assertEquals(listOf(FilamentBackendApi.VULKAN), attempts)

        attempts.clear()
        var loggedError: Throwable? = null
        val fallback = createFilamentEngineWithFallback(
            requestedApi = FilamentBackendApi.VULKAN,
            createEngine = { api ->
                attempts += api
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER")
                }
                "engine-OPENGL_ES"
            },
            onVulkanInitFailed = { loggedError = it },
        )
        assertEquals("engine-OPENGL_ES", fallback.engine)
        assertEquals(FilamentBackendApi.OPENGL_ES, fallback.activeApi)
        assertEquals("Filament (OpenGL ES)", fallback.activeApi.engineLabel)
        assertEquals(RenderFallbackReason.VulkanInitFailed("VK_ERROR_INCOMPATIBLE_DRIVER"), fallback.fallbackReason)
        assertEquals(listOf(FilamentBackendApi.VULKAN, FilamentBackendApi.OPENGL_ES), attempts)
        assertNotNull(loggedError)
    }

    @Test
    fun `MobileMaterialCompiler isolates filamat_cache keys and files between TargetApi VULKAN and OPENGL`() {
        val cacheDir = Files.createTempDirectory("filamat_vulkan_cache_isolation").toFile()
        try {
            val matSrc = sampleMatSource("prim_lit")
            val openglCacheName = MobileMaterialCompiler.cacheFileName("prim_lit", MaterialBuilder.TargetApi.OPENGL.name, matSrc)
            val vulkanCacheName = MobileMaterialCompiler.cacheFileName("prim_lit", MaterialBuilder.TargetApi.VULKAN.name, matSrc)
            assertNotEquals("Cache filenames must differ between OPENGL and VULKAN", openglCacheName, vulkanCacheName)
            assertTrue("OpenGL cache filename should include opengl tag: $openglCacheName", openglCacheName.contains("_opengl_"))
            assertTrue("Vulkan cache filename should include vulkan tag: $vulkanCacheName", vulkanCacheName.contains("_vulkan_"))

            val openglBytes = ByteArray(80) { 0x11 }
            val vulkanBytes = ByteArray(96) { 0x22 }
            val openglCompiles = AtomicInteger(0)
            val vulkanCompiles = AtomicInteger(0)

            // 1. Cold compile for OpenGL ES
            val coldGl = MobileMaterialCompiler.prepareMaterialPayloadWithProvider(
                name = "prim_lit",
                targetApiName = MaterialBuilder.TargetApi.OPENGL.name,
                cacheDir = cacheDir,
                readAssetBytes = { null },
                readAssetText = { matSrc },
                compileSource = {
                    openglCompiles.incrementAndGet()
                    openglBytes
                },
            )
            assertEquals(MobileMaterialCompiler.SOURCE_MOBILE_COMPILED, coldGl.source)
            assertEquals(MaterialBuilder.TargetApi.OPENGL.name, coldGl.targetApiName)
            assertArrayEquals(openglBytes, coldGl.bytes)

            // 2. Cold compile for Vulkan — must NOT delete the OpenGL ES cache file
            val coldVk = MobileMaterialCompiler.prepareMaterialPayloadWithProvider(
                name = "prim_lit",
                targetApiName = MaterialBuilder.TargetApi.VULKAN.name,
                cacheDir = cacheDir,
                readAssetBytes = { null },
                readAssetText = { matSrc },
                compileSource = {
                    vulkanCompiles.incrementAndGet()
                    vulkanBytes
                },
            )
            assertEquals(MobileMaterialCompiler.SOURCE_MOBILE_COMPILED, coldVk.source)
            assertEquals(MaterialBuilder.TargetApi.VULKAN.name, coldVk.targetApiName)
            assertArrayEquals(vulkanBytes, coldVk.bytes)
            assertNotEquals(coldGl.cacheFilePath, coldVk.cacheFilePath)
            assertTrue("OpenGL cache file must still exist after Vulkan compile", File(coldGl.cacheFilePath!!).isFile)
            assertTrue("Vulkan cache file must exist on disk", File(coldVk.cacheFilePath!!).isFile)

            // 3. Warm lookup for both APIs hits their respective isolated cache files with zero recompiles
            val warmGl = MobileMaterialCompiler.prepareMaterialPayloadWithProvider(
                name = "prim_lit",
                targetApiName = MaterialBuilder.TargetApi.OPENGL.name,
                cacheDir = cacheDir,
                readAssetBytes = { null },
                readAssetText = { matSrc },
                compileSource = { error("OpenGL cache should have hit") },
            )
            val warmVk = MobileMaterialCompiler.prepareMaterialPayloadWithProvider(
                name = "prim_lit",
                targetApiName = MaterialBuilder.TargetApi.VULKAN.name,
                cacheDir = cacheDir,
                readAssetBytes = { null },
                readAssetText = { matSrc },
                compileSource = { error("Vulkan cache should have hit") },
            )
            assertEquals(MobileMaterialCompiler.SOURCE_MOBILE_CACHE, warmGl.source)
            assertArrayEquals(openglBytes, warmGl.bytes)
            assertEquals(MobileMaterialCompiler.SOURCE_MOBILE_CACHE, warmVk.source)
            assertArrayEquals(vulkanBytes, warmVk.bytes)
            assertEquals(1, openglCompiles.get())
            assertEquals(1, vulkanCompiles.get())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `FilamentGraphicsApi key lookup defaults to AUTO and resolves all entries`() {
        assertEquals(FilamentGraphicsApi.AUTO, FilamentGraphicsApi.byKey(null))
        assertEquals(FilamentGraphicsApi.AUTO, FilamentGraphicsApi.byKey("unknown"))
        assertEquals(FilamentGraphicsApi.AUTO, FilamentGraphicsApi.byKey("auto"))
        assertEquals(FilamentGraphicsApi.VULKAN, FilamentGraphicsApi.byKey("vulkan"))
        assertEquals(FilamentGraphicsApi.OPENGL_ES, FilamentGraphicsApi.byKey("opengl_es"))
    }
}
