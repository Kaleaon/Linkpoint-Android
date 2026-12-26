package app.linkpoint.core

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class AppearancePreviewResolutionTest {
    private val http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun sizeUsesPreviewThenValidSceneScaleThenDefault() {
        val scope = CoroutineScope(SupervisorJob())
        val session = ViewerSession(http, scope)
        try {
            val avatar = UUID.randomUUID()
            session.agentIdBacking = avatar
            assertEquals(VisualParams.DEFAULT_AVATAR_SIZE, session.selfAvatarBoundingSize())
            val scale = Vec3(0.48f, 0.62f, 1.63f)
            session.scene.putForTest(SimObject(localId = 1L, fullId = avatar, pcode = PCode.AVATAR, scale = scale))
            assertEquals(scale, session.selfAvatarBoundingSize())
            val params = VisualParams.defaultParams().apply { this[VisualParams.IDX_HEIGHT] = 255.toByte() }
            assertEquals(VisualParams.computeAvatarSize(params), session.selfAvatarBoundingSize(params))
            session.scene.putForTest(SimObject(localId = 1L, fullId = avatar, pcode = PCode.AVATAR, scale = Vec3(0f, Float.NaN, 1f)))
            assertEquals(VisualParams.DEFAULT_AVATAR_SIZE, session.selfAvatarBoundingSize())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun incomingPreviewPreservesOnlyDirtyWireIndicesAndLegacyGuard() {
        val scope = CoroutineScope(SupervisorJob())
        val session = ViewerSession(http, scope)
        try {
            val avatar = UUID.randomUUID()
            session.agentIdBacking = avatar
            val local = VisualParams.defaultParams().apply { fill(13) }
            val incoming = local.copyOf().apply { fill(52) }
            val _ = session.scene.applyAvatarAppearance(avatar, ByteArray(0), local, 1, 1)
            assertArrayEquals(incoming, session.resolveSelfPreviewVisualParams(avatar, incoming))
            session.setDirtyAppearanceLayers(setOf(WearableType.SHAPE to null))
            val expected = incoming.copyOf()
            for (index in VisualParams.wireIndicesFor(WearableType.SHAPE)) {
                if (index in expected.indices) expected[index] = local[index]
            }
            assertArrayEquals(expected, session.resolveSelfPreviewVisualParams(avatar, incoming))
            session.setAppearanceEditingDirty(true)
            assertArrayEquals(ByteArray(0), session.resolveSelfPreviewVisualParams(avatar, incoming))
            session.setAppearanceEditingDirty(false)
            assertArrayEquals(incoming, session.resolveSelfPreviewVisualParams(avatar, incoming))
        } finally {
            scope.cancel()
        }
    }
}
