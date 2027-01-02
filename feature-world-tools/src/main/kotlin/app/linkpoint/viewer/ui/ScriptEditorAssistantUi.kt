package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.linkpoint.core.script.ScriptCompletionItem
import app.linkpoint.core.script.ScriptSignatureHint
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Compact toolbar pill displaying the current offline lint diagnostic status:
 * syntax error (red), Lag Health warning (amber), or clean (green).
 * Tapping toggles the local diagnostics list in `lsl_status_banner`.
 */
@Composable
fun ScriptLintStatusBadge(
    errorCount: Int,
    warningCount: Int,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val badgeGap = (layout.look.gap * 0.5f).coerceAtLeast(4.dp)
    val hasErrors = errorCount > 0
    val hasWarnings = warningCount > 0
    val badgeText = when {
        hasErrors && hasWarnings -> {
            val errPart = pluralStringResource(FeatureWorldToolsR.plurals.world_lsl_script_editor_lint_issues, errorCount, errorCount)
            val warnPart = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lint_badge_lag_health, warningCount)
            stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lint_badge_errors_and_warnings, errPart, warnPart)
        }

        hasErrors -> pluralStringResource(FeatureWorldToolsR.plurals.world_lsl_script_editor_lint_issues, errorCount, errorCount)

        hasWarnings -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lint_badge_lag_health, warningCount)

        else -> stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_badge_clean", "No issues"))
    }
    val cdText = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_lint_badge_cd, badgeText)
    val containerColor = when {
        hasErrors -> cs.errorContainer
        else -> cs.surfaceContainerHigh
    }
    val contentColor = when {
        hasErrors -> cs.onErrorContainer
        hasWarnings -> lp.warn
        else -> lp.ok
    }
    val borderColor = when {
        hasErrors -> cs.error
        hasWarnings -> lp.warn
        else -> cs.outlineVariant
    }
    val icon = when {
        hasErrors -> LinkpointIcons.Status.BadgeAlert
        hasWarnings -> LinkpointIcons.Status.Warning
        else -> LinkpointIcons.Status.Confirm
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(look.badgeShape)
            .themedAudioClickable(
                shape = look.badgeShape,
                drawBorder = false,
                role = Role.Button,
                onClickLabel = cdText,
                onClick = onClick,
            )
            .semantics { contentDescription = cdText }
            .testTag("lsl_lint_badge"),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = look.badgeShape,
            containerColor = containerColor,
            contentColor = contentColor,
            useDefaultBorder = expanded || !hasErrors,
            borderColor = borderColor,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(badgeGap),
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * One-line monospace parameter signature bar docked above the autocomplete strip whenever the
 * cursor is inside a recognized LSL or SLua built-in function call.
 */
@Composable
fun ScriptSignatureHintBar(
    hint: ScriptSignatureHint,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val monoFont = LocalLinkpointLook.current.monoFontFamily
    val formattedSignature = remember(hint) {
        val paramsJoined = hint.params.joinToString(", ") { it.format(hint.language) }
        "${hint.functionName}($paramsJoined)"
    }
    val cdText = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_signature_hint_cd, formattedSignature)
    val annotated = remember(hint, cs.primary, cs.onSurfaceVariant) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = cs.onSurfaceVariant)) {
                append(hint.functionName)
                append('(')
            }
            hint.params.forEachIndexed { idx, param ->
                if (idx > 0) {
                    withStyle(SpanStyle(color = cs.onSurfaceVariant)) {
                        append(", ")
                    }
                }
                val isActive = idx == hint.activeParamIndex
                withStyle(
                    SpanStyle(
                        color = if (isActive) cs.primary else cs.onSurfaceVariant,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                ) {
                    append(param.format(hint.language))
                }
            }
            withStyle(SpanStyle(color = cs.onSurfaceVariant)) {
                append(')')
            }
        }
    }

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerLow)
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing)
            .semantics(mergeDescendants = true) { contentDescription = cdText }
            .testTag("lsl_signature_hint_bar"),
    ) {
        Text(
            text = annotated,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = monoFont),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Horizontally scrollable monospace autocomplete chip strip docked directly above
 * [ScriptSymbolAccessoryBar].
 */
@Composable
fun ScriptAutocompleteStrip(
    suggestions: List<ScriptCompletionItem>,
    onSelectSuggestion: (ScriptCompletionItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val chipGap = (layout.look.gap * 0.75f).coerceAtLeast(6.dp)
    val monoFont = look.monoFontFamily

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.surfaceContainer)
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("lsl_autocomplete_bar"),
        horizontalArrangement = Arrangement.spacedBy(chipGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(items = suggestions, key = { "${it.kind.name}:${it.displayName}" }) { item ->
            val insertCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_symbol_insert_cd, item.displayName)
            ThemedSurface(
                onClick = { onSelectSuggestion(item) },
                role = ThemedSurfaceRole.CARD,
                shape = LocalLinkpointLook.current.tileShape,
                containerColor = cs.surfaceContainerHigh,
                contentColor = cs.onSurface,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(LocalLinkpointLook.current.tileShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = insertCd
                        onClick(label = insertCd, action = null)
                    }
                    .testTag("lsl_completion_${item.displayName}"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        ),
                        vertical = LocalLinkpointDensity.current.compactSpacing,
                    ),
                ) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = monoFont,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
