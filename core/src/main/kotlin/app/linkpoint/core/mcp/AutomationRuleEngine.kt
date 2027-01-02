package app.linkpoint.core.mcp

import app.linkpoint.core.net.NetworkTransport
import app.linkpoint.core.tools.RegionRatingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.Locale

/** Power or thermal condition that triggered a [AutomationTriggerType.BATTERY_OR_THERMAL] rule. */
enum class AutomationPowerCause {
    BATTERY_SAVER,
    THERMAL_THROTTLE,
}

/**
 * Pure-JVM structured payload describing why an [AutomationRule] fired.
 *
 * UI layers render localized banners from these typed variants; [toDiagnosticSummary] provides
 * an English diagnostic string strictly for internal MCP audit records and debug logs.
 */
sealed interface AutomationTriggerPayload {
    val ruleName: String
    val triggerType: AutomationTriggerType

    data class RegionEntered(
        override val ruleName: String,
        val regionName: String?,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.REGION_ENTER
    }

    data class ParcelEntered(
        override val ruleName: String,
        val parcelName: String?,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.PARCEL_ENTER
    }

    data class RegionMaturityEntered(
        override val ruleName: String,
        val maturity: RegionRatingKind,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.REGION_MATURITY_ENTER
    }

    data class CrowdCountHigh(
        override val ruleName: String,
        val avatarCount: Int,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.CROWD_COUNT_HIGH
    }

    data class CrowdCountLow(
        override val ruleName: String,
        val avatarCount: Int,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.CROWD_COUNT_LOW
    }

    data class FriendNearby(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.FRIEND_NEARBY
    }

    data class FriendOnline(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.FRIEND_ONLINE
    }

    data class ScheduleWindowStarted(
        override val ruleName: String,
        val scheduleWindow: AutomationScheduleWindow,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.SCHEDULE_WINDOW_START
    }

    data class BatteryBelow(
        override val ruleName: String,
        val batteryPercent: Int,
        val thresholdPercent: Int,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.BATTERY_BELOW
    }

    data class BatteryAtLeast(
        override val ruleName: String,
        val batteryPercent: Int,
        val thresholdPercent: Int,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.BATTERY_AT_LEAST
    }

    data class ChargerConnected(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.CHARGER_CONNECTED
    }

    data class ChargerDisconnected(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.CHARGER_DISCONNECTED
    }

    data class BatterySaverActivated(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.BATTERY_SAVER
    }

    data class ThermalThrottleActivated(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.THERMAL_THROTTLE
    }

    data class BatteryOrThermalActivated(
        override val ruleName: String,
        val cause: AutomationPowerCause,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.BATTERY_OR_THERMAL
    }

    data class AppBackgrounded(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.APP_BACKGROUND
    }

    data class BluetoothAudioConnected(
        override val ruleName: String,
        val deviceLabel: String?,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED
    }

    data class BluetoothAudioDisconnected(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED
    }

    data class NetworkWifiConnected(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.NETWORK_WIFI
    }

    data class NetworkCellularConnected(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.NETWORK_CELLULAR
    }

    data class CarModeConnected(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.CAR_MODE_CONNECTED
    }

    data class CarModeDisconnected(
        override val ruleName: String,
    ) : AutomationTriggerPayload {
        override val triggerType: AutomationTriggerType get() = AutomationTriggerType.CAR_MODE_DISCONNECTED
    }

    /** English diagnostic summary strictly for internal MCP audit records and debug logs. */
    fun toDiagnosticSummary(): String = when (this) {
        is RegionEntered -> "$ruleName ran on arrival at ${regionName.orEmpty().ifBlank { "region" }}"

        is ParcelEntered -> "$ruleName ran on entering ${parcelName.orEmpty().ifBlank { "parcel" }}"

        is RegionMaturityEntered -> "$ruleName ran on entering ${maturity.label} region"

        is CrowdCountHigh -> "$ruleName ran when nearby crowd reached $avatarCount avatars"

        is CrowdCountLow -> "$ruleName ran when nearby crowd dropped to $avatarCount avatars"

        is FriendNearby -> "$ruleName ran when a matching friend arrived nearby"

        is FriendOnline -> "$ruleName ran when a matching friend came online"

        is ScheduleWindowStarted -> "$ruleName ran at scheduled window ${scheduleWindow.format()}"

        is BatteryBelow -> "$ruleName ran when battery dropped to $batteryPercent% (below $thresholdPercent%)"

        is BatteryAtLeast -> "$ruleName ran when battery reached $batteryPercent% (at least $thresholdPercent%)"

        is ChargerConnected -> "$ruleName ran when charger connected"

        is ChargerDisconnected -> "$ruleName ran when charger disconnected"

        is BatterySaverActivated -> "$ruleName ran when Battery Saver activated"

        is ThermalThrottleActivated -> "$ruleName ran on thermal throttling"

        is BatteryOrThermalActivated -> {
            val causeLabel = when (cause) {
                AutomationPowerCause.THERMAL_THROTTLE -> "thermal throttling"
                AutomationPowerCause.BATTERY_SAVER -> "Battery Saver"
            }
            "$ruleName ran on $causeLabel"
        }

        is AppBackgrounded -> "$ruleName ran when app moved to background"

        is BluetoothAudioConnected -> {
            val cleanLabel = deviceLabel?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanLabel != null) {
                "$ruleName ran when Bluetooth audio connected ($cleanLabel)"
            } else {
                "$ruleName ran when Bluetooth audio connected"
            }
        }

        is BluetoothAudioDisconnected -> "$ruleName ran when Bluetooth audio disconnected"

        is NetworkWifiConnected -> "$ruleName ran when connected to Wi-Fi"

        is NetworkCellularConnected -> "$ruleName ran when switched to cellular data"

        is CarModeConnected -> "$ruleName ran when Android Auto connected"

        is CarModeDisconnected -> "$ruleName ran when Android Auto disconnected"
    }
}

/** Event emitted by [AutomationRuleEngine] when an automatic rule fires or is blocked. */
sealed class AutomationRuleEvent {
    data class Fired(
        val rule: AutomationRule,
        val routine: QuickRoutine,
        val reason: String,
        val triggerPayload: AutomationTriggerPayload,
        val triggeredAtMs: Long,
        val snapshot: AutomationContextSnapshot? = null,
    ) : AutomationRuleEvent()

    data class Blocked(
        val rule: AutomationRule,
        val reason: String,
        val timestampMs: Long,
    ) : AutomationRuleEvent()
}

/** High-level outcome of [AutomationRuleEngine.simulate]. */
enum class AutomationRuleSimulationOutcome {
    WOULD_FIRE,
    WOULD_NOT_TRIGGER,
    BLOCKED,
}

/** Evaluation result for a single [AutomationCondition] during dry-run rule simulation. */
data class AutomationConditionCheckResult(
    val condition: AutomationCondition,
    val passed: Boolean,
)

/**
 * Pure, side-effect-free dry-run evaluation report produced by [AutomationRuleEngine.simulate].
 *
 * Never schedules debounced jobs, mutates cooldown timers or hysteresis latches, emits live
 * events, or invokes [McpSessionBridge.executeTool].
 */
data class AutomationRuleSimulationReport(
    val rule: AutomationRule,
    val outcome: AutomationRuleSimulationOutcome,
    val triggerMatched: Boolean,
    val triggerSummary: String?,
    val gridScopeMatched: Boolean,
    val guardConditionsMatched: Boolean,
    val conditionResults: List<AutomationConditionCheckResult>,
    val hysteresisLatched: Boolean,
    val cooldownActive: Boolean,
    val cooldownRemainingMs: Long,
    val teleportLoopBlocked: Boolean,
    val disallowedToolName: String?,
    val killSwitchEngaged: Boolean,
    val routineMissing: Boolean,
    val routineReport: RoutineSimulationReport?,
    val blockingReasons: List<String>,
    val summary: String,
)

/**
 * Pure-JVM event-driven automation engine that evaluates [AutomationRule] bindings against
 * debounced transitions from region, parcel, battery/thermal telemetry, and app foreground state.
 *
 * Guardrails enforced unconditionally:
 * 1. Edge-triggered transitions only (no spurious firing on cold start or unchanged snapshots).
 * 2. Per-rule debounce window: if the condition reverts before [AutomationRule.debounceMs]
 *    elapses, the pending trigger is cancelled.
 * 3. Per-rule cooldown timer: a rule cannot re-fire within [AutomationRule.cooldownMs].
 * 4. Infinite-teleport loop guard: rules bound to [AutomationTriggerType.REGION_ENTER] or
 *    [AutomationTriggerType.PARCEL_ENTER] are blocked from running any routine containing
 *    `teleport_to_slurl`.
 * 5. Non-destructive floor: routines containing [McpToolCategory.WORLD_BUILD] or
 *    [McpToolDefinition.requireConfirmationFloor] tools are always blocked.
 * 6. Emergency Kill Switch: engaging the kill switch cancels all pending debounced triggers
 *    immediately and suppresses automatic evaluation until cleared.
 * 7. Single-flight execution through [QuickRoutineRunner] and [McpPolicyController].
 */
class AutomationRuleEngine(
    private val runner: QuickRoutineRunner,
    private val policy: McpPolicyController,
    private val scope: CoroutineScope,
    private val rulesProvider: () -> List<AutomationRule>,
    private val routinesProvider: () -> List<QuickRoutine>,
    private val onBeforeExecute: ((AutomationRule, QuickRoutine, AutomationTriggerPayload) -> Unit)? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var previousSnapshot: AutomationContextSnapshot? = null
    private val pendingJobs = LinkedHashMap<String, Job>()
    private val lastFiredAtMs = LinkedHashMap<String, Long>()
    private val crowdHysteresisLatched = HashSet<String>()
    private val batteryHysteresisLatched = HashSet<String>()

    private val _events = MutableSharedFlow<AutomationRuleEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AutomationRuleEvent> = _events.asSharedFlow()

    /**
     * Feed a new [AutomationContextSnapshot]. The first snapshot establishes the baseline without
     * firing rules; subsequent transitions schedule debounced rule evaluations.
     */
    fun onContextChanged(next: AutomationContextSnapshot) {
        if (policy.killSwitchEngaged.value) {
            synchronized(lock) {
                cancelAllPendingLocked()
                previousSnapshot = next
            }
            return
        }

        val prev: AutomationContextSnapshot?
        val gridChanged: Boolean
        synchronized(lock) {
            prev = previousSnapshot
            gridChanged = prev != null &&
                !prev.gridScope.isNullOrBlank() &&
                !next.gridScope.isNullOrBlank() &&
                !prev.gridScope.equals(next.gridScope, ignoreCase = true)
            if (gridChanged) {
                cancelAllPendingLocked()
                crowdHysteresisLatched.clear()
                batteryHysteresisLatched.clear()
            }
            previousSnapshot = next
        }
        if (prev == null || gridChanged) return

        val rules = rulesProvider()
        for (rule in rules) {
            if (!rule.enabled) {
                cancelPending(rule.id)
                synchronized(lock) {
                    val _ = crowdHysteresisLatched.remove(rule.id)
                    val _ = batteryHysteresisLatched.remove(rule.id)
                }
                continue
            }

            updateCrowdHysteresisLatch(rule, next)
            updateBatteryHysteresisLatch(rule, next)

            // If primary trigger or any guard condition reverted while a debounce timer was pending, cancel it.
            if (!isConditionActive(rule, next)) {
                cancelPending(rule.id)
                continue
            }

            val triggerPayload = evaluateTransitionPayload(rule, prev, next) ?: continue
            scheduleDebouncedExecution(rule, next, triggerPayload)
        }
    }

    /** Immediately cancel all pending debounced triggers (e.g. when Kill Switch is engaged). */
    fun onKillSwitchTriggered() {
        synchronized(lock) {
            cancelAllPendingLocked()
        }
    }

    /**
     * Cancel all pending debounced triggers and clear the previous context baseline so the next
     * [onContextChanged] emission establishes a fresh baseline without spurious edge triggers.
     */
    fun resetBaseline() {
        synchronized(lock) {
            cancelAllPendingLocked()
            crowdHysteresisLatched.clear()
            batteryHysteresisLatched.clear()
            previousSnapshot = null
        }
    }

    /**
     * Cancel all pending debounced triggers and reset baseline snapshot when the active grid
     * changes, preventing rules from the previous grid from firing on the new grid.
     */
    fun onGridSwitched() {
        resetBaseline()
    }

    /** Cancel any pending trigger for [ruleId] (e.g. when the user disables or deletes a rule). */
    fun cancelRule(ruleId: String) {
        synchronized(lock) {
            pendingJobs.remove(ruleId)?.cancel()
            val _ = crowdHysteresisLatched.remove(ruleId)
            val _ = batteryHysteresisLatched.remove(ruleId)
        }
    }

    /** Clear cooldown timestamps (primarily for testing or explicit user reset). */
    fun resetCooldowns() {
        synchronized(lock) {
            lastFiredAtMs.clear()
        }
    }

    /**
     * Pure, side-effect-free dry-run evaluation of [rule] against a transition from
     * [previousContext] to [sampleContext] at [nowMs].
     *
     * Evaluates trigger transitions, grid scope, guard conditions, hysteresis latches, active
     * cooldown timers, teleport-loop guardrails, disallowed tool guardrails, kill-switch state,
     * and the target routine's step dry-run without scheduling execution or mutating any engine
     * state (cooldowns, latches, pending jobs, or `previousSnapshot`).
     */
    fun simulate(
        rule: AutomationRule,
        previousContext: AutomationContextSnapshot,
        sampleContext: AutomationContextSnapshot,
        nowMs: Long = clockMs(),
    ): AutomationRuleSimulationReport {
        val killSwitchEngaged = policy.killSwitchEngaged.value
        val gridScopeMatched = matchesGridScope(rule, sampleContext)
        val conditionResults = rule.conditions.map { cond ->
            AutomationConditionCheckResult(
                condition = cond,
                passed = isGuardConditionActive(cond, sampleContext),
            )
        }
        val guardConditionsMatched = areGuardConditionsActive(rule, sampleContext)

        val (cooldownRemainingMs, crowdLatchedNow, batteryLatchedNow) = synchronized(lock) {
            val lastFired = lastFiredAtMs[rule.id]
            val remaining = if (lastFired != null) {
                (rule.cooldownMs - (nowMs - lastFired)).coerceAtLeast(0L)
            } else {
                0L
            }
            Triple(
                remaining,
                rule.id in crowdHysteresisLatched,
                rule.id in batteryHysteresisLatched,
            )
        }
        val cooldownActive = cooldownRemainingMs > 0L

        val hysteresisLatched = when (rule.triggerType) {
            AutomationTriggerType.CROWD_COUNT_HIGH -> {
                if (!crowdLatchedNow) {
                    false
                } else {
                    val threshold = AutomationCrowdThreshold.parseThreshold(
                        rule.matchValue,
                        AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
                    )
                    val resetAt = (threshold - AutomationCrowdThreshold.hysteresisMargin(threshold)).coerceAtLeast(0)
                    sampleContext.nearbyAvatarCount > resetAt
                }
            }

            AutomationTriggerType.CROWD_COUNT_LOW -> {
                if (!crowdLatchedNow) {
                    false
                } else {
                    val threshold = AutomationCrowdThreshold.parseThreshold(
                        rule.matchValue,
                        AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
                    )
                    val resetAt = threshold + AutomationCrowdThreshold.hysteresisMargin(threshold)
                    sampleContext.nearbyAvatarCount < resetAt
                }
            }

            AutomationTriggerType.BATTERY_BELOW -> {
                if (!batteryLatchedNow) {
                    false
                } else {
                    val percent = sampleContext.batteryPercent
                    val threshold = AutomationBatteryThreshold.parseThreshold(
                        rule.matchValue,
                        AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT,
                    )
                    val resetAt = (threshold + AutomationBatteryThreshold.HYSTERESIS_PERCENT).coerceAtMost(100)
                    percent == null || percent < resetAt
                }
            }

            AutomationTriggerType.BATTERY_AT_LEAST -> {
                if (!batteryLatchedNow) {
                    false
                } else {
                    val percent = sampleContext.batteryPercent
                    val threshold = AutomationBatteryThreshold.parseThreshold(
                        rule.matchValue,
                        AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT,
                    )
                    val resetAt = (threshold - AutomationBatteryThreshold.HYSTERESIS_PERCENT).coerceAtLeast(0)
                    percent == null || percent > resetAt
                }
            }

            else -> false
        }

        val triggerPayload = if (!hysteresisLatched) {
            evaluateTransitionPayload(rule, previousContext, sampleContext)
        } else {
            null
        }
        val triggerMatched = triggerPayload != null
        val triggerSummary = triggerPayload?.toDiagnosticSummary()

        val routine = routinesProvider().firstOrNull { it.id == rule.routineId }
        val routineMissing = routine == null
        val disallowedToolName = routine?.steps
            ?.firstOrNull { !QuickRoutineRunner.isToolAllowedInRoutine(it.toolName) }
            ?.toolName
        val teleportLoopBlocked = routine != null &&
            rule.triggerType.blocksTeleportSteps &&
            AutomationStepBuilders.containsTeleportStep(routine)
        val routineReport = routine?.let { runner.simulate(it, userInitiated = false) }

        val blockingReasons = buildList {
            if (killSwitchEngaged) {
                add(QuickRoutineRunner.KILL_SWITCH_REASON)
            }
            if (routineMissing) {
                add("Target routine '${rule.routineId}' was not found.")
            }
            if (disallowedToolName != null) {
                add("Blocked: tool '$disallowedToolName' is not permitted in automatic rules.")
            }
            if (teleportLoopBlocked) {
                add("Blocked: teleport steps are disallowed on ${rule.triggerType.name} triggers (teleport-loop guard).")
            }
            if (cooldownActive) {
                val secs = ((cooldownRemainingMs + 999L) / 1_000L).coerceAtLeast(1L)
                add("Cooldown active (${secs}s remaining).")
            }
            if (hysteresisLatched) {
                add("Hysteresis latch is active until threshold resets.")
            }
            if (!gridScopeMatched) {
                add("Grid scope '${rule.gridScope}' does not match sample context.")
            }
            if (!guardConditionsMatched) {
                add("Guard conditions (${rule.conditionMatchMode.name}) did not pass.")
            }
            if (routineReport != null && routineReport.blockedCount > 0) {
                add("Routine has ${routineReport.blockedCount} blocked step(s).")
            }
        }

        val hardBlocked = killSwitchEngaged ||
            routineMissing ||
            disallowedToolName != null ||
            teleportLoopBlocked ||
            cooldownActive ||
            hysteresisLatched ||
            (routineReport != null && routineReport.blockedCount > 0)

        val outcome = when {
            hardBlocked -> AutomationRuleSimulationOutcome.BLOCKED
            triggerMatched && gridScopeMatched && guardConditionsMatched -> AutomationRuleSimulationOutcome.WOULD_FIRE
            else -> AutomationRuleSimulationOutcome.WOULD_NOT_TRIGGER
        }

        val summary = when (outcome) {
            AutomationRuleSimulationOutcome.WOULD_FIRE -> {
                val disabledNote = if (!rule.enabled) " (rule currently disabled)" else ""
                "Would fire '${rule.name}'$disabledNote · Zero live actions"
            }

            AutomationRuleSimulationOutcome.BLOCKED ->
                blockingReasons.firstOrNull() ?: "Rule is blocked · Zero live actions"

            AutomationRuleSimulationOutcome.WOULD_NOT_TRIGGER -> when {
                !gridScopeMatched -> "Would not trigger: grid scope mismatch · Zero live actions"
                !guardConditionsMatched -> "Would not trigger: guard conditions not met · Zero live actions"
                else -> "Would not trigger: no matching edge transition · Zero live actions"
            }
        }

        return AutomationRuleSimulationReport(
            rule = rule,
            outcome = outcome,
            triggerMatched = triggerMatched,
            triggerSummary = triggerSummary,
            gridScopeMatched = gridScopeMatched,
            guardConditionsMatched = guardConditionsMatched,
            conditionResults = conditionResults,
            hysteresisLatched = hysteresisLatched,
            cooldownActive = cooldownActive,
            cooldownRemainingMs = cooldownRemainingMs,
            teleportLoopBlocked = teleportLoopBlocked,
            disallowedToolName = disallowedToolName,
            killSwitchEngaged = killSwitchEngaged,
            routineMissing = routineMissing,
            routineReport = routineReport,
            blockingReasons = blockingReasons,
            summary = summary,
        )
    }

    /**
     * Convenience overload of [simulate] that uses the engine's current baseline snapshot (or an
     * empty baseline if none has been observed yet) as `previousContext`.
     */
    fun simulate(
        rule: AutomationRule,
        sampleContext: AutomationContextSnapshot,
        nowMs: Long = clockMs(),
    ): AutomationRuleSimulationReport {
        val baseline = synchronized(lock) { previousSnapshot } ?: AutomationContextSnapshot()
        return simulate(
            rule = rule,
            previousContext = baseline,
            sampleContext = sampleContext,
            nowMs = nowMs,
        )
    }

    private fun scheduleDebouncedExecution(
        rule: AutomationRule,
        expectedSnapshot: AutomationContextSnapshot,
        triggerPayload: AutomationTriggerPayload,
    ) {
        val nowMs = clockMs()
        synchronized(lock) {
            val lastFired = lastFiredAtMs[rule.id]
            if (lastFired != null && (nowMs - lastFired) < rule.cooldownMs) {
                return
            }
            pendingJobs.remove(rule.id)?.cancel()

            if (rule.debounceMs <= 0L) {
                executeRuleIfEligibleLocked(rule, expectedSnapshot, triggerPayload)
                return
            }

            val job = scope.launch {
                delay(rule.debounceMs)
                synchronized(lock) {
                    pendingJobs.remove(rule.id)
                    val current = previousSnapshot ?: return@launch
                    if (!isConditionActive(rule, current)) return@launch
                    // Verify rule is still enabled in the latest rules list.
                    val latestRule = rulesProvider().firstOrNull { it.id == rule.id } ?: return@launch
                    if (!latestRule.enabled) return@launch
                    executeRuleIfEligibleLocked(latestRule, current, triggerPayload)
                }
            }
            pendingJobs[rule.id] = job
        }
    }

    private fun executeRuleIfEligibleLocked(
        rule: AutomationRule,
        snapshot: AutomationContextSnapshot,
        triggerPayload: AutomationTriggerPayload,
    ) {
        val nowMs = clockMs()
        if (policy.killSwitchEngaged.value) {
            val _ = _events.tryEmit(
                AutomationRuleEvent.Blocked(
                    rule = rule,
                    reason = QuickRoutineRunner.KILL_SWITCH_REASON,
                    timestampMs = nowMs,
                ),
            )
            return
        }

        val lastFired = lastFiredAtMs[rule.id]
        if (lastFired != null && (nowMs - lastFired) < rule.cooldownMs) {
            return
        }

        val routine = routinesProvider().firstOrNull { it.id == rule.routineId } ?: return

        // Guardrail 1: Never run WORLD_BUILD or confirmation-floor tools in automated rules.
        val forbiddenStep = routine.steps.firstOrNull { !QuickRoutineRunner.isToolAllowedInRoutine(it.toolName) }
        if (forbiddenStep != null) {
            val blockMsg = "Blocked automatic rule '${rule.name}': tool '${forbiddenStep.toolName}' is not permitted."
            policy.recordAuditEvent(
                actor = McpAuditActor.AutoRule,
                event = McpAuditEvent.AutomationRuleBlockedDisallowedTool(
                    ruleName = rule.name,
                    toolName = forbiddenStep.toolName,
                    triggerType = rule.triggerType,
                ),
                decision = McpAuditDecision.DENIED_BY_POLICY,
            )
            val _ = _events.tryEmit(AutomationRuleEvent.Blocked(rule, blockMsg, nowMs))
            return
        }

        // Guardrail 2: Prevent infinite teleport loops on region/parcel arrival triggers.
        if (rule.triggerType.blocksTeleportSteps && AutomationStepBuilders.containsTeleportStep(routine)) {
            val blockMsg = "Blocked automatic rule '${rule.name}': teleport_to_slurl is disallowed on ${rule.triggerType.name} triggers."
            policy.recordAuditEvent(
                actor = McpAuditActor.AutoRule,
                event = McpAuditEvent.AutomationRuleBlockedTeleportLoop(
                    ruleName = rule.name,
                    triggerType = rule.triggerType,
                ),
                decision = McpAuditDecision.DENIED_BY_POLICY,
            )
            val _ = _events.tryEmit(AutomationRuleEvent.Blocked(rule, blockMsg, nowMs))
            return
        }

        // Double-check condition still holds at execution time.
        if (!isConditionActive(rule, snapshot)) return

        val diagnosticSummary = triggerPayload.toDiagnosticSummary()
        onBeforeExecute?.invoke(rule, routine, triggerPayload)
        val outboundContext = OutboundStepExecutionContext(
            ruleId = rule.id,
            ruleName = rule.name,
            triggerType = rule.triggerType.name,
            routineId = routine.id,
            routineName = routine.name,
            snapshot = snapshot,
        )
        val started = runner.start(
            routine = routine,
            scope = scope,
            triggerSource = diagnosticSummary,
            outboundContext = outboundContext,
        )
        if (started) {
            lastFiredAtMs[rule.id] = nowMs
            if (rule.triggerType == AutomationTriggerType.CROWD_COUNT_HIGH ||
                rule.triggerType == AutomationTriggerType.CROWD_COUNT_LOW
            ) {
                val _ = crowdHysteresisLatched.add(rule.id)
            }
            if (rule.triggerType == AutomationTriggerType.BATTERY_BELOW ||
                rule.triggerType == AutomationTriggerType.BATTERY_AT_LEAST
            ) {
                val _ = batteryHysteresisLatched.add(rule.id)
            }
            val _ = _events.tryEmit(
                AutomationRuleEvent.Fired(
                    rule = rule,
                    routine = routine,
                    reason = diagnosticSummary,
                    triggerPayload = triggerPayload,
                    triggeredAtMs = nowMs,
                    snapshot = snapshot,
                ),
            )
        }
    }

    private fun cancelPending(ruleId: String) {
        synchronized(lock) {
            pendingJobs.remove(ruleId)?.cancel()
        }
    }

    private fun cancelAllPendingLocked() {
        for (job in pendingJobs.values) {
            job.cancel()
        }
        pendingJobs.clear()
    }

    private fun updateCrowdHysteresisLatch(
        rule: AutomationRule,
        snapshot: AutomationContextSnapshot,
    ) {
        when (rule.triggerType) {
            AutomationTriggerType.CROWD_COUNT_HIGH -> {
                val threshold = AutomationCrowdThreshold.parseThreshold(
                    rule.matchValue,
                    AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
                )
                val resetAt = (threshold - AutomationCrowdThreshold.hysteresisMargin(threshold)).coerceAtLeast(0)
                if (snapshot.nearbyAvatarCount <= resetAt) {
                    synchronized(lock) {
                        val _ = crowdHysteresisLatched.remove(rule.id)
                    }
                }
            }

            AutomationTriggerType.CROWD_COUNT_LOW -> {
                val threshold = AutomationCrowdThreshold.parseThreshold(
                    rule.matchValue,
                    AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
                )
                val resetAt = threshold + AutomationCrowdThreshold.hysteresisMargin(threshold)
                if (snapshot.nearbyAvatarCount >= resetAt) {
                    synchronized(lock) {
                        val _ = crowdHysteresisLatched.remove(rule.id)
                    }
                }
            }

            else -> Unit
        }
    }

    private fun updateBatteryHysteresisLatch(
        rule: AutomationRule,
        snapshot: AutomationContextSnapshot,
    ) {
        val percent = snapshot.batteryPercent ?: return
        when (rule.triggerType) {
            AutomationTriggerType.BATTERY_BELOW -> {
                val threshold = AutomationBatteryThreshold.parseThreshold(
                    rule.matchValue,
                    AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT,
                )
                val resetAt = (threshold + AutomationBatteryThreshold.HYSTERESIS_PERCENT).coerceAtMost(100)
                if (percent >= resetAt) {
                    synchronized(lock) {
                        val _ = batteryHysteresisLatched.remove(rule.id)
                    }
                }
            }

            AutomationTriggerType.BATTERY_AT_LEAST -> {
                val threshold = AutomationBatteryThreshold.parseThreshold(
                    rule.matchValue,
                    AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT,
                )
                val resetAt = (threshold - AutomationBatteryThreshold.HYSTERESIS_PERCENT).coerceAtLeast(0)
                if (percent <= resetAt) {
                    synchronized(lock) {
                        val _ = batteryHysteresisLatched.remove(rule.id)
                    }
                }
            }

            else -> Unit
        }
    }

    private fun isConditionActive(
        rule: AutomationRule,
        snapshot: AutomationContextSnapshot,
    ): Boolean {
        if (!matchesGridScope(rule, snapshot)) return false
        if (!isPrimaryTriggerActive(rule, snapshot)) return false
        return areGuardConditionsActive(rule, snapshot)
    }

    private fun isPrimaryTriggerActive(
        rule: AutomationRule,
        snapshot: AutomationContextSnapshot,
    ): Boolean = when (rule.triggerType) {
        AutomationTriggerType.REGION_ENTER -> matchesLocation(rule.matchValue, snapshot.regionName)

        AutomationTriggerType.PARCEL_ENTER -> matchesLocation(rule.matchValue, snapshot.parcelName)

        AutomationTriggerType.REGION_MATURITY_ENTER ->
            AutomationMaturityMatcher.matches(rule.matchValue, snapshot.regionMaturity)

        AutomationTriggerType.CROWD_COUNT_HIGH -> {
            val threshold = AutomationCrowdThreshold.parseThreshold(
                rule.matchValue,
                AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
            )
            snapshot.nearbyAvatarCount >= threshold
        }

        AutomationTriggerType.CROWD_COUNT_LOW -> {
            val threshold = AutomationCrowdThreshold.parseThreshold(
                rule.matchValue,
                AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
            )
            snapshot.nearbyAvatarCount <= threshold
        }

        AutomationTriggerType.FRIEND_NEARBY -> matchesFriendOrContactSet(
            matchValue = rule.matchValue,
            friendIds = snapshot.nearbyFriendIds,
            friendNames = snapshot.nearbyFriendNames,
            contactSetIds = snapshot.nearbyContactSetIds,
            contactSetMemberIds = snapshot.nearbyContactSetMemberIds,
        )

        AutomationTriggerType.FRIEND_ONLINE -> matchesFriendOrContactSet(
            matchValue = rule.matchValue,
            friendIds = snapshot.onlineFriendIds,
            friendNames = snapshot.onlineFriendNames,
            contactSetIds = snapshot.onlineContactSetIds,
            contactSetMemberIds = snapshot.onlineContactSetMemberIds,
        )

        AutomationTriggerType.SCHEDULE_WINDOW_START -> {
            val window = AutomationScheduleWindow.parse(rule.matchValue) ?: return false
            window.isActiveAt(snapshot.localMinuteOfDay, snapshot.localDayOfWeek)
        }

        AutomationTriggerType.BATTERY_BELOW -> {
            val percent = snapshot.batteryPercent ?: return false
            val threshold = AutomationBatteryThreshold.parseThreshold(
                rule.matchValue,
                AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT,
            )
            percent <= threshold
        }

        AutomationTriggerType.BATTERY_AT_LEAST -> {
            val percent = snapshot.batteryPercent ?: return false
            val threshold = AutomationBatteryThreshold.parseThreshold(
                rule.matchValue,
                AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT,
            )
            percent >= threshold
        }

        AutomationTriggerType.CHARGER_CONNECTED -> snapshot.isCharging

        AutomationTriggerType.CHARGER_DISCONNECTED -> !snapshot.isCharging

        AutomationTriggerType.BATTERY_SAVER -> snapshot.batterySaverActive

        AutomationTriggerType.THERMAL_THROTTLE -> snapshot.thermalThrottlingActive

        AutomationTriggerType.BATTERY_OR_THERMAL -> snapshot.batterySaverActive || snapshot.thermalThrottlingActive

        AutomationTriggerType.APP_BACKGROUND -> !snapshot.appInForeground

        AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED ->
            snapshot.bluetoothAudioConnected &&
                matchesOptionalDeviceLabel(rule.matchValue, snapshot.bluetoothAudioDeviceLabel)

        AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED -> !snapshot.bluetoothAudioConnected

        AutomationTriggerType.NETWORK_WIFI -> snapshot.networkTransport == NetworkTransport.WIFI

        AutomationTriggerType.NETWORK_CELLULAR -> snapshot.networkTransport == NetworkTransport.CELLULAR

        AutomationTriggerType.CAR_MODE_CONNECTED -> snapshot.carModeActive

        AutomationTriggerType.CAR_MODE_DISCONNECTED -> !snapshot.carModeActive
    }

    private fun areGuardConditionsActive(
        rule: AutomationRule,
        snapshot: AutomationContextSnapshot,
    ): Boolean {
        if (rule.conditions.isEmpty()) return true
        return when (rule.conditionMatchMode) {
            AutomationConditionMatchMode.ALL -> rule.conditions.all { isGuardConditionActive(it, snapshot) }
            AutomationConditionMatchMode.ANY -> rule.conditions.any { isGuardConditionActive(it, snapshot) }
        }
    }

    private fun isGuardConditionActive(
        condition: AutomationCondition,
        snapshot: AutomationContextSnapshot,
    ): Boolean = when (condition.type) {
        AutomationConditionType.REGION_NAME -> matchesLocation(condition.matchValue, snapshot.regionName)

        AutomationConditionType.PARCEL_NAME -> matchesLocation(condition.matchValue, snapshot.parcelName)

        AutomationConditionType.REGION_MATURITY ->
            AutomationMaturityMatcher.matches(condition.matchValue, snapshot.regionMaturity)

        AutomationConditionType.CROWD_AT_LEAST -> {
            val threshold = AutomationCrowdThreshold.parseThreshold(
                condition.matchValue,
                AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
            )
            snapshot.nearbyAvatarCount >= threshold
        }

        AutomationConditionType.CROWD_AT_MOST -> {
            val threshold = AutomationCrowdThreshold.parseThreshold(
                condition.matchValue,
                AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
            )
            snapshot.nearbyAvatarCount <= threshold
        }

        AutomationConditionType.FRIEND_NEARBY -> matchesFriendOrContactSet(
            matchValue = condition.matchValue,
            friendIds = snapshot.nearbyFriendIds,
            friendNames = snapshot.nearbyFriendNames,
            contactSetIds = snapshot.nearbyContactSetIds,
            contactSetMemberIds = snapshot.nearbyContactSetMemberIds,
        )

        AutomationConditionType.FRIEND_ONLINE -> matchesFriendOrContactSet(
            matchValue = condition.matchValue,
            friendIds = snapshot.onlineFriendIds,
            friendNames = snapshot.onlineFriendNames,
            contactSetIds = snapshot.onlineContactSetIds,
            contactSetMemberIds = snapshot.onlineContactSetMemberIds,
        )

        AutomationConditionType.LOCAL_SCHEDULE -> {
            val window = AutomationScheduleWindow.parse(condition.matchValue) ?: return false
            window.isActiveAt(snapshot.localMinuteOfDay, snapshot.localDayOfWeek)
        }

        AutomationConditionType.BATTERY_BELOW -> {
            val percent = snapshot.batteryPercent ?: return false
            val threshold = AutomationBatteryThreshold.parseThreshold(
                condition.matchValue,
                AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT,
            )
            percent <= threshold
        }

        AutomationConditionType.BATTERY_AT_LEAST -> {
            val percent = snapshot.batteryPercent ?: return false
            val threshold = AutomationBatteryThreshold.parseThreshold(
                condition.matchValue,
                AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT,
            )
            percent >= threshold
        }

        AutomationConditionType.CHARGING -> snapshot.isCharging

        AutomationConditionType.ON_BATTERY -> !snapshot.isCharging

        AutomationConditionType.BATTERY_SAVER_ACTIVE -> snapshot.batterySaverActive

        AutomationConditionType.THERMAL_THROTTLE_ACTIVE -> snapshot.thermalThrottlingActive

        AutomationConditionType.NETWORK_WIFI -> snapshot.networkTransport == NetworkTransport.WIFI

        AutomationConditionType.NETWORK_CELLULAR -> snapshot.networkTransport == NetworkTransport.CELLULAR

        AutomationConditionType.BLUETOOTH_AUDIO_CONNECTED ->
            snapshot.bluetoothAudioConnected &&
                matchesOptionalDeviceLabel(condition.matchValue, snapshot.bluetoothAudioDeviceLabel)
    }

    private fun evaluateTransitionPayload(
        rule: AutomationRule,
        prev: AutomationContextSnapshot,
        next: AutomationContextSnapshot,
    ): AutomationTriggerPayload? {
        if (!matchesGridScope(rule, next)) return null
        if (!areGuardConditionsActive(rule, next)) return null
        return when (rule.triggerType) {
            AutomationTriggerType.REGION_ENTER -> {
                val regionChanged = next.regionHandle != prev.regionHandle ||
                    !next.regionName.equals(prev.regionName, ignoreCase = true)
                if (regionChanged && matchesLocation(rule.matchValue, next.regionName)) {
                    AutomationTriggerPayload.RegionEntered(
                        ruleName = rule.name,
                        regionName = next.regionName?.trim()?.takeIf { it.isNotEmpty() },
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.PARCEL_ENTER -> {
                val parcelChanged = next.parcelLocalId != prev.parcelLocalId ||
                    next.regionHandle != prev.regionHandle ||
                    !next.parcelName.equals(prev.parcelName, ignoreCase = true)
                if (parcelChanged && matchesLocation(rule.matchValue, next.parcelName)) {
                    AutomationTriggerPayload.ParcelEntered(
                        ruleName = rule.name,
                        parcelName = next.parcelName?.trim()?.takeIf { it.isNotEmpty() },
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.REGION_MATURITY_ENTER -> {
                val regionOrMaturityChanged = next.regionHandle != prev.regionHandle ||
                    !next.regionName.equals(prev.regionName, ignoreCase = true) ||
                    next.regionMaturity != prev.regionMaturity
                if (regionOrMaturityChanged &&
                    AutomationMaturityMatcher.matches(rule.matchValue, next.regionMaturity)
                ) {
                    AutomationTriggerPayload.RegionMaturityEntered(
                        ruleName = rule.name,
                        maturity = next.regionMaturity,
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.CROWD_COUNT_HIGH -> {
                val latched = synchronized(lock) { rule.id in crowdHysteresisLatched }
                if (latched) return null
                val threshold = AutomationCrowdThreshold.parseThreshold(
                    rule.matchValue,
                    AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
                )
                if (prev.nearbyAvatarCount < threshold && next.nearbyAvatarCount >= threshold) {
                    AutomationTriggerPayload.CrowdCountHigh(
                        ruleName = rule.name,
                        avatarCount = next.nearbyAvatarCount,
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.CROWD_COUNT_LOW -> {
                val latched = synchronized(lock) { rule.id in crowdHysteresisLatched }
                if (latched) return null
                val threshold = AutomationCrowdThreshold.parseThreshold(
                    rule.matchValue,
                    AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
                )
                if (prev.nearbyAvatarCount > threshold && next.nearbyAvatarCount <= threshold) {
                    AutomationTriggerPayload.CrowdCountLow(
                        ruleName = rule.name,
                        avatarCount = next.nearbyAvatarCount,
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.FRIEND_NEARBY -> {
                val prevMatches = matchedFriendOrContactSetKeys(
                    matchValue = rule.matchValue,
                    friendIds = prev.nearbyFriendIds,
                    friendNames = prev.nearbyFriendNames,
                    contactSetIds = prev.nearbyContactSetIds,
                    contactSetMemberIds = prev.nearbyContactSetMemberIds,
                )
                val nextMatches = matchedFriendOrContactSetKeys(
                    matchValue = rule.matchValue,
                    friendIds = next.nearbyFriendIds,
                    friendNames = next.nearbyFriendNames,
                    contactSetIds = next.nearbyContactSetIds,
                    contactSetMemberIds = next.nearbyContactSetMemberIds,
                )
                if ((nextMatches - prevMatches).isNotEmpty()) {
                    AutomationTriggerPayload.FriendNearby(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.FRIEND_ONLINE -> {
                val prevMatches = matchedFriendOrContactSetKeys(
                    matchValue = rule.matchValue,
                    friendIds = prev.onlineFriendIds,
                    friendNames = prev.onlineFriendNames,
                    contactSetIds = prev.onlineContactSetIds,
                    contactSetMemberIds = prev.onlineContactSetMemberIds,
                )
                val nextMatches = matchedFriendOrContactSetKeys(
                    matchValue = rule.matchValue,
                    friendIds = next.onlineFriendIds,
                    friendNames = next.onlineFriendNames,
                    contactSetIds = next.onlineContactSetIds,
                    contactSetMemberIds = next.onlineContactSetMemberIds,
                )
                if ((nextMatches - prevMatches).isNotEmpty()) {
                    AutomationTriggerPayload.FriendOnline(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.SCHEDULE_WINDOW_START -> {
                val window = AutomationScheduleWindow.parse(rule.matchValue) ?: return null
                val wasActive = window.isActiveAt(prev.localMinuteOfDay, prev.localDayOfWeek)
                val isActive = window.isActiveAt(next.localMinuteOfDay, next.localDayOfWeek)
                if (!wasActive && isActive) {
                    AutomationTriggerPayload.ScheduleWindowStarted(
                        ruleName = rule.name,
                        scheduleWindow = window,
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.BATTERY_BELOW -> {
                val latched = synchronized(lock) { rule.id in batteryHysteresisLatched }
                if (latched) return null
                val prevPercent = prev.batteryPercent ?: return null
                val nextPercent = next.batteryPercent ?: return null
                val threshold = AutomationBatteryThreshold.parseThreshold(
                    rule.matchValue,
                    AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT,
                )
                if (prevPercent > threshold && nextPercent <= threshold) {
                    AutomationTriggerPayload.BatteryBelow(
                        ruleName = rule.name,
                        batteryPercent = nextPercent,
                        thresholdPercent = threshold,
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.BATTERY_AT_LEAST -> {
                val latched = synchronized(lock) { rule.id in batteryHysteresisLatched }
                if (latched) return null
                val prevPercent = prev.batteryPercent ?: return null
                val nextPercent = next.batteryPercent ?: return null
                val threshold = AutomationBatteryThreshold.parseThreshold(
                    rule.matchValue,
                    AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT,
                )
                if (prevPercent < threshold && nextPercent >= threshold) {
                    AutomationTriggerPayload.BatteryAtLeast(
                        ruleName = rule.name,
                        batteryPercent = nextPercent,
                        thresholdPercent = threshold,
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.CHARGER_CONNECTED -> {
                if (!prev.isCharging && next.isCharging) {
                    AutomationTriggerPayload.ChargerConnected(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.CHARGER_DISCONNECTED -> {
                if (prev.isCharging && !next.isCharging) {
                    AutomationTriggerPayload.ChargerDisconnected(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.BATTERY_SAVER -> {
                if (!prev.batterySaverActive && next.batterySaverActive) {
                    AutomationTriggerPayload.BatterySaverActivated(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.THERMAL_THROTTLE -> {
                if (!prev.thermalThrottlingActive && next.thermalThrottlingActive) {
                    AutomationTriggerPayload.ThermalThrottleActivated(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.BATTERY_OR_THERMAL -> {
                val prevActive = prev.batterySaverActive || prev.thermalThrottlingActive
                val nextActive = next.batterySaverActive || next.thermalThrottlingActive
                if (!prevActive && nextActive) {
                    val cause = if (next.thermalThrottlingActive) {
                        AutomationPowerCause.THERMAL_THROTTLE
                    } else {
                        AutomationPowerCause.BATTERY_SAVER
                    }
                    AutomationTriggerPayload.BatteryOrThermalActivated(
                        ruleName = rule.name,
                        cause = cause,
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.APP_BACKGROUND -> {
                if (prev.appInForeground && !next.appInForeground) {
                    AutomationTriggerPayload.AppBackgrounded(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED -> {
                val wasMatching = prev.bluetoothAudioConnected &&
                    matchesOptionalDeviceLabel(rule.matchValue, prev.bluetoothAudioDeviceLabel)
                val nowMatching = next.bluetoothAudioConnected &&
                    matchesOptionalDeviceLabel(rule.matchValue, next.bluetoothAudioDeviceLabel)
                if (!wasMatching && nowMatching) {
                    AutomationTriggerPayload.BluetoothAudioConnected(
                        ruleName = rule.name,
                        deviceLabel = next.bluetoothAudioDeviceLabel?.trim()?.takeIf { it.isNotEmpty() },
                    )
                } else {
                    null
                }
            }

            AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED -> {
                if (prev.bluetoothAudioConnected && !next.bluetoothAudioConnected) {
                    AutomationTriggerPayload.BluetoothAudioDisconnected(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.NETWORK_WIFI -> {
                if (prev.networkTransport != NetworkTransport.WIFI && next.networkTransport == NetworkTransport.WIFI) {
                    AutomationTriggerPayload.NetworkWifiConnected(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.NETWORK_CELLULAR -> {
                if (prev.networkTransport != NetworkTransport.CELLULAR && next.networkTransport == NetworkTransport.CELLULAR) {
                    AutomationTriggerPayload.NetworkCellularConnected(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.CAR_MODE_CONNECTED -> {
                if (!prev.carModeActive && next.carModeActive) {
                    AutomationTriggerPayload.CarModeConnected(ruleName = rule.name)
                } else {
                    null
                }
            }

            AutomationTriggerType.CAR_MODE_DISCONNECTED -> {
                if (prev.carModeActive && !next.carModeActive) {
                    AutomationTriggerPayload.CarModeDisconnected(ruleName = rule.name)
                } else {
                    null
                }
            }
        }
    }

    private fun matchesFriendOrContactSet(
        matchValue: String,
        friendIds: Set<String>,
        friendNames: Set<String>,
        contactSetIds: Set<String>,
        contactSetMemberIds: Map<String, Set<String>>,
    ): Boolean = matchedFriendOrContactSetKeys(
        matchValue = matchValue,
        friendIds = friendIds,
        friendNames = friendNames,
        contactSetIds = contactSetIds,
        contactSetMemberIds = contactSetMemberIds,
    ).isNotEmpty()

    private fun matchedFriendOrContactSetKeys(
        matchValue: String,
        friendIds: Set<String>,
        friendNames: Set<String>,
        contactSetIds: Set<String>,
        contactSetMemberIds: Map<String, Set<String>>,
    ): Set<String> {
        val filter = matchValue.trim()
        if (filter.isEmpty()) {
            return friendIds.mapNotNullTo(HashSet()) { id ->
                id.trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
            }
        }
        val contactSetId = AutomationContactSetMatch.extractContactSetId(filter)
        if (contactSetId != null) {
            val memberKeys = contactSetMemberIds.entries
                .filter { it.key.equals(contactSetId, ignoreCase = true) }
                .flatMapTo(HashSet()) { (_, memberIds) ->
                    memberIds.mapNotNull { id ->
                        id.trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
                    }
                }
            if (memberKeys.isNotEmpty()) {
                return memberKeys
            }
            return if (contactSetIds.any { it.equals(contactSetId, ignoreCase = true) }) {
                setOf("${AutomationContactSetMatch.CONTACT_SET_PREFIX}${contactSetId.lowercase(Locale.ROOT)}")
            } else {
                emptySet()
            }
        }
        return buildSet {
            for (id in friendIds) {
                if (id.equals(filter, ignoreCase = true)) {
                    val normalized = id.trim().lowercase(Locale.ROOT)
                    if (normalized.isNotEmpty()) {
                        val _ = add("id:$normalized")
                    }
                }
            }
            for (name in friendNames) {
                if (name.contains(filter, ignoreCase = true)) {
                    val normalized = name.trim().lowercase(Locale.ROOT)
                    if (normalized.isNotEmpty()) {
                        val _ = add("name:$normalized")
                    }
                }
            }
        }
    }

    private fun matchesGridScope(
        rule: AutomationRule,
        snapshot: AutomationContextSnapshot,
    ): Boolean {
        val ruleScope = rule.gridScope.trim()
        if (ruleScope.isEmpty()) return true
        val snapshotScope = snapshot.gridScope?.trim().orEmpty()
        if (snapshotScope.isEmpty()) return false
        return ruleScope.equals(snapshotScope, ignoreCase = true)
    }

    private fun matchesLocation(matchValue: String, actualName: String?): Boolean {
        val candidate = actualName?.trim().orEmpty()
        if (candidate.isEmpty()) return false
        val filter = matchValue.trim()
        if (filter.isEmpty()) return true
        return candidate.contains(filter, ignoreCase = true)
    }

    private fun matchesOptionalDeviceLabel(matchValue: String, deviceLabel: String?): Boolean {
        val filter = matchValue.trim()
        if (filter.isEmpty()) return true
        val candidate = deviceLabel?.trim().orEmpty()
        if (candidate.isEmpty()) return false
        return candidate.contains(filter, ignoreCase = true)
    }

    companion object {
        const val AUTOMATION_CLIENT_NAME = "Auto Rule"
    }
}
