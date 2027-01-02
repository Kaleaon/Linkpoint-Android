package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaFilterPromptRequest
import app.linkpoint.core.audio.MediaFilterSnapshot
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Unknown-host consent dialog for Linkpoint's Firestorm-parity media domain filter.
 *
 * Displays the media source badge (Parcel Music, Parcel Media, or Shared Media), normalized domain,
 * IP exposure warning, and four full-width actions (Always Allow Domain, Allow Once, Deny Once,
 * Always Block Domain).
 */
@Composable
fun MediaFilterConsentDialog(
    prompt: MediaFilterPromptRequest,
    onDecision: (MediaDomainDecision) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val (sourceLabelRes, sourceIcon) = when (prompt.source) {
        MediaFilterSource.PARCEL_MUSIC -> FeatureWorldToolsR.string.world_media_filter_source_parcel_music to LinkpointIcons.Media.AudioStream
        MediaFilterSource.PARCEL_MEDIA -> FeatureWorldToolsR.string.world_media_filter_source_parcel_media to LinkpointIcons.Media.Play
        MediaFilterSource.SHARED_MEDIA -> FeatureWorldToolsR.string.world_media_filter_source_shared_media to LinkpointIcons.Media.ParcelStream
    }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_media_filter_prompt_title),
        onDismissRequest = { onDecision(MediaDomainDecision.DENY_ONCE) },
        maxWidth = 380.dp,
        closeTestTag = "media_filter_consent_close",
        modifier = Modifier.testTag("media_filter_consent_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
                modifier = Modifier
                    .clip(LocalLinkpointLook.current.tileShape)
                    .background(contentCs.surfaceContainerHighest)
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                    .testTag("media_filter_source_badge"),
            ) {
                Icon(
                    imageVector = sourceIcon,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(sourceLabelRes),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.primary,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(LocalLinkpointLook.current.cardShape)
                    .background(contentCs.surfaceContainerLowest)
                    .padding(densityTokens.cardContentPadding)
                    .testTag("media_filter_domain_card"),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
            ) {
                val isLargeFont = currentEffectiveFontScale() >= 1.5f
                val domainScrollState = rememberScrollState()
                val domainScrollScope = rememberCoroutineScope()
                val composeDensity = LocalDensity.current
                val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                LaunchedEffect(prompt.domain) {
                    domainScrollState.scrollTo(0)
                }
                val canScrollDomain = isLargeFont && domainScrollState.maxValue > 0
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onKeyEvent { event ->
                            if (!canScrollDomain || event.type != KeyEventType.KeyDown) {
                                return@onKeyEvent false
                            }
                            val stepPx = with(composeDensity) { DOMAIN_DPAD_SCROLL_STEP_DP.toPx() }
                            val horizontalSign = if (isRtl) -1f else 1f
                            when (event.key) {
                                Key.DirectionRight -> {
                                    val _ = domainScrollScope.launch {
                                        val _ = domainScrollState.scrollBy(stepPx * horizontalSign)
                                    }
                                    true
                                }

                                Key.DirectionLeft -> {
                                    val _ = domainScrollScope.launch {
                                        val _ = domainScrollState.scrollBy(-stepPx * horizontalSign)
                                    }
                                    true
                                }

                                else -> false
                            }
                        }
                        .linkpointFocusable(
                            shape = LocalLinkpointLook.current.tileShape,
                            enabled = canScrollDomain,
                        )
                        .testTag("media_filter_prompt_domain"),
                ) {
                    Text(
                        text = prompt.domain,
                        style = if (isLargeFont) {
                            MaterialTheme.typography.bodySmall
                        } else {
                            MaterialTheme.typography.titleSmall
                        },
                        color = contentCs.primary,
                        maxLines = if (isLargeFont) 1 else Int.MAX_VALUE,
                        softWrap = !isLargeFont,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (isLargeFont) Modifier.horizontalScroll(domainScrollState) else Modifier),
                    )
                }
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_media_filter_ip_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalLinkpointDensity.current.microSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = { onDecision(MediaDomainDecision.ALWAYS_ALLOW) },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("media_filter_always_allow"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_media_filter_action_always_allow))
                }
                ThemedButton(
                    onClick = { onDecision(MediaDomainDecision.ALLOW_ONCE) },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("media_filter_allow_once"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_media_filter_action_allow_once))
                }
                ThemedButton(
                    onClick = { onDecision(MediaDomainDecision.DENY_ONCE) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("media_filter_deny_once"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_media_filter_action_deny_once))
                }
                ThemedButton(
                    onClick = { onDecision(MediaDomainDecision.ALWAYS_BLOCK) },
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("media_filter_always_block"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_media_filter_action_always_block))
                }
            }
        }
    }
}

/**
 * Per-account Allowed Domains and Blocked Domains manager modeled after Firestorm's
 * `Manage Media Sites` (`FloaterMediaLists`).
 */
@Composable
fun ManageMediaSitesDialog(
    snapshot: MediaFilterSnapshot,
    onAddAllowed: (String) -> Boolean,
    onAddBlocked: (String) -> Boolean,
    onRemoveAllowed: (String) -> Boolean,
    onRemoveBlocked: (String) -> Boolean,
    onClearSessionDecisions: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var domainInput by remember { mutableStateOf("") }
    var invalidInput by remember { mutableStateOf(false) }

    val invalidErrorMsg = stringResource(FeatureWorldToolsR.string.world_media_filter_invalid_domain_error)
    val activeDomains = if (selectedTab == 0) snapshot.allowedDomains else snapshot.blockedDomains

    fun submitDomain() {
        val trimmed = domainInput.trim()
        if (trimmed.isEmpty()) {
            invalidInput = true
            return
        }
        val added = if (selectedTab == 0) onAddAllowed(trimmed) else onAddBlocked(trimmed)
        if (added) {
            domainInput = ""
            invalidInput = false
        } else {
            invalidInput = true
        }
    }

    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_media_filter_manage_title),
        subtitle = stringResource(
            ViewerResourceBridge.stringResByName("world_media_filter_counts_summary", "%1\$d allowed, %2\$d blocked"),
            snapshot.allowedDomains.size,
            snapshot.blockedDomains.size,
        ),
        onDismissRequest = onDismiss,
        closeTestTag = "media_filter_manage_close",
        modifier = Modifier.testTag("media_filter_manage_dialog"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(
                        FeatureWorldToolsR.string.world_media_filter_tab_allowed,
                        snapshot.allowedDomains.size,
                    ),
                    icon = LinkpointIcons.Media.AudioStream,
                    selected = selectedTab == 0,
                    onClick = {
                        selectedTab = 0
                        invalidInput = false
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("media_filter_tab_allowed"),
                )
                ThemedChip(
                    label = stringResource(
                        FeatureWorldToolsR.string.world_media_filter_tab_blocked,
                        snapshot.blockedDomains.size,
                    ),
                    selected = selectedTab == 1,
                    onClick = {
                        selectedTab = 1
                        invalidInput = false
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("media_filter_tab_blocked"),
                )
            }

            val stackDomainInput = currentEffectiveFontScale() >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
            val domainInputField = rememberMovableSlot(transitionKey = stackDomainInput) { fieldModifier ->
                ThemedTextField(
                    value = domainInput,
                    onValueChange = {
                        domainInput = it
                        if (invalidInput) invalidInput = false
                    },
                    label = { Text(stringResource(FeatureWorldToolsR.string.world_media_filter_domain_input_label)) },
                    placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_media_filter_domain_input_placeholder)) },
                    singleLine = true,
                    isError = invalidInput,
                    errorMessage = if (invalidInput) invalidErrorMsg else null,
                    supportingText = if (invalidInput) {
                        { Text(invalidErrorMsg) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitDomain() }),
                    modifier = fieldModifier.testTag("media_filter_domain_input"),
                )
            }
            val addDomainButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                ThemedButton(
                    onClick = { submitDomain() },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("media_filter_add_domain_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_media_filter_action_add))
                }
            }
            if (stackDomainInput) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    domainInputField(Modifier.fillMaxWidth())
                    addDomainButton(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    verticalAlignment = Alignment.Top,
                ) {
                    domainInputField(Modifier.weight(1f))
                    addDomainButton(Modifier.padding(top = LocalLinkpointDensity.current.microSpacing))
                }
            }

            ThemedHorizontalDivider()

            if (activeDomains.isEmpty()) {
                Text(
                    text = if (selectedTab == 0) {
                        stringResource(FeatureWorldToolsR.string.world_media_filter_empty_allowed)
                    } else {
                        stringResource(FeatureWorldToolsR.string.world_media_filter_empty_blocked)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("media_filter_empty_list"),
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
                ) {
                    activeDomains.forEach { domain ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(LocalLinkpointLook.current.tileShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing, top = LocalLinkpointDensity.current.microSpacing, bottom = LocalLinkpointDensity.current.microSpacing)
                                .testTag("media_filter_row_$domain"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = domain,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            ThemedIconButton(
                                onClick = {
                                    val _ = if (selectedTab == 0) {
                                        onRemoveAllowed(domain)
                                    } else {
                                        onRemoveBlocked(domain)
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("media_filter_remove_$domain"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Trash,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.world_media_filter_remove_domain_cd, domain),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }

            if (snapshot.hasSessionDecisions) {
                ThemedHorizontalDivider()
                ThemedButton(
                    onClick = onClearSessionDecisions,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("media_filter_clear_session_button"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_media_filter_clear_session_decisions))
                }
            }
        }
    }
}

private val DOMAIN_DPAD_SCROLL_STEP_DP = 48.dp
