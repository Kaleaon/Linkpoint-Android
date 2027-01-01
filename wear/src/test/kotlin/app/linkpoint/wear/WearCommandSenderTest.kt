package app.linkpoint.wear

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.wear.data.WearCommandFailureReason
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.data.WearCommandSender
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Node
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class WearCommandSenderTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WearCommandSender.resetForTesting()
    }

    @After
    fun tearDown() {
        WearCommandSender.resetForTesting()
    }

    @Test
    fun `returns Sent when connected node exists and MessageClient succeeds`() = runTest {
        val sentPaths = mutableListOf<Pair<String, String>>()
        WearCommandSender.connectedNodesTaskProvider = {
            Tasks.forResult(listOf(FakeNode(id = "phone-1", displayName = "Pixel")))
        }
        WearCommandSender.sendMessageTaskProvider = { _, nodeId, path, _ ->
            sentPaths += nodeId to path
            Tasks.forResult(42)
        }

        val result = WearCommandSender.send(context, WearCommand.ToggleVoiceMute)

        assertEquals(WearCommandResult.Sent, result)
        assertEquals(listOf("phone-1" to WearCommand.ToggleVoiceMute.toPathAndPayload().first), sentPaths)
    }

    @Test
    fun `returns NoConnectedPhone when NodeClient returns zero nodes`() = runTest {
        var sendInvocations = 0
        WearCommandSender.connectedNodesTaskProvider = { Tasks.forResult(emptyList()) }
        WearCommandSender.sendMessageTaskProvider = { _, _, _, _ ->
            sendInvocations++
            Tasks.forResult(1)
        }

        val result = WearCommandSender.send(context, WearCommand.RequestSync)

        assertEquals(WearCommandResult.NoConnectedPhone, result)
        assertEquals(0, sendInvocations)
    }

    @Test
    fun `returns Failed when NodeClient query fails`() = runTest {
        WearCommandSender.connectedNodesTaskProvider = {
            Tasks.forException(IOException("Play Services unavailable"))
        }

        val result = WearCommandSender.send(context, WearCommand.ToggleAway)

        assertTrue("Expected Failed, got $result", result is WearCommandResult.Failed)
        assertEquals(
            WearCommandFailureReason.NODE_QUERY_FAILED,
            (result as WearCommandResult.Failed).reason,
        )
    }

    @Test
    fun `returns Failed when MessageClient fails for all connected nodes`() = runTest {
        WearCommandSender.connectedNodesTaskProvider = {
            Tasks.forResult(listOf(FakeNode(id = "phone-1", displayName = "Pixel")))
        }
        WearCommandSender.sendMessageTaskProvider = { _, _, _, _ ->
            Tasks.forException(IOException("Bluetooth link lost"))
        }

        val result = WearCommandSender.send(context, WearCommand.TeleportHome)

        assertTrue("Expected Failed, got $result", result is WearCommandResult.Failed)
        assertEquals(
            WearCommandFailureReason.SEND_FAILED,
            (result as WearCommandResult.Failed).reason,
        )
    }

    @Test
    fun `returns Sent when at least one of multiple connected nodes succeeds`() = runTest {
        WearCommandSender.connectedNodesTaskProvider = {
            Tasks.forResult(
                listOf(
                    FakeNode(id = "phone-1", displayName = "Pixel A"),
                    FakeNode(id = "phone-2", displayName = "Pixel B"),
                ),
            )
        }
        WearCommandSender.sendMessageTaskProvider = { _, nodeId, _, _ ->
            if (nodeId == "phone-1") {
                Tasks.forException(IOException("Unreachable"))
            } else {
                Tasks.forResult(7)
            }
        }

        val result = WearCommandSender.send(context, WearCommand.ToggleAway)

        assertEquals(WearCommandResult.Sent, result)
    }

    @Test
    fun `returns Failed with CANCELED when NodeClient task is canceled`() = runTest {
        WearCommandSender.connectedNodesTaskProvider = {
            Tasks.forCanceled()
        }

        val result = WearCommandSender.send(context, WearCommand.ToggleAway)

        assertTrue("Expected Failed, got $result", result is WearCommandResult.Failed)
        assertEquals(
            WearCommandFailureReason.CANCELED,
            (result as WearCommandResult.Failed).reason,
        )
    }

    private class FakeNode(
        private val id: String,
        private val displayName: String,
        private val nearby: Boolean = true,
    ) : Node {
        override fun getId(): String = id

        override fun getDisplayName(): String = displayName

        override fun isNearby(): Boolean = nearby
    }
}
