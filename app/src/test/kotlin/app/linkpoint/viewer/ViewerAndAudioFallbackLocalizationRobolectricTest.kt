package app.linkpoint.viewer

import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.AssetUploadLogic
import app.linkpoint.viewer.ui.BulkUploadItem
import app.linkpoint.viewer.ui.BulkUploadItemStatus
import app.linkpoint.viewer.ui.BulkUploadRunner
import app.linkpoint.viewer.ui.UploadAssetKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.UUID

/**
 * Verifies that the five audited viewer and audio fallback surfaces resolve localized strings
 * via [ViewerHostBridge], [Context], and injected formatters under non-English locales.
 */
@RunWith(RobolectricTestRunner::class)
class ViewerAndAudioFallbackLocalizationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("fallback_l10n_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    private fun localizedContext(base: Context, languageTag: String): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(languageTag))
        return base.createConfigurationContext(config)
    }

    @Test
    @Config(qualifiers = "+de")
    fun externalWebLinkCautionUsesLocalizedTitleInNonEnglishLocale() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("web_link")

        val handled = host.uriRouter.route("https://example.com/guide", sourceLabel = "Test")
        assertTrue("Expected external HTTPS URI to route to caution modal", handled)

        val modal = host.pendingWebLinkModal.value
        assertNotNull("Expected pendingWebLinkModal to be populated", modal)
        val expected = app.getString(ViewerHostR.string.notification_external_web_link)
        assertEquals(expected, modal!!.title)
        assertNotEquals("External Web Link", modal.title)
    }

    @Test
    @Config(qualifiers = "+de")
    fun openOwnProfileUsesLocalizedFallbackWhenResidentNameIsBlank() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("own_profile")
        val selfId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val agentIdField = host.session.javaClass.getDeclaredField("agentIdBacking")
        agentIdField.isAccessible = true
        agentIdField.set(host.session, selfId)

        host.openOwnProfile()

        val target = host.profileTarget.value
        assertNotNull("Expected profileTarget to be populated", target)
        val expected = app.getString(ViewerHostR.string.more_profile_label)
        assertEquals(selfId, target!!.first)
        assertEquals(expected, target.second)
        assertNotEquals("My Profile", target.second)
    }

    @Test
    @Config(qualifiers = "+de")
    fun teleportRallyStartUsesLocalizedDefaultOfferMessage() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rally")
        val friendId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val friend = Friend(id = friendId, name = "Alice", rightsGiven = 0, rightsHas = 0, online = true)
        val expected = app.getString(ViewerHostR.string.social_teleport_default_offer_message)
        assertNotEquals("Join me", expected)

        val stateField = host.session.javaClass.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED

        host.startTeleportRally(
            title = "Club",
            onlineTargets = listOf(friend.id to friend.name.orEmpty()),
            offlineTargets = emptyList(),
            message = "   ",
            sendOfflineSlurl = false,
        )

        val rally = host.activeTeleportRally.value
        assertNotNull("Expected teleport rally to start", rally)
        assertEquals(expected, rally!!.inviteMessage)
        assertTrue(rally.inviteMessage.toByteArray(Charsets.UTF_8).size <= 254)
    }

    @Test
    @Config(qualifiers = "+de")
    fun bulkUploadRunnerSurfacesLocalizedDefaultFailureMessageOnBlankException() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val localizedGeneric = app.getString(UiComponentsR.string.upload_failed_generic)
        assertNotEquals("Upload failed.", localizedGeneric)

        val quote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "texture",
            assetTypeCode = 0,
            invTypeCode = 0,
            folderId = UUID.randomUUID(),
            name = "sample",
            description = "Bulk upload",
            nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
            uploaderUrl = "https://sim.example/cap/upload",
            uploadPrice = 10,
        )
        val item = BulkUploadItem(
            id = 1,
            sourceUri = "content://test/sample.png",
            fileName = "sample.png",
            assetName = "sample",
            kind = UploadAssetKind.IMAGE,
            status = BulkUploadItemStatus.QUOTED,
            payloadBytes = byteArrayOf(1, 2, 3),
            quote = quote,
        )

        var recordedStatus: BulkUploadItemStatus? = null
        var recordedError: String? = null
        val result = BulkUploadRunner.runSequentialBulkUpload(
            items = listOf(item),
            initialQuotes = mapOf(item.id to quote),
            requestFreshQuote = { quote },
            confirmUpload = { _, _ -> throw IllegalStateException("   ") },
            defaultFailureMessage = localizedGeneric,
            onItemUpdated = { _, status, _, _, err ->
                recordedStatus = status
                recordedError = err
            },
        )

        assertEquals(1, result.failedItemErrors.size)
        assertEquals(BulkUploadItemStatus.FAILED, recordedStatus)
        assertEquals(localizedGeneric, recordedError)
        assertEquals(localizedGeneric, result.failedItemErrors[item.id])
    }

    @Test
    @Config(qualifiers = "+ja")
    fun soundControllerUsesLocalizedVoiceRadarFallbackFormatterInJapanese() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("sound_radar_ja")
        val speakerId = UUID.fromString("22222222-0000-4000-8000-000000000002")

        val expected = app.getString(ViewerHostR.string.world_sound_radar_unknown_speaker, "22222222")
        assertNotEquals("Avatar 22222222", expected)

        val formattedViaHost = host.localizedHostString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_SOUND_RADAR_UNKNOWN_SPEAKER),
            speakerId.toString().take(8),
        )
        assertEquals(expected, formattedViaHost)

        val formatterField = host.soundController.javaClass.getDeclaredField("formatFallbackSpeakerLabel")
        formatterField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val formatter = formatterField.get(host.soundController) as (UUID) -> String
        assertEquals(expected, formatter(speakerId))
    }

    @Test
    fun allElevenLocaleCatalogsProvideNewFallbackStrings() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val localeTags = listOf("en", "ar", "de", "es", "fr", "it", "ja", "ko", "pt-BR", "ru", "zh-CN")
        for (tag in localeTags) {
            val ctx = localizedContext(app, tag)
            val extLink = ctx.getString(ViewerHostR.string.notification_external_web_link)
            val unknownSpeaker = ctx.getString(ViewerHostR.string.world_sound_radar_unknown_speaker, "12345678")
            assertTrue("Expected non-blank notification_external_web_link for $tag", extLink.isNotBlank())
            assertTrue(
                "Expected formatted ID in world_sound_radar_unknown_speaker for $tag: $unknownSpeaker",
                unknownSpeaker.contains("12345678"),
            )
            if (tag != "en") {
                assertNotEquals(
                    "Expected translated notification_external_web_link for $tag",
                    "External Web Link",
                    extLink,
                )
            }
            if (tag in setOf("ar", "ja", "ko", "ru", "zh-CN")) {
                assertFalse(
                    "Expected non-English script prefix for world_sound_radar_unknown_speaker in $tag: $unknownSpeaker",
                    unknownSpeaker.startsWith("Avatar "),
                )
            }
        }
    }
}
