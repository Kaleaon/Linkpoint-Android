package app.linkpoint.viewer.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.viewerStringResource

/**
 * Context-specific explanation shown in the microphone permission recovery dialog when
 * `RECORD_AUDIO` has been permanently denied on Android 10–17.
 */
enum class MicrophonePermissionReason {
    VOICE,
    DICTATION,
    SOUND_UPLOAD,
}

/**
 * Context-specific explanation shown in the camera permission recovery dialog when
 * `CAMERA` has been permanently denied on Android 10–17.
 */
enum class CameraPermissionReason {
    TEXTURE_CAPTURE,
    POSE_CAPTURE,
    CAMERA_PASSTHROUGH,
    LIVE_FACE_PUPPETEERING,
    EEP_LIGHTING_MATCH,
    COLOR_EYEDROPPER,
    AR_SPATIAL_INSPECTOR,
}

enum class RuntimePermissionAction {
    GRANTED,
    REQUEST_RUNTIME_PERMISSION,
}

data class RuntimePermissionRecoveryConfig(
    val icon: ImageVector,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    val dialogTag: String,
    val openSettingsTag: String,
    val dismissTag: String,
)

fun microphoneRecoveryConfig(
    reason: MicrophonePermissionReason,
): RuntimePermissionRecoveryConfig = RuntimePermissionRecoveryConfig(
    icon = LinkpointIcons.Media.VoiceMicOff,
    titleRes = when (reason) {
        MicrophonePermissionReason.VOICE -> ViewerResourceBridge.stringResByName("mic_permission_recovery_voice_title", "Microphone access for voice")
        MicrophonePermissionReason.DICTATION -> ViewerResourceBridge.stringResByName("mic_permission_recovery_dictation_title", "Microphone access for dictation")
        MicrophonePermissionReason.SOUND_UPLOAD -> ViewerResourceBridge.stringResByName("mic_permission_recovery_sound_upload_title", "Microphone access for sound recording")
    },
    bodyRes = when (reason) {
        MicrophonePermissionReason.VOICE -> ViewerResourceBridge.stringResByName("mic_permission_recovery_voice_body", "Microphone permission is turned off. Open Android Settings to allow microphone access so you can speak in voice chat and calls.")
        MicrophonePermissionReason.DICTATION -> ViewerResourceBridge.stringResByName("mic_permission_recovery_dictation_body", "Microphone permission is turned off. Open Android Settings to allow microphone access so you can dictate chat messages.")
        MicrophonePermissionReason.SOUND_UPLOAD -> ViewerResourceBridge.stringResByName("mic_permission_recovery_sound_upload_body", "Microphone permission is turned off. Open Android Settings to allow microphone access so you can record sound clips for upload.")
    },
    dialogTag = "mic_permission_recovery_dialog",
    openSettingsTag = "mic_permission_open_settings_button",
    dismissTag = "mic_permission_dismiss_button",
)

fun cameraRecoveryConfig(
    reason: CameraPermissionReason,
): RuntimePermissionRecoveryConfig = RuntimePermissionRecoveryConfig(
    icon = LinkpointIcons.Media.VideoOff,
    titleRes = when (reason) {
        CameraPermissionReason.TEXTURE_CAPTURE -> ViewerResourceBridge.stringResByName("camera_permission_recovery_texture_title", "Camera access for texture capture")
        CameraPermissionReason.POSE_CAPTURE -> ViewerResourceBridge.stringResByName("camera_permission_recovery_pose_title", "Camera access for pose capture")
        CameraPermissionReason.CAMERA_PASSTHROUGH -> ViewerResourceBridge.stringResByName("camera_permission_recovery_passthrough_title", "Camera access for Camera Passthrough")
        CameraPermissionReason.LIVE_FACE_PUPPETEERING -> ViewerResourceBridge.stringResByName("camera_permission_recovery_live_face_title", "Camera access for live face puppeteering")
        CameraPermissionReason.EEP_LIGHTING_MATCH -> ViewerResourceBridge.stringResByName("camera_permission_recovery_eep_lighting_title", "Camera access for EEP lighting match")
        CameraPermissionReason.COLOR_EYEDROPPER -> ViewerResourceBridge.stringResByName("camera_permission_recovery_color_eyedropper_title", "Camera access for color eyedropper")
        CameraPermissionReason.AR_SPATIAL_INSPECTOR -> ViewerResourceBridge.stringResByName("camera_permission_recovery_ar_inspector_title", "Camera access for AR Spatial Inspector")
    },
    bodyRes = when (reason) {
        CameraPermissionReason.TEXTURE_CAPTURE -> ViewerResourceBridge.stringResByName("camera_permission_recovery_texture_body", "Camera permission is turned off. Open Android Settings to allow camera access so you can capture texture photos.")
        CameraPermissionReason.POSE_CAPTURE -> ViewerResourceBridge.stringResByName("camera_permission_recovery_pose_body", "Camera permission is turned off. Open Android Settings to allow camera access so you can capture live body poses and facial expressions.")
        CameraPermissionReason.CAMERA_PASSTHROUGH -> ViewerResourceBridge.stringResByName("camera_permission_recovery_passthrough_body", "Camera permission is turned off. Open Android Settings to allow camera access so you can use Camera Passthrough in Phototools.")
        CameraPermissionReason.LIVE_FACE_PUPPETEERING -> ViewerResourceBridge.stringResByName("camera_permission_recovery_live_face_body", "Camera permission is turned off. Open Android Settings to allow camera access so you can stream live facial expressions to your avatar.")
        CameraPermissionReason.EEP_LIGHTING_MATCH -> ViewerResourceBridge.stringResByName("camera_permission_recovery_eep_lighting_body", "Camera permission is turned off. Open Android Settings to allow camera access so you can sample real-world lighting for your EEP sky.")
        CameraPermissionReason.COLOR_EYEDROPPER -> ViewerResourceBridge.stringResByName("camera_permission_recovery_color_eyedropper_body", "Camera permission is turned off. Open Android Settings to allow camera access so you can sample live colors with the camera eyedropper.")
        CameraPermissionReason.AR_SPATIAL_INSPECTOR -> ViewerResourceBridge.stringResByName("camera_permission_recovery_ar_inspector_body", "Camera permission is turned off. Open Android Settings to allow camera access so you can place and inspect objects in AR.")
    },
    dialogTag = "camera_permission_recovery_dialog",
    openSettingsTag = "camera_permission_open_settings_button",
    dismissTag = "camera_permission_dismiss_button",
)

/**
 * Pure pre-launch decision helper determining whether a runtime permission (`CAMERA`,
 * `RECORD_AUDIO`, etc.) is already granted or should launch the standard OS runtime permission
 * prompt. Ungranted permissions always launch the OS prompt first rather than inferring permanent
 * denial from persisted request flags, which breaks after Android 11+ one-time expiry, unused-app
 * auto-reset, or manual revocation.
 */
fun resolveRuntimePermissionAction(
    isGranted: Boolean,
): RuntimePermissionAction = if (isGranted) {
    RuntimePermissionAction.GRANTED
} else {
    RuntimePermissionAction.REQUEST_RUNTIME_PERMISSION
}

/**
 * Pure post-result decision helper evaluated strictly in the OS permission callback. Returns
 * `true` only when the OS returned denied (`granted == false`) and
 * `Activity.shouldShowRequestPermissionRationale` is `false`.
 */
fun isRuntimePermissionPermanentlyDenied(
    granted: Boolean,
    shouldShowRationale: Boolean,
): Boolean = !granted && !shouldShowRationale

fun hasRuntimePermission(
    context: Context,
    permission: String,
): Boolean = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

fun shouldShowRuntimePermissionRationale(
    context: Context,
    permission: String,
): Boolean {
    val activity = context.findActivity() ?: return false
    return activity.shouldShowRequestPermissionRationale(permission)
}

fun hasRecordAudioPermission(context: Context): Boolean = hasRuntimePermission(
    context = context,
    permission = Manifest.permission.RECORD_AUDIO,
)

fun shouldShowRecordAudioRationale(context: Context): Boolean = shouldShowRuntimePermissionRationale(
    context = context,
    permission = Manifest.permission.RECORD_AUDIO,
)

fun hasCameraPermission(context: Context): Boolean = hasRuntimePermission(
    context = context,
    permission = Manifest.permission.CAMERA,
)

fun shouldShowCameraRationale(context: Context): Boolean = shouldShowRuntimePermissionRationale(
    context = context,
    permission = Manifest.permission.CAMERA,
)

fun hasCameraHardware(context: Context): Boolean = context.packageManager.hasSystemFeature(
    PackageManager.FEATURE_CAMERA_ANY,
)

fun buildAppDetailsSettingsIntent(packageName: String): Intent = Intent(
    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
    Uri.fromParts("package", packageName, null),
)

fun launchAppDetailsSettings(context: Context): Boolean = runCatching {
    val intent = buildAppDetailsSettingsIntent(context.packageName)
    val activity = context.findActivity()
    if (activity != null) {
        activity.startActivity(intent)
    } else {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}.isSuccess

/**
 * Shared runtime permission requester returned by [rememberRuntimePermissionRequester],
 * [rememberMicrophonePermissionRequester], and [rememberCameraPermissionRequester].
 */
class RuntimePermissionRequester internal constructor(
    private val checkPermission: () -> Boolean,
    private val requestPermission: (actionKey: String) -> Unit,
    private val dismissRecoveryDialog: () -> Unit = {},
    private val registerHandlers: (onGranted: (String) -> Unit, onDenied: (String) -> Unit) -> Unit = { _, _ -> },
) {
    fun hasPermission(): Boolean = checkPermission()

    fun request(actionKey: String = DEFAULT_ACTION_KEY) {
        requestPermission(actionKey)
    }

    fun dismissRecovery() {
        dismissRecoveryDialog()
    }

    fun updateHandlers(
        onGranted: (String) -> Unit,
        onDenied: (String) -> Unit,
    ) {
        registerHandlers(onGranted, onDenied)
    }

    companion object {
        const val DEFAULT_ACTION_KEY: String = "default"
    }
}

typealias MicrophonePermissionRequester = RuntimePermissionRequester
typealias CameraPermissionRequester = RuntimePermissionRequester

/**
 * Creates a shared Compose controller for `RECORD_AUDIO` requests that:
 * 1. Always launches the native runtime permission request when `RECORD_AUDIO` is not granted.
 * 2. Detects permanent denial only in the OS permission callback when `granted` is `false` and
 *    [android.app.Activity.shouldShowRequestPermissionRationale] is `false` on the safely unwrapped
 *    host `Activity`.
 * 3. Displays a [ThemedAlertDialog] routing the user to Android App Settings.
 * 4. Persists pending action keys, recovery dialog visibility, and Settings-return tracking via
 *    [rememberSaveable] so results and `ON_RESUME` continuations survive Activity recreation.
 */
@Composable
fun rememberMicrophonePermissionRequester(
    host: ViewerHost,
    reason: MicrophonePermissionReason,
    onGranted: (actionKey: String) -> Unit = {},
    onDenied: (actionKey: String) -> Unit = {},
): MicrophonePermissionRequester = rememberMicrophonePermissionRequester(
    reason = reason,
    hasRequestedPermission = { host.hasRequestedMicrophonePermission() },
    markPermissionRequested = { host.markMicrophonePermissionRequested() },
    onGranted = onGranted,
    onDenied = onDenied,
)

@Composable
fun rememberMicrophonePermissionRequester(
    reason: MicrophonePermissionReason,
    hasRequestedPermission: () -> Boolean,
    markPermissionRequested: () -> Unit,
    checkPermissionOverride: (() -> Boolean)? = null,
    shouldShowRationaleOverride: (() -> Boolean)? = null,
    openSettingsOverride: (() -> Boolean)? = null,
    onGranted: (actionKey: String) -> Unit = {},
    onDenied: (actionKey: String) -> Unit = {},
): MicrophonePermissionRequester {
    val context = LocalContext.current
    return rememberRuntimePermissionRequester(
        recoveryConfig = microphoneRecoveryConfig(reason),
        hasRequestedPermission = hasRequestedPermission,
        markPermissionRequested = markPermissionRequested,
        checkPermission = checkPermissionOverride ?: { hasRecordAudioPermission(context) },
        shouldShowRationale = shouldShowRationaleOverride ?: { shouldShowRecordAudioRationale(context) },
        openSettings = openSettingsOverride ?: { launchAppDetailsSettings(context) },
        onGranted = onGranted,
        onDenied = onDenied,
        rememberPermissionLauncher = { onResult ->
            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
                onResult = onResult,
            )
            remember(permissionLauncher) {
                { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
            }
        },
    )
}

@Composable
fun rememberMicrophonePermissionRequester(
    reason: MicrophonePermissionReason,
    hasRequestedPermission: () -> Boolean,
    markPermissionRequested: () -> Unit,
    checkPermission: () -> Boolean,
    shouldShowRationale: () -> Boolean,
    launchPermissionRequest: ((Boolean) -> Unit) -> Unit,
    openSettings: () -> Boolean,
    onGranted: (actionKey: String) -> Unit = {},
    onDenied: (actionKey: String) -> Unit = {},
): MicrophonePermissionRequester = rememberRuntimePermissionRequester(
    recoveryConfig = microphoneRecoveryConfig(reason),
    hasRequestedPermission = hasRequestedPermission,
    markPermissionRequested = markPermissionRequested,
    checkPermission = checkPermission,
    shouldShowRationale = shouldShowRationale,
    openSettings = openSettings,
    onGranted = onGranted,
    onDenied = onDenied,
    rememberPermissionLauncher = { onResult ->
        val currentLaunch by rememberUpdatedState(launchPermissionRequest)
        val currentOnResult by rememberUpdatedState(onResult)
        remember {
            { currentLaunch(currentOnResult) }
        }
    },
)

/**
 * Creates a shared Compose controller for `CAMERA` requests backed by [ViewerHost]'s persisted
 * camera permission request flag.
 */
@Composable
fun rememberCameraPermissionRequester(
    host: ViewerHost,
    reason: CameraPermissionReason,
    onGranted: (actionKey: String) -> Unit = {},
    onDenied: (actionKey: String) -> Unit = {},
): CameraPermissionRequester = rememberCameraPermissionRequester(
    reason = reason,
    hasRequestedPermission = { host.hasRequestedCameraPermission() },
    markPermissionRequested = { host.markCameraPermissionRequested() },
    onGranted = onGranted,
    onDenied = onDenied,
)

/**
 * Creates a shared Compose controller for `CAMERA` requests using explicit persistence callbacks
 * (for composables like `PoseCaptureDialog` that may be composed standalone without a [ViewerHost]).
 */
@Composable
fun rememberCameraPermissionRequester(
    reason: CameraPermissionReason,
    hasRequestedPermission: () -> Boolean,
    markPermissionRequested: () -> Unit,
    checkPermissionOverride: (() -> Boolean)? = null,
    onGranted: (actionKey: String) -> Unit = {},
    onDenied: (actionKey: String) -> Unit = {},
): CameraPermissionRequester = rememberCameraPermissionRequesterWithOverrides(
    reason = reason,
    hasRequestedPermission = hasRequestedPermission,
    markPermissionRequested = markPermissionRequested,
    checkPermissionOverride = checkPermissionOverride,
    onGranted = onGranted,
    onDenied = onDenied,
)

@Composable
fun rememberCameraPermissionRequesterWithOverrides(
    reason: CameraPermissionReason,
    hasRequestedPermission: () -> Boolean,
    markPermissionRequested: () -> Unit,
    checkPermissionOverride: (() -> Boolean)? = null,
    shouldShowRationaleOverride: (() -> Boolean)? = null,
    openSettingsOverride: (() -> Boolean)? = null,
    onGranted: (actionKey: String) -> Unit = {},
    onDenied: (actionKey: String) -> Unit = {},
): CameraPermissionRequester {
    val context = LocalContext.current
    return rememberRuntimePermissionRequester(
        recoveryConfig = cameraRecoveryConfig(reason),
        hasRequestedPermission = hasRequestedPermission,
        markPermissionRequested = markPermissionRequested,
        checkPermission = checkPermissionOverride ?: { hasCameraPermission(context) },
        shouldShowRationale = shouldShowRationaleOverride ?: { shouldShowCameraRationale(context) },
        openSettings = openSettingsOverride ?: { launchAppDetailsSettings(context) },
        onGranted = onGranted,
        onDenied = onDenied,
        rememberPermissionLauncher = { onResult ->
            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
                onResult = onResult,
            )
            remember(permissionLauncher) {
                { permissionLauncher.launch(Manifest.permission.CAMERA) }
            }
        },
    )
}

@Composable
fun rememberCameraPermissionRequester(
    reason: CameraPermissionReason,
    hasRequestedPermission: () -> Boolean,
    markPermissionRequested: () -> Unit,
    checkPermission: () -> Boolean,
    shouldShowRationale: () -> Boolean,
    launchPermissionRequest: ((Boolean) -> Unit) -> Unit,
    openSettings: () -> Boolean,
    onGranted: (actionKey: String) -> Unit = {},
    onDenied: (actionKey: String) -> Unit = {},
): CameraPermissionRequester = rememberRuntimePermissionRequester(
    recoveryConfig = cameraRecoveryConfig(reason),
    hasRequestedPermission = hasRequestedPermission,
    markPermissionRequested = markPermissionRequested,
    checkPermission = checkPermission,
    shouldShowRationale = shouldShowRationale,
    openSettings = openSettings,
    onGranted = onGranted,
    onDenied = onDenied,
    rememberPermissionLauncher = { onResult ->
        val currentLaunch by rememberUpdatedState(launchPermissionRequest)
        val currentOnResult by rememberUpdatedState(onResult)
        remember {
            { currentLaunch(currentOnResult) }
        }
    },
)

@Composable
fun rememberRuntimePermissionRequester(
    recoveryConfig: RuntimePermissionRecoveryConfig,
    @Suppress("UNUSED_PARAMETER") hasRequestedPermission: () -> Boolean,
    markPermissionRequested: () -> Unit,
    checkPermission: () -> Boolean,
    shouldShowRationale: () -> Boolean,
    openSettings: () -> Boolean,
    onGranted: (actionKey: String) -> Unit = {},
    onDenied: (actionKey: String) -> Unit = {},
    rememberPermissionLauncher: @Composable (onResult: (Boolean) -> Unit) -> () -> Unit,
): RuntimePermissionRequester {
    var pendingActionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showRecoveryDialog by rememberSaveable { mutableStateOf(false) }
    var awaitingSettingsResume by rememberSaveable { mutableStateOf(false) }

    val grantedHandlerState = remember { mutableStateOf(onGranted) }
    val deniedHandlerState = remember { mutableStateOf(onDenied) }
    val hasOverriddenHandlers = remember { mutableStateOf(false) }
    if (!hasOverriddenHandlers.value) {
        grantedHandlerState.value = onGranted
        deniedHandlerState.value = onDenied
    }

    val currentMarkPermissionRequested by rememberUpdatedState(markPermissionRequested)
    val currentCheckPermission by rememberUpdatedState(checkPermission)
    val currentShouldShowRationale by rememberUpdatedState(shouldShowRationale)
    val currentOpenSettings by rememberUpdatedState(openSettings)

    fun handlePermissionResult(granted: Boolean) {
        currentMarkPermissionRequested()
        val actionKey = pendingActionKey
        if (granted) {
            pendingActionKey = null
            showRecoveryDialog = false
            awaitingSettingsResume = false
            if (actionKey != null) {
                grantedHandlerState.value(actionKey)
            }
            return
        }
        val permanentlyDenied = isRuntimePermissionPermanentlyDenied(
            granted = false,
            shouldShowRationale = currentShouldShowRationale(),
        )
        if (permanentlyDenied && actionKey != null) {
            showRecoveryDialog = true
        } else {
            pendingActionKey = null
            showRecoveryDialog = false
            awaitingSettingsResume = false
            if (actionKey != null) {
                deniedHandlerState.value(actionKey)
            }
        }
    }

    val currentHandlePermissionResult by rememberUpdatedState(::handlePermissionResult)
    val launchPermissionRequest = rememberPermissionLauncher { granted ->
        currentHandlePermissionResult(granted)
    }
    val currentLaunchPermissionRequest by rememberUpdatedState(launchPermissionRequest)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (awaitingSettingsResume) {
                    awaitingSettingsResume = false
                    showRecoveryDialog = false
                    val actionKey = pendingActionKey
                    pendingActionKey = null
                    if (actionKey != null) {
                        if (currentCheckPermission()) {
                            grantedHandlerState.value(actionKey)
                        } else {
                            deniedHandlerState.value(actionKey)
                        }
                    }
                } else if (showRecoveryDialog && currentCheckPermission()) {
                    showRecoveryDialog = false
                    val actionKey = pendingActionKey
                    pendingActionKey = null
                    if (actionKey != null) {
                        grantedHandlerState.value(actionKey)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (showRecoveryDialog) {
        RuntimePermissionRecoveryDialog(
            config = recoveryConfig,
            onOpenSettings = {
                showRecoveryDialog = false
                awaitingSettingsResume = true
                val launched = currentOpenSettings()
                if (!launched) {
                    awaitingSettingsResume = false
                    val actionKey = pendingActionKey
                    pendingActionKey = null
                    if (actionKey != null) {
                        deniedHandlerState.value(actionKey)
                    }
                }
            },
            onDismiss = {
                showRecoveryDialog = false
                awaitingSettingsResume = false
                val actionKey = pendingActionKey
                pendingActionKey = null
                if (actionKey != null) {
                    deniedHandlerState.value(actionKey)
                }
            },
        )
    }

    return remember {
        RuntimePermissionRequester(
            checkPermission = { currentCheckPermission() },
            requestPermission = { actionKey ->
                when (resolveRuntimePermissionAction(isGranted = currentCheckPermission())) {
                    RuntimePermissionAction.GRANTED -> {
                        pendingActionKey = null
                        showRecoveryDialog = false
                        awaitingSettingsResume = false
                        grantedHandlerState.value(actionKey)
                    }

                    RuntimePermissionAction.REQUEST_RUNTIME_PERMISSION -> {
                        pendingActionKey = actionKey
                        showRecoveryDialog = false
                        awaitingSettingsResume = false
                        currentMarkPermissionRequested()
                        currentLaunchPermissionRequest()
                    }
                }
            },
            dismissRecoveryDialog = {
                showRecoveryDialog = false
                pendingActionKey = null
                awaitingSettingsResume = false
            },
            registerHandlers = { granted, denied ->
                hasOverriddenHandlers.value = true
                grantedHandlerState.value = granted
                deniedHandlerState.value = denied
            },
        )
    }
}

@Composable
fun RuntimePermissionRecoveryDialog(
    config: RuntimePermissionRecoveryConfig,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = config.icon,
                contentDescription = null,
            )
        },
        title = {
            Text(text = stringResource(config.titleRes))
        },
        text = {
            Text(text = stringResource(config.bodyRes))
        },
        confirmButton = {
            ThemedButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .testTag(config.openSettingsTag),
            ) {
                Text(text = viewerStringResource("mic_permission_recovery_open_settings", "Open Settings"))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                    .testTag(config.dismissTag),
            ) {
                Text(text = viewerStringResource("mic_permission_recovery_cancel", "Cancel"))
            }
        },
        modifier = Modifier.testTag(config.dialogTag),
    )
}
