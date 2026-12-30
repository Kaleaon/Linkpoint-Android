package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.RlvaAuditEntry
import app.linkpoint.core.tools.RlvaAuditOutcome
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import java.util.Locale
import java.util.UUID

/** Tab destinations inside the unified RLVa Safety Hub. */
enum class RlvaHubTab {
    ACTIVE_LOCKS,
    TRUST_POLICIES,
    COMMAND_LOG,
}

@Composable
private fun rlvaPresetDescription(preset: RlvaTrustPreset): String = when (preset) {
    RlvaTrustPreset.STRICT_OWNER_ONLY -> stringResource(R.string.social_rlva_preset_strict_owner_only_desc)
    RlvaTrustPreset.FURNITURE_SAFE -> stringResource(R.string.social_rlva_preset_furniture_safe_desc)
    RlvaTrustPreset.ROLEPLAY_RELAY -> stringResource(R.string.social_rlva_preset_roleplay_relay_desc)
    RlvaTrustPreset.CUSTOM -> stringResource(R.string.social_rlva_preset_custom_desc)
}

@Composable
private fun rlvaCategoryLabel(category: RlvaCommandCategory): String = when (category) {
    RlvaCommandCategory.MOVEMENT_AND_SIT -> stringResource(R.string.social_rlva_cat_movement_sit)
    RlvaCommandCategory.TELEPORT_AND_MAP -> stringResource(R.string.social_rlva_cat_teleport_map)
    RlvaCommandCategory.OUTFIT_AND_INVENTORY -> stringResource(R.string.social_rlva_cat_outfit_inventory)
    RlvaCommandCategory.CHAT_AND_IM -> stringResource(R.string.social_rlva_cat_chat_im)
    RlvaCommandCategory.CAMERA_AND_VISION -> stringResource(R.string.social_rlva_cat_camera_vision)
    RlvaCommandCategory.WORLD_AND_ENVIRONMENT -> stringResource(R.string.social_rlva_cat_world_environment)
}

@Composable
private fun rlvaCategorySummary(category: RlvaCommandCategory): String = when (category) {
    RlvaCommandCategory.MOVEMENT_AND_SIT -> stringResource(R.string.social_rlva_cat_movement_sit_desc)
    RlvaCommandCategory.TELEPORT_AND_MAP -> stringResource(R.string.social_rlva_cat_teleport_map_desc)
    RlvaCommandCategory.OUTFIT_AND_INVENTORY -> stringResource(R.string.social_rlva_cat_outfit_inventory_desc)
    RlvaCommandCategory.CHAT_AND_IM -> stringResource(R.string.social_rlva_cat_chat_im_desc)
    RlvaCommandCategory.CAMERA_AND_VISION -> stringResource(R.string.social_rlva_cat_camera_vision_desc)
    RlvaCommandCategory.WORLD_AND_ENVIRONMENT -> stringResource(R.string.social_rlva_cat_world_environment_desc)
}

@StringRes
internal fun rlvaRestrictionDescriptionRes(behaviour: String): Int = when (
    behaviour.trim().lowercase(Locale.ROOT).removeSuffix("_sec")
) {
    "unsit" -> R.string.social_rlva_desc_unsit
    "sit" -> R.string.social_rlva_desc_sit
    "sitground" -> R.string.social_rlva_desc_sitground
    "fly" -> R.string.social_rlva_desc_fly
    "alwaysrun" -> R.string.social_rlva_desc_alwaysrun
    "temprun" -> R.string.social_rlva_desc_temprun
    "standtp" -> R.string.social_rlva_desc_standtp
    "sittp" -> R.string.social_rlva_desc_sittp
    "tplure" -> R.string.social_rlva_desc_tplure
    "accepttp" -> R.string.social_rlva_desc_accepttp
    "tprequest" -> R.string.social_rlva_desc_tprequest
    "accepttprequest" -> R.string.social_rlva_desc_accepttprequest
    "tplm" -> R.string.social_rlva_desc_tplm
    "tploc" -> R.string.social_rlva_desc_tploc
    "showworldmap" -> R.string.social_rlva_desc_showworldmap
    "showminimap" -> R.string.social_rlva_desc_showminimap
    "showloc" -> R.string.social_rlva_desc_showloc
    "showinv" -> R.string.social_rlva_desc_showinv
    "viewtexture" -> R.string.social_rlva_desc_viewtexture
    "detach" -> R.string.social_rlva_desc_detach
    "remattach" -> R.string.social_rlva_desc_remattach
    "addattach" -> R.string.social_rlva_desc_addattach
    "remoutfit" -> R.string.social_rlva_desc_remoutfit
    "addoutfit" -> R.string.social_rlva_desc_addoutfit
    "defaultwear" -> R.string.social_rlva_desc_defaultwear
    "sharedwear" -> R.string.social_rlva_desc_sharedwear
    "sharedunwear" -> R.string.social_rlva_desc_sharedunwear
    "unsharedwear" -> R.string.social_rlva_desc_unsharedwear
    "unsharedunwear" -> R.string.social_rlva_desc_unsharedunwear
    "share" -> R.string.social_rlva_desc_share
    "viewnote" -> R.string.social_rlva_desc_viewnote
    "viewscript" -> R.string.social_rlva_desc_viewscript
    "sendchat" -> R.string.social_rlva_desc_sendchat
    "recvchat" -> R.string.social_rlva_desc_recvchat
    "recvchatfrom" -> R.string.social_rlva_desc_recvchatfrom
    "emote" -> R.string.social_rlva_desc_emote
    "recvemote" -> R.string.social_rlva_desc_recvemote
    "recvemotefrom" -> R.string.social_rlva_desc_recvemotefrom
    "chatshout" -> R.string.social_rlva_desc_chatshout
    "chatnormal" -> R.string.social_rlva_desc_chatnormal
    "chatwhisper" -> R.string.social_rlva_desc_chatwhisper
    "redirchat" -> R.string.social_rlva_desc_redirchat
    "rediremote" -> R.string.social_rlva_desc_rediremote
    "sendchannel", "sendchannel_except" -> R.string.social_rlva_desc_sendchannel
    "sendgesture" -> R.string.social_rlva_desc_sendgesture
    "sendim" -> R.string.social_rlva_desc_sendim
    "sendimto" -> R.string.social_rlva_desc_sendimto
    "recvim" -> R.string.social_rlva_desc_recvim
    "recvimfrom" -> R.string.social_rlva_desc_recvimfrom
    "startim" -> R.string.social_rlva_desc_startim
    "startimto" -> R.string.social_rlva_desc_startimto
    "shownames" -> R.string.social_rlva_desc_shownames
    "shownametags" -> R.string.social_rlva_desc_shownametags
    "shownearby" -> R.string.social_rlva_desc_shownearby
    "showhovertext" -> R.string.social_rlva_desc_showhovertext
    "showhovertextall" -> R.string.social_rlva_desc_showhovertextall
    "showhovertextworld" -> R.string.social_rlva_desc_showhovertextworld
    "showhovertexthud" -> R.string.social_rlva_desc_showhovertexthud
    "camunlock" -> R.string.social_rlva_desc_camunlock
    "camdistmin", "camdistmax", "camzoommin", "camzoommax" -> R.string.social_rlva_desc_camdist
    "camavdist" -> R.string.social_rlva_desc_camavdist
    "camtextures" -> R.string.social_rlva_desc_camtextures
    "setcam" -> R.string.social_rlva_desc_setcam
    "setcam_distmin", "setcam_distmax" -> R.string.social_rlva_desc_setcam_dist
    "setcam_fovmin", "setcam_fovmax" -> R.string.social_rlva_desc_setcam_fov
    "setcam_unlock" -> R.string.social_rlva_desc_setcam_unlock
    "setsphere" -> R.string.social_rlva_desc_setsphere
    "setenv" -> R.string.social_rlva_desc_setenv
    "setgroup" -> R.string.social_rlva_desc_setgroup
    "permissive" -> R.string.social_rlva_desc_permissive
    "rez" -> R.string.social_rlva_desc_rez
    "interact" -> R.string.social_rlva_desc_interact
    "pay" -> R.string.social_rlva_desc_pay
    "buy" -> R.string.social_rlva_desc_buy
    "edit" -> R.string.social_rlva_desc_edit
    "editobj" -> R.string.social_rlva_desc_editobj
    "editworld" -> R.string.social_rlva_desc_editworld
    "editattach" -> R.string.social_rlva_desc_editattach
    "fartouch" -> R.string.social_rlva_desc_fartouch
    "showhud" -> R.string.social_rlva_desc_showhud
    "touchhud", "touchall" -> R.string.social_rlva_desc_touchhud
    "touchworld" -> R.string.social_rlva_desc_touchworld
    "touchattach" -> R.string.social_rlva_desc_touchattach
    "touchattachself" -> R.string.social_rlva_desc_touchattachself
    "touchattachother" -> R.string.social_rlva_desc_touchattachother
    "touchthis" -> R.string.social_rlva_desc_touchthis
    "touchme" -> R.string.social_rlva_desc_touchme
    else -> R.string.social_rlva_desc_generic
}

@Composable
private fun rlvaRestrictionDescription(behaviour: String): String = stringResource(rlvaRestrictionDescriptionRes(behaviour))

/**
 * Unified three-tab **RLVa Safety Hub** (`Active Locks`, `Trust Policies`, `Command Log`)
 * with per-object release, plain-language lock descriptions, granular trust policy toggles,
 * auditable command diagnostics, and a persistent safe-word emergency release footer.
 * RLVa is strictly OFF by default in Settings.
 */
@Composable
fun RlvaAuditSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    initialTab: RlvaHubTab = RlvaHubTab.ACTIVE_LOCKS,
) {
    val enabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val restrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val auditLog by host.session.rlvaAuditLog.collectAsStateWithLifecycle()
    val trustPolicy by host.rlvaTrustPolicy.collectAsStateWithLifecycle()
    val trustedOwners by host.rlvaTrustedOwners.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    var selectedTab by rememberSaveable(initialTab) { mutableStateOf(initialTab) }

    val activePresetLabel = rlvaPresetDisplayName(trustPolicy.preset)
    val activeCountSubtitle = pluralStringResource(
        R.plurals.social_rlva_audit_panel_subtitle_active,
        restrictions.size,
        restrictions.size,
    )
    val blockedCount = remember(auditLog) {
        auditLog.count { it.outcome != RlvaAuditOutcome.APPLIED }
    }

    ThemedToolPanel(
        title = stringResource(R.string.social_rlva_hub_title),
        subtitle = if (!enabled) {
            stringResource(R.string.social_rlva_audit_panel_subtitle_off)
        } else {
            stringResource(R.string.social_rlva_hub_subtitle_with_policy, activeCountSubtitle, activePresetLabel)
        },
        accentColor = if (restrictions.isNotEmpty()) cs.tertiary else cs.primary,
        onClose = onClose,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("rlva_audit_sheet"),
        footer = if (enabled) {
            {
                ThemedChip(
                    label = stringResource(R.string.social_rlva_emergency_clear_all),
                    icon = LinkpointIcons.System.Unlocked,
                    active = true,
                    accent = cs.error,
                    onClick = { host.clearAllRlvaRestrictions() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rlva_emergency_clear"),
                )

                ThemedChip(
                    label = stringResource(R.string.social_rlva_disable),
                    icon = LinkpointIcons.System.PermissionsShield,
                    onClick = {
                        host.setRlvaEnabled(false)
                        onClose()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rlva_disable_button"),
                )
            }
        } else {
            null
        },
    ) {
        if (!enabled) {
            Text(
                text = stringResource(R.string.social_social_and_rlva_restrainedlove_api_rlva_is_disabled),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            return@ThemedToolPanel
        }

        ThemedTabRow(
            selectedTabIndex = selectedTab.ordinal,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("rlva_hub_tab_row"),
        ) {
            ThemedTab(
                selected = selectedTab == RlvaHubTab.ACTIVE_LOCKS,
                onClick = { selectedTab = RlvaHubTab.ACTIVE_LOCKS },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rlva_hub_tab_locks"),
                text = {
                    Text(
                        text = stringResource(R.string.social_rlva_tab_active_locks),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            ThemedTab(
                selected = selectedTab == RlvaHubTab.TRUST_POLICIES,
                onClick = { selectedTab = RlvaHubTab.TRUST_POLICIES },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rlva_hub_tab_policies"),
                text = {
                    Text(
                        text = stringResource(R.string.social_rlva_tab_trust_policies),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            ThemedTab(
                selected = selectedTab == RlvaHubTab.COMMAND_LOG,
                onClick = { selectedTab = RlvaHubTab.COMMAND_LOG },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rlva_hub_tab_log"),
                text = {
                    val baseLabel = stringResource(R.string.social_rlva_tab_command_log)
                    Text(
                        text = if (blockedCount > 0) "$baseLabel ($blockedCount)" else baseLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }

        val groupedRestrictions = remember(restrictions) {
            restrictions.groupBy { it.objectId }.entries.toList()
        }
        val lastBlocked = remember(auditLog) {
            auditLog.firstOrNull { it.outcome != RlvaAuditOutcome.APPLIED }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .adaptivePanelListHeight(
                    columnScope = this,
                    viewportFraction = 0.55f,
                    fallbackMaxHeight = 280.dp,
                )
                .testTag("rlva_hub_scroll_list"),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            when (selectedTab) {
                RlvaHubTab.ACTIVE_LOCKS -> rlvaActiveLocksTabItems(
                    host = host,
                    restrictions = restrictions,
                    groupedRestrictions = groupedRestrictions,
                    lastBlocked = lastBlocked,
                    trustPolicy = trustPolicy,
                    onOpenCommandLog = { selectedTab = RlvaHubTab.COMMAND_LOG },
                )

                RlvaHubTab.TRUST_POLICIES -> rlvaTrustPoliciesTabItems(
                    trustPolicy = trustPolicy,
                    onSelectPreset = host::setRlvaTrustPreset,
                    onToggleCategory = host::setRlvaCategoryAllowed,
                )

                RlvaHubTab.COMMAND_LOG -> rlvaCommandLogTabItems(
                    auditLog = auditLog,
                    trustedOwners = trustedOwners,
                    onTrustOwner = { ownerId -> val _ = host.trustRlvaOwnerFromLog(ownerId) },
                    onClearLog = host::clearRlvaAuditLog,
                )
            }
        }
    }
}

private fun LazyListScope.rlvaActiveLocksTabItems(
    host: ViewerHost,
    restrictions: List<RlvaRestriction>,
    groupedRestrictions: List<Map.Entry<UUID, List<RlvaRestriction>>>,
    lastBlocked: RlvaAuditEntry?,
    trustPolicy: RlvaTrustPolicy,
    onOpenCommandLog: () -> Unit,
) {
    if (restrictions.isEmpty()) {
        item(key = "active_locks_empty") {
            val cs = MaterialTheme.colorScheme
            Text(
                text = stringResource(R.string.social_social_and_rlva_rlva_is_active_no_objects),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rlva_active_locks_empty"),
            )
        }
    } else {
        item(key = "active_guards_summary") {
            val cs = MaterialTheme.colorScheme
            val look = LocalLinkpointLook.current
            val rlva = host.session.rlva
            val activeFlags = buildList {
                if (!rlva.canUnsit()) add(stringResource(R.string.social_rlva_flag_unsit_locked))
                if (!rlva.canFly()) add(stringResource(R.string.social_rlva_flag_fly_locked))
                if (!rlva.canAlwaysRun()) add(stringResource(R.string.social_rlva_flag_always_run_locked))
                if (!rlva.canTempRun()) add(stringResource(R.string.social_rlva_flag_sprint_locked))
                if (!rlva.canSit()) add(stringResource(R.string.social_rlva_flag_sit_locked))
                if (!rlva.canSitGround()) add(stringResource(R.string.social_rlva_flag_ground_sit_locked))
                rlva.maxSitDistanceMeters()?.let { dist ->
                    add(stringResource(R.string.social_rlva_guard_sit_max, LocaleFormatters.formatMeters(dist)))
                }
                if (!rlva.canOpenInventory()) add(stringResource(R.string.social_rlva_flag_inventory_locked))
                if (!rlva.canViewTexture()) add(stringResource(R.string.social_rlva_flag_viewtexture_locked))
                if (!rlva.canShare()) add(stringResource(R.string.social_rlva_flag_share_locked))
                if (!rlva.canDefaultWear()) add(stringResource(R.string.social_rlva_flag_defaultwear_locked))
                if (!rlva.canAttachUnshared()) add(stringResource(R.string.social_rlva_flag_unsharedwear_locked))
                if (!rlva.canDetachUnshared()) add(stringResource(R.string.social_rlva_flag_unsharedunwear_locked))
                if (restrictions.any { !it.isException && it.behaviour.equals("sharedwear", ignoreCase = true) }) {
                    add(stringResource(R.string.social_rlva_flag_sharedwear_locked))
                }
                if (restrictions.any { !it.isException && it.behaviour.equals("sharedunwear", ignoreCase = true) }) {
                    add(stringResource(R.string.social_rlva_flag_sharedunwear_locked))
                }
                if (!rlva.canViewNote()) add(stringResource(R.string.social_rlva_flag_viewnote_locked))
                if (!rlva.canViewScript()) add(stringResource(R.string.social_rlva_flag_viewscript_locked))
                if (!rlva.canOpenWorldMap()) add(stringResource(R.string.social_rlva_flag_world_map_locked))
                if (!rlva.canShowMinimap()) add(stringResource(R.string.social_rlva_flag_minimap_hidden))
                if (!rlva.canShowNames()) add(stringResource(R.string.social_rlva_flag_names_hidden))
                if (!rlva.canShowNearby()) add(stringResource(R.string.social_rlva_flag_nearby_hidden))
                if (!rlva.canShowLocation()) add(stringResource(R.string.social_rlva_flag_location_hidden))
                if (!rlva.canShowHud()) add(stringResource(R.string.social_rlva_flag_huds_hidden))
                if (!rlva.canTouchHud()) add(stringResource(R.string.social_rlva_flag_hud_touch_locked))
                if (!rlva.canInteract()) add(stringResource(R.string.social_rlva_flag_interact_locked))
                if (!rlva.canRez()) add(stringResource(R.string.social_rlva_flag_rez_locked))
                if (!rlva.canEdit()) add(stringResource(R.string.social_rlva_flag_edit_locked))
                if (!rlva.canPay()) add(stringResource(R.string.social_rlva_flag_pay_locked))
                if (!rlva.canBuy()) add(stringResource(R.string.social_rlva_flag_buy_locked))
                val worldHoverBlocked = !rlva.canShowHoverTextWorld()
                val hudHoverBlocked = !rlva.canShowHoverTextHud()
                val objectHoverBlocked = restrictions.any {
                    !it.isException && it.behaviour.equals("showhovertext", ignoreCase = true) && it.option.isNotBlank()
                }
                when {
                    worldHoverBlocked && hudHoverBlocked -> add(stringResource(R.string.social_rlva_flag_hovertext_hidden))
                    worldHoverBlocked -> add(stringResource(R.string.social_rlva_flag_world_hovertext_hidden))
                    hudHoverBlocked -> add(stringResource(R.string.social_rlva_flag_hud_hovertext_hidden))
                    objectHoverBlocked -> add(stringResource(R.string.social_rlva_flag_hovertext_hidden))
                }
                if (!rlva.canAcceptTeleportLure()) add(stringResource(R.string.social_rlva_flag_tp_lures_blocked))
                if (!rlva.canSetEnvironment()) add(stringResource(R.string.social_rlva_flag_env_locked))
                if (!rlva.canSetGroup()) add(stringResource(R.string.social_rlva_flag_setgroup_locked))
                rlva.maxTouchDistanceMeters()?.let { dist ->
                    add(stringResource(R.string.social_rlva_guard_touch_max, LocaleFormatters.formatMeters(dist)))
                }
                rlva.minCameraDistanceMeters()?.let { floor ->
                    add(stringResource(R.string.social_rlva_guard_cam_min, LocaleFormatters.formatMeters(floor)))
                }
                rlva.maxCameraDistanceMeters()?.let { cap ->
                    add(stringResource(R.string.social_rlva_guard_cam_max, LocaleFormatters.formatMeters(cap)))
                }
                if (!rlva.canUnlockCamera()) add(stringResource(R.string.social_rlva_flag_camera_locked))
                if (rlva.visionSphereState().active) add(stringResource(R.string.social_rlva_flag_vision_sphere))
            }
            if (activeFlags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {}
                        .testTag("rlva_active_guards_summary"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.PermissionsShield,
                        contentDescription = null,
                        tint = cs.tertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.social_social_and_rlva_active_rlva_3_4_guards, activeFlags.joinToString(" · ")),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.tertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        items(groupedRestrictions, key = { "obj_${it.key}" }) { (objectId, list) ->
            val look = LocalLinkpointLook.current
            val selfAgentId = host.session.selfId
            val objectFallback = stringResource(R.string.social_rlva_object_fallback)
            val objName = list.firstOrNull()?.objectName?.ifBlank { objectFallback } ?: objectFallback
            val ownerId = list.firstOrNull()?.ownerId ?: RlvaEngine.NULL_UUID
            val ownerLabel = when {
                selfAgentId != null && ownerId == selfAgentId -> stringResource(R.string.social_rlva_owner_self)

                ownerId != RlvaEngine.NULL_UUID && trustPolicy.preset == RlvaTrustPreset.FURNITURE_SAFE ->
                    stringResource(R.string.social_rlva_owner_public_furniture)

                ownerId != RlvaEngine.NULL_UUID ->
                    stringResource(R.string.social_rlva_owner_uuid, ownerId.toString().take(8))

                else -> null
            }
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rlva_object_card_$objectId"),
                contentPadding = PaddingValues(
                    horizontal = resolveThemedCardHorizontalPadding(
                        look = look,
                        defaultHorizontal = look.densityTokens.listSpacing,
                    ),
                    vertical = look.densityTokens.listSpacing,
                ),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = objName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ThemedButton(
                            onClick = { host.releaseRlvaObject(objectId) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("rlva_release_object_$objectId"),
                        ) {
                            Text(stringResource(R.string.social_rlva_release_object))
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                    ) {
                        for (r in list) {
                            val rawCode = formatRlvaRestrictionCode(r)
                            val plainDesc = rlvaRestrictionDescription(r.behaviour)
                            ThemedCard(
                                contentPadding = PaddingValues(
                                    horizontal = resolveThemedCardHorizontalPadding(
                                        look = look,
                                        defaultHorizontal = look.densityTokens.itemSpacing,
                                    ),
                                    vertical = look.densityTokens.microSpacing,
                                ),
                                containerColor = contentCs.surfaceContainer,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = plainDesc,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = contentCs.onSurface,
                                    )
                                    Text(
                                        text = "($rawCode)",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                                        color = contentCs.secondary,
                                    )
                                }
                            }
                        }
                    }
                    if (ownerLabel != null) {
                        Text(
                            text = ownerLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (lastBlocked != null) {
        item(key = "last_blocked_preview") {
            val look = LocalLinkpointLook.current
            ThemedCard(
                onClick = onOpenCommandLog,
                contentPadding = PaddingValues(
                    horizontal = resolveThemedCardHorizontalPadding(
                        look = look,
                        defaultHorizontal = look.densityTokens.listSpacing,
                    ),
                    vertical = look.densityTokens.compactSpacing,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rlva_last_blocked_preview"),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(
                                R.string.social_rlva_last_blocked_preview,
                                lastBlocked.rawCommand,
                                lastBlocked.objectName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.social_rlva_view_command_log),
                            style = MaterialTheme.typography.labelMedium,
                            color = frostedCs.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = null,
                        tint = frostedCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

private fun LazyListScope.rlvaTrustPoliciesTabItems(
    trustPolicy: RlvaTrustPolicy,
    onSelectPreset: (RlvaTrustPreset) -> Unit,
    onToggleCategory: (RlvaCommandCategory, Boolean) -> Unit,
) {
    item(key = "presets") {
        val cs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing)) {
            ThemedSectionTitle(stringResource(R.string.social_rlva_presets_title))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                for (preset in RlvaTrustPreset.entries) {
                    ThemedChip(
                        selected = trustPolicy.preset == preset,
                        onClick = { onSelectPreset(preset) },
                        label = { Text(rlvaPresetDisplayName(preset)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rlva_preset_${preset.name.lowercase()}"),
                    )
                }
            }
            Text(
                text = rlvaPresetDescription(trustPolicy.preset),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.social_rlva_categories_title))
        }
    }
    items(RlvaCommandCategory.entries, key = { "cat_${it.name}" }) { category ->
        ThemedSwitchRow(
            title = rlvaCategoryLabel(category),
            summary = rlvaCategorySummary(category),
            checked = trustPolicy.isCategoryAllowed(category),
            onCheckedChange = { allowed -> onToggleCategory(category, allowed) },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("rlva_category_toggle_${category.name.lowercase()}"),
        )
    }
}

private fun LazyListScope.rlvaCommandLogTabItems(
    auditLog: List<RlvaAuditEntry>,
    trustedOwners: Set<UUID>,
    onTrustOwner: (UUID) -> Unit,
    onClearLog: () -> Unit,
) {
    item(key = "log_header") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            ThemedButton(
                onClick = onClearLog,
                enabled = auditLog.isNotEmpty(),
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rlva_clear_log_button"),
            ) {
                Text(stringResource(R.string.social_rlva_log_clear))
            }
        }
    }

    if (auditLog.isEmpty()) {
        item(key = "log_empty") {
            val cs = MaterialTheme.colorScheme
            Text(
                text = stringResource(R.string.social_rlva_log_empty),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rlva_command_log_empty"),
            )
        }
    } else {
        itemsIndexed(
            items = auditLog,
            key = { index, entry -> "log_${index}_${entry.timestampMs}_${entry.objectId}_${entry.rawCommand}" },
        ) { _, entry ->
            val cs = MaterialTheme.colorScheme
            val look = LocalLinkpointLook.current
            val statusLabel = when (entry.outcome) {
                RlvaAuditOutcome.APPLIED -> stringResource(R.string.social_rlva_log_status_applied)
                RlvaAuditOutcome.BLOCKED_BY_POLICY -> stringResource(R.string.social_rlva_log_status_blocked_policy)
                RlvaAuditOutcome.REJECTED_OWNER -> stringResource(R.string.social_rlva_log_status_rejected_owner)
                RlvaAuditOutcome.UNSUPPORTED -> stringResource(R.string.social_rlva_log_status_unsupported)
            }
            val statusColor = when (entry.outcome) {
                RlvaAuditOutcome.APPLIED -> cs.primary
                RlvaAuditOutcome.BLOCKED_BY_POLICY -> cs.secondary
                RlvaAuditOutcome.REJECTED_OWNER -> cs.error
                RlvaAuditOutcome.UNSUPPORTED -> cs.onSurfaceVariant
            }
            val canTrustOwner = entry.outcome == RlvaAuditOutcome.REJECTED_OWNER &&
                entry.ownerId != RlvaEngine.NULL_UUID
            val alreadyTrusted = entry.ownerId in trustedOwners

            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rlva_log_entry_${entry.outcome.name.lowercase()}"),
                contentPadding = PaddingValues(
                    horizontal = resolveThemedCardHorizontalPadding(
                        look = look,
                        defaultHorizontal = look.densityTokens.listSpacing,
                    ),
                    vertical = look.densityTokens.listSpacing,
                ),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = entry.rawCommand,
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = look.monoFontFamily),
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                        )
                    }
                    Text(
                        text = stringResource(
                            R.string.social_rlva_log_entry_meta,
                            entry.objectName,
                            rlvaCategoryLabel(entry.category),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (entry.ownerId != RlvaEngine.NULL_UUID) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.social_rlva_owner_uuid, entry.ownerId.toString()),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (canTrustOwner) {
                                if (alreadyTrusted) {
                                    Text(
                                        text = stringResource(R.string.social_rlva_log_owner_trusted),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentCs.primary,
                                    )
                                } else {
                                    ThemedButton(
                                        onClick = { onTrustOwner(entry.ownerId) },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("rlva_trust_owner_${entry.ownerId}"),
                                    ) {
                                        Text(stringResource(R.string.social_rlva_log_trust_owner))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full-screen locked state shown when an active RLVa restriction (such as `@showinv=n` or
 * `@showworldmap=n`) blocks a viewer screen, always keeping emergency release actions reachable.
 */
@Composable
fun RlvaLockedScreenPlaceholder(
    title: String,
    message: String,
    onEmergencyClear: () -> Unit,
    onDisableRlva: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(LocalLinkpointDensity.current.controlHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        RlvaLockedModalPlaceholder(
            title = title,
            message = message,
            onEmergencyClear = onEmergencyClear,
            onDisableRlva = onDisableRlva,
        )
    }
}

/**
 * Non-blocking consent banner shown when an unapproved in-world scripted object sends a
 * Lovense Standard API `OwnerSay` command. Mirrors [ScriptPermissionSheetContent].
 */
@Composable
fun LovenseConsentBanner(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val status by host.lovenseStatus.collectAsStateWithLifecycle()
    val doNotDisturb by host.session.doNotDisturb.collectAsStateWithLifecycle()
    if (doNotDisturb || !status.enabled || status.panicStopped) return
    val prompt = status.pendingPrompts.firstOrNull() ?: return
    val cs = MaterialTheme.colorScheme

    val scriptedObjectFallback = stringResource(R.string.social_lovense_scripted_object)
    val unknownOwnerFallback = stringResource(R.string.social_lovense_owner_unknown)
    val objectLabel = prompt.objectName.ifBlank { scriptedObjectFallback }
    val ownerLabel = prompt.ownerName.ifBlank { unknownOwnerFallback }

    ThemedToolPanel(
        title = stringResource(R.string.settings_lovense_consent_title),
        subtitle = stringResource(R.string.settings_lovense_consent_subtitle, objectLabel, ownerLabel),
        accentColor = cs.tertiary,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp)
            .testTag("lovense_consent_banner"),
    ) {
        Text(
            text = stringResource(R.string.settings_lovense_consent_requested, prompt.commandSummary, status.intensityCap),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = stringResource(R.string.social_lovense_consent_announcement, objectLabel, ownerLabel, prompt.commandSummary),
            ),
        )
        ThemedFlowActionRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
        ) {
            val denyLovenseCd = stringResource(R.string.social_lovense_deny_control_cd, objectLabel)
            val allowLovenseCd = stringResource(R.string.social_lovense_allow_session_cd, objectLabel)
            val trustLovenseCd = stringResource(R.string.social_lovense_trust_owner_cd, ownerLabel)
            ThemedButton(
                onClick = { host.denyLovensePrompt(prompt.objectId) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = denyLovenseCd
                    }
                    .testTag("lovense_consent_deny"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.settings_lovense_consent_deny))
            }
            ThemedButton(
                onClick = {
                    host.approveLovensePrompt(
                        objectId = prompt.objectId,
                        approveOwnerForSession = false,
                        trustOwnerPermanently = false,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = allowLovenseCd
                    }
                    .testTag("lovense_consent_allow_session"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.settings_lovense_consent_allow_session))
            }
            if (prompt.ownerId != null) {
                ThemedButton(
                    onClick = {
                        host.approveLovensePrompt(
                            objectId = prompt.objectId,
                            approveOwnerForSession = true,
                            trustOwnerPermanently = true,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = trustLovenseCd
                        }
                        .testTag("lovense_consent_trust_owner"),
                ) {
                    Text(stringResource(R.string.settings_lovense_consent_trust_owner))
                }
            }
        }
    }
}

/**
 * Floating control & 1-tap panic stop sheet for the Lovense Standard API local bridge.
 * Mirrors [RlvaAuditSheet].
 */
@Composable
fun LovenseControlSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
) {
    val config by host.lovenseConfig.collectAsStateWithLifecycle()
    val status by host.lovenseStatus.collectAsStateWithLifecycle()
    LovenseControlSheetContent(
        config = config,
        status = status,
        onPanicStop = { host.panicStopLovense() },
        onResume = { host.resumeLovense() },
        onRevokeObject = host::revokeLovenseObject,
        onDisable = {
            host.setLovenseEnabled(false)
            onClose()
        },
        onClose = onClose,
        modifier = modifier,
        embeddedInSheet = embeddedInSheet,
    )
}

@Composable
internal fun LovenseControlSheetContent(
    config: LovenseConfig,
    status: LovenseStatusSnapshot,
    onPanicStop: () -> Unit,
    onResume: () -> Unit,
    onRevokeObject: (UUID) -> Unit,
    onDisable: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme

    val subtitleText = when {
        !config.enabled -> stringResource(R.string.settings_lovense_sheet_subtitle_off)

        status.panicStopped -> stringResource(R.string.settings_lovense_sheet_subtitle_paused)

        status.activeSessions.isNotEmpty() -> pluralStringResource(
            R.plurals.settings_lovense_sheet_subtitle_active,
            status.activeSessions.size,
            status.activeSessions.size,
            status.intensityCap,
        )

        status.toys.isNotEmpty() -> pluralStringResource(
            R.plurals.settings_lovense_sheet_subtitle_toys,
            status.toys.size,
            status.toys.size,
            status.intensityCap,
        )

        else -> stringResource(R.string.settings_lovense_sheet_subtitle_ready, status.intensityCap)
    }

    ThemedToolPanel(
        title = stringResource(R.string.settings_lovense_sheet_title),
        subtitle = subtitleText,
        accentColor = if (status.panicStopped || status.isActiveOutput) cs.error else cs.primary,
        onClose = onClose,
        scrollableBody = embeddedInSheet,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("lovense_control_sheet"),
        footer = if (config.enabled) {
            {
                ThemedChip(
                    label = stringResource(R.string.settings_lovense_disable_action),
                    icon = LinkpointIcons.System.Haptics,
                    onClick = onDisable,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("lovense_disable_button"),
                )
            }
        } else {
            null
        },
    ) {
        if (!config.enabled) {
            Text(
                text = stringResource(R.string.settings_lovense_sheet_disabled_body),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            return@ThemedToolPanel
        }

        // Primary 1-tap safety shutoff always pinned at top of sheet.
        val panicStopCd = stringResource(R.string.social_lovense_panic_stop_cd)
        ThemedChip(
            label = if (status.panicStopped) {
                stringResource(R.string.settings_lovense_panic_stop_engaged)
            } else {
                stringResource(R.string.settings_lovense_panic_stop_action)
            },
            icon = LinkpointIcons.Media.StopCircle,
            active = true,
            accent = cs.error,
            onClick = onPanicStop,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = panicStopCd }
                .testTag("lovense_panic_stop_button"),
        )

        if (status.panicStopped) {
            ThemedChip(
                label = stringResource(R.string.settings_lovense_resume_action),
                icon = LinkpointIcons.Media.Play,
                active = true,
                accent = cs.primary,
                onClick = onResume,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("lovense_resume_button"),
            )
        }

        status.lastErrorReason?.let { err ->
            Text(
                text = stringResource(R.string.settings_lovense_last_status, err.formatLocalized()),
                style = MaterialTheme.typography.labelSmall,
                color = cs.error,
            )
        }

        if (status.toys.isNotEmpty()) {
            ThemedSectionTitle(stringResource(R.string.settings_lovense_paired_toys_header, status.toys.size))
            for (toy in status.toys) {
                val batteryText = if (toy.battery >= 0) "${toy.battery}%" else "—"
                val stateLabel = if (toy.connected) {
                    stringResource(R.string.settings_lovense_status_connected)
                } else {
                    stringResource(R.string.settings_lovense_status_offline)
                }
                Text(
                    text = stringResource(R.string.settings_lovense_paired_toy_item, toy.displayName, stateLabel, batteryText),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                )
            }
        } else {
            Text(
                text = stringResource(R.string.settings_lovense_no_toys_yet),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }

        if (status.activeSessions.isNotEmpty()) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.settings_lovense_active_objects_header, status.activeSessions.size))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                for (active in status.activeSessions) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = active.objectName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = active.lastCommand,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        ThemedButton(
                            onClick = { onRevokeObject(active.objectId) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(R.string.settings_lovense_revoke))
                        }
                    }
                }
            }
        }
    }
}

internal fun formatRlvaRestrictionCode(restriction: RlvaRestriction): String {
    val param = if (restriction.isException) "add" else "n"
    return if (restriction.option.isBlank()) {
        "@${restriction.behaviour}=$param"
    } else {
        "@${restriction.behaviour}:${restriction.option}=$param"
    }
}
