package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeLayoutPack
import app.linkpoint.viewer.locale.AppLanguage
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.themedAudioSelectable
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

/**
 * Reusable searchable language picker rendered inside a [ThemedBottomSheet], shared between
 * the `LoginScreen` top-bar globe pill and the `SettingsScreen` Language panel.
 *
 * Every supported language row renders its native autonym regardless of the active UI locale
 * so users can always recover from an unfamiliar language.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagePickerSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val activeLayout by host.activeLayoutPack.collectAsStateWithLifecycle()
    val selectedTag by host.appLanguageTag.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val activeLocale = remember(configuration) {
        configuration.locales.get(0) ?: Locale.getDefault()
    }
    val systemLocale = remember(context, configuration) {
        AppLocaleController.resolveSystemLocale(context)
    }
    val systemDefaultLabel = stringResource(FeatureSettingsR.string.settings_language_system_default)
    val systemNativeName = remember(systemLocale) { AppLanguages.systemDefaultNativeName(systemLocale) }
    val (showSystemDefault, filteredLanguages) = remember(query, systemDefaultLabel, systemLocale, activeLocale) {
        AppLanguages.filter(
            query = query,
            systemDefaultLabel = systemDefaultLabel,
            systemLocale = systemLocale,
            displayLocale = activeLocale,
        )
    }

    val rawTitle = stringResource(FeatureSettingsR.string.settings_language_title)
    val sheetTitle = SettingsThemeStyle.formatTitle(
        rawTitle,
        activeLayout,
    )

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = rawTitle,
        onClose = onDismiss,
        closeTestTag = "language_sheet_close",
        closeContentDescription = stringResource(FeatureSettingsR.string.settings_language_close_cd),
        playHeaderCloseSound = false,
        sheetState = sheetState,
        paneTitleText = sheetTitle,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 96.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val effectiveMaxWidth = effectiveResponsiveMaxWidth(640.dp, LocalLinkpointLook.current.measure)
        val pickerEntries = remember(showSystemDefault, filteredLanguages) {
            buildList<LanguagePickerEntry> {
                if (showSystemDefault) {
                    add(LanguagePickerEntry.SystemDefault)
                }
                for (language in filteredLanguages) {
                    add(LanguagePickerEntry.Language(language))
                }
            }
        }
        Column(
            modifier = Modifier
                .widthIn(max = effectiveMaxWidth)
                .fillMaxWidth()
                .then(
                    if (unifiedScroll) {
                        Modifier
                    } else {
                        Modifier.adaptiveSheetFillHeight(bottomSheetFraction = 0.72f)
                    },
                )
                .testTag("language_picker_sheet"),
        ) {
            ThemedSearchTextField(
                value = query,
                onValueChange = { query = it },
                accessibilityLabel = stringResource(FeatureSettingsR.string.settings_language_search_placeholder),
                placeholder = { Text(stringResource(FeatureSettingsR.string.settings_language_search_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { query = "" },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("language_sheet_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureSettingsR.string.settings_language_clear_search_cd),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                    .testTag("language_sheet_search"),
            )
            CompactChromeAdaptiveList(
                items = pickerEntries,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f))
                    .selectableGroup(),
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.microSpacing,
                ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                key = { entry ->
                    when (entry) {
                        LanguagePickerEntry.SystemDefault -> "language_option_system"
                        is LanguagePickerEntry.Language -> "language_option_${entry.language.tag}"
                    }
                },
                emptyContent = {
                    Text(
                        text = stringResource(FeatureSettingsR.string.settings_language_no_results, query.trim()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.sectionSpacing)
                            .testTag("language_sheet_empty"),
                    )
                },
            ) { entry ->
                when (entry) {
                    LanguagePickerEntry.SystemDefault -> {
                        LanguagePickerRow(
                            primaryLabel = systemDefaultLabel,
                            secondaryLabel = systemNativeName,
                            selected = selectedTag.isEmpty(),
                            onClick = {
                                host.setAppLanguage(AppLanguages.SYSTEM_DEFAULT_TAG)
                                onDismiss()
                            },
                            modifier = Modifier.testTag("language_option_system"),
                        )
                    }

                    is LanguagePickerEntry.Language -> {
                        val language = entry.language
                        LanguagePickerRow(
                            primaryLabel = language.nativeName,
                            secondaryLabel = language.localizedSubtitle(activeLocale),
                            selected = selectedTag.equals(language.tag, ignoreCase = true),
                            onClick = {
                                host.setAppLanguage(language.tag)
                                onDismiss()
                            },
                            modifier = Modifier.testTag("language_option_${language.tag}"),
                        )
                    }
                }
            }
        }
    }
}

private sealed interface LanguagePickerEntry {
    data object SystemDefault : LanguagePickerEntry
    data class Language(val language: AppLanguage) : LanguagePickerEntry
}

@Composable
private fun LanguagePickerRow(
    primaryLabel: String,
    secondaryLabel: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val rowBg = if (selected) {
        cs.themedSurfaceTint(
            tint = cs.secondary,
            alpha = 0.10f,
            opaqueFallback = cs.surfaceContainerHigh,
        )
    } else {
        Color.Transparent
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(LocalLinkpointLook.current.tileShape)
            .background(rowBg)
            .themedAudioSelectable(
                shape = LocalLinkpointLook.current.tileShape,
                drawBorder = false,
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = primaryLabel,
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!secondaryLabel.isNullOrBlank()) {
                Text(
                    text = secondaryLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = LinkpointIcons.Status.Confirm,
                contentDescription = viewerStringResource("settings_language_selected_cd", "Selected"),
                tint = cs.secondary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
