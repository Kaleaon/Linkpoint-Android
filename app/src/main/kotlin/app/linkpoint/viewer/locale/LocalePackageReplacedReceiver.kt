package app.linkpoint.viewer.locale

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.linkpoint.viewer.LocaleRefreshCoordinator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.coroutineContext

/**
 * Refreshes localized Android system surfaces (notification channels, Glance widgets, Quick
 * Settings tiles, and cached system labels) after an app update delivers updated translations,
 * without eagerly initializing `ViewerHost`.
 *
 * Uses [goAsync] and a bounded [Dispatchers.IO] coroutine so notification channel, widget,
 * tile, and shortcut IPCs never block the Main thread.
 */
class LocalePackageReplacedReceiver internal constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val timeoutMs: Long,
    private val beginAsync: (LocalePackageReplacedReceiver) -> (() -> Unit)?,
    private val workHandler: suspend (Context) -> Unit,
) : BroadcastReceiver() {

    constructor() : this(
        ioDispatcher = Dispatchers.IO,
        timeoutMs = DEFAULT_TIMEOUT_MS,
        beginAsync = { receiver ->
            val pendingResult: PendingResult? = receiver.goAsync()
            pendingResult?.let { pending -> { pending.finish() } }
        },
        workHandler = ::handlePackageReplacedWork,
    )

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val appContext = context.applicationContext ?: context
        val finishPendingResult = beginAsync(this)
        try {
            val job = receiverScope.launch(ioDispatcher, CoroutineStart.LAZY) {
                try {
                    withTimeout(timeoutMs) {
                        workHandler(appContext)
                    }
                } catch (_: Throwable) {
                    // Prevent uncaught exceptions or timeouts from crashing the process;
                    // pendingResult.finish() still runs in finally below.
                } finally {
                    finishPendingResult?.invoke()
                }
            }
            val _ = activeJobs.add(job)
            val _ = job.invokeOnCompletion {
                val _ = activeJobs.remove(job)
            }
            val _ = job.start()
        } catch (_: Throwable) {
            finishPendingResult?.invoke()
        }
    }

    companion object {
        internal const val DEFAULT_TIMEOUT_MS = 8_000L

        private val receiverScope = CoroutineScope(SupervisorJob())
        private val activeJobs = CopyOnWriteArrayList<Job>()

        internal suspend fun awaitPendingWorkForTesting() {
            while (true) {
                val snapshot = buildList { for (job in activeJobs) add(job) }
                if (snapshot.isEmpty()) return
                for (job in snapshot) {
                    job.join()
                }
            }
        }

        internal suspend fun handlePackageReplacedWork(context: Context) {
            coroutineContext.ensureActive()
            val localizedContext = AppLocaleController.wrapContext(context)
            LocaleRefreshCoordinator.refresh(localizedContext)
        }
    }
}
