package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BodyShapeEditorStateTest {

    @Test
    fun applyShapePreviewToSceneStoreSeedsZeroVersionsAndAllowsAuthoritativeCofVersionZero() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val previewParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 190.toByte()
        }

        // Before any server AvatarAppearance arrives, local shape preview seeds cofVersion = 0 and appearanceVersion = 0.
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = previewParams,
        )

        val previewState = scene.avatarAppearance(selfId)
        assertNotNull(previewState)
        assertEquals(0, previewState!!.cofVersion)
        assertEquals(0, previewState.appearanceVersion)
        assertFalse(previewState.authoritativeAppearanceReceived)

        // Subsequent authoritative server AvatarAppearance with cofVersion = 0 and monotonic check enabled must apply.
        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 145.toByte()
        }
        val applied = scene.applyAvatarAppearance(
            avatarId = selfId,
            textureEntryBytes = ByteArray(0),
            visualParams = serverParams,
            appearanceVersion = 0,
            cofVersion = 0,
            hoverHeight = Vec3(0f, 0f, 0.10f),
            authoritative = true,
            enforceMonotonicCofVersion = true,
        )
        assertTrue(applied)

        val serverState = scene.avatarAppearance(selfId)!!
        assertTrue(serverState.authoritativeAppearanceReceived)
        assertEquals(0, serverState.cofVersion)
        assertEquals(145.toByte(), serverState.visualParams[VisualParams.IDX_HEIGHT])
        assertEquals(0.10f, serverState.hoverHeight.z, 1e-5f)
    }

    @Test
    fun applyShapePreviewToSceneStorePreservesExistingAuthoritativeVersions() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val serverParams = VisualParams.defaultParams()

        assertTrue(
            scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = serverParams,
                appearanceVersion = 3,
                cofVersion = 7,
                hoverHeight = Vec3.ZERO,
                authoritative = true,
                enforceMonotonicCofVersion = true,
            ),
        )

        val previewParams = serverParams.copyOf().also {
            it[VisualParams.IDX_HEIGHT] = 200.toByte()
        }
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = previewParams,
        )

        val afterPreview = scene.avatarAppearance(selfId)!!
        assertTrue(afterPreview.authoritativeAppearanceReceived)
        assertEquals(3, afterPreview.appearanceVersion)
        assertEquals(7, afterPreview.cofVersion)
        assertEquals(200.toByte(), afterPreview.visualParams[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun applyShapePreviewToSceneStoreKeepsGridHoverSeparateFromShapeHoverSliderEdits() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val hoverSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_HOVER }
        val baseParams = VisualParams.defaultParams()

        assertTrue(
            scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = baseParams,
                appearanceVersion = 2,
                cofVersion = 4,
                hoverHeight = Vec3(0f, 0f, 0.30f),
                authoritative = true,
            ),
        )

        val raisedParams = VisualParams.writeSlider(baseParams, hoverSpec, 0.75f)
        val expectedShapeHover = VisualParams.hoverHeightZ(raisedParams)
        applyShapePreviewToSceneStore(
            scene = scene,
            selfId = selfId,
            nextParams = raisedParams,
            activeGridHoverZ = 0.30f,
            editedSpec = hoverSpec,
        )

        val previewState = scene.avatarAppearance(selfId)!!
        assertEquals(
            "Live Shape Hover preview must preserve Grid Hover in SceneStore.hoverHeight",
            0.30f,
            previewState.hoverHeight.z,
            1e-5f,
        )
        assertEquals(
            "Live Shape Hover preview must write IDX_HOVER into visualParams",
            expectedShapeHover,
            VisualParams.decode(previewState.visualParams).shapeHoverZ,
            1e-5f,
        )
        assertEquals(
            "Effective hover must combine Grid Hover and previewed Shape Hover",
            0.30f + expectedShapeHover,
            VisualParams.effectiveHoverHeightZ(previewState),
            1e-5f,
        )
    }
}
