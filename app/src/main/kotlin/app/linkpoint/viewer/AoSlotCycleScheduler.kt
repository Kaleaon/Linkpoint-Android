package app.linkpoint.viewer

import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.ClientAoController
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive

/**
 * Event-driven scheduler for client-side AO per-slot cycling.
 * Suspends with zero wakeups whenever disconnected, backgrounded, AO-disabled, yielded to a worn
 * HUD AO, suppressed in Mouselook, yielded on Sit, or in a slot with cycling disabled or fewer
 * than two animations. When all conditions hold, sleeps for the exact remaining slot cycle
 * duration before invoking [onCycle].
 */
internal suspend fun runAoSlotCycleScheduler(
    connectionState: StateFlow<ConnectionState>,
    powerProfile: StateFlow<BackgroundPowerProfile>,
    aoProfile: StateFlow<AoProfile>,
    locomotion: StateFlow<AoLocomotionState>,
    aoRuntime: StateFlow<AoRuntimeState> = MutableStateFlow(AoRuntimeState()),
    mouselookActive: StateFlow<Boolean> = MutableStateFlow(false),
    remainingDelayMs: (slot: AoSlot, cycleIntervalMs: Long) -> Long = { _, intervalMs -> intervalMs },
    onCycle: () -> Unit,
) {
    val effectiveLocomotion = combine(locomotion, mouselookActive) { loco, mouselook ->
        if (mouselook && !loco.isMouselook) loco.copy(isMouselook = true) else loco
    }
    combine(
        connectionState,
        powerProfile,
        aoProfile,
        effectiveLocomotion,
        aoRuntime,
    ) { conn, power, profile, loco, runtime ->
        val activeSet = profile.activeSet()
        val detectedSlot = loco.detectSlot()
        val (resolvedSlot, candidates) = ClientAoController.resolveFallbackSlotAndCandidates(activeSet, detectedSlot)
        val slotConfig = activeSet.slotConfigFor(resolvedSlot)
        val mouselookSuppressed = detectedSlot == AoSlot.STAND && loco.isMouselook && activeSet.mouselookStandDisable
        val sitMode = activeSet.resolvedSitOverrideMode()
        val sitSuppressed = detectedSlot == AoSlot.SIT && (
            sitMode == AoSitOverrideMode.OFF ||
                (sitMode == AoSitOverrideMode.SMART && runtime.yieldedToFurnitureSit)
            )
        AoSlotCycleScheduleState(
            connected = conn == ConnectionState.CONNECTED,
            foregroundCycleEnabled = power.aoStandCycleEnabled,
            aoEnabled = profile.enabled,
            activeSlot = resolvedSlot,
            yieldedToHudAo = runtime.yieldedToHudAo,
            mouselookSuppressed = mouselookSuppressed,
            sitSuppressed = sitSuppressed,
            cycleEnabled = slotConfig.cycleEnabled,
            slotAnimationCount = candidates.size,
            cycleSeconds = slotConfig.cycleSeconds,
        )
    }
        .distinctUntilChanged()
        .collectLatest { schedule ->
            if (!schedule.shouldCycle) return@collectLatest
            val intervalMs = schedule.cycleIntervalMs
            while (currentCoroutineContext().isActive) {
                val waitMs = remainingDelayMs(schedule.activeSlot, intervalMs).coerceIn(1L, intervalMs)
                delay(waitMs)
                onCycle()
            }
        }
}
