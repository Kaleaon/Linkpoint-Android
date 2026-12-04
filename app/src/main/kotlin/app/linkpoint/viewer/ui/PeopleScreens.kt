package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.ViewerHost
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

internal object RadarAccessibility {
    const val EMPTY_SUMMARY = "Region radar: 0 other avatars nearby"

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

    fun buildRadarCanvasSemantics(summary: String): SemanticsPropertyReceiver.() -> Unit = {
        role = Role.Image
        contentDescription = summary
    }
}

@Composable
fun FriendsScreen(host: ViewerHost) {
    val friends by host.session.friends.collectAsState()
    val contacts by host.contacts.collectAsState()
    val mutedIds by host.session.mutedIds.collectAsState()
    var profileOf by remember { mutableStateOf<Pair<java.util.UUID, String>?>(null) }
    profileOf?.let { (id, name) -> ProfileDialog(host, id, name) { profileOf = null } }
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
            FilledTonalButton(
                onClick = host::openOwnProfile,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("people_my_profile_button"),
            ) {
                Icon(Icons.Filled.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("My Profile")
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (friends.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Empty("The grid sent no friends list.")
            }
        } else {
            val sorted = friends.sortedWith(compareByDescending<app.linkpoint.core.model.Friend> { it.online == true }.thenBy { it.name ?: "~" })
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(sorted, key = { it.id }) { f ->
                    val saved = contacts.any { it.id == f.id.toString() }
                    val blocked = f.id in mutedIds
                    val statusLabel = when (f.online) {
                        true -> "Online"
                        false -> "Offline"
                        null -> "Status unknown"
                    } + if (blocked) " · Blocked" else ""
                    ListItem(
                        headlineContent = { Text(f.name ?: "—") },
                        supportingContent = { Text(statusLabel) },
                        leadingContent = {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(if (f.online == true) app.linkpoint.viewer.theme.LocalLinkpoint.current.ok else MaterialTheme.colorScheme.outlineVariant))
                        },
                        trailingContent = {
                          Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                enabled = f.id != host.session.selfId,
                                onClick = { host.openPaymentModal(PaymentTarget.Resident(f.id, f.name ?: "—")) },
                            ) { Icon(Icons.Filled.AttachMoney, "Pay L$") }
                            IconButton(enabled = f.name != null, onClick = { profileOf = f.id to (f.name ?: "") }) { Icon(Icons.Filled.Info, "Profile") }
                            IconButton(enabled = !saved && f.name != null, onClick = {
                                val now = System.currentTimeMillis()
                                host.saveContact(Contact(f.id.toString(), f.name ?: return@IconButton, savedAt = now, updatedAt = now))
                            }) { Icon(Icons.Filled.PersonAdd, if (saved) "Saved to contacts" else "Save to contacts") }
                            TextButton(
                                onClick = {
                                    val label = f.name.orEmpty()
                                    if (blocked) host.session.unmuteEntity(f.id, label)
                                    else host.session.muteEntity(f.id, label, isObject = false)
                                },
                                modifier = Modifier.testTag("friend_block_${f.id}"),
                            ) {
                                Text(if (blocked) "Unblock" else "Block")
                            }
                          }
                        },
                        modifier = Modifier.clickable(
                            enabled = f.name != null,
                            role = Role.Button,
                        ) { host.imTarget.value = f.id to (f.name ?: "") },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
fun RadarScreen(host: ViewerHost) {
    val nearby by host.session.nearby.collectAsState()
    val region by host.session.region.collectAsState()
    val mutedIds by host.session.mutedIds.collectAsState()
    val cs = MaterialTheme.colorScheme
    val primary = cs.primary
    val outline = cs.outlineVariant
    val selfFill = cs.onBackground
    val selfHalo = cs.background
    val me = region?.position
    var profileOf by remember { mutableStateOf<Pair<java.util.UUID, String>?>(null) }
    profileOf?.let { (id, name) -> ProfileDialog(host, id, name) { profileOf = null } }
    val radarSummary = RadarAccessibility.summarizeRadar(nearby, me)

    val radarPlot: @Composable (Modifier) -> Unit = { mod ->
        Surface(
            modifier = mod.padding(12.dp),
            shape = MaterialTheme.shapes.small,
            color = cs.surfaceContainerLow,
        ) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .padding(8.dp)
                    .semantics(properties = RadarAccessibility.buildRadarCanvasSemantics(radarSummary)),
            ) {
                drawRect(outline, style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
                for (a in nearby) {
                    val p = Offset(a.x / 256f * size.width, (1f - a.y / 256f) * size.height)
                    drawCircle(if (a.id in mutedIds) outline else primary, 7f, p)
                }
                me?.let {
                    val center = Offset(it[0] / 256f * size.width, (1f - it[1] / 256f) * size.height)
                    drawCircle(selfHalo, 11f, center)
                    drawCircle(selfFill, 7.5f, center)
                }
            }
        }
    }

    val nearbyList: @Composable (Modifier) -> Unit = { mod ->
        Column(mod) {
            Text(
                "${nearby.size} nearby (this region)",
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
            )
            LazyColumn(Modifier.weight(1f)) {
                items(nearby, key = { it.id }) { a ->
                    val blocked = a.id in mutedIds
                    val detail = "x ${a.x}  y ${a.y}  z ≈ ${a.z}  ·  " +
                        (a.distance?.let { "%.0f m".format(it) } ?: "— m") +
                        if (blocked) "  ·  Blocked" else ""
                    ListItem(
                        headlineContent = { Text(a.name ?: "—") },
                        supportingContent = { Text(detail) },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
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
                        modifier = Modifier.clickable(
                            enabled = a.name != null,
                            role = Role.Button,
                        ) { host.imTarget.value = a.id to (a.name ?: "") },
                    )
                    HorizontalDivider(color = cs.outlineVariant)
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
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
            val plotSize = minOf(availW, availH * 0.46f)
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                radarPlot(Modifier.size(plotSize))
                nearbyList(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}
