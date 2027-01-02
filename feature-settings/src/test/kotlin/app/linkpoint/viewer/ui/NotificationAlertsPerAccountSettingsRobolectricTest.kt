package app.linkpoint.viewer.ui

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.setDndOverrideLostChannelIds
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class NotificationAlertsPerAccountSettingsRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var nm: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        nm = app.getSystemService(NotificationManager::class.java)!!
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
        clearChannels()
    }

    @After
    fun tearDown() {
        clearChannels()
    }

    private fun clearChannels() {
        for (channel in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(channel.id)
        }
        for (group in nm.notificationChannelGroups.orEmpty()) {
            nm.deleteNotificationChannelGroup(group.id)
        }
    }

    private fun createHost(): ViewerHost {
        val sp = app.getSharedPreferences("feature_settings_per_acct_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).apply {
            toneRotationDispatcher = Dispatchers.Unconfined
        }
    }

    @Test
    fun notificationAlertsPanelOpensActiveAccountChannelAndFormatsAccountDndRecoveryButton() = runBlocking {
        val host = createHost()
        try {
            host.prefs.gridKey = Grid.AGNI.key
            host.prefs.rememberedName = "Maya Linden"
            val profile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            host.updateSavedAccountIdentity(
                profile = profile,
                roleBadge = "Main",
                useDistinctNotificationGroup = true,
            )
            host.awaitPendingToneRotations()

            val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
            val lostKey = BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedLogicalKey(scope)
            host.prefs.setDndOverrideLostChannelIds(setOf(lostKey))
            host.dndOverrideLostChannelIds.value = setOf(lostKey)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        NotificationAlertsAndTonesPanel(
                            host = host,
                            ioDispatcher = Dispatchers.Unconfined,
                        )
                    }
                }
            }

            // Verify readable label and exact account-scoped intent for the DND recovery button.
            val recoveryButton = composeRule.onNodeWithTag("sound_notif_dnd_reenable_$lostKey")
            val _ = recoveryButton.performScrollTo().assertIsDisplayed()
            val _ = recoveryButton.assertTextContains("Maya Linden (Main)", substring = true)
            val _ = recoveryButton.performClick()
            composeRule.waitForIdle()

            val recoveryIntent = Shadows.shadowOf(app).nextStartedActivity
            assertNotNull("Expected DND recovery button to launch channel settings", recoveryIntent)
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, recoveryIntent?.action)
            assertEquals(
                BackgroundNotificationChannel.VIP_FRIEND_IM.accountScopedChannelId(scope, 1),
                recoveryIntent?.getStringExtra(Settings.EXTRA_CHANNEL_ID),
            )

            // Verify Channel Settings link on Private IMs opens the active account channel.
            val privateImSettings = composeRule.onNodeWithTag("sound_notif_private_im_os_settings")
            val _ = privateImSettings.performScrollTo().performClick()
            composeRule.waitForIdle()

            val settingsIntent = Shadows.shadowOf(app).nextStartedActivity
            assertNotNull("Expected Private IM settings button to launch channel settings", settingsIntent)
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settingsIntent?.action)
            assertEquals(
                BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(scope, 1),
                settingsIntent?.getStringExtra(Settings.EXTRA_CHANNEL_ID),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun keywordAlertsPanelOpensActiveAccountScopedKeywordChannel() = runBlocking {
        val host = createHost()
        try {
            host.prefs.gridKey = Grid.AGNI.key
            host.prefs.rememberedName = "Maya Linden"
            val profile = host.saveAccountProfile(Grid.AGNI, "Maya Linden")!!
            val scope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
            host.setKeywordAlertsEnabled(true)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        KeywordAlertsSettingsPanel(
                            host = host,
                            presetGroup = PaletteFamily.entries.first(),
                            ioDispatcher = Dispatchers.Unconfined,
                        )
                    }
                }
            }

            val settingsButton = composeRule.onNodeWithTag("settings_keyword_alerts_os_settings")
            val _ = settingsButton.performScrollTo().performClick()
            composeRule.waitForIdle()

            val launchedIntent = Shadows.shadowOf(app).nextStartedActivity
            assertNotNull("Expected Keyword Alerts channel settings intent", launchedIntent)
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, launchedIntent?.action)
            assertEquals(
                BackgroundNotificationChannel.KEYWORD_ALERTS.accountScopedChannelId(scope, 1),
                launchedIntent?.getStringExtra(Settings.EXTRA_CHANNEL_ID),
            )
        } finally {
            host.close()
        }
    }
}
