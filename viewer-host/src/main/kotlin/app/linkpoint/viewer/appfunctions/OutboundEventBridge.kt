package app.linkpoint.viewer.appfunctions

import android.content.Context
import android.content.Intent
import app.linkpoint.core.mcp.AutomationRuleEvent
import app.linkpoint.core.mcp.AutomationStepKind
import app.linkpoint.core.mcp.AutomationStorageCodec.boolArg
import app.linkpoint.core.mcp.AutomationStorageCodec.stringArg
import app.linkpoint.core.mcp.McpAuditActor
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpAuditEvent
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.OutboundBridgeConfig
import app.linkpoint.core.mcp.OutboundDeliveryChannel
import app.linkpoint.core.mcp.OutboundDeliveryResult
import app.linkpoint.core.mcp.OutboundDeliveryStatus
import app.linkpoint.core.mcp.OutboundEventContext
import app.linkpoint.core.mcp.OutboundEventPayload
import app.linkpoint.core.mcp.OutboundHmacSigner
import app.linkpoint.core.mcp.OutboundPackageTarget
import app.linkpoint.core.mcp.OutboundStepExecutionContext
import app.linkpoint.core.mcp.OutboundUrlValidationResult
import app.linkpoint.core.mcp.OutboundWebhookAuthMode
import app.linkpoint.core.mcp.OutboundWebhookEndpoint
import app.linkpoint.core.mcp.OutboundWebhookUrlValidator
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Isolated outbound event dispatcher for explicit Android broadcasts (Tasker, MacroDroid, etc.)
 * and signed local/HTTPS smart-home webhooks (e.g. Home Assistant).
 *
 * Security & reliability invariants:
 * - Disabled by default until explicitly opted in via [OutboundBridgeConfig.enabled].
 * - Every live and synthetic test delivery is gated by [McpPolicyController.killSwitchEngaged]
 *   and recorded in [McpPolicyController.auditLog].
 * - Android broadcasts ALWAYS set [Intent.setPackage] to an allowlisted package name (no implicit broadcasts).
 * - Webhook HTTP transport uses an isolated [OkHttpClient] with redirects disabled, SSRF-validating
 *   DNS lookup, and a hard 5-second timeout ceiling, completely isolated from Second Life capability URLs.
 * - Outbound dispatches run asynchronously on [ioDispatcher] and never block or cancel internal
 *   [QuickRoutineRunner] viewer steps.
 */
class OutboundEventBridge(
    private val policy: McpPolicyController,
    private val scope: CoroutineScope,
    private val configProvider: () -> OutboundBridgeConfig,
    private val broadcastHmacSecretProvider: () -> String,
    private val webhookSecretProvider: (endpointId: String) -> String,
    private val broadcastSender: (Intent) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val baseHttpClient: OkHttpClient = createIsolatedBaseHttpClient(),
    private val dnsLookup: (String) -> List<InetAddress> = { hostname -> Dns.SYSTEM.lookup(hostname) },
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    constructor(
        context: Context,
        policy: McpPolicyController,
        scope: CoroutineScope,
        configProvider: () -> OutboundBridgeConfig,
        broadcastHmacSecretProvider: () -> String,
        webhookSecretProvider: (endpointId: String) -> String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        policy = policy,
        scope = scope,
        configProvider = configProvider,
        broadcastHmacSecretProvider = broadcastHmacSecretProvider,
        webhookSecretProvider = webhookSecretProvider,
        broadcastSender = { intent -> context.applicationContext.sendBroadcast(intent) },
        ioDispatcher = ioDispatcher,
    )

    private val activeJobs: MutableSet<Job> = Collections.synchronizedSet(HashSet())

    private val _recentDeliveries = MutableStateFlow<List<OutboundDeliveryResult>>(emptyList())
    val recentDeliveries: StateFlow<List<OutboundDeliveryResult>> = _recentDeliveries.asStateFlow()

    /** Cancel all in-flight outbound broadcasts and webhook requests immediately. */
    fun onKillSwitchTriggered() {
        val snapshot = synchronized(activeJobs) { activeJobs.toList() }
        for (job in snapshot) {
            job.cancel(CancellationException(QuickRoutineRunner.KILL_SWITCH_REASON))
        }
    }

    /** Clears the in-memory recent delivery log shown in MCP Control Center. */
    fun clearRecentDeliveries() {
        _recentDeliveries.value = emptyList()
    }

    /**
     * Non-blocking dispatcher invoked by [QuickRoutineRunner] for `EXTERNAL_BROADCAST` and
     * `LOCAL_WEBHOOK` routine steps so outbound HTTP latency never stalls viewer steps.
     */
    fun dispatchRoutineStepAsync(
        step: QuickRoutineStep,
        stepContext: OutboundStepExecutionContext,
    ) {
        val actor = if (stepContext.ruleId != null) McpAuditActor.AutoRule else McpAuditActor.QuickRoutine
        launchTracked {
            when (AutomationStepKind.fromToolName(step.toolName)) {
                AutomationStepKind.EXTERNAL_BROADCAST -> {
                    val eventName = step.stringArg("eventName").ifBlank { step.label }
                    val targetPackage = step.stringArg("targetPackage").trim()
                    val includeContext = step.boolArg("includeContext", default = true)
                    val signWithHmac = step.boolArg("signWithHmac", default = true)
                    val payload = buildPayload(
                        eventName = eventName,
                        stepContext = stepContext,
                        includeContext = includeContext,
                        isTest = false,
                    )
                    val _ = dispatchBroadcast(
                        payload = payload,
                        targetPackageOverride = targetPackage.takeIf { it.isNotEmpty() },
                        signWithHmacOverride = signWithHmac,
                        actor = actor,
                    )
                }

                AutomationStepKind.LOCAL_WEBHOOK -> {
                    val endpointId = step.stringArg("endpointId").trim()
                    val eventName = step.stringArg("eventName").ifBlank { step.label }
                    val includeContext = step.boolArg("includeContext", default = true)
                    val signWithHmac = step.boolArg("signWithHmac", default = true)
                    val payload = buildPayload(
                        eventName = eventName,
                        stepContext = stepContext,
                        includeContext = includeContext,
                        isTest = false,
                    )
                    val _ = dispatchWebhook(
                        endpointId = endpointId,
                        payload = payload,
                        signWithHmac = signWithHmac,
                        actor = actor,
                    )
                }

                else -> Unit
            }
        }
    }

    /**
     * Mirrors a fired [AutomationRuleEvent.Fired] to all configured outbound targets when
     * `event.rule.mirrorToOutboundBridge` is enabled.
     */
    fun mirrorRuleFiredAsync(event: AutomationRuleEvent.Fired) {
        if (!event.rule.mirrorToOutboundBridge) return
        val stepContext = OutboundStepExecutionContext(
            ruleId = event.rule.id,
            ruleName = event.rule.name,
            triggerType = event.rule.triggerType.name,
            routineId = event.routine.id,
            routineName = event.routine.name,
            snapshot = event.snapshot,
        )
        val payload = buildPayload(
            eventName = event.rule.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                .ifBlank { event.rule.triggerType.name.lowercase() },
            stepContext = stepContext,
            includeContext = true,
            isTest = false,
        )
        launchTracked {
            val config = configProvider()
            if (config.allowlistedPackages.isNotEmpty()) {
                val _ = dispatchBroadcast(
                    payload = payload,
                    targetPackageOverride = null,
                    signWithHmacOverride = null,
                    actor = McpAuditActor.AutoRule,
                )
            }
            for (endpoint in config.webhookEndpoints) {
                val _ = dispatchWebhook(
                    endpointId = endpoint.id,
                    payload = payload,
                    signWithHmac = endpoint.authMode == OutboundWebhookAuthMode.HMAC_SHA256,
                    actor = McpAuditActor.AutoRule,
                )
            }
        }
    }

    /** Emits a clearly marked synthetic test broadcast to a single allowlisted package. */
    suspend fun sendTestBroadcast(
        targetPackage: String,
        eventName: String = OutboundEventPayload.TEST_EVENT_NAME,
        includeContext: Boolean = true,
        signWithHmac: Boolean = true,
        context: OutboundEventContext? = null,
    ): OutboundDeliveryResult = withContext(ioDispatcher) {
        val cleanEvent = eventName.trim().take(96).ifBlank { OutboundEventPayload.TEST_EVENT_NAME }
        val payload = OutboundEventPayload(
            eventId = newEventId(),
            eventName = cleanEvent,
            triggerType = OutboundEventPayload.TRIGGER_TEST_EVENT,
            timestampMs = clockMs(),
            isTest = true,
            context = if (includeContext) {
                context ?: OutboundEventContext(
                    regionName = "Test Region",
                    parcelName = "Test Parcel",
                    nearbyAvatarCount = 0,
                )
            } else {
                null
            },
        )
        dispatchBroadcast(
            payload = payload,
            targetPackageOverride = targetPackage.trim().takeIf { it.isNotEmpty() },
            signWithHmacOverride = signWithHmac,
            actor = McpAuditActor.User,
            allowWhenBridgeDisabled = true,
        ).firstOrNull() ?: recordBlocked(
            channel = OutboundDeliveryChannel.BROADCAST,
            targetLabel = targetPackage.ifBlank { "Allowlisted Packages" },
            eventName = cleanEvent,
            status = OutboundDeliveryStatus.BLOCKED_POLICY,
            reason = "No allowlisted broadcast target package configured.",
            actor = McpAuditActor.User,
            isTest = true,
        )
    }

    /** Emits a clearly marked synthetic test webhook to a saved endpoint and returns HTTP status + latency. */
    suspend fun sendTestWebhook(
        endpointId: String,
        eventName: String = OutboundEventPayload.TEST_EVENT_NAME,
        includeContext: Boolean = true,
        signWithHmac: Boolean = true,
        context: OutboundEventContext? = null,
    ): OutboundDeliveryResult = withContext(ioDispatcher) {
        val cleanEvent = eventName.trim().take(96).ifBlank { OutboundEventPayload.TEST_EVENT_NAME }
        val payload = OutboundEventPayload(
            eventId = newEventId(),
            eventName = cleanEvent,
            triggerType = OutboundEventPayload.TRIGGER_TEST_EVENT,
            timestampMs = clockMs(),
            isTest = true,
            context = if (includeContext) {
                context ?: OutboundEventContext(
                    regionName = "Test Region",
                    parcelName = "Test Parcel",
                    nearbyAvatarCount = 0,
                )
            } else {
                null
            },
        )
        dispatchWebhook(
            endpointId = endpointId.trim(),
            payload = payload,
            signWithHmac = signWithHmac,
            actor = McpAuditActor.User,
            allowWhenBridgeDisabled = true,
        )
    }

    internal suspend fun dispatchBroadcast(
        payload: OutboundEventPayload,
        targetPackageOverride: String?,
        signWithHmacOverride: Boolean?,
        actor: McpAuditActor,
        allowWhenBridgeDisabled: Boolean = false,
    ): List<OutboundDeliveryResult> {
        val targetLabelFallback = targetPackageOverride ?: "Allowlisted Packages"
        if (policy.killSwitchEngaged.value) {
            return listOf(
                recordBlocked(
                    channel = OutboundDeliveryChannel.BROADCAST,
                    targetLabel = targetLabelFallback,
                    eventName = payload.eventName,
                    status = OutboundDeliveryStatus.BLOCKED_KILL_SWITCH,
                    reason = QuickRoutineRunner.KILL_SWITCH_REASON,
                    actor = actor,
                    isTest = payload.isTest,
                ),
            )
        }

        val config = configProvider()
        if (!config.enabled && !allowWhenBridgeDisabled) {
            return listOf(
                recordBlocked(
                    channel = OutboundDeliveryChannel.BROADCAST,
                    targetLabel = targetLabelFallback,
                    eventName = payload.eventName,
                    status = OutboundDeliveryStatus.BLOCKED_DISABLED,
                    reason = "Outbound Event Bridge is disabled.",
                    actor = actor,
                    isTest = payload.isTest,
                ),
            )
        }

        val targets: List<OutboundPackageTarget> = if (!targetPackageOverride.isNullOrBlank()) {
            val matched = config.allowlistedPackages.firstOrNull {
                it.packageName.equals(targetPackageOverride.trim(), ignoreCase = false)
            }
            if (matched == null) {
                return listOf(
                    recordBlocked(
                        channel = OutboundDeliveryChannel.BROADCAST,
                        targetLabel = targetPackageOverride,
                        eventName = payload.eventName,
                        status = OutboundDeliveryStatus.BLOCKED_POLICY,
                        reason = "Target package '$targetPackageOverride' is not allowlisted.",
                        actor = actor,
                        isTest = payload.isTest,
                    ),
                )
            }
            listOf(matched)
        } else {
            config.allowlistedPackages
        }

        if (targets.isEmpty()) {
            return listOf(
                recordBlocked(
                    channel = OutboundDeliveryChannel.BROADCAST,
                    targetLabel = targetLabelFallback,
                    eventName = payload.eventName,
                    status = OutboundDeliveryStatus.BLOCKED_POLICY,
                    reason = "No allowlisted broadcast target packages configured.",
                    actor = actor,
                    isTest = payload.isTest,
                ),
            )
        }

        val payloadJson = payload.toJsonString()
        val hmacSecret = broadcastHmacSecretProvider().trim()
        val results = ArrayList<OutboundDeliveryResult>(targets.size)

        for (target in targets) {
            if (policy.killSwitchEngaged.value) {
                val _ = results.add(
                    recordBlocked(
                        channel = OutboundDeliveryChannel.BROADCAST,
                        targetLabel = target.label,
                        eventName = payload.eventName,
                        status = OutboundDeliveryStatus.BLOCKED_KILL_SWITCH,
                        reason = QuickRoutineRunner.KILL_SWITCH_REASON,
                        actor = actor,
                        isTest = payload.isTest,
                    ),
                )
                break
            }
            val shouldSign = signWithHmacOverride ?: target.signWithHmac
            val signature = if (shouldSign && hmacSecret.isNotEmpty()) {
                OutboundHmacSigner.signPayload(payloadJson, hmacSecret)
            } else {
                null
            }
            val intent = buildExplicitBroadcastIntent(
                targetPackage = target.packageName,
                payload = payload,
                payloadJson = payloadJson,
                signatureHex = signature,
            )
            val startMs = clockMs()
            val result = try {
                broadcastSender(intent)
                val elapsed = (clockMs() - startMs).coerceAtLeast(0L)
                val detail = "Broadcast sent to ${target.packageName}"
                policy.recordAuditEvent(
                    actor = actor,
                    event = McpAuditEvent.OutboundEventDispatched(
                        channel = "broadcast",
                        targetLabel = target.label,
                        eventName = payload.eventName,
                        statusDetail = detail,
                    ),
                    decision = McpAuditDecision.ALLOWED,
                )
                OutboundDeliveryResult(
                    id = newEventId(),
                    timestampMs = clockMs(),
                    channel = OutboundDeliveryChannel.BROADCAST,
                    targetLabel = target.label,
                    eventName = payload.eventName,
                    status = OutboundDeliveryStatus.DELIVERED,
                    latencyMs = elapsed,
                    detail = detail,
                    isTest = payload.isTest,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = when (e) {
                    is SecurityException -> "Broadcast permission denied"
                    else -> "Broadcast dispatch failed"
                }
                policy.recordAuditEvent(
                    actor = actor,
                    event = McpAuditEvent.OutboundEventBlocked(
                        channel = "broadcast",
                        targetLabel = target.label,
                        eventName = payload.eventName,
                        reason = detail,
                    ),
                    decision = McpAuditDecision.DENIED_BY_POLICY,
                )
                OutboundDeliveryResult(
                    id = newEventId(),
                    timestampMs = clockMs(),
                    channel = OutboundDeliveryChannel.BROADCAST,
                    targetLabel = target.label,
                    eventName = payload.eventName,
                    status = OutboundDeliveryStatus.FAILED,
                    detail = detail,
                    isTest = payload.isTest,
                )
            }
            appendDelivery(result)
            val _ = results.add(result)
        }
        return results
    }

    internal suspend fun dispatchWebhook(
        endpointId: String,
        payload: OutboundEventPayload,
        signWithHmac: Boolean,
        actor: McpAuditActor,
        allowWhenBridgeDisabled: Boolean = false,
    ): OutboundDeliveryResult {
        if (policy.killSwitchEngaged.value) {
            return recordBlocked(
                channel = OutboundDeliveryChannel.WEBHOOK,
                targetLabel = endpointId.ifBlank { "Webhook" },
                eventName = payload.eventName,
                status = OutboundDeliveryStatus.BLOCKED_KILL_SWITCH,
                reason = QuickRoutineRunner.KILL_SWITCH_REASON,
                actor = actor,
                isTest = payload.isTest,
            )
        }

        val config = configProvider()
        if (!config.enabled && !allowWhenBridgeDisabled) {
            return recordBlocked(
                channel = OutboundDeliveryChannel.WEBHOOK,
                targetLabel = endpointId.ifBlank { "Webhook" },
                eventName = payload.eventName,
                status = OutboundDeliveryStatus.BLOCKED_DISABLED,
                reason = "Outbound Event Bridge is disabled.",
                actor = actor,
                isTest = payload.isTest,
            )
        }

        val endpoint = config.webhookEndpoints.firstOrNull { it.id == endpointId }
            ?: return recordBlocked(
                channel = OutboundDeliveryChannel.WEBHOOK,
                targetLabel = endpointId.ifBlank { "Webhook" },
                eventName = payload.eventName,
                status = OutboundDeliveryStatus.BLOCKED_POLICY,
                reason = "Saved webhook endpoint not found.",
                actor = actor,
                isTest = payload.isTest,
            )

        val validation = OutboundWebhookUrlValidator.validateUrl(
            rawUrl = endpoint.url,
            allowPrivateHttp = endpoint.allowPrivateHttp,
        )
        if (validation is OutboundUrlValidationResult.Invalid) {
            return recordBlocked(
                channel = OutboundDeliveryChannel.WEBHOOK,
                targetLabel = endpoint.label,
                eventName = payload.eventName,
                status = OutboundDeliveryStatus.BLOCKED_POLICY,
                reason = validation.reason,
                actor = actor,
                isTest = payload.isTest,
            )
        }
        val validUrl = validation as OutboundUrlValidationResult.Valid

        val payloadJson = payload.toJsonString()
        val secret = webhookSecretProvider(endpoint.id).trim()
        val requestBuilder = Request.Builder()
            .url(validUrl.normalizedUrl)
            .post(payloadJson.toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", USER_AGENT)
            .header(HEADER_EVENT, payload.eventName)
            .header(HEADER_DELIVERY_ID, payload.eventId)
            .header(HEADER_IS_TEST, payload.isTest.toString())

        when (endpoint.authMode) {
            OutboundWebhookAuthMode.HMAC_SHA256 -> {
                if (signWithHmac && secret.isNotEmpty()) {
                    val sigHex = OutboundHmacSigner.signPayload(payloadJson, secret)
                    val _ = requestBuilder.header(
                        HEADER_SIGNATURE_256,
                        OutboundHmacSigner.formatSignatureHeader(sigHex),
                    )
                }
            }

            OutboundWebhookAuthMode.BEARER_TOKEN -> {
                if (secret.isNotEmpty()) {
                    val _ = requestBuilder.header("Authorization", "Bearer $secret")
                }
            }

            OutboundWebhookAuthMode.NONE -> Unit
        }

        val effectiveTimeoutMs = endpoint.timeoutMs.coerceIn(
            OutboundWebhookEndpoint.MIN_TIMEOUT_MS,
            OutboundWebhookEndpoint.MAX_TIMEOUT_MS,
        )
        val validatingDns = Dns { hostname ->
            val addresses = dnsLookup(hostname)
            if (addresses.isEmpty()) {
                throw UnknownHostException("No addresses resolved for $hostname")
            }
            for (addr in addresses) {
                val addrCheck = OutboundWebhookUrlValidator.validateResolvedAddress(
                    address = addr,
                    scheme = validUrl.scheme,
                    allowPrivateHttp = endpoint.allowPrivateHttp,
                )
                if (addrCheck is OutboundUrlValidationResult.Invalid) {
                    throw OutboundBlockedAddressException(addrCheck.reason)
                }
            }
            addresses
        }
        val client = baseHttpClient.newBuilder()
            .dns(validatingDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(effectiveTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(effectiveTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(effectiveTimeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(effectiveTimeoutMs, TimeUnit.MILLISECONDS)
            .build()

        val startMs = clockMs()
        val result = withContext(ioDispatcher) {
            try {
                client.newCall(requestBuilder.build()).execute().use { response ->
                    val elapsed = (clockMs() - startMs).coerceAtLeast(0L)
                    val code = response.code
                    val isRedirect = code in 300..399
                    val isOk = code in 200..299
                    val status = when {
                        isOk -> OutboundDeliveryStatus.DELIVERED
                        isRedirect -> OutboundDeliveryStatus.BLOCKED_POLICY
                        else -> OutboundDeliveryStatus.FAILED
                    }
                    val detail = when {
                        isOk -> "HTTP $code ($elapsed ms)"
                        isRedirect -> "Redirect blocked (HTTP $code)"
                        else -> "HTTP $code ($elapsed ms)"
                    }
                    if (isOk) {
                        policy.recordAuditEvent(
                            actor = actor,
                            event = McpAuditEvent.OutboundEventDispatched(
                                channel = "webhook",
                                targetLabel = endpoint.label,
                                eventName = payload.eventName,
                                statusDetail = detail,
                            ),
                            decision = McpAuditDecision.ALLOWED,
                        )
                    } else {
                        policy.recordAuditEvent(
                            actor = actor,
                            event = McpAuditEvent.OutboundEventBlocked(
                                channel = "webhook",
                                targetLabel = endpoint.label,
                                eventName = payload.eventName,
                                reason = detail,
                            ),
                            decision = McpAuditDecision.DENIED_BY_POLICY,
                        )
                    }
                    OutboundDeliveryResult(
                        id = newEventId(),
                        timestampMs = clockMs(),
                        channel = OutboundDeliveryChannel.WEBHOOK,
                        targetLabel = endpoint.label,
                        eventName = payload.eventName,
                        status = status,
                        httpStatusCode = code,
                        latencyMs = elapsed,
                        detail = detail,
                        isTest = payload.isTest,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                val elapsed = (clockMs() - startMs).coerceAtLeast(0L)
                val isBlocked = e is OutboundBlockedAddressException
                val detail = when (e) {
                    is OutboundBlockedAddressException -> e.reason.take(120)
                    is SocketTimeoutException -> "Request timed out"
                    is UnknownHostException -> "Host resolution failed"
                    else -> "Network delivery failed"
                }
                policy.recordAuditEvent(
                    actor = actor,
                    event = McpAuditEvent.OutboundEventBlocked(
                        channel = "webhook",
                        targetLabel = endpoint.label,
                        eventName = payload.eventName,
                        reason = detail,
                    ),
                    decision = McpAuditDecision.DENIED_BY_POLICY,
                )
                OutboundDeliveryResult(
                    id = newEventId(),
                    timestampMs = clockMs(),
                    channel = OutboundDeliveryChannel.WEBHOOK,
                    targetLabel = endpoint.label,
                    eventName = payload.eventName,
                    status = if (isBlocked) OutboundDeliveryStatus.BLOCKED_POLICY else OutboundDeliveryStatus.FAILED,
                    latencyMs = elapsed,
                    detail = detail,
                    isTest = payload.isTest,
                )
            }
        }
        appendDelivery(result)
        return result
    }

    private fun buildPayload(
        eventName: String,
        stepContext: OutboundStepExecutionContext,
        includeContext: Boolean,
        isTest: Boolean,
    ): OutboundEventPayload = OutboundEventPayload(
        eventId = newEventId(),
        eventName = eventName.trim().take(96).ifBlank { "routine_event" },
        triggerType = stepContext.triggerType,
        ruleId = stepContext.ruleId,
        ruleName = stepContext.ruleName,
        routineId = stepContext.routineId,
        routineName = stepContext.routineName,
        timestampMs = clockMs(),
        isTest = isTest,
        context = if (includeContext) {
            stepContext.snapshot?.let { OutboundEventContext.fromSnapshot(it) }
        } else {
            null
        },
    )

    private fun recordBlocked(
        channel: OutboundDeliveryChannel,
        targetLabel: String,
        eventName: String,
        status: OutboundDeliveryStatus,
        reason: String,
        actor: McpAuditActor,
        isTest: Boolean,
    ): OutboundDeliveryResult {
        policy.recordAuditEvent(
            actor = actor,
            event = McpAuditEvent.OutboundEventBlocked(
                channel = channel.name.lowercase(),
                targetLabel = targetLabel,
                eventName = eventName,
                reason = reason,
            ),
            decision = McpAuditDecision.DENIED_BY_POLICY,
        )
        val result = OutboundDeliveryResult(
            id = newEventId(),
            timestampMs = clockMs(),
            channel = channel,
            targetLabel = targetLabel,
            eventName = eventName,
            status = status,
            detail = reason,
            isTest = isTest,
        )
        appendDelivery(result)
        return result
    }

    private fun appendDelivery(result: OutboundDeliveryResult) {
        val current = _recentDeliveries.value
        _recentDeliveries.value = (listOf(result) + current).take(MAX_RECENT_DELIVERIES)
    }

    private fun launchTracked(block: suspend () -> Unit) {
        val job = scope.launch(ioDispatcher) {
            block()
        }
        val _ = activeJobs.add(job)
        val _ = job.invokeOnCompletion {
            val _ = activeJobs.remove(job)
        }
    }

    private fun newEventId(): String = "evt_${UUID.randomUUID().toString().replace("-", "").take(16)}"

    private class OutboundBlockedAddressException(val reason: String) : UnknownHostException(reason)

    companion object {
        const val ACTION_AUTOMATION_EVENT: String = "app.linkpoint.viewer.action.AUTOMATION_EVENT"
        const val EXTRA_EVENT_ID: String = "event_id"
        const val EXTRA_EVENT_NAME: String = "event_name"
        const val EXTRA_TRIGGER_TYPE: String = "trigger_type"
        const val EXTRA_RULE_ID: String = "rule_id"
        const val EXTRA_RULE_NAME: String = "rule_name"
        const val EXTRA_ROUTINE_ID: String = "routine_id"
        const val EXTRA_ROUTINE_NAME: String = "routine_name"
        const val EXTRA_TIMESTAMP_MS: String = "timestamp_ms"
        const val EXTRA_IS_TEST: String = "is_test"
        const val EXTRA_PAYLOAD_JSON: String = "payload_json"
        const val EXTRA_SIGNATURE_SHA256: String = "signature_sha256"

        const val HEADER_EVENT: String = "X-Linkpoint-Event"
        const val HEADER_DELIVERY_ID: String = "X-Linkpoint-Delivery"
        const val HEADER_IS_TEST: String = "X-Linkpoint-Test"
        const val HEADER_SIGNATURE_256: String = "X-Linkpoint-Signature-256"

        private const val USER_AGENT: String = "Linkpoint-OutboundBridge/1.0"
        private const val MAX_RECENT_DELIVERIES: Int = 25
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun createIsolatedBaseHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(OutboundWebhookEndpoint.DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(OutboundWebhookEndpoint.DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(OutboundWebhookEndpoint.DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(OutboundWebhookEndpoint.DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()

        internal fun buildExplicitBroadcastIntent(
            targetPackage: String,
            payload: OutboundEventPayload,
            payloadJson: String,
            signatureHex: String?,
        ): Intent = Intent(ACTION_AUTOMATION_EVENT).apply {
            setPackage(targetPackage)
            putExtra(EXTRA_EVENT_ID, payload.eventId)
            putExtra(EXTRA_EVENT_NAME, payload.eventName)
            putExtra(EXTRA_TRIGGER_TYPE, payload.triggerType)
            payload.ruleId?.let { putExtra(EXTRA_RULE_ID, it) }
            payload.ruleName?.let { putExtra(EXTRA_RULE_NAME, it) }
            payload.routineId?.let { putExtra(EXTRA_ROUTINE_ID, it) }
            payload.routineName?.let { putExtra(EXTRA_ROUTINE_NAME, it) }
            putExtra(EXTRA_TIMESTAMP_MS, payload.timestampMs)
            putExtra(EXTRA_IS_TEST, payload.isTest)
            putExtra(EXTRA_PAYLOAD_JSON, payloadJson)
            if (!signatureHex.isNullOrEmpty()) {
                putExtra(EXTRA_SIGNATURE_SHA256, OutboundHmacSigner.formatSignatureHeader(signatureHex))
            }
        }
    }
}
