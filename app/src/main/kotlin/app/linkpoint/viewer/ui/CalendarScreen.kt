package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.DisplayNameFormat
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.Contacts
import app.linkpoint.core.tools.Ics
import app.linkpoint.core.tools.IcsEvent
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkService
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseLocalTlsPolicy
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridService
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlin.math.roundToInt

internal data class CalendarFormValidation(
    val titleError: String? = null,
    val startError: String? = null,
    val minutesError: String? = null,
    val startAt: java.time.Instant? = null,
    val durationMinutes: Long? = null,
) {
    val isValid: Boolean
        get() =
            titleError == null && startError == null && minutesError == null &&
                startAt != null && durationMinutes != null
}

internal fun validateCalendarForm(
    title: String,
    start: String,
    minutes: String,
    zoneId: ZoneId = ZoneId.systemDefault(),
): CalendarFormValidation {
    val titleError = if (title.isBlank()) "Enter an event title." else null
    var startError: String? = null
    val startAt =
        if (start.isBlank()) {
            startError = "Use the form 2026-11-05 19:30."
            null
        } else {
            try {
                LocalDateTime.parse(start.trim().replace(' ', 'T')).atZone(zoneId).toInstant()
            } catch (_: DateTimeParseException) {
                startError = "Use the form 2026-11-05 19:30."
                null
            }
        }
    val duration = minutes.toLongOrNull()?.takeIf { it > 0 }
    val minutesError = if (duration == null) "Enter a length in minutes." else null
    return CalendarFormValidation(
        titleError = titleError,
        startError = startError,
        minutesError = minutesError,
        startAt = startAt,
        durationMinutes = duration,
    )
}

@Composable
internal fun CalendarScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    var title by remember { mutableStateOf("") }
    var where by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("60") }
    var titleError by remember { mutableStateOf<String?>(null) }
    var startError by remember { mutableStateOf<String?>(null) }
    var minutesError by remember { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var exportError by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.shell_more_turn_an_event_you_read), style = MaterialTheme.typography.bodyMedium)
        ThemedTextField(
            value = title,
            onValueChange = {
                title = it
                titleError = null
            },
            label = { Text(stringResource(R.string.shell_more_title)) },
            isError = titleError != null,
            supportingText = titleError?.let { err -> { Text(err) } },
            singleLine = true,
            modifier =
            Modifier
                .fillMaxWidth()
                .linkpointFieldError(titleError)
                .testTag("calendar_title_input"),
        )
        ThemedTextField(
            value = start,
            onValueChange = {
                start = it
                startError = null
            },
            label = { Text(stringResource(R.string.shell_more_start_local_e_g_2026)) },
            isError = startError != null,
            supportingText = startError?.let { err -> { Text(err) } },
            singleLine = true,
            modifier =
            Modifier
                .fillMaxWidth()
                .linkpointFieldError(startError)
                .testTag("calendar_start_input"),
        )
        ThemedTextField(
            value = minutes,
            onValueChange = {
                minutes = it.filter(Char::isDigit).take(4)
                minutesError = null
            },
            label = { Text(stringResource(R.string.shell_more_length_in_minutes)) },
            isError = minutesError != null,
            supportingText = minutesError?.let { err -> { Text(err) } },
            singleLine = true,
            modifier =
            Modifier
                .fillMaxWidth()
                .linkpointFieldError(minutesError)
                .testTag("calendar_minutes_input"),
        )
        ThemedTextField(where, {
            where = it
        }, label = {
            Text(stringResource(R.string.shell_more_where_region_slurl))
        }, singleLine = true, modifier = Modifier.fillMaxWidth())
        ThemedTextField(details, {
            details = it
        }, label = { Text(stringResource(R.string.shell_bug_report_details)) }, modifier = Modifier.fillMaxWidth())
        ThemedButton(
            enabled = !isExporting,
            onClick = {
                if (isExporting) return@ThemedButton
                val validation = validateCalendarForm(title = title, start = start, minutes = minutes)
                titleError = validation.titleError
                startError = validation.startError
                minutesError = validation.minutesError
                exportError = null
                val startAt = validation.startAt
                val len = validation.durationMinutes
                if (validation.isValid && startAt != null && len != null) {
                    val ics =
                        Ics.build(
                            IcsEvent(
                                java.util.UUID
                                    .randomUUID()
                                    .toString() + "@linkpoint",
                                title.trim(),
                                startAt,
                                startAt.plusSeconds(len * 60),
                                details.ifBlank { null },
                                where.ifBlank { null },
                                reminders = listOf(15),
                            ),
                        )
                    val fileName = Ics.fileName(title)
                    isExporting = true
                    scope.launch {
                        try {
                            val result = shareCalendarIcs(ctx, fileName, ics)
                            val _ =
                                result.onFailure {
                                    val msg = "Unable to share calendar event on this device."
                                    exportError = msg
                                    hostSnack?.showSnackbar(msg)
                                }
                        } finally {
                            isExporting = false
                        }
                    }
                }
            },
        ) { Text(stringResource(R.string.shell_more_create_and_share_ics)) }
        exportError?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.linkpointAssertiveAlert().testTag("calendar_export_error"),
            )
        }
    }
}

internal fun buildCalendarShareIntent(
    ctx: Context,
    uri: Uri,
    chooserTitle: CharSequence = "Save event",
    addNewTaskFlag: Boolean = ctx !is Activity,
): Intent {
    val sendIntent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/calendar"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(ctx.contentResolver, chooserTitle, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    return Intent.createChooser(sendIntent, chooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (addNewTaskFlag) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

internal suspend fun shareCalendarIcs(
    ctx: Context,
    name: String,
    ics: String,
): Result<Unit> {
    val uriResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(ctx.cacheDir, "shared").apply { val _ = mkdirs() }
                val _ = app.linkpoint.viewer.diagnostics.AutoBugReporter.sweepExpiredSharedExports(dir)
                val file = File(dir, name).apply { writeText(ics) }
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            }
        }
    val uri =
        uriResult.getOrElse { error ->
            if (error is CancellationException) throw error
            return Result.failure(error)
        }
    val chooser = buildCalendarShareIntent(ctx = ctx, uri = uri)
    return runCatching {
        ctx.startActivity(chooser)
    }.onFailure { error ->
        if (error is CancellationException) throw error
    }
}
