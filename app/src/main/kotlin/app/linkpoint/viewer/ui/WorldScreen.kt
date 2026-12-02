package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class ActiveWorldTool { NONE, AREA_SEARCH, PHOTOTOOLS, VOICE_MIXER, RLVA_AUDIT }

@Composable
fun WorldScreen(
    host: ViewerHost,
    zenMode: Boolean = false,
    onToggleZen: () -> Unit = {},
    onFocusChat: () -> Unit = {},
) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val renderer = remember {
        WorldRenderer(
            context = ctx,
            session = host.session,
            meshes = host.meshes,
            textureFetcher = host.textures,
            sculpts = host.sculpts,
            materialFetcher = host.materials,
            animFetcher = host.animations,
        ).also { r ->
            r.onCameraPoseUpdated = host.soundController::updateCameraPose
        }
    }

    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }

    // Synchronize graphics & power-user settings into WorldRenderer.
    val skyIbl by host.dynamicSkyIbl.collectAsState()
    LaunchedEffect(skyIbl) { renderer.dynamicSkyIbl = skyIbl }
    val shadowDetail by host.shadowDetail.collectAsState()
    LaunchedEffect(shadowDetail) { renderer.shadowDetail = shadowDetail }
    val glowOn by host.glowOn.collectAsState()
    LaunchedEffect(glowOn) { renderer.glowOn = glowOn }
    val vramBudgetMb by host.vramBudgetMb.collectAsState()
    LaunchedEffect(vramBudgetMb) { renderer.setVramBudgetMb(vramBudgetMb) }
    val maxArc by host.maxAvatarComplexity.collectAsState()
    val avatarOverrides by host.avatarOverrides.collectAsState()
    LaunchedEffect(maxArc, avatarOverrides) { renderer.setAvatarComplexitySettings(maxArc, avatarOverrides) }
    val stereoEnabled by host.stereoPreviewEnabled.collectAsState()
    LaunchedEffect(stereoEnabled) { renderer.stereoPreviewEnabled = stereoEnabled }
    val gpuSkinning by host.gpuSkinningEnabled.collectAsState()
    LaunchedEffect(gpuSkinning) { renderer.gpuSkinningEnabled = gpuSkinning }
    val shadowScale by host.shadowResolutionScale.collectAsState()
    LaunchedEffect(shadowScale) { renderer.shadowResolutionScale = shadowScale }
    val xrIpdMm by host.xrIpdMm.collectAsState()
    LaunchedEffect(xrIpdMm, stereoEnabled) {
        renderer.cameraRig.stereo = renderer.cameraRig.stereo.copy(
            enabled = stereoEnabled,
            ipdMeters = xrIpdMm / 1000f,
        )
    }
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsState()
    val xrManager = remember(ctx) { OpenXrSessionManager(ctx) }
    DisposableEffect(xrManager, stereoEnabled, xrHeadTracking) {
        xrManager.onHeadPose = { q ->
            renderer.cameraRig.stereo = renderer.cameraRig.stereo.copy(headRotation = q)
        }
        if (stereoEnabled && xrHeadTracking) {
            xrManager.startTracking()
        } else {
            xrManager.stopTracking()
        }
        onDispose {
            xrManager.stopTracking()
            xrManager.onHeadPose = null
        }
    }
    val activeBeacon by host.activeBeacon.collectAsState()
    LaunchedEffect(activeBeacon) { renderer.activeBeacon = activeBeacon }

    val focusTarget by host.focusCameraTarget.collectAsState()
    LaunchedEffect(focusTarget) {
        val target = focusTarget ?: return@LaunchedEffect
        renderer.cameraRig.focusOn(target)
        host.focusCameraTarget.value = null
    }

    val isSeated by host.session.isSeated.collectAsState()
    val quickTouch by host.quickTouchEnabled.collectAsState()
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val axes by host.worldInput.axes.collectAsState()
    val inputConfig by host.worldInput.config.collectAsState()

    var selectedPick by remember { mutableStateOf<PickHit?>(null) }
    var quickTouchBanner by remember { mutableStateOf<Pair<PickHit, String>?>(null) }
    var activeTool by remember { mutableStateOf(ActiveWorldTool.NONE) }
    var camModeLabel by remember { mutableStateOf(renderer.cameraRig.mode.label) }
    var capturingPhoto by remember { mutableStateOf(false) }
    var captureStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(quickTouchBanner) {
        if (quickTouchBanner != null) {
            delay(3200)
            quickTouchBanner = null
        }
    }

    LaunchedEffect(renderer) {
        renderer.onWorldPick = { hit ->
            val targetId = hit.fullId ?: hit.obj.fullId
            if (!hit.isAvatar) {
                host.session.requestObjectProperties(hit.obj.localId, targetId)
            } else if (targetId != null) {
                host.session.requestAgentName(targetId)
            }
            if (!hit.isAvatar && host.quickTouchEnabled.value) {
                host.session.touchObject(hit.obj.localId, hit.faceIndex, hit.worldPoint, hit.uv, hit.st)
                val props = host.session.objectPropertiesFor(hit.obj.localId, targetId)
                val label = props?.name?.takeIf { it.isNotBlank() }
                    ?: targetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                    ?: "Object #${hit.obj.localId}"
                quickTouchBanner = hit to "Touched $label · Face ${hit.faceIndex}"
            } else {
                quickTouchBanner = null
                selectedPick = hit
                activeTool = ActiveWorldTool.NONE
            }
        }
    }

    // Back button closes floating tool drawer or pick sheet first.
    BackHandler(enabled = selectedPick != null || activeTool != ActiveWorldTool.NONE) {
        selectedPick = null
        activeTool = ActiveWorldTool.NONE
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        host.worldInput.worldActive = true
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                host.worldInput.worldActive = true
                renderer.start()
            }
            if (e == Lifecycle.Event.ON_PAUSE) {
                host.worldInput.worldActive = false
                host.worldInput.clearHeld()
                renderer.stop()
            }
        }
        owner.lifecycle.addObserver(obs)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) renderer.start()
        onDispose {
            owner.lifecycle.removeObserver(obs)
            host.worldInput.worldActive = false
            host.worldInput.clearHeld()
            host.session.setMovement(0, 0)
            renderer.onWorldPick = null
            renderer.destroy()
        }
    }

    var pad by remember { mutableStateOf(Offset.Zero) } // -1..1, x right, y down
    var fly by remember { mutableStateOf(false) }
    var up by remember { mutableIntStateOf(0) }
    var stats by remember { mutableStateOf(renderer.stats) }
    var wornHuds by remember { mutableStateOf(renderer.wornHuds) }
    var displayedHud by remember { mutableStateOf(renderer.displayedHudId) }
    var hudMenuOpen by remember { mutableStateOf(false) }

    // Discrete one-shot hardware keyboard & gamepad actions (Standard SL defaults, editable in Settings).
    LaunchedEffect(host.worldInput) {
        host.worldInput.actions.collect { action ->
            when (action) {
                WorldAction.TOGGLE_FLY -> {
                    fly = !fly
                    if (!fly) up = 0
                }
                WorldAction.TOGGLE_RUN -> {
                    host.session.setAlwaysRun(!host.session.alwaysRun.value)
                }
                WorldAction.TOGGLE_MOUSELOOK -> {
                    renderer.cameraRig.toggleMouselook()
                    camModeLabel = renderer.cameraRig.mode.label
                }
                WorldAction.RESET_CAMERA -> {
                    renderer.cameraRig.resetToDefault()
                    camModeLabel = renderer.cameraRig.mode.label
                }
                WorldAction.INTERACT_RETICLE -> {
                    renderer.pickCenter()?.let { hit ->
                        val targetId = hit.fullId ?: hit.obj.fullId
                        if (!hit.isAvatar) host.session.requestObjectProperties(hit.obj.localId, targetId)
                        selectedPick = hit
                        activeTool = ActiveWorldTool.NONE
                    }
                }
                WorldAction.SIT_OR_STAND -> {
                    if (host.session.isSeated.value) {
                        host.session.standUp()
                    } else {
                        val hit = renderer.pickCenter()
                        hit?.fullId?.let { id -> if (!hit.isAvatar) host.session.sitOn(id) }
                    }
                }
                WorldAction.TOGGLE_VOICE_MUTE -> {
                    host.session.voice.setMicrophoneMuted(!host.session.voice.microphoneMuted)
                }
                WorldAction.FOCUS_CHAT -> onFocusChat()
                WorldAction.TOGGLE_ZEN_HUD -> onToggleZen()
                WorldAction.OPEN_QUICK_MENU -> {
                    activeTool = if (activeTool == ActiveWorldTool.AREA_SEARCH) ActiveWorldTool.NONE else ActiveWorldTool.AREA_SEARCH
                }
                else -> Unit
            }
        }
    }

    // Smooth ~60 Hz hardware look/turn/zoom + 10 Hz simulator AgentUpdate movement dispatch.
    LaunchedEffect(Unit) {
        var accumMs = 0L
        while (true) {
            val dt = 0.016f
            val curAxes = host.worldInput.axes.value
            val cfg = host.worldInput.config.value

            // Continuous camera orbit / mouselook / zoom from keyboard chords or right analog stick.
            if (abs(curAxes.lookYaw) > 0.01f || abs(curAxes.lookPitch) > 0.01f) {
                renderer.cameraRig.orbit(
                    deltaYaw = -curAxes.lookYaw * 2.2f * dt,
                    deltaPitch = curAxes.lookPitch * 1.8f * dt,
                )
            }
            if (abs(curAxes.turnYaw) > 0.01f) {
                renderer.cameraRig.orbit(deltaYaw = curAxes.turnYaw * cfg.turnSpeedRadPerSec * dt, deltaPitch = 0f)
            }
            if (abs(curAxes.zoomDelta) > 0.01f) {
                renderer.cameraRig.zoom(-curAxes.zoomDelta * 12f * dt)
            }

            accumMs += 16L
            if (accumMs >= 96L) {
                accumMs = 0L
                val touchFwd = if (pad.y < -0.3f) 1 else if (pad.y > 0.3f) -1 else 0
                val touchStrafe = if (pad.x < -0.3f) 1 else if (pad.x > 0.3f) -1 else 0
                val hwFwd = if (curAxes.moveForward > 0.2f) 1 else if (curAxes.moveForward < -0.2f) -1 else 0
                val hwStrafe = if (curAxes.moveStrafe > 0.2f) 1 else if (curAxes.moveStrafe < -0.2f) -1 else 0
                val hwUp = if (curAxes.moveUp > 0.2f) 1 else if (curAxes.moveUp < -0.2f) -1 else 0
                val hwTurn = if (curAxes.turnYaw > 0.2f) 1 else if (curAxes.turnYaw < -0.2f) -1 else 0

                val fwd = if (hwFwd != 0) hwFwd else touchFwd
                val strafe = if (hwStrafe != 0) hwStrafe else touchStrafe
                val vertical = if (hwUp != 0) hwUp else up

                host.session.setMovement(
                    forward = fwd,
                    strafe = strafe,
                    up = vertical,
                    yaw = renderer.yaw,
                    fly = fly,
                    turn = hwTurn,
                    mouselook = renderer.cameraRig.mode == CameraMode.MOUSELOOK,
                )
                stats = renderer.stats
                wornHuds = renderer.wornHuds
                displayedHud = renderer.displayedHudId
                camModeLabel = renderer.cameraRig.mode.label
            }
            delay(16)
        }
    }

    fun trigger2dSnapshot() {
        val sv = surfaceViewRef ?: return
        capturingPhoto = true
        captureStatus = "Capturing 2D snapshot…"
        scope.launch {
            val saved = SnapshotCapture.save2dSnapshot(ctx, sv)
            captureStatus = if (saved != null) "Saved $saved to Pictures/Linkpoint" else "Snapshot failed"
            capturingPhoto = false
        }
    }

    fun trigger360Panorama() {
        val sv = surfaceViewRef ?: return
        capturingPhoto = true
        captureStatus = "Capturing 6 cubemap views…"
        scope.launch {
            try {
                val origin = renderer.currentEyePosition()
                val poses = renderer.cameraRig.cubemapPoses(origin)
                val captured = ArrayList<Bitmap>(6)
                for ((idx, pose) in poses.withIndex()) {
                    captureStatus = "Capturing 360° face ${idx + 1}/6…"
                    renderer.cubemapPoseOverride = pose
                    delay(80) // allow Filament to draw 2+ clean frames at this face pose
                    val bmp = SnapshotCapture.captureSurfaceBitmap(sv, targetWidth = 512, targetHeight = 512)
                        ?: break
                    captured += bmp
                }
                renderer.cubemapPoseOverride = null
                if (captured.size == 6) {
                    captureStatus = "Stitching equirectangular GPano JPEG…"
                    val saved = SnapshotCapture.stitchAndSave360Panorama(ctx, captured.toTypedArray())
                    captureStatus = if (saved != null) "Saved 360° $saved" else "360° stitch failed"
                } else {
                    captured.forEach { it.recycle() }
                    captureStatus = "360° capture interrupted"
                }
            } finally {
                renderer.cubemapPoseOverride = null
                capturingPhoto = false
            }
        }
    }

    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val hudInsetModifier = if (zenMode) Modifier.systemBarsPadding() else Modifier

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { c ->
                SurfaceView(c).also {
                    surfaceViewRef = it
                    renderer.attach(it)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Subtle center reticle crosshair in Mouselook or when using a game controller.
        if (renderer.cameraRig.mode == CameraMode.MOUSELOOK || axes.hardwareActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(16.dp)
                    .border(1.5.dp, cs.primary.copy(alpha = 0.78f), CircleShape),
            )
        }

        Box(Modifier.fillMaxSize().then(hudInsetModifier)) {
            if (!zenMode) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 8.dp, top = 8.dp, end = 64.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // Compact telemetry strip
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = cs.surface.copy(alpha = 0.78f),
                        contentColor = cs.onSurface,
                        border = if (layout.borderWidth > 0.dp) BorderStroke(layout.borderWidth, cs.outlineVariant.copy(alpha = 0.75f)) else null,
                    ) {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                            val cullSuffix = if (stats.culled > 0) " (${stats.culled} culled)" else ""
                            Text(
                                "${stats.drawn}/${stats.objectsInRegion} objs$cullSuffix · ${stats.fps} fps · ${stats.vramUsedMb}MB",
                                style = MaterialTheme.typography.labelSmall,
                            )
                            val jellySuffix = if (stats.jellyDolls > 0) " · ${stats.jellyDolls} JellyDolls" else ""
                            val attachSuffix = if (stats.attachments > 0) " · ${stats.attachments} att" else ""
                            val gpuSuffix = if (stats.gpuSkinned > 0) " · ${stats.gpuSkinned} GPU-skin" else ""
                            val shadowSuffix = if (stats.sunShadowsActive) " · CSM" else ""
                            Text(
                                "${stats.avatars} avatars$attachSuffix$gpuSuffix$jellySuffix · ${stats.particles} ptcl$shadowSuffix",
                                style = MaterialTheme.typography.labelSmall,
                            )
                            if (stats.meshesPending > 0 || stats.texturesPending > 0) {
                                Text(
                                    "loading: ${stats.meshesPending} meshes, ${stats.texturesPending} textures",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Theme-adapted HUD cockpit toolbar (LCARS pills / Metro tiles / Terminal wireframes / Glass)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VoiceCockpitPill(
                            host = host,
                            onOpenControls = {
                                selectedPick = null
                                activeTool = if (activeTool == ActiveWorldTool.VOICE_MIXER) ActiveWorldTool.NONE else ActiveWorldTool.VOICE_MIXER
                            },
                        )
                        if (stereoEnabled) {
                            ThemedHudChip(
                                label = "Recenter XR",
                                active = true,
                                accent = cs.tertiary,
                                onClick = { xrManager.recenter() },
                                modifier = Modifier.testTag("world_xr_recenter_chip"),
                            )
                            ThemedHudChip(
                                label = "Exit Stereo",
                                active = false,
                                onClick = { host.setStereoPreviewEnabled(false) },
                                modifier = Modifier.testTag("world_xr_exit_chip"),
                            )
                        }
                        ThemedHudChip(
                            label = camModeLabel,
                            icon = Icons.Filled.Videocam,
                            active = renderer.cameraRig.mode != CameraMode.ORBIT,
                            onClick = {
                                renderer.cameraRig.cycleMode()
                                camModeLabel = renderer.cameraRig.mode.label
                            },
                            modifier = Modifier.testTag("world_camera_mode_chip"),
                        )
                        ThemedHudChip(
                            label = "Search",
                            icon = Icons.Filled.Search,
                            active = activeTool == ActiveWorldTool.AREA_SEARCH,
                            onClick = {
                                selectedPick = null
                                activeTool = if (activeTool == ActiveWorldTool.AREA_SEARCH) ActiveWorldTool.NONE else ActiveWorldTool.AREA_SEARCH
                            },
                            modifier = Modifier.testTag("world_area_search_chip"),
                        )
                        ThemedHudChip(
                            label = "Photo",
                            icon = Icons.Filled.CameraAlt,
                            active = activeTool == ActiveWorldTool.PHOTOTOOLS,
                            accent = cs.secondary,
                            onClick = {
                                selectedPick = null
                                activeTool = if (activeTool == ActiveWorldTool.PHOTOTOOLS) ActiveWorldTool.NONE else ActiveWorldTool.PHOTOTOOLS
                            },
                            modifier = Modifier.testTag("world_phototools_chip"),
                        )
                        ThemedHudChip(
                            label = if (quickTouch) "Quick-Touch" else "Sheet Tap",
                            icon = Icons.Filled.Bolt,
                            active = quickTouch,
                            accent = cs.tertiary,
                            onClick = { host.setQuickTouchEnabled(!quickTouch) },
                            modifier = Modifier.testTag("world_quick_touch_chip"),
                        )
                        if (isSeated) {
                            ThemedHudChip(
                                label = "Stand",
                                icon = Icons.Filled.EventSeat,
                                active = true,
                                accent = cs.tertiary,
                                onClick = { host.session.standUp() },
                                modifier = Modifier.testTag("world_stand_up_chip"),
                            )
                        }
                        if (activeBeacon != null) {
                            ThemedHudChip(
                                label = "Beacon",
                                icon = Icons.Filled.Clear,
                                active = true,
                                accent = cs.tertiary,
                                onClick = { host.setActiveBeacon(null) },
                                modifier = Modifier.testTag("world_clear_beacon_chip"),
                            )
                        }
                        if (rlvaEnabled) {
                            ThemedHudChip(
                                label = if (rlvaRestrictions.isEmpty()) "RLVa" else "RLVa (${rlvaRestrictions.size})",
                                icon = Icons.Filled.Shield,
                                active = rlvaRestrictions.isNotEmpty(),
                                accent = cs.tertiary,
                                onClick = {
                                    selectedPick = null
                                    activeTool = if (activeTool == ActiveWorldTool.RLVA_AUDIT) ActiveWorldTool.NONE else ActiveWorldTool.RLVA_AUDIT
                                },
                                modifier = Modifier.testTag("world_rlva_badge"),
                            )
                        }
                    }
                }
            }

            // 1-tap Zen 3D toggle (design §7)
            FilledTonalIconButton(
                onClick = onToggleZen,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = cs.surface.copy(alpha = 0.78f),
                    contentColor = cs.onSurface,
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_zen_toggle"),
            ) {
                Icon(
                    imageVector = if (zenMode) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    contentDescription = if (zenMode) "Exit Zen 3D mode" else "Enter Zen 3D mode",
                )
            }

            // Virtual move pad (auto-dims gracefully when keyboard or controller is active, stays tappable).
            val padSize = 120.dp
            val padAlpha = if (axes.hardwareActive && (inputConfig.keyboardEnabled || inputConfig.gamepadEnabled)) 0.35f else 1f
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(20.dp)
                    .alpha(padAlpha)
                    .size(padSize)
                    .clip(CircleShape)
                    .background(cs.surface.copy(alpha = 0.55f))
                    .border(1.5.dp, cs.outlineVariant.copy(alpha = 0.7f), CircleShape)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { pad = Offset.Zero },
                            onDragEnd = { pad = Offset.Zero },
                            onDragCancel = { pad = Offset.Zero },
                        ) { change, _ ->
                            val r = size.width / 2f
                            val p = (change.position - Offset(r, r))
                            pad = Offset((p.x / r).coerceIn(-1f, 1f), (p.y / r).coerceIn(-1f, 1f))
                        }
                    },
            ) {
                val r = with(LocalDensity.current) { padSize.toPx() } / 2f
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .offset { IntOffset((pad.x * r * 0.6f).roundToInt(), (pad.y * r * 0.6f).roundToInt()) }
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(cs.primary),
                )
            }

            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(20.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (fly) {
                    FilledTonalButton(
                        onClick = {},
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.pointerInput(Unit) {
                            detectDragGestures(onDragStart = { up = 1 }, onDragEnd = { up = 0 }, onDragCancel = { up = 0 }) { _, _ -> }
                        },
                    ) { Text("Up") }
                    FilledTonalButton(
                        onClick = {},
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.pointerInput(Unit) {
                            detectDragGestures(onDragStart = { up = -1 }, onDragEnd = { up = 0 }, onDragCancel = { up = 0 }) { _, _ -> }
                        },
                    ) { Text("Down") }
                }
                FilterChip(
                    selected = fly,
                    onClick = { fly = !fly; if (!fly) up = 0 },
                    shape = MaterialTheme.shapes.small,
                    label = { Text("Fly") },
                    modifier = Modifier.testTag("world_fly_chip"),
                )
                if (wornHuds.isNotEmpty()) {
                    Box {
                        FilterChip(
                            selected = displayedHud != null,
                            onClick = {
                                if (wornHuds.size == 1) {
                                    val only = wornHuds[0].localId
                                    renderer.selectHud(if (displayedHud == only) null else only)
                                    displayedHud = renderer.displayedHudId
                                } else {
                                    hudMenuOpen = true
                                }
                            },
                            shape = MaterialTheme.shapes.small,
                            label = { Text("HUD") },
                            modifier = Modifier.testTag("world_hud_button"),
                        )
                        DropdownMenu(expanded = hudMenuOpen, onDismissRequest = { hudMenuOpen = false }) {
                            for (option in wornHuds) {
                                DropdownMenuItem(
                                    text = { Text(if (displayedHud == option.localId) "${option.label} · shown" else option.label) },
                                    onClick = {
                                        renderer.selectHud(option.localId)
                                        displayedHud = renderer.displayedHudId
                                        hudMenuOpen = false
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("None") },
                                onClick = {
                                    renderer.selectHud(null)
                                    displayedHud = null
                                    hudMenuOpen = false
                                },
                            )
                        }
                    }
                }
            }

            // Persistent bottom-center HUD controls (visible Stand button when seated, quick-touch toast, & context sheet)
            val pick = selectedPick
            val banner = quickTouchBanner
            if (isSeated || banner != null || pick != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = if (pick != null) 12.dp else 24.dp)
                        .widthIn(max = 480.dp)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isSeated) {
                        FilledTonalButton(
                            onClick = { host.session.standUp() },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = cs.tertiaryContainer.copy(alpha = 0.94f),
                                contentColor = cs.onTertiaryContainer,
                            ),
                            border = BorderStroke(1.dp, cs.tertiary.copy(alpha = 0.7f)),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 128.dp, minHeight = 48.dp)
                                .testTag("world_stand_up_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.EventSeat,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                            Text("Stand", style = MaterialTheme.typography.titleSmall)
                        }
                    }

                    if (banner != null && pick == null) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surface.copy(alpha = 0.92f),
                            contentColor = cs.onSurface,
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.75f)),
                            modifier = Modifier.testTag("world_quick_touch_banner"),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = banner.second,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                TextButton(
                                    onClick = {
                                        selectedPick = banner.first
                                        quickTouchBanner = null
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("world_quick_touch_open_sheet"),
                                ) { Text("Menu") }
                            }
                        }
                    }

                    if (pick != null) {
                        val complexityReport = pick.fullId?.let { renderer.avatarComplexityOf(it) }
                        WorldActionSheet(
                            host = host,
                            hit = pick,
                            avatarComplexity = complexityReport,
                            onFocusCamera = { pos ->
                                renderer.cameraRig.focusOn(pos)
                                camModeLabel = renderer.cameraRig.mode.label
                            },
                            onDismiss = { selectedPick = null },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (pick == null) {
                when (activeTool) {
                    ActiveWorldTool.AREA_SEARCH -> AreaSearchPanel(
                        host = host,
                        onFocusTarget = { pos ->
                            renderer.cameraRig.focusOn(pos)
                            camModeLabel = renderer.cameraRig.mode.label
                        },
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 60.dp, end = 10.dp, start = 10.dp, bottom = 10.dp)
                            .widthIn(max = 420.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.PHOTOTOOLS -> PhototoolsDrawer(
                        host = host,
                        cameraRig = renderer.cameraRig,
                        capturing = capturingPhoto,
                        captureStatus = captureStatus,
                        onCapture2d = { trigger2dSnapshot() },
                        onCapture360 = { trigger360Panorama() },
                        onHideHud = {
                            activeTool = ActiveWorldTool.NONE
                            onToggleZen()
                        },
                        onCameraChanged = { camModeLabel = renderer.cameraRig.mode.label },
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 60.dp, end = 10.dp, start = 10.dp, bottom = 10.dp)
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.VOICE_MIXER -> VoiceControlsSheet(
                        host = host,
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 112.dp, start = 10.dp, end = 10.dp, bottom = 10.dp)
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.RLVA_AUDIT -> RlvaAuditSheet(
                        host = host,
                        onClose = { activeTool = ActiveWorldTool.NONE },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = 112.dp, start = 10.dp, end = 10.dp, bottom = 10.dp)
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(),
                    )
                    ActiveWorldTool.NONE -> Unit
                }
            }
        }
    }
}
