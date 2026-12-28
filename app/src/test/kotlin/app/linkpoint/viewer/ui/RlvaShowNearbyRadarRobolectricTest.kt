package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class RlvaShowNearbyRadarRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    private fun applyRlvaCommand(app: TestLinkpointApp, objectId: UUID, command: String) {
        app.host.setRlvaEnabled(true)
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(objectId, "RlvaRadarCollar", command)
        setSessionFlow(app.host.session, "_rlvaRestrictions", app.host.session.rlva.activeRestrictions())
    }

    @Test
    fun showNearbyRestrictionHidesAvatarCountRadarBlipsAndAvatarListAndRestoresOnLift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collarId = UUID.randomUUID()
        val alice = NearbyAvatar(
            id = UUID(0L, 9201L),
            name = "Alice Resident",
            x = 132,
            y = 128,
            z = 25,
            distance = 4.0,
        )
        val bob = NearbyAvatar(
            id = UUID(0L, 9202L),
            name = "Bob Resident",
            x = 140,
            y = 128,
            z = 25,
            distance = 12.0,
        )
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(app.host.session, "_nearby", listOf(alice, bob))
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(360.dp).height(600.dp)) {
                    RadarScreen(app.host)
                }
            }
        }
        composeRule.waitForIdle()

        // Unrestricted: census count, nearest avatar readout, and avatar list rows are visible.
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("2 avatars", substring = true)
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("4m", substring = true)
        val _ = composeRule.onNodeWithTag("radar_row_${alice.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("radar_row_${bob.id}").assertIsDisplayed()

        // Activate @shownearby=n: count, radar blips/nearest readout, and avatar rows are hidden.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=n")
        }
        composeRule.waitForIdle()

        assertFalse(app.host.session.rlva.canShowNearby())
        assertEquals(0, composeRule.onAllNodesWithTag("radar_census_header").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("radar_nearby_restricted_notice").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("radar_row_${alice.id}").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("radar_row_${bob.id}").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("radar_nearest_readout").assertTextContains("none", substring = true, ignoreCase = true)

        // Release @shownearby=y: count, radar readout, and avatar rows are restored.
        composeRule.runOnUiThread {
            applyRlvaCommand(app, collarId, "@shownearby=y")
        }
        composeRule.waitForIdle()

        assertTrue(app.host.session.rlva.canShowNearby())
        val _ = composeRule.onNodeWithTag("radar_census_header").assertTextContains("2 avatars", substring = true)
        val _ = composeRule.onNodeWithTag("radar_row_${alice.id}").assertIsDisplayed()
    }
}
