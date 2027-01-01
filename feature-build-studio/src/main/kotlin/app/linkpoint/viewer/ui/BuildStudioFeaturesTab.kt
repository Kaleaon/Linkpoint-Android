package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.PathfindingLinkset
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.net.Caps
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LIGHT_DEFAULT_CUTOFF
import app.linkpoint.core.scene.LIGHT_DEFAULT_FALLOFF
import app.linkpoint.core.scene.LIGHT_DEFAULT_RADIUS
import app.linkpoint.core.scene.LIGHT_MAX_CUTOFF
import app.linkpoint.core.scene.LIGHT_MAX_FALLOFF
import app.linkpoint.core.scene.LIGHT_MAX_RADIUS
import app.linkpoint.core.scene.LIGHT_MIN_CUTOFF
import app.linkpoint.core.scene.LIGHT_MIN_FALLOFF
import app.linkpoint.core.scene.LIGHT_MIN_RADIUS
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.REFLECTION_PROBE_MAX_AMBIANCE
import app.linkpoint.core.scene.REFLECTION_PROBE_MIN_AMBIANCE
import app.linkpoint.core.scene.REFLECTION_PROBE_MIN_CLIP_DISTANCE
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Pure JVM logic helpers for the Build Studio Features tab (point light, light projector,
 * flexible path, and physics shape / extra physics).
 */
object BuildStudioFeaturesLogic {
    const val UNKNOWN_VALUE = "—"

    const val PROJECTOR_MIN_FOV = 0f
    const val PROJECTOR_MAX_FOV = 3f
    const val PROJECTOR_MIN_FOCUS = -20f
    const val PROJECTOR_MAX_FOCUS = 20f
    const val PROJECTOR_MIN_AMBIANCE = 0f
    const val PROJECTOR_MAX_AMBIANCE = 1f

    const val FLEX_MIN_SOFTNESS = 0
    const val FLEX_MAX_SOFTNESS = 3
    const val FLEX_MIN_GRAVITY = -10f
    const val FLEX_MAX_GRAVITY = 10f
    const val FLEX_MIN_DRAG = 0f
    const val FLEX_MAX_DRAG = 10f
    const val FLEX_MIN_WIND = 0f
    const val FLEX_MAX_WIND = 10f
    const val FLEX_MIN_TENSION = 0f
    const val FLEX_MAX_TENSION = 10f
    const val FLEX_MIN_FORCE = -10f
    const val FLEX_MAX_FORCE = 10f

    const val REFLECTION_PROBE_UI_MIN_AMBIANCE = REFLECTION_PROBE_MIN_AMBIANCE
    const val REFLECTION_PROBE_UI_MAX_AMBIANCE = 1f
    const val REFLECTION_PROBE_MAX_CLIP_DISTANCE = 1024f

    enum class ReflectionProbeUpdateMode(
        val isDynamic: Boolean,
        val isMirror: Boolean,
    ) {
        STATIC(isDynamic = false, isMirror = false),
        DYNAMIC(isDynamic = true, isMirror = false),
        MIRROR(isDynamic = false, isMirror = true),
        DYNAMIC_MIRROR(isDynamic = true, isMirror = true),
        ;

        companion object {
            fun fromParams(params: ReflectionProbeParams): ReflectionProbeUpdateMode = when {
                params.isDynamic && params.isMirror -> DYNAMIC_MIRROR
                params.isDynamic -> DYNAMIC
                params.isMirror -> MIRROR
                else -> STATIC
            }
        }
    }

    val DEFAULT_BUILD_LIGHT = LightParams(
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        intensity = 1f,
        radius = LIGHT_DEFAULT_RADIUS,
        falloff = LIGHT_DEFAULT_FALLOFF,
        cutoff = LIGHT_DEFAULT_CUTOFF,
    )

    /**
     * Determines whether the current resident has modify permission for the selected object.
     * Delegates to [ObjectPermissionsLogic.canModifyObject] so UI tabs and `ViewerSession`
     * share one permission rule.
     */
    fun canModifyObject(
        inspectInfo: ObjectPropertiesInfo?,
        agentId: UUID?,
        activeGroupId: UUID?,
    ): Boolean = ObjectPermissionsLogic.canModifyObject(inspectInfo, agentId, activeGroupId)

    /** Parse a locale-formatted decimal and clamp it to `[min, max]`, returning null on invalid text. */
    fun parseClampedFloat(
        raw: String,
        min: Float,
        max: Float,
        locale: Locale = Locale.getDefault(),
    ): Float? = LocaleFormatters.parseFloat(raw, locale)?.coerceIn(min, max)

    /** Build clamped [LightParams]. */
    fun buildLightParams(
        r: Float,
        g: Float,
        b: Float,
        intensity: Float,
        radius: Float,
        falloff: Float,
        cutoff: Float,
    ): LightParams = LightParams(
        colorR = r.coerceIn(0f, 1f),
        colorG = g.coerceIn(0f, 1f),
        colorB = b.coerceIn(0f, 1f),
        intensity = intensity.coerceIn(0f, 1f),
        radius = radius.coerceIn(LIGHT_MIN_RADIUS, LIGHT_MAX_RADIUS),
        falloff = falloff.coerceIn(LIGHT_MIN_FALLOFF, LIGHT_MAX_FALLOFF),
        cutoff = cutoff.coerceIn(LIGHT_MIN_CUTOFF, LIGHT_MAX_CUTOFF),
    )

    /** Build clamped [LightImageParams] if [textureUuidRaw] parses to a non-null UUID. */
    fun buildLightImageParams(
        textureUuidRaw: String,
        fov: Float,
        focus: Float,
        ambiance: Float,
    ): LightImageParams? {
        val uuid = BuildStudioTextureLogic.parseRequiredUuid(textureUuidRaw) ?: return null
        if (uuid.mostSignificantBits == 0L && uuid.leastSignificantBits == 0L) return null
        return LightImageParams(
            texture = uuid,
            fov = fov.coerceIn(PROJECTOR_MIN_FOV, PROJECTOR_MAX_FOV),
            focus = focus.coerceIn(PROJECTOR_MIN_FOCUS, PROJECTOR_MAX_FOCUS),
            ambiance = ambiance.coerceIn(PROJECTOR_MIN_AMBIANCE, PROJECTOR_MAX_AMBIANCE),
        )
    }

    /** Build clamped [FlexibleParams] from slider states and locale-formatted force X/Y/Z strings. */
    fun buildFlexibleParams(
        softness: Int,
        gravity: Float,
        drag: Float,
        wind: Float,
        tension: Float,
        forceXRaw: String,
        forceYRaw: String,
        forceZRaw: String,
        locale: Locale = Locale.getDefault(),
    ): FlexibleParams? {
        val fx = parseClampedFloat(forceXRaw, FLEX_MIN_FORCE, FLEX_MAX_FORCE, locale) ?: return null
        val fy = parseClampedFloat(forceYRaw, FLEX_MIN_FORCE, FLEX_MAX_FORCE, locale) ?: return null
        val fz = parseClampedFloat(forceZRaw, FLEX_MIN_FORCE, FLEX_MAX_FORCE, locale) ?: return null
        return FlexibleParams(
            softness = softness.coerceIn(FLEX_MIN_SOFTNESS, FLEX_MAX_SOFTNESS),
            gravity = gravity.coerceIn(FLEX_MIN_GRAVITY, FLEX_MAX_GRAVITY),
            drag = drag.coerceIn(FLEX_MIN_DRAG, FLEX_MAX_DRAG),
            wind = wind.coerceIn(FLEX_MIN_WIND, FLEX_MAX_WIND),
            tension = tension.coerceIn(FLEX_MIN_TENSION, FLEX_MAX_TENSION),
            force = Vec3(fx, fy, fz),
        )
    }

    /** Build clamped [ObjectPhysicsData] from shape type and locale-formatted numeric fields. */
    fun buildPhysicsData(
        shapeType: Int,
        densityRaw: String,
        frictionRaw: String,
        restitutionRaw: String,
        gravityRaw: String,
        locale: Locale = Locale.getDefault(),
    ): ObjectPhysicsData? {
        val density = parseClampedFloat(
            densityRaw,
            ObjectPhysicsData.MIN_DENSITY,
            ObjectPhysicsData.MAX_DENSITY,
            locale,
        ) ?: return null
        val friction = parseClampedFloat(
            frictionRaw,
            ObjectPhysicsData.MIN_FRICTION,
            ObjectPhysicsData.MAX_FRICTION,
            locale,
        ) ?: return null
        val restitution = parseClampedFloat(
            restitutionRaw,
            ObjectPhysicsData.MIN_RESTITUTION,
            ObjectPhysicsData.MAX_RESTITUTION,
            locale,
        ) ?: return null
        val gravity = parseClampedFloat(
            gravityRaw,
            ObjectPhysicsData.MIN_GRAVITY_MULTIPLIER,
            ObjectPhysicsData.MAX_GRAVITY_MULTIPLIER,
            locale,
        ) ?: return null
        return ObjectPhysicsData(
            physicsShapeType = shapeType,
            density = density,
            friction = friction,
            restitution = restitution,
            gravityMultiplier = gravity,
        ).clamped()
    }

    /** Reflection probes are disabled on mesh objects, matching Official Second Life Viewer. */
    fun canEnableReflectionProbe(obj: SimObject): Boolean = obj.sculpt?.kind != SculptKind.MESH

    /** Animated Mesh can only be toggled on a connected, modifiable root object. */
    fun canEditAnimesh(
        obj: SimObject,
        canModify: Boolean,
        isConnected: Boolean,
    ): Boolean = isConnected && canModify && obj.parentId == 0L

    /**
     * Build clamped [ReflectionProbeParams] from UI state and locale-formatted near-clip text.
     * Returns `null` when [ambiance] is non-finite or [clipDistanceRaw] cannot be parsed.
     */
    fun buildReflectionProbeParams(
        ambiance: Float,
        clipDistanceRaw: String,
        isBox: Boolean,
        updateMode: ReflectionProbeUpdateMode,
        locale: Locale = Locale.getDefault(),
    ): ReflectionProbeParams? {
        if (!ambiance.isFinite()) return null
        val clipDistance = parseClampedFloat(
            clipDistanceRaw,
            REFLECTION_PROBE_MIN_CLIP_DISTANCE,
            REFLECTION_PROBE_MAX_CLIP_DISTANCE,
            locale,
        ) ?: return null
        return ReflectionProbeParams(
            ambiance = ambiance.coerceIn(REFLECTION_PROBE_MIN_AMBIANCE, REFLECTION_PROBE_MAX_AMBIANCE),
            clipDistance = clipDistance,
            isBox = isBox,
            isDynamic = updateMode.isDynamic,
            isMirror = updateMode.isMirror,
        )
    }
}

@Composable
fun BuildStudioFeaturesTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectPropertiesInfo?,
    inventoryState: InventoryState = InventoryState(),
    capabilities: Map<String, String>,
    isConnected: Boolean = backend.canMutate,
    rlvaAllowsEdit: Boolean = true,
    host: ViewerHost? = null,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit = { _, _, _ -> },
    onStatus: (String, Boolean) -> Unit,
    onRecordFeatureEdit: (BuildFeaturesSnapshot, BuildFeaturesSnapshot) -> Unit = { _, _ -> },
    assetDisplayNames: Map<UUID, String> = emptyMap(),
    colorSampler: BuildStudioColorSamplerState? = null,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val isOfflineLocked = !backend.isLiveSession && backend.isObjectLocked(selectedObject.localId)
    val canModify = remember(inspectInfo, backend.isLiveSession, backend.selfId, backend.activeGroupId, isOfflineLocked, rlvaAllowsEdit) {
        if (!backend.isLiveSession) {
            !isOfflineLocked
        } else {
            rlvaAllowsEdit && BuildStudioFeaturesLogic.canModifyObject(inspectInfo, backend.selfId, backend.activeGroupId)
        }
    }
    val canEdit = isConnected && canModify

    val readOnlyMsg = viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object.")
    val invalidNumberMsg = viewerStringResource("world_build_studio_features_invalid_number", "Enter a valid number before applying.")
    val invalidUuidMsg = stringResource(BuildStudioR.string.world_build_studio_invalid_uuid_error)
    val lightUpdatedMsg = stringResource(BuildStudioR.string.world_build_studio_features_light_updated)
    val lightDisabledMsg = stringResource(BuildStudioR.string.world_build_studio_features_light_disabled)
    val projectorUpdatedMsg = stringResource(BuildStudioR.string.world_build_studio_features_projector_updated)
    val projectorClearedMsg = stringResource(BuildStudioR.string.world_build_studio_features_projector_cleared)
    val projectorPickerTitle = stringResource(BuildStudioR.string.world_build_studio_features_projector_picker_title)
    val flexibleUpdatedMsg = stringResource(BuildStudioR.string.world_build_studio_features_flexible_updated)
    val flexibleDisabledMsg = stringResource(BuildStudioR.string.world_build_studio_features_flexible_disabled)
    val physicsUpdatedMsg = stringResource(BuildStudioR.string.world_build_studio_features_physics_updated)
    val physicalMaterialUpdatedMsg = viewerStringResource("world_build_studio_features_physics_material_updated", "Physical material updated")
    val probeUpdatedMsg = stringResource(BuildStudioR.string.world_build_studio_features_probe_updated)
    val probeDisabledMsg = stringResource(BuildStudioR.string.world_build_studio_features_probe_disabled)
    val animeshEnabledMsg = stringResource(BuildStudioR.string.world_build_studio_features_animesh_enabled)
    val animeshDisabledMsg = stringResource(BuildStudioR.string.world_build_studio_features_animesh_disabled)
    val pathfindingUpdatedMsg = stringResource(BuildStudioR.string.world_build_studio_features_pathfinding_updated)
    val pathfindingContext = LocalContext.current
    val pathfindingScope = rememberCoroutineScope()

    var localFeedback by remember(selectedObject.localId) {
        mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
    }

    fun reportFeedback(message: String, isError: Boolean = false) {
        localFeedback = if (isError) AsyncActionFeedback.Error(message) else AsyncActionFeedback.Success(message)
        onStatus(message, isError)
    }

    // ---- Point Light state ----
    val initialLight = selectedObject.light
    var committedLight by remember(selectedObject.localId, initialLight) {
        mutableStateOf(initialLight)
    }
    val initialProjector = selectedObject.lightImage
    var committedProjector by remember(selectedObject.localId, initialProjector) {
        mutableStateOf(initialProjector)
    }
    val initialFlexible = selectedObject.flexible
    var committedFlexible by remember(selectedObject.localId, initialFlexible) {
        mutableStateOf(initialFlexible)
    }
    var fetchedPhysics by remember(selectedObject.localId, selectedObject.physicsData) {
        mutableStateOf(selectedObject.physicsData)
    }
    val initialReflectionProbe = selectedObject.reflectionProbe
    var committedReflectionProbe by remember(selectedObject.localId, initialReflectionProbe) {
        mutableStateOf(initialReflectionProbe)
    }
    val initialAnimesh = selectedObject.isAnimesh
    var committedAnimesh by remember(selectedObject.localId, initialAnimesh) {
        mutableStateOf(initialAnimesh)
    }
    val initialPhysicalMaterial = selectedObject.physicalMaterial and PhysicalMaterial.MASK
    var committedPhysicalMaterial by remember(selectedObject.localId, initialPhysicalMaterial) {
        mutableIntStateOf(initialPhysicalMaterial)
    }

    fun currentFeaturesSnapshot(): BuildFeaturesSnapshot = BuildFeaturesSnapshot(
        light = committedLight,
        lightImage = committedProjector,
        flexible = committedFlexible,
        physicsData = fetchedPhysics ?: ObjectPhysicsData(),
        reflectionProbe = committedReflectionProbe,
        isAnimesh = committedAnimesh,
        physicalMaterial = committedPhysicalMaterial,
    )

    val selectedObjectId = selectedObject.localId
    val resolvedLight = initialLight ?: BuildStudioFeaturesLogic.DEFAULT_BUILD_LIGHT
    var lightEnabled by remember(selectedObjectId, initialLight != null) { mutableStateOf(initialLight != null) }
    var lightR by remember(selectedObjectId, initialLight) { mutableFloatStateOf(resolvedLight.colorR) }
    var lightG by remember(selectedObjectId, initialLight) { mutableFloatStateOf(resolvedLight.colorG) }
    var lightB by remember(selectedObjectId, initialLight) { mutableFloatStateOf(resolvedLight.colorB) }
    var lightIntensity by remember(selectedObjectId, initialLight) { mutableFloatStateOf(resolvedLight.intensity) }
    var lightRadius by remember(selectedObjectId, initialLight) { mutableFloatStateOf(resolvedLight.radius) }
    var lightFalloff by remember(selectedObjectId, initialLight) { mutableFloatStateOf(resolvedLight.falloff) }
    var lightCutoff by remember(selectedObjectId, initialLight) { mutableFloatStateOf(resolvedLight.cutoff) }

    fun commitLight(enabled: Boolean) {
        val nextParams = if (enabled) {
            BuildStudioFeaturesLogic.buildLightParams(
                r = lightR,
                g = lightG,
                b = lightB,
                intensity = lightIntensity,
                radius = lightRadius,
                falloff = lightFalloff,
                cutoff = lightCutoff,
            )
        } else {
            null
        }
        val before = currentFeaturesSnapshot()
        if (backend.updateObjectLight(selectedObject.localId, nextParams, onError = { reportFeedback(it, isError = true) })) {
            lightEnabled = enabled
            committedLight = nextParams
            onRecordFeatureEdit(before, before.copy(light = nextParams))
            reportFeedback(if (enabled) lightUpdatedMsg else lightDisabledMsg)
        }
    }

    // ---- Light Projector state ----
    val resolvedProjector = initialProjector ?: LightImageParams.DEFAULT
    val initialProjectorUuid = initialProjector?.takeIf { it.isSpotlight }?.texture?.toString().orEmpty()
    var projectorUuid by remember(selectedObjectId, initialProjector) {
        mutableStateOf(initialProjectorUuid)
    }
    var projectorUuidError by remember(selectedObjectId, initialProjector) {
        mutableStateOf<String?>(null)
    }
    var projectorFov by remember(selectedObjectId, initialProjector) {
        mutableFloatStateOf(resolvedProjector.fov)
    }
    var projectorFocus by remember(selectedObjectId, initialProjector) {
        mutableFloatStateOf(resolvedProjector.focus)
    }
    var projectorAmbiance by remember(selectedObjectId, initialProjector) {
        mutableFloatStateOf(resolvedProjector.ambiance)
    }

    fun commitProjector(uuidOverride: String = projectorUuid) {
        val params = BuildStudioFeaturesLogic.buildLightImageParams(
            textureUuidRaw = uuidOverride,
            fov = projectorFov,
            focus = projectorFocus,
            ambiance = projectorAmbiance,
        )
        if (params == null) {
            projectorUuidError = invalidUuidMsg
            reportFeedback(invalidUuidMsg, isError = true)
            return
        }
        projectorUuidError = null
        val before = currentFeaturesSnapshot()
        if (backend.updateObjectLightImage(selectedObject.localId, params, onError = { reportFeedback(it, isError = true) })) {
            committedProjector = params
            onRecordFeatureEdit(before, before.copy(lightImage = params))
            reportFeedback(projectorUpdatedMsg)
        }
    }

    // ---- Flexible Path state ----
    val resolvedFlexible = initialFlexible ?: FlexibleParams()
    val resolvedFlexForce = resolvedFlexible.force
    var flexibleEnabled by remember(selectedObjectId, selectedObject.hasFlexible) {
        mutableStateOf(selectedObject.hasFlexible || initialFlexible != null)
    }
    var flexSoftness by remember(selectedObjectId, initialFlexible) {
        mutableIntStateOf(resolvedFlexible.softness)
    }
    var flexGravity by remember(selectedObjectId, initialFlexible) {
        mutableFloatStateOf(resolvedFlexible.gravity)
    }
    var flexDrag by remember(selectedObjectId, initialFlexible) {
        mutableFloatStateOf(resolvedFlexible.drag)
    }
    var flexWind by remember(selectedObjectId, initialFlexible) {
        mutableFloatStateOf(resolvedFlexible.wind)
    }
    var flexTension by remember(selectedObjectId, initialFlexible) {
        mutableFloatStateOf(resolvedFlexible.tension)
    }
    var flexForceX by remember(selectedObjectId, initialFlexible) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(resolvedFlexForce.x.toDouble(), 2))
    }
    var flexForceY by remember(selectedObjectId, initialFlexible) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(resolvedFlexForce.y.toDouble(), 2))
    }
    var flexForceZ by remember(selectedObjectId, initialFlexible) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(resolvedFlexForce.z.toDouble(), 2))
    }
    var flexForceError by remember(selectedObjectId, initialFlexible) { mutableStateOf(false) }

    fun commitFlexible(enabled: Boolean) {
        val before = currentFeaturesSnapshot()
        if (!enabled) {
            if (backend.updateObjectFlexible(selectedObject.localId, null, onError = { reportFeedback(it, isError = true) })) {
                flexibleEnabled = false
                flexForceError = false
                committedFlexible = null
                onRecordFeatureEdit(before, before.copy(flexible = null))
                reportFeedback(flexibleDisabledMsg)
            }
            return
        }
        val params = BuildStudioFeaturesLogic.buildFlexibleParams(
            softness = flexSoftness,
            gravity = flexGravity,
            drag = flexDrag,
            wind = flexWind,
            tension = flexTension,
            forceXRaw = flexForceX,
            forceYRaw = flexForceY,
            forceZRaw = flexForceZ,
        )
        if (params == null) {
            flexForceError = true
            reportFeedback(invalidNumberMsg, isError = true)
            return
        }
        flexForceError = false
        if (backend.updateObjectFlexible(selectedObject.localId, params, onError = { reportFeedback(it, isError = true) })) {
            flexibleEnabled = true
            committedFlexible = params
            onRecordFeatureEdit(before, before.copy(flexible = params))
            reportFeedback(flexibleUpdatedMsg)
        }
    }

    // ---- Pathfinding Linkset state ----
    val hasPathfindingCaps = !capabilities[Caps.CAP_RETRIEVE_NAV_MESH_SRC].isNullOrBlank() &&
        !capabilities[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES].isNullOrBlank()
    val isRootObject = selectedObject.parentId == 0L
    var fetchedPathfinding by remember(selectedObjectId) { mutableStateOf<PathfindingLinkset?>(null) }
    var pathfindingCanModifyNavMesh by remember(selectedObjectId, hasPathfindingCaps, isConnected) {
        mutableStateOf(false)
    }
    var pathfindingSaving by remember(selectedObjectId) { mutableStateOf(false) }

    LaunchedEffect(selectedObject.localId, selectedObject.fullId, isConnected, hasPathfindingCaps) {
        val fullId = selectedObject.fullId
        if (isConnected && hasPathfindingCaps && fullId != null) {
            try {
                pathfindingCanModifyNavMesh = backend.requestPathfindingCanModifyNavMesh()
                fetchedPathfinding = backend.requestObjectPathfinding(fullId)
            } catch (e: CancellationException) {
                throw e
            }
        } else {
            pathfindingCanModifyNavMesh = false
            fetchedPathfinding = null
        }
    }

    val canEditPathfinding = isConnected &&
        canModify &&
        isRootObject &&
        hasPathfindingCaps &&
        pathfindingCanModifyNavMesh &&
        !pathfindingSaving &&
        selectedObject.fullId != null

    fun commitPathfindingUseType(nextType: PathfindingLinksetUseType) {
        val fullId = selectedObject.fullId ?: return
        if (!canEditPathfinding || pathfindingSaving) return
        pathfindingSaving = true
        val _ = pathfindingScope.launch {
            try {
                val ok = backend.updateObjectPathfinding(
                    objectId = fullId,
                    useType = nextType,
                    walkability = fetchedPathfinding?.walkability,
                    onError = { msg ->
                        val reason = host?.session?.pathfindingState?.value?.lastErrorReason
                        val resolved = resolveBuildStudioPathfindingErrorMessage(msg, reason, pathfindingContext)
                        reportFeedback(resolved, isError = true)
                    },
                )
                if (ok) {
                    fetchedPathfinding = (fetchedPathfinding ?: PathfindingLinkset(objectId = fullId))
                        .copy(useType = nextType)
                    reportFeedback(pathfindingUpdatedMsg)
                }
            } finally {
                pathfindingSaving = false
            }
        }
    }

    // ---- Physics state ----
    val hasPhysicsCap = !capabilities["GetObjectPhysicsData"].isNullOrBlank()
    val resolvedPhysics = fetchedPhysics ?: ObjectPhysicsData()
    var physicsShapeType by remember(selectedObjectId, fetchedPhysics) {
        mutableIntStateOf(resolvedPhysics.physicsShapeType)
    }
    var densityText by remember(selectedObjectId, fetchedPhysics) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal(
                resolvedPhysics.density.toDouble(),
                1,
            ),
        )
    }
    var frictionText by remember(selectedObjectId, fetchedPhysics) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal(
                resolvedPhysics.friction.toDouble(),
                2,
            ),
        )
    }
    var restitutionText by remember(selectedObjectId, fetchedPhysics) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal(
                resolvedPhysics.restitution.toDouble(),
                2,
            ),
        )
    }
    var gravityMultText by remember(selectedObjectId, fetchedPhysics) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal(
                resolvedPhysics.gravityMultiplier.toDouble(),
                2,
            ),
        )
    }
    var physicsNumberError by remember(selectedObjectId, fetchedPhysics) { mutableStateOf(false) }

    LaunchedEffect(selectedObject.localId, selectedObject.fullId, isConnected, hasPhysicsCap) {
        val fullId = selectedObject.fullId
        if (isConnected && (hasPhysicsCap || !backend.isLiveSession) && fullId != null) {
            try {
                val loaded = backend.requestObjectPhysicsData(fullId)
                if (loaded != null) {
                    fetchedPhysics = loaded
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    fun commitPhysics(shapeOverride: Int = physicsShapeType) {
        val data = BuildStudioFeaturesLogic.buildPhysicsData(
            shapeType = shapeOverride,
            densityRaw = densityText,
            frictionRaw = frictionText,
            restitutionRaw = restitutionText,
            gravityRaw = gravityMultText,
        )
        if (data == null) {
            physicsNumberError = true
            reportFeedback(invalidNumberMsg, isError = true)
            return
        }
        physicsNumberError = false
        val before = currentFeaturesSnapshot()
        if (backend.updateObjectPhysics(selectedObject.localId, data, onError = { reportFeedback(it, isError = true) })) {
            physicsShapeType = data.physicsShapeType
            fetchedPhysics = data
            onRecordFeatureEdit(before, before.copy(physicsData = data))
            reportFeedback(physicsUpdatedMsg)
        }
    }

    fun commitPhysicalMaterial(materialCode: Int) {
        val normalized = materialCode and PhysicalMaterial.MASK
        val before = currentFeaturesSnapshot()
        if (backend.updateObjectMaterial(selectedObject.localId, normalized, onError = { reportFeedback(it, isError = true) })) {
            committedPhysicalMaterial = normalized
            onRecordFeatureEdit(before, before.copy(physicalMaterial = normalized))
            reportFeedback(physicalMaterialUpdatedMsg)
        }
    }

    // ---- Reflection Probe state ----
    val canEditReflectionProbe = canEdit && BuildStudioFeaturesLogic.canEnableReflectionProbe(selectedObject)
    val resolvedProbe = initialReflectionProbe ?: ReflectionProbeParams.DEFAULT
    var probeEnabled by remember(selectedObjectId, initialReflectionProbe != null) {
        mutableStateOf(initialReflectionProbe != null)
    }
    var probeIsBox by remember(selectedObjectId, initialReflectionProbe) {
        mutableStateOf(resolvedProbe.isBox)
    }
    var probeUpdateMode by remember(selectedObjectId, initialReflectionProbe) {
        mutableStateOf(BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.fromParams(resolvedProbe))
    }
    var probeAmbiance by remember(selectedObjectId, initialReflectionProbe) {
        mutableFloatStateOf(
            resolvedProbe.ambiance.coerceIn(
                BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MIN_AMBIANCE,
                BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MAX_AMBIANCE,
            ),
        )
    }
    var probeNearClipText by remember(selectedObjectId, initialReflectionProbe) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(resolvedProbe.clipDistance.toDouble(), 2))
    }
    var probeClipError by remember(selectedObjectId, initialReflectionProbe) {
        mutableStateOf(false)
    }

    fun commitReflectionProbe(
        enabled: Boolean,
        isBoxOverride: Boolean = probeIsBox,
        updateModeOverride: BuildStudioFeaturesLogic.ReflectionProbeUpdateMode = probeUpdateMode,
    ) {
        val before = currentFeaturesSnapshot()
        if (!enabled) {
            if (backend.updateObjectReflectionProbe(selectedObject.localId, null, onError = { reportFeedback(it, isError = true) })) {
                probeEnabled = false
                probeClipError = false
                committedReflectionProbe = null
                onRecordFeatureEdit(before, before.copy(reflectionProbe = null))
                reportFeedback(probeDisabledMsg)
            }
            return
        }
        val params = BuildStudioFeaturesLogic.buildReflectionProbeParams(
            ambiance = probeAmbiance,
            clipDistanceRaw = probeNearClipText,
            isBox = isBoxOverride,
            updateMode = updateModeOverride,
        )
        if (params == null) {
            probeClipError = true
            reportFeedback(invalidNumberMsg, isError = true)
            return
        }
        probeClipError = false
        if (backend.updateObjectReflectionProbe(selectedObject.localId, params, onError = { reportFeedback(it, isError = true) })) {
            probeEnabled = true
            probeIsBox = params.isBox
            probeUpdateMode = BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.fromParams(params)
            committedReflectionProbe = params
            onRecordFeatureEdit(before, before.copy(reflectionProbe = params))
            reportFeedback(probeUpdatedMsg)
        }
    }

    // ---- Animated Mesh state ----
    val canEditAnimesh = BuildStudioFeaturesLogic.canEditAnimesh(selectedObject, canModify, isConnected)
    var animeshEnabled by remember(selectedObjectId, initialAnimesh) {
        mutableStateOf(initialAnimesh)
    }

    fun commitAnimesh(enabled: Boolean) {
        val before = currentFeaturesSnapshot()
        if (backend.updateObjectAnimesh(selectedObject.localId, enabled, onError = { reportFeedback(it, isError = true) })) {
            animeshEnabled = enabled
            committedAnimesh = enabled
            onRecordFeatureEdit(before, before.copy(isAnimesh = enabled))
            reportFeedback(if (enabled) animeshEnabledMsg else animeshDisabledMsg)
        }
    }

    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("build_features_tab"),
        verticalArrangement = Arrangement.spacedBy(look.sectionCardStackSpacing),
    ) {
        val bannerFeedback = when {
            !isConnected -> AsyncActionFeedback.Error(backend.disconnectedMessage)
            !canModify -> AsyncActionFeedback.Error(readOnlyMsg)
            else -> localFeedback
        }
        LinkpointInlineStatusBanner(
            feedback = bannerFeedback,
            onDismiss = if (isConnected && canModify && localFeedback !is AsyncActionFeedback.Idle) {
                { localFeedback = AsyncActionFeedback.Idle }
            } else {
                null
            },
            testTag = "features_status_banner",
        )

        // ---- 1. Reflection Probe ----
        val probeExpanded = sectionState.isExpanded(BuildStudioSectionIds.FEATURES_REFLECTION_PROBE)
        BuildStudioReflectionProbeCard(
            probeEnabled = probeEnabled,
            probeIsBox = probeIsBox,
            probeUpdateMode = probeUpdateMode,
            probeAmbiance = probeAmbiance,
            probeNearClipText = probeNearClipText,
            probeClipError = probeClipError,
            invalidNumberMsg = invalidNumberMsg,
            canEditProbe = canEditReflectionProbe,
            isMeshObject = !BuildStudioFeaturesLogic.canEnableReflectionProbe(selectedObject),
            host = host,
            onToggleEnabled = { next -> commitReflectionProbe(next) },
            onSelectBox = { isBox ->
                probeIsBox = isBox
                commitReflectionProbe(enabled = true, isBoxOverride = isBox)
            },
            onSelectUpdateMode = { mode ->
                probeUpdateMode = mode
                commitReflectionProbe(enabled = true, updateModeOverride = mode)
            },
            onAmbianceChange = { probeAmbiance = it },
            onAmbianceCommit = { commitReflectionProbe(enabled = true) },
            onNearClipChange = {
                probeNearClipText = it
                probeClipError = false
            },
            onApplyNearClip = { commitReflectionProbe(enabled = true) },
            expanded = probeExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.FEATURES_REFLECTION_PROBE) },
            hasActiveOverride = probeEnabled,
        )

        // ---- 2. Animated Mesh ----
        val animeshExpanded = sectionState.isExpanded(BuildStudioSectionIds.FEATURES_ANIMESH)
        ThemedAccordionSection(
            title = stringResource(BuildStudioR.string.world_build_studio_features_section_animesh),
            expanded = animeshExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.FEATURES_ANIMESH) },
            hasActiveOverride = !animeshExpanded && animeshEnabled,
            activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.FEATURES_ANIMESH),
            containerModifier = Modifier
                .fillMaxWidth()
                .testTag("features_animesh_card"),
            modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_ANIMESH)),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_features_animesh_enable),
                    checked = animeshEnabled,
                    enabled = canEditAnimesh,
                    onCheckedChange = { next -> commitAnimesh(next) },
                    modifier = Modifier.testTag("features_animesh_toggle"),
                )
                Text(
                    text = stringResource(
                        if (selectedObject.parentId != 0L) {
                            ViewerResourceBridge.stringResByName("world_build_studio_features_animesh_child_disabled", "Animated Mesh can only be toggled on the root object.")
                        } else {
                            BuildStudioR.string.world_build_studio_features_animesh_root_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_animesh_note"),
                )
            }
        }

        // ---- 3. Point Light ----
        val lightExpanded = sectionState.isExpanded(BuildStudioSectionIds.FEATURES_POINT_LIGHT)
        ThemedAccordionSection(
            title = stringResource(BuildStudioR.string.world_build_studio_features_section_light),
            expanded = lightExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.FEATURES_POINT_LIGHT) },
            hasActiveOverride = !lightExpanded && lightEnabled,
            activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.FEATURES_POINT_LIGHT),
            containerModifier = Modifier
                .fillMaxWidth()
                .testTag("features_light_card"),
            modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_POINT_LIGHT)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_features_light_enable),
                    checked = lightEnabled,
                    enabled = canEdit,
                    onCheckedChange = { next -> commitLight(next) },
                    modifier = Modifier.testTag("features_light_toggle"),
                )
                if (lightEnabled) {
                    PbrColorCard(
                        title = stringResource(BuildStudioR.string.world_build_studio_features_light_color),
                        r = lightR,
                        g = lightG,
                        b = lightB,
                        enabled = canEdit,
                        onRChange = { lightR = it },
                        onGChange = { lightG = it },
                        onBChange = { lightB = it },
                        onCommit = { commitLight(true) },
                        testTagPrefix = "features_light_color",
                        colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
                        colorSampler = colorSampler,
                        embeddedInAccordion = true,
                        onApplySampledColor = { rgb ->
                            lightR = rgb[0]
                            lightG = rgb[1]
                            lightB = rgb[2]
                            commitLight(true)
                        },
                    )
                    ThemedLabeledSlider(
                        label = stringResource(BuildStudioR.string.world_build_studio_features_light_intensity),
                        value = lightIntensity,
                        onValueChange = { lightIntensity = it },
                        valueRange = 0f..1f,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                        onValueChangeFinished = { commitLight(true) },
                        modifier = Modifier.testTag("features_light_intensity"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(BuildStudioR.string.world_build_studio_features_light_radius),
                        value = lightRadius,
                        onValueChange = { lightRadius = it },
                        valueRange = LIGHT_MIN_RADIUS..LIGHT_MAX_RADIUS,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatMeters(it) },
                        onValueChangeFinished = { commitLight(true) },
                        modifier = Modifier.testTag("features_light_radius"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(BuildStudioR.string.world_build_studio_features_light_falloff),
                        value = lightFalloff,
                        onValueChange = { lightFalloff = it },
                        valueRange = LIGHT_MIN_FALLOFF..LIGHT_MAX_FALLOFF,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                        onValueChangeFinished = { commitLight(true) },
                        modifier = Modifier.testTag("features_light_falloff"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(BuildStudioR.string.world_build_studio_features_light_cutoff),
                        value = lightCutoff,
                        onValueChange = { lightCutoff = it },
                        valueRange = LIGHT_MIN_CUTOFF..LIGHT_MAX_CUTOFF,
                        enabled = canEdit,
                        valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 0)}°" },
                        onValueChangeFinished = { commitLight(true) },
                        modifier = Modifier.testTag("features_light_cutoff"),
                    )
                }
            }
        }

        // ---- 4. Light Projector ----
        val projectorExpanded = sectionState.isExpanded(BuildStudioSectionIds.FEATURES_LIGHT_PROJECTOR)
        val hasProjector = projectorUuid.isNotBlank() || committedProjector?.isSpotlight == true
        ThemedAccordionSection(
            title = stringResource(BuildStudioR.string.world_build_studio_features_section_projector),
            expanded = projectorExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.FEATURES_LIGHT_PROJECTOR) },
            hasActiveOverride = !projectorExpanded && hasProjector,
            activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.FEATURES_LIGHT_PROJECTOR),
            containerModifier = Modifier
                .fillMaxWidth()
                .testTag("features_projector_card"),
            modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_LIGHT_PROJECTOR)),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                val resolvedProjectorName = remember(assetDisplayNames, projectorUuid) {
                    BuildStudioTextureLogic.resolveAssetDisplayName(
                        assetDisplayNames,
                        BuildStudioTextureLogic.parseRequiredUuid(projectorUuid),
                    )
                }
                if (resolvedProjectorName != null) {
                    Text(
                        text = resolvedProjectorName,
                        style = MaterialTheme.typography.bodySmall,
                        color = frostedCs.primary,
                    )
                }
                ThemedTextField(
                    value = projectorUuid,
                    onValueChange = {
                        projectorUuid = it
                        projectorUuidError = null
                    },
                    label = { Text(stringResource(BuildStudioR.string.world_build_studio_features_projector_texture)) },
                    singleLine = true,
                    enabled = canEdit,
                    isError = projectorUuidError != null,
                    errorMessage = projectorUuidError,
                    supportingText = projectorUuidError?.let { err -> { Text(err) } },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
                        .testTag("features_projector_uuid"),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedButton(
                        enabled = canEdit,
                        variant = ThemedButtonVariant.OUTLINED,
                        onClick = {
                            onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, projectorPickerTitle) { pickedId, _ ->
                                val pickedStr = pickedId.toString()
                                projectorUuid = pickedStr
                                commitProjector(pickedStr)
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("features_projector_pick"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_studio_features_projector_pick))
                    }
                    ThemedButton(
                        enabled = canEdit && projectorUuid.isNotBlank(),
                        onClick = { commitProjector() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("features_projector_apply"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_studio_features_projector_apply))
                    }
                    ThemedButton(
                        enabled = canEdit && (projectorUuid.isNotBlank() || initialProjector?.isSpotlight == true),
                        variant = ThemedButtonVariant.TEXT,
                        onClick = {
                            val before = currentFeaturesSnapshot()
                            if (backend.updateObjectLightImage(selectedObject.localId, null, onError = { reportFeedback(it, isError = true) })) {
                                projectorUuid = ""
                                projectorUuidError = null
                                committedProjector = null
                                onRecordFeatureEdit(before, before.copy(lightImage = null))
                                reportFeedback(projectorClearedMsg)
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("features_projector_clear"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_studio_features_projector_clear))
                    }
                }
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_features_projector_fov),
                    value = projectorFov,
                    onValueChange = { projectorFov = it },
                    valueRange = BuildStudioFeaturesLogic.PROJECTOR_MIN_FOV..BuildStudioFeaturesLogic.PROJECTOR_MAX_FOV,
                    enabled = canEdit,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    onValueChangeFinished = { if (projectorUuid.isNotBlank()) commitProjector() },
                    modifier = Modifier.testTag("features_projector_fov"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_features_projector_focus),
                    value = projectorFocus,
                    onValueChange = { projectorFocus = it },
                    valueRange = BuildStudioFeaturesLogic.PROJECTOR_MIN_FOCUS..BuildStudioFeaturesLogic.PROJECTOR_MAX_FOCUS,
                    enabled = canEdit,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    onValueChangeFinished = { if (projectorUuid.isNotBlank()) commitProjector() },
                    modifier = Modifier.testTag("features_projector_focus"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_features_projector_ambiance),
                    value = projectorAmbiance,
                    onValueChange = { projectorAmbiance = it },
                    valueRange = BuildStudioFeaturesLogic.PROJECTOR_MIN_AMBIANCE..BuildStudioFeaturesLogic.PROJECTOR_MAX_AMBIANCE,
                    enabled = canEdit,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    onValueChangeFinished = { if (projectorUuid.isNotBlank()) commitProjector() },
                    modifier = Modifier.testTag("features_projector_ambiance"),
                )
            }
        }

        // ---- 5. Flexible Path ----
        val flexibleExpanded = sectionState.isExpanded(BuildStudioSectionIds.FEATURES_FLEXIBLE_PATH)
        ThemedAccordionSection(
            title = stringResource(BuildStudioR.string.world_build_studio_features_section_flexible),
            expanded = flexibleExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.FEATURES_FLEXIBLE_PATH) },
            hasActiveOverride = !flexibleExpanded && flexibleEnabled,
            activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.FEATURES_FLEXIBLE_PATH),
            containerModifier = Modifier.fillMaxWidth().testTag("features_flexible_card"),
            modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_FLEXIBLE_PATH)),
        ) {
            ThemedAccordionBodyContainer(containerColor = LocalLinkpointLook.current.cardSurface, modifier = Modifier.fillMaxWidth()) { contentPadding ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(contentPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_studio_features_flexible_enable),
                        checked = flexibleEnabled,
                        enabled = canEdit,
                        onCheckedChange = { next -> commitFlexible(next) },
                        modifier = Modifier.testTag("features_flexible_toggle"),
                    )
                    if (flexibleEnabled) {
                        ThemedLabeledSlider(
                            label = stringResource(BuildStudioR.string.world_build_studio_features_flexible_softness),
                            value = flexSoftness.toFloat(),
                            onValueChange = { flexSoftness = it.roundToInt().coerceIn(0, 3) },
                            valueRange = 0f..3f,
                            steps = 2,
                            enabled = canEdit,
                            valueFormatter = { LocaleFormatters.formatInteger(it.roundToInt()) },
                            onValueChangeFinished = { commitFlexible(true) },
                            modifier = Modifier.testTag("features_flexible_softness"),
                        )
                        ThemedLabeledSlider(
                            label = stringResource(BuildStudioR.string.world_build_studio_features_flexible_gravity),
                            value = flexGravity,
                            onValueChange = { flexGravity = it },
                            valueRange = BuildStudioFeaturesLogic.FLEX_MIN_GRAVITY..BuildStudioFeaturesLogic.FLEX_MAX_GRAVITY,
                            enabled = canEdit,
                            valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 1) },
                            onValueChangeFinished = { commitFlexible(true) },
                            modifier = Modifier.testTag("features_flexible_gravity"),
                        )
                        ThemedLabeledSlider(
                            label = stringResource(BuildStudioR.string.world_build_studio_features_flexible_drag),
                            value = flexDrag,
                            onValueChange = { flexDrag = it },
                            valueRange = BuildStudioFeaturesLogic.FLEX_MIN_DRAG..BuildStudioFeaturesLogic.FLEX_MAX_DRAG,
                            enabled = canEdit,
                            valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 1) },
                            onValueChangeFinished = { commitFlexible(true) },
                            modifier = Modifier.testTag("features_flexible_drag"),
                        )
                        ThemedLabeledSlider(
                            label = stringResource(BuildStudioR.string.world_build_studio_features_flexible_wind),
                            value = flexWind,
                            onValueChange = { flexWind = it },
                            valueRange = BuildStudioFeaturesLogic.FLEX_MIN_WIND..BuildStudioFeaturesLogic.FLEX_MAX_WIND,
                            enabled = canEdit,
                            valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 1) },
                            onValueChangeFinished = { commitFlexible(true) },
                            modifier = Modifier.testTag("features_flexible_wind"),
                        )
                        ThemedLabeledSlider(
                            label = stringResource(BuildStudioR.string.world_build_studio_features_flexible_tension),
                            value = flexTension,
                            onValueChange = { flexTension = it },
                            valueRange = BuildStudioFeaturesLogic.FLEX_MIN_TENSION..BuildStudioFeaturesLogic.FLEX_MAX_TENSION,
                            enabled = canEdit,
                            valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 1) },
                            onValueChangeFinished = { commitFlexible(true) },
                            modifier = Modifier.testTag("features_flexible_tension"),
                        )
                        FeaturesNumericFieldsRow(
                            fields = listOf(
                                FeaturesNumericFieldSpec(
                                    value = flexForceX,
                                    onValueChange = {
                                        flexForceX = it
                                        flexForceError = false
                                    },
                                    label = stringResource(BuildStudioR.string.world_build_studio_features_flexible_force_x),
                                    testTag = "features_flexible_force_x",
                                ),
                                FeaturesNumericFieldSpec(
                                    value = flexForceY,
                                    onValueChange = {
                                        flexForceY = it
                                        flexForceError = false
                                    },
                                    label = stringResource(BuildStudioR.string.world_build_studio_features_flexible_force_y),
                                    testTag = "features_flexible_force_y",
                                ),
                                FeaturesNumericFieldSpec(
                                    value = flexForceZ,
                                    onValueChange = {
                                        flexForceZ = it
                                        flexForceError = false
                                    },
                                    label = stringResource(BuildStudioR.string.world_build_studio_features_flexible_force_z),
                                    testTag = "features_flexible_force_z",
                                ),
                            ),
                            wideBreakpoint = 360.dp,
                            wideSpacing = 6.dp,
                            enabled = canEdit,
                            isError = flexForceError,
                            errorMessage = if (flexForceError) invalidNumberMsg else null,
                            host = host,
                        )
                        ThemedButton(
                            enabled = canEdit,
                            onClick = { commitFlexible(true) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("features_flexible_apply"),
                        ) {
                            Text(stringResource(BuildStudioR.string.world_build_studio_features_flexible_apply))
                        }
                    }
                }
            }
        }

        // ---- 6. Physics Shape Type & ExtraPhysics ----
        BuildStudioFeaturesPhysicsSection(
            sectionState = sectionState,
            fetchedPhysicsShapeType = fetchedPhysics?.physicsShapeType,
            hasCustomPhysics = BuildStudioSectionBadges.hasNonDefaultPhysicsSettings(
                physicsData = fetchedPhysics,
                physicalMaterial = committedPhysicalMaterial,
            ),
            committedPhysicalMaterial = committedPhysicalMaterial,
            hasPhysicsCap = hasPhysicsCap,
            physicsShapeType = physicsShapeType,
            onSelectPhysicsShapeType = { shapeCode ->
                physicsShapeType = shapeCode
                commitPhysics(shapeCode)
            },
            densityText = densityText,
            onDensityChange = {
                densityText = it
                physicsNumberError = false
            },
            frictionText = frictionText,
            onFrictionChange = {
                frictionText = it
                physicsNumberError = false
            },
            restitutionText = restitutionText,
            onRestitutionChange = {
                restitutionText = it
                physicsNumberError = false
            },
            gravityMultText = gravityMultText,
            onGravityMultChange = {
                gravityMultText = it
                physicsNumberError = false
            },
            canEdit = canEdit,
            physicsNumberError = physicsNumberError,
            invalidNumberMsg = invalidNumberMsg,
            host = host,
            onCommitPhysicalMaterial = { commitPhysicalMaterial(it) },
            onCommitPhysics = { commitPhysics() },
        )

        // ---- 7. Pathfinding Linkset ----
        val pathfindingExpanded = sectionState.isExpanded(BuildStudioSectionIds.FEATURES_PATHFINDING)
        val currentPathfindingType = fetchedPathfinding?.useType ?: PathfindingLinksetUseType.UNKNOWN
        BuildStudioPathfindingLinksetCard(
            hasPathfindingCaps = hasPathfindingCaps,
            isConnected = isConnected,
            isRootObject = isRootObject,
            canModifyObject = canModify,
            canModifyNavMesh = pathfindingCanModifyNavMesh,
            canEdit = canEditPathfinding,
            currentType = currentPathfindingType,
            onSelectType = { nextType -> commitPathfindingUseType(nextType) },
            expanded = pathfindingExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.FEATURES_PATHFINDING) },
            hasActiveOverride = BuildStudioSectionBadges.hasNonDefaultPathfindingType(currentPathfindingType),
        )
    }
}

@Composable
private fun BuildStudioFeaturesPhysicsSection(
    sectionState: BuildStudioSectionState,
    fetchedPhysicsShapeType: Int?,
    hasCustomPhysics: Boolean,
    committedPhysicalMaterial: Int,
    hasPhysicsCap: Boolean,
    physicsShapeType: Int,
    onSelectPhysicsShapeType: (Int) -> Unit,
    densityText: String,
    onDensityChange: (String) -> Unit,
    frictionText: String,
    onFrictionChange: (String) -> Unit,
    restitutionText: String,
    onRestitutionChange: (String) -> Unit,
    gravityMultText: String,
    onGravityMultChange: (String) -> Unit,
    canEdit: Boolean,
    physicsNumberError: Boolean,
    invalidNumberMsg: String,
    host: ViewerHost?,
    onCommitPhysicalMaterial: (Int) -> Unit,
    onCommitPhysics: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val physicsExpanded = sectionState.isExpanded(BuildStudioSectionIds.FEATURES_PHYSICS)
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_features_section_physics),
        expanded = physicsExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.FEATURES_PHYSICS) },
        hasActiveOverride = !physicsExpanded && hasCustomPhysics,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.FEATURES_PHYSICS),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("features_physics_card"),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_PHYSICS)),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            BuildStudioPhysicalMaterialSection(
                selectedMaterial = committedPhysicalMaterial,
                canEdit = canEdit,
                onSelectMaterial = onCommitPhysicalMaterial,
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            val primLabel = stringResource(BuildStudioR.string.world_build_studio_features_physics_shape_prim)
            val convexLabel = stringResource(BuildStudioR.string.world_build_studio_features_physics_shape_convex)
            val noneLabel = stringResource(BuildStudioR.string.world_build_studio_features_physics_shape_none)
            val currentShapeLabel = when (fetchedPhysicsShapeType) {
                ObjectPhysicsData.PHYSICS_SHAPE_PRIM -> primLabel
                ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL -> convexLabel
                ObjectPhysicsData.PHYSICS_SHAPE_NONE -> noneLabel
                else -> BuildStudioFeaturesLogic.UNKNOWN_VALUE
            }
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_features_physics_current, currentShapeLabel),
                style = MaterialTheme.typography.bodySmall,
                color = innerCs.onSurfaceVariant,
                modifier = Modifier.testTag("features_physics_current_shape"),
            )
            if (!hasPhysicsCap) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_features_physics_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = innerCs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_physics_unavailable_note"),
                )
            }
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_features_physics_shape),
                style = MaterialTheme.typography.labelMedium,
                color = innerCs.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                val shapes = listOf(
                    Triple(ObjectPhysicsData.PHYSICS_SHAPE_PRIM, primLabel, "features_physics_shape_prim"),
                    Triple(ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL, convexLabel, "features_physics_shape_convex"),
                    Triple(ObjectPhysicsData.PHYSICS_SHAPE_NONE, noneLabel, "features_physics_shape_none"),
                )
                for ((shapeCode, label, tag) in shapes) {
                    ThemedChip(
                        selected = physicsShapeType == shapeCode,
                        enabled = canEdit,
                        onClick = { onSelectPhysicsShapeType(shapeCode) },
                        label = { Text(label) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(tag),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            BuildStudioPhysicsParamsSection(
                densityText = densityText,
                onDensityChange = onDensityChange,
                frictionText = frictionText,
                onFrictionChange = onFrictionChange,
                restitutionText = restitutionText,
                onRestitutionChange = onRestitutionChange,
                gravityMultText = gravityMultText,
                onGravityMultChange = onGravityMultChange,
                canEdit = canEdit,
                physicsNumberError = physicsNumberError,
                invalidNumberMsg = invalidNumberMsg,
                host = host,
                onCommitPhysics = onCommitPhysics,
            )
        }
    }
}
