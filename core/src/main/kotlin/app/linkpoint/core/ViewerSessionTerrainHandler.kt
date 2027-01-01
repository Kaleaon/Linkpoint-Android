package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CancellationException
import java.util.Locale
import java.util.UUID

internal fun ViewerSession.setRegionTerrainTexturesInternal(textureIds: List<UUID>) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    require(textureIds.size == 4) { "Expected exactly 4 terrain detail textures (got ${textureIds.size})." }
    val params = textureIds.mapIndexed { slot, id -> "$slot $id" }
    sendEstateOwnerMessage(method = "texturedetail", params = params)
}

internal fun ViewerSession.setRegionTerrainHeightsInternal(
    startHeights: FloatArray,
    heightRanges: FloatArray,
) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    require(startHeights.size == 4 && heightRanges.size == 4) {
        "Expected 4 corner start heights and 4 height ranges."
    }
    val params = List(4) { corner ->
        val start = startHeights[corner].takeIf { it.isFinite() } ?: 10f
        val range = (heightRanges[corner].takeIf { it.isFinite() } ?: 40f).coerceAtLeast(0f)
        String.format(Locale.US, "%d %.2f %.2f", corner, start, range)
    }
    sendEstateOwnerMessage(method = "textureheights", params = params)
}

internal fun ViewerSession.setRegionTerrainInternal(
    waterHeight: Float,
    terrainRaiseLimit: Float,
    terrainLowerLimit: Float,
) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    fun yn(v: Boolean): String = if (v) "Y" else "N"
    fun fmt(v: Float): String = String.format(Locale.US, "%.2f", v)

    val clampedWater = (waterHeight.takeIf { it.isFinite() } ?: 20f).coerceIn(0f, 100f)
    val clampedRaise = (terrainRaiseLimit.takeIf { it.isFinite() } ?: 4f).coerceIn(-100f, 100f)
    val clampedLower = (terrainLowerLimit.takeIf { it.isFinite() } ?: -4f).coerceIn(-100f, 100f)

    val reg = _region.value
    val estate = _estateSettings.value
    val useEstateTime = reg?.useEstateSun ?: true
    val regionFixedSun = ((reg?.effectiveRegionFlags ?: 0L) and RegionFlags.SUN_FIXED) != 0L
    val regionSunHour = (reg?.sunHour ?: 0f).takeIf { it.isFinite() } ?: 0f
    val estateFixedSun = estate.sunFixed
    val estateGlobalTime = !estateFixedSun
    val estateSunHour = estate.sunHour.takeIf { it.isFinite() } ?: 0f

    sendEstateOwnerMessage(
        method = "setregionterrain",
        params = listOf(
            fmt(clampedWater),
            fmt(clampedRaise),
            fmt(clampedLower),
            yn(useEstateTime),
            yn(regionFixedSun),
            fmt(regionSunHour),
            yn(estateGlobalTime),
            yn(estateFixedSun),
            fmt(estateSunHour),
        ),
    )
}

internal suspend fun ViewerSession.setRegionTerrainMaterialsInternal(
    materialIds: List<UUID?>,
    transforms: List<TextureTransform>,
): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return false
    requireConnected()
    require(materialIds.size == 4 && transforms.size == 4) {
        "Expected 4 PBR terrain materials and 4 UV transforms."
    }
    val capUrl = _capabilities.value["ModifyRegion"]
    if (capUrl.isNullOrBlank()) return false

    val materialUuids = materialIds.map { it ?: Messages.NULL_UUID }
    val transformMaps = transforms.map { xf ->
        val scaleU = (xf.scaleU.takeIf { it.isFinite() } ?: 1f).toDouble()
        val scaleV = (xf.scaleV.takeIf { it.isFinite() } ?: 1f).toDouble()
        val offsetU = (xf.offsetU.takeIf { it.isFinite() } ?: 0f).toDouble()
        val offsetV = (xf.offsetV.takeIf { it.isFinite() } ?: 0f).toDouble()
        val rotation = (xf.rotation.takeIf { it.isFinite() } ?: 0f).toDouble()
        linkedMapOf<String, Any>(
            "scale" to listOf(scaleU, scaleV),
            "offset" to listOf(offsetU, offsetV),
            "rotation" to rotation,
        )
    }
    val payload = linkedMapOf<String, Any>(
        "terrain_material_ids" to materialUuids,
        "terrain_material_transforms" to transformMaps,
    )
    return try {
        val resp = http.post(
            capUrl,
            Llsd.toXml(payload).toByteArray(Charsets.UTF_8),
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
        )
        if (!resp.ok) {
            false
        } else {
            val replyMap = runCatching { Llsd.parseXml(resp.body).asLlsdMap() }.getOrNull()
            val explicitSuccess = replyMap?.get("success") as? Boolean
            if (explicitSuccess != false) {
                system(SystemChatReason.UpdatedRegionPbrTerrainMaterials)
                true
            } else {
                false
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    }
}

internal suspend fun ViewerSession.downloadRawTerrainInternal(
    filename: String,
    onProgress: (Float) -> Unit,
): Result<ByteArray> = try {
    requireConnected()
    val bytes = terrainRawXferManager.downloadRawTerrain(
        filename = filename,
        sendEstateDownloadRequest = { cleanName ->
            sendEstateOwnerMessage(method = "terrain", params = listOf("download filename", cleanName))
        },
        onProgress = onProgress,
    )
    Result.success(bytes)
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}

internal suspend fun ViewerSession.uploadRawTerrainInternal(
    filename: String,
    payload: ByteArray,
    onProgress: (Float) -> Unit,
): Result<Unit> {
    val decision = worldInteractionRlvaGate.requireRlvaLandEditAllowed()
    if (decision is WorldInteractionRlvaGate.Decision.Blocked) {
        return Result.failure(IllegalStateException(decision.reason))
    }
    return try {
        requireConnected()
        terrainRawXferManager.uploadRawTerrain(
            filename = filename,
            payload = payload,
            sendEstateUploadRequest = { cleanName ->
                sendEstateOwnerMessage(method = "terrain", params = listOf("upload filename", cleanName))
            },
            onProgress = onProgress,
        )
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}
