package app.linkpoint.viewer.world

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral tests for the Filament render-attempt crash-recovery marker and
 * for staged optional-material failures staying non-fatal.
 */
class RenderAttemptRecoveryTest {

    @Test
    fun interruptedFilamentAttemptRecoversToGles() {
        val marker = RenderBackendProbe.encodeRenderAttemptMarker(FilamentGraphicsApi.OPENGL_ES)
        val detail = RenderBackendProbe.interruptedRenderAttemptDetail(
            marker = marker,
            persistedBackend = RenderEngineBackend.FILAMENT,
        )
        assertNotNull(detail)
        assertTrue(detail!!.contains("OpenGL ES"))
    }

    @Test
    fun noRecoveryWithoutMarkerOrAfterSwitchingToGles() {
        assertNull(
            RenderBackendProbe.interruptedRenderAttemptDetail(
                marker = "",
                persistedBackend = RenderEngineBackend.FILAMENT,
            ),
        )
        assertNull(
            RenderBackendProbe.interruptedRenderAttemptDetail(
                marker = null,
                persistedBackend = RenderEngineBackend.FILAMENT,
            ),
        )
        assertNull(
            RenderBackendProbe.interruptedRenderAttemptDetail(
                marker = "garbage",
                persistedBackend = RenderEngineBackend.FILAMENT,
            ),
        )
        assertNull(
            RenderBackendProbe.interruptedRenderAttemptDetail(
                marker = RenderBackendProbe.encodeRenderAttemptMarker(FilamentGraphicsApi.VULKAN),
                persistedBackend = RenderEngineBackend.OPENGL_ES,
            ),
        )
    }

    @Test
    fun optionalMaterialFailureDoesNotAbortStaging() = runBlocking {
        val attached = mutableListOf<String>()
        val failures = mutableListOf<String>()
        val engine = StagedMaterialPreloader.initializeAndStageOptional(
            needsCorePreload = false,
            optionalNames = listOf("broken", "good"),
            preloadCore = { emptyMap() },
            createEngine = { "engine" },
            onEngineReady = { },
            shouldStageOptional = { true },
            prepareOptional = { name ->
                if (name == "broken") throw IllegalStateException("compile failed")
                PreparedMaterialPayload(name = name, bytes = byteArrayOf(1), source = "test", elapsedMs = 0)
            },
            attachOptional = { _, name, _ ->
                attached += name
                true
            },
            onOptionalFailure = { name, _ -> failures += name },
        )
        assertEquals("engine", engine)
        assertEquals(listOf("broken"), failures)
        assertEquals(listOf("good"), attached)
    }
}
