package app.linkpoint.viewer.widgets

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.datastore.preferences.core.mutablePreferencesOf
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpAuditActor
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.viewer.EconomyWidgetSnapshot
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
class ConfigurableGlanceWidgetSuiteTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
    private class StubContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    @Test
    fun `WidgetInstancePrefs serializes and isolates per-instance Quick Actions and Economy settings`() {
        val instanceA = mutablePreferencesOf()
        val instanceB = mutablePreferencesOf()

        val configA = QuickActionsWidgetConfig(
            accountId = "agni_alice",
            pinnedRoutineIds = listOf("arrive_quietly", "photo_ready", "arrive_quietly"),
            pinnedLandmarks = listOf(
                CachedFavoriteLandmark(name = "Home | Skybox", regionName = "Sandbox\\East", x = 128, y = 64, z = 500),
                CachedFavoriteLandmark(name = "Beach", regionName = "Ahern", x = 999, y = -5, z = 99999),
            ),
            configured = true,
        )
        val configB = QuickActionsWidgetConfig(
            accountId = "agni_bob",
            pinnedRoutineIds = listOf("sleep_mode"),
            pinnedLandmarks = emptyList(),
            configured = true,
        )

        WidgetInstancePrefs.writeQuickActionsConfig(instanceA, configA)
        WidgetInstancePrefs.writeQuickActionsConfig(instanceB, configB)

        val readA = WidgetInstancePrefs.readQuickActionsConfig(instanceA)
        val readB = WidgetInstancePrefs.readQuickActionsConfig(instanceB)

        assertEquals("agni_alice", readA.accountId)
        assertEquals(listOf("arrive_quietly", "photo_ready"), readA.pinnedRoutineIds)
        assertEquals(2, readA.pinnedLandmarks.size)
        assertEquals("Home | Skybox", readA.pinnedLandmarks[0].name)
        assertEquals("Sandbox\\East", readA.pinnedLandmarks[0].regionName)
        assertEquals(255, readA.pinnedLandmarks[1].x)
        assertEquals(0, readA.pinnedLandmarks[1].y)
        assertEquals(4095, readA.pinnedLandmarks[1].z)
        assertTrue(readA.configured)

        // Instance B must remain completely isolated from instance A.
        assertEquals("agni_bob", readB.accountId)
        assertEquals(listOf("sleep_mode"), readB.pinnedRoutineIds)
        assertTrue(readB.pinnedLandmarks.isEmpty())

        // Economy widget per-instance isolation (including privacy redaction flag).
        val econA = mutablePreferencesOf()
        val econB = mutablePreferencesOf()
        WidgetInstancePrefs.writeEconomyConfig(
            econA,
            EconomyWidgetConfig(accountId = "agni_alice", accountLabel = "Alice", privacyRedacted = true, configured = true),
        )
        WidgetInstancePrefs.writeEconomyConfig(
            econB,
            EconomyWidgetConfig(accountId = "agni_bob", accountLabel = "Bob", privacyRedacted = false, configured = true),
        )

        val readEconA = WidgetInstancePrefs.readEconomyConfig(econA)
        val readEconB = WidgetInstancePrefs.readEconomyConfig(econB)
        assertEquals("agni_alice", readEconA.accountId)
        assertEquals("Alice", readEconA.accountLabel)
        assertTrue(readEconA.privacyRedacted)
        assertEquals("agni_bob", readEconB.accountId)
        assertFalse(readEconB.privacyRedacted)
    }

    @Test
    fun `QuickActionsWidgetConfig enforces 6-slot ceiling across routines and landmarks`() {
        val config = QuickActionsWidgetConfig(
            accountId = "agni_alice",
            pinnedRoutineIds = listOf("r1", "r2", "r3", "r4"),
            pinnedLandmarks = listOf(
                CachedFavoriteLandmark("L1", "Region1", 10, 20, 30),
                CachedFavoriteLandmark("L2", "Region2", 10, 20, 30),
                CachedFavoriteLandmark("L3", "Region3", 10, 20, 30),
                CachedFavoriteLandmark("L4", "Region4", 10, 20, 30),
            ),
            configured = true,
        ).normalized()

        assertEquals(WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS, config.totalSlotCount)
        assertEquals(4, config.pinnedRoutineIds.size)
        assertEquals(2, config.pinnedLandmarks.size)
    }

    @Test
    fun `mapEconomyWidgetPresentation masks values under privacy redaction and uses em-dash for unknown balance`() {
        val snapshot = EconomyWidgetSnapshot(
            accountKey = "agni_alice",
            accountLabel = "Alice",
            balanceLinden = 2_450,
            monthlySpentLinden = 600,
            monthlyCapLinden = 1_000,
            recentSpendLinden = 150,
            recentTransactionCount = 3,
        )

        val visible = mapEconomyWidgetPresentation(
            snapshot = snapshot,
            config = EconomyWidgetConfig(accountId = "agni_alice", privacyRedacted = false, configured = true),
            locale = Locale.US,
        )
        assertEquals("Alice", visible.accountLabel)
        assertEquals("L$ 2,450", visible.balanceDisplay)
        assertEquals("L$ 600 / L$ 1,000", visible.monthlyBudgetDisplay)
        assertEquals("L$ 150", visible.recentSpendDisplay)
        assertEquals(60, visible.budgetPercent)
        assertFalse(visible.isOverBudget)
        assertFalse(visible.isPrivacyRedacted)

        val redacted = mapEconomyWidgetPresentation(
            snapshot = snapshot.copy(monthlySpentLinden = 1_250),
            config = EconomyWidgetConfig(accountId = "agni_alice", privacyRedacted = true, configured = true),
            locale = Locale.US,
        )
        assertEquals(ECONOMY_REDACTED_MASK, redacted.balanceDisplay)
        assertEquals(ECONOMY_REDACTED_MASK, redacted.monthlyBudgetDisplay)
        assertEquals(ECONOMY_REDACTED_MASK, redacted.recentSpendDisplay)
        assertTrue(redacted.isPrivacyRedacted)
        assertTrue(redacted.isOverBudget)
        assertEquals(125, redacted.budgetPercent)

        val unknown = mapEconomyWidgetPresentation(
            snapshot = snapshot.copy(balanceLinden = null, monthlyCapLinden = 0),
            config = EconomyWidgetConfig(accountId = "agni_alice", privacyRedacted = false, configured = true),
            locale = Locale.US,
        )
        assertEquals(PRESENCE_UNKNOWN_PLACEHOLDER, unknown.balanceDisplay)
        assertNull(unknown.budgetPercent)
        assertFalse(unknown.hasMonthlyCap)
    }

    @Test
    fun `widget routine trigger enforces MCP kill switch and routine tool allowlist`() {
        val context = StubContext()
        val policy = McpPolicyController()
        val allowedRoutine = BuiltInRoutines.ALL.first()
        val disallowedRoutine = QuickRoutine(
            id = "bad_pay_routine",
            name = "Disallowed Pay",
            summary = "Should be blocked",
            icon = allowedRoutine.icon,
            steps = listOf(QuickRoutineStep(toolName = "pay_resident", label = "Pay")),
            isBuiltIn = false,
        )

        fun simulateControllerRun(routineId: String, triggerSource: String): Boolean {
            if (policy.killSwitchEngaged.value) {
                policy.recordAuditEvent(
                    actor = McpAuditActor.fromClientName(triggerSource),
                    event = app.linkpoint.core.mcp.McpAuditEvent.RoutineTriggerBlockedByKillSwitch(routineId = routineId),
                    decision = McpAuditDecision.KILLED,
                )
                return false
            }
            val routine = listOf(allowedRoutine, disallowedRoutine).firstOrNull { it.id == routineId } ?: return false
            if (routine.steps.any { !QuickRoutineRunner.isToolAllowedInRoutine(it.toolName) }) {
                return false
            }
            return true
        }

        // Allowed routine executes when kill switch is disengaged.
        assertTrue(
            performWidgetRoutineTrigger(
                context = context,
                routineId = allowedRoutine.id,
                hostAvailable = true,
                onRunRoutineFromTrigger = ::simulateControllerRun,
            ),
        )

        // Disallowed tool routine is blocked even when kill switch is disengaged.
        assertFalse(
            performWidgetRoutineTrigger(
                context = context,
                routineId = disallowedRoutine.id,
                hostAvailable = true,
                onRunRoutineFromTrigger = ::simulateControllerRun,
            ),
        )

        // Engaging MCP kill switch blocks widget-triggered routines and records a KILLED audit event.
        policy.triggerKillSwitch()
        assertFalse(
            performWidgetRoutineTrigger(
                context = context,
                routineId = allowedRoutine.id,
                hostAvailable = true,
                onRunRoutineFromTrigger = ::simulateControllerRun,
            ),
        )
        assertTrue(policy.auditLog.value.any { it.decision == McpAuditDecision.KILLED })
    }

    @Test
    fun `cold-start widget routine trigger launches MainActivity fallback intent and landmark creates SLURL intent`() {
        val context = RuntimeEnvironment.getApplication()
        var launchedIntent: Intent? = null

        assertFalse(
            performWidgetRoutineTrigger(
                context = context,
                routineId = "arrive_quietly",
                hostAvailable = false,
                onRunRoutineFromTrigger = { _, _ -> true },
                onLaunchFallbackActivity = { _, intent -> launchedIntent = intent },
            ),
        )
        assertNotNull(launchedIntent)
        assertEquals("arrive_quietly", QuickActionsWidgetDeepLink.parseRoutineId(launchedIntent))
        QuickActionsWidgetDeepLink.clearFromIntent(launchedIntent)
        assertNull(QuickActionsWidgetDeepLink.parseRoutineId(launchedIntent))

        val landmark = CachedFavoriteLandmark(
            name = "Sandbox Plaza",
            regionName = "Sandbox Cordova",
            x = 128,
            y = 140,
            z = 26,
        )
        val teleportIntent = QuickActionsWidgetDeepLink.createLandmarkTeleportIntent(context, landmark)
        assertNotNull(teleportIntent)
        assertEquals(Intent.ACTION_VIEW, teleportIntent?.action)
        assertEquals("secondlife://Sandbox%20Cordova/128/140/26", teleportIntent?.dataString)
    }

    @Test
    fun `AndroidManifest and widget XML metadata register reconfigurable Quick Actions and Economy widgets`() {
        val manifestFile = resolveAppFile("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifestFile.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)

        val receiverNames = mutableSetOf<String>()
        val receivers = doc.getElementsByTagName("receiver")
        for (i in 0 until receivers.length) {
            receivers.item(i).attributes?.getNamedItem("android:name")?.nodeValue?.let { receiverNames += it }
        }
        assertTrue("PresenceGlanceWidgetReceiver must remain registered", "app.linkpoint.viewer.widgets.PresenceGlanceWidgetReceiver" in receiverNames)
        assertTrue("QuickActionsGlanceWidgetReceiver must be registered", "app.linkpoint.viewer.widgets.QuickActionsGlanceWidgetReceiver" in receiverNames)
        assertTrue("EconomyGlanceWidgetReceiver must be registered", "app.linkpoint.viewer.widgets.EconomyGlanceWidgetReceiver" in receiverNames)

        val activityNames = mutableSetOf<String>()
        val activities = doc.getElementsByTagName("activity")
        for (i in 0 until activities.length) {
            activities.item(i).attributes?.getNamedItem("android:name")?.nodeValue?.let { activityNames += it }
        }
        assertTrue("WidgetConfigActivity must be registered", "app.linkpoint.viewer.widgets.WidgetConfigActivity" in activityNames)

        val xmlFiles = listOf(
            "src/main/res/xml/quick_actions_widget_info.xml",
            "src/main/res/xml-v31/quick_actions_widget_info.xml",
            "src/main/res/xml/economy_widget_info.xml",
            "src/main/res/xml-v31/economy_widget_info.xml",
        )
        for (path in xmlFiles) {
            val file = resolveAppFile(path)
            assertTrue("$path must exist", file.isFile)
            val text = file.readText()
            assertTrue("$path must declare android:configure", text.contains("""android:configure="app.linkpoint.viewer.widgets.WidgetConfigActivity""""))
            assertTrue("$path must declare reconfigurable feature", text.contains("""android:widgetFeatures="reconfigurable""""))
            assertTrue("$path must be push-only (updatePeriodMillis=\"0\")", text.contains("""android:updatePeriodMillis="0""""))
        }

        assertEquals(
            ConfigurableWidgetKind.QUICK_ACTIONS,
            ConfigurableWidgetKind.fromProviderClassName("app.linkpoint.viewer.widgets.QuickActionsGlanceWidgetReceiver"),
        )
        assertEquals(
            ConfigurableWidgetKind.ECONOMY,
            ConfigurableWidgetKind.fromProviderClassName("app.linkpoint.viewer.widgets.EconomyGlanceWidgetReceiver"),
        )
    }

    @Test
    fun `widget palettes meet WCAG AA and AAA contrast across light, dark, and Material You themes`() {
        val keys = listOf("cobalt", Palettes.MATERIAL_YOU_KEY)
        for (key in keys) {
            for (dark in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    val palette = PresenceWidgetColors.resolve(
                        paletteKey = key,
                        highContrast = highContrast,
                        colorVisionMode = ColorVisionMode.OFF,
                        systemDarkTheme = dark,
                    )
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    for ((label, fg, bg) in palette.textContrastPairs) {
                        val ratio = ColorContrast.contrastRatio(fg, bg)
                        assertTrue(
                            "$key (dark=$dark, hc=$highContrast) $label contrast $ratio < $textFloor",
                            ratio >= textFloor,
                        )
                    }
                    for ((label, border, surface) in palette.boundaryContrastPairs) {
                        val ratio = ColorContrast.contrastRatio(border, surface)
                        assertTrue(
                            "$key (dark=$dark, hc=$highContrast) $label contrast $ratio < $chromeFloor",
                            ratio >= chromeFloor,
                        )
                    }
                }
            }
        }
    }

    private fun resolveAppFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("app/$relativePath"))
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }
}
