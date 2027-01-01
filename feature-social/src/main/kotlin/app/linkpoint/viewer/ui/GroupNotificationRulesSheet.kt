package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.data.GroupNotificationDeliveryMode
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.data.GroupSilenceDuration
import app.linkpoint.viewer.data.GroupSilenceRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.util.Locale
import app.linkpoint.feature.social.R as FeatureSocialR

private val QUIET_HOURS_PRESETS: List<Pair<Int, Int>> = listOf(
    (22 * 60) to (8 * 60),
    (22 * 60) to (7 * 60),
    (23 * 60) to (7 * 60),
    (0 * 60) to (8 * 60),
)

val GROUP_NOTIF_RULES_DEFAULT_EXPANDED_SECTIONS = listOf("deliveryMode")
val GROUP_NOTIF_RULES_DEFAULT_COLLAPSED_SECTIONS = listOf(
    "quietHours",
    "mutedSpamKeywords",
    "watchedKeywords",
)

fun isGroupNotificationRuleSectionDefaultExpanded(sectionId: String): Boolean = sectionId in GROUP_NOTIF_RULES_DEFAULT_EXPANDED_SECTIONS

/**
 * Compact Material 3 bottom sheet for configuring per-group notification delivery mode,
 * recurring quiet hours (reusing [AutomationScheduleWindow]), mention breakthrough,
 * muted spam keywords, watched group keywords, and one-tap temporary snooze presets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupNotificationRulesSheet(
    groupName: String,
    initialRule: GroupNotificationRule,
    activeSilenceRule: GroupSilenceRule?,
    onSaveRule: (GroupNotificationRule) -> Unit,
    onQuickSnooze: (GroupSilenceDuration) -> Unit,
    onUnmute: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = stringResource(FeatureSocialR.string.group_notif_rules_title),
        sheetState = sheetState,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 260.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("group_notif_rules_sheet"),
    ) {
        GroupNotificationRulesSheetContent(
            groupName = groupName,
            initialRule = initialRule,
            activeSilenceRule = activeSilenceRule,
            onSaveRule = { updated ->
                onSaveRule(updated)
                onDismiss()
            },
            onQuickSnooze = { duration ->
                onQuickSnooze(duration)
                onDismiss()
            },
            onUnmute = {
                onUnmute()
                onDismiss()
            },
        )
    }
}

@Composable
fun GroupNotificationRulesSheetContent(
    groupName: String,
    initialRule: GroupNotificationRule,
    activeSilenceRule: GroupSilenceRule?,
    onSaveRule: (GroupNotificationRule) -> Unit,
    onQuickSnooze: (GroupSilenceDuration) -> Unit,
    onUnmute: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    var deliveryMode by remember(initialRule) { mutableStateOf(initialRule.deliveryMode) }
    var digestIntervalMinutes by remember(initialRule) {
        mutableIntStateOf(GroupNotificationRule.sanitizeDigestIntervalMinutes(initialRule.digestIntervalMinutes))
    }
    var quietHoursEnabled by remember(initialRule) { mutableStateOf(initialRule.quietHours != null) }
    var quietStartMinute by remember(initialRule) {
        mutableIntStateOf(initialRule.quietHours?.startMinuteOfDay ?: GroupNotificationRule.DEFAULT_QUIET_HOURS.startMinuteOfDay)
    }
    var quietEndMinute by remember(initialRule) {
        mutableIntStateOf(initialRule.quietHours?.endMinuteOfDay ?: GroupNotificationRule.DEFAULT_QUIET_HOURS.endMinuteOfDay)
    }
    var quietDays by remember(initialRule) {
        mutableStateOf(
            initialRule.quietHours?.daysOfWeek?.takeIf { it.isNotEmpty() }
                ?: GroupNotificationRule.DEFAULT_QUIET_HOURS.daysOfWeek,
        )
    }
    var allowMentionsDuringQuiet by remember(initialRule) {
        mutableStateOf(initialRule.allowMentionsDuringQuietHours)
    }
    var showQuietTimeEditor by remember { mutableStateOf(false) }
    var quietStartInput by remember(quietStartMinute) {
        mutableStateOf(AutomationScheduleWindow.formatMinute(quietStartMinute))
    }
    var quietEndInput by remember(quietEndMinute) {
        mutableStateOf(AutomationScheduleWindow.formatMinute(quietEndMinute))
    }
    var spamKeywords by remember(initialRule) {
        mutableStateOf(KeywordAlertMatcher.parseKeywords(initialRule.negativeKeywords))
    }
    var spamDraft by remember { mutableStateOf("") }
    var watchedKeywords by remember(initialRule) {
        mutableStateOf(KeywordAlertMatcher.parseKeywords(initialRule.positiveKeywords))
    }
    var watchedDraft by remember { mutableStateOf("") }
    var showSnoozeMenu by remember { mutableStateOf(false) }
    var quietHoursExpanded by remember(initialRule) {
        mutableStateOf(isGroupNotificationRuleSectionDefaultExpanded("quietHours"))
    }
    var spamKeywordsExpanded by remember(initialRule) {
        mutableStateOf(isGroupNotificationRuleSectionDefaultExpanded("mutedSpamKeywords"))
    }
    var watchedKeywordsExpanded by remember(initialRule) {
        mutableStateOf(isGroupNotificationRuleSectionDefaultExpanded("watchedKeywords"))
    }

    fun commitSpamDraft() {
        val added = KeywordAlertMatcher.parseKeywords(spamDraft)
        if (added.isNotEmpty()) {
            spamKeywords = mergeKeywordChips(spamKeywords, added)
            spamDraft = ""
        }
    }

    fun commitWatchedDraft() {
        val added = KeywordAlertMatcher.parseKeywords(watchedDraft)
        if (added.isNotEmpty()) {
            watchedKeywords = mergeKeywordChips(watchedKeywords, added)
            watchedDraft = ""
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Header: Title, group name, and top-right Snooze button
        val stackHeader = currentEffectiveFontScale() >= 1.5f
        val titleBlock: @Composable (Modifier) -> Unit = { titleModifier ->
            Column(modifier = titleModifier) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_notif_rules_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                Text(
                    text = groupName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        val snoozeButtonBlock: @Composable () -> Unit = {
            Box {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .themedAudioClickable(role = Role.Button, shape = look.buttonShape) { showSnoozeMenu = true }
                        .padding(horizontal = density.controlHorizontalPadding)
                        .testTag("group_notif_rules_snooze_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.group_notif_rules_snooze_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.primary,
                    )
                }
                ThemedDropdownMenu(
                    expanded = showSnoozeMenu,
                    onDismissRequest = { showSnoozeMenu = false },
                    modifier = Modifier.testTag("group_notif_rules_snooze_menu"),
                ) {
                    if (activeSilenceRule != null) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(ViewerResourceBridge.stringResByName("group_mute_option_unmute", "Unmute"))) },
                            onClick = {
                                showSnoozeMenu = false
                                onUnmute()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("group_notif_rules_snooze_unmute"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(FeatureSocialR.string.group_mute_option_15m)) },
                        onClick = {
                            showSnoozeMenu = false
                            onQuickSnooze(GroupSilenceDuration.FIFTEEN_MINUTES)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_notif_rules_snooze_15m"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(ViewerResourceBridge.stringResByName("group_mute_option_1h", "Snooze 1 hour"))) },
                        onClick = {
                            showSnoozeMenu = false
                            onQuickSnooze(GroupSilenceDuration.ONE_HOUR)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_notif_rules_snooze_1h"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(FeatureSocialR.string.group_mute_option_until_relog)) },
                        onClick = {
                            showSnoozeMenu = false
                            onQuickSnooze(GroupSilenceDuration.UNTIL_RELOG)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_notif_rules_snooze_until_relog"),
                    )
                }
            }
        }
        if (stackHeader) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
            ) {
                titleBlock(Modifier.fillMaxWidth())
                snoozeButtonBlock()
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.listSpacing),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                titleBlock(Modifier.weight(1f))
                snoozeButtonBlock()
            }
        }

        // Scrollable body
        Column(
            modifier = Modifier
                .compactChromeAdaptiveVerticalScroll(columnScope = this)
                .padding(horizontal = density.screenPadding, vertical = density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            // Section 1: Delivery mode
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_notif_rules_delivery_mode_heading),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                DeliveryModeOptionCard(
                    title = stringResource(FeatureSocialR.string.group_notif_mode_all_title),
                    subtitle = stringResource(FeatureSocialR.string.group_notif_mode_all_subtitle),
                    selected = deliveryMode == GroupNotificationDeliveryMode.ALL,
                    onClick = { deliveryMode = GroupNotificationDeliveryMode.ALL },
                    testTag = "group_notif_mode_all",
                )
                DeliveryModeOptionCard(
                    title = stringResource(ViewerResourceBridge.stringResByName("group_notif_mode_mentions_title", "Mentions & keywords only")),
                    subtitle = stringResource(FeatureSocialR.string.group_notif_mode_mentions_subtitle),
                    selected = deliveryMode == GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS,
                    onClick = { deliveryMode = GroupNotificationDeliveryMode.MENTIONS_AND_KEYWORDS },
                    testTag = "group_notif_mode_mentions",
                )
                DeliveryModeOptionCard(
                    title = stringResource(ViewerResourceBridge.stringResByName("group_notif_mode_digest_title", "Batched digest")),
                    subtitle = stringResource(FeatureSocialR.string.group_notif_mode_digest_subtitle, digestIntervalMinutes),
                    selected = deliveryMode == GroupNotificationDeliveryMode.BATCHED_DIGEST,
                    onClick = { deliveryMode = GroupNotificationDeliveryMode.BATCHED_DIGEST },
                    testTag = "group_notif_mode_digest",
                )
                if (deliveryMode == GroupNotificationDeliveryMode.BATCHED_DIGEST) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        for (minutes in GroupNotificationRule.DIGEST_INTERVAL_OPTIONS_MINUTES) {
                            ThemedChip(
                                label = stringResource(FeatureSocialR.string.group_notif_digest_interval_option, minutes),
                                checked = digestIntervalMinutes == minutes,
                                onClick = { digestIntervalMinutes = minutes },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("group_notif_digest_interval_$minutes"),
                            )
                        }
                    }
                }
                DeliveryModeOptionCard(
                    title = stringResource(FeatureSocialR.string.group_notif_mode_muted_title),
                    subtitle = stringResource(FeatureSocialR.string.group_notif_mode_muted_subtitle),
                    selected = deliveryMode == GroupNotificationDeliveryMode.MUTED,
                    onClick = { deliveryMode = GroupNotificationDeliveryMode.MUTED },
                    testTag = "group_notif_mode_muted",
                )
            }

            // Section 2: Quiet hours (default collapsed with schedule summary / active badge)
            val quietRangeLabel = "${AutomationScheduleWindow.formatMinute(quietStartMinute)} - " +
                AutomationScheduleWindow.formatMinute(quietEndMinute)
            ThemedAccordionSection(
                title = stringResource(FeatureSocialR.string.group_notif_rules_quiet_hours_heading),
                expanded = quietHoursExpanded,
                onToggle = { quietHoursExpanded = !quietHoursExpanded },
                summary = if (quietHoursEnabled) {
                    quietRangeLabel
                } else {
                    stringResource(FeatureSocialR.string.group_notif_quiet_hours_local_time)
                },
                hasActiveOverride = quietHoursEnabled,
                activeBadgeText = if (quietHoursEnabled) quietRangeLabel else null,
                activeBadgeTestTag = "group_notif_quiet_hours_active_badge",
                containerModifier = Modifier.testTag("group_notif_quiet_hours_accordion"),
                modifier = Modifier.testTag("group_notif_quiet_hours_toggle"),
            ) {
                GroupQuietHoursCard(
                    quietRangeLabel = quietRangeLabel,
                    quietHoursEnabled = quietHoursEnabled,
                    onQuietHoursEnabledChange = { enabled ->
                        quietHoursEnabled = enabled
                        if (!enabled) showQuietTimeEditor = false
                    },
                    showQuietTimeEditor = showQuietTimeEditor,
                    onToggleQuietTimeEditor = { showQuietTimeEditor = !showQuietTimeEditor },
                    quietStartMinute = quietStartMinute,
                    quietEndMinute = quietEndMinute,
                    quietStartInput = quietStartInput,
                    quietEndInput = quietEndInput,
                    onSelectPreset = { presetStart, presetEnd ->
                        quietStartMinute = presetStart
                        quietEndMinute = presetEnd
                        quietStartInput = AutomationScheduleWindow.formatMinute(presetStart)
                        quietEndInput = AutomationScheduleWindow.formatMinute(presetEnd)
                    },
                    onQuietStartInputChange = { raw ->
                        quietStartInput = raw
                        AutomationScheduleWindow.parseTimeToMinute(raw)?.let {
                            quietStartMinute = it
                        }
                    },
                    onQuietEndInputChange = { raw ->
                        quietEndInput = raw
                        AutomationScheduleWindow.parseTimeToMinute(raw)?.let {
                            quietEndMinute = it
                        }
                    },
                    quietDays = quietDays,
                    onToggleQuietDay = { isoDay ->
                        quietDays = if (isoDay in quietDays) {
                            quietDays - isoDay
                        } else {
                            quietDays + isoDay
                        }
                    },
                    allowMentionsDuringQuiet = allowMentionsDuringQuiet,
                    onAllowMentionsDuringQuietChange = { allowMentionsDuringQuiet = it },
                )
            }

            // Section 3: Muted spam keywords (default collapsed with keyword count badge)
            val spamHeading = stringResource(FeatureSocialR.string.group_notif_muted_spam_keywords_heading)
            ThemedAccordionSection(
                title = spamHeading,
                expanded = spamKeywordsExpanded,
                onToggle = { spamKeywordsExpanded = !spamKeywordsExpanded },
                count = spamKeywords.size,
                activeCount = spamKeywords.size,
                countBadgeTestTag = "group_notif_spam_keywords_count_badge",
                activeBadgeTestTag = "group_notif_spam_keywords_active_badge",
                containerModifier = Modifier.testTag("group_notif_spam_keywords_accordion"),
                modifier = Modifier.testTag("group_notif_spam_keywords_toggle"),
            ) {
                KeywordChipEditorSection(
                    heading = spamHeading,
                    showHeading = false,
                    placeholder = stringResource(FeatureSocialR.string.group_notif_muted_spam_keywords_placeholder),
                    draft = spamDraft,
                    onDraftChange = { spamDraft = it },
                    onCommitDraft = ::commitSpamDraft,
                    chips = spamKeywords,
                    onRemoveChip = { word -> spamKeywords = spamKeywords.filterNot { it.equals(word, ignoreCase = true) } },
                    inputTestTag = "group_notif_spam_keyword_input",
                    addButtonTestTag = "group_notif_spam_keyword_add",
                    chipTestTagPrefix = "group_notif_spam_chip_",
                )
            }

            // Section 4: Per-group watched keywords (default collapsed with keyword count badge)
            val watchedHeading = stringResource(FeatureSocialR.string.group_notif_watched_keywords_heading)
            ThemedAccordionSection(
                title = watchedHeading,
                expanded = watchedKeywordsExpanded,
                onToggle = { watchedKeywordsExpanded = !watchedKeywordsExpanded },
                count = watchedKeywords.size,
                activeCount = watchedKeywords.size,
                countBadgeTestTag = "group_notif_watched_keywords_count_badge",
                activeBadgeTestTag = "group_notif_watched_keywords_active_badge",
                containerModifier = Modifier.testTag("group_notif_watched_keywords_accordion"),
                modifier = Modifier.testTag("group_notif_watched_keywords_toggle"),
            ) {
                KeywordChipEditorSection(
                    heading = watchedHeading,
                    showHeading = false,
                    placeholder = stringResource(FeatureSocialR.string.group_notif_watched_keywords_placeholder),
                    draft = watchedDraft,
                    onDraftChange = { watchedDraft = it },
                    onCommitDraft = ::commitWatchedDraft,
                    chips = watchedKeywords,
                    onRemoveChip = { word -> watchedKeywords = watchedKeywords.filterNot { it.equals(word, ignoreCase = true) } },
                    inputTestTag = "group_notif_watched_keyword_input",
                    addButtonTestTag = "group_notif_watched_keyword_add",
                    chipTestTagPrefix = "group_notif_watched_chip_",
                )
            }

            Spacer(modifier = Modifier.height(density.microSpacing))
        }

        // Sticky bottom Save rules bar
        ThemedHorizontalDivider()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.rowVerticalPadding),
        ) {
            ThemedButton(
                onClick = {
                    val finalSpam = mergeKeywordChips(spamKeywords, KeywordAlertMatcher.parseKeywords(spamDraft))
                    val finalWatched = mergeKeywordChips(watchedKeywords, KeywordAlertMatcher.parseKeywords(watchedDraft))
                    val window = if (quietHoursEnabled) {
                        AutomationScheduleWindow(
                            startMinuteOfDay = quietStartMinute,
                            endMinuteOfDay = quietEndMinute,
                            daysOfWeek = quietDays,
                        )
                    } else {
                        null
                    }
                    onSaveRule(
                        initialRule.copy(
                            deliveryMode = deliveryMode,
                            quietHours = window,
                            allowMentionsDuringQuietHours = allowMentionsDuringQuiet,
                            digestIntervalMinutes = digestIntervalMinutes,
                            positiveKeywords = finalWatched.joinToString(", "),
                            negativeKeywords = finalSpam.joinToString(", "),
                        ),
                    )
                },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_notif_rules_save_button"),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_notif_rules_save_action),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun DeliveryModeOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = if (selected) cs.secondaryContainer else cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        ThemedRadioRow(
            title = title,
            summary = subtitle,
            selected = selected,
            onClick = onClick,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun KeywordChipEditorSection(
    heading: String,
    placeholder: String,
    draft: String,
    onDraftChange: (String) -> Unit,
    onCommitDraft: () -> Unit,
    chips: List<String>,
    onRemoveChip: (String) -> Unit,
    inputTestTag: String,
    addButtonTestTag: String,
    chipTestTagPrefix: String,
    showHeading: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (showHeading) {
            Text(
                text = heading,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedTextField(
                value = draft,
                onValueChange = onDraftChange,
                accessibilityLabel = heading,
                placeholder = { Text(placeholder) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onCommitDraft() }),
                modifier = Modifier
                    .weight(1f)
                    .testTag(inputTestTag),
            )
            ThemedButton(
                onClick = onCommitDraft,
                enabled = draft.isNotBlank(),
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(addButtonTestTag),
            ) {
                Text(stringResource(FeatureSocialR.string.group_notif_keyword_add_action))
            }
        }
        if (chips.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                for (word in chips) {
                    val removeCd = stringResource(FeatureSocialR.string.group_notif_keyword_remove_cd, word)
                    ThemedSurface(
                        onClick = { onRemoveChip(word) },
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics(mergeDescendants = true) { contentDescription = removeCd }
                            .testTag("$chipTestTagPrefix${word.lowercase(Locale.ROOT)}"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.padding(
                                horizontal = density.controlHorizontalPadding,
                                vertical = density.compactSpacing,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        ) {
                            Text(
                                text = word,
                                style = MaterialTheme.typography.labelMedium,
                                color = contentCs.onSurface,
                            )
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = null,
                                tint = contentCs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

fun formatQuietHoursRange(
    window: AutomationScheduleWindow,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String {
    val startHour = (window.startMinuteOfDay / 60).coerceIn(0, 23)
    val startMin = (window.startMinuteOfDay % 60).coerceIn(0, 59)
    val endHour = (window.endMinuteOfDay / 60).coerceIn(0, 23)
    val endMin = (window.endMinuteOfDay % 60).coerceIn(0, 59)
    return LocaleFormatters.format("%02d:%02d–%02d:%02d", startHour, startMin, endHour, endMin, locale = locale)
}

private fun mergeKeywordChips(
    existing: List<String>,
    additions: List<String>,
): List<String> {
    if (additions.isEmpty()) return existing
    val seen = existing.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    val merged = ArrayList<String>(existing.size + additions.size)
    val _ = merged.addAll(existing)
    for (term in additions) {
        if (seen.add(term.lowercase(Locale.ROOT))) {
            val _ = merged.add(term)
        }
    }
    return merged
}

@Composable
private fun GroupQuietHoursCard(
    quietRangeLabel: String,
    quietHoursEnabled: Boolean,
    onQuietHoursEnabledChange: (Boolean) -> Unit,
    showQuietTimeEditor: Boolean,
    onToggleQuietTimeEditor: () -> Unit,
    quietStartMinute: Int,
    quietEndMinute: Int,
    quietStartInput: String,
    quietEndInput: String,
    onSelectPreset: (Int, Int) -> Unit,
    onQuietStartInputChange: (String) -> Unit,
    onQuietEndInputChange: (String) -> Unit,
    quietDays: Set<Int>,
    onToggleQuietDay: (Int) -> Unit,
    allowMentionsDuringQuiet: Boolean,
    onAllowMentionsDuringQuietChange: (Boolean) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedAccordionBodyContainer(
        containerColor = look.cardSurface,
        shape = look.cardShape,
        boxedContentPadding = PaddingValues(density.cardPadding),
        modifier = Modifier.fillMaxWidth(),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            val quietToggleCd = stringResource(FeatureSocialR.string.group_notif_quiet_hours_toggle_cd, quietRangeLabel)
            val stateTokens = rememberThemedControlStateTokens()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .themedAudioClickable(
                            enabled = quietHoursEnabled,
                            role = Role.Button,
                            shape = look.buttonShape,
                            stateTokens = stateTokens,
                            onClick = onToggleQuietTimeEditor,
                        )
                        .testTag("group_notif_quiet_hours_range_button"),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = quietRangeLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (quietHoursEnabled) contentCs.onSurface else stateTokens.listRowDisabledTitleColor,
                    )
                    Text(
                        text = stringResource(FeatureSocialR.string.group_notif_quiet_hours_local_time),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (quietHoursEnabled) contentCs.onSurfaceVariant else stateTokens.listRowDisabledIconColor,
                    )
                }
                ThemedSwitch(
                    checked = quietHoursEnabled,
                    onCheckedChange = onQuietHoursEnabledChange,
                    modifier = Modifier
                        .semantics { contentDescription = quietToggleCd }
                        .testTag("group_notif_quiet_hours_switch"),
                )
            }

            if (quietHoursEnabled && showQuietTimeEditor) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    for ((presetStart, presetEnd) in QUIET_HOURS_PRESETS) {
                        val label = "${AutomationScheduleWindow.formatMinute(presetStart)}-${AutomationScheduleWindow.formatMinute(presetEnd)}"
                        ThemedChip(
                            label = label,
                            checked = quietStartMinute == presetStart && quietEndMinute == presetEnd,
                            onClick = { onSelectPreset(presetStart, presetEnd) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedTextField(
                        value = quietStartInput,
                        onValueChange = onQuietStartInputChange,
                        label = { Text(stringResource(FeatureSocialR.string.group_notif_quiet_hours_start_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("group_notif_quiet_start_input"),
                    )
                    ThemedTextField(
                        value = quietEndInput,
                        onValueChange = onQuietEndInputChange,
                        label = { Text(stringResource(FeatureSocialR.string.group_notif_quiet_hours_end_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("group_notif_quiet_end_input"),
                    )
                }
            }

            val daySpecs = listOf(
                1 to (stringResource(FeatureSocialR.string.group_notif_day_mon_short) to stringResource(FeatureSocialR.string.group_notif_day_mon)),
                2 to (stringResource(FeatureSocialR.string.group_notif_day_tue_short) to stringResource(FeatureSocialR.string.group_notif_day_tue)),
                3 to (stringResource(FeatureSocialR.string.group_notif_day_wed_short) to stringResource(FeatureSocialR.string.group_notif_day_wed)),
                4 to (stringResource(FeatureSocialR.string.group_notif_day_thu_short) to stringResource(FeatureSocialR.string.group_notif_day_thu)),
                5 to (stringResource(FeatureSocialR.string.group_notif_day_fri_short) to stringResource(FeatureSocialR.string.group_notif_day_fri)),
                6 to (stringResource(FeatureSocialR.string.group_notif_day_sat_short) to stringResource(FeatureSocialR.string.group_notif_day_sat)),
                7 to (stringResource(FeatureSocialR.string.group_notif_day_sun_short) to stringResource(FeatureSocialR.string.group_notif_day_sun)),
            )
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                for ((isoDay, labels) in daySpecs) {
                    val (shortLabel, fullDayName) = labels
                    val isSelected = isoDay in quietDays
                    val isActive = quietHoursEnabled && isSelected
                    val stateText = if (isActive) {
                        stringResource(FeatureSocialR.string.group_notif_day_selected_state)
                    } else {
                        stringResource(FeatureSocialR.string.group_notif_day_unselected_state)
                    }
                    val chipContainerColor = when {
                        !quietHoursEnabled && isSelected -> stateTokens.chipDisabledSelectedContainerColor
                        !quietHoursEnabled -> stateTokens.chipDisabledContainerColor
                        isActive -> contentCs.primaryContainer
                        else -> contentCs.surfaceContainerHighest
                    }
                    val chipContentColor = when {
                        !quietHoursEnabled && isSelected -> stateTokens.chipDisabledSelectedContentColor
                        !quietHoursEnabled -> stateTokens.chipDisabledContentColor
                        isActive -> contentCs.onPrimaryContainer
                        else -> contentCs.onSurfaceVariant
                    }
                    val chipBorderColor = when {
                        !quietHoursEnabled && isSelected -> stateTokens.chipDisabledSelectedBorderColor
                        !quietHoursEnabled -> stateTokens.chipDisabledBorderColor
                        else -> null
                    }
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(look.badgeShape)
                            .themedAudioClickable(
                                enabled = quietHoursEnabled,
                                role = Role.Checkbox,
                                shape = look.badgeShape,
                                stateTokens = stateTokens,
                            ) {
                                onToggleQuietDay(isoDay)
                            }
                            .semantics {
                                contentDescription = fullDayName
                                stateDescription = stateText
                            }
                            .testTag("group_notif_quiet_day_$isoDay"),
                        contentAlignment = Alignment.Center,
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = look.badgeShape,
                            containerColor = chipContainerColor,
                            borderColor = chipBorderColor,
                            modifier = Modifier.defaultMinSize(minWidth = 36.dp, minHeight = 36.dp),
                        ) {
                            Box(
                                modifier = Modifier.defaultMinSize(minWidth = 36.dp, minHeight = 36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = chipContentColor,
                                )
                            }
                        }
                    }
                }
            }

            ThemedHorizontalDivider()

            val allowMentionsTitle = stringResource(FeatureSocialR.string.group_notif_allow_mentions_quiet_hours)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = allowMentionsTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (quietHoursEnabled) contentCs.onSurface else stateTokens.listRowDisabledTitleColor,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = density.controlHorizontalPadding),
                )
                ThemedSwitch(
                    checked = allowMentionsDuringQuiet,
                    onCheckedChange = onAllowMentionsDuringQuietChange,
                    enabled = quietHoursEnabled,
                    modifier = Modifier
                        .semantics { contentDescription = allowMentionsTitle }
                        .testTag("group_notif_allow_mentions_quiet_switch"),
                )
            }
        }
    }
}
