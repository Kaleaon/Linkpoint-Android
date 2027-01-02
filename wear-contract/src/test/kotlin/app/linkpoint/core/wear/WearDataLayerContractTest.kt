package app.linkpoint.core.wear

import app.linkpoint.core.tools.PresenceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.TimeUnit

class WearDataLayerContractTest {
    @get:Rule
    val timeoutRule: Timeout =
        Timeout
            .builder()
            .withTimeout(
                System
                    .getProperty("linkpoint.unitTestMethodTimeoutSeconds")
                    ?.trim()
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
                    ?: 30L,
                TimeUnit.SECONDS,
            ).withLookingForStuckThread(true)
            .build()

    @Test
    fun `snapshot round-trips through payload map and normalizes fields`() {
        val original = WearPresenceSnapshot(
            connected = true,
            regionName = "  Ahern  ",
            onlineFriendsCount = 12,
            unreadImCount = 3,
            voiceActive = true,
            voiceMuted = true,
            presenceStatus = PresenceStatus.BUSY,
            updatedAtMs = 1_700_000_000_000L,
        )

        val encoded = original.toPayloadMap()
        val decoded = WearPresenceSnapshot.fromPayloadMap(encoded)

        assertTrue(decoded.connected)
        assertEquals("Ahern", decoded.regionName)
        assertEquals(12, decoded.onlineFriendsCount)
        assertEquals(3, decoded.unreadImCount)
        assertTrue(decoded.voiceActive)
        assertTrue(decoded.voiceMuted)
        assertEquals(PresenceStatus.BUSY, decoded.presenceStatus)
        assertTrue(decoded.isAway)
        assertEquals(1_700_000_000_000L, decoded.updatedAtMs)
    }

    @Test
    fun `disconnected snapshot normalizes to offline defaults`() {
        val raw = WearPresenceSnapshot(
            connected = false,
            regionName = "Sandboxes",
            onlineFriendsCount = 5,
            unreadImCount = 2,
            voiceActive = true,
            voiceMuted = true,
            presenceStatus = PresenceStatus.AWAY,
            updatedAtMs = 42L,
        )

        val decoded = WearPresenceSnapshot.fromPayloadMap(raw.toPayloadMap())
        assertFalse(decoded.connected)
        assertNull(decoded.regionName)
        assertEquals(0, decoded.onlineFriendsCount)
        assertEquals(0, decoded.unreadImCount)
        assertFalse(decoded.voiceActive)
        assertFalse(decoded.voiceMuted)
        assertEquals(PresenceStatus.ONLINE, decoded.presenceStatus)
        assertFalse(decoded.isAway)
        assertEquals(42L, decoded.updatedAtMs)
    }

    @Test
    fun `snapshot round-trips highContrast and colorVisionMode and defaults cleanly for legacy payloads`() {
        for (mode in WearColorVisionMode.entries) {
            val connected = WearPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                paletteKey = "amber",
                highContrast = true,
                colorVisionMode = mode,
                updatedAtMs = 5_000L,
            )
            val encoded = connected.toPayloadMap()
            assertEquals(true, encoded[WearPresenceKeys.KEY_HIGH_CONTRAST])
            assertEquals(mode.storageKey, encoded[WearPresenceKeys.KEY_COLOR_VISION_MODE])

            val decoded = WearPresenceSnapshot.fromPayloadMap(encoded)
            assertTrue(decoded.highContrast)
            assertEquals(mode, decoded.colorVisionMode)
        }

        // Disconnected snapshots still retain accessibility preferences.
        val offlineWithPrefs = WearPresenceSnapshot(
            connected = false,
            paletteKey = "cobalt",
            highContrast = true,
            colorVisionMode = WearColorVisionMode.TRITANOPIA,
            updatedAtMs = 6_000L,
        )
        val decodedOffline = WearPresenceSnapshot.fromPayloadMap(offlineWithPrefs.toPayloadMap())
        assertFalse(decodedOffline.connected)
        assertTrue(decodedOffline.highContrast)
        assertEquals(WearColorVisionMode.TRITANOPIA, decodedOffline.colorVisionMode)

        // Legacy payload omitting highContrast and colorVisionMode defaults safely.
        val legacyPayload = mapOf<String, Any?>(
            WearPresenceKeys.CONNECTED to true,
            WearPresenceKeys.REGION_NAME to "Morris",
            WearPresenceKeys.KEY_PALETTE_KEY to "cobalt",
        )
        val decodedLegacy = WearPresenceSnapshot.fromPayloadMap(legacyPayload)
        assertFalse(decodedLegacy.highContrast)
        assertEquals(WearColorVisionMode.OFF, decodedLegacy.colorVisionMode)

        // Unknown color vision mode string falls back to OFF.
        val unknownModePayload = mapOf<String, Any?>(
            WearPresenceKeys.CONNECTED to true,
            WearPresenceKeys.KEY_COLOR_VISION_MODE to "unknown_cvd_mode",
        )
        assertEquals(WearColorVisionMode.OFF, WearPresenceSnapshot.fromPayloadMap(unknownModePayload).colorVisionMode)
    }

    @Test
    fun `wear commands encode and decode cleanly`() {
        val commands = listOf(
            WearCommand.ToggleVoiceMute,
            WearCommand.ToggleAway,
            WearCommand.SetPresence(PresenceStatus.ONLINE),
            WearCommand.SetPresence(PresenceStatus.AWAY),
            WearCommand.SetPresence(PresenceStatus.BUSY),
            WearCommand.TeleportHome,
            WearCommand.RequestSync,
        )

        for (command in commands) {
            val (path, payload) = command.toPathAndPayload()
            assertEquals(command, WearCommand.fromPathAndPayload(path, payload))
        }

        assertNull(WearCommand.fromPathAndPayload("/unknown/path", ByteArray(0)))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_SET_PRESENCE, ByteArray(0)))
    }

    @Test
    fun `interactive wear commands round-trip and reject malformed payloads`() {
        val peerUuid = "11111111-2222-3333-4444-555555555555"
        val opaquePeerToken = "opaque-im-0123456789abcdef0123456789abcdef"
        val commands = listOf(
            WearCommand.SendImReply(peerId = peerUuid, message = "On my way!", peerName = "Alice"),
            WearCommand.SendImReply(peerId = peerUuid, message = "Be right there", peerName = null),
            WearCommand.SendImReply(peerId = opaquePeerToken, message = "Redacted reply", peerName = "Resident"),
            WearCommand.RunQuickRoutine("photo_studio"),
            WearCommand.StopQuickRoutine,
            WearCommand.CaptureSnapshot(countdownSeconds = 0),
            WearCommand.CaptureSnapshot(countdownSeconds = 3),
        )

        for (command in commands) {
            val (path, payload) = command.toPathAndPayload()
            assertEquals(command, WearCommand.fromPathAndPayload(path, payload))
        }

        // Empty payload defaults CaptureSnapshot countdown to 0.
        assertEquals(
            WearCommand.CaptureSnapshot(0),
            WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_CAPTURE_SNAPSHOT, ByteArray(0)),
        )

        // Malformed payloads must return null.
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_SEND_IM_REPLY, null))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_SEND_IM_REPLY, "not-json".toByteArray()))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_SEND_IM_REPLY,
                """{"peerId":"not-a-uuid","message":"hi"}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_SEND_IM_REPLY,
                """{"peerId":"opaque-im-too-short","message":"hi"}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_SEND_IM_REPLY,
                """{"peerId":"opaque-im-UPPERCASE0123456789","message":"hi"}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_SEND_IM_REPLY,
                """{"peerId":"$peerUuid","message":"   "}""".toByteArray(),
            ),
        )
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_RUN_QUICK_ROUTINE, "  ".toByteArray()))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_CAPTURE_SNAPSHOT, "bad".toByteArray()))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_CAPTURE_SNAPSHOT,
                """{"countdownSeconds":-1}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_CAPTURE_SNAPSHOT,
                """{"countdownSeconds":99}""".toByteArray(),
            ),
        )
    }

    @Test
    fun `unread IM snapshot enforces 5-thread cap, 120-char preview truncation, and malformed guards`() {
        val longPreview = "x".repeat(200)
        val threads = (1..8).map { i ->
            WearImPreview(
                peerId = "00000000-0000-0000-0000-00000000000$i",
                peerName = "Resident $i",
                lastMessagePreview = if (i == 8) longPreview else "Hello $i",
                unreadCount = i,
                timestampMs = i * 1_000L,
            )
        }
        val original = WearImUnreadSnapshot(connected = true, threads = threads, updatedAtMs = 99_000L)
        val decoded = WearImUnreadSnapshot.fromPayloadBytes(original.toPayloadBytes())

        assertTrue(decoded.connected)
        assertEquals(WearSyncBounds.MAX_UNREAD_IM_THREADS, decoded.threads.size)
        assertEquals("Resident 8", decoded.threads.first().peerName)
        assertEquals(WearSyncBounds.MAX_IM_PREVIEW_CHARS, decoded.threads.first().lastMessagePreview.length)
        assertEquals(99_000L, decoded.updatedAtMs)

        assertEquals(WearImUnreadSnapshot.EMPTY, WearImUnreadSnapshot.fromJsonString("not-json"))
        assertEquals(WearImUnreadSnapshot.EMPTY, WearImUnreadSnapshot.fromJsonString(null))
    }

    @Test
    fun `radar snapshot sorts by ascending distance, caps to 12 avatars, and guards malformed JSON`() {
        val avatars = (1..16).map { i ->
            WearNearbyAvatar(
                id = "av-$i",
                displayName = "Avatar $i",
                distanceMeters = if (i == 1) null else (20 - i).toDouble(),
            )
        }
        val original = WearRadarSnapshot(connected = true, avatars = avatars, totalCount = 16, updatedAtMs = 5_000L)
        val decoded = WearRadarSnapshot.fromPayloadBytes(original.toPayloadBytes())

        assertTrue(decoded.connected)
        assertEquals(WearSyncBounds.MAX_RADAR_AVATARS, decoded.avatars.size)
        assertEquals(16, decoded.totalCount)
        assertEquals("av-16", decoded.avatars.first().id)
        assertEquals(4.0, decoded.avatars.first().distanceMeters!!, 0.001)
        assertEquals(WearRadarSnapshot.EMPTY, WearRadarSnapshot.fromJsonString("{broken"))
    }

    @Test
    fun `routines snapshot caps to 8 items, preserves run status, and guards malformed JSON`() {
        val items = (1..10).map { i ->
            WearQuickRoutineItem(
                id = "routine_$i",
                name = "Routine $i",
                summary = "Step summary $i",
                iconKey = "PHOTO_CAMERA",
                stepCount = i,
                isBuiltIn = i <= 6,
            )
        }
        val original = WearRoutinesSnapshot(
            connected = true,
            routines = items,
            runState = WearRoutineRunState.RUNNING,
            activeRoutineId = "routine_1",
            activeRoutineName = "Routine 1",
            stepIndex = 2,
            totalSteps = 4,
            statusMessage = "Portrait Look",
            updatedAtMs = 77_000L,
        )
        val decoded = WearRoutinesSnapshot.fromPayloadBytes(original.toPayloadBytes())

        assertTrue(decoded.connected)
        assertEquals(WearSyncBounds.MAX_QUICK_ROUTINES, decoded.routines.size)
        assertEquals(WearRoutineRunState.RUNNING, decoded.runState)
        assertEquals("routine_1", decoded.activeRoutineId)
        assertEquals(2, decoded.stepIndex)
        assertEquals(4, decoded.totalSteps)
        assertEquals("Portrait Look", decoded.statusMessage)
        assertEquals(WearRoutinesSnapshot.EMPTY, WearRoutinesSnapshot.fromJsonString("[]"))
    }

    @Test
    fun `camera status snapshot round-trips and guards malformed JSON`() {
        val saved = WearCameraStatusSnapshot(
            state = WearCameraCaptureState.SAVED,
            fileName = "Linkpoint_20261219.jpg",
            updatedAtMs = 12_345L,
        )
        assertEquals(saved, WearCameraStatusSnapshot.fromPayloadBytes(saved.toPayloadBytes()))

        val err = WearCameraStatusSnapshot(
            state = WearCameraCaptureState.ERROR,
            errorMessage = "Open the 3D view on your phone to capture a snapshot",
            updatedAtMs = 12_346L,
        )
        assertEquals(err, WearCameraStatusSnapshot.fromPayloadBytes(err.toPayloadBytes()))
        assertEquals(WearCameraStatusSnapshot.IDLE, WearCameraStatusSnapshot.fromJsonString("invalid"))
    }

    @Test
    fun `snapshot round-trips KEY_APP_LANGUAGE_TAG and trims whitespace`() {
        val original = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            updatedAtMs = 99_000L,
            appLanguageTag = "  ja  ",
        )

        val payload = original.toPayloadMap()
        assertEquals("ja", payload[WearPresenceKeys.KEY_APP_LANGUAGE_TAG])

        val decoded = WearPresenceSnapshot.fromPayloadMap(payload)
        assertEquals("ja", decoded.appLanguageTag)
        assertTrue(decoded.connected)
        assertEquals("Ahern", decoded.regionName)
    }

    @Test
    fun `offline snapshot preserves KEY_APP_LANGUAGE_TAG and blank tag clears override`() {
        val offlineLocalized = WearPresenceSnapshot(
            connected = false,
            regionName = "ShouldBeCleared",
            onlineFriendsCount = 5,
            updatedAtMs = 55L,
            appLanguageTag = "  pt-BR  ",
        )

        val payload = offlineLocalized.toPayloadMap()
        assertEquals("pt-BR", payload[WearPresenceKeys.KEY_APP_LANGUAGE_TAG])

        val decoded = WearPresenceSnapshot.fromPayloadMap(payload)
        assertFalse(decoded.connected)
        assertNull(decoded.regionName)
        assertEquals(0, decoded.onlineFriendsCount)
        assertEquals(55L, decoded.updatedAtMs)
        assertEquals("pt-BR", decoded.appLanguageTag)

        val systemDefault = WearPresenceSnapshot(connected = false, appLanguageTag = "   ")
        val clearedPayload = systemDefault.toPayloadMap()
        assertEquals("", clearedPayload[WearPresenceKeys.KEY_APP_LANGUAGE_TAG])
        assertEquals("", WearPresenceSnapshot.fromPayloadMap(clearedPayload).appLanguageTag)
    }

    @Test
    fun `legacy payload omitting KEY_APP_LANGUAGE_TAG decodes cleanly to empty string`() {
        val legacyPayload = mapOf<String, Any?>(
            WearPresenceKeys.CONNECTED to true,
            WearPresenceKeys.REGION_NAME to "Morris",
            WearPresenceKeys.ONLINE_FRIENDS_COUNT to 2,
            WearPresenceKeys.UNREAD_IM_COUNT to 1,
            WearPresenceKeys.VOICE_ACTIVE to false,
            WearPresenceKeys.VOICE_MUTED to false,
            WearPresenceKeys.PRESENCE_STATUS to PresenceStatus.ONLINE.name,
            WearPresenceKeys.UPDATED_AT_MS to 10L,
        )

        val decoded = WearPresenceSnapshot.fromPayloadMap(legacyPayload)
        assertTrue(decoded.connected)
        assertEquals("Morris", decoded.regionName)
        assertEquals("", decoded.appLanguageTag)
        assertTrue(decoded.uiSoundsEnabled)
        assertTrue(decoded.hapticFeedbackEnabled)
    }

    @Test
    fun `snapshot round-trips audio and haptic preference flags and preserves them offline`() {
        val connectedMuted = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            updatedAtMs = 123_000L,
            uiSoundsEnabled = false,
            hapticFeedbackEnabled = false,
        )
        val encoded = connectedMuted.toPayloadMap()
        assertEquals(false, encoded[WearPresenceKeys.KEY_UI_SOUNDS_ENABLED])
        assertEquals(false, encoded[WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED])

        val decoded = WearPresenceSnapshot.fromPayloadMap(encoded)
        assertTrue(decoded.connected)
        assertFalse(decoded.uiSoundsEnabled)
        assertFalse(decoded.hapticFeedbackEnabled)

        val offlinePrefs = WearPresenceSnapshot(
            connected = false,
            regionName = "Ignored",
            updatedAtMs = 124_000L,
            uiSoundsEnabled = false,
            hapticFeedbackEnabled = true,
        )
        val offlineDecoded = WearPresenceSnapshot.fromPayloadMap(offlinePrefs.toPayloadMap())
        assertFalse(offlineDecoded.connected)
        assertNull(offlineDecoded.regionName)
        assertFalse(offlineDecoded.uiSoundsEnabled)
        assertTrue(offlineDecoded.hapticFeedbackEnabled)
    }

    @Test
    fun `trigger hud macro command round-trips and rejects malformed payloads`() {
        val cmd = WearCommand.TriggerHudMacro(macroId = "macro-ao-sit-1")
        val (path, payload) = cmd.toPathAndPayload()
        assertEquals(WearDataLayerPaths.CMD_TRIGGER_HUD_MACRO, path)
        assertEquals(cmd, WearCommand.fromPathAndPayload(path, payload))

        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_TRIGGER_HUD_MACRO, null))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_TRIGGER_HUD_MACRO, ByteArray(0)))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_TRIGGER_HUD_MACRO, "   ".toByteArray()))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_TRIGGER_HUD_MACRO,
                "x".repeat(200).toByteArray(),
            ),
        )
    }

    @Test
    fun `offers snapshot caps to 8 offers, truncates message previews, tracks confirmation requirements, and guards malformed JSON`() {
        val longMessage = "m".repeat(200)
        val offers = (1..10).map { i ->
            WearPendingOfferItem(
                id = "00000000-0000-0000-0000-0000000000%02d".format(i),
                kind = when (i) {
                    1 -> WearOfferKind.LURE
                    2 -> WearOfferKind.GROUP_INVITE
                    3 -> WearOfferKind.INVENTORY
                    4 -> WearOfferKind.FRIEND
                    5 -> WearOfferKind.TELEPORT_REQUEST
                    else -> WearOfferKind.CONFERENCE_INVITE
                },
                fromName = "Sender $i",
                messagePreview = if (i == 1) longMessage else "Message $i",
                detailLabel = if (i == 3) "Object" else null,
                membershipFee = if (i == 2) 250 else 0,
            )
        }
        val original = WearOffersSnapshot(
            connected = true,
            offers = offers,
            totalCount = 10,
            updatedAtMs = 42_000L,
        )
        val decoded = WearOffersSnapshot.fromPayloadBytes(original.toPayloadBytes())

        assertTrue(decoded.connected)
        assertEquals(WearSyncBounds.MAX_PENDING_OFFERS, decoded.offers.size)
        assertEquals(10, decoded.totalCount)
        assertEquals(42_000L, decoded.updatedAtMs)
        assertEquals(WearOfferKind.LURE, decoded.offers[0].kind)
        assertEquals(WearSyncBounds.MAX_OFFER_MESSAGE_CHARS, decoded.offers[0].messagePreview.length)
        assertTrue(decoded.offers[0].requiresAcceptConfirmation)
        assertTrue(decoded.offers[1].requiresAcceptConfirmation)
        assertEquals(250, decoded.offers[1].membershipFee)
        assertFalse(decoded.offers[2].requiresAcceptConfirmation)
        assertEquals("Object", decoded.offers[2].detailLabel)
        assertFalse(decoded.offers[3].requiresAcceptConfirmation)

        assertEquals(WearOffersSnapshot.EMPTY, WearOffersSnapshot.fromJsonString("not-json"))
        assertEquals(WearOffersSnapshot.EMPTY, WearOffersSnapshot.fromJsonString(null))
    }

    @Test
    fun `outfits snapshot caps to 12 saved outfits, preserves active outfit metadata, and guards malformed JSON`() {
        val longName = "O".repeat(100)
        val outfits = (1..15).map { i ->
            WearSavedOutfitItem(
                folderId = "10000000-0000-0000-0000-0000000000%02d".format(i),
                name = if (i == 1) longName else "Outfit $i",
            )
        }
        val activeId = "10000000-0000-0000-0000-000000000002"
        val original = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = activeId,
            activeOutfitTitle = "Formal Gala",
            outfits = outfits,
            updatedAtMs = 88_000L,
        )
        val decoded = WearOutfitsSnapshot.fromPayloadBytes(original.toPayloadBytes())

        assertTrue(decoded.connected)
        assertEquals(activeId, decoded.activeOutfitId)
        assertEquals("Formal Gala", decoded.activeOutfitTitle)
        assertEquals(WearSyncBounds.MAX_SAVED_OUTFITS, decoded.outfits.size)
        assertEquals(WearSyncBounds.MAX_OUTFIT_NAME_CHARS, decoded.outfits.first().name.length)
        assertEquals(88_000L, decoded.updatedAtMs)
        assertEquals(WearOutfitsSnapshot.EMPTY, WearOutfitsSnapshot.fromJsonString("{broken"))
    }

    @Test
    fun `respond to offer and wear saved outfit commands round-trip and reject invalid UUIDs`() {
        val validUuid = "11111111-2222-3333-4444-555555555555"
        val commands = listOf(
            WearCommand.RespondToOffer(offerId = validUuid, accept = true),
            WearCommand.RespondToOffer(offerId = validUuid, accept = false),
            WearCommand.WearSavedOutfit(folderId = validUuid, replace = true),
            WearCommand.WearSavedOutfit(folderId = validUuid, replace = false),
        )
        for (command in commands) {
            val (path, payload) = command.toPathAndPayload()
            assertEquals(command, WearCommand.fromPathAndPayload(path, payload))
        }

        // Omitting replace defaults to true for WearSavedOutfit.
        assertEquals(
            WearCommand.WearSavedOutfit(folderId = validUuid, replace = true),
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_WEAR_SAVED_OUTFIT,
                """{"folderId":"$validUuid"}""".toByteArray(),
            ),
        )

        // Invalid UUIDs and malformed payloads must return null.
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_RESPOND_TO_OFFER, null))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_RESPOND_TO_OFFER,
                """{"offerId":"not-a-uuid","accept":true}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_RESPOND_TO_OFFER,
                """{"offerId":"$validUuid"}""".toByteArray(),
            ),
        )
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_WEAR_SAVED_OUTFIT, null))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_WEAR_SAVED_OUTFIT,
                """{"folderId":"bad-uuid","replace":true}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_WEAR_SAVED_OUTFIT,
                """{"folderId":"$validUuid","replace":"yes"}""".toByteArray(),
            ),
        )
    }

    @Test
    fun `presence snapshot round-trips paletteKey and defaults to blank when missing`() {
        val online = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            paletteKey = "  dracula  ",
        )
        val roundTripped = WearPresenceSnapshot.fromPayloadMap(online.toPayloadMap())
        assertEquals("dracula", roundTripped.paletteKey)

        val offline = WearPresenceSnapshot(
            connected = false,
            paletteKey = "pipboy_green",
        )
        val offlineRoundTripped = WearPresenceSnapshot.fromPayloadMap(offline.toPayloadMap())
        assertEquals("pipboy_green", offlineRoundTripped.paletteKey)

        val legacyPayload = mapOf<String, Any?>(
            WearPresenceKeys.CONNECTED to true,
            WearPresenceKeys.REGION_NAME to "LegacySim",
        )
        assertEquals("", WearPresenceSnapshot.fromPayloadMap(legacyPayload).paletteKey)
        assertEquals("", WearPresenceSnapshot.fromPayloadMap(legacyPayload).layoutPackKey)
    }

    @Test
    fun `presence snapshot round-trips layoutPackKey and defaults to blank when missing`() {
        val online = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            paletteKey = "deco",
            layoutPackKey = "  rule_rail  ",
        )
        val roundTripped = WearPresenceSnapshot.fromPayloadMap(online.toPayloadMap())
        assertEquals("rule_rail", roundTripped.layoutPackKey)
        assertEquals("deco", roundTripped.paletteKey)

        val offline = WearPresenceSnapshot(
            connected = false,
            paletteKey = "deco",
            layoutPackKey = "rule_rail",
        )
        val offlineRoundTripped = WearPresenceSnapshot.fromPayloadMap(offline.toPayloadMap())
        assertEquals("rule_rail", offlineRoundTripped.layoutPackKey)

        val legacyPayload = mapOf<String, Any?>(
            WearPresenceKeys.CONNECTED to true,
            WearPresenceKeys.REGION_NAME to "LegacySim",
            WearPresenceKeys.KEY_PALETTE_KEY to "deco",
        )
        assertEquals("", WearPresenceSnapshot.fromPayloadMap(legacyPayload).layoutPackKey)
    }

    @Test
    fun `local chat snapshot enforces 12-message cap, 140-char truncation, sorting, and malformed JSON guards`() {
        val longMessage = "a".repeat(200)
        val messages = (1..16).map { i ->
            WearLocalChatMessage(
                id = i.toLong(),
                senderName = "Resident $i",
                text = if (i == 16) longMessage else "Hello $i",
                timestampMs = i * 1_000L,
                outgoing = i % 2 == 0,
                chatType = if (i == 15) WearLocalChatType.WHISPER else WearLocalChatType.SAY,
            )
        }
        val original = WearLocalChatSnapshot(connected = true, messages = messages, updatedAtMs = 55_000L)
        val decoded = WearLocalChatSnapshot.fromPayloadBytes(original.toPayloadBytes())

        assertTrue(decoded.connected)
        assertEquals(WearSyncBounds.MAX_LOCAL_CHAT_MESSAGES, decoded.messages.size)
        // Newest 12 messages kept, sorted newest-first.
        assertEquals(16L, decoded.messages.first().id)
        assertEquals(WearSyncBounds.MAX_LOCAL_CHAT_MESSAGE_CHARS, decoded.messages.first().text.length)
        assertEquals(WearLocalChatType.WHISPER, decoded.messages[1].chatType)
        assertEquals(5L, decoded.messages.last().id)
        assertEquals(55_000L, decoded.updatedAtMs)

        // Disconnected snapshot clears messages.
        val offline = WearLocalChatSnapshot(connected = false, messages = messages, updatedAtMs = 10L).normalized()
        assertFalse(offline.connected)
        assertTrue(offline.messages.isEmpty())

        assertEquals(WearLocalChatSnapshot.EMPTY, WearLocalChatSnapshot.fromJsonString("not-json"))
        assertEquals(WearLocalChatSnapshot.EMPTY, WearLocalChatSnapshot.fromJsonString(null))
    }

    @Test
    fun `gestures snapshot enforces 10-item cap, name truncation, deduplication, and malformed JSON guards`() {
        val longName = "g".repeat(120)
        val gestures = (1..14).map { i ->
            WearGestureItem(
                itemId = "00000000-0000-0000-0000-0000000000%02d".format(i),
                name = if (i == 1) longName else "Gesture $i",
                trigger = "/g$i",
            )
        } + WearGestureItem(
            itemId = "00000000-0000-0000-0000-000000000001",
            name = "Duplicate",
            trigger = "/dup",
        )
        val original = WearGesturesSnapshot(connected = true, gestures = gestures, updatedAtMs = 66_000L)
        val decoded = WearGesturesSnapshot.fromPayloadBytes(original.toPayloadBytes())

        assertTrue(decoded.connected)
        assertEquals(WearSyncBounds.MAX_ACTIVE_GESTURES, decoded.gestures.size)
        assertEquals(WearSyncBounds.MAX_GESTURE_NAME_CHARS, decoded.gestures.first().name.length)
        assertEquals(66_000L, decoded.updatedAtMs)

        val offline = WearGesturesSnapshot(connected = false, gestures = gestures, updatedAtMs = 10L).normalized()
        assertFalse(offline.connected)
        assertTrue(offline.gestures.isEmpty())

        assertEquals(WearGesturesSnapshot.EMPTY, WearGesturesSnapshot.fromJsonString("{bad"))
        assertEquals(WearGesturesSnapshot.EMPTY, WearGesturesSnapshot.fromJsonString(null))
    }

    @Test
    fun `local chat and gesture wear commands round-trip and reject malformed payloads`() {
        val gestureUuid = "12345678-1234-1234-1234-1234567890ab"
        val commands = listOf(
            WearCommand.SendLocalChat(message = "Hello sandbox!", chatType = WearLocalChatType.SAY),
            WearCommand.SendLocalChat(message = "psst", chatType = WearLocalChatType.WHISPER),
            WearCommand.TriggerGesture(itemId = gestureUuid),
        )
        for (command in commands) {
            val (path, payload) = command.toPathAndPayload()
            assertEquals(command, WearCommand.fromPathAndPayload(path, payload))
        }

        // SendLocalChat defaults chatType to SAY when omitted.
        assertEquals(
            WearCommand.SendLocalChat(message = "Hi", chatType = WearLocalChatType.SAY),
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_SEND_LOCAL_CHAT,
                """{"message":"Hi"}""".toByteArray(),
            ),
        )

        // Malformed SendLocalChat payloads rejected.
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_SEND_LOCAL_CHAT, null))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_SEND_LOCAL_CHAT, "bad".toByteArray()))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_SEND_LOCAL_CHAT,
                """{"message":"   ","chatType":"SAY"}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_SEND_LOCAL_CHAT,
                """{"message":"Hi","chatType":"SHOUT"}""".toByteArray(),
            ),
        )

        // Malformed TriggerGesture payloads rejected.
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_TRIGGER_GESTURE, null))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_TRIGGER_GESTURE, "bad".toByteArray()))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_TRIGGER_GESTURE,
                """{"itemId":"not-a-uuid"}""".toByteArray(),
            ),
        )
    }

    @Test
    fun `camera status snapshot round-trips activePreset and normalizes bounds`() {
        val longPreset = "  " + "p".repeat(60) + "  "
        val original = WearCameraStatusSnapshot(
            state = WearCameraCaptureState.IDLE,
            activePreset = longPreset,
            updatedAtMs = 77_000L,
        )
        val decoded = WearCameraStatusSnapshot.fromPayloadBytes(original.toPayloadBytes())
        assertEquals(WearCameraCaptureState.IDLE, decoded.state)
        assertEquals(WearSyncBounds.MAX_CAMERA_PRESET_CHARS, decoded.activePreset?.length)
        assertEquals(77_000L, decoded.updatedAtMs)
        assertTrue(decoded.contentEquals(WearCameraStatusSnapshot(activePreset = "p".repeat(32))))
        assertFalse(decoded.contentEquals(WearCameraStatusSnapshot(activePreset = "front")))

        val blankPreset = WearCameraStatusSnapshot(activePreset = "   ").normalized()
        assertNull(blankPreset.activePreset)

        // Legacy payload without activePreset decodes with null activePreset.
        val legacy = WearCameraStatusSnapshot.fromJsonString("""{"state":"SAVED","fileName":"shot.jpg","updatedAtMs":10}""")
        assertEquals(WearCameraCaptureState.SAVED, legacy.state)
        assertEquals("shot.jpg", legacy.fileName)
        assertNull(legacy.activePreset)
    }

    @Test
    fun `offer teleport, cycle camera preset, and mark thread read commands round-trip and reject malformed payloads`() {
        val validUuid = "11111111-2222-3333-4444-555555555555"
        val validOpaqueToken = "${WearOpaquePeerToken.PREFIX}0123456789abcdef0123456789abcdef"

        val commands = listOf(
            WearCommand.OfferTeleport(peerId = validUuid, peerName = "Alice Resident"),
            WearCommand.OfferTeleport(peerId = validUuid, peerName = null),
            WearCommand.CycleCameraPreset,
            WearCommand.MarkThreadRead(peerId = validUuid),
            WearCommand.MarkThreadRead(peerId = validOpaqueToken),
        )
        for (command in commands) {
            val (path, payload) = command.toPathAndPayload()
            assertEquals(command, WearCommand.fromPathAndPayload(path, payload))
        }

        // CycleCameraPreset accepts empty or null payload.
        assertEquals(
            WearCommand.CycleCameraPreset,
            WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_CYCLE_CAMERA_PRESET, null),
        )
        assertEquals(
            WearCommand.CycleCameraPreset,
            WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_CYCLE_CAMERA_PRESET, ByteArray(0)),
        )

        // Malformed OfferTeleport payloads rejected.
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_OFFER_TELEPORT, null))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_OFFER_TELEPORT, "bad".toByteArray()))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_OFFER_TELEPORT,
                """{"peerId":"redacted-avatar-1","peerName":"Resident"}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_OFFER_TELEPORT,
                """{"peerId":""}""".toByteArray(),
            ),
        )

        // Malformed MarkThreadRead payloads rejected.
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_MARK_THREAD_READ, null))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_MARK_THREAD_READ, "bad".toByteArray()))
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_MARK_THREAD_READ,
                """{"peerId":"not-a-uuid"}""".toByteArray(),
            ),
        )
        assertNull(
            WearCommand.fromPathAndPayload(
                WearDataLayerPaths.CMD_MARK_THREAD_READ,
                """{"peerId":"opaque-im-short"}""".toByteArray(),
            ),
        )
    }

    @Test
    fun `outfits snapshot round-trips switch state and status message, enforces bounds, and defaults legacy payloads`() {
        val outfitId = "44444444-4444-4444-4444-444444444444"
        val pendingId = "55555555-5555-5555-5555-555555555555"
        val longMessage = "  " + "e".repeat(220) + "  "
        val original = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = outfitId,
            activeOutfitTitle = "Casual",
            outfits = listOf(
                WearSavedOutfitItem(folderId = outfitId, name = "Casual"),
                WearSavedOutfitItem(folderId = pendingId, name = "Formal"),
            ),
            updatedAtMs = 88_000L,
            switchState = WearOutfitSwitchState.FAILED,
            pendingOutfitId = " $pendingId ",
            statusMessage = longMessage,
        )
        val decoded = WearOutfitsSnapshot.fromPayloadBytes(original.toPayloadBytes())

        assertTrue(decoded.connected)
        assertEquals(WearOutfitSwitchState.FAILED, decoded.switchState)
        assertEquals(pendingId, decoded.pendingOutfitId)
        assertEquals(WearSyncBounds.MAX_STATUS_MESSAGE_CHARS, decoded.statusMessage?.length)
        assertEquals(88_000L, decoded.updatedAtMs)

        // contentEquals is sensitive to switchState, pendingOutfitId, and statusMessage.
        assertTrue(decoded.contentEquals(original.copy(updatedAtMs = 99_000L)))
        assertFalse(decoded.contentEquals(original.copy(switchState = WearOutfitSwitchState.APPLIED)))
        assertFalse(decoded.contentEquals(original.copy(pendingOutfitId = outfitId)))
        assertFalse(decoded.contentEquals(original.copy(statusMessage = "Different error")))

        // IDLE normalization clears pendingOutfitId and statusMessage.
        val idle = original.copy(switchState = WearOutfitSwitchState.IDLE).normalized()
        assertEquals(WearOutfitSwitchState.IDLE, idle.switchState)
        assertNull(idle.pendingOutfitId)
        assertNull(idle.statusMessage)

        // Disconnected normalization clears outfits and switch status fields.
        val offline = original.copy(connected = false).normalized()
        assertFalse(offline.connected)
        assertTrue(offline.outfits.isEmpty())
        assertEquals(WearOutfitSwitchState.IDLE, offline.switchState)
        assertNull(offline.pendingOutfitId)
        assertNull(offline.statusMessage)

        // Legacy payload without switchState/pendingOutfitId/statusMessage decodes safely.
        val legacy = WearOutfitsSnapshot.fromJsonString(
            """{"connected":true,"activeOutfitId":"$outfitId","activeOutfitTitle":"Casual","updatedAtMs":42,"outfits":[{"folderId":"$outfitId","name":"Casual"}]}""",
        )
        assertTrue(legacy.connected)
        assertEquals(WearOutfitSwitchState.IDLE, legacy.switchState)
        assertNull(legacy.pendingOutfitId)
        assertNull(legacy.statusMessage)
    }
}
