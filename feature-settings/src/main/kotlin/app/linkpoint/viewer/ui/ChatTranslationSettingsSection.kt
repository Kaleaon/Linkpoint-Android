package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.ChatTranslationLanguage
import app.linkpoint.core.chat.LanguagePackDownloadState
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.Locale

fun filterAndSortTranslationLanguages(
    query: String,
    locale: Locale = Locale.getDefault(),
): List<ChatTranslationLanguage> {
    val q = query.trim().lowercase(locale)
    val matching = if (q.isEmpty()) {
        SupportedTranslationLanguages.all
    } else {
        SupportedTranslationLanguages.all.filter { lang ->
            lang.localizedDisplayName(locale).lowercase(locale).contains(q) ||
                lang.code.lowercase(locale).contains(q)
        }
    }
    val collator = LocaleCollation.stringComparator(locale)
    return matching.sortedWith(
        Comparator { a, b ->
            val cmp = collator.compare(a.localizedDisplayName(locale), b.localizedDisplayName(locale))
            if (cmp != 0) cmp else a.code.compareTo(b.code)
        },
    )
}

fun filterAndSortOfflineLanguagePacks(
    query: String,
    downloadedModels: Set<String>,
    locale: Locale = Locale.getDefault(),
): List<ChatTranslationLanguage> {
    val q = query.trim().lowercase(locale)
    val matching = if (q.isEmpty()) {
        SupportedTranslationLanguages.all
    } else {
        SupportedTranslationLanguages.all.filter { lang ->
            lang.localizedDisplayName(locale).lowercase(locale).contains(q) ||
                lang.code.lowercase(locale).contains(q)
        }
    }
    val collator = LocaleCollation.stringComparator(locale)
    return matching.sortedWith(
        compareByDescending<ChatTranslationLanguage> { it.code in downloadedModels }
            .thenComparator { a, b ->
                val cmp = collator.compare(a.localizedDisplayName(locale), b.localizedDisplayName(locale))
                if (cmp != 0) cmp else a.code.compareTo(b.code)
            },
    )
}

/**
 * Settings panel for on-device ML Kit chat translation preferences and offline language pack
 * management (target language, local auto-translate, Wi-Fi-only downloads, download/delete packs).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTranslationSettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    val followsAppLanguage by host.chatTranslationFollowsAppLanguage.collectAsStateWithLifecycle()
    val targetLang by host.chatTranslationTargetLanguage.collectAsStateWithLifecycle()
    val localAuto by host.chatTranslationLocalAuto.collectAsStateWithLifecycle()
    val wifiOnly by host.chatTranslationWifiOnly.collectAsStateWithLifecycle()
    val downloadedModels by host.chatTranslationController.downloadedModels.collectAsStateWithLifecycle()
    val packStates by host.chatTranslationController.packDownloadStates.collectAsStateWithLifecycle()
    var showLanguagePicker by rememberSaveable { mutableStateOf(false) }
    var showPackManager by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        host.chatTranslationController.refreshDownloadedModels()
    }

    val targetDisplayName = SupportedTranslationLanguages.displayNameFor(targetLang, activeLocale)
    val targetSummaryLabel = if (followsAppLanguage) {
        viewerStringResource("settings_chat_translation_follow_app_language_summary", "Follow app language (%1\$s)", targetDisplayName)
    } else {
        targetDisplayName
    }
    val panelAccent = SettingsThemeStyle.sectionAccent(SettingsSectionRole.NOTIFICATIONS, presetGroup, cs, lp)

    ThemedToolPanel(
        title = viewerStringResource("settings_chat_translation_title", "On-Device Chat Translation"),
        subtitle = viewerPluralStringResource(
            "settings_chat_translation_subtitle",
            "Target: %1\$s · %2\$d offline pack installed",
            "Target: %1\$s · %2\$d offline packs installed",
            downloadedModels.size,
            targetSummaryLabel,
            downloadedModels.size,
        ),
        accentColor = panelAccent,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = modifier.testTag("settings_chat_translation_panel"),
    ) {
        ThemedButton(
            onClick = { showLanguagePicker = true },
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_chat_translation_target_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Locale,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("settings_chat_translation_target_action", "Target language: %1\$s", targetSummaryLabel))
        }

        ThemedSwitchRow(
            title = viewerStringResource("settings_chat_translation_local_auto_title", "Auto-translate Local Chat"),
            summary = viewerStringResource("settings_chat_translation_local_auto_summary", "Automatically translate incoming foreign-language nearby chat messages inline on device"),
            checked = localAuto,
            onCheckedChange = { host.setChatTranslationLocalAuto(it) },
            modifier = Modifier.testTag("settings_chat_translation_local_auto_switch"),
        )

        ThemedSwitchRow(
            title = viewerStringResource("settings_chat_translation_wifi_only_title", "Wi-Fi-only Language Pack Downloads"),
            summary = viewerStringResource("settings_chat_translation_wifi_only_summary", "Prompt before downloading ~30 MB offline translation models over cellular or metered connections"),
            checked = wifiOnly,
            onCheckedChange = { host.setChatTranslationWifiOnly(it) },
            modifier = Modifier.testTag("settings_chat_translation_wifi_only_switch"),
        )

        if (downloadedModels.isNotEmpty()) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = viewerStringResource("settings_chat_translation_downloaded_packs_header", "Downloaded offline packs"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        for (code in downloadedModels.sorted()) {
                            ThemedChip(
                                onClick = { showPackManager = true },
                                label = { Text(SupportedTranslationLanguages.displayNameFor(code, activeLocale)) },
                                selected = true,
                                modifier = Modifier.testTag("settings_downloaded_pack_chip_$code"),
                            )
                        }
                    }
                }
            }
        }

        ThemedButton(
            onClick = {
                host.chatTranslationController.refreshDownloadedModels()
                showPackManager = true
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_chat_translation_manage_packs_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Download,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("settings_chat_translation_manage_packs_action", "Manage Offline Language Packs"))
        }
    }

    if (showLanguagePicker) {
        TranslationTargetLanguageSheet(
            selectedCode = targetLang,
            onSelect = { code ->
                host.setChatTranslationTargetLanguage(code)
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false },
            followsAppLanguage = followsAppLanguage,
            onSelectFollowAppLanguage = {
                host.setChatTranslationTargetLanguageFollowApp()
                showLanguagePicker = false
            },
        )
    }

    if (showPackManager) {
        OfflineLanguagePacksSheet(
            downloadedModels = downloadedModels,
            packStates = packStates,
            onDownload = { code -> host.chatTranslationController.downloadLanguagePack(code) },
            onDelete = { code -> host.chatTranslationController.deleteLanguagePack(code) },
            onDismiss = { showPackManager = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslationTargetLanguageSheet(
    selectedCode: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    followsAppLanguage: Boolean = false,
    onSelectFollowAppLanguage: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, activeLocale) {
        filterAndSortTranslationLanguages(query = query, locale = activeLocale)
    }
    val resolvedAppTargetCode = SupportedTranslationLanguages.normalizeCode(activeLocale.language) ?: "en"
    val resolvedAppTargetName = SupportedTranslationLanguages.displayNameFor(resolvedAppTargetCode, activeLocale)
    val followAppLabel = viewerStringResource(
        "settings_chat_translation_follow_app_language_summary",
        "Follow app language (%1\$s)",
        resolvedAppTargetName,
    )
    val trimmedQuery = query.trim().lowercase(activeLocale)
    val showFollowAppOption = onSelectFollowAppLanguage != null && (
        trimmedQuery.isEmpty() ||
            followAppLabel.lowercase(activeLocale).contains(trimmedQuery) ||
            resolvedAppTargetCode.lowercase(activeLocale).contains(trimmedQuery)
        )
    val pickerRows = remember(showFollowAppOption, filtered) {
        buildList<TranslationTargetPickerRow>(filtered.size + if (showFollowAppOption) 1 else 0) {
            if (showFollowAppOption) add(TranslationTargetPickerRow.FollowApp)
            filtered.forEach { add(TranslationTargetPickerRow.Language(it)) }
        }
    }
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        title = title ?: viewerStringResource("settings_chat_translation_picker_title", "Target Translation Language"),
        subtitle = viewerStringResource("settings_chat_translation_picker_subtitle", "Runs privately on device via ML Kit (59 languages)"),
        onClose = onDismiss,
        scrollableBody = false,
        compactBodyHeaderReserve = 160.dp,
        modifier = Modifier.testTag("translation_language_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        ThemedSearchTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(viewerStringResource("settings_chat_translation_search_hint", "Search language or code…")) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("translation_language_search_input"),
        )
        CompactChromeAdaptiveList(
            items = pickerRows,
            key = { row ->
                when (row) {
                    TranslationTargetPickerRow.FollowApp -> "__follow_app_language__"
                    is TranslationTargetPickerRow.Language -> row.language.code
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (!isUnifiedScroll) {
                        Modifier.adaptiveSheetListHeight(
                            columnScope = this,
                            phoneMaxHeight = 360.dp,
                            useWeightOnBottomSheet = true,
                        )
                    } else {
                        Modifier
                    },
                )
                .selectableGroup()
                .testTag("translation_language_picker_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) { row ->
            when (row) {
                TranslationTargetPickerRow.FollowApp -> {
                    val followAction = onSelectFollowAppLanguage
                    if (followAction != null) {
                        ThemedButton(
                            onClick = followAction,
                            variant = if (followsAppLanguage) ThemedButtonVariant.TONAL else ThemedButtonVariant.TEXT,
                            selected = followsAppLanguage,
                            semanticsRole = Role.RadioButton,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("translation_lang_option_follow_app"),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = followAppLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (followsAppLanguage) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                                )
                                Text(
                                    text = resolvedAppTargetCode.uppercase(activeLocale),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                is TranslationTargetPickerRow.Language -> {
                    val lang = row.language
                    val isSelected = !followsAppLanguage && lang.code == selectedCode
                    ThemedButton(
                        onClick = { onSelect(lang.code) },
                        variant = if (isSelected) ThemedButtonVariant.TONAL else ThemedButtonVariant.TEXT,
                        selected = isSelected,
                        semanticsRole = Role.RadioButton,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("translation_lang_option_${lang.code}"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = lang.localizedDisplayName(activeLocale),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                            )
                            Text(
                                text = lang.code.uppercase(activeLocale),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private sealed interface TranslationTargetPickerRow {
    data object FollowApp : TranslationTargetPickerRow
    data class Language(val language: ChatTranslationLanguage) : TranslationTargetPickerRow
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineLanguagePacksSheet(
    downloadedModels: Set<String>,
    packStates: Map<String, LanguagePackDownloadState>,
    onDownload: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    var query by remember { mutableStateOf("") }
    val orderedLanguages = remember(query, downloadedModels, activeLocale) {
        filterAndSortOfflineLanguagePacks(
            query = query,
            downloadedModels = downloadedModels,
            locale = activeLocale,
        )
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        title = viewerStringResource("settings_chat_translation_packs_title", "Offline Language Packs"),
        subtitle = viewerStringResource("settings_chat_translation_packs_subtitle", "Download or delete ~30 MB on-device translation models"),
        onClose = onDismiss,
        scrollableBody = false,
        compactBodyHeaderReserve = 160.dp,
        modifier = Modifier.testTag("offline_language_packs_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedSearchTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(viewerStringResource("settings_chat_translation_search_hint", "Search language or code…")) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_packs_search_input"),
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveSheetListHeight(
                    columnScope = this,
                    phoneMaxHeight = 380.dp,
                    useWeightOnBottomSheet = true,
                )
                .testTag("offline_language_packs_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            items(orderedLanguages, key = { it.code }) { lang ->
                val isDownloaded = lang.code in downloadedModels
                val state = packStates[lang.code]
                val isDownloading = state is LanguagePackDownloadState.Downloading
                val failureMessage = (state as? LanguagePackDownloadState.Failed)?.message

                Column(modifier = Modifier.fillMaxWidth()) {
                    AdaptiveContentActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = LocalLinkpointDensity.current.microSpacing),
                        content = {
                            Column {
                                Text(
                                    text = "${lang.localizedDisplayName(activeLocale)} (${lang.code.uppercase(activeLocale)})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isDownloaded) FontWeight.SemiBold else FontWeight.Normal,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val statusText = when {
                                    isDownloading -> viewerStringResource("settings_chat_translation_pack_downloading", "Downloading…")
                                    failureMessage != null -> failureMessage
                                    isDownloaded -> viewerStringResource("settings_chat_translation_pack_downloaded", "Downloaded · Ready offline")
                                    else -> viewerStringResource("settings_chat_translation_pack_size_hint", "~30 MB offline pack")
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (failureMessage != null) contentCs.error else contentCs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        actions = {
                            when {
                                isDownloading -> {
                                    LinkpointLoadingState(
                                        layout = LinkpointLoadingLayout.Inline,
                                        size = 20.dp,
                                        contentDescription = viewerStringResource(
                                            "settings_chat_translation_pack_downloading",
                                            "Downloading…",
                                        ),
                                        contentPadding = PaddingValues(),
                                        modifier = Modifier.testTag("offline_pack_progress_${lang.code}"),
                                    )
                                }

                                isDownloaded -> {
                                    ThemedButton(
                                        onClick = { onDelete(lang.code) },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("offline_pack_delete_${lang.code}"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Trash,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(viewerStringResource("settings_chat_translation_pack_delete", "Delete"))
                                    }
                                }

                                else -> {
                                    ThemedButton(
                                        onClick = { onDownload(lang.code) },
                                        variant = ThemedButtonVariant.TONAL,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("offline_pack_download_${lang.code}"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(viewerStringResource("settings_chat_translation_pack_download", "Download"))
                                    }
                                }
                            }
                        },
                    )
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                }
            }
        }
    }
}
