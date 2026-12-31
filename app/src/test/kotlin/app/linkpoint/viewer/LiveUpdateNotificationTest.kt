package app.linkpoint.viewer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionRestartAlertParser
import app.linkpoint.core.model.RegionRestartAlertResult
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.tools.TeleportRallyMember
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.viewer.calendar.EventReminderNotification
import app.linkpoint.viewer.calendar.ReminderLeadTime
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.ui.UiText
import app.linkpoint.viewer.ui.UploadQuoteState
import app.linkpoint.viewer.voice.VoiceCallNotifications
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import app.linkpoint.viewer.host.R as ViewerHostR

/**
 * Pure-JVM unit tests for Android 16+ Live Updates notification promotion rules,
 * short critical text length limits, discrete teleport stages, and manifest declaration.
 */
class LiveUpdateNotificationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `AndroidManifest declares POST_PROMOTED_NOTIFICATIONS permission`() {
        val manifestFile = resolveAppFile("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifestFile.exists())

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val permissions = mutableSetOf<String>()
        val permNodes = doc.getElementsByTagName("uses-permission")
        for (i in 0 until permNodes.length) {
            val name = permNodes.item(i).attributes?.getNamedItem("android:name")?.nodeValue
            if (name != null) permissions += name
        }
        assertTrue(
            "Manifest must declare android.permission.POST_PROMOTED_NOTIFICATIONS",
            "android.permission.POST_PROMOTED_NOTIFICATIONS" in permissions,
        )
    }

    @Test
    fun `formatShortCriticalText enforces max length and normalizes whitespace`() {
        assertNull(LiveUpdateNotificationSupport.formatShortCriticalText(null))
        assertNull(LiveUpdateNotificationSupport.formatShortCriticalText("   "))
        assertNull(LiveUpdateNotificationSupport.formatShortCriticalText("Voice", maxLength = 0))

        assertEquals("TP…", LiveUpdateNotificationSupport.formatShortCriticalText("TP…"))
        assertEquals("Ahern", LiveUpdateNotificationSupport.formatShortCriticalText("  Ahern  "))
        assertEquals("In call", LiveUpdateNotificationSupport.formatShortCriticalText("In   call"))

        val truncated = LiveUpdateNotificationSupport.formatShortCriticalText("SandboxIsland")
        assertEquals("Sandbo…", truncated)
        assertTrue(
            "Short critical text must not exceed MAX_SHORT_CRITICAL_TEXT_LENGTH",
            truncated!!.length <= LiveUpdateNotificationSupport.MAX_SHORT_CRITICAL_TEXT_LENGTH,
        )
        assertEquals("…", LiveUpdateNotificationSupport.formatShortCriticalText("Voice", maxLength = 1))
    }

    @Test
    fun `TeleportLiveUpdateState maps cross-region phases to discrete stages and excludes local or terminal states`() {
        val initiating = TeleportLiveUpdateState.fromSessionState(
            TeleportSessionState(
                destination = "Ahern",
                phase = TeleportPhase.INITIATING,
                stepPercent = 15,
            ),
        )
        assertNotNull(initiating)
        assertEquals(TeleportLiveUpdateStage.REQUESTING, initiating!!.stage)
        assertEquals("Ahern", initiating.destination)
        assertEquals(15, initiating.progressPercent)

        val contacting = TeleportLiveUpdateState.fromSessionState(
            TeleportSessionState(
                destination = "Ahern",
                regionName = "Morris",
                phase = TeleportPhase.CONTACTING,
                stepPercent = 40,
            ),
        )
        assertEquals(TeleportLiveUpdateStage.HANDSHAKING, contacting!!.stage)
        assertEquals("Morris", contacting.destination)
        assertEquals(40, contacting.progressPercent)

        val preparing = TeleportLiveUpdateState.fromSessionState(
            TeleportSessionState(
                destination = "Morris",
                phase = TeleportPhase.PREPARING,
                stepPercent = 65,
            ),
        )
        assertEquals(TeleportLiveUpdateStage.HANDSHAKING, preparing!!.stage)

        val arriving = TeleportLiveUpdateState.fromSessionState(
            TeleportSessionState(
                destination = "Morris",
                phase = TeleportPhase.ARRIVING,
                stepPercent = 90,
            ),
        )
        assertEquals(TeleportLiveUpdateStage.LOADING_REGION, arriving!!.stage)
        assertEquals(90, arriving.progressPercent)

        // Same-region SILENT_LOCAL jumps must not trigger cross-region Live Updates.
        assertNull(
            TeleportLiveUpdateState.fromSessionState(
                TeleportSessionState(
                    destination = "Morris",
                    phase = TeleportPhase.ARRIVING,
                    presentationMode = TeleportPresentationMode.SILENT_LOCAL,
                ),
            ),
        )

        // Terminal or inactive states collapse cleanly to null.
        for (terminal in listOf(TeleportPhase.COMPLETED, TeleportPhase.FAILED, TeleportPhase.CANCELLED)) {
            assertNull(
                "Terminal phase $terminal must map to null",
                TeleportLiveUpdateState.fromSessionState(
                    TeleportSessionState(destination = "Morris", phase = terminal, stepPercent = 100),
                ),
            )
        }
        assertNull(
            TeleportLiveUpdateState.fromSessionState(
                TeleportSessionState(active = false, destination = "Morris", phase = TeleportPhase.INITIATING),
            ),
        )
        assertNull(TeleportLiveUpdateState.fromSessionState(null))
    }

    @Test
    fun `resolveSpec promotes only active voice calls and cross-region teleports on API 36+ when permitted`() {
        val activeTeleport = TeleportLiveUpdateState(
            destination = "Ahern",
            stage = TeleportLiveUpdateStage.HANDSHAKING,
            progressPercent = 50,
        )

        // Idle background presence must NOT be promoted even on API 36+ when permitted.
        val idleSpec = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
        )
        assertEquals(LiveUpdateNotificationSpec.NONE, idleSpec)

        // Active voice call promotes on API 36+ with concise status text.
        val voiceConnected = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
        )
        assertTrue(voiceConnected.requestPromotedOngoing)
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_VOICE, voiceConnected.shortCriticalText)
        assertNull(voiceConnected.teleportProgress)

        val voiceMuted = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = true,
            hasRecordAudioPermission = true,
            teleportState = null,
        )
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_VOICE_MUTED, voiceMuted.shortCriticalText)

        val voiceConnecting = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = true,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
        )
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_VOICE_CONNECTING, voiceConnecting.shortCriticalText)

        val voiceListenOnly = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = false,
            teleportState = null,
        )
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_VOICE_LISTEN_ONLY, voiceListenOnly.shortCriticalText)

        // Active cross-region teleport promotes with ProgressStyle payload.
        val teleportSpec = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = activeTeleport,
        )
        assertTrue(teleportSpec.requestPromotedOngoing)
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_TELEPORT, teleportSpec.shortCriticalText)
        assertEquals(activeTeleport, teleportSpec.teleportProgress)

        // API < 36 falls back cleanly.
        val preApi36Voice = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
        )
        assertEquals(LiveUpdateNotificationSpec.NONE, preApi36Voice)

        val preApi36Teleport = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = activeTeleport,
        )
        assertEquals(LiveUpdateNotificationSpec.NONE, preApi36Teleport)

        // User-disabled promoted notifications on API 36+ fall back cleanly.
        val disabledPromoted = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = false,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = activeTeleport,
        )
        assertEquals(LiveUpdateNotificationSpec.NONE, disabledPromoted)
    }

    @Test
    fun `resolveSpec clamps long translated chip strings through formatShortCriticalText`() {
        val activeTeleport = TeleportLiveUpdateState(
            destination = "Ahern",
            stage = TeleportLiveUpdateStage.HANDSHAKING,
            progressPercent = 50,
        )

        val longTeleportSpec = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = activeTeleport,
            teleportShortText = "Teletransporte",
        )
        assertEquals("Teletr…", longTeleportSpec.shortCriticalText)
        assertTrue(longTeleportSpec.shortCriticalText!!.length <= LiveUpdateNotificationSupport.MAX_SHORT_CRITICAL_TEXT_LENGTH)

        val longMutedSpec = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = true,
            hasRecordAudioPermission = true,
            teleportState = null,
            voiceMutedShortText = "Silenciado",
        )
        assertEquals("Silenc…", longMutedSpec.shortCriticalText)
        assertTrue(longMutedSpec.shortCriticalText!!.length <= LiveUpdateNotificationSupport.MAX_SHORT_CRITICAL_TEXT_LENGTH)

        val longListenOnlySpec = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = false,
            teleportState = null,
            voiceListenOnlyShortText = "Solo escucha",
        )
        assertEquals("Solo e…", longListenOnlySpec.shortCriticalText)
        assertTrue(longListenOnlySpec.shortCriticalText!!.length <= LiveUpdateNotificationSupport.MAX_SHORT_CRITICAL_TEXT_LENGTH)
    }

    @Test
    fun `buildTeleportProgressStyle constructs three discrete segments totaling 100 and milestone points`() {
        val state = TeleportLiveUpdateState(
            destination = "Ahern",
            stage = TeleportLiveUpdateStage.LOADING_REGION,
            progressPercent = 88,
        )
        val style = LiveUpdateNotificationSupport.buildTeleportProgressStyle(state)

        assertEquals(3, style.progressSegments.size)
        assertEquals(100, style.progressSegments.sumOf { it.length })
        assertEquals(LiveUpdateNotificationSupport.TELEPORT_SEGMENT_LENGTHS, style.progressSegments.map { it.length })
        assertEquals(LiveUpdateNotificationSupport.TELEPORT_STAGE_POINTS, style.progressPoints.map { it.position })
        assertEquals(88, style.progress)
        assertTrue(style.isStyledByProgress)
    }

    @Test
    fun `resolveSpec arbitrates strictly across all five Live Update priorities and falls back below API 36`() {
        val nowMs = 1_700_000_000_000L
        val restart = RegionRestartLiveUpdateState(
            regionName = "Ahern",
            restartAtMs = nowMs + 180_000L,
            notificationId = "restart_1",
        )
        val teleport = TeleportLiveUpdateState(
            destination = "Morris",
            stage = TeleportLiveUpdateStage.HANDSHAKING,
            progressPercent = 50,
        )
        val task = BackgroundTaskLiveUpdateState.BoxUnpack(
            itemName = "Starter Outfit Box",
            stage = UnpackLiveUpdateStage.COPY,
        )
        val event = EventCountdownLiveUpdateState(
            reminderId = "evt_1",
            title = "Live Jazz Set",
            regionName = "Jazz Club",
            slurl = "secondlife://Jazz%20Club/128/128/25",
            startTimeUtcMs = nowMs + 600_000L,
        )

        // 1. Voice beats Region Restart, Teleport, BackgroundTask, Event
        val voiceWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = teleport,
            regionRestartState = restart,
            backgroundTaskState = task,
            eventCountdownState = event,
            nowMs = nowMs,
        )
        assertTrue(voiceWins.requestPromotedOngoing)
        assertTrue(voiceWins.payload is LiveUpdatePayload.Voice)

        // 2. Region Restart beats Teleport, BackgroundTask, Event
        val restartWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = teleport,
            regionRestartState = restart,
            backgroundTaskState = task,
            eventCountdownState = event,
            nowMs = nowMs,
        )
        assertTrue(restartWins.requestPromotedOngoing)
        assertEquals(LiveUpdatePayload.RegionRestart(restart), restartWins.payload)
        assertEquals("Sim 3m", restartWins.shortCriticalText)

        // 3. Teleport beats BackgroundTask and Event
        val teleportWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = teleport,
            regionRestartState = null,
            backgroundTaskState = task,
            eventCountdownState = event,
            nowMs = nowMs,
        )
        assertEquals(LiveUpdatePayload.Teleport(teleport), teleportWins.payload)

        // 4. BackgroundTask beats Event
        val taskWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
            regionRestartState = null,
            backgroundTaskState = task,
            eventCountdownState = event,
            nowMs = nowMs,
        )
        assertEquals(LiveUpdatePayload.BackgroundTask(task), taskWins.payload)
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_UNPACK, taskWins.shortCriticalText)

        // 5. Event promotes when no higher-priority state is active
        val eventWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
            regionRestartState = null,
            backgroundTaskState = null,
            eventCountdownState = event,
            nowMs = nowMs,
        )
        assertEquals(LiveUpdatePayload.EventCountdown(event), eventWins.payload)
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_EVENT, eventWins.shortCriticalText)

        // Pre-API 36 and canPostPromoted=false always return NONE even when all 5 states are active
        assertEquals(
            LiveUpdateNotificationSpec.NONE,
            LiveUpdateNotificationSupport.resolveSpec(
                sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
                canPostPromoted = true,
                voiceActive = true,
                voiceConnecting = false,
                voiceMuted = false,
                hasRecordAudioPermission = true,
                teleportState = teleport,
                regionRestartState = restart,
                backgroundTaskState = task,
                eventCountdownState = event,
                nowMs = nowMs,
            ),
        )
        assertEquals(
            LiveUpdateNotificationSpec.NONE,
            LiveUpdateNotificationSupport.resolveSpec(
                sdkInt = Build.VERSION_CODES.BAKLAVA,
                canPostPromoted = false,
                voiceActive = false,
                voiceConnecting = false,
                voiceMuted = false,
                hasRecordAudioPermission = true,
                teleportState = teleport,
                regionRestartState = restart,
                backgroundTaskState = task,
                eventCountdownState = event,
                nowMs = nowMs,
            ),
        )
    }

    @Test
    fun `RegionRestartLiveUpdateState maps active restartAtMs and clears on expiry or cancellation`() {
        val nowMs = 1_700_000_000_000L
        val activeState = RegionRestartState(
            regionName = "Ahern",
            restartAtMs = nowMs + 180_000L,
            rawMessage = "Region Ahern will restart in 3 minutes",
            notificationId = "restart_ahern",
            updatedAtMs = nowMs,
        )
        val mapped = RegionRestartLiveUpdateState.fromSessionState(activeState, nowMs)
        assertNotNull(mapped)
        assertEquals("Ahern", mapped!!.regionName)
        assertEquals(nowMs + 180_000L, mapped.restartAtMs)
        assertEquals("Sim 3m", mapped.formatDefaultShortChip(nowMs))

        // Under 1 minute formats concise soon chip
        val soonState = activeState.copy(restartAtMs = nowMs + 45_000L)
        val mappedSoon = RegionRestartLiveUpdateState.fromSessionState(soonState, nowMs)
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_REGION_RESTART_SOON, mappedSoon!!.formatDefaultShortChip(nowMs))

        // Expired or missing timestamp maps to null
        assertNull(RegionRestartLiveUpdateState.fromSessionState(activeState.copy(restartAtMs = nowMs), nowMs))
        assertNull(RegionRestartLiveUpdateState.fromSessionState(activeState.copy(restartAtMs = null), nowMs))

        // Cancellation alert parses as Cancelled -> session clears to null -> live update state is null
        val parsedCancel = RegionRestartAlertParser.parse("Region restart has been cancelled", currentRegionName = "Ahern")
        assertTrue(parsedCancel is RegionRestartAlertResult.Cancelled)
        assertNull(RegionRestartLiveUpdateState.fromSessionState(null, nowMs))
    }

    @Test
    fun `BackgroundTaskLiveUpdateState maps Working unpacks and Uploading quotes to ProgressStyle and collapses terminal states`() {
        val rez = BackgroundTaskLiveUpdateState.fromUnpackState(
            UnpackProgressState.Working("Demo Box", UiText.StringResource(ViewerHostR.string.unpack_rezzing_box)),
        )
        assertEquals(UnpackLiveUpdateStage.REZ, rez!!.stage)

        val inspect = BackgroundTaskLiveUpdateState.fromUnpackState(
            UnpackProgressState.Working("Demo Box", UiText.StringResource(ViewerHostR.string.unpack_reading_box_contents)),
        )
        assertEquals(UnpackLiveUpdateStage.INSPECT, inspect!!.stage)

        val copy = BackgroundTaskLiveUpdateState.fromUnpackState(
            UnpackProgressState.Working("Demo Box", UiText.PluralResource(ViewerHostR.plurals.unpack_copying_to_inventory, 3, 3)),
        )
        assertEquals(UnpackLiveUpdateStage.COPY, copy!!.stage)

        val verify = BackgroundTaskLiveUpdateState.fromUnpackState(
            UnpackProgressState.Working("Demo Box", UiText.StringResource(ViewerHostR.string.unpack_verifying_progress, 2, 4)),
        )
        assertEquals(UnpackLiveUpdateStage.VERIFY, verify!!.stage)
        assertTrue(verify.progressPercent in 75..99)

        val unpackStyle = LiveUpdateNotificationSupport.buildBackgroundTaskProgressStyle(verify)
        assertEquals(4, unpackStyle.progressSegments.size)
        assertEquals(100, unpackStyle.progressSegments.sumOf { it.length })
        assertEquals(LiveUpdateNotificationSupport.UNPACK_SEGMENT_LENGTHS, unpackStyle.progressSegments.map { it.length })
        assertEquals(LiveUpdateNotificationSupport.UNPACK_STAGE_POINTS, unpackStyle.progressPoints.map { it.position })
        assertTrue(unpackStyle.isStyledByProgress)

        // Terminal unpack states collapse to null
        assertNull(BackgroundTaskLiveUpdateState.fromUnpackState(UnpackProgressState.Idle))
        assertNull(BackgroundTaskLiveUpdateState.fromUnpackState(UnpackProgressState.Done("Demo Box", UiText.DynamicString("Done"))))
        assertNull(
            BackgroundTaskLiveUpdateState.fromUnpackState(
                UnpackProgressState.Unconfirmed("Demo Box", UiText.DynamicString("Timeout"), boxLocalId = 42L),
            ),
        )
        assertNull(BackgroundTaskLiveUpdateState.fromUnpackState(UnpackProgressState.Error("Demo Box", UiText.DynamicString("Failed"))))

        val quote = AssetUploadQuote(
            assetType = "mesh",
            inventoryType = "object",
            assetTypeCode = 49,
            invTypeCode = 6,
            folderId = UUID.randomUUID(),
            name = "Cyber Jacket",
            description = "",
            nextOwnerMask = 0,
            uploaderUrl = "https://example.invalid/upload",
            uploadPrice = 11,
        )
        val uploading = BackgroundTaskLiveUpdateState.fromUploadQuoteState(UploadQuoteState.Uploading(quote))
        assertNotNull(uploading)
        assertEquals("Cyber Jacket", uploading!!.itemName)
        assertEquals(AssetUploadLiveUpdateStage.UPLOADING, uploading.stage)

        val uploadStyle = LiveUpdateNotificationSupport.buildBackgroundTaskProgressStyle(uploading)
        assertEquals(2, uploadStyle.progressSegments.size)
        assertEquals(100, uploadStyle.progressSegments.sumOf { it.length })
        assertEquals(LiveUpdateNotificationSupport.UPLOAD_SEGMENT_LENGTHS, uploadStyle.progressSegments.map { it.length })
        assertEquals(LiveUpdateNotificationSupport.UPLOAD_STAGE_POINTS, uploadStyle.progressPoints.map { it.position })
        assertTrue(uploadStyle.isStyledByProgress)

        // Non-uploading quote states collapse to null
        assertNull(BackgroundTaskLiveUpdateState.fromUploadQuoteState(UploadQuoteState.Idle))
        assertNull(BackgroundTaskLiveUpdateState.fromUploadQuoteState(UploadQuoteState.Quoting))
        assertNull(BackgroundTaskLiveUpdateState.fromUploadQuoteState(UploadQuoteState.Quoted(quote)))
        assertNull(BackgroundTaskLiveUpdateState.fromUploadQuoteState(UploadQuoteState.Confirming(quote)))
        assertNull(BackgroundTaskLiveUpdateState.fromUploadQuoteState(UploadQuoteState.Expired("Expired")))
        assertNull(BackgroundTaskLiveUpdateState.fromUploadQuoteState(UploadQuoteState.Failed("Failed")))
    }

    @Test
    fun `resolveSpec ranks TeleportRally below Voice, RegionRestart, and Teleport, and above BackgroundTask and EventCountdown`() {
        val nowMs = 1_000_000L
        val restart = RegionRestartLiveUpdateState(regionName = "Ahern", restartAtMs = nowMs + 120_000L)
        val selfTeleport = TeleportLiveUpdateState(
            destination = "Morris",
            stage = TeleportLiveUpdateStage.HANDSHAKING,
            progressPercent = 50,
        )
        val rally = TeleportRallyLiveUpdateState(
            rallyLabel = "Club Staff",
            regionName = "Ahern",
            arrivedCount = 2,
            totalOnlineCount = 5,
            acceptedCount = 1,
            declinedCount = 1,
        )
        val unpack = BackgroundTaskLiveUpdateState.BoxUnpack(
            itemName = "Crate",
            stage = UnpackLiveUpdateStage.COPY,
            progressPercent = 60,
        )
        val event = EventCountdownLiveUpdateState(
            reminderId = "evt-1",
            title = "Live DJ",
            regionName = "Ahern",
            slurl = "secondlife://Ahern/128/128/25",
            startTimeUtcMs = nowMs + 300_000L,
            gridScope = "agni",
            numericId = 1,
        )

        // Voice beats TeleportRally
        val voiceWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = true,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
            teleportRallyState = rally,
            nowMs = nowMs,
        )
        assertTrue(voiceWins.payload is LiveUpdatePayload.Voice)

        // RegionRestart beats TeleportRally
        val restartWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
            regionRestartState = restart,
            teleportRallyState = rally,
            nowMs = nowMs,
        )
        assertTrue(restartWins.payload is LiveUpdatePayload.RegionRestart)

        // Self-Teleport beats TeleportRally
        val teleportWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = selfTeleport,
            teleportRallyState = rally,
            nowMs = nowMs,
        )
        assertTrue(teleportWins.payload is LiveUpdatePayload.Teleport)

        // TeleportRally beats BackgroundTask and EventCountdown
        val rallyWins = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
            backgroundTaskState = unpack,
            eventCountdownState = event,
            teleportRallyState = rally,
            nowMs = nowMs,
        )
        assertTrue(rallyWins.requestPromotedOngoing)
        assertEquals("2/5", rallyWins.shortCriticalText)
        assertEquals(LiveUpdatePayload.TeleportRally(rally), rallyWins.payload)

        // Completed rally (arrived == total) does not promote
        val completedRally = rally.copy(arrivedCount = 5, progressPercent = 100)
        val completedSpec = LiveUpdateNotificationSupport.resolveSpec(
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            voiceActive = false,
            voiceConnecting = false,
            voiceMuted = false,
            hasRecordAudioPermission = true,
            teleportState = null,
            teleportRallyState = completedRally,
            nowMs = nowMs,
        )
        assertEquals(LiveUpdateNotificationSpec.NONE, completedSpec)

        // Segmented progress style splits 100% evenly across totalOnlineCount
        val style = LiveUpdateNotificationSupport.buildTeleportRallyProgressStyle(rally)
        assertEquals(5, style.progressSegments.size)
        assertEquals(100, style.progressSegments.sumOf { it.length })
        assertEquals(4, style.progressPoints.size)
        assertEquals(40, style.progress)
        assertTrue(style.isStyledByProgress)

        // fromRallyState returns null when all online arrived or no online targets
        val activeState = TeleportRallyState(
            id = UUID.randomUUID(),
            title = "Staff",
            hostRegionName = "Ahern",
            hostSlurl = "secondlife://Ahern/128/128/25",
            inviteMessage = "Join me",
            startedAtMs = 1L,
            lastActivityMs = 2L,
            members = listOf(
                TeleportRallyMember(UUID.randomUUID(), "Alice", true, TeleportRallyMemberStatus.ARRIVED, 2L),
                TeleportRallyMember(UUID.randomUUID(), "Bob", true, TeleportRallyMemberStatus.INVITED, 1L),
            ),
        )
        val mapped = TeleportRallyLiveUpdateState.fromRallyState(activeState)
        assertNotNull(mapped)
        assertEquals(1, mapped!!.arrivedCount)
        assertEquals(2, mapped.totalOnlineCount)
        assertEquals("1/2", mapped.formatShortChip())
    }

    private fun resolveAppFile(relativePath: String): File = listOf(File(relativePath), File("app/$relativePath"), File("viewer-host/$relativePath"), File("../viewer-host/$relativePath")).firstOrNull { it.exists() } ?: File("app/$relativePath")
}

@RunWith(RobolectricTestRunner::class)
class LiveUpdateNotificationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class CapturingViewerService(
        private val fakeSdkInt: Int,
        private val fakeCanPostPromoted: Boolean,
        var fakeNowMs: Long = 1_700_000_000_000L,
    ) : ViewerService() {
        val postedNotifications = mutableListOf<Notification>()
        val scheduledCleanups = mutableListOf<Pair<Long, Runnable>>()
        val cancelledCleanups = mutableListOf<Runnable>()

        override fun currentSdkInt(): Int = fakeSdkInt

        override fun canPostPromotedNotifications(): Boolean = fakeCanPostPromoted

        override fun currentTimeMillis(): Long = fakeNowMs

        override fun hasRecordAudioPermission(): Boolean = true

        override fun scheduleLiveUpdateCleanup(delayMs: Long, action: Runnable): Runnable {
            scheduledCleanups += delayMs to action
            return action
        }

        override fun cancelLiveUpdateCleanup(runnable: Runnable?) {
            if (runnable != null) {
                cancelledCleanups += runnable
            }
        }

        override fun postNotificationInPlace(notification: Notification) {
            postedNotifications += notification
        }
    }

    @Before
    fun setUp() {
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
    }

    @After
    fun tearDown() {
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
    }

    @Test
    fun `createSessionNotification promotes active voice call on API 36+ when permitted`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val notification = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            voiceMuted = true,
            voiceCallLabel = "Parcel Voice",
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )

        assertTrue(NotificationCompat.isRequestPromotedOngoing(notification))
        assertPromotedLiveUpdateChannelAndCharacteristics(context, notification)
        val shortText = NotificationCompat.getShortCriticalText(notification)
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_VOICE_MUTED, shortText)
        assertTrue(shortText!!.length <= LiveUpdateNotificationSupport.MAX_SHORT_CRITICAL_TEXT_LENGTH)
        assertEquals(NotificationCompat.CATEGORY_CALL, notification.category)
        assertEquals(3, notification.actions?.size ?: 0)
    }

    @Test
    fun `createSessionNotification attaches ProgressStyle and promoted flags during cross-region teleport on API 36+`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val teleport = TeleportLiveUpdateState(
            destination = "Ahern",
            stage = TeleportLiveUpdateStage.HANDSHAKING,
            progressPercent = 50,
        )
        val notification = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            connectionState = ConnectionState.CONNECTED,
            gridName = "Second Life",
            regionName = "Sandbox",
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            teleportState = teleport,
            canPostPromoted = true,
        )

        assertTrue(NotificationCompat.isRequestPromotedOngoing(notification))
        assertPromotedLiveUpdateChannelAndCharacteristics(context, notification)
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_TELEPORT, NotificationCompat.getShortCriticalText(notification))
        assertEquals(NotificationCompat.CATEGORY_PROGRESS, notification.category)
        assertEquals(50, notification.extras.getInt(NotificationCompat.EXTRA_PROGRESS))
        assertTrue(notification.extras.getBoolean(NotificationCompat.EXTRA_STYLED_BY_PROGRESS))
        val contentText = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("Expected handshaking stage label in '$contentText'", contentText.contains("Handshaking"))
        assertTrue("Expected destination region in '$contentText'", contentText.contains("Ahern"))
    }

    @Test
    fun `ensureNotificationChannel registers silent IMPORTANCE_DEFAULT Live Updates channel while preserving existing IMPORTANCE_LOW channels on upgrade`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = context.getSystemService(NotificationManager::class.java)

        // Simulate an upgraded device with pre-existing IMPORTANCE_LOW channels.
        nm.createNotificationChannel(
            NotificationChannel("connection", "Connection", NotificationManager.IMPORTANCE_LOW),
        )
        nm.createNotificationChannel(
            NotificationChannel(
                VoiceCallNotifications.CHANNEL_ACTIVE_CALL,
                "Active Voice Call",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )

        ViewerService.ensureNotificationChannel(context)

        val liveUpdatesChannel = nm.getNotificationChannel(ViewerService.LIVE_UPDATES_CHANNEL)
        assertNotNull("Expected LIVE_UPDATES_CHANNEL to be registered", liveUpdatesChannel)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, liveUpdatesChannel!!.importance)
        assertNull("Expected LIVE_UPDATES_CHANNEL sound to be null", liveUpdatesChannel.sound)
        assertFalse("Expected LIVE_UPDATES_CHANNEL vibration to be disabled", liveUpdatesChannel.shouldVibrate())
        assertEquals(Notification.VISIBILITY_PUBLIC, liveUpdatesChannel.lockscreenVisibility)
        assertEquals(context.getString(ViewerHostR.string.service_live_updates_channel), liveUpdatesChannel.name.toString())

        val connectionChannel = nm.getNotificationChannel("connection")
        assertNotNull(connectionChannel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, connectionChannel!!.importance)

        val activeCallChannel = nm.getNotificationChannel(VoiceCallNotifications.CHANNEL_ACTIVE_CALL)
        assertNotNull(activeCallChannel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, activeCallChannel!!.importance)
    }

    @Test
    fun `createSessionNotification routes all six promoted Live Update payloads to silent IMPORTANCE_DEFAULT channel`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nowMs = 1_700_000_000_000L

        val voiceNotification = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            voiceCallLabel = "Parcel Voice",
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )
        assertPromotedLiveUpdateChannelAndCharacteristics(context, voiceNotification)

        val regionRestartNotification = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            regionRestartState = RegionRestartLiveUpdateState(
                regionName = "Ahern",
                restartAtMs = nowMs + 180_000L,
                notificationId = "restart_channel_test",
            ),
            nowMs = nowMs,
            canPostPromoted = true,
        )
        assertPromotedLiveUpdateChannelAndCharacteristics(context, regionRestartNotification)

        val teleportNotification = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            teleportState = TeleportLiveUpdateState(
                destination = "Ahern",
                stage = TeleportLiveUpdateStage.HANDSHAKING,
                progressPercent = 50,
            ),
            canPostPromoted = true,
        )
        assertPromotedLiveUpdateChannelAndCharacteristics(context, teleportNotification)

        val teleportRallyNotification = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            teleportRallyState = TeleportRallyLiveUpdateState(
                rallyLabel = "Club Staff",
                regionName = "Ahern",
                arrivedCount = 2,
                totalOnlineCount = 5,
            ),
            canPostPromoted = true,
        )
        assertPromotedLiveUpdateChannelAndCharacteristics(context, teleportRallyNotification)

        val backgroundTaskNotification = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            backgroundTaskState = BackgroundTaskLiveUpdateState.BoxUnpack(
                itemName = "Starter Box",
                stage = UnpackLiveUpdateStage.COPY,
                progressPercent = 60,
            ),
            canPostPromoted = true,
        )
        assertPromotedLiveUpdateChannelAndCharacteristics(context, backgroundTaskNotification)

        val eventCountdownNotification = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            eventCountdownState = EventCountdownLiveUpdateState(
                reminderId = "evt_channel_1",
                title = "Live Acoustic Set",
                regionName = "Acoustic Cove",
                slurl = "secondlife://Acoustic%20Cove/128/128/25",
                startTimeUtcMs = nowMs + 300_000L,
            ),
            nowMs = nowMs,
            canPostPromoted = true,
        )
        assertPromotedLiveUpdateChannelAndCharacteristics(context, eventCountdownNotification)
    }

    @Test
    fun `createSessionNotification preserves PrivacyShieldPolicy redaction on promoted Live Updates`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val privatePolicy = NotificationPrivacyPolicy(hideNames = true, hideLocation = true)

        val promotedVoice = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            voiceCallLabel = "Secret Caller",
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            privacyPolicy = privatePolicy,
        )
        assertPromotedLiveUpdateChannelAndCharacteristics(context, promotedVoice)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, promotedVoice.visibility)

        val promotedTeleport = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            teleportState = TeleportLiveUpdateState(
                destination = "Secret Region",
                stage = TeleportLiveUpdateStage.HANDSHAKING,
                progressPercent = 50,
            ),
            canPostPromoted = true,
            privacyPolicy = privatePolicy,
        )
        assertPromotedLiveUpdateChannelAndCharacteristics(context, promotedTeleport)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, promotedTeleport.visibility)
    }

    @Test
    fun `createSessionNotification falls back cleanly on API under 36 and when promoted notifications are disabled`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val teleport = TeleportLiveUpdateState(
            destination = "Ahern",
            stage = TeleportLiveUpdateStage.REQUESTING,
            progressPercent = 15,
        )

        // API < 36 fallback (teleport)
        val preApi36 = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            teleportState = teleport,
            canPostPromoted = true,
        )
        assertNonPromotedLowImportanceChannel(context, preApi36, "connection")
        assertEquals(NotificationCompat.CATEGORY_SERVICE, preApi36.category)

        // API 36+ with user-disabled promoted notifications fallback (voice)
        val disabledVoice = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = false,
        )
        assertNonPromotedLowImportanceChannel(context, disabledVoice, VoiceCallNotifications.CHANNEL_ACTIVE_CALL)
        assertEquals(NotificationCompat.CATEGORY_CALL, disabledVoice.category)

        // Idle background presence on API 36+ with promoted enabled must NOT promote.
        val idle = ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            teleportState = null,
            canPostPromoted = true,
        )
        assertNonPromotedLowImportanceChannel(context, idle, "connection")
        assertEquals(NotificationCompat.CATEGORY_SERVICE, idle.category)
    }

    @Test
    fun `canPostPromotedNotifications returns false below API 36`() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertFalse(LiveUpdateNotificationSupport.canPostPromotedNotifications(context, Build.VERSION_CODES.VANILLA_ICE_CREAM))
    }

    @Test
    fun `syncTeleportState promotes during cross-region stages and collapses cleanly on completion`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val service = CapturingViewerService(
            fakeSdkInt = Build.VERSION_CODES.BAKLAVA,
            fakeCanPostPromoted = true,
        )
        val attachBase = android.content.ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        attachBase.isAccessible = true
        attachBase.invoke(service, app)

        ViewerService.isRunning = true
        ViewerService.activeInstance = service

        assertTrue(
            ViewerService.syncTeleportState(
                app,
                TeleportSessionState(destination = "Ahern", phase = TeleportPhase.INITIATING, stepPercent = 15),
            ),
        )
        assertTrue(
            ViewerService.syncTeleportState(
                app,
                TeleportSessionState(destination = "Ahern", phase = TeleportPhase.ARRIVING, stepPercent = 90),
            ),
        )
        assertTrue(
            ViewerService.syncTeleportState(
                app,
                TeleportSessionState(destination = "Ahern", phase = TeleportPhase.COMPLETED, stepPercent = 100),
            ),
        )

        assertEquals(3, service.postedNotifications.size)
        assertPromotedLiveUpdateChannelAndCharacteristics(app, service.postedNotifications[0])
        assertEquals(15, service.postedNotifications[0].extras.getInt(NotificationCompat.EXTRA_PROGRESS))
        assertPromotedLiveUpdateChannelAndCharacteristics(app, service.postedNotifications[1])
        assertEquals(90, service.postedNotifications[1].extras.getInt(NotificationCompat.EXTRA_PROGRESS))

        // On completion, Live Update promotion collapses cleanly back to standard ongoing notification.
        assertNonPromotedLowImportanceChannel(app, service.postedNotifications[2], "connection")
        assertEquals(NotificationCompat.CATEGORY_SERVICE, service.postedNotifications[2].category)
        assertNull(service.lastTeleportState)
    }

    @Test
    fun `createSessionNotification uses localized chip strings for non-English locales`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val esContext = contextForLocale(app, "es")
        val jaContext = contextForLocale(app, "ja")

        val esVoiceMuted = ViewerService.createSessionNotification(
            context = esContext,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            voiceMuted = true,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )
        val esVoiceMutedChip = NotificationCompat.getShortCriticalText(esVoiceMuted)
        assertEquals("Silenc.", esVoiceMutedChip)
        assertNotEquals(LiveUpdateNotificationSupport.SHORT_TEXT_VOICE_MUTED, esVoiceMutedChip)
        assertTrue(esVoiceMutedChip!!.length <= LiveUpdateNotificationSupport.MAX_SHORT_CRITICAL_TEXT_LENGTH)

        val esVoiceConnecting = ViewerService.createSessionNotification(
            context = esContext,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            voiceConnecting = true,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )
        assertEquals("Voz…", NotificationCompat.getShortCriticalText(esVoiceConnecting))

        val esVoiceListenOnly = ViewerService.createSessionNotification(
            context = esContext,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            hasRecordAudioPermission = false,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )
        assertEquals("Escucha", NotificationCompat.getShortCriticalText(esVoiceListenOnly))

        val esVoiceActive = ViewerService.createSessionNotification(
            context = esContext,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = true,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )
        assertEquals("Voz", NotificationCompat.getShortCriticalText(esVoiceActive))

        val teleport = TeleportLiveUpdateState(
            destination = "Ahern",
            stage = TeleportLiveUpdateStage.HANDSHAKING,
            progressPercent = 50,
        )
        val jaTeleport = ViewerService.createSessionNotification(
            context = jaContext,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            teleportState = teleport,
            canPostPromoted = true,
        )
        val jaTeleportChip = NotificationCompat.getShortCriticalText(jaTeleport)
        assertEquals("テレポート…", jaTeleportChip)
        assertNotEquals(LiveUpdateNotificationSupport.SHORT_TEXT_TELEPORT, jaTeleportChip)
        assertTrue(jaTeleportChip!!.length <= LiveUpdateNotificationSupport.MAX_SHORT_CRITICAL_TEXT_LENGTH)
    }

    @Test
    fun `syncRegionRestartState promotes chronometer countdown with Evacuate action and clears on cancel or region change`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nowMs = 1_700_000_000_000L
        val restartAtMs = nowMs + 180_000L
        val service = CapturingViewerService(
            fakeSdkInt = Build.VERSION_CODES.BAKLAVA,
            fakeCanPostPromoted = true,
            fakeNowMs = nowMs,
        )
        attachBase(service, app)
        ViewerService.isRunning = true
        ViewerService.activeInstance = service

        assertTrue(
            ViewerService.syncRegionRestartState(
                app,
                RegionRestartState(
                    regionName = "Ahern",
                    restartAtMs = restartAtMs,
                    rawMessage = "Region Ahern will restart in 3 minutes",
                    notificationId = "restart_1",
                    updatedAtMs = nowMs,
                ),
            ),
        )
        assertEquals(1, service.postedNotifications.size)
        val promoted = service.postedNotifications[0]
        assertTrue(NotificationCompat.isRequestPromotedOngoing(promoted))
        assertEquals("Sim 3m", NotificationCompat.getShortCriticalText(promoted))
        assertTrue(promoted.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(promoted.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(restartAtMs, promoted.`when`)
        val evacuateAction = promoted.actions?.firstOrNull { it.title?.toString() == "Evacuate" }
        assertNotNull("Expected Evacuate action on promoted region restart notification", evacuateAction)
        val evacuateIntent = Shadows.shadowOf(evacuateAction!!.actionIntent).savedIntent
        assertEquals(ViewerService.ACTION_OPEN_REGION_RESTART_EVACUATION, evacuateIntent.action)
        assertEquals(1, service.scheduledCleanups.size)
        assertEquals(180_000L, service.scheduledCleanups[0].first)

        // Region change via updateNotification clears stale region restart countdown immediately.
        assertTrue(ViewerService.updateNotification(context = app, regionName = "Morris"))
        assertNull(service.lastRegionRestartState)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(service.postedNotifications.last()))

        // Re-activating and cancelling (null) clears cleanly.
        assertTrue(
            ViewerService.syncRegionRestartState(
                app,
                RegionRestartState(
                    regionName = "Morris",
                    restartAtMs = restartAtMs,
                    rawMessage = "Region Morris will restart in 3 minutes",
                    notificationId = "restart_2",
                    updatedAtMs = nowMs,
                ),
            ),
        )
        assertNotNull(service.lastRegionRestartState)
        assertTrue(ViewerService.syncRegionRestartState(app, null))
        assertNull(service.lastRegionRestartState)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(service.postedNotifications.last()))
    }

    @Test
    fun `syncBackgroundTaskProgress and syncEventReminderCountdown promote, expire cleanly, and clear on disconnect`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nowMs = 1_700_000_000_000L
        val service = CapturingViewerService(
            fakeSdkInt = Build.VERSION_CODES.BAKLAVA,
            fakeCanPostPromoted = true,
            fakeNowMs = nowMs,
        )
        attachBase(service, app)
        ViewerService.isRunning = true
        ViewerService.activeInstance = service

        // 1. Box unpack promotes 4-segment ProgressStyle
        val unpackTask = BackgroundTaskLiveUpdateState.fromUnpackState(
            UnpackProgressState.Working("Starter Box", UiText.StringResource(ViewerHostR.string.unpack_verifying_inventory)),
        )
        assertTrue(ViewerService.syncBackgroundTaskProgress(app, unpackTask))
        val unpackNotif = service.postedNotifications.last()
        assertTrue(NotificationCompat.isRequestPromotedOngoing(unpackNotif))
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_UNPACK, NotificationCompat.getShortCriticalText(unpackNotif))
        assertEquals(NotificationCompat.CATEGORY_PROGRESS, unpackNotif.category)
        assertTrue(unpackNotif.extras.getBoolean(NotificationCompat.EXTRA_STYLED_BY_PROGRESS))

        // Terminal unpack state collapses cleanly
        assertTrue(ViewerService.syncBackgroundTaskProgress(app, null))
        assertFalse(NotificationCompat.isRequestPromotedOngoing(service.postedNotifications.last()))

        // 2. Event countdown promotes chronometer with Teleport Now action and single-shot expiry cleanup
        val reminder = ScheduledEventReminder(
            id = "evt_live_1",
            title = "Live Acoustic Set",
            regionName = "Acoustic Cove",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Acoustic%20Cove/128/128/25",
            startTimeUtcMs = nowMs + 300_000L,
            endTimeUtcMs = nowMs + 3_900_000L,
            leadTimeMinutes = ReminderLeadTime.MINUTES_15.minutes,
            triggerAtUtcMs = nowMs,
        )
        assertTrue(ViewerService.syncEventReminderCountdown(app, reminder))
        val eventNotif = service.postedNotifications.last()
        assertTrue(NotificationCompat.isRequestPromotedOngoing(eventNotif))
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_EVENT, NotificationCompat.getShortCriticalText(eventNotif))
        assertTrue(eventNotif.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(eventNotif.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(reminder.startTimeUtcMs, eventNotif.`when`)
        assertNotNull(eventNotif.actions?.firstOrNull { it.title?.toString() == "Teleport Now" })

        // Single-shot expiry cleanup fires once when target timestamp passes
        val (_, cleanupRunnable) = service.scheduledCleanups.last()
        service.fakeNowMs = reminder.startTimeUtcMs + 1_000L
        cleanupRunnable.run()
        assertNull(service.lastEventCountdownState)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(service.postedNotifications.last()))

        // Disconnect clears all cached Live Update states
        service.fakeNowMs = nowMs
        assertTrue(ViewerService.syncBackgroundTaskProgress(app, unpackTask))
        assertTrue(ViewerService.syncEventReminderCountdown(app, reminder))
        assertTrue(ViewerService.updateNotification(context = app, connectionState = ConnectionState.DISCONNECTED))
        assertNull(service.lastBackgroundTaskState)
        assertNull(service.lastEventCountdownState)
        assertNull(service.lastRegionRestartState)
        assertNull(service.lastTeleportState)
    }

    @Test
    fun `EventReminderNotification promotes on API 36+ when future and falls back to BigTextStyle below API 36`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nowMs = 1_700_000_000_000L
        val reminder = ScheduledEventReminder(
            id = "evt_cold_1",
            title = "Midnight DJ Party",
            regionName = "Club Neon",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Club%20Neon/128/128/25",
            startTimeUtcMs = nowMs + 900_000L,
            endTimeUtcMs = nowMs + 4_500_000L,
            leadTimeMinutes = ReminderLeadTime.MINUTES_15.minutes,
            triggerAtUtcMs = nowMs,
        )

        val promoted = EventReminderNotification.buildNotification(
            context = app,
            reminder = reminder,
            nowMs = nowMs,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )
        assertTrue(NotificationCompat.isRequestPromotedOngoing(promoted))
        assertTrue((promoted.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertEquals(LiveUpdateNotificationSupport.SHORT_TEXT_EVENT, NotificationCompat.getShortCriticalText(promoted))
        assertTrue(promoted.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(promoted.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(reminder.startTimeUtcMs, promoted.`when`)
        assertEquals(900_000L, promoted.timeoutAfter)
        assertTrue((promoted.flags and Notification.FLAG_AUTO_CANCEL) != 0)
        val promotedActionTitles = promoted.actions?.map { it.title?.toString() }.orEmpty()
        assertTrue("Expected Teleport Now action", "Teleport Now" in promotedActionTitles)
        assertTrue("Expected Snooze 10 min action", "Snooze 10 min" in promotedActionTitles)

        // Below API 36 falls back to BigTextStyle without promoted ongoing attributes
        val preApi36 = EventReminderNotification.buildNotification(
            context = app,
            reminder = reminder,
            nowMs = nowMs,
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            canPostPromoted = true,
        )
        assertFalse(NotificationCompat.isRequestPromotedOngoing(preApi36))
        assertTrue((preApi36.flags and Notification.FLAG_ONGOING_EVENT) == 0)
        assertNull(NotificationCompat.getShortCriticalText(preApi36))
        assertFalse(preApi36.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertNotNull(preApi36.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        assertTrue((preApi36.flags and Notification.FLAG_AUTO_CANCEL) != 0)

        // When promoted posting is not permitted, fall back to non-ongoing BigTextStyle
        val unpermitted = EventReminderNotification.buildNotification(
            context = app,
            reminder = reminder,
            nowMs = nowMs,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = false,
        )
        assertFalse(NotificationCompat.isRequestPromotedOngoing(unpermitted))
        assertTrue((unpermitted.flags and Notification.FLAG_ONGOING_EVENT) == 0)
        assertNull(NotificationCompat.getShortCriticalText(unpermitted))
        assertFalse(unpermitted.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertNotNull(unpermitted.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        assertTrue((unpermitted.flags and Notification.FLAG_AUTO_CANCEL) != 0)

        // When event start has already been reached or passed (remainingMs <= 0), stay non-ongoing
        val atStart = EventReminderNotification.buildNotification(
            context = app,
            reminder = reminder,
            nowMs = reminder.startTimeUtcMs,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )
        assertFalse(NotificationCompat.isRequestPromotedOngoing(atStart))
        assertTrue((atStart.flags and Notification.FLAG_ONGOING_EVENT) == 0)
        assertNull(NotificationCompat.getShortCriticalText(atStart))
        assertFalse(atStart.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertNotNull(atStart.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        assertTrue((atStart.flags and Notification.FLAG_AUTO_CANCEL) != 0)

        val overdue = EventReminderNotification.buildNotification(
            context = app,
            reminder = reminder,
            nowMs = reminder.startTimeUtcMs + 60_000L,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
        )
        assertFalse(NotificationCompat.isRequestPromotedOngoing(overdue))
        assertTrue((overdue.flags and Notification.FLAG_ONGOING_EVENT) == 0)
        assertNull(NotificationCompat.getShortCriticalText(overdue))
        assertFalse(overdue.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertNotNull(overdue.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        assertTrue((overdue.flags and Notification.FLAG_AUTO_CANCEL) != 0)
    }

    @Test
    fun `ViewerService promotes TeleportRally Live Update on API 36+ with segmented progress and short chip`() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val rallyState = TeleportRallyLiveUpdateState(
            rallyLabel = "Club Staff",
            regionName = "Ahern",
            arrivedCount = 2,
            totalOnlineCount = 5,
        )
        val promoted = ViewerService.createSessionNotification(
            context = app,
            statusText = null,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            canPostPromoted = true,
            teleportRallyState = rallyState,
        )
        assertTrue(NotificationCompat.isRequestPromotedOngoing(promoted))
        assertPromotedLiveUpdateChannelAndCharacteristics(app, promoted)
        assertEquals("2/5", NotificationCompat.getShortCriticalText(promoted))
        assertEquals(NotificationCompat.CATEGORY_PROGRESS, promoted.category)
        val contentText = promoted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("Expected rally content text to include Ahern and 2/5, got: $contentText", contentText.contains("Ahern") && contentText.contains("2/5"))
    }

    @Test
    fun `sync methods update state and schedule expiry without posting while incomingCallRinging is true`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nowMs = 1_700_000_000_000L
        val service = CapturingViewerService(
            fakeSdkInt = Build.VERSION_CODES.BAKLAVA,
            fakeCanPostPromoted = true,
            fakeNowMs = nowMs,
        )
        attachBase(service, app)
        service.incomingCallRinging = true
        ViewerService.isRunning = true
        ViewerService.activeInstance = service

        val teleportSession = TeleportSessionState(
            destination = "Ahern",
            phase = TeleportPhase.INITIATING,
            stepPercent = 25,
        )
        val restartState = RegionRestartState(
            regionName = "Ahern",
            restartAtMs = nowMs + 180_000L,
            rawMessage = "Region Ahern will restart in 3 minutes",
            notificationId = "restart_ringing",
            updatedAtMs = nowMs,
        )
        val rallyState = TeleportRallyLiveUpdateState(
            rallyLabel = "Club Staff",
            regionName = "Ahern",
            arrivedCount = 1,
            totalOnlineCount = 4,
        )
        val taskState = BackgroundTaskLiveUpdateState.BoxUnpack(
            itemName = "Starter Box",
            stage = UnpackLiveUpdateStage.COPY,
            progressPercent = 50,
        )
        val reminder = ScheduledEventReminder(
            id = "evt_ringing_1",
            title = "Live Jazz Set",
            regionName = "Jazz Club",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Jazz%20Club/128/128/25",
            startTimeUtcMs = nowMs + 300_000L,
            endTimeUtcMs = nowMs + 3_900_000L,
            leadTimeMinutes = ReminderLeadTime.MINUTES_15.minutes,
            triggerAtUtcMs = nowMs,
        )

        assertTrue(ViewerService.syncSpokenReadout(app, active = true, muted = true))
        assertTrue(ViewerService.syncTeleportState(app, teleportSession))
        assertTrue(ViewerService.syncRegionRestartState(app, restartState))
        assertTrue(ViewerService.syncTeleportRallyState(app, rallyState))
        assertTrue(ViewerService.syncBackgroundTaskProgress(app, taskState))
        assertTrue(ViewerService.syncEventReminderCountdown(app, reminder))

        assertTrue(service.lastSpokenReadoutActive)
        assertTrue(service.lastSpokenReadoutMuted)
        assertEquals(TeleportLiveUpdateState.fromSessionState(teleportSession), service.lastTeleportState)
        assertEquals(RegionRestartLiveUpdateState.fromSessionState(restartState, nowMs), service.lastRegionRestartState)
        assertEquals(rallyState, service.lastTeleportRallyState)
        assertEquals(taskState, service.lastBackgroundTaskState)
        assertEquals(EventCountdownLiveUpdateState.fromReminder(reminder, nowMs), service.lastEventCountdownState)
        assertEquals(listOf(180_000L, 300_000L), service.scheduledCleanups.map { it.first })
        assertTrue("No notification should be posted while incomingCallRinging is true", service.postedNotifications.isEmpty())
    }

    @Test
    fun `sync methods return false when not running and fall back to NotificationManager when activeInstance is null`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nm = app.getSystemService(NotificationManager::class.java)
        val shadowNm = Shadows.shadowOf(nm)
        val nowMs = System.currentTimeMillis()

        val teleportSession = TeleportSessionState(
            destination = "Ahern",
            phase = TeleportPhase.CONTACTING,
            stepPercent = 40,
        )
        val restartState = RegionRestartState(
            regionName = "Ahern",
            restartAtMs = nowMs + 180_000L,
            rawMessage = "Region Ahern will restart in 3 minutes",
            notificationId = "restart_fallback",
            updatedAtMs = nowMs,
        )
        val rallyState = TeleportRallyLiveUpdateState(
            rallyLabel = "Club Staff",
            regionName = "Ahern",
            arrivedCount = 2,
            totalOnlineCount = 5,
        )
        val taskState = BackgroundTaskLiveUpdateState.BoxUnpack(
            itemName = "Starter Box",
            stage = UnpackLiveUpdateStage.VERIFY,
            progressPercent = 80,
        )
        val reminder = ScheduledEventReminder(
            id = "evt_fallback_1",
            title = "Live Jazz Set",
            regionName = "Jazz Club",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Jazz%20Club/128/128/25",
            startTimeUtcMs = nowMs + 300_000L,
            endTimeUtcMs = nowMs + 3_900_000L,
            leadTimeMinutes = ReminderLeadTime.MINUTES_15.minutes,
            triggerAtUtcMs = nowMs,
        )

        // When service is not running, all six sync methods short-circuit and post nothing.
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
        assertFalse(ViewerService.syncSpokenReadout(app, active = true, muted = false))
        assertFalse(ViewerService.syncTeleportState(app, teleportSession))
        assertFalse(ViewerService.syncRegionRestartState(app, restartState))
        assertFalse(ViewerService.syncTeleportRallyState(app, rallyState))
        assertFalse(ViewerService.syncBackgroundTaskProgress(app, taskState))
        assertFalse(ViewerService.syncEventReminderCountdown(app, reminder))
        assertNull(shadowNm.getNotification(ViewerService.NOTIFICATION_ID))

        // When running with a null activeInstance, each method falls back to NotificationManager.notify.
        ViewerService.isRunning = true
        ViewerService.activeInstance = null

        assertTrue(ViewerService.syncSpokenReadout(app, active = true, muted = false))
        assertNotNull(shadowNm.getNotification(ViewerService.NOTIFICATION_ID))
        nm.cancel(ViewerService.NOTIFICATION_ID)

        assertTrue(ViewerService.syncTeleportState(app, teleportSession))
        assertNotNull(shadowNm.getNotification(ViewerService.NOTIFICATION_ID))
        nm.cancel(ViewerService.NOTIFICATION_ID)

        assertTrue(ViewerService.syncRegionRestartState(app, restartState))
        assertNotNull(shadowNm.getNotification(ViewerService.NOTIFICATION_ID))
        nm.cancel(ViewerService.NOTIFICATION_ID)

        assertTrue(ViewerService.syncTeleportRallyState(app, rallyState))
        assertNotNull(shadowNm.getNotification(ViewerService.NOTIFICATION_ID))
        nm.cancel(ViewerService.NOTIFICATION_ID)

        assertTrue(ViewerService.syncBackgroundTaskProgress(app, taskState))
        assertNotNull(shadowNm.getNotification(ViewerService.NOTIFICATION_ID))
        nm.cancel(ViewerService.NOTIFICATION_ID)

        assertTrue(ViewerService.syncEventReminderCountdown(app, reminder))
        assertNotNull(shadowNm.getNotification(ViewerService.NOTIFICATION_ID))
    }

    private fun assertPromotedLiveUpdateChannelAndCharacteristics(
        context: Context,
        notification: Notification,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java)
        assertEquals(ViewerService.LIVE_UPDATES_CHANNEL, notification.channelId)
        val channel = nm.getNotificationChannel(notification.channelId)
        assertNotNull("Expected registered channel for ${notification.channelId}", channel)
        assertTrue(
            "Expected promoted channel importance >= IMPORTANCE_DEFAULT, got ${channel!!.importance}",
            channel.importance >= NotificationManager.IMPORTANCE_DEFAULT,
        )
        assertNull("Expected promoted Live Updates channel sound to be null", channel.sound)
        assertFalse("Expected promoted Live Updates channel vibration to be disabled", channel.shouldVibrate())
        assertTrue(NotificationCompat.isRequestPromotedOngoing(notification))
        assertTrue(
            "Expected FLAG_ONGOING_EVENT on promoted notification",
            (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0,
        )
        assertTrue(
            "Expected FLAG_ONLY_ALERT_ONCE on promoted notification",
            (notification.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0,
        )
        assertFalse(
            "Expected non-blank title on promoted notification",
            notification.extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank(),
        )
        val shortText = NotificationCompat.getShortCriticalText(notification)
        assertFalse("Expected non-blank shortCriticalText on promoted notification", shortText.isNullOrBlank())
        assertTrue(shortText!!.length <= LiveUpdateNotificationSupport.MAX_SHORT_CRITICAL_TEXT_LENGTH)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            assertTrue(NotificationCompat.hasPromotableCharacteristics(notification))
        }
    }

    private fun assertNonPromotedLowImportanceChannel(
        context: Context,
        notification: Notification,
        expectedChannelId: String,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java)
        assertEquals(expectedChannelId, notification.channelId)
        val channel = nm.getNotificationChannel(expectedChannelId)
        assertNotNull("Expected registered channel for $expectedChannelId", channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel!!.importance)
        assertFalse(NotificationCompat.isRequestPromotedOngoing(notification))
        assertNull(NotificationCompat.getShortCriticalText(notification))
    }

    private fun attachBase(service: ViewerService, app: Context) {
        val attachBase = android.content.ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        attachBase.isAccessible = true
        val _ = attachBase.invoke(service, app)
    }

    private fun contextForLocale(base: Context, languageTag: String): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(languageTag))
        return base.createConfigurationContext(config)
    }
}
