package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.refreshEntityTextures
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveInputActionRow
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Maximum number of top-level primary action chips rendered before progressive disclosure accordions (PR #225). */
const val MAX_PRIMARY_ACTIONS = 6

/**
 * Resolves the border for [WorldActionSharedMediaBanner] clickable tiles from [look].
 * Omits the border under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`, where
 * [ResolvedLook.cardBorder] is `null`, relying on tonal container fills and error tints for
 * danger states) and preserves [ResolvedLook.borderStroke] with [borderColor] for non-tonal packs.
 */
fun resolveWorldActionTileBorder(
    look: ResolvedLook,
    borderColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && look.cardBorder == null) {
    null
} else {
    look.borderStroke(color = borderColor)
}

@Composable
fun WorldActionSharedMediaBanner(
    mediaFace: SharedMediaLogic.ResolvedMediaFace,
    mediaImpl: ObjectMediaPlayback.MediaImplState?,
    onOpen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val activeMediaUrl = SharedMediaLogic.activeUrlFor(mediaFace.entry, mediaImpl)
    val stateLabel = stringResource(SharedMediaLogic.playbackStateLabelRes(mediaImpl?.state))
    ThemedClickableSurface(
        onClick = onOpen,
        color = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        border = resolveWorldActionTileBorder(
            look = LocalLinkpointLook.current,
            borderColor = cs.primary,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_action_media_url_badge"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.World.PublicGlobe,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = SharedMediaLogic.formatDisplayUrl(activeMediaUrl),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    ViewerResourceBridge.stringResByName("world_shared_media_badge_status", "F%1\$d · %2\$s"),
                    mediaFace.faceIndex,
                    stateLabel,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.primary,
            )
        }
    }
}

@Composable
fun WorldActionAccordionSection(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    activeCount: Int = 0,
    activeBadgeContentDescription: String? = null,
    countBadgeContentDescription: String? = null,
    isHeading: Boolean = true,
    isDanger: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    app.linkpoint.viewer.ui.components.ThemedAccordionSection(
        title = title,
        expanded = expanded,
        onToggle = onToggle,
        modifier = modifier,
        icon = icon,
        count = count,
        activeCount = activeCount,
        activeBadgeContentDescription = activeBadgeContentDescription,
        countBadgeContentDescription = countBadgeContentDescription,
        isHeading = isHeading,
        isDanger = isDanger,
        content = content,
    )
}

fun worldActionUnpackStatusMessage(progress: UnpackProgressState): UiText? = when (progress) {
    is UnpackProgressState.Working -> progress.stepLabel

    is UnpackProgressState.Done -> progress.wearWarning?.let { warning ->
        UiText.StringResource(ViewerResourceBridge.stringResByName("unpack_done_with_wear_warning", "%1\$s\\n%2\$s"), progress.summary, warning)
    } ?: progress.summary

    is UnpackProgressState.Unconfirmed -> progress.reason

    is UnpackProgressState.Error -> progress.reason

    UnpackProgressState.Idle -> null
}

/**
 * Resolve a display label for an in-world object using simulator ObjectProperties, known names,
 * hover text, or a plain localized fallback.
 */
fun resolveObjectDisplayName(
    obj: SimObject,
    props: ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
    fallbackLabel: String = "Unnamed object",
    allowHoverTextFallback: Boolean = true,
): String {
    val fullId = obj.fullId
    return props?.name?.takeIf { it.isNotBlank() }
        ?: fullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
        ?: if (allowHoverTextFallback) {
            obj.text
                ?.lineSequence()
                ?.firstOrNull()
                ?.take(42)
                ?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        ?: fallbackLabel
}

/**
 * Resolve an object's owner name strictly per FAKE_DATA_POLICY: unknown owners render as "—".
 */
fun resolveObjectOwnerName(
    obj: SimObject,
    props: ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
): String {
    val ownerId = props?.ownerId ?: obj.ownerId ?: return "—"
    if (ownerId.mostSignificantBits == 0L && ownerId.leastSignificantBits == 0L) return "—"
    return knownNames[ownerId]?.takeIf { it.isNotBlank() } ?: "—"
}

fun objectGeometryKindLabel(
    obj: SimObject,
    genericLabel: String = "Object",
    treeLabel: String = "Tree",
    grassLabel: String = "Grass",
    meshLabel: String = "Mesh",
    sculptLabel: String = "Sculpt",
    primLabel: String = "Prim",
): String = when {
    obj.isTree -> treeLabel
    obj.isGrass -> grassLabel
    obj.sculpt?.kind == SculptKind.MESH -> meshLabel
    obj.sculpt != null -> sculptLabel
    obj.pcode == PCode.PRIM -> primLabel
    else -> genericLabel
}

/** True when [obj] is a non-avatar world object that the local resident can attach directly. */
fun canAttachWorldObject(
    obj: SimObject,
    attachRoot: SimObject?,
    ownerId: UUID?,
    selfId: UUID?,
): Boolean {
    if (obj.isAvatar || attachRoot != null) return false
    if (selfId == null) return false
    val resolvedOwner = ownerId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
    return resolvedOwner == null || resolvedOwner == selfId
}

/** True when [attachRoot] is currently worn by the local avatar. */
fun isLocalWornAttachment(
    attachRoot: SimObject?,
    selfAvatarLocalId: Long?,
): Boolean = attachRoot != null && selfAvatarLocalId != null && attachRoot.parentId == selfAvatarLocalId

/** True when [obj] is a non-avatar, non-attachment world object eligible for world derez/delete/unpack actions. */
fun canPerformWorldObjectInventoryActions(
    obj: SimObject,
    attachRoot: SimObject?,
): Boolean = !obj.isAvatar && attachRoot == null

/**
 * True when [obj] is a non-avatar, non-attachment world object whose known ownership/group
 * permissions allow the local resident to bulk-unpack its contents.
 *
 * Remains `true` while [objectProperties] and [ownerId] are still null during initial property
 * fetch so owned objects are never blocked before metadata arrives.
 */
fun canUnpackWorldObject(
    obj: SimObject,
    attachRoot: SimObject?,
    objectProperties: ObjectPropertiesInfo?,
    ownerId: UUID?,
    selfId: UUID?,
    activeGroupId: UUID? = null,
): Boolean {
    if (!canPerformWorldObjectInventoryActions(obj, attachRoot)) return false
    return ObjectPermissionsLogic.canUnpackObject(
        objectProperties = objectProperties,
        objectOwnerId = ownerId,
        agentId = selfId,
        activeGroupId = activeGroupId,
    )
}

/**
 * Resolves a non-avatar [PickHit] to its linkset root in [scene], keeping [hit] unchanged when
 * it is an avatar, already the root, or missing its parent chain in [scene].
 */
fun resolveLinksetRootHit(
    scene: app.linkpoint.core.scene.SceneStore,
    hit: PickHit,
    liveObj: SimObject = hit.obj,
): PickHit {
    if (hit.isAvatar) return hit
    val resolvedObj = scene.linksetRoot(liveObj) ?: liveObj
    return if (resolvedObj.localId == hit.obj.localId) {
        hit
    } else {
        hit.copy(obj = resolvedObj, fullId = resolvedObj.fullId, faceIndex = -1)
    }
}

data class ResolvedBuyTarget(
    val hit: PickHit,
    val props: ObjectPropertiesInfo?,
)

/**
 * Resolves the effective buy target hit and sale properties together so that the returned
 * [ResolvedBuyTarget.hit] always matches the prim owning [ResolvedBuyTarget.props].
 *
 * Root sale properties take precedence when both the linkset root and tapped child prim are
 * for sale. When only the tapped child prim is for sale, returns [tappedHit] with [tappedProps].
 */
fun resolveEffectiveBuyTarget(
    tappedHit: PickHit,
    rootHit: PickHit,
    tappedProps: ObjectPropertiesInfo?,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    lookupObjectProperties: (localId: Long, fullId: UUID?) -> ObjectPropertiesInfo?,
): ResolvedBuyTarget {
    if (tappedHit.isAvatar) {
        return ResolvedBuyTarget(hit = tappedHit, props = null)
    }
    val rootTargetId = rootHit.fullId ?: rootHit.obj.fullId
    val rootProps =
        if (rootHit.obj.localId != tappedHit.obj.localId) {
            (rootTargetId?.let { propsMap[it] })
                ?: lookupObjectProperties(rootHit.obj.localId, rootTargetId)
        } else {
            tappedProps
        }
    rootProps?.takeIf { it.isForSale }?.let { saleProps ->
        return ResolvedBuyTarget(hit = rootHit, props = saleProps)
    }
    tappedProps?.takeIf { it.isForSale }?.let { saleProps ->
        return ResolvedBuyTarget(hit = tappedHit, props = saleProps)
    }
    return ResolvedBuyTarget(hit = rootHit, props = null)
}

fun resolveEffectiveBuyTarget(
    tappedHit: PickHit,
    rootHit: PickHit,
    tappedProps: ObjectPropertiesInfo?,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    session: ViewerSession,
): ResolvedBuyTarget = resolveEffectiveBuyTarget(
    tappedHit = tappedHit,
    rootHit = rootHit,
    tappedProps = tappedProps,
    propsMap = propsMap,
    lookupObjectProperties = session::objectPropertiesFor,
)

fun resolveEffectiveBuyProps(
    buyHit: PickHit,
    tappedLocalId: Long,
    tappedProps: ObjectPropertiesInfo?,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    session: ViewerSession,
): ObjectPropertiesInfo? {
    val buyTargetId = buyHit.fullId ?: buyHit.obj.fullId
    val rootProps =
        if (buyHit.obj.localId != tappedLocalId) {
            (buyTargetId?.let { propsMap[it] })
                ?: session.objectPropertiesFor(buyHit.obj.localId, buyTargetId)
        } else {
            tappedProps
        }
    return rootProps?.takeIf { it.isForSale } ?: tappedProps?.takeIf { it.isForSale }
}

@Composable
fun WorldActionTextureRefreshChip(
    host: ViewerHost,
    target: SimObject,
    isConnected: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
) {
    val context = LocalContext.current
    ThemedChip(
        label = stringResource(ViewerResourceBridge.stringResByName("world_action_texture_refresh", "Texture Refresh")),
        icon = LinkpointIcons.Action.Refresh,
        onClick = {
            if (!isConnected) {
                onStatus(disconnectedMsg)
            } else {
                val count = host.refreshEntityTextures(target)
                onStatus(
                    if (count > 0) {
                        context.resources.getQuantityString(FeatureWorldToolsR.plurals.world_action_status_textures_refreshed, count, count)
                    } else {
                        context.getString(FeatureWorldToolsR.string.world_action_status_no_textures_to_refresh)
                    },
                )
            }
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("world_action_texture_refresh"),
    )
}

@Composable
fun WorldActionTeleportPromptHost(
    host: ViewerHost,
    prompt: PendingTeleportPrompt?,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    prompt?.let { active ->
        HostTeleportMessageDialog(
            host = host,
            prompt = active,
            onConfirm = { msg ->
                onDismiss()
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.offerTeleport(active.targetId, msg)
                    }
                ) {
                    onStatus(context.getString(FeatureWorldToolsR.string.world_action_status_tp_offer_sent))
                }
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
fun WorldActionDerenderConfirmDialog(
    pendingDerenderPermTarget: Pair<UUID, AssetBlacklistType>?,
    displayName: String,
    onConfirm: (UUID, AssetBlacklistType) -> Unit,
    onDismiss: () -> Unit,
) {
    pendingDerenderPermTarget?.let { (derenderId, blacklistType) ->
        ConfirmDestructiveDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("world_confirm_derender_perm_title", "Permanently Derender?")),
            message = stringResource(ViewerResourceBridge.stringResByName("world_confirm_derender_perm_message", "Permanently hides \\\"%1\$s\\\" from your 3D view and adds it to your local Asset Blacklist until you remove it."), displayName),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_confirm_derender_perm_action", "Derender (Perm)")),
            onConfirm = { onConfirm(derenderId, blacklistType) },
            onDismiss = onDismiss,
            confirmTestTag = "world_action_derender_perm_confirm",
        )
    }
}

@Composable
fun WorldActionInlineDeleteConfirmDrawer(
    session: ViewerSession,
    worldActionRoot: SimObject,
    displayName: String,
    rlvaAllowsEdit: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    onCancel: () -> Unit,
    onRequestPermanentDelete: () -> Unit,
    onDismissSheet: () -> Unit,
) {
    val context = LocalContext.current
    val titleFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        val _ = titleFocusRequester.requestFocusSafely()
    }
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (!unifiedScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
    ) {
        ThemedInlineStatusBanner(
            title = stringResource(FeatureWorldToolsR.string.world_world_action_delete_title, displayName),
            message = stringResource(FeatureWorldToolsR.string.world_world_action_delete_desc),
            tone = StatusBadgeTone.ERROR,
            markTitleAsHeading = true,
            titleModifier = Modifier
                .linkpointFocusableHeader(titleFocusRequester)
                .testTag("world_delete_confirm_title"),
            bottomAction = {
                val contentCs = MaterialTheme.colorScheme
                val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                val effectiveFontScale = currentEffectiveFontScale()
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stackButtons = isCompactActionBarSpace(
                        maxWidth = maxWidth,
                        fontScale = effectiveFontScale,
                        compactWidthThreshold = 360.dp,
                    )
                    val buttonWidthModifier = if (stackButtons) Modifier.fillMaxWidth() else Modifier
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                        verticalArrangement = Arrangement.spacedBy(spacing),
                        maxItemsInEachRow = if (stackButtons) 1 else Int.MAX_VALUE,
                    ) {
                        ThemedButton(
                            enabled = rlvaAllowsEdit,
                            onClick = {
                                onCancel()
                                var ok = false
                                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                                        ok = session.trashObject(worldActionRoot.localId)
                                    }
                                ) {
                                    if (ok) {
                                        onStatus(context.getString(FeatureWorldToolsR.string.world_action_status_move_to_trash_sent))
                                        onDismissSheet()
                                    } else {
                                        onStatus(context.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_edit_restricted", "Editing objects is blocked by RLVa restrictions.")))
                                    }
                                }
                            },
                            modifier = buttonWidthModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_delete_move_to_trash"),
                        ) { Text(stringResource(FeatureWorldToolsR.string.world_world_action_move_to_trash)) }
                        ThemedButton(
                            enabled = rlvaAllowsEdit,
                            onClick = {
                                onCancel()
                                onRequestPermanentDelete()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = contentCs.error,
                                contentColor = contentCs.onError,
                            ),
                            modifier = buttonWidthModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_delete_permanently"),
                        ) { Text(stringResource(FeatureWorldToolsR.string.world_world_action_delete_permanently)) }
                        ThemedButton(
                            onClick = onCancel,
                            modifier = buttonWidthModifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("world_delete_cancel"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) { Text(stringResource(FeatureWorldToolsR.string.world_world_action_cancel)) }
                    }
                }
            },
            modifier = Modifier.testTag("world_delete_confirm_drawer"),
        )
    }
}

@Composable
fun WorldActionInlineNameDescEditor(
    host: ViewerHost,
    session: ViewerSession,
    obj: SimObject,
    editName: String,
    onEditNameChange: (String) -> Unit,
    editDesc: String,
    onEditDescChange: (String) -> Unit,
    rlvaAllowsEdit: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_action_section_name_description))
    ThemedTextField(
        value = editName,
        onValueChange = { onEditNameChange(it.take(63)) },
        label = { Text(stringResource(FeatureWorldToolsR.string.world_world_action_object_name)) },
        singleLine = true,
        modifier =
        Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("world_edit_name_input"),
    )
    AdaptiveInputActionRow(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        input = { fieldModifier ->
            ThemedTextField(
                value = editDesc,
                onValueChange = { onEditDescChange(it.take(127)) },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_build_studio_description", "Description"))) },
                singleLine = true,
                modifier = fieldModifier
                    .worldTextInputFocus(host.worldInput)
                    .testTag("world_edit_desc_input"),
            )
        },
        action = { buttonModifier ->
            ThemedButton(
                enabled = rlvaAllowsEdit,
                onClick = {
                    if (!rlvaAllowsEdit) {
                        onStatus(context.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_edit_restricted", "Editing objects is blocked by RLVa restrictions.")))
                    } else if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                            session.renameObject(obj.localId, editName, editDesc)
                        }
                    ) {
                        onStatus(context.getString(FeatureWorldToolsR.string.world_action_status_updated_name_desc))
                        onSaved()
                    }
                },
                modifier = buttonModifier.defaultMinSize(minHeight = 48.dp).testTag("world_edit_save_meta"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(FeatureWorldToolsR.string.world_world_action_save_info)) }
        },
    )
}

@Composable
fun WorldActionConfirmationDialogs(
    session: ViewerSession,
    worldActionRoot: SimObject,
    isAvatar: Boolean,
    showWorldInventoryActions: Boolean,
    rlvaAllowsEdit: Boolean,
    isConnected: Boolean,
    displayName: String,
    disconnectedMsg: String,
    pendingFreezeTarget: Pair<UUID, String>?,
    onDismissFreezeTarget: () -> Unit,
    pendingEjectTarget: Pair<UUID, String>?,
    onDismissEjectTarget: () -> Unit,
    showPermanentDeleteDialog: Boolean,
    onDismissPermanentDeleteDialog: () -> Unit,
    showReturnConfirmDialog: Boolean,
    onDismissReturnConfirmDialog: () -> Unit,
    onStatus: (String) -> Unit,
    onDismissSheet: () -> Unit,
) {
    val context = LocalContext.current
    pendingFreezeTarget?.let { (freezeTargetId, freezeTargetName) ->
        ParcelFreezeConfirmDialog(
            residentName = freezeTargetName,
            isConnected = isConnected,
            testTagPrefix = "world_action_freeze",
            onFreeze = {
                onDismissFreezeTarget()
                var sent = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        sent = session.freezeParcelUser(freezeTargetId, unfreeze = false)
                    } && sent
                ) {
                    onStatus(
                        context.getString(
                            FeatureWorldToolsR.string.world_action_status_resident_frozen,
                            LocaleFormatters.isolateBidi(freezeTargetName),
                        ),
                    )
                }
            },
            onUnfreeze = {
                onDismissFreezeTarget()
                var sent = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        sent = session.freezeParcelUser(freezeTargetId, unfreeze = true)
                    } && sent
                ) {
                    onStatus(
                        context.getString(
                            FeatureWorldToolsR.string.world_action_status_resident_unfrozen,
                            LocaleFormatters.isolateBidi(freezeTargetName),
                        ),
                    )
                }
            },
            onDismiss = onDismissFreezeTarget,
        )
    }

    pendingEjectTarget?.let { (ejectTargetId, ejectTargetName) ->
        ParcelEjectConfirmDialog(
            residentName = ejectTargetName,
            isConnected = isConnected,
            testTagPrefix = "world_action_eject",
            onEjectAndBan = {
                onDismissEjectTarget()
                var sent = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        sent = session.ejectParcelUser(ejectTargetId, banFromParcel = true)
                    } && sent
                ) {
                    onStatus(
                        context.getString(
                            FeatureWorldToolsR.string.world_action_status_resident_ejected_banned,
                            LocaleFormatters.isolateBidi(ejectTargetName),
                        ),
                    )
                }
            },
            onEjectOnly = {
                onDismissEjectTarget()
                var sent = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        sent = session.ejectParcelUser(ejectTargetId, banFromParcel = false)
                    } && sent
                ) {
                    onStatus(
                        context.getString(
                            FeatureWorldToolsR.string.world_action_status_resident_ejected,
                            LocaleFormatters.isolateBidi(ejectTargetName),
                        ),
                    )
                }
            },
            onDismiss = onDismissEjectTarget,
        )
    }

    if (showPermanentDeleteDialog && !isAvatar && showWorldInventoryActions && rlvaAllowsEdit) {
        ConfirmDestructiveDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("world_confirm_delete_object_title", "Delete In-World Object?")),
            message = stringResource(ViewerResourceBridge.stringResByName("world_confirm_delete_object_message", "Deletes \\\"%1\$s\\\" from the region and sends it to Trash if you have permission. This action runs on the simulator."), displayName),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_confirm_delete_action", "Delete")),
            onConfirm = {
                onDismissPermanentDeleteDialog()
                var ok = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        ok = session.deleteObject(worldActionRoot.localId)
                    }
                ) {
                    if (ok) {
                        onDismissSheet()
                    } else {
                        onStatus(context.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_edit_restricted", "Editing objects is blocked by RLVa restrictions.")))
                    }
                }
            },
            onDismiss = onDismissPermanentDeleteDialog,
            confirmTestTag = "world_action_delete_confirm",
        )
    }

    if (showReturnConfirmDialog && !isAvatar && showWorldInventoryActions && rlvaAllowsEdit) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_confirm_return_object_title),
            message = stringResource(FeatureWorldToolsR.string.world_confirm_return_object_message, displayName),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_confirm_return_action", "Return")),
            onConfirm = {
                onDismissReturnConfirmDialog()
                var ok = false
                if (runConnectedSessionAction(session, disconnectedMsg, onStatus) {
                        ok = session.returnObject(worldActionRoot.localId)
                    }
                ) {
                    onStatus(
                        if (ok) {
                            context.getString(FeatureWorldToolsR.string.world_action_status_return_sent)
                        } else {
                            context.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_edit_restricted", "Editing objects is blocked by RLVa restrictions."))
                        },
                    )
                }
            },
            onDismiss = onDismissReturnConfirmDialog,
            confirmTestTag = "world_action_return_confirm",
        )
    }
}
