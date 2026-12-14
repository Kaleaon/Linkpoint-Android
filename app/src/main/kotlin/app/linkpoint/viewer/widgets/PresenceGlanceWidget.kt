package app.linkpoint.viewer.widgets

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Quick-launch destinations exposed on the Linkpoint home-screen presence widget. */
enum class PresenceWidgetDestination(
    val wireValue: String,
    val tabName: String,
    val label: String,
    @param:StringRes val labelRes: Int,
) {
    WORLD(wireValue = "world", tabName = "WORLD", label = "World", labelRes = R.string.presence_widget_dest_world),
    CHAT(wireValue = "chat", tabName = "CHAT", label = "Chat", labelRes = R.string.presence_widget_dest_chat),
    PEOPLE(wireValue = "people", tabName = "PEOPLE", label = "People", labelRes = R.string.presence_widget_dest_people),
    ;

    companion object {
        fun fromWireValue(raw: String?): PresenceWidgetDestination? = entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) }
    }
}

/** Intent builder and parser for home-screen widget quick-launch deep links. */
object PresenceWidgetDeepLink {
    const val EXTRA_WIDGET_DESTINATION = "app.linkpoint.extra.WIDGET_DESTINATION"

    fun createLaunchIntent(context: Context, destination: PresenceWidgetDestination): Intent = Intent(context, MainActivity::class.java).apply {
        action = "app.linkpoint.viewer.action.WIDGET_${destination.name}"
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(EXTRA_WIDGET_DESTINATION, destination.wireValue)
    }

    fun parseFromIntent(intent: Intent?): PresenceWidgetDestination? = PresenceWidgetDestination.fromWireValue(intent?.getStringExtra(EXTRA_WIDGET_DESTINATION))

    fun clearFromIntent(intent: Intent?) {
        intent?.removeExtra(EXTRA_WIDGET_DESTINATION)
    }
}

/**
 * Localized string model for [PresenceGlanceWidget] so [mapWidgetPresentation] stays pure and
 * deterministic on JVM while Android resolves all labels and plurals via [LocalizedContextProvider].
 */
internal data class PresenceWidgetStrings(
    val appName: String = "Linkpoint",
    val statusOffline: String = "Offline",
    val statusOnline: String = "Online",
    val statusAway: String = "Away",
    val statusBusy: String = "Busy",
    val friendsOnline: (count: Int) -> String = { count ->
        if (count == 1) "1 friend online" else "$count friends online"
    },
    val unreadImBadge: (badge: String) -> String = { badge -> "$badge IM" },
    val chipWithBadge: (label: String, badge: String) -> String = { label, badge -> "$label ($badge)" },
    val destinationLabel: (PresenceWidgetDestination) -> String = { it.label },
) {
    companion object {
        fun fromContext(context: Context): PresenceWidgetStrings {
            val localized = LocalizedContextProvider.wrap(context)
            return PresenceWidgetStrings(
                appName = localized.getString(R.string.app_name),
                statusOffline = localized.getString(R.string.presence_widget_status_offline),
                statusOnline = localized.getString(R.string.presence_widget_status_online),
                statusAway = localized.getString(R.string.presence_widget_status_away),
                statusBusy = localized.getString(R.string.presence_widget_status_busy),
                friendsOnline = { count ->
                    localized.resources.getQuantityString(R.plurals.presence_widget_friends_online, count, count)
                },
                unreadImBadge = { badge ->
                    localized.getString(R.string.presence_widget_unread_im_badge, badge)
                },
                chipWithBadge = { label, badge ->
                    localized.getString(R.string.presence_widget_chip_with_badge, label, badge)
                },
                destinationLabel = { dest -> localized.getString(dest.labelRes) },
            )
        }
    }
}

/** Pure, JVM-testable view model for [PresenceGlanceWidget]. */
internal data class PresenceWidgetPresentation(
    val regionTitle: String,
    val statusBadge: String,
    val friendsSummary: String,
    val unreadImBadge: String?,
    val isConnected: Boolean,
    val isAway: Boolean,
    val isVoiceActive: Boolean,
    val isVoiceMuted: Boolean,
)

internal fun mapWidgetPresentation(
    snapshot: SessionPresenceSnapshot,
    strings: PresenceWidgetStrings = PresenceWidgetStrings(),
): PresenceWidgetPresentation {
    val normalized = snapshot.normalized()
    if (!normalized.connected) {
        return PresenceWidgetPresentation(
            regionTitle = strings.statusOffline,
            statusBadge = strings.statusOffline,
            friendsSummary = "—",
            unreadImBadge = null,
            isConnected = false,
            isAway = false,
            isVoiceActive = false,
            isVoiceMuted = false,
        )
    }
    val regionTitle = normalized.regionName ?: "—"
    val statusBadge = when (normalized.presenceStatus) {
        PresenceStatus.ONLINE -> strings.statusOnline
        PresenceStatus.AWAY -> strings.statusAway
        PresenceStatus.BUSY -> strings.statusBusy
    }
    val friendsSummary = strings.friendsOnline(normalized.onlineFriendsCount)
    val unreadBadge = when {
        normalized.unreadImCount <= 0 -> null
        normalized.unreadImCount > 99 -> "99+"
        else -> normalized.unreadImCount.toString()
    }
    return PresenceWidgetPresentation(
        regionTitle = regionTitle,
        statusBadge = statusBadge,
        friendsSummary = friendsSummary,
        unreadImBadge = unreadBadge,
        isConnected = true,
        isAway = normalized.isAway,
        isVoiceActive = normalized.voiceActive,
        isVoiceMuted = normalized.voiceMuted,
    )
}

/**
 * Jetpack Glance home-screen widget displaying live Second Life region, online friends count,
 * unread IM badge, and quick-launch buttons into World, Chat, and People.
 *
 * Updates are strictly push-driven from [app.linkpoint.viewer.ViewerService] via [pushUpdate]
 * (`updatePeriodMillis = 0`) to avoid periodic background wakeups.
 */
class PresenceGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val localizedContext = LocalizedContextProvider.wrap(context)
        val snapshot = SessionPresenceStore.read(localizedContext)
        val strings = PresenceWidgetStrings.fromContext(localizedContext)
        val model = mapWidgetPresentation(snapshot, strings)
        provideContent {
            PresenceWidgetContent(context = localizedContext, model = model, strings = strings)
        }
    }

    companion object {
        private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun pushUpdate(context: Context) {
            val appContext = context.applicationContext ?: context
            val _ = updateScope.launch {
                val _ = runCatching {
                    PresenceGlanceWidget().updateAll(appContext)
                }
            }
        }
    }
}

class PresenceGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PresenceGlanceWidget()
}

private val WidgetSurface = Color(0xFF141820)
private val WidgetChipBg = Color(0xFF212836)
private val WidgetAccentOnline = Color(0xFF2E7D32)
private val WidgetAccentAway = Color(0xFFB26A00)
private val WidgetAccentOffline = Color(0xFF454E5E)
private val WidgetBadgeBg = Color(0xFFD32F2F)
private val WidgetTextPrimary = Color(0xFFF3F6FA)
private val WidgetTextSecondary = Color(0xFFB6C0D0)

@Composable
private fun PresenceWidgetContent(
    context: Context,
    model: PresenceWidgetPresentation,
    strings: PresenceWidgetStrings,
) {
    val badgeColor = when {
        !model.isConnected -> WidgetAccentOffline
        model.isAway -> WidgetAccentAway
        else -> WidgetAccentOnline
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(WidgetSurface)
            .cornerRadius(16.dp)
            .padding(12.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = strings.appName,
                    style = TextStyle(
                        color = ColorProvider(WidgetTextSecondary),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
                Text(
                    text = model.regionTitle,
                    style = TextStyle(
                        color = ColorProvider(WidgetTextPrimary),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }
            Spacer(modifier = GlanceModifier.width(8.dp))
            Box(
                modifier = GlanceModifier
                    .background(badgeColor)
                    .cornerRadius(10.dp)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = model.statusBadge,
                    style = TextStyle(
                        color = ColorProvider(WidgetTextPrimary),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            Text(
                text = model.friendsSummary,
                modifier = GlanceModifier.defaultWeight(),
                style = TextStyle(
                    color = ColorProvider(WidgetTextSecondary),
                    fontSize = 12.sp,
                ),
                maxLines = 1,
            )
            if (model.unreadImBadge != null) {
                Box(
                    modifier = GlanceModifier
                        .background(WidgetBadgeBg)
                        .cornerRadius(10.dp)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = strings.unreadImBadge(model.unreadImBadge),
                        style = TextStyle(
                            color = ColorProvider(WidgetTextPrimary),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(modifier = GlanceModifier.height(10.dp))

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically,
        ) {
            WidgetQuickLinkChip(
                context = context,
                destination = PresenceWidgetDestination.WORLD,
                badge = null,
                strings = strings,
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            WidgetQuickLinkChip(
                context = context,
                destination = PresenceWidgetDestination.CHAT,
                badge = model.unreadImBadge,
                strings = strings,
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            WidgetQuickLinkChip(
                context = context,
                destination = PresenceWidgetDestination.PEOPLE,
                badge = null,
                strings = strings,
                modifier = GlanceModifier.defaultWeight(),
            )
        }
    }
}

@Composable
private fun WidgetQuickLinkChip(
    context: Context,
    destination: PresenceWidgetDestination,
    badge: String?,
    strings: PresenceWidgetStrings,
    modifier: GlanceModifier = GlanceModifier,
) {
    val baseLabel = strings.destinationLabel(destination)
    val label = if (badge != null) strings.chipWithBadge(baseLabel, badge) else baseLabel
    val intent = PresenceWidgetDeepLink.createLaunchIntent(context, destination)
    Box(
        modifier = modifier
            .background(WidgetChipBg)
            .cornerRadius(10.dp)
            .clickable(actionStartActivity(intent))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TextStyle(
                color = ColorProvider(WidgetTextPrimary),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
        )
    }
}
