package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.PreparedInventoryQuery
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SearchHighlightColors
import app.linkpoint.viewer.ui.components.ThemedChip
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

private val ZERO_UUID = UUID(0L, 0L)

/** Hidden-field match cue shown in an item subtitle when the query matched creator or UUID. */
sealed class InventoryHiddenFieldMatchCue {
    data class Creator(
        val creatorName: String,
    ) : InventoryHiddenFieldMatchCue()

    data class Uuid(
        val matchedUuid: String,
    ) : InventoryHiddenFieldMatchCue()
}

/**
 * Returns an [AnnotatedString] with all non-overlapping case-insensitive occurrences of [query]
 * inside [text] styled using contrast-verified [highlightColors].
 */
fun buildInventorySearchHighlightedText(
    text: String,
    query: String,
    highlightColors: SearchHighlightColors,
    useActiveStyle: Boolean = false,
): AnnotatedString {
    val trimmed = query.trim()
    if (trimmed.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    val ranges = findCaseInsensitiveMatchRanges(text, trimmed)
    if (ranges.isEmpty()) return AnnotatedString(text)
    val spanStyle = highlightSpanStyle(highlightColors, useActiveStyle)
    return buildAnnotatedString {
        append(text)
        for (range in ranges) {
            addStyle(style = spanStyle, start = range.first, end = range.last + 1)
        }
    }
}

/**
 * Builds an inventory item subtitle as an [AnnotatedString], highlighting matched substrings only
 * inside the optional [description] segment (when [highlightDescription] is true) and the optional
 * [hiddenMatchCueText] segment (e.g. `Creator: Alice` or `UUID: 1234…`).
 */
fun buildInventorySubtitleWithHighlights(
    baseSubtitle: String,
    description: String?,
    hiddenMatchCueText: String?,
    query: String,
    highlightDescription: Boolean,
    highlightColors: SearchHighlightColors,
    useActiveStyle: Boolean = false,
): AnnotatedString {
    val trimmed = query.trim()
    val hasDescription = !description.isNullOrBlank()
    val hasCue = !hiddenMatchCueText.isNullOrBlank()
    if (!hasDescription && !hasCue) {
        return AnnotatedString(baseSubtitle)
    }
    val spanStyle = if (trimmed.isNotEmpty()) highlightSpanStyle(highlightColors, useActiveStyle) else null
    return buildAnnotatedString {
        append(baseSubtitle)
        if (hasDescription) {
            if (length > 0) append(" · ")
            val descStart = length
            append(description)
            if (highlightDescription && spanStyle != null) {
                for (range in findCaseInsensitiveMatchRanges(description, trimmed)) {
                    addStyle(style = spanStyle, start = descStart + range.first, end = descStart + range.last + 1)
                }
            }
        }
        if (hasCue) {
            if (length > 0) append(" · ")
            val cueStart = length
            append(hiddenMatchCueText)
            if (spanStyle != null) {
                for (range in findCaseInsensitiveMatchRanges(hiddenMatchCueText, trimmed)) {
                    addStyle(style = spanStyle, start = cueStart + range.first, end = cueStart + range.last + 1)
                }
            }
        }
    }
}

/**
 * Determines whether a compact hidden-field match cue (`Creator: ...` or `UUID: ...`) should be
 * appended to the item subtitle for [item] (and its resolved `AT_LINK` target [resolved]).
 */
fun resolveInventoryHiddenFieldMatchCue(
    item: InventoryItem,
    resolved: InventoryItem,
    query: String,
    scope: InventorySearchScope,
    knownNames: Map<UUID, String>,
): InventoryHiddenFieldMatchCue? {
    val prepared = PreparedInventoryQuery.from(query)
    if (prepared.isEmpty) return null
    val trimmed = prepared.trimmed

    fun matchedCreatorName(): String? {
        if (knownNames.isEmpty()) return null
        if (item.creatorId != ZERO_UUID) {
            val directName = knownNames[item.creatorId]
            if (directName != null && directName.contains(trimmed, ignoreCase = true)) {
                return directName
            }
        }
        if (resolved !== item && resolved.creatorId != ZERO_UUID) {
            val resolvedName = knownNames[resolved.creatorId]
            if (resolvedName != null && resolvedName.contains(trimmed, ignoreCase = true)) {
                return resolvedName
            }
        }
        return null
    }

    fun matchedUuidString(): String? {
        if (!prepared.canMatchUuid) return null
        fun firstUuidMatch(candidate: InventoryItem): String? {
            if (candidate.id != ZERO_UUID && prepared.matchesUuid(candidate.id)) {
                return candidate.id.toString()
            }
            val assetId = candidate.assetId
            if (assetId != null && assetId != ZERO_UUID && prepared.matchesUuid(assetId)) {
                return assetId.toString()
            }
            if (candidate.creatorId != ZERO_UUID && prepared.matchesUuid(candidate.creatorId)) {
                return candidate.creatorId.toString()
            }
            return null
        }
        return firstUuidMatch(item) ?: if (resolved !== item) firstUuidMatch(resolved) else null
    }

    return when (scope) {
        InventorySearchScope.NAME,
        InventorySearchScope.DESCRIPTION,
        -> null

        InventorySearchScope.CREATOR -> matchedCreatorName()?.let { InventoryHiddenFieldMatchCue.Creator(it) }

        InventorySearchScope.UUID -> matchedUuidString()?.let { InventoryHiddenFieldMatchCue.Uuid(it) }

        InventorySearchScope.ALL -> {
            val visibleMatched =
                item.name.contains(trimmed, ignoreCase = true) ||
                    item.description.contains(trimmed, ignoreCase = true) ||
                    (
                        resolved !== item &&
                            (
                                resolved.name.contains(trimmed, ignoreCase = true) ||
                                    resolved.description.contains(trimmed, ignoreCase = true)
                                )
                        )
            if (visibleMatched) {
                null
            } else {
                matchedCreatorName()?.let { InventoryHiddenFieldMatchCue.Creator(it) }
                    ?: matchedUuidString()?.let { InventoryHiddenFieldMatchCue.Uuid(it) }
            }
        }
    }
}

private fun highlightSpanStyle(
    highlightColors: SearchHighlightColors,
    useActiveStyle: Boolean,
): SpanStyle = if (useActiveStyle) {
    SpanStyle(
        background = highlightColors.activeBackground,
        color = highlightColors.activeForeground,
        fontWeight = FontWeight.SemiBold,
    )
} else {
    SpanStyle(
        background = highlightColors.inactiveBackground,
        color = highlightColors.inactiveForeground,
        fontWeight = FontWeight.SemiBold,
    )
}

private fun findCaseInsensitiveMatchRanges(
    text: String,
    trimmedQuery: String,
): List<IntRange> {
    if (trimmedQuery.isEmpty() || text.length < trimmedQuery.length) return emptyList()
    val result = ArrayList<IntRange>()
    var index = text.indexOf(trimmedQuery, startIndex = 0, ignoreCase = true)
    while (index >= 0) {
        val endInclusive = index + trimmedQuery.length - 1
        val _ = result.add(index..endInclusive)
        index = text.indexOf(trimmedQuery, startIndex = endInclusive + 1, ignoreCase = true)
    }
    return result
}

private fun InventorySearchScope.labelRes(): Int = when (this) {
    InventorySearchScope.ALL -> FeatureInventoryR.string.inventory_search_scope_all
    InventorySearchScope.NAME -> FeatureInventoryR.string.inventory_search_scope_name
    InventorySearchScope.DESCRIPTION -> FeatureInventoryR.string.inventory_search_scope_description
    InventorySearchScope.CREATOR -> FeatureInventoryR.string.inventory_search_scope_creator
    InventorySearchScope.UUID -> FeatureInventoryR.string.inventory_search_scope_uuid
}

/**
 * Horizontal strip of five accessible (>= 48dp touch height) search scope chips (`All`, `Name`,
 * `Description`, `Creator`, `UUID`) displayed below the inventory search bar when active.
 */
@Composable
fun InventorySearchScopeChipStrip(
    selectedScope: InventorySearchScope,
    enabled: Boolean,
    onSelectScope: (InventorySearchScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val itemSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    FocusableHorizontalStrip(
        scrollState = scrollState,
        modifier = modifier
            .fillMaxWidth()
            .testTag("inventory_search_scope_strip"),
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointDensity.current.microSpacing,
            vertical = 2.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (scope in InventorySearchScope.entries) {
            val isSelected = scope == selectedScope
            ThemedChip(
                label = stringResource(scope.labelRes()),
                onClick = { onSelectScope(scope) },
                icon = if (isSelected) LinkpointIcons.Status.Confirm else null,
                active = isSelected,
                selected = isSelected,
                enabled = enabled,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .stripFocusableItem()
                    .testTag("inventory_search_scope_${scope.name.lowercase()}"),
            )
        }
    }
}
