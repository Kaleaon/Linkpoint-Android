package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.DisplayNameFormat
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.Contacts
import app.linkpoint.core.tools.Ics
import app.linkpoint.core.tools.IcsEvent
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkService
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseLocalTlsPolicy
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridService
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.SensitiveClipboard
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

@Composable
private fun AccountMaturitySettingsPanel(
    host: ViewerHost,
    presetGroup: PaletteFamily,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == app.linkpoint.core.model.ConnectionState.CONNECTED
    val maturityState by host.session.accountMaturity.collectAsStateWithLifecycle()
    val cachedMaturityCode by host.lastSyncedMaturityRating.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmationMessage by remember { mutableStateOf<String?>(null) }

    val fallbackCached = remember(cachedMaturityCode) {
        app.linkpoint.core.model.MaturityRating.fromWire(cachedMaturityCode)
    }
    val displayCurrent = maturityState.current ?: fallbackCached
    val maxAllowed = maturityState.maxAllowed

    val currentLabel = displayCurrent?.let { stringResource(maturityRatingLabelResId(it)) }
    val maxLabel = maxAllowed?.let { stringResource(maturityRatingLabelResId(it)) }
    val subtitle = when {
        currentLabel != null && maxLabel != null ->
            stringResource(R.string.settings_maturity_subtitle_current_max, currentLabel, maxLabel)

        currentLabel != null ->
            stringResource(R.string.settings_maturity_subtitle_current_only, currentLabel)

        else ->
            stringResource(R.string.settings_maturity_subtitle_unavailable)
    }

    val syncedTemplate = stringResource(R.string.settings_maturity_synced, "%1\$s")
    val generalLabel = stringResource(R.string.settings_maturity_option_general)
    val moderateLabel = stringResource(R.string.settings_maturity_option_moderate)
    val adultLabel = stringResource(R.string.settings_maturity_option_adult)

    ThemedToolPanel(
        title = stringResource(R.string.settings_maturity_title),
        subtitle = subtitle,
        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, presetGroup, cs, lp),
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_MATURITY_PANEL_KEY),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (rating in app.linkpoint.core.model.MaturityRating.entries) {
                val permitted = maxAllowed != null && rating.level <= maxAllowed.level
                val rowEnabled = isConnected && maturityState.canUpdate && !maturityState.updating && permitted
                val optionLabel = when (rating) {
                    app.linkpoint.core.model.MaturityRating.GENERAL -> generalLabel
                    app.linkpoint.core.model.MaturityRating.MODERATE -> moderateLabel
                    app.linkpoint.core.model.MaturityRating.ADULT -> adultLabel
                }
                val summary = if (maxAllowed != null && !permitted && maxLabel != null) {
                    stringResource(R.string.settings_maturity_ineligible, maxLabel)
                } else {
                    when (rating) {
                        app.linkpoint.core.model.MaturityRating.GENERAL ->
                            stringResource(R.string.settings_maturity_desc_general)

                        app.linkpoint.core.model.MaturityRating.MODERATE ->
                            stringResource(R.string.settings_maturity_desc_moderate)

                        app.linkpoint.core.model.MaturityRating.ADULT ->
                            stringResource(R.string.settings_maturity_desc_adult)
                    }
                }
                ThemedRadioRow(
                    title = optionLabel,
                    summary = summary,
                    selected = displayCurrent == rating,
                    enabled = rowEnabled,
                    onClick = {
                        if (displayCurrent == rating || !rowEnabled) return@ThemedRadioRow
                        confirmationMessage = null
                        scope.launch {
                            val result = host.updateAccountMaturity(rating)
                            result.onSuccess { confirmed ->
                                val confirmedLabel = when (confirmed) {
                                    app.linkpoint.core.model.MaturityRating.GENERAL -> generalLabel
                                    app.linkpoint.core.model.MaturityRating.MODERATE -> moderateLabel
                                    app.linkpoint.core.model.MaturityRating.ADULT -> adultLabel
                                }
                                confirmationMessage = syncedTemplate.replace("%1\$s", confirmedLabel)
                            }
                        }
                    },
                    modifier = Modifier.testTag("settings_maturity_option_${rating.name.lowercase()}"),
                )
            }
        }

        if (maturityState.updating) {
            ThemedInlineStatusText(
                text = stringResource(R.string.settings_maturity_syncing),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("settings_maturity_syncing"),
            )
        } else if (!maturityState.lastError.isNullOrBlank()) {
            ThemedInlineStatusText(
                text = stringResource(R.string.settings_maturity_sync_failed, maturityState.lastError.orEmpty()),
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("settings_maturity_error"),
            )
        } else if (!confirmationMessage.isNullOrBlank()) {
            ThemedInlineStatusText(
                text = confirmationMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = cs.primary,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("settings_maturity_confirmed"),
            )
        }

        if (!isConnected) {
            Text(
                text = stringResource(R.string.settings_maturity_notice_disconnected),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_maturity_notice"),
            )
        } else if (!maturityState.canUpdate || maxAllowed == null) {
            Text(
                text = stringResource(R.string.settings_maturity_notice_unsupported),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_maturity_notice"),
            )
        }
    }
}

internal const val SETTINGS_BRAND_HEADER_KEY = "settings_brand_header"
internal const val SETTINGS_APPEARANCE_PANEL_KEY = "settings_appearance_panel"
internal const val SETTINGS_LANGUAGE_PANEL_KEY = "settings_language_panel"
internal const val SETTINGS_DISPLAY_NAME_PANEL_KEY = "settings_display_name_panel"
internal const val SETTINGS_MATURITY_PANEL_KEY = "settings_account_maturity_panel"
internal const val SETTINGS_GRAPHICS_PANEL_KEY = "settings_graphics_panel"
internal const val SETTINGS_CONTROLS_PANEL_KEY = "settings_controls_panel"
internal const val SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY = "settings_hud_overlay_layout_panel"
internal const val SETTINGS_CHAT_TRANSLATION_PANEL_KEY = "settings_chat_translation_panel"
internal const val SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY = "settings_chat_intelligence_panel"
internal const val SETTINGS_LOVENSE_PANEL_KEY = "settings_lovense_panel"
internal const val SETTINGS_ADVANCED_PANEL_KEY = "settings_advanced_panel"
internal const val SETTINGS_LOCAL_REGION_PANEL_KEY = "settings_local_region_panel"
internal const val SETTINGS_SECURITY_PANEL_KEY = "settings_security_panel"
internal const val SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY = "settings_backup_restore_reset_panel"
internal const val SETTINGS_DIAGNOSTICS_PANEL_KEY = "settings_diagnostics_panel"

internal enum class SettingsPanelCategory(@StringRes val titleRes: Int) {
    APPEARANCE(R.string.settings_panel_category_appearance),
    ACCOUNT_SAFETY(R.string.settings_panel_category_account_safety),
    CHAT_ALERTS(R.string.settings_panel_category_chat_alerts),
    GRAPHICS_CONTROLS(R.string.settings_panel_category_graphics_controls),
    CONNECTIONS_INTEGRATIONS(R.string.settings_panel_category_connections_integrations),
    SYSTEM_DATA(R.string.settings_panel_category_system_data),
}

internal data class SettingsPanelDescriptor(
    val key: String,
    @StringRes val titleRes: Int,
    @StringRes val keywordsRes: Int = 0,
    val keywords: List<String> = emptyList(),
    val category: SettingsPanelCategory,
    val defaultExpanded: Boolean = true,
    val collapsible: Boolean = true,
)

// Declutter slice 12 (#2444): only the brand header (non-collapsible) and Appearance
// start expanded; every other panel starts collapsed so Settings opens as a scannable
// list of headers. Search, category pills, deep links (openSettingsTargetKey expands
// its target), and header taps still reach every panel body.
internal val SETTINGS_PANEL_DESCRIPTORS: List<SettingsPanelDescriptor> = listOf(
    SettingsPanelDescriptor(
        key = SETTINGS_BRAND_HEADER_KEY,
        titleRes = R.string.settings_brand_header_title,
        keywordsRes = R.string.settings_search_keywords_brand_header,
        keywords = listOf("linkpoint", "overview", "version"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = true,
        collapsible = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_APPEARANCE_PANEL_KEY,
        titleRes = R.string.settings_appearance_panel_title,
        keywordsRes = R.string.settings_search_keywords_appearance,
        keywords = listOf("appearance", "theme", "palette", "crt"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = true,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LANGUAGE_PANEL_KEY,
        titleRes = R.string.settings_language_title,
        keywordsRes = R.string.settings_search_keywords_language,
        keywords = listOf("language", "locale", "rtl", "english"),
        category = SettingsPanelCategory.APPEARANCE,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DISPLAY_NAME_PANEL_KEY,
        titleRes = R.string.social_display_name_format_title,
        keywordsRes = R.string.settings_search_keywords_display_name,
        keywords = listOf("display", "name", "username", "legacy", "avatar"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_KEYWORD_ALERTS_PANEL_KEY,
        titleRes = R.string.settings_keyword_alerts_title,
        keywordsRes = R.string.settings_search_keywords_keyword_alerts,
        keywords = listOf("keyword", "alerts", "chat", "mention"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_NOTIFICATIONS_PANEL_KEY,
        titleRes = R.string.settings_notifications_panel_title,
        keywordsRes = R.string.settings_search_keywords_notifications,
        keywords = listOf("notifications", "alerts", "im", "radar"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CONNECTION_PANEL_KEY,
        titleRes = R.string.settings_connection_panel_title,
        keywordsRes = R.string.settings_search_keywords_connection,
        keywords = listOf("connection", "connectivity", "reconnect", "wifi", "network"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_MATURITY_PANEL_KEY,
        titleRes = R.string.settings_maturity_title,
        keywordsRes = R.string.settings_search_keywords_maturity,
        keywords = listOf("maturity", "rating", "general", "moderate", "adult"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_GRAPHICS_PANEL_KEY,
        titleRes = R.string.settings_graphics_panel_title,
        keywordsRes = R.string.settings_search_keywords_graphics,
        keywords = listOf("graphics", "fps", "shadows", "lod", "filament", "vram", "arc", "xr", "aa"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CONTROLS_PANEL_KEY,
        titleRes = R.string.settings_controls_panel_title,
        keywordsRes = R.string.settings_search_keywords_controls,
        keywords = listOf("controls", "gamepad", "controller", "haptics", "typing", "animation", "indicator"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
        titleRes = R.string.hud_layout_section_title,
        keywordsRes = R.string.settings_search_keywords_hud_overlay_layout,
        keywords = listOf("hud", "overlay", "layout", "scale"),
        category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_TRANSLATION_PANEL_KEY,
        titleRes = R.string.settings_chat_translation_title,
        keywordsRes = R.string.settings_search_keywords_chat_translation,
        keywords = listOf("chat", "translation", "translate", "ml", "offline"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY,
        titleRes = R.string.settings_chat_ai_title,
        keywordsRes = R.string.settings_search_keywords_chat_ai,
        keywords = listOf("chat", "ai", "digest", "summary", "smart", "reply", "aicore"),
        category = SettingsPanelCategory.CHAT_ALERTS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LOVENSE_PANEL_KEY,
        titleRes = R.string.settings_lovense_panel_title,
        keywordsRes = R.string.settings_search_keywords_lovense,
        keywords = listOf("lovense", "haptic", "bluetooth", "lan"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_ADVANCED_PANEL_KEY,
        titleRes = R.string.settings_advanced_rlva_panel_title,
        keywordsRes = R.string.settings_search_keywords_advanced,
        keywords = listOf("advanced", "rlva", "rlv", "restrained"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_LOCAL_REGION_PANEL_KEY,
        titleRes = R.string.settings_local_region_panel_title,
        keywordsRes = R.string.settings_search_keywords_local_region,
        keywords = listOf("local", "region", "sandbox", "opensim", "lan", "grid"),
        category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_SECURITY_PANEL_KEY,
        titleRes = R.string.settings_security_panel_title,
        keywordsRes = R.string.settings_search_keywords_security,
        keywords = listOf("security", "biometric", "linden", "payment"),
        category = SettingsPanelCategory.ACCOUNT_SAFETY,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
        titleRes = R.string.settings_backup_panel_title,
        keywordsRes = R.string.settings_search_keywords_backup_restore_reset,
        keywords = listOf("backup", "restore", "reset", "json", "storage"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
    SettingsPanelDescriptor(
        key = SETTINGS_DIAGNOSTICS_PANEL_KEY,
        titleRes = R.string.settings_diagnostics_panel_title,
        keywordsRes = R.string.settings_search_keywords_diagnostics,
        keywords = listOf("developer", "diagnostics", "bug", "logs", "crash"),
        category = SettingsPanelCategory.SYSTEM_DATA,
        defaultExpanded = false,
    ),
)

private val COMBINING_DIACRITICAL_MARKS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
private val SEARCH_TOKEN_SPLIT_REGEX = Regex("\\s+")

internal fun normalizeSettingsSearchText(
    text: String,
    locale: Locale = Locale.getDefault(),
): String {
    val lowered = text.lowercase(locale)
    val decomposed = Normalizer.normalize(lowered, Normalizer.Form.NFD)
    return COMBINING_DIACRITICAL_MARKS_REGEX.replace(decomposed, "")
}

internal fun resolveSettingsPanelIndex(
    descriptors: List<SettingsPanelDescriptor>,
    targetKey: String,
): Int = descriptors.indexOfFirst { it.key == targetKey }

internal fun defaultSettingsPanelExpandedState(
    descriptors: List<SettingsPanelDescriptor> = SETTINGS_PANEL_DESCRIPTORS,
): Map<String, Boolean> = descriptors.associate { it.key to it.defaultExpanded }

internal fun settingsPanelExpandedStateForFilter(
    selectedCategory: SettingsPanelCategory?,
    searchQuery: String,
    matchingDescriptors: List<SettingsPanelDescriptor>,
    descriptors: List<SettingsPanelDescriptor> = SETTINGS_PANEL_DESCRIPTORS,
): Map<String, Boolean> {
    if (selectedCategory == null && searchQuery.isBlank()) {
        return defaultSettingsPanelExpandedState(descriptors)
    }
    val expandedKeys = if (searchQuery.isNotBlank()) {
        matchingDescriptors.mapTo(HashSet()) { it.key }
    } else {
        filterSettingsPanelsByCategory(descriptors, selectedCategory).mapTo(HashSet()) { it.key }
    }
    return descriptors.associate { descriptor ->
        descriptor.key to (descriptor.defaultExpanded || descriptor.key in expandedKeys)
    }
}

internal fun filterSettingsPanelsByCategory(
    descriptors: List<SettingsPanelDescriptor>,
    category: SettingsPanelCategory?,
): List<SettingsPanelDescriptor> = if (category == null) {
    descriptors
} else {
    descriptors.filter { it.category == category }
}

internal fun settingsCategoryPillTag(category: SettingsPanelCategory?): String = when (category) {
    null -> "settings_category_pill_all"
    SettingsPanelCategory.APPEARANCE -> "settings_category_pill_appearance"
    SettingsPanelCategory.ACCOUNT_SAFETY -> "settings_category_pill_account_safety"
    SettingsPanelCategory.CHAT_ALERTS -> "settings_category_pill_chat_alerts"
    SettingsPanelCategory.GRAPHICS_CONTROLS -> "settings_category_pill_graphics_controls"
    SettingsPanelCategory.CONNECTIONS_INTEGRATIONS -> "settings_category_pill_connections_integrations"
    SettingsPanelCategory.SYSTEM_DATA -> "settings_category_pill_system_data"
}

internal fun filterSettingsPanels(
    descriptors: List<SettingsPanelDescriptor>,
    query: String,
    titleProvider: (SettingsPanelDescriptor) -> String,
    subtitleProvider: (SettingsPanelDescriptor) -> String = { "" },
    keywordsProvider: (SettingsPanelDescriptor) -> String = { "" },
    categoryProvider: (SettingsPanelDescriptor) -> String = { "" },
    locale: Locale = Locale.getDefault(),
): List<SettingsPanelDescriptor> {
    val tokens = normalizeSettingsSearchText(query.trim(), locale)
        .split(SEARCH_TOKEN_SPLIT_REGEX)
        .filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return descriptors
    return descriptors.filter { descriptor ->
        val searchable = normalizeSettingsSearchText(
            buildString {
                append(titleProvider(descriptor))
                append(' ')
                append(subtitleProvider(descriptor))
                val localizedKeywords = keywordsProvider(descriptor)
                if (localizedKeywords.isNotEmpty()) {
                    append(' ')
                    append(localizedKeywords)
                }
                for (keyword in descriptor.keywords) {
                    append(' ')
                    append(keyword)
                }
                // Category is searchable too (pc searchable-preferences
                // parity): "storage"/"connectivity"/"integrations" name
                // no panel title or keyword, so without this they found
                // nothing even though every panel carries a category.
                append(' ')
                append(descriptor.category.name)
                val localizedCategory = categoryProvider(descriptor)
                if (localizedCategory.isNotEmpty()) {
                    append(' ')
                    append(localizedCategory)
                }
            },
            locale,
        )
        tokens.all { token -> searchable.contains(token) }
    }
}

/**
 * Searchable header text for every settings panel: the displayed
 * subtitle vocabulary (all state variants, so a word visible in any
 * state finds its panel) plus the localized category name beside the
 * English enum name [filterSettingsPanels] already appends. Dynamic
 * subtitles computed in [SettingsScreen] are passed in; the rest are
 * resolved here from the same string resources the panels display,
 * with blank format arguments where only the template words matter.
 * Kept outside [SettingsScreen] so its composable-size ceiling holds.
 */
/**
 * Advanced-panel subtitle (RLVa state). Kept outside [SettingsScreen] so
 * its composable-size ceiling holds, like [settingsPanelSearchText].
 */
@Composable
private fun settingsAdvancedSubtitle(rlvaEnabled: Boolean, restrictionCount: Int): String =
    if (rlvaEnabled) {
        pluralStringResource(
            R.plurals.settings_advanced_subtitle_rlva_active,
            restrictionCount,
            restrictionCount,
        )
    } else {
        stringResource(R.string.settings_advanced_subtitle_rlva_disabled)
    }

/** Diagnostics-panel subtitle (auto-capture state + report count). */
@Composable
private fun settingsDiagnosticsSubtitle(autoCapture: Boolean, reportCount: Int): String =
    pluralStringResource(
        if (autoCapture) {
            R.plurals.settings_diagnostics_subtitle_auto_capture_on
        } else {
            R.plurals.settings_diagnostics_subtitle_auto_capture_off
        },
        reportCount,
        reportCount,
    )

@Composable
internal fun settingsPanelSearchText(
    brandSubtitle: String,
    graphicsLabel: String,
    lovenseSubtitle: String,
    advancedSubtitle: String,
    diagnosticsSubtitle: String,
): Pair<Map<String, String>, Map<String, String>> {
    val subtitles = mapOf(
        SETTINGS_BRAND_HEADER_KEY to brandSubtitle,
        SETTINGS_APPEARANCE_PANEL_KEY to listOf(
            brandSubtitle,
            stringResource(R.string.settings_appearance_mode_light),
            stringResource(R.string.settings_appearance_mode_dark),
            stringResource(R.string.settings_appearance_crt_on),
            stringResource(R.string.settings_appearance_crt_off),
        ).joinToString(" "),
        SETTINGS_LANGUAGE_PANEL_KEY to
            stringResource(R.string.settings_language_system_default_summary, ""),
        SETTINGS_DISPLAY_NAME_PANEL_KEY to listOf(
            stringResource(R.string.social_display_name_format_display_and_username),
            stringResource(R.string.social_display_name_format_display_only),
            stringResource(R.string.social_display_name_format_legacy_only),
        ).joinToString(" "),
        SETTINGS_KEYWORD_ALERTS_PANEL_KEY to
            stringResource(R.string.settings_keyword_alerts_subtitle),
        SETTINGS_NOTIFICATIONS_PANEL_KEY to listOf(
            pluralStringResource(R.plurals.settings_notifications_panel_subtitle, 2, 0, 2),
            stringResource(R.string.settings_notifications_panel_subtitle_blocked),
        ).joinToString(" "),
        SETTINGS_CONNECTION_PANEL_KEY to listOf(
            stringResource(R.string.settings_connection_subtitle_reconnect_on),
            stringResource(R.string.settings_connection_subtitle_reconnect_off),
            stringResource(R.string.settings_connection_subtitle_battery_unrestricted),
            stringResource(R.string.settings_connection_subtitle_battery_optimized),
            stringResource(R.string.settings_connection_subtitle_battery_restricted),
        ).joinToString(" "),
        SETTINGS_MATURITY_PANEL_KEY to listOf(
            stringResource(R.string.settings_maturity_subtitle_current_max, "", ""),
            stringResource(R.string.settings_maturity_subtitle_current_only, ""),
            stringResource(R.string.settings_maturity_subtitle_unavailable),
        ).joinToString(" "),
        SETTINGS_GRAPHICS_PANEL_KEY to graphicsLabel,
        SETTINGS_CONTROLS_PANEL_KEY to listOf(
            stringResource(R.string.settings_controls_subtitle_gamepad, "", ""),
            stringResource(R.string.settings_controls_subtitle_haptics_active, ""),
            stringResource(R.string.settings_controls_subtitle_haptics_off, ""),
        ).joinToString(" "),
        SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY to
            stringResource(R.string.hud_layout_panel_subtitle, 0, 0, 0, 0),
        SETTINGS_CHAT_TRANSLATION_PANEL_KEY to
            pluralStringResource(R.plurals.settings_chat_translation_subtitle, 2, "", 2),
        SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY to listOf(
            stringResource(R.string.settings_chat_ai_capability_aicore),
            stringResource(R.string.settings_chat_ai_capability_downloadable),
            stringResource(R.string.settings_chat_ai_capability_downloading),
            stringResource(R.string.settings_chat_ai_capability_extractive),
        ).joinToString(" "),
        SETTINGS_LOVENSE_PANEL_KEY to lovenseSubtitle,
        SETTINGS_ADVANCED_PANEL_KEY to advancedSubtitle,
        SETTINGS_LOCAL_REGION_PANEL_KEY to listOf(
            stringResource(R.string.settings_local_region_status_idle),
            stringResource(R.string.settings_local_region_status_starting),
            stringResource(R.string.settings_local_region_status_hosting_lan),
            stringResource(R.string.settings_local_region_status_hosting_device),
            stringResource(R.string.settings_local_region_status_failed, ""),
        ).joinToString(" "),
        SETTINGS_SECURITY_PANEL_KEY to listOf(
            stringResource(R.string.settings_security_subtitle_unavailable),
            stringResource(R.string.settings_security_subtitle_payments_all),
            stringResource(R.string.settings_security_subtitle_payments_threshold, 0),
            stringResource(R.string.settings_security_subtitle_saved_accounts),
            stringResource(R.string.settings_security_subtitle_off),
        ).joinToString(" "),
        SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY to
            stringResource(R.string.settings_backup_panel_subtitle),
        SETTINGS_DIAGNOSTICS_PANEL_KEY to diagnosticsSubtitle,
    )
    val categories = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to stringResource(descriptor.category.titleRes)
    }
    return subtitles to categories
}

@StringRes
internal fun graphicsPresetLabelResId(preset: GraphicsPreset): Int = when (preset) {
    GraphicsPreset.LOW -> R.string.settings_graphics_preset_low
    GraphicsPreset.LOW_MID -> R.string.settings_graphics_preset_low_mid
    GraphicsPreset.MID -> R.string.settings_graphics_preset_mid
    GraphicsPreset.MID_HIGH -> R.string.settings_graphics_preset_mid_high
    GraphicsPreset.HIGH -> R.string.settings_graphics_preset_high
    GraphicsPreset.HIGH_ULTRA -> R.string.settings_graphics_preset_high_ultra
    GraphicsPreset.ULTRA -> R.string.settings_graphics_preset_ultra
}

@StringRes
internal fun maturityRatingLabelResId(rating: app.linkpoint.core.model.MaturityRating): Int = when (rating) {
    app.linkpoint.core.model.MaturityRating.GENERAL -> R.string.settings_maturity_option_general
    app.linkpoint.core.model.MaturityRating.MODERATE -> R.string.settings_maturity_option_moderate
    app.linkpoint.core.model.MaturityRating.ADULT -> R.string.settings_maturity_option_adult
}

@Composable
private fun SettingsSearchAndCategoryHeader(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    selectedCategory: SettingsPanelCategory?,
    onSelectCategory: (SettingsPanelCategory?) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = densityTokens.screenPadding)
            .testTag("settings_search_and_category_header"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = densityTokens.screenPadding),
        ) {
            ThemedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = {
                    Text(
                        text = stringResource(R.string.settings_search_placeholder),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = onClearSearch,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("settings_search_clear"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.settings_search_clear_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_search_input"),
            )
        }
        SettingsCategoryPillBar(
            selectedCategory = selectedCategory,
            onSelectCategory = onSelectCategory,
        )
    }
}

@Composable
private fun SettingsCategoryPillBar(
    selectedCategory: SettingsPanelCategory?,
    onSelectCategory: (SettingsPanelCategory?) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .testTag("settings_category_pill_bar"),
        contentPadding = PaddingValues(horizontal = densityTokens.screenPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = settingsCategoryPillTag(null)) {
            ThemedChip(
                selected = selectedCategory == null,
                onClick = { onSelectCategory(null) },
                label = {
                    Text(
                        text = stringResource(R.string.enum_controls_section_filter_all),
                        maxLines = 1,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(settingsCategoryPillTag(null)),
            )
        }
        items(
            items = SettingsPanelCategory.entries,
            key = { settingsCategoryPillTag(it) },
        ) { category ->
            ThemedChip(
                selected = selectedCategory == category,
                onClick = { onSelectCategory(category) },
                label = {
                    Text(
                        text = stringResource(category.titleRes),
                        maxLines = 1,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(settingsCategoryPillTag(category)),
            )
        }
    }
}

@Composable
internal fun SettingsScreen(
    host: ViewerHost,
    onOpenControls: () -> Unit = {},
    onOpenBugReports: () -> Unit = {},
    onOpenDeveloperSettings: () -> Unit = {},
    onOpenSoundNotifications: () -> Unit = {},
    onEdit2dHudLayout: (() -> Unit)? = host::requestHud2dEditLayoutMode,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activeLayout = LocalLinkpointLayout.current
    val currentPalette by host.palette.collectAsStateWithLifecycle()
    val currentLayout by host.layout.collectAsStateWithLifecycle()
    val activePalette = Palettes.byKey(currentPalette)
    val activeGroup = activePalette.family()

    val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    val shadowDetail by host.shadowDetail.collectAsStateWithLifecycle()
    val shadowScale by host.shadowResolutionScale.collectAsStateWithLifecycle()
    val gpuSkinning by host.gpuSkinningEnabled.collectAsStateWithLifecycle()
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    val bounceLightLevel by host.bounceLightLevel.collectAsStateWithLifecycle()
    val adaptiveExposure by host.adaptiveExposure.collectAsStateWithLifecycle()
    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val vramBudgetMb by host.vramBudgetMb.collectAsStateWithLifecycle()
    val maxArc by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaOwnerVerificationMode by host.rlvaOwnerVerificationMode.collectAsStateWithLifecycle()
    val rlvaTrustedOwners by host.rlvaTrustedOwners.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
    val lovenseStatus by host.lovenseStatus.collectAsStateWithLifecycle()
    val lovenseScope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var lovenseHostText by rememberSaveable(lovenseConfig.host) { mutableStateOf(lovenseConfig.host) }
    var lovenseHttpPortText by rememberSaveable(lovenseConfig.httpPort) { mutableStateOf(lovenseConfig.httpPort.toString()) }
    var lovenseHttpsPortText by rememberSaveable(lovenseConfig.httpsPort) { mutableStateOf(lovenseConfig.httpsPort.toString()) }
    var lovenseFeedback by remember { mutableStateOf<String?>(null) }
    var lovenseBusy by remember { mutableStateOf(false) }
    var showLovenseControl by remember { mutableStateOf(false) }
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val worldHapticsEnabled by host.worldHapticsEnabled.collectAsStateWithLifecycle()
    val gamepadRumbleEnabled by host.gamepadRumbleEnabled.collectAsStateWithLifecycle()
    val worldHapticsIntensity by host.worldHapticsIntensity.collectAsStateWithLifecycle()
    val worldHapticsQuietMode by host.worldHapticsQuietMode.collectAsStateWithLifecycle()
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val autoSendDictatedChat by host.autoSendDictatedChat.collectAsStateWithLifecycle()
    val autoCapture by host.bugReporter.autoCaptureEnabled.collectAsStateWithLifecycle()
    val autoSaveDownloads by host.bugReporter.autoSaveToDownloadsEnabled.collectAsStateWithLifecycle()
    val developerMode by host.developerModeEnabled.collectAsStateWithLifecycle()
    val performanceMonitor by host.performanceMonitorEnabled.collectAsStateWithLifecycle()
    val reportCount by host.bugReporter.reports.collectAsStateWithLifecycle()
    LaunchedEffect(host.bugReporter) {
        host.bugReporter.ensureReportsHydratedAsync()
    }
    val settingsView = LocalView.current
    var showRlvaAudit by remember { mutableStateOf(false) }
    var rlvaTrustedOwnerInput by rememberSaveable { mutableStateOf("") }
    var rlvaTrustedOwnerInvalid by remember { mutableStateOf(false) }

    val maxTextureDimension by host.maxTextureDimension.collectAsStateWithLifecycle()
    val graphicsSnapshot =
        remember(
            drawDistanceMeters,
            maxDrawnObjects,
            lodFactor,
            dynamicResolution,
            shadowDetail,
            shadowScale,
            glowOn,
            bounceLightLevel,
            adaptiveExposure,
            skyIbl,
            gpuSkinning,
            vramBudgetMb,
            maxTextureDimension,
            maxArc,
            antiAliasingMode,
            ssaoQuality,
            ssrEnabled,
        ) {
            GraphicsQualitySnapshot(
                drawDistanceMeters = drawDistanceMeters,
                maxDrawnObjects = maxDrawnObjects,
                lodFactor = lodFactor,
                dynamicResolutionEnabled = dynamicResolution,
                shadowDetail = shadowDetail,
                shadowResolutionScale = shadowScale,
                glowOn = glowOn,
                bounceLightLevel = bounceLightLevel,
                adaptiveExposure = adaptiveExposure,
                dynamicSkyIbl = skyIbl,
                gpuSkinningEnabled = gpuSkinning,
                vramBudgetMb = vramBudgetMb,
                maxAvatarComplexity = maxArc,
                antiAliasingMode = antiAliasingMode,
                ssaoQuality = ssaoQuality,
                ssrEnabled = ssrEnabled,
                maxTextureDimension = maxTextureDimension,
            )
        }
    val matchingGraphicsPreset = remember(graphicsSnapshot) {
        WorldRenderOptimization.matchingPreset(graphicsSnapshot)
    }
    val nearestGraphicsPreset = remember(graphicsSnapshot) {
        GraphicsPreset.byLevel(WorldRenderOptimization.nearestPresetLevel(graphicsSnapshot))
    }
    val graphicsBaseLabel = if (matchingGraphicsPreset != null) {
        stringResource(graphicsPresetLabelResId(matchingGraphicsPreset))
    } else {
        stringResource(
            R.string.settings_graphics_subtitle_custom,
            stringResource(graphicsPresetLabelResId(nearestGraphicsPreset)),
        )
    }
    val graphicsLabel = if (batterySaver) {
        stringResource(R.string.settings_graphics_subtitle_eco, graphicsBaseLabel)
    } else {
        graphicsBaseLabel
    }

    val densityTokens = LocalLinkpointLook.current.densityTokens
    val buttonShape = SettingsThemeStyle.buttonShape(activeLayout)
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_SETTINGS] ?: "prefs"
    val settingsListState = rememberLazyListState()
    val settingsScrollScope = rememberCoroutineScope()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedCategory = remember(selectedCategoryName) {
        selectedCategoryName?.let { name ->
            SettingsPanelCategory.entries.firstOrNull { it.name == name }
        }
    }
    var expandedPanels by rememberSaveable(
        stateSaver = listSaver(
            save = { map -> map.entries.map { (k, v) -> "$k=${if (v) "1" else "0"}" } },
            restore = { saved ->
                defaultSettingsPanelExpandedState().toMutableMap().apply {
                    for (entry in saved) {
                        val idx = entry.lastIndexOf('=')
                        if (idx > 0) {
                            this[entry.substring(0, idx)] = entry.substring(idx + 1) == "1"
                        }
                    }
                }
            },
        ),
    ) {
        mutableStateOf(defaultSettingsPanelExpandedState())
    }
    fun isPanelExpanded(descriptor: SettingsPanelDescriptor): Boolean = if (!descriptor.collapsible) true else expandedPanels[descriptor.key] ?: descriptor.defaultExpanded
    fun togglePanelExpanded(descriptor: SettingsPanelDescriptor) {
        if (!descriptor.collapsible) return
        val currentlyExpanded = isPanelExpanded(descriptor)
        expandedPanels = expandedPanels + (descriptor.key to !currentlyExpanded)
    }

    val activeConfiguration = LocalConfiguration.current
    val activeLocale = remember(activeConfiguration) {
        activeConfiguration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
    }
    val panelTitles = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to stringResource(descriptor.titleRes)
    }
    val panelKeywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to if (descriptor.keywordsRes != 0) stringResource(descriptor.keywordsRes) else ""
    }
    val lovenseSubtitle = when {
        !lovenseConfig.enabled -> stringResource(R.string.settings_lovense_subtitle_disabled)

        lovenseStatus.panicStopped -> stringResource(R.string.settings_lovense_subtitle_paused)

        lovenseStatus.toys.isNotEmpty() -> pluralStringResource(
            R.plurals.settings_lovense_subtitle_toys,
            lovenseStatus.toys.size,
            lovenseStatus.toys.size,
            lovenseConfig.intensityCap,
        )

        else -> stringResource(
            R.string.settings_lovense_subtitle_enabled,
            lovenseConfig.host,
            lovenseConfig.intensityCap,
        )
    }
    val advancedSubtitle = settingsAdvancedSubtitle(rlvaEnabled, rlvaRestrictions.size)
    val diagnosticsSubtitle = settingsDiagnosticsSubtitle(autoCapture, reportCount.size)
    val (panelSubtitles, panelCategories) = settingsPanelSearchText(
        brandSubtitle = "${activeLayout.name} · ${activePalette.name} · ${stringResource(activeGroup.labelRes)}",
        graphicsLabel = graphicsLabel,
        lovenseSubtitle = lovenseSubtitle,
        advancedSubtitle = advancedSubtitle,
        diagnosticsSubtitle = diagnosticsSubtitle,
    )
    val categoryDescriptors = remember(selectedCategory) {
        filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, selectedCategory)
    }
    val visibleDescriptors = remember(
        categoryDescriptors,
        searchQuery,
        panelTitles,
        panelSubtitles,
        panelCategories,
        panelKeywords,
        activeLocale,
    ) {
        filterSettingsPanels(
            descriptors = categoryDescriptors,
            query = searchQuery,
            titleProvider = { descriptor -> panelTitles[descriptor.key].orEmpty() },
            subtitleProvider = { descriptor -> panelSubtitles[descriptor.key].orEmpty() },
            keywordsProvider = { descriptor -> panelKeywords[descriptor.key].orEmpty() },
            categoryProvider = { descriptor -> panelCategories[descriptor.key].orEmpty() },
            locale = activeLocale,
        )
    }
    val pendingScrollTargetKey by host.openSettingsTargetKey.collectAsStateWithLifecycle()
    LaunchedEffect(pendingScrollTargetKey) {
        val targetKey = pendingScrollTargetKey ?: return@LaunchedEffect
        val needsRecompose = activeSubView != "prefs" || searchQuery.isNotBlank() || selectedCategoryName != null
        if (activeSubView != "prefs") {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        }
        searchQuery = ""
        selectedCategoryName = null
        expandedPanels = (if (needsRecompose) defaultSettingsPanelExpandedState() else expandedPanels) + (targetKey to true)
        if (needsRecompose) {
            snapshotFlow {
                val currentSubView = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SETTINGS] ?: "prefs"
                currentSubView == "prefs" &&
                    searchQuery.isEmpty() &&
                    selectedCategoryName == null &&
                    settingsListState.layoutInfo.totalItemsCount >= SETTINGS_PANEL_DESCRIPTORS.size
            }.first { it }
            withFrameNanos { }
        }
        val targetIndex = resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, targetKey)
        if (targetIndex >= 0) {
            settingsListState.animateScrollToItem(targetIndex)
            if (settingsListState.layoutInfo.visibleItemsInfo.none { it.index == targetIndex }) {
                settingsListState.scrollToItem(targetIndex)
            }
        }
        host.openSettingsTargetKey.value = null
    }

    ResponsiveScreenContainer(
        modifier =
        Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("settings_screen_root"),
        maxWidth = 760.dp,
        contentPadding = PaddingValues(0.dp),
        contentModifier = Modifier.testTag("settings_screen_content"),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            if (activeSubView != "cache") {
                SettingsSearchAndCategoryHeader(
                    searchQuery = searchQuery,
                    onSearchQueryChange = { nextQuery ->
                        val prevTrimmed = searchQuery.trim()
                        searchQuery = nextQuery
                        if (nextQuery.trim() != prevTrimmed) {
                            val matching = filterSettingsPanels(
                                descriptors = categoryDescriptors,
                                query = nextQuery,
                                titleProvider = { panelTitles[it.key].orEmpty() },
                                subtitleProvider = { panelSubtitles[it.key].orEmpty() },
                                keywordsProvider = { panelKeywords[it.key].orEmpty() },
                                categoryProvider = { panelCategories[it.key].orEmpty() },
                                locale = activeLocale,
                            )
                            expandedPanels = settingsPanelExpandedStateForFilter(selectedCategory, nextQuery, matching)
                        }
                    },
                    onClearSearch = {
                        searchQuery = ""
                        expandedPanels = settingsPanelExpandedStateForFilter(selectedCategory, "", categoryDescriptors)
                        val expectedCount = categoryDescriptors.size
                        settingsScrollScope.launch {
                            snapshotFlow { settingsListState.layoutInfo.totalItemsCount }.first { it >= expectedCount }
                            settingsListState.scrollToItem(0)
                        }
                    },
                    selectedCategory = selectedCategory,
                    onSelectCategory = { nextCategory ->
                        selectedCategoryName = nextCategory?.name
                        val nextCategoryDescriptors = filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, nextCategory)
                        val matching = filterSettingsPanels(
                            descriptors = nextCategoryDescriptors,
                            query = searchQuery,
                            titleProvider = { panelTitles[it.key].orEmpty() },
                            subtitleProvider = { panelSubtitles[it.key].orEmpty() },
                            keywordsProvider = { panelKeywords[it.key].orEmpty() },
                            categoryProvider = { panelCategories[it.key].orEmpty() },
                            locale = activeLocale,
                        )
                        expandedPanels = settingsPanelExpandedStateForFilter(nextCategory, searchQuery, matching)
                        settingsScrollScope.launch { settingsListState.scrollToItem(0) }
                    },
                )
            }
            LazyColumn(
                state = settingsListState,
                modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag(if (activeSubView == "cache") "settings_cache_section" else "settings_prefs_section"),
                contentPadding = densityTokens.screenContentPadding,
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (activeSubView == "cache") {
                    storageAndCacheSettingsItems(host)
                } else if (visibleDescriptors.isEmpty()) {
                    item(key = "settings_search_empty_state") {
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            title = stringResource(R.string.settings_search_empty_title),
                            message = stringResource(R.string.settings_search_empty_message, searchQuery.trim()),
                            actionLabel = stringResource(R.string.settings_search_reset_action),
                            onAction = {
                                searchQuery = ""
                                selectedCategoryName = null
                                expandedPanels = defaultSettingsPanelExpandedState()
                                settingsScrollScope.launch {
                                    snapshotFlow { settingsListState.layoutInfo.totalItemsCount }
                                        .first { it >= SETTINGS_PANEL_DESCRIPTORS.size }
                                    settingsListState.scrollToItem(0)
                                }
                            },
                            scrollable = false,
                            modifier = Modifier.testTag("settings_search_empty_state"),
                        )
                    }
                } else {
                    for (descriptor in visibleDescriptors) {
                        val panelExpanded = isPanelExpanded(descriptor)
                        val togglePanel = { togglePanelExpanded(descriptor) }
                        val headerTag = "${descriptor.key}_header"
                        when (descriptor.key) {
                            SETTINGS_BRAND_HEADER_KEY -> item(key = "settings_brand_header") {
                                SettingsHeroBanner(
                                    host = host,
                                    palette = activePalette,
                                    layout = activeLayout,
                                    activeGraphicsLabel = graphicsLabel,
                                )
                            }

                            SETTINGS_APPEARANCE_PANEL_KEY -> item(key = "settings_appearance_panel") {
                                val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
                                var showAppearanceStudio by rememberSaveable { mutableStateOf(false) }
                                AppearanceStudioLauncherCard(
                                    currentLayoutKey = currentLayout,
                                    currentPaletteKey = currentPalette,
                                    crtEffectsEnabled = uiEffects.crtEffectsEnabled,
                                    crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                    onOpenStudio = { showAppearanceStudio = true },
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                                if (showAppearanceStudio) {
                                    AppearanceBottomSheet(host = host, onDismiss = { showAppearanceStudio = false })
                                }
                            }

                            SETTINGS_LANGUAGE_PANEL_KEY -> item(key = "settings_language_panel") {
                                val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
                                var showLanguagePicker by rememberSaveable { mutableStateOf(false) }
                                val context = LocalContext.current
                                val configuration = LocalConfiguration.current
                                val systemLocale = remember(context, configuration) {
                                    AppLocaleController.resolveSystemLocale(context)
                                }
                                val activeLanguageSummary = if (appLanguageTag.isBlank()) {
                                    stringResource(
                                        R.string.settings_language_system_default_summary,
                                        AppLanguages.systemDefaultNativeName(systemLocale),
                                    )
                                } else {
                                    AppLanguages.resolveActive(appLanguageTag, systemLocale).nativeName
                                }
                                ThemedToolPanel(
                                    title = stringResource(R.string.settings_language_title),
                                    subtitle = activeLanguageSummary,
                                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                    modifier = Modifier.testTag("settings_language_panel"),
                                ) {
                                    ThemedButton(
                                        onClick = { showLanguagePicker = true },
                                        variant = ThemedButtonVariant.TONAL,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("settings_language_picker_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Language,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.settings_language_change_action))
                                    }
                                }
                                if (showLanguagePicker) {
                                    LanguagePickerSheet(host = host, onDismiss = { showLanguagePicker = false })
                                }
                            }

                            SETTINGS_DISPLAY_NAME_PANEL_KEY -> item(key = "settings_display_name_panel") {
                                val displayNameFormat by host.session.displayNameFormat.collectAsStateWithLifecycle()
                                val currentFormatLabel =
                                    stringResource(
                                        when (displayNameFormat) {
                                            DisplayNameFormat.DISPLAY_NAME_ONLY -> {
                                                R.string.social_display_name_format_display_only
                                            }

                                            DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME -> {
                                                R.string.social_display_name_format_display_and_username
                                            }

                                            DisplayNameFormat.LEGACY_ONLY -> {
                                                R.string.social_display_name_format_legacy_only
                                            }
                                        },
                                    )
                                ThemedToolPanel(
                                    title = stringResource(R.string.social_display_name_format_title),
                                    subtitle = currentFormatLabel,
                                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                    modifier = Modifier.testTag("settings_display_name_panel"),
                                ) {
                                    val options =
                                        listOf(
                                            DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME to
                                                R.string.social_display_name_format_display_and_username,
                                            DisplayNameFormat.DISPLAY_NAME_ONLY to R.string.social_display_name_format_display_only,
                                            DisplayNameFormat.LEGACY_ONLY to R.string.social_display_name_format_legacy_only,
                                        )
                                    for ((fmt, labelRes) in options) {
                                        ThemedRadioRow(
                                            title = stringResource(labelRes),
                                            selected = displayNameFormat == fmt,
                                            onClick = { host.setDisplayNameFormat(fmt) },
                                            modifier = Modifier.testTag("settings_display_name_format_${fmt.name.lowercase()}"),
                                        )
                                    }
                                }
                            }

                            SETTINGS_KEYWORD_ALERTS_PANEL_KEY -> item(key = SETTINGS_KEYWORD_ALERTS_PANEL_KEY) {
                                KeywordAlertsSettingsPanel(
                                    host = host,
                                    presetGroup = activeGroup,
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_NOTIFICATIONS_PANEL_KEY -> item(key = SETTINGS_NOTIFICATIONS_PANEL_KEY) {
                                NotificationsSettingsPanel(
                                    host = host,
                                    presetGroup = activeGroup,
                                    onOpenSoundNotifications = onOpenSoundNotifications,
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_CONNECTION_PANEL_KEY -> item(key = SETTINGS_CONNECTION_PANEL_KEY) {
                                ConnectionSettingsPanel(
                                    host = host,
                                    presetGroup = activeGroup,
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_MATURITY_PANEL_KEY -> item(key = SETTINGS_MATURITY_PANEL_KEY) {
                                AccountMaturitySettingsPanel(
                                    host = host,
                                    presetGroup = activeGroup,
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_GRAPHICS_PANEL_KEY -> item(key = "settings_graphics_panel") {
                                GraphicsSettingsPanel(
                                    host = host,
                                    presetGroup = activeGroup,
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_CONTROLS_PANEL_KEY -> item(key = "settings_controls_panel") {
                                val inputCfg by host.worldInput.config.collectAsStateWithLifecycle()
                                val connectedPads by host.worldInput.connectedGamepads.collectAsStateWithLifecycle()
                                val presetName = stringResource(remember(inputCfg) { inputCfg.matchingGamepadPreset()?.labelRes } ?: R.string.settings_graphics_game_mode_custom)
                                val jumpPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.JUMP_FLY_UP] ?: 0)
                                val flyPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.TOGGLE_FLY] ?: 0)

                                ThemedToolPanel(
                                    title = stringResource(R.string.settings_controls_panel_title),
                                    subtitle =
                                    if (connectedPads.isNotEmpty()) {
                                        stringResource(R.string.settings_controls_subtitle_gamepad, connectedPads.first(), presetName)
                                    } else if (hapticsEnabled) {
                                        stringResource(R.string.settings_controls_subtitle_haptics_active, presetName)
                                    } else {
                                        stringResource(R.string.settings_controls_subtitle_haptics_off, presetName)
                                    },
                                    accentColor =
                                    SettingsThemeStyle.sectionAccent(
                                        SettingsSectionRole.CONTROLS,
                                        activeGroup,
                                        cs,
                                        lp,
                                    ),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                    modifier = Modifier.testTag("settings_controls_panel"),
                                ) {
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_tactile_haptic_feedback),
                                        summary = stringResource(
                                            if (hapticsEnabled) {
                                                R.string.settings_tactile_haptics_enabled_summary
                                            } else {
                                                R.string.settings_tactile_haptics_disabled_summary
                                            },
                                        ),
                                        checked = hapticsEnabled,
                                        onCheckedChange = { enabled ->
                                            host.setHapticFeedbackEnabled(enabled)
                                            if (enabled) {
                                                // Immediate confirmation pulse when re-enabling haptics
                                                LinkpointHaptics.performToggle(settingsView, checked = true, enabled = true)
                                            }
                                        },
                                        modifier = Modifier.testTag("settings_haptics_toggle"),
                                    )
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_world_haptics_title),
                                        summary =
                                        stringResource(
                                            if (worldHapticsEnabled) {
                                                R.string.settings_world_haptics_summary_on
                                            } else {
                                                R.string.settings_world_haptics_summary_off
                                            },
                                        ),
                                        checked = worldHapticsEnabled,
                                        onCheckedChange = { enabled -> host.setWorldHapticsEnabled(enabled) },
                                        enabled = hapticsEnabled,
                                        modifier = Modifier.testTag("settings_world_haptics_toggle"),
                                    )
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_gamepad_rumble_title),
                                        summary =
                                        stringResource(
                                            if (gamepadRumbleEnabled) {
                                                R.string.settings_gamepad_rumble_summary_on
                                            } else {
                                                R.string.settings_gamepad_rumble_summary_off
                                            },
                                        ),
                                        checked = gamepadRumbleEnabled,
                                        onCheckedChange = { enabled -> host.setGamepadRumbleEnabled(enabled) },
                                        enabled = hapticsEnabled && worldHapticsEnabled,
                                        modifier = Modifier.testTag("settings_gamepad_rumble_toggle"),
                                    )
                                    ThemedLabeledSlider(
                                        label = stringResource(R.string.settings_world_haptics_intensity_label),
                                        value = worldHapticsIntensity,
                                        onValueChange = { host.setWorldHapticsIntensity(it) },
                                        sliderModifier = Modifier.testTag("settings_world_haptics_intensity_slider"),
                                        valueRange = 0f..1f,
                                        steps = 9,
                                        unit = SliderValueUnit.PERCENT,
                                        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
                                        summary = stringResource(R.string.settings_world_haptics_intensity_summary),
                                        enabled = hapticsEnabled && worldHapticsEnabled && !worldHapticsQuietMode,
                                    )
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_world_haptics_quiet_mode_title),
                                        summary =
                                        stringResource(
                                            if (worldHapticsQuietMode) {
                                                R.string.settings_world_haptics_quiet_mode_summary_on
                                            } else {
                                                R.string.settings_world_haptics_quiet_mode_summary_off
                                            },
                                        ),
                                        checked = worldHapticsQuietMode,
                                        onCheckedChange = { enabled -> host.setWorldHapticsQuietMode(enabled) },
                                        enabled = hapticsEnabled && worldHapticsEnabled,
                                        modifier = Modifier.testTag("settings_world_haptics_quiet_mode_toggle"),
                                    )
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_large_type_title),
                                        summary =
                                        stringResource(
                                            if (largeTypeEnabled) {
                                                R.string.settings_large_type_summary_on
                                            } else {
                                                R.string.settings_large_type_summary_off
                                            },
                                        ),
                                        checked = largeTypeEnabled,
                                        onCheckedChange = { enabled -> host.setLargeTypeEnabled(enabled) },
                                        modifier = Modifier.testTag("settings_large_type_toggle"),
                                    )
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_reduce_motion),
                                        summary =
                                        stringResource(
                                            if (reduceMotionEnabled) {
                                                R.string.settings_reduce_motion_enabled_summary
                                            } else {
                                                R.string.settings_reduce_motion_disabled_summary
                                            },
                                        ),
                                        checked = reduceMotionEnabled,
                                        onCheckedChange = { enabled -> host.setReduceMotionEnabled(enabled) },
                                        modifier = Modifier.testTag("settings_reduce_motion_toggle"),
                                    )
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_auto_send_dictated_chat_title),
                                        summary =
                                        stringResource(
                                            if (autoSendDictatedChat) {
                                                R.string.settings_auto_send_dictated_chat_summary_on
                                            } else {
                                                R.string.settings_auto_send_dictated_chat_summary_off
                                            },
                                        ),
                                        checked = autoSendDictatedChat,
                                        onCheckedChange = { enabled -> host.setAutoSendDictatedChat(enabled) },
                                        modifier = Modifier.testTag("settings_auto_send_dictated_chat_toggle"),
                                    )
                                    SettingsChatTypingSection(host = host)
                                    SettingsChatCommandAndAutoReplaceSection(
                                        host = host,
                                        buttonShape = buttonShape,
                                    )
                                    SettingsOverheadChatBubblesSection(host = host)
                                    ThemedCard(
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.shell_more_controller_l_stick_move_r, jumpPad, flyPad),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                    ThemedButton(
                                        onClick = onOpenControls,
                                        shape = buttonShape,
                                        modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("settings_open_controls"),
                                        variant = ThemedButtonVariant.TONAL,
                                    ) {
                                        Icon(Icons.Filled.Gamepad, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.shell_more_visual_game_controller_key_mapping))
                                    }
                                }
                            }

                            SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY -> item(key = "settings_hud_overlay_layout_panel") {
                                SettingsHudOverlayLayoutPanel(
                                    host = host,
                                    accentColor = SettingsThemeStyle.sectionAccent(
                                        SettingsSectionRole.CONTROLS,
                                        activeGroup,
                                        cs,
                                        lp,
                                    ),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                    onEdit2dHudLayout = onEdit2dHudLayout,
                                )
                            }

                            SETTINGS_CHAT_TRANSLATION_PANEL_KEY -> item(key = "settings_chat_translation_panel") {
                                ChatTranslationSettingsPanel(
                                    host = host,
                                    presetGroup = activeGroup,
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY -> item(key = "settings_chat_intelligence_panel") {
                                ChatIntelligenceSettingsPanel(
                                    host = host,
                                    presetGroup = activeGroup,
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_LOVENSE_PANEL_KEY -> item(key = "settings_lovense_panel") {
                                ThemedToolPanel(
                                    title = stringResource(R.string.settings_lovense_panel_title),
                                    subtitle = lovenseSubtitle,
                                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                    modifier = Modifier.testTag("settings_lovense_panel"),
                                ) {
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_lovense_enable_title),
                                        summary =
                                        if (lovenseConfig.enabled) {
                                            stringResource(R.string.settings_lovense_enable_summary_on)
                                        } else {
                                            stringResource(R.string.settings_lovense_enable_summary_off)
                                        },
                                        checked = lovenseConfig.enabled,
                                        onCheckedChange = { host.setLovenseEnabled(it) },
                                        modifier = Modifier.testTag("settings_lovense_toggle"),
                                    )
                                    if (lovenseConfig.enabled) {
                                        ThemedTextField(
                                            value = lovenseHostText,
                                            onValueChange = { lovenseHostText = it },
                                            label = { Text(stringResource(R.string.settings_lovense_host_label)) },
                                            singleLine = true,
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .testTag("settings_lovense_host_field"),
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            ThemedTextField(
                                                value = lovenseHttpPortText,
                                                onValueChange = { lovenseHttpPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                                                label = { Text(stringResource(R.string.settings_lovense_http_port_label)) },
                                                singleLine = true,
                                                modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .testTag("settings_lovense_http_port_field"),
                                            )
                                            ThemedTextField(
                                                value = lovenseHttpsPortText,
                                                onValueChange = { lovenseHttpsPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                                                label = { Text(stringResource(R.string.settings_lovense_https_port_label)) },
                                                singleLine = true,
                                                modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .testTag("settings_lovense_https_port_field"),
                                            )
                                        }
                                        ThemedSwitchRow(
                                            title = stringResource(R.string.settings_lovense_https_title),
                                            summary = stringResource(R.string.settings_lovense_https_summary),
                                            checked = lovenseConfig.useHttps,
                                            onCheckedChange = { useHttps ->
                                                host.updateLovenseEndpoint(
                                                    host = lovenseHostText,
                                                    httpPort = lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                                                    httpsPort = lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                                                    useHttps = useHttps,
                                                )
                                            },
                                            modifier = Modifier.testTag("settings_lovense_https_toggle"),
                                        )
                                        ThemedButton(
                                            onClick = {
                                                val candidateHost = lovenseHostText.trim().ifBlank { LovenseConfig.DEFAULT_HOST }
                                                if (!LovenseLocalTlsPolicy.isAllowedLocalEndpointHost(candidateHost)) {
                                                    lovenseFeedback =
                                                        ctx.getString(R.string.settings_lovense_endpoint_host_invalid)
                                                } else {
                                                    host.updateLovenseEndpoint(
                                                        host = candidateHost,
                                                        httpPort = lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                                                        httpsPort = lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                                                        useHttps = lovenseConfig.useHttps,
                                                    )
                                                    lovenseFeedback =
                                                        ctx.getString(
                                                            R.string.settings_lovense_endpoint_saved,
                                                            LovenseLocalTlsPolicy.buildCommandUrl(
                                                                host.lovenseConfig.value,
                                                            ),
                                                        )
                                                }
                                            },
                                            shape = buttonShape,
                                            variant = ThemedButtonVariant.OUTLINED,
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_lovense_save_endpoint_button"),
                                        ) {
                                            Text(stringResource(R.string.settings_lovense_save_endpoint))
                                        }
                                        ThemedLabeledSlider(
                                            label = stringResource(R.string.settings_lovense_intensity_cap_label),
                                            value = lovenseConfig.intensityCap.toFloat(),
                                            onValueChange = { host.setLovenseIntensityCap(it.roundToInt()) },
                                            sliderModifier = Modifier.testTag("settings_lovense_intensity_slider"),
                                            valueRange =
                                            LovenseConfig.MIN_INTENSITY_CAP.toFloat()..LovenseConfig.MAX_INTENSITY_CAP.toFloat(),
                                            steps = LovenseConfig.MAX_INTENSITY_CAP - LovenseConfig.MIN_INTENSITY_CAP - 1,
                                            unit = SliderValueUnit.INTEGER,
                                            valueFormatter = { v -> "${v.roundToInt()} / 20 (${v.roundToInt() * 5}%)" },
                                            summary = stringResource(R.string.settings_lovense_intensity_cap_summary),
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            ThemedButton(
                                                enabled = !lovenseBusy,
                                                onClick = {
                                                    lovenseBusy = true
                                                    lovenseFeedback = ctx.getString(R.string.settings_lovense_discovering)
                                                    lovenseScope.launch {
                                                        try {
                                                            val res = host.discoverLovenseToys()
                                                            lovenseFeedback = if (res.ok) {
                                                                if (res.toys.isEmpty()) {
                                                                    ctx.getString(R.string.settings_lovense_connected_no_toys)
                                                                } else {
                                                                    ctx.resources.getQuantityString(
                                                                        R.plurals.settings_lovense_found_toys,
                                                                        res.toys.size,
                                                                        res.toys.size,
                                                                        res.toys.joinToString { it.displayName },
                                                                    )
                                                                }
                                                            } else {
                                                                ctx.getString(R.string.settings_lovense_discovery_failed, res.message)
                                                            }
                                                        } catch (e: CancellationException) {
                                                            throw e
                                                        } catch (e: Exception) {
                                                            lovenseFeedback = formatLovenseError(ctx, R.string.settings_lovense_discovery_error, e)
                                                        } finally {
                                                            lovenseBusy = false
                                                        }
                                                    }
                                                },
                                                shape = buttonShape,
                                                variant = ThemedButtonVariant.TONAL,
                                                modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_lovense_discover_button"),
                                            ) {
                                                Text(stringResource(R.string.settings_lovense_discover_toys))
                                            }
                                            ThemedButton(
                                                enabled = !lovenseBusy,
                                                onClick = {
                                                    lovenseBusy = true
                                                    lovenseFeedback = ctx.getString(R.string.settings_lovense_sending_pulse)
                                                    lovenseScope.launch {
                                                        try {
                                                            val res = host.sendLovenseTestPulse()
                                                            lovenseFeedback = formatLovensePulseFeedback(ctx, res.ok, res.message)
                                                        } catch (e: CancellationException) {
                                                            throw e
                                                        } catch (e: Exception) {
                                                            lovenseFeedback = formatLovenseError(ctx, R.string.settings_lovense_pulse_error, e)
                                                        } finally {
                                                            lovenseBusy = false
                                                        }
                                                    }
                                                },
                                                shape = buttonShape,
                                                variant = ThemedButtonVariant.OUTLINED,
                                                modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_lovense_test_pulse_button"),
                                            ) {
                                                Text(stringResource(R.string.settings_lovense_test_pulse))
                                            }
                                        }
                                        val statusLine = lovenseFeedback ?: lovenseStatus.lastError?.let { "Error: $it" }
                                        if (!statusLine.isNullOrBlank()) {
                                            Text(
                                                text = statusLine,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (lovenseStatus.lastError != null) cs.error else cs.onSurfaceVariant,
                                                modifier = Modifier.linkpointPoliteStatus(),
                                            )
                                        }
                                        if (lovenseStatus.toys.isNotEmpty()) {
                                            ThemedSectionTitle(
                                                stringResource(
                                                    R.string.settings_lovense_discovered_toys_header,
                                                    lovenseStatus.toys.size,
                                                ),
                                            )
                                            for (toy in lovenseStatus.toys) {
                                                val bat = if (toy.battery >= 0) "${toy.battery}%" else "—"
                                                val stateLabel =
                                                    if (toy.connected) {
                                                        stringResource(R.string.settings_lovense_status_online)
                                                    } else {
                                                        stringResource(R.string.settings_lovense_status_offline)
                                                    }
                                                Text(
                                                    text =
                                                    stringResource(
                                                        R.string.settings_lovense_toy_item,
                                                        toy.displayName,
                                                        stateLabel,
                                                        bat,
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = cs.onSurface,
                                                )
                                            }
                                        }
                                        if (lovenseConfig.trustedOwners.isNotEmpty()) {
                                            ThemedSectionTitle(
                                                stringResource(
                                                    R.string.settings_lovense_trusted_owners_header,
                                                    lovenseConfig.trustedOwners.size,
                                                ),
                                            )
                                            for (ownerId in lovenseConfig.trustedOwners) {
                                                val label = host.session.knownName(ownerId) ?: ownerId.toString().take(13)
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = label,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    ThemedButton(
                                                        onClick = { host.revokeLovenseOwner(ownerId) },
                                                        variant = ThemedButtonVariant.TEXT,
                                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                                    ) {
                                                        Text(stringResource(R.string.settings_lovense_revoke))
                                                    }
                                                }
                                            }
                                        }
                                        ThemedButton(
                                            onClick = { showLovenseControl = !showLovenseControl },
                                            shape = buttonShape,
                                            variant = ThemedButtonVariant.OUTLINED,
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_lovense_control_button"),
                                        ) {
                                            Text(
                                                if (showLovenseControl) {
                                                    stringResource(R.string.settings_lovense_hide_control_sheet)
                                                } else {
                                                    stringResource(R.string.settings_lovense_open_control_sheet)
                                                },
                                            )
                                        }
                                        if (showLovenseControl) {
                                            LovenseControlSheet(host = host, onClose = { showLovenseControl = false })
                                        }
                                    }
                                }
                            }

                            SETTINGS_ADVANCED_PANEL_KEY -> item(key = "settings_advanced_panel") {
                                ThemedToolPanel(
                                    title = stringResource(R.string.settings_advanced_rlva_panel_title),
                                    subtitle = advancedSubtitle,
                                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                    modifier = Modifier.testTag("settings_advanced_panel"),
                                ) {
                                    ThemedSwitchRow(
                                        title = stringResource(R.string.settings_enable_rlva_title),
                                        summary = if (rlvaEnabled) {
                                            pluralStringResource(R.plurals.settings_rlva_enabled_summary, rlvaRestrictions.size, rlvaRestrictions.size)
                                        } else {
                                            stringResource(R.string.settings_rlva_disabled_summary)
                                        },
                                        checked = rlvaEnabled,
                                        onCheckedChange = { host.setRlvaEnabled(it) },
                                        modifier = Modifier.testTag("settings_rlva_toggle"),
                                    )
                                    if (rlvaEnabled) {
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                        ThemedSectionTitle(stringResource(R.string.settings_rlva_owner_verification_title))
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            ThemedChip(
                                                selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.OWNER_ONLY,
                                                onClick = { host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY) },
                                                label = { Text(stringResource(R.string.settings_rlva_mode_owner_only)) },
                                                modifier =
                                                Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_rlva_mode_owner_only"),
                                            )
                                            ThemedChip(
                                                selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.TRUSTED_OWNERS,
                                                onClick = {
                                                    host.setRlvaOwnerVerificationMode(
                                                        RlvaOwnerVerificationMode.TRUSTED_OWNERS,
                                                    )
                                                },
                                                label = { Text(stringResource(R.string.settings_rlva_mode_trusted_owners)) },
                                                modifier =
                                                Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_rlva_mode_trusted_owners"),
                                            )
                                            ThemedChip(
                                                selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.ALLOW_ALL,
                                                onClick = { host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.ALLOW_ALL) },
                                                label = { Text(stringResource(R.string.settings_rlva_mode_allow_all)) },
                                                modifier =
                                                Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_rlva_mode_allow_all"),
                                            )
                                        }
                                        Text(
                                            text = when (rlvaOwnerVerificationMode) {
                                                RlvaOwnerVerificationMode.OWNER_ONLY ->
                                                    stringResource(R.string.settings_rlva_mode_owner_only_desc)

                                                RlvaOwnerVerificationMode.TRUSTED_OWNERS ->
                                                    stringResource(R.string.settings_rlva_mode_trusted_owners_desc)

                                                RlvaOwnerVerificationMode.ALLOW_ALL ->
                                                    stringResource(R.string.settings_rlva_mode_allow_all_desc)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color =
                                            if (rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.ALLOW_ALL) {
                                                cs.error
                                            } else {
                                                cs.onSurfaceVariant
                                            },
                                        )
                                        if (rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.TRUSTED_OWNERS) {
                                            Text(
                                                text =
                                                stringResource(
                                                    R.string.settings_rlva_trusted_owners_header,
                                                    rlvaTrustedOwners.size,
                                                ),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = cs.onSurface,
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                ThemedTextField(
                                                    value = rlvaTrustedOwnerInput,
                                                    onValueChange = {
                                                        rlvaTrustedOwnerInput = it
                                                        rlvaTrustedOwnerInvalid = false
                                                    },
                                                    label = { Text(stringResource(R.string.settings_rlva_trusted_owner_uuid_label)) },
                                                    singleLine = true,
                                                    isError = rlvaTrustedOwnerInvalid,
                                                    errorMessage =
                                                    if (rlvaTrustedOwnerInvalid) {
                                                        stringResource(R.string.settings_rlva_trusted_owner_invalid)
                                                    } else {
                                                        null
                                                    },
                                                    modifier =
                                                    Modifier
                                                        .weight(1f)
                                                        .testTag("settings_rlva_trusted_owner_input"),
                                                )
                                                ThemedButton(
                                                    onClick = {
                                                        val parsed =
                                                            runCatching {
                                                                UUID.fromString(
                                                                    rlvaTrustedOwnerInput.trim(),
                                                                )
                                                            }.getOrNull()
                                                        if (parsed != null && host.addRlvaTrustedOwner(parsed)) {
                                                            rlvaTrustedOwnerInput = ""
                                                            rlvaTrustedOwnerInvalid = false
                                                        } else {
                                                            rlvaTrustedOwnerInvalid = true
                                                        }
                                                    },
                                                    shape = buttonShape,
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_rlva_trusted_owner_add"),
                                                ) {
                                                    Text(stringResource(R.string.settings_rlva_trusted_owner_add))
                                                }
                                            }
                                            if (rlvaTrustedOwners.isEmpty()) {
                                                Text(
                                                    text = stringResource(R.string.settings_rlva_trusted_owner_empty),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = cs.onSurfaceVariant,
                                                )
                                            } else {
                                                val sortedOwners =
                                                    remember(rlvaTrustedOwners) {
                                                        rlvaTrustedOwners.sortedBy { it.toString() }
                                                    }
                                                Column(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    for (ownerId in sortedOwners) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                        ) {
                                                            Text(
                                                                text = ownerId.toString(),
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = cs.onSurface,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.weight(1f),
                                                            )
                                                            ThemedIconButton(
                                                                onClick = { host.removeRlvaTrustedOwner(ownerId) },
                                                                modifier =
                                                                Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTag("settings_rlva_trusted_owner_remove_$ownerId"),
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Filled.Delete,
                                                                    contentDescription =
                                                                    stringResource(
                                                                        R.string.settings_rlva_remove_trusted_owner_cd,
                                                                        ownerId.toString(),
                                                                    ),
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        ThemedButton(
                                            onClick = { showRlvaAudit = !showRlvaAudit },
                                            shape = buttonShape,
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_rlva_audit_button"),
                                            variant = ThemedButtonVariant.OUTLINED,
                                        ) {
                                            Text(
                                                if (showRlvaAudit) {
                                                    stringResource(R.string.settings_rlva_hide_active_restrictions)
                                                } else {
                                                    stringResource(R.string.settings_rlva_inspect_active_restrictions, rlvaRestrictions.size)
                                                },
                                            )
                                        }
                                    }
                                    if (showRlvaAudit) {
                                        RlvaAuditSheet(host = host, onClose = { showRlvaAudit = false })
                                    }
                                }
                            }

                            SETTINGS_LOCAL_REGION_PANEL_KEY -> item(key = "settings_local_region_panel") {
                                LocalRegionSettingsPanel(
                                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_SECURITY_PANEL_KEY -> item(key = "settings_security_panel") {
                                SecurityBiometricSettingsPanel(
                                    host = host,
                                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                    buttonShape = buttonShape,
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY -> item(key = "settings_backup_restore_reset_panel") {
                                BackupRestoreResetSection(
                                    host = host,
                                    accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.STORAGE, activeGroup, cs, lp),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                )
                            }

                            SETTINGS_DIAGNOSTICS_PANEL_KEY -> item(key = "settings_diagnostics_panel") {
                                SettingsDiagnosticsPanel(
                                    subtitle = diagnosticsSubtitle,
                                    accentColor =
                                    SettingsThemeStyle.sectionAccent(
                                        SettingsSectionRole.DIAGNOSTICS,
                                        activeGroup,
                                        cs,
                                        lp,
                                    ),
                                    collapsible = descriptor.collapsible,
                                    expanded = panelExpanded,
                                    onToggleExpanded = togglePanel,
                                    collapseToggleTestTag = headerTag,
                                    buttonShape = buttonShape,
                                    developerMode = developerMode,
                                    autoSaveDownloads = autoSaveDownloads,
                                    performanceMonitor = performanceMonitor,
                                    onOpenDeveloperSettings = onOpenDeveloperSettings,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDiagnosticsPanel(
    subtitle: String,
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: (() -> Unit)?,
    collapseToggleTestTag: String?,
    buttonShape: androidx.compose.ui.graphics.Shape,
    developerMode: Boolean,
    autoSaveDownloads: Boolean,
    performanceMonitor: Boolean,
    onOpenDeveloperSettings: () -> Unit,
) {
    ThemedToolPanel(
        title = stringResource(R.string.settings_diagnostics_panel_title),
        subtitle = subtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_diagnostics_panel"),
    ) {
        ThemedButton(
            onClick = onOpenDeveloperSettings,
            shape = buttonShape,
            modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_open_developer_settings"),
            variant = ThemedButtonVariant.TONAL,
        ) {
            Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            val onLabel = stringResource(R.string.world_always_run_state_on)
            val offLabel = stringResource(R.string.settings_cellular_data_saver_mode_off)
            Text(
                stringResource(
                    R.string.shell_more_developer_settings_3d_hud_log,
                    if (developerMode) onLabel else offLabel,
                    if (autoSaveDownloads) onLabel else offLabel,
                    if (performanceMonitor) onLabel else offLabel,
                ),
            )
        }
    }
}

@Composable
private fun SettingsChatTypingSection(host: ViewerHost) {
    val playTypingAnimation by host.playTypingAnimation.collectAsStateWithLifecycle()
    val sendLocalTypingIndicators by host.sendLocalTypingIndicators.collectAsStateWithLifecycle()
    val sendImTypingIndicators by host.sendImTypingIndicators.collectAsStateWithLifecycle()

    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_play_typing_animation_title),
        summary =
        stringResource(
            if (playTypingAnimation) {
                R.string.settings_chat_play_typing_animation_summary_on
            } else {
                R.string.settings_chat_play_typing_animation_summary_off
            },
        ),
        checked = playTypingAnimation,
        onCheckedChange = { enabled -> host.setPlayTypingAnimation(enabled) },
        modifier = Modifier.testTag("settings_play_typing_animation_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_send_local_typing_indicators_title),
        summary =
        stringResource(
            if (sendLocalTypingIndicators) {
                R.string.settings_chat_send_local_typing_indicators_summary_on
            } else {
                R.string.settings_chat_send_local_typing_indicators_summary_off
            },
        ),
        checked = sendLocalTypingIndicators,
        onCheckedChange = { enabled -> host.setSendLocalTypingIndicators(enabled) },
        modifier = Modifier.testTag("settings_send_local_typing_indicators_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_send_im_typing_indicators_title),
        summary =
        stringResource(
            if (sendImTypingIndicators) {
                R.string.settings_chat_send_im_typing_indicators_summary_on
            } else {
                R.string.settings_chat_send_im_typing_indicators_summary_off
            },
        ),
        checked = sendImTypingIndicators,
        onCheckedChange = { enabled -> host.setSendImTypingIndicators(enabled) },
        modifier = Modifier.testTag("settings_send_im_typing_indicators_toggle"),
    )
}

@Composable
private fun SettingsChatCommandAndAutoReplaceSection(
    host: ViewerHost,
    buttonShape: androidx.compose.ui.graphics.Shape,
) {
    val chatBarCommandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()
    val chatAllowMuPose by host.chatAllowMuPose.collectAsStateWithLifecycle()
    val chatAutoCloseOoc by host.chatAutoCloseOoc.collectAsStateWithLifecycle()
    val chatAutoSplitLongMessages by host.chatAutoSplitLongMessages.collectAsStateWithLifecycle()
    val chatAutoReplaceEnabled by host.chatAutoReplaceEnabled.collectAsStateWithLifecycle()
    val chatAutoReplaceLists by host.chatAutoReplaceLists.collectAsStateWithLifecycle()
    var showAutoReplaceManager by rememberSaveable { mutableStateOf(false) }

    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_bar_command_line_title),
        summary =
        stringResource(
            if (chatBarCommandLineEnabled) {
                R.string.settings_chat_bar_command_line_summary_on
            } else {
                R.string.settings_chat_bar_command_line_summary_off
            },
        ),
        checked = chatBarCommandLineEnabled,
        onCheckedChange = { enabled -> host.setChatBarCommandLineEnabled(enabled) },
        modifier = Modifier.testTag("settings_chat_bar_command_line_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_allow_mu_pose_title),
        summary =
        stringResource(
            if (chatAllowMuPose) {
                R.string.settings_chat_allow_mu_pose_summary_on
            } else {
                R.string.settings_chat_allow_mu_pose_summary_off
            },
        ),
        checked = chatAllowMuPose,
        onCheckedChange = { enabled -> host.setChatAllowMuPose(enabled) },
        modifier = Modifier.testTag("settings_chat_allow_mu_pose_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_auto_close_ooc_title),
        summary =
        stringResource(
            if (chatAutoCloseOoc) {
                R.string.settings_chat_auto_close_ooc_summary_on
            } else {
                R.string.settings_chat_auto_close_ooc_summary_off
            },
        ),
        checked = chatAutoCloseOoc,
        onCheckedChange = { enabled -> host.setChatAutoCloseOoc(enabled) },
        modifier = Modifier.testTag("settings_chat_auto_close_ooc_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_auto_split_long_messages_title),
        summary =
        stringResource(
            if (chatAutoSplitLongMessages) {
                R.string.settings_chat_auto_split_long_messages_summary_on
            } else {
                R.string.settings_chat_auto_split_long_messages_summary_off
            },
        ),
        checked = chatAutoSplitLongMessages,
        onCheckedChange = { enabled -> host.setChatAutoSplitLongMessages(enabled) },
        modifier = Modifier.testTag("settings_chat_auto_split_long_messages_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.settings_chat_auto_replace_title),
        summary =
        stringResource(
            if (chatAutoReplaceEnabled) {
                R.string.settings_chat_auto_replace_summary_on
            } else {
                R.string.settings_chat_auto_replace_summary_off
            },
        ),
        checked = chatAutoReplaceEnabled,
        onCheckedChange = { enabled -> host.setChatAutoReplaceEnabled(enabled) },
        modifier = Modifier.testTag("settings_chat_auto_replace_toggle"),
    )
    ThemedButton(
        onClick = { showAutoReplaceManager = true },
        shape = buttonShape,
        modifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("settings_manage_auto_replace_lists"),
        variant = ThemedButtonVariant.TONAL,
    ) {
        Text(
            stringResource(
                R.string.settings_manage_auto_replace_lists_button,
                chatAutoReplaceLists.size,
            ),
        )
    }
    if (showAutoReplaceManager) {
        ThemedModalDialog(
            onDismissRequest = { showAutoReplaceManager = false },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) { dismiss ->
            AutoReplaceSettingsScreen(
                host = host,
                onBack = dismiss,
            )
        }
    }
}

@Composable
private fun SettingsOverheadChatBubblesSection(
    host: ViewerHost,
) {
    val showChatBubbles by host.showChatBubbles.collectAsStateWithLifecycle()
    val chatBubbleOpacity by host.chatBubbleOpacity.collectAsStateWithLifecycle()
    val chatBubbleFadeSeconds by host.chatBubbleFadeSeconds.collectAsStateWithLifecycle()
    val showObjectChatBubbles by host.showObjectChatBubbles.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(R.string.settings_overhead_chat_bubbles_section_title))
    ThemedSwitchRow(
        title = stringResource(R.string.settings_overhead_chat_bubbles_toggle_title),
        summary =
        stringResource(
            if (showChatBubbles) {
                R.string.settings_overhead_chat_bubbles_toggle_summary_on
            } else {
                R.string.settings_overhead_chat_bubbles_toggle_summary_off
            },
        ),
        checked = showChatBubbles,
        onCheckedChange = { enabled -> host.setShowChatBubbles(enabled) },
        modifier = Modifier.testTag("settings_overhead_chat_bubbles_toggle"),
    )
    ThemedLabeledSlider(
        label = stringResource(R.string.settings_overhead_chat_bubbles_opacity_label),
        value = chatBubbleOpacity,
        onValueChange = { host.setChatBubbleOpacity(it) },
        sliderModifier = Modifier.testTag("settings_overhead_chat_bubbles_opacity_slider"),
        valueRange = Prefs.MIN_CHAT_BUBBLE_OPACITY..Prefs.MAX_CHAT_BUBBLE_OPACITY,
        steps = 11,
        unit = SliderValueUnit.PERCENT,
        valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
        summary = stringResource(R.string.settings_overhead_chat_bubbles_opacity_summary),
        enabled = showChatBubbles,
    )
    Text(
        text = stringResource(R.string.settings_overhead_chat_bubbles_fade_label),
        style = MaterialTheme.typography.labelLarge,
        color = if (showChatBubbles) cs.onSurface else cs.onSurfaceVariant,
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (seconds in Prefs.CHAT_BUBBLE_FADE_DURATION_OPTIONS_SECONDS) {
            ThemedChip(
                selected = chatBubbleFadeSeconds == seconds,
                onClick = { host.setChatBubbleFadeSeconds(seconds) },
                enabled = showChatBubbles,
                label = {
                    Text(
                        pluralStringResource(
                            R.plurals.settings_overhead_chat_bubbles_fade_seconds,
                            seconds,
                            seconds,
                        ),
                    )
                },
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_overhead_chat_bubbles_duration_${seconds}s"),
            )
        }
    }
    ThemedSwitchRow(
        title = stringResource(R.string.settings_overhead_chat_bubbles_object_title),
        summary =
        stringResource(
            if (showObjectChatBubbles) {
                R.string.settings_overhead_chat_bubbles_object_summary_on
            } else {
                R.string.settings_overhead_chat_bubbles_object_summary_off
            },
        ),
        checked = showObjectChatBubbles,
        onCheckedChange = { enabled -> host.setShowObjectChatBubbles(enabled) },
        enabled = showChatBubbles,
        modifier = Modifier.testTag("settings_overhead_chat_bubbles_object_toggle"),
    )
}

@Composable
internal fun SecurityBiometricSettingsPanel(
    host: ViewerHost,
    accentColor: Color,
    buttonShape: androidx.compose.ui.graphics.Shape,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val capability = remember(context) { BiometricGate.capability(context) }
    val paymentConfirmEnabled by host.biometricPaymentConfirmEnabled.collectAsStateWithLifecycle()
    val paymentThreshold by host.biometricPaymentThresholdLinden.collectAsStateWithLifecycle()
    val savedAccountUnlockEnabled by host.biometricSavedAccountUnlockEnabled.collectAsStateWithLifecycle()
    val systemSearchIndexingEnabled by host.systemSearchIndexingEnabled.collectAsStateWithLifecycle()
    var customThresholdInput by rememberSaveable(paymentThreshold) {
        mutableStateOf(paymentThreshold.toString())
    }

    val subtitle =
        if (!capability.isAvailable) {
            stringResource(R.string.settings_security_subtitle_unavailable)
        } else {
            val parts = buildList {
                if (paymentConfirmEnabled) {
                    if (paymentThreshold == 0) {
                        add(stringResource(R.string.settings_security_subtitle_payments_all))
                    } else {
                        add(
                            stringResource(
                                R.string.settings_security_subtitle_payments_threshold,
                                paymentThreshold,
                            ),
                        )
                    }
                }
                if (savedAccountUnlockEnabled) {
                    add(stringResource(R.string.settings_security_subtitle_saved_accounts))
                }
            }
            if (parts.isEmpty()) {
                stringResource(R.string.settings_security_subtitle_off)
            } else {
                parts.joinToString(" · ")
            }
        }

    ThemedToolPanel(
        title = stringResource(R.string.settings_security_panel_title),
        subtitle = subtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_security_panel"),
    ) {
        if (!capability.isAvailable) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.settings_security_unavailable_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("settings_security_unavailable_notice"),
                )
            }
        }
        ThemedSwitchRow(
            title = stringResource(R.string.settings_security_biometric_payment_title),
            summary = when {
                !paymentConfirmEnabled -> stringResource(R.string.settings_security_biometric_payment_summary_off)

                paymentThreshold == 0 -> stringResource(R.string.settings_security_biometric_payment_summary_on_all)

                else -> stringResource(
                    R.string.settings_security_biometric_payment_summary_on_threshold,
                    paymentThreshold,
                )
            },
            checked = paymentConfirmEnabled,
            onCheckedChange = { host.setBiometricPaymentConfirmEnabled(it) },
            modifier = Modifier.testTag("settings_biometric_payment_toggle"),
        )
        if (paymentConfirmEnabled) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.settings_security_threshold_section_title))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (preset in BiometricGatePolicy.THRESHOLD_PRESETS_LINDEN) {
                    ThemedChip(
                        selected = paymentThreshold == preset,
                        onClick = {
                            host.setBiometricPaymentThresholdLinden(preset)
                            customThresholdInput = preset.toString()
                        },
                        label = {
                            Text(
                                if (preset == 0) {
                                    stringResource(R.string.settings_security_threshold_preset_all)
                                } else {
                                    stringResource(R.string.settings_security_threshold_preset_amount, preset)
                                },
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_biometric_threshold_preset_$preset"),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedTextField(
                    value = customThresholdInput,
                    onValueChange = { raw ->
                        customThresholdInput = BiometricGatePolicy.sanitizeThresholdInput(raw)
                    },
                    label = { Text(stringResource(R.string.settings_security_threshold_custom_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_biometric_threshold_input"),
                )
                ThemedButton(
                    onClick = {
                        val parsed = customThresholdInput.toIntOrNull() ?: paymentThreshold
                        val clamped = BiometricGatePolicy.clampThreshold(parsed)
                        host.setBiometricPaymentThresholdLinden(clamped)
                        customThresholdInput = clamped.toString()
                    },
                    shape = buttonShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_biometric_threshold_apply"),
                ) {
                    Text(stringResource(R.string.settings_security_threshold_apply))
                }
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = stringResource(R.string.settings_security_biometric_account_title),
            summary = stringResource(
                if (savedAccountUnlockEnabled) {
                    R.string.settings_security_biometric_account_summary_on
                } else {
                    R.string.settings_security_biometric_account_summary_off
                },
            ),
            checked = savedAccountUnlockEnabled,
            onCheckedChange = { host.setBiometricSavedAccountUnlockEnabled(it) },
            modifier = Modifier.testTag("settings_biometric_account_unlock_toggle"),
        )
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = stringResource(R.string.settings_privacy_system_search_title),
            summary = stringResource(
                if (systemSearchIndexingEnabled) {
                    R.string.settings_privacy_system_search_summary_on
                } else {
                    R.string.settings_privacy_system_search_summary_off
                },
            ),
            checked = systemSearchIndexingEnabled,
            onCheckedChange = { host.setSystemSearchIndexingEnabled(it) },
            modifier = Modifier.testTag("settings_system_search_indexing_toggle"),
        )
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        SettingsLookAtPrivacySection(host = host)
    }
}

@Composable
private fun SettingsLookAtPrivacySection(host: ViewerHost) {
    val hideLookAtFromOthers by host.hideLookAtFromOthers.collectAsStateWithLifecycle()
    val dontSendAnyLookAt by host.dontSendAnyLookAt.collectAsStateWithLifecycle()
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()

    ThemedSectionTitle(stringResource(R.string.settings_privacy_lookat_section_title))
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_others_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_others_summary),
        checked = hideLookAtFromOthers,
        onCheckedChange = host::setHideLookAtFromOthers,
        modifier = Modifier.testTag("settings_lookat_hide_others_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_dont_send_any_summary),
        checked = dontSendAnyLookAt,
        onCheckedChange = host::setDontSendAnyLookAt,
        modifier = Modifier.testTag("settings_lookat_dont_send_any_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_crosshairs_summary),
        checked = showLookAtCrosshairs,
        onCheckedChange = host::setShowLookAtCrosshairs,
        modifier = Modifier.testTag("settings_lookat_show_crosshairs_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_names_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_names_summary),
        checked = showLookAtNames,
        onCheckedChange = host::setShowLookAtNames,
        modifier = Modifier.testTag("settings_lookat_show_names_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_hide_own_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_hide_own_summary),
        checked = hideOwnLookAtCrosshair,
        onCheckedChange = host::setHideOwnLookAtCrosshair,
        modifier = Modifier.testTag("settings_lookat_hide_own_toggle"),
    )
    ThemedSwitchRow(
        title = stringResource(R.string.world_quick_prefs_lookat_show_lines_title),
        summary = stringResource(R.string.world_quick_prefs_lookat_show_lines_summary),
        checked = showLookAtLines,
        onCheckedChange = host::setShowLookAtLines,
        modifier = Modifier.testTag("settings_lookat_show_lines_toggle"),
    )
}

@Composable
internal fun LocalRegionSettingsPanel(
    accentColor: androidx.compose.ui.graphics.Color,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { Prefs(context) }
    val status by LocalGridRuntime.status.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(prefs.localGridEnabled) }
    var shareable by remember { mutableStateOf(prefs.localGridShareable) }
    var previousStatus by remember { mutableStateOf<LocalGridStatus?>(null) }
    var statusLiveAnnouncement by remember { mutableStateOf<String?>(null) }
    var clipboardNotice by remember { mutableStateOf<String?>(null) }
    val loginUrl = (status as? LocalGridStatus.Hosting)?.loginUrl
    val inviteCode = (status as? LocalGridStatus.Hosting)?.inviteCode
    val effectiveEnabled = enabled || status is LocalGridStatus.Starting || status is LocalGridStatus.Hosting

    LaunchedEffect(status, shareable) {
        if (status is LocalGridStatus.Failed) enabled = false
        val prev = previousStatus
        if (prev != null && prev != status) {
            statusLiveAnnouncement = when (status) {
                is LocalGridStatus.Starting -> context.getString(R.string.settings_local_region_announce_starting)

                is LocalGridStatus.Hosting -> if (shareable) {
                    context.getString(R.string.settings_local_region_announce_hosting_lan)
                } else {
                    context.getString(R.string.settings_local_region_announce_hosting_device)
                }

                is LocalGridStatus.Stopped -> context.getString(R.string.settings_local_region_announce_stopped)

                is LocalGridStatus.Failed -> null
            }
        }
        previousStatus = status
    }

    fun applySettings(
        run: Boolean,
        lan: Boolean,
    ) {
        enabled = run
        shareable = lan
        prefs.localGridEnabled = run
        prefs.localGridShareable = lan
        val intent =
            Intent(context, LocalGridService::class.java)
                .putExtra(LocalGridService.EXTRA_ENABLED, run)
                .putExtra(LocalGridService.EXTRA_SHAREABLE, lan)
        if (run) {
            try {
                context.startForegroundService(intent)
            } catch (e: Exception) {
                enabled = false
                prefs.localGridEnabled = false
                LocalGridRuntime.update(
                    LocalGridStatus.Failed(
                        e.message ?: context.getString(R.string.settings_local_region_service_start_failed),
                    ),
                )
            }
        } else {
            context.stopService(intent)
            LocalGridRuntime.update(LocalGridStatus.Stopped)
        }
    }

    ThemedToolPanel(
        title = stringResource(R.string.settings_local_region_panel_title),
        subtitle =
        when {
            status is LocalGridStatus.Starting -> stringResource(R.string.settings_local_region_status_starting)
            status is LocalGridStatus.Hosting && shareable -> stringResource(R.string.settings_local_region_status_hosting_lan)
            status is LocalGridStatus.Hosting -> stringResource(R.string.settings_local_region_status_hosting_device)
            status is LocalGridStatus.Failed -> stringResource(R.string.settings_local_region_status_failed, (status as LocalGridStatus.Failed).message)
            else -> stringResource(R.string.settings_local_region_status_idle)
        },
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_local_region_panel"),
    ) {
        Text(
            stringResource(R.string.shell_more_a_compact_single_region_opensim),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_run_local_region),
            summary = stringResource(
                if (effectiveEnabled) {
                    R.string.settings_local_region_enabled_summary
                } else {
                    R.string.settings_local_region_disabled_summary
                },
            ),
            checked = effectiveEnabled,
            onCheckedChange = { applySettings(it, shareable) },
            modifier = Modifier.testTag("settings_local_region_toggle"),
        )
        Text(stringResource(R.string.shell_more_access), style = MaterialTheme.typography.labelLarge)
        Column(Modifier.selectableGroup()) {
            listOf(
                false to R.string.settings_local_region_access_device_only,
                true to R.string.settings_local_region_access_share_lan,
            ).forEach { (lan, labelRes) ->
                ThemedRadioRow(
                    title = stringResource(labelRes),
                    summary = stringResource(
                        if (lan) {
                            R.string.settings_local_region_lan_summary
                        } else {
                            R.string.settings_local_region_device_summary
                        },
                    ),
                    selected = shareable == lan,
                    onClick = { applySettings(effectiveEnabled, lan) },
                    modifier =
                    Modifier.testTag(
                        if (lan) "settings_local_region_lan" else "settings_local_region_device",
                    ),
                )
            }
        }
        if (!statusLiveAnnouncement.isNullOrBlank()) {
            Box(
                modifier =
                Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(announcement = statusLiveAnnouncement)
                    .testTag("settings_local_region_live_status"),
            )
        }
        if (loginUrl != null && status is LocalGridStatus.Hosting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(loginUrl, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                ThemedEntityActionButton(
                    actionLabel = stringResource(R.string.shell_more_copy),
                    entityName = stringResource(R.string.settings_local_region_entity_login_url),
                    style = EntityActionButtonStyle.TEXT,
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText(context.getString(R.string.settings_local_region_clipboard_login_url_label), loginUrl).toClipEntry(),
                            )
                            clipboardNotice = context.getString(R.string.settings_local_region_copied_login_url)
                        }
                    },
                )
            }
            if (shareable && inviteCode != null) {
                var showLocalRegionQr by rememberSaveable { mutableStateOf(false) }
                val localRegionQrPayload = remember(loginUrl, inviteCode) {
                    PairingPayloadCodec.encodeLocalRegion(loginUrl = loginUrl, inviteCode = inviteCode)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.shell_more_invite_code, inviteCode),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    ThemedEntityActionButton(
                        actionLabel = stringResource(R.string.shell_more_copy),
                        entityName = stringResource(R.string.settings_local_region_entity_invite_code),
                        style = EntityActionButtonStyle.TEXT,
                        onClick = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    SensitiveClipboard
                                        .newPlainText(context.getString(R.string.settings_local_region_clipboard_invite_code_label), inviteCode, isSensitive = true)
                                        .toClipEntry(),
                                )
                                clipboardNotice = context.getString(R.string.settings_local_region_copied_invite_code)
                            }
                        },
                    )
                }
                if (localRegionQrPayload != null) {
                    ThemedButton(
                        onClick = { showLocalRegionQr = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier =
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("settings_local_region_show_qr"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.QrCode2,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.qr_action_show))
                    }
                    if (showLocalRegionQr) {
                        QrPairingSheet(
                            title = stringResource(R.string.qr_sheet_title_local_region),
                            qrPayload = localRegionQrPayload,
                            summaryRows = listOf(
                                QrSummaryRow(stringResource(R.string.qr_summary_login_url), loginUrl),
                                QrSummaryRow(stringResource(R.string.qr_summary_invite_code), inviteCode),
                            ),
                            isSensitive = true,
                            copyActionLabel = stringResource(R.string.qr_copy_invite),
                            onCopyClick = {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        SensitiveClipboard
                                            .newPlainText(context.getString(R.string.settings_local_region_clipboard_invite_label), localRegionQrPayload, isSensitive = true)
                                            .toClipEntry(),
                                    )
                                    clipboardNotice = context.getString(R.string.settings_local_region_copied_pairing_uri)
                                }
                            },
                            onDismiss = { showLocalRegionQr = false },
                        )
                    }
                }
                Text(
                    stringResource(R.string.shell_more_add_this_login_url_as),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val copiedMessage = clipboardNotice
            if (!copiedMessage.isNullOrBlank()) {
                Text(
                    text = copiedMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier =
                    Modifier
                        .linkpointPoliteStatus()
                        .testTag("settings_local_region_clipboard_status"),
                )
            }
        } else if (status is LocalGridStatus.Failed) {
            Text(
                (status as LocalGridStatus.Failed).message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier =
                Modifier
                    .linkpointAssertiveAlert()
                    .testTag("settings_local_region_error"),
            )
        } else if (shareable && effectiveEnabled) {
            Text(
                stringResource(R.string.shell_more_the_share_address_appears_after),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsHudOverlayLayoutPanel(
    host: ViewerHost,
    accentColor: androidx.compose.ui.graphics.Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
    onEdit2dHudLayout: (() -> Unit)?,
) {
    val hudOverlayLayout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
    val hudClusterVisibility by host.hudClusterVisibility.collectAsStateWithLifecycle()
    ThemedToolPanel(
        title = stringResource(R.string.hud_layout_section_title),
        subtitle = stringResource(
            R.string.hud_layout_panel_subtitle,
            hudOverlayLayout.globalScalePercent,
            hudOverlayLayout.horizontalPaddingPercent,
            hudOverlayLayout.topPaddingPercent,
            hudOverlayLayout.bottomPaddingPercent,
        ),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_hud_overlay_layout_panel"),
    ) {
        HudOverlayLayoutControls(
            settings = hudOverlayLayout,
            onGlobalScaleChange = host::setGlobalHudScale,
            onTopEssentialsScaleChange = host::setHudTopEssentialsScale,
            onMovementPadScaleChange = host::setHudMovementPadScale,
            onActionClusterScaleChange = host::setHudActionClusterScale,
            onChatBarScaleChange = host::setHudChatBarScale,
            onMinimapScaleChange = host::setHudMinimapScale,
            onPerfOverlayScaleChange = host::setHudPerfOverlayScale,
            onHorizontalPaddingChange = host::setHudHorizontalPadding,
            onTopPaddingChange = host::setHudTopPadding,
            onBottomPaddingChange = host::setHudBottomPadding,
            onSelectPreset = host::applyHudPaddingPreset,
            onReset = host::resetHudOverlayLayoutSettings,
            onEdit2dLayout = onEdit2dHudLayout,
            tagPrefix = "settings_hud_layout",
            showSummary = true,
            visibility = hudClusterVisibility,
            onTopEssentialsBarVisibleChange = host::setHudTopEssentialsBarVisible,
            onMovementPadVisibleChange = host::setHudMovementPadVisible,
            onActionClusterVisibleChange = host::setHudActionClusterVisible,
            onBottomChatBarVisibleChange = host::setHudBottomChatBarVisible,
            onMiniMapVisibleChange = host::setMiniMapVisible,
            onPerformanceOverlaysVisibleChange = host::setPerformanceOverlaysVisible,
            onShowAllClusters = host::showAllHudClusters,
        )
    }
}

private fun formatLovenseError(
    ctx: android.content.Context,
    @androidx.annotation.StringRes errorRes: Int,
    err: Exception,
): String = ctx.getString(errorRes, err.message ?: ctx.getString(R.string.settings_lovense_unreachable))

private fun formatLovensePulseFeedback(
    ctx: android.content.Context,
    ok: Boolean,
    message: String,
): String = if (ok) {
    ctx.getString(R.string.settings_lovense_test_pulse_sent)
} else {
    ctx.getString(R.string.settings_lovense_test_pulse_failed, message)
}
