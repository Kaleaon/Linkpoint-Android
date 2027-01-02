package app.linkpoint.viewer

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AbuseReportResult
import app.linkpoint.core.model.AbuseReportTransport
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.AccountGridStorageHelper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Origin of a persisted [IncidentEvidenceDossier]. */
enum class IncidentEvidenceSource(val wireValue: String) {
    PANIC_SHIELD("panic_shield"),
    CHAT_CLIP("chat_clip"),
    RADAR_CLIP("radar_clip"),
    GRIEF_GUARD_CLIP("grief_guard_clip"),
    MANUAL("manual"),
    ;

    companion object {
        fun fromWireValue(raw: String?): IncidentEvidenceSource = entries.firstOrNull { it.wireValue == raw } ?: MANUAL
    }
}

/** Captured resident or object target candidate within an [IncidentEvidenceDossier]. */
data class IncidentEvidenceTarget(
    val id: String,
    val abuserId: UUID? = null,
    val abuserName: String? = null,
    val objectId: UUID? = null,
    val objectName: String? = null,
    val distanceMeters: Float? = null,
    val isObject: Boolean = false,
    val position: Vec3? = null,
    val sourceLabel: String? = null,
) {
    fun displayLabel(): String {
        val baseName = if (isObject) {
            objectName?.takeIf { it.isNotBlank() }
                ?: objectId?.toString()?.take(8)
                ?: "—"
        } else {
            abuserName?.takeIf { it.isNotBlank() }
                ?: abuserId?.toString()?.take(8)
                ?: "—"
        }
        return when {
            isObject -> "$baseName (Object)"
            distanceMeters != null && distanceMeters.isFinite() -> "$baseName (${distanceMeters.toInt()}m)"
            else -> baseName
        }
    }
}

/** Single chat message clipped into an [IncidentEvidenceDossier]. */
data class IncidentEvidenceChatClip(
    val id: String,
    val messageId: Long? = null,
    val senderId: UUID? = null,
    val senderName: String,
    val bodyText: String,
    val timestampMs: Long,
    val channelLabel: String? = null,
    val includedInDetails: Boolean = true,
)

/** Staged Grief Guard anomaly captured inside an [IncidentEvidenceDossier]. */
data class IncidentEvidenceGriefGuardEntry(
    val incidentId: Long,
    val targetId: UUID,
    val offenderId: UUID? = null,
    val offenderName: String? = null,
    val objectId: UUID? = null,
    val objectName: String? = null,
    val reason: String,
    val detailSummary: String,
    val timestampMs: Long,
    val regionName: String? = null,
    val position: Vec3? = null,
)

/** Recorded abuse report submission metadata on an [IncidentEvidenceDossier]. */
data class IncidentEvidenceSubmissionRecord(
    val submittedAtMs: Long,
    val transport: AbuseReportTransport,
    val screenshotUploaded: Boolean,
    val message: String,
)

/**
 * Account-scoped persistent forensic dossier for abuse reporting.
 *
 * Stored exclusively in app-private storage under `filesDir/incident_evidence_locker` (never in
 * shared Android media galleries).
 */
data class IncidentEvidenceDossier(
    val id: String,
    val source: IncidentEvidenceSource,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val regionName: String? = null,
    val regionId: UUID? = null,
    val position: Vec3? = null,
    val screenshotJ2kFileName: String? = null,
    val screenshotThumbFileName: String? = null,
    val screenshotCapturedAtMs: Long? = null,
    val targets: List<IncidentEvidenceTarget> = emptyList(),
    val selectedTargetId: String? = null,
    val chatClips: List<IncidentEvidenceChatClip> = emptyList(),
    val griefGuardIncidents: List<IncidentEvidenceGriefGuardEntry> = emptyList(),
    val categoryId: Int? = null,
    val summary: String = "",
    val details: String = "",
    val attachScreenshot: Boolean = true,
    val submission: IncidentEvidenceSubmissionRecord? = null,
) {
    val isSubmitted: Boolean
        get() = submission != null

    val hasFrozenScreenshot: Boolean
        get() = !screenshotJ2kFileName.isNullOrBlank()

    val selectedCategory: AbuseReportCategory?
        get() = categoryId?.let { AbuseReportCategory.fromId(it) }

    val selectedTarget: IncidentEvidenceTarget?
        get() = targets.firstOrNull { it.id == selectedTargetId } ?: targets.firstOrNull()
}

/** Pure formatting helpers for composing report details from clipped evidence. */
object IncidentEvidenceFormatting {
    private val utcTimeFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm", Locale.US).withZone(ZoneOffset.UTC)

    private const val CLIPPED_CHAT_MARKER = "--- Clipped Chat Evidence ---"
    private const val GRIEF_GUARD_MARKER = "--- Grief Guard Incidents ---"

    fun formatUtcHourMinute(timestampMs: Long): String = utcTimeFmt.format(Instant.ofEpochMilli(timestampMs.coerceAtLeast(0L)))

    fun formatChatClipLine(clip: IncidentEvidenceChatClip): String {
        val time = formatUtcHourMinute(clip.timestampMs)
        val sender = clip.senderName.ifBlank { "—" }
        val channelPrefix = clip.channelLabel?.takeIf { it.isNotBlank() }?.let { "[$it] " }.orEmpty()
        return "[$time UTC] $channelPrefix$sender: ${clip.bodyText.trim()}"
    }

    fun formatGriefGuardLine(entry: IncidentEvidenceGriefGuardEntry): String {
        val time = formatUtcHourMinute(entry.timestampMs)
        val target = entry.objectName?.takeIf { it.isNotBlank() }
            ?: entry.offenderName?.takeIf { it.isNotBlank() }
            ?: entry.targetId.toString().take(8)
        return "[$time UTC] $target — ${entry.reason}: ${entry.detailSummary}"
    }

    /**
     * Rebuilds the auto-generated evidence sections at the bottom of [currentDetails] while
     * preserving any resident-authored notes above [CLIPPED_CHAT_MARKER] / [GRIEF_GUARD_MARKER].
     */
    fun syncDetailsWithEvidence(
        currentDetails: String,
        chatClips: List<IncidentEvidenceChatClip>,
        griefGuardIncidents: List<IncidentEvidenceGriefGuardEntry>,
    ): String {
        val userNotes = extractUserNotes(currentDetails)
        val includedClips = chatClips.filter { it.includedInDetails }
        val sections = buildList {
            if (userNotes.isNotBlank()) {
                add(userNotes)
            }
            if (includedClips.isNotEmpty()) {
                val lines = includedClips.joinToString("\n") { formatChatClipLine(it) }
                add("$CLIPPED_CHAT_MARKER\n$lines")
            }
            if (griefGuardIncidents.isNotEmpty()) {
                val lines = griefGuardIncidents.joinToString("\n") { formatGriefGuardLine(it) }
                add("$GRIEF_GUARD_MARKER\n$lines")
            }
        }
        return sections.joinToString("\n\n").take(MAX_DETAILS_CHARS)
    }

    fun extractUserNotes(details: String): String {
        val chatIdx = details.indexOf(CLIPPED_CHAT_MARKER)
        val guardIdx = details.indexOf(GRIEF_GUARD_MARKER)
        val cutIdx = listOf(chatIdx, guardIdx).filter { it >= 0 }.minOrNull()
        return if (cutIdx != null) {
            details.substring(0, cutIdx).trimEnd()
        } else {
            details.trimEnd()
        }
    }

    private const val MAX_DETAILS_CHARS = 4096
}

/**
 * Account-scoped persistent store for [IncidentEvidenceDossier] bundles and their private
 * JPEG2000 screenshots + preview thumbnails.
 *
 * Guardrails:
 * - Strict account isolation via [AccountGridStorageHelper.resolveAccountKey].
 * - Automatic 14-day retention ([RETENTION_MS]) and 20-dossier cap ([MAX_DOSSIERS_PER_ACCOUNT]).
 * - Deleting a dossier or clearing an account removes both metadata and stored image files.
 * - Never writes to shared Android media galleries (`MediaStore` / `Pictures`).
 */
class IncidentEvidenceLockerStore(
    private val rootDir: File,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    maxDossiersPerAccount: Int = DEFAULT_MAX_DOSSIERS_PER_ACCOUNT,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val lock = Any()
    private val persistDispatcher: CoroutineDispatcher =
        runCatching { ioDispatcher.limitedParallelism(1) }.getOrDefault(ioDispatcher)
    private val persistScope = CoroutineScope(SupervisorJob() + persistDispatcher)
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile
    private var effectiveMaxDossiersPerAccount: Int = maxDossiersPerAccount.coerceAtLeast(1)

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxDossiersPerAccount: Int get() = effectiveMaxDossiersPerAccount
    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    /**
     * Updates the per-account dossier cap and global byte cap in place, immediately enforcing
     * the global byte cap across persisted account directories.
     */
    fun updateLimits(
        maxDossiersPerAccount: Int = effectiveMaxDossiersPerAccount,
        maxTotalBytes: Long = effectiveMaxTotalBytes,
    ) {
        synchronized(lock) {
            effectiveMaxDossiersPerAccount = maxDossiersPerAccount.coerceAtLeast(1)
            effectiveMaxTotalBytes = maxTotalBytes.coerceAtLeast(0L)
            val reclaimed = AccountGridStorageHelper.enforceGlobalByteCap(
                rootDir = rootDir,
                maxTotalBytes = effectiveMaxTotalBytes,
                allowProtectedEviction = true,
                includeRootLevelFiles = true,
                onBeforeDeleteAccountDir = ::invalidateAccountDirLocked,
            )
            if (reclaimed.filesRemoved > 0) {
                bumpRevisionLocked()
            }
        }
    }

    private class PendingMedia(
        val accountKey: String,
        val dossierId: String,
        val j2kBytes: ByteArray?,
        val thumbBytes: ByteArray?,
    )

    private val dossierCache = HashMap<String, List<IncidentEvidenceDossier>>()
    private val cacheGridKeyByAccount = HashMap<String, String?>()
    private val accountEpochs = HashMap<String, Long>()
    private val invalidationEpochs = HashMap<String, Long>()
    private val hydratedAccounts = HashSet<String>()
    private val hydratingAccounts = HashSet<String>()
    private val dossierFlows = HashMap<String, MutableStateFlow<List<IncidentEvidenceDossier>>>()
    private val pendingWriteJobs = HashMap<String, MutableList<Job>>()
    private val pendingHydrationJobs = HashMap<String, Job>()
    private val pendingMediaBytes = HashMap<String, PendingMedia>()
    private val emptyDossiersFlow: StateFlow<List<IncidentEvidenceDossier>> =
        MutableStateFlow<List<IncidentEvidenceDossier>>(emptyList()).asStateFlow()

    /**
     * Returns a [StateFlow] of cached dossiers for [accountScope], triggering a one-time
     * asynchronous hydration on [ioDispatcher] if the account has not yet been loaded into memory.
     * Never performs synchronous disk I/O on the calling thread.
     */
    fun observeDossiers(accountScope: String): StateFlow<List<IncidentEvidenceDossier>> {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope)
            ?: return emptyDossiersFlow
        val key = accountKey.accountKey
        return synchronized(lock) {
            val flow = dossierFlows.getOrPut(key) {
                MutableStateFlow(dossierCache[key].orEmpty())
            }
            if (key !in hydratedAccounts && key !in hydratingAccounts) {
                val _ = hydratingAccounts.add(key)
                val startEpoch = accountEpochs[key] ?: 0L
                val job = persistScope.launch {
                    val loaded = readIndexLocked(accountKey.dir)
                    synchronized(lock) {
                        val _ = hydratingAccounts.remove(key)
                        val _ = pendingHydrationJobs.remove(key)
                        if ((accountEpochs[key] ?: 0L) == startEpoch && key !in hydratedAccounts) {
                            val pruned = enforceRetentionAndCapLocked(accountKey.dir, loaded)
                            if (pruned != loaded) {
                                writeIndexLocked(accountKey.dir, pruned)
                                bumpRevisionLocked()
                            }
                            putCacheLocked(accountKey, pruned)
                        }
                    }
                }
                val _ = pendingHydrationJobs.put(key, job)
            }
            flow.asStateFlow()
        }
    }

    /** Suspends until all queued asynchronous persistence writes and hydrations have completed. */
    suspend fun awaitPendingWrites() {
        while (true) {
            val jobs = synchronized(lock) {
                buildList {
                    pendingWriteJobs.values.forEach { list ->
                        list.forEach { job ->
                            if (job.isActive) add(job)
                        }
                    }
                    pendingHydrationJobs.values.forEach { job ->
                        if (job.isActive) add(job)
                    }
                }
            }
            if (jobs.isEmpty()) break
            jobs.forEach { it.join() }
        }
    }

    /** Alias for [awaitPendingWrites] so callers can flush queued create/clip/update/delete jobs deterministically. */
    suspend fun flushPendingWrites() {
        awaitPendingWrites()
    }

    /** Loads all non-expired dossiers for [accountScope], newest first, pruning expired/excess entries. */
    fun loadDossiers(accountScope: String): List<IncidentEvidenceDossier> = synchronized(lock) {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return emptyList()
        loadOrGetCachedLocked(accountKey, bumpRevisionOnPrune = true)
    }

    /** Returns a single dossier by [dossierId] for [accountScope], or null if missing/expired. */
    fun getDossier(accountScope: String, dossierId: String): IncidentEvidenceDossier? = loadDossiers(accountScope).firstOrNull { it.id == dossierId }

    /** Creates a new dossier in memory immediately and persists index + media files asynchronously on [persistScope]. */
    fun createDossier(
        accountScope: String,
        source: IncidentEvidenceSource,
        regionName: String? = null,
        regionId: UUID? = null,
        position: Vec3? = null,
        targets: List<IncidentEvidenceTarget> = emptyList(),
        selectedTargetId: String? = targets.firstOrNull()?.id,
        chatClips: List<IncidentEvidenceChatClip> = emptyList(),
        griefGuardIncidents: List<IncidentEvidenceGriefGuardEntry> = emptyList(),
        categoryId: Int? = null,
        summary: String = "",
        details: String = "",
        j2kBytes: ByteArray? = null,
        thumbnailJpegBytes: ByteArray? = null,
        createdAtMs: Long = clockMs(),
    ): IncidentEvidenceDossier? = synchronized(lock) {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return null
        val dossierId = UUID.randomUUID().toString()
        val hasJ2k = j2kBytes != null && j2kBytes.isNotEmpty()
        val j2kCopy = if (hasJ2k) j2kBytes.copyOf() else null
        val thumbCopy = if (hasJ2k && thumbnailJpegBytes != null && thumbnailJpegBytes.isNotEmpty()) {
            thumbnailJpegBytes.copyOf()
        } else {
            null
        }
        val j2kFileName = if (j2kCopy != null) "${dossierId}$J2K_SUFFIX" else null
        val thumbFileName = if (thumbCopy != null) "${dossierId}$THUMB_SUFFIX" else null
        val capturedAt = if (j2kCopy != null) createdAtMs else null
        val normalizedDetails = IncidentEvidenceFormatting.syncDetailsWithEvidence(
            currentDetails = details,
            chatClips = chatClips,
            griefGuardIncidents = griefGuardIncidents,
        )
        val dossier = IncidentEvidenceDossier(
            id = dossierId,
            source = source,
            createdAtMs = createdAtMs,
            updatedAtMs = createdAtMs,
            regionName = regionName?.takeIf { it.isNotBlank() },
            regionId = regionId,
            position = position,
            screenshotJ2kFileName = j2kFileName,
            screenshotThumbFileName = thumbFileName,
            screenshotCapturedAtMs = capturedAt,
            targets = targets.take(MAX_TARGETS_PER_DOSSIER),
            selectedTargetId = selectedTargetId ?: targets.firstOrNull()?.id,
            chatClips = chatClips.takeLast(MAX_CHAT_CLIPS_PER_DOSSIER),
            griefGuardIncidents = griefGuardIncidents.takeLast(MAX_GRIEF_GUARD_PER_DOSSIER),
            categoryId = categoryId,
            summary = summary.take(MAX_SUMMARY_CHARS),
            details = normalizedDetails,
            attachScreenshot = true,
            submission = null,
        )
        val current = getRawOrDiskLocked(accountKey)
        val (updated, removed) = partitionRetentionAndCapLocked(listOf(dossier) + current)
        val keptNewDossier = updated.any { it.id == dossierId }
        val mediaToWrite = if (keptNewDossier && j2kCopy != null) {
            PendingMedia(
                accountKey = accountKey.accountKey,
                dossierId = dossierId,
                j2kBytes = j2kCopy,
                thumbBytes = thumbCopy,
            ).also { pending ->
                val _ = pendingMediaBytes.put(mediaCacheKey(accountKey.accountKey, dossierId), pending)
            }
        } else {
            null
        }
        removed.forEach { victim ->
            val _ = pendingMediaBytes.remove(mediaCacheKey(accountKey.accountKey, victim.id))
        }
        val targetEpoch = bumpEpochLocked(accountKey.accountKey)
        putCacheLocked(accountKey, updated)
        bumpRevisionLocked()
        enqueueAsyncPersistLocked(
            accountKey = accountKey,
            targetEpoch = targetEpoch,
            snapshot = updated,
            mediaToWrite = mediaToWrite,
            dossiersToDeleteMedia = removed,
            pruneOrphanMedia = removed.isNotEmpty(),
        )
        updated.firstOrNull { it.id == dossierId } ?: dossier
    }

    /** Attaches a pre-captured frozen J2K image and optional preview thumbnail to an existing dossier. */
    fun attachScreenshot(
        accountScope: String,
        dossierId: String,
        j2kBytes: ByteArray,
        thumbnailJpegBytes: ByteArray? = null,
        capturedAtMs: Long = clockMs(),
    ): IncidentEvidenceDossier? = synchronized(lock) {
        if (j2kBytes.isEmpty()) return null
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return null
        val current = loadOrGetCachedLocked(accountKey, bumpRevisionOnPrune = false)
        val idx = current.indexOfFirst { it.id == dossierId }
        if (idx < 0) return null
        val existing = current[idx]
        val (j2kFileName, thumbFileName, capturedAt) = writeMediaFilesLocked(
            accountDir = accountKey.dir,
            dossierId = dossierId,
            j2kBytes = j2kBytes,
            thumbnailJpegBytes = thumbnailJpegBytes,
            capturedAtMs = capturedAtMs,
        )
        val _ = pendingMediaBytes.remove(mediaCacheKey(accountKey.accountKey, dossierId))
        val updatedDossier = existing.copy(
            screenshotJ2kFileName = j2kFileName ?: existing.screenshotJ2kFileName,
            screenshotThumbFileName = thumbFileName ?: existing.screenshotThumbFileName,
            screenshotCapturedAtMs = capturedAt ?: existing.screenshotCapturedAtMs,
            updatedAtMs = clockMs(),
        )
        val next = current.toMutableList().apply { this[idx] = updatedDossier }.toList()
        val _ = bumpEpochLocked(accountKey.accountKey)
        putCacheLocked(accountKey, next)
        writeIndexLocked(accountKey.dir, next)
        bumpRevisionLocked()
        updatedDossier
    }

    /**
     * Appends a clipped chat message to [targetDossierId] (or the newest unsubmitted dossier, or a
     * new dossier if none exists). Deduplicates by messageId or (senderName + bodyText + timestampMs).
     */
    fun clipChatMessage(
        accountScope: String,
        clip: IncidentEvidenceChatClip,
        senderTarget: IncidentEvidenceTarget? = null,
        regionName: String? = null,
        regionId: UUID? = null,
        position: Vec3? = null,
        targetDossierId: String? = null,
    ): IncidentEvidenceDossier? = synchronized(lock) {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return null
        val now = clockMs()
        val (current, removed) = loadOrGetCachedForMutationLocked(accountKey)
        val active = resolveClipDestinationLocked(current, targetDossierId)
        if (active == null) {
            val targets = listOfNotNull(senderTarget)
            return createDossier(
                accountScope = accountScope,
                source = IncidentEvidenceSource.CHAT_CLIP,
                regionName = regionName,
                regionId = regionId,
                position = position,
                targets = targets,
                selectedTargetId = targets.firstOrNull()?.id,
                chatClips = listOf(clip),
                createdAtMs = now,
            )
        }
        val alreadyPresent = active.chatClips.any { existing ->
            (clip.messageId != null && existing.messageId == clip.messageId) ||
                (
                    existing.senderName == clip.senderName &&
                        existing.bodyText == clip.bodyText &&
                        existing.timestampMs == clip.timestampMs
                    )
        }
        val nextClips = if (alreadyPresent) {
            active.chatClips
        } else {
            (active.chatClips + clip).takeLast(MAX_CHAT_CLIPS_PER_DOSSIER)
        }
        val nextTargets = mergeTarget(active.targets, senderTarget)
        val nextSelectedTargetId = active.selectedTargetId ?: senderTarget?.id ?: nextTargets.firstOrNull()?.id
        val nextDetails = IncidentEvidenceFormatting.syncDetailsWithEvidence(
            currentDetails = active.details,
            chatClips = nextClips,
            griefGuardIncidents = active.griefGuardIncidents,
        )
        val updatedDossier = active.copy(
            targets = nextTargets,
            selectedTargetId = nextSelectedTargetId,
            chatClips = nextClips,
            details = nextDetails,
            regionName = active.regionName ?: regionName?.takeIf { it.isNotBlank() },
            regionId = active.regionId ?: regionId,
            position = active.position ?: position,
            updatedAtMs = now,
        )
        val next = replaceAndSortLocked(current, updatedDossier)
        val targetEpoch = bumpEpochLocked(accountKey.accountKey)
        putCacheLocked(accountKey, next)
        bumpRevisionLocked()
        enqueueAsyncPersistLocked(
            accountKey = accountKey,
            targetEpoch = targetEpoch,
            snapshot = next,
            dossiersToDeleteMedia = removed,
            pruneOrphanMedia = removed.isNotEmpty(),
        )
        updatedDossier
    }

    /**
     * Appends a radar/object target to [targetDossierId] (or the newest unsubmitted dossier, or a
     * new dossier if none exists) and selects it as the active target.
     */
    fun clipTarget(
        accountScope: String,
        target: IncidentEvidenceTarget,
        additionalTargets: List<IncidentEvidenceTarget> = emptyList(),
        regionName: String? = null,
        regionId: UUID? = null,
        position: Vec3? = null,
        source: IncidentEvidenceSource = IncidentEvidenceSource.RADAR_CLIP,
        targetDossierId: String? = null,
    ): IncidentEvidenceDossier? = synchronized(lock) {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return null
        val now = clockMs()
        val (current, removed) = loadOrGetCachedForMutationLocked(accountKey)
        val active = resolveClipDestinationLocked(current, targetDossierId)
        if (active == null) {
            var merged = listOf(target)
            additionalTargets.forEach { merged = mergeTarget(merged, it) }
            return createDossier(
                accountScope = accountScope,
                source = source,
                regionName = regionName,
                regionId = regionId,
                position = position ?: target.position,
                targets = merged,
                selectedTargetId = target.id,
                createdAtMs = now,
            )
        }
        var nextTargets = mergeTarget(active.targets, target)
        additionalTargets.forEach { nextTargets = mergeTarget(nextTargets, it) }
        val resolvedSelectedId = nextTargets.firstOrNull { sameTargetIdentity(it, target) }?.id ?: target.id
        val updatedDossier = active.copy(
            targets = nextTargets,
            selectedTargetId = resolvedSelectedId,
            regionName = active.regionName ?: regionName?.takeIf { it.isNotBlank() },
            regionId = active.regionId ?: regionId,
            position = active.position ?: position ?: target.position,
            updatedAtMs = now,
        )
        val next = replaceAndSortLocked(current, updatedDossier)
        val targetEpoch = bumpEpochLocked(accountKey.accountKey)
        putCacheLocked(accountKey, next)
        bumpRevisionLocked()
        enqueueAsyncPersistLocked(
            accountKey = accountKey,
            targetEpoch = targetEpoch,
            snapshot = next,
            dossiersToDeleteMedia = removed,
            pruneOrphanMedia = removed.isNotEmpty(),
        )
        updatedDossier
    }

    /** Appends a staged Grief Guard incident + its target to an active or new dossier. */
    fun clipGriefGuardIncident(
        accountScope: String,
        entry: IncidentEvidenceGriefGuardEntry,
        target: IncidentEvidenceTarget,
        regionId: UUID? = null,
        targetDossierId: String? = null,
    ): IncidentEvidenceDossier? = synchronized(lock) {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return null
        val now = clockMs()
        val (current, removed) = loadOrGetCachedForMutationLocked(accountKey)
        val active = resolveClipDestinationLocked(current, targetDossierId)
        if (active == null) {
            return createDossier(
                accountScope = accountScope,
                source = IncidentEvidenceSource.GRIEF_GUARD_CLIP,
                regionName = entry.regionName,
                regionId = regionId,
                position = entry.position,
                targets = listOf(target),
                selectedTargetId = target.id,
                griefGuardIncidents = listOf(entry),
                createdAtMs = now,
            )
        }
        val nextIncidents = if (active.griefGuardIncidents.any { it.incidentId == entry.incidentId }) {
            active.griefGuardIncidents
        } else {
            (active.griefGuardIncidents + entry).takeLast(MAX_GRIEF_GUARD_PER_DOSSIER)
        }
        val nextTargets = mergeTarget(active.targets, target)
        val resolvedSelectedId = nextTargets.firstOrNull { sameTargetIdentity(it, target) }?.id ?: active.selectedTargetId
        val nextDetails = IncidentEvidenceFormatting.syncDetailsWithEvidence(
            currentDetails = active.details,
            chatClips = active.chatClips,
            griefGuardIncidents = nextIncidents,
        )
        val updatedDossier = active.copy(
            targets = nextTargets,
            selectedTargetId = resolvedSelectedId,
            griefGuardIncidents = nextIncidents,
            details = nextDetails,
            regionName = active.regionName ?: entry.regionName?.takeIf { it.isNotBlank() && it != "—" },
            regionId = active.regionId ?: regionId,
            position = active.position ?: entry.position,
            updatedAtMs = now,
        )
        val next = replaceAndSortLocked(current, updatedDossier)
        val targetEpoch = bumpEpochLocked(accountKey.accountKey)
        putCacheLocked(accountKey, next)
        bumpRevisionLocked()
        enqueueAsyncPersistLocked(
            accountKey = accountKey,
            targetEpoch = targetEpoch,
            snapshot = next,
            dossiersToDeleteMedia = removed,
            pruneOrphanMedia = removed.isNotEmpty(),
        )
        updatedDossier
    }

    /**
     * Auto-persists edits to category, summary, details, selected target, chat clip toggles, or
     * screenshot flag. Updates the in-memory cache immediately and flushes to disk asynchronously
     * on the serialized IO dispatcher.
     */
    fun updateDraft(
        accountScope: String,
        dossierId: String,
        transform: (IncidentEvidenceDossier) -> IncidentEvidenceDossier,
    ): IncidentEvidenceDossier? = synchronized(lock) {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return null
        val (current, removed) = loadOrGetCachedForMutationLocked(accountKey)
        val existing = current.firstOrNull { it.id == dossierId } ?: return null
        val transformed = transform(existing).copy(
            id = existing.id,
            createdAtMs = existing.createdAtMs,
            updatedAtMs = clockMs(),
        )
        val bounded = transformed.copy(
            summary = transformed.summary.take(MAX_SUMMARY_CHARS),
            details = transformed.details.take(MAX_DETAILS_CHARS),
        )
        val next = replaceAndSortLocked(current, bounded)
        val targetEpoch = bumpEpochLocked(accountKey.accountKey)
        putCacheLocked(accountKey, next)
        bumpRevisionLocked()
        enqueueAsyncPersistLocked(
            accountKey = accountKey,
            targetEpoch = targetEpoch,
            snapshot = next,
            dossiersToDeleteMedia = removed,
            pruneOrphanMedia = removed.isNotEmpty(),
        )
        bounded
    }

    /** Records explicit submission result and timestamp on [dossierId]. */
    fun markSubmitted(
        accountScope: String,
        dossierId: String,
        result: AbuseReportResult,
        submittedAtMs: Long = clockMs(),
    ): IncidentEvidenceDossier? = updateDraft(accountScope, dossierId) { dossier ->
        dossier.copy(
            submission = IncidentEvidenceSubmissionRecord(
                submittedAtMs = submittedAtMs,
                transport = result.transport,
                screenshotUploaded = result.screenshotUploaded,
                message = result.message,
            ),
        )
    }

    /** Deletes a single dossier in memory immediately and removes its private files + index update on [persistScope]. */
    fun deleteDossier(accountScope: String, dossierId: String): Boolean = synchronized(lock) {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return false
        val current = getRawOrDiskLocked(accountKey)
        val victim = current.firstOrNull { it.id == dossierId } ?: return false
        val _ = pendingMediaBytes.remove(mediaCacheKey(accountKey.accountKey, victim.id))
        val remaining = current.filterNot { it.id == dossierId }
        val targetEpoch = bumpEpochLocked(accountKey.accountKey)
        putCacheLocked(accountKey, remaining)
        bumpRevisionLocked()
        enqueueAsyncPersistLocked(
            accountKey = accountKey,
            targetEpoch = targetEpoch,
            snapshot = remaining,
            dossiersToDeleteMedia = listOf(victim),
        )
        true
    }

    /** Reads the pre-captured JPEG2000 screenshot bytes for [dossierId], or null if unavailable. */
    fun readScreenshotJ2kBytes(accountScope: String, dossierId: String): ByteArray? {
        val file = synchronized(lock) {
            val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return null
            pendingMediaBytes[mediaCacheKey(accountKey.accountKey, dossierId)]?.j2kBytes
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it.copyOf() }
            val dossier = getRawOrDiskLocked(accountKey).firstOrNull { it.id == dossierId } ?: return null
            val fileName = dossier.screenshotJ2kFileName ?: return null
            safeChildFile(accountKey.dir, fileName)
        } ?: return null
        if (!file.isFile) return null
        return runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Reads the pre-captured JPEG thumbnail bytes for [dossierId], or null if unavailable. */
    fun readScreenshotThumbBytes(accountScope: String, dossierId: String): ByteArray? {
        val file = synchronized(lock) {
            val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return null
            pendingMediaBytes[mediaCacheKey(accountKey.accountKey, dossierId)]?.thumbBytes
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it.copyOf() }
            val dossier = getRawOrDiskLocked(accountKey).firstOrNull { it.id == dossierId } ?: return null
            val fileName = dossier.screenshotThumbFileName ?: return null
            safeChildFile(accountKey.dir, fileName)
        } ?: return null
        if (!file.isFile) return null
        return runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Removes all evidence metadata and stored image files for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean = synchronized(lock) {
        val accountKey = AccountGridStorageHelper.resolveAccountKey(rootDir, accountScope) ?: return false
        val key = accountKey.accountKey
        val hadCached = !dossierCache[key].isNullOrEmpty()
        invalidateAccountCacheLocked(key)
        val cleared = AccountGridStorageHelper.clearAccountDir(
            rootDir = rootDir,
            accountDir = accountKey.dir,
            pruneEmptyParents = true,
        )
        if (cleared || hadCached) {
            bumpRevisionLocked()
        }
        cleared || hadCached
    }

    /** Removes all evidence metadata and image files belonging to [gridCacheKey]. */
    fun clearGrid(gridCacheKey: String): Boolean = synchronized(lock) {
        if (gridCacheKey.isBlank()) return false
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val matchingKeys = buildSet {
            cacheGridKeyByAccount.forEach { (accountKey, gridKey) ->
                if (gridKey == safeGrid || accountKey.startsWith("$safeGrid/")) {
                    val _ = add(accountKey)
                }
            }
            dossierFlows.keys.forEach { accountKey ->
                if (accountKey.startsWith("$safeGrid/")) {
                    val _ = add(accountKey)
                }
            }
        }
        var hadCached = false
        matchingKeys.forEach { key ->
            if (!dossierCache[key].isNullOrEmpty()) {
                hadCached = true
            }
            invalidateAccountCacheLocked(key)
        }
        val cleared = AccountGridStorageHelper.clearCanonicalGridDir(
            rootDir = rootDir,
            gridCacheKey = gridCacheKey,
            rejectBlank = true,
        )
        if (cleared || hadCached) {
            bumpRevisionLocked()
        }
        cleared || hadCached
    }

    /** Per-grid bytes across canonical `<rootDir>/<gridCacheKey>/<accountHash>/` directories. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perCanonicalGridBytesOnDisk(rootDir = rootDir)
    }

    /** Total bytes occupied by non-canonical fallback directories and stray files under [rootDir]. */
    fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        AccountGridStorageHelper.sharedLegacyBytesOnDisk(rootDir)
    }

    /** Total bytes occupied by all persisted dossiers and media files across canonical and fallback locations. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        perGridBytesOnDisk().values.sum() + sharedLegacyBytesOnDisk()
    }

    /** Reclaims at least [bytesToFree] bytes, prioritizing inactive account scopes. */
    fun reclaimBytes(
        bytesToFree: Long,
        activeAccountScope: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            val protectedDir = activeAccountScope
                ?.takeIf { it.isNotBlank() }
                ?.let { AccountGridStorageHelper.resolveAccountKey(rootDir, it)?.dir }
            val result = AccountGridStorageHelper.reclaimAccountDirsPrioritizingInactive(
                rootDir = rootDir,
                bytesToFree = bytesToFree,
                protectedDir = protectedDir,
                allowProtectedFallback = true,
                includeRootLevelFiles = true,
                onBeforeDeleteAccountDir = ::invalidateAccountDirLocked,
            )
            if (result.filesRemoved > 0 || result.bytesFreed > 0L) {
                bumpRevisionLocked()
            }
            result
        }
    }

    private fun invalidateAccountDirLocked(stats: AccountGridStorageHelper.AccountDirStats) {
        val dir = stats.dir
        val key = if (dir.parentFile == rootDir) {
            dir.name
        } else {
            val gridName = dir.parentFile?.name
            if (gridName != null) "$gridName/${dir.name}" else dir.name
        }
        invalidateAccountCacheLocked(key)
    }

    private fun loadOrGetCachedLocked(
        accountKey: AccountGridStorageHelper.AccountKey,
        bumpRevisionOnPrune: Boolean,
    ): List<IncidentEvidenceDossier> {
        val key = accountKey.accountKey
        val cached = dossierCache[key]
        if (cached != null) {
            val cutoffMs = clockMs() - RETENTION_MS
            val needsPrune = cached.size > effectiveMaxDossiersPerAccount || cached.any { it.updatedAtMs < cutoffMs }
            if (!needsPrune) {
                return cached
            }
            val pruned = enforceRetentionAndCapLocked(accountKey.dir, cached)
            val _ = bumpEpochLocked(key)
            putCacheLocked(accountKey, pruned)
            writeIndexLocked(accountKey.dir, pruned)
            if (bumpRevisionOnPrune) {
                bumpRevisionLocked()
            }
            return pruned
        }
        val loaded = readIndexLocked(accountKey.dir)
        val pruned = enforceRetentionAndCapLocked(accountKey.dir, loaded)
        putCacheLocked(accountKey, pruned)
        if (pruned != loaded) {
            val _ = bumpEpochLocked(key)
            writeIndexLocked(accountKey.dir, pruned)
            if (bumpRevisionOnPrune) {
                bumpRevisionLocked()
            }
        }
        return pruned
    }

    private fun loadOrGetCachedForMutationLocked(
        accountKey: AccountGridStorageHelper.AccountKey,
    ): Pair<List<IncidentEvidenceDossier>, List<IncidentEvidenceDossier>> {
        val raw = getRawOrDiskLocked(accountKey)
        val (kept, removed) = partitionRetentionAndCapLocked(raw)
        removed.forEach { victim ->
            val _ = pendingMediaBytes.remove(mediaCacheKey(accountKey.accountKey, victim.id))
        }
        return kept to removed
    }

    private fun getRawOrDiskLocked(
        accountKey: AccountGridStorageHelper.AccountKey,
    ): List<IncidentEvidenceDossier> {
        val key = accountKey.accountKey
        dossierCache[key]?.let { return it }
        val loaded = readIndexLocked(accountKey.dir)
        putCacheLocked(accountKey, loaded)
        return loaded
    }

    private fun putCacheLocked(
        accountKey: AccountGridStorageHelper.AccountKey,
        dossiers: List<IncidentEvidenceDossier>,
    ) {
        val key = accountKey.accountKey
        val snapshot = dossiers.toList()
        val _ = dossierCache.put(key, snapshot)
        val _ = cacheGridKeyByAccount.put(key, accountKey.gridKey)
        val _ = hydratedAccounts.add(key)
        dossierFlows[key]?.value = snapshot
    }

    private fun invalidateAccountCacheLocked(key: String) {
        val _ = bumpEpochLocked(key)
        val nextInv = (invalidationEpochs[key] ?: 0L) + 1L
        val _ = invalidationEpochs.put(key, nextInv)
        pendingWriteJobs.remove(key)?.forEach { it.cancel() }
        pendingHydrationJobs.remove(key)?.cancel()
        val mediaIter = pendingMediaBytes.entries.iterator()
        while (mediaIter.hasNext()) {
            if (mediaIter.next().value.accountKey == key) {
                mediaIter.remove()
            }
        }
        val _ = hydratingAccounts.remove(key)
        val _ = hydratedAccounts.remove(key)
        val _ = dossierCache.remove(key)
        val _ = cacheGridKeyByAccount.remove(key)
        dossierFlows[key]?.value = emptyList()
    }

    private fun mediaCacheKey(accountKey: String, dossierId: String): String = "$accountKey/$dossierId"

    private fun clearPendingMediaLocked(media: PendingMedia) {
        val cacheKey = mediaCacheKey(media.accountKey, media.dossierId)
        if (pendingMediaBytes[cacheKey] === media) {
            val _ = pendingMediaBytes.remove(cacheKey)
        }
    }

    private fun bumpEpochLocked(key: String): Long {
        val next = (accountEpochs[key] ?: 0L) + 1L
        val _ = accountEpochs.put(key, next)
        return next
    }

    private fun enqueueAsyncPersistLocked(
        accountKey: AccountGridStorageHelper.AccountKey,
        targetEpoch: Long,
        snapshot: List<IncidentEvidenceDossier>,
        mediaToWrite: PendingMedia? = null,
        dossiersToDeleteMedia: List<IncidentEvidenceDossier> = emptyList(),
        pruneOrphanMedia: Boolean = false,
    ) {
        val key = accountKey.accountKey
        val startInvalidationEpoch = invalidationEpochs[key] ?: 0L
        val job = persistScope.launch(start = CoroutineStart.LAZY) {
            synchronized(lock) {
                if ((invalidationEpochs[key] ?: 0L) != startInvalidationEpoch) {
                    if (mediaToWrite != null) {
                        clearPendingMediaLocked(mediaToWrite)
                    }
                    return@synchronized
                }
                if (mediaToWrite != null) {
                    val stillCached = dossierCache[key]?.any { it.id == mediaToWrite.dossierId } == true
                    if (stillCached) {
                        val _ = writeMediaFilesLocked(
                            accountDir = accountKey.dir,
                            dossierId = mediaToWrite.dossierId,
                            j2kBytes = mediaToWrite.j2kBytes,
                            thumbnailJpegBytes = mediaToWrite.thumbBytes,
                            capturedAtMs = 0L,
                        )
                    }
                    clearPendingMediaLocked(mediaToWrite)
                }
                if (dossiersToDeleteMedia.isNotEmpty()) {
                    val cachedIds = dossierCache[key]?.mapTo(HashSet()) { it.id }.orEmpty()
                    for (victim in dossiersToDeleteMedia) {
                        if (victim.id !in cachedIds) {
                            deleteDossierFilesLocked(accountKey.dir, victim)
                        }
                    }
                }
                if (pruneOrphanMedia) {
                    val activeDossiers = dossierCache[key] ?: snapshot
                    pruneOrphanMediaFilesLocked(accountKey.dir, activeDossiers)
                }
                if (accountEpochs[key] == targetEpoch) {
                    writeIndexLocked(accountKey.dir, snapshot)
                }
            }
        }
        val _ = pendingWriteJobs.getOrPut(key) { mutableListOf() }.add(job)
        val _ = job.invokeOnCompletion {
            synchronized(lock) {
                val list = pendingWriteJobs[key]
                if (list != null) {
                    val _ = list.remove(job)
                    if (list.isEmpty()) {
                        val _ = pendingWriteJobs.remove(key)
                    }
                }
            }
        }
        val _ = job.start()
    }

    private fun bumpRevisionLocked() {
        _revision.value += 1L
    }

    private fun resolveClipDestinationLocked(
        dossiers: List<IncidentEvidenceDossier>,
        targetDossierId: String?,
    ): IncidentEvidenceDossier? {
        if (!targetDossierId.isNullOrBlank()) {
            dossiers.firstOrNull { it.id == targetDossierId && !it.isSubmitted }?.let { return it }
        }
        return dossiers.firstOrNull { !it.isSubmitted }
    }

    private fun replaceAndSortLocked(
        dossiers: List<IncidentEvidenceDossier>,
        updated: IncidentEvidenceDossier,
    ): List<IncidentEvidenceDossier> = (dossiers.filterNot { it.id == updated.id } + updated)
        .sortedByDescending { it.updatedAtMs }

    private fun mergeTarget(
        existing: List<IncidentEvidenceTarget>,
        candidate: IncidentEvidenceTarget?,
    ): List<IncidentEvidenceTarget> {
        if (candidate == null) return existing
        val idx = existing.indexOfFirst { sameTargetIdentity(it, candidate) }
        if (idx >= 0) {
            val prev = existing[idx]
            val merged = prev.copy(
                abuserId = prev.abuserId ?: candidate.abuserId,
                abuserName = prev.abuserName?.takeIf { it.isNotBlank() } ?: candidate.abuserName,
                objectId = prev.objectId ?: candidate.objectId,
                objectName = prev.objectName?.takeIf { it.isNotBlank() } ?: candidate.objectName,
                distanceMeters = candidate.distanceMeters ?: prev.distanceMeters,
                position = candidate.position ?: prev.position,
                sourceLabel = prev.sourceLabel ?: candidate.sourceLabel,
            )
            return existing.toMutableList().apply { this[idx] = merged }
        }
        return (existing + candidate).take(MAX_TARGETS_PER_DOSSIER)
    }

    private fun sameTargetIdentity(a: IncidentEvidenceTarget, b: IncidentEvidenceTarget): Boolean {
        if (a.id == b.id) return true
        if (a.isObject != b.isObject) return false
        return if (a.isObject) {
            a.objectId != null && a.objectId == b.objectId
        } else {
            a.abuserId != null && a.abuserId == b.abuserId
        }
    }

    private fun writeMediaFilesLocked(
        accountDir: File,
        dossierId: String,
        j2kBytes: ByteArray?,
        thumbnailJpegBytes: ByteArray?,
        capturedAtMs: Long,
    ): Triple<String?, String?, Long?> {
        if (j2kBytes == null || j2kBytes.isEmpty()) {
            return Triple(null, null, null)
        }
        val _ = accountDir.mkdirs()
        val j2kName = "${dossierId}$J2K_SUFFIX"
        val j2kFile = File(accountDir, j2kName)
        val wroteJ2k = AccountGridStorageHelper.writeAtomically(
            target = j2kFile,
            bytes = j2kBytes,
            fallbackToDirectWrite = true,
        )
        if (!wroteJ2k) {
            return Triple(null, null, null)
        }
        var thumbName: String? = null
        if (thumbnailJpegBytes != null && thumbnailJpegBytes.isNotEmpty()) {
            val candidateName = "${dossierId}$THUMB_SUFFIX"
            val thumbFile = File(accountDir, candidateName)
            if (AccountGridStorageHelper.writeAtomically(thumbFile, thumbnailJpegBytes, fallbackToDirectWrite = true)) {
                thumbName = candidateName
            }
        }
        return Triple(j2kName, thumbName, capturedAtMs)
    }

    private fun partitionRetentionAndCapLocked(
        dossiers: List<IncidentEvidenceDossier>,
    ): Pair<List<IncidentEvidenceDossier>, List<IncidentEvidenceDossier>> {
        val cutoffMs = clockMs() - RETENTION_MS
        val sorted = dossiers.sortedByDescending { it.updatedAtMs }
        val kept = mutableListOf<IncidentEvidenceDossier>()
        val removed = mutableListOf<IncidentEvidenceDossier>()
        for (dossier in sorted) {
            if (dossier.updatedAtMs < cutoffMs || kept.size >= effectiveMaxDossiersPerAccount) {
                removed += dossier
            } else {
                kept += dossier
            }
        }
        return kept to removed
    }

    private fun enforceRetentionAndCapLocked(
        accountDir: File,
        dossiers: List<IncidentEvidenceDossier>,
    ): List<IncidentEvidenceDossier> {
        val (kept, removed) = partitionRetentionAndCapLocked(dossiers)
        for (victim in removed) {
            deleteDossierFilesLocked(accountDir, victim)
        }
        pruneOrphanMediaFilesLocked(accountDir, kept)
        return kept
    }

    private fun deleteDossierFilesLocked(accountDir: File, dossier: IncidentEvidenceDossier) {
        dossier.screenshotJ2kFileName?.let { name ->
            safeChildFile(accountDir, name)?.let { f ->
                val _ = runCatching { f.delete() }
            }
        }
        dossier.screenshotThumbFileName?.let { name ->
            safeChildFile(accountDir, name)?.let { f ->
                val _ = runCatching { f.delete() }
            }
        }
    }

    private fun pruneOrphanMediaFilesLocked(accountDir: File, kept: List<IncidentEvidenceDossier>) {
        if (!accountDir.isDirectory) return
        val referenced = buildSet {
            add(INDEX_FILE_NAME)
            kept.forEach { d ->
                d.screenshotJ2kFileName?.let(::add)
                d.screenshotThumbFileName?.let(::add)
            }
        }
        accountDir.listFiles().orEmpty().forEach { file ->
            if (file.isFile && file.name !in referenced && (file.name.endsWith(J2K_SUFFIX) || file.name.endsWith(THUMB_SUFFIX))) {
                val _ = runCatching { file.delete() }
            }
        }
    }

    private fun safeChildFile(accountDir: File, fileName: String): File? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) {
            return null
        }
        val child = File(accountDir, fileName)
        return if (child.parentFile == accountDir) child else null
    }

    private fun readIndexLocked(accountDir: File): List<IncidentEvidenceDossier> {
        val indexFile = File(accountDir, INDEX_FILE_NAME)
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(indexFile.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("dossiers") ?: return@runCatching emptyList()
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    parseDossier(obj)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeIndexLocked(accountDir: File, dossiers: List<IncidentEvidenceDossier>) {
        if (dossiers.isEmpty()) {
            val _ = AccountGridStorageHelper.clearAccountDir(rootDir, accountDir, pruneEmptyParents = true)
            return
        }
        val _ = accountDir.mkdirs()
        val root = JSONObject().apply {
            put("version", SCHEMA_VERSION)
            val arr = JSONArray()
            dossiers.forEach { arr.put(serializeDossier(it)) }
            put("dossiers", arr)
        }
        val bytes = root.toString().toByteArray(Charsets.UTF_8)
        val wrote = AccountGridStorageHelper.writeAtomically(
            target = File(accountDir, INDEX_FILE_NAME),
            bytes = bytes,
            fallbackToDirectWrite = true,
        )
        if (wrote) {
            val _ = AccountGridStorageHelper.enforceGlobalByteCap(
                rootDir = rootDir,
                maxTotalBytes = effectiveMaxTotalBytes,
                protectedDir = accountDir,
                allowProtectedEviction = false,
                includeRootLevelFiles = true,
                onBeforeDeleteAccountDir = ::invalidateAccountDirLocked,
            )
        }
    }

    private fun serializeDossier(d: IncidentEvidenceDossier): JSONObject = JSONObject().apply {
        put("id", d.id)
        put("source", d.source.wireValue)
        put("createdAtMs", d.createdAtMs)
        put("updatedAtMs", d.updatedAtMs)
        d.regionName?.let { put("regionName", it) }
        d.regionId?.let { put("regionId", it.toString()) }
        d.position?.let { pos ->
            put(
                "position",
                JSONObject().apply {
                    put("x", pos.x.toDouble())
                    put("y", pos.y.toDouble())
                    put("z", pos.z.toDouble())
                },
            )
        }
        d.screenshotJ2kFileName?.let { put("screenshotJ2kFileName", it) }
        d.screenshotThumbFileName?.let { put("screenshotThumbFileName", it) }
        d.screenshotCapturedAtMs?.let { put("screenshotCapturedAtMs", it) }
        put(
            "targets",
            JSONArray().apply {
                d.targets.forEach { t ->
                    put(
                        JSONObject().apply {
                            put("id", t.id)
                            t.abuserId?.let { put("abuserId", it.toString()) }
                            t.abuserName?.let { put("abuserName", it) }
                            t.objectId?.let { put("objectId", it.toString()) }
                            t.objectName?.let { put("objectName", it) }
                            t.distanceMeters?.let { put("distanceMeters", it.toDouble()) }
                            put("isObject", t.isObject)
                            t.position?.let { pos ->
                                put(
                                    "position",
                                    JSONObject().apply {
                                        put("x", pos.x.toDouble())
                                        put("y", pos.y.toDouble())
                                        put("z", pos.z.toDouble())
                                    },
                                )
                            }
                            t.sourceLabel?.let { put("sourceLabel", it) }
                        },
                    )
                }
            },
        )
        d.selectedTargetId?.let { put("selectedTargetId", it) }
        put(
            "chatClips",
            JSONArray().apply {
                d.chatClips.forEach { c ->
                    put(
                        JSONObject().apply {
                            put("id", c.id)
                            c.messageId?.let { put("messageId", it) }
                            c.senderId?.let { put("senderId", it.toString()) }
                            put("senderName", c.senderName)
                            put("bodyText", c.bodyText)
                            put("timestampMs", c.timestampMs)
                            c.channelLabel?.let { put("channelLabel", it) }
                            put("includedInDetails", c.includedInDetails)
                        },
                    )
                }
            },
        )
        put(
            "griefGuardIncidents",
            JSONArray().apply {
                d.griefGuardIncidents.forEach { g ->
                    put(
                        JSONObject().apply {
                            put("incidentId", g.incidentId)
                            put("targetId", g.targetId.toString())
                            g.offenderId?.let { put("offenderId", it.toString()) }
                            g.offenderName?.let { put("offenderName", it) }
                            g.objectId?.let { put("objectId", it.toString()) }
                            g.objectName?.let { put("objectName", it) }
                            put("reason", g.reason)
                            put("detailSummary", g.detailSummary)
                            put("timestampMs", g.timestampMs)
                            g.regionName?.let { put("regionName", it) }
                            g.position?.let { pos ->
                                put(
                                    "position",
                                    JSONObject().apply {
                                        put("x", pos.x.toDouble())
                                        put("y", pos.y.toDouble())
                                        put("z", pos.z.toDouble())
                                    },
                                )
                            }
                        },
                    )
                }
            },
        )
        d.categoryId?.let { put("categoryId", it) }
        put("summary", d.summary)
        put("details", d.details)
        put("attachScreenshot", d.attachScreenshot)
        d.submission?.let { sub ->
            put(
                "submission",
                JSONObject().apply {
                    put("submittedAtMs", sub.submittedAtMs)
                    put("transport", sub.transport.name)
                    put("screenshotUploaded", sub.screenshotUploaded)
                    put("message", sub.message)
                },
            )
        }
    }

    private fun parseDossier(obj: JSONObject): IncidentEvidenceDossier? {
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        val createdAtMs = obj.optLong("createdAtMs", 0L)
        val updatedAtMs = obj.optLong("updatedAtMs", createdAtMs)
        val targetsArr = obj.optJSONArray("targets")
        val targets = if (targetsArr != null) {
            buildList(targetsArr.length()) {
                for (i in 0 until targetsArr.length()) {
                    val tObj = targetsArr.optJSONObject(i) ?: continue
                    val tid = tObj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    add(
                        IncidentEvidenceTarget(
                            id = tid,
                            abuserId = parseUuidOrNull(tObj.optString("abuserId")),
                            abuserName = tObj.optString("abuserName").takeIf { it.isNotBlank() },
                            objectId = parseUuidOrNull(tObj.optString("objectId")),
                            objectName = tObj.optString("objectName").takeIf { it.isNotBlank() },
                            distanceMeters = if (tObj.has("distanceMeters")) tObj.optDouble("distanceMeters").toFloat() else null,
                            isObject = tObj.optBoolean("isObject", false),
                            position = parseVec3(tObj.optJSONObject("position")),
                            sourceLabel = tObj.optString("sourceLabel").takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        } else {
            emptyList()
        }
        val clipsArr = obj.optJSONArray("chatClips")
        val chatClips = if (clipsArr != null) {
            buildList(clipsArr.length()) {
                for (i in 0 until clipsArr.length()) {
                    val cObj = clipsArr.optJSONObject(i) ?: continue
                    val cid = cObj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    add(
                        IncidentEvidenceChatClip(
                            id = cid,
                            messageId = if (cObj.has("messageId")) cObj.optLong("messageId") else null,
                            senderId = parseUuidOrNull(cObj.optString("senderId")),
                            senderName = cObj.optString("senderName"),
                            bodyText = cObj.optString("bodyText"),
                            timestampMs = cObj.optLong("timestampMs", 0L),
                            channelLabel = cObj.optString("channelLabel").takeIf { it.isNotBlank() },
                            includedInDetails = cObj.optBoolean("includedInDetails", true),
                        ),
                    )
                }
            }
        } else {
            emptyList()
        }
        val guardArr = obj.optJSONArray("griefGuardIncidents")
        val griefGuardIncidents = if (guardArr != null) {
            buildList(guardArr.length()) {
                for (i in 0 until guardArr.length()) {
                    val gObj = guardArr.optJSONObject(i) ?: continue
                    val targetId = parseUuidOrNull(gObj.optString("targetId")) ?: continue
                    add(
                        IncidentEvidenceGriefGuardEntry(
                            incidentId = gObj.optLong("incidentId", 0L),
                            targetId = targetId,
                            offenderId = parseUuidOrNull(gObj.optString("offenderId")),
                            offenderName = gObj.optString("offenderName").takeIf { it.isNotBlank() },
                            objectId = parseUuidOrNull(gObj.optString("objectId")),
                            objectName = gObj.optString("objectName").takeIf { it.isNotBlank() },
                            reason = gObj.optString("reason"),
                            detailSummary = gObj.optString("detailSummary"),
                            timestampMs = gObj.optLong("timestampMs", 0L),
                            regionName = gObj.optString("regionName").takeIf { it.isNotBlank() },
                            position = parseVec3(gObj.optJSONObject("position")),
                        ),
                    )
                }
            }
        } else {
            emptyList()
        }
        val subObj = obj.optJSONObject("submission")
        val submission = subObj?.let { s ->
            val transport = runCatching {
                AbuseReportTransport.valueOf(s.optString("transport"))
            }.getOrDefault(AbuseReportTransport.UDP_FALLBACK)
            IncidentEvidenceSubmissionRecord(
                submittedAtMs = s.optLong("submittedAtMs", 0L),
                transport = transport,
                screenshotUploaded = s.optBoolean("screenshotUploaded", false),
                message = s.optString("message"),
            )
        }
        return IncidentEvidenceDossier(
            id = id,
            source = IncidentEvidenceSource.fromWireValue(obj.optString("source")),
            createdAtMs = createdAtMs,
            updatedAtMs = updatedAtMs,
            regionName = obj.optString("regionName").takeIf { it.isNotBlank() },
            regionId = parseUuidOrNull(obj.optString("regionId")),
            position = parseVec3(obj.optJSONObject("position")),
            screenshotJ2kFileName = obj.optString("screenshotJ2kFileName").takeIf { it.isNotBlank() },
            screenshotThumbFileName = obj.optString("screenshotThumbFileName").takeIf { it.isNotBlank() },
            screenshotCapturedAtMs = if (obj.has("screenshotCapturedAtMs")) obj.optLong("screenshotCapturedAtMs") else null,
            targets = targets,
            selectedTargetId = obj.optString("selectedTargetId").takeIf { it.isNotBlank() },
            chatClips = chatClips,
            griefGuardIncidents = griefGuardIncidents,
            categoryId = if (obj.has("categoryId")) obj.optInt("categoryId") else null,
            summary = obj.optString("summary"),
            details = obj.optString("details"),
            attachScreenshot = obj.optBoolean("attachScreenshot", true),
            submission = submission,
        )
    }

    private fun parseVec3(obj: JSONObject?): Vec3? {
        if (obj == null) return null
        return Vec3(
            x = obj.optDouble("x", 0.0).toFloat(),
            y = obj.optDouble("y", 0.0).toFloat(),
            z = obj.optDouble("z", 0.0).toFloat(),
        )
    }

    private fun parseUuidOrNull(raw: String?): UUID? {
        if (raw.isNullOrBlank()) return null
        return runCatching { UUID.fromString(raw) }.getOrNull()
    }

    companion object {
        const val DIR_NAME = "incident_evidence_locker"
        const val INDEX_FILE_NAME = "dossiers.json"
        const val J2K_SUFFIX = ".j2c"
        const val THUMB_SUFFIX = "_thumb.jpg"
        const val SCHEMA_VERSION = 1
        const val MAX_DOSSIERS_PER_ACCOUNT = 20
        const val DEFAULT_MAX_DOSSIERS_PER_ACCOUNT = MAX_DOSSIERS_PER_ACCOUNT
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 16L * 1024L * 1024L
        const val RETENTION_DAYS = 14L
        const val RETENTION_MS: Long = RETENTION_DAYS * 24L * 60L * 60L * 1000L
        const val MAX_TARGETS_PER_DOSSIER = 24
        const val MAX_CHAT_CLIPS_PER_DOSSIER = 30
        const val MAX_GRIEF_GUARD_PER_DOSSIER = 20
        const val MAX_SUMMARY_CHARS = 254
        const val MAX_DETAILS_CHARS = 4096
    }
}
