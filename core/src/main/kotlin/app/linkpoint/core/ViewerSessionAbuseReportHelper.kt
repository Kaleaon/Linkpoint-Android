package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.AbuseReportCodec
import app.linkpoint.core.model.AbuseReportRequest
import app.linkpoint.core.model.AbuseReportResult
import app.linkpoint.core.model.AbuseReportTransport
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import java.util.UUID

internal suspend fun ViewerSession.submitAbuseReportHelper(request: AbuseReportRequest): AbuseReportResult {
    requireConnected()
    val cleanSummary = request.summary.trim()
    require(cleanSummary.isNotEmpty()) { "Abuse report summary must not be blank" }
    val cleanDetails = request.details.trim()
    val resolvedPosition = request.position ?: _agentPosition.value ?: Vec3.ZERO
    val resolvedRegionName = request.regionName?.takeIf { it.isNotBlank() }
        ?: _region.value?.name.orEmpty()
    val resolvedRegionId = request.regionId ?: _region.value?.regionId ?: Messages.NULL_UUID
    val resolvedVersion = request.versionString?.takeIf { it.isNotBlank() } ?: ViewerIdentity.IDENTITY

    val screenshotBytes = request.screenshotJ2kBytes?.takeIf { it.isNotEmpty() }
    val capUrl = _capabilities.value["SendUserReportWithScreenshot"]?.takeIf { it.isNotBlank() }

    if (screenshotBytes != null && capUrl != null) {
        val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(capUrl)
        val _ = endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
        val screenshotId = request.screenshotId?.takeUnless { it == Messages.NULL_UUID } ?: UUID.randomUUID()
        val payloadMap = AbuseReportCodec.toLlsdMap(
            request = request.copy(summary = cleanSummary, details = cleanDetails),
            resolvedPosition = resolvedPosition,
            resolvedRegionName = resolvedRegionName,
            resolvedRegionId = resolvedRegionId,
            resolvedScreenshotId = screenshotId,
            resolvedVersionString = resolvedVersion,
        )
        val step1 = http.post(
            capUrl,
            Llsd.toXml(payloadMap).toByteArray(Charsets.UTF_8),
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
        if (!step1.ok) {
            throw java.io.IOException("Abuse report submission failed (HTTP ${step1.status}).")
        }
        val m1 = Llsd.parseXml(step1.body).asLlsdMap().orEmpty()
        val uploader = m1["uploader"]?.toString()?.takeIf { it.isNotBlank() }
        if (uploader != null) {
            validateUploaderUrl(uploader)
            val step2 = http.post(
                uploader,
                screenshotBytes,
                "application/octet-stream",
                mapOf("Accept" to "application/llsd+xml"),
                45_000,
                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
            )
            if (!step2.ok) {
                throw java.io.IOException("Abuse report screenshot upload failed (HTTP ${step2.status}).")
            }
            val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
            val state = m2["state"]?.toString()
            if (state != null && state != "complete") {
                val err = m2["error"].asLlsdMap()?.get("message")?.toString()
                    ?: "Abuse report screenshot upload failed ($state)."
                throw java.io.IOException(err)
            }
            return AbuseReportResult(
                transport = AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT,
                screenshotUploaded = true,
                screenshotId = screenshotId,
                message = "Abuse report submitted with screenshot.",
            )
        }
        val state = m1["state"]?.toString()
        if (state == "complete") {
            return AbuseReportResult(
                transport = AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT,
                screenshotUploaded = false,
                screenshotId = screenshotId,
                message = "Abuse report submitted.",
            )
        }
        val err = m1["error"].asLlsdMap()?.get("message")?.toString()
            ?: "Simulator did not return a screenshot uploader URL."
        throw java.io.IOException(err)
    }

    val c = circuit ?: throw java.io.IOException("No active simulator circuit.")
    c.send(
        Messages.userReport(
            agentId = agentId,
            sessionId = sessionId,
            reportType = request.reportType,
            category = request.category.id,
            position = resolvedPosition,
            checkFlags = request.checkFlags,
            screenshotId = Messages.NULL_UUID,
            objectId = request.objectId ?: Messages.NULL_UUID,
            abuserId = request.abuserId ?: Messages.NULL_UUID,
            abuseRegionName = resolvedRegionName,
            abuseRegionId = resolvedRegionId,
            summary = cleanSummary,
            details = cleanDetails,
            versionString = resolvedVersion,
        ),
    )
    val confirmation = if (screenshotBytes != null) {
        "Abuse report submitted via simulator (screenshot upload unavailable in this region)."
    } else {
        "Abuse report submitted."
    }
    return AbuseReportResult(
        transport = AbuseReportTransport.UDP_FALLBACK,
        screenshotUploaded = false,
        screenshotId = null,
        message = confirmation,
    )
}
