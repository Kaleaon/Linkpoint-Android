package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Renders the live **PINNED CONTROLS** section at the top of [QuickPrefsDrawer] in normal mode.
 */
@Composable
internal fun PinnedQuickPrefsSection(
    host: ViewerHost,
    pinnedControls: List<QuickPrefsPinnedControl>,
    modifier: Modifier = Modifier,
    developerModeEnabled: Boolean = false,
) {
    val resolved = QuickPrefsCatalog.visiblePinnedControls(
        pinnedControls = pinnedControls,
        developerModeEnabled = developerModeEnabled,
    )
    if (resolved.isEmpty()) return

    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
    val controlCap = runtimePolicy.capabilities
    val activeGovernorBudget = runtimePolicy.governorBudget

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_prefs_pinned_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        AdaptiveCompactEntityHeader(
            title = {
                ThemedSectionTitle(stringResource(R.string.world_quick_prefs_edit_pinned_header))
            },
            trailing = {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = resolved.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                    )
                }
            },
        )

        for ((pinned, entry) in resolved) {
            val label = pinned.customLabel ?: stringResource(entry.titleRes)
            when (val spec = entry.control) {
                is QuickPrefsControlSpec.Toggle -> {
                    val state = spec.readState(host)
                    ThemedSwitchRow(
                        title = label,
                        summary = state.summary,
                        checked = state.checked,
                        enabled = state.enabled,
                        onCheckedChange = { checked -> spec.write(host, checked) },
                        titleAccessory = state.badgeLabel?.let { badgeLabel ->
                            { BackendCapabilityBadge(badgeLabel) }
                        },
                        modifier = Modifier.testTag("quick_prefs_pinned_${pinned.prefKey}"),
                    )
                }

                is QuickPrefsControlSpec.Slider -> {
                    val bounds = pinned.resolveSliderBounds(
                        defaultMin = spec.defaultMin,
                        defaultMax = spec.defaultMax,
                        defaultStep = spec.defaultStep,
                    )
                    val rawValue = spec.readValue(host).coerceIn(bounds.min, bounds.max)
                    val activeLocale = LocalConfiguration.current.locales.get(0)
                        ?: LocaleFormatters.defaultLocale()
                    val policyState = spec.readPolicyState?.invoke(
                        host,
                        rawValue,
                        controlCap,
                        activeGovernorBudget,
                        activeLocale,
                    )
                    ThemedLabeledSlider(
                        label = label,
                        summary = policyState?.summary,
                        value = rawValue,
                        onValueChange = { incoming ->
                            val snapped = snapToStep(
                                value = incoming,
                                min = bounds.min,
                                max = bounds.max,
                                step = bounds.step,
                            )
                            spec.writeValue(host, snapped)
                        },
                        valueRange = bounds.min..bounds.max,
                        unit = spec.unit,
                        precisionStep = bounds.step,
                        valueFormatter = { value ->
                            if (abs(value - rawValue) < 1e-4f && policyState?.effectiveValueLabel != null) {
                                policyState.effectiveValueLabel
                            } else {
                                spec.valueFormatter(value, activeLocale)
                            }
                        },
                        titleAccessory = policyState?.badgeLabel?.let { badgeLabel ->
                            {
                                BackendCapabilityBadge(
                                    label = badgeLabel,
                                    modifier = Modifier.testTag("quick_prefs_pinned_${pinned.prefKey}_governor_badge"),
                                    mergeSemantics = true,
                                )
                            }
                        },
                        sliderModifier = Modifier.testTag("quick_prefs_pinned_${pinned.prefKey}"),
                    )
                }

                is QuickPrefsControlSpec.SegmentedChoice -> {
                    val state = spec.readState?.invoke(host)
                        ?: QuickPrefsChoiceState(selectedId = spec.readSelectedId(host))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_prefs_pinned_${pinned.prefKey}"),
                        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            state.badgeLabel?.let { badgeLabel ->
                                BackendCapabilityBadge(
                                    label = badgeLabel,
                                    modifier = Modifier.testTag("quick_prefs_pinned_${pinned.prefKey}_governor_badge"),
                                    mergeSemantics = true,
                                )
                            }
                        }
                        val entries = spec.options.map { option ->
                            SubViewEntry(
                                id = option.id,
                                label = option.label ?: stringResource(option.labelRes),
                            )
                        }
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = state.selectedId,
                            onSelect = { id -> spec.writeSelectedId(host, id) },
                            compact = true,
                            hideOnLcars = false,
                            enabledProvider = { entry -> state.isOptionEnabled?.invoke(entry.id) ?: state.enabled },
                            testTagProvider = { entry -> "quick_prefs_pinned_${pinned.prefKey}_${entry.id}" },
                        )
                        state.summary?.let { summaryText ->
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun snapToStep(
    value: Float,
    min: Float,
    max: Float,
    step: Float,
): Float {
    val clamped = value.coerceIn(min, max)
    if (!step.isFinite() || step <= 0f) return clamped
    val steps = ((clamped - min) / step).roundToInt()
    return (min + steps * step).coerceIn(min, max)
}
