package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Pure JVM logic helpers for the Build Studio Features tab (point light, light projector,
 * flexible path, and physics shape / extra physics).
 */
internal object BuildStudioFeaturesLogic {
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
internal fun BuildStudioFeaturesTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectPropertiesInfo?,
    inventoryState: InventoryState = InventoryState(),
    capabilities: Map<String, String>,
    isConnected: Boolean = backend.canMutate,
    host: ViewerHost? = null,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit = { _, _, _ -> },
    onStatus: (String, Boolean) -> Unit,
    onRecordFeatureEdit: (BuildFeaturesSnapshot, BuildFeaturesSnapshot) -> Unit = { _, _ -> },
    assetDisplayNames: Map<UUID, String> = emptyMap(),
    colorSampler: BuildStudioColorSamplerState? = null,
) {
    val cs = MaterialTheme.colorScheme
    val isOfflineLocked = !backend.isLiveSession && backend.isObjectLocked(selectedObject.localId)
    val canModify = remember(inspectInfo, backend.isLiveSession, backend.selfId, backend.activeGroupId, isOfflineLocked) {
        if (!backend.isLiveSession) {
            !isOfflineLocked
        } else {
            BuildStudioFeaturesLogic.canModifyObject(inspectInfo, backend.selfId, backend.activeGroupId)
        }
    }
    val canEdit = isConnected && canModify

    val readOnlyMsg = stringResource(R.string.world_build_studio_features_read_only)
    val invalidNumberMsg = stringResource(R.string.world_build_studio_features_invalid_number)
    val invalidUuidMsg = stringResource(R.string.world_build_studio_invalid_uuid_error)
    val lightUpdatedMsg = stringResource(R.string.world_build_studio_features_light_updated)
    val lightDisabledMsg = stringResource(R.string.world_build_studio_features_light_disabled)
    val projectorUpdatedMsg = stringResource(R.string.world_build_studio_features_projector_updated)
    val projectorClearedMsg = stringResource(R.string.world_build_studio_features_projector_cleared)
    val projectorPickerTitle = stringResource(R.string.world_build_studio_features_projector_picker_title)
    val flexibleUpdatedMsg = stringResource(R.string.world_build_studio_features_flexible_updated)
    val flexibleDisabledMsg = stringResource(R.string.world_build_studio_features_flexible_disabled)
    val physicsUpdatedMsg = stringResource(R.string.world_build_studio_features_physics_updated)
    val physicalMaterialUpdatedMsg = stringResource(R.string.world_build_studio_features_physics_material_updated)
    val probeUpdatedMsg = stringResource(R.string.world_build_studio_features_probe_updated)
    val probeDisabledMsg = stringResource(R.string.world_build_studio_features_probe_disabled)
    val animeshEnabledMsg = stringResource(R.string.world_build_studio_features_animesh_enabled)
    val animeshDisabledMsg = stringResource(R.string.world_build_studio_features_animesh_disabled)
    val pathfindingUpdatedMsg = stringResource(R.string.world_build_studio_features_pathfinding_updated)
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

    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("build_features_tab"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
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
        )

        // ---- 2. Animated Mesh ----
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("features_animesh_card"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_animesh))
                ThemedSwitchRow(
                    title = stringResource(R.string.world_build_studio_features_animesh_enable),
                    checked = animeshEnabled,
                    enabled = canEditAnimesh,
                    onCheckedChange = { next -> commitAnimesh(next) },
                    modifier = Modifier.testTag("features_animesh_toggle"),
                )
                Text(
                    text = stringResource(
                        if (selectedObject.parentId != 0L) {
                            R.string.world_build_studio_features_animesh_child_disabled
                        } else {
                            R.string.world_build_studio_features_animesh_root_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_animesh_note"),
                )
            }
        }

        // ---- 3. Point Light ----
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("features_light_card"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_light))
                ThemedSwitchRow(
                    title = stringResource(R.string.world_build_studio_features_light_enable),
                    checked = lightEnabled,
                    enabled = canEdit,
                    onCheckedChange = { next -> commitLight(next) },
                    modifier = Modifier.testTag("features_light_toggle"),
                )
                if (lightEnabled) {
                    PbrColorCard(
                        title = stringResource(R.string.world_build_studio_features_light_color),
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
                        onApplySampledColor = { rgb ->
                            lightR = rgb[0]
                            lightG = rgb[1]
                            lightB = rgb[2]
                            commitLight(true)
                        },
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_build_studio_features_light_intensity),
                        value = lightIntensity,
                        onValueChange = { lightIntensity = it },
                        valueRange = 0f..1f,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                        onValueChangeFinished = { commitLight(true) },
                        modifier = Modifier.testTag("features_light_intensity"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_build_studio_features_light_radius),
                        value = lightRadius,
                        onValueChange = { lightRadius = it },
                        valueRange = LIGHT_MIN_RADIUS..LIGHT_MAX_RADIUS,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatMeters(it) },
                        onValueChangeFinished = { commitLight(true) },
                        modifier = Modifier.testTag("features_light_radius"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_build_studio_features_light_falloff),
                        value = lightFalloff,
                        onValueChange = { lightFalloff = it },
                        valueRange = LIGHT_MIN_FALLOFF..LIGHT_MAX_FALLOFF,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                        onValueChangeFinished = { commitLight(true) },
                        modifier = Modifier.testTag("features_light_falloff"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_build_studio_features_light_cutoff),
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

        // ---- 2. Light Projector ----
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("features_projector_card"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_projector))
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
                        color = cs.primary,
                    )
                }
                ThemedTextField(
                    value = projectorUuid,
                    onValueChange = {
                        projectorUuid = it
                        projectorUuidError = null
                    },
                    label = { Text(stringResource(R.string.world_build_studio_features_projector_texture)) },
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
                        Text(stringResource(R.string.world_build_studio_features_projector_pick))
                    }
                    ThemedButton(
                        enabled = canEdit && projectorUuid.isNotBlank(),
                        onClick = { commitProjector() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("features_projector_apply"),
                    ) {
                        Text(stringResource(R.string.world_build_studio_features_projector_apply))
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
                        Text(stringResource(R.string.world_build_studio_features_projector_clear))
                    }
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_features_projector_fov),
                    value = projectorFov,
                    onValueChange = { projectorFov = it },
                    valueRange = BuildStudioFeaturesLogic.PROJECTOR_MIN_FOV..BuildStudioFeaturesLogic.PROJECTOR_MAX_FOV,
                    enabled = canEdit,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    onValueChangeFinished = { if (projectorUuid.isNotBlank()) commitProjector() },
                    modifier = Modifier.testTag("features_projector_fov"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_features_projector_focus),
                    value = projectorFocus,
                    onValueChange = { projectorFocus = it },
                    valueRange = BuildStudioFeaturesLogic.PROJECTOR_MIN_FOCUS..BuildStudioFeaturesLogic.PROJECTOR_MAX_FOCUS,
                    enabled = canEdit,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    onValueChangeFinished = { if (projectorUuid.isNotBlank()) commitProjector() },
                    modifier = Modifier.testTag("features_projector_focus"),
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_features_projector_ambiance),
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

        // ---- 3. Flexible Path ----
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("features_flexible_card"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_flexible))
                ThemedSwitchRow(
                    title = stringResource(R.string.world_build_studio_features_flexible_enable),
                    checked = flexibleEnabled,
                    enabled = canEdit,
                    onCheckedChange = { next -> commitFlexible(next) },
                    modifier = Modifier.testTag("features_flexible_toggle"),
                )
                if (flexibleEnabled) {
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_build_studio_features_flexible_softness),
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
                        label = stringResource(R.string.world_build_studio_features_flexible_gravity),
                        value = flexGravity,
                        onValueChange = { flexGravity = it },
                        valueRange = BuildStudioFeaturesLogic.FLEX_MIN_GRAVITY..BuildStudioFeaturesLogic.FLEX_MAX_GRAVITY,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 1) },
                        onValueChangeFinished = { commitFlexible(true) },
                        modifier = Modifier.testTag("features_flexible_gravity"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_build_studio_features_flexible_drag),
                        value = flexDrag,
                        onValueChange = { flexDrag = it },
                        valueRange = BuildStudioFeaturesLogic.FLEX_MIN_DRAG..BuildStudioFeaturesLogic.FLEX_MAX_DRAG,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 1) },
                        onValueChangeFinished = { commitFlexible(true) },
                        modifier = Modifier.testTag("features_flexible_drag"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_build_studio_features_flexible_wind),
                        value = flexWind,
                        onValueChange = { flexWind = it },
                        valueRange = BuildStudioFeaturesLogic.FLEX_MIN_WIND..BuildStudioFeaturesLogic.FLEX_MAX_WIND,
                        enabled = canEdit,
                        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 1) },
                        onValueChangeFinished = { commitFlexible(true) },
                        modifier = Modifier.testTag("features_flexible_wind"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(R.string.world_build_studio_features_flexible_tension),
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
                                label = stringResource(R.string.world_build_studio_features_flexible_force_x),
                                testTag = "features_flexible_force_x",
                            ),
                            FeaturesNumericFieldSpec(
                                value = flexForceY,
                                onValueChange = {
                                    flexForceY = it
                                    flexForceError = false
                                },
                                label = stringResource(R.string.world_build_studio_features_flexible_force_y),
                                testTag = "features_flexible_force_y",
                            ),
                            FeaturesNumericFieldSpec(
                                value = flexForceZ,
                                onValueChange = {
                                    flexForceZ = it
                                    flexForceError = false
                                },
                                label = stringResource(R.string.world_build_studio_features_flexible_force_z),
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
                        Text(stringResource(R.string.world_build_studio_features_flexible_apply))
                    }
                }
            }
        }

        // ---- 4. Physics Shape Type & ExtraPhysics ----
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("features_physics_card"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_physics))
                BuildStudioPhysicalMaterialSection(
                    selectedMaterial = committedPhysicalMaterial,
                    canEdit = canEdit,
                    onSelectMaterial = { commitPhysicalMaterial(it) },
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                val primLabel = stringResource(R.string.world_build_studio_features_physics_shape_prim)
                val convexLabel = stringResource(R.string.world_build_studio_features_physics_shape_convex)
                val noneLabel = stringResource(R.string.world_build_studio_features_physics_shape_none)
                val currentShapeLabel = when (fetchedPhysics?.physicsShapeType) {
                    ObjectPhysicsData.PHYSICS_SHAPE_PRIM -> primLabel
                    ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL -> convexLabel
                    ObjectPhysicsData.PHYSICS_SHAPE_NONE -> noneLabel
                    else -> BuildStudioFeaturesLogic.UNKNOWN_VALUE
                }
                Text(
                    text = stringResource(R.string.world_build_studio_features_physics_current, currentShapeLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_physics_current_shape"),
                )
                if (!hasPhysicsCap) {
                    Text(
                        text = stringResource(R.string.world_build_studio_features_physics_unavailable),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("features_physics_unavailable_note"),
                    )
                }
                Text(
                    text = stringResource(R.string.world_build_studio_features_physics_shape),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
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
                            onClick = {
                                physicsShapeType = shapeCode
                                commitPhysics(shapeCode)
                            },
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
                    onCommitPhysics = { commitPhysics() },
                )
            }
        }

        // ---- 7. Pathfinding Linkset ----
        BuildStudioPathfindingLinksetCard(
            hasPathfindingCaps = hasPathfindingCaps,
            isConnected = isConnected,
            isRootObject = isRootObject,
            canModifyObject = canModify,
            canModifyNavMesh = pathfindingCanModifyNavMesh,
            canEdit = canEditPathfinding,
            currentType = fetchedPathfinding?.useType ?: PathfindingLinksetUseType.UNKNOWN,
            onSelectType = { nextType -> commitPathfindingUseType(nextType) },
        )
    }
}

@Composable
private fun BuildStudioPathfindingLinksetCard(
    hasPathfindingCaps: Boolean,
    isConnected: Boolean,
    isRootObject: Boolean,
    canModifyObject: Boolean,
    canModifyNavMesh: Boolean,
    canEdit: Boolean,
    currentType: PathfindingLinksetUseType,
    onSelectType: (PathfindingLinksetUseType) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val currentLabel = pathfindingUseTypeLabel(currentType)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("features_pathfinding_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_pathfinding))
            if (!hasPathfindingCaps) {
                Text(
                    text = stringResource(R.string.world_build_studio_features_pathfinding_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_pathfinding_unavailable_note"),
                )
            } else {
                Text(
                    text = stringResource(R.string.world_build_studio_features_pathfinding_current, currentLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_pathfinding_current_type"),
                )
                if (!isRootObject) {
                    Text(
                        text = stringResource(R.string.world_build_studio_features_pathfinding_child_disabled),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("features_pathfinding_readonly_note"),
                    )
                } else if (!isConnected || !canModifyObject || !canModifyNavMesh) {
                    Text(
                        text = stringResource(R.string.world_build_studio_features_pathfinding_readonly),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("features_pathfinding_readonly_note"),
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    for (useType in PathfindingLinksetUseType.EDITABLE_ENTRIES) {
                        val isSelected = currentType == useType
                        ThemedChip(
                            selected = isSelected,
                            enabled = canEdit,
                            onClick = { onSelectType(useType) },
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = { Text(pathfindingUseTypeLabel(useType)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("features_pathfinding_type_${useType.name.lowercase()}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildStudioPhysicalMaterialSection(
    selectedMaterial: Int,
    canEdit: Boolean,
    onSelectMaterial: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val stoneLabel = stringResource(R.string.world_build_studio_features_physics_material_stone)
    val metalLabel = stringResource(R.string.world_build_studio_features_physics_material_metal)
    val glassLabel = stringResource(R.string.world_build_studio_features_physics_material_glass)
    val woodLabel = stringResource(R.string.world_build_studio_features_physics_material_wood)
    val fleshLabel = stringResource(R.string.world_build_studio_features_physics_material_flesh)
    val plasticLabel = stringResource(R.string.world_build_studio_features_physics_material_plastic)
    val rubberLabel = stringResource(R.string.world_build_studio_features_physics_material_rubber)
    val currentMaterialLabel = when (selectedMaterial) {
        PhysicalMaterial.STONE -> stoneLabel
        PhysicalMaterial.METAL -> metalLabel
        PhysicalMaterial.GLASS -> glassLabel
        PhysicalMaterial.WOOD -> woodLabel
        PhysicalMaterial.FLESH -> fleshLabel
        PhysicalMaterial.PLASTIC -> plasticLabel
        PhysicalMaterial.RUBBER -> rubberLabel
        else -> BuildStudioFeaturesLogic.UNKNOWN_VALUE
    }
    Text(
        text = stringResource(R.string.world_build_studio_features_physics_material),
        style = MaterialTheme.typography.labelMedium,
        color = cs.onSurface,
    )
    Text(
        text = stringResource(R.string.world_build_studio_features_physics_material_current, currentMaterialLabel),
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.testTag("features_physics_current_material"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        val materials = listOf(
            Triple(PhysicalMaterial.STONE, stoneLabel, "features_physics_material_stone"),
            Triple(PhysicalMaterial.METAL, metalLabel, "features_physics_material_metal"),
            Triple(PhysicalMaterial.GLASS, glassLabel, "features_physics_material_glass"),
            Triple(PhysicalMaterial.WOOD, woodLabel, "features_physics_material_wood"),
            Triple(PhysicalMaterial.FLESH, fleshLabel, "features_physics_material_flesh"),
            Triple(PhysicalMaterial.PLASTIC, plasticLabel, "features_physics_material_plastic"),
            Triple(PhysicalMaterial.RUBBER, rubberLabel, "features_physics_material_rubber"),
        )
        for ((materialCode, label, tag) in materials) {
            val isSelected = selectedMaterial == materialCode
            ThemedChip(
                selected = isSelected,
                enabled = canEdit,
                onClick = { onSelectMaterial(materialCode) },
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    null
                },
                label = { Text(label) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(tag),
            )
        }
    }
}

@Composable
private fun BuildStudioReflectionProbeCard(
    probeEnabled: Boolean,
    probeIsBox: Boolean,
    probeUpdateMode: BuildStudioFeaturesLogic.ReflectionProbeUpdateMode,
    probeAmbiance: Float,
    probeNearClipText: String,
    probeClipError: Boolean,
    invalidNumberMsg: String,
    canEditProbe: Boolean,
    isMeshObject: Boolean,
    host: ViewerHost?,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectBox: (Boolean) -> Unit,
    onSelectUpdateMode: (BuildStudioFeaturesLogic.ReflectionProbeUpdateMode) -> Unit,
    onAmbianceChange: (Float) -> Unit,
    onAmbianceCommit: () -> Unit,
    onNearClipChange: (String) -> Unit,
    onApplyNearClip: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("features_reflection_probe_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_reflection_probe))
            ThemedSwitchRow(
                title = stringResource(R.string.world_build_studio_features_probe_enable),
                checked = probeEnabled,
                enabled = canEditProbe,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.testTag("features_reflection_probe_toggle"),
            )
            if (isMeshObject) {
                Text(
                    text = stringResource(R.string.world_build_studio_features_probe_mesh_disabled),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_reflection_probe_mesh_note"),
                )
            }
            if (probeEnabled) {
                Text(
                    text = stringResource(R.string.world_build_studio_features_probe_volume_type),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    val sphereLabel = stringResource(R.string.world_build_studio_features_probe_volume_sphere)
                    val boxLabel = stringResource(R.string.world_build_studio_features_probe_volume_box)
                    ThemedChip(
                        selected = !probeIsBox,
                        enabled = canEditProbe,
                        onClick = { onSelectBox(false) },
                        label = { Text(sphereLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("features_reflection_probe_volume_sphere"),
                    )
                    ThemedChip(
                        selected = probeIsBox,
                        enabled = canEditProbe,
                        onClick = { onSelectBox(true) },
                        label = { Text(boxLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("features_reflection_probe_volume_box"),
                    )
                }

                Text(
                    text = stringResource(R.string.world_build_studio_features_probe_update_type),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    val updateModes = listOf(
                        Triple(
                            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.STATIC,
                            stringResource(R.string.world_build_studio_features_probe_update_static),
                            "features_reflection_probe_update_static",
                        ),
                        Triple(
                            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.DYNAMIC,
                            stringResource(R.string.world_build_studio_features_probe_update_dynamic),
                            "features_reflection_probe_update_dynamic",
                        ),
                        Triple(
                            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.MIRROR,
                            stringResource(R.string.world_build_studio_features_probe_update_mirror),
                            "features_reflection_probe_update_mirror",
                        ),
                        Triple(
                            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.DYNAMIC_MIRROR,
                            stringResource(R.string.world_build_studio_features_probe_update_dynamic_mirror),
                            "features_reflection_probe_update_dynamic_mirror",
                        ),
                    )
                    for ((mode, label, tag) in updateModes) {
                        ThemedChip(
                            selected = probeUpdateMode == mode,
                            enabled = canEditProbe,
                            onClick = { onSelectUpdateMode(mode) },
                            label = { Text(label) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(tag),
                        )
                    }
                }

                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_features_probe_ambiance),
                    value = probeAmbiance.coerceIn(
                        BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MIN_AMBIANCE,
                        BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MAX_AMBIANCE,
                    ),
                    onValueChange = onAmbianceChange,
                    valueRange = BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MIN_AMBIANCE..BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MAX_AMBIANCE,
                    enabled = canEditProbe,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    onValueChangeFinished = onAmbianceCommit,
                    modifier = Modifier.testTag("features_reflection_probe_ambiance"),
                )

                val nearClipLabel = stringResource(R.string.world_build_studio_features_probe_near_clip)
                val applyLabel = stringResource(R.string.world_build_studio_features_probe_apply)
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    if (rememberShouldUseExpandedInlineRow(containerWidth = maxWidth, minInlineWidth = 320.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ThemedTextField(
                                value = probeNearClipText,
                                onValueChange = onNearClipChange,
                                label = { Text(nearClipLabel) },
                                singleLine = true,
                                enabled = canEditProbe,
                                isError = probeClipError,
                                errorMessage = if (probeClipError) invalidNumberMsg else null,
                                supportingText = if (probeClipError) {
                                    { Text(invalidNumberMsg) }
                                } else {
                                    null
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
                                    .testTag("features_reflection_probe_near_clip"),
                            )
                            ThemedButton(
                                enabled = canEditProbe,
                                onClick = onApplyNearClip,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("features_reflection_probe_apply"),
                            ) {
                                Text(
                                    text = applyLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ThemedTextField(
                                value = probeNearClipText,
                                onValueChange = onNearClipChange,
                                label = { Text(nearClipLabel) },
                                singleLine = true,
                                enabled = canEditProbe,
                                isError = probeClipError,
                                errorMessage = if (probeClipError) invalidNumberMsg else null,
                                supportingText = if (probeClipError) {
                                    { Text(invalidNumberMsg) }
                                } else {
                                    null
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
                                    .testTag("features_reflection_probe_near_clip"),
                            )
                            ThemedButton(
                                enabled = canEditProbe,
                                onClick = onApplyNearClip,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("features_reflection_probe_apply"),
                            ) {
                                Text(
                                    text = applyLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildStudioPhysicsParamsSection(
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
    onCommitPhysics: () -> Unit,
) {
    FeaturesNumericFieldsRow(
        fields = listOf(
            FeaturesNumericFieldSpec(
                value = densityText,
                onValueChange = onDensityChange,
                label = stringResource(R.string.world_build_studio_features_physics_density),
                testTag = "features_physics_density",
            ),
            FeaturesNumericFieldSpec(
                value = frictionText,
                onValueChange = onFrictionChange,
                label = stringResource(R.string.world_build_studio_features_physics_friction),
                testTag = "features_physics_friction",
            ),
        ),
        wideBreakpoint = 320.dp,
        wideSpacing = 8.dp,
        enabled = canEdit,
        isError = physicsNumberError,
        errorMessage = if (physicsNumberError) invalidNumberMsg else null,
        host = host,
    )
    FeaturesNumericFieldsRow(
        fields = listOf(
            FeaturesNumericFieldSpec(
                value = restitutionText,
                onValueChange = onRestitutionChange,
                label = stringResource(R.string.world_build_studio_features_physics_restitution),
                testTag = "features_physics_restitution",
            ),
            FeaturesNumericFieldSpec(
                value = gravityMultText,
                onValueChange = onGravityMultChange,
                label = stringResource(R.string.world_build_studio_features_physics_gravity),
                testTag = "features_physics_gravity",
            ),
        ),
        wideBreakpoint = 320.dp,
        wideSpacing = 8.dp,
        enabled = canEdit,
        isError = physicsNumberError,
        errorMessage = if (physicsNumberError) invalidNumberMsg else null,
        host = host,
    )
    ThemedButton(
        enabled = canEdit,
        onClick = onCommitPhysics,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("features_physics_apply"),
    ) {
        Text(stringResource(R.string.world_build_studio_features_physics_apply))
    }
}

private data class FeaturesNumericFieldSpec(
    val value: String,
    val onValueChange: (String) -> Unit,
    val label: String,
    val testTag: String,
)

@Composable
private fun FeaturesNumericFieldsRow(
    fields: List<FeaturesNumericFieldSpec>,
    wideBreakpoint: Dp,
    wideSpacing: Dp,
    enabled: Boolean,
    isError: Boolean,
    errorMessage: String?,
    host: ViewerHost?,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (rememberShouldUseExpandedInlineRow(containerWidth = maxWidth, minInlineWidth = wideBreakpoint)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(wideSpacing),
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (field in fields) {
                    FeaturesNumericField(
                        field = field,
                        enabled = enabled,
                        isError = isError,
                        errorMessage = errorMessage,
                        host = host,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                for (field in fields) {
                    FeaturesNumericField(
                        field = field,
                        enabled = enabled,
                        isError = isError,
                        errorMessage = errorMessage,
                        host = host,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun FeaturesNumericField(
    field: FeaturesNumericFieldSpec,
    enabled: Boolean,
    isError: Boolean,
    errorMessage: String?,
    host: ViewerHost?,
    modifier: Modifier = Modifier,
) {
    ThemedTextField(
        value = field.value,
        onValueChange = field.onValueChange,
        label = { Text(field.label) },
        singleLine = true,
        enabled = enabled,
        isError = isError,
        errorMessage = errorMessage,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
            .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
            .testTag(field.testTag),
    )
}

@Composable
internal fun BuildStudioPbrColorCards(
    baseR: Float,
    baseG: Float,
    baseB: Float,
    emissiveR: Float,
    emissiveG: Float,
    emissiveB: Float,
    controlsEnabled: Boolean,
    colorSampler: BuildStudioColorSamplerState?,
    onBaseChange: (Float, Float, Float) -> Unit,
    onEmissiveChange: (Float, Float, Float) -> Unit,
    onCommitBase: (FloatArray) -> Unit,
    onCommitEmissive: (FloatArray) -> Unit,
) {
    PbrColorCard(
        title = stringResource(R.string.world_build_studio_pbr_base_color),
        r = baseR,
        g = baseG,
        b = baseB,
        enabled = controlsEnabled,
        onRChange = { onBaseChange(it, baseG, baseB) },
        onGChange = { onBaseChange(baseR, it, baseB) },
        onBChange = { onBaseChange(baseR, baseG, it) },
        onCommit = { onCommitBase(floatArrayOf(baseR, baseG, baseB)) },
        testTagPrefix = "build_pbr_base_color",
        colorTarget = ColorSamplingTarget.LINEAR_PBR,
        colorSampler = colorSampler,
        onApplySampledColor = { rgb ->
            onBaseChange(rgb[0], rgb[1], rgb[2])
            onCommitBase(rgb)
        },
    )
    PbrColorCard(
        title = stringResource(R.string.world_build_studio_pbr_emissive_color),
        r = emissiveR,
        g = emissiveG,
        b = emissiveB,
        enabled = controlsEnabled,
        onRChange = { onEmissiveChange(it, emissiveG, emissiveB) },
        onGChange = { onEmissiveChange(emissiveR, it, emissiveB) },
        onBChange = { onEmissiveChange(emissiveR, emissiveG, it) },
        onCommit = { onCommitEmissive(floatArrayOf(emissiveR, emissiveG, emissiveB)) },
        testTagPrefix = "build_pbr_emissive_color",
        colorTarget = ColorSamplingTarget.LINEAR_PBR,
        colorSampler = colorSampler,
        onApplySampledColor = { rgb ->
            onEmissiveChange(rgb[0], rgb[1], rgb[2])
            onCommitEmissive(rgb)
        },
    )
}

@Composable
internal fun PbrColorCard(
    title: String,
    r: Float,
    g: Float,
    b: Float,
    enabled: Boolean,
    onRChange: (Float) -> Unit,
    onGChange: (Float) -> Unit,
    onBChange: (Float) -> Unit,
    onCommit: () -> Unit,
    testTagPrefix: String,
    colorTarget: ColorSamplingTarget = ColorSamplingTarget.DISPLAY_SRGB,
    colorSampler: BuildStudioColorSamplerState? = null,
    onApplySampledColor: ((FloatArray) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val swatchColor = Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)

    fun applySampledSrgb(srgb: SampledSrgbColor) {
        val converted = BuildStudioColorSamplerLogic.convertForTarget(srgb, colorTarget)
        if (onApplySampledColor != null) {
            onApplySampledColor(converted)
        } else {
            onRChange(converted[0])
            onGChange(converted[1])
            onBChange(converted[2])
            onCommit()
        }
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        borderColor = cs.outlineVariant,
        modifier = Modifier.fillMaxWidth().testTag(testTagPrefix),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) cs.onSurface else cs.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    val swatchShape = MaterialTheme.shapes.extraSmall
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = swatchColor,
                        shape = swatchShape,
                        borderColor = cs.outlineVariant,
                        modifier = Modifier.size(26.dp),
                    ) {}
                    Text(
                        text = stringResource(
                            R.string.world_build_studio_rgb_channels,
                            BuildStudioTextureLogic.channelTo255(r),
                            BuildStudioTextureLogic.channelTo255(g),
                            BuildStudioTextureLogic.channelTo255(b),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            if (colorSampler != null) {
                PbrColorEyedropperActionRow(
                    enabled = enabled,
                    colorTarget = colorTarget,
                    colorSampler = colorSampler,
                    testTagPrefix = testTagPrefix,
                    onApplySrgb = ::applySampledSrgb,
                )
            }
            ThemedLabeledSlider(
                label = stringResource(R.string.world_build_studio_pbr_red),
                value = r.coerceIn(0f, 1f),
                onValueChange = onRChange,
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                onValueChangeFinished = onCommit,
                modifier = Modifier.testTag("${testTagPrefix}_r"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_build_studio_pbr_green),
                value = g.coerceIn(0f, 1f),
                onValueChange = onGChange,
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                onValueChangeFinished = onCommit,
                modifier = Modifier.testTag("${testTagPrefix}_g"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.world_build_studio_pbr_blue),
                value = b.coerceIn(0f, 1f),
                onValueChange = onBChange,
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                onValueChangeFinished = onCommit,
                modifier = Modifier.testTag("${testTagPrefix}_b"),
            )
        }
    }
}

@Composable
private fun PbrColorEyedropperActionRow(
    enabled: Boolean,
    colorTarget: ColorSamplingTarget,
    colorSampler: BuildStudioColorSamplerState,
    testTagPrefix: String,
    onApplySrgb: (SampledSrgbColor) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val viewportDesc = stringResource(R.string.world_build_studio_viewport_eyedropper_cd)
    val cameraDesc = stringResource(R.string.world_build_studio_camera_eyedropper_cd)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_eyedropper_controls"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedButton(
                enabled = enabled,
                onClick = { colorSampler.onRequestViewportSample(colorTarget, onApplySrgb) },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = viewportDesc }
                    .testTag("${testTagPrefix}_viewport_eyedropper"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Colorize,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.world_build_studio_viewport_eyedropper_label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                enabled = enabled,
                onClick = { colorSampler.onRequestCameraSample(colorTarget, onApplySrgb) },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = cameraDesc }
                    .testTag("${testTagPrefix}_camera_eyedropper"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.CameraSnapshot,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.world_build_studio_camera_eyedropper_label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (colorSampler.recentSwatches.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("${testTagPrefix}_recent_swatches"),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                colorSampler.recentSwatches.forEachIndexed { index, swatch ->
                    val swatchDesc = stringResource(
                        R.string.world_build_studio_eyedropper_swatch_cd,
                        swatch.toHexString(),
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(MaterialTheme.shapes.small)
                            .linkpointBringIntoViewOnFocus()
                            .audioClickable(enabled = enabled, role = Role.Button) {
                                onApplySrgb(swatch)
                            }
                            .semantics { contentDescription = swatchDesc }
                            .testTag("${testTagPrefix}_recent_swatch_$index"),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = Color(swatch.r, swatch.g, swatch.b, 1f),
                            shape = LocalLinkpointLook.current.badgeShape,
                            borderColor = cs.outline,
                            modifier = Modifier.size(30.dp),
                        ) {}
                    }
                }
            }
        }
    }
}

private data class ActiveColorSampleRequest(
    val onPicked: (SampledSrgbColor) -> Unit,
)

/**
 * Hosts Build Studio's viewport loupe and live CameraX color eyedropper modals plus the shared
 * session recent-swatch tray, keeping `BuildStudioSheet` concise and lifecycle-safe.
 */
@Composable
internal fun rememberBuildStudioColorSamplerState(
    onCaptureViewportBitmap: (suspend () -> Bitmap?)?,
    onStatus: (String, Boolean) -> Unit,
    cameraSessionBinder: CameraColorSessionBinder? = null,
    host: ViewerHost? = null,
): BuildStudioColorSamplerState {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val recentSwatches by BuildStudioRecentSwatchSession.swatches.collectAsStateWithLifecycle()
    val viewportUnavailableMsg = stringResource(R.string.world_build_studio_viewport_eyedropper_unavailable)
    val hasCameraHardware = remember(ctx) { hasCameraHardware(ctx) }

    var cameraPermissionGranted by remember(ctx) { mutableStateOf(hasCameraPermission(ctx)) }
    var cameraPermissionDenied by remember { mutableStateOf(false) }
    var localCameraPermissionRequested by remember { mutableStateOf(false) }
    var activeViewportBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var activeViewportRequest by remember { mutableStateOf<ActiveColorSampleRequest?>(null) }
    var activeCameraRequest by remember { mutableStateOf<ActiveColorSampleRequest?>(null) }
    var captureInFlight by remember { mutableStateOf(false) }

    val hasRequestedCameraPermission: () -> Boolean = { host?.hasRequestedCameraPermission() ?: localCameraPermissionRequested }
    val markCameraPermissionRequested: () -> Unit = {
        localCameraPermissionRequested = true
        host?.markCameraPermissionRequested()
    }
    val cameraPermissionRequester = rememberCameraPermissionRequester(
        reason = CameraPermissionReason.COLOR_EYEDROPPER,
        hasRequestedPermission = hasRequestedCameraPermission,
        markPermissionRequested = markCameraPermissionRequested,
    )

    DisposableEffect(lifecycleOwner, ctx) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val grantedNow = hasCameraPermission(ctx)
                cameraPermissionGranted = grantedNow
                if (grantedNow) {
                    cameraPermissionDenied = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestCameraPermissionForEyedropper(pendingRequest: ActiveColorSampleRequest? = null) {
        cameraPermissionRequester.request(
            onGranted = {
                cameraPermissionGranted = true
                cameraPermissionDenied = false
                pendingRequest?.let { activeCameraRequest = it }
            },
            onDenied = {
                cameraPermissionGranted = false
                cameraPermissionDenied = true
                pendingRequest?.let { activeCameraRequest = it }
            },
        )
    }

    fun closeCameraEyedropper() {
        cameraPermissionRequester.dismissRecovery()
        activeCameraRequest = null
    }

    fun launchViewportCapture(onPicked: (SampledSrgbColor) -> Unit) {
        val capture = onCaptureViewportBitmap
        if (capture == null) {
            onStatus(viewportUnavailableMsg, true)
            return
        }
        if (captureInFlight) return
        captureInFlight = true
        scope.launch {
            try {
                val bmp = try {
                    capture()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (bmp == null || bmp.isRecycled) {
                    onStatus(viewportUnavailableMsg, true)
                } else {
                    activeViewportBitmap = bmp
                    activeViewportRequest = ActiveColorSampleRequest(onPicked = onPicked)
                }
            } finally {
                captureInFlight = false
            }
        }
    }

    fun launchCameraEyedropper(onPicked: (SampledSrgbColor) -> Unit) {
        val currentlyGranted = cameraPermissionRequester.hasPermission()
        cameraPermissionGranted = currentlyGranted
        val request = ActiveColorSampleRequest(onPicked = onPicked)
        if (!hasCameraHardware || currentlyGranted) {
            if (currentlyGranted) {
                cameraPermissionDenied = false
            }
            activeCameraRequest = request
        } else {
            requestCameraPermissionForEyedropper(request)
        }
    }

    val viewportBmp = activeViewportBitmap
    val viewportReq = activeViewportRequest
    if (viewportBmp != null && viewportReq != null) {
        ViewportColorLoupeDialog(
            snapshotBitmap = viewportBmp,
            onColorSelected = { srgb ->
                BuildStudioRecentSwatchSession.record(srgb)
                viewportReq.onPicked(srgb)
                activeViewportRequest = null
                activeViewportBitmap = null
            },
            onDismiss = {
                activeViewportRequest = null
                activeViewportBitmap = null
            },
            recycleOnDispose = true,
        )
    }

    val cameraReq = activeCameraRequest
    if (cameraReq != null) {
        val isCameraPermissionPermanentlyDenied = isRuntimePermissionPermanentlyDenied(
            isGranted = cameraPermissionGranted,
            alreadyRequested = hasRequestedCameraPermission(),
            shouldShowRationale = shouldShowCameraRationale(ctx),
        )
        CameraColorEyedropperDialog(
            hasCameraHardware = hasCameraHardware,
            cameraPermissionGranted = cameraPermissionGranted,
            cameraPermissionDenied = cameraPermissionDenied,
            onRequestCameraPermission = { requestCameraPermissionForEyedropper() },
            onColorSelected = { srgb ->
                BuildStudioRecentSwatchSession.record(srgb)
                cameraReq.onPicked(srgb)
                closeCameraEyedropper()
            },
            onDismiss = ::closeCameraEyedropper,
            onFallbackToViewport = onCaptureViewportBitmap?.let {
                {
                    val callback = cameraReq.onPicked
                    closeCameraEyedropper()
                    launchViewportCapture(callback)
                }
            },
            cameraSessionBinder = cameraSessionBinder,
            isCameraPermissionPermanentlyDenied = isCameraPermissionPermanentlyDenied,
            onOpenAppSettings = {
                cameraPermissionRequester.dismissRecovery()
                val _ = launchAppDetailsSettings(ctx)
            },
        )
    }

    return remember(recentSwatches, onCaptureViewportBitmap) {
        BuildStudioColorSamplerState(
            recentSwatches = recentSwatches,
            canSampleViewport = onCaptureViewportBitmap != null,
            onRequestViewportSample = { _, onPicked -> launchViewportCapture(onPicked) },
            onRequestCameraSample = { _, onPicked -> launchCameraEyedropper(onPicked) },
            onRecordRecentSwatch = { srgb -> BuildStudioRecentSwatchSession.record(srgb) },
        )
    }
}
