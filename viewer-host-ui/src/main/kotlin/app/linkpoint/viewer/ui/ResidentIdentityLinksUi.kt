package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.linkContactAlt
import app.linkpoint.viewer.restoreContactAltGroup
import app.linkpoint.viewer.setContactNote
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.LocalInsideModalWindow
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeaderTitleSemantics
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.unlinkContactAlt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Formats encounter location and count subtitle (e.g. "Met at Plaza, Sandbox · 3 times"), or null if none. */
@Composable
fun formatEncounterContextSubtitle(person: RecentPerson): String? {
    val region = person.lastRegionName?.trim()?.takeIf { it.isNotEmpty() }
    val parcel = person.lastParcelName?.trim()?.takeIf { it.isNotEmpty() }
    val count = person.encounterCount.coerceAtLeast(1)
    return when {
        parcel != null && region != null && count > 1 ->
            pluralStringResource(UiComponentsR.plurals.social_recent_encounter_parcel_region_count, count, parcel, region, count)

        parcel != null && region != null ->
            stringResource(UiComponentsR.string.social_recent_encounter_parcel_region, parcel, region)

        region != null && count > 1 ->
            pluralStringResource(UiComponentsR.plurals.social_recent_encounter_region_count, count, region, count)

        region != null ->
            stringResource(UiComponentsR.string.social_recent_encounter_region, region)

        count > 1 ->
            pluralStringResource(UiComponentsR.plurals.social_recent_encounter_count_only, count, count)

        else -> null
    }
}

/** Resolves a display label for [residentId] using alias, knownNames, or short UUID fallback. */
fun resolveIdentityResidentLabel(
    residentId: UUID,
    contactSetState: ContactSetState,
    knownNames: Map<UUID, String>,
    fallbackNames: Map<UUID, String> = emptyMap(),
): String {
    val raw = knownNames[residentId]?.trim()?.takeIf { it.isNotEmpty() }
        ?: fallbackNames[residentId]?.trim()?.takeIf { it.isNotEmpty() }
    return ContactSets.resolve(contactSetState, residentId)
        .displayName(raw, fallback = residentId.toString().take(8))
}

/** Subtle badge showing "Alt of <Primary>" or "<N> linked alts" for a resident. */
@Composable
fun LinkedAltBadge(
    residentId: UUID,
    resolved: ResolvedContactSetInfo,
    contactSetState: ContactSetState,
    knownNames: Map<UUID, String>,
    modifier: Modifier = Modifier,
    fallbackNames: Map<UUID, String> = emptyMap(),
) {
    if (!resolved.hasLinkedAlts) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val badgeText = if (resolved.isAltOfPrimary(residentId)) {
        val primaryId = resolved.primaryAltId
        val groupLabel = resolved.altGroup?.label?.trim()?.takeIf { it.isNotEmpty() }
        val primaryName = groupLabel
            ?: primaryId?.let { resolveIdentityResidentLabel(it, contactSetState, knownNames, fallbackNames) }
            ?: "—"
        stringResource(UiComponentsR.string.social_identity_alt_of_badge, primaryName)
    } else if (resolved.linkedAlts.size == 1) {
        stringResource(UiComponentsR.string.social_identity_alt_single_badge)
    } else {
        pluralStringResource(UiComponentsR.plurals.social_identity_alts_count_badge, resolved.linkedAlts.size, resolved.linkedAlts.size)
    }

    ThemedSurface(
        containerColor = cs.themedSubtleContainerTint(ContainerTone.SECONDARY, alpha = 0.16f),
        shape = look.chipShape,
        border = look.borderStroke(color = cs.secondary),
        modifier = modifier.testTagForPersonId("linked_alt_badge", residentId),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.LinkSlurl,
                contentDescription = null,
                tint = contentCs.secondary,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Subtle 1-line preview of a resident's private note (direct or shared from a linked alt). */
@Composable
fun PrivateNotePreview(
    residentId: UUID,
    note: String?,
    modifier: Modifier = Modifier,
) {
    val trimmed = note?.trim()?.replace('\n', ' ')?.takeIf { it.isNotEmpty() } ?: return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        modifier = modifier.testTagForPersonId("private_note_preview", residentId),
    ) {
        Icon(
            imageVector = LinkpointIcons.Action.RenameAnnotate,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = trimmed,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compact inline linked-alt badge + note preview for Friends / Radar cards. */
@Composable
fun ResidentIdentityContextSummary(
    residentId: UUID,
    resolved: ResolvedContactSetInfo,
    contactSetState: ContactSetState,
    knownNames: Map<UUID, String>,
    modifier: Modifier = Modifier,
) {
    if (!resolved.hasLinkedAlts && !resolved.hasPrivateNote) return
    val look = LocalLinkpointLook.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
    ) {
        if (resolved.hasLinkedAlts) {
            LinkedAltBadge(
                residentId = residentId,
                resolved = resolved,
                contactSetState = contactSetState,
                knownNames = knownNames,
            )
        }
        if (resolved.hasPrivateNote) {
            PrivateNotePreview(residentId = residentId, note = resolved.privateNote)
        }
    }
}

/** IM header title with optional subtle linked-alt chip, offline presence status, and private note preview. */
@Composable
fun ImHeaderTitleWithContactContext(
    peerId: UUID,
    displayName: String,
    contactSetState: ContactSetState,
    knownNames: Map<UUID, String>,
    blocked: Boolean,
    peerOnline: Boolean? = null,
) {
    val resolved = ContactSets.resolve(contactSetState, peerId, isBlocked = blocked)
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val headerStyle = LookResolver.resolveScreenHeaderStyle(
        layout = layout,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        accentColor = cs.primary,
        extra = LocalLinkpoint.current,
        highContrast = look.highContrast,
    )
    val formattedDisplayName = headerStyle.formatTitle(displayName)
    Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Text(
                text = formattedDisplayName,
                style = headerStyle.titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .linkpointHeaderTitleSemantics(rawTitle = displayName, formattedTitle = formattedDisplayName),
            )
            if (resolved.hasLinkedAlts) {
                LinkedAltBadge(
                    residentId = peerId,
                    resolved = resolved,
                    contactSetState = contactSetState,
                    knownNames = knownNames,
                )
            }
        }
        val offlineLabel = if (peerOnline == false && !blocked) {
            stringResource(ViewerResourceBridge.stringResByName("presence_status_offline", "Offline"))
        } else {
            null
        }
        val notePreview = resolved.privateNote?.trim()?.replace('\n', ' ')?.takeIf { it.isNotEmpty() }
        val subtitleText = listOfNotNull(offlineLabel, notePreview).joinToString(" · ").takeIf { it.isNotEmpty() }
        if (subtitleText != null) {
            val subtitleModifier = if (notePreview != null) {
                Modifier.testTagForPersonId("im_header_note_preview", peerId)
            } else {
                Modifier.testTagForPersonId("im_header_presence_status", peerId)
            }
            Text(
                text = subtitleText,
                style = headerStyle.subtitleStyle,
                color = headerStyle.subtitleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = subtitleModifier,
            )
        }
    }
}

data class AltLinkCandidate(
    val id: UUID,
    val displayName: String,
)

private enum class IdentityUndoTarget {
    ALT_UNLINK,
    NOTE_CLEAR,
}

private data class IdentityInlineUndoState(
    val target: IdentityUndoTarget,
    val message: String,
    val onUndo: () -> Unit,
)

/**
 * Reusable Linked Alts + Offline Private Note section for Friend Detail, Recent People Detail,
 * and Resident Profile sheets.
 */
@Composable
fun ResidentIdentityLinksAndNotesSection(
    host: ViewerHost,
    residentId: UUID,
    residentDisplayName: String,
    onOpenAltProfile: (UUID, String) -> Unit,
    modifier: Modifier = Modifier,
    showTopDivider: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current
    val insideModalWindow = LocalInsideModalWindow.current
    val undoActionLabel = stringResource(ViewerResourceBridge.stringResByName("action_undo", "Undo"))
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val recentPeople by host.session.recentPeople.collectAsStateWithLifecycle()
    LaunchedEffect(host) {
        host.ensureRecentPeopleHydrated()
    }
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()

    val resolved = ContactSets.resolve(contactSetState, residentId, isBlocked = residentId in mutedIds)
    val fallbackNames = remember(friends, recentPeople, nearby) {
        buildMap {
            for (f in friends) {
                f.name?.trim()?.takeIf { it.isNotEmpty() }?.let { put(f.id, it) }
            }
            for (r in recentPeople) {
                r.name?.trim()?.takeIf { it.isNotEmpty() }?.let { putIfAbsent(r.id, it) }
            }
            for (n in nearby) {
                n.name?.trim()?.takeIf { it.isNotEmpty() }?.let { putIfAbsent(n.id, it) }
            }
        }
    }

    var showLinkAltPicker by remember(residentId) { mutableStateOf(false) }
    var inlineUndoBanner by remember(residentId) { mutableStateOf<IdentityInlineUndoState?>(null) }
    var undoSnackbarJob by remember(residentId) { mutableStateOf<Job?>(null) }
    var noteDraft by remember(residentId, resolved.ownPrivateNote) {
        mutableStateOf(resolved.ownPrivateNote.orEmpty())
    }
    val noteChanged = ContactSets.sanitizeNote(noteDraft) != resolved.ownPrivateNote.orEmpty()

    fun dispatchUndo(
        target: IdentityUndoTarget,
        message: String,
        onUndo: () -> Unit,
    ) {
        val hostSnack = snackbarHostState
        if (hostSnack != null && !insideModalWindow) {
            inlineUndoBanner = null
            undoSnackbarJob?.cancel()
            undoSnackbarJob = scope.launch {
                try {
                    val _ = showUndoSnackbar(
                        hostState = hostSnack,
                        message = message,
                        undoLabel = undoActionLabel,
                        onUndo = onUndo,
                    )
                } catch (e: CancellationException) {
                    throw e
                }
            }
        } else {
            inlineUndoBanner = IdentityInlineUndoState(
                target = target,
                message = message,
                onUndo = {
                    inlineUndoBanner = null
                    onUndo()
                },
            )
        }
    }

    if (showLinkAltPicker) {
        val excludedIds = remember(residentId, resolved.linkedAlts, host.session.selfId) {
            buildSet {
                add(residentId)
                addAll(resolved.linkedAlts)
                host.session.selfId?.let { add(it) }
            }
        }
        val candidates = remember(friends, recentPeople, nearby, knownNames, contactSetState, excludedIds) {
            val byId = LinkedHashMap<UUID, AltLinkCandidate>()
            fun consider(id: UUID, rawName: String?) {
                if (id in excludedIds || id in byId) return
                val label = ContactSets.resolve(contactSetState, id)
                    .displayName(knownNames[id] ?: rawName, fallback = id.toString().take(8))
                byId[id] = AltLinkCandidate(id = id, displayName = label)
            }
            for (f in friends) consider(f.id, f.name)
            for (r in recentPeople) consider(r.id, r.name)
            for (n in nearby) consider(n.id, n.name)
            val nameComparator = LocaleCollation.stringComparator()
            byId.values.sortedWith(
                compareBy<AltLinkCandidate, String>(nameComparator) { it.displayName }
                    .thenBy { it.id.toString() },
            )
        }
        LinkAltPickerDialog(
            host = host,
            targetDisplayName = residentDisplayName,
            candidates = candidates,
            onSelectAlt = { altId ->
                showLinkAltPicker = false
                inlineUndoBanner = null
                host.linkContactAlt(residentId = residentId, altId = altId)
            },
            onDismiss = { showLinkAltPicker = false },
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        if (showTopDivider) {
            ThemedHorizontalDivider()
        }
        ThemedSectionTitle(title = stringResource(UiComponentsR.string.social_identity_linked_alts_section))
        if (resolved.linkedAlts.isEmpty()) {
            Text(
                text = stringResource(UiComponentsR.string.social_identity_no_linked_alts),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                for (altId in resolved.linkedAlts) {
                    val altName = resolveIdentityResidentLabel(altId, contactSetState, knownNames, fallbackNames)
                    ThemedChip(
                        label = altName,
                        icon = LinkpointIcons.Avatar.Profile,
                        onClick = { onOpenAltProfile(altId, altName) },
                        modifier = Modifier.testTagForPersonId("identity_linked_alt_chip", altId),
                    )
                }
            }
        }
        ThemedFlowActionRow(
            horizontalSpacing = look.densityTokens.listSpacing,
            verticalSpacing = look.densityTokens.listSpacing,
        ) {
            ThemedChip(
                label = stringResource(UiComponentsR.string.social_identity_link_alt_action),
                icon = LinkpointIcons.Avatar.AddFriend,
                onClick = { showLinkAltPicker = true },
                modifier = Modifier.testTag("identity_link_alt_button"),
                playInteractionSound = false,
            )
            if (resolved.hasLinkedAlts) {
                ThemedChip(
                    label = stringResource(UiComponentsR.string.social_identity_unlink_alt_action),
                    icon = LinkpointIcons.Action.Unlink,
                    accent = cs.error,
                    accessibilityLabel = stringResource(UiComponentsR.string.social_identity_unlink_alt_cd, residentDisplayName),
                    onClick = {
                        val priorGroup = resolved.altGroup ?: return@ThemedChip
                        host.unlinkContactAlt(residentId)
                        dispatchUndo(
                            target = IdentityUndoTarget.ALT_UNLINK,
                            message = ctx.getString(UiComponentsR.string.social_identity_unlinked_alt_notice, residentDisplayName),
                            onUndo = {
                                host.restoreContactAltGroup(
                                    priorGroup = priorGroup,
                                    unlinkedResidentId = residentId,
                                )
                            },
                        )
                    },
                    modifier = Modifier.testTagForPersonId("identity_unlink_alt", residentId),
                )
            }
        }
        inlineUndoBanner?.takeIf { it.target == IdentityUndoTarget.ALT_UNLINK }?.let { banner ->
            IdentityInlineUndoBanner(
                message = banner.message,
                undoLabel = undoActionLabel,
                onUndo = banner.onUndo,
            )
        }

        ThemedHorizontalDivider()
        ThemedSectionTitle(title = stringResource(UiComponentsR.string.social_identity_private_note_section))
        if (resolved.isSharedPrivateNote && !resolved.privateNote.isNullOrBlank()) {
            val sharedText = resolved.privateNote.orEmpty()
            ThemedInlineStatusBanner(
                message = stringResource(UiComponentsR.string.social_identity_shared_note_label, sharedText),
                tone = StatusBadgeTone.NEUTRAL,
                icon = null,
                liveRegionMode = null,
                modifier = Modifier.testTag("identity_shared_note_banner"),
            )
        }
        ThemedTextField(
            value = noteDraft,
            onValueChange = { noteDraft = it.take(ContactSets.MAX_NOTE_LENGTH) },
            label = {
                Text(
                    stringResource(
                        UiComponentsR.string.social_identity_private_note_label,
                        noteDraft.length,
                        ContactSets.MAX_NOTE_LENGTH,
                    ),
                )
            },
            supportingText = {
                Text(stringResource(UiComponentsR.string.social_identity_private_note_hint))
            },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("identity_private_note_input"),
        )
        ThemedFlowActionRow(
            horizontalSpacing = look.densityTokens.listSpacing,
            verticalSpacing = look.densityTokens.listSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                enabled = noteChanged,
                onClick = {
                    inlineUndoBanner = null
                    host.setContactNote(residentId, noteDraft)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("identity_private_note_save_button"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_contact_sets_save", "Save")))
            }
            if (!resolved.ownPrivateNote.isNullOrBlank()) {
                ThemedButton(
                    onClick = {
                        val previousNote = resolved.ownPrivateNote ?: return@ThemedButton
                        noteDraft = ""
                        host.setContactNote(residentId, null)
                        dispatchUndo(
                            target = IdentityUndoTarget.NOTE_CLEAR,
                            message = ctx.getString(UiComponentsR.string.social_identity_private_note_cleared_notice),
                            onUndo = {
                                noteDraft = previousNote
                                host.setContactNote(residentId, previousNote)
                            },
                        )
                    },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("identity_private_note_clear_button"),
                ) {
                    Text(stringResource(UiComponentsR.string.social_contact_sets_clear))
                }
            }
        }
        inlineUndoBanner?.takeIf { it.target == IdentityUndoTarget.NOTE_CLEAR }?.let { banner ->
            IdentityInlineUndoBanner(
                message = banner.message,
                undoLabel = undoActionLabel,
                onUndo = banner.onUndo,
            )
        }
    }
}

@Composable
private fun IdentityInlineUndoBanner(
    message: String,
    undoLabel: String,
    onUndo: () -> Unit,
) {
    ThemedInlineStatusBanner(
        message = message,
        tone = StatusBadgeTone.PRIMARY,
        icon = LinkpointIcons.Status.Info,
        liveRegionMode = LiveRegionMode.Polite,
        trailingAction = {
            ThemedButton(
                onClick = onUndo,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("identity_undo_action"),
            ) {
                Text(undoLabel)
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("identity_undo_banner"),
    )
}

@Composable
private fun LinkAltPickerDialog(
    host: ViewerHost,
    targetDisplayName: String,
    candidates: List<AltLinkCandidate>,
    onSelectAlt: (UUID) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(candidates, query) {
        val needle = query.trim().lowercase(Locale.getDefault())
        if (needle.isEmpty()) {
            candidates
        } else {
            candidates.filter { it.displayName.lowercase(Locale.getDefault()).contains(needle) }
        }
    }

    ThemedDialog(
        title = stringResource(UiComponentsR.string.social_identity_link_alt_dialog_title, targetDisplayName),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        compactBodyHeaderReserve = 140.dp,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        },
        modifier = Modifier.testTag("link_alt_picker_dialog"),
    ) {
        val look = LocalLinkpointLook.current
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            val placeholder = stringResource(UiComponentsR.string.social_identity_link_alt_search_placeholder)
            ThemedSearchTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(placeholder) },
                accessibilityLabel = placeholder,
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_people_friends_search_clear", "Clear friend search")),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .themedAudioClickable(role = Role.Button) { query = "" }
                                .padding(LocalLinkpointDensity.current.cardPadding),
                        )
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("link_alt_picker_search"),
            )
            if (filtered.isEmpty()) {
                Text(
                    text = stringResource(UiComponentsR.string.social_identity_link_alt_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveDialogListHeight(columnScope = this, unifiedScrollMaxHeight = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(look.compactCardStackSpacing),
                ) {
                    items(filtered, key = { it.id }) { candidate ->
                        ThemedSurface(
                            onClick = { onSelectAlt(candidate.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { role = Role.Button }
                                .testTagForPersonId("link_alt_candidate", candidate.id),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                                modifier = Modifier.padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                ),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.Profile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = candidate.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
