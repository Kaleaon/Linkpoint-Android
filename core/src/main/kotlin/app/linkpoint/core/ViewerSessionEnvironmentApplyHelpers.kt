package app.linkpoint.core

import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParcelEnvironment
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import java.util.UUID

internal suspend fun ViewerSession.applyEnvironmentToGridHelper(
    sky: Sky,
    water: Water,
    parcelLocalId: Int? = null,
    dayLength: Double = 14400.0,
    dayCycleOverride: Map<String, Any?>? = null,
    dayOffset: Double = 0.0,
) {
    requireConnected()
    val cap = _capabilities.value["ExtEnvironment"]
        ?: throw java.io.IOException("This region does not advertise ExtEnvironment")
    // The cap URL is region-advertised: never PUT the payload (or the cap
    // path itself) over cleartext to a remote host. Loopback OpenSim caps
    // stay usable.
    endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(cap)
    val targetUrl = ParcelEnvironment.environmentUrl(cap, parcelLocalId)
    val dayCycle = dayCycleOverride ?: EnvironmentSerializer.singleFrameDayCycle(sky, water)
    val payload = EnvironmentSerializer.extEnvironmentPayload(dayCycle, dayLength = dayLength, dayOffset = dayOffset)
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
    system(if (parcelLocalId != null) "Applied EEP environment to parcel" else "Applied EEP environment to region")
}

internal suspend fun ViewerSession.applySettingsAssetLocallyHelper(
    assetId: UUID,
    onSetFixedEnvironment: (Sky, Water, UUID?) -> Unit,
): ParsedEnvironmentSettings? {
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
            onSetFixedEnvironment(parsed.sky, currentSample.water, assetId)
        }

        is ParsedEnvironmentSettings.WaterSettings -> {
            onSetFixedEnvironment(currentSample.sky, parsed.water, assetId)
        }

        is ParsedEnvironmentSettings.DayCycleSettings -> {
            val localDay = RegionEnvironment(
                cycle = parsed.dayCycle,
                dayLength = parsed.dayLength,
                dayOffset = parsed.dayOffset,
                fixed = null,
                fixedAssetId = assetId,
            )
            localEnvironment = localDay
            _environmentSelection.value = EnvironmentSelection.LOCAL
            _fixedSkyAssetId.value = assetId
            _environment.value = localDay
        }
    }
    return parsed
}

internal suspend fun ViewerSession.applySettingsAssetToGridHelper(
    assetId: UUID,
    parcelLocalId: Int? = null,
): ParsedEnvironmentSettings {
    requireConnected()
    val parsed = settingsAssets.fetch(assetId)
    val currentSample = _environment.value.sample(System.currentTimeMillis() / 1000.0)
    when (parsed) {
        is ParsedEnvironmentSettings.SkySettings -> {
            applyEnvironmentToGridHelper(
                sky = parsed.sky,
                water = currentSample.water,
                parcelLocalId = parcelLocalId,
            )
        }

        is ParsedEnvironmentSettings.WaterSettings -> {
            applyEnvironmentToGridHelper(
                sky = currentSample.sky,
                water = parsed.water,
                parcelLocalId = parcelLocalId,
            )
        }

        is ParsedEnvironmentSettings.DayCycleSettings -> {
            applyEnvironmentToGridHelper(
                sky = currentSample.sky,
                water = currentSample.water,
                parcelLocalId = parcelLocalId,
                dayLength = parsed.dayLength,
                dayCycleOverride = parsed.dayCycle,
                dayOffset = parsed.dayOffset,
            )
        }
    }
    return parsed
}
