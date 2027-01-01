package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.annotation.StringRes
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.filterSoundHistory
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ManualUuidDisclosure
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ScopedSoundPreviewEffect
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

private enum class BlockFilter {
    ALL,
    RESIDENTS,
    OBJECTS,
    SOUNDS,
}

internal enum class AddBlockMode {
    RESIDENT,
    OBJECT,
    BY_NAME,
    SOUND,
}

internal fun initialAddBlockMode(subView: String): AddBlockMode = when (subView) {
    "objects" -> AddBlockMode.OBJECT
    "sounds" -> AddBlockMode.SOUND
    else -> AddBlockMode.RESIDENT
}

internal fun isMuteEntryEffectivelyUnmuted(entry: MuteEntry): Boolean = entry.type != MuteType.BY_NAME &&
    entry.id != MuteListCodec.NULL_UUID &&
    (entry.flags and MuteFlags.ALL) == MuteFlags.ALL

/**
 * Flip a single [MuteFlags] channel bit in the inverted Second Life mute bitmask
 * (`0` = muted, `1` = allowed). Keeps the entry active with [MuteFlags.ALL] when
 * all four channels are allowed so explicit unblock remains user-driven.
 */
internal fun toggleMutePropertyFlag(
    currentFlags: Long,
    propertyFlag: Long,
): Long = (currentFlags xor propertyFlag) and 0xFFFFFFFFL

internal data class BlockTargetResolution(
    val uuid: UUID? = null,
    val name: String = "",
    val nameErrorRes: Int? = null,
    val uuidErrorRes: Int? = null,
)

/**
 * Resolve the target UUID and display name for [AddBlockDialog] in Resident, Object,
 * or By-name mode, validating optional fallback UUID input and rejecting self-blocks.
 */
internal fun resolveBlockTarget(
    type: MuteType,
    query: String,
    uuidInput: String,
    selectedResident: ResidentSuggestion?,
    selectedObject: AreaSearchItem?,
    knownNames: Map<UUID, String>,
    selfId: UUID?,
): BlockTargetResolution {
    val trimmedQuery = query.trim()
    val trimmedUuid = uuidInput.trim()
    if (type == MuteType.BY_NAME) {
        return if (trimmedQuery.isEmpty()) {
            BlockTargetResolution(nameErrorRes = R.string.shell_more_block_error_empty_name)
        } else {
            BlockTargetResolution(uuid = null, name = trimmedQuery)
        }
    }

    val explicitUuid = if (trimmedUuid.isNotEmpty()) {
        val parsed = parseFallbackUuid(trimmedUuid)
            ?: return BlockTargetResolution(uuidErrorRes = R.string.shell_more_block_error_invalid_uuid)
        parsed
    } else {
        null
    }

    val resolvedId: UUID? = when (type) {
        MuteType.AGENT -> selectedResident?.agentId ?: explicitUuid ?: parseFallbackUuid(trimmedQuery)
        MuteType.OBJECT -> selectedObject?.fullId ?: explicitUuid ?: parseFallbackUuid(trimmedQuery)
        else -> explicitUuid ?: parseFallbackUuid(trimmedQuery)
    }

    if (resolvedId == null || resolvedId == MuteListCodec.NULL_UUID) {
        return BlockTargetResolution(
            nameErrorRes = if (type == MuteType.OBJECT) {
                R.string.shell_more_block_error_select_object
            } else {
                R.string.shell_more_block_error_select_resident
            },
        )
    }

    if (selfId != null && resolvedId == selfId) {
        return BlockTargetResolution(
            nameErrorRes = if (explicitUuid == null) R.string.shell_more_block_error_self else null,
            uuidErrorRes = if (explicitUuid != null) R.string.shell_more_block_error_self else null,
        )
    }

    val resolvedName = when (type) {
        MuteType.AGENT -> selectedResident?.name
        MuteType.OBJECT -> selectedObject?.name
        else -> null
    } ?: knownNames[resolvedId]?.takeIf { it.isNotBlank() }
        ?: trimmedQuery.takeIf { it.isNotEmpty() && parseFallbackUuid(it) == null }.orEmpty()

    return BlockTargetResolution(uuid = resolvedId, name = resolvedName)
}

/**
 * Validate a sound asset UUID for [AddBlockDialog] in Sound mode, rejecting blank,
 * malformed, null, or self-avatar UUIDs.
 */
internal fun resolveSoundBlockTarget(
    uuidInput: String,
    nameInput: String,
    selfId: UUID?,
): BlockTargetResolution {
    val parsed = parseFallbackUuid(uuidInput.trim())
        ?: return BlockTargetResolution(uuidErrorRes = R.string.shell_more_block_error_invalid_uuid)
    if (selfId != null && parsed == selfId) {
        return BlockTargetResolution(uuidErrorRes = R.string.shell_more_block_error_self)
    }
    return BlockTargetResolution(uuid = parsed, name = nameInput.trim())
}

private data class MuteFlagChipSpec(
    val flag: Long,
    @param:StringRes val labelRes: Int,
    val tagSuffix: String,
)

private val MUTE_FLAG_SPECS = listOf(
    MuteFlagChipSpec(MuteFlags.TEXT_CHAT, R.string.shell_more_mute_flag_text, "text"),
    MuteFlagChipSpec(MuteFlags.VOICE_CHAT, R.string.shell_more_mute_flag_voice, "voice"),
    MuteFlagChipSpec(MuteFlags.PARTICLES, R.string.shell_more_mute_flag_particles, "particles"),
    MuteFlagChipSpec(MuteFlags.OBJECT_SOUNDS, R.string.shell_more_mute_flag_sounds, "sounds"),
)

@Composable
private fun MuteFlagChipsRow(
    flags: Long,
    tagPrefix: String,
    onToggleFlag: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
    ) {
        for (spec in MUTE_FLAG_SPECS) {
            val muted = (flags and spec.flag) == 0L
            ThemedChip(
                selected = muted,
                onClick = { onToggleFlag(spec.flag) },
                label = { Text(stringResource(spec.labelRes)) },
                modifier = Modifier.testTag("${tagPrefix}_${spec.tagSuffix}"),
            )
        }
    }
}

@Composable
internal fun BlockedListScreen(host: ViewerHost) {
    val entries by host.session.muteList.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val blacklistSnapshot by host.assetBlacklist.collectAsStateWithLifecycle()
    val previewingSoundId by host.inventorySoundPreview.playingSoundId.collectAsStateWithLifecycle()
    ScopedSoundPreviewEffect(previewController = host.inventorySoundPreview)

    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_MUTE_LIST] ?: "all"
    val filter = when (activeSubView) {
        "residents" -> BlockFilter.RESIDENTS
        "objects" -> BlockFilter.OBJECTS
        "sounds" -> BlockFilter.SOUNDS
        else -> BlockFilter.ALL
    }
    var search by rememberSaveable { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }
    val splitSelection = LocalNonWorldSplitSelection.current

    val clipboard = LocalClipboard.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val clipLabel = stringResource(R.string.shell_more_block_uuid_clip_label)
    val copiedTemplate = stringResource(R.string.commerce_upload_notice_copied_uuid)
    val onCopyUuid: (UUID) -> Unit = remember(clipboard, snackbarHostState, scope, clipLabel, copiedTemplate) {
        { uuid ->
            scope.launch {
                clipboard.setClipEntry(ClipData.newPlainText(clipLabel, uuid.toString()).toClipEntry())
                snackbarHostState?.showSnackbar(copiedTemplate.format(uuid.toString()))
            }
        }
    }

    val soundRows =
        remember(blacklistSnapshot) {
            buildList {
                blacklistSnapshot.temporaryEntries
                    .filter { it.type == AssetBlacklistType.SOUND }
                    .forEach { add(BlacklistDisplayRow(it, isPermanent = false)) }
                blacklistSnapshot.permanentEntries
                    .filter { it.type == AssetBlacklistType.SOUND }
                    .forEach { add(BlacklistDisplayRow(it, isPermanent = true)) }
            }.sortedWith(
                compareByDescending<BlacklistDisplayRow> { it.entry.timestampMs }
                    .thenBy { it.entry.id },
            )
        }

    val residentCount = remember(entries) {
        entries.count { it.type == MuteType.AGENT || it.type == MuteType.BY_NAME }
    }
    val objectCount = remember(entries) {
        entries.count { it.type == MuteType.OBJECT }
    }
    val soundCount = soundRows.size
    val totalCount = entries.size + soundCount

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = java.util.Locale.getDefault()
    val filteredMutes =
        remember(entries, filter, search, activeLocaleTags, defaultLocale) {
            if (filter == BlockFilter.SOUNDS) {
                emptyList()
            } else {
                val q = search.trim().lowercase()
                entries
                    .filter { e ->
                        val typeOk =
                            when (filter) {
                                BlockFilter.ALL -> true
                                BlockFilter.RESIDENTS -> e.type == MuteType.AGENT || e.type == MuteType.BY_NAME
                                BlockFilter.OBJECTS -> e.type == MuteType.OBJECT
                                BlockFilter.SOUNDS -> false
                            }
                        val queryOk =
                            q.isEmpty() ||
                                e.name.lowercase().contains(q) ||
                                (
                                    e.id != MuteListCodec.NULL_UUID &&
                                        e.id
                                            .toString()
                                            .lowercase()
                                            .contains(q)
                                    )
                        typeOk && queryOk
                    }.sortedWith(
                        compareBy<MuteEntry> { it.type.code }
                            .thenBy(LocaleFormatters.stringComparator(locale = defaultLocale)) { it.name }
                            .thenBy { it.id },
                    )
            }
        }

    val filteredSounds =
        remember(soundRows, filter, search) {
            if (filter != BlockFilter.ALL && filter != BlockFilter.SOUNDS) {
                emptyList()
            } else {
                val q = search.trim().lowercase()
                soundRows.filter { row ->
                    val entry = row.entry
                    q.isEmpty() ||
                        entry.name.lowercase().contains(q) ||
                        entry.id.toString().lowercase().contains(q) ||
                        entry.regionName.lowercase().contains(q)
                }
            }
        }

    val primaryCtaLabelRes = when (filter) {
        BlockFilter.OBJECTS -> R.string.shell_more_block_cta_object
        BlockFilter.SOUNDS -> R.string.shell_more_block_cta_sound
        BlockFilter.ALL, BlockFilter.RESIDENTS -> R.string.shell_more_block_cta_resident
    }

    val look = LocalLinkpointLook.current
    val density = look.densityTokens

    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
        maxWidth = 760.dp,
        contentModifier = Modifier.testTag("blocked_list_screen_content"),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: inner LazyColumn owns scroll contentPadding
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("blocked_list_lazy_column"),
            contentPadding = PaddingValues(horizontal = density.screenPadding, vertical = density.rowVerticalPadding)
                .withShellOverlayBottom(),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
        ) {
            item(key = "blocked_summary_card") {
                BlockedSummaryCard(
                    totalCount = totalCount,
                    residentCount = residentCount,
                    objectCount = objectCount,
                    soundCount = soundCount,
                    ctaLabelRes = primaryCtaLabelRes,
                    onAddClick = { showAddDialog = true },
                )
            }
            item(key = "blocked_search_input") {
                ThemedSearchTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text(stringResource(R.string.shell_more_filter_blocked_residents_objects)) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                        )
                    },
                    trailingIcon = if (search.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { search = "" },
                                modifier = Modifier.testTag("blocked_search_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.ClearInput,
                                    contentDescription = stringResource(R.string.radar_search_clear_cd),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("blocked_search_input"),
                )
            }
            item(key = "blocked_header_divider") {
                ThemedHorizontalDivider()
            }
            if (filteredMutes.isEmpty() && filteredSounds.isEmpty()) {
                item(key = "blocked_empty_state") {
                    LinkpointStateBlock(
                        message = if (entries.isEmpty() && soundRows.isEmpty()) {
                            stringResource(R.string.social_blocked_list_empty)
                        } else {
                            stringResource(R.string.social_blocked_list_filter_empty)
                        },
                        scrollable = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding),
                    )
                }
            } else {
                items(
                    filteredMutes,
                    key = { e -> "mute:${e.type.code}:${e.id}:${e.name}" },
                ) { entry ->
                    val displayName =
                        entry.name.ifBlank {
                            host.session.knownName(entry.id) ?: "—"
                        }
                    MuteEntryCard(
                        entry = entry,
                        displayName = displayName,
                        onCopyUuid = onCopyUuid,
                        onUnblock = { host.session.unmuteEntry(entry) },
                        onToggleFlag = { flag ->
                            host.session.muteEntity(
                                id = entry.id,
                                name = entry.name,
                                isObject = entry.type == MuteType.OBJECT,
                                flags = toggleMutePropertyFlag(entry.flags, flag),
                                muteType = entry.type,
                            )
                        },
                        onSelect = if (splitSelection?.isSplitDetailPaneActive == true) {
                            { splitSelection.selectMuteEntry(entry) }
                        } else {
                            null
                        },
                    )
                }
                items(
                    filteredSounds,
                    key = { row -> "sound:${if (row.isPermanent) "perm" else "temp"}:${row.entry.id}" },
                ) { row ->
                    val entry = row.entry
                    val displayName =
                        entry.name.ifBlank {
                            host.session.knownName(entry.id) ?: "—"
                        }
                    val isPreviewing = previewingSoundId == entry.id
                    BlockedSoundCard(
                        row = row,
                        displayName = displayName,
                        isPreviewing = isPreviewing,
                        onCopyUuid = onCopyUuid,
                        onTogglePreview = {
                            if (isPreviewing) {
                                host.inventorySoundPreview.stop()
                            } else {
                                host.sounds.request(entry.id)
                                val _ = host.inventorySoundPreview.play(entry.id)
                            }
                        },
                        onUnmute = {
                            if (isPreviewing) {
                                host.inventorySoundPreview.stop()
                            }
                            val _ = host.removeFromAssetBlacklist(entry.id)
                        },
                        onSelect = if (splitSelection?.isSplitDetailPaneActive == true) {
                            { splitSelection.selectBlockedSound(entry.id, row.isPermanent) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddBlockDialog(
            host = host,
            initialMode = initialAddBlockMode(activeSubView),
            onDismiss = { showAddDialog = false },
            onAddMute = { uuid, name, type, flags ->
                when (type) {
                    MuteType.BY_NAME -> host.session.muteByName(name)

                    MuteType.OBJECT -> if (uuid != null) {
                        host.session.muteEntity(
                            id = uuid,
                            name = name,
                            isObject = true,
                            flags = flags,
                            muteType = MuteType.OBJECT,
                        )
                    }

                    else -> if (uuid != null) {
                        host.session.muteEntity(
                            id = uuid,
                            name = name,
                            isObject = false,
                            flags = flags,
                            muteType = type,
                        )
                    }
                }
                showAddDialog = false
            },
            onAddSound = { uuid, name ->
                val _ = host.derenderPermanent(
                    id = uuid,
                    name = name,
                    type = AssetBlacklistType.SOUND,
                )
                showAddDialog = false
            },
        )
    }
}

@Composable
private fun BlockedSummaryCard(
    totalCount: Int,
    residentCount: Int,
    objectCount: Int,
    soundCount: Int,
    @StringRes ctaLabelRes: Int,
    onAddClick: () -> Unit,
) {
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier.fillMaxWidth().testTag("blocked_summary_card"),
        accentBarColor = lp.warn,
        borderColor = lp.warn,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                BlockedTypeBadge(
                    icon = LinkpointIcons.Action.BlockBan,
                    tone = StatusBadgeTone.WARNING,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                ) {
                    Text(
                        text = stringResource(R.string.shell_more_block_manager_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.shell_more_block_summary_counts,
                            totalCount,
                            residentCount,
                            objectCount,
                            soundCount,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("blocked_summary_counts"),
                    )
                }
            }
            ThemedFlowActionRow(
                fillMaxWidth = true,
                horizontalArrangement = Arrangement.End,
            ) {
                ThemedButton(
                    onClick = onAddClick,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("blocked_add_button"),
                    variant = ThemedButtonVariant.PRIMARY,
                ) {
                    Text(stringResource(ctaLabelRes))
                }
            }
        }
    }
}

@Composable
private fun BlockedTypeBadge(
    icon: ImageVector,
    tone: StatusBadgeTone,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val badgeColors = AccessibleControlsDefaults.resolveStatusBadgeColors(
        tone = tone,
        surface = look.cardSurface,
        surfaceVariant = cs.surfaceVariant,
        onSurface = cs.onSurface,
        onSurfaceVariant = cs.onSurfaceVariant,
        primary = cs.primary,
        error = cs.error,
        ok = lp.ok,
        warn = lp.warn,
        outlineVariant = cs.outlineVariant,
        brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
        highContrast = look.highContrast,
    )
    ThemedSurface(
        modifier = modifier
            .size(36.dp)
            .testTag("blocked_type_badge"),
        role = ThemedSurfaceRole.BADGE,
        shape = look.tileShape,
        containerColor = badgeColors.containerColor,
        borderColor = badgeColors.borderColor,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = badgeColors.iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CopyableUuidButton(
    uuid: UUID,
    onCopy: (UUID) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val uuidText = uuid.toString()
    val copyCd = stringResource(R.string.shell_more_block_copy_uuid_cd, uuidText)
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = copyCd
            }
            .themedAudioClickable(drawBorder = false, role = Role.Button) { onCopy(uuid) }
            .padding(vertical = 4.dp)
            .testTag("blocked_copy_uuid_$uuidText"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = uuidText,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            imageVector = LinkpointIcons.Action.Copy,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
internal fun MuteEntryCard(
    entry: MuteEntry,
    displayName: String,
    onCopyUuid: (UUID) -> Unit,
    onUnblock: () -> Unit,
    onToggleFlag: (Long) -> Unit,
    onSelect: (() -> Unit)? = null,
) {
    val typeIcon = when (entry.type) {
        MuteType.AGENT, MuteType.BY_NAME -> LinkpointIcons.Avatar.ResidentRound
        MuteType.OBJECT -> LinkpointIcons.World.Object3d
        MuteType.GROUP -> LinkpointIcons.Avatar.NearbyGroup
        MuteType.EXTERNAL -> LinkpointIcons.Action.BlockBan
    }
    val typeLabel = stringResource(entry.type.labelRes())

    ThemedCard(
        onClick = onSelect,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("blocked_mute_card_${entry.id}_${entry.name}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                BlockedTypeBadge(
                    icon = typeIcon,
                    tone = StatusBadgeTone.PRIMARY,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = typeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onUnblock,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("blocked_unblock_${entry.id}_${entry.name}"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.shell_more_unblock))
                }
            }
            if (entry.id != MuteListCodec.NULL_UUID) {
                CopyableUuidButton(
                    uuid = entry.id,
                    onCopy = onCopyUuid,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (entry.type != MuteType.BY_NAME && entry.id != MuteListCodec.NULL_UUID) {
                MuteFlagChipsRow(
                    flags = entry.flags,
                    tagPrefix = "blocked_flag_${entry.id}",
                    onToggleFlag = onToggleFlag,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isMuteEntryEffectivelyUnmuted(entry)) {
                    ThemedInlineStatusBanner(
                        message = stringResource(R.string.shell_more_mute_all_channels_off),
                        tone = StatusBadgeTone.WARNING,
                        icon = LinkpointIcons.Status.WarningAmber,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("blocked_all_channels_off_${entry.id}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun BlockedSoundCard(
    row: BlacklistDisplayRow,
    displayName: String,
    isPreviewing: Boolean,
    onCopyUuid: (UUID) -> Unit,
    onTogglePreview: () -> Unit,
    onUnmute: () -> Unit,
    onSelect: (() -> Unit)? = null,
) {
    val entry = row.entry
    val scopeLabel = stringResource(
        if (row.isPermanent) {
            R.string.blacklist_scope_permanent
        } else {
            R.string.blacklist_scope_temporary
        },
    )
    val regionLabel = entry.regionName.ifBlank { "—" }
    val timeLabel = formatBlacklistTimestamp(entry.timestampMs)
    val detail = "${stringResource(R.string.shell_more_block_sound_type)} · $scopeLabel · $regionLabel · $timeLabel"

    ThemedCard(
        onClick = onSelect,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("blocked_sound_card_${entry.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                BlockedTypeBadge(
                    icon = LinkpointIcons.Media.VolumeOn,
                    tone = StatusBadgeTone.WARNING,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            CopyableUuidButton(
                uuid = entry.id,
                onCopy = onCopyUuid,
                modifier = Modifier.fillMaxWidth(),
            )
            ThemedFlowActionRow(
                fillMaxWidth = true,
                horizontalArrangement = Arrangement.End,
            ) {
                ThemedButton(
                    onClick = onTogglePreview,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(
                            if (isPreviewing) {
                                "blocked_stop_sound_${entry.id}"
                            } else {
                                "blocked_play_sound_${entry.id}"
                            },
                        ),
                    variant = if (isPreviewing) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                    playInteractionSound = false,
                    selected = isPreviewing,
                ) {
                    Icon(
                        imageVector = if (isPreviewing) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(
                            if (isPreviewing) {
                                R.string.blacklist_stop_sound
                            } else {
                                R.string.blacklist_play_sound
                            },
                        ),
                    )
                }
                ThemedButton(
                    onClick = onUnmute,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("blocked_unmute_sound_${entry.id}"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.voice_action_unmute))
                }
            }
        }
    }
}

private data class SoundBlockSelection(
    val soundId: UUID,
    val label: String,
)

@Composable
private fun AddBlockDialog(
    host: ViewerHost,
    initialMode: AddBlockMode,
    onDismiss: () -> Unit,
    onAddMute: (uuid: UUID?, name: String, type: MuteType, flags: Long) -> Unit,
    onAddSound: (uuid: UUID, name: String) -> Unit,
) {
    val ctx = LocalContext.current
    val nearbyAvatars by host.visibleNearby.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val soundHistory by host.soundController.soundHistory.collectAsStateWithLifecycle()

    var selectedMode by remember(initialMode) { mutableStateOf(initialMode) }
    var query by remember { mutableStateOf("") }
    var soundSearchQuery by remember { mutableStateOf("") }
    var soundLabelInput by remember { mutableStateOf("") }
    var uuidInput by remember { mutableStateOf("") }
    var selectedResident by remember { mutableStateOf<ResidentSuggestion?>(null) }
    var selectedObject by remember { mutableStateOf<AreaSearchItem?>(null) }
    var selectedSound by remember { mutableStateOf<SoundBlockSelection?>(null) }
    var showManualUuid by remember { mutableStateOf(false) }
    var showSoundInventoryPicker by remember { mutableStateOf(false) }
    var flags by remember { mutableLongStateOf(MuteFlags.DEFAULT) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var uuidError by remember { mutableStateOf<String?>(null) }

    val recentSoundSuggestions =
        remember(selectedMode, soundSearchQuery, soundHistory) {
            if (selectedMode != AddBlockMode.SOUND) {
                emptyList()
            } else {
                val trimmed = soundSearchQuery.trim()
                filterSoundHistory(
                    entries = soundHistory,
                    deduplicateRepeatedAssets = true,
                ).filter { entry ->
                    trimmed.isEmpty() ||
                        entry.label.contains(trimmed, ignoreCase = true) ||
                        entry.soundId.toString().contains(trimmed, ignoreCase = true)
                }.take(8)
            }
        }

    val selectedMuteType: MuteType? = when (selectedMode) {
        AddBlockMode.RESIDENT -> MuteType.AGENT
        AddBlockMode.OBJECT -> MuteType.OBJECT
        AddBlockMode.BY_NAME -> MuteType.BY_NAME
        AddBlockMode.SOUND -> null
    }

    LaunchedEffect(selectedMode, query) {
        if (selectedMode == AddBlockMode.RESIDENT) {
            val trimmed = query.trim()
            if (trimmed.length >= 2) {
                delay(250)
                host.session.searchPeople(trimmed)
            }
        }
    }

    val residentSourceLabels = residentSuggestionSourceLabels()
    val residentSuggestions =
        remember(selectedMode, query, gridSearch.people, nearbyAvatars, friends, knownNames, host.session.selfId, residentSourceLabels) {
            if (selectedMode != AddBlockMode.RESIDENT) {
                emptyList()
            } else {
                buildResidentSuggestions(
                    query = query,
                    directoryPeople = gridSearch.people,
                    nearbyAvatars = nearbyAvatars,
                    friends = friends,
                    knownNames = knownNames,
                    selfId = host.session.selfId,
                    sourceLabels = residentSourceLabels,
                ).take(8)
            }
        }

    val refPos by rememberQuantizedAgentPosition(host.session.agentPosition)
    val debouncedObjectQuery by rememberDebouncedValue(query, AREA_SEARCH_DEBOUNCE_MS)
    val debouncedKnownNames by rememberDebouncedValue(knownNames, AREA_SEARCH_DEBOUNCE_MS)
    val objectSuggestions by produceState<List<AreaSearchItem>>(
        initialValue = emptyList(),
        keys = arrayOf(selectedMode, debouncedObjectQuery, debouncedKnownNames, refPos),
    ) {
        value = if (selectedMode != AddBlockMode.OBJECT) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                AreaSearchEngine.search(
                    scene = host.session.scene,
                    referencePos = refPos,
                    query = AreaSearchQuery(
                        text = debouncedObjectQuery,
                        includeObjects = true,
                        includeAvatars = false,
                    ),
                    nameLookup = { host.session.knownName(it) },
                ).filter { it.fullId != null && it.fullId != MuteListCodec.NULL_UUID }
                    .take(8)
            }
        }
    }

    ThemedDialog(
        title = stringResource(R.string.shell_more_add_to_block_list),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    if (selectedMode == AddBlockMode.SOUND) {
                        val effectiveUuidInput = if (uuidInput.isBlank() && selectedSound != null) {
                            selectedSound!!.soundId.toString()
                        } else {
                            uuidInput
                        }
                        val effectiveLabel = soundLabelInput.trim().ifEmpty {
                            selectedSound?.label.orEmpty()
                        }
                        val resolution = resolveSoundBlockTarget(
                            uuidInput = effectiveUuidInput,
                            nameInput = effectiveLabel,
                            selfId = host.session.selfId,
                        )
                        if (resolution.uuidErrorRes != null || resolution.uuid == null) {
                            uuidError = resolution.uuidErrorRes?.let { ctx.getString(it) }
                        } else {
                            onAddSound(resolution.uuid, resolution.name)
                        }
                    } else {
                        val muteType = selectedMuteType ?: MuteType.AGENT
                        val resolution = resolveBlockTarget(
                            type = muteType,
                            query = query,
                            uuidInput = uuidInput,
                            selectedResident = selectedResident,
                            selectedObject = selectedObject,
                            knownNames = knownNames,
                            selfId = host.session.selfId,
                        )
                        if (resolution.nameErrorRes != null || resolution.uuidErrorRes != null) {
                            nameError = resolution.nameErrorRes?.let { ctx.getString(it) }
                            uuidError = resolution.uuidErrorRes?.let { ctx.getString(it) }
                        } else {
                            onAddMute(
                                resolution.uuid,
                                resolution.name,
                                muteType,
                                if (muteType == MuteType.BY_NAME) MuteFlags.DEFAULT else flags,
                            )
                        }
                    }
                },
                modifier = Modifier.testTag("block_dialog_confirm"),
            ) { Text(stringResource(R.string.shell_more_block)) }
        },
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.TEXT) {
                Text(stringResource(R.string.shell_login_cancel))
            }
        },
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
        ) {
            val modeOptions = listOf(
                AddBlockMode.RESIDENT to Pair(MuteType.AGENT.labelRes(), "agent"),
                AddBlockMode.OBJECT to Pair(MuteType.OBJECT.labelRes(), "object"),
                AddBlockMode.BY_NAME to Pair(MuteType.BY_NAME.labelRes(), "by_name"),
                AddBlockMode.SOUND to Pair(R.string.shell_more_block_sound_type, "sound"),
            )
            for ((mode, meta) in modeOptions) {
                val (labelRes, tagSuffix) = meta
                ThemedChip(
                    selected = selectedMode == mode,
                    onClick = {
                        selectedMode = mode
                        selectedResident = null
                        selectedObject = null
                        selectedSound = null
                        showManualUuid = false
                        nameError = null
                        uuidError = null
                    },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier.testTag("block_type_$tagSuffix"),
                )
            }
        }
        if (selectedMode == AddBlockMode.SOUND) {
            val unnamedSoundLabel = stringResource(R.string.shell_more_block_sound_unnamed)
            ThemedSearchTextField(
                value = soundSearchQuery,
                onValueChange = { soundSearchQuery = it },
                label = { Text(stringResource(R.string.shell_more_block_search_sounds)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                    )
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("block_sound_search_input"),
            )
            if (recentSoundSuggestions.isEmpty()) {
                ThemedInlineStatusBanner(
                    message = stringResource(R.string.shell_more_block_no_sounds),
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("block_no_sounds_status"),
                )
            } else {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        recentSoundSuggestions.forEachIndexed { index, entry ->
                            val isSelected = selectedSound?.soundId == entry.soundId && uuidInput.isBlank()
                            val displayName = entry.label.trim().ifEmpty { unnamedSoundLabel }
                            val distanceLabel = "${entry.distanceMeters.roundToInt()} m"
                            SafeListItem(
                                headlineContent = {
                                    Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Text(distanceLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                trailingContent = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = LinkpointIcons.Status.Confirm,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .background(
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        } else {
                                            Color.Transparent
                                        },
                                    )
                                    .testTag("block_sound_suggestion_${entry.soundId}"),
                                role = Role.Button,
                                onClick = {
                                    selectedSound = SoundBlockSelection(
                                        soundId = entry.soundId,
                                        label = displayName,
                                    )
                                    uuidInput = ""
                                    uuidError = null
                                },
                            )
                            if (index < recentSoundSuggestions.lastIndex) {
                                ThemedHorizontalDivider()
                            }
                        }
                    }
                }
            }
            ThemedButton(
                onClick = { showSoundInventoryPicker = true },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("block_sound_pick_inventory"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                Text(stringResource(R.string.sound_ui_pick_from_inventory))
            }
            val picked = selectedSound
            if (picked != null && uuidInput.isBlank() && recentSoundSuggestions.none { it.soundId == picked.soundId }) {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.shell_more_block_sound_selected,
                        picked.label.ifBlank { unnamedSoundLabel },
                    ),
                    tone = StatusBadgeTone.PRIMARY,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("block_selected_sound_banner"),
                )
            }
            ManualUuidDisclosure(
                expanded = showManualUuid,
                onExpandedChange = { showManualUuid = it },
                hasError = uuidError != null,
                toggleTestTag = "block_manual_uuid_toggle",
            ) {
                ThemedTextField(
                    value = uuidInput,
                    onValueChange = {
                        uuidInput = it
                        uuidError = null
                        if (it.isNotBlank()) {
                            selectedSound = null
                        }
                    },
                    label = { Text(stringResource(R.string.shell_more_block_sound_uuid_label)) },
                    isError = uuidError != null,
                    supportingText = uuidError?.let { err -> { Text(err) } },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointFieldError(uuidError)
                        .testTag("block_uuid_input"),
                )
                ThemedTextField(
                    value = soundLabelInput,
                    onValueChange = {
                        soundLabelInput = it
                        nameError = null
                    },
                    label = { Text(stringResource(R.string.shell_more_block_sound_name_optional)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("block_name_input"),
                )
            }
        } else {
            ThemedSearchTextField(
                value = query,
                onValueChange = {
                    query = it
                    nameError = null
                    val trimmed = it.trim()
                    if (selectedResident != null && !selectedResident!!.name.contains(trimmed, ignoreCase = true)) {
                        selectedResident = null
                    }
                    if (selectedObject != null && !selectedObject!!.name.contains(trimmed, ignoreCase = true)) {
                        selectedObject = null
                    }
                },
                label = {
                    Text(
                        stringResource(
                            when (selectedMode) {
                                AddBlockMode.RESIDENT -> R.string.shell_more_block_search_residents
                                AddBlockMode.OBJECT -> R.string.shell_more_block_search_objects
                                else -> R.string.shell_more_block_exact_name
                            },
                        ),
                    )
                },
                leadingIcon = if (selectedMode != AddBlockMode.BY_NAME) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                        )
                    }
                } else {
                    null
                },
                isError = nameError != null,
                supportingText = nameError?.let { err -> { Text(err) } },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .linkpointFieldError(nameError)
                    .testTag("block_name_input"),
            )
            if (selectedMode == AddBlockMode.RESIDENT) {
                if (residentSuggestions.isEmpty()) {
                    ThemedInlineStatusBanner(
                        message = stringResource(R.string.shell_more_block_no_residents),
                        tone = StatusBadgeTone.NEUTRAL,
                        textStyle = MaterialTheme.typography.bodySmall,
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier.testTag("block_no_residents_status"),
                    )
                } else {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            residentSuggestions.forEachIndexed { index, suggestion ->
                                val isSelected = selectedResident?.agentId == suggestion.agentId
                                SafeListItem(
                                    headlineContent = {
                                        Text(suggestion.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent = {
                                        Text(suggestion.source, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    trailingContent = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = LinkpointIcons.Status.Confirm,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .background(
                                            if (isSelected) {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            } else {
                                                Color.Transparent
                                            },
                                        )
                                        .testTag("block_resident_suggestion_${suggestion.agentId}"),
                                    role = Role.Button,
                                    onClick = {
                                        selectedResident = suggestion
                                        uuidInput = ""
                                        nameError = null
                                        uuidError = null
                                    },
                                )
                                if (index < residentSuggestions.lastIndex) {
                                    ThemedHorizontalDivider()
                                }
                            }
                        }
                    }
                }
            } else if (selectedMode == AddBlockMode.OBJECT) {
                if (objectSuggestions.isEmpty()) {
                    Text(
                        text = stringResource(R.string.shell_more_block_no_objects),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                } else {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            objectSuggestions.forEachIndexed { index, obj ->
                                val objId = obj.fullId ?: return@forEachIndexed
                                val isSelected = selectedObject?.fullId == objId
                                val subtitle = buildString {
                                    append("${obj.distanceMeters.roundToInt()} m")
                                    obj.ownerName?.takeIf { it.isNotBlank() }?.let {
                                        append(" · ")
                                        append(it)
                                    }
                                }
                                SafeListItem(
                                    headlineContent = {
                                        Text(obj.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent = {
                                        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    trailingContent = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = LinkpointIcons.Status.Confirm,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .background(
                                            if (isSelected) {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            } else {
                                                Color.Transparent
                                            },
                                        )
                                        .testTag("block_object_suggestion_$objId"),
                                    role = Role.Button,
                                    onClick = {
                                        selectedObject = obj
                                        uuidInput = ""
                                        nameError = null
                                        uuidError = null
                                    },
                                )
                                if (index < objectSuggestions.lastIndex) {
                                    ThemedHorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
            if (selectedMode != AddBlockMode.BY_NAME) {
                MuteFlagChipsRow(
                    flags = flags,
                    tagPrefix = "block_dialog_flag",
                    onToggleFlag = { flag -> flags = toggleMutePropertyFlag(flags, flag) },
                    modifier = Modifier.fillMaxWidth(),
                )
                ManualUuidDisclosure(
                    expanded = showManualUuid,
                    onExpandedChange = { showManualUuid = it },
                    hasError = uuidError != null,
                    toggleTestTag = "block_manual_uuid_toggle",
                ) {
                    ThemedTextField(
                        value = uuidInput,
                        onValueChange = {
                            uuidInput = it
                            uuidError = null
                            if (it.isNotBlank()) {
                                selectedResident = null
                                selectedObject = null
                            }
                        },
                        label = { Text(stringResource(R.string.shell_more_block_uuid_optional)) },
                        isError = uuidError != null,
                        supportingText = uuidError?.let { err -> { Text(err) } },
                        singleLine = true,
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .linkpointFieldError(uuidError)
                            .testTag("block_uuid_input"),
                    )
                }
            }
        }
    }

    if (showSoundInventoryPicker) {
        UiSoundInventoryPickerDialog(
            host = host,
            effect = null,
            subtitleOverride = stringResource(R.string.shell_more_block_cta_sound),
            onSelectSound = {},
            onSelectSoundWithName = { assetId, itemName ->
                selectedSound = SoundBlockSelection(
                    soundId = assetId,
                    label = itemName,
                )
                uuidInput = ""
                uuidError = null
                showSoundInventoryPicker = false
            },
            onDismiss = { showSoundInventoryPicker = false },
        )
    }
}
