package app.linkpoint.viewer

import app.linkpoint.core.CrowdDietDetachBatchResult
import app.linkpoint.core.CrowdDietDetachTarget
import app.linkpoint.core.TryOnBlockedSlot
import app.linkpoint.core.TryOnOutfitSandbox
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnRevertFailureReason
import app.linkpoint.core.TryOnRevertResult
import app.linkpoint.core.TryOnUnresolvedItem
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.AttachmentResourcesReport
import app.linkpoint.core.model.AttachmentScriptEntry
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.UUID

/** Target budget presets for one-tap reversible Crowd Diet shedding. */
enum class CrowdDietPreset(
    val targetArc: Int,
    val targetScriptMemoryBytes: Long?,
) {
    /** Shed highest-ARC (and scripted tie-breaker) non-HUD items until self ARC is at or below 80,000. */
    UNDER_80K_ARC(
        targetArc = CrowdDietPlanner.DEFAULT_ARC_THRESHOLD,
        targetScriptMemoryBytes = null,
    ),

    /** Prioritize shedding heaviest scripted non-HUD items down to a crowd-safe script memory budget. */
    TRIM_HEAVY_SCRIPTS(
        targetArc = CrowdDietPlanner.DEFAULT_ARC_THRESHOLD,
        targetScriptMemoryBytes = CrowdDietPlanner.DEFAULT_TRIM_SCRIPTS_TARGET_BYTES,
    ),
}

/** Ranked attachment candidate combining ARC complexity and AttachmentResources script usage. */
data class CrowdDietCandidate(
    val itemId: UUID?,
    val localId: Long?,
    val objectId: UUID?,
    val name: String,
    val pointId: Int,
    val pointLabel: String,
    val arcScore: Int,
    val scriptMemoryBytes: Long,
    val scriptUrls: Int,
    val isHud: Boolean,
    val isRlvaLocked: Boolean,
    val rlvaBlockReason: String? = null,
    val combinedRankScore: Long = 0L,
) {
    val scriptMemoryKb: Long
        get() = crowdDietBytesToKb(scriptMemoryBytes)

    val isEligibleForAutoShed: Boolean
        get() = !isHud && !isRlvaLocked && itemId != null && itemId != Messages.NULL_UUID && pointId > 0
}

/** Deterministic preview plan produced by [CrowdDietPlanner.buildPlan]. */
data class CrowdDietPlan(
    val preset: CrowdDietPreset,
    val currentArc: Int?,
    val currentScriptMemoryBytes: Long,
    val projectedArc: Int?,
    val projectedScriptMemoryBytes: Long,
    val estimatedArcSaved: Int,
    val estimatedScriptMemorySavedBytes: Long,
    val candidatesToShed: List<CrowdDietCandidate>,
    val lockedCandidates: List<CrowdDietCandidate>,
    val allRankedCandidates: List<CrowdDietCandidate>,
    val exceedsCrowdThreshold: Boolean,
    val exceedsSelectedTarget: Boolean = exceedsCrowdThreshold,
) {
    val currentScriptMemoryKb: Long
        get() = crowdDietBytesToKb(currentScriptMemoryBytes)

    val projectedScriptMemoryKb: Long
        get() = crowdDietBytesToKb(projectedScriptMemoryBytes)

    val estimatedScriptMemorySavedKb: Long
        get() = crowdDietBytesToKb(estimatedScriptMemorySavedBytes)
}

/** Record of a single attachment shed during an active Crowd Diet session. */
data class CrowdDietShedItem(
    val itemId: UUID?,
    val localId: Long?,
    val name: String,
    val pointId: Int,
    val pointLabel: String,
    val arcScore: Int,
    val scriptMemoryBytes: Long,
) {
    val scriptMemoryKb: Long
        get() = crowdDietBytesToKb(scriptMemoryBytes)
}

/** Strictly in-memory session state for reversible Crowd Diet mode. */
data class CrowdDietSessionState(
    val active: Boolean = false,
    val preset: CrowdDietPreset = CrowdDietPreset.UNDER_80K_ARC,
    val baseline: TryOnOutfitSnapshot? = null,
    val shedItems: List<CrowdDietShedItem> = emptyList(),
    val shedItemIds: Set<UUID> = emptySet(),
    val baselineArc: Int? = null,
    val estimatedArcSaved: Int = 0,
    val baselineScriptMemoryBytes: Long? = null,
    val estimatedScriptMemorySavedBytes: Long = 0L,
    val blockedSlots: List<TryOnBlockedSlot> = emptyList(),
    val isBusy: Boolean = false,
    val lastNotice: UiText? = null,
    val lastNoticeIsError: Boolean = false,
) {
    val shedCount: Int
        get() = shedItems.size

    val estimatedScriptMemorySavedKb: Long
        get() = crowdDietBytesToKb(estimatedScriptMemorySavedBytes)
}

private fun crowdDietBytesToKb(bytes: Long): Long = if (bytes <= 0L) 0L else (bytes + 1023L) / 1024L

/** Result of invoking [CrowdDietController.startCrowdDiet]. */
data class CrowdDietStartResult(
    val started: Boolean,
    val shedCount: Int = 0,
    val estimatedArcSaved: Int = 0,
    val blockedSlots: List<TryOnBlockedSlot> = emptyList(),
    val blockedByTryOn: Boolean = false,
    val failureReason: TryOnRevertFailureReason? = null,
)

/** Narrow session boundary used by [CrowdDietController] for JVM unit testing. */
interface CrowdDietGateway {
    fun isConnected(): Boolean
    fun isTryOnSessionActive(): Boolean
    fun captureSnapshot(complexityReport: AvatarComplexityReport?): TryOnOutfitSnapshot
    fun resolveComplexity(): AvatarComplexityReport?
    fun isDetachBlockedByRlva(itemId: UUID?, localId: Long?, pointId: Int): String?
    suspend fun shedAttachments(targets: List<CrowdDietDetachTarget>): CrowdDietDetachBatchResult
    suspend fun restoreShedAttachments(snapshot: TryOnOutfitSnapshot, shedItemIds: Set<UUID>): TryOnRevertResult
}

/**
 * Pure ranking, correlation, and threshold planner for Crowd Diet.
 *
 * Combines [AvatarComplexityReport] per-attachment ARC scores with [AttachmentResourcesReport]
 * script memory entries, excluding HUD attachment points and RLVa-locked items from automatic
 * shedding.
 */
object CrowdDietPlanner {
    const val DEFAULT_ARC_THRESHOLD: Int = 80_000
    const val DEFAULT_SCRIPT_MEMORY_THRESHOLD_BYTES: Long = 2_048L * 1024L
    const val DEFAULT_TRIM_SCRIPTS_TARGET_BYTES: Long = 1_536L * 1024L

    /** Returns true when self ARC or attachment script memory exceeds crowd-safe thresholds. */
    fun exceedsCrowdThresholds(
        complexityReport: AvatarComplexityReport?,
        scriptReport: AttachmentResourcesReport?,
    ): Boolean {
        val overArc = (complexityReport?.score ?: 0) > DEFAULT_ARC_THRESHOLD
        val overScripts = (scriptReport?.summary?.usedMemoryBytes ?: 0L) > DEFAULT_SCRIPT_MEMORY_THRESHOLD_BYTES
        return overArc || overScripts
    }

    /**
     * Build a deterministic [CrowdDietPlan] for [preset] by correlating [complexityReport] and
     * [scriptReport] attachments and filtering out HUD and RLVa-locked items.
     */
    fun buildPlan(
        preset: CrowdDietPreset,
        complexityReport: AvatarComplexityReport?,
        scriptReport: AttachmentResourcesReport?,
        isDetachBlockedByRlva: (itemId: UUID?, localId: Long?, pointId: Int) -> String? = { _, _, _ -> null },
        locale: Locale = Locale.getDefault(),
    ): CrowdDietPlan {
        val scriptEntries = scriptReport?.attachments.orEmpty()
        val scriptByObjectId = HashMap<UUID, AttachmentScriptEntry>(scriptEntries.size)
        val scriptByPointAndName = HashMap<Pair<String, String>, AttachmentScriptEntry>(scriptEntries.size)
        for (entry in scriptEntries) {
            if (entry.objectId != Messages.NULL_UUID) {
                val _ = scriptByObjectId.putIfAbsent(entry.objectId, entry)
            }
            val key = normalizeKey(entry.attachmentPoint) to normalizeKey(entry.name)
            val _ = scriptByPointAndName.putIfAbsent(key, entry)
        }

        val candidates = ArrayList<CrowdDietCandidate>()
        for (att in complexityReport?.attachments.orEmpty()) {
            val pointId = att.attachmentPoint
            val pointLabel = if (pointId > 0) {
                TryOnOutfitSandbox.formatAttachmentPointLabel(pointId)
            } else {
                ""
            }
            val displayName = att.displayName?.takeIf { it.isNotBlank() }
                ?: pointLabel
            val matchedScript = att.fullId?.let(scriptByObjectId::get)
                ?: att.attachItemId?.let(scriptByObjectId::get)
                ?: scriptByPointAndName[normalizeKey(pointLabel) to normalizeKey(displayName)]
            val scriptBytes = matchedScript?.memoryBytes ?: 0L
            val scriptUrls = matchedScript?.urls ?: 0
            val scriptKb = crowdDietBytesToKb(scriptBytes)
            val isHud = (pointId > 0 && AttachmentPoints.isHud(pointId)) ||
                pointLabel.startsWith("HUD", ignoreCase = true) ||
                matchedScript?.attachmentPoint?.startsWith("HUD", ignoreCase = true) == true
            val itemId = att.attachItemId?.takeUnless { it == Messages.NULL_UUID }
            val rlvaReason = if (!isHud) {
                isDetachBlockedByRlva(itemId, att.localId, pointId)
            } else {
                null
            }
            val rankScore = when (preset) {
                CrowdDietPreset.UNDER_80K_ARC -> att.score.toLong() * 100L + scriptKb * 10L
                CrowdDietPreset.TRIM_HEAVY_SCRIPTS -> scriptBytes * 10L + att.score.toLong()
            }
            candidates += CrowdDietCandidate(
                itemId = itemId,
                localId = att.localId,
                objectId = att.fullId ?: matchedScript?.objectId,
                name = matchedScript?.name?.takeIf { it.isNotBlank() && att.displayName.isNullOrBlank() } ?: displayName,
                pointId = pointId,
                pointLabel = pointLabel.ifBlank { matchedScript?.attachmentPoint.orEmpty() },
                arcScore = att.score.coerceAtLeast(0),
                scriptMemoryBytes = scriptBytes.coerceAtLeast(0L),
                scriptUrls = scriptUrls.coerceAtLeast(0),
                isHud = isHud,
                isRlvaLocked = rlvaReason != null,
                rlvaBlockReason = rlvaReason,
                combinedRankScore = rankScore,
            )
        }

        val nameComparator = LocaleCollation.stringComparator(locale)
        val ranked = when (preset) {
            CrowdDietPreset.UNDER_80K_ARC -> candidates.sortedWith(
                compareByDescending<CrowdDietCandidate> { it.combinedRankScore }
                    .thenByDescending { it.arcScore }
                    .thenByDescending { it.scriptMemoryBytes }
                    .thenBy(nameComparator) { it.name }
                    .thenBy { it.name },
            )

            CrowdDietPreset.TRIM_HEAVY_SCRIPTS -> candidates.sortedWith(
                compareByDescending<CrowdDietCandidate> { it.scriptMemoryBytes > 0L }
                    .thenByDescending { it.scriptMemoryBytes }
                    .thenByDescending { it.arcScore }
                    .thenBy(nameComparator) { it.name }
                    .thenBy { it.name },
            )
        }

        val currentArc = complexityReport?.score
        val currentScriptBytes = scriptReport?.summary?.usedMemoryBytes
            ?: ranked.sumOf { it.scriptMemoryBytes }
        val eligible = ranked.filter { it.isEligibleForAutoShed }
        val locked = ranked.filter { !it.isHud && it.isRlvaLocked }

        val selected = ArrayList<CrowdDietCandidate>()
        var projectedArc = currentArc
        var projectedScriptBytes = currentScriptBytes
        var arcSaved = 0
        var scriptSavedBytes = 0L

        when (preset) {
            CrowdDietPreset.UNDER_80K_ARC -> {
                val initialArc = projectedArc
                if (initialArc != null && initialArc > preset.targetArc) {
                    var runningArc: Int = initialArc
                    for (cand in eligible) {
                        if (runningArc <= preset.targetArc) break
                        if (cand.arcScore <= 0 && cand.scriptMemoryBytes <= 0L) continue
                        selected += cand
                        arcSaved += cand.arcScore
                        scriptSavedBytes += cand.scriptMemoryBytes
                        runningArc = (runningArc - cand.arcScore).coerceAtLeast(0)
                        projectedScriptBytes = (projectedScriptBytes - cand.scriptMemoryBytes).coerceAtLeast(0L)
                    }
                    projectedArc = runningArc
                }
            }

            CrowdDietPreset.TRIM_HEAVY_SCRIPTS -> {
                val targetScripts = preset.targetScriptMemoryBytes ?: DEFAULT_TRIM_SCRIPTS_TARGET_BYTES
                val initialArc = projectedArc
                if (scriptReport != null && projectedScriptBytes > targetScripts) {
                    var runningArc = initialArc
                    for (cand in eligible) {
                        if (projectedScriptBytes <= targetScripts) break
                        if (cand.scriptMemoryBytes <= 0L) continue
                        selected += cand
                        arcSaved += cand.arcScore
                        scriptSavedBytes += cand.scriptMemoryBytes
                        val currentRunningArc = runningArc
                        if (currentRunningArc != null) {
                            runningArc = (currentRunningArc - cand.arcScore).coerceAtLeast(0)
                        }
                        projectedScriptBytes = (projectedScriptBytes - cand.scriptMemoryBytes).coerceAtLeast(0L)
                    }
                    projectedArc = runningArc
                } else if (scriptReport == null && initialArc != null && initialArc > preset.targetArc) {
                    var runningArc: Int = initialArc
                    for (cand in eligible) {
                        if (runningArc <= preset.targetArc) break
                        if (cand.arcScore <= 0) continue
                        selected += cand
                        arcSaved += cand.arcScore
                        runningArc = (runningArc - cand.arcScore).coerceAtLeast(0)
                    }
                    projectedArc = runningArc
                }
            }
        }

        return CrowdDietPlan(
            preset = preset,
            currentArc = currentArc,
            currentScriptMemoryBytes = currentScriptBytes,
            projectedArc = projectedArc,
            projectedScriptMemoryBytes = projectedScriptBytes,
            estimatedArcSaved = arcSaved,
            estimatedScriptMemorySavedBytes = scriptSavedBytes,
            candidatesToShed = selected,
            lockedCandidates = locked,
            allRankedCandidates = ranked,
            exceedsCrowdThreshold = exceedsCrowdThresholds(complexityReport, scriptReport),
            exceedsSelectedTarget = if (preset == CrowdDietPreset.TRIM_HEAVY_SCRIPTS && scriptReport != null) {
                currentScriptBytes > (preset.targetScriptMemoryBytes ?: DEFAULT_TRIM_SCRIPTS_TARGET_BYTES)
            } else {
                (currentArc ?: 0) > preset.targetArc
            },
        )
    }

    private fun normalizeKey(raw: String): String = raw.trim().lowercase().replace(Regex("\\s+"), " ")
}

/**
 * Strictly in-memory, session-scoped controller for reversible Crowd Diet mode.
 *
 * Captures a [TryOnOutfitSnapshot] before shedding heavy non-HUD attachments, runs all detach and
 * restore operations under `withOutfitMutationLock` via [CrowdDietGateway], respects RLVa locks,
 * refuses to start while a [TryOnSandboxController] demo session is active, and clears all state
 * cleanly on disconnect/logout.
 */
class CrowdDietController(
    private val gateway: CrowdDietGateway,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(CrowdDietSessionState())
    val state: StateFlow<CrowdDietSessionState> = _state.asStateFlow()

    fun selectPreset(preset: CrowdDietPreset) {
        val current = _state.value
        if (current.preset != preset) {
            _state.value = current.copy(preset = preset)
        }
    }

    fun buildPlan(
        preset: CrowdDietPreset = _state.value.preset,
        complexityReport: AvatarComplexityReport? = gateway.resolveComplexity(),
        scriptReport: AttachmentResourcesReport? = null,
    ): CrowdDietPlan = CrowdDietPlanner.buildPlan(
        preset = preset,
        complexityReport = complexityReport,
        scriptReport = scriptReport,
        isDetachBlockedByRlva = gateway::isDetachBlockedByRlva,
    )

    /**
     * Snapshot the current outfit (if not already active) and shed ranked heavy non-HUD attachments
     * for [preset].
     */
    suspend fun startCrowdDiet(
        preset: CrowdDietPreset = _state.value.preset,
        complexityReport: AvatarComplexityReport? = null,
        scriptReport: AttachmentResourcesReport? = null,
    ): CrowdDietStartResult = mutex.withLock {
        val current = _state.value
        if (!gateway.isConnected()) {
            _state.value = current.copy(
                preset = preset,
                lastNotice = UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.CROWD_DIET_NOTICE_NOT_CONNECTED),
                ),
                lastNoticeIsError = true,
            )
            return@withLock CrowdDietStartResult(
                started = false,
                failureReason = TryOnRevertFailureReason.NOT_CONNECTED,
            )
        }
        if (gateway.isTryOnSessionActive()) {
            _state.value = current.copy(
                preset = preset,
                lastNotice = UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.CROWD_DIET_NOTICE_TRY_ON_ACTIVE),
                ),
                lastNoticeIsError = true,
            )
            return@withLock CrowdDietStartResult(
                started = false,
                blockedByTryOn = true,
            )
        }

        val effectiveComplexity = complexityReport ?: gateway.resolveComplexity()
        val plan = CrowdDietPlanner.buildPlan(
            preset = preset,
            complexityReport = effectiveComplexity,
            scriptReport = scriptReport,
            isDetachBlockedByRlva = gateway::isDetachBlockedByRlva,
        )

        if (plan.candidatesToShed.isEmpty()) {
            val lockedSlots = lockedSlotsFrom(plan.lockedCandidates)
            val notice = when {
                lockedSlots.isNotEmpty() && plan.exceedsSelectedTarget -> formatBlockedNotice(lockedSlots, isRestore = false)

                plan.exceedsSelectedTarget -> noReversibleAttachmentsNotice()

                else -> UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.CROWD_DIET_NOTICE_ALREADY_LIGHT),
                )
            }
            _state.value = current.copy(
                preset = preset,
                blockedSlots = lockedSlots,
                lastNotice = notice,
                lastNoticeIsError = plan.exceedsSelectedTarget,
            )
            return@withLock CrowdDietStartResult(
                started = false,
                blockedSlots = lockedSlots,
            )
        }

        // Capture a fresh self-outfit snapshot for every batch. A repeated start can include
        // attachments worn after the original baseline; never detach an item that cannot be
        // identified in the fresh snapshot with a known non-HUD restore point.
        val freshSnapshot = gateway.captureSnapshot(effectiveComplexity)
        val reversibleCandidates = plan.candidatesToShed.filter { candidate ->
            val record = freshSnapshot.attachmentsByItemId[candidate.itemId]
            candidate.itemId !in current.shedItemIds &&
                record != null && record.itemId == candidate.itemId && record.pointId == candidate.pointId &&
                record.pointId > 0 && !AttachmentPoints.isHud(record.pointId)
        }
        if (reversibleCandidates.isEmpty()) {
            _state.value = current.copy(
                preset = preset,
                lastNotice = noReversibleAttachmentsNotice(),
                lastNoticeIsError = true,
            )
            return@withLock CrowdDietStartResult(started = false)
        }
        val baseline = current.baseline?.let { previous ->
            previous.copy(
                attachmentsByItemId = previous.attachmentsByItemId +
                    freshSnapshot.attachmentsByItemId.filterKeys { it !in current.shedItemIds },
            )
        } ?: freshSnapshot
        _state.value = current.copy(
            preset = preset,
            isBusy = true,
            lastNotice = null,
            lastNoticeIsError = false,
        )

        val targets = reversibleCandidates.map { cand ->
            CrowdDietDetachTarget(
                itemId = cand.itemId,
                localId = cand.localId,
                pointId = cand.pointId,
                pointLabel = cand.pointLabel,
                name = cand.name,
            )
        }
        val batchResult = try {
            gateway.shedAttachments(targets)
        } catch (t: Throwable) {
            _state.value = _state.value.copy(isBusy = false)
            throw t
        }

        val preLockedSlots = lockedSlotsFrom(plan.lockedCandidates)
        val allBlocked = (batchResult.blockedSlots + preLockedSlots).distinctBy { it.pointId ?: it.slotLabel }

        val newlyShed = reversibleCandidates.filter { cand ->
            cand.itemId != null && cand.itemId in batchResult.detachedItemIds
        }.map { cand ->
            CrowdDietShedItem(
                itemId = cand.itemId,
                localId = cand.localId,
                name = cand.name,
                pointId = cand.pointId,
                pointLabel = cand.pointLabel,
                arcScore = cand.arcScore,
                scriptMemoryBytes = cand.scriptMemoryBytes,
            )
        }

        if (newlyShed.isEmpty() && !current.active) {
            val notice = when {
                batchResult.failureReason != null || !batchResult.failureMessage.isNullOrBlank() ->
                    formatFailureNotice(batchResult.failureReason, batchResult.failureMessage)

                allBlocked.isNotEmpty() -> formatBlockedNotice(allBlocked, isRestore = false)

                else -> noReversibleAttachmentsNotice()
            }
            _state.value = current.copy(
                preset = preset,
                isBusy = false,
                blockedSlots = allBlocked,
                lastNotice = notice,
                lastNoticeIsError = true,
            )
            return@withLock CrowdDietStartResult(
                started = false,
                blockedSlots = allBlocked,
                failureReason = batchResult.failureReason,
            )
        }

        val mergedShedItems = (current.shedItems + newlyShed).distinctBy { it.itemId ?: it.localId ?: it.name }
        val mergedShedItemIds = LinkedHashSet<UUID>(current.shedItemIds).apply {
            for (item in mergedShedItems) {
                item.itemId?.let(::add)
            }
        }
        val totalArcSaved = mergedShedItems.sumOf { it.arcScore }
        val totalScriptSaved = mergedShedItems.sumOf { it.scriptMemoryBytes }

        val notice = when {
            batchResult.failureReason != null || !batchResult.failureMessage.isNullOrBlank() ->
                formatFailureNotice(batchResult.failureReason, batchResult.failureMessage)

            batchResult.blockedSlots.isNotEmpty() -> formatBlockedNotice(batchResult.blockedSlots, isRestore = false)

            else -> null
        }

        _state.value = CrowdDietSessionState(
            active = mergedShedItems.isNotEmpty(),
            preset = preset,
            baseline = baseline,
            shedItems = mergedShedItems,
            shedItemIds = mergedShedItemIds,
            baselineArc = current.baselineArc ?: effectiveComplexity?.score,
            estimatedArcSaved = totalArcSaved,
            baselineScriptMemoryBytes = current.baselineScriptMemoryBytes ?: plan.currentScriptMemoryBytes,
            estimatedScriptMemorySavedBytes = totalScriptSaved,
            blockedSlots = allBlocked,
            isBusy = false,
            lastNotice = notice,
            lastNoticeIsError = batchResult.failureReason != null || batchResult.blockedSlots.isNotEmpty(),
        )

        CrowdDietStartResult(
            started = mergedShedItems.isNotEmpty(),
            shedCount = newlyShed.size,
            estimatedArcSaved = newlyShed.sumOf { it.arcScore },
            blockedSlots = allBlocked,
            failureReason = batchResult.failureReason,
        )
    }

    /**
     * Restore all unlocked shed attachments from the captured [TryOnOutfitSnapshot] without
     * overwriting unrelated wearables or newly added attachments.
     */
    suspend fun restoreOutfit(): TryOnRevertResult = mutex.withLock {
        val current = _state.value
        val baseline = current.baseline
        if (!current.active || baseline == null) {
            return@withLock TryOnRevertResult()
        }
        if (!gateway.isConnected()) {
            _state.value = current.copy(
                lastNotice = UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.CROWD_DIET_NOTICE_NOT_CONNECTED),
                ),
                lastNoticeIsError = true,
            )
            return@withLock TryOnRevertResult(
                failureReason = TryOnRevertFailureReason.NOT_CONNECTED,
            )
        }
        if (gateway.isTryOnSessionActive()) {
            _state.value = current.copy(
                lastNotice = UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.CROWD_DIET_NOTICE_TRY_ON_ACTIVE),
                ),
                lastNoticeIsError = true,
            )
            return@withLock TryOnRevertResult(
                failureMessage = ViewerHostStringKey.CROWD_DIET_NOTICE_TRY_ON_ACTIVE.fallbackText,
            )
        }
        _state.value = current.copy(isBusy = true, lastNotice = null, lastNoticeIsError = false)
        var completed = false
        try {
            val result = gateway.restoreShedAttachments(baseline, current.shedItemIds)
            completed = true
            when {
                result.failureReason != null || !result.failureMessage.isNullOrBlank() -> {
                    _state.value = current.copy(
                        isBusy = false,
                        lastNotice = formatFailureNotice(result.failureReason, result.failureMessage),
                        lastNoticeIsError = true,
                    )
                }

                result.blockedSlots.isNotEmpty() ||
                    result.unresolvedItems.isNotEmpty() ||
                    result.skippedAttachmentIds.isNotEmpty() -> {
                    val (itemScopedBlocked, legacyBlocked) = result.blockedSlots.partition { it.itemId != null }
                    val blockedItemIds = itemScopedBlocked.mapNotNull { it.itemId }.toSet()
                    val legacyBlockedPoints = legacyBlocked.mapNotNull { it.pointId }.toSet()
                    val legacyBlockedLabels = legacyBlocked.map { it.slotLabel.lowercase() }.toSet()
                    val unresolvedIds = result.unresolvedItems.map { it.itemId }.toSet()
                    val skippedIds = result.skippedAttachmentIds
                    val remainingItems = current.shedItems.filter { item ->
                        (
                            item.itemId != null &&
                                (item.itemId in unresolvedIds || item.itemId in blockedItemIds || item.itemId in skippedIds)
                            ) ||
                            (item.pointId > 0 && item.pointId in legacyBlockedPoints) ||
                            item.pointLabel.lowercase() in legacyBlockedLabels
                    }.ifEmpty { current.shedItems }
                    val remainingIds = remainingItems.mapNotNull { it.itemId }.toSet()
                    _state.value = current.copy(
                        active = true,
                        shedItems = remainingItems,
                        shedItemIds = remainingIds,
                        estimatedArcSaved = remainingItems.sumOf { it.arcScore },
                        estimatedScriptMemorySavedBytes = remainingItems.sumOf { it.scriptMemoryBytes },
                        blockedSlots = result.blockedSlots,
                        isBusy = false,
                        lastNotice = formatPartialRestoreNotice(
                            blockedSlots = result.blockedSlots,
                            unresolvedItems = result.unresolvedItems,
                            attachmentLimitMessage = result.attachmentLimitMessage,
                        ),
                        lastNoticeIsError = true,
                    )
                }

                else -> {
                    _state.value = CrowdDietSessionState(
                        active = false,
                        preset = current.preset,
                        lastNotice = UiText.StringResource(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.CROWD_DIET_NOTICE_RESTORED),
                        ),
                        lastNoticeIsError = false,
                    )
                }
            }
            result
        } finally {
            if (!completed) {
                val latest = _state.value
                if (latest.isBusy) {
                    _state.value = latest.copy(isBusy = false)
                }
            }
        }
    }

    /** Clear all in-memory Crowd Diet state cleanly on disconnect or logout. */
    fun clear() {
        _state.value = CrowdDietSessionState()
    }

    /** Dismiss any transient status notice. */
    fun clearNotice() {
        val current = _state.value
        if (current.lastNotice != null) {
            _state.value = current.copy(lastNotice = null, lastNoticeIsError = false)
        }
    }

    private fun noReversibleAttachmentsNotice(): UiText = UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.CROWD_DIET_NOTICE_NO_REVERSIBLE_ITEMS))

    private fun formatFailureNotice(
        reason: TryOnRevertFailureReason?,
        message: String?,
    ): UiText = when (reason) {
        TryOnRevertFailureReason.NOT_CONNECTED -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.CROWD_DIET_NOTICE_NOT_CONNECTED),
        )

        TryOnRevertFailureReason.COF_SYNC_FAILED -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_REVERT_COF_SYNC_FAILED),
        )

        null -> message?.takeIf { it.isNotBlank() }?.let(UiText::DynamicString)
            ?: UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_FAILED))
    }

    private fun formatPartialRestoreNotice(
        blockedSlots: List<TryOnBlockedSlot>,
        unresolvedItems: List<TryOnUnresolvedItem>,
        attachmentLimitMessage: String? = null,
    ): UiText {
        val notices = ArrayList<UiText>(3)
        if (blockedSlots.isNotEmpty()) {
            notices += formatBlockedNotice(blockedSlots, isRestore = true)
        }
        if (unresolvedItems.isNotEmpty()) {
            notices += formatUnresolvedNotice(unresolvedItems)
        }
        attachmentLimitMessage?.takeIf { it.isNotBlank() }?.let {
            notices += UiText.DynamicString(it)
        }
        return when (notices.size) {
            0 -> UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_FAILED))

            1 -> notices.single()

            else -> notices.reduce { acc, next ->
                UiText.StringResource(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_PARTIAL_REVERT_PAIR),
                    acc,
                    next,
                )
            }
        }
    }

    private fun lockedSlotsFrom(lockedCandidates: List<CrowdDietCandidate>): List<TryOnBlockedSlot> = lockedCandidates.map { cand ->
        TryOnBlockedSlot(
            slotLabel = cand.pointLabel.ifBlank { cand.name },
            reason = cand.rlvaBlockReason ?: ViewerHostStringKey.CROWD_DIET_RLVA_DETACH_RESTRICTED.fallbackText,
            pointId = cand.pointId.takeIf { it > 0 },
            itemId = cand.itemId?.takeUnless { it == Messages.NULL_UUID },
        )
    }

    private fun formatBlockedNotice(
        blockedSlots: List<TryOnBlockedSlot>,
        isRestore: Boolean,
    ): UiText {
        val slotLabels: List<UiText> = blockedSlots.map { slot ->
            val wearableType = slot.wearableType
            val pointId = slot.pointId
            when {
                wearableType != null -> UiText.StringResource(ViewerHostBridge.wearableTypeLabelRes(wearableType))
                pointId != null -> ViewerHostBridge.attachmentPointLabelUiText(pointId)
                slot.slotLabel.isNotBlank() -> UiText.DynamicString(slot.slotLabel)
                else -> UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_ATTACHMENT_POINT_GENERIC))
            }
        }.distinct()
        val joinedSlots = slotLabels.reduce { acc, item ->
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_SLOT_LIST_PAIR), acc, item)
        }
        val key = if (isRestore) {
            ViewerHostStringKey.CROWD_DIET_NOTICE_RLVA_BLOCKED_RESTORE
        } else {
            ViewerHostStringKey.CROWD_DIET_NOTICE_RLVA_BLOCKED_SHED
        }
        return UiText.StringResource(ViewerHostBridge.stringRes(key), joinedSlots)
    }

    private fun formatUnresolvedNotice(unresolvedItems: List<TryOnUnresolvedItem>): UiText {
        val itemLabels: List<UiText> = unresolvedItems
            .map { UiText.DynamicString(it.label) }
            .distinct()
        val joinedItems = itemLabels.reduce { acc, item ->
            UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_SLOT_LIST_PAIR), acc, item)
        }
        return UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.TRY_ON_NOTICE_UNRESOLVED_REVERT), joinedItems)
    }
}
