package app.linkpoint.viewer

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class PerAccountNotificationChannelsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun createPoster(context: Context): AndroidBackgroundNotificationPoster = AndroidBackgroundNotificationPoster(
        context = context,
        channelConfigProvider = { BackgroundNotificationChannelConfig() },
    )

    @Test
    fun syncAccountNotificationGroupsCreatesOneGroupPerCanonicalScopeAndScopedChannels() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        val poster = createPoster(context)
        val nm = context.getSystemService(NotificationManager::class.java)

        val scopeMain = prefs.canonicalAccountScope("agni", "Maya Linden")
        val scopeStore = prefs.canonicalAccountScope("agni", "Storebot Resident")
        val scopeShared = prefs.canonicalAccountScope("agni", "Shared Alt")

        poster.syncAccountNotificationGroups(
            listOf(
                AccountNotificationGroupSpec(
                    accountScope = scopeMain,
                    displayName = "Maya Linden (Main)",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
                AccountNotificationGroupSpec(
                    accountScope = scopeStore,
                    displayName = "Storebot Resident (Store)",
                    toneUri = "content://settings/system/notification_sound",
                    useDistinctGroup = true,
                ),
                AccountNotificationGroupSpec(
                    accountScope = scopeShared,
                    displayName = "Shared Alt",
                    toneUri = null,
                    useDistinctGroup = false,
                ),
            ),
        )

        val groupIds = nm.notificationChannelGroups.map { it.id }.toSet()
        val mainGroupId = BackgroundNotificationChannel.accountGroupId(scopeMain)
        val storeGroupId = BackgroundNotificationChannel.accountGroupId(scopeStore)
        val sharedGroupId = BackgroundNotificationChannel.accountGroupId(scopeShared)

        assertTrue(mainGroupId in groupIds)
        assertTrue(storeGroupId in groupIds)
        assertFalse(sharedGroupId in groupIds)

        val mainGroup = nm.notificationChannelGroups.first { it.id == mainGroupId }
        assertEquals("Maya Linden (Main)", mainGroup.name.toString())

        BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS.forEach { channel ->
            val mainChannelId = channel.accountScopedChannelId(
                accountScope = scopeMain,
                revision = prefs.accountNotificationChannelRevision(scopeMain, channel.channelId),
            )
            val createdMain = nm.getNotificationChannel(mainChannelId)
            assertNotNull("Expected scoped channel $mainChannelId", createdMain)
            assertEquals(mainGroupId, createdMain?.group)

            val storeChannelId = channel.accountScopedChannelId(
                accountScope = scopeStore,
                revision = prefs.accountNotificationChannelRevision(scopeStore, channel.channelId),
            )
            val createdStore = nm.getNotificationChannel(storeChannelId)
            assertNotNull("Expected scoped channel $storeChannelId", createdStore)
            assertEquals(storeGroupId, createdStore?.group)
        }
    }

    @Test
    fun postingConversationRoutesPrimaryAndCompanionAlertsToAccountScopedChannel() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val context: Context = app
        val prefs = Prefs(context)
        val poster = createPoster(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        poster.ensureChannelsRegistered()

        val scopeMain = prefs.canonicalAccountScope("agni", "Maya Linden")
        val scopeStore = prefs.canonicalAccountScope("agni", "Storebot Resident")

        poster.syncAccountNotificationGroups(
            listOf(
                AccountNotificationGroupSpec(
                    accountScope = scopeMain,
                    displayName = "Maya Linden (Main)",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
                AccountNotificationGroupSpec(
                    accountScope = scopeStore,
                    displayName = "Storebot Resident (Store)",
                    toneUri = null,
                    useDistinctGroup = false,
                ),
            ),
        )

        poster.postConversation(
            snapshot = UnreadConversationSnapshot(
                conversationKey = "im:primary-peer",
                notificationId = 9001,
                baseChannel = BackgroundNotificationChannel.PRIVATE_IM,
                title = "Alex",
                deepLink = NotificationDeepLink(destination = NotificationDestination.PRIVATE_IM),
                totalUnreadCount = 1,
                inboxLines = listOf("Meet at sandbox?"),
                latestLine = "Meet at sandbox?",
                latestTimestampMs = 1000L,
                messages = listOf(UnreadLine(text = "Meet at sandbox?", timestampMs = 1000L, senderName = "Alex")),
                accountScope = scopeMain,
            ),
            onlyAlertOnce = false,
            silent = false,
        )

        poster.postConversation(
            snapshot = UnreadConversationSnapshot(
                conversationKey = "companion:store:payment",
                notificationId = 9002,
                baseChannel = BackgroundNotificationChannel.LINDEN_SALES,
                title = "Storebot: L\$500 received",
                deepLink = NotificationDeepLink(destination = NotificationDestination.ALT_MONITOR),
                totalUnreadCount = 1,
                inboxLines = listOf("Buyer paid L\$500"),
                latestLine = "Buyer paid L\$500",
                latestTimestampMs = 2000L,
                accountScope = scopeStore,
            ),
            onlyAlertOnce = false,
            silent = false,
        )

        val posted = Shadows.shadowOf(nm).allNotifications
        val expectedMainChannelId = BackgroundNotificationChannel.PRIVATE_IM.accountScopedChannelId(
            accountScope = scopeMain,
            revision = prefs.accountNotificationChannelRevision(
                scopeMain,
                BackgroundNotificationChannel.PRIVATE_IM.channelId,
            ),
        )
        val mainNotification = posted.firstOrNull { it.channelId == expectedMainChannelId }
        assertNotNull("Expected notification routed to $expectedMainChannelId", mainNotification)

        val expectedSharedChannelId = BackgroundNotificationChannel.LINDEN_SALES.versionedChannelId(1)
        val sharedNotification = posted.firstOrNull { it.channelId == expectedSharedChannelId }
        assertNotNull("Expected non-distinct account to route to shared channel $expectedSharedChannelId", sharedNotification)
    }

    @Test
    fun rotateAccountBackgroundChannelMigratesRevisionAndPreservesDndOverride() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        val poster = createPoster(context)
        val nm = context.getSystemService(NotificationManager::class.java)

        val scopeMain = prefs.canonicalAccountScope("agni", "Maya Linden")
        poster.syncAccountNotificationGroups(
            listOf(
                AccountNotificationGroupSpec(
                    accountScope = scopeMain,
                    displayName = "Maya Linden (Main)",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
            ),
        )

        val channel = BackgroundNotificationChannel.PRIVATE_IM
        val initialRev = prefs.accountNotificationChannelRevision(scopeMain, channel.channelId)
        val oldChannelId = channel.accountScopedChannelId(scopeMain, initialRev)
        val oldChannel = nm.getNotificationChannel(oldChannelId)
        assertNotNull(oldChannel)
        oldChannel!!.setBypassDnd(true)
        nm.createNotificationChannel(oldChannel)

        val result = NotificationChannelRotationCoordinator.rotateAccountBackgroundChannel(
            context = context,
            prefs = prefs,
            accountScope = scopeMain,
            channel = channel,
            previousRevision = initialRev,
            toneUri = "content://settings/system/notification_sound",
            rotateChannel = { scope, ch, prevRev, nextRev, tone ->
                poster.rotateAccountChannel(
                    accountScope = scope,
                    channel = ch,
                    previousRevision = prevRev,
                    newRevision = nextRev,
                    toneUri = tone,
                    displayName = "Maya Linden (Main)",
                )
            },
        )
        assertEquals(initialRev + 1, result.newRevision)
        assertTrue(channel.accountScopedLogicalKey(scopeMain) in result.dndOverrideLostChannelIds)

        val rotatedId = channel.accountScopedChannelId(scopeMain, result.newRevision)
        assertNotEquals(oldChannelId, rotatedId)

        val rotatedChannel = nm.getNotificationChannel(rotatedId)
        assertNotNull(rotatedChannel)
        assertEquals(BackgroundNotificationChannel.accountGroupId(scopeMain), rotatedChannel?.group)
        assertEquals(
            initialRev + 1,
            prefs.accountNotificationChannelRevision(scopeMain, channel.channelId),
        )
    }

    @Test
    fun retireAccountChannelsRemovesOnlyTargetAccountGroupAndPreservesOtherAccounts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = Prefs(context)
        val poster = createPoster(context)
        val nm = context.getSystemService(NotificationManager::class.java)

        val scopeA = prefs.canonicalAccountScope("agni", "Maya Linden")
        val scopeB = prefs.canonicalAccountScope("agni", "Storebot Resident")

        poster.syncAccountNotificationGroups(
            listOf(
                AccountNotificationGroupSpec(
                    accountScope = scopeA,
                    displayName = "Maya Linden (Main)",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
                AccountNotificationGroupSpec(
                    accountScope = scopeB,
                    displayName = "Storebot Resident (Store)",
                    toneUri = null,
                    useDistinctGroup = true,
                ),
            ),
        )

        poster.retireAccountChannels(scopeA)

        val remainingGroupIds = nm.notificationChannelGroups.map { it.id }.toSet()
        assertFalse(BackgroundNotificationChannel.accountGroupId(scopeA) in remainingGroupIds)
        assertTrue(BackgroundNotificationChannel.accountGroupId(scopeB) in remainingGroupIds)

        BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS.forEach { channel ->
            val channelA = channel.accountScopedChannelId(
                accountScope = scopeA,
                revision = prefs.accountNotificationChannelRevision(scopeA, channel.channelId),
            )
            assertNull("Expected retired channel $channelA to be deleted", nm.getNotificationChannel(channelA))

            val channelB = channel.accountScopedChannelId(
                accountScope = scopeB,
                revision = prefs.accountNotificationChannelRevision(scopeB, channel.channelId),
            )
            assertNotNull("Expected active channel $channelB to remain intact", nm.getNotificationChannel(channelB))
        }
    }
}
