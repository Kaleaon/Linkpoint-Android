package app.linkpoint.viewer

import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AbuseReportRequest
import app.linkpoint.core.model.AbuseReportResult
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.data.defaultAccountScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val PANIC_RECENT_LOCAL_CHAT_LIMIT = 12
private const val PANIC_NEARBY_RADAR_LIMIT = 16

/** Resolves the active canonical account scope for Incident Evidence Locker isolation. */
fun ViewerHost.activeEvidenceAccountScope(): String = resolveLiveSessionAccountScopeOrNull() ?: prefs.defaultAccountScope()

/**
 * Synchronously snapshots region, coordinates, nearby radar roster, recent local chat, and staged
 * Grief Guard incidents before Panic Shield visual overrides take effect.
 */
internal fun ViewerHost.capturePanicShieldForensicSnapshotSync(): Pair<String, IncidentEvidenceDossier>? {
    val accountScope = activeEvidenceAccountScope()
    val region = session.region.value
    val position = session.agentPosition.value
    val selfId = session.selfId

    val radarTargets = session.nearby.value
        .asSequence()
        .filter { it.id != selfId }
        .sortedBy { it.distance ?: Double.MAX_VALUE }
        .take(PANIC_NEARBY_RADAR_LIMIT)
        .map { avatar -> avatar.toEvidenceTarget(sourceLabel = "Radar") }
        .toList()

    val stagedIncidents = griefGuard.state.value.incidents
    val guardEntries = stagedIncidents.map { it.toEvidenceEntry() }
    val guardTargets = stagedIncidents.map { it.toEvidenceTarget() }

    val mergedTargets = buildList {
        val seenIds = HashSet<String>()
        (guardTargets + radarTargets).forEach { target ->
            if (seenIds.add(target.id)) {
                add(target)
            }
        }
    }

    val recentChatClips = session.chat.value
        .asSequence()
        .filter { it.kind == ChatKind.LOCAL && !it.outgoing && it.text.isNotBlank() }
        .toList()
        .takeLast(PANIC_RECENT_LOCAL_CHAT_LIMIT)
        .map { entry ->
            IncidentEvidenceChatClip(
                id = "chat_${entry.id}",
                messageId = entry.id,
                senderId = entry.fromId,
                senderName = entry.fromName.ifBlank { "—" },
                bodyText = entry.text,
                timestampMs = entry.timestampMs,
                channelLabel = "Local",
                includedInDetails = true,
            )
        }

    val dossier = incidentEvidenceLockerStore.createDossier(
        accountScope = accountScope,
        source = IncidentEvidenceSource.PANIC_SHIELD,
        regionName = region?.name,
        regionId = region?.regionId,
        position = position,
        targets = mergedTargets,
        selectedTargetId = mergedTargets.firstOrNull()?.id,
        chatClips = recentChatClips,
        griefGuardIncidents = guardEntries,
        categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
    ) ?: return null

    return accountScope to dossier
}

/**
 * Asynchronously captures the pre-shield viewport JPEG2000 codestream and JPEG preview thumbnail
 * without blocking Panic Shield audio mute or particle cutoff.
 */
internal fun ViewerHost.attachPanicShieldScreenshotAsync(
    accountScope: String,
    dossierId: String,
) {
    val _ = scope.launch(Dispatchers.Default) {
        val captured = runCatchingCancellable {
            captureAbuseReportScreenshotBundle()
        }.getOrNull() ?: return@launch
        val _ = incidentEvidenceLockerStore.attachScreenshot(
            accountScope = accountScope,
            dossierId = dossierId,
            j2kBytes = captured.j2kBytes,
            thumbnailJpegBytes = captured.thumbnailJpegBytes,
        )
    }
}

/** Clips a chat message into the active unsubmitted dossier (or creates a new dossier). */
fun ViewerHost.clipChatMessageToEvidenceLocker(
    messageId: Long?,
    senderId: UUID?,
    senderName: String,
    bodyText: String,
    timestampMs: Long,
    isObject: Boolean = false,
    channelLabel: String? = null,
    targetDossierId: String? = null,
): IncidentEvidenceDossier? {
    val accountScope = activeEvidenceAccountScope()
    val region = session.region.value
    val position = session.agentPosition.value
    val cleanSender = senderName.ifBlank { "—" }
    val clip = IncidentEvidenceChatClip(
        id = messageId?.let { "chat_$it" } ?: UUID.randomUUID().toString(),
        messageId = messageId,
        senderId = senderId,
        senderName = cleanSender,
        bodyText = bodyText,
        timestampMs = if (timestampMs > 0L) timestampMs else System.currentTimeMillis(),
        channelLabel = channelLabel,
        includedInDetails = true,
    )
    val senderTarget = if (senderId != null || cleanSender != "—") {
        IncidentEvidenceTarget(
            id = if (isObject) {
                "obj_${senderId ?: cleanSender}"
            } else {
                "av_${senderId ?: cleanSender}"
            },
            abuserId = if (isObject) null else senderId,
            abuserName = if (isObject) null else cleanSender,
            objectId = if (isObject) senderId else null,
            objectName = if (isObject) cleanSender else null,
            isObject = isObject,
            position = position,
            sourceLabel = channelLabel ?: "Chat",
        )
    } else {
        null
    }
    return incidentEvidenceLockerStore.clipChatMessage(
        accountScope = accountScope,
        clip = clip,
        senderTarget = senderTarget,
        regionName = region?.name,
        regionId = region?.regionId,
        position = position,
        targetDossierId = targetDossierId,
    )
}

/** Clips a radar resident (plus nearby radar context) into the active or new dossier. */
fun ViewerHost.clipRadarAvatarToEvidenceLocker(
    avatar: NearbyAvatar,
    resolvedDisplayName: String? = null,
    targetDossierId: String? = null,
): IncidentEvidenceDossier? {
    val accountScope = activeEvidenceAccountScope()
    val region = session.region.value
    val selfId = session.selfId
    val primaryTarget = avatar.toEvidenceTarget(
        overrideName = resolvedDisplayName?.takeIf { it.isNotBlank() },
        sourceLabel = "Radar",
    )
    val nearbyPeers = session.nearby.value
        .asSequence()
        .filter { it.id != selfId && it.id != avatar.id }
        .sortedBy { it.distance ?: Double.MAX_VALUE }
        .take(PANIC_NEARBY_RADAR_LIMIT - 1)
        .map { it.toEvidenceTarget(sourceLabel = "Radar") }
        .toList()
    return incidentEvidenceLockerStore.clipTarget(
        accountScope = accountScope,
        target = primaryTarget,
        additionalTargets = nearbyPeers,
        regionName = region?.name,
        regionId = region?.regionId,
        position = primaryTarget.position ?: session.agentPosition.value,
        source = IncidentEvidenceSource.RADAR_CLIP,
        targetDossierId = targetDossierId,
    )
}

/** Clips a staged [GriefGuardIncident] into the active or new dossier. */
fun ViewerHost.clipGriefGuardIncidentToEvidenceLocker(
    incident: GriefGuardIncident,
    targetDossierId: String? = null,
): IncidentEvidenceDossier? {
    val accountScope = activeEvidenceAccountScope()
    val regionId = incident.regionId ?: session.region.value?.regionId
    return incidentEvidenceLockerStore.clipGriefGuardIncident(
        accountScope = accountScope,
        entry = incident.toEvidenceEntry(),
        target = incident.toEvidenceTarget(),
        regionId = regionId,
        targetDossierId = targetDossierId,
    )
}

/**
 * Explicitly submits a persisted dossier through [app.linkpoint.core.ViewerSession.submitAbuseReport]
 * using its pre-captured frozen JPEG2000 bytes (when attached and capability is available), falling
 * back cleanly to UDP `UserReport`, and records the submission timestamp & transport result on the
 * dossier.
 *
 * Never called automatically; requires an explicit resident tap on Submit Report.
 */
suspend fun ViewerHost.submitEvidenceDossier(
    dossierId: String,
    versionString: String,
): AbuseReportResult {
    val accountScope = activeEvidenceAccountScope()
    val dossier = withContext(Dispatchers.IO) {
        incidentEvidenceLockerStore.getDossier(accountScope, dossierId)
    } ?: throw IllegalStateException("Incident dossier not found.")
    val category = dossier.selectedCategory
        ?: throw IllegalArgumentException("Abuse report category is required.")
    val cleanSummary = dossier.summary.trim()
    require(cleanSummary.isNotEmpty()) { "Abuse report summary must not be blank." }

    val selectedTarget = dossier.selectedTarget
    val hasScreenshotCap = session.hasAbuseReportScreenshotCapability()
    val j2kBytes = if (dossier.attachScreenshot && hasScreenshotCap) {
        withContext(Dispatchers.IO) {
            incidentEvidenceLockerStore.readScreenshotJ2kBytes(accountScope, dossierId)
        }
    } else {
        null
    }
    val result = session.submitAbuseReport(
        AbuseReportRequest(
            category = category,
            summary = cleanSummary,
            details = dossier.details.trim(),
            abuserId = selectedTarget?.abuserId,
            abuserName = selectedTarget?.abuserName,
            objectId = selectedTarget?.objectId,
            objectName = selectedTarget?.objectName,
            position = selectedTarget?.position ?: dossier.position,
            regionName = dossier.regionName,
            regionId = dossier.regionId,
            screenshotJ2kBytes = j2kBytes,
            versionString = versionString,
        ),
    )
    val _ = withContext(Dispatchers.IO) {
        incidentEvidenceLockerStore.markSubmitted(
            accountScope = accountScope,
            dossierId = dossierId,
            result = result,
        )
    }
    return result
}

/** Opens [app.linkpoint.viewer.ui.ReportAbuseDialog] pre-populated from a saved dossier. */
fun ViewerHost.openAbuseReportForDossier(dossierId: String) {
    val accountScope = activeEvidenceAccountScope()
    val dossier = incidentEvidenceLockerStore.getDossier(accountScope, dossierId) ?: return
    val selectedTarget = dossier.selectedTarget
    val frozenJ2k = if (dossier.attachScreenshot) {
        incidentEvidenceLockerStore.readScreenshotJ2kBytes(accountScope, dossierId)
    } else {
        null
    }
    openAbuseReport(
        ViewerHost.AbuseReportTarget(
            abuserId = selectedTarget?.abuserId,
            abuserName = selectedTarget?.abuserName,
            objectId = selectedTarget?.objectId,
            objectName = selectedTarget?.objectName,
            position = selectedTarget?.position ?: dossier.position,
            regionName = dossier.regionName,
            regionId = dossier.regionId,
            dossierId = dossier.id,
            preCapturedScreenshotJ2kBytes = frozenJ2k,
            initialCategory = dossier.selectedCategory,
            initialSummary = dossier.summary,
            initialDetails = dossier.details,
        ),
    )
}

private fun NearbyAvatar.toEvidenceTarget(
    overrideName: String? = null,
    sourceLabel: String,
): IncidentEvidenceTarget = IncidentEvidenceTarget(
    id = "av_$id",
    abuserId = id,
    abuserName = overrideName ?: name?.takeIf { it.isNotBlank() },
    distanceMeters = distance?.toFloat(),
    isObject = false,
    position = Vec3(x.toFloat(), y.toFloat(), z.toFloat()),
    sourceLabel = sourceLabel,
)

private fun GriefGuardIncident.toEvidenceTarget(): IncidentEvidenceTarget {
    val isObj = targetType == AssetBlacklistType.OBJECT || objectId != null
    return IncidentEvidenceTarget(
        id = if (isObj) "obj_${objectId ?: targetId}" else "av_${offenderId ?: targetId}",
        abuserId = offenderId,
        abuserName = offenderName?.takeIf { it.isNotBlank() },
        objectId = objectId ?: if (isObj) targetId else null,
        objectName = objectName?.takeIf { it.isNotBlank() },
        isObject = isObj,
        position = position,
        sourceLabel = "Grief Guard",
    )
}

private fun GriefGuardIncident.toEvidenceEntry(): IncidentEvidenceGriefGuardEntry = IncidentEvidenceGriefGuardEntry(
    incidentId = id,
    targetId = targetId,
    offenderId = offenderId,
    offenderName = offenderName?.takeIf { it.isNotBlank() },
    objectId = objectId,
    objectName = objectName?.takeIf { it.isNotBlank() },
    reason = reason.name,
    detailSummary = formatGriefGuardDetailSummary(detail),
    timestampMs = timestampMs,
    regionName = regionName.takeIf { it.isNotBlank() && it != "—" },
    position = position,
)

private fun formatGriefGuardDetailSummary(detail: GriefGuardIncidentDetail): String = when (detail) {
    is GriefGuardIncidentDetail.ParticleFlood -> "${detail.spriteCount} particles"
    is GriefGuardIncidentDetail.SoundSpam -> "${detail.triggeredCount} sounds/${detail.windowSeconds}s"
    is GriefGuardIncidentDetail.AvatarCrasherArc -> "ARC ${detail.arcScore}, ${detail.attachmentCount} attachments"
    is GriefGuardIncidentDetail.AvatarAttachmentBurst -> "+${detail.burstDelta} attachments burst"
    is GriefGuardIncidentDetail.EventFlood -> "${detail.channel.name} flood (${detail.eventCount}/${detail.windowSeconds}s)"
    is GriefGuardIncidentDetail.NewlineFlood -> "${detail.newlineCount} newlines in ${detail.channel.name}"
    is GriefGuardIncidentDetail.VisualStrobe -> "${detail.flashHz} Hz strobe"
}
