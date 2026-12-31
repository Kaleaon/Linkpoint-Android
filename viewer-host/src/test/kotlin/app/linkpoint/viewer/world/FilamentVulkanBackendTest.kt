package app.linkpoint.viewer.world

import android.content.SharedPreferences
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentAsynchronousMode
import app.linkpoint.core.scene.FilamentEngineArenaBudget
import app.linkpoint.core.scene.FilamentEngineAsyncTuning
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.KEY_VULKAN_AUTO_FALLBACK_APP_VERSION
import app.linkpoint.viewer.data.KEY_VULKAN_AUTO_FALLBACK_DETAIL
import app.linkpoint.viewer.data.KEY_VULKAN_AUTO_FALLBACK_REASON
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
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

    @Before
    fun setUp() {
        RenderBackendProbe.resetGpuRendererCacheForTests()
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
                if (value == null) {
                    removals += key
                } else {
                    removals -= key
                    staged[key] = value
                }
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (values == null) {
                    removals += key
                } else {
                    removals -= key
                    staged[key] = values.toSet()
                }
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }

            override fun remove(key: String): SharedPreferences.Editor = apply {
                staged.remove(key)
                removals += key
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                staged.clear()
                removals.clear()
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                for (k in removals) data.remove(k)
                data.putAll(staged)
            }
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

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
            val openglCacheName = MobileMaterialCompiler.cacheFileName("prim_lit", MaterialTargetApi.OPENGL.name, matSrc)
            val vulkanCacheName = MobileMaterialCompiler.cacheFileName("prim_lit", MaterialTargetApi.VULKAN.name, matSrc)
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
                targetApiName = MaterialTargetApi.OPENGL.name,
                cacheDir = cacheDir,
                readAssetBytes = { null },
                readAssetText = { matSrc },
                compileSource = {
                    openglCompiles.incrementAndGet()
                    openglBytes
                },
            )
            assertEquals(MobileMaterialCompiler.SOURCE_MOBILE_COMPILED, coldGl.source)
            assertEquals(MaterialTargetApi.OPENGL.name, coldGl.targetApiName)
            assertArrayEquals(openglBytes, coldGl.bytes)

            // 2. Cold compile for Vulkan — must NOT delete the OpenGL ES cache file
            val coldVk = MobileMaterialCompiler.prepareMaterialPayloadWithProvider(
                name = "prim_lit",
                targetApiName = MaterialTargetApi.VULKAN.name,
                cacheDir = cacheDir,
                readAssetBytes = { null },
                readAssetText = { matSrc },
                compileSource = {
                    vulkanCompiles.incrementAndGet()
                    vulkanBytes
                },
            )
            assertEquals(MobileMaterialCompiler.SOURCE_MOBILE_COMPILED, coldVk.source)
            assertEquals(MaterialTargetApi.VULKAN.name, coldVk.targetApiName)
            assertArrayEquals(vulkanBytes, coldVk.bytes)
            assertNotEquals(coldGl.cacheFilePath, coldVk.cacheFilePath)
            assertTrue("OpenGL cache file must still exist after Vulkan compile", File(coldGl.cacheFilePath!!).isFile)
            assertTrue("Vulkan cache file must exist on disk", File(coldVk.cacheFilePath!!).isFile)

            // 3. Warm lookup for both APIs hits their respective isolated cache files with zero recompiles
            val warmGl = MobileMaterialCompiler.prepareMaterialPayloadWithProvider(
                name = "prim_lit",
                targetApiName = MaterialTargetApi.OPENGL.name,
                cacheDir = cacheDir,
                readAssetBytes = { null },
                readAssetText = { matSrc },
                compileSource = { error("OpenGL cache should have hit") },
            )
            val warmVk = MobileMaterialCompiler.prepareMaterialPayloadWithProvider(
                name = "prim_lit",
                targetApiName = MaterialTargetApi.VULKAN.name,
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

    @Test
    fun `resolveGpuRenderer caches probed renderer in memory and Prefs across subsequent calls`() {
        val prefs = Prefs(InMemorySharedPreferences())
        val probeCalls = AtomicInteger(0)
        val fingerprint = "vendor/budget_phone/12/SP1A.210812.016:user/release-keys"

        // 1. Cold miss invokes probe and persists to Prefs
        val cold = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprint,
            allowEglProbe = true,
            eglProbe = {
                probeCalls.incrementAndGet()
                "  PowerVR Rogue GE8320  "
            },
        )
        assertEquals("PowerVR Rogue GE8320", cold)
        assertEquals(1, probeCalls.get())
        assertEquals("PowerVR Rogue GE8320", prefs.cachedGpuRenderer)
        assertEquals(fingerprint, prefs.cachedGpuRendererFingerprint)

        // 2. Warm in-memory cache hit does not invoke probe
        val memHit = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprint,
            allowEglProbe = true,
            eglProbe = { error("In-memory cache should have hit") },
        )
        assertEquals("PowerVR Rogue GE8320", memHit)
        assertEquals(1, probeCalls.get())

        // 3. After clearing in-memory cache, Prefs cache hit avoids re-probing EGL
        RenderBackendProbe.resetGpuRendererCacheForTests()
        val prefsHit = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprint,
            allowEglProbe = true,
            eglProbe = { error("Prefs cache should have hit") },
        )
        assertEquals("PowerVR Rogue GE8320", prefsHit)
        assertEquals(1, probeCalls.get())
    }

    @Test
    fun `resolveGpuRenderer invalidates cached renderer when Build fingerprint changes`() {
        val prefs = Prefs(InMemorySharedPreferences())
        prefs.cachedGpuRenderer = "PowerVR Rogue GE8320"
        prefs.cachedGpuRendererFingerprint = "vendor/device/build-v1"
        val probeCalls = AtomicInteger(0)

        val updated = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = "vendor/device/build-v2",
            allowEglProbe = true,
            eglProbe = {
                probeCalls.incrementAndGet()
                "Adreno (TM) 740"
            },
        )
        assertEquals("Adreno (TM) 740", updated)
        assertEquals(1, probeCalls.get())
        assertEquals("Adreno (TM) 740", prefs.cachedGpuRenderer)
        assertEquals("vendor/device/build-v2", prefs.cachedGpuRendererFingerprint)
    }

    @Test
    fun `resolveGpuRenderer falls back to empty string on failed or blank probe without poisoning cache`() {
        val prefs = Prefs(InMemorySharedPreferences())
        val fingerprint = "vendor/device/build-v1"

        val threw = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprint,
            allowEglProbe = true,
            eglProbe = { throw IllegalStateException("EGL_NOT_INITIALIZED") },
        )
        assertEquals("", threw)
        assertEquals("", prefs.cachedGpuRenderer)
        assertEquals("", prefs.cachedGpuRendererFingerprint)

        val blank = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprint,
            allowEglProbe = true,
            eglProbe = { "   " },
        )
        assertEquals("", blank)
        assertEquals("", prefs.cachedGpuRenderer)

        val recovered = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprint,
            allowEglProbe = true,
            eglProbe = { "Mali-G71 MP20" },
        )
        assertEquals("Mali-G71 MP20", recovered)
        assertEquals("Mali-G71 MP20", prefs.cachedGpuRenderer)
        assertEquals(fingerprint, prefs.cachedGpuRendererFingerprint)
    }

    @Test
    fun `resolveGpuRenderer respects allowEglProbe false on cold start while serving cached metadata`() {
        val prefs = Prefs(InMemorySharedPreferences())
        val fingerprint = "vendor/device/build-v1"

        val coldNonBlocking = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprint,
            allowEglProbe = false,
            eglProbe = { error("Must not probe EGL when allowEglProbe is false") },
        )
        assertEquals("", coldNonBlocking)

        prefs.cachedGpuRenderer = "Mali-G72"
        prefs.cachedGpuRendererFingerprint = fingerprint
        val warmNonBlocking = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprint,
            allowEglProbe = false,
            eglProbe = { error("Must not probe EGL when cached value is available") },
        )
        assertEquals("Mali-G72", warmNonBlocking)
    }

    @Test
    fun `resolveGpuRenderer persists and restores GL_MAX_TEXTURE_SIZE across launches keyed by fingerprint`() {
        val prefs = Prefs(InMemorySharedPreferences())
        val fingerprintV1 = "vendor/device/14/build-v1:user/release-keys"
        val fingerprintV2 = "vendor/device/15/build-v2:user/release-keys"
        val maxTexProbeCalls = AtomicInteger(0)

        // 1. Cold launch probes renderer and GL_MAX_TEXTURE_SIZE and persists both
        val coldRenderer = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprintV1,
            allowEglProbe = true,
            eglProbe = { "Adreno (TM) 740" },
            maxTextureSizeProbe = {
                maxTexProbeCalls.incrementAndGet()
                16384
            },
        )
        assertEquals("Adreno (TM) 740", coldRenderer)
        assertEquals(16384, prefs.cachedGpuMaxTextureSize)
        assertEquals(16384, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))
        assertEquals(1, maxTexProbeCalls.get())

        // 2. Repeat launch (fresh in-memory cache) restores GL_MAX_TEXTURE_SIZE with allowEglProbe = false
        RenderBackendProbe.resetGpuRendererCacheForTests()
        assertEquals(0, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

        val repeatRenderer = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprintV1,
            allowEglProbe = false,
            eglProbe = { error("Must not probe EGL on repeat launch") },
            maxTextureSizeProbe = { error("Must not probe GL_MAX_TEXTURE_SIZE on repeat launch") },
        )
        assertEquals("Adreno (TM) 740", repeatRenderer)
        assertEquals(16384, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

        // 3. Upgraded install (renderer + fingerprint persisted, maxTextureSize missing = 0):
        //    cold main-thread read (allowEglProbe = false) must NOT probe EGL;
        //    renderer-thread read (allowEglProbe = true) triggers a one-shot probe and persists it.
        RenderBackendProbe.resetGpuRendererCacheForTests()
        prefs.cachedGpuMaxTextureSize = 0
        val upgradedProbeCalls = AtomicInteger(0)

        val upgradedCold = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprintV1,
            allowEglProbe = false,
            eglProbe = { error("Must not probe EGL when allowEglProbe is false") },
            maxTextureSizeProbe = { error("Must not probe GL_MAX_TEXTURE_SIZE when allowEglProbe is false") },
        )
        assertEquals("Adreno (TM) 740", upgradedCold)
        assertEquals(0, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

        val upgradedOneShot = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprintV1,
            allowEglProbe = true,
            eglProbe = { error("Renderer was already cached") },
            maxTextureSizeProbe = {
                upgradedProbeCalls.incrementAndGet()
                8192
            },
        )
        assertEquals("Adreno (TM) 740", upgradedOneShot)
        assertEquals(1, upgradedProbeCalls.get())
        assertEquals(8192, prefs.cachedGpuMaxTextureSize)
        assertEquals(8192, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

        // 4. Fingerprint change invalidates stale GL_MAX_TEXTURE_SIZE
        RenderBackendProbe.resetGpuRendererCacheForTests()
        val mismatchedCold = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprintV2,
            allowEglProbe = false,
            eglProbe = { error("Must not probe EGL when allowEglProbe is false") },
        )
        assertEquals("", mismatchedCold)
        assertEquals(0, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))

        val refreshed = RenderBackendProbe.resolveGpuRenderer(
            prefs = prefs,
            buildFingerprint = fingerprintV2,
            allowEglProbe = true,
            eglProbe = { "Adreno (TM) 750" },
            maxTextureSizeProbe = { 16384 },
        )
        assertEquals("Adreno (TM) 750", refreshed)
        assertEquals(16384, prefs.cachedGpuMaxTextureSize)
        assertEquals(16384, RenderBackendProbe.probeGpuMaxTextureSize(allowEglProbe = false))
    }

    @Test
    fun `resolveGpuRenderer populates denylist selection in evaluatePreFlight and excludes keys from backup`() {
        assertTrue(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_CACHED_GPU_RENDERER))
        assertTrue(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_CACHED_GPU_RENDERER_FINGERPRINT))
        assertTrue(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_CACHED_GPU_MAX_TEXTURE_SIZE))
        assertNull(PrefsKeyRegistry.resolve(Prefs.KEY_CACHED_GPU_RENDERER))
        assertNull(PrefsKeyRegistry.resolve(Prefs.KEY_CACHED_GPU_RENDERER_FINGERPRINT))
        assertNull(PrefsKeyRegistry.resolve(Prefs.KEY_CACHED_GPU_MAX_TEXTURE_SIZE))

        val denylistedPrefs = Prefs(InMemorySharedPreferences())
        val denylistedRenderer = RenderBackendProbe.resolveGpuRenderer(
            prefs = denylistedPrefs,
            buildFingerprint = "budget/phone/v1",
            allowEglProbe = true,
            eglProbe = { "PowerVR Rogue GE8320" },
        )
        val denylistedCap = vulkanCapability(
            major = 1,
            minor = 1,
            hardwareLevel = 0,
            sdkInt = 31,
            gpuRenderer = denylistedRenderer,
            deviceModel = "BudgetPhone",
            board = "mt6765",
        )
        val autoDenylisted = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = denylistedCap,
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, autoDenylisted.activeFilamentApi)
        assertFalse(autoDenylisted.fallbackOccurred)

        val forcedVulkan = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            vulkanCapability = denylistedCap,
        )
        assertEquals(FilamentBackendApi.VULKAN, forcedVulkan.activeFilamentApi)

        RenderBackendProbe.resetGpuRendererCacheForTests()
        val flagshipPrefs = Prefs(InMemorySharedPreferences())
        val flagshipRenderer = RenderBackendProbe.resolveGpuRenderer(
            prefs = flagshipPrefs,
            buildFingerprint = "flagship/phone/v1",
            allowEglProbe = true,
            eglProbe = { "Adreno (TM) 740" },
        )
        val flagshipCap = vulkanCapability(
            major = 1,
            minor = 3,
            hardwareLevel = 1,
            sdkInt = 34,
            gpuRenderer = flagshipRenderer,
            deviceModel = "Pixel 8",
            board = "shiba",
        )
        val autoFlagship = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = flagshipCap,
        )
        assertEquals(FilamentBackendApi.VULKAN, autoFlagship.activeFilamentApi)
    }

    @Test
    fun `localProbeCapturePass cubemap usage includes GEN_MIPMAPPABLE for Vulkan generateMipmaps`() {
        val usage = LocalProbeCapturePass.CUBEMAP_USAGE
        assertTrue(
            "LocalProbeCapturePass cubemap must include COLOR_ATTACHMENT",
            (usage and Texture.Usage.COLOR_ATTACHMENT) != 0,
        )
        assertTrue(
            "LocalProbeCapturePass cubemap must include SAMPLEABLE",
            (usage and Texture.Usage.SAMPLEABLE) != 0,
        )
        assertTrue(
            "LocalProbeCapturePass cubemap must include GEN_MIPMAPPABLE for Vulkan generateMipmaps()",
            (usage and Texture.Usage.GEN_MIPMAPPABLE) != 0,
        )
    }

    @Test
    fun `mobileMaterialCompiler filamentVersion matches pinned Filament 1_82_0 runtime`() {
        assertEquals("1.82.0", MobileMaterialCompiler.FILAMENT_VERSION)
    }

    @Test
    fun `FilamentEngineConfigFactory maps FilamentEngineArenaBudget to Engine Config accurately`() {
        val defaultProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 8L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
        )
        val baseline = Engine.Config()

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (workload in FilamentEngineWorkload.entries) {
                val budget = FilamentEngineConfigFactory.resolveArenaBudget(tier, defaultProfile, workload)
                val cfg = FilamentEngineConfigFactory.createEngineConfig(budget)
                assertEquals(baseline.resourceAllocatorCacheSizeMB, cfg.resourceAllocatorCacheSizeMB)
                assertEquals(baseline.driverHandleArenaSizeMB, cfg.driverHandleArenaSizeMB)
                assertEquals(baseline.commandBufferSizeMB, cfg.commandBufferSizeMB)
                assertEquals(baseline.perRenderPassArenaSizeMB, cfg.perRenderPassArenaSizeMB)
                assertEquals(baseline.perFrameCommandsSizeMB, cfg.perFrameCommandsSizeMB)
                assertEquals(baseline.minCommandBufferSizeMB, cfg.minCommandBufferSizeMB)
            }
        }

        val constrainedProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 256L * 1024L * 1024L,
            totalDeviceRamBytes = 2L * 1024L * 1024L * 1024L,
            isLowRamDevice = true,
        )
        val worldCfg = FilamentEngineConfigFactory.createEngineConfig(
            FilamentEngineConfigFactory.resolveArenaBudget(
                deviceTier = DeviceTier.CONSTRAINED,
                memoryBudgetProfile = constrainedProfile,
                workload = FilamentEngineWorkload.WORLD,
            ),
        )
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD.resourceAllocatorCacheSizeMB, worldCfg.resourceAllocatorCacheSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD.driverHandleArenaSizeMB, worldCfg.driverHandleArenaSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD.commandBufferSizeMB, worldCfg.commandBufferSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD.perRenderPassArenaSizeMB, worldCfg.perRenderPassArenaSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD.perFrameCommandsSizeMB, worldCfg.perFrameCommandsSizeMB)
        assertTrue(worldCfg.commandBufferSizeMB >= worldCfg.minCommandBufferSizeMB)

        val planetCfg = FilamentEngineConfigFactory.createEngineConfig(
            FilamentEngineConfigFactory.resolveArenaBudget(
                deviceTier = DeviceTier.CONSTRAINED,
                memoryBudgetProfile = constrainedProfile,
                workload = FilamentEngineWorkload.PLANET,
            ),
        )
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_PLANET.resourceAllocatorCacheSizeMB, planetCfg.resourceAllocatorCacheSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_PLANET.driverHandleArenaSizeMB, planetCfg.driverHandleArenaSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_PLANET.commandBufferSizeMB, planetCfg.commandBufferSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_PLANET.perRenderPassArenaSizeMB, planetCfg.perRenderPassArenaSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_PLANET.perFrameCommandsSizeMB, planetCfg.perFrameCommandsSizeMB)
        assertTrue(planetCfg.resourceAllocatorCacheSizeMB < worldCfg.resourceAllocatorCacheSizeMB)
        assertTrue(planetCfg.commandBufferSizeMB >= planetCfg.minCommandBufferSizeMB)
    }

    @Test
    fun `FilamentEngineConfigFactory falls back to default Engine create if custom config or builder throws`() {
        val constrainedProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 256L * 1024L * 1024L,
            totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
        )

        // 1. Custom Engine.Config construction throws -> falls back to default Engine.create on same API.
        var configFallbackError: Throwable? = null
        val defaultAttempts = mutableListOf<FilamentBackendApi>()
        val configErrorResult = FilamentEngineConfigFactory.createConfiguredEngineWithFallbackInternal(
            requestedApi = FilamentBackendApi.VULKAN,
            deviceTier = DeviceTier.CONSTRAINED,
            memoryBudgetProfile = constrainedProfile,
            workload = FilamentEngineWorkload.WORLD,
            buildConfig = { throw IllegalStateException("Engine.Config unavailable") },
            buildConfiguredEngine = { _, _ -> error("Should not call builder when buildConfig throws") },
            createDefaultEngine = { api ->
                defaultAttempts += api
                "default-${api.name}"
            },
            onConfigFallback = { configFallbackError = it },
        )
        assertEquals("default-VULKAN", configErrorResult.engine)
        assertEquals(FilamentBackendApi.VULKAN, configErrorResult.activeApi)
        assertNull(configErrorResult.fallbackReason)
        assertEquals(listOf(FilamentBackendApi.VULKAN), defaultAttempts)
        assertNotNull(configFallbackError)

        // 2. Engine.Builder.build() throws on Vulkan and default Vulkan also throws -> falls back to configured OpenGL ES with VulkanInitFailed.
        val configuredApis = mutableListOf<Pair<FilamentBackendApi, Long>>()
        defaultAttempts.clear()
        var vulkanError: Throwable? = null
        val vulkanFallback = FilamentEngineConfigFactory.createConfiguredEngineWithFallbackInternal(
            requestedApi = FilamentBackendApi.VULKAN,
            deviceTier = DeviceTier.CONSTRAINED,
            memoryBudgetProfile = constrainedProfile,
            workload = FilamentEngineWorkload.PLANET,
            buildConfiguredEngine = { api, cfg ->
                configuredApis += api to cfg.resourceAllocatorCacheSizeMB
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("VK_ERROR_INITIALIZATION_FAILED")
                }
                "configured-${api.name}-${cfg.resourceAllocatorCacheSizeMB}"
            },
            createDefaultEngine = { api ->
                defaultAttempts += api
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER")
                }
                "default-${api.name}"
            },
            onVulkanInitFailed = { vulkanError = it },
        )
        assertEquals(
            "configured-OPENGL_ES-${FilamentEngineArenaBudget.CONSTRAINED_PLANET.resourceAllocatorCacheSizeMB}",
            vulkanFallback.engine,
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, vulkanFallback.activeApi)
        assertEquals(
            RenderFallbackReason.VulkanInitFailed("VK_ERROR_INCOMPATIBLE_DRIVER"),
            vulkanFallback.fallbackReason,
        )
        assertEquals(
            listOf(
                FilamentBackendApi.VULKAN to FilamentEngineArenaBudget.CONSTRAINED_PLANET.resourceAllocatorCacheSizeMB,
                FilamentBackendApi.OPENGL_ES to FilamentEngineArenaBudget.CONSTRAINED_PLANET.resourceAllocatorCacheSizeMB,
            ),
            configuredApis,
        )
        assertEquals(listOf(FilamentBackendApi.VULKAN), defaultAttempts)
        assertNotNull(vulkanError)

        // 3. Backend enum mapping covers both APIs.
        assertEquals(Engine.Backend.VULKAN, FilamentEngineConfigFactory.toFilamentBackend(FilamentBackendApi.VULKAN))
        assertEquals(Engine.Backend.OPENGL, FilamentEngineConfigFactory.toFilamentBackend(FilamentBackendApi.OPENGL_ES))
    }

    @Test
    fun `vulkan below 1_2 auto disables PBR while 1_2 plus and non vulkan devices honor user preference`() {
        assertEquals(Triple(1, 2, 0), RenderBackendProbe.decodeVulkanVersion(RenderBackendProbe.VULKAN_1_2_VERSION))

        val vk10 = vulkanCapability(major = 1, minor = 0, patch = 0)
        val vk112SamsungA53 = vulkanCapability(
            major = 1,
            minor = 1,
            patch = 2,
            gpuRenderer = "Mali-G68",
            deviceModel = "SM-A536B",
            board = "s5e8825",
        )
        val vk12 = vulkanCapability(major = 1, minor = 2, patch = 0)
        val vk13 = vulkanCapability(major = 1, minor = 3, patch = 250)
        val noVulkan = VulkanCapabilityInfo(supported = false, major = 0, minor = 0, patch = 0)

        assertFalse(vk10.isVulkan12OrHigher)
        assertTrue(vk10.isVulkanBelow12)
        assertTrue(RenderBackendProbe.isPbrAutoDisabledForVulkan(vk10))
        assertFalse(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = true, vulkanCapability = vk10))

        assertFalse(vk112SamsungA53.isVulkan12OrHigher)
        assertTrue(vk112SamsungA53.isVulkanBelow12)
        assertEquals("Vulkan 1.1.2", vk112SamsungA53.versionLabel)
        assertTrue(RenderBackendProbe.isPbrAutoDisabledForVulkan(vk112SamsungA53))
        assertFalse(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = true, vulkanCapability = vk112SamsungA53))
        assertFalse(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = false, vulkanCapability = vk112SamsungA53))

        assertTrue(vk12.isVulkan12OrHigher)
        assertFalse(vk12.isVulkanBelow12)
        assertFalse(RenderBackendProbe.isPbrAutoDisabledForVulkan(vk12))
        assertTrue(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = true, vulkanCapability = vk12))
        assertFalse(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = false, vulkanCapability = vk12))

        assertTrue(vk13.isVulkan12OrHigher)
        assertFalse(vk13.isVulkanBelow12)
        assertTrue(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = true, vulkanCapability = vk13))
        assertFalse(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = false, vulkanCapability = vk13))

        // Devices without Vulkan run on OpenGL ES and must not trigger the Vulkan < 1.2 auto-disable.
        assertFalse(noVulkan.isVulkan12OrHigher)
        assertFalse(noVulkan.isVulkanBelow12)
        assertFalse(RenderBackendProbe.isPbrAutoDisabledForVulkan(noVulkan))
        assertTrue(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = true, vulkanCapability = noVulkan))
        assertFalse(RenderBackendProbe.resolveEffectivePbrEnabled(userEnabled = false, vulkanCapability = noVulkan))

        val statusVk112 = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vk112SamsungA53,
        )
        assertEquals(FilamentBackendApi.VULKAN, statusVk112.activeFilamentApi)
        assertTrue(statusVk112.pbrAutoDisabledForVulkan)
        assertFalse(statusVk112.effectivePbrEnabled(userEnabled = true))

        // Vulkan 1.1 device running Filament OpenGL ES must NOT trigger the Vulkan < 1.2 guard.
        val statusVk112FilamentGles = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            vulkanCapability = vk112SamsungA53,
        )
        assertEquals(RenderEngineBackend.FILAMENT, statusVk112FilamentGles.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, statusVk112FilamentGles.activeFilamentApi)
        assertFalse(statusVk112FilamentGles.pbrAutoDisabledForVulkan)
        assertTrue(statusVk112FilamentGles.effectivePbrEnabled(userEnabled = true))
        assertFalse(statusVk112FilamentGles.effectivePbrEnabled(userEnabled = false))

        // Vulkan 1.1 device running standalone OpenGL ES must NOT trigger the Vulkan < 1.2 guard.
        val statusVk112StandaloneGles = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.OPENGL_ES,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vk112SamsungA53,
        )
        assertEquals(RenderEngineBackend.OPENGL_ES, statusVk112StandaloneGles.activeBackend)
        assertFalse(statusVk112StandaloneGles.pbrAutoDisabledForVulkan)
        assertTrue(statusVk112StandaloneGles.effectivePbrEnabled(userEnabled = true))
        assertFalse(statusVk112StandaloneGles.effectivePbrEnabled(userEnabled = false))

        val statusVk12 = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vk12,
        )
        assertFalse(statusVk12.pbrAutoDisabledForVulkan)
        assertTrue(statusVk12.effectivePbrEnabled(userEnabled = true))
        assertFalse(statusVk12.effectivePbrEnabled(userEnabled = false))

        // DeviceTier.CONSTRAINED disables effective PBR regardless of Vulkan version or backend.
        assertFalse(
            RenderBackendProbe.resolveEffectivePbrEnabled(
                userEnabled = true,
                vulkanCapability = vk12,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            RenderBackendProbe.resolveEffectivePbrEnabled(
                userEnabled = true,
                vulkanCapability = vk13,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(statusVk12.effectivePbrEnabled(userEnabled = true, deviceTier = DeviceTier.CONSTRAINED))
        assertFalse(statusVk112StandaloneGles.effectivePbrEnabled(userEnabled = true, deviceTier = DeviceTier.CONSTRAINED))

        // STANDARD and HIGH_END retain identical uncapped PBR behavior.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                RenderBackendProbe.resolveEffectivePbrEnabled(
                    userEnabled = true,
                    vulkanCapability = vk12,
                    deviceTier = tier,
                ),
            )
            assertFalse(
                RenderBackendProbe.resolveEffectivePbrEnabled(
                    userEnabled = false,
                    vulkanCapability = vk12,
                    deviceTier = tier,
                ),
            )
            assertTrue(statusVk12.effectivePbrEnabled(userEnabled = true, deviceTier = tier))
            assertTrue(statusVk112StandaloneGles.effectivePbrEnabled(userEnabled = true, deviceTier = tier))
        }
    }

    @Test
    fun `pbrMaterialsEnabled preference persists and is registered in PrefsKeyRegistry`() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)
        assertTrue(prefs.pbrMaterialsEnabled)
        prefs.pbrMaterialsEnabled = false
        assertFalse(prefs.pbrMaterialsEnabled)
        prefs.pbrMaterialsEnabled = true
        assertTrue(prefs.pbrMaterialsEnabled)

        assertTrue(
            "pbr_materials_enabled must be registered in PrefsKeyRegistry",
            PrefsKeyRegistry.EXACT_KEYS.any { it.key == "pbr_materials_enabled" },
        )
    }

    @Test
    fun `fxaa is unsupported on software OpenGL ES renderers and emulator builds only`() {
        // Publish #645 logcat renderer string (managed-device ATD emulator).
        assertTrue(
            RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(
                gpuRenderer = "Android Emulator OpenGL ES Translator (Google SwiftShader)",
            ),
        )
        assertTrue(
            RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(gpuRenderer = "llvmpipe (LLVM 17.0.6, 256 bits)"),
        )
        // Emulator build identity gates FXAA even before any GL_RENDERER probe is cached.
        assertTrue(
            RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(
                gpuRenderer = "",
                buildFingerprint = "Android/sdk_slim_x86_64/emulator64_x86_64:14/UE1A.230829.036.A1/11228894:userdebug/test-keys",
                hardware = "ranchu",
            ),
        )
        assertTrue(
            RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(
                gpuRenderer = "",
                deviceModel = "sdk_gphone64_arm64",
            ),
        )
        // Real GPUs and unknown renderers keep FXAA.
        assertFalse(
            RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(gpuRenderer = "Adreno (TM) 740"),
        )
        assertFalse(
            RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(
                gpuRenderer = "Mali-G715",
                buildFingerprint = "google/panther/panther:14/UQ1A.231205.015/11228894:user/release-keys",
                deviceModel = "Pixel 7",
                hardware = "panther",
                product = "panther",
            ),
        )
        assertFalse(RenderBackendProbe.isFxaaUnsupportedSoftwareGlRenderer(gpuRenderer = ""))
    }

    @Test
    fun `FilamentEngineConfigFactory applies software GLES shader and FrameInfo hardening only on software OpenGL ES`() {
        val defaultProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
        )

        // Direct policy checks.
        assertEquals(
            listOf(
                "backend.disable_parallel_shader_compile" to true,
                "backend.disable_amortized_shader_compile" to true,
                "engine.frame_info.disable_gpu_complete_metric" to true,
            ),
            FilamentEngineConfigFactory.resolveEngineFeatures(
                api = FilamentBackendApi.OPENGL_ES,
                isSoftwareOpenGlEs = true,
            ),
        )
        assertTrue(
            FilamentEngineConfigFactory.resolveEngineFeatures(
                api = FilamentBackendApi.OPENGL_ES,
                isSoftwareOpenGlEs = false,
            ).isEmpty(),
        )
        assertTrue(
            FilamentEngineConfigFactory.resolveEngineFeatures(
                api = FilamentBackendApi.VULKAN,
                isSoftwareOpenGlEs = true,
            ).isEmpty(),
        )

        // End-to-end createEngineInternal check on software OpenGL ES.
        var swFeatures: List<Pair<String, Boolean>> = emptyList()
        val swEngine = FilamentEngineConfigFactory.createEngineInternal(
            api = FilamentBackendApi.OPENGL_ES,
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            isSoftwareOpenGlEs = true,
            buildConfiguredEngine = { _, _ -> "sw-gl" },
            createDefaultEngine = { error("Should not fall back to default engine") },
            onFeaturesResolved = { swFeatures = it },
        )
        assertEquals("sw-gl", swEngine)
        assertEquals(FilamentEngineConfigFactory.SOFTWARE_GLES_ENGINE_FEATURES, swFeatures)

        // Hardware OpenGL ES must remain unchanged.
        var hwFeatures: List<Pair<String, Boolean>> = listOf("sentinel" to false)
        val hwEngine = FilamentEngineConfigFactory.createEngineInternal(
            api = FilamentBackendApi.OPENGL_ES,
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            isSoftwareOpenGlEs = false,
            buildConfiguredEngine = { _, _ -> "hw-gl" },
            createDefaultEngine = { error("Should not fall back to default engine") },
            onFeaturesResolved = { hwFeatures = it },
        )
        assertEquals("hw-gl", hwEngine)
        assertTrue("Hardware OpenGL ES must not receive software-GLES feature overrides", hwFeatures.isEmpty())

        // Vulkan -> software OpenGL ES fallback applies flags only on the OpenGL ES fallback attempt.
        val featuresByApi = mutableMapOf<FilamentBackendApi, List<Pair<String, Boolean>>>()
        val fallbackResult = FilamentEngineConfigFactory.createConfiguredEngineWithFallbackInternal(
            requestedApi = FilamentBackendApi.VULKAN,
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            isSoftwareOpenGlEs = true,
            buildConfiguredEngine = { api, _ ->
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER")
                }
                "fallback-sw-gl"
            },
            createDefaultEngine = { api ->
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER")
                }
                "default-gl"
            },
            onFeaturesResolved = { api, features ->
                featuresByApi[api] = features
            },
        )
        assertEquals("fallback-sw-gl", fallbackResult.engine)
        assertEquals(FilamentBackendApi.OPENGL_ES, fallbackResult.activeApi)
        assertTrue(featuresByApi[FilamentBackendApi.VULKAN]!!.isEmpty())
        assertEquals(FilamentEngineConfigFactory.SOFTWARE_GLES_ENGINE_FEATURES, featuresByApi[FilamentBackendApi.OPENGL_ES])
    }

    @Test
    fun `software OpenGL ES hardens arena budget and async tuning without affecting hardware GLES or Vulkan`() {
        val defaultProfile = MemoryBudgetProfile.forDevice(
            vramBudgetMb = MemoryBudgetProfile.DEFAULT_VRAM_BUDGET_MB,
            isLowRamDevice = false,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            maxHeapBytes = 512L * 1024L * 1024L,
        )

        val swBudget = FilamentEngineConfigFactory.resolveArenaBudget(
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.OPENGL_ES,
            isSoftwareOpenGlEs = true,
        )
        val swAsync = FilamentEngineConfigFactory.resolveAsyncTuning(
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.OPENGL_ES,
            isSoftwareOpenGlEs = true,
        )
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD, swBudget)
        assertEquals(FilamentEngineConfigFactory.SOFTWARE_GLES_ASYNC_TUNING, swAsync)
        assertEquals(FilamentAsynchronousMode.NONE, swAsync.asynchronousMode)
        assertEquals(1L, swAsync.jobSystemThreadCount)

        // Hardware OpenGL ES must keep standard budget and async tuning.
        val hwBudget = FilamentEngineConfigFactory.resolveArenaBudget(
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.OPENGL_ES,
            isSoftwareOpenGlEs = false,
        )
        val hwAsync = FilamentEngineConfigFactory.resolveAsyncTuning(
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.OPENGL_ES,
            isSoftwareOpenGlEs = false,
        )
        assertEquals(FilamentEngineArenaBudget.DEFAULT, hwBudget)
        assertEquals(FilamentEngineAsyncTuning.STANDARD_WORLD, hwAsync)

        // Vulkan must remain untouched even if isSoftwareOpenGlEs is true.
        val vkBudget = FilamentEngineConfigFactory.resolveArenaBudget(
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.VULKAN,
            isSoftwareOpenGlEs = true,
        )
        val vkAsync = FilamentEngineConfigFactory.resolveAsyncTuning(
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.VULKAN,
            isSoftwareOpenGlEs = true,
        )
        assertEquals(FilamentEngineArenaBudget.DEFAULT, vkBudget)
        assertEquals(FilamentEngineAsyncTuning.STANDARD_WORLD, vkAsync)

        // End-to-end Engine.Config construction respects software OpenGL ES while leaving hardware GLES & Vulkan untouched.
        val swConfig = FilamentEngineConfigFactory.createEngineConfig(
            deviceTier = DeviceTier.HIGH_END,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.OPENGL_ES,
            isSoftwareOpenGlEs = true,
        )
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD.resourceAllocatorCacheSizeMB, swConfig.resourceAllocatorCacheSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD.driverHandleArenaSizeMB, swConfig.driverHandleArenaSizeMB)
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_WORLD.commandBufferSizeMB, swConfig.commandBufferSizeMB)
        assertEquals(Engine.AsynchronousMode.NONE, swConfig.asynchronousMode)
        assertEquals(1L, swConfig.jobSystemThreadCount)

        val hwConfig = FilamentEngineConfigFactory.createEngineConfig(
            deviceTier = DeviceTier.HIGH_END,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.OPENGL_ES,
            isSoftwareOpenGlEs = false,
        )
        assertEquals(FilamentEngineArenaBudget.DEFAULT.resourceAllocatorCacheSizeMB, hwConfig.resourceAllocatorCacheSizeMB)
        assertEquals(Engine.AsynchronousMode.THREAD_PREFERRED, hwConfig.asynchronousMode)
        assertEquals(0L, hwConfig.jobSystemThreadCount)

        val vkConfig = FilamentEngineConfigFactory.createEngineConfig(
            deviceTier = DeviceTier.HIGH_END,
            memoryBudgetProfile = defaultProfile,
            workload = FilamentEngineWorkload.WORLD,
            api = FilamentBackendApi.VULKAN,
            isSoftwareOpenGlEs = true,
        )
        assertEquals(FilamentEngineArenaBudget.DEFAULT.resourceAllocatorCacheSizeMB, vkConfig.resourceAllocatorCacheSizeMB)
        assertEquals(Engine.AsynchronousMode.THREAD_PREFERRED, vkConfig.asynchronousMode)
        assertEquals(0L, vkConfig.jobSystemThreadCount)
    }

    @Test
    fun `isFilamentVulkanNativeCrashTrace detects CommandBufferAgeCounter and other Vulkan panics`() {
        val issue2286Tombstone = """
            SIGABRT
            SI_QUEUE
            terminating due to uncaught exception of type N5utils17PreconditionPanicE: Precondition
            in count:153
            reason: CommandBufferAgeCounter: 91 ages in flight exceeds MAX_ACTIVE=90
            FrameInfoGpuCom
            /data/app/app.linkpoint.viewer/base.apk!libfilament-jni.so
            /vendor/lib64/egl/libGLES_mali.so
        """.trimIndent()
        assertTrue(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = issue2286Tombstone,
                message = "Native Crash (SIG6)",
            ),
        )
        val issue4350Tombstone = """
            SIGABRT
            SI_QUEUEr
            terminating due to uncaught exception of type N5utils18PostconditionPanicE: Postcondition\12in createVkSurfaceKHR:682\12reason: vkCreateAndroidSurfaceKHR with error=-1000000001
            ServiceThread
            /data/app/app.linkpoint.viewer/base.apk!libfilament-jni.so
            /apex/com.android.runtime/lib64/bionic/libc.so
        """.trimIndent()
        assertTrue(
            "Issue #4350 createVkSurfaceKHR / vkCreateAndroidSurfaceKHR tombstone without libvulkan frame must classify as Vulkan crash",
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = issue4350Tombstone,
                message = "Native Crash (SIG6)",
            ),
        )
        assertTrue(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "in createVkSurfaceKHR:682",
            ),
        )
        assertTrue(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "vkCreateAndroidSurfaceKHR failed with VK_ERROR_NATIVE_WINDOW_IN_USE_KHR",
            ),
        )
        assertTrue(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "VulkanCommands::flush vkQueueSubmit failed",
            ),
        )
        assertTrue(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "libfilament-jni.so\n/system/lib64/libvulkan.so",
            ),
        )
        assertFalse(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "SIGSEGV in /system/lib64/libhwui.so",
                message = "Native Crash (SIG11)",
            ),
        )
        assertFalse(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "SIGABRT in /data/app/app.linkpoint.viewer/base.apk!libfilament-jni.so\n/vendor/lib64/egl/libGLES_mali.so",
                message = "Native Crash (SIG6)",
            ),
        )
        assertFalse(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "",
                message = "",
            ),
        )
    }

    @Test
    fun `isFilamentVulkanNativeCrashTrace detects native window surface creation abort`() {
        val issue4350Tombstone = """
            SIGABRT
            terminating due to uncaught exception of type N5utils18PostconditionPanicE: Postcondition
            in createVkSurfaceKHR:682
            reason: vkCreateAndroidSurfaceKHR with error=-1000000001
            base.apk!libfilament-jni.so
        """.trimIndent()
        assertTrue(RenderBackendProbe.isFilamentVulkanNativeCrashTrace(issue4350Tombstone))
        assertTrue(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "reason: vkCreateAndroidSurfaceKHR with error=-1000000001\nbase.apk!libfilament-jni.so",
            ),
        )
        assertFalse(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "reason: vkCreateAndroidSurfaceKHR with error=-1000000001\nlibhwui.so",
            ),
        )
    }

    @Test
    fun `vulkan runtime fallback latch falls back to Filament OpenGL ES in Auto mode and clears on OS update`() {
        val prefs = Prefs(InMemorySharedPreferences())
        val a53Fingerprint = "samsung/a53xnaeea/a53x:16/BP2A.250605.031.A3/A536BXXSPGZK2:user/release-keys"
        val updatedFingerprint = "samsung/a53xnaeea/a53x:16/BP2A.250905.001/A536BXXSPGZL1:user/release-keys"

        assertFalse(RenderBackendProbe.isVulkanAutoFallbackActive(prefs.vulkanAutoFallbackFingerprint, a53Fingerprint))

        RenderBackendProbe.recordVulkanAutoFallback(prefs, currentFingerprint = a53Fingerprint)
        assertEquals(a53Fingerprint, prefs.vulkanAutoFallbackFingerprint)
        assertTrue(RenderBackendProbe.isVulkanAutoFallbackActive(prefs.vulkanAutoFallbackFingerprint, a53Fingerprint))
        assertFalse(
            "OS/driver update must clear the Vulkan Auto fallback latch",
            RenderBackendProbe.isVulkanAutoFallbackActive(prefs.vulkanAutoFallbackFingerprint, updatedFingerprint),
        )

        val samsungA53Cap = vulkanCapability(
            major = 1,
            minor = 1,
            patch = 2,
            gpuRenderer = "Mali-G68",
            deviceModel = "SM-A536B",
            board = "s5e8825",
        )
        val autoFallback = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = samsungA53Cap,
            vulkanRuntimeFallbackActive = true,
        )
        assertEquals(RenderEngineBackend.FILAMENT, autoFallback.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, autoFallback.activeFilamentApi)
        assertTrue(autoFallback.fallbackOccurred)
        assertEquals(
            RenderFallbackReason.VulkanInitFailed(RenderBackendProbe.VULKAN_RUNTIME_CRASH_FALLBACK_DETAIL),
            autoFallback.fallbackReason,
        )

        // Explicit Vulkan preference still honors the user's explicit override.
        val explicitVulkan = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            vulkanCapability = samsungA53Cap,
            vulkanRuntimeFallbackActive = true,
        )
        assertEquals(FilamentBackendApi.VULKAN, explicitVulkan.activeFilamentApi)
        assertFalse(explicitVulkan.fallbackOccurred)
        assertNull(explicitVulkan.fallbackReason)

        // Non-Vulkan-eligible device does not emit a spurious Vulkan fallback notice.
        val denylistedCap = vulkanCapability(major = 1, minor = 1, gpuRenderer = "Mali-G71")
        val denylistedStatus = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = denylistedCap,
            vulkanRuntimeFallbackActive = true,
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, denylistedStatus.activeFilamentApi)
        assertFalse(denylistedStatus.fallbackOccurred)
        assertNull(denylistedStatus.fallbackReason)
        assertEquals(
            VulkanAutoSelectionReason.DriverDenylisted("Mali-G71"),
            denylistedStatus.autoSelectionReason,
        )
    }

    @Test
    fun `evaluatePreFlight exposes concrete VulkanAutoSelectionReason for every Auto downgrade and latch`() {
        // 1. Driver denylist (explicit GPU renderer)
        val denylisted = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vulkanCapability(major = 1, minor = 1, gpuRenderer = "Mali-G72"),
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, denylisted.activeFilamentApi)
        assertEquals(VulkanAutoSelectionReason.DriverDenylisted("Mali-G72"), denylisted.autoSelectionReason)

        // 2. Driver denylist via emulator model when gpuRenderer is blank
        val emulatorDenylisted = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vulkanCapability(
                major = 1,
                minor = 3,
                gpuRenderer = "",
                deviceModel = "sdk_gphone64_x86_64",
                board = "goldfish_x86_64",
            ),
        )
        assertEquals(
            VulkanAutoSelectionReason.DriverDenylisted("sdk_gphone64_x86_64"),
            emulatorDenylisted.autoSelectionReason,
        )

        // 3. Blank / unverified GPU renderer string on non-denylisted hardware
        val blankGpu = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vulkanCapability(major = 1, minor = 1, patch = 2, gpuRenderer = ""),
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, blankGpu.activeFilamentApi)
        assertEquals(VulkanAutoSelectionReason.GpuRendererUnverified, blankGpu.autoSelectionReason)

        // 4. Android SDK < 30
        val oldSdk = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vulkanCapability(major = 1, minor = 1, sdkInt = 29, gpuRenderer = "Adreno (TM) 640"),
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, oldSdk.activeFilamentApi)
        assertEquals(VulkanAutoSelectionReason.SdkTooOld(sdkInt = 29), oldSdk.autoSelectionReason)

        // 5. Vulkan < 1.1 or missing hardware level
        val vk10 = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = vulkanCapability(major = 1, minor = 0, sdkInt = 33, gpuRenderer = "Adreno (TM) 640"),
        )
        assertEquals(VulkanAutoSelectionReason.VulkanUnsupported(major = 1, minor = 0), vk10.autoSelectionReason)

        // 6. Per-fingerprint Vulkan crash latch on eligible A53B hardware
        val a53Cap = vulkanCapability(
            major = 1,
            minor = 1,
            patch = 2,
            hardwareLevel = 1,
            sdkInt = 36,
            gpuRenderer = "Mali-G68",
            deviceModel = "SM-A536B",
            board = "s5e8825",
        )
        val latched = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = a53Cap,
            vulkanRuntimeFallbackActive = true,
        )
        assertTrue(latched.fallbackOccurred)
        assertEquals(VulkanAutoSelectionReason.RuntimeCrashLatched, latched.autoSelectionReason)
        assertEquals("Filament (Auto)", latched.requestedGraphicsApiLabel)
        assertEquals("Filament (OpenGL ES)", latched.activeGraphicsApiLabel)
    }

    @Test
    fun `explicit Vulkan preference on Galaxy A53B hardware survives clean restarts and reboots`() {
        val backingSp = InMemorySharedPreferences()
        val a53Fingerprint = "samsung/a53xnaeea/a53x:16/BP2A.250605.031.A3/A536BXXSPGZK2:user/release-keys"
        val a53WarmCap = vulkanCapability(
            major = 1,
            minor = 1,
            patch = 2,
            hardwareLevel = 1,
            sdkInt = 36,
            gpuRenderer = "Mali-G68",
            deviceModel = "SM-A536B",
            board = "s5e8825",
        )
        val a53ColdCap = a53WarmCap.copy(gpuRenderer = "")

        // Session 1: user selects Filament + Vulkan, completes startup cleanly (marker cleared).
        val prefs1 = Prefs(backingSp)
        prefs1.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
        prefs1.filamentGraphicsApiKey = FilamentGraphicsApi.VULKAN.key
        prefs1.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(FilamentGraphicsApi.VULKAN)
        prefs1.renderAttemptMarker = ""

        // Session 2 (after clean restart/reboot): re-read Prefs from same backing SharedPreferences.
        val prefs2 = Prefs(backingSp)
        assertEquals(RenderEngineBackend.FILAMENT, RenderEngineBackend.byKey(prefs2.renderEngineBackendKey))
        assertEquals(FilamentGraphicsApi.VULKAN, FilamentGraphicsApi.byKey(prefs2.filamentGraphicsApiKey))
        assertNull(
            RenderBackendProbe.interruptedRenderAttemptApi(
                marker = prefs2.renderAttemptMarker,
                persistedBackend = RenderEngineBackend.byKey(prefs2.renderEngineBackendKey),
            ),
        )
        assertEquals("", prefs2.renderCrashRecoveryNotice)

        // Cold startup (before EGL probe) and warm startup both stay on Vulkan, even if an Auto latch exists.
        RenderBackendProbe.recordVulkanAutoFallback(prefs2, currentFingerprint = a53Fingerprint)
        val latchActive = RenderBackendProbe.isVulkanAutoFallbackActive(
            prefs2.vulkanAutoFallbackFingerprint,
            a53Fingerprint,
        )
        val coldStatus = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.byKey(prefs2.renderEngineBackendKey),
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.byKey(prefs2.filamentGraphicsApiKey),
            vulkanCapability = a53ColdCap,
            vulkanRuntimeFallbackActive = latchActive,
        )
        assertEquals(RenderEngineBackend.FILAMENT, coldStatus.activeBackend)
        assertEquals(FilamentBackendApi.VULKAN, coldStatus.activeFilamentApi)
        assertFalse(coldStatus.fallbackOccurred)
        assertNull(coldStatus.fallbackReason)
        assertNull(coldStatus.autoSelectionReason)
        assertFalse(coldStatus.isRequestedDifferentFromActive)

        val warmStatus = RenderBackendProbe.mergeAsyncCapabilityRefresh(
            current = coldStatus,
            requestedBackend = RenderEngineBackend.FILAMENT,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            glesMajor = 3,
            glesMinor = 2,
            vulkanCapability = a53WarmCap,
            vulkanRuntimeFallbackActive = latchActive,
        )
        assertEquals(RenderEngineBackend.FILAMENT, warmStatus.activeBackend)
        assertEquals(FilamentBackendApi.VULKAN, warmStatus.activeFilamentApi)
        assertFalse(warmStatus.fallbackOccurred)
        assertNull(warmStatus.autoSelectionReason)
    }

    @Test
    fun `Prefs crash-recovery notice persists across multiple restarts until dismissed or retried`() {
        val backingSp = InMemorySharedPreferences()
        val prefs1 = Prefs(backingSp)
        prefs1.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
        prefs1.filamentGraphicsApiKey = FilamentGraphicsApi.VULKAN.key
        prefs1.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(FilamentGraphicsApi.VULKAN)

        // Restart #1 after interrupted Filament (Vulkan) startup: revert to GLES and persist crash-recovery notice.
        val prefs2 = Prefs(backingSp)
        val interruptedApi = RenderBackendProbe.interruptedRenderAttemptApi(
            marker = prefs2.renderAttemptMarker,
            persistedBackend = RenderEngineBackend.byKey(prefs2.renderEngineBackendKey),
        )
        assertEquals(FilamentGraphicsApi.VULKAN, interruptedApi)
        prefs2.renderEngineBackendKey = RenderEngineBackend.OPENGL_ES.key
        prefs2.renderCrashRecoveryNotice = RenderBackendProbe.encodeCrashRecoveryNotice(interruptedApi!!)
        prefs2.renderAttemptMarker = ""

        // Restart #2 (e.g., after device reboot without dismissing): marker is empty, but notice survives!
        val prefs3 = Prefs(backingSp)
        assertEquals("", prefs3.renderAttemptMarker)
        assertEquals(RenderEngineBackend.OPENGL_ES, RenderEngineBackend.byKey(prefs3.renderEngineBackendKey))
        val survivedApi = RenderBackendProbe.decodeCrashRecoveryNotice(prefs3.renderCrashRecoveryNotice)
        assertEquals(FilamentGraphicsApi.VULKAN, survivedApi)

        val recoveredStatus = RenderBackendProbe.buildCrashRecoveryFallback(
            apiPreference = survivedApi!!,
            glesMajor = 3,
            glesMinor = 2,
        )
        assertTrue(recoveredStatus.fallbackOccurred)
        assertTrue(recoveredStatus.crashRecoveryReverted)
        assertTrue(recoveredStatus.isRequestedDifferentFromActive)
        assertEquals(RenderEngineBackend.FILAMENT, recoveredStatus.requestedBackend)
        assertEquals(FilamentGraphicsApi.VULKAN, recoveredStatus.requestedFilamentApi)
        assertEquals(RenderEngineBackend.OPENGL_ES, recoveredStatus.activeBackend)
        assertEquals("Filament (Vulkan)", recoveredStatus.requestedGraphicsApiLabel)
        assertEquals("OpenGL ES", recoveredStatus.activeGraphicsApiLabel)

        // Clearing notice and Vulkan latch removes both from persistent storage.
        RenderBackendProbe.recordVulkanAutoFallback(prefs3, currentFingerprint = "test/fp:16")
        prefs3.renderCrashRecoveryNotice = ""
        RenderBackendProbe.clearVulkanAutoFallback(prefs3)

        val prefs4 = Prefs(backingSp)
        assertEquals("", prefs4.renderCrashRecoveryNotice)
        assertEquals("", prefs4.vulkanAutoFallbackFingerprint)
        assertTrue(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_RENDER_CRASH_RECOVERY_NOTICE))
        assertTrue(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT))
    }

    @Test
    fun `init failure latch persists sanitized reason metadata, resets on OS or app update, and ignores explicit Vulkan`() {
        val backingSp = InMemorySharedPreferences()
        val prefs = Prefs(backingSp)
        val fp1 = "google/husky/husky:15/AP3A.241005.015/1234567:user/release-keys"
        val fp2 = "google/husky/husky:15/AP4A.241205.013/12621605:user/release-keys"
        val ver1 = "1.2.3:100"
        val ver2 = "1.2.4:101"
        val rawDetail = "Vulkan init failed at /data/user/0/app.linkpoint.viewer/cache/shaders/core.bin\n" +
            "VK_ERROR_INCOMPATIBLE_DRIVER " + "x".repeat(160)

        RenderBackendProbe.recordVulkanAutoFallback(
            prefs = prefs,
            currentFingerprint = fp1,
            currentAppVersion = ver1,
            category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
            detail = rawDetail,
        )

        assertEquals(fp1, prefs.vulkanAutoFallbackFingerprint)
        assertEquals(ver1, prefs.vulkanAutoFallbackAppVersion)
        assertEquals(VulkanAutoFallbackLatchCategory.INIT_FAILURE.key, prefs.vulkanAutoFallbackReason)
        assertTrue(prefs.vulkanAutoFallbackDetail.contains("[path]"))
        assertFalse(prefs.vulkanAutoFallbackDetail.contains("/data/user/0"))
        assertFalse(prefs.vulkanAutoFallbackDetail.contains("\n"))
        assertTrue(prefs.vulkanAutoFallbackDetail.length <= RenderBackendProbe.MAX_VULKAN_FALLBACK_DETAIL_LENGTH)

        val resolved = RenderBackendProbe.resolveVulkanAutoFallbackLatch(
            prefs = prefs,
            currentFingerprint = fp1,
            currentAppVersion = ver1,
        )
        assertEquals(
            VulkanAutoFallbackLatch(
                category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
                detail = prefs.vulkanAutoFallbackDetail,
            ),
            resolved,
        )

        val eligibleCap = vulkanCapability(
            major = 1,
            minor = 3,
            patch = 0,
            hardwareLevel = 1,
            sdkInt = 35,
            gpuRenderer = "Adreno (TM) 740",
        )
        val autoStatus = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            vulkanCapability = eligibleCap,
            vulkanRuntimeFallbackActive = resolved != null,
            vulkanRuntimeFallbackLatch = resolved,
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, autoStatus.activeFilamentApi)
        assertTrue(autoStatus.fallbackOccurred)
        assertEquals(
            VulkanAutoSelectionReason.InitFailureLatched(prefs.vulkanAutoFallbackDetail),
            autoStatus.autoSelectionReason,
        )
        assertEquals(
            RenderFallbackReason.VulkanInitFailed(prefs.vulkanAutoFallbackDetail),
            autoStatus.fallbackReason,
        )

        // Explicit Vulkan ignores the Auto-mode latch and leaves persisted prefs untouched.
        val explicitStatus = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            vulkanCapability = eligibleCap,
            vulkanRuntimeFallbackActive = resolved != null,
            vulkanRuntimeFallbackLatch = resolved,
        )
        assertEquals(FilamentBackendApi.VULKAN, explicitStatus.activeFilamentApi)
        assertFalse(explicitStatus.fallbackOccurred)
        assertNull(explicitStatus.autoSelectionReason)
        assertEquals(fp1, prefs.vulkanAutoFallbackFingerprint)

        // App version update automatically invalidates and clears the latch.
        assertNull(
            RenderBackendProbe.resolveVulkanAutoFallbackLatch(
                prefs = prefs,
                currentFingerprint = fp1,
                currentAppVersion = ver2,
            ),
        )
        assertEquals("", prefs.vulkanAutoFallbackFingerprint)
        assertEquals("", prefs.vulkanAutoFallbackAppVersion)
        assertEquals("", prefs.vulkanAutoFallbackReason)
        assertEquals("", prefs.vulkanAutoFallbackDetail)

        // OS fingerprint update automatically invalidates and clears the latch.
        RenderBackendProbe.recordVulkanAutoFallback(
            prefs = prefs,
            currentFingerprint = fp1,
            currentAppVersion = ver1,
            category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
            detail = "VK_ERROR_DEVICE_LOST",
        )
        assertNull(
            RenderBackendProbe.resolveVulkanAutoFallbackLatch(
                prefs = prefs,
                currentFingerprint = fp2,
                currentAppVersion = ver1,
            ),
        )
        assertEquals("", prefs.vulkanAutoFallbackFingerprint)
        assertEquals("", prefs.vulkanAutoFallbackAppVersion)
        assertEquals("", prefs.vulkanAutoFallbackReason)
        assertEquals("", prefs.vulkanAutoFallbackDetail)

        // Manual clear removes all four keys, and all four are excluded from settings backup.
        RenderBackendProbe.recordVulkanAutoFallback(
            prefs = prefs,
            currentFingerprint = fp1,
            currentAppVersion = ver1,
            category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
            detail = "VK_ERROR_DEVICE_LOST",
        )
        RenderBackendProbe.clearVulkanAutoFallback(prefs)
        val reloaded = Prefs(backingSp)
        assertEquals("", reloaded.vulkanAutoFallbackFingerprint)
        assertEquals("", reloaded.vulkanAutoFallbackAppVersion)
        assertEquals("", reloaded.vulkanAutoFallbackReason)
        assertEquals("", reloaded.vulkanAutoFallbackDetail)
        assertTrue(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT))
        assertTrue(PrefsKeyRegistry.isExcludedKey(KEY_VULKAN_AUTO_FALLBACK_APP_VERSION))
        assertTrue(PrefsKeyRegistry.isExcludedKey(KEY_VULKAN_AUTO_FALLBACK_REASON))
        assertTrue(PrefsKeyRegistry.isExcludedKey(KEY_VULKAN_AUTO_FALLBACK_DETAIL))
    }

    @Test
    fun `buildVulkanInitFailureFallback marks InitFailureLatched only in Auto mode`() {
        val reason = RenderFallbackReason.VulkanInitFailed("VK_ERROR_INITIALIZATION_FAILED")
        val autoFallback = RenderBackendProbe.buildVulkanInitFailureFallback(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            reason = reason,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
        )
        assertEquals(
            VulkanAutoSelectionReason.InitFailureLatched("VK_ERROR_INITIALIZATION_FAILED"),
            autoFallback.autoSelectionReason,
        )

        val explicitFallback = RenderBackendProbe.buildVulkanInitFailureFallback(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            reason = reason,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
        )
        assertNull(explicitFallback.autoSelectionReason)
    }

    @Test
    fun `FilamentEngineConfigFactory populates async mode, frame budget, and jobSystemThreadCount for every tier, memory profile, and workload`() {
        val standardMemory = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 8L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
        )
        val constrainedMemory = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 256L * 1024L * 1024L,
            totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
            isLowRamDevice = true,
        )

        for (profile in listOf(standardMemory, constrainedMemory)) {
            for (tier in DeviceTier.entries) {
                for (workload in FilamentEngineWorkload.entries) {
                    val expectedTuning = FilamentEngineConfigFactory.resolveAsyncTuning(
                        deviceTier = tier,
                        memoryBudgetProfile = profile,
                        workload = workload,
                    )
                    val cfg = FilamentEngineConfigFactory.createEngineConfig(
                        deviceTier = tier,
                        memoryBudgetProfile = profile,
                        workload = workload,
                    )
                    assertEquals(
                        "asynchronousMode mismatch for tier=$tier workload=$workload lowRam=${profile.isLowRamDevice}",
                        FilamentEngineConfigFactory.toFilamentAsynchronousMode(expectedTuning.asynchronousMode),
                        cfg.asynchronousMode,
                    )
                    assertEquals(
                        "asynchronousFrameBudget mismatch for tier=$tier workload=$workload lowRam=${profile.isLowRamDevice}",
                        expectedTuning.asynchronousFrameBudgetNanos,
                        cfg.asynchronousFrameBudget,
                    )
                    assertEquals(
                        "jobSystemThreadCount mismatch for tier=$tier workload=$workload lowRam=${profile.isLowRamDevice}",
                        expectedTuning.jobSystemThreadCount,
                        cfg.jobSystemThreadCount,
                    )
                }
            }
        }

        // Verify specific tier & workload contracts directly on Engine.Config fields.
        val stdWorld = FilamentEngineConfigFactory.createEngineConfig(
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = standardMemory,
            workload = FilamentEngineWorkload.WORLD,
        )
        assertEquals(Engine.AsynchronousMode.THREAD_PREFERRED, stdWorld.asynchronousMode)
        assertEquals(2_000_000L, stdWorld.asynchronousFrameBudget)
        assertEquals(0L, stdWorld.jobSystemThreadCount)

        val highEndWorld = FilamentEngineConfigFactory.createEngineConfig(
            deviceTier = DeviceTier.HIGH_END,
            memoryBudgetProfile = standardMemory,
            workload = FilamentEngineWorkload.WORLD,
        )
        assertEquals(Engine.AsynchronousMode.THREAD_PREFERRED, highEndWorld.asynchronousMode)
        assertEquals(3_000_000L, highEndWorld.asynchronousFrameBudget)
        assertEquals(0L, highEndWorld.jobSystemThreadCount)

        val constrainedWorld = FilamentEngineConfigFactory.createEngineConfig(
            deviceTier = DeviceTier.CONSTRAINED,
            memoryBudgetProfile = standardMemory,
            workload = FilamentEngineWorkload.WORLD,
        )
        assertEquals(Engine.AsynchronousMode.AMORTIZATION, constrainedWorld.asynchronousMode)
        assertEquals(1_000_000L, constrainedWorld.asynchronousFrameBudget)
        assertEquals(FilamentEngineAsyncTuning.JOB_SYSTEM_THREADS_CONSTRAINED_WORLD, constrainedWorld.jobSystemThreadCount)

        val highEndPlanet = FilamentEngineConfigFactory.createEngineConfig(
            deviceTier = DeviceTier.HIGH_END,
            memoryBudgetProfile = standardMemory,
            workload = FilamentEngineWorkload.PLANET,
        )
        assertEquals(Engine.AsynchronousMode.AMORTIZATION, highEndPlanet.asynchronousMode)
        assertEquals(1_000_000L, highEndPlanet.asynchronousFrameBudget)
        assertEquals(FilamentEngineAsyncTuning.JOB_SYSTEM_THREADS_LIGHTWEIGHT_WORKLOAD, highEndPlanet.jobSystemThreadCount)

        // Verify createEngineInternal passes async fields through to buildConfiguredEngine.
        var capturedConfig: Engine.Config? = null
        val result = FilamentEngineConfigFactory.createConfiguredEngineWithFallbackInternal(
            requestedApi = FilamentBackendApi.VULKAN,
            deviceTier = DeviceTier.HIGH_END,
            memoryBudgetProfile = standardMemory,
            workload = FilamentEngineWorkload.WORLD,
            buildConfiguredEngine = { _, cfg ->
                capturedConfig = cfg
                "engine-async"
            },
            createDefaultEngine = { error("Should not fall back to default engine") },
            isAsynchronousModeEnabled = { true },
        )
        assertEquals(Engine.AsynchronousMode.THREAD_PREFERRED, capturedConfig?.asynchronousMode)
        assertEquals(3_000_000L, capturedConfig?.asynchronousFrameBudget)
        assertEquals(0L, capturedConfig?.jobSystemThreadCount)
        assertTrue("asynchronousModeEnabled must be exposed on FilamentEngineInitResult", result.asynchronousModeEnabled)

        // Verify Vulkan -> OpenGL ES fallback evaluates isAsynchronousModeEnabled on the fallback engine.
        val fallbackResult = FilamentEngineConfigFactory.createConfiguredEngineWithFallbackInternal(
            requestedApi = FilamentBackendApi.VULKAN,
            deviceTier = DeviceTier.STANDARD,
            memoryBudgetProfile = standardMemory,
            workload = FilamentEngineWorkload.WORLD,
            buildConfiguredEngine = { api, _ ->
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER")
                }
                "gles-engine"
            },
            createDefaultEngine = { api ->
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER")
                }
                "gles-default"
            },
            isAsynchronousModeEnabled = { engine -> engine == "gles-engine" },
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, fallbackResult.activeApi)
        assertTrue(fallbackResult.asynchronousModeEnabled)
        assertEquals(Engine.AsynchronousMode.NONE, FilamentEngineConfigFactory.toFilamentAsynchronousMode(FilamentAsynchronousMode.NONE))
    }

    @Test
    fun `shouldRenderOrSkipFilamentFrame invokes skipFrame on WorldRenderer paced skips and never on beginFrame false or destroyed`() {
        val pacing = SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val telemetry60Hz = DisplayPowerTelemetry(
            refreshRateHz = 60f,
            powerState = DevicePowerState(isCharging = false, batteryPercent = 80),
        )
        val _ = pacing.syncDisplayTelemetry(
            telemetry = telemetry60Hz,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )

        val skippedCalls = mutableListOf<Pair<Long, com.google.android.filament.Renderer.SkipFrameHint>>()
        val beginFrameTimestamps = mutableListOf<Long>()

        fun simulateWorldDoFrame(
            frameTimeNanos: Long,
            destroyed: Boolean = false,
            hasRenderer: Boolean = true,
            beginFrameReturns: Boolean = true,
        ) {
            if (!shouldRenderOrSkipFilamentFrame(
                    destroyed = destroyed,
                    hasRenderer = hasRenderer,
                    shouldRender = pacing.shouldRenderFrame(
                        frameTimeNanos = frameTimeNanos,
                        capturingCubemap = false,
                    ),
                    frameTimeNanos = frameTimeNanos,
                    onSkipFrame = { ts, hint -> skippedCalls += ts to hint },
                )
            ) {
                return
            }
            beginFrameTimestamps += frameTimeNanos
            if (beginFrameReturns) {
                pacing.lastRenderedFrameNanos = frameTimeNanos
            }
        }

        val frameStep60Hz = 16_666_667L
        val t0 = 1_000_000_000L

        // 1. First tick renders; skipFrame must NOT be called.
        simulateWorldDoFrame(t0)
        assertEquals(listOf(t0), beginFrameTimestamps)
        assertTrue(skippedCalls.isEmpty())

        // 2. Intermediate 60 Hz tick under 30 FPS cap is paced -> skipFrame(t1, SPURIOUS) called, beginFrame NOT called.
        val t1 = t0 + frameStep60Hz
        simulateWorldDoFrame(t1)
        assertEquals(listOf(t0), beginFrameTimestamps)
        assertEquals(listOf(t1 to com.google.android.filament.Renderer.SkipFrameHint.SPURIOUS), skippedCalls)

        // 3. Next 30 FPS tick proceeds to beginFrame; even if beginFrame returns false, skipFrame must NOT be called.
        val t2 = t0 + 2L * frameStep60Hz
        simulateWorldDoFrame(t2, beginFrameReturns = false)
        assertEquals(listOf(t0, t2), beginFrameTimestamps)
        assertEquals(listOf(t1 to com.google.android.filament.Renderer.SkipFrameHint.SPURIOUS), skippedCalls)

        // 4. Destroyed or missing renderer must never call skipFrame or beginFrame.
        val t3 = t0 + 3L * frameStep60Hz
        simulateWorldDoFrame(t3, destroyed = true)
        simulateWorldDoFrame(t3, hasRenderer = false)
        assertEquals(listOf(t0, t2), beginFrameTimestamps)
        assertEquals(listOf(t1 to com.google.android.filament.Renderer.SkipFrameHint.SPURIOUS), skippedCalls)
    }

    @Test
    fun `shouldRenderOrSkipFilamentFrame invokes skipFrame on PlanetRenderer paced ticks and guards destroyed or null renderer`() {
        val decision30Fps = AdaptiveVSyncController().resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(isCharging = false, batteryPercent = 50),
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val skippedCalls = mutableListOf<Pair<Long, com.google.android.filament.Renderer.SkipFrameHint>>()
        var renderedCount = 0
        var lastRenderedFrameNanos = 1_000_000_000L

        fun simulatePlanetDoFrame(
            frameTimeNs: Long,
            destroyed: Boolean = false,
            hasRenderer: Boolean = true,
            capTo30Fps: Boolean = true,
        ) {
            val shouldRender = AdaptiveVSyncController.shouldRenderFrame(
                frameTimeNanos = frameTimeNs,
                lastRenderedFrameNanos = lastRenderedFrameNanos,
                decision = decision30Fps,
            ) && WorldRenderOptimization.shouldRenderFrame(
                frameTimeNanos = frameTimeNs,
                lastRenderedFrameNanos = lastRenderedFrameNanos,
                batterySaverEnabled = capTo30Fps,
            )
            if (!shouldRenderOrSkipFilamentFrame(
                    destroyed = destroyed,
                    hasRenderer = hasRenderer,
                    shouldRender = shouldRender,
                    frameTimeNanos = frameTimeNs,
                    onSkipFrame = { ts, hint -> skippedCalls += ts to hint },
                )
            ) {
                return
            }
            renderedCount++
            lastRenderedFrameNanos = frameTimeNs
        }

        val frameStep60Hz = 16_666_667L
        val pacedTick = lastRenderedFrameNanos + frameStep60Hz
        simulatePlanetDoFrame(pacedTick)
        assertEquals(0, renderedCount)
        assertEquals(listOf(pacedTick to com.google.android.filament.Renderer.SkipFrameHint.SPURIOUS), skippedCalls)

        // Destroyed or null renderer must skip cleanly without invoking skipFrame.
        val ignoredTick = pacedTick + 1_000_000L
        simulatePlanetDoFrame(ignoredTick, destroyed = true)
        simulatePlanetDoFrame(ignoredTick, hasRenderer = false)
        assertEquals(0, renderedCount)
        assertEquals(listOf(pacedTick to com.google.android.filament.Renderer.SkipFrameHint.SPURIOUS), skippedCalls)

        // Full 30 FPS interval renders without calling skipFrame.
        val renderTick = lastRenderedFrameNanos + 2L * frameStep60Hz
        simulatePlanetDoFrame(renderTick)
        assertEquals(1, renderedCount)
        assertEquals(listOf(pacedTick to com.google.android.filament.Renderer.SkipFrameHint.SPURIOUS), skippedCalls)
    }

    @Test
    fun `recordVulkanInitFailureAutoFallback persists sanitized INIT_FAILURE only in AUTO mode and downgrades secondary pre-flights`() {
        val prefs = Prefs(InMemorySharedPreferences())
        val fingerprint = "generic/lowend/lowend:13/TP1A.220624.014/1:user/release-keys"
        val appVersion = "1.2.3:45"

        // Explicit VULKAN and OPENGL_ES preferences must never write the Auto-mode latch.
        RenderBackendProbe.recordVulkanInitFailureAutoFallback(
            prefs = prefs,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            error = IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER"),
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertNull(
            RenderBackendProbe.resolveVulkanAutoFallbackLatch(
                prefs = prefs,
                currentFingerprint = fingerprint,
                currentAppVersion = appVersion,
            ),
        )
        RenderBackendProbe.recordVulkanInitFailureAutoFallback(
            prefs = prefs,
            filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            error = IllegalStateException("unexpected"),
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertNull(
            RenderBackendProbe.resolveVulkanAutoFallbackLatch(
                prefs = prefs,
                currentFingerprint = fingerprint,
                currentAppVersion = appVersion,
            ),
        )

        // AUTO mode persists INIT_FAILURE with file paths and control characters sanitized.
        RenderBackendProbe.recordVulkanInitFailureAutoFallback(
            prefs = prefs,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            error = IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER\tat /vendor/lib64/libvulkan.so\nfailed"),
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        val latched = RenderBackendProbe.resolveVulkanAutoFallbackLatch(
            prefs = prefs,
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertEquals(
            VulkanAutoFallbackLatch(
                category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
                detail = "VK_ERROR_INCOMPATIBLE_DRIVER at [path] failed",
            ),
            latched,
        )

        // Blank or null exception message falls back to exception simple class name.
        val blankPrefs = Prefs(InMemorySharedPreferences())
        RenderBackendProbe.recordVulkanInitFailureAutoFallback(
            prefs = blankPrefs,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            error = UnsatisfiedLinkError("   \n\t  "),
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertEquals(
            VulkanAutoFallbackLatch(
                category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
                detail = "UnsatisfiedLinkError",
            ),
            RenderBackendProbe.resolveVulkanAutoFallbackLatch(
                prefs = blankPrefs,
                currentFingerprint = fingerprint,
                currentAppVersion = appVersion,
            ),
        )

        // All secondary pre-flight helpers honor the latched INIT_FAILURE in AUTO mode and bypass it for explicit VULKAN.
        val eligible = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 34)
        val planetAuto = evaluatePlanetPreFlight(
            vulkanCapability = eligible,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
            vulkanRuntimeFallbackLatch = latched,
        )
        val dressingAuto = evaluateDressingRoomPreFlight(
            vulkanCapability = eligible,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
            vulkanRuntimeFallbackLatch = latched,
        )
        val buildStudioAuto = evaluateBuildStudioPreFlight(
            vulkanCapability = eligible,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
            vulkanRuntimeFallbackLatch = latched,
        )
        assertEquals(FilamentBackendApi.OPENGL_ES, planetAuto.activeFilamentApi)
        assertEquals(FilamentBackendApi.OPENGL_ES, dressingAuto.activeFilamentApi)
        assertEquals(FilamentBackendApi.OPENGL_ES, buildStudioAuto.activeFilamentApi)
        val expectedReason = RenderFallbackReason.VulkanInitFailed("VK_ERROR_INCOMPATIBLE_DRIVER at [path] failed")
        assertEquals(expectedReason, planetAuto.fallbackReason)
        assertEquals(expectedReason, dressingAuto.fallbackReason)
        assertEquals(expectedReason, buildStudioAuto.fallbackReason)

        // Explicit VULKAN still bypasses the Auto-mode latch on all three secondary renderers.
        assertEquals(
            FilamentBackendApi.VULKAN,
            evaluatePlanetPreFlight(
                vulkanCapability = eligible,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.VULKAN,
                filamentInitError = null,
                vulkanRuntimeFallbackActive = true,
                vulkanRuntimeFallbackLatch = latched,
            ).activeFilamentApi,
        )
        assertEquals(
            FilamentBackendApi.VULKAN,
            evaluateDressingRoomPreFlight(
                vulkanCapability = eligible,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.VULKAN,
                filamentInitError = null,
                vulkanRuntimeFallbackActive = true,
                vulkanRuntimeFallbackLatch = latched,
            ).activeFilamentApi,
        )
        assertEquals(
            FilamentBackendApi.VULKAN,
            evaluateBuildStudioPreFlight(
                vulkanCapability = eligible,
                glesMajor = 3,
                glesMinor = 2,
                filamentApiPreference = FilamentGraphicsApi.VULKAN,
                filamentInitError = null,
                vulkanRuntimeFallbackActive = true,
                vulkanRuntimeFallbackLatch = latched,
            ).activeFilamentApi,
        )
    }

    @Test
    fun `recoverInterruptedRenderAttempt steps Auto Vulkan crash down to Filament OpenGL ES with NATIVE_CRASH latch`() {
        val backingSp = InMemorySharedPreferences()
        val fingerprint = "google/husky/husky:15/AP3A.241005.015/1234567:user/release-keys"
        val appVersion = "1.5.0:150"
        val eligibleCap = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 35)

        // Session 1: Filament Auto resolved to Vulkan and crashed before first frame.
        val prefs1 = Prefs(backingSp)
        prefs1.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
        prefs1.filamentGraphicsApiKey = FilamentGraphicsApi.AUTO.key
        prefs1.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(
            apiPreference = FilamentGraphicsApi.AUTO,
            resolvedApi = FilamentBackendApi.VULKAN,
        )

        // Session 2: next-launch recovery steps down to Filament OpenGL ES with NATIVE_CRASH latch.
        val prefs2 = Prefs(backingSp)
        val revertedApi = ViewerHost.recoverInterruptedRenderAttempt(
            prefs = prefs2,
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertNull(revertedApi)
        assertEquals("", prefs2.renderAttemptMarker)
        assertEquals(RenderEngineBackend.FILAMENT.key, prefs2.renderEngineBackendKey)
        assertEquals(FilamentGraphicsApi.AUTO.key, prefs2.filamentGraphicsApiKey)
        assertEquals("", prefs2.renderCrashRecoveryNotice)

        val latch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(
            prefs = prefs2,
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertEquals(
            VulkanAutoFallbackLatch(
                category = VulkanAutoFallbackLatchCategory.NATIVE_CRASH,
                detail = RenderBackendProbe.VULKAN_RUNTIME_CRASH_FALLBACK_DETAIL,
            ),
            latch,
        )

        val preFlight = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.byKey(prefs2.renderEngineBackendKey),
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.byKey(prefs2.filamentGraphicsApiKey),
            vulkanCapability = eligibleCap,
            vulkanRuntimeFallbackLatch = latch,
        )
        assertEquals(RenderEngineBackend.FILAMENT, preFlight.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, preFlight.activeFilamentApi)
        assertTrue(preFlight.fallbackOccurred)
        assertEquals(
            RenderFallbackReason.VulkanInitFailed(RenderBackendProbe.VULKAN_RUNTIME_CRASH_FALLBACK_DETAIL),
            preFlight.fallbackReason,
        )
        assertEquals(VulkanAutoSelectionReason.RuntimeCrashLatched, preFlight.autoSelectionReason)
    }

    @Test
    fun `recoverInterruptedRenderAttempt steps explicit Vulkan down to Auto and reverts second Filament OpenGL ES crash to legacy GLES`() {
        val backingSp = InMemorySharedPreferences()
        val fingerprint = "samsung/a53x/a53x:16/BP2A.250605.031.A3/1:user/release-keys"
        val appVersion = "1.5.0:150"
        val eligibleCap = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 35)

        // Crash #1: Explicit Vulkan crashes natively at startup.
        val prefs1 = Prefs(backingSp)
        prefs1.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
        prefs1.filamentGraphicsApiKey = FilamentGraphicsApi.VULKAN.key
        prefs1.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(
            apiPreference = FilamentGraphicsApi.VULKAN,
            resolvedApi = FilamentBackendApi.VULKAN,
        )

        // Launch #2: steps explicit Vulkan down to Auto with NATIVE_CRASH latch so Filament GLES runs.
        val prefs2 = Prefs(backingSp)
        val firstRecovery = ViewerHost.recoverInterruptedRenderAttempt(
            prefs = prefs2,
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertNull(firstRecovery)
        assertEquals(RenderEngineBackend.FILAMENT.key, prefs2.renderEngineBackendKey)
        assertEquals(FilamentGraphicsApi.AUTO.key, prefs2.filamentGraphicsApiKey)
        assertEquals("", prefs2.renderCrashRecoveryNotice)
        assertEquals("", prefs2.renderAttemptMarker)
        assertNotNull(
            RenderBackendProbe.resolveVulkanAutoFallbackLatch(
                prefs = prefs2,
                currentFingerprint = fingerprint,
                currentAppVersion = appVersion,
            ),
        )

        // Crash #2: Filament OpenGL ES also crashes natively during startup.
        prefs2.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(
            apiPreference = FilamentGraphicsApi.AUTO,
            resolvedApi = FilamentBackendApi.OPENGL_ES,
        )

        // Launch #3: reverts to legacy OpenGL ES with persistent crash-recovery notice while keeping Vulkan latch.
        val prefs3 = Prefs(backingSp)
        val secondRecovery = ViewerHost.recoverInterruptedRenderAttempt(
            prefs = prefs3,
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertEquals(FilamentGraphicsApi.AUTO, secondRecovery)
        assertEquals(RenderEngineBackend.OPENGL_ES.key, prefs3.renderEngineBackendKey)
        assertEquals(
            FilamentGraphicsApi.AUTO,
            RenderBackendProbe.decodeCrashRecoveryNotice(prefs3.renderCrashRecoveryNotice),
        )
        assertEquals("", prefs3.renderAttemptMarker)

        // Re-selecting Filament in Graphics Settings while latched stays on Filament OpenGL ES instead of retrying Vulkan.
        val retainedLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(
            prefs = prefs3,
            currentFingerprint = fingerprint,
            currentAppVersion = appVersion,
        )
        assertEquals(VulkanAutoFallbackLatchCategory.NATIVE_CRASH, retainedLatch?.category)
        val reselectedFilament = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.byKey(prefs3.filamentGraphicsApiKey),
            vulkanCapability = eligibleCap,
            vulkanRuntimeFallbackLatch = retainedLatch,
        )
        assertEquals(RenderEngineBackend.FILAMENT, reselectedFilament.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, reselectedFilament.activeFilamentApi)
        assertEquals(VulkanAutoSelectionReason.RuntimeCrashLatched, reselectedFilament.autoSelectionReason)
    }

    @Test
    fun `recoverInterruptedRenderAttempt preserves legacy two-part Auto marker revert to legacy GLES`() {
        val prefs = Prefs(InMemorySharedPreferences())
        prefs.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
        prefs.filamentGraphicsApiKey = FilamentGraphicsApi.AUTO.key
        prefs.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(FilamentGraphicsApi.AUTO)

        val revertedApi = ViewerHost.recoverInterruptedRenderAttempt(
            prefs = prefs,
            currentFingerprint = "test/fp:15",
            currentAppVersion = "1.5.0:150",
        )
        assertEquals(FilamentGraphicsApi.AUTO, revertedApi)
        assertEquals(RenderEngineBackend.OPENGL_ES.key, prefs.renderEngineBackendKey)
        assertEquals(
            FilamentGraphicsApi.AUTO,
            RenderBackendProbe.decodeCrashRecoveryNotice(prefs.renderCrashRecoveryNotice),
        )
        assertEquals("", prefs.renderAttemptMarker)
        assertEquals("", prefs.vulkanAutoFallbackFingerprint)
    }

    @Test
    fun `recoverInterruptedRenderAttempt respects explicit Vulkan request that actually ran GLES`() {
        val prefs = Prefs(InMemorySharedPreferences())
        prefs.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
        prefs.filamentGraphicsApiKey = FilamentGraphicsApi.VULKAN.key
        prefs.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(
            apiPreference = FilamentGraphicsApi.VULKAN,
            resolvedApi = FilamentBackendApi.OPENGL_ES,
        )

        val revertedApi = ViewerHost.recoverInterruptedRenderAttempt(
            prefs = prefs,
            currentFingerprint = "test/fp:15",
            currentAppVersion = "1.5.0:150",
        )
        assertEquals(FilamentGraphicsApi.VULKAN, revertedApi)
        assertEquals(RenderEngineBackend.OPENGL_ES.key, prefs.renderEngineBackendKey)
        assertEquals(FilamentGraphicsApi.VULKAN, RenderBackendProbe.decodeCrashRecoveryNotice(prefs.renderCrashRecoveryNotice))
        assertEquals("", prefs.renderAttemptMarker)
        assertEquals("", prefs.vulkanAutoFallbackFingerprint)
    }
}
