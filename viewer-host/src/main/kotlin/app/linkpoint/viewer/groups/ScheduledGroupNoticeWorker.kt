package app.linkpoint.viewer.groups

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.linkpoint.viewer.host.ViewerHostBridge

/**
 * WorkManager [Worker] that triggers due scheduled group notices.
 *
 * When a live connected session is active for the notice's account, dispatches immediately through
 * `ViewerSession.sendGroupNotice`; when offline, queues the notice for reconnect and posts a local
 * Android reminder notification without ever storing credentials or performing background logins.
 */
class ScheduledGroupNoticeWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : Worker(appContext, workerParams) {
    override fun doWork(): Result {
        val liveHost = ViewerHostBridge.hostOrNull(applicationContext)
        if (liveHost != null) {
            ViewerHostBridge.registerScheduledGroupNoticeHost(liveHost)
        }
        ViewerHostBridge.processDueScheduledGroupNotices(applicationContext)
        return Result.success()
    }
}
