package app.linkpoint.viewer

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Unit tests for [ViewerService] foreground service migration to `remoteMessaging`,
 * `START_NOT_STICKY` null/empty intent handling, non-destructive `onTimeout`,
 * safe `microphone` promotion guards, in-place notification updates, and
 * [ViewerHost] reconnect service retention.
 */
class ViewerServiceLifecycleTest {

    private class FakeIntent(
        private val booleans: Map<String, Boolean> = emptyMap(),
        private val strings: Map<String, String?> = emptyMap(),
    ) : Intent() {
        override fun getBooleanExtra(name: String?, defaultValue: Boolean): Boolean = booleans[name] ?: defaultValue

        override fun getStringExtra(name: String?): String? = strings[name]
    }

    private class FakeViewerService(
        var fakeSdkInt: Int = Build.VERSION_CODES.VANILLA_ICE_CREAM,
        var fakeHasMicPerm: Boolean = true,
    ) : ViewerService() {
        val startedForegroundTypes = mutableListOf<Int>()
        val inPlaceNotifications = mutableListOf<String>()
        val builtNotificationTexts = mutableListOf<String>()
        val stopSelfStartIds = mutableListOf<Int>()
        val loggedWarnings = mutableListOf<String>()
        var syncWifiLockCount = 0
        var startForegroundThrower: ((Int) -> Throwable?)? = null

        override fun currentSdkInt(): Int = fakeSdkInt

        override fun hasRecordAudioPermission(): Boolean = fakeHasMicPerm

        override fun buildNotification(
            context: Context,
            statusText: String,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
        ): Notification {
            val formatted = formatNotificationContentText(statusText, voiceActive, mediaActive, nowPlaying)
            builtNotificationTexts += formatted
            return Notification()
        }

        override fun startForegroundCompat(notification: Notification, fgsType: Int) {
            val err = startForegroundThrower?.invoke(fgsType)
            if (err != null) throw err
            startedForegroundTypes += fgsType
        }

        override fun postNotificationInPlace(notification: Notification) {
            inPlaceNotifications += builtNotificationTexts.lastOrNull().orEmpty()
        }

        override fun requestStopSelf(startId: Int) {
            stopSelfStartIds += startId
        }

        override fun logWarning(message: String, error: Throwable?) {
            loggedWarnings += message
        }

        override fun syncWifiLock() {
            syncWifiLockCount++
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
    fun `AndroidManifest declares remoteMessaging permission and ViewerService type without dataSync`() {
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
            "Manifest must declare FOREGROUND_SERVICE_REMOTE_MESSAGING",
            "android.permission.FOREGROUND_SERVICE_REMOTE_MESSAGING" in permissions,
        )
        assertTrue(
            "Manifest must keep FOREGROUND_SERVICE_MICROPHONE",
            "android.permission.FOREGROUND_SERVICE_MICROPHONE" in permissions,
        )
        assertTrue(
            "Manifest must keep FOREGROUND_SERVICE_MEDIA_PLAYBACK",
            "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" in permissions,
        )

        val serviceTypes = mutableMapOf<String, String>()
        val services = doc.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val attrs = services.item(i).attributes ?: continue
            val name = attrs.getNamedItem("android:name")?.nodeValue ?: continue
            val fgsType = attrs.getNamedItem("android:foregroundServiceType")?.nodeValue ?: ""
            serviceTypes[name] = fgsType
        }

        assertEquals(
            "ViewerService must use remoteMessaging|microphone|mediaPlayback",
            "remoteMessaging|microphone|mediaPlayback",
            serviceTypes[".ViewerService"],
        )
        assertFalse(
            "ViewerService must not declare dataSync",
            serviceTypes[".ViewerService"].orEmpty().contains("dataSync"),
        )
        assertEquals("LocalGridService must remain unchanged", "dataSync", serviceTypes[".LocalGridService"])
        assertEquals("McpBridgeService must remain unchanged", "dataSync", serviceTypes[".McpBridgeService"])
    }

    @Test
    fun `computeForegroundServiceType uses remoteMessaging on API 34+ and 0 on API 26-33`() {
        assertEquals(
            0,
            ViewerService.computeForegroundServiceType(
                sdkInt = Build.VERSION_CODES.O,
                voiceActive = false,
                hasMicPerm = true,
                mediaActive = false,
                foregroundEligible = true,
            ),
        )
        assertEquals(
            0,
            ViewerService.computeForegroundServiceType(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                voiceActive = false,
                hasMicPerm = true,
                mediaActive = false,
                foregroundEligible = true,
            ),
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            ViewerService.computeForegroundServiceType(
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                voiceActive = false,
                hasMicPerm = true,
                mediaActive = false,
                foregroundEligible = true,
            ),
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            ViewerService.computeForegroundServiceType(
                sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
                voiceActive = false,
                hasMicPerm = true,
                mediaActive = false,
                foregroundEligible = true,
            ),
        )
    }

    @Test
    fun `microphone type is promoted only when voice active, RECORD_AUDIO granted, and foreground-eligible`() {
        // Backgrounded -> microphone must NOT be included even with permission.
        val backgroundType = ViewerService.computeForegroundServiceType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            voiceActive = true,
            hasMicPerm = true,
            mediaActive = true,
            foregroundEligible = false,
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            backgroundType,
        )

        // Missing RECORD_AUDIO permission -> microphone must NOT be included even in foreground.
        val noPermType = ViewerService.computeForegroundServiceType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            voiceActive = true,
            hasMicPerm = false,
            mediaActive = false,
            foregroundEligible = true,
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, noPermType)

        // Foreground + voiceActive + RECORD_AUDIO granted -> microphone promoted.
        val foregroundMicType = ViewerService.computeForegroundServiceType(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            voiceActive = true,
            hasMicPerm = true,
            mediaActive = false,
            foregroundEligible = true,
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            foregroundMicType,
        )
    }

    @Test
    fun `onStartCommand returns START_NOT_STICKY and stops immediately on null or empty intent`() {
        val service = FakeViewerService()

        val nullResult = service.onStartCommand(null, 0, 7)
        assertEquals(Service.START_NOT_STICKY, nullResult)
        assertEquals(listOf(7), service.stopSelfStartIds)
        assertTrue("Null intent must not call startForeground", service.startedForegroundTypes.isEmpty())
        assertEquals("Null intent must not acquire Wi-Fi lock", 0, service.syncWifiLockCount)
        assertFalse(ViewerService.isRunning)

        val emptyIntentResult = service.onStartCommand(FakeIntent(), 0, 8)
        assertEquals(Service.START_NOT_STICKY, emptyIntentResult)
        assertEquals(listOf(7, 8), service.stopSelfStartIds)
        assertTrue("Inactive intent must not call startForeground", service.startedForegroundTypes.isEmpty())
        assertEquals("Inactive intent must not acquire Wi-Fi lock", 0, service.syncWifiLockCount)
        assertFalse(ViewerService.isRunning)
    }

    @Test
    fun `onStartCommand starts with remoteMessaging on API 35 and returns START_NOT_STICKY`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM)
        val intent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )

        val result = service.onStartCommand(intent, 0, 11)

        assertEquals(Service.START_NOT_STICKY, result)
        assertEquals(listOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING), service.startedForegroundTypes)
        assertEquals(1, service.syncWifiLockCount)
        assertTrue(service.stopSelfStartIds.isEmpty())
        assertTrue(ViewerService.isRunning)
        assertEquals(service, ViewerService.activeInstance)
    }

    @Test
    fun `onTimeout logs diagnostics and releases only non-essential types without stopping remoteMessaging`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        val startIntent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_VOICE_ACTIVE to true,
                ViewerService.EXTRA_MEDIA_ACTIVE to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 15)
        val expectedInitial = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        assertEquals(expectedInitial, service.currentFgsType)

        service.onTimeout(15, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        assertTrue("onTimeout must log diagnostics", service.loggedWarnings.any { it.contains("onTimeout") })
        assertTrue("onTimeout must not stop remoteMessaging session", service.stopSelfStartIds.isEmpty())
        assertFalse("Timed-out microphone flag should be cleared", service.lastVoiceActive)
        assertTrue("Non-timed-out media flag should remain active", service.lastMediaActive)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            service.currentFgsType,
        )
        assertTrue(ViewerService.isRunning)
    }

    @Test
    fun `microphone promotion SecurityException falls back to remoteMessaging without crashing`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        service.startForegroundThrower = { fgsType ->
            if ((fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0) {
                SecurityException("Starting FGS with type microphone requires eligible state")
            } else {
                null
            }
        }
        val intent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_VOICE_ACTIVE to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )

        val result = service.onStartCommand(intent, 0, 21)

        assertEquals(Service.START_NOT_STICKY, result)
        assertEquals(listOf(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING), service.startedForegroundTypes)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, service.currentFgsType)
        assertTrue(service.stopSelfStartIds.isEmpty())
        assertTrue(ViewerService.isRunning)
    }

    @Test
    fun `background voice or media update posts notification in place without calling startForeground`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        val startIntent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 30)
        assertEquals(1, service.startedForegroundTypes.size)

        val handled = ViewerService.syncMediaAndVoice(
            context = service,
            statusText = "Connected",
            voiceActive = true,
            mediaActive = true,
            nowPlaying = "Ambient Radio",
            foregroundEligible = false,
        )

        assertTrue(handled)
        assertEquals("Background sync must not call startForeground again", 1, service.startedForegroundTypes.size)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, service.currentFgsType)
        assertEquals(listOf("Connected • Voice active • Ambient Radio"), service.inPlaceNotifications)
    }

    @Test
    fun `background hang up demotes microphone FGS to base remoteMessaging immediately`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        val startIntent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_VOICE_ACTIVE to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 32)
        val initialType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        assertEquals(initialType, service.currentFgsType)

        val handled = ViewerService.syncMediaAndVoice(
            context = service,
            statusText = "Connected",
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
        )

        assertTrue(handled)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            service.currentFgsType,
        )
        assertEquals(0, service.currentFgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        assertEquals(
            listOf(initialType, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING),
            service.startedForegroundTypes,
        )
        assertTrue(service.inPlaceNotifications.isEmpty())
    }

    @Test
    fun `background recovery retains microphone FGS while voiceActive remains true and demotes on explicit hang up`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        val startIntent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_VOICE_ACTIVE to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 35)
        val initialType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        assertEquals(initialType, service.currentFgsType)

        // Background region crossing / ICE retry keeps voiceActive = true -> microphone FGS stays active.
        val keptHandled = ViewerService.syncMediaAndVoice(
            context = service,
            statusText = "Reconnecting…",
            voiceActive = true,
            voiceConnecting = true,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
        )
        assertTrue(keptHandled)
        assertEquals(initialType, service.currentFgsType)
        assertEquals(
            "Background recovery with voiceActive=true must not call startForeground or demote microphone",
            listOf(initialType),
            service.startedForegroundTypes,
        )
        assertEquals(1, service.inPlaceNotifications.size)

        // Explicit background hang-up sets voiceActive = false -> demotes microphone FGS immediately.
        val hangUpHandled = ViewerService.syncMediaAndVoice(
            context = service,
            statusText = "Connected",
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
        )
        assertTrue(hangUpHandled)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, service.currentFgsType)
        assertEquals(0, service.currentFgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        assertEquals(
            listOf(initialType, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING),
            service.startedForegroundTypes,
        )
    }

    @Test
    fun `background hang up retains mediaPlayback when parcel media is still playing`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        val startIntent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_VOICE_ACTIVE to true,
                ViewerService.EXTRA_MEDIA_ACTIVE to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 33)
        val initialType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        assertEquals(initialType, service.currentFgsType)

        val handled = ViewerService.syncMediaAndVoice(
            context = service,
            statusText = "Connected",
            voiceActive = false,
            mediaActive = true,
            nowPlaying = "SomaFM Groove Salad",
            foregroundEligible = false,
        )

        val expectedDemoted = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        assertTrue(handled)
        assertEquals(expectedDemoted, service.currentFgsType)
        assertEquals(0, service.currentFgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        assertEquals(listOf(initialType, expectedDemoted), service.startedForegroundTypes)
    }

    @Test
    fun `stopping parcel media in background demotes mediaPlayback FGS immediately`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        val startIntent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_MEDIA_ACTIVE to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 34)
        val initialType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        assertEquals(initialType, service.currentFgsType)

        val handled = ViewerService.syncMediaAndVoice(
            context = service,
            statusText = "Connected",
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
        )

        assertTrue(handled)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, service.currentFgsType)
        assertEquals(0, service.currentFgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        assertEquals(
            listOf(initialType, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING),
            service.startedForegroundTypes,
        )
    }

    @Test
    fun `background mute update while voice call remains active keeps microphone FGS and posts in place`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        val startIntent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_VOICE_ACTIVE to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 35)
        val initialType = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        assertEquals(initialType, service.currentFgsType)

        val handled = ViewerService.syncMediaAndVoice(
            context = service,
            statusText = "Connected",
            voiceActive = true,
            voiceMuted = true,
            mediaActive = false,
            nowPlaying = null,
            foregroundEligible = false,
        )

        assertTrue(handled)
        assertEquals(initialType, service.currentFgsType)
        assertEquals(listOf(initialType), service.startedForegroundTypes)
        assertEquals(listOf("Connected • Voice active"), service.inPlaceNotifications)
    }

    @Test
    fun `foreground return re-syncs ViewerService and promotes deferred voice and media types`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM, fakeHasMicPerm = true)
        val startIntent = FakeIntent(
            booleans = mapOf(
                ViewerService.EXTRA_ACTIVE_SESSION to true,
                ViewerService.EXTRA_FOREGROUND_ELIGIBLE to true,
            ),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 36)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, service.currentFgsType)

        // Voice and media became active while backgrounded -> blocked from promoting FGS.
        ViewerService.syncMediaAndVoice(
            context = service,
            statusText = "Connected",
            voiceActive = true,
            mediaActive = true,
            nowPlaying = "Ambient Radio",
            foregroundEligible = false,
        )
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING, service.currentFgsType)

        // Returning to foreground when DISCONNECTED or LOGGING_OUT must not sync.
        assertFalse(
            reconcileForegroundServiceOnForegroundReturn(app.linkpoint.core.model.ConnectionState.DISCONNECTED) {
                error("Disconnected session must not sync")
            },
        )
        assertFalse(
            reconcileForegroundServiceOnForegroundReturn(app.linkpoint.core.model.ConnectionState.LOGGING_OUT) {
                error("Logging out session must not sync")
            },
        )

        // Returning to foreground when CONNECTED promotes both MICROPHONE and MEDIA_PLAYBACK.
        val synced = reconcileForegroundServiceOnForegroundReturn(app.linkpoint.core.model.ConnectionState.CONNECTED) { statusText ->
            ViewerService.syncMediaAndVoice(
                context = service,
                statusText = statusText,
                voiceActive = true,
                mediaActive = true,
                nowPlaying = "Ambient Radio",
                foregroundEligible = true,
            )
        }
        assertTrue(synced)
        val expectedPromoted = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        assertEquals(expectedPromoted, service.currentFgsType)

        // Returning to foreground when RECONNECTING passes "Reconnecting…" status.
        val reconnectStatuses = mutableListOf<String>()
        assertTrue(
            reconcileForegroundServiceOnForegroundReturn(app.linkpoint.core.model.ConnectionState.RECONNECTING) { statusText ->
                reconnectStatuses += statusText
            },
        )
        assertEquals(listOf("Reconnecting…"), reconnectStatuses)
    }

    @Test
    fun `in-place updateNotification updates ongoing notification to Reconnecting without startForeground`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM)
        val startIntent = FakeIntent(
            booleans = mapOf(ViewerService.EXTRA_ACTIVE_SESSION to true),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 31)
        assertEquals(1, service.startedForegroundTypes.size)

        val updated = ViewerService.updateNotification(
            context = service,
            statusText = "Reconnecting…",
        )

        assertTrue(updated)
        assertEquals(1, service.startedForegroundTypes.size)
        assertEquals(listOf("Reconnecting…"), service.inPlaceNotifications)
    }

    @Test
    fun `in-place updateNotification explicitly clears stale statusText, nowPlaying, and voiceCallLabel`() {
        val service = FakeViewerService(fakeSdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM)
        val startIntent = FakeIntent(
            booleans = mapOf(ViewerService.EXTRA_ACTIVE_SESSION to true),
            strings = mapOf(ViewerService.EXTRA_STATUS to "Connected"),
        )
        service.onStartCommand(startIntent, 0, 32)

        assertTrue(
            ViewerService.updateNotification(
                context = service,
                statusText = "Reconnecting…",
                mediaActive = true,
                nowPlaying = "SomaFM Groove Salad",
                voiceActive = true,
                voiceCallLabel = "Parcel Voice",
            ),
        )
        assertEquals("Reconnecting…", service.lastStatusText)
        assertEquals("SomaFM Groove Salad", service.lastNowPlaying)
        assertEquals("Parcel Voice", service.lastVoiceCallLabel)

        // Omitting optional parameters preserves cached values.
        assertTrue(
            ViewerService.updateNotification(
                context = service,
                masterMuted = true,
            ),
        )
        assertEquals("Reconnecting…", service.lastStatusText)
        assertEquals("SomaFM Groove Salad", service.lastNowPlaying)
        assertEquals("Parcel Voice", service.lastVoiceCallLabel)

        // Explicitly clearing resets statusText to DEFAULT_STATUS and clears nowPlaying and voiceCallLabel.
        assertTrue(
            ViewerService.updateNotification(
                context = service,
                clearStatusText = true,
                mediaActive = false,
                clearNowPlaying = true,
                voiceActive = false,
                clearVoiceCallLabel = true,
            ),
        )
        assertEquals(ViewerService.DEFAULT_STATUS, service.lastStatusText)
        assertEquals(null, service.lastNowPlaying)
        assertEquals(null, service.lastVoiceCallLabel)
        assertEquals("Connected", service.inPlaceNotifications.last())
    }

    @Test
    fun `ViewerService and ViewerHost sources uphold START_NOT_STICKY, reconnect continuity, and guarded starts`() {
        val serviceSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ViewerService.kt").readText()
        val hostSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt").readText()

        assertFalse("ViewerService must never return START_STICKY", serviceSrc.contains("return START_STICKY"))
        assertFalse("ViewerService must not reference FOREGROUND_SERVICE_TYPE_DATA_SYNC", serviceSrc.contains("FOREGROUND_SERVICE_TYPE_DATA_SYNC"))
        assertTrue("ViewerService must use FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING", serviceSrc.contains("FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING"))
        assertTrue("ViewerService must return START_NOT_STICKY", serviceSrc.contains("return START_NOT_STICKY"))

        // ViewerHost keeps ViewerService alive when willAutoReconnect is true and updates in place.
        assertTrue(hostSrc.contains("val willAutoReconnect ="))
        assertTrue(hostSrc.contains("if (!willAutoReconnect)"))
        assertTrue(hostSrc.contains("ViewerService.updateNotification("))
        assertTrue(hostSrc.contains("ViewerService.syncMediaAndVoice("))
        assertTrue(hostSrc.contains("private fun startOrUpdateViewerService("))
        // Ensure scheduleAutoReconnect does not call ContextCompat.startForegroundService directly.
        val reconnectFn = hostSrc.substringAfter("private fun scheduleAutoReconnect()").substringBefore("private fun startGroupNoticeChatLogging()")
        assertFalse(
            "scheduleAutoReconnect must not call startForegroundService directly",
            reconnectFn.contains("ContextCompat.startForegroundService"),
        )
        assertTrue(
            "scheduleAutoReconnect must stop ViewerService after exhausting attempts",
            reconnectFn.contains("stopViewerService()"),
        )
    }

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }
}
