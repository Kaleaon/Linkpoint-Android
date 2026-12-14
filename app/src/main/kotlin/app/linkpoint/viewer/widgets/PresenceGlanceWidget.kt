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
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.ViewerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Quick-launch destinations exposed on the Linkpoint home-screen presence widget. */
enum class PresenceWidgetDestination(
    val wireValue: String,
    val tabName: String,
    @param:StringRes val labelRes: Int,
) {
    WORLD(wireValue = "world", tabName = "WORLD", labelRes = R.string.tab_world),
    CHAT(wireValue = "chat", tabName = "CHAT", labelRes = R.string.tab_chat),
    PEOPLE(wireValue = "people", tabName = "PEOPLE", labelRes = R.string.tab_people),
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

internal const val PRESENCE_UNKNOWN_PLACEHOLDER = "—"

/** Pure, JVM-testable view model for [PresenceGlanceWidget]. */
internal data class PresenceWidgetPresentation(
    val regionName: String?,
    @param:StringRes val regionFallbackRes: Int?,
    @param:StringRes val statusBadgeRes: Int,
    val onlineFriendsCount: Int?,
    val unreadImBadge: String?,
    val isConnected: Boolean,
    val isAway: Boolean,
    val isVoiceActive: Boolean,
    val isVoiceMuted: Boolean,
)

internal fun mapWidgetPresentation(snapshot: SessionPresenceSnapshot): PresenceWidgetPresentation {
    val normalized = snapshot.normalized()
    if (!normalized.connected) {
        return PresenceWidgetPresentation(
            regionName = null,
            regionFallbackRes = R.string.presence_status_offline,
            statusBadgeRes = R.string.presence_status_offline,
            onlineFriendsCount = null,
            unreadImBadge = null,
            isConnected = false,
            isAway = false,
            isVoiceActive = false,
            isVoiceMuted = false,
        )
    }
    val statusBadgeRes = when (normalized.presenceStatus) {
        PresenceStatus.ONLINE -> R.string.presence_status_online
        PresenceStatus.AWAY -> R.string.presence_status_away
        PresenceStatus.BUSY -> R.string.presence_status_busy
    }
    val unreadBadge = when {
        normalized.unreadImCount <= 0 -> null
        normalized.unreadImCount > 99 -> "99+"
        else -> normalized.unreadImCount.toString()
    }
    return PresenceWidgetPresentation(
        regionName = normalized.regionName,
        regionFallbackRes = null,
        statusBadgeRes = statusBadgeRes,
        onlineFriendsCount = normalized.onlineFriendsCount,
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
        val snapshot = SessionPresenceStore.readEffective(context, ViewerService.isRunning)
        val model = mapWidgetPresentation(snapshot)
        provideContent {
            PresenceWidgetContent(context = context, model = model)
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
) {
    val badgeColor = when {
        !model.isConnected -> WidgetAccentOffline
        model.isAway -> WidgetAccentAway
        else -> WidgetAccentOnline
    }
    val regionTitle = model.regionName
        ?: model.regionFallbackRes?.let(context::getString)
        ?: PRESENCE_UNKNOWN_PLACEHOLDER
    val statusBadge = context.getString(model.statusBadgeRes)
    val friendsSummary = model.onlineFriendsCount?.let { count ->
        context.resources.getQuantityString(R.plurals.presence_widget_friends_online, count, count)
    } ?: PRESENCE_UNKNOWN_PLACEHOLDER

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
                    text = context.getString(R.string.app_name),
                    style = TextStyle(
                        color = ColorProvider(WidgetTextSecondary),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
                Text(
                    text = regionTitle,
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
                    text = statusBadge,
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
                text = friendsSummary,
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
                        text = context.getString(R.string.presence_widget_unread_im_badge, model.unreadImBadge),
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
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            WidgetQuickLinkChip(
                context = context,
                destination = PresenceWidgetDestination.CHAT,
                badge = model.unreadImBadge,
                modifier = GlanceModifier.defaultWeight(),
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            WidgetQuickLinkChip(
                context = context,
                destination = PresenceWidgetDestination.PEOPLE,
                badge = null,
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
    modifier: GlanceModifier = GlanceModifier,
) {
    val baseLabel = context.getString(destination.labelRes)
    val label = if (badge != null) {
        context.getString(R.string.presence_widget_quick_link_with_badge, baseLabel, badge)
    } else {
        baseLabel
    }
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
