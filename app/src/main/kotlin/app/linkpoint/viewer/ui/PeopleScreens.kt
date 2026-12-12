package app.linkpoint.viewer.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementHelper
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementTracker
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.TransitionPoliteAnnouncer
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import coil3.compose.AsyncImage
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip

internal object RadarAccessibility {
    const val EMPTY_SUMMARY = "Region radar: 0 other avatars nearby"
    const val SAY_RANGE_METERS = 20f
    const val SHOUT_RANGE_METERS = 96f
    const val REGION_SIZE_METERS = 256f

    private val COMPASS_DIRECTIONS = arrayOf(
        "North",
        "North-East",
        "East",
        "South-East",
        "South",
        "South-West",
        "West",
        "North-West",
    )

    /**
     * Maps Second Life horizontal offset ([dx] East, [dy] North) to an 8-point compass bearing.
     * 0° = North (+Y), 90° = East (+X), 180° = South (-Y), 270° = West (-X).
     */
    fun compassBearing(dx: Double, dy: Double): String {
        val deg = Math.toDegrees(atan2(dx, dy))
        val normalized = ((deg % 360.0) + 360.0) % 360.0
        val sector = floor((normalized + 22.5) / 45.0).toInt() % 8
        return COMPASS_DIRECTIONS[sector]
    }

    /** Convert local region coordinates ([regionX], [regionY] in 0..256) to radar canvas pixel offset. */
    fun regionCoordsToCanvasOffset(
        regionX: Float,
        regionY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
    ): Offset {
        val u = (regionX / REGION_SIZE_METERS).coerceIn(0f, 1f)
        val v = 1f - (regionY / REGION_SIZE_METERS).coerceIn(0f, 1f)
        return Offset(u * canvasWidth, v * canvasHeight)
    }

    /** Convert a tap on the radar canvas ([tapX], [tapY]) to clamped region coordinates (0..256). */
    fun canvasOffsetToRegionCoords(
        tapX: Float,
        tapY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
    ): Pair<Float, Float> {
        val w = canvasWidth.coerceAtLeast(1f)
        val h = canvasHeight.coerceAtLeast(1f)
        val rx = (tapX / w * REGION_SIZE_METERS).coerceIn(0f, REGION_SIZE_METERS)
        val ry = ((1f - tapY / h) * REGION_SIZE_METERS).coerceIn(0f, REGION_SIZE_METERS)
        return rx to ry
    }

    /** Find the nearest avatar dot within [hitRadiusPx] of a canvas tap, or null if none was hit. */
    fun hitTestAvatarOnCanvas(
        tapX: Float,
        tapY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        nearby: List<NearbyAvatar>,
        hitRadiusPx: Float,
    ): NearbyAvatar? {
        var best: NearbyAvatar? = null
        var bestDist = hitRadiusPx
        for (a in nearby) {
            val pos = regionCoordsToCanvasOffset(a.x.toFloat(), a.y.toFloat(), canvasWidth, canvasHeight)
            val dist = hypot((pos.x - tapX).toDouble(), (pos.y - tapY).toDouble()).toFloat()
            if (dist <= bestDist) {
                bestDist = dist
                best = a
            }
        }
        return best
    }

    fun summarizeRadar(nearby: List<NearbyAvatar>, selfPosition: FloatArray?): String {
        if (nearby.isEmpty()) return EMPTY_SUMMARY

        val countLabel = if (nearby.size == 1) {
            "1 avatar nearby"
        } else {
            "${nearby.size} avatars nearby"
        }

        val self = selfPosition?.takeIf {
            it.size >= 2 && it[0].isFinite() && it[1].isFinite()
        }

        fun effectiveDistance(avatar: NearbyAvatar): Double? {
            avatar.distance?.takeIf { it.isFinite() && it >= 0.0 }?.let { return it }
            if (self == null) return null
            val dx = (avatar.x - self[0]).toDouble()
            val dy = (avatar.y - self[1]).toDouble()
            return if (self.size >= 3 && self[2].isFinite()) {
                val dz = (avatar.z - self[2]).toDouble()
                hypot(hypot(dx, dy), dz)
            } else {
                hypot(dx, dy)
            }
        }

        val nearest = nearby.minByOrNull { effectiveDistance(it) ?: Double.MAX_VALUE }
            ?: return "Region radar: $countLabel"

        val nearestDistance = effectiveDistance(nearest)
        if (self == null) {
            if (nearestDistance == null) return "Region radar: $countLabel"
            val meters = nearestDistance.roundToInt()
            val unit = if (meters == 1) "meter" else "meters"
            return "Region radar: $countLabel, nearest $meters $unit"
        }

        val dx = (nearest.x - self[0]).toDouble()
        val dy = (nearest.y - self[1]).toDouble()
        val meters = (nearestDistance ?: hypot(dx, dy)).roundToInt()
        val unit = if (meters == 1) "meter" else "meters"
        return if (dx == 0.0 && dy == 0.0) {
            "Region radar: $countLabel, nearest $meters $unit at current position"
        } else {
            val bearing = compassBearing(dx, dy)
            "Region radar: $countLabel, nearest $meters $unit $bearing"
        }
    }

    fun findNearestAvatar(nearby: List<NearbyAvatar>, selfPosition: FloatArray?): NearbyAvatar? {
        if (nearby.isEmpty()) return null
        val self = selfPosition?.takeIf {
            it.size >= 2 && it[0].isFinite() && it[1].isFinite()
        }
        return nearby.minByOrNull { avatar ->
            avatar.distance?.takeIf { it.isFinite() && it >= 0.0 }
                ?: if (self != null) {
                    hypot((avatar.x - self[0]).toDouble(), (avatar.y - self[1]).toDouble())
                } else {
                    Double.MAX_VALUE
                }
        }
    }

    fun buildRadarCanvasSemantics(
        summary: String,
        nearestAvatar: NearbyAvatar? = null,
        tapToTeleportMode: Boolean = false,
        hideNames: Boolean = false,
        onSelectNearest: ((NearbyAvatar) -> Unit)? = null,
        onActivateCenter: (() -> Unit)? = null,
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = summary
        val actions = buildList {
            if (nearestAvatar != null && onSelectNearest != null) {
                val targetName = if (hideNames) {
                    "nearest resident"
                } else {
                    nearestAvatar.name?.takeIf { it.isNotBlank() } ?: "nearest resident"
                }
                add(
                    CustomAccessibilityAction("Select $targetName") {
                        onSelectNearest(nearestAvatar)
                        true
                    },
                )
            }
            if (onActivateCenter != null) {
                val centerLabel = if (tapToTeleportMode) {
                    "Teleport to region center"
                } else {
                    "Walk to region center"
                }
                add(
                    CustomAccessibilityAction(centerLabel) {
                        onActivateCenter()
                        true
                    },
                )
            }
        }
        if (actions.isNotEmpty()) {
            stateDescription = if (tapToTeleportMode) "Tap mode: Teleport" else "Tap mode: Walk To"
            customActions = actions
        } else {
            role = Role.Image
        }
    }

    fun handleRadarKeyEvent(
        key: Key,
        type: KeyEventType,
        onActivate: () -> Unit,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        return when (key) {
            Key.Enter, Key.Spacebar, Key.DirectionCenter -> {
                onActivate()
                true
            }
            else -> false
        }
    }
}

@Composable
fun AutoPilotStatusBanner(
    autoPilot: AutoPilotState,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tracker = remember { AutoPilotAnnouncementTracker() }
    var liveAnnouncement by remember { mutableStateOf("") }
    val snapshot = AutoPilotAnnouncementHelper.snapshotForAutoPilot(autoPilot)
    LaunchedEffect(snapshot.key) {
        tracker.onTransition(snapshot)?.let { liveAnnouncement = it }
    }
    TransitionPoliteAnnouncer(
        announcement = liveAnnouncement,
        modifier = Modifier.testTag("autopilot_live_status"),
    )
    if (autoPilot is AutoPilotState.Idle) return
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("autopilot_status_banner"),
        color = cs.secondaryContainer,
        contentColor = cs.onSecondaryContainer,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null, modifier = Modifier.size(18.dp))
                val label = when (autoPilot) {
                    is AutoPilotState.Following ->
                        "Following ${autoPilot.targetName} · ${"%.1f".format(autoPilot.distanceMeters)} m"
                    is AutoPilotState.WalkingTo ->
                        "Walking to ${autoPilot.label} · ${"%.1f".format(autoPilot.distanceMeters)} m"
                    AutoPilotState.Idle -> ""
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onStop,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("autopilot_stop_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.social_people_stop))
            }
        }
    }
}

/** Four unified social sections hosted inside [PeopleHubScreen]. */
enum class PeopleHubTab(val label: String) {
    FRIENDS("Friends"),
    NEARBY("Nearby"),
    GROUPS("Groups"),
    CONTACTS("Contacts"),
}

/**
 * Unified People hub uniting Friends, Nearby (Radar), Groups, and Contacts under one navigation
 * destination (phone `Tab.PEOPLE` and wide-screen `SplitCockpitPane.PEOPLE`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleHubScreen(host: ViewerHost) {
    val friends by host.session.friends.collectAsState()
    val nearby by host.session.nearby.collectAsState()
    val groups by host.session.groups.collectAsState()
    val unreadNotices by host.session.unreadNoticeCount.collectAsState()
    val autoPilot by host.session.autoPilot.collectAsState()
    val requestedSubTab by host.peopleHubTab.collectAsState()
    var selectedTab by rememberSaveable { mutableStateOf(PeopleHubTab.FRIENDS) }

    LaunchedEffect(requestedSubTab) {
        requestedSubTab?.let { target ->
            selectedTab = target
            host.peopleHubTab.value = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("people_hub_screen"),
    ) {
        if (selectedTab != PeopleHubTab.NEARBY) {
            AutoPilotStatusBanner(
                autoPilot = autoPilot,
                onStop = { host.session.stopAutoPilot("Auto-Pilot stopped") },
            )
        }
        SecondaryScrollableTabRow(
            selectedTabIndex = selectedTab.ordinal,
            edgePadding = 8.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            for (hubTab in PeopleHubTab.entries) {
                val countSuffix = when (hubTab) {
                    PeopleHubTab.FRIENDS -> if (friends.isNotEmpty()) " (${friends.size})" else ""
                    PeopleHubTab.NEARBY -> if (nearby.isNotEmpty()) " (${nearby.size})" else ""
                    PeopleHubTab.GROUPS -> if (groups.isNotEmpty()) " (${groups.size})" else ""
                    PeopleHubTab.CONTACTS -> ""
                }
                Tab(
                    selected = selectedTab == hubTab,
                    onClick = { selectedTab = hubTab },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "${hubTab.label}$countSuffix",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (hubTab == PeopleHubTab.GROUPS) {
                                LinkpointBadge(count = unreadNotices, tag = "people_tab_groups_badge")
                            }
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("people_hub_tab_${hubTab.name.lowercase()}"),
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (selectedTab) {
                PeopleHubTab.FRIENDS -> FriendsScreen(host)
                PeopleHubTab.NEARBY -> RadarScreen(host)
                PeopleHubTab.GROUPS -> GroupsScreen(host)
                PeopleHubTab.CONTACTS -> ContactsScreen(host)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(host: ViewerHost) {
    val friends by host.session.friends.collectAsState()
    val contacts by host.contacts.collectAsState()
    val mutedIds by host.session.mutedIds.collectAsState()
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val peopleEntries = remember { host.subViews.entriesFor(ScreenSubViewRegistry.SCREEN_PEOPLE) }
    val activePeopleSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_PEOPLE] ?: "all"
    var profileOf by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var confirmRemoveFriend by remember { mutableStateOf<Friend?>(null) }
    var moreActionsFriend by remember { mutableStateOf<Friend?>(null) }
    profileOf?.let { (id, name) -> ProfileDialog(host, id, name) { profileOf = null } }
    confirmRemoveFriend?.let { friend ->
        AlertDialog(
            onDismissRequest = { confirmRemoveFriend = null },
            title = { Text(stringResource(R.string.social_people_remove_friend)) },
            text = {
                Text(stringResource(R.string.social_people_remove_from_your_friends_list, friend.name ?: "this resident"))
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        host.session.removeFriend(friend.id)
                        confirmRemoveFriend = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friend_remove_confirm_button"),
                ) {
                    Text(stringResource(R.string.social_people_remove))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { confirmRemoveFriend = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.social_info_cancel))
                }
            },
        )
    }
    moreActionsFriend?.let { friend ->
        val saved = contacts.any { it.id == friend.id.toString() }
        val blocked = friend.id in mutedIds
        val canInteractWithPeer = friend.id != host.session.selfId
        val displayName = friend.name ?: "—"
        ModalBottomSheet(
            onDismissRequest = { moreActionsFriend = null },
            modifier = Modifier.testTag("friend_more_actions_sheet"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Surface(
                    onClick = {
                        host.session.requestTeleport(friend.id)
                        moreActionsFriend = null
                    },
                    enabled = canInteractWithPeer,
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friend_request_tp_${friend.id}"),
                ) {
                    SafeListItem(
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null) },
                        headlineContent = { Text(stringResource(R.string.social_people_request_teleport)) },
                    )
                }
                Surface(
                    onClick = {
                        host.openPaymentModal(PaymentTarget.Resident(friend.id, displayName))
                        moreActionsFriend = null
                    },
                    enabled = canInteractWithPeer,
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friend_pay_${friend.id}"),
                ) {
                    SafeListItem(
                        leadingContent = { Icon(Icons.Filled.AttachMoney, contentDescription = null) },
                        headlineContent = { Text(stringResource(R.string.social_people_pay_linden)) },
                    )
                }
                Surface(
                    onClick = {
                        profileOf = friend.id to (friend.name ?: "")
                        moreActionsFriend = null
                    },
                    enabled = friend.name != null,
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friend_profile_${friend.id}"),
                ) {
                    SafeListItem(
                        leadingContent = { Icon(Icons.Filled.Info, contentDescription = null) },
                        headlineContent = { Text(stringResource(R.string.social_people_profile)) },
                    )
                }
                Surface(
                    onClick = {
                        val now = System.currentTimeMillis()
                        friend.name?.let { name ->
                            host.saveContact(Contact(friend.id.toString(), name, savedAt = now, updatedAt = now))
                        }
                        moreActionsFriend = null
                    },
                    enabled = !saved && friend.name != null,
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friend_save_contact_${friend.id}"),
                ) {
                    SafeListItem(
                        leadingContent = { Icon(Icons.Filled.PersonAdd, contentDescription = null) },
                        headlineContent = { Text(if (saved) "Saved to contacts" else "Save to contacts") },
                    )
                }
                Surface(
                    onClick = {
                        moreActionsFriend = null
                        confirmRemoveFriend = friend
                    },
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friend_remove_${friend.id}"),
                ) {
                    SafeListItem(
                        leadingContent = {
                            Icon(
                                Icons.Filled.PersonRemove,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        headlineContent = {
                            Text(stringResource(R.string.social_people_remove_friend), color = MaterialTheme.colorScheme.error)
                        },
                    )
                }
                Surface(
                    onClick = {
                        val label = friend.name.orEmpty()
                        if (blocked) host.session.unmuteEntity(friend.id, label)
                        else host.session.muteEntity(friend.id, label, isObject = false)
                        moreActionsFriend = null
                    },
                    color = Color.Transparent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friend_block_${friend.id}"),
                ) {
                    SafeListItem(
                        leadingContent = {
                            Icon(
                                Icons.Filled.Block,
                                contentDescription = null,
                                tint = if (blocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                        },
                        headlineContent = { Text(if (blocked) "Unblock" else "Block") },
                    )
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = host.session.selfName?.takeIf { it.isNotBlank() } ?: "Friends",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            ThemedButton(
                onClick = host::openOwnProfile,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("people_my_profile_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(Icons.Filled.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.social_people_my_profile))
            }
        }
        ThemedSegmentedSubViewBar(
            entries = peopleEntries,
            selectedId = activePeopleSubView,
            onSelect = { host.subViews.select(ScreenSubViewRegistry.SCREEN_PEOPLE, it) },
            testTagProvider = { entry -> "people_tab_${entry.id}" },
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val filteredFriends = remember(friends, activePeopleSubView) {
            when (activePeopleSubView) {
                "online" -> friends.filter { it.online == true }
                "offline" -> friends.filter { it.online != true }
                else -> friends
            }
        }
        if (filteredFriends.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Empty(
                    when (activePeopleSubView) {
                        "online" -> "No friends online right now."
                        "offline" -> "No offline friends."
                        else -> "The grid sent no friends list."
                    },
                )
            }
        } else {
            val sorted = filteredFriends.sortedWith(compareByDescending<Friend> { it.online == true }.thenBy { it.name ?: "~" })
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                items(sorted, key = { it.id }) { f ->
                    val saved = contacts.any { it.id == f.id.toString() }
                    val blocked = f.id in mutedIds
                    val statusLabel = buildString {
                        append(
                            when (f.online) {
                                true -> "Online"
                                false -> "Offline"
                                null -> "Status unknown"
                            },
                        )
                        if (saved) append(" · Saved in Contacts")
                        if (blocked) append(" · Blocked")
                    }
                    Column(Modifier.fillMaxWidth()) {
                        SafeListItem(
                            headlineContent = {
                                Text(
                                    text = f.name ?: "—",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                Text(
                                    text = statusLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingContent = {
                                Box(Modifier.size(40.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Person,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                    Box(
                                        Modifier
                                            .align(Alignment.BottomEnd)
                                            .size(11.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (f.online == true) LocalLinkpoint.current.ok
                                                else MaterialTheme.colorScheme.outlineVariant,
                                            ),
                                    )
                                }
                            },
                            trailingContent = {
                                IconButton(
                                    onClick = { moreActionsFriend = f },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("friend_more_${f.id}"),
                                ) {
                                    Icon(
                                        Icons.Filled.MoreVert,
                                        contentDescription = "More actions for ${f.name ?: "resident"}",
                                    )
                                }
                            },
                            bottomContent = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 52.dp, end = 12.dp, top = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ThemedButton(
                                        enabled = f.name != null,
                                        onClick = { host.imTarget.value = f.id to (f.name ?: "") },
                                        variant = ThemedButtonVariant.TONAL,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("friend_im_${f.id}"),
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("IM")
                                    }
                                    ThemedButton(
                                        enabled = f.id != host.session.selfId,
                                        onClick = { host.session.offerTeleport(f.id) },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("friend_offer_tp_${f.id}"),
                                    ) {
                                        Icon(Icons.Filled.Place, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.social_profile_extras_offer_tp))
                                    }
                                }
                            },
                            modifier = Modifier.clickable(
                                enabled = f.name != null,
                                role = Role.Button,
                            ) { host.imTarget.value = f.id to (f.name ?: "") },
                        )
                        // Lumiya-style Friend Rights toggles (Online visibility, Map location, Modify objects).
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 52.dp, end = 12.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.social_people_permissions),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val onlineGranted = (f.rightsGiven and FriendRights.ONLINE) != 0
                            val mapGranted = (f.rightsGiven and FriendRights.MAP) != 0
                            val modifyGranted = (f.rightsGiven and FriendRights.MODIFY) != 0
                            ThemedChip(
                                selected = onlineGranted,
                                onClick = {
                                    host.session.grantFriendRights(f.id, f.rightsGiven xor FriendRights.ONLINE)
                                },
                                label = { Text(stringResource(R.string.social_people_see_online)) },
                                modifier = Modifier.testTag("friend_right_online_${f.id}"),
                            )
                            ThemedChip(
                                selected = mapGranted,
                                onClick = {
                                    host.session.grantFriendRights(f.id, f.rightsGiven xor FriendRights.MAP)
                                },
                                label = { Text(stringResource(R.string.social_people_map_location)) },
                                modifier = Modifier.testTag("friend_right_map_${f.id}"),
                            )
                            ThemedChip(
                                selected = modifyGranted,
                                onClick = {
                                    host.session.grantFriendRights(f.id, f.rightsGiven xor FriendRights.MODIFY)
                                },
                                label = { Text(stringResource(R.string.social_people_modify_objects)) },
                                modifier = Modifier.testTag("friend_right_modify_${f.id}"),
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
fun RadarScreen(host: ViewerHost) {
    val rawNearby by host.session.nearby.collectAsState()
    val region by host.session.region.collectAsState()
    val friends by host.session.friends.collectAsState()
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val radarEntries = remember { host.subViews.entriesFor(ScreenSubViewRegistry.SCREEN_RADAR) }
    val activeRadarSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_RADAR] ?: "nearby"
    val nearby = remember(rawNearby, friends, activeRadarSubView) {
        if (activeRadarSubView == "friends") {
            val friendIds = friends.mapTo(HashSet()) { it.id }
            rawNearby.filter { it.id in friendIds }
        } else {
            rawNearby
        }
    }
    val mutedIds by host.session.mutedIds.collectAsState()
    val autoPilot by host.session.autoPilot.collectAsState()
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val navChrome = layout.navChrome
    val crtEnabled = LocalCrtEffectsEnabled.current
    val primary = cs.primary
    val secondary = cs.secondary
    val tertiary = cs.tertiary
    val primaryContainer = cs.primaryContainer
    val outline = cs.outlineVariant
    val reticleStroke = lp.trackOutline
    val okColor = lp.ok
    val specularHighlight = lp.specularHighlight
    val selfFill = cs.onBackground
    val selfHalo = cs.background
    val mapServerUrl by host.session.mapServerUrl.collectAsState()
    val terrainVersion by host.session.terrainVersion.collectAsState()

    var selectedAvatarId by remember { mutableStateOf<UUID?>(null) }
    var showMapBackdrop by rememberSaveable { mutableStateOf(true) }
    var tapToTeleportMode by rememberSaveable { mutableStateOf(true) }
    var profileOf by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var confirmRemoveFriendId by remember { mutableStateOf<Pair<UUID, String>?>(null) }

    profileOf?.let { (id, name) -> ProfileDialog(host, id, name) { profileOf = null } }
    confirmRemoveFriendId?.let { (fid, fname) ->
        AlertDialog(
            onDismissRequest = { confirmRemoveFriendId = null },
            title = { Text(stringResource(R.string.social_people_remove_friend)) },
            text = { Text(stringResource(R.string.social_people_remove_from_your_friends_list, fname)) },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        host.session.removeFriend(fid)
                        confirmRemoveFriendId = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = cs.error),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) { Text(stringResource(R.string.social_people_remove)) }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { confirmRemoveFriendId = null },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    variant = ThemedButtonVariant.TEXT,
                ) { Text(stringResource(R.string.social_info_cancel)) }
            },
        )
    }

    val selectedAvatar = remember(nearby, selectedAvatarId) {
        nearby.firstOrNull { it.id == selectedAvatarId } ?: nearby.firstOrNull()
    }

    val radarPlot: @Composable (Modifier) -> Unit = { mod ->
        val agentPosState = host.session.agentPosition.collectAsState()
        val radarSummary by remember(nearby) {
            derivedStateOf {
                RadarAccessibility.summarizeRadar(
                    nearby,
                    agentPosState.value?.let { floatArrayOf(it.x, it.y, it.z) },
                )
            }
        }
        Column(mod.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    selected = showMapBackdrop,
                    onClick = { showMapBackdrop = !showMapBackdrop },
                    label = { Text(stringResource(R.string.social_people_map_backdrop)) },
                    modifier = Modifier.testTag("radar_toggle_map_backdrop"),
                )
                ThemedChip(
                    selected = tapToTeleportMode,
                    onClick = { tapToTeleportMode = !tapToTeleportMode },
                    label = { Text(if (tapToTeleportMode) "Tap Radar: Teleport" else "Tap Radar: Walk To") },
                    modifier = Modifier.testTag("radar_toggle_tap_mode"),
                )
            }
            val look = LocalLinkpointLook.current
            val radarShape = look.cardShape
            val radarSurfaceColor = look.tileSurface
            val radarBorder = look.cardBorder ?: BorderStroke(1.dp, outline)
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("radar_scope_frame"),
                shape = radarShape,
                color = radarSurfaceColor,
                border = radarBorder,
            ) {
                Box(Modifier.fillMaxSize().padding(6.dp)) {
                    val r = region
                    if (showMapBackdrop && r != null && r.handle != 0L) {
                        val backdropUrl = remember(r.gridX, r.gridY, mapServerUrl) {
                            MapTiles.tileUrl(r.gridX, r.gridY, mapServerUrl)
                        }
                        if (backdropUrl != null) {
                            AsyncImage(
                                model = backdropUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            val localTerrainBitmap = remember(r.handle, terrainVersion, r.waterHeight) {
                                if (host.session.heightmap.patchCount > 0) {
                                    val size = 128
                                    val pixels = MapTiles.renderTerrainTileArgb(
                                        heights = host.session.heightmap.heights,
                                        waterHeight = r.waterHeight ?: 20f,
                                        size = size,
                                    )
                                    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
                                } else {
                                    null
                                }
                            }
                            if (localTerrainBitmap != null) {
                                Image(
                                    bitmap = localTerrainBitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(Modifier.fillMaxSize().background(Color(MapTiles.WATER_COLOR)))
                            }
                        }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(lp.overlayScrim.copy(alpha = if (navChrome == NavChrome.PIP_BOY) 0.54f else 0.42f)),
                        )
                    }
                    val selfPosArray = agentPosState.value?.let { floatArrayOf(it.x, it.y, it.z) }
                    val nearestAvatar = remember(nearby, selfPosArray) {
                        RadarAccessibility.findNearestAvatar(nearby, selfPosArray)
                    }
                    val activateRegionCenter: () -> Unit = {
                        val safeZ = host.session.agentPosition.value?.z ?: 30f
                        if (tapToTeleportMode) {
                            host.session.teleportLocal(128f, 128f, safeZ)
                        } else {
                            host.session.startAutoPilotTo(128f, 128f, safeZ)
                        }
                    }
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .testTag("radar_canvas")
                            .focusable()
                            .onKeyEvent { event ->
                                RadarAccessibility.handleRadarKeyEvent(
                                    key = event.key,
                                    type = event.type,
                                    onActivate = {
                                        if (nearestAvatar != null) {
                                            selectedAvatarId = nearestAvatar.id
                                        } else {
                                            activateRegionCenter()
                                        }
                                    },
                                )
                            }
                            .pointerInput(nearby, tapToTeleportMode) {
                                detectTapGestures { offset ->
                                    val w = size.width.toFloat()
                                    val h = size.height.toFloat()
                                    val hit = RadarAccessibility.hitTestAvatarOnCanvas(
                                        tapX = offset.x,
                                        tapY = offset.y,
                                        canvasWidth = w,
                                        canvasHeight = h,
                                        nearby = nearby,
                                        hitRadiusPx = 24.dp.toPx(),
                                    )
                                    if (hit != null) {
                                        selectedAvatarId = hit.id
                                    } else {
                                        val (rx, ry) = RadarAccessibility.canvasOffsetToRegionCoords(
                                            tapX = offset.x,
                                            tapY = offset.y,
                                            canvasWidth = w,
                                            canvasHeight = h,
                                        )
                                        val safeZ = host.session.agentPosition.value?.z ?: 30f
                                        if (tapToTeleportMode) {
                                            host.session.teleportLocal(rx, ry, safeZ)
                                        } else {
                                            host.session.startAutoPilotTo(rx, ry, safeZ)
                                        }
                                    }
                                }
                            }
                            .semantics(
                                properties = RadarAccessibility.buildRadarCanvasSemantics(
                                    summary = radarSummary,
                                    nearestAvatar = nearestAvatar,
                                    tapToTeleportMode = tapToTeleportMode,
                                    hideNames = hideNames,
                                    onSelectNearest = { avatar -> selectedAvatarId = avatar.id },
                                    onActivateCenter = activateRegionCenter,
                                ),
                            ),
                    ) {
                        val scopeCenter = Offset(size.width / 2f, size.height / 2f)
                        val scopeRadius = min(size.width, size.height) * 0.46f
                        val frameColor = when (navChrome) {
                            NavChrome.PIP_BOY -> reticleStroke
                            NavChrome.STARGATE_COMMAND -> reticleStroke
                            NavChrome.LIQUID_GLASS -> outline
                            NavChrome.M3_EXPRESSIVE -> reticleStroke
                            else -> outline
                        }
                        drawRect(frameColor, style = Stroke(if (navChrome == NavChrome.M3_EXPRESSIVE) 2.5f else 2f))

                        // 128m quadrant crosshairs with >= 3.0:1 clamped trackOutline
                        val crosshairColor = when (navChrome) {
                            NavChrome.PIP_BOY -> reticleStroke
                            NavChrome.STARGATE_COMMAND -> reticleStroke
                            NavChrome.LIQUID_GLASS -> outline
                            else -> reticleStroke
                        }
                        drawLine(
                            color = crosshairColor,
                            start = Offset(size.width / 2f, 0f),
                            end = Offset(size.width / 2f, size.height),
                            strokeWidth = 1f,
                        )
                        drawLine(
                            color = crosshairColor,
                            start = Offset(0f, size.height / 2f),
                            end = Offset(size.width, size.height / 2f),
                            strokeWidth = 1f,
                        )

                        // Design-pack scope reticles & tactical framing
                        when (navChrome) {
                            NavChrome.PIP_BOY -> {
                                // CRT phosphor perimeter ring & tick marks along cardinal axes
                                drawCircle(
                                    color = reticleStroke,
                                    radius = scopeRadius,
                                    center = scopeCenter,
                                    style = Stroke(width = 1.4f),
                                )
                                for (i in 0 until 16) {
                                    val angleRad = (i * 22.5) * PI / 180.0
                                    val tickLen = if (i % 4 == 0) 9f else 4.5f
                                    val innerR = scopeRadius - tickLen
                                    val cosA = cos(angleRad).toFloat()
                                    val sinA = sin(angleRad).toFloat()
                                    drawLine(
                                        color = if (i % 4 == 0) primary else reticleStroke,
                                        start = Offset(scopeCenter.x + cosA * innerR, scopeCenter.y + sinA * innerR),
                                        end = Offset(scopeCenter.x + cosA * scopeRadius, scopeCenter.y + sinA * scopeRadius),
                                        strokeWidth = if (i % 4 == 0) 2f else 1.2f,
                                    )
                                }
                                for (step in 1..7) {
                                    if (step == 4) continue
                                    val tx = size.width * (step / 8f)
                                    val ty = size.height * (step / 8f)
                                    drawLine(
                                        color = reticleStroke,
                                        start = Offset(tx, scopeCenter.y - 4f),
                                        end = Offset(tx, scopeCenter.y + 4f),
                                        strokeWidth = 1.2f,
                                    )
                                    drawLine(
                                        color = reticleStroke,
                                        start = Offset(scopeCenter.x - 4f, ty),
                                        end = Offset(scopeCenter.x + 4f, ty),
                                        strokeWidth = 1.2f,
                                    )
                                }
                            }
                            NavChrome.STARGATE_COMMAND -> {
                                // 7-chevron Stargate dial perimeter ring + angular corner brackets
                                drawCircle(
                                    color = reticleStroke,
                                    radius = scopeRadius,
                                    center = scopeCenter,
                                    style = Stroke(width = 1.75f),
                                )
                                for (i in 0 until 7) {
                                    val angleRad = (-90.0 + i * (360.0 / 7.0)) * PI / 180.0
                                    val cosA = cos(angleRad).toFloat()
                                    val sinA = sin(angleRad).toFloat()
                                    val outer = scopeRadius + 4f
                                    val inner = scopeRadius - 8f
                                    drawLine(
                                        color = if (i == 0) primary else secondary,
                                        start = Offset(scopeCenter.x + cosA * inner, scopeCenter.y + sinA * inner),
                                        end = Offset(scopeCenter.x + cosA * outer, scopeCenter.y + sinA * outer),
                                        strokeWidth = if (i == 0) 3.2f else 2.2f,
                                    )
                                }
                                val b = 14f
                                val corners = listOf(
                                    Offset(0f, 0f) to Pair(Offset(b, 0f), Offset(0f, b)),
                                    Offset(size.width, 0f) to Pair(Offset(size.width - b, 0f), Offset(size.width, b)),
                                    Offset(0f, size.height) to Pair(Offset(b, size.height), Offset(0f, size.height - b)),
                                    Offset(size.width, size.height) to Pair(Offset(size.width - b, size.height), Offset(size.width, size.height - b)),
                                )
                                corners.forEach { (corner, legs) ->
                                    drawLine(primary, corner, legs.first, strokeWidth = 2.5f)
                                    drawLine(primary, corner, legs.second, strokeWidth = 2.5f)
                                }
                            }
                            NavChrome.LIQUID_GLASS -> {
                                // Clamped outer halo ring
                                drawCircle(
                                    color = lp.reticleHalo,
                                    radius = scopeRadius,
                                    center = scopeCenter,
                                    style = Stroke(width = 3.5f),
                                )
                                drawCircle(
                                    color = outline,
                                    radius = scopeRadius,
                                    center = scopeCenter,
                                    style = Stroke(width = 1.5f),
                                )
                            }
                            NavChrome.M3_EXPRESSIVE -> {
                                // Crisp elevated tonal ring
                                drawCircle(
                                    color = primaryContainer.copy(alpha = 0.14f),
                                    radius = scopeRadius,
                                    center = scopeCenter,
                                )
                                drawCircle(
                                    color = primary.copy(alpha = 0.34f),
                                    radius = scopeRadius,
                                    center = scopeCenter,
                                    style = Stroke(width = 2f),
                                )
                            }
                            NavChrome.WINAMP_CLASSIC -> {
                                // Sunken LED oscilloscope grid lines + crisp phosphor perimeter
                                val step = 8
                                for (i in 1 until step) {
                                    val x = size.width * (i / step.toFloat())
                                    val y = size.height * (i / step.toFloat())
                                    drawLine(primary.copy(alpha = 0.14f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                                    drawLine(primary.copy(alpha = 0.14f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                                }
                                drawCircle(primary.copy(alpha = 0.55f), radius = scopeRadius, center = scopeCenter, style = Stroke(width = 1.5f))
                            }
                            NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA -> {
                                // Glossy optical concentric glass rings
                                drawCircle(primary.copy(alpha = 0.20f), radius = scopeRadius, center = scopeCenter, style = Stroke(width = 3.5f))
                                drawCircle(specularHighlight.copy(alpha = 0.35f), radius = scopeRadius * 0.66f, center = scopeCenter, style = Stroke(width = 1.2f))
                            }
                            NavChrome.PSP_XMB -> {
                                // Luminous minimal orbital rings
                                drawCircle(primary.copy(alpha = 0.42f), radius = scopeRadius, center = scopeCenter, style = Stroke(width = 1.25f))
                                drawCircle(primary.copy(alpha = 0.22f), radius = scopeRadius * 0.5f, center = scopeCenter, style = Stroke(width = 1f))
                            }
                            else -> Unit
                        }

                        val me = agentPosState.value
                        me?.let { selfPos ->
                            val center = RadarAccessibility.regionCoordsToCanvasOffset(
                                selfPos.x,
                                selfPos.y,
                                size.width,
                                size.height,
                            )
                            val sayRadius = (RadarAccessibility.SAY_RANGE_METERS / RadarAccessibility.REGION_SIZE_METERS) * size.width
                            val shoutRadius = (RadarAccessibility.SHOUT_RANGE_METERS / RadarAccessibility.REGION_SIZE_METERS) * size.width

                            // 96m Shout ring & 20m Say ring (Lumiya radar parity)
                            drawCircle(
                                color = tertiary.copy(alpha = if (navChrome == NavChrome.PIP_BOY) 0.52f else 0.42f),
                                radius = shoutRadius,
                                center = center,
                                style = Stroke(
                                    width = if (navChrome == NavChrome.M3_EXPRESSIVE) 2f else 1.5f,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                                ),
                            )
                            if (navChrome == NavChrome.LIQUID_GLASS) {
                                drawCircle(
                                    color = primary.copy(alpha = 0.16f),
                                    radius = sayRadius,
                                    center = center,
                                    style = Stroke(width = 6f),
                                )
                            } else if (navChrome == NavChrome.M3_EXPRESSIVE) {
                                drawCircle(
                                    color = primaryContainer.copy(alpha = 0.18f),
                                    radius = sayRadius,
                                    center = center,
                                )
                            }
                            drawCircle(
                                color = primary.copy(alpha = if (navChrome == NavChrome.PIP_BOY) 0.85f else 0.65f),
                                radius = sayRadius,
                                center = center,
                                style = Stroke(width = if (navChrome == NavChrome.M3_EXPRESSIVE) 2.4f else 1.75f),
                            )

                            // Directional heading cone (50° FOV wedge oriented by bodyYawRadians)
                            val coneRadius = (sayRadius * 1.45f).coerceAtLeast(24f)
                            val yawDeg = -Math.toDegrees(host.session.bodyYawRadians.toDouble()).toFloat()
                            val coneAlpha = when (navChrome) {
                                NavChrome.PIP_BOY -> if (crtEnabled) 0.34f else 0.26f
                                NavChrome.STARGATE_COMMAND -> 0.30f
                                NavChrome.LIQUID_GLASS -> 0.22f
                                NavChrome.M3_EXPRESSIVE -> 0.32f
                                else -> 0.26f
                            }
                            drawArc(
                                color = primary.copy(alpha = coneAlpha),
                                startAngle = yawDeg - 25f,
                                sweepAngle = 50f,
                                useCenter = true,
                                topLeft = Offset(center.x - coneRadius, center.y - coneRadius),
                                size = Size(coneRadius * 2f, coneRadius * 2f),
                            )
                            if (navChrome == NavChrome.PIP_BOY || navChrome == NavChrome.STARGATE_COMMAND) {
                                // Crisp phosphor/tactical sweep arc rim + leading vector ray
                                drawArc(
                                    color = primary.copy(alpha = 0.82f),
                                    startAngle = yawDeg - 25f,
                                    sweepAngle = 50f,
                                    useCenter = false,
                                    topLeft = Offset(center.x - coneRadius, center.y - coneRadius),
                                    size = Size(coneRadius * 2f, coneRadius * 2f),
                                    style = Stroke(width = 1.75f),
                                )
                                val yawRad = yawDeg * PI / 180.0
                                drawLine(
                                    color = primary.copy(alpha = 0.90f),
                                    start = center,
                                    end = Offset(
                                        center.x + cos(yawRad).toFloat() * coneRadius,
                                        center.y + sin(yawRad).toFloat() * coneRadius,
                                    ),
                                    strokeWidth = 1.75f,
                                )
                            }
                        }

                        val friendIds = friends.mapTo(HashSet()) { it.id }
                        for (a in nearby) {
                            val p = RadarAccessibility.regionCoordsToCanvasOffset(
                                a.x.toFloat(),
                                a.y.toFloat(),
                                size.width,
                                size.height,
                            )
                            val isSelected = selectedAvatar?.id == a.id
                            if (isSelected) {
                                drawCircle(
                                    color = secondary,
                                    radius = 13f,
                                    center = p,
                                    style = Stroke(width = 3f),
                                )
                            }
                            val dotColor = when {
                                a.id in mutedIds -> outline
                                a.id in friendIds -> okColor
                                else -> primary
                            }
                            drawCircle(selfHalo, 9f, p)
                            drawCircle(dotColor, 7f, p)
                        }

                        me?.let { selfPos ->
                            val center = RadarAccessibility.regionCoordsToCanvasOffset(
                                selfPos.x,
                                selfPos.y,
                                size.width,
                                size.height,
                            )
                            drawCircle(selfHalo, 11f, center)
                            drawCircle(selfFill, 7.5f, center)
                        }
                    }
                }
            }
        }
    }

    val nearbyList: @Composable (Modifier) -> Unit = { mod ->
        Column(mod) {
            AutoPilotStatusBanner(
                autoPilot = autoPilot,
                onStop = { host.session.stopAutoPilot("Auto-Pilot stopped") },
            )
            // Lumiya-style Contextual Resident Action Bar for the selected nearby avatar
            selectedAvatar?.let { target ->
                val isFriend = friends.any { it.id == target.id }
                val isBlocked = target.id in mutedIds
                val isFollowingThis = (autoPilot as? AutoPilotState.Following)?.targetId == target.id
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("radar_selected_action_bar"),
                    colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh),
                    border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.5f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (hideNames) "A resident" else (target.name ?: "—"),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val distLabel = target.distance?.let { "%.0f m".format(it) } ?: "— m"
                                val relBadge = when {
                                    isBlocked -> " · Blocked"
                                    isFriend -> " · Friend"
                                    else -> ""
                                }
                                val coordsText = if (hideLocation) "(—, —, —)" else "(${target.x}, ${target.y}, ${target.z})"
                                Text(
                                    text = "$coordsText · $distLabel$relBadge",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }

                        // Primary Action Bar: Teleport, Offer, Request, Follow
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ThemedButton(
                                onClick = { host.session.teleportToAvatar(target.id) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("radar_action_teleport"),
                            ) {
                                Text(stringResource(R.string.social_info_teleport), maxLines = 1)
                            }
                            ThemedButton(
                                onClick = { host.session.offerTeleport(target.id) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("radar_action_offer"),
                                variant = ThemedButtonVariant.TONAL,
                            ) {
                                Text(stringResource(R.string.social_people_offer), maxLines = 1)
                            }
                            ThemedButton(
                                onClick = { host.session.requestTeleport(target.id) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("radar_action_request"),
                                variant = ThemedButtonVariant.TONAL,
                            ) {
                                Text(stringResource(R.string.social_people_request), maxLines = 1)
                            }
                            ThemedButton(
                                onClick = {
                                    if (isFollowingThis) {
                                        host.session.stopAutoPilot("Stopped following")
                                    } else {
                                        host.session.startFollowAvatar(target.id, target.name)
                                    }
                                },
                                colors = if (isFollowingThis) {
                                    ButtonDefaults.filledTonalButtonColors(
                                        containerColor = cs.errorContainer,
                                        contentColor = cs.onErrorContainer,
                                    )
                                } else {
                                    ButtonDefaults.filledTonalButtonColors()
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("radar_action_follow"),
                                variant = ThemedButtonVariant.TONAL,
                            ) {
                                Text(if (isFollowingThis) "Stop" else "Follow", maxLines = 1)
                            }
                        }

                        // Secondary Tactical & Social Row: Look-At, Walk To, IM, Friend, Pay L$, Profile, Block
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedChip(
                                onClick = {
                                    val scenePos = host.session.scene.findByFullId(target.id)?.position
                                    val lookPos = scenePos ?: Vec3(
                                        target.x.toFloat(),
                                        target.y.toFloat(),
                                        target.z.toFloat(),
                                    )
                                    host.focusCameraTarget.value = lookPos
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(stringResource(R.string.social_people_look_at)) },
                                modifier = Modifier.testTag("radar_action_lookat"),
                            )
                            ThemedChip(
                                onClick = {
                                    host.session.startAutoPilotTo(
                                        target.x.toFloat(),
                                        target.y.toFloat(),
                                        target.z.toFloat(),
                                        label = target.name ?: "Resident",
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(stringResource(R.string.social_people_walk_to)) },
                                modifier = Modifier.testTag("radar_action_walk"),
                            )
                            ThemedChip(
                                onClick = { host.imTarget.value = target.id to (target.name ?: "—") },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("IM") },
                                modifier = Modifier.testTag("radar_action_im"),
                            )
                            ThemedChip(
                                onClick = {
                                    if (isFriend) {
                                        confirmRemoveFriendId = target.id to (target.name ?: "Resident")
                                    } else {
                                        host.session.sendFriendRequest(target.id)
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        if (isFriend) Icons.Filled.PersonRemove else Icons.Filled.PersonAdd,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text(if (isFriend) "Unfriend" else "Add Friend") },
                                modifier = Modifier.testTag("radar_action_friend"),
                            )
                            ThemedChip(
                                onClick = {
                                    val residentTarget = PaymentTarget.Resident(target.id, target.name ?: "—")
                                    host.openPaymentModal(residentTarget)
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.AttachMoney, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(stringResource(R.string.social_people_pay_l)) },
                                modifier = Modifier.testTag("radar_action_pay"),
                            )
                            ThemedChip(
                                onClick = { profileOf = target.id to (target.name ?: "—") },
                                leadingIcon = {
                                    Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(stringResource(R.string.social_people_profile)) },
                                modifier = Modifier.testTag("radar_action_profile"),
                            )
                            ThemedChip(
                                onClick = {
                                    val label = target.name.orEmpty()
                                    if (isBlocked) host.session.unmuteEntity(target.id, label)
                                    else host.session.muteEntity(target.id, label, isObject = false)
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(if (isBlocked) "Unblock" else "Block") },
                                modifier = Modifier.testTag("radar_action_block"),
                            )
                        }
                    }
                }
            }

            Text(
                pluralStringResource(R.plurals.radar_nearby_count_header, nearby.size, nearby.size),
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
            )
            LazyColumn(Modifier.weight(1f)) {
                items(nearby, key = { it.id }) { a ->
                    val blocked = a.id in mutedIds
                    val isFriend = friends.any { it.id == a.id }
                    val isSelected = selectedAvatar?.id == a.id
                    val coordsDetail = if (hideLocation) "x —  y —  z —" else "x ${a.x}  y ${a.y}  z ≈ ${a.z}"
                    val detail = "$coordsDetail  ·  " +
                        (a.distance?.let { "%.0f m".format(it) } ?: "— m") +
                        (if (isFriend) "  ·  Friend" else "") +
                        (if (blocked) "  ·  Blocked" else "")
                    SafeListItem(
                        headlineContent = {
                            Text(
                                text = if (hideNames) "A resident" else (a.name ?: "—"),
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                text = detail,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        containerColor = if (isSelected) cs.secondaryContainer.copy(alpha = 0.45f) else Color.Transparent,
                        bottomContent = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    enabled = a.id != host.session.selfId,
                                    onClick = {
                                        selectedAvatarId = a.id
                                        host.session.teleportToAvatar(a.id)
                                    },
                                    modifier = Modifier.testTag("radar_row_tp_${a.id}"),
                                ) {
                                    Icon(Icons.Filled.MyLocation, contentDescription = "Teleport to resident")
                                }
                                IconButton(
                                    enabled = a.id != host.session.selfId,
                                    onClick = { host.openPaymentModal(PaymentTarget.Resident(a.id, a.name ?: "—")) },
                                ) { Icon(Icons.Filled.AttachMoney, "Pay L$") }
                                IconButton(
                                    onClick = { profileOf = a.id to (a.name ?: "—") },
                                ) { Icon(Icons.Filled.Info, "Profile") }
                                IconButton(
                                    onClick = {
                                        val label = a.name.orEmpty()
                                        if (blocked) host.session.unmuteEntity(a.id, label)
                                        else host.session.muteEntity(a.id, label, isObject = false)
                                    },
                                    modifier = Modifier.testTag("radar_block_${a.id}"),
                                ) {
                                    Icon(
                                        Icons.Filled.Block,
                                        contentDescription = if (blocked) "Unblock" else "Block",
                                        tint = if (blocked) cs.error else cs.onSurfaceVariant,
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .testTag("radar_row_${a.id}")
                            .semantics { selected = isSelected }
                            .clickable(role = Role.Button) {
                                selectedAvatarId = a.id
                            },
                    )
                    HorizontalDivider(color = cs.outlineVariant)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ThemedSegmentedSubViewBar(
            entries = radarEntries,
            selectedId = activeRadarSubView,
            onSelect = { host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, it) },
            testTagProvider = { entry -> "radar_tab_${entry.id}" },
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val availW = maxWidth
            val availH = maxHeight
            if (availW >= 600.dp) {
                Row(Modifier.fillMaxSize()) {
                    val plotSize = minOf(availH, availW * 0.45f)
                    radarPlot(Modifier.size(plotSize).align(Alignment.CenterVertically))
                    VerticalDivider(color = cs.outlineVariant)
                    nearbyList(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                val plotSize = minOf(availW, availH * 0.42f)
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    radarPlot(Modifier.size(plotSize))
                    nearbyList(Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}
