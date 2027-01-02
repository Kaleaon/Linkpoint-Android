package app.linkpoint.viewer.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.atan2

/** Live controller button & stick telemetry used by the Visual Controller Mapper in Settings. */
data class GamepadLiveState(
    val pressedButtons: Set<Int> = emptySet(),
    val leftStickX: Float = 0f,
    val leftStickY: Float = 0f,
    val rightStickX: Float = 0f,
    val rightStickY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
    val lastButtonCode: Int? = null,
)

class WorldInputController(
    initialConfig: InputConfig = InputConfig.DEFAULT,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val expiryScope: CoroutineScope? = null,
    private val connectedGamepadsProvider: () -> List<String> = ::querySystemConnectedGamepads,
    private val connectedGamepadIdsProvider: () -> List<Int> = ::querySystemConnectedGamepadIds,
) : TextInputFocusController {
    companion object {
        const val HARDWARE_ACTIVE_TIMEOUT_MS: Long = 10_000L
        private const val FALLBACK_INPUT_DEVICE_KEY: Int = 0
        private const val ANALOG_TRIGGER_PRESS_THRESHOLD: Float = 0.55f
        private const val ANALOG_TRIGGER_RELEASE_THRESHOLD: Float = 0.40f

        /** Camera zoom distance change in meters per vertical mouse scroll tick (`AXIS_VSCROLL = 1.0`). */
        const val MOUSE_SCROLL_ZOOM_METERS_PER_TICK: Float = 0.8f

        /** Maximum interval between consecutive non-repeat forward presses to engage tap-tap-hold sprint. */
        const val TAP_TAP_HOLD_RUN_WINDOW_MS: Long = 400L

        /** Number of radial slices on the gamepad Action Wheel. */
        const val ACTION_WHEEL_SLICE_COUNT: Int = 8

        /**
         * Maps a raw right-stick deflection ([rawX], [rawY]) to a clockwise 0..7 radial slice index
         * starting at top (`-90°`), returning `null` when inside [deadzone] so stick drift never
         * highlights or triggers an unintended slice.
         */
        fun resolveActionWheelSliceIndex(
            rawX: Float,
            rawY: Float,
            deadzone: Float,
            sliceCount: Int = ACTION_WHEEL_SLICE_COUNT,
        ): Int? {
            if (sliceCount <= 0) return null
            val (sx, sy) = InputConfig.shapeStick(
                rawX = rawX,
                rawY = rawY,
                deadzone = deadzone,
                quadratic = false,
            )
            if (sx == 0f && sy == 0f) return null
            val sweepDeg = 360f / sliceCount
            val startOffsetDeg = -90f - sweepDeg * 0.5f
            val angleDeg = Math.toDegrees(atan2(sy.toDouble(), sx.toDouble())).toFloat()
            val shifted = ((angleDeg - startOffsetDeg) % 360f + 360f) % 360f
            return (shifted / sweepDeg).toInt().coerceIn(0, sliceCount - 1)
        }

        private fun querySystemConnectedGamepads(): List<String> {
            val names = ArrayList<String>()
            val ids = runCatching { InputDevice.getDeviceIds() }.getOrNull() ?: IntArray(0)
            for (id in ids) {
                val dev = InputDevice.getDevice(id) ?: continue
                val src = dev.sources
                val isPad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                    (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                if (isPad && !dev.isVirtual) {
                    names += dev.name.orEmpty().ifBlank { "Controller #$id" }
                }
            }
            return names.distinct()
        }

        private fun querySystemConnectedGamepadIds(): List<Int> {
            val padIds = ArrayList<Int>()
            val ids = runCatching { InputDevice.getDeviceIds() }.getOrNull() ?: IntArray(0)
            for (id in ids) {
                val dev = InputDevice.getDevice(id) ?: continue
                val src = dev.sources
                val isPad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                    (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                if (isPad && !dev.isVirtual) {
                    padIds += id
                }
            }
            return padIds
        }
    }
    private val _config = MutableStateFlow(initialConfig)
    val config: StateFlow<InputConfig> = _config.asStateFlow()

    private val _axes = MutableStateFlow(InputAxesState())
    val axes: StateFlow<InputAxesState> = _axes.asStateFlow()

    private val _hardwareActive = MutableStateFlow(false)
    val hardwareActive: StateFlow<Boolean> = _hardwareActive.asStateFlow()

    private val _actions = MutableSharedFlow<WorldAction>(extraBufferCapacity = 32)

    /** One-shot discrete actions (Toggle Fly, Toggle Mouselook, Interact, Reset Camera, etc.). */
    val actions: SharedFlow<WorldAction> = _actions.asSharedFlow()

    private val _actionWheelState = MutableStateFlow(ActionWheelState())

    /** Live state for the target-free gamepad radial Action Wheel (keeps locomotion active while open). */
    val actionWheelState: StateFlow<ActionWheelState> = _actionWheelState.asStateFlow()

    private val _actionWheelEvents = MutableSharedFlow<ActionWheelEvent>(extraBufferCapacity = 16)

    /** One-shot confirmation and dismissal events for the gamepad radial Action Wheel. */
    val actionWheelEvents: SharedFlow<ActionWheelEvent> = _actionWheelEvents.asSharedFlow()

    private val _viewportFocusEscapeRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /**
     * One-shot requests emitted when a hardware keypad escape key (`Menu`, `Soft Left`, `Soft Right`)
     * is pressed while the 3D viewport holds focus with no overlay or text input active.
     */
    val viewportFocusEscapeRequests: SharedFlow<Unit> = _viewportFocusEscapeRequests.asSharedFlow()

    private val _movementPulses = MutableSharedFlow<WorldAction>(extraBufferCapacity = 32)

    /**
     * One-shot key-down pulses for holdable movement/camera actions so rapid nav-key taps
     * (where ACTION_DOWN and ACTION_UP arrive between frame ticks) still register a clean step.
     */
    val movementPulses: SharedFlow<WorldAction> = _movementPulses.asSharedFlow()

    private val _mouseScrollZoom = MutableSharedFlow<Float>(extraBufferCapacity = 32)

    /**
     * Camera zoom deltas in meters emitted from physical mouse `ACTION_SCROLL` (`AXIS_VSCROLL`) events.
     * Negative values zoom in (scroll up); positive values zoom out (scroll down).
     */
    val mouseScrollZoom: SharedFlow<Float> = _mouseScrollZoom.asSharedFlow()

    private val _windowHasFocus = MutableStateFlow(true)

    /** True while the hosting activity window currently holds OS window focus. */
    val windowHasFocus: StateFlow<Boolean> = _windowHasFocus.asStateFlow()

    private val _pointerCaptured = MutableStateFlow(false)

    /** True while Android hardware pointer capture is currently active on the 3D viewport. */
    val pointerCaptured: StateFlow<Boolean> = _pointerCaptured.asStateFlow()

    private val _textInputFocusedState = MutableStateFlow(false)

    /** Observable state mirror of [textInputFocused] for Compose effects such as pointer-capture gating. */
    override val textInputFocusedState: StateFlow<Boolean> = _textInputFocusedState.asStateFlow()

    private val _overlayOpenState = MutableStateFlow(false)

    /** Observable state mirror of [overlayOpen] for Compose consumers such as shell shortcut gating. */
    val overlayOpenState: StateFlow<Boolean> = _overlayOpenState.asStateFlow()

    private val _connectedGamepads = MutableStateFlow<List<String>>(emptyList())
    val connectedGamepads: StateFlow<List<String>> = _connectedGamepads.asStateFlow()

    private val _activeGamepadDeviceId = MutableStateFlow<Int?>(null)

    /** Most recently active physical (non-virtual) gamepad `InputDevice` ID, or `null` when none is active. */
    val activeGamepadDeviceId: StateFlow<Int?> = _activeGamepadDeviceId.asStateFlow()

    private val _activeInputModality = MutableStateFlow(InputModality.TOUCH)

    /** Most recently used input modality (touchscreen, hardware keyboard, or physical gamepad). */
    val activeInputModality: StateFlow<InputModality> = _activeInputModality.asStateFlow()

    private val _gamepadLive = MutableStateFlow(GamepadLiveState())

    /** Live controller buttons + sticks state for visual diagnostics in the Settings mapper. */
    val gamepadLive: StateFlow<GamepadLiveState> = _gamepadLive.asStateFlow()

    /** True while the 3D World screen is active and eligible for hardware input. */
    @Volatile private var _worldActive: Boolean = false
    var worldActive: Boolean
        get() = _worldActive
        set(value) {
            val prev = _worldActive
            _worldActive = value
            if (prev != value) clearHeld()
        }

    /**
     * Idempotent focus lease representing a single focused text input registered with a
     * [WorldInputController]. Calling [release] (or [close]) more than once is a safe no-op.
     */
    class TextInputFocusLease internal constructor(
        private val controller: WorldInputController,
        private val token: Any,
    ) : app.linkpoint.viewer.input.TextInputFocusLease {
        private val released = AtomicBoolean(false)

        val isActive: Boolean
            get() = !released.get()

        override fun release() {
            if (released.compareAndSet(false, true)) {
                controller.releaseTextInputFocus(token)
            }
        }

        override fun close() {
            release()
        }
    }

    private val textInputFocusLock = Any()
    private val activeTextInputFocusTokens = HashSet<Any>()

    /** True while any TextField / IME editor holds an active focus lease; prevents WASD from moving while typing. */
    @Volatile private var _textInputFocused: Boolean = false
    override val textInputFocused: Boolean
        get() = _textInputFocused

    /** Number of currently active text-input focus leases held on this controller. */
    override val activeTextInputFocusCount: Int
        get() = synchronized(textInputFocusLock) { activeTextInputFocusTokens.size }

    /**
     * Acquires an idempotent text-input focus lease. While at least one lease is active,
     * [textInputFocused] and [textInputFocusedState] remain `true`. Transitioning from 0 to 1
     * active leases clears any held 3D movement inputs via [clearHeld].
     */
    override fun acquireTextInputFocus(): TextInputFocusLease {
        val token = Any()
        var transitionedToFocused = false
        synchronized(textInputFocusLock) {
            val wasEmpty = activeTextInputFocusTokens.isEmpty()
            activeTextInputFocusTokens.add(token)
            if (wasEmpty) {
                _textInputFocused = true
                _textInputFocusedState.value = true
                transitionedToFocused = true
            }
        }
        if (transitionedToFocused) {
            clearHeld()
        }
        return TextInputFocusLease(controller = this, token = token)
    }

    private fun releaseTextInputFocus(token: Any) {
        var transitionedToUnfocused = false
        synchronized(textInputFocusLock) {
            if (!activeTextInputFocusTokens.remove(token)) return
            if (activeTextInputFocusTokens.isEmpty()) {
                _textInputFocused = false
                _textInputFocusedState.value = false
                transitionedToUnfocused = true
            }
        }
        if (transitionedToUnfocused) {
            clearHeld()
        }
    }

    /**
     * True while the 3D viewport (`WorldSurfaceView`) holds keyboard focus rather than Compose
     * HUD chips, drawers, or app navigation controls. Losing 3D viewport focus clears held axes.
     */
    @Volatile private var _viewportFocused: Boolean = true
    var viewportFocused: Boolean
        get() = _viewportFocused
        set(value) {
            val prev = _viewportFocused
            _viewportFocused = value
            if (prev && !value) clearHeld()
        }

    /**
     * True while any overlay, drawer, dropdown, or modal dialog is open on `WorldScreen`.
     * Opening an overlay suppresses 3D bindings and clears any held movement axes.
     */
    @Volatile private var _overlayOpen: Boolean = false
    var overlayOpen: Boolean
        get() = _overlayOpen
        set(value) {
            val prev = _overlayOpen
            _overlayOpen = value
            _overlayOpenState.value = value
            if (prev != value) clearHeld()
        }

    /**
     * True while the Visual Controller Mapper UI is mounted in Settings so physical controller
     * presses/sticks update [_gamepadLive] without affecting the 3D world.
     */
    @Volatile var visualMapperActive: Boolean = false
        set(value) {
            val prev = field
            field = value
            if (!value) {
                _gamepadLive.value = GamepadLiveState()
                if (prev) clearHeld()
            }
        }

    /** Optional live listener set by ControlsSettingsScreen while waiting for the user to press a key/button. */
    @Volatile var captureListener: ((CapturedInput) -> Unit)? = null

    /** Optional callback invoked when `Escape` or `Back` cancels key-rebind capture without overwriting bindings. */
    @Volatile var captureCancelListener: (() -> Unit)? = null

    /** True while keyboard focus sits on a button inside the rebind dialog (e.g. "Clear Binding" or "Cancel"). */
    @Volatile var captureDialogButtonFocused: Boolean = false

    /** True while the active rebind capture dialog targets a gamepad slot, letting keyboard/Switch Access navigation reach Compose. */
    @Volatile var captureGamepadOnly: Boolean = false

    private sealed interface HeldInputSource {
        val deviceKey: Int

        data class Keyboard(override val deviceKey: Int, val chord: KeyChord) : HeldInputSource

        data class Gamepad(override val deviceKey: Int, val buttonCode: Int) : HeldInputSource
    }

    private val heldSources = HashMap<WorldAction, MutableSet<HeldInputSource>>()
    private val activeGestureHotkeyCodes = HashMap<Int, MutableSet<Int>>()
    private val digitalPadButtonsSeen = HashMap<Int, MutableSet<Int>>()
    private val gamepadStates = HashMap<Int, PerDeviceGamepadState>()
    private val analogTriggerCapabilities = HashMap<Int, AnalogTriggerCapability>()
    private var lastForwardTapDownMs: Long? = null
    private var forwardTapSprintLatched: Boolean = false
    private var actionWheelTriggerHeld: Boolean = false
    private var actionWheelRightStickActive: Boolean = false

    /** Open the target-free radial Action Wheel without halting locomotion or clearing [viewportFocused]. */
    fun openActionWheel() {
        actionWheelRightStickActive = false
        _actionWheelState.value = ActionWheelState(isOpen = true)
        recomputeAxes()
    }

    /** Drill into the sub-ring for [categoryIndex], opening the Action Wheel if needed. */
    fun openActionWheelSubRing(categoryIndex: Int) {
        actionWheelRightStickActive = false
        _actionWheelState.value = ActionWheelState(
            isOpen = true,
            highlightedSliceIndex = null,
            activeCategoryIndex = categoryIndex,
        )
        recomputeAxes()
    }

    /** Return from a sub-ring to the top-level Action Wheel ring. */
    fun exitActionWheelSubRing() {
        actionWheelRightStickActive = false
        _actionWheelState.update { current ->
            if (!current.isOpen) {
                current
            } else {
                current.copy(
                    activeCategoryIndex = null,
                    highlightedSliceIndex = current.activeCategoryIndex,
                )
            }
        }
    }

    /** Update the highlighted slice index while the Action Wheel is open. */
    fun setActionWheelHighlightedSlice(index: Int?) {
        actionWheelRightStickActive = false
        _actionWheelState.update { current ->
            if (!current.isOpen) {
                current
            } else {
                current.copy(highlightedSliceIndex = index?.coerceIn(0, ACTION_WHEEL_SLICE_COUNT - 1))
            }
        }
    }

    /** Close the radial Action Wheel and resume right-stick camera look. */
    fun closeActionWheel(emitDismissed: Boolean = false) {
        actionWheelTriggerHeld = false
        actionWheelRightStickActive = false
        val wasOpen = _actionWheelState.value.isOpen
        if (wasOpen) {
            _actionWheelState.value = ActionWheelState()
            recomputeAxes()
            if (emitDismissed) {
                val _ = _actionWheelEvents.tryEmit(ActionWheelEvent.Dismissed)
            }
        }
    }

    private val hardwareActiveLock = Any()
    private val expiryJobLock = Any()
    private var expiryJob: Job? = null

    @Volatile private var lastKeyboardHardwareMs = 0L

    @Volatile private var lastGamepadHardwareMs = 0L

    val lastHardwareEventMs: Long
        get() = maxOf(lastKeyboardHardwareMs, lastGamepadHardwareMs)

    /**
     * Records a touchscreen interaction so world haptics immediately route back to the phone
     * instead of staying pinned to an idle Bluetooth gamepad. Ignores non-touchscreen motion
     * sources (such as joystick, gamepad, or mouse hover) so controller input never clears
     * gamepad modality.
     */
    fun onTouchInteraction(source: Int = InputDevice.SOURCE_TOUCHSCREEN) {
        if ((source and InputDevice.SOURCE_TOUCHSCREEN) != InputDevice.SOURCE_TOUCHSCREEN) return
        _activeInputModality.value = InputModality.TOUCH
    }

    /**
     * Returns the active physical gamepad `InputDevice` ID for world haptic routing only when
     * the player's active input modality is [InputModality.GAMEPAD] and physical gamepad input
     * occurred within [HARDWARE_ACTIVE_TIMEOUT_MS].
     */
    fun activeGamepadIdForHaptics(nowMs: Long = clockMs()): Int? {
        val deviceId = _activeGamepadDeviceId.value ?: return null
        if (_activeInputModality.value != InputModality.GAMEPAD) return null
        val lastGamepadMs = lastGamepadHardwareMs
        if (lastGamepadMs <= 0L) return null
        return if ((nowMs - lastGamepadMs) < HARDWARE_ACTIVE_TIMEOUT_MS) deviceId else null
    }

    fun updateConfig(newConfig: InputConfig) {
        _config.value = newConfig
        clearHeld()
    }

    /** Synchronize OS window focus transitions from `MainActivity.onWindowFocusChanged`. */
    fun setWindowHasFocus(hasFocus: Boolean) {
        _windowHasFocus.value = hasFocus
        if (!hasFocus) {
            _pointerCaptured.value = false
            clearHeld()
        }
    }

    private fun canControlWorld(requireViewportFocus: Boolean = true): Boolean = _windowHasFocus.value &&
        _worldActive &&
        !_textInputFocused &&
        !_overlayOpen &&
        (!requireViewportFocus || _viewportFocused)

    /** Optional callback invoked synchronously whenever [setPointerCaptured] updates pointer capture state. */
    var onPointerCaptureChangedListener: ((hasCapture: Boolean) -> Unit)? = null

    /** Synchronize Android pointer capture state from `Window.Callback.onPointerCaptureChanged` or `WorldSurfaceView`. */
    fun setPointerCaptured(captured: Boolean) {
        _pointerCaptured.value = captured
        onPointerCaptureChangedListener?.invoke(captured)
    }

    fun refreshConnectedGamepads() {
        val connected = connectedGamepadsProvider().distinct()
        _connectedGamepads.value = connected
        val currentActive = _activeGamepadDeviceId.value
        if (currentActive != null) {
            val connectedIds = connectedGamepadIdsProvider()
            if (connected.isEmpty() || (connectedIds.isNotEmpty() && currentActive !in connectedIds)) {
                _activeGamepadDeviceId.value = null
            }
        }
        refreshHardwareActive()
    }

    fun onHardwareDeviceRemoved(removedDeviceId: Int? = null) {
        val connected = connectedGamepadsProvider().distinct()
        _connectedGamepads.value = connected
        val currentActive = _activeGamepadDeviceId.value
        if (connected.isEmpty()) {
            _activeGamepadDeviceId.value = null
            lastGamepadHardwareMs = 0L
            if (!isRecentHardware(clockMs())) {
                cancelHardwareExpiry()
            }
            if (removedDeviceId == null) {
                analogTriggerCapabilities.clear()
                clearHeld()
            } else {
                clearDeviceState(
                    deviceKey = inputDeviceKey(removedDeviceId),
                    clearAllGamepads = true,
                )
            }
            return
        }
        if (removedDeviceId == null) {
            if (currentActive != null) {
                val connectedIds = connectedGamepadIdsProvider()
                if (connectedIds.isNotEmpty() && currentActive !in connectedIds) {
                    _activeGamepadDeviceId.value = null
                }
            }
            analogTriggerCapabilities.clear()
            clearHeld()
            return
        }
        if (currentActive == removedDeviceId) {
            _activeGamepadDeviceId.value = null
        } else if (currentActive != null) {
            val connectedIds = connectedGamepadIdsProvider()
            if (connectedIds.isNotEmpty() && currentActive !in connectedIds) {
                _activeGamepadDeviceId.value = null
            }
        }
        clearDeviceState(inputDeviceKey(removedDeviceId))
    }

    private fun clearDeviceState(deviceKey: Int, clearAllGamepads: Boolean = false) {
        if (clearAllGamepads) {
            gamepadStates.clear()
            digitalPadButtonsSeen.clear()
            analogTriggerCapabilities.clear()
        } else {
            val _ = gamepadStates.remove(deviceKey)
            val _ = digitalPadButtonsSeen.remove(deviceKey)
            val _ = analogTriggerCapabilities.remove(deviceKey)
        }
        val _ = activeGestureHotkeyCodes.remove(deviceKey)
        val iterator = heldSources.entries.iterator()
        while (iterator.hasNext()) {
            val (_, sources) = iterator.next()
            val _ = sources.removeAll { source ->
                source.deviceKey == deviceKey || (clearAllGamepads && source is HeldInputSource.Gamepad)
            }
            if (sources.isEmpty()) {
                iterator.remove()
            }
        }
        recomputeAxes()
    }

    fun refreshHardwareActive() {
        synchronized(hardwareActiveLock) {
            val isHardwareActive = computeHardwareActive()
            if (_hardwareActive.value != isHardwareActive) {
                _hardwareActive.value = isHardwareActive
            }
            _axes.update { current ->
                if (current.hardwareActive == isHardwareActive) {
                    current
                } else {
                    current.copy(hardwareActive = isHardwareActive)
                }
            }
        }
    }

    private fun isRecentHardware(nowMs: Long): Boolean {
        val lastEventMs = lastHardwareEventMs
        return lastEventMs > 0L && (nowMs - lastEventMs) < HARDWARE_ACTIVE_TIMEOUT_MS
    }

    private fun computeHardwareActive(nowMs: Long = clockMs()): Boolean = isRecentHardware(nowMs) || _connectedGamepads.value.isNotEmpty()

    private fun scheduleHardwareExpiry() {
        val scope = expiryScope ?: return
        synchronized(expiryJobLock) {
            if (expiryJob?.isActive == true) return
            expiryJob = scope.launch {
                try {
                    while (true) {
                        val lastEventMs = lastHardwareEventMs
                        if (lastEventMs <= 0L) break
                        val elapsedMs = (clockMs() - lastEventMs).coerceAtLeast(0L)
                        val remainingMs = HARDWARE_ACTIVE_TIMEOUT_MS - elapsedMs
                        if (remainingMs <= 0L) break
                        delay(remainingMs)
                    }
                } finally {
                    synchronized(expiryJobLock) {
                        if (expiryJob == coroutineContext[Job]) {
                            expiryJob = null
                        }
                    }
                }
                refreshHardwareActive()
                if (isRecentHardware(clockMs())) {
                    scheduleHardwareExpiry()
                }
            }
        }
    }

    private fun cancelHardwareExpiry() {
        synchronized(expiryJobLock) {
            expiryJob?.cancel()
            expiryJob = null
        }
    }

    /** Called by MainActivity's Window.Callback.dispatchKeyEvent. Returns true when consumed. */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val device = event.device
        val isGamepadKey = isGamepadKeyEvent(keyCode, event.source, device?.sources ?: 0)
        val physicalId = physicalDeviceId(event.deviceId, device)
        return handleKeyEvent(
            keyCode = keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            shift = event.isShiftPressed,
            ctrl = event.isCtrlPressed,
            alt = event.isAltPressed,
            isGamepad = isGamepadKey,
            gamepadDeviceId = if (isGamepadKey) physicalId else null,
            keyboardDeviceId = if (!isGamepadKey) physicalId else null,
        )
    }

    /**
     * Global keyboard shortcut fallback invoked by `MainActivity` when [onKeyEvent] did not consume
     * the event (for example on `LoginScreen`, non-World tabs, overlays, or unfocused 3D viewport).
     * Never fires while key rebind capture is active or when a bare key is typed inside a text field.
     */
    fun tryConsumeGlobalAction(
        event: KeyEvent,
        targetAction: WorldAction,
        onTriggered: () -> Unit,
    ): Boolean {
        val keyCode = event.keyCode
        if (isGamepadKeyEvent(keyCode, event.source, event.device?.sources ?: 0)) return false
        return dispatchGlobalActionDirect(
            keyCode = keyCode,
            down = event.action == KeyEvent.ACTION_DOWN,
            repeatCount = event.repeatCount,
            shift = event.isShiftPressed,
            ctrl = event.isCtrlPressed,
            alt = event.isAltPressed,
            targetAction = targetAction,
            onTriggered = onTriggered,
        )
    }

    /** Pure-Kotlin global shortcut helper shared with JVM unit tests. */
    fun dispatchGlobalActionDirect(
        keyCode: Int,
        down: Boolean,
        repeatCount: Int = 0,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        targetAction: WorldAction,
        onTriggered: () -> Unit,
    ): Boolean {
        if (captureListener != null) return false
        val cfg = _config.value
        if (!cfg.keyboardEnabled) return false
        // Avoid hijacking unmodified typing inside text fields if the user rebounds a global action to a bare key.
        if (_textInputFocused && !alt && !ctrl) return false
        val matched = resolveKeyboardBinding(cfg, keyCode, shift, ctrl, alt)?.first
        if (matched != targetAction) return false
        if (down && repeatCount == 0) {
            onTriggered()
        }
        return true
    }

    /**
     * Checks active Second Life gesture hotkeys (`F2`..`F12` + modifiers) when [onKeyEvent] did not
     * consume the key event for a [WorldAction] binding.
     *
     * Only triggers on non-repeat `ACTION_DOWN` while the 3D world is active, the viewport is
     * focused, keyboard input is enabled, and no text input, modal overlay, or key-rebind capture
     * is active. Matching `ACTION_UP` events are consumed cleanly so they do not leak.
     */
    fun tryConsumeGestureHotkey(
        event: KeyEvent,
        activeGestures: List<ActiveGesture>,
        onTriggered: (ActiveGesture) -> Unit,
    ): Boolean {
        val keyCode = event.keyCode
        val device = event.device
        if (isGamepadKeyEvent(keyCode, event.source, device?.sources ?: 0)) return false
        return dispatchGestureHotkeyDirect(
            keyCode = keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            shift = event.isShiftPressed,
            ctrl = event.isCtrlPressed,
            alt = event.isAltPressed,
            activeGestures = activeGestures,
            onTriggered = onTriggered,
            keyboardDeviceId = physicalDeviceId(event.deviceId, device),
        )
    }

    /** Pure-Kotlin active gesture hotkey dispatcher shared with JVM unit tests. */
    fun dispatchGestureHotkeyDirect(
        keyCode: Int,
        action: Int,
        repeatCount: Int = 0,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        activeGestures: List<ActiveGesture>,
        onTriggered: (ActiveGesture) -> Unit,
        keyboardDeviceId: Int? = null,
    ): Boolean {
        if (captureListener != null) return false
        if (!canControlWorld()) return false
        val cfg = _config.value
        if (!cfg.keyboardEnabled) return false
        // Existing WorldAction bindings always take priority over gesture hotkeys.
        if (resolveKeyboardBinding(cfg, keyCode, shift, ctrl, alt, allowShiftFallback = true) != null) {
            return false
        }
        val matched = GestureEngine.matchHotkey(
            androidKeyCode = keyCode,
            shift = shift,
            ctrl = ctrl,
            alt = alt,
            activeGestures = activeGestures,
        )
        val deviceKey = inputDeviceKey(keyboardDeviceId)
        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (matched == null) {
                    repeatCount > 0 && activeGestureHotkeyCodes[deviceKey]?.contains(keyCode) == true
                } else {
                    if (repeatCount == 0) {
                        val _ = activeGestureHotkeyCodes.getOrPut(deviceKey) { HashSet() }.add(keyCode)
                        lastKeyboardHardwareMs = clockMs()
                        _activeInputModality.value = InputModality.KEYBOARD
                        refreshHardwareActive()
                        scheduleHardwareExpiry()
                        onTriggered(matched)
                    }
                    true
                }
            }

            KeyEvent.ACTION_UP -> {
                val trackedSet = activeGestureHotkeyCodes[deviceKey]
                val wasTracked = trackedSet?.remove(keyCode) == true
                if (trackedSet != null && trackedSet.isEmpty()) {
                    val _ = activeGestureHotkeyCodes.remove(deviceKey)
                }
                if (wasTracked || matched != null) {
                    lastKeyboardHardwareMs = clockMs()
                    _activeInputModality.value = InputModality.KEYBOARD
                    refreshHardwareActive()
                    scheduleHardwareExpiry()
                    true
                } else {
                    false
                }
            }

            else -> false
        }
    }

    /** Called by MainActivity.dispatchGenericMotionEvent for analog controller axes. */
    fun onGenericMotionEvent(event: MotionEvent): Boolean = dispatchGenericMotionEventDirect(
        source = event.source,
        action = event.action,
        deviceId = event.deviceId,
        device = event.device,
        axisValue = event::getAxisValue,
    )

    /**
     * Pure-Kotlin generic motion dispatcher shared with JVM unit tests.
     *
     * Handles analog gamepad/joystick `ACTION_MOVE` globally while leaving uncaptured mouse
     * `ACTION_SCROLL` events to flow through the Android/Compose view hierarchy to docked HUD
     * panels and `WorldSurfaceView`.
     */
    fun dispatchGenericMotionEventDirect(
        source: Int,
        action: Int,
        deviceId: Int = 0,
        device: InputDevice? = null,
        axisValue: (Int) -> Float = { 0f },
        motionRangeLookup: ((axis: Int, source: Int?) -> StickAxisRange?)? = null,
    ): Boolean {
        val isJoystick = (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (!isJoystick || action != MotionEvent.ACTION_MOVE) return false

        val physicalGamepadId = if (deviceId > 0 && device?.isVirtual != true) deviceId else null
        val rangeProvider: ((Int) -> StickAxisRange?)? = when {
            motionRangeLookup != null -> { axis ->
                resolveGamepadMotionRange(
                    axis = axis,
                    source = source,
                    lookupBySource = { a, s -> motionRangeLookup(a, s) },
                    lookupAnySource = { a -> motionRangeLookup(a, null) },
                )
            }

            device != null -> { axis -> resolveGamepadMotionRange(device, axis, source) }

            else -> null
        }
        if (rangeProvider != null) {
            val hasLeftTriggerRange = rangeProvider(MotionEvent.AXIS_LTRIGGER) != null ||
                rangeProvider(MotionEvent.AXIS_BRAKE) != null
            val hasRightTriggerRange = rangeProvider(MotionEvent.AXIS_RTRIGGER) != null ||
                rangeProvider(MotionEvent.AXIS_GAS) != null
            if (hasLeftTriggerRange || hasRightTriggerRange) {
                recordAnalogTriggerCapability(physicalGamepadId, hasLeftTriggerRange, hasRightTriggerRange)
            }
        }
        val rightAxes = resolveRightStickAxes(rangeProvider)
        return dispatchMotionDirect(
            rawLeftX = axisValue(MotionEvent.AXIS_X),
            rawLeftY = axisValue(MotionEvent.AXIS_Y),
            rawRightX = rightAxes?.let { axisValue(it.xAxis) } ?: 0f,
            rawRightY = rightAxes?.let { axisValue(it.yAxis) } ?: 0f,
            rawLeftTrigger = maxOf(
                normalizeTriggerAxis(axisValue(MotionEvent.AXIS_LTRIGGER)),
                normalizeTriggerAxis(axisValue(MotionEvent.AXIS_BRAKE)),
            ),
            rawRightTrigger = maxOf(
                normalizeTriggerAxis(axisValue(MotionEvent.AXIS_RTRIGGER)),
                normalizeTriggerAxis(axisValue(MotionEvent.AXIS_GAS)),
            ),
            hatX = axisValue(MotionEvent.AXIS_HAT_X),
            hatY = axisValue(MotionEvent.AXIS_HAT_Y),
            leftXRange = rangeProvider?.invoke(MotionEvent.AXIS_X),
            leftYRange = rangeProvider?.invoke(MotionEvent.AXIS_Y),
            rightXRange = rightAxes?.xRange,
            rightYRange = rightAxes?.yRange,
            hasRightStick = rightAxes != null,
            gamepadDeviceId = physicalGamepadId,
        )
    }

    /**
     * Pure-Kotlin helper used by `WorldSurfaceView` (uncaptured and captured-pointer scroll) and
     * JVM unit tests to convert `AXIS_VSCROLL` into a camera zoom delta in meters.
     */
    fun dispatchMouseScrollDirect(vscroll: Float): Boolean {
        if (!vscroll.isFinite() || vscroll == 0f) return false
        if (captureListener != null) return false
        if (!canControlWorld(requireViewportFocus = false)) return false
        val deltaMeters = -vscroll * MOUSE_SCROLL_ZOOM_METERS_PER_TICK
        val _ = _mouseScrollZoom.tryEmit(deltaMeters)
        return true
    }

    /** Pure-Kotlin helper used by unit tests & [onGenericMotionEvent] for analog sticks, triggers, & D-pad HAT axes. */
    fun dispatchMotionDirect(
        rawLeftX: Float = 0f,
        rawLeftY: Float = 0f,
        rawRightX: Float = 0f,
        rawRightY: Float = 0f,
        rawLeftTrigger: Float = 0f,
        rawRightTrigger: Float = 0f,
        hatX: Float = 0f,
        hatY: Float = 0f,
        leftXRange: StickAxisRange? = null,
        leftYRange: StickAxisRange? = null,
        rightXRange: StickAxisRange? = null,
        rightYRange: StickAxisRange? = null,
        hasRightStick: Boolean = true,
        gamepadDeviceId: Int? = null,
    ): Boolean {
        val canCapture = captureListener != null
        val canPreview = visualMapperActive
        val canControlWorld = canControlWorld() && _config.value.gamepadEnabled
        if (!canCapture && !canPreview && !canControlWorld) return false

        val dz = _config.value.stickDeadzone
        val leftDz = effectiveStickDeadzone(
            configuredDeadzone = dz,
            rangeX = leftXRange,
            rangeY = leftYRange,
        )
        val (lx, ly) = InputConfig.shapeStick(
            rawX = rawLeftX,
            rawY = rawLeftY,
            deadzone = leftDz,
            quadratic = false,
        )
        val rightDz = if (hasRightStick) {
            effectiveStickDeadzone(
                configuredDeadzone = dz,
                rangeX = rightXRange,
                rangeY = rightYRange,
            )
        } else {
            dz
        }
        val (rx, ry) = if (hasRightStick) {
            InputConfig.shapeStick(
                rawX = rawRightX,
                rawY = rawRightY,
                deadzone = rightDz,
                quadratic = true,
            )
        } else {
            0f to 0f
        }
        val clampedRawLeftTrigger = normalizeTriggerAxis(rawLeftTrigger)
        val clampedRawRightTrigger = normalizeTriggerAxis(rawRightTrigger)
        if (clampedRawLeftTrigger > 0f || clampedRawRightTrigger > 0f) {
            recordAnalogTriggerCapability(
                gamepadDeviceId = gamepadDeviceId,
                hasLeftAnalog = clampedRawLeftTrigger > 0f,
                hasRightAnalog = clampedRawRightTrigger > 0f,
            )
        }
        val lt = InputConfig.shapeAxis(clampedRawLeftTrigger, dz)
        val rt = InputConfig.shapeAxis(clampedRawRightTrigger, dz)

        if (canPreview || canCapture) {
            _gamepadLive.value = _gamepadLive.value.copy(
                leftStickX = lx,
                leftStickY = ly,
                rightStickX = rx,
                rightStickY = ry,
                leftTrigger = lt,
                rightTrigger = rt,
            )
        }

        val deviceKey = inputDeviceKey(gamepadDeviceId)
        val state = gamepadState(deviceKey)
        val prevHatLeft = state.hatLeftHeld
        val prevHatRight = state.hatRightHeld
        val prevHatUp = state.hatUpHeld
        val prevHatDown = state.hatDownHeld
        val prevL2 = state.l2AxisHeld
        val prevR2 = state.r2AxisHeld

        // Convert D-Pad HAT axes & analog L2/R2 triggers cleanly into virtual gamepad button events.
        val canDispatchVirtual = canControlWorld || canCapture || canPreview
        state.hatLeftHeld = updateVirtualPadButton(state, deviceKey, state.hatLeftHeld, hatX < -0.5f, KeyEvent.KEYCODE_DPAD_LEFT, canDispatchVirtual, gamepadDeviceId)
        state.hatRightHeld = updateVirtualPadButton(state, deviceKey, state.hatRightHeld, hatX > 0.5f, KeyEvent.KEYCODE_DPAD_RIGHT, canDispatchVirtual, gamepadDeviceId)
        state.hatUpHeld = updateVirtualPadButton(state, deviceKey, state.hatUpHeld, hatY < -0.5f, KeyEvent.KEYCODE_DPAD_UP, canDispatchVirtual, gamepadDeviceId)
        state.hatDownHeld = updateVirtualPadButton(state, deviceKey, state.hatDownHeld, hatY > 0.5f, KeyEvent.KEYCODE_DPAD_DOWN, canDispatchVirtual, gamepadDeviceId)
        state.l2AxisHeld = updateVirtualPadButton(
            state,
            deviceKey,
            state.l2AxisHeld,
            if (state.l2AxisHeld) clampedRawLeftTrigger >= ANALOG_TRIGGER_RELEASE_THRESHOLD else clampedRawLeftTrigger >= ANALOG_TRIGGER_PRESS_THRESHOLD,
            KeyEvent.KEYCODE_BUTTON_L2,
            canDispatchVirtual,
            gamepadDeviceId,
        )
        state.r2AxisHeld = updateVirtualPadButton(
            state,
            deviceKey,
            state.r2AxisHeld,
            if (state.r2AxisHeld) clampedRawRightTrigger >= ANALOG_TRIGGER_RELEASE_THRESHOLD else clampedRawRightTrigger >= ANALOG_TRIGGER_PRESS_THRESHOLD,
            KeyEvent.KEYCODE_BUTTON_R2,
            canDispatchVirtual,
            gamepadDeviceId,
        )

        if (!canControlWorld) {
            return canCapture
        }

        val wheelOpen = _actionWheelState.value.isOpen
        var wheelHighlightChanged = false
        var wheelStickActive = false
        if (wheelOpen && hasRightStick) {
            wheelHighlightChanged = updateActionWheelHighlightFromRightStick(
                rawX = rawRightX,
                rawY = rawRightY,
                deadzone = rightDz,
            )
            wheelStickActive = actionWheelRightStickActive
        }
        val effectiveRx = if (wheelOpen) 0f else rx
        val effectiveRy = if (wheelOpen) 0f else ry

        val virtualChanged = state.hatLeftHeld != prevHatLeft ||
            state.hatRightHeld != prevHatRight ||
            state.hatUpHeld != prevHatUp ||
            state.hatDownHeld != prevHatDown ||
            state.l2AxisHeld != prevL2 ||
            state.r2AxisHeld != prevR2
        val virtualActive = state.hasVirtualActive()

        val hadAnalog = state.hasShapedAnalog()
        val hasAnalog = lx != 0f || ly != 0f ||
            effectiveRx != 0f || effectiveRy != 0f ||
            lt != 0f || rt != 0f
        val rawTriggerChanged = state.rawLeftTrigger != clampedRawLeftTrigger || state.rawRightTrigger != clampedRawRightTrigger
        state.rawLeftTrigger = clampedRawLeftTrigger
        state.rawRightTrigger = clampedRawRightTrigger

        if (!hasAnalog && !hadAnalog && !virtualActive && !virtualChanged) {
            if (wheelHighlightChanged || wheelStickActive) {
                if (gamepadDeviceId != null && gamepadDeviceId > 0) {
                    _activeGamepadDeviceId.value = gamepadDeviceId
                }
                lastGamepadHardwareMs = clockMs()
                _activeInputModality.value = InputModality.GAMEPAD
                refreshHardwareActive()
                scheduleHardwareExpiry()
                return true
            }
            if (rawTriggerChanged &&
                (KeyEvent.KEYCODE_BUTTON_L2 in state.digitalHeldPadButtons || KeyEvent.KEYCODE_BUTTON_R2 in state.digitalHeldPadButtons)
            ) {
                recomputeAxes()
            }
            return false
        }

        if (gamepadDeviceId != null && gamepadDeviceId > 0 && (hasAnalog || virtualActive || wheelStickActive)) {
            _activeGamepadDeviceId.value = gamepadDeviceId
        }
        applyAnalogAxesForDevice(
            deviceKey = deviceKey,
            lx = lx,
            ly = ly,
            rx = effectiveRx,
            ry = effectiveRy,
            lt = lt,
            rt = rt,
            rawLt = clampedRawLeftTrigger,
            rawRt = clampedRawRightTrigger,
            updateActionWheelHighlight = false,
        )
        return true
    }

    /** Pure-Kotlin helper used by [dispatchMotionDirect] and JVM unit tests to apply shaped analog stick/trigger axes. */
    fun applyAnalogAxes(
        lx: Float,
        ly: Float,
        rx: Float = 0f,
        ry: Float = 0f,
        lt: Float = 0f,
        rt: Float = 0f,
    ) {
        val clampedLt = normalizeTriggerAxis(lt)
        val clampedRt = normalizeTriggerAxis(rt)
        applyAnalogAxesForDevice(
            deviceKey = FALLBACK_INPUT_DEVICE_KEY,
            lx = lx,
            ly = ly,
            rx = rx,
            ry = ry,
            lt = clampedLt,
            rt = clampedRt,
            rawLt = clampedLt,
            rawRt = clampedRt,
            updateActionWheelHighlight = true,
        )
    }

    private fun applyAnalogAxesForDevice(
        deviceKey: Int,
        lx: Float,
        ly: Float,
        rx: Float,
        ry: Float,
        lt: Float,
        rt: Float,
        rawLt: Float,
        rawRt: Float,
        updateActionWheelHighlight: Boolean,
    ) {
        val clampedLt = normalizeTriggerAxis(lt)
        val clampedRt = normalizeTriggerAxis(rt)
        val clampedRawLt = normalizeTriggerAxis(rawLt)
        val clampedRawRt = normalizeTriggerAxis(rawRt)
        val state = gamepadState(deviceKey)
        state.leftStickX = lx
        state.leftStickY = ly
        state.rightStickX = rx
        state.rightStickY = ry
        state.leftTrigger = clampedLt
        state.rightTrigger = clampedRt
        state.rawLeftTrigger = clampedRawLt
        state.rawRightTrigger = clampedRawRt
        lastGamepadHardwareMs = clockMs()
        _activeInputModality.value = InputModality.GAMEPAD
        if (updateActionWheelHighlight && _actionWheelState.value.isOpen) {
            val _ = updateActionWheelHighlightFromRightStick(rx, ry, _config.value.stickDeadzone)
        }
        recomputeAxes()
        scheduleHardwareExpiry()
    }

    private fun updateActionWheelHighlightFromRightStick(
        rawX: Float,
        rawY: Float,
        deadzone: Float,
    ): Boolean {
        if (!_actionWheelState.value.isOpen) return false
        val nextSlice = resolveActionWheelSliceIndex(
            rawX = rawX,
            rawY = rawY,
            deadzone = deadzone,
        )
        val shouldApply: Boolean
        if (nextSlice != null) {
            actionWheelRightStickActive = true
            shouldApply = true
        } else if (actionWheelRightStickActive) {
            actionWheelRightStickActive = false
            shouldApply = true
        } else {
            shouldApply = false
        }
        if (!shouldApply || nextSlice == _actionWheelState.value.highlightedSliceIndex) {
            return false
        }
        _actionWheelState.update { current ->
            if (current.isOpen) current.copy(highlightedSliceIndex = nextSlice) else current
        }
        return true
    }

    private fun normalizeTriggerAxis(value: Float): Float = if (value.isFinite() && value > 0f) value else 0f

    private fun physicalDeviceId(deviceId: Int, device: InputDevice?): Int? = if (deviceId > 0 && device?.isVirtual != true) deviceId else null

    private fun inputDeviceKey(deviceId: Int?): Int = deviceId?.takeIf { it > 0 } ?: FALLBACK_INPUT_DEVICE_KEY

    private fun gamepadState(deviceKey: Int): PerDeviceGamepadState = gamepadStates.getOrPut(deviceKey) { PerDeviceGamepadState() }

    private fun recordAnalogTriggerCapability(
        gamepadDeviceId: Int?,
        hasLeftAnalog: Boolean,
        hasRightAnalog: Boolean,
    ) {
        val capability = analogTriggerCapabilities.getOrPut(inputDeviceKey(gamepadDeviceId)) { AnalogTriggerCapability() }
        if (hasLeftAnalog) capability.hasLeftAnalog = true
        if (hasRightAnalog) capability.hasRightAnalog = true
    }

    private fun updateVirtualPadButton(
        state: PerDeviceGamepadState,
        deviceKey: Int,
        wasHeld: Boolean,
        nowHeld: Boolean,
        buttonCode: Int,
        dispatch: Boolean,
        gamepadDeviceId: Int?,
    ): Boolean {
        // Once this controller emits digital KeyEvents for this button code, suppress virtual dispatch
        // and synchronize release state so lingering analog values never trigger phantom repeats.
        if (buttonCode in state.digitalHeldPadButtons || digitalPadButtonsSeen[deviceKey]?.contains(buttonCode) == true) {
            val _ = state.virtualHeldPadButtons.remove(buttonCode)
            return false
        }
        if (!dispatch || wasHeld == nowHeld) return wasHeld
        if (nowHeld) {
            val _ = state.virtualHeldPadButtons.add(buttonCode)
        } else {
            val _ = state.virtualHeldPadButtons.remove(buttonCode)
        }
        val _ = handleKeyEvent(
            keyCode = buttonCode,
            action = if (nowHeld) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            repeatCount = 0,
            shift = false,
            ctrl = false,
            alt = false,
            isGamepad = true,
            fromVirtualHatOrTrigger = true,
            gamepadDeviceId = gamepadDeviceId,
        )
        return nowHeld
    }

    /** Pure-Kotlin helper used by unit tests & programmatic input; shares exact logic with [onKeyEvent]. */
    fun dispatchKeyDirect(
        keyCode: Int,
        down: Boolean,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        isGamepad: Boolean = false,
        gamepadDeviceId: Int? = null,
        repeatCount: Int = 0,
        keyboardDeviceId: Int? = null,
    ): Boolean = handleKeyEvent(
        keyCode = keyCode,
        action = if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
        repeatCount = repeatCount,
        shift = shift,
        ctrl = ctrl,
        alt = alt,
        isGamepad = isGamepad || isGamepadButtonCode(keyCode),
        gamepadDeviceId = gamepadDeviceId,
        keyboardDeviceId = keyboardDeviceId,
    )

    private fun updateLiveButtonState(
        keyCode: Int,
        action: Int,
        fromVirtualHatOrTrigger: Boolean,
        gamepadDeviceId: Int?,
        canTrackHeldButton: Boolean,
    ) {
        if (!fromVirtualHatOrTrigger) {
            val deviceKey = inputDeviceKey(gamepadDeviceId)
            val _ = digitalPadButtonsSeen.getOrPut(deviceKey) { HashSet() }.add(keyCode)
            if (action == KeyEvent.ACTION_DOWN) {
                if (canTrackHeldButton) {
                    val _ = gamepadState(deviceKey).digitalHeldPadButtons.add(keyCode)
                }
            } else if (action == KeyEvent.ACTION_UP) {
                val state = gamepadStates[deviceKey]
                if (state != null) {
                    val _ = state.digitalHeldPadButtons.remove(keyCode)
                    val _ = state.virtualHeldPadButtons.remove(keyCode)
                    state.syncVirtualAxisReleased(keyCode)
                }
            }
        }
        if (visualMapperActive || captureListener != null) {
            val cur = _gamepadLive.value
            val updated = when (action) {
                KeyEvent.ACTION_DOWN -> cur.pressedButtons + keyCode
                KeyEvent.ACTION_UP -> cur.pressedButtons - keyCode
                else -> cur.pressedButtons
            }
            _gamepadLive.value = cur.copy(
                pressedButtons = updated,
                lastButtonCode = if (action == KeyEvent.ACTION_DOWN) keyCode else cur.lastButtonCode,
            )
        }
    }

    private fun handleKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
        isGamepad: Boolean,
        fromVirtualHatOrTrigger: Boolean = false,
        gamepadDeviceId: Int? = null,
        keyboardDeviceId: Int? = null,
    ): Boolean {
        val gamepadDeviceKey = if (isGamepad) inputDeviceKey(gamepadDeviceId) else FALLBACK_INPUT_DEVICE_KEY
        val keyboardDeviceKey = if (!isGamepad) inputDeviceKey(keyboardDeviceId) else FALLBACK_INPUT_DEVICE_KEY
        if (isGamepad) {
            if (gamepadDeviceId != null && gamepadDeviceId > 0) {
                _activeGamepadDeviceId.value = gamepadDeviceId
            }
            val canTrackHeldButton = captureListener == null && canControlWorld() && _config.value.gamepadEnabled
            updateLiveButtonState(keyCode, action, fromVirtualHatOrTrigger, gamepadDeviceId, canTrackHeldButton)
            // If an analog/HAT virtual press already fired for this button, adopt it into digital
            // ownership on the matching hardware ACTION_DOWN without double-firing actions or capture.
            val state = gamepadStates[gamepadDeviceKey]
            if (!fromVirtualHatOrTrigger && action == KeyEvent.ACTION_DOWN && state?.virtualHeldPadButtons?.remove(keyCode) == true) {
                state.syncVirtualAxisReleased(keyCode)
                val consumed = captureListener != null || (canControlWorld() && _config.value.gamepadEnabled)
                if (consumed && captureListener == null) {
                    lastGamepadHardwareMs = clockMs()
                    _activeInputModality.value = InputModality.GAMEPAD
                }
                return consumed
            }
        }

        // Live rebind capture mode in Settings takes priority, while exempting bare Esc/Back and Tab.
        val capture = captureListener
        if (capture != null) {
            if (isModifierOnly(keyCode)) return false
            val isUnmodifiedEscape = keyCode == KeyEvent.KEYCODE_ESCAPE && !shift && !ctrl && !alt
            if (!isGamepad && (isUnmodifiedEscape || keyCode == KeyEvent.KEYCODE_BACK)) {
                if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                    val cancel = captureCancelListener
                    if (cancel != null) {
                        captureListener = null
                        cancel()
                        return true
                    }
                }
                return false
            }
            if (!isGamepad && captureGamepadOnly) {
                // Gamepad-slot capture only binds controller buttons; pass keyboard/Switch Access
                // navigation and activation keys through to Compose.
                return false
            }
            if (!isGamepad && keyCode == KeyEvent.KEYCODE_TAB) {
                // Allow Tab / Shift+Tab to move focus between "Clear Binding", "Cancel", etc.
                return false
            }
            if (!isGamepad && captureDialogButtonFocused && isDialogActivationKey(keyCode)) {
                // Let Enter / Space activate the focused dialog button ("Clear Binding" / "Cancel").
                return false
            }
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                if (isGamepad) {
                    capture(CapturedInput.Gamepad(keyCode))
                } else {
                    capture(
                        CapturedInput.Keyboard(
                            KeyChord(
                                keyCode = keyCode,
                                shift = shift,
                                ctrl = ctrl,
                                alt = alt,
                            ),
                        ),
                    )
                }
                return true
            }
            return action == KeyEvent.ACTION_UP
        }

        // In the visual controller mapper (when not in 3D world), observe live highlights without eating Compose navigation.
        if (!canControlWorld()) return false

        val cfg = _config.value
        if (isGamepad && !cfg.gamepadEnabled) return false
        if (!isGamepad && !cfg.keyboardEnabled) return false

        // Always allow Shift+Tab to leave the 3D viewport even if bare Tab was explicitly bound.
        if (!isGamepad && keyCode == KeyEvent.KEYCODE_TAB && shift && !ctrl && !alt) return false

        // Always bypass keypad escape keys (Menu, Soft Keys, and Back) while the 3D viewport holds
        // focus so D-pad-only / flip-phone users without a Shift key can exit to HUD controls.
        if (!isGamepad && !shift && !ctrl && !alt && isViewportEscapeKeyCode(keyCode)) {
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0 && isDirectViewportFocusEscapeKeyCode(keyCode)) {
                clearHeld()
                val _ = _viewportFocusEscapeRequests.tryEmit(Unit)
            }
            return false
        }

        // Route D-pad, A (confirm), and B (back/cancel) to the Action Wheel while open,
        // without halting left-stick locomotion or clearing viewportFocused.
        if (_actionWheelState.value.isOpen && isGamepad) {
            val isActionWheelTrigger = resolveGamepadAction(cfg, keyCode) == WorldAction.OPEN_ACTION_WHEEL
            if (!isActionWheelTrigger && handleOpenActionWheelGamepadKey(keyCode, action, repeatCount)) {
                lastGamepadHardwareMs = clockMs()
                _activeInputModality.value = InputModality.GAMEPAD
                val releasedHeldGamepadSource = action == KeyEvent.ACTION_UP &&
                    removeHeldGamepadSource(gamepadDeviceKey, keyCode)
                if (releasedHeldGamepadSource) {
                    recomputeAxes()
                } else {
                    refreshHardwareActive()
                }
                scheduleHardwareExpiry()
                return true
            }
        }

        val matchedAction: WorldAction
        val heldSource: HeldInputSource
        if (isGamepad) {
            matchedAction = resolveGamepadAction(cfg, keyCode) ?: return false
            heldSource = HeldInputSource.Gamepad(gamepadDeviceKey, keyCode)
        } else {
            val matchedKeyboard = resolveKeyboardBinding(cfg, keyCode, shift, ctrl, alt, allowShiftFallback = true)
            if (matchedKeyboard == null) {
                if (isChordModifierKey(keyCode)) {
                    return reconcileHeldKeyboardChordsForModifier(cfg, keyCode, action, shift, ctrl, alt)
                }
                // If a holdable key lifted while a chord was held under different modifiers,
                // release any held keyboard source bound to this physical key.
                if (action == KeyEvent.ACTION_UP && releaseAllHoldingKey(keyCode, keyboardDeviceKey, shift, ctrl, alt)) {
                    return true
                }
                return false
            }
            matchedAction = matchedKeyboard.first
            heldSource = HeldInputSource.Keyboard(keyboardDeviceKey, matchedKeyboard.second)
        }

        val nowMs = clockMs()
        if (isGamepad) {
            lastGamepadHardwareMs = nowMs
            _activeInputModality.value = InputModality.GAMEPAD
        } else {
            lastKeyboardHardwareMs = nowMs
            _activeInputModality.value = InputModality.KEYBOARD
        }

        if (matchedAction == WorldAction.OPEN_ACTION_WHEEL) {
            handleActionWheelTriggerKey(cfg.actionWheelMode, action, repeatCount)
            refreshHardwareActive()
            scheduleHardwareExpiry()
            return true
        }
        var axesRecomputed = false
        when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (matchedAction.isHold) {
                    if (heldSource is HeldInputSource.Keyboard) {
                        removeConflictingKeyboardSourcesForKey(keyCode, matchedAction, heldSource)
                    }
                    val newlyPressed = addHeldSource(matchedAction, heldSource)
                    if (newlyPressed && repeatCount == 0) {
                        if (matchedAction == WorldAction.MOVE_FORWARD) {
                            if (cfg.tapTapHoldRun) {
                                val prevTapMs = lastForwardTapDownMs
                                if (prevTapMs != null && (nowMs - prevTapMs) in 0L..TAP_TAP_HOLD_RUN_WINDOW_MS) {
                                    forwardTapSprintLatched = true
                                    lastForwardTapDownMs = null
                                } else {
                                    forwardTapSprintLatched = false
                                    lastForwardTapDownMs = nowMs
                                }
                            } else {
                                forwardTapSprintLatched = false
                                lastForwardTapDownMs = null
                            }
                        } else if (matchedAction == WorldAction.MOVE_BACKWARD) {
                            lastForwardTapDownMs = null
                        }
                        _movementPulses.tryEmit(matchedAction)
                    }
                    recomputeAxes()
                    axesRecomputed = true
                } else if (repeatCount == 0) {
                    _actions.tryEmit(matchedAction)
                }
            }

            KeyEvent.ACTION_UP -> {
                if (matchedAction.isHold) {
                    val removed = removeHeldSource(matchedAction, heldSource)
                    val releasedOthers = if (!isGamepad) releaseAllHoldingKey(keyCode, keyboardDeviceKey, shift, ctrl, alt) else false
                    if (removed && !releasedOthers) {
                        recomputeAxes()
                        axesRecomputed = true
                    } else if (releasedOthers) {
                        axesRecomputed = true
                    }
                } else if (!isGamepad) {
                    // Release any other hold source sharing this physical key when modifiers changed
                    axesRecomputed = releaseAllHoldingKey(keyCode, keyboardDeviceKey, shift, ctrl, alt)
                }
            }
        }
        if (!axesRecomputed) {
            refreshHardwareActive()
        }
        scheduleHardwareExpiry()
        return true
    }

    private fun handleActionWheelTriggerKey(
        mode: ActionWheelActivationMode,
        action: Int,
        repeatCount: Int,
    ) {
        when (mode) {
            ActionWheelActivationMode.HOLD -> when (action) {
                KeyEvent.ACTION_DOWN -> {
                    if (repeatCount == 0) {
                        actionWheelTriggerHeld = true
                        if (!_actionWheelState.value.isOpen) {
                            openActionWheel()
                        }
                    }
                }

                KeyEvent.ACTION_UP -> {
                    if (actionWheelTriggerHeld) {
                        actionWheelTriggerHeld = false
                        actionWheelRightStickActive = false
                        val cur = _actionWheelState.value
                        if (cur.isOpen) {
                            val highlighted = cur.highlightedSliceIndex
                            _actionWheelState.value = ActionWheelState()
                            recomputeAxes()
                            if (highlighted != null) {
                                val _ = _actionWheelEvents.tryEmit(
                                    ActionWheelEvent.Confirm(
                                        categoryIndex = cur.activeCategoryIndex,
                                        sliceIndex = highlighted,
                                        fromHoldRelease = true,
                                    ),
                                )
                            } else {
                                val _ = _actionWheelEvents.tryEmit(ActionWheelEvent.Dismissed)
                            }
                        }
                    }
                }
            }

            ActionWheelActivationMode.TOGGLE -> {
                if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                    if (_actionWheelState.value.isOpen) {
                        closeActionWheel(emitDismissed = true)
                    } else {
                        openActionWheel()
                    }
                }
            }
        }
    }

    private fun handleOpenActionWheelGamepadKey(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
    ): Boolean {
        val isWheelNavKey = keyCode == KeyEvent.KEYCODE_DPAD_UP ||
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
            keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            keyCode == KeyEvent.KEYCODE_BUTTON_A ||
            keyCode == KeyEvent.KEYCODE_BUTTON_B
        if (!isWheelNavKey) return false
        if (action == KeyEvent.ACTION_UP) return true
        if (action != KeyEvent.ACTION_DOWN || repeatCount > 0) return true

        val cur = _actionWheelState.value
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> {
                val next = cur.highlightedSliceIndex?.let { (it + 1) % ACTION_WHEEL_SLICE_COUNT } ?: 0
                setActionWheelHighlightedSlice(next)
            }

            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> {
                val next = cur.highlightedSliceIndex?.let {
                    (it + ACTION_WHEEL_SLICE_COUNT - 1) % ACTION_WHEEL_SLICE_COUNT
                } ?: (ACTION_WHEEL_SLICE_COUNT - 1)
                setActionWheelHighlightedSlice(next)
            }

            KeyEvent.KEYCODE_BUTTON_A -> {
                val highlighted = cur.highlightedSliceIndex
                if (highlighted != null) {
                    val _ = _actionWheelEvents.tryEmit(
                        ActionWheelEvent.Confirm(
                            categoryIndex = cur.activeCategoryIndex,
                            sliceIndex = highlighted,
                            fromHoldRelease = false,
                        ),
                    )
                }
            }

            KeyEvent.KEYCODE_BUTTON_B -> {
                if (cur.isInSubRing) {
                    exitActionWheelSubRing()
                } else {
                    closeActionWheel(emitDismissed = true)
                }
            }
        }
        return true
    }

    fun clearHeld() {
        heldSources.clear()
        activeGestureHotkeyCodes.clear()
        digitalPadButtonsSeen.clear()
        gamepadStates.clear()
        lastForwardTapDownMs = null
        forwardTapSprintLatched = false
        actionWheelTriggerHeld = false
        actionWheelRightStickActive = false
        if (_actionWheelState.value.isOpen) {
            _actionWheelState.value = ActionWheelState()
        }
        recomputeAxes()
    }

    private fun isActionHeld(action: WorldAction): Boolean = heldSources[action]?.isNotEmpty() == true

    private fun addHeldSource(action: WorldAction, source: HeldInputSource): Boolean {
        val sources = heldSources.getOrPut(action) { HashSet() }
        val wasEmpty = sources.isEmpty()
        sources.add(source)
        return wasEmpty
    }

    private fun removeHeldSource(action: WorldAction, source: HeldInputSource): Boolean {
        val sources = heldSources[action] ?: return false
        val removed = sources.remove(source)
        if (sources.isEmpty()) {
            heldSources.remove(action)
        }
        return removed
    }

    private fun removeHeldGamepadSource(deviceKey: Int, buttonCode: Int): Boolean {
        val target = HeldInputSource.Gamepad(deviceKey, buttonCode)
        var removedAny = false
        val iterator = heldSources.entries.iterator()
        while (iterator.hasNext()) {
            val (_, sources) = iterator.next()
            if (sources.remove(target)) {
                removedAny = true
                if (sources.isEmpty()) {
                    iterator.remove()
                }
            }
        }
        return removedAny
    }

    private fun removeConflictingKeyboardSourcesForKey(
        keyCode: Int,
        keepAction: WorldAction,
        keepSource: HeldInputSource.Keyboard,
    ) {
        val iterator = heldSources.entries.iterator()
        while (iterator.hasNext()) {
            val (heldAction, sources) = iterator.next()
            val removed = sources.removeAll { source ->
                source is HeldInputSource.Keyboard &&
                    source.deviceKey == keepSource.deviceKey &&
                    source.chord.keyCode == keyCode &&
                    (heldAction != keepAction || source != keepSource)
            }
            if (removed && sources.isEmpty()) {
                iterator.remove()
            }
        }
    }

    private fun reconcileHeldKeyboardChordsForModifier(
        cfg: InputConfig,
        keyCode: Int,
        action: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
    ): Boolean {
        if (!isChordModifierKey(keyCode)) return false
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false

        val heldKeyboardEntries = ArrayList<Pair<WorldAction, HeldInputSource.Keyboard>>()
        for ((heldAction, sources) in heldSources) {
            for (source in sources) {
                if (source is HeldInputSource.Keyboard) {
                    heldKeyboardEntries += heldAction to source
                }
            }
        }
        if (heldKeyboardEntries.isEmpty()) return false

        val isShiftKey = keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT
        val isCtrlKey = keyCode == KeyEvent.KEYCODE_CTRL_LEFT || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT
        val isAltKey = keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT

        val effectiveShift = if (action == KeyEvent.ACTION_DOWN) shift || isShiftKey else shift
        val effectiveCtrl = if (action == KeyEvent.ACTION_DOWN) ctrl || isCtrlKey else ctrl
        val effectiveAlt = if (action == KeyEvent.ACTION_DOWN) alt || isAltKey else alt

        val releasedShift = action == KeyEvent.ACTION_UP && isShiftKey && !effectiveShift
        val releasedCtrl = action == KeyEvent.ACTION_UP && isCtrlKey && !effectiveCtrl
        val releasedAlt = action == KeyEvent.ACTION_UP && isAltKey && !effectiveAlt

        var changed = false
        for ((currentAction, currentSource) in heldKeyboardEntries) {
            val currentChord = currentSource.chord
            val replacement = resolveKeyboardBinding(
                cfg = cfg,
                keyCode = currentChord.keyCode,
                shift = effectiveShift,
                ctrl = effectiveCtrl,
                alt = effectiveAlt,
                allowShiftFallback = true,
            )?.takeIf { it.first.isHold }

            if (replacement != null) {
                val nextAction = replacement.first
                val nextSource = HeldInputSource.Keyboard(currentSource.deviceKey, replacement.second)
                if (nextAction != currentAction || nextSource != currentSource) {
                    val _ = removeHeldSource(currentAction, currentSource)
                    val _ = addHeldSource(nextAction, nextSource)
                    changed = true
                }
            } else if (
                (releasedShift && currentChord.shift) ||
                (releasedCtrl && currentChord.ctrl) ||
                (releasedAlt && currentChord.alt)
            ) {
                if (removeHeldSource(currentAction, currentSource)) {
                    changed = true
                }
            }
        }

        if (!changed) return false
        lastKeyboardHardwareMs = clockMs()
        _activeInputModality.value = InputModality.KEYBOARD
        recomputeAxes()
        scheduleHardwareExpiry()
        return true
    }

    private fun releaseAllHoldingKey(
        keyCode: Int,
        deviceKey: Int,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
    ): Boolean {
        val releasedShift = (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) && !shift
        val releasedCtrl = (keyCode == KeyEvent.KEYCODE_CTRL_LEFT || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT) && !ctrl
        val releasedAlt = (keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT) && !alt
        var changed = false
        val iterator = heldSources.entries.iterator()
        while (iterator.hasNext()) {
            val (_, sources) = iterator.next()
            val removed = sources.removeAll { source ->
                source is HeldInputSource.Keyboard && (
                    (source.deviceKey == deviceKey && source.chord.keyCode == keyCode) ||
                        (releasedShift && source.chord.shift) ||
                        (releasedCtrl && source.chord.ctrl) ||
                        (releasedAlt && source.chord.alt)
                    )
            }
            if (removed) {
                changed = true
                if (sources.isEmpty()) {
                    iterator.remove()
                }
            }
        }
        if (changed) recomputeAxes()
        return changed
    }

    private fun resolveKeyboardBinding(
        cfg: InputConfig,
        keyCode: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
        allowShiftFallback: Boolean = false,
    ): Pair<WorldAction, KeyChord>? {
        // Prefer exact chord match with modifiers first (so Shift+A matches STRAFE_LEFT before A matches TURN_LEFT).
        for ((action, chords) in cfg.keyBindings) {
            val matched = chords.firstOrNull { it.matches(keyCode, shift, ctrl, alt) }
            if (matched != null) return action to matched
        }
        // While Shift is held (e.g. for Shift+A/D strafing), allow unmodified holdable movement keys
        // (W/S/Up/Down/E/C/PgUp/PgDn) to fall back to their base movement action so users can strafe diagonally
        // or ascend/descend while strafing. Never fall back when Ctrl or Alt is also pressed.
        if (allowShiftFallback && shift && !ctrl && !alt) {
            for ((action, chords) in cfg.keyBindings) {
                if (action.category != ActionCategory.MOVEMENT || !action.isHold) continue
                val matched = chords.firstOrNull { it.matches(keyCode, isShift = false, isCtrl = false, isAlt = false) }
                if (matched != null) return action to matched
            }
        }
        return null
    }

    private fun resolveGamepadAction(cfg: InputConfig, keyCode: Int): WorldAction? = cfg.gamepadBindings.entries.firstOrNull { it.value == keyCode }?.key

    private fun recomputeAxes() {
        val cfg = _config.value
        val aggregated = aggregateGamepadStates(gamepadStates.values)
        val fwd = -aggregated.leftStickY +
            (if (isActionHeld(WorldAction.MOVE_FORWARD)) 1f else 0f) -
            (if (isActionHeld(WorldAction.MOVE_BACKWARD)) 1f else 0f)
        var strafe = if (cfg.leftStickMode == LeftStickMode.SL_STRAFE) -aggregated.leftStickX else 0f
        var up = 0f
        var turn = if (cfg.leftStickMode == LeftStickMode.SL_TURN) -aggregated.leftStickX else 0f
        val lookXSign = if (cfg.invertLookX) -1f else 1f
        val lookYSign = if (cfg.invertLookY) -1f else 1f
        val wheelOpen = _actionWheelState.value.isOpen
        var lookYaw = if (wheelOpen) 0f else aggregated.rightStickX * lookXSign * cfg.lookSensitivity
        var lookPitch = if (wheelOpen) 0f else -aggregated.rightStickY * lookYSign * cfg.lookSensitivity

        val l2Action = cfg.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_L2)
        val r2Action = cfg.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_R2)
        val suppressRightTrigger = r2Action == WorldAction.ZOOM_IN
        val leftTriggerZoom = analogTriggerZoomDelta(l2Action, aggregated.leftTrigger)
        val rightTriggerZoom = analogTriggerZoomDelta(r2Action, aggregated.rightTrigger)
        var zoom = leftTriggerZoom + rightTriggerZoom
        var zoomWithoutRightTrigger = leftTriggerZoom + if (suppressRightTrigger) 0f else rightTriggerZoom

        if (isActionHeld(WorldAction.STRAFE_LEFT)) strafe += 1f
        if (isActionHeld(WorldAction.STRAFE_RIGHT)) strafe -= 1f
        if (isActionHeld(WorldAction.TURN_LEFT)) turn += 1f
        if (isActionHeld(WorldAction.TURN_RIGHT)) turn -= 1f
        if (isActionHeld(WorldAction.JUMP_FLY_UP)) up += 1f
        if (isActionHeld(WorldAction.CROUCH_FLY_DOWN)) up -= 1f
        if (isActionHeld(WorldAction.ORBIT_LEFT)) lookYaw -= 1f * lookXSign * cfg.lookSensitivity
        if (isActionHeld(WorldAction.ORBIT_RIGHT)) lookYaw += 1f * lookXSign * cfg.lookSensitivity
        if (isActionHeld(WorldAction.ORBIT_UP)) lookPitch += 1f * lookYSign * cfg.lookSensitivity
        if (isActionHeld(WorldAction.ORBIT_DOWN)) lookPitch -= 1f * lookYSign * cfg.lookSensitivity
        if (hasDigitalZoomFallback(WorldAction.ZOOM_IN, l2Action, r2Action, suppressR2 = false)) zoom += 1f
        if (hasDigitalZoomFallback(WorldAction.ZOOM_IN, l2Action, r2Action, suppressR2 = suppressRightTrigger)) zoomWithoutRightTrigger += 1f
        if (hasDigitalZoomFallback(WorldAction.ZOOM_OUT, l2Action, r2Action, suppressR2 = false)) zoom -= 1f
        if (hasDigitalZoomFallback(WorldAction.ZOOM_OUT, l2Action, r2Action, suppressR2 = suppressRightTrigger)) zoomWithoutRightTrigger -= 1f

        val primaryFire = isActionHeld(WorldAction.PRIMARY_FIRE)
        val forwardHeld = isActionHeld(WorldAction.MOVE_FORWARD)
        if (!cfg.tapTapHoldRun || !forwardHeld) {
            forwardTapSprintLatched = false
        }
        val transientSprint = forwardTapSprintLatched && cfg.tapTapHoldRun && forwardHeld && fwd > 0.01f
        val rightTriggerPressed = cfg.gamepadEnabled &&
            r2Action == WorldAction.ZOOM_IN &&
            (aggregated.anyR2AxisHeld || aggregated.anyDigitalR2Held || aggregated.rawRightTrigger >= ANALOG_TRIGGER_PRESS_THRESHOLD)
        synchronized(hardwareActiveLock) {
            val isHardwareActive = computeHardwareActive()
            _hardwareActive.value = isHardwareActive
            _axes.value = InputAxesState(
                moveForward = fwd.coerceIn(-1f, 1f),
                moveStrafe = strafe.coerceIn(-1f, 1f),
                moveUp = up.coerceIn(-1f, 1f),
                turnYaw = turn.coerceIn(-1f, 1f),
                lookYaw = lookYaw.coerceIn(-3f, 3f),
                lookPitch = lookPitch.coerceIn(-3f, 3f),
                zoomDelta = zoom.coerceIn(-1f, 1f),
                zoomDeltaWithoutRightTrigger = zoomWithoutRightTrigger.coerceIn(-1f, 1f),
                primaryFire = primaryFire,
                rightTriggerPressed = rightTriggerPressed,
                hardwareActive = isHardwareActive,
                transientSprint = transientSprint,
            )
        }
    }

    private fun analogTriggerZoomDelta(action: WorldAction?, trigger: Float): Float = when (action) {
        WorldAction.ZOOM_IN -> trigger
        WorldAction.ZOOM_OUT -> -trigger
        else -> 0f
    }

    private fun hasDigitalZoomFallback(action: WorldAction, l2Action: WorldAction?, r2Action: WorldAction?, suppressR2: Boolean): Boolean = heldSources[action]?.any { source ->
        when (source) {
            is HeldInputSource.Gamepad -> when (source.buttonCode) {
                KeyEvent.KEYCODE_BUTTON_L2 ->
                    l2Action != action || isDigitalTriggerFallbackAllowed(source.deviceKey, isRightTrigger = false)

                KeyEvent.KEYCODE_BUTTON_R2 ->
                    !suppressR2 && (r2Action != action || isDigitalTriggerFallbackAllowed(source.deviceKey, isRightTrigger = true))

                else -> true
            }

            else -> true
        }
    } == true

    private fun isDigitalTriggerFallbackAllowed(deviceKey: Int, isRightTrigger: Boolean): Boolean {
        val state = gamepadStates[deviceKey] ?: return false
        val capability = analogTriggerCapabilities[deviceKey]
        return if (isRightTrigger) {
            KeyEvent.KEYCODE_BUTTON_R2 in state.digitalHeldPadButtons &&
                state.rawRightTrigger <= 0f &&
                capability?.hasRightAnalog != true
        } else {
            KeyEvent.KEYCODE_BUTTON_L2 in state.digitalHeldPadButtons &&
                state.rawLeftTrigger <= 0f &&
                capability?.hasLeftAnalog != true
        }
    }

    fun isGamepadKeyEvent(keyCode: Int, eventSource: Int, deviceSources: Int): Boolean = isGamepadButtonCode(keyCode) ||
        isGamepadSource(eventSource) ||
        ((isDpadKeyCode(keyCode) || isDpadSource(eventSource)) && isGamepadSource(deviceSources))

    private fun isGamepadSource(source: Int): Boolean = (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
        (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    private fun isDpadSource(source: Int): Boolean = (source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD

    private fun isDpadKeyCode(code: Int): Boolean = code == KeyEvent.KEYCODE_DPAD_UP ||
        code == KeyEvent.KEYCODE_DPAD_DOWN ||
        code == KeyEvent.KEYCODE_DPAD_LEFT ||
        code == KeyEvent.KEYCODE_DPAD_RIGHT ||
        code == KeyEvent.KEYCODE_DPAD_CENTER

    private fun isGamepadButtonCode(code: Int): Boolean = code in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE

    private fun isDialogActivationKey(code: Int): Boolean = code in setOf(
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_SPACE,
    )

    private fun isChordModifierKey(code: Int): Boolean = code == KeyEvent.KEYCODE_SHIFT_LEFT ||
        code == KeyEvent.KEYCODE_SHIFT_RIGHT ||
        code == KeyEvent.KEYCODE_CTRL_LEFT ||
        code == KeyEvent.KEYCODE_CTRL_RIGHT ||
        code == KeyEvent.KEYCODE_ALT_LEFT ||
        code == KeyEvent.KEYCODE_ALT_RIGHT

    private fun isModifierOnly(code: Int): Boolean = code in setOf(
        KeyEvent.KEYCODE_SHIFT_LEFT,
        KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT,
        KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT,
        KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_META_LEFT,
        KeyEvent.KEYCODE_META_RIGHT,
    )
}
