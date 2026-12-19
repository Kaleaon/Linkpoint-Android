package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin JVM unit tests verifying that Filament FXAA is disabled on SwiftShader / software
 * OpenGL ES renderers (including cold-cache Android emulator `Build` fallback) while remaining
 * enabled on real hardware GPUs and Vulkan.
 */
class FilamentFxaaGuardTest {

    @Test
    fun `isSoftwareGlesRenderer flags SwiftShader and software GLES renderers`() {
        val softwareRenderers = listOf(
            "Android Emulator OpenGL ES Translator (Google SwiftShader)",
            "Google SwiftShader",
            "SwiftShader",
            "SwiftShader Device (Subzero)",
            "llvmpipe (LLVM 15.0.7, 256 bits)",
            "lavapipe",
            "softpipe",
            "Mesa OffScreen (swrast)",
            "goldfish",
            "ranchu",
        )
        for (renderer in softwareRenderers) {
            assertTrue(
                "Expected software GLES renderer to be flagged: $renderer",
                RenderBackendProbe.isSoftwareGlesRenderer(renderer),
            )
        }
    }

    @Test
    fun `isSoftwareGlesRenderer allows real hardware mobile GPUs`() {
        val hardwareRenderers = listOf(
            "Adreno (TM) 740",
            "Adreno (TM) 650",
            "Adreno (TM) 610",
            "Adreno (TM) 530",
            "Mali-G710",
            "Mali-G52",
            "Immortalis-G715",
            "PowerVR Rogue GE8320",
            "Samsung Xclipse 920",
            "",
        )
        for (renderer in hardwareRenderers) {
            assertFalse(
                "Expected hardware GPU renderer not to be flagged: $renderer",
                RenderBackendProbe.isSoftwareGlesRenderer(renderer),
            )
        }
    }

    @Test
    fun `isFilamentFxaaSupported disables FXAA on SwiftShader and software GLES under OpenGL ES`() {
        val softwareRenderers = listOf(
            "Android Emulator OpenGL ES Translator (Google SwiftShader)",
            "Google SwiftShader",
            "llvmpipe (LLVM 15.0.7, 256 bits)",
        )
        for (renderer in softwareRenderers) {
            assertFalse(
                "FXAA must be disabled on OpenGL ES with $renderer",
                RenderBackendProbe.isFilamentFxaaSupported(
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    gpuRenderer = renderer,
                ),
            )
        }
    }

    @Test
    fun `isFilamentFxaaSupported falls back to Build emulator detection when GL_RENDERER is uncached`() {
        // pixel6Api34Atd / Managed Device emulator signature when cachedGpuRenderer is cold
        assertFalse(
            "FXAA must be disabled synchronously on pixel6Api34Atd when GL_RENDERER is blank",
            RenderBackendProbe.isFilamentFxaaSupported(
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                gpuRenderer = "",
                buildHardware = "ranchu",
                buildProduct = "aosp_atd_x86_64",
                buildFingerprint = "google/aosp_atd_x86_64/generic_x86_64:14/ATD/123456:userdebug/test-keys",
                buildModel = "AOSP ATD on x86_64",
                buildBoard = "goldfish_x86_64",
            ),
        )
        assertFalse(
            "FXAA must be disabled on goldfish hardware when GL_RENDERER is blank",
            RenderBackendProbe.isFilamentFxaaSupported(
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                gpuRenderer = "",
                buildHardware = "goldfish",
            ),
        )
        assertFalse(
            "FXAA must be disabled on sdk_gphone product when GL_RENDERER is blank",
            RenderBackendProbe.isFilamentFxaaSupported(
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                gpuRenderer = "",
                buildProduct = "sdk_gphone64_x86_64",
            ),
        )
        assertFalse(
            "FXAA must be disabled on generic fingerprint when GL_RENDERER is blank",
            RenderBackendProbe.isFilamentFxaaSupported(
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                gpuRenderer = "",
                buildFingerprint = "generic/sdk_x86_64/generic_x86_64:14/UPB1/1:userdebug/test-keys",
            ),
        )
    }

    @Test
    fun `isFilamentFxaaSupported preserves FXAA on real hardware GPUs and non-emulator Build metadata`() {
        val hardwareRenderers = listOf(
            "Adreno (TM) 740",
            "Adreno (TM) 610",
            "Mali-G710",
            "Mali-G52",
            "PowerVR Rogue GE8320",
            "Samsung Xclipse 920",
        )
        for (renderer in hardwareRenderers) {
            assertTrue(
                "FXAA must remain enabled on OpenGL ES with hardware GPU $renderer",
                RenderBackendProbe.isFilamentFxaaSupported(
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    gpuRenderer = renderer,
                ),
            )
        }

        // Uncached GL_RENDERER on real physical devices (including Samsung build ID containing "ATD")
        assertTrue(
            "FXAA must remain enabled on real Pixel hardware when GL_RENDERER is blank",
            RenderBackendProbe.isFilamentFxaaSupported(
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                gpuRenderer = "",
                buildHardware = "shiba",
                buildProduct = "shiba",
                buildFingerprint = "google/shiba/shiba:15/AP3A.241005.015/12366759:user/release-keys",
                buildModel = "Pixel 8",
                buildBoard = "shiba",
            ),
        )
        assertTrue(
            "FXAA must not false-positive on Samsung firmware build IDs containing ATD",
            RenderBackendProbe.isFilamentFxaaSupported(
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                gpuRenderer = "",
                buildHardware = "qcom",
                buildProduct = "dm3qxxx",
                buildFingerprint = "samsung/dm3qxxx/dm3q:14/UP1A.231005.007/S918BXXU1ATD2:user/release-keys",
                buildModel = "SM-S918B",
                buildBoard = "kalama",
            ),
        )
    }

    @Test
    fun `isFilamentFxaaSupported preserves FXAA when Filament runs on Vulkan`() {
        assertTrue(
            "FXAA guard only targets OpenGL ES software/SwiftShader",
            RenderBackendProbe.isFilamentFxaaSupported(
                activeFilamentApi = FilamentBackendApi.VULKAN,
                gpuRenderer = "Android Emulator OpenGL ES Translator (Google SwiftShader)",
            ),
        )
        assertTrue(
            "FXAA must remain enabled on Vulkan with blank GL_RENDERER",
            RenderBackendProbe.isFilamentFxaaSupported(
                activeFilamentApi = FilamentBackendApi.VULKAN,
                gpuRenderer = "",
                buildHardware = "ranchu",
                buildProduct = "aosp_atd_x86_64",
            ),
        )
    }

    @Test
    fun `resolveWorldViewAntiAliasing disables FXAA when fxaaSupported is false and preserves it when true`() {
        for (tier in DeviceTier.entries) {
            val fxaaProfile = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = AntiAliasingMode.FXAA,
                ssaoQuality = SsaoQuality.OFF,
                ssrEnabled = false,
                dynamicSkyIbl = false,
                deviceTier = tier,
            )
            assertTrue("Baseline FXAA profile should request FXAA on $tier", fxaaProfile.fxaaEnabled)

            val supportedAa = resolveWorldViewAntiAliasing(
                profile = fxaaProfile,
                deviceTier = tier,
                fxaaSupported = true,
            )
            assertTrue("FXAA must remain enabled on hardware GPUs ($tier)", supportedAa.fxaaEnabled)

            val blockedAa = resolveWorldViewAntiAliasing(
                profile = fxaaProfile,
                deviceTier = tier,
                fxaaSupported = false,
            )
            assertFalse("FXAA must be disabled on SwiftShader/software GLES ($tier)", blockedAa.fxaaEnabled)
            assertFalse("Disabling FXAA must not turn on TAA ($tier)", blockedAa.taaEnabled)
            assertFalse("Disabling FXAA must not turn on MSAA ($tier)", blockedAa.msaaEnabled)
        }
    }

    @Test
    fun `resolveWorldViewAntiAliasing preserves TAA and MSAA behavior when fxaaSupported is false`() {
        val taaProfile = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = AntiAliasingMode.TAA,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = false,
            dynamicSkyIbl = true,
            deviceTier = DeviceTier.HIGH_END,
        )
        val taaWithFxaaBlocked = resolveWorldViewAntiAliasing(
            profile = taaProfile,
            deviceTier = DeviceTier.HIGH_END,
            fxaaSupported = false,
        )
        assertFalse(taaWithFxaaBlocked.fxaaEnabled)
        assertTrue(taaWithFxaaBlocked.taaEnabled)

        val msaaProfile = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = AntiAliasingMode.MSAA_4X,
            ssaoQuality = SsaoQuality.OFF,
            ssrEnabled = false,
            dynamicSkyIbl = false,
            deviceTier = DeviceTier.STANDARD,
        )
        val msaaWithFxaaBlocked = resolveWorldViewAntiAliasing(
            profile = msaaProfile,
            deviceTier = DeviceTier.STANDARD,
            fxaaSupported = false,
        )
        assertFalse(msaaWithFxaaBlocked.fxaaEnabled)
        assertTrue(msaaWithFxaaBlocked.msaaEnabled)
        assertEquals(4, msaaWithFxaaBlocked.msaaSampleCount)
    }
}
