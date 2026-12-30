package app.linkpoint.viewer.groups

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * `:viewer-host`-owned WorkManager scheduling adapter for scheduled group notices so `:app`
 * keeps `androidx.work:work-runtime` off its compile classpath.
 */
object ScheduledGroupNoticeWorkScheduler {
    const val WORK_DATA_NOTICE_ID = "scheduled_notice_id"

    @Volatile
    internal var cancelOverrideForTest: ((Context, String) -> Unit)? = null

    fun uniqueWorkName(noticeId: String): String = "scheduled_group_notice_$noticeId"

    fun enqueue(
        context: Context,
        noticeId: String,
        delayMs: Long,
    ) {
        val input = Data.Builder()
            .putString(WORK_DATA_NOTICE_ID, noticeId)
            .build()
        val request = OneTimeWorkRequest.Builder(ScheduledGroupNoticeWorker::class.java)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(input)
            .build()
        val _ = runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueWorkName(noticeId),
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }

    fun cancel(
        context: Context,
        noticeId: String,
    ) {
        val override = cancelOverrideForTest
        if (override != null) {
            override(context, noticeId)
            return
        }
        val _ = runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(noticeId))
        }
    }
}
