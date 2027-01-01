package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import kotlinx.coroutines.Dispatchers
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Shared Robolectric test factory for creating deterministic [Prefs] and [ViewerHost]
 * instances inside extracted library and feature modules without depending on `:app` or
 * `TestLinkpointApp`.
 */
object TestViewerHostFactory {
    private fun generateAes256Key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    fun createPrefs(
        context: Context,
        tierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
        prefsName: String = Prefs.PREFS_NAME,
    ): Prefs {
        val sp = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val secretsKey = generateAes256Key()
        val secrets = SecretStore(sp, alias = "test_viewer_host_secrets") { secretsKey }
        return Prefs(
            context = context,
            deviceTierDefaults = tierDefaults,
            secrets = secrets,
        )
    }

    fun createHost(
        app: Application,
        prefs: Prefs = createPrefs(app),
    ): ViewerHost {
        val outboxKey = generateAes256Key()
        return ViewerHost(app = app, prefs = prefs).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
            offlineOutboxStore = OfflineOutboxStore(
                rootDir = File(app.filesDir, "offline_outbox"),
                keyProvider = { outboxKey },
            )
        }
    }
}
