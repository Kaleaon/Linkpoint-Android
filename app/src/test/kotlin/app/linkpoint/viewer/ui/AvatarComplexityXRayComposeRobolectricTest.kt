package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AvatarComplexityXRayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.session.scene.clear()
        app.host.updateNearbyAvatarComplexity(emptyMap())
        app.host.setComplexityXRayEnabled(false)
    }

    @Test
    fun projectedOverlayIsNonInteractiveWhenXRayOffAndClickableWhenXRayOn() {
        val avatarId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val label = ProjectedWorldLabel(
            localId = 42L,
            kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
            text = "Heavy Guest",
            secondaryText = "8.2m",
            textColorArgb = 0xFFFFFFFF.toInt(),
            screenX = 120f,
            screenY = 120f,
            distanceMeters = 8.2f,
            avatarFullId = avatarId,
            arcScore = 142_000,
            complexitySeverity = AvatarComplexitySeverity.OVER_LIMIT,
            isJellyDoll = false,
        )
        val labelsFlow = MutableStateFlow(listOf(label))
        var xrayEnabled by mutableStateOf(false)
        var selected: ProjectedWorldLabel? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.requireByKey("noir")) {
                Box(modifier = Modifier.size(300.dp)) {
                    ProjectedWorldLabelOverlay(
                        labelsFlow = labelsFlow,
                        visible = true,
                        allowAvatarNames = true,
                        complexityXRayEnabled = xrayEnabled,
                        onSelectXRayAvatar = { selected = it },
                    )
                }
            }
        }

        // X-Ray off: no interactive badge node should exist.
        composeRule.onNodeWithTag("world_xray_arc_badge_$avatarId").assertDoesNotExist()

        // Toggle X-Ray on: interactive badge appears and triggers callback on tap.
        composeRule.runOnIdle { xrayEnabled = true }

        composeRule.onNodeWithTag("world_xray_arc_badge_$avatarId").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(label, selected)
        }
    }

    @Test
    fun worldActionSheetExposesTopLevelOneTapTriageWhenComplexityReportPresent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val avatarObj = SimObject(
            localId = 77L,
            fullId = targetId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
        )
        val report = AvatarComplexityReport(
            avatarId = targetId,
            localId = 77L,
            score = 168_000,
            attachmentCount = 9,
            triangleEstimate = 58_000,
            isJellyDoll = false,
        )
        val hit = PickHit(
            obj = avatarObj,
            distance = 6.5f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = -1,
            uv = Vec3.ZERO,
            isAvatar = true,
            fullId = targetId,
        )
        app.host.setAvatarOverride(targetId, AvatarRenderOverride.AUTO)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.requireByKey("noir")) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = report,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        // Top-level triage section and controls are immediately present without expanding any accordion.
        composeRule.onNodeWithTag("world_action_arc_triage_section").assertExists()
        composeRule.onNodeWithTag("world_action_triage_derender_temp").assertExists()
        composeRule.onNodeWithTag("world_action_accordion_render_override").assertDoesNotExist()
        composeRule.onNodeWithTag("avatar_override_always_jellydoll").performScrollTo().performClick()

        composeRule.runOnIdle {
            assertEquals(AvatarRenderOverride.ALWAYS_JELLYDOLL, app.host.avatarOverrides.value[targetId])
        }
    }

    @Test
    fun radarAvatarCardShowsLiveArcBadgeAndInlineJellyDollToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val heavyId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val report = AvatarComplexityReport(
            avatarId = heavyId,
            localId = 88L,
            score = 154_000,
            attachmentCount = 7,
            triangleEstimate = 48_000,
            isJellyDoll = false,
        )
        app.host.setAvatarOverride(heavyId, AvatarRenderOverride.AUTO)
        app.host.updateNearbyAvatarComplexity(mapOf(heavyId to report))

        val nearbyField = app.host.session::class.java.getDeclaredField("_nearby")
        nearbyField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val nearbyFlow = nearbyField.get(app.host.session) as MutableStateFlow<List<NearbyAvatar>>
        nearbyFlow.value = listOf(
            NearbyAvatar(
                id = heavyId,
                name = "Lag Monster",
                x = 132,
                y = 128,
                z = 25,
                distance = 4.0,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.requireByKey("noir")) {
                RadarScreen(host = app.host)
            }
        }

        composeRule.onNodeWithTag("radar_filter_heavy").assertExists()
        composeRule.onNodeWithTag("radar_arc_badge_$heavyId", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("radar_jellydoll_toggle_$heavyId").assertExists().performClick()

        composeRule.runOnIdle {
            assertEquals(AvatarRenderOverride.ALWAYS_JELLYDOLL, app.host.avatarOverrides.value[heavyId])
        }
        assertTrue(app.host.nearbyAvatarComplexity.value.containsKey(heavyId))
    }
}
