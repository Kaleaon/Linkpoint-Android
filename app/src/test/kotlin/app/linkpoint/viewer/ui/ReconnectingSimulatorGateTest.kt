package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.sim.LocalGridServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class ReconnectingSimulatorGateTest {

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
            File("../app/src/main/kotlin/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun readResFile(relativePath: String): String {
        val candidates = listOf(
            File("src/main/res/$relativePath"),
            File("app/src/main/res/$relativePath"),
            File("../app/src/main/res/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun runConnectedSessionActionSkipsAndReportsWhenSessionIsNotConnected() {
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            assertFalse(session.isConnected())

            val reported = mutableListOf<String>()
            var executed = false
            val msg = "Reconnecting to simulator. Please wait until connected."

            val balanceOk = runConnectedSessionAction(session, msg, reported::add) {
                executed = true
                session.refreshBalance()
            }
            val contentsOk = runConnectedSessionAction(session, msg, reported::add) {
                executed = true
                session.requestTaskInventory(42L)
            }
            val scriptOk = runConnectedSessionAction(session, msg, reported::add) {
                executed = true
                session.setScriptRunning(UUID.randomUUID(), UUID.randomUUID(), false)
            }
            val estateOk = runConnectedSessionAction(session, msg, reported::add) {
                executed = true
                session.reclaimCurrentParcel()
            }

            assertFalse(balanceOk)
            assertFalse(contentsOk)
            assertFalse(scriptOk)
            assertFalse(estateOk)
            assertFalse("Action body must not run while not connected", executed)
            assertEquals(listOf(msg, msg, msg, msg), reported)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun runConnectedSessionActionRunsWhenConnectedAndCatchesDisconnectRaceCondition() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-reconnect-gate-test").toFile()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Gate Tester", "local", deviceId = "dev-gate"))
                session.connect(login)
                assertTrue(session.isConnected())

                // Normal connected dispatch succeeds without reporting disconnected status.
                var status: String? = null
                var optimisticRunning = true
                val succeeded = runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = "Disconnected",
                    onDisconnected = { status = it },
                ) {
                    session.refreshBalance()
                }
                assertTrue(succeeded)
                assertNull(status)

                // Race condition: socket drops mid-action and requireConnected() throws IllegalStateException.
                val raceResult = runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = "Reconnecting to simulator. Please wait until connected.",
                    onDisconnected = { status = it },
                ) {
                    throw IllegalStateException("Not connected to Second Life")
                }
                if (raceResult) {
                    optimisticRunning = false
                }
                assertFalse(raceResult)
                assertTrue("Optimistic UI state must not mutate when dispatch fails", optimisticRunning)
                assertEquals("Reconnecting to simulator. Please wait until connected.", status)

                // CancellationException must propagate for structured concurrency.
                var cancellationPropagated = false
                try {
                    val _ = runConnectedSessionAction(session, "Disconnected", { status = it }) {
                        throw CancellationException("Cancelled")
                    }
                } catch (_: CancellationException) {
                    cancellationPropagated = true
                }
                assertTrue("CancellationException must be rethrown", cancellationPropagated)

                session.logout()
            }
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun rootAndBalanceDialogGateRefreshBalanceWhileKeepingCachedDialogOpenable() {
        val root = readAppSource("app/linkpoint/viewer/ui/Root.kt")
        val paymentModal = readAppSource("app/linkpoint/viewer/ui/LindenPaymentModal.kt")

        assertTrue(
            "Root.kt must derive isConnected from ConnectionState.CONNECTED",
            root.contains("val isConnected = state == ConnectionState.CONNECTED"),
        )
        assertTrue(
            "Root.kt onOpenBalancePill must guard session.refreshBalance() with runConnectedSessionAction",
            root.contains("if (isConnected) {\n                            val _ = runConnectedSessionAction(session) {\n                                session.refreshBalance()"),
        )
        assertTrue(
            "Root.kt onOpenBalancePill must still open BalanceAndPaymentsDialog",
            root.contains("showBalanceDialog = true"),
        )
        assertTrue(
            "BalanceAndPaymentsDialog must collect session.state",
            paymentModal.contains("val sessionState by session.state.collectAsState()"),
        )
        assertTrue(
            "BalanceAndPaymentsDialog must gate its refresh button on isConnected",
            paymentModal.contains("enabled = isConnected,"),
        )
    }

    @Test
    fun buildStudioSheetGatesSimulatorControlsAndShowsReconnectingBanner() {
        val buildStudio = readAppSource("app/linkpoint/viewer/ui/BuildStudioSheet.kt")

        assertTrue(
            "BuildStudioSheet must collect session.state",
            buildStudio.contains("val sessionState by session.state.collectAsState()"),
        )
        assertTrue(
            "BuildStudioSheet must derive isConnected",
            buildStudio.contains("val isConnected = sessionState == ConnectionState.CONNECTED"),
        )
        assertTrue(
            "BuildStudioSheet must show SimulatorReconnectingBanner when disconnected",
            buildStudio.contains("SimulatorReconnectingBanner(testTag = \"build_reconnecting_banner\")"),
        )
        assertTrue(
            "BuildStudioSheet must disable contents_retry when disconnected",
            buildStudio.contains("enabled = isConnected,") && buildStudio.contains(".testTag(\"contents_retry\")"),
        )
        assertTrue(
            "BuildStudioSheet must route simulator calls through runConnectedSessionAction",
            buildStudio.contains("runConnectedSessionAction("),
        )
        assertTrue(
            "BuildStudioPbrSection must gate controlsEnabled on isConnected",
            buildStudio.contains("isConnected && BuildStudioTextureLogic.canCommitPbrEdit("),
        )
    }

    @Test
    fun lslScriptEditorDialogGatesActionsAndAvoidsOptimisticRunningMutationOnFailure() {
        val lslEditor = readAppSource("app/linkpoint/viewer/ui/LslScriptEditorDialog.kt")

        assertTrue(
            "LslScriptEditorDialog must collect host.session.state",
            lslEditor.contains("val sessionState by host.session.state.collectAsState()"),
        )
        assertTrue(
            "LslScriptEditorDialog must show SimulatorReconnectingBanner when disconnected",
            lslEditor.contains("testTag = \"lsl_reconnecting_banner\""),
        )
        assertTrue(
            "LslScriptEditorDialog must guard queryScriptRunning in LaunchedEffect",
            lslEditor.contains("val _ = runConnectedSessionAction(host.session) {\n                host.session.queryScriptRunning(objectId, itemId)"),
        )
        assertTrue(
            "LslScriptEditorDialog must gate Save & Compile on isConnected",
            lslEditor.contains("enabled = isConnected && !saving && !loading,"),
        )
        val runningToggleBlock = lslEditor.substringAfter("selected = running,").substringBefore("leadingIcon =")
        assertTrue(
            "Running chip must be disabled when !isConnected",
            runningToggleBlock.contains("enabled = isConnected,"),
        )
        assertTrue(
            "Running state must only mutate after runConnectedSessionAction succeeds",
            runningToggleBlock.indexOf("runConnectedSessionAction(") < runningToggleBlock.indexOf("running = next"),
        )
    }

    @Test
    fun estateToolsSectionGatesSimulatorActionsAndKeepsBroadcastInputActive() {
        val estate = readAppSource("app/linkpoint/viewer/ui/EstateToolsSection.kt")
        val stringsShell = readResFile("values/strings_shell.xml")

        assertTrue(
            "EstateToolsSection must collect host.session.state",
            estate.contains("val sessionState by host.session.state.collectAsState()"),
        )
        assertTrue(
            "EstateToolsSection must show SimulatorReconnectingBanner when disconnected",
            estate.contains("SimulatorReconnectingBanner(testTag = \"estate_reconnecting_banner\")"),
        )
        assertTrue(
            "EstateToolsSection must gate broadcast button on isConnected && broadcastMsg.isNotBlank()",
            estate.contains("enabled = isConnected && broadcastMsg.isNotBlank(),"),
        )
        assertTrue(
            "EstateToolsSection must gate confirmation dialog confirmButton on isConnected",
            estate.contains("val confirmEnabled = isConnected && (act != \"BUY_PASS\" || passValidation is ParcelPurchaseValidationResult.Valid)"),
        )
        assertTrue(
            "EstateToolsSection must route simulator actions through runConnectedSessionAction",
            estate.contains("runConnectedSessionAction(host.session, disconnectedMsg, onStatus)"),
        )
        assertTrue(
            "strings_shell.xml must define shell_reconnecting_simulator_notice",
            stringsShell.contains("name=\"shell_reconnecting_simulator_notice\""),
        )
        assertTrue(
            "strings_shell.xml must define shell_reconnecting_action_unavailable",
            stringsShell.contains("name=\"shell_reconnecting_action_unavailable\""),
        )
    }
}
