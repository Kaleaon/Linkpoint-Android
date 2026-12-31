package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NearbyCountLeafIsolationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setNearby(
        session: ViewerSession,
        avatars: List<NearbyAvatar>,
    ) {
        val field = ViewerSession::class.java.getDeclaredField("_nearby")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<NearbyAvatar>>).value = avatars
    }

    private fun avatar(
        id: UUID,
        name: String,
        distance: Double,
    ): NearbyAvatar = NearbyAvatar(
        id = id,
        name = name,
        x = 130,
        y = 128,
        z = 25,
        distance = distance,
    )

    @Test
    fun peopleHubScreen_updatesNearbyTabCountSuffixWhenAvatarsEnterAndLeave() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val aliceId = UUID.fromString("00000000-0000-0000-0000-000000000801")
        val bobId = UUID.fromString("00000000-0000-0000-0000-000000000802")

        try {
            setNearby(session, listOf(avatar(aliceId, "Alice", distance = 6.0)))
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PeopleHubScreen(app.host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby")
                .assertExists()
                .assertTextContains("(1)", substring = true)

            setNearby(
                session,
                listOf(
                    avatar(aliceId, "Alice", distance = 8.0),
                    avatar(bobId, "Bob", distance = 12.0),
                ),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby")
                .assertTextContains("(2)", substring = true)

            setNearby(session, emptyList())
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby")
                .assertExists()
        } finally {
            setNearby(session, emptyList())
        }
    }

    @Test
    fun nonWorldDetailSidePane_chatDisplaysNearbyCountAndUpdatesImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val aliceId = UUID.fromString("00000000-0000-0000-0000-000000000901")
        val bobId = UUID.fromString("00000000-0000-0000-0000-000000000902")

        try {
            setNearby(session, listOf(avatar(aliceId, "Alice", distance = 5.0)))
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NonWorldDetailSidePane(
                        host = app.host,
                        destination = NavDestination.CHAT,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("non_world_detail_summary")
                .assertExists()
                .assertTextContains("1 nearby", substring = true)

            setNearby(
                session,
                listOf(
                    avatar(aliceId, "Alice", distance = 7.0),
                    avatar(bobId, "Bob", distance = 14.0),
                ),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("non_world_detail_summary")
                .assertTextContains("2 nearby", substring = true)
        } finally {
            setNearby(session, emptyList())
        }
    }

    @Test
    fun nonWorldDetailSidePane_inventoryIgnoresNearbyUpdatesAndRendersRegionSummary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val aliceId = UUID.fromString("00000000-0000-0000-0000-000000000951")
        val bobId = UUID.fromString("00000000-0000-0000-0000-000000000952")
        var hostCompositions = 0

        try {
            setNearby(session, emptyList())
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    hostCompositions++
                    NonWorldDetailSidePane(
                        host = app.host,
                        destination = NavDestination.INVENTORY,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            composeRule.waitForIdle()

            val baselineCompositions = hostCompositions
            val _ = composeRule.onNodeWithTag("non_world_detail_summary")
                .assertExists()
                .assertTextContains("—", substring = true)

            repeat(5) { step ->
                setNearby(
                    session,
                    listOf(
                        avatar(aliceId, "Alice", distance = 5.0 + step),
                        avatar(bobId, "Bob", distance = 12.0 + step),
                    ),
                )
                composeRule.waitForIdle()
            }

            assertEquals(
                "NonWorldDetailSidePane host on INVENTORY must not recompose when nearby emits",
                baselineCompositions,
                hostCompositions,
            )
            val _ = composeRule.onNodeWithTag("non_world_detail_summary")
                .assertTextContains("—", substring = true)
        } finally {
            setNearby(session, emptyList())
        }
    }
}
