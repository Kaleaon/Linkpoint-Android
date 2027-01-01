package app.linkpoint.core

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParcelEnvironment
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

/** Save an EEP settings XML asset (`asset_type = settings`) to inventory via `NewFileAgentInventory`. */
internal suspend fun ViewerSession.saveSettingsAssetImpl(
    name: String,
    settingsXml: String,
    targetFolderId: UUID? = null,
): UploadedAssetResult {
    val quote = requestAssetUploadQuote(
        assetType = "settings",
        inventoryType = "settings",
        assetTypeCode = 56,
        invTypeCode = 25,
        typeDefaultFolder = 56,
        name = name,
        description = "EEP Environment Settings",
        expectedCost = 0,
        targetFolderId = targetFolderId,
    )
    val res = confirmAssetUpload(quote, settingsXml.toByteArray(Charsets.UTF_8))
    return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
}

/**
 * Preview a 4-keyframe or custom day cycle locally at [scrubFraction] (`0.0..1.0`) without
 * mutating region/parcel environment on the grid. Installs the sampled sky/water as the local
 * fixed environment so [environment] reflects `isFixed == true` until [clearFixedEnvironment].
 */
internal fun ViewerSession.setPreviewDayCycleImpl(
    dayCycle: Map<String, Any?>,
    dayLength: Double = 14400.0,
    scrubFraction: Double = 0.5,
    dayOffset: Double = 0.0,
    trackAltitudes: List<Double> = RegionEnvironment.DEFAULT_TRACK_ALTITUDES,
    previewTrack: Int = 1,
) {
    val payload = EnvironmentSerializer.extEnvironmentPayload(
        dayCycle = dayCycle,
        dayLength = dayLength,
        dayOffset = dayOffset,
        trackAltitudes = trackAltitudes,
    )
    val parsed = RegionEnvironment.fromLlsd(payload) ?: return
    val clampedFraction = scrubFraction.coerceIn(0.0, 1.0)
    val sky = Env.skyAtTrack(parsed.dayCycleMap(), previewTrack, clampedFraction)
    val water = Env.waterAt(parsed.dayCycleMap(), clampedFraction)
    setFixedEnvironment(sky, water, null)
}

/**
 * Push an EEP environment (single-frame or full day cycle) to the current parcel or region
 * via HTTP `PUT` to the `ExtEnvironment` capability.
 *
 * Returns `false` when blocked by RLVa environment restrictions, or `true` once applied.
 */
internal suspend fun ViewerSession.applyEnvironmentToGridImpl(
    sky: Sky,
    water: Water,
    parcelLocalId: Int? = null,
    dayLength: Double = 14400.0,
    dayCycleOverride: Map<String, Any?>? = null,
    dayOffset: Double = 0.0,
    trackAltitudes: List<Double> = RegionEnvironment.DEFAULT_TRACK_ALTITUDES,
): Boolean {
    if (!rlva.canSetEnvironment()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                text = "Environment changes are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaEnvironmentRestricted,
            ),
        )
        return false
    }
    requireConnected()
    val cap = _capabilities.value["ExtEnvironment"]
        ?: throw java.io.IOException("This region does not advertise ExtEnvironment")
    // The cap URL is region-advertised: never PUT the payload (or the cap
    // path itself) over cleartext to a remote host. Loopback OpenSim caps
    // stay usable.
    endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(cap)
    val targetUrl = ParcelEnvironment.environmentUrl(cap, parcelLocalId)
    val dayCycle = dayCycleOverride ?: EnvironmentSerializer.singleFrameDayCycle(sky, water)
    val payload = EnvironmentSerializer.extEnvironmentPayload(
        dayCycle = dayCycle,
        dayLength = dayLength,
        dayOffset = dayOffset,
        trackAltitudes = trackAltitudes,
    )
    val xmlBytes = EnvironmentSerializer.toSettingsAssetXml(payload).toByteArray(Charsets.UTF_8)
    val resp = http.put(targetUrl, xmlBytes, "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
    if (!resp.ok) throw java.io.IOException("ExtEnvironment update failed (HTTP ${resp.status})")
    RegionEnvironment.fromLlsd(payload)?.let { updated ->
        regionEnvironment = updated
        localEnvironment = null
        _environmentSelection.value = EnvironmentSelection.REGION
        _fixedSkyAssetId.value = null
        _environment.value = updated
    }
    if (parcelLocalId != null) {
        _parcel.update { current ->
            if (current != null && current.localId == parcelLocalId) {
                current.copy(parcelEnvironmentVersion = (current.parcelEnvironmentVersion ?: -1).coerceAtLeast(-1) + 1)
            } else {
                current
            }
        }
    }
    system(SystemChatReason.AppliedEepEnvironment(toParcel = parcelLocalId != null))
    return true
}

/**
 * Reset the shared EEP environment for a parcel (when [parcelLocalId] is non-null, returning it
 * to the region environment) or the region (when [parcelLocalId] is null, returning it to the
 * simulator default) via HTTP `DELETE` to the `ExtEnvironment` capability.
 *
 * Returns `false` when blocked by RLVa environment restrictions, or `true` once reset.
 */
internal suspend fun ViewerSession.resetEnvironmentOnGridImpl(
    parcelLocalId: Int? = null,
): Boolean {
    if (!rlva.canSetEnvironment()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                text = "Environment changes are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaEnvironmentRestricted,
            ),
        )
        return false
    }
    requireConnected()
    val cap = _capabilities.value["ExtEnvironment"]
        ?: throw java.io.IOException("This region does not advertise ExtEnvironment")
    val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(cap)
    val targetUrl = ParcelEnvironment.environmentUrl(cap, parcelLocalId)
    val resp = http.delete(targetUrl, mapOf("Accept" to "application/llsd+xml"), 30_000)
    if (!resp.ok) throw java.io.IOException("ExtEnvironment reset failed (HTTP ${resp.status})")
    localEnvironment = null
    _environmentSelection.value = EnvironmentSelection.REGION
    _fixedSkyAssetId.value = null
    environmentTracker.reset()
    environmentBaseUrl = cap
    regionEnvironment = RegionEnvironment.FALLBACK
    _environment.value = RegionEnvironment.FALLBACK
    if (parcelLocalId != null) {
        _parcel.update { current ->
            if (current != null && current.localId == parcelLocalId) {
                current.copy(parcelEnvironmentVersion = -1)
            } else {
                current
            }
        }
    }
    try {
        fetchEnvironmentOnce(cap, null, environmentGeneration)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Keep RegionEnvironment.FALLBACK when the simulator returns a default stub or refresh fails.
    }
    system(SystemChatReason.ResetEepEnvironment(fromParcel = parcelLocalId != null))
    return true
}

/**
 * Fetch and apply an inventory EEP Settings asset (`AssetType = 56`) locally:
 * - Sky assets preserve the currently active Water.
 * - Water assets preserve the currently active Sky.
 * - Day Cycle assets install a local animated [RegionEnvironment] carrying [assetId].
 *
 * Respects RLVa environment locks (`rlva.canSetEnvironment()`); returns `null` when restricted.
 */
internal suspend fun ViewerSession.applySettingsAssetLocallyImpl(assetId: UUID): ParsedEnvironmentSettings? {
    if (!rlva.canSetEnvironment()) {
        _notices.tryEmit(ViewerNotice.Error("Environment changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaEnvironmentRestricted))
        return null
    }
    val parsed = settingsAssets.fetch(assetId)
    if (!rlva.canSetEnvironment()) {
        _notices.tryEmit(ViewerNotice.Error("Environment changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaEnvironmentRestricted))
        return null
    }
    val currentSample = _environment.value.sample(System.currentTimeMillis() / 1000.0)
    when (parsed) {
        is ParsedEnvironmentSettings.SkySettings -> {
            setFixedEnvironment(parsed.sky, currentSample.water, assetId)
        }

        is ParsedEnvironmentSettings.WaterSettings -> {
            setFixedEnvironment(currentSample.sky, parsed.water, assetId)
        }

        is ParsedEnvironmentSettings.DayCycleSettings -> {
            val localDay = RegionEnvironment(
                cycle = parsed.dayCycle,
                dayLength = parsed.dayLength,
                dayOffset = parsed.dayOffset,
                fixed = null,
                fixedAssetId = assetId,
                trackAltitudes = parsed.trackAltitudes,
            )
            localEnvironment = localDay
            _environmentSelection.value = EnvironmentSelection.LOCAL
            _fixedSkyAssetId.value = assetId
            _environment.value = localDay
        }
    }
    return parsed
}

/**
 * Fetch and push an inventory EEP Settings asset (`AssetType = 56`) to the current parcel
 * (when [parcelLocalId] is non-null) or region via HTTP `PUT` to `ExtEnvironment`.
 *
 * Respects RLVa environment locks (`rlva.canSetEnvironment()`); returns `null` when restricted.
 */
internal suspend fun ViewerSession.applySettingsAssetToGridImpl(
    assetId: UUID,
    parcelLocalId: Int? = null,
): ParsedEnvironmentSettings? {
    if (!rlva.canSetEnvironment()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                text = "Environment changes are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaEnvironmentRestricted,
            ),
        )
        return null
    }
    requireConnected()
    val parsed = settingsAssets.fetch(assetId)
    if (!rlva.canSetEnvironment()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                text = "Environment changes are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaEnvironmentRestricted,
            ),
        )
        return null
    }
    val currentSample = _environment.value.sample(System.currentTimeMillis() / 1000.0)
    val applied = when (parsed) {
        is ParsedEnvironmentSettings.SkySettings -> {
            applyEnvironmentToGrid(
                sky = parsed.sky,
                water = currentSample.water,
                parcelLocalId = parcelLocalId,
            )
        }

        is ParsedEnvironmentSettings.WaterSettings -> {
            applyEnvironmentToGrid(
                sky = currentSample.sky,
                water = parsed.water,
                parcelLocalId = parcelLocalId,
            )
        }

        is ParsedEnvironmentSettings.DayCycleSettings -> {
            applyEnvironmentToGrid(
                sky = currentSample.sky,
                water = currentSample.water,
                parcelLocalId = parcelLocalId,
                dayLength = parsed.dayLength,
                dayCycleOverride = parsed.dayCycle,
                dayOffset = parsed.dayOffset,
                trackAltitudes = parsed.trackAltitudes,
            )
        }
    }
    return if (applied) parsed else null
}
