package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.SecondaryPassVisibilityVolumes
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import com.google.android.filament.Texture

/**
 * Offscreen render passes, reflection/refraction/projector/sun-shadow tracking state, and
 * reusable scratch structures owned by [WorldRenderer].
 */
internal class WorldRendererOffscreenState(
    renderer: WorldRenderer,
) {
    val visionSphereOverlay = VisionSphereOverlayRenderer(renderer.engine, renderer.scene, renderer.materials)
    var enclosingLocalProbeObj: SimObject? = null
    var activeLocalProbes: List<SimObject> = emptyList()
    val activeProbeSelectionScratch = ActiveProbeSelectionScratch(LocalProbeCapturePass.MAX_CACHED_PROBES)
    val activeBoxProbeSetTracker = ActiveBoxProbeSetTracker(LocalProbeCapturePass.MAX_CACHED_PROBES)
    val probeCaptureCandidatesScratch = ArrayList<LocalProbeCaptureScheduler.ProbeCaptureCandidate>(LocalProbeCapturePass.MAX_CACHED_PROBES)
    val boundLocalBoxProbeIdsScratch = HashSet<Long>(LocalProbeCapturePass.MAX_CACHED_PROBES * 2)
    val localProbeTransformScratch = FloatArray(7)
    val localProbeDiffuseShScratch = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT)
    val objectLocalProbePosScratch = FloatArray(3)
    var activeLocalProbeTexture: Texture? = null
    var activeLocalProbeSh: FloatArray? = null
    var planarMirrorTargetValid: Boolean = false
    var planarMirrorWasActive: Boolean = false
    var planarMirrorLastLocalId: Long? = null
    var planarMirrorLastPose: CameraPose? = null
    var planarMirrorFramesSinceRedraw: Int = 0
    var planarMirrorLastStructuralVersion: Long = -1L
    var planarMirrorLastMatrix: FloatArray? = null
    var waterPlanarReflectionTargetValid: Boolean = false
    var waterPlanarReflectionWasActive: Boolean = false
    var waterPlanarReflectionLastWaterHeight: Float = Float.NaN
    var waterPlanarReflectionLastPose: CameraPose? = null
    var waterPlanarReflectionFramesSinceRedraw: Int = 0
    var waterPlanarReflectionLastStructuralVersion: Long = -1L
    var waterPlanarReflectionLastMatrix: FloatArray? = null
    var activeBoundProjectors: List<SpotProjector> = emptyList()
    var activeProjectorFrustums: List<FrustumCuller> = emptyList()
    val secondaryPassVisibility = SecondaryPassVisibilityVolumes()
    var activeProjectorShadowSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE
    var projectorShadowEnabledThisFrame: Boolean = false
    var projectorShadowTargetValid: Boolean = false
    var projectorShadowWasActive: Boolean = false
    var projectorShadowLastProjectors: List<SpotProjector> = emptyList()
    var projectorShadowFramesSinceRedraw: Int = 0
    var projectorShadowLastStructuralVersion: Long = -1L
    var projectorShadowSceneMotionDirty: Boolean = false
    var projectorShadowAvatarMoved: Boolean = false
    val scopedProjectorNativeHandlesScratch = HashSet<Long>()
    val boundProjectorIdsScratch = HashSet<Long>()
    val boundProjectorTexturesScratch = ArrayList<Texture?>(ProjectorShadowPass.MAX_ATLAS_SLOTS)
    val boundProjectorSrgbScratch = ArrayList<Boolean>(ProjectorShadowPass.MAX_ATLAS_SLOTS)

    val refractionGuardBandSync = RefractionGuardBandSync()

    /** LocalIds whose faces are hidden because the prim is drawn as water. */
    var waterHiddenLocalIds: Set<Long> = emptySet()
    val waterPrimSyncCache = SharedWaterPrimSyncCache(
        includeDisplacers = true,
        computeUnderwater = true,
    )

    /** Applied sun shadow state (design §6, E-7). */
    var appliedSunShadowOptions: SunShadowOptions? = null
    var appliedSunShadowCaster: Boolean? = null
    var appliedSunCascades: Int = 0
    var appliedSunMaxMapSize: Int = 0
    var appliedSunContactShadows: Boolean? = null
    var appliedSunShadowFar: Float = Float.NaN

    var refractionPassActiveNow: Boolean = false
    var monoRefractionTargetValid: Boolean = false
    var monoRefractionLastPose: CameraPose? = null
    var monoRefractionFramesSinceRedraw: Int = 0
    var monoRefractionLastWaterBoundsCount: Int = -1
    var sceneDepthTargetValid: Boolean = false
    var sceneDepthWasActive: Boolean = false
    var sceneDepthLastPose: CameraPose? = null
    var sceneDepthFramesSinceRedraw: Int = 0
    var leftRefractionTargetValid: Boolean = false
    var leftRefractionWasActive: Boolean = false
    var leftRefractionLastPose: CameraPose? = null
    var leftRefractionFramesSinceRedraw: Int = 0
    var rightRefractionTargetValid: Boolean = false
    var rightRefractionWasActive: Boolean = false
    var rightRefractionLastPose: CameraPose? = null
    var rightRefractionFramesSinceRedraw: Int = 0
    var stereoRefractionWidth: Int = 0
    var stereoRefractionHeight: Int = 0

    var lastFrameOffscreenProjectorShadowSlots: Int = 0
    var lastFrameOffscreenLocalProbeSceneRedraw: Boolean = false
    var lastFrameOffscreenMirrorRedraw: Boolean = false
    var lastFrameOffscreenWaterReflectionRedraw: Boolean = false
    var lastFrameOffscreenRefractionPasses: Int = 0
    var lastFrameOffscreenSceneDepthRedraw: Boolean = false
}

internal val WorldRenderer.visionSphereOverlay: VisionSphereOverlayRenderer get() = offscreenState.visionSphereOverlay

internal var WorldRenderer.enclosingLocalProbeObj: SimObject?
    get() = offscreenState.enclosingLocalProbeObj
    set(value) {
        offscreenState.enclosingLocalProbeObj = value
    }
internal var WorldRenderer.activeLocalProbes: List<SimObject>
    get() = offscreenState.activeLocalProbes
    set(value) {
        offscreenState.activeLocalProbes = value
    }
internal val WorldRenderer.activeProbeSelectionScratch: ActiveProbeSelectionScratch get() = offscreenState.activeProbeSelectionScratch
internal val WorldRenderer.activeBoxProbeSetTracker: ActiveBoxProbeSetTracker get() = offscreenState.activeBoxProbeSetTracker
internal val WorldRenderer.probeCaptureCandidatesScratch: ArrayList<LocalProbeCaptureScheduler.ProbeCaptureCandidate>
    get() = offscreenState.probeCaptureCandidatesScratch
internal val WorldRenderer.boundLocalBoxProbeIdsScratch: HashSet<Long> get() = offscreenState.boundLocalBoxProbeIdsScratch
internal val WorldRenderer.localProbeTransformScratch: FloatArray get() = offscreenState.localProbeTransformScratch
internal val WorldRenderer.localProbeDiffuseShScratch: FloatArray get() = offscreenState.localProbeDiffuseShScratch
internal val WorldRenderer.objectLocalProbePosScratch: FloatArray get() = offscreenState.objectLocalProbePosScratch
internal var WorldRenderer.activeLocalProbeTexture: Texture?
    get() = offscreenState.activeLocalProbeTexture
    set(value) {
        offscreenState.activeLocalProbeTexture = value
    }
internal var WorldRenderer.activeLocalProbeSh: FloatArray?
    get() = offscreenState.activeLocalProbeSh
    set(value) {
        offscreenState.activeLocalProbeSh = value
    }
internal var WorldRenderer.planarMirrorTargetValid: Boolean
    get() = offscreenState.planarMirrorTargetValid
    set(value) {
        offscreenState.planarMirrorTargetValid = value
    }
internal var WorldRenderer.planarMirrorWasActive: Boolean
    get() = offscreenState.planarMirrorWasActive
    set(value) {
        offscreenState.planarMirrorWasActive = value
    }
internal var WorldRenderer.planarMirrorLastLocalId: Long?
    get() = offscreenState.planarMirrorLastLocalId
    set(value) {
        offscreenState.planarMirrorLastLocalId = value
    }
internal var WorldRenderer.planarMirrorLastPose: CameraPose?
    get() = offscreenState.planarMirrorLastPose
    set(value) {
        offscreenState.planarMirrorLastPose = value
    }
internal var WorldRenderer.planarMirrorFramesSinceRedraw: Int
    get() = offscreenState.planarMirrorFramesSinceRedraw
    set(value) {
        offscreenState.planarMirrorFramesSinceRedraw = value
    }
internal var WorldRenderer.planarMirrorLastStructuralVersion: Long
    get() = offscreenState.planarMirrorLastStructuralVersion
    set(value) {
        offscreenState.planarMirrorLastStructuralVersion = value
    }
internal var WorldRenderer.planarMirrorLastMatrix: FloatArray?
    get() = offscreenState.planarMirrorLastMatrix
    set(value) {
        offscreenState.planarMirrorLastMatrix = value
    }
internal var WorldRenderer.waterPlanarReflectionTargetValid: Boolean
    get() = offscreenState.waterPlanarReflectionTargetValid
    set(value) {
        offscreenState.waterPlanarReflectionTargetValid = value
    }
internal var WorldRenderer.waterPlanarReflectionWasActive: Boolean
    get() = offscreenState.waterPlanarReflectionWasActive
    set(value) {
        offscreenState.waterPlanarReflectionWasActive = value
    }
internal var WorldRenderer.waterPlanarReflectionLastWaterHeight: Float
    get() = offscreenState.waterPlanarReflectionLastWaterHeight
    set(value) {
        offscreenState.waterPlanarReflectionLastWaterHeight = value
    }
internal var WorldRenderer.waterPlanarReflectionLastPose: CameraPose?
    get() = offscreenState.waterPlanarReflectionLastPose
    set(value) {
        offscreenState.waterPlanarReflectionLastPose = value
    }
internal var WorldRenderer.waterPlanarReflectionFramesSinceRedraw: Int
    get() = offscreenState.waterPlanarReflectionFramesSinceRedraw
    set(value) {
        offscreenState.waterPlanarReflectionFramesSinceRedraw = value
    }
internal var WorldRenderer.waterPlanarReflectionLastStructuralVersion: Long
    get() = offscreenState.waterPlanarReflectionLastStructuralVersion
    set(value) {
        offscreenState.waterPlanarReflectionLastStructuralVersion = value
    }
internal var WorldRenderer.waterPlanarReflectionLastMatrix: FloatArray?
    get() = offscreenState.waterPlanarReflectionLastMatrix
    set(value) {
        offscreenState.waterPlanarReflectionLastMatrix = value
    }
internal var WorldRenderer.activeBoundProjectors: List<SpotProjector>
    get() = offscreenState.activeBoundProjectors
    set(value) {
        offscreenState.activeBoundProjectors = value
    }
internal var WorldRenderer.activeProjectorFrustums: List<FrustumCuller>
    get() = offscreenState.activeProjectorFrustums
    set(value) {
        offscreenState.activeProjectorFrustums = value
    }
internal val WorldRenderer.secondaryPassVisibility: SecondaryPassVisibilityVolumes get() = offscreenState.secondaryPassVisibility
internal var WorldRenderer.activeProjectorShadowSlotSize: Int
    get() = offscreenState.activeProjectorShadowSlotSize
    set(value) {
        offscreenState.activeProjectorShadowSlotSize = value
    }
internal var WorldRenderer.projectorShadowEnabledThisFrame: Boolean
    get() = offscreenState.projectorShadowEnabledThisFrame
    set(value) {
        offscreenState.projectorShadowEnabledThisFrame = value
    }
internal var WorldRenderer.projectorShadowTargetValid: Boolean
    get() = offscreenState.projectorShadowTargetValid
    set(value) {
        offscreenState.projectorShadowTargetValid = value
    }
internal var WorldRenderer.projectorShadowWasActive: Boolean
    get() = offscreenState.projectorShadowWasActive
    set(value) {
        offscreenState.projectorShadowWasActive = value
    }
internal var WorldRenderer.projectorShadowLastProjectors: List<SpotProjector>
    get() = offscreenState.projectorShadowLastProjectors
    set(value) {
        offscreenState.projectorShadowLastProjectors = value
    }
internal var WorldRenderer.projectorShadowFramesSinceRedraw: Int
    get() = offscreenState.projectorShadowFramesSinceRedraw
    set(value) {
        offscreenState.projectorShadowFramesSinceRedraw = value
    }
internal var WorldRenderer.projectorShadowLastStructuralVersion: Long
    get() = offscreenState.projectorShadowLastStructuralVersion
    set(value) {
        offscreenState.projectorShadowLastStructuralVersion = value
    }
internal var WorldRenderer.projectorShadowSceneMotionDirty: Boolean
    get() = offscreenState.projectorShadowSceneMotionDirty
    set(value) {
        offscreenState.projectorShadowSceneMotionDirty = value
    }
internal var WorldRenderer.projectorShadowAvatarMoved: Boolean
    get() = offscreenState.projectorShadowAvatarMoved
    set(value) {
        offscreenState.projectorShadowAvatarMoved = value
    }
internal val WorldRenderer.scopedProjectorNativeHandlesScratch: HashSet<Long> get() = offscreenState.scopedProjectorNativeHandlesScratch
internal val WorldRenderer.boundProjectorIdsScratch: HashSet<Long> get() = offscreenState.boundProjectorIdsScratch
internal val WorldRenderer.boundProjectorTexturesScratch: ArrayList<Texture?> get() = offscreenState.boundProjectorTexturesScratch
internal val WorldRenderer.boundProjectorSrgbScratch: ArrayList<Boolean> get() = offscreenState.boundProjectorSrgbScratch
internal val WorldRenderer.refractionGuardBandSync: RefractionGuardBandSync get() = offscreenState.refractionGuardBandSync
internal var WorldRenderer.waterHiddenLocalIds: Set<Long>
    get() = offscreenState.waterHiddenLocalIds
    set(value) {
        offscreenState.waterHiddenLocalIds = value
    }
internal val WorldRenderer.waterPrimSyncCache: SharedWaterPrimSyncCache get() = offscreenState.waterPrimSyncCache
internal var WorldRenderer.appliedSunShadowOptions: SunShadowOptions?
    get() = offscreenState.appliedSunShadowOptions
    set(value) {
        offscreenState.appliedSunShadowOptions = value
    }
internal var WorldRenderer.appliedSunShadowCaster: Boolean?
    get() = offscreenState.appliedSunShadowCaster
    set(value) {
        offscreenState.appliedSunShadowCaster = value
    }
internal var WorldRenderer.appliedSunCascades: Int
    get() = offscreenState.appliedSunCascades
    set(value) {
        offscreenState.appliedSunCascades = value
    }
internal var WorldRenderer.appliedSunMaxMapSize: Int
    get() = offscreenState.appliedSunMaxMapSize
    set(value) {
        offscreenState.appliedSunMaxMapSize = value
    }
internal var WorldRenderer.appliedSunContactShadows: Boolean?
    get() = offscreenState.appliedSunContactShadows
    set(value) {
        offscreenState.appliedSunContactShadows = value
    }
internal var WorldRenderer.appliedSunShadowFar: Float
    get() = offscreenState.appliedSunShadowFar
    set(value) {
        offscreenState.appliedSunShadowFar = value
    }
internal var WorldRenderer.refractionPassActiveNow: Boolean
    get() = offscreenState.refractionPassActiveNow
    set(value) {
        offscreenState.refractionPassActiveNow = value
    }
internal var WorldRenderer.monoRefractionTargetValid: Boolean
    get() = offscreenState.monoRefractionTargetValid
    set(value) {
        offscreenState.monoRefractionTargetValid = value
    }
internal var WorldRenderer.monoRefractionLastPose: CameraPose?
    get() = offscreenState.monoRefractionLastPose
    set(value) {
        offscreenState.monoRefractionLastPose = value
    }
internal var WorldRenderer.monoRefractionFramesSinceRedraw: Int
    get() = offscreenState.monoRefractionFramesSinceRedraw
    set(value) {
        offscreenState.monoRefractionFramesSinceRedraw = value
    }
internal var WorldRenderer.monoRefractionLastWaterBoundsCount: Int
    get() = offscreenState.monoRefractionLastWaterBoundsCount
    set(value) {
        offscreenState.monoRefractionLastWaterBoundsCount = value
    }
internal var WorldRenderer.sceneDepthTargetValid: Boolean
    get() = offscreenState.sceneDepthTargetValid
    set(value) {
        offscreenState.sceneDepthTargetValid = value
    }
internal var WorldRenderer.sceneDepthWasActive: Boolean
    get() = offscreenState.sceneDepthWasActive
    set(value) {
        offscreenState.sceneDepthWasActive = value
    }
internal var WorldRenderer.sceneDepthLastPose: CameraPose?
    get() = offscreenState.sceneDepthLastPose
    set(value) {
        offscreenState.sceneDepthLastPose = value
    }
internal var WorldRenderer.sceneDepthFramesSinceRedraw: Int
    get() = offscreenState.sceneDepthFramesSinceRedraw
    set(value) {
        offscreenState.sceneDepthFramesSinceRedraw = value
    }
internal var WorldRenderer.leftRefractionTargetValid: Boolean
    get() = offscreenState.leftRefractionTargetValid
    set(value) {
        offscreenState.leftRefractionTargetValid = value
    }
internal var WorldRenderer.leftRefractionWasActive: Boolean
    get() = offscreenState.leftRefractionWasActive
    set(value) {
        offscreenState.leftRefractionWasActive = value
    }
internal var WorldRenderer.leftRefractionLastPose: CameraPose?
    get() = offscreenState.leftRefractionLastPose
    set(value) {
        offscreenState.leftRefractionLastPose = value
    }
internal var WorldRenderer.leftRefractionFramesSinceRedraw: Int
    get() = offscreenState.leftRefractionFramesSinceRedraw
    set(value) {
        offscreenState.leftRefractionFramesSinceRedraw = value
    }
internal var WorldRenderer.rightRefractionTargetValid: Boolean
    get() = offscreenState.rightRefractionTargetValid
    set(value) {
        offscreenState.rightRefractionTargetValid = value
    }
internal var WorldRenderer.rightRefractionWasActive: Boolean
    get() = offscreenState.rightRefractionWasActive
    set(value) {
        offscreenState.rightRefractionWasActive = value
    }
internal var WorldRenderer.rightRefractionLastPose: CameraPose?
    get() = offscreenState.rightRefractionLastPose
    set(value) {
        offscreenState.rightRefractionLastPose = value
    }
internal var WorldRenderer.rightRefractionFramesSinceRedraw: Int
    get() = offscreenState.rightRefractionFramesSinceRedraw
    set(value) {
        offscreenState.rightRefractionFramesSinceRedraw = value
    }
internal var WorldRenderer.stereoRefractionWidth: Int
    get() = offscreenState.stereoRefractionWidth
    set(value) {
        offscreenState.stereoRefractionWidth = value
    }
internal var WorldRenderer.stereoRefractionHeight: Int
    get() = offscreenState.stereoRefractionHeight
    set(value) {
        offscreenState.stereoRefractionHeight = value
    }
internal var WorldRenderer.lastFrameOffscreenProjectorShadowSlots: Int
    get() = offscreenState.lastFrameOffscreenProjectorShadowSlots
    set(value) {
        offscreenState.lastFrameOffscreenProjectorShadowSlots = value
    }
internal var WorldRenderer.lastFrameOffscreenLocalProbeSceneRedraw: Boolean
    get() = offscreenState.lastFrameOffscreenLocalProbeSceneRedraw
    set(value) {
        offscreenState.lastFrameOffscreenLocalProbeSceneRedraw = value
    }
internal var WorldRenderer.lastFrameOffscreenMirrorRedraw: Boolean
    get() = offscreenState.lastFrameOffscreenMirrorRedraw
    set(value) {
        offscreenState.lastFrameOffscreenMirrorRedraw = value
    }
internal var WorldRenderer.lastFrameOffscreenWaterReflectionRedraw: Boolean
    get() = offscreenState.lastFrameOffscreenWaterReflectionRedraw
    set(value) {
        offscreenState.lastFrameOffscreenWaterReflectionRedraw = value
    }
internal var WorldRenderer.lastFrameOffscreenRefractionPasses: Int
    get() = offscreenState.lastFrameOffscreenRefractionPasses
    set(value) {
        offscreenState.lastFrameOffscreenRefractionPasses = value
    }
internal var WorldRenderer.lastFrameOffscreenSceneDepthRedraw: Boolean
    get() = offscreenState.lastFrameOffscreenSceneDepthRedraw
    set(value) {
        offscreenState.lastFrameOffscreenSceneDepthRedraw = value
    }
