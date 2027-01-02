package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import java.util.UUID

/**
 * Punctual light & projector sync state and reusable scratch collections owned by [WorldRenderer].
 */
internal class WorldRendererLightState {
    /**
     * Punctual light entities (design §6, E-3 renderer remainder): localId →
     * Filament entity, with the last applied spec per localId so a sync only
     * re-issues what moved (same applied-spec pattern as [Drawn.applied]).
     * A point↔spot flip has no `LightManager.setType`, so it destroys and
     * recreates the entity. Shadow-slot transitions toggle in place via
     * `LightManager.setShadowCaster` and `LightManager.setShadowOptions` —
     * tracked in [appliedLightShadow], [appliedLightShadowMapSize], and
     * [appliedLightShadowContactShadows] beside the spec.
     */
    val lightEntities = HashMap<Long, Int>()
    val appliedLightSpecs = HashMap<Long, FilamentLightSpec>()
    val appliedLightShadow = HashMap<Long, Boolean>()
    val appliedLightShadowMapSize = HashMap<Long, Int>()
    val appliedLightShadowContactShadows = HashMap<Long, Boolean>()

    /**
     * Light fade state (design §6, E-3 fade): the [NearbyLightFader] holds
     * the viewer's per-light fade times; [appliedLightVisibility] is the
     * last visibility uploaded per entity, so a sync only re-issues the
     * intensity when the fade moved. [lastLightRegionHandle] resets the
     * fader on region change — localIds are per-region, and a reused id
     * must not inherit the old region's fade state.
     */
    val lightFader = NearbyLightFader()
    val lightSyncGate = LightSyncGate()
    val appliedLightVisibility = HashMap<Long, Float>()
    val lightCandidatesScratch = ArrayList<LightCandidate>()
    val budgetedLightCandidatesScratch = ArrayList<LightCandidate>()
    val lightBudgetScratch = LocalLightBudgeter.Scratch()
    var lastBudgetedLightIds = LongArray(LocalLightBudgeter.DEFAULT_FILAMENT_MAX_LOCAL_LIGHTS)
    var lastBudgetedLightCount = 0
    val fadedLightsScratch = ArrayList<FadedNearbyLight>()
    val nearbyLightsScratch = ArrayList<NearbyLight>()
    val lightSpecsScratch = ArrayList<FilamentLightSpec>()

    /**
     * Finalized active [FilamentLightSpec] list from the most recent `syncLights` pass.
     * Retained across `clearLightSyncScratch()` and `lightSyncGate`-throttled frames so
     * downstream per-frame consumers such as `syncAdaptiveExposure` observe active local
     * lights, and cleared when no active lights remain, on region change, or on teardown.
     */
    val lastSyncedLightSpecs = ArrayList<FilamentLightSpec>()
    val projectorInputsScratch = HashMap<Long, Triple<Quat, Vec3, LightImageParams>>()
    val residentProjectorTexturesScratch = HashMap<UUID, GpuTexture>()
    val projectorCandidatesScratch = ArrayList<ProjectorCandidate>()
    val shadowCandidateSpecsScratch = ArrayList<FilamentLightSpec>()
    val previousShadowWinnersScratch = HashSet<Long>()
    val lightVisibilityByIdScratch = HashMap<Long, Float>()
    val keepLightsScratch = HashSet<Long>()
    val staleLightsScratch = ArrayList<Long>()
}

internal val WorldRenderer.lightEntities: HashMap<Long, Int> get() = lightState.lightEntities
internal val WorldRenderer.appliedLightSpecs: HashMap<Long, FilamentLightSpec> get() = lightState.appliedLightSpecs
internal val WorldRenderer.appliedLightShadow: HashMap<Long, Boolean> get() = lightState.appliedLightShadow
internal val WorldRenderer.appliedLightShadowMapSize: HashMap<Long, Int> get() = lightState.appliedLightShadowMapSize
internal val WorldRenderer.appliedLightShadowContactShadows: HashMap<Long, Boolean> get() = lightState.appliedLightShadowContactShadows
internal val WorldRenderer.lightFader: NearbyLightFader get() = lightState.lightFader
internal val WorldRenderer.lightSyncGate: LightSyncGate get() = lightState.lightSyncGate
internal val WorldRenderer.appliedLightVisibility: HashMap<Long, Float> get() = lightState.appliedLightVisibility
internal val WorldRenderer.lightCandidatesScratch: ArrayList<LightCandidate> get() = lightState.lightCandidatesScratch
internal val WorldRenderer.budgetedLightCandidatesScratch: ArrayList<LightCandidate> get() = lightState.budgetedLightCandidatesScratch
internal val WorldRenderer.lightBudgetScratch: LocalLightBudgeter.Scratch get() = lightState.lightBudgetScratch
internal var WorldRenderer.lastBudgetedLightIds: LongArray
    get() = lightState.lastBudgetedLightIds
    set(value) {
        lightState.lastBudgetedLightIds = value
    }
internal var WorldRenderer.lastBudgetedLightCount: Int
    get() = lightState.lastBudgetedLightCount
    set(value) {
        lightState.lastBudgetedLightCount = value
    }
internal val WorldRenderer.fadedLightsScratch: ArrayList<FadedNearbyLight> get() = lightState.fadedLightsScratch
internal val WorldRenderer.nearbyLightsScratch: ArrayList<NearbyLight> get() = lightState.nearbyLightsScratch
internal val WorldRenderer.lightSpecsScratch: ArrayList<FilamentLightSpec> get() = lightState.lightSpecsScratch
internal val WorldRenderer.lastSyncedLightSpecs: ArrayList<FilamentLightSpec> get() = lightState.lastSyncedLightSpecs
internal val WorldRenderer.projectorInputsScratch: HashMap<Long, Triple<Quat, Vec3, LightImageParams>> get() = lightState.projectorInputsScratch
internal val WorldRenderer.residentProjectorTexturesScratch: HashMap<UUID, GpuTexture> get() = lightState.residentProjectorTexturesScratch
internal val WorldRenderer.projectorCandidatesScratch: ArrayList<ProjectorCandidate> get() = lightState.projectorCandidatesScratch
internal val WorldRenderer.shadowCandidateSpecsScratch: ArrayList<FilamentLightSpec> get() = lightState.shadowCandidateSpecsScratch
internal val WorldRenderer.previousShadowWinnersScratch: HashSet<Long> get() = lightState.previousShadowWinnersScratch
internal val WorldRenderer.lightVisibilityByIdScratch: HashMap<Long, Float> get() = lightState.lightVisibilityByIdScratch
internal val WorldRenderer.keepLightsScratch: HashSet<Long> get() = lightState.keepLightsScratch
internal val WorldRenderer.staleLightsScratch: ArrayList<Long> get() = lightState.staleLightsScratch
