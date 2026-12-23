package app.linkpoint.viewer.locale

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.linkpoint.viewer.AsyncBroadcastReceiverRunner
import app.linkpoint.viewer.LocaleRefreshCoordinator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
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
        runner.launchBounded(
            dispatcher = ioDispatcher,
            timeoutMs = timeoutMs,
            finishPendingResult = beginAsync(this),
        ) {
            workHandler(appContext)
        }
    }

    companion object {
        internal const val DEFAULT_TIMEOUT_MS = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS

        private val runner = AsyncBroadcastReceiverRunner()

        internal suspend fun awaitPendingWorkForTesting() {
            runner.awaitPendingWorkForTesting()
        }

        internal suspend fun handlePackageReplacedWork(context: Context) {
            coroutineContext.ensureActive()
            val localizedContext = AppLocaleController.wrapContext(context)
            LocaleRefreshCoordinator.refresh(localizedContext)
        }
    }
}
