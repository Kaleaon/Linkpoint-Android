package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

fun buildCalendarShareIntent(
    ctx: Context,
    uri: Uri,
    chooserTitle: CharSequence = ctx.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CALENDAR_SAVE_EVENT_CHOOSER_TITLE)),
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

private fun uniqueCalendarIcsFileName(name: String): String {
    val withoutExt =
        if (name.endsWith(".ics", ignoreCase = true)) {
            name.dropLast(4)
        } else {
            name
        }
    val stem =
        withoutExt
            .replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .trim('-', '.')
            .take(40)
            .ifEmpty { "notice" }
    return "$stem-${UUID.randomUUID()}.ics"
}

suspend fun shareCalendarIcs(
    ctx: Context,
    name: String,
    ics: String,
): Result<Unit> {
    val uriResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(ctx.cacheDir, "shared").apply { val _ = mkdirs() }
                val _ = app.linkpoint.viewer.diagnostics.AutoBugReporter.sweepExpiredSharedExports(dir)
                val file = File(dir, uniqueCalendarIcsFileName(name)).apply { writeText(ics) }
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
