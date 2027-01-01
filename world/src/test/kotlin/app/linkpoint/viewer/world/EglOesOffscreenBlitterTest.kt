package app.linkpoint.viewer.world

import android.graphics.SurfaceTexture
import android.view.Surface
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EglOesOffscreenBlitterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun vertexShaderSourceSelectsMatrixAndDirectVariants() {
        val matrixVertex = EglOesOffscreenBlitter.vertexShaderSource(useTexMatrix = true)
        assertTrue(matrixVertex.contains("uniform mat4 uTexMatrix;"))
        assertTrue(matrixVertex.contains("uTexMatrix * baseUv"))
        assertTrue(matrixVertex.contains("aPosition * 0.5 + 0.5"))

        val directVertex = EglOesOffscreenBlitter.vertexShaderSource(useTexMatrix = false)
        assertFalse(directVertex.contains("uTexMatrix"))
        assertTrue(directVertex.contains("vUv = aPosition * 0.5 + 0.5;"))

        val fragment = EglOesOffscreenBlitter.fragmentShaderSource()
        assertTrue(fragment.contains("#extension GL_OES_EGL_image_external : require"))
        assertTrue(fragment.contains("uniform samplerExternalOES uExternalOes;"))
        assertTrue(fragment.contains("texture2D(uExternalOes, vUv)"))
    }

    @Test
    fun validateBlitParametersRejectsInvalidDimensionsAndMatrices() {
        val identity = FloatArray(16) { index -> if (index % 5 == 0) 1f else 0f }

        assertNull(
            EglOesOffscreenBlitter.validateBlitParameters(
                width = 640,
                height = 360,
                useTexMatrix = true,
                texMatrix = identity,
            ),
        )
        assertNull(
            EglOesOffscreenBlitter.validateBlitParameters(
                width = 1280,
                height = 720,
                useTexMatrix = false,
                texMatrix = null,
            ),
        )

        assertNotNull(
            EglOesOffscreenBlitter.validateBlitParameters(
                width = 0,
                height = 360,
                useTexMatrix = false,
                texMatrix = null,
            ),
        )
        assertNotNull(
            EglOesOffscreenBlitter.validateBlitParameters(
                width = 640,
                height = -1,
                useTexMatrix = true,
                texMatrix = identity,
            ),
        )
        assertNotNull(
            EglOesOffscreenBlitter.validateBlitParameters(
                width = 640,
                height = 360,
                useTexMatrix = true,
                texMatrix = null,
            ),
        )
        assertNotNull(
            EglOesOffscreenBlitter.validateBlitParameters(
                width = 640,
                height = 360,
                useTexMatrix = true,
                texMatrix = FloatArray(15),
            ),
        )
    }

    @Test
    fun uninitializedBlitterReportsCleanInitialStateAndStructuredFailures() {
        val matrixBlitter = EglOesOffscreenBlitter(useTexMatrix = true)
        assertTrue(matrixBlitter.useTexMatrix)
        assertEquals(0, matrixBlitter.oesTextureId)
        assertEquals(0, matrixBlitter.blitProgram)
        assertEquals(-1, matrixBlitter.blitPositionLoc)
        assertEquals(-1, matrixBlitter.blitTexLoc)
        assertEquals(-1, matrixBlitter.blitTexMatrixLoc)
        assertFalse(matrixBlitter.hasWindowSurface)
        assertFalse(matrixBlitter.hasQuadVertexBuffer)
        assertFalse(matrixBlitter.isPipelineReady)
        assertFalse(matrixBlitter.hasEglDisplay)
        assertFalse(matrixBlitter.hasEglContext)
        assertFalse(matrixBlitter.hasPbufferSurface)

        assertFalse(matrixBlitter.makeCurrent())

        val makeCurrentResult = matrixBlitter.makeWindowCurrent()
        assertTrue(makeCurrentResult is EglBlitResult.Failure)
        val makeCurrentFailure = makeCurrentResult as EglBlitResult.Failure
        assertEquals(EglOesOffscreenBlitter.ERROR_EGL_MAKE_CURRENT_FAILED, makeCurrentFailure.code)
        assertTrue(makeCurrentFailure.detail.contains("eglMakeCurrent failed"))

        val blitResult = matrixBlitter.blitAndSwap(640, 360, FloatArray(16))
        assertTrue(blitResult is EglBlitResult.Failure)
        val blitFailure = blitResult as EglBlitResult.Failure
        assertEquals(EglOesOffscreenBlitter.ERROR_BLIT_QUAD_MISSING, blitFailure.code)

        val st = SurfaceTexture(1)
        val surface = Surface(st)
        try {
            assertFalse(matrixBlitter.attachWindowSurface(surface))
            assertFalse(matrixBlitter.hasWindowSurface)
        } finally {
            surface.release()
            st.release()
        }
    }

    @Test
    fun destroyAndDetachWindowSurfaceAreIdempotentAndResetAllHandles() {
        val directBlitter = EglOesOffscreenBlitter(useTexMatrix = false)
        assertFalse(directBlitter.useTexMatrix)

        directBlitter.detachWindowSurface()
        directBlitter.destroy()
        directBlitter.destroy()

        assertEquals(0, directBlitter.oesTextureId)
        assertEquals(0, directBlitter.blitProgram)
        assertEquals(-1, directBlitter.blitPositionLoc)
        assertEquals(-1, directBlitter.blitTexLoc)
        assertEquals(-1, directBlitter.blitTexMatrixLoc)
        assertFalse(directBlitter.hasWindowSurface)
        assertFalse(directBlitter.hasQuadVertexBuffer)
        assertFalse(directBlitter.isPipelineReady)
        assertFalse(directBlitter.hasEglDisplay)
        assertFalse(directBlitter.hasEglContext)
        assertFalse(directBlitter.hasPbufferSurface)
    }
}
