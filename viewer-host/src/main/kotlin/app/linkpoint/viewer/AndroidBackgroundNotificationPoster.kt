package app.linkpoint.viewer

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostMipmapKey
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.notifications.ChatDirectReply
import app.linkpoint.viewer.notifications.DirectReplyRequest
import app.linkpoint.viewer.notifications.DirectReplyTarget
import kotlinx.coroutines.CancellationException
import java.util.UUID

/** Android implementation using [NotificationManager], `MessagingStyle` for replyable chats, and `InboxStyle`. */
class AndroidBackgroundNotificationPoster(
    private val context: Context,
    private val channelConfigProvider: (BackgroundNotificationChannel) -> BackgroundNotificationChannelConfig,
    private val isChatBubblesEnabled: () -> Boolean = { true },
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val localeTagProvider: () -> String = { LocalizedContextProvider.activeLocaleTag(context) },
    private val deleteChannelOverride: ((String) -> Unit)? = null,
    private val createChannelOverride: ((BackgroundNotificationChannel) -> Unit)? = null,
    private val sessionScopeProvider: () -> ChatSessionScope? = { null },
    private val isRadarImportanceMigrated: () -> Boolean = { true },
    private val markRadarImportanceMigrated: () -> Unit = {},
    private val onChannelRevisionUpdated: (BackgroundNotificationChannel, Int) -> Unit = { channel, nextRevision ->
        val _ = runCatching { Prefs(context).setNotificationChannelRevision(channel.channelId, nextRevision) }
    },
    private val onDndOverrideLost: (Set<String>) -> Unit = { lost ->
        val _ = runCatching {
            val _ = NotificationChannelRotationCoordinator.mergeDndOverrideLostChannelIds(
                prefs = Prefs(context),
                newlyLostChannelIds = lost,
            )
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
        }
    },
    private val isPrivacyShieldActive: () -> Boolean = { false },
    private val canSendIm: (UUID?) -> Boolean = { true },
    private val activeAccountScopeProvider: () -> String? = { null },
) : BackgroundNotificationPoster {

    private val channelLock = Any()
    private val activeAccountGroups = LinkedHashMap<String, AccountNotificationGroupSpec>()
    private val nonDistinctAccountScopes = LinkedHashSet<String>()

    @Volatile
    var registeredLocaleTag: String? = null
        private set

    private fun activeChannelId(channel: BackgroundNotificationChannel): String = channel.versionedChannelId(channelConfigProvider(channel).normalizedRevision)

    private fun resolveDeliveryChannelId(
        channel: BackgroundNotificationChannel,
        accountScope: String?,
    ): String {
        val cleanScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanScope != null && channel.isAccountScopedHighSignal) {
            val spec = synchronized(channelLock) { activeAccountGroups[cleanScope] }
            if (spec != null && spec.useDistinctGroup) {
                val revision = (
                    spec.channelRevisions[channel]
                        ?: runCatching { Prefs(context).accountNotificationChannelRevision(cleanScope, channel.channelId) }
                            .getOrDefault(1)
                    ).coerceAtLeast(1)
                return channel.accountScopedChannelId(cleanScope, revision)
            }
        }
        return activeChannelId(channel)
    }

    private fun resolveDirectReplyAccountScope(
        request: DirectReplyRequest,
        snapshot: UnreadConversationSnapshot? = null,
    ): String? {
        snapshot?.accountScope?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        request.accountScope?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val token = extractAccountScopeTokenFromChannelId(request.channelId) ?: return null
        return synchronized(channelLock) {
            activeAccountGroups.entries
                .firstOrNull { (scope, spec) ->
                    spec.useDistinctGroup && BackgroundNotificationChannel.sanitizeAccountScopeToken(scope) == token
                }
                ?.key
        }
    }

    private fun resolveDirectReplyDeliveryChannelId(
        nm: NotificationManager,
        channel: BackgroundNotificationChannel,
        accountScope: String?,
        fallbackChannelId: String?,
    ): String {
        val cleanScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanScope != null && channel.isAccountScopedHighSignal) {
            val spec = synchronized(channelLock) { activeAccountGroups[cleanScope] }
            if (spec != null && spec.useDistinctGroup) {
                return resolveDeliveryChannelId(channel, cleanScope)
            }
            val explicitlyDisabled = synchronized(channelLock) { cleanScope in nonDistinctAccountScopes }
            if (explicitlyDisabled) {
                return activeChannelId(channel)
            }
        }
        if (channel.isAccountScopedHighSignal) {
            val trimmedFallback = fallbackChannelId?.trim().orEmpty()
            val fallbackToken = extractAccountScopeTokenForChannel(trimmedFallback, channel)
            if (fallbackToken != null) {
                val tokenDisabled = synchronized(channelLock) {
                    nonDistinctAccountScopes.any { BackgroundNotificationChannel.sanitizeAccountScopeToken(it) == fallbackToken }
                }
                val scopeMatches = cleanScope == null ||
                    BackgroundNotificationChannel.sanitizeAccountScopeToken(cleanScope) == fallbackToken
                if (!tokenDisabled && scopeMatches) {
                    val existing = runCatching { nm.getNotificationChannel(trimmedFallback) }.getOrNull()
                    if (existing != null && !existing.group.isNullOrBlank()) {
                        return existing.id
                    }
                }
            }
        }
        return resolveDeliveryChannelId(channel, cleanScope)
    }

    private fun notificationAudioAttributes(): AudioAttributes = Companion.notificationAudioAttributes()

    private fun resolveSoundUri(toneUri: String?): Uri? = Companion.resolveSoundUri(context, toneUri)

    private fun createVersionedChannel(
        nm: NotificationManager,
        localized: Context,
        channel: BackgroundNotificationChannel,
        versionedId: String,
        toneUri: String?,
        priorChannel: NotificationChannel? = null,
        importanceOverride: Int? = null,
        groupId: String? = null,
    ) {
        val existingChannel = if (priorChannel == null) {
            runCatching { nm.getNotificationChannel(versionedId) }.getOrNull()
        } else {
            null
        }
        val sourceChannel = priorChannel ?: existingChannel
        val androidChannel = NotificationChannel(
            versionedId,
            localized.getString(channel.displayNameRes),
            importanceOverride ?: sourceChannel?.importance ?: channel.importance,
        ).apply {
            description = localized.getString(channel.descriptionRes)
            if (!groupId.isNullOrBlank()) {
                group = groupId
            }
            if (sourceChannel != null) {
                val shouldVibrate = sourceChannel.shouldVibrate()
                enableVibration(shouldVibrate)
                val pattern = sourceChannel.vibrationPattern
                if (shouldVibrate && pattern != null && pattern.isNotEmpty()) {
                    vibrationPattern = pattern.copyOf()
                }
                lightColor = sourceChannel.lightColor
                enableLights(sourceChannel.shouldShowLights())
                lockscreenVisibility = sourceChannel.lockscreenVisibility
                setShowBadge(sourceChannel.canShowBadge())
            } else {
                setShowBadge(channel.showBadge)
            }
            if (existingChannel != null) {
                setSound(existingChannel.sound, existingChannel.audioAttributes)
            } else {
                applyChannelSound(
                    toneUri = toneUri,
                    setSound = { soundUri, attrs -> setSound(soundUri, attrs) },
                    resolveSound = ::resolveSoundUri,
                    audioAttributes = ::notificationAudioAttributes,
                )
            }
            if (sourceChannel != null) {
                setAllowBubbles(sourceChannel.canBubble())
            } else if (
                channel == BackgroundNotificationChannel.PRIVATE_IM ||
                channel == BackgroundNotificationChannel.VIP_FRIEND_IM ||
                channel == BackgroundNotificationChannel.GROUP_CHAT ||
                channel == BackgroundNotificationChannel.KEYWORD_ALERTS
            ) {
                setAllowBubbles(true)
            }
        }
        nm.createNotificationChannel(androidChannel)
    }

    override fun ensureChannelsRegistered() {
        ensureChannelsRegisteredWithContext(effectiveContext = context, useInjectedLocaleProvider = true)
    }

    override fun ensureChannelsRegistered(contextOverride: Context) {
        ensureChannelsRegisteredWithContext(effectiveContext = contextOverride, useInjectedLocaleProvider = false)
    }

    private fun ensureChannelsRegisteredWithContext(
        effectiveContext: Context,
        useInjectedLocaleProvider: Boolean,
    ) = synchronized(channelLock) {
        val currentLocaleTag = if (useInjectedLocaleProvider) {
            localeTagProvider()
        } else {
            LocalizedContextProvider.activeLocaleTag(effectiveContext)
        }
        if (registeredLocaleTag == currentLocaleTag) return@synchronized
        if (deleteChannelOverride != null && createChannelOverride != null) {
            registerChannelsAndDeleteLegacy(
                deleteChannel = deleteChannelOverride,
                createChannel = { ch, _, _ -> createChannelOverride(ch) },
                configProvider = channelConfigProvider,
            )
            registeredLocaleTag = currentLocaleTag
            return@synchronized
        }
        val localized = LocalizedContextProvider.wrap(effectiveContext)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return@synchronized
        val radarMigrated = migrateRadarAlertChannelImportance(
            isMigrated = isRadarImportanceMigrated,
            markMigrated = markRadarImportanceMigrated,
            currentRevision = { channelConfigProvider(BackgroundNotificationChannel.RADAR_ALERTS).normalizedRevision },
            currentChannelImportance = { revision ->
                val activeId = BackgroundNotificationChannel.RADAR_ALERTS.versionedChannelId(revision)
                runCatching { nm.getNotificationChannel(activeId)?.importance }
                    .onFailure { throwable -> if (throwable is CancellationException) throw throwable }
                    .getOrNull()
            },
            onRotate = { previousRevision, _ ->
                val cfg = channelConfigProvider(BackgroundNotificationChannel.RADAR_ALERTS)
                val _ = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
                    context = effectiveContext,
                    prefs = null,
                    channel = BackgroundNotificationChannel.RADAR_ALERTS,
                    previousRevision = previousRevision,
                    toneUri = cfg.toneUri,
                    rotateChannel = { ch, prevRev, nextRev, uri ->
                        rotateChannelInternal(
                            nm = nm,
                            localized = localized,
                            channel = ch,
                            previousRevision = prevRev,
                            newRevision = nextRev,
                            toneUri = uri,
                            importanceOverride = NotificationManager.IMPORTANCE_DEFAULT,
                        )
                    },
                    persistRevision = { nextRev ->
                        onChannelRevisionUpdated(BackgroundNotificationChannel.RADAR_ALERTS, nextRev)
                    },
                    onDndOverrideLost = onDndOverrideLost,
                )
            },
        )
        val activeChannelIds = LinkedHashSet<String>()
        registerChannelsAndDeleteLegacy(
            deleteChannel = { legacyId -> nm.deleteNotificationChannel(legacyId) },
            createChannel = { ch, versionedId, toneUri ->
                val _ = activeChannelIds.add(versionedId)
                if (!(radarMigrated && ch == BackgroundNotificationChannel.RADAR_ALERTS)) {
                    createVersionedChannel(nm, localized, ch, versionedId, toneUri)
                }
            },
            configProvider = channelConfigProvider,
        )
        val activeGroupIds = LinkedHashSet<String>()
        for (spec in activeAccountGroups.values) {
            if (!spec.useDistinctGroup || spec.accountScope.isBlank()) continue
            val groupId = BackgroundNotificationChannel.accountGroupId(spec.accountScope)
            val _ = activeGroupIds.add(groupId)
            val _ = runCatching {
                nm.createNotificationChannelGroup(
                    NotificationChannelGroup(groupId, spec.displayName.ifBlank { spec.accountScope }),
                )
            }
            for (ch in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
                val revision = (
                    spec.channelRevisions[ch]
                        ?: runCatching { Prefs(effectiveContext).accountNotificationChannelRevision(spec.accountScope, ch.channelId) }
                            .getOrDefault(1)
                    ).coerceAtLeast(1)
                val scopedId = ch.accountScopedChannelId(spec.accountScope, revision)
                val _ = activeChannelIds.add(scopedId)
                val effectiveTone = spec.toneUri ?: channelConfigProvider(ch).toneUri
                createVersionedChannel(
                    nm = nm,
                    localized = localized,
                    channel = ch,
                    versionedId = scopedId,
                    toneUri = effectiveTone,
                    groupId = groupId,
                )
            }
        }
        val _ = RetiredNotificationChannelCleanupQueue.drain(
            context = effectiveContext,
            protectedChannelIds = activeChannelIds,
        )
        val _ = RetiredNotificationChannelCleanupQueue.drainGroups(
            context = effectiveContext,
            protectedGroupIds = activeGroupIds,
        )
        registeredLocaleTag = currentLocaleTag
    }

    private fun rotateChannelInternal(
        nm: NotificationManager,
        localized: Context,
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
        importanceOverride: Int? = null,
    ) = synchronized(channelLock) {
        val priorId = channel.versionedChannelId(previousRevision)
        val nextId = channel.versionedChannelId(newRevision)
        val priorChannel = runCatching { nm.getNotificationChannel(priorId) }.getOrNull()
        val _ = rotateVersionedChannel(
            channel = channel,
            previousRevision = previousRevision,
            nextRevision = newRevision,
            toneUri = toneUri,
            deleteChannel = { oldId ->
                RetiredNotificationChannelCleanupQueue.retireChannel(
                    context = context,
                    channelId = oldId,
                    protectedChannelId = nextId,
                )
            },
            createChannel = { ch, versionedId, uri ->
                createVersionedChannel(
                    nm = nm,
                    localized = localized,
                    channel = ch,
                    versionedId = versionedId,
                    toneUri = uri,
                    priorChannel = priorChannel,
                    importanceOverride = importanceOverride,
                )
            },
        )
    }

    override fun rotateChannel(
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
    ) {
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        rotateChannelInternal(
            nm = nm,
            localized = localized,
            channel = channel,
            previousRevision = previousRevision,
            newRevision = newRevision,
            toneUri = toneUri,
        )
    }

    override fun syncAccountNotificationGroups(specs: List<AccountNotificationGroupSpec>) {
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        val prefs = runCatching { Prefs(context) }.getOrNull()
        synchronized(channelLock) {
            val nextActive = LinkedHashMap<String, AccountNotificationGroupSpec>()
            val nextNonDistinct = LinkedHashSet<String>()
            val activeChannelIds = LinkedHashSet<String>()
            val activeGroupIds = LinkedHashSet<String>()
            for (ch in BackgroundNotificationChannel.entries) {
                val _ = activeChannelIds.add(activeChannelId(ch))
            }
            for (spec in specs) {
                val cleanScope = spec.accountScope.trim()
                if (cleanScope.isEmpty()) continue
                if (!spec.useDistinctGroup) {
                    val _ = nextNonDistinct.add(cleanScope)
                    continue
                }
                val resolvedRevisions = LinkedHashMap<BackgroundNotificationChannel, Int>()
                for (ch in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
                    val rev = (
                        spec.channelRevisions[ch]
                            ?: prefs?.accountNotificationChannelRevision(cleanScope, ch.channelId)
                            ?: 1
                        ).coerceAtLeast(1)
                    resolvedRevisions[ch] = rev
                }
                val normalizedSpec = spec.copy(
                    accountScope = cleanScope,
                    displayName = spec.displayName.trim().ifBlank { cleanScope },
                    channelRevisions = resolvedRevisions,
                )
                nextActive[cleanScope] = normalizedSpec
                val groupId = BackgroundNotificationChannel.accountGroupId(cleanScope)
                val _ = activeGroupIds.add(groupId)
                val _ = runCatching {
                    nm.createNotificationChannelGroup(NotificationChannelGroup(groupId, normalizedSpec.displayName))
                }
                for (ch in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
                    val rev = resolvedRevisions[ch] ?: 1
                    val scopedId = ch.accountScopedChannelId(cleanScope, rev)
                    val _ = activeChannelIds.add(scopedId)
                    val effectiveTone = normalizedSpec.toneUri ?: channelConfigProvider(ch).toneUri
                    createVersionedChannel(
                        nm = nm,
                        localized = localized,
                        channel = ch,
                        versionedId = scopedId,
                        toneUri = effectiveTone,
                        groupId = groupId,
                    )
                }
            }
            val removedScopes = activeAccountGroups.keys.filter { it !in nextActive }
            activeAccountGroups.clear()
            activeAccountGroups.putAll(nextActive)
            nonDistinctAccountScopes.clear()
            val _ = nonDistinctAccountScopes.addAll(nextNonDistinct)
            for (removedScope in removedScopes) {
                retireAccountChannelsLocked(
                    nm = nm,
                    accountScope = removedScope,
                    protectedGroupIds = activeGroupIds,
                    prefs = prefs,
                )
            }
            val orphanedGroupIds = runCatching { nm.notificationChannelGroups.orEmpty() }
                .getOrDefault(emptyList())
                .asSequence()
                .mapNotNull { group -> group.id?.trim()?.takeIf { it.isNotEmpty() } }
                .filter { groupId ->
                    groupId.startsWith(BackgroundNotificationChannel.ACCOUNT_GROUP_ID_PREFIX) &&
                        groupId !in activeGroupIds
                }
                .toCollection(LinkedHashSet())
            val orphanedChannelIds = LinkedHashSet<String>()
            if (orphanedGroupIds.isNotEmpty()) {
                val existingChannels = runCatching { nm.notificationChannels.orEmpty() }
                    .getOrDefault(emptyList())
                for (channel in existingChannels) {
                    val channelGroupId = channel.group?.trim()
                    val channelId = channel.id?.trim()
                    if (channelGroupId != null &&
                        channelGroupId in orphanedGroupIds &&
                        !channelId.isNullOrEmpty() &&
                        channelId !in activeChannelIds
                    ) {
                        val _ = orphanedChannelIds.add(channelId)
                    }
                }
            }
            val _ = RetiredNotificationChannelCleanupQueue.drain(
                context = context,
                protectedChannelIds = activeChannelIds,
                prefs = prefs,
                extraCandidateIds = orphanedChannelIds,
            )
            val _ = RetiredNotificationChannelCleanupQueue.drainGroups(
                context = context,
                protectedGroupIds = activeGroupIds,
                prefs = prefs,
                extraCandidateGroupIds = orphanedGroupIds,
            )
        }
    }

    override fun rotateAccountChannel(
        accountScope: String,
        channel: BackgroundNotificationChannel,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
        displayName: String,
    ) {
        val cleanScope = accountScope.trim()
        if (cleanScope.isEmpty() || !channel.isAccountScopedHighSignal) return
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        synchronized(channelLock) {
            val groupId = BackgroundNotificationChannel.accountGroupId(cleanScope)
            val label = displayName.trim().ifBlank {
                activeAccountGroups[cleanScope]?.displayName ?: cleanScope
            }
            val _ = runCatching {
                nm.createNotificationChannelGroup(NotificationChannelGroup(groupId, label))
            }
            val priorId = channel.accountScopedChannelId(cleanScope, previousRevision)
            val nextId = channel.accountScopedChannelId(cleanScope, newRevision)
            val priorChannel = runCatching { nm.getNotificationChannel(priorId) }.getOrNull()
            val effectiveTone = toneUri ?: channelConfigProvider(channel).toneUri
            createVersionedChannel(
                nm = nm,
                localized = localized,
                channel = channel,
                versionedId = nextId,
                toneUri = effectiveTone,
                priorChannel = priorChannel,
                groupId = groupId,
            )
            if (priorId != nextId) {
                RetiredNotificationChannelCleanupQueue.retireChannel(
                    context = context,
                    channelId = priorId,
                    protectedChannelId = nextId,
                )
            }
            val existingSpec = activeAccountGroups[cleanScope]
            if (existingSpec != null) {
                activeAccountGroups[cleanScope] = existingSpec.copy(
                    displayName = label,
                    channelRevisions = existingSpec.channelRevisions + (channel to newRevision.coerceAtLeast(1)),
                )
            }
        }
    }

    override fun retireAccountChannels(accountScope: String) {
        val cleanScope = accountScope.trim()
        if (cleanScope.isEmpty()) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val prefs = runCatching { Prefs(context) }.getOrNull()
        synchronized(channelLock) {
            val _ = activeAccountGroups.remove(cleanScope)
            val protectedGroupIds = activeAccountGroups.keys
                .map { BackgroundNotificationChannel.accountGroupId(it) }
                .toSet()
            retireAccountChannelsLocked(
                nm = nm,
                accountScope = cleanScope,
                protectedGroupIds = protectedGroupIds,
                prefs = prefs,
            )
        }
    }

    private fun retireAccountChannelsLocked(
        nm: NotificationManager,
        accountScope: String,
        protectedGroupIds: Set<String>,
        prefs: Prefs?,
    ) {
        val groupId = BackgroundNotificationChannel.accountGroupId(accountScope)
        if (groupId in protectedGroupIds) return
        val channelsInGroup = runCatching { nm.notificationChannels.orEmpty() }
            .getOrDefault(emptyList())
            .filter { it.group == groupId }
            .map { it.id }
            .toMutableSet()
        for (ch in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
            val currentRev = prefs?.accountNotificationChannelRevision(accountScope, ch.channelId) ?: 1
            for (rev in 1..currentRev.coerceAtLeast(1)) {
                val _ = channelsInGroup.add(ch.accountScopedChannelId(accountScope, rev))
            }
        }
        for (channelId in channelsInGroup) {
            RetiredNotificationChannelCleanupQueue.retireChannel(
                context = context,
                channelId = channelId,
                prefs = prefs,
            )
        }
        RetiredNotificationChannelCleanupQueue.retireChannelGroup(
            context = context,
            groupId = groupId,
            protectedGroupIds = protectedGroupIds,
            prefs = prefs,
        )
    }

    override fun currentChannelSoundMatches(
        channel: BackgroundNotificationChannel,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean = currentChannelSoundMatchesWithContext(context, channel, revision, expectedToneUri)

    override fun currentAccountChannelSoundMatches(
        accountScope: String,
        channel: BackgroundNotificationChannel,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean {
        val cleanScope = accountScope.trim()
        if (cleanScope.isEmpty() || !channel.isAccountScopedHighSignal) return true
        val nm = context.getSystemService(NotificationManager::class.java) ?: return true
        val channelId = channel.accountScopedChannelId(cleanScope, revision.coerceAtLeast(1))
        val existing = runCatching { nm.getNotificationChannel(channelId) }.getOrNull() ?: return true
        return Companion.channelSoundMatches(
            existingSound = existing.sound,
            expectedToneUri = expectedToneUri,
            resolveSound = { uri -> Companion.resolveSoundUri(context, uri) },
        )
    }

    override fun canChannelBypassDnd(channel: BackgroundNotificationChannel): Boolean = canChannelBypassDnd(
        channel = channel,
        accountScope = activeAccountScopeProvider(),
    )

    override fun canChannelBypassDnd(
        channel: BackgroundNotificationChannel,
        accountScope: String?,
    ): Boolean {
        ensureChannelsRegistered()
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        val channelId = resolveDeliveryChannelId(channel, accountScope)
        val existing = runCatching { nm.getNotificationChannel(channelId) }.getOrNull()
            ?: return false
        return existing.canBypassDnd()
    }

    private fun currentChannelSoundMatchesWithContext(
        targetContext: Context,
        channel: BackgroundNotificationChannel,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean {
        val nm = targetContext.getSystemService(NotificationManager::class.java) ?: return true
        val channelId = channel.versionedChannelId(revision.coerceAtLeast(1))
        val existing = runCatching { nm.getNotificationChannel(channelId) }.getOrNull() ?: return true
        return Companion.channelSoundMatches(
            existingSound = existing.sound,
            expectedToneUri = expectedToneUri,
            resolveSound = { uri -> Companion.resolveSoundUri(targetContext, uri) },
        )
    }

    override fun postConversation(
        snapshot: UnreadConversationSnapshot,
        onlyAlertOnce: Boolean,
        silent: Boolean,
    ) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return

        val privacyShieldActive = isPrivacyShieldActive()
        val effectiveSnapshot = if (privacyShieldActive) {
            redactSnapshotForPrivacyShield(localized, snapshot)
        } else {
            snapshot
        }
        val pendingIntent = buildContentIntent(effectiveSnapshot.notificationId, effectiveSnapshot.deepLink)
        val replyTarget = resolveDirectReplyTarget(effectiveSnapshot)

        val bubbleSpec = if (privacyShieldActive) {
            null
        } else {
            ConversationBubblePolicy.resolve(
                snapshot = effectiveSnapshot,
                bubblesEnabled = isChatBubblesEnabled(),
                sdkInt = sdkIntProvider(),
            )
        }
        val conversationIcon = bubbleSpec?.let { createConversationIcon(it.shortcutId, it.displayTitle) }
        val conversationPerson = if (bubbleSpec != null && conversationIcon != null) {
            Person.Builder()
                .setName(bubbleSpec.displayTitle)
                .setKey(bubbleSpec.shortcutId)
                .setIcon(conversationIcon)
                .setImportant(true)
                .build()
        } else {
            null
        }
        if (bubbleSpec != null && conversationPerson != null && conversationIcon != null) {
            pushConversationShortcut(bubbleSpec, conversationPerson, conversationIcon)
        }

        val prefs = Prefs(context)
        val sessionScope = sessionScopeProvider()
        val resolvedGridScope = resolveAiOptOutGridScope(
            accountScope = effectiveSnapshot.accountScope,
            sessionGridKey = sessionScope?.gridKey,
            fallbackGridScope = prefs.activeGridCacheKey,
        )
        val aiThreadKey = when (replyTarget) {
            is DirectReplyTarget.PrivateIm -> {
                val keyId = replyTarget.peerId ?: replyTarget.sessionId
                keyId?.let { app.linkpoint.viewer.chat.ChatIntelligenceController.imThreadKey(it.toString()) }
            }

            is DirectReplyTarget.GroupChat -> {
                app.linkpoint.viewer.chat.ChatIntelligenceController.groupThreadKey(replyTarget.groupId.toString())
            }

            is DirectReplyTarget.ConferenceChat -> {
                app.linkpoint.viewer.chat.ChatIntelligenceController.conferenceThreadKey(replyTarget.sessionId.toString())
            }

            null -> when (effectiveSnapshot.deepLink.destination) {
                NotificationDestination.PRIVATE_IM -> {
                    val keyId = effectiveSnapshot.replyPeerId ?: effectiveSnapshot.deepLink.targetId ?: effectiveSnapshot.replySessionId
                    keyId?.let { app.linkpoint.viewer.chat.ChatIntelligenceController.imThreadKey(it.toString()) }
                }

                NotificationDestination.GROUP_CHAT -> {
                    effectiveSnapshot.deepLink.targetId?.let {
                        app.linkpoint.viewer.chat.ChatIntelligenceController.groupThreadKey(it.toString())
                    }
                }

                NotificationDestination.CONFERENCE_CHAT -> {
                    effectiveSnapshot.deepLink.targetId?.let {
                        app.linkpoint.viewer.chat.ChatIntelligenceController.conferenceThreadKey(it.toString())
                    }
                }

                NotificationDestination.LOCAL_CHAT -> {
                    app.linkpoint.viewer.chat.ChatIntelligenceController.localThreadKey()
                }

                NotificationDestination.ALT_MONITOR -> when (effectiveSnapshot.baseChannel) {
                    BackgroundNotificationChannel.PRIVATE_IM,
                    BackgroundNotificationChannel.VIP_FRIEND_IM,
                    -> {
                        val keyId = effectiveSnapshot.replyPeerId ?: effectiveSnapshot.deepLink.targetId ?: effectiveSnapshot.replySessionId
                        keyId?.let { app.linkpoint.viewer.chat.ChatIntelligenceController.imThreadKey(it.toString()) }
                    }

                    BackgroundNotificationChannel.GROUP_CHAT -> {
                        effectiveSnapshot.deepLink.targetId?.let {
                            app.linkpoint.viewer.chat.ChatIntelligenceController.groupThreadKey(it.toString())
                        }
                    }

                    else -> null
                }

                else -> null
            }
        }
        val aiThreadOptedOut = aiThreadKey != null && aiThreadKey in prefs.loadChatAiOptOutThreadIds(gridScope = resolvedGridScope)
        val effectiveCatchUpSummary = if (!privacyShieldActive && prefs.chatAiDigestEnabled && !aiThreadOptedOut) {
            effectiveSnapshot.catchUpSummary?.let { summary ->
                app.linkpoint.viewer.chat.ChatIntelligenceFormatter
                    .formatNotificationCatchUp(localized, summary)
                    .takeIf { it.isNotBlank() }
            }
        } else {
            null
        }

        val style: NotificationCompat.Style = if (replyTarget != null) {
            buildMessagingStyle(
                localized = localized,
                snapshot = effectiveSnapshot,
                isGroup = replyTarget is DirectReplyTarget.GroupChat || replyTarget is DirectReplyTarget.ConferenceChat,
                conversationPerson = conversationPerson,
                catchUpSummary = effectiveCatchUpSummary,
            )
        } else {
            val inboxStyle = NotificationCompat.InboxStyle()
                .setBigContentTitle(
                    if (effectiveSnapshot.totalUnreadCount > 1) {
                        "${effectiveSnapshot.title} (${effectiveSnapshot.totalUnreadCount})"
                    } else {
                        effectiveSnapshot.title
                    },
                )
                .setSummaryText(summaryFooterFor(localized, effectiveSnapshot.baseChannel, effectiveSnapshot.totalUnreadCount))
            if (effectiveCatchUpSummary != null) {
                inboxStyle.addLine(effectiveCatchUpSummary)
            }
            for (line in effectiveSnapshot.inboxLines) {
                inboxStyle.addLine(line)
            }
            inboxStyle
        }

        val icon = when (effectiveSnapshot.baseChannel) {
            BackgroundNotificationChannel.WORLD_ALERTS,
            BackgroundNotificationChannel.INVENTORY_OFFERS,
            -> android.R.drawable.ic_dialog_info

            else -> android.R.drawable.stat_notify_chat
        }
        val category = when (effectiveSnapshot.baseChannel) {
            BackgroundNotificationChannel.WORLD_ALERTS,
            BackgroundNotificationChannel.INVENTORY_OFFERS,
            -> NotificationCompat.CATEGORY_EVENT

            else -> NotificationCompat.CATEGORY_MESSAGE
        }

        val activeChannelId = resolveDeliveryChannelId(
            channel = effectiveSnapshot.deliveryChannel,
            accountScope = effectiveSnapshot.accountScope,
        )
        val hasQueuedOutgoing = effectiveSnapshot.messages.any { it.queued }
        val latestMessage = effectiveSnapshot.messages.lastOrNull()
        val queuedStatus = if (hasQueuedOutgoing) {
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_QUEUED_STATUS))
        } else {
            null
        }
        val contentText = if (latestMessage != null && latestMessage.queued && queuedStatus != null) {
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_QUEUED_MESSAGE), latestMessage.text, queuedStatus)
        } else {
            effectiveSnapshot.latestLine
        }
        val builder = NotificationCompat.Builder(localized, activeChannelId)
            .setSmallIcon(icon)
            .setContentTitle(effectiveSnapshot.title)
            .setContentText(contentText)
            .setStyle(style)
            .setNumber(effectiveSnapshot.totalUnreadCount)
            .setWhen(effectiveSnapshot.latestTimestampMs)
            .setShowWhen(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setCategory(category)
            .setGroup(BackgroundNotificationManager.GROUP_KEY_MESSAGES)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
        if (silent || effectiveSnapshot.suppressBubbleNotification) {
            builder.setSilent(true)
        }
        if (queuedStatus != null) {
            builder.setSubText(queuedStatus)
        }

        if (bubbleSpec != null && conversationIcon != null) {
            val bubbleIntent = buildBubblePendingIntent(bubbleSpec)
            val bubbleMetadataBuilder = NotificationCompat.BubbleMetadata.Builder(bubbleIntent, conversationIcon)
                .setDesiredHeight(bubbleSpec.desiredHeightDp)
            if (effectiveSnapshot.suppressBubbleNotification) {
                bubbleMetadataBuilder.setSuppressNotification(true)
            }
            builder
                .setShortcutId(bubbleSpec.shortcutId)
                .setBubbleMetadata(bubbleMetadataBuilder.build())
        }
        if (replyTarget != null) {
            val replyAllowed = effectiveSnapshot.allowReply && !privacyShieldActive && canSendImForTarget(replyTarget)
            if (replyAllowed) {
                val smartReplyChoices = if (prefs.chatAiSmartReplyEnabled && !aiThreadOptedOut) {
                    val recent = effectiveSnapshot.messages.mapIndexed { idx, line ->
                        app.linkpoint.core.chat.ChatDigestMessage(
                            id = idx.toLong(),
                            senderName = line.senderName?.takeIf { it.isNotBlank() } ?: effectiveSnapshot.title,
                            text = line.text,
                            timestampMs = line.timestampMs,
                            isOutgoing = line.outgoing,
                            isSystem = false,
                        )
                    }
                    val rankedSuggestions = app.linkpoint.core.chat.SecondLifeSmartReplyRanker.rank(
                        recentMessages = recent,
                        mlKitSuggestions = emptyList(),
                    )
                    app.linkpoint.viewer.chat.ChatIntelligenceFormatter.formatSmartReplies(
                        context = localized,
                        suggestions = rankedSuggestions,
                    )
                } else {
                    emptyList()
                }
                ChatDirectReply.buildReplyAction(
                    context = localized,
                    target = replyTarget,
                    notificationId = effectiveSnapshot.notificationId,
                    channelId = activeChannelId,
                    groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
                    gridKey = sessionScope?.gridKey,
                    accountId = sessionScope?.accountId,
                    smartReplyChoices = smartReplyChoices,
                    accountScope = effectiveSnapshot.accountScope,
                )?.let { builder.addAction(it) }
            }
            ChatDirectReply.buildMarkAsReadAction(
                context = localized,
                target = replyTarget,
                notificationId = effectiveSnapshot.notificationId,
                channelId = activeChannelId,
                groupKey = BackgroundNotificationManager.GROUP_KEY_MESSAGES,
                gridKey = sessionScope?.gridKey,
                accountId = sessionScope?.accountId,
                accountScope = effectiveSnapshot.accountScope,
            )?.let { builder.addAction(it) }
        }

        safeNotify(nm, effectiveSnapshot.notificationId, builder.build())
    }

    private fun canSendImForTarget(target: DirectReplyTarget): Boolean = when (target) {
        is DirectReplyTarget.PrivateIm -> canSendIm(target.peerId ?: target.sessionId)
        is DirectReplyTarget.GroupChat -> canSendIm(target.groupId)
        is DirectReplyTarget.ConferenceChat -> canSendIm(target.sessionId)
    }

    private fun redactSnapshotForPrivacyShield(
        localized: Context,
        snapshot: UnreadConversationSnapshot,
    ): UnreadConversationSnapshot {
        val isChat = snapshot.baseChannel == BackgroundNotificationChannel.PRIVATE_IM ||
            snapshot.baseChannel == BackgroundNotificationChannel.VIP_FRIEND_IM ||
            snapshot.baseChannel == BackgroundNotificationChannel.GROUP_CHAT ||
            snapshot.baseChannel == BackgroundNotificationChannel.LOCAL_CHAT
        val redactedTitle = if (isChat) {
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_CHAT_SENDER))
        } else {
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_TITLE))
        }
        val redactedBody = if (isChat) {
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_CHAT_BODY))
        } else {
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_BODY))
        }
        return snapshot.copy(
            title = redactedTitle,
            deepLink = snapshot.deepLink.copy(displayName = redactedTitle),
            inboxLines = snapshot.inboxLines.map { redactedBody },
            latestLine = redactedBody,
            messages = snapshot.messages.map { msg ->
                msg.copy(
                    text = redactedBody,
                    senderName = if (msg.outgoing) msg.senderName else redactedTitle,
                )
            },
            catchUpSummary = null,
            allowReply = false,
        )
    }

    private data class DirectReplyPrivacyState(
        val isActive: Boolean,
        val redactedSender: String?,
        val redactedBody: String?,
        val visibility: Int?,
    ) {
        fun resolveTitle(rawTitle: String): String = if (isActive) redactedSender.orEmpty() else rawTitle

        fun resolveBody(rawBody: String): String = if (isActive) redactedBody.orEmpty() else rawBody

        fun resolveSelfName(rawSenderName: String, defaultSelfLabel: () -> String): String = if (isActive) {
            defaultSelfLabel()
        } else {
            rawSenderName.ifBlank(defaultSelfLabel)
        }

        fun redactDeepLink(deepLink: NotificationDeepLink): NotificationDeepLink = if (isActive) {
            deepLink.copy(displayName = null)
        } else {
            deepLink
        }

        fun applyVisibility(builder: NotificationCompat.Builder) {
            visibility?.let { val _ = builder.setVisibility(it) }
            // Persist only a non-sensitive type/privacy marker on app-owned cards.
            // Shield activation can identify fallback result cards even after poster recreation.
            val _ = builder.addExtras(
                Bundle().apply { putBoolean(EXTRA_UNREDACTED_DIRECT_REPLY_RESULT, !isActive) },
            )
        }
    }

    private fun resolveDirectReplyPrivacyState(localized: Context): DirectReplyPrivacyState {
        val active = isPrivacyShieldActive()
        return DirectReplyPrivacyState(
            isActive = active,
            redactedSender = if (active) {
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_CHAT_SENDER))
            } else {
                null
            },
            redactedBody = if (active) {
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_CHAT_BODY))
            } else {
                null
            },
            visibility = PrivacyShieldPolicy.resolveNotificationVisibility(shouldRedact = active),
        )
    }

    override fun postDirectReplySent(request: DirectReplyRequest, senderName: String, timestampMs: Long) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        val privacy = resolveDirectReplyPrivacyState(localized)

        val pendingIntent = buildContentIntent(
            request.notificationId,
            privacy.redactDeepLink(request.target.toDeepLink()),
        )
        val selfPerson = Person.Builder()
            .setName(privacy.resolveSelfName(senderName) { resolveSelfReplyLabel(localized) })
            .build()
        val isGroup = request.target is DirectReplyTarget.GroupChat || request.target is DirectReplyTarget.ConferenceChat
        val conversationTitle = privacy.resolveTitle(request.target.resolveConversationTitle(localized))
        val replyText = privacy.resolveBody(request.replyText)
        val style = NotificationCompat.MessagingStyle(selfPerson)
            .setConversationTitle(conversationTitle)
            .setGroupConversation(isGroup)
            .addMessage(replyText, timestampMs, selfPerson)

        val bubbleSpec = if (privacy.isActive) {
            null
        } else {
            ConversationBubblePolicy.resolveForDirectReply(
                target = request.target,
                bubblesEnabled = isChatBubblesEnabled(),
                sdkInt = sdkIntProvider(),
            )
        }
        val conversationIcon = bubbleSpec?.let { createConversationIcon(it.shortcutId, it.displayTitle) }
        if (bubbleSpec != null && conversationIcon != null) {
            val conversationPerson = Person.Builder()
                .setName(bubbleSpec.displayTitle)
                .setKey(bubbleSpec.shortcutId)
                .setIcon(conversationIcon)
                .setImportant(true)
                .build()
            pushConversationShortcut(bubbleSpec, conversationPerson, conversationIcon)
        }

        val resolvedAccountScope = resolveDirectReplyAccountScope(request)
        val targetChannelId = resolveDirectReplyDeliveryChannelId(
            nm = nm,
            channel = resolveDirectReplyChannel(request),
            accountScope = resolvedAccountScope,
            fallbackChannelId = request.channelId,
        )
        val builder = NotificationCompat.Builder(localized, targetChannelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(conversationTitle)
            .setContentText(replyText)
            .setStyle(style)
            .setWhen(timestampMs)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(request.groupKey)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
        privacy.applyVisibility(builder)

        if (bubbleSpec != null && conversationIcon != null) {
            val bubbleIntent = buildBubblePendingIntent(bubbleSpec)
            builder
                .setShortcutId(bubbleSpec.shortcutId)
                .setBubbleMetadata(
                    NotificationCompat.BubbleMetadata.Builder(bubbleIntent, conversationIcon)
                        .setDesiredHeight(bubbleSpec.desiredHeightDp)
                        .build(),
                )
        }

        val sentScope = request.sessionScope ?: sessionScopeProvider()
        if (!privacy.isActive && canSendImForTarget(request.target)) {
            ChatDirectReply.buildReplyAction(
                context = localized,
                target = request.target,
                notificationId = request.notificationId,
                channelId = targetChannelId,
                groupKey = request.groupKey,
                gridKey = sentScope?.gridKey,
                accountId = sentScope?.accountId,
                accountScope = resolvedAccountScope,
            )?.let { builder.addAction(it) }
        }
        ChatDirectReply.buildMarkAsReadAction(
            context = localized,
            target = request.target,
            notificationId = request.notificationId,
            channelId = targetChannelId,
            groupKey = request.groupKey,
            gridKey = sentScope?.gridKey,
            accountId = sentScope?.accountId,
            accountScope = resolvedAccountScope,
        )?.let { builder.addAction(it) }

        safeNotify(nm, request.notificationId, builder.build())
    }

    override fun postDirectReplyQueued(
        request: DirectReplyRequest,
        senderName: String,
        timestampMs: Long,
        snapshot: UnreadConversationSnapshot?,
    ) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        val privacy = resolveDirectReplyPrivacyState(localized)
        val effectiveSnapshot = if (privacy.isActive && snapshot != null) {
            redactSnapshotForPrivacyShield(localized, snapshot)
        } else {
            snapshot
        }

        val pendingIntent = buildContentIntent(
            request.notificationId,
            privacy.redactDeepLink(effectiveSnapshot?.deepLink ?: request.target.toDeepLink()),
        )
        val selfPerson = Person.Builder()
            .setName(privacy.resolveSelfName(senderName) { resolveSelfReplyLabel(localized) })
            .build()
        val isGroup = request.target is DirectReplyTarget.GroupChat || request.target is DirectReplyTarget.ConferenceChat
        val conversationTitle = privacy.resolveTitle(
            effectiveSnapshot?.title ?: request.target.resolveConversationTitle(localized),
        )
        val queuedStatus = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_QUEUED_STATUS))
        val queuedMessage = privacy.resolveBody(
            localized.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_QUEUED_MESSAGE),
                request.replyText,
                queuedStatus,
            ),
        )

        val bubbleSpec = if (privacy.isActive) {
            null
        } else {
            effectiveSnapshot?.let {
                ConversationBubblePolicy.resolve(
                    snapshot = it,
                    bubblesEnabled = isChatBubblesEnabled(),
                    sdkInt = sdkIntProvider(),
                )
            } ?: ConversationBubblePolicy.resolveForDirectReply(
                target = request.target,
                bubblesEnabled = isChatBubblesEnabled(),
                sdkInt = sdkIntProvider(),
            )
        }
        val conversationIcon = bubbleSpec?.let { createConversationIcon(it.shortcutId, it.displayTitle) }
        val conversationPerson = if (bubbleSpec != null && conversationIcon != null) {
            Person.Builder()
                .setName(bubbleSpec.displayTitle)
                .setKey(bubbleSpec.shortcutId)
                .setIcon(conversationIcon)
                .setImportant(true)
                .build()
        } else {
            null
        }
        if (bubbleSpec != null && conversationPerson != null && conversationIcon != null) {
            pushConversationShortcut(bubbleSpec, conversationPerson, conversationIcon)
        }

        val style = if (effectiveSnapshot != null && effectiveSnapshot.messages.isNotEmpty()) {
            buildMessagingStyle(
                localized = localized,
                snapshot = effectiveSnapshot,
                isGroup = isGroup,
                conversationPerson = conversationPerson,
            )
        } else {
            NotificationCompat.MessagingStyle(selfPerson)
                .setConversationTitle(conversationTitle)
                .setGroupConversation(isGroup)
                .addMessage(queuedMessage, timestampMs, selfPerson)
        }

        val resolvedAccountScope = resolveDirectReplyAccountScope(request, effectiveSnapshot)
        val targetChannelId = resolveDirectReplyDeliveryChannelId(
            nm = nm,
            channel = resolveDirectReplyChannel(request, effectiveSnapshot),
            accountScope = resolvedAccountScope,
            fallbackChannelId = request.channelId,
        )
        val builder = NotificationCompat.Builder(localized, targetChannelId)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(conversationTitle)
            .setContentText(queuedMessage)
            .setSubText(queuedStatus)
            .setStyle(style)
            .setWhen(timestampMs)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(request.groupKey)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
        privacy.applyVisibility(builder)

        if (bubbleSpec != null && conversationIcon != null) {
            val bubbleIntent = buildBubblePendingIntent(bubbleSpec)
            builder
                .setShortcutId(bubbleSpec.shortcutId)
                .setBubbleMetadata(
                    NotificationCompat.BubbleMetadata.Builder(bubbleIntent, conversationIcon)
                        .setDesiredHeight(bubbleSpec.desiredHeightDp)
                        .build(),
                )
        }

        val queuedScope = request.sessionScope ?: sessionScopeProvider()
        if (!privacy.isActive && canSendImForTarget(request.target)) {
            ChatDirectReply.buildReplyAction(
                context = localized,
                target = request.target,
                notificationId = request.notificationId,
                channelId = targetChannelId,
                groupKey = request.groupKey,
                gridKey = queuedScope?.gridKey,
                accountId = queuedScope?.accountId,
                accountScope = resolvedAccountScope,
            )?.let { builder.addAction(it) }
        }
        ChatDirectReply.buildMarkAsReadAction(
            context = localized,
            target = request.target,
            notificationId = request.notificationId,
            channelId = targetChannelId,
            groupKey = request.groupKey,
            gridKey = queuedScope?.gridKey,
            accountId = queuedScope?.accountId,
            accountScope = resolvedAccountScope,
        )?.let { builder.addAction(it) }

        safeNotify(nm, request.notificationId, builder.build())
    }

    override fun postDirectReplyDisconnected(request: DirectReplyRequest) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        val privacy = resolveDirectReplyPrivacyState(localized)

        val reconnectIntent = buildContentIntent(
            requestCode = reconnectRequestCodeFor(request.notificationId),
            deepLink = privacy.redactDeepLink(request.target.toDeepLink(reconnect = true)),
        )
        val failureText = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_DISCONNECTED_TEXT))
        val reconnectLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_DISCONNECTED_ACTION))
        val targetChannelId = resolveDirectReplyDeliveryChannelId(
            nm = nm,
            channel = resolveDirectReplyChannel(request),
            accountScope = resolveDirectReplyAccountScope(request),
            fallbackChannelId = request.channelId,
        )

        val builder = NotificationCompat.Builder(localized, targetChannelId)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(privacy.resolveTitle(request.target.resolveConversationTitle(localized)))
            .setContentText(failureText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(failureText))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setGroup(request.groupKey)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(reconnectIntent)
            .setAutoCancel(true)
            .addAction(
                android.R.drawable.ic_popup_sync,
                reconnectLabel,
                reconnectIntent,
            )
        privacy.applyVisibility(builder)

        safeNotify(nm, request.notificationId, builder.build())
    }

    override fun postDirectReplyStaleSession(request: DirectReplyRequest) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        val privacy = resolveDirectReplyPrivacyState(localized)

        val staleText = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_SESSION_CHANGED_TEXT))
        val targetChannelId = resolveDirectReplyDeliveryChannelId(
            nm = nm,
            channel = resolveDirectReplyChannel(request),
            accountScope = resolveDirectReplyAccountScope(request),
            fallbackChannelId = request.channelId,
        )

        val builder = NotificationCompat.Builder(localized, targetChannelId)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(privacy.resolveTitle(request.target.resolveConversationTitle(localized)))
            .setContentText(staleText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(staleText))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setGroup(request.groupKey)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
        privacy.applyVisibility(builder)

        safeNotify(nm, request.notificationId, builder.build())
    }

    override fun postDirectReplyBlocked(request: DirectReplyRequest) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return
        val privacy = resolveDirectReplyPrivacyState(localized)

        val blockedText = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_BLOCKED_TEXT))
        val targetChannelId = resolveDirectReplyDeliveryChannelId(
            nm = nm,
            channel = resolveDirectReplyChannel(request),
            accountScope = resolveDirectReplyAccountScope(request),
            fallbackChannelId = request.channelId,
        )
        val contentTitle = privacy.resolveTitle(request.target.resolveConversationTitle(localized))

        val builder = NotificationCompat.Builder(localized, targetChannelId)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(contentTitle)
            .setContentText(blockedText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(blockedText))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setGroup(request.groupKey)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
        privacy.applyVisibility(builder)

        safeNotify(nm, request.notificationId, builder.build())
    }

    private fun buildMessagingStyle(
        localized: Context,
        snapshot: UnreadConversationSnapshot,
        isGroup: Boolean,
        conversationPerson: Person? = null,
        catchUpSummary: String? = snapshot.catchUpSummary?.let { summary ->
            app.linkpoint.viewer.chat.ChatIntelligenceFormatter
                .formatNotificationCatchUp(localized, summary)
                .takeIf { it.isNotBlank() }
        },
    ): NotificationCompat.MessagingStyle {
        val selfPerson = Person.Builder()
            .setName(resolveSelfReplyLabel(localized))
            .build()
        val style = NotificationCompat.MessagingStyle(selfPerson)
            .setConversationTitle(snapshot.title)
            .setGroupConversation(isGroup)
        if (!catchUpSummary.isNullOrBlank()) {
            val catchUpPerson = Person.Builder()
                .setName(localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_CATCH_UP_SENDER_LABEL)))
                .build()
            val summaryTs = snapshot.messages.firstOrNull()?.timestampMs ?: snapshot.latestTimestampMs
            style.addMessage(catchUpSummary, summaryTs, catchUpPerson)
        }
        if (snapshot.messages.isNotEmpty()) {
            val queuedStatus = if (snapshot.messages.any { it.queued }) {
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_QUEUED_STATUS))
            } else {
                null
            }
            for (msg in snapshot.messages) {
                val person = if (msg.outgoing) {
                    selfPerson
                } else if (!isGroup && conversationPerson != null) {
                    conversationPerson
                } else {
                    Person.Builder()
                        .setName(msg.senderName?.takeIf { it.isNotBlank() } ?: snapshot.title)
                        .build()
                }
                val messageText = if (msg.queued && queuedStatus != null) {
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_QUEUED_MESSAGE), msg.text, queuedStatus)
                } else {
                    msg.text
                }
                style.addMessage(messageText, msg.timestampMs, person)
            }
        } else {
            val sender = conversationPerson ?: Person.Builder().setName(snapshot.title).build()
            style.addMessage(snapshot.latestLine, snapshot.latestTimestampMs, sender)
        }
        return style
    }

    private fun pushConversationShortcut(
        spec: ConversationBubbleSpec,
        person: Person,
        icon: IconCompat,
    ) {
        val shortcutIntent = ViewerHostBridge.mainActivityIntent(context).apply {
            action = Intent.ACTION_VIEW
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        spec.deepLink.applyToIntent(shortcutIntent)

        val shortcut = ShortcutInfoCompat.Builder(context, spec.shortcutId)
            .setShortLabel(spec.displayTitle)
            .setLongLabel(spec.displayTitle)
            .setRank(ConversationBubblePolicy.CONVERSATION_SHORTCUT_RANK)
            .setLongLived(true)
            .setPerson(person)
            .setIcon(icon)
            .setIntent(shortcutIntent)
            .setCategories(setOf(ConversationBubblePolicy.CATEGORY_CONVERSATION))
            .build()
        val _ = runCatching {
            val launcherCap = runCatching {
                ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)
            }.getOrDefault(LauncherShortcutPlanner.MAX_TOTAL_SHORTCUTS)
            ConversationBubblePolicy.pushConversationShortcutWithSlotLimit(
                shortcutId = spec.shortcutId,
                shortcut = shortcut,
                maxTotalShortcuts = launcherCap,
                staticShortcutCount = LauncherShortcutPlanner.STATIC_SHORTCUT_COUNT,
                managedShortcutIds = LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS,
                getDynamicShortcuts = { ShortcutManagerCompat.getDynamicShortcuts(context) },
                shortcutIdOf = { it.id },
                shortcutRankOf = { it.rank },
                pushDynamicShortcut = { item ->
                    val _ = ShortcutManagerCompat.pushDynamicShortcut(context, item)
                },
                removeDynamicShortcuts = { ids ->
                    ShortcutManagerCompat.removeDynamicShortcuts(context, ids)
                },
                prepareManagedShortcutForRestore = { managed ->
                    LauncherShortcutPublisher.withManagedIcon(context, managed)
                },
            )
        }
    }

    private fun buildBubblePendingIntent(spec: ConversationBubbleSpec): PendingIntent {
        val intent = ViewerHostBridge.bubbleChatActivityIntent(context).apply {
            action = Intent.ACTION_VIEW
        }
        spec.deepLink.applyToIntent(intent)
        return PendingIntent.getActivity(
            context,
            ConversationBubblePolicy.bubbleRequestCodeFor(spec.shortcutId),
            intent,
            ConversationBubblePolicy.bubblePendingIntentFlags(sdkIntProvider()),
        )
    }

    private fun createConversationIcon(shortcutId: String, title: String): IconCompat = runCatching {
        val sizePx = 108
        val bitmap = createBitmap(sizePx, sizePx)
        val canvas = Canvas(bitmap)
        val palette = intArrayOf(
            0xFF2B6CB0.toInt(),
            0xFF2F855A.toInt(),
            0xFF6B46C1.toInt(),
            0xFFB7791F.toInt(),
            0xFFC53030.toInt(),
            0xFF2C7A7B.toInt(),
        )
        val bgColor = palette[(shortcutId.hashCode() and 0x7FFFFFFF) % palette.size]
        canvas.drawColor(bgColor)

        val initials = ConversationBubblePolicy.initialsFor(title)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val textY = (sizePx / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(initials, sizePx / 2f, textY, textPaint)
        IconCompat.createWithAdaptiveBitmap(bitmap)
    }.getOrElse {
        IconCompat.createWithResource(context, ViewerHostBridge.mipmapRes(ViewerHostMipmapKey.IC_LAUNCHER))
    }

    private fun resolveSelfReplyLabel(localized: Context): String = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_DIRECT_REPLY_YOU))

    override fun postSummary(snapshot: UnreadSummarySnapshot) {
        if (!canPostNotifications()) return
        ensureChannelsRegistered()
        val localized = LocalizedContextProvider.wrap(context)
        val nm = localized.getSystemService(NotificationManager::class.java) ?: return

        val effectiveSnapshot = if (isPrivacyShieldActive()) {
            redactSummarySnapshotForPrivacyShield(
                snapshot = snapshot,
                redactedBody = localized.getString(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_BODY),
                ),
            )
        } else {
            snapshot
        }
        val pendingIntent = buildContentIntent(effectiveSnapshot.notificationId, effectiveSnapshot.deepLink)
        val summaryTitle = localized.resources.getQuantityString(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.NOTIF_UNREAD_NOTIFICATIONS_COUNT),
            effectiveSnapshot.totalUnreadCount,
            effectiveSnapshot.totalUnreadCount,
        )
        val conversationSummary = localized.resources.getQuantityString(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.NOTIF_CONVERSATIONS_COUNT),
            effectiveSnapshot.conversationCount,
            effectiveSnapshot.conversationCount,
        )
        val style = NotificationCompat.InboxStyle()
            .setBigContentTitle(summaryTitle)
            .setSummaryText(conversationSummary)
        for (line in effectiveSnapshot.inboxLines) {
            style.addLine(line)
        }

        val notification = NotificationCompat.Builder(localized, activeChannelId(effectiveSnapshot.channel))
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(summaryTitle)
            .setContentText(effectiveSnapshot.inboxLines.firstOrNull() ?: summaryTitle)
            .setStyle(style)
            .setNumber(effectiveSnapshot.totalUnreadCount)
            .setGroup(BackgroundNotificationManager.GROUP_KEY_MESSAGES)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        safeNotify(nm, effectiveSnapshot.notificationId, notification)
    }

    override fun cancel(notificationId: Int) {
        if (notificationId == NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.cancel(notificationId)
        } catch (_: Exception) {
            // Ignore notification cancellation failures on restricted OEM ROMs.
        }
        val _ = RetiredNotificationChannelCleanupQueue.drain(context)
    }

    override fun cancelUnredactedStandaloneDirectReplies(activeConversationIds: Set<Int>) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val standaloneIds = try {
            nm.activeNotifications
                ?.asSequence()
                ?.filter { sbn ->
                    sbn.id !in activeConversationIds &&
                        sbn.id != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID &&
                        sbn.id != NotificationIdAllocator.SUMMARY_NOTIFICATION_ID &&
                        sbn.notification?.extras?.getBoolean(EXTRA_UNREDACTED_DIRECT_REPLY_RESULT, false) == true
                }
                ?.map { it.id }
                ?.toSet()
                .orEmpty()
        } catch (_: Exception) {
            // Some restricted OEM ROMs disallow enumeration; never cancel unrelated cards.
            emptySet()
        }
        for (id in standaloneIds) {
            cancel(id)
        }
    }

    override fun activeBubbleNotificationIds(): Set<Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || sdkIntProvider() < ConversationBubblePolicy.MIN_BUBBLE_SDK_INT) {
            return emptySet()
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return emptySet()
        return try {
            nm.activeNotifications
                ?.asSequence()
                ?.filter { sbn ->
                    val flags = sbn.notification?.flags ?: 0
                    (flags and android.app.Notification.FLAG_BUBBLE) != 0 &&
                        sbn.id != NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID
                }
                ?.map { it.id }
                ?.toSet()
                .orEmpty()
        } catch (_: Exception) {
            // Ignore getActiveNotifications() security or binder failures on restricted OEM ROMs.
            emptySet()
        }
    }

    private fun buildContentIntent(requestCode: Int, deepLink: NotificationDeepLink): PendingIntent {
        val intent = ViewerHostBridge.mainActivityIntent(context).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        deepLink.applyToIntent(intent)
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = context.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return true
    }

    private fun safeNotify(nm: NotificationManager, id: Int, notification: android.app.Notification) {
        if (id == NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID) return
        try {
            nm.notify(id, notification)
        } catch (_: SecurityException) {
            // Permission was revoked between check and notify; ignore cleanly.
        }
    }

    private fun summaryFooterFor(
        localized: Context,
        channel: BackgroundNotificationChannel,
        count: Int,
    ): String = when (channel) {
        BackgroundNotificationChannel.WORLD_ALERTS ->
            localized.resources.getQuantityString(ViewerHostBridge.pluralRes(ViewerHostPluralKey.NOTIF_PENDING_ALERTS_COUNT), count, count)

        BackgroundNotificationChannel.INVENTORY_OFFERS ->
            localized.resources.getQuantityString(ViewerHostBridge.pluralRes(ViewerHostPluralKey.NOTIF_PENDING_OFFERS_COUNT), count, count)

        else ->
            localized.resources.getQuantityString(ViewerHostBridge.pluralRes(ViewerHostPluralKey.NOTIF_UNREAD_MESSAGES_COUNT), count, count)
    }

    companion object {
        const val RECONNECT_REQUEST_CODE_OFFSET = 300_000
        private const val EXTRA_UNREDACTED_DIRECT_REPLY_RESULT = "app.linkpoint.viewer.UNREDACTED_DIRECT_REPLY_RESULT"

        fun notificationAudioAttributes(): AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        fun resolveSoundUri(
            context: Context,
            toneUri: String?,
            defaultUriProvider: () -> Uri? = {
                runCatching {
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                }.getOrNull()
            },
        ): Uri? = NotificationToneUriValidator.resolveSoundUri(
            context = context,
            toneUri = toneUri,
            ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
            defaultUriProvider = defaultUriProvider,
            fallbackDefaultUri = Settings.System.DEFAULT_NOTIFICATION_URI,
        )

        /**
         * Compares an existing Android `NotificationChannel`'s [existingSound] against a tri-state
         * [expectedToneUri] using a raw URI equality fast-path before falling back to [resolveSound].
         */
        fun channelSoundMatches(
            existingSound: Uri?,
            expectedToneUri: String?,
            resolveSound: (String?) -> Uri?,
        ): Boolean {
            if (Prefs.isSilentNotificationTone(expectedToneUri)) {
                return existingSound == null
            }
            val expectedRawUri = Prefs.normalizeNotificationToneUri(expectedToneUri)?.let { raw ->
                runCatching { raw.toUri() }.getOrNull()
            }
            if (expectedRawUri != null && existingSound == expectedRawUri) {
                return true
            }
            return existingSound == resolveSound(expectedToneUri)
        }

        /**
         * Applies a tri-state [toneUri] (`null` = Default, [Prefs.NOTIFICATION_TONE_SILENT] = Silent,
         * or custom URI) to a notification channel via [setSound].
         */
        fun applyChannelSound(
            toneUri: String?,
            setSound: (Uri?, AudioAttributes?) -> Unit,
            resolveSound: (String?) -> Uri?,
            audioAttributes: () -> AudioAttributes?,
        ) {
            if (Prefs.isSilentNotificationTone(toneUri)) {
                setSound(null, null)
            } else {
                setSound(resolveSound(toneUri), audioAttributes())
            }
        }

        fun reconnectRequestCodeFor(notificationId: Int): Int = RECONNECT_REQUEST_CODE_OFFSET + notificationId

        internal fun extractGridScopeFromAccountScope(accountScope: String?): String? {
            val cleanScope = accountScope?.trim().orEmpty()
            if (cleanScope.isEmpty() || ':' in cleanScope) return null
            val separatorIndex = cleanScope.lastIndexOf('_')
            if (separatorIndex <= 0 || separatorIndex >= cleanScope.lastIndex) return null
            return cleanScope.substring(0, separatorIndex).trim().takeIf { it.isNotEmpty() }
        }

        internal fun resolveAiOptOutGridScope(
            accountScope: String?,
            sessionGridKey: String?,
            fallbackGridScope: String,
        ): String = extractGridScopeFromAccountScope(accountScope)
            ?: sessionGridKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackGridScope

        internal fun extractAccountScopeTokenForChannel(
            channelId: String?,
            channel: BackgroundNotificationChannel,
        ): String? {
            val trimmed = channelId?.trim().orEmpty()
            if (!trimmed.startsWith("acct_")) return null
            val marker = "_${channel.channelId}_v"
            val markerIndex = trimmed.lastIndexOf(marker)
            if (markerIndex <= "acct_".length) return null
            val revisionSuffix = trimmed.substring(markerIndex + marker.length)
            if (revisionSuffix.isEmpty() || !revisionSuffix.all(Char::isDigit)) return null
            return trimmed.substring("acct_".length, markerIndex)
        }

        internal fun extractAccountScopeTokenFromChannelId(channelId: String?): String? {
            for (ch in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
                extractAccountScopeTokenForChannel(channelId, ch)?.let { return it }
            }
            return null
        }

        /**
         * Resolves the logical [BackgroundNotificationChannel] for an inline direct-reply update or
         * error notification, preserving [BackgroundNotificationChannel.VIP_FRIEND_IM] from
         * [snapshot], [DirectReplyRequest.target], or [DirectReplyRequest.channelId] before falling
         * back to [DirectReplyTarget.toNotificationChannel].
         */
        fun resolveDirectReplyChannel(
            request: DirectReplyRequest,
            snapshot: UnreadConversationSnapshot? = null,
        ): BackgroundNotificationChannel {
            if (
                snapshot?.baseChannel == BackgroundNotificationChannel.VIP_FRIEND_IM ||
                snapshot?.deliveryChannel == BackgroundNotificationChannel.VIP_FRIEND_IM
            ) {
                return BackgroundNotificationChannel.VIP_FRIEND_IM
            }
            val targetChannel = request.target.toNotificationChannel()
            if (targetChannel == BackgroundNotificationChannel.VIP_FRIEND_IM) {
                return BackgroundNotificationChannel.VIP_FRIEND_IM
            }
            if (request.target is DirectReplyTarget.PrivateIm && ChatDirectReply.isVipFriendChannelId(request.channelId)) {
                return BackgroundNotificationChannel.VIP_FRIEND_IM
            }
            return snapshot?.deliveryChannel ?: targetChannel
        }

        fun resolveDirectReplyTarget(snapshot: UnreadConversationSnapshot): DirectReplyTarget? {
            val isPrivateImBase = snapshot.baseChannel == BackgroundNotificationChannel.PRIVATE_IM ||
                snapshot.baseChannel == BackgroundNotificationChannel.VIP_FRIEND_IM
            val isVipFriend = snapshot.baseChannel == BackgroundNotificationChannel.VIP_FRIEND_IM ||
                snapshot.deliveryChannel == BackgroundNotificationChannel.VIP_FRIEND_IM
            return when {
                isPrivateImBase &&
                    snapshot.deepLink.destination == NotificationDestination.PRIVATE_IM &&
                    (snapshot.replyPeerId != null || snapshot.replySessionId != null) -> DirectReplyTarget.PrivateIm(
                    peerId = snapshot.replyPeerId,
                    sessionId = snapshot.replySessionId,
                    peerName = snapshot.title,
                    isVipFriend = isVipFriend,
                )

                isPrivateImBase &&
                    snapshot.deepLink.destination == NotificationDestination.PRIVATE_IM &&
                    snapshot.deepLink.targetId != null -> DirectReplyTarget.PrivateIm(
                    peerId = snapshot.deepLink.targetId,
                    sessionId = null,
                    peerName = snapshot.title,
                    isVipFriend = isVipFriend,
                )

                snapshot.baseChannel == BackgroundNotificationChannel.GROUP_CHAT &&
                    snapshot.deepLink.destination == NotificationDestination.GROUP_CHAT &&
                    snapshot.deepLink.targetId != null -> DirectReplyTarget.GroupChat(
                    groupId = snapshot.deepLink.targetId,
                    groupName = snapshot.title,
                )

                snapshot.baseChannel == BackgroundNotificationChannel.PRIVATE_IM &&
                    snapshot.deepLink.destination == NotificationDestination.CONFERENCE_CHAT &&
                    snapshot.deepLink.targetId != null -> DirectReplyTarget.ConferenceChat(
                    sessionId = snapshot.deepLink.targetId,
                    conferenceTitle = snapshot.title,
                )

                snapshot.baseChannel == BackgroundNotificationChannel.LINDEN_SALES &&
                    snapshot.deepLink.destination == NotificationDestination.TRANSACTIONS &&
                    snapshot.replyPeerId != null -> DirectReplyTarget.PrivateIm(
                    peerId = snapshot.replyPeerId,
                    sessionId = snapshot.replySessionId,
                    peerName = snapshot.deepLink.displayName?.takeIf { it.isNotBlank() } ?: snapshot.title,
                    isVipFriend = false,
                )

                else -> null
            }
        }
    }
}
