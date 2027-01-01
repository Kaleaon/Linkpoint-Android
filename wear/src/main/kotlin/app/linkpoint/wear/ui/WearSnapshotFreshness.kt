package app.linkpoint.wear.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import app.linkpoint.wear.R

/**
 * Canonical snapshot freshness tiers matching `wearable-component-states.v1.json`.
 */
enum class WearSnapshotFreshnessTier {
    EMPTY,
    FRESH,
    AGING,
    STALE,
}

/**
 * Pure snapshot freshness evaluation result derived from `WearPresenceSnapshot.updatedAtMs`.
 */
@Immutable
data class WearSnapshotFreshness(
    val tier: WearSnapshotFreshnessTier,
    val ageMs: Long,
) {
    val showStaleBadge: Boolean
        get() = tier == WearSnapshotFreshnessTier.STALE
}

internal const val WEAR_SNAPSHOT_FRESH_MAX_AGE_MS: Long = 60_000L
internal const val WEAR_SNAPSHOT_AGING_MAX_AGE_MS: Long = 300_000L
private const val MILLIS_PER_MINUTE: Long = 60_000L
private const val MILLIS_PER_HOUR: Long = 3_600_000L
private const val MILLIS_PER_DAY: Long = 86_400_000L

/**
 * Maps `updatedAtMs` against [nowMs] into [WearSnapshotFreshnessTier]:
 * - `EMPTY` when `updatedAtMs <= 0L`
 * - `FRESH` when age is in `0..60_000L` (negative clock skew clamps to `0L`)
 * - `AGING` when age is in `60_001L..300_000L`
 * - `STALE` when age is `> 300_000L`
 */
fun evaluateWearSnapshotFreshness(
    updatedAtMs: Long,
    nowMs: Long = System.currentTimeMillis(),
): WearSnapshotFreshness {
    if (updatedAtMs <= 0L) {
        return WearSnapshotFreshness(
            tier = WearSnapshotFreshnessTier.EMPTY,
            ageMs = 0L,
        )
    }
    val ageMs = (nowMs - updatedAtMs).coerceAtLeast(0L)
    val tier = when {
        ageMs <= WEAR_SNAPSHOT_FRESH_MAX_AGE_MS -> WearSnapshotFreshnessTier.FRESH
        ageMs <= WEAR_SNAPSHOT_AGING_MAX_AGE_MS -> WearSnapshotFreshnessTier.AGING
        else -> WearSnapshotFreshnessTier.STALE
    }
    return WearSnapshotFreshness(tier = tier, ageMs = ageMs)
}

internal fun formatWearSnapshotAge(context: Context, ageMs: Long): String {
    val safeAgeMs = ageMs.coerceAtLeast(0L)
    return when {
        safeAgeMs >= MILLIS_PER_DAY -> {
            val days = (safeAgeMs / MILLIS_PER_DAY).coerceAtLeast(1L).toInt()
            context.getString(R.string.wear_freshness_age_days, days)
        }

        safeAgeMs >= MILLIS_PER_HOUR -> {
            val hours = (safeAgeMs / MILLIS_PER_HOUR).coerceAtLeast(1L).toInt()
            context.getString(R.string.wear_freshness_age_hours, hours)
        }

        else -> {
            val minutes = (safeAgeMs / MILLIS_PER_MINUTE).coerceAtLeast(1L).toInt()
            context.getString(R.string.wear_freshness_age_minutes, minutes)
        }
    }
}

@Composable
internal fun formatWearSnapshotAge(ageMs: Long): String {
    val safeAgeMs = ageMs.coerceAtLeast(0L)
    return when {
        safeAgeMs >= MILLIS_PER_DAY -> {
            val days = (safeAgeMs / MILLIS_PER_DAY).coerceAtLeast(1L).toInt()
            stringResource(R.string.wear_freshness_age_days, days)
        }

        safeAgeMs >= MILLIS_PER_HOUR -> {
            val hours = (safeAgeMs / MILLIS_PER_HOUR).coerceAtLeast(1L).toInt()
            stringResource(R.string.wear_freshness_age_hours, hours)
        }

        else -> {
            val minutes = (safeAgeMs / MILLIS_PER_MINUTE).coerceAtLeast(1L).toInt()
            stringResource(R.string.wear_freshness_age_minutes, minutes)
        }
    }
}

internal fun formatWearSnapshotFreshnessCue(
    context: Context,
    freshness: WearSnapshotFreshness,
): String? = when (freshness.tier) {
    WearSnapshotFreshnessTier.EMPTY -> null

    WearSnapshotFreshnessTier.FRESH -> context.getString(R.string.wear_freshness_fresh)

    WearSnapshotFreshnessTier.AGING ->
        context.getString(R.string.wear_freshness_aging, formatWearSnapshotAge(context, freshness.ageMs))

    WearSnapshotFreshnessTier.STALE ->
        context.getString(R.string.wear_freshness_stale, formatWearSnapshotAge(context, freshness.ageMs))
}

@Composable
internal fun formatWearSnapshotFreshnessCue(freshness: WearSnapshotFreshness): String? = when (freshness.tier) {
    WearSnapshotFreshnessTier.EMPTY -> null

    WearSnapshotFreshnessTier.FRESH -> stringResource(R.string.wear_freshness_fresh)

    WearSnapshotFreshnessTier.AGING ->
        stringResource(R.string.wear_freshness_aging, formatWearSnapshotAge(freshness.ageMs))

    WearSnapshotFreshnessTier.STALE ->
        stringResource(R.string.wear_freshness_stale, formatWearSnapshotAge(freshness.ageMs))
}
