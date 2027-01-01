package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.AutoReplaceLlsdCodec
import app.linkpoint.core.chat.DefaultAutoReplaceLists
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.data.FileBackedPrefsBlobStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.isSyntheticAccountScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ColdStartLegacyRlvaMigrationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun coldStartWithRememberMeDisabledPreservesLegacyRlvaAndSocialSettingsUntilLoginReload() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val spName = "cold_start_legacy_migration_${UUID.randomUUID()}"
        val sp = app.getSharedPreferences(spName, Context.MODE_PRIVATE)
        val blobDir = File(app.cacheDir, spName)
        val legacyOwner = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val legacyAutoReplaceXml = AutoReplaceLlsdCodec.exportToXml(
            listOf(AutoReplaceList(name = "UpgradeList", entries = mapOf("brb" to "be right back"))),
        )
        val legacyGridOwnersKey = "rlva_trusted_owners_v2_${Grid.AGNI.key}"

        // Seed legacy pre-scoping prefs with Remember me disabled (blank rememberedName)
        assertTrue(
            sp.edit()
                .clear()
                .putString("grid", Grid.AGNI.key)
                .putBoolean("remember", false)
                .putString("name", "")
                .putBoolean("rlva_enabled", true)
                .putString("rlva_owner_verification_mode", RlvaOwnerVerificationMode.TRUSTED_OWNERS.name)
                .putString(legacyGridOwnersKey, legacyOwner.toString())
                .putString("presence_away_message", "Upgrading away")
                .putInt("presence_auto_away_timeout_seconds", 720)
                .putBoolean("presence_sync_android_dnd_to_busy", true)
                .putBoolean("keyword_alerts_enabled", true)
                .putString("keyword_alerts_list", "upgrade_kw")
                .putBoolean(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED, true)
                .putString(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML, legacyAutoReplaceXml)
                .commit(),
        )

        val coldPrefs = Prefs(
            sp = sp,
            blobStore = FileBackedPrefsBlobStore(blobDir),
        )
        val coldHost = ViewerHost(app, coldPrefs)
        try {
            // Cold startup ran ViewerHost construction & startup collectors under the synthetic scope.
            assertTrue(isSyntheticAccountScope(coldHost.activeAccountKey()))
            assertTrue(coldHost.rlvaEnabled.value)
            assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, coldHost.rlvaOwnerVerificationMode.value)
            assertEquals(setOf(legacyOwner), coldHost.rlvaTrustedOwners.value)

            // Even an explicit pre-login reload under blank rememberedName must not delete legacy keys.
            coldHost.reloadAccountScopedPreferencesFromStore()
            assertTrue(sp.contains("rlva_enabled"))
            assertTrue(sp.contains("rlva_owner_verification_mode"))
            assertTrue(sp.contains(legacyGridOwnersKey))
            assertTrue(sp.contains("presence_away_message"))
            assertTrue(sp.contains("presence_auto_away_timeout_seconds"))
            assertTrue(sp.contains("presence_sync_android_dnd_to_busy"))
            assertTrue(sp.contains("keyword_alerts_enabled"))
            assertTrue(sp.contains("keyword_alerts_list"))
            assertTrue(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED))
            assertTrue(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML))

            // Simulate login resolving the real account while Remember me stays disabled (rememberedName == "").
            setConnectedSessionAccount(coldHost, Grid.AGNI.key, "Upgrading Resident")
            assertEquals("", coldHost.prefs.rememberedName)
            assertFalse(isSyntheticAccountScope(coldHost.activeAccountKey()))

            coldHost.reloadAccountScopedSocialAndRlvaPrefs(coldHost.activeAccountKey())

            // Legacy RLVa and social settings are restored into the authenticated account scope.
            assertTrue(coldHost.rlvaEnabled.value)
            assertTrue(coldHost.session.rlva.enabled)
            assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, coldHost.rlvaOwnerVerificationMode.value)
            assertEquals(setOf(legacyOwner), coldHost.rlvaTrustedOwners.value)
            assertEquals("Upgrading away", coldHost.session.presenceConfig.value.awayMessage)
            assertEquals(720, coldHost.session.presenceConfig.value.autoAwayTimeoutSeconds)
            assertTrue(coldHost.syncAndroidDndToBusy.value)
            assertTrue(coldHost.keywordAlertConfig.value.enabled)
            assertEquals("upgrade_kw", coldHost.keywordAlertConfig.value.rawKeywords)
            assertTrue(coldHost.chatAutoReplaceEnabled.value)
            assertEquals("UpgradeList", coldHost.chatAutoReplaceLists.value.single().name)

            // Legacy keys are removed once claimed by the real account.
            assertFalse(sp.contains("rlva_enabled"))
            assertFalse(sp.contains("rlva_owner_verification_mode"))
            assertFalse(sp.contains(legacyGridOwnersKey))
            assertFalse(sp.contains("presence_away_message"))
            assertFalse(sp.contains("presence_auto_away_timeout_seconds"))
            assertFalse(sp.contains("presence_sync_android_dnd_to_busy"))
            assertFalse(sp.contains("keyword_alerts_enabled"))
            assertFalse(sp.contains("keyword_alerts_list"))
            assertFalse(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_ENABLED))
            assertFalse(sp.contains(Prefs.KEY_CHAT_AUTO_REPLACE_LISTS_XML))

            // A second alt logging in afterward starts with safe defaults (RLVa OFF).
            setConnectedSessionAccount(coldHost, Grid.AGNI.key, "Fresh Alt")
            coldHost.reloadAccountScopedSocialAndRlvaPrefs(coldHost.activeAccountKey())

            assertFalse(coldHost.rlvaEnabled.value)
            assertFalse(coldHost.session.rlva.enabled)
            assertEquals(RlvaOwnerVerificationMode.OWNER_ONLY, coldHost.rlvaOwnerVerificationMode.value)
            assertTrue(coldHost.rlvaTrustedOwners.value.isEmpty())
            assertEquals(PresenceConfig.DEFAULT_AWAY_MESSAGE, coldHost.session.presenceConfig.value.awayMessage)
            assertFalse(coldHost.keywordAlertConfig.value.enabled)
            assertFalse(coldHost.chatAutoReplaceEnabled.value)
            assertEquals(DefaultAutoReplaceLists.defaults(), coldHost.chatAutoReplaceLists.value)
        } finally {
            coldHost.close()
            val _ = blobDir.deleteRecursively()
        }
    }

    private fun setConnectedSessionAccount(
        host: ViewerHost,
        gridKey: String,
        residentName: String,
    ) {
        host.activeSessionGridKey = gridKey
        host.activeSessionResidentName = residentName

        val stateField = host.session.javaClass.getDeclaredField("_state")
        stateField.isAccessible = true

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED
    }
}
