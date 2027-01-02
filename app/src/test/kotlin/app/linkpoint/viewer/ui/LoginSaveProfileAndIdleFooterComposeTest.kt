package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LoginSaveProfileAndIdleFooterComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun saveProfileButtonPersistsAccountSelectsItInDropdownAndDoesNotInvokeLogin() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Enter a resident name and tap Save Profile without logging in.
        val _ = composeRule.onNodeWithTag("login_name_input").performScrollTo()
        composeRule.onNodeWithTag("login_name_input").performTextReplacement("Ruth Resident")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_secondary_options_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_save_profile_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Persisted in host.savedAccounts with lastLoginMs == 0L and login was never started.
        assertEquals(1, host.savedAccounts.value.size)
        val saved = host.savedAccounts.value.single()
        assertEquals(Grid.AGNI.key, saved.gridKey)
        assertEquals("Ruth Resident", saved.residentName)
        assertEquals(0L, saved.lastLoginMs)
        assertEquals(LoginUi.Idle, host.loginUi.value)

        // Immediately selectable in LoginSavedAccountsSection and shows confirmation feedback.
        val _ = composeRule.onNodeWithTag("login_saved_accounts_selector")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Ruth Resident · ${Grid.AGNI.label}")
        val _ = composeRule.onNodeWithTag("login_save_profile_feedback")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(
                app.getString(R.string.shell_login_save_profile_saved, "Ruth Resident", Grid.AGNI.label),
            )
    }

    @Test
    fun saveProfileWithBlankNameShowsValidationMessageAndDoesNotPersist() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_secondary_options_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_save_profile_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(host.savedAccounts.value.isEmpty())
        val _ = composeRule.onNodeWithTag("login_save_profile_feedback")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.shell_login_save_profile_name_required))
    }

    @Test
    fun idleStatusFooterShowsLastSessionAndHidesOnLoginFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lastLoginMs = 1_700_000_500_000L
        host.savedAccounts.value = host.prefs.upsertSavedAccount(
            SavedAccountProfile(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Ruth Resident",
                startLocation = "last",
                lastLoginMs = lastLoginMs,
            ),
        )
        host.prefs.saveRecentTeleportLocations(
            Grid.AGNI.key,
            listOf(
                TeleportHistoryEntry(
                    regionName = "Da Boom",
                    regionHandle = 0L,
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    timestampMs = lastLoginMs,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Idle state renders last grid, region, and static disclosures below.
        val _ = composeRule.onNodeWithTag("login_idle_status_footer")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(Grid.AGNI.label, substring = true)
            .assertTextContains("Da Boom", substring = true)
        val _ = composeRule.onNodeWithTag("login_linden_disclosure")
            .performScrollTo()
            .assertIsDisplayed()

        // Failed state hides the idle status footer while rendering LoginFailedErrorCard.
        composeRule.runOnIdle {
            host.loginUi.value = LoginUi.Failed(
                message = "Invalid password",
                code = "bad_credentials",
                typedReason = LoginFailureReason.BadCredentials,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("login_idle_status_footer").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("login_error_alert")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_linden_disclosure")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
