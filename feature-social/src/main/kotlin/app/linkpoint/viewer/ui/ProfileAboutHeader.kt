package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.RezDayReminderSupport
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import java.time.LocalDate
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun ProfileAboutHeader(
    host: ViewerHost,
    profile: AvatarProfile?,
    resolvedTitle: String,
    partnerName: String?,
    residentId: UUID,
    onStatus: (String, Boolean) -> Unit,
    today: LocalDate = LocalDate.now(),
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val p = profile
    val activeGridScope by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val reminders by remember(context, activeGridScope) {
        EventReminderStore.observe(context, gridScope = activeGridScope)
    }.collectAsStateWithLifecycle()
    val bornOn = p?.bornOn
    val parsedRezDay = remember(bornOn) { RezDayReminderSupport.parseBornOn(bornOn) }
    val accountAge = remember(bornOn, today) { RezDayReminderSupport.computeAccountAge(bornOn, today) }
    val isRezDayReminderScheduled = remember(reminders, residentId, activeGridScope) {
        hasScheduledRezDayReminder(reminders, residentId, activeGridScope)
    }
    // Portrait & metadata header
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.Top,
    ) {
        ProfileTexturePreview(
            host = host,
            textureId = p?.imageId,
            contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_profile_extras_picture_cd", "%1\$s profile picture"), resolvedTitle),
            isAvatarPortrait = true,
            previewSize = 88.dp,
            modifier = Modifier
                .size(88.dp)
                .testTag("profile_sl_portrait"),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val bornOnDisplay = p?.bornOn?.takeIf { it.isNotBlank() } ?: "—"
            val bornText = if (accountAge != null) {
                val yearsText = if (accountAge.years > 0) {
                    pluralStringResource(FeatureSocialR.plurals.social_profile_age_years, accountAge.years, accountAge.years)
                } else {
                    ""
                }
                val monthsText = if (accountAge.months > 0) {
                    pluralStringResource(FeatureSocialR.plurals.social_profile_age_months, accountAge.months, accountAge.months)
                } else {
                    ""
                }
                val daysText = if (accountAge.years == 0 && accountAge.months == 0) {
                    pluralStringResource(FeatureSocialR.plurals.social_profile_age_days, accountAge.days, accountAge.days)
                } else {
                    ""
                }
                val formattedAge = RezDayReminderSupport.formatAccountAge(
                    age = accountAge,
                    yearsLabel = { yearsText },
                    monthsLabel = { monthsText },
                    daysLabel = { daysText },
                )
                stringResource(FeatureSocialR.string.social_profile_extras_born_with_age, bornOnDisplay, formattedAge)
            } else {
                stringResource(FeatureSocialR.string.social_profile_extras_born, bornOnDisplay)
            }
            Text(
                text = bornText,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("profile_about_born_on"),
            )
            if (p != null) {
                val paymentStatus = ProfileFlagBits.decodePaymentInfoStatus(p.flags)
                val paymentLabel = when (paymentStatus) {
                    ProfilePaymentInfoStatus.PAYMENT_INFO_USED ->
                        stringResource(FeatureSocialR.string.social_profile_payment_info_used)

                    ProfilePaymentInfoStatus.PAYMENT_INFO_ON_FILE ->
                        stringResource(FeatureSocialR.string.social_profile_payment_info_on_file)

                    ProfilePaymentInfoStatus.NO_PAYMENT_INFO ->
                        stringResource(FeatureSocialR.string.social_profile_payment_info_none)
                }
                val paymentIcon = when (paymentStatus) {
                    ProfilePaymentInfoStatus.PAYMENT_INFO_USED,
                    ProfilePaymentInfoStatus.PAYMENT_INFO_ON_FILE,
                    -> LinkpointIcons.Status.CheckCircle

                    ProfilePaymentInfoStatus.NO_PAYMENT_INFO -> null
                }
                val paymentTone = when (paymentStatus) {
                    ProfilePaymentInfoStatus.PAYMENT_INFO_USED -> StatusBadgeTone.PRIMARY
                    ProfilePaymentInfoStatus.PAYMENT_INFO_ON_FILE -> StatusBadgeTone.POSITIVE
                    ProfilePaymentInfoStatus.NO_PAYMENT_INFO -> StatusBadgeTone.NEUTRAL
                }
                ThemedStatusBadge(
                    label = paymentLabel,
                    icon = paymentIcon,
                    tone = paymentTone,
                    stateDescriptionText = paymentLabel,
                    modifier = Modifier.testTag("profile_payment_info_status"),
                )
            }
            if (parsedRezDay != null) {
                RezDayReminderControls(
                    rezDay = parsedRezDay,
                    isReminderScheduled = isRezDayReminderScheduled,
                    onToggleReminder = {
                        val feedback = toggleRezDayReminder(
                            context = context,
                            residentId = residentId,
                            residentName = resolvedTitle,
                            rezDay = parsedRezDay,
                            gridScope = activeGridScope,
                            currentlyScheduled = isRezDayReminderScheduled,
                        )
                        onStatus(feedback, false)
                    },
                    countdownTestTag = "profile_about_rez_day_countdown",
                    toggleTestTag = "profile_about_rez_day_remind_toggle",
                )
            }
            p?.partnerId?.let { pid ->
                val pName = partnerName ?: pid.toString()
                ThemedButton(
                    onClick = { host.openProfile(pid, pName) },
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_partner_btn"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        stringResource(ViewerResourceBridge.stringResByName("social_profile_extras_partner", "Partner: %1\$s"), pName),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (p != null) {
                val published = (p.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L
                Text(
                    text = stringResource(
                        if (published) {
                            ViewerResourceBridge.stringResByName("social_profile_listed_in_search", "Listed in grid search")
                        } else {
                            ViewerResourceBridge.stringResByName("social_profile_hidden_from_search", "Hidden from search")
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            ThemedButton(
                onClick = {
                    if (
                        copyTextToClipboard(
                            context,
                            context.getString(FeatureSocialR.string.social_profile_resident_uuid_clip_label),
                            residentId.toString(),
                        )
                    ) {
                        onStatus(context.getString(FeatureSocialR.string.social_profile_status_copied_uuid), false)
                    } else {
                        onStatus(context.getString(FeatureSocialR.string.social_profile_status_clipboard_unavailable), true)
                    }
                },
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 0.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_copy_uuid_btn"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(FeatureSocialR.string.social_profile_extras_copy_uuid), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
