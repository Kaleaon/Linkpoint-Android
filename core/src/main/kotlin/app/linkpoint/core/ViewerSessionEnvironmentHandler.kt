package app.linkpoint.core

import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParcelEnvironment
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.CapabilityGoneException
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.HttpStatusException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Install a fixed sky/water pair as the viewer-local environment (W-5: the viewer's
 * `setEnvironment(ENV_LOCAL, fixed)` + `setSelectedEnvironment(ENV_LOCAL)`). The fixed sky
 * sticks across region changes and teleports; region/parcel fetches no longer reach the
 * effective environment until [ViewerSession.clearFixedEnvironment] is called. [sourceAssetId] is the
 * settings asset the pair came from, if any (a known sky, or an edited pair saved to
 * inventory — null for the latter).
 */
internal fun ViewerSession.setFixedEnvironmentImpl(sky: Sky, water: Water, sourceAssetId: UUID? = null) {
    if (!rlva.canSetEnvironment()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                text = "Environment changes are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaEnvironmentRestricted,
            ),
        )
        return
    }
    val fixed = RegionEnvironment.fixed(sky, water, sourceAssetId)
    localEnvironment = fixed
    _environmentSelection.value = EnvironmentSelection.LOCAL
    _fixedSkyAssetId.value = sourceAssetId
    _environment.value = fixed
}

/** Drop the viewer-local fixed environment and return to the region/parcel environment (the viewer's `clearEnvironment(ENV_LOCAL)` + re-select). Returns `false` if blocked by RLVa. */
internal fun ViewerSession.clearFixedEnvironmentImpl(): Boolean {
    if (!rlva.canSetEnvironment()) {
        _notices.tryEmit(
            ViewerNotice.Error(
                text = "Environment changes are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaEnvironmentRestricted,
            ),
        )
        return false
    }
    localEnvironment = null
    _environmentSelection.value = EnvironmentSelection.REGION
    _fixedSkyAssetId.value = null
    _environment.value = regionEnvironment
    return true
}

internal fun ViewerSession.resetEnvironmentState() {
    regionEnvironmentJob?.cancel()
    regionEnvironmentJob = null
    environmentJob?.cancel()
    environmentJob = null
    environmentTracker.reset()
    environmentGeneration++
    environmentBaseUrl = null
    localEnvironment = null
    regionEnvironment = RegionEnvironment.FALLBACK
    _environmentSelection.value = EnvironmentSelection.REGION
    _fixedSkyAssetId.value = null
    _environment.value = RegionEnvironment.FALLBACK
}

private fun ViewerSession.isCurrentEnvironmentRequest(generation: Int, parcelRequest: Long?): Boolean = generation == environmentGeneration && (parcelRequest == null || parcelRequest == environmentParcelRequest)

internal suspend fun ViewerSession.fetchEnvironmentOnce(
    base: String,
    parcelLocalId: Int?,
    generation: Int,
    parcelRequest: Long? = null,
    retry: Boolean = false,
) {
    val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(base)
    val r = http.get(ParcelEnvironment.environmentUrl(base, parcelLocalId), mapOf("Accept" to "application/llsd+xml"), 30_000)
    if (r.status == 404 || r.status == 410) throw CapabilityGoneException(r.status, "ExtEnvironment")
    if (!r.ok) throw HttpStatusException(r.status, "ExtEnvironment answered HTTP ${r.status}")
    if (isCurrentEnvironmentRequest(generation, parcelRequest) &&
        (!retry || parcelLocalId != null || regionEnvironment === RegionEnvironment.FALLBACK)
    ) {
        RegionEnvironment.fromLlsd(Llsd.parseXml(r.body).asLlsdMap())?.let {
            regionEnvironment = it
            // A fixed sky sticks: region/parcel fetches update the REGION slot
            // but do not reach the effective environment while one is installed.
            if (localEnvironment == null) _environment.value = it
        }
    }
}

/** Fetch the region (parcelLocalId null) or parcel environment and apply it when it carries a day cycle. */
internal fun ViewerSession.requestEnvironment(parcelLocalId: Int?, envVersion: Int? = null) {
    val base = environmentBaseUrl ?: return
    if (!environmentTracker.shouldFetch(parcelLocalId, envVersion)) return
    if (parcelLocalId == null) regionEnvironmentJob?.cancel() else environmentJob?.cancel()
    val generation = environmentGeneration
    val parcelRequest = if (parcelLocalId != null) ++environmentParcelRequest else null
    val regionBootstrap = if (parcelLocalId != null) regionEnvironmentJob else null
    val job = scope.launch {
        // Preserve region initialization even if ParcelProperties arrives before
        // the region GET starts. A parcel may only return an is_default stub.
        regionBootstrap?.join()
        if (!isCurrentEnvironmentRequest(generation, parcelRequest)) return@launch
        try {
            fetchEnvironmentOnce(base, parcelLocalId, generation, parcelRequest)
        } catch (e: CancellationException) {
            throw e
        } catch (e: CapabilityGoneException) {
            // The ExtEnvironment cap no longer exists server-side; retrying the
            // dead URL only files noise. Forget it (a later caps refresh installs
            // a fresh one) and keep the fallback/fixed environment. Environment
            // is optional — never disconnect over it alone.
            if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base) environmentBaseUrl = null
            errorRecoveryManager?.logTelemetry(
                "environment",
                "ENV_FETCH_GONE",
                "ExtEnvironment capability is gone; keeping the current environment",
            )
        } catch (e: HttpStatusException) {
            if (e.isPermanentClientError) {
                if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base) environmentBaseUrl = null
                errorRecoveryManager?.logTelemetry(
                    "environment",
                    "ENV_FETCH_GONE",
                    "ExtEnvironment unavailable (HTTP ${e.status}); keeping the current environment",
                )
            } else {
                enqueueEnvironmentRetry(base, parcelLocalId, generation, parcelRequest)
            }
        } catch (e: IllegalArgumentException) {
            if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base) environmentBaseUrl = null
            errorRecoveryManager?.logTelemetry(
                "environment",
                "ENV_FETCH_BLOCKED",
                "ExtEnvironment blocked by transport policy: ${e.message}",
            )
        } catch (e: EndpointBlockedException) {
            if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base) environmentBaseUrl = null
            errorRecoveryManager?.logTelemetry(
                "environment",
                "ENV_FETCH_BLOCKED",
                "ExtEnvironment blocked by endpoint policy: ${e.message}",
            )
        } catch (_: Exception) {
            enqueueEnvironmentRetry(base, parcelLocalId, generation, parcelRequest)
        }
    }
    if (parcelLocalId == null) regionEnvironmentJob = job else environmentJob = job
}

private fun ViewerSession.enqueueEnvironmentRetry(base: String, parcelLocalId: Int?, generation: Int, parcelRequest: Long?) {
    errorRecoveryManager?.enqueueRetryAsync(
        category = "environment",
        code = "ENV_FETCH",
        description = "Refresh region environment",
        reportErrorOnFailure = false,
    ) {
        if (isCurrentEnvironmentRequest(generation, parcelRequest) && _state.value != ConnectionState.DISCONNECTED &&
            (parcelLocalId != null || regionEnvironment === RegionEnvironment.FALLBACK)
        ) {
            try {
                fetchEnvironmentOnce(base, parcelLocalId, generation, parcelRequest, retry = true)
            } catch (e: CapabilityGoneException) {
                if (isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base &&
                    (parcelLocalId != null || regionEnvironment === RegionEnvironment.FALLBACK)
                ) {
                    environmentBaseUrl = null
                }
                throw e
            } catch (e: HttpStatusException) {
                if (e.isPermanentClientError && isCurrentEnvironmentRequest(generation, parcelRequest) && environmentBaseUrl == base &&
                    (parcelLocalId != null || regionEnvironment === RegionEnvironment.FALLBACK)
                ) {
                    environmentBaseUrl = null
                }
                throw e
            }
        }
    }
}
