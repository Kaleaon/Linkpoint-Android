package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.MAX_HOVER_HEIGHT
import app.linkpoint.core.ViewerSession.Companion.MIN_HOVER_HEIGHT
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarHoverBoundsTest {
    @Test
    fun clampAvatarHoverZPassesThroughInRangeValues() {
        val mid = (MIN_HOVER_HEIGHT + MAX_HOVER_HEIGHT) / 2f
        assertEquals(mid, clampAvatarHoverZ(mid), 0f)
        assertEquals(MIN_HOVER_HEIGHT, clampAvatarHoverZ(MIN_HOVER_HEIGHT), 0f)
        assertEquals(MAX_HOVER_HEIGHT, clampAvatarHoverZ(MAX_HOVER_HEIGHT), 0f)
    }

    @Test
    fun clampAvatarHoverZClampsToSupportedRange() {
        assertEquals(MAX_HOVER_HEIGHT, clampAvatarHoverZ(Float.MAX_VALUE), 0f)
        assertEquals(MIN_HOVER_HEIGHT, clampAvatarHoverZ(-Float.MAX_VALUE), 0f)
    }

    @Test
    fun clampAvatarHoverZReadsNonFiniteAsNoHover() {
        assertEquals(0f, clampAvatarHoverZ(Float.NaN), 0f)
        assertEquals(0f, clampAvatarHoverZ(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, clampAvatarHoverZ(Float.NEGATIVE_INFINITY), 0f)
    }

    @Test
    fun resolveAvatarBoundingSizeUsesValidSceneScale() {
        val scale = Vec3(0.5f, 0.4f, 1.8f)
        assertEquals(scale, resolveAvatarBoundingSize(null) { scale })
        assertEquals(scale, resolveAvatarBoundingSize(ByteArray(0)) { scale })
    }

    @Test
    fun resolveAvatarBoundingSizeFallsBackToDefaultForMissingOrInvalidScale() {
        assertEquals(VisualParams.DEFAULT_AVATAR_SIZE, resolveAvatarBoundingSize(null) { null })
        assertEquals(
            VisualParams.DEFAULT_AVATAR_SIZE,
            resolveAvatarBoundingSize(null) { Vec3(0f, 0.4f, 1.8f) },
        )
        assertEquals(
            VisualParams.DEFAULT_AVATAR_SIZE,
            resolveAvatarBoundingSize(null) { Vec3(0.5f, Float.NaN, 1.8f) },
        )
        assertEquals(
            VisualParams.DEFAULT_AVATAR_SIZE,
            resolveAvatarBoundingSize(null) { Vec3(0.5f, 0.4f, 0.01f) },
        )
    }
}
