package app.linkpoint.core.mcp

import app.linkpoint.core.net.NetworkTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.Locale

/** Event emitted by [AutomationRuleEngine] when an automatic rule fires or is blocked. */
sealed class AutomationRuleEvent {
    data class Fired(
        val rule: AutomationRule,
        val routine: QuickRoutine,
        val reason: String,
        val triggeredAtMs: Long,
    ) : AutomationRuleEvent()

    data class Blocked(
        val rule: AutomationRule,
        val reason: String,
        val timestampMs: Long,
    ) : AutomationRuleEvent()
}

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
    private val onBeforeExecute: ((AutomationRule, QuickRoutine, String) -> Unit)? = null,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var previousSnapshot: AutomationContextSnapshot? = null
    private val pendingJobs = LinkedHashMap<String, Job>()
    private val lastFiredAtMs = LinkedHashMap<String, Long>()
    private val crowdHysteresisLatched = HashSet<String>()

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
                }
                continue
            }

            updateCrowdHysteresisLatch(rule, next)

            // If primary trigger or any guard condition reverted while a debounce timer was pending, cancel it.
            if (!isConditionActive(rule, next)) {
                cancelPending(rule.id)
                continue
            }

            val transitionReason = evaluateTransitionReason(rule, prev, next) ?: continue
            scheduleDebouncedExecution(rule, next, transitionReason)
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
        }
    }

    /** Clear cooldown timestamps (primarily for testing or explicit user reset). */
    fun resetCooldowns() {
        synchronized(lock) {
            lastFiredAtMs.clear()
        }
    }

    private fun scheduleDebouncedExecution(
        rule: AutomationRule,
        expectedSnapshot: AutomationContextSnapshot,
        reason: String,
    ) {
        val nowMs = clockMs()
        synchronized(lock) {
            val lastFired = lastFiredAtMs[rule.id]
            if (lastFired != null && (nowMs - lastFired) < rule.cooldownMs) {
                return
            }
            pendingJobs.remove(rule.id)?.cancel()

            if (rule.debounceMs <= 0L) {
                executeRuleIfEligibleLocked(rule, expectedSnapshot, reason)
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
                    executeRuleIfEligibleLocked(latestRule, current, reason)
                }
            }
            pendingJobs[rule.id] = job
        }
    }

    private fun executeRuleIfEligibleLocked(
        rule: AutomationRule,
        snapshot: AutomationContextSnapshot,
        reason: String,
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

        onBeforeExecute?.invoke(rule, routine, reason)
        val started = runner.start(routine = routine, scope = scope, triggerSource = reason)
        if (started) {
            lastFiredAtMs[rule.id] = nowMs
            if (rule.triggerType == AutomationTriggerType.CROWD_COUNT_HIGH ||
                rule.triggerType == AutomationTriggerType.CROWD_COUNT_LOW
            ) {
                val _ = crowdHysteresisLatched.add(rule.id)
            }
            val _ = _events.tryEmit(
                AutomationRuleEvent.Fired(
                    rule = rule,
                    routine = routine,
                    reason = reason,
                    triggeredAtMs = nowMs,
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

        AutomationConditionType.BATTERY_SAVER_ACTIVE -> snapshot.batterySaverActive

        AutomationConditionType.THERMAL_THROTTLE_ACTIVE -> snapshot.thermalThrottlingActive

        AutomationConditionType.NETWORK_WIFI -> snapshot.networkTransport == NetworkTransport.WIFI

        AutomationConditionType.NETWORK_CELLULAR -> snapshot.networkTransport == NetworkTransport.CELLULAR

        AutomationConditionType.BLUETOOTH_AUDIO_CONNECTED ->
            snapshot.bluetoothAudioConnected &&
                matchesOptionalDeviceLabel(condition.matchValue, snapshot.bluetoothAudioDeviceLabel)
    }

    private fun evaluateTransitionReason(
        rule: AutomationRule,
        prev: AutomationContextSnapshot,
        next: AutomationContextSnapshot,
    ): String? {
        if (!matchesGridScope(rule, next)) return null
        if (!areGuardConditionsActive(rule, next)) return null
        return when (rule.triggerType) {
            AutomationTriggerType.REGION_ENTER -> {
                val regionChanged = next.regionHandle != prev.regionHandle ||
                    !next.regionName.equals(prev.regionName, ignoreCase = true)
                if (regionChanged && matchesLocation(rule.matchValue, next.regionName)) {
                    "${rule.name} ran on arrival at ${next.regionName.orEmpty().ifBlank { "region" }}"
                } else {
                    null
                }
            }

            AutomationTriggerType.PARCEL_ENTER -> {
                val parcelChanged = next.parcelLocalId != prev.parcelLocalId ||
                    next.regionHandle != prev.regionHandle ||
                    !next.parcelName.equals(prev.parcelName, ignoreCase = true)
                if (parcelChanged && matchesLocation(rule.matchValue, next.parcelName)) {
                    "${rule.name} ran on entering ${next.parcelName.orEmpty().ifBlank { "parcel" }}"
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
                    "${rule.name} ran on entering ${next.regionMaturity.label} region"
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
                    "${rule.name} ran when nearby crowd reached ${next.nearbyAvatarCount} avatars"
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
                    "${rule.name} ran when nearby crowd dropped to ${next.nearbyAvatarCount} avatars"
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
                    "${rule.name} ran when a matching friend arrived nearby"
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
                    "${rule.name} ran when a matching friend came online"
                } else {
                    null
                }
            }

            AutomationTriggerType.SCHEDULE_WINDOW_START -> {
                val window = AutomationScheduleWindow.parse(rule.matchValue) ?: return null
                val wasActive = window.isActiveAt(prev.localMinuteOfDay, prev.localDayOfWeek)
                val isActive = window.isActiveAt(next.localMinuteOfDay, next.localDayOfWeek)
                if (!wasActive && isActive) {
                    "${rule.name} ran at scheduled window ${window.format()}"
                } else {
                    null
                }
            }

            AutomationTriggerType.BATTERY_SAVER -> {
                if (!prev.batterySaverActive && next.batterySaverActive) {
                    "${rule.name} ran when Battery Saver activated"
                } else {
                    null
                }
            }

            AutomationTriggerType.THERMAL_THROTTLE -> {
                if (!prev.thermalThrottlingActive && next.thermalThrottlingActive) {
                    "${rule.name} ran on thermal throttling"
                } else {
                    null
                }
            }

            AutomationTriggerType.BATTERY_OR_THERMAL -> {
                val prevActive = prev.batterySaverActive || prev.thermalThrottlingActive
                val nextActive = next.batterySaverActive || next.thermalThrottlingActive
                if (!prevActive && nextActive) {
                    val cause = if (next.thermalThrottlingActive) "thermal throttling" else "Battery Saver"
                    "${rule.name} ran on $cause"
                } else {
                    null
                }
            }

            AutomationTriggerType.APP_BACKGROUND -> {
                if (prev.appInForeground && !next.appInForeground) {
                    "${rule.name} ran when app moved to background"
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
                    val label = next.bluetoothAudioDeviceLabel?.trim()?.takeIf { it.isNotEmpty() }
                    if (label != null) {
                        "${rule.name} ran when Bluetooth audio connected ($label)"
                    } else {
                        "${rule.name} ran when Bluetooth audio connected"
                    }
                } else {
                    null
                }
            }

            AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED -> {
                if (prev.bluetoothAudioConnected && !next.bluetoothAudioConnected) {
                    "${rule.name} ran when Bluetooth audio disconnected"
                } else {
                    null
                }
            }

            AutomationTriggerType.NETWORK_WIFI -> {
                if (prev.networkTransport != NetworkTransport.WIFI && next.networkTransport == NetworkTransport.WIFI) {
                    "${rule.name} ran when connected to Wi-Fi"
                } else {
                    null
                }
            }

            AutomationTriggerType.NETWORK_CELLULAR -> {
                if (prev.networkTransport != NetworkTransport.CELLULAR && next.networkTransport == NetworkTransport.CELLULAR) {
                    "${rule.name} ran when switched to cellular data"
                } else {
                    null
                }
            }

            AutomationTriggerType.CAR_MODE_CONNECTED -> {
                if (!prev.carModeActive && next.carModeActive) {
                    "${rule.name} ran when Android Auto connected"
                } else {
                    null
                }
            }

            AutomationTriggerType.CAR_MODE_DISCONNECTED -> {
                if (prev.carModeActive && !next.carModeActive) {
                    "${rule.name} ran when Android Auto disconnected"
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
