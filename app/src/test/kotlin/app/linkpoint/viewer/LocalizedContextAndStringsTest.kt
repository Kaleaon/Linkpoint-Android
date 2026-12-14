package app.linkpoint.viewer

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.notifications.DirectReplyTarget
import app.linkpoint.viewer.tiles.QuickSettingsTileStrings
import app.linkpoint.viewer.tiles.mapAwayTileState
import app.linkpoint.viewer.tiles.mapVoiceMuteTileState
import app.linkpoint.viewer.widgets.PresenceWidgetStrings
import app.linkpoint.viewer.widgets.mapWidgetPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class LocalizedContextAndStringsTest {

    private class FakeContext : ContextWrapper(null)

    @Test
    fun localizedContextProviderWrapsOnApi26To32WhenStoredTagsPresent() {
        val base: Context = FakeContext()
        val wrapped: Context = FakeContext()
        var capturedTags: String? = null

        val result = LocalizedContextProvider.wrapInternal(
            context = base,
            sdkInt = Build.VERSION_CODES.S_V2, // API 32
            storedLocaleTagsProvider = { " ja-JP , en-US " },
            createConfigContext = { ctx, tags ->
                assertSame(base, ctx)
                capturedTags = tags
                wrapped
            },
        )

        assertSame(wrapped, result)
        assertEquals("ja-JP,en-US", capturedTags)
    }

    @Test
    fun localizedContextProviderReturnsBaseOnApi26To32WhenStoredTagsBlank() {
        val base: Context = FakeContext()
        var createCalled = false

        val result = LocalizedContextProvider.wrapInternal(
            context = base,
            sdkInt = Build.VERSION_CODES.O, // API 26
            storedLocaleTagsProvider = { "   " },
            createConfigContext = { _, _ ->
                createCalled = true
                FakeContext()
            },
        )

        assertSame(base, result)
        assertFalse(createCalled)
    }

    @Test
    fun localizedContextProviderDelegatesToLocaleManagerOnApi33Plus() {
        val base: Context = FakeContext()
        var createCalled = false

        val result = LocalizedContextProvider.wrapInternal(
            context = base,
            sdkInt = Build.VERSION_CODES.TIRAMISU, // API 33
            storedLocaleTagsProvider = { "fr-FR" },
            createConfigContext = { _, _ ->
                createCalled = true
                FakeContext()
            },
        )

        assertSame(base, result)
        assertFalse(createCalled)
    }

    @Test
    fun activeLocaleTagPrefersLocaleManagerOnApi33AndStoredPrefsOnApi26To32() {
        val api33Tag = LocalizedContextProvider.activeLocaleTagInternal(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            systemLocaleManagerTagsProvider = { "es-ES" },
            storedLocaleTagsProvider = { "de-DE" },
            contextConfigTagsProvider = { "en-US" },
            defaultLocaleTagProvider = { "en-US" },
        )
        assertEquals("es-ES", api33Tag)

        val api32Tag = LocalizedContextProvider.activeLocaleTagInternal(
            sdkInt = Build.VERSION_CODES.S_V2,
            systemLocaleManagerTagsProvider = { "es-ES" },
            storedLocaleTagsProvider = { "de-DE" },
            contextConfigTagsProvider = { "en-US" },
            defaultLocaleTagProvider = { "en-US" },
        )
        assertEquals("de-DE", api32Tag)

        val fallbackTag = LocalizedContextProvider.activeLocaleTagInternal(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            systemLocaleManagerTagsProvider = { "" },
            storedLocaleTagsProvider = { "" },
            contextConfigTagsProvider = { "pt-BR" },
            defaultLocaleTagProvider = { "en-US" },
        )
        assertEquals("pt-BR", fallbackTag)
    }

    @Test
    fun androidBackgroundNotificationPosterReRegistersChannelsOnLocaleChange() {
        var currentLocale = "en-US"
        val deletedLegacyIds = mutableListOf<String>()
        val createdChannels = mutableListOf<BackgroundNotificationChannel>()

        val poster = AndroidBackgroundNotificationPoster(
            context = FakeContext(),
            localeTagProvider = { currentLocale },
            deleteChannelOverride = { legacyId -> deletedLegacyIds += legacyId },
            createChannelOverride = { ch -> createdChannels += ch },
        )

        // Initial registration
        poster.ensureChannelsRegistered()
        assertEquals("en-US", poster.registeredLocaleTag)
        assertEquals(BackgroundNotificationManager.LEGACY_CHANNEL_IDS, deletedLegacyIds)
        assertEquals(BackgroundNotificationChannel.entries, createdChannels)

        // Same locale is a no-op
        deletedLegacyIds.clear()
        createdChannels.clear()
        poster.ensureChannelsRegistered()
        assertTrue(deletedLegacyIds.isEmpty())
        assertTrue(createdChannels.isEmpty())

        // Changing locale re-registers all channels and preserves legacy cleanup
        currentLocale = "ja-JP"
        poster.ensureChannelsRegistered()
        assertEquals("ja-JP", poster.registeredLocaleTag)
        assertEquals(BackgroundNotificationManager.LEGACY_CHANNEL_IDS, deletedLegacyIds)
        assertEquals(BackgroundNotificationChannel.entries, createdChannels)
    }

    @Test
    fun localeRefreshCoordinatorInvokesAllTargetsEvenWhenOneFails() {
        val invoked = mutableListOf<String>()

        LocaleRefreshCoordinator.refreshInternal(
            refreshBackgroundNotifications = {
                invoked += "background"
                error("simulated failure")
            },
            refreshViewerService = { invoked += "viewer" },
            refreshLocalGridService = { invoked += "local_grid" },
            refreshMcpBridgeService = { invoked += "mcp" },
            refreshPresenceWidget = { invoked += "widget" },
            refreshQuickSettingsTiles = { invoked += "tiles" },
        )

        assertEquals(
            listOf("background", "viewer", "local_grid", "mcp", "widget", "tiles"),
            invoked,
        )
    }

    @Test
    fun connectionNotificationInfoRendersLocalizedStrings() {
        val frStrings = ConnectionNotificationStrings(
            appName = "Linkpoint",
            connectedFallbackTitle = "Linkpoint est connecte",
            titleConnectedGrid = { app, grid -> "$app · $grid" },
            titleConnectingGrid = { app, grid -> "$app · Connexion a $grid" },
            titleConnecting = { app -> "$app · Connexion" },
            titleReconnectingGrid = { app, grid -> "$app · Reconnexion ($grid)" },
            titleReconnecting = { app -> "$app · Reconnexion" },
            titleDisconnecting = { app -> "$app · Deconnexion" },
            statusRegion = { region -> "Region : $region" },
            statusConnected = "Connecte",
            statusConnectingRegion = { region -> "Connexion a $region…" },
            statusConnectingGrid = "Connexion a la grille…",
            statusReconnectingRegion = { region -> "Reconnexion a $region…" },
            statusReconnecting = "Reconnexion…",
            statusDisconnecting = "Deconnexion…",
            statusDisconnected = "Deconnecte",
            statusAudioMuted = "Audio coupe",
            statusVoiceActive = "Voix active",
            statusMusicPlaying = "Musique en cours",
        )

        val connected = ConnectionNotificationInfo(
            connectionState = ConnectionState.CONNECTED,
            gridName = "Second Life",
            regionName = "Ahern",
            voiceActive = true,
            masterMuted = true,
        )
        assertEquals("Linkpoint · Second Life", connected.formatTitle(frStrings))
        assertEquals("Region : Ahern • Audio coupe • Voix active", connected.formatContentText(frStrings))

        val reconnecting = ConnectionNotificationInfo(
            connectionState = ConnectionState.RECONNECTING,
            gridName = "Second Life",
            regionName = "Ahern",
        )
        assertEquals("Linkpoint · Reconnexion (Second Life)", reconnecting.formatTitle(frStrings))
        assertEquals("Reconnexion a Ahern…", reconnecting.formatContentText(frStrings))
    }

    @Test
    fun backgroundNotificationFormattersRenderLocalizedStrings() {
        val esStrings = BackgroundNotificationStrings(
            fallbackResident = "Residente",
            fallbackScriptedObject = "Objeto con script",
            fallbackNearby = "Cerca",
            localChatTitle = "Chat local",
            fallbackGroup = "Grupo",
            fallbackMember = "Miembro",
            worldAlertsTitle = "Alertas del mundo",
            groupNoticeSubject = { subject -> "[Aviso] $subject" },
            groupNoticeEmpty = "[Aviso de grupo]",
            offerLureFallback = "Ofrecio un teletransporte",
            offerLure = { from, text -> "Invitacion de teletransporte de $from: $text" },
            offerTeleportRequestFallback = "Solicito un teletransporte",
            offerTeleportRequest = { from, text -> "Solicitud de teletransporte de $from: $text" },
            offerFriend = { from -> "Solicitud de amistad de $from" },
            offerInventoryItemFallback = "Objeto",
            offerInventory = { type, from, text -> "$type de $from: $text" },
            offerGroupInvite = { group, from -> "Invitacion al grupo $group de $from" },
            dialogMessageFallback = "Menu de script esperando respuesta",
            permissionFallback = "Permiso de script",
            permissionDebit = { obj, perms -> "Aviso de debito L\$ ($obj): $perms" },
            permissionRequest = { obj, perms -> "Solicitud de permiso ($obj): $perms" },
            worldAlertFallback = "Alerta del mundo",
        )

        val notice = GroupNotice(
            id = UUID.randomUUID(),
            groupId = UUID.randomUUID(),
            groupName = "Builders",
            senderName = "Host",
            subject = "Reunion",
            body = "Empieza ahora",
            timestampMs = 1000L,
        )
        assertEquals(
            "[Aviso] Reunion — Empieza ahora",
            BackgroundNotificationManager.formatGroupNoticeLine(notice, esStrings),
        )

        val lure = PendingOffer.Lure(id = UUID.randomUUID(), fromName = "", text = "")
        assertEquals(
            "Invitacion de teletransporte de Residente: Ofrecio un teletransporte",
            BackgroundNotificationManager.formatOfferLine(lure, esStrings),
        )

        val dialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "",
            ownerName = "",
            message = "",
            channel = -1,
            imageId = UUID(0L, 0L),
            buttons = emptyList(),
            receivedAt = 1000L,
        )
        assertEquals(
            "Objeto con script: Menu de script esperando respuesta",
            BackgroundNotificationManager.formatDialogLine(dialog, esStrings),
        )

        val perm = ScriptPermissionPrompt(
            taskId = UUID.randomUUID(),
            itemId = UUID.randomUUID(),
            objectName = "",
            objectOwner = "",
            questions = ScriptPermissionPrompt.PERM_DEBIT,
            receivedAt = 1000L,
        )
        assertTrue(
            BackgroundNotificationManager.formatPermissionLine(perm, esStrings)
                .startsWith("Aviso de debito L\$ (Objeto con script): "),
        )

        val nonDebitPerm = ScriptPermissionPrompt(
            taskId = UUID.randomUUID(),
            itemId = UUID.randomUUID(),
            objectName = "",
            objectOwner = "",
            questions = ScriptPermissionPrompt.PERM_TRIGGER_ANIMATION,
            receivedAt = 1000L,
        )
        assertTrue(
            BackgroundNotificationManager.formatPermissionLine(nonDebitPerm, esStrings)
                .startsWith("Solicitud de permiso (Objeto con script): "),
        )

        val record = NotificationRecord(
            id = "n1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "",
            body = "",
            timestampMs = 1000L,
            status = NotificationStatus.UNREAD,
        )
        assertEquals(
            "Alerta del mundo",
            BackgroundNotificationManager.formatNotificationRecordLine(record, esStrings),
        )
    }

    @Test
    fun widgetAndQuickSettingsTileMappersRenderLocalizedStrings() {
        val deWidgetStrings = PresenceWidgetStrings(
            appName = "Linkpoint",
            statusOffline = "Offline",
            statusOnline = "Online",
            statusAway = "Abwesend",
            statusBusy = "Beschaftigt",
            friendsOnline = { count -> "$count Freunde online" },
            unreadImBadge = { badge -> "$badge IM" },
            chipWithBadge = { label, badge -> "$label ($badge)" },
        )
        val presentation = mapWidgetPresentation(
            SessionPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                onlineFriendsCount = 3,
                unreadImCount = 2,
                presenceStatus = PresenceStatus.AWAY,
            ),
            deWidgetStrings,
        )
        assertEquals("Ahern", presentation.regionTitle)
        assertEquals("Abwesend", presentation.statusBadge)
        assertEquals("3 Freunde online", presentation.friendsSummary)

        val deTileStrings = QuickSettingsTileStrings(
            voiceLabel = "Sprache stumm",
            awayLabel = "Abwesend",
            busyLabel = "Beschaftigt",
            subtitleOffline = "Offline",
            subtitleVoiceOff = "Sprache aus",
            subtitleMuted = "Stumm",
            subtitleMicLive = "Mikro aktiv",
            subtitleOnline = "Online",
            subtitleAway = "Abwesend",
            subtitleBusy = "Beschaftigt",
        )
        val voiceState = mapVoiceMuteTileState(
            SessionPresenceSnapshot(connected = true, voiceActive = true, voiceMuted = true),
            deTileStrings,
        )
        assertEquals("Sprache stumm", voiceState.label)
        assertEquals("Stumm", voiceState.subtitle)

        val awayState = mapAwayTileState(
            SessionPresenceSnapshot(connected = true, presenceStatus = PresenceStatus.ONLINE),
            deTileStrings,
        )
        assertEquals("Abwesend", awayState.label)
        assertEquals("Online", awayState.subtitle)
    }

    @Test
    fun directReplyTargetUsesLocalizedFallbackTitle() {
        val privateTarget = DirectReplyTarget.PrivateIm(
            peerId = UUID.randomUUID(),
            sessionId = null,
            peerName = "   ",
        )
        assertEquals("Privater Chat", privateTarget.resolveConversationTitle("Privater Chat", "Gruppenchat"))

        val groupTarget = DirectReplyTarget.GroupChat(
            groupId = UUID.randomUUID(),
            groupName = "",
        )
        assertEquals("Gruppenchat", groupTarget.resolveConversationTitle("Privater Chat", "Gruppenchat"))
    }

    @Test
    fun xmlResourcesAndChannelIdsMatchRequirements() {
        val repoRoot = resolveRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer")
        val resValues = File(repoRoot, "app/src/main/res/values")

        // Verify all required channel IDs remain intact.
        val allSources = listOf(
            "ViewerService.kt",
            "LocalGridService.kt",
            "McpBridgeService.kt",
            "BackgroundNotificationManager.kt",
        ).joinToString("\n") { File(mainSrc, it).readText() }

        listOf(
            "\"connection\"",
            "\"local_grid\"",
            "\"mcp_bridge\"",
            "\"private_im\"",
            "\"group_chat\"",
            "\"local_chat\"",
            "\"world_alerts\"",
        ).forEach { expectedId ->
            assertTrue("Missing preserved channel ID $expectedId", allSources.contains(expectedId))
        }

        // Verify MainActivity does not migrate to AppCompatActivity and appcompat is not added.
        val mainActivitySrc = File(mainSrc, "MainActivity.kt").readText()
        assertTrue(
            mainActivitySrc.contains("ComponentActivity") || mainActivitySrc.contains("FragmentActivity"),
        )
        assertFalse(mainActivitySrc.contains("AppCompatActivity"))
        val appBuildGradle = File(repoRoot, "app/build.gradle.kts").readText()
        assertFalse(appBuildGradle.contains("appcompat"))

        // Verify every target Android surface uses LocalizedContextProvider.
        listOf(
            "LocalGridService.kt",
            "McpBridgeService.kt",
            "ViewerService.kt",
            "SessionServiceSupport.kt",
            "BackgroundNotificationManager.kt",
            "widgets/PresenceGlanceWidget.kt",
            "tiles/LinkpointQuickSettingsTiles.kt",
            "notifications/ChatDirectReplyReceiver.kt",
        ).forEach { relPath ->
            val src = File(mainSrc, relPath).readText()
            assertTrue(
                "Expected $relPath to resolve localized resources via LocalizedContextProvider",
                src.contains("LocalizedContextProvider"),
            )
        }

        // Verify all R.string.* and R.plurals.* referenced in modified files exist in values XML.
        val allXml = resValues.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }
            .orEmpty()
            .joinToString("\n") { it.readText() }
        val declaredStrings = Regex("""<string\s+name="([^"]+)"""").findAll(allXml).map { it.groupValues[1] }.toSet()
        val declaredPlurals = Regex("""<plurals\s+name="([^"]+)"""").findAll(allXml).map { it.groupValues[1] }.toSet()

        val targetFiles = listOf(
            "LocalGridService.kt",
            "McpBridgeService.kt",
            "ViewerService.kt",
            "SessionServiceSupport.kt",
            "BackgroundNotificationManager.kt",
            "widgets/PresenceGlanceWidget.kt",
            "tiles/LinkpointQuickSettingsTiles.kt",
            "notifications/ChatDirectReplyReceiver.kt",
        )
        val stringRefRegex = Regex("""R\.string\.([a-zA-Z0-9_]+)""")
        val pluralsRefRegex = Regex("""R\.plurals\.([a-zA-Z0-9_]+)""")
        for (relPath in targetFiles) {
            val src = File(mainSrc, relPath).readText()
            for (match in stringRefRegex.findAll(src)) {
                val key = match.groupValues[1]
                assertTrue("Missing <string name=\"$key\"> referenced in $relPath", key in declaredStrings)
            }
            for (match in pluralsRefRegex.findAll(src)) {
                val key = match.groupValues[1]
                assertTrue("Missing <plurals name=\"$key\"> referenced in $relPath", key in declaredPlurals)
            }
        }
    }

    private fun resolveRepoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            if (File(dir, "app/src/main/res/values").isDirectory) return dir
            dir = dir.parentFile ?: return dir
        }
        return File("/app/Linkpoint-Android")
    }
}
