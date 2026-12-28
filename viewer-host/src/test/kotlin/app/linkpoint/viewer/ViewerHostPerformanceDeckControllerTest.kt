package app.linkpoint.viewer

import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.data.BuiltInHostCuePreset
import app.linkpoint.viewer.data.PerformanceDeckConfig
import app.linkpoint.viewer.data.PerformanceDeckStore
import app.linkpoint.viewer.data.StreamBookmark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale
import java.util.UUID

class ViewerHostPerformanceDeckControllerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var store: PerformanceDeckStore
    private val sentChats = mutableListOf<Pair<Int, String>>()
    private val pushedParcelUrls = mutableListOf<String>()
    private val playedLocalBookmarks = mutableListOf<StreamBookmark>()
    private val notificationStates = mutableListOf<LiveSetNotificationState?>()

    private var nowMs: Long = 100_000L
    private var allowChannelZeroChat: Boolean = true
    private var canManageParcelFlag: Boolean = true
    private var hideLocationFlag: Boolean = false
    private var parcelName: String? = "Neon Pulse Club"
    private var regionName: String? = "Synthwave Bay"

    private lateinit var controller: ViewerHostPerformanceDeckController

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        store = PerformanceDeckStore(tempFolder.newFolder("perf_deck_ctrl"))
        controller = ViewerHostPerformanceDeckController(
            store = store,
            scope = scope,
            sendChatAction = { text, channel ->
                sentChats.add(channel to text)
                true
            },
            canSendChat = { channel -> channel != 0 || allowChannelZeroChat },
            canManageParcel = { canManageParcelFlag },
            pushParcelMusicUrlAction = { url ->
                pushedParcelUrls.add(url)
                true
            },
            playBookmarkLocallyAction = { bookmark ->
                playedLocalBookmarks.add(bookmark)
            },
            parcelNameProvider = { parcelName },
            regionNameProvider = { regionName },
            hideLocationProvider = { hideLocationFlag },
            onLiveSetNotificationChanged = { state ->
                notificationStates.add(state)
            },
            ioDispatcher = Dispatchers.Unconfined,
            clockMs = { nowMs },
        )
        controller.bindAccount("agni_dj_kael")
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun autoAnnounceDeduplicatesConsecutiveTitlesAndEnforcesCooldown() {
        controller.setAutoAnnounceEnabled(true)
        controller.setCooldownSeconds(30)
        controller.startSet()

        // First track announces immediately
        controller.onParcelAudioStateChanged(
            ParcelAudioState(
                musicMeta = StreamMeta(nowPlaying = "Midnight Synthwave — DJ Kael", station = "Synthwave FM"),
            ),
        )
        assertEquals(1, sentChats.size)
        assertEquals(0 to "Now Playing: Midnight Synthwave — DJ Kael — Synthwave FM", sentChats.last())

        // Identical track after cooldown does NOT re-announce
        nowMs += 40_000L
        controller.onParcelAudioStateChanged(
            ParcelAudioState(
                musicMeta = StreamMeta(nowPlaying = "Midnight Synthwave — DJ Kael", station = "Synthwave FM"),
            ),
        )
        assertEquals(1, sentChats.size)

        // New track within cooldown window (10s < 30s) is suppressed
        nowMs = 110_000L
        controller.onParcelAudioStateChanged(
            ParcelAudioState(
                musicMeta = StreamMeta(nowPlaying = "Neon Skyline", station = "Synthwave FM"),
            ),
        )
        assertEquals(1, sentChats.size)

        // New track after cooldown window announces
        nowMs = 135_000L
        controller.onParcelAudioStateChanged(
            ParcelAudioState(
                musicMeta = StreamMeta(nowPlaying = "Neon Skyline", station = "Synthwave FM"),
            ),
        )
        assertEquals(2, sentChats.size)
        assertEquals(0 to "Now Playing: Neon Skyline — Synthwave FM", sentChats.last())
    }

    @Test
    fun rlvaBlocksChannelZeroChatButAllowsCustomChannel() {
        allowChannelZeroChat = false
        controller.startSet()
        controller.onParcelAudioStateChanged(
            ParcelAudioState(
                musicMeta = StreamMeta(nowPlaying = "Laser Grid", station = "Club FM"),
            ),
        )

        assertFalse(controller.announceCurrentTrackNow())
        assertTrue(sentChats.isEmpty())
        assertEquals(PerformanceDeckFeedback.RlvaPublicChatBlocked, controller.state.value.lastFeedback)

        // Switching to a custom channel bypasses channel-0 public chat restriction
        controller.setAnnounceChannel(9)
        assertTrue(controller.announceCurrentTrackNow())
        assertEquals(1, sentChats.size)
        assertEquals(9, sentChats.first().first)
    }

    @Test
    fun privacyShieldRedactsParcelAndRegionPlaceholdersInTemplates() {
        hideLocationFlag = true
        controller.setTrackTemplate("Live at {parcel} ({region}): {track}")
        controller.onParcelAudioStateChanged(
            ParcelAudioState(
                musicMeta = StreamMeta(nowPlaying = "Horizon Pulse", station = "Synthwave FM"),
            ),
        )

        assertTrue(controller.announceCurrentTrackNow())
        val message = sentChats.single().second
        assertFalse(message.contains("Neon Pulse Club"))
        assertFalse(message.contains("Synthwave Bay"))
        assertTrue(message.contains("Horizon Pulse"))
    }

    @Test
    fun incomingResidentTipsAggregateDuringActiveSetAndSupportThankYouShoutout() {
        // Pre-existing notice before set starts must not be tallied
        val oldNotice = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Old Tipper",
            isResident = true,
            amount = 100,
            timestampMs = 50_000L,
        )
        controller.onSessionPaymentNoticesChanged("agni_dj_kael", listOf(oldNotice))
        assertEquals(0, controller.state.value.totalTipsLinden)

        controller.startSet()

        val validTip = PaymentNotice(
            id = 2L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Aria Vance",
            isResident = true,
            amount = 500,
            timestampMs = 105_000L,
        )
        val outgoingObjectPayment = PaymentNotice(
            id = 3L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Stage Vendor",
            isResident = false,
            amount = 200,
            timestampMs = 106_000L,
        )
        val incomingObjectPayment = PaymentNotice(
            id = 4L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Refund Bot",
            isResident = false,
            amount = 50,
            timestampMs = 107_000L,
        )
        controller.onSessionPaymentNoticesChanged(
            "agni_dj_kael",
            listOf(oldNotice, validTip, outgoingObjectPayment, incomingObjectPayment),
        )

        val st = controller.state.value
        assertEquals(500, st.totalTipsLinden)
        assertEquals(1, st.tipCount)
        assertEquals(1, st.supporters.size)
        assertEquals("Aria Vance", st.supporters.single().supporterName)
        assertFalse(st.supporters.single().thanked)

        // One-tap thank sends shoutout and marks entry thanked
        assertTrue(controller.thankSupporter(2L))
        assertTrue(controller.state.value.supporters.single().thanked)
        assertTrue(sentChats.single().second.contains("Aria Vance"))
        assertTrue(sentChats.single().second.contains("500"))

        // Explicit reset clears tip totals
        controller.resetTipJar()
        assertEquals(0, controller.state.value.totalTipsLinden)
        assertEquals(0, controller.state.value.tipCount)
        assertTrue(controller.state.value.supporters.isEmpty())
    }

    @Test
    fun accountSwitchResetsLiveSetTipTotalsAndLoadsTargetAccountConfig() {
        controller.setAnnounceChannel(4)
        controller.startSet()
        controller.onSessionPaymentNoticesChanged(
            "agni_dj_kael",
            listOf(
                PaymentNotice(
                    id = 10L,
                    direction = PaymentDirection.INCOMING,
                    status = PaymentStatus.RECEIVED,
                    targetId = UUID.randomUUID(),
                    targetName = "Marcus Reed",
                    isResident = true,
                    amount = 250,
                    timestampMs = 101_000L,
                ),
            ),
        )
        assertEquals(250, controller.state.value.totalTipsLinden)

        controller.bindAccount("agni_host_maya")
        assertFalse(controller.state.value.isSetActive)
        assertEquals(0, controller.state.value.totalTipsLinden)
        assertEquals(0, controller.state.value.tipCount)
        assertEquals(PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL, controller.state.value.config.announceChannel)

        // Switching back stays lazy on bindAccount and restores Kael's persisted channel 4 on ensureHydrated()
        controller.bindAccount("agni_dj_kael")
        assertEquals(PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL, controller.state.value.config.announceChannel)
        controller.ensureHydrated()
        assertEquals(4, controller.state.value.config.announceChannel)
        assertEquals(0, controller.state.value.totalTipsLinden)
    }

    @Test
    fun parcelStreamPushValidatesUrlAndAuthorization() {
        val validBookmark = StreamBookmark(
            id = "bm1",
            label = "DJ Kael Live",
            url = "https://stream.example.com:8000/live",
            createdAtMs = 1L,
        )
        val blockedLoopbackBookmark = StreamBookmark(
            id = "bm2",
            label = "Localhost",
            url = "http://127.0.0.1:8000/stream",
            createdAtMs = 2L,
        )

        // Invalid / loopback URL is rejected
        assertFalse(controller.pushBookmarkToParcel(blockedLoopbackBookmark))
        assertEquals(PerformanceDeckFeedback.InvalidStreamUrl, controller.state.value.lastFeedback)
        assertTrue(pushedParcelUrls.isEmpty())

        // Unauthorized resident sees ParcelNotAuthorized
        canManageParcelFlag = false
        assertFalse(controller.pushBookmarkToParcel(validBookmark))
        assertEquals(PerformanceDeckFeedback.ParcelNotAuthorized, controller.state.value.lastFeedback)
        assertTrue(pushedParcelUrls.isEmpty())

        // Authorized host pushes valid URL
        canManageParcelFlag = true
        assertTrue(controller.pushBookmarkToParcel(validBookmark))
        assertEquals(listOf("https://stream.example.com:8000/live"), pushedParcelUrls)
        assertEquals(PerformanceDeckFeedback.ParcelStreamPushed("DJ Kael Live"), controller.state.value.lastFeedback)
    }

    @Test
    fun foregroundNotificationStateReflectsActiveSetWithoutLeakingLocation() {
        assertNull(controller.currentNotificationState())
        controller.startSet()
        val activeState = controller.currentNotificationState()
        assertNotNull(activeState)
        assertEquals(
            LiveSetNotificationState(
                active = true,
                totalTipsLinden = 0,
                tipCount = 0,
                trackTitle = null,
            ),
            activeState,
        )

        controller.onParcelAudioStateChanged(
            ParcelAudioState(
                musicMeta = StreamMeta(nowPlaying = "Starlight Groove", station = "Club FM"),
            ),
        )
        assertEquals(
            LiveSetNotificationState(
                active = true,
                totalTipsLinden = 0,
                tipCount = 0,
                trackTitle = "Starlight Groove",
            ),
            controller.currentNotificationState(),
        )

        controller.endSet()
        assertNull(controller.currentNotificationState())
        assertTrue(notificationStates.isNotEmpty())
    }

    @Test
    fun blankSupporterNameStaysEmptyAndUsesLocalizedFallbackAndLocaleGroupingInThankYou() {
        var activeLocale = Locale.GERMANY
        var residentFallback = "Bewohner"
        var defaultThankTemplate = "Danke {supporter} für L$ {amount}!"
        var defaultTrackTemplate = "Aktueller Titel: {track} — {station}"
        val resolver = object : PerformanceDeckStringResolver {
            override fun residentFallback(): String = residentFallback
            override fun defaultTrackTemplate(): String = defaultTrackTemplate
            override fun defaultThankYouTemplate(): String = defaultThankTemplate
            override fun defaultCueLabel(preset: BuiltInHostCuePreset): String = "Willkommen im Club!"
            override fun defaultCueMessage(preset: BuiltInHostCuePreset): String = "Willkommen auf der Tanzfläche!"
            override fun activeLocale(): Locale = activeLocale
        }
        val localizedController = ViewerHostPerformanceDeckController(
            store = store,
            scope = scope,
            sendChatAction = { text, channel ->
                sentChats.add(channel to text)
                true
            },
            canSendChat = { true },
            canManageParcel = { true },
            pushParcelMusicUrlAction = { true },
            playBookmarkLocallyAction = {},
            parcelNameProvider = { parcelName },
            regionNameProvider = { regionName },
            hideLocationProvider = { false },
            stringResolver = resolver,
            ioDispatcher = Dispatchers.Unconfined,
            clockMs = { nowMs },
        )
        localizedController.bindAccount("agni_dj_localized")
        localizedController.startSet()

        val blankNameTip = PaymentNotice(
            id = 42L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "   ",
            isResident = true,
            amount = 1_250,
            timestampMs = 105_000L,
        )
        localizedController.onSessionPaymentNoticesChanged("agni_dj_localized", listOf(blankNameTip))

        // Blank supporter name stays empty on LiveSetSupporterEntry so UI resolves it per active locale.
        val entry = localizedController.state.value.supporters.single()
        assertEquals("", entry.supporterName)

        // Thank-you message resolves localized resident fallback, template, and German grouping separator.
        assertTrue(localizedController.thankSupporter(42L))
        assertEquals(0 to "Danke Bewohner für L$ 1.250!", sentChats.last())

        // Triggering an unedited built-in cue resolves its localized message and preserves preset metadata.
        assertTrue(localizedController.triggerCueMacro(BuiltInHostCuePreset.WELCOME.cueId))
        assertEquals(0 to "Willkommen auf der Tanzfläche!", sentChats.last())
        assertEquals(
            PerformanceDeckFeedback.CueSent(
                label = "Willkommen im Club!",
                preset = BuiltInHostCuePreset.WELCOME,
            ),
            localizedController.state.value.lastFeedback,
        )

        // Live language switch updates subsequent announcements immediately.
        activeLocale = Locale.FRANCE
        residentFallback = "Résident"
        defaultThankTemplate = "Merci {supporter} pour L$ {amount} !"
        defaultTrackTemplate = "Lecture en cours : {track} — {station}"
        localizedController.onParcelAudioStateChanged(
            ParcelAudioState(
                musicMeta = StreamMeta(nowPlaying = "Velvet Echo", station = "Paris FM"),
            ),
        )
        assertTrue(localizedController.announceCurrentTrackNow())
        assertEquals(0 to "Lecture en cours : Velvet Echo — Paris FM", sentChats.last())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun queuedUpdateConfigCannotRecreateFilesAfterClearAccountAndImmediateRebindLoadsDefaults() {
        val testDispatcher = StandardTestDispatcher()
        val testScope = TestScope(testDispatcher)
        val testStore = PerformanceDeckStore(tempFolder.newFolder("perf_deck_clear_account_race"))
        val testController = createController(testStore, testScope, testDispatcher)
        val accountKey = "agni_dj_kael"

        try {
            // Persist an initial config and let it flush to disk.
            testController.bindAccount(accountKey)
            testController.setAnnounceChannel(5)
            testScope.advanceUntilIdle()
            assertTrue(testStore.configFile(accountKey).isFile)
            assertEquals(5, testStore.load(accountKey).announceChannel)

            // Queue a new updateConfig write that has NOT yet run on testDispatcher.
            testController.setAnnounceChannel(12)
            assertEquals(12, testController.state.value.config.announceChannel)

            // clearAccount must cancel the queued write and delete disk files synchronously.
            testController.clearAccount(accountKey)
            assertFalse(testStore.accountDirectory(accountKey).exists())
            assertEquals(PerformanceDeckConfig(), testStore.load(accountKey))

            // Immediate re-bind before draining the dispatcher must see defaults.
            testController.bindAccount(accountKey)
            assertEquals(
                PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL,
                testController.state.value.config.announceChannel,
            )

            // Draining the dispatcher must not resurrect the deleted file.
            testScope.advanceUntilIdle()
            assertFalse(testStore.accountDirectory(accountKey).exists())
            assertEquals(PerformanceDeckConfig(), testStore.load(accountKey))
        } finally {
            testScope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun queuedUpdateConfigCannotRecreateFilesAfterClearGridForCanonicalAndLegacyKeys() {
        val testDispatcher = StandardTestDispatcher()
        val testScope = TestScope(testDispatcher)
        val testStore = PerformanceDeckStore(tempFolder.newFolder("perf_deck_clear_grid_race"))
        val testController = createController(testStore, testScope, testDispatcher)
        val canonicalHash = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        val canonicalAccount = "agni_$canonicalHash"
        val legacyAccount = "agni_dj_kael"

        try {
            // Flush initial configs for both canonical and legacy Agni accounts.
            testController.bindAccount(canonicalAccount)
            testController.setAnnounceChannel(7)
            testScope.advanceUntilIdle()
            assertTrue(testStore.configFile(canonicalAccount).isFile)

            testController.bindAccount(legacyAccount)
            testController.setAnnounceChannel(9)
            testScope.advanceUntilIdle()
            assertTrue(testStore.configFile(legacyAccount).isFile)

            // Queue pending writes for both accounts without advancing the dispatcher.
            testController.bindAccount(canonicalAccount)
            testController.setAnnounceChannel(15)
            testController.bindAccount(legacyAccount)
            testController.setAnnounceChannel(18)

            // clearGrid must delete disk directories synchronously and cancel both pending writes.
            testController.clearGrid("agni")
            assertFalse(testStore.accountDirectory(canonicalAccount).exists())
            assertFalse(testStore.accountDirectory(legacyAccount).exists())

            // Immediate re-binds must observe defaults.
            testController.bindAccount(canonicalAccount)
            assertEquals(
                PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL,
                testController.state.value.config.announceChannel,
            )
            testController.bindAccount(legacyAccount)
            assertEquals(
                PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL,
                testController.state.value.config.announceChannel,
            )

            // Advancing the dispatcher must not recreate either account directory.
            testScope.advanceUntilIdle()
            assertFalse(testStore.accountDirectory(canonicalAccount).exists())
            assertFalse(testStore.accountDirectory(legacyAccount).exists())
        } finally {
            testScope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rapidConsecutiveUpdateConfigCallsPersistOnlyLatestConfig() {
        val testDispatcher = StandardTestDispatcher()
        val testScope = TestScope(testDispatcher)
        val testStore = PerformanceDeckStore(tempFolder.newFolder("perf_deck_rapid_updates"))
        val testController = createController(testStore, testScope, testDispatcher)
        val accountKey = "agni_dj_kael"

        try {
            testController.bindAccount(accountKey)
            testController.setAnnounceChannel(3)
            testController.setCooldownSeconds(45)
            testController.setAnnounceChannel(11)
            testController.setCooldownSeconds(90)

            testScope.advanceUntilIdle()
            val persisted = testStore.load(accountKey)
            assertEquals(11, persisted.announceChannel)
            assertEquals(90, persisted.cooldownSeconds)
        } finally {
            testScope.cancel()
        }
    }

    @Test
    fun accountSwitchClearsPreviouslyObservedTrackAndBookmarkBeforeManualAnnounce() {
        controller.onParcelAudioStateChanged(
            ParcelAudioState(
                activeMusicUrl = "https://stream.example.com/old-account",
                musicMeta = StreamMeta(nowPlaying = "Old account track", station = "Old account station"),
            ),
        )
        controller.selectBookmark("old-account-bookmark")
        assertEquals("Old account track", controller.state.value.currentTrackTitle)
        assertEquals("old-account-bookmark", controller.state.value.selectedBookmarkId)

        controller.bindAccount("agni_other_account")
        assertNull(controller.state.value.currentTrackTitle)
        assertNull(controller.state.value.currentStation)
        assertNull(controller.state.value.activeStreamUrl)
        assertNull(controller.state.value.selectedBookmarkId)
        assertFalse(controller.announceCurrentTrackNow())
        assertTrue(sentChats.isEmpty())

        controller.reset()
        controller.onParcelAudioStateChanged(
            ParcelAudioState(musicMeta = StreamMeta(nowPlaying = "Delayed metadata after logout")),
        )
        assertNull(controller.state.value.currentTrackTitle)
        assertFalse(controller.announceCurrentTrackNow())
        assertTrue(sentChats.isEmpty())
    }

    private fun createController(
        targetStore: PerformanceDeckStore,
        targetScope: CoroutineScope,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): ViewerHostPerformanceDeckController = ViewerHostPerformanceDeckController(
        store = targetStore,
        scope = targetScope,
        sendChatAction = { text, channel ->
            sentChats.add(channel to text)
            true
        },
        canSendChat = { channel -> channel != 0 || allowChannelZeroChat },
        canManageParcel = { canManageParcelFlag },
        pushParcelMusicUrlAction = { url ->
            pushedParcelUrls.add(url)
            true
        },
        playBookmarkLocallyAction = { bookmark ->
            playedLocalBookmarks.add(bookmark)
        },
        parcelNameProvider = { parcelName },
        regionNameProvider = { regionName },
        hideLocationProvider = { hideLocationFlag },
        onLiveSetNotificationChanged = { state ->
            notificationStates.add(state)
        },
        ioDispatcher = dispatcher,
        clockMs = { nowMs },
    )
}
