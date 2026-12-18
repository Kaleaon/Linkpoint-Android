package app.linkpoint.wear.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.wear.data.WearCommandSender
import app.linkpoint.wear.data.WearPresenceStore

/**
 * Main Wear OS companion launcher activity hosting [WearCompanionScreen].
 */
class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val _ = WearPresenceStore.read(this)
        WearPresenceStore.hydrateFromDataClient(this)
        WearCommandSender.sendAsync(this, WearCommand.RequestSync) { }

        setContent {
            val snapshot by WearPresenceStore.snapshot.collectAsStateWithLifecycle()
            WearCompanionScreen(
                snapshot = snapshot,
                onCommand = { command -> WearCommandSender.send(this, command) },
            )
        }
    }
}
