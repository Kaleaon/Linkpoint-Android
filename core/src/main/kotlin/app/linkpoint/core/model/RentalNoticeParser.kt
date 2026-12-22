package app.linkpoint.core.model

import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.ViewerUriAction
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Source channel from which a rental payment or expiry notice was detected. */
enum class RentalDetectionSource {
    PAYMENT,
    OBJECT_IM,
    OBJECT_ALERT,
}

/** Classification of a detected rental signal. */
enum class RentalNoticeKind {
    RECEIPT_OR_RENEWAL,
    EXPIRY_WARNING,
}

/**
 * Candidate rental lease signal parsed from a confirmed outgoing non-resident L$ payment
 * or an incoming object IM / task alert (such as CasperLet or HippoRent).
 *
 * Always confirmation-gated before creating a new tracked lease so unrecognized third-party
 * vendor messages never create noisy false alarms.
 */
data class DetectedRentalSignal(
    val source: RentalDetectionSource,
    val kind: RentalNoticeKind,
    val rentBoxId: UUID? = null,
    val rentBoxName: String,
    val ownerName: String? = null,
    val regionName: String = "",
    val localX: Int = SlurlParser.DEFAULT_X,
    val localY: Int = SlurlParser.DEFAULT_Y,
    val localZ: Int = SlurlParser.DEFAULT_Z,
    val slurl: String = "",
    val estimatedExpiryUtcMs: Long? = null,
    val estimatedCycleDays: Int? = null,
    val amountLinden: Int? = null,
    val rawMessage: String = "",
    val detectedAtUtcMs: Long = 0L,
)

/**
 * Pure-Kotlin parser for Second Life rental box payments and third-party rental object IMs
 * (CasperLet, HippoRent, HippoTech, Rent-o-Meter, and similar tier/lease boxes).
 */
object RentalNoticeParser {
    private const val MS_PER_MINUTE = 60_000L
    private const val MS_PER_HOUR = 60L * MS_PER_MINUTE
    private const val MS_PER_DAY = 24L * MS_PER_HOUR
    private const val DEFAULT_WEEKLY_CYCLE_DAYS = 7

    private val VENDOR_OR_RENTAL_CONTEXT_REGEX = Regex(
        """\b(casperlet|hipporent|hippotech|rent[-\s]?o[-\s]?meter|rental\s+box|rent\s+box|rental|rent|lease|tenancy|landlord|tier\s+box|tier\s+due|parcel\s+rent)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val EXPIRY_INTENT_REGEX = Regex(
        """\b(expir(?:e|es|ed|ing|ation)|overdue|grace\s+period|auto[-\s]?return|due\s+in|time\s+left|time\s+remaining|remaining|left\s+on\s+your\s+(?:rent|lease)|renew\s+(?:your\s+)?(?:rent|lease|soon|now)|about\s+to\s+expire)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val RENEWAL_INTENT_REGEX = Regex(
        """\b(thank\s+you\s+for\s+(?:your\s+)?(?:rent|payment|renewing)|rent\s+(?:paid|extended|renewed)|lease\s+(?:paid|extended|renewed)|paid\s+for|extended\s+(?:by|for|until)|renewed\s+(?:by|for|until)|added\s+\d+\s+(?:week|day|month)|credited)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val DURATION_COMPONENT_REGEX = Regex(
        """(\d{1,3})\s*(weeks?|wks?|w|days?|d|months?|mos?|hours?|hrs?|h|minutes?|mins?)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val ISO_DATETIME_REGEX = Regex(
        """\b(\d{4}-\d{2}-\d{2})[T\s](\d{2}:\d{2})(?::(\d{2}))?\s*(?:UTC|SLT|Z)?\b""",
        RegexOption.IGNORE_CASE,
    )

    private val ISO_DATE_ONLY_REGEX = Regex("""\b(\d{4}-\d{2}-\d{2})\b""")

    private val LINDEN_AMOUNT_REGEX = Regex("""L\$\s*([0-9][0-9,]*)""", RegexOption.IGNORE_CASE)

    /**
     * Parses an incoming `ImDialog.MESSAGE_FROM_OBJECT` or `ImDialog.FROM_TASK_AS_ALERT` message.
     *
     * Returns `null` unless the sender name or message text matches recognized rental context
     * AND contains either an expiry warning or renewal/receipt cue, avoiding false positives on
     * ordinary scripted object chat.
     */
    fun parseObjectMessage(
        senderId: UUID?,
        senderName: String,
        text: String,
        source: RentalDetectionSource,
        currentRegionName: String = "",
        nowMs: Long = System.currentTimeMillis(),
        fallbackX: Int = SlurlParser.DEFAULT_X,
        fallbackY: Int = SlurlParser.DEFAULT_Y,
        fallbackZ: Int = SlurlParser.DEFAULT_Z,
    ): DetectedRentalSignal? {
        val cleanText = text.trim()
        val cleanSender = senderName.trim()
        if (cleanText.isEmpty()) return null

        val combined = if (cleanSender.isNotEmpty()) "$cleanSender\n$cleanText" else cleanText
        val hasRentalContext = VENDOR_OR_RENTAL_CONTEXT_REGEX.containsMatchIn(combined)
        if (!hasRentalContext) return null

        val hasExpiryCue = EXPIRY_INTENT_REGEX.containsMatchIn(cleanText)
        val hasRenewalCue = RENEWAL_INTENT_REGEX.containsMatchIn(cleanText)
        if (!hasExpiryCue && !hasRenewalCue) return null

        val kind = when {
            hasRenewalCue && !hasExpiryCue -> RentalNoticeKind.RECEIPT_OR_RENEWAL
            hasExpiryCue -> RentalNoticeKind.EXPIRY_WARNING
            else -> RentalNoticeKind.RECEIPT_OR_RENEWAL
        }

        val durationMs = parseRelativeDurationMs(cleanText)
        val explicitExpiryMs = parseExplicitDateUtcMs(cleanText)
        val estimatedExpiryMs = when {
            durationMs != null && durationMs > 0L -> nowMs + durationMs
            explicitExpiryMs != null && explicitExpiryMs > nowMs -> explicitExpiryMs
            else -> null
        }

        val estimatedCycleDays = when {
            durationMs != null && durationMs >= MS_PER_DAY && kind == RentalNoticeKind.RECEIPT_OR_RENEWAL ->
                ((durationMs + MS_PER_DAY / 2) / MS_PER_DAY).toInt().coerceIn(1, 365)

            else -> null
        }

        val inlineDest = SlurlParser.extractInlineLinks(cleanText).firstNotNullOfOrNull { link ->
            when (val action = link.action) {
                is ViewerUriAction.Teleport -> action.destination
                is ViewerUriAction.WorldMap -> action.destination
                else -> null
            }
        }
        val region = inlineDest?.region?.trim().orEmpty().ifBlank { currentRegionName.trim() }
        val x = inlineDest?.x ?: fallbackX.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val y = inlineDest?.y ?: fallbackY.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val z = inlineDest?.z ?: fallbackZ.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val slurl = if (region.isNotBlank()) {
            formatCanonicalSlurl(region, x, y, z, inlineDest?.gridHost)
        } else {
            ""
        }

        val amountLinden = LINDEN_AMOUNT_REGEX.find(cleanText)
            ?.groupValues
            ?.getOrNull(1)
            ?.replace(",", "")
            ?.toIntOrNull()
            ?.takeIf { it > 0 }

        return DetectedRentalSignal(
            source = source,
            kind = kind,
            rentBoxId = senderId?.takeIf { it != UUID(0L, 0L) },
            rentBoxName = cleanSender.ifBlank { "Rental Box" },
            regionName = region,
            localX = x,
            localY = y,
            localZ = z,
            slurl = slurl,
            estimatedExpiryUtcMs = estimatedExpiryMs,
            estimatedCycleDays = estimatedCycleDays,
            amountLinden = amountLinden,
            rawMessage = cleanText,
            detectedAtUtcMs = nowMs,
        )
    }

    /**
     * Inspects a confirmed outgoing non-resident [PaymentNotice] for rental box indicators.
     *
     * Returns `null` for incoming, unconfirmed, or resident-to-resident payments, or when no
     * rental indicator is present in the target name, description, or simulator message.
     */
    fun parseConfirmedPayment(
        notice: PaymentNotice,
        currentRegionName: String = "",
        localX: Int = SlurlParser.DEFAULT_X,
        localY: Int = SlurlParser.DEFAULT_Y,
        localZ: Int = SlurlParser.DEFAULT_Z,
        gridHost: String? = null,
    ): DetectedRentalSignal? {
        if (notice.direction != PaymentDirection.OUTGOING) return null
        if (notice.status != PaymentStatus.CONFIRMED) return null
        if (notice.isResident) return null
        if (notice.amount <= 0) return null

        val combined = buildString {
            append(notice.targetName)
            if (notice.description.isNotBlank()) {
                append(' ')
                append(notice.description)
            }
            if (notice.simulatorMessage.isNotBlank()) {
                append(' ')
                append(notice.simulatorMessage)
            }
        }
        if (!VENDOR_OR_RENTAL_CONTEXT_REGEX.containsMatchIn(combined)) return null

        val nowMs = notice.timestampMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val durationMs = parseRelativeDurationMs(combined)
        val cycleDays = if (durationMs != null && durationMs >= MS_PER_DAY) {
            ((durationMs + MS_PER_DAY / 2) / MS_PER_DAY).toInt().coerceIn(1, 365)
        } else {
            DEFAULT_WEEKLY_CYCLE_DAYS
        }
        val estimatedExpiryMs = nowMs + cycleDays * MS_PER_DAY
        val region = currentRegionName.trim()
        val cx = localX.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val cy = localY.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val cz = localZ.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val slurl = if (region.isNotBlank()) formatCanonicalSlurl(region, cx, cy, cz, gridHost) else ""

        return DetectedRentalSignal(
            source = RentalDetectionSource.PAYMENT,
            kind = RentalNoticeKind.RECEIPT_OR_RENEWAL,
            rentBoxId = notice.targetId?.takeIf { it != UUID(0L, 0L) },
            rentBoxName = notice.targetName.trim().ifBlank { "Rental Box" },
            ownerName = notice.ownerName?.trim()?.takeIf { it.isNotEmpty() },
            regionName = region,
            localX = cx,
            localY = cy,
            localZ = cz,
            slurl = slurl,
            estimatedExpiryUtcMs = estimatedExpiryMs,
            estimatedCycleDays = cycleDays,
            amountLinden = notice.amount,
            rawMessage = notice.simulatorMessage.ifBlank { notice.description },
            detectedAtUtcMs = nowMs,
        )
    }

    /** Parses compound relative durations such as `2 days, 4 hours` or `1 week` into milliseconds. */
    fun parseRelativeDurationMs(text: String): Long? {
        var totalMs = 0L
        var matchedAny = false
        for (match in DURATION_COMPONENT_REGEX.findAll(text)) {
            val value = match.groupValues[1].toLongOrNull() ?: continue
            if (value <= 0L) continue
            val unit = match.groupValues[2].lowercase()
            val unitMs = when {
                unit.startsWith("mo") -> 30L * MS_PER_DAY
                unit.startsWith("w") -> 7L * MS_PER_DAY
                unit.startsWith("d") -> MS_PER_DAY
                unit.startsWith("h") -> MS_PER_HOUR
                unit.startsWith("m") -> MS_PER_MINUTE
                else -> 0L
            }
            if (unitMs > 0L) {
                totalMs += value * unitMs
                matchedAny = true
            }
        }
        return if (matchedAny && totalMs > 0L) totalMs else null
    }

    private fun parseExplicitDateUtcMs(text: String): Long? {
        ISO_DATETIME_REGEX.find(text)?.let { match ->
            val datePart = match.groupValues[1]
            val timePart = match.groupValues[2]
            val secPart = match.groupValues[3].ifBlank { "00" }
            val parsed = runCatching {
                LocalDateTime.parse(
                    "${datePart}T$timePart:$secPart",
                    DateTimeFormatter.ISO_LOCAL_DATE_TIME,
                ).toInstant(ZoneOffset.UTC).toEpochMilli()
            }.getOrNull()
            if (parsed != null) return parsed
        }
        ISO_DATE_ONLY_REGEX.find(text)?.let { match ->
            val parsed = runCatching {
                LocalDate.parse(match.groupValues[1], DateTimeFormatter.ISO_LOCAL_DATE)
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun formatCanonicalSlurl(
        regionName: String,
        x: Int,
        y: Int,
        z: Int,
        gridHost: String?,
    ): String {
        val encodedRegion = regionName.trim().replace(" ", "%20")
        val normalizedHost = gridHost?.trim()?.takeIf { it.isNotEmpty() }
        val isAgni = normalizedHost == null || SlurlParser.matchKnownGridKey(normalizedHost) == "agni"
        return if (isAgni) {
            "secondlife://$encodedRegion/$x/$y/$z"
        } else {
            "hop://$normalizedHost/$encodedRegion/$x/$y/$z"
        }
    }
}
