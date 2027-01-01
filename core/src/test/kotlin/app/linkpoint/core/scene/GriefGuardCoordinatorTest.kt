package app.linkpoint.core.scene

import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundBackend
import app.linkpoint.core.audio.SoundEvent
import app.linkpoint.core.audio.SoundScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class GriefGuardCoordinatorTest {

    private class RecordingSoundBackend : SoundBackend {
        val playing = LinkedHashMap<Int, Pair<UUID, Boolean>>()
        val stopped = ArrayList<Int>()

        override fun play(
            channel: Int,
            soundId: UUID,
            loop: Boolean,
            left: Float,
            right: Float,
            nonSpatial: Boolean,
        ) {
            playing[channel] = soundId to nonSpatial
        }

        override fun play(channel: Int, soundId: UUID, loop: Boolean, left: Float, right: Float) {
            play(channel, soundId, loop, left, right, nonSpatial = false)
        }

        override fun setVolume(channel: Int, left: Float, right: Float) = Unit

        override fun stop(channel: Int) {
            val _ = playing.remove(channel)
            val _ = stopped.add(channel)
        }
    }

    private object AlwaysReadySoundAssets : SoundAssets {
        override fun request(soundId: UUID): Boolean = true
        override fun isReady(soundId: UUID): Boolean = true
    }

    @Test
    fun particleFloodQuarantinesTemporarilyWithinTwoSecondsAndNeverQuarantinesSelf() {
        var nowMs = 10_000L
        val selfId = UUID.randomUUID()
        val grieferObj = UUID.randomUUID()
        val grieferOwner = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { selfId },
            regionNameProvider = { "Club Sandbox" },
            nameResolver = { if (it == grieferOwner) "Flood Griefer" else null },
        )

        // Self avatar and self attachment are never quarantined even under extreme sprite counts.
        assertNull(
            coordinator.recordParticleEmission(
                objectId = selfId,
                ownerId = selfId,
                spriteCount = 400,
                maxParticles = 400,
                isSelfAttachment = false,
            ),
        )
        assertNull(
            coordinator.recordParticleEmission(
                objectId = UUID.randomUUID(),
                ownerId = selfId,
                spriteCount = 400,
                maxParticles = 400,
                isSelfAttachment = true,
            ),
        )
        assertTrue(store.state.value.isEmpty)

        // First frame above threshold starts rolling streak without false-positive instant quarantine.
        assertNull(
            coordinator.recordParticleEmission(
                objectId = grieferObj,
                ownerId = grieferOwner,
                spriteCount = 300,
                maxParticles = 400,
                objectName = "Particle Bomb",
                position = Vec3(128f, 120f, 25f),
            ),
        )
        assertFalse(store.isBlacklisted(grieferObj))

        // Sustained emission within 2 seconds triggers temporary quarantine.
        nowMs += 1_100L
        val incident = coordinator.recordParticleEmission(
            objectId = grieferObj,
            ownerId = grieferOwner,
            spriteCount = 300,
            maxParticles = 400,
            objectName = "Particle Bomb",
            position = Vec3(128f, 120f, 25f),
        )
        assertNotNull(incident)
        assertEquals(GriefGuardAnomalyKind.PARTICLE_FLOOD, incident!!.reason)
        assertEquals(
            GriefGuardIncidentDetail.ParticleFlood(spriteCount = 300, budgetSharePercent = 75),
            incident.detail,
        )
        assertEquals(grieferObj, incident.targetId)
        assertEquals(grieferOwner, incident.offenderId)
        assertEquals("Flood Griefer", incident.offenderName)
        assertEquals("Club Sandbox", incident.regionName)
        assertTrue(store.state.value.isTemporary(grieferObj))
        assertFalse(store.state.value.isPermanent(grieferObj))

        // When global maxParticles is below particleBudgetShareMinCap, budgetSharePercent is omitted (null).
        val lowCapObj = UUID.randomUUID()
        assertNull(
            coordinator.recordParticleEmission(
                objectId = lowCapObj,
                ownerId = grieferOwner,
                spriteCount = 300,
                maxParticles = 32,
            ),
        )
        nowMs += 1_100L
        val lowCapIncident = coordinator.recordParticleEmission(
            objectId = lowCapObj,
            ownerId = grieferOwner,
            spriteCount = 300,
            maxParticles = 32,
        )
        assertNotNull(lowCapIncident)
        assertEquals(GriefGuardAnomalyKind.PARTICLE_FLOOD, lowCapIncident!!.reason)
        assertEquals(
            GriefGuardIncidentDetail.ParticleFlood(spriteCount = 300, budgetSharePercent = null),
            lowCapIncident.detail,
        )
    }

    @Test
    fun soundTriggerSpammerIsQuarantinedAndPanicShieldMutesOnlyNonHud3dSounds() {
        var nowMs = 5_000L
        val selfId = UUID.randomUUID()
        val spammerObj = UUID.randomUUID()
        val spammerOwner = UUID.randomUUID()
        val spamSound = UUID.randomUUID()
        val hudObjId = UUID.randomUUID()
        val hudSound = UUID.randomUUID()
        val worldObjId = UUID.randomUUID()
        val worldSound = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { selfId },
            regionNameProvider = { "Concert Stage" },
        )
        var panicMute = false
        val backend = RecordingSoundBackend()
        val soundScene = SoundScene(
            backend = backend,
            assets = AlwaysReadySoundAssets,
            clock = { nowMs },
            localAvatarId = { selfId },
            blacklistedSoundIds = { store.state.value.soundIds },
            griefGuard = coordinator,
            quarantinedObjectAndOwnerIds = { store.state.value.objectAndAvatarIds },
            muteNonHud3dSounds = { panicMute },
        )

        // Rapid-fire SoundEvent.Trigger burst within 2s quarantines the spamming object.
        repeat(coordinator.config.soundTriggerBurstThreshold) { i ->
            nowMs += 50L
            soundScene.onEvent(
                SoundEvent.Trigger(
                    soundId = spamSound,
                    objectId = spammerObj,
                    ownerId = spammerOwner,
                    position = Vec3(128f, 128f, 25f),
                    gain = 1f,
                ),
            )
            if (i < coordinator.config.soundTriggerBurstThreshold - 1) {
                assertFalse(store.state.value.isTemporary(spammerObj))
            }
        }

        assertTrue(store.state.value.isTemporary(spammerObj))
        assertEquals(1, coordinator.state.value.incidents.size)
        val soundIncident = coordinator.state.value.incidents.first()
        assertEquals(GriefGuardAnomalyKind.SOUND_SPAM, soundIncident.reason)
        assertEquals(
            GriefGuardIncidentDetail.SoundSpam(
                triggeredCount = coordinator.config.soundTriggerBurstThreshold,
                windowSeconds = 2L,
            ),
            soundIncident.detail,
        )

        // Build scene with self avatar, worn local HUD sound, and a non-HUD world object sound.
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 2L,
                fullId = hudObjId,
                parentId = 1L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                sound = ObjectSound(soundId = hudSound, gain = 1f, flags = SoundFlags.LOOP, radius = 0f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 3L,
                fullId = worldObjId,
                ownerId = UUID.randomUUID(),
                position = Vec3(129f, 128f, 25f),
                sound = ObjectSound(soundId = worldSound, gain = 1f, flags = SoundFlags.LOOP, radius = 0f),
            ),
        )

        val listener = Listener(position = Vec3(128f, 128f, 25f))
        soundScene.tick(listener, scene)
        assertEquals(2, backend.playing.size)

        // Enable Panic Shield mute -> world 3D sound stops immediately, worn local HUD sound stays audible.
        panicMute = true
        soundScene.tick(listener, scene)
        assertEquals(1, backend.playing.size)
        val remaining = backend.playing.values.single()
        assertEquals(hudSound, remaining.first)
        assertTrue(remaining.second)

        // Disable Panic Shield mute -> world 3D sound resumes cleanly.
        panicMute = false
        soundScene.tick(listener, scene)
        assertEquals(2, backend.playing.size)
    }

    @Test
    fun crasherArcSpikeAndAttachmentBurstQuarantineNonSelfOnly() {
        var nowMs = 20_000L
        val selfId = UUID.randomUUID()
        val crasherId = UUID.randomUUID()
        val burstId = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { selfId },
            regionNameProvider = { "Welcome Hub" },
        )

        val selfAvatar = SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR)
        val crasherAvatar = SimObject(localId = 11L, fullId = crasherId, pcode = PCode.AVATAR)
        val heavyAttachment = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            parentId = 11L,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )

        // Self avatar with extreme complexity is never JellyDolled or quarantined.
        val selfReport = AvatarComplexity.evaluate(
            avatar = selfAvatar,
            bodyAttachments = listOf(heavyAttachment.copy(parentId = 10L)),
            triangleLookup = { 200_000 },
            isSelf = true,
            forceJellyDoll = true,
        )
        assertFalse(selfReport.isJellyDoll)
        assertFalse(selfReport.isCrasherSpike)
        assertNull(coordinator.recordAvatarComplexity(selfId, selfReport, isSelf = true))

        // Crasher avatar exceeds crasher ARC ceiling -> forced JellyDoll & temporary quarantine.
        val crasherReport = AvatarComplexity.evaluate(
            avatar = crasherAvatar,
            bodyAttachments = listOf(heavyAttachment),
            triangleLookup = { 200_000 },
            maxComplexity = 120_000,
            isSelf = false,
            override = AvatarRenderOverride.ALWAYS_RENDER,
        )
        assertTrue(crasherReport.isCrasherSpike)
        assertTrue(crasherReport.isJellyDoll)
        val crasherIncident = coordinator.recordAvatarComplexity(
            avatarId = crasherId,
            report = crasherReport,
            avatarName = "Crasher Bot",
            position = Vec3(64f, 64f, 22f),
        )
        assertNotNull(crasherIncident)
        assertEquals(GriefGuardAnomalyKind.AVATAR_CRASHER_ARC, crasherIncident!!.reason)
        assertEquals(
            GriefGuardIncidentDetail.AvatarCrasherArc(
                arcScore = crasherReport.score,
                attachmentCount = crasherReport.attachmentCount,
            ),
            crasherIncident.detail,
        )
        assertTrue(coordinator.isAvatarQuarantined(crasherId))
        assertTrue(store.state.value.isTemporary(crasherId))

        // Rapid attachment burst triggers quarantine within 2s window.
        val initialBurstReport = AvatarComplexityReport(
            avatarId = burstId,
            localId = 12L,
            score = 20_000,
            attachmentCount = 2,
            triangleEstimate = 5_000,
            isJellyDoll = false,
        )
        assertNull(coordinator.recordAvatarComplexity(burstId, initialBurstReport))
        nowMs += 500L
        val spikedBurstReport = initialBurstReport.copy(attachmentCount = 20)
        val burstIncident = coordinator.recordAvatarComplexity(burstId, spikedBurstReport)
        assertNotNull(burstIncident)
        assertEquals(GriefGuardAnomalyKind.AVATAR_ATTACHMENT_BURST, burstIncident!!.reason)
        assertEquals(
            GriefGuardIncidentDetail.AvatarAttachmentBurst(burstDelta = 18),
            burstIncident.detail,
        )
        assertTrue(coordinator.isAvatarQuarantined(burstId))
        assertTrue(store.state.value.isTemporary(burstId))
    }

    @Test
    fun restoringQuarantinedUuidRemovesFromStoreAndExemptsForSession() {
        var nowMs = 30_000L
        val djEmitter = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            regionNameProvider = { "Live Club" },
        )

        // Trigger flood quarantine.
        assertNull(coordinator.recordParticleEmission(djEmitter, null, spriteCount = 320, maxParticles = 400))
        nowMs += 1_200L
        val firstIncident = coordinator.recordParticleEmission(djEmitter, null, spriteCount = 320, maxParticles = 400)
        assertNotNull(firstIncident)
        assertTrue(store.state.value.isTemporary(djEmitter))

        // Restore removes from store and marks UUID session-exempt.
        assertTrue(coordinator.restoreIncident(djEmitter))
        assertFalse(store.isBlacklisted(djEmitter))
        assertTrue(coordinator.isSessionExempt(djEmitter))
        assertTrue(coordinator.state.value.incidents.first().restored)
        assertNull(coordinator.state.value.latestBannerIncident)

        // Continued emission in the same session is NOT re-quarantined.
        nowMs += 500L
        assertNull(coordinator.recordParticleEmission(djEmitter, null, spriteCount = 390, maxParticles = 400))
        nowMs += 1_500L
        assertNull(coordinator.recordParticleEmission(djEmitter, null, spriteCount = 390, maxParticles = 400))
        assertFalse(store.isBlacklisted(djEmitter))

        // Session/region reset clears exemptions and temporary telemetry cleanly.
        coordinator.onSessionOrRegionReset()
        assertFalse(coordinator.isSessionExempt(djEmitter))
        assertTrue(coordinator.state.value.incidents.isEmpty())
    }

    @Test
    fun revokeSessionExemptClearsExemptionAndAllowsReQuarantine() {
        var nowMs = 40_000L
        val emitterId = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            regionNameProvider = { "Event Arena" },
        )

        // Quarantine emitter via sustained particle flood.
        assertNull(coordinator.recordParticleEmission(emitterId, null, spriteCount = 320, maxParticles = 400))
        nowMs += 1_200L
        assertNotNull(coordinator.recordParticleEmission(emitterId, null, spriteCount = 320, maxParticles = 400))
        assertTrue(store.state.value.isTemporary(emitterId))

        // Manual removal marks target session-exempt and marks incident restored.
        assertTrue(store.remove(emitterId))
        coordinator.markSessionExempt(emitterId)
        assertTrue(coordinator.isSessionExempt(emitterId))
        assertTrue(emitterId in coordinator.state.value.sessionExemptIds)
        assertTrue(coordinator.state.value.incidents.first().restored)

        // Revoking the exemption removes it from exemptIds, clears restored, and returns false on repeat.
        assertTrue(coordinator.revokeSessionExempt(emitterId))
        assertFalse(coordinator.isSessionExempt(emitterId))
        assertFalse(emitterId in coordinator.state.value.sessionExemptIds)
        assertFalse(coordinator.state.value.incidents.first().restored)
        assertFalse(coordinator.revokeSessionExempt(emitterId))

        // Continued abusive emission can now be quarantined again during the same session.
        nowMs += 500L
        assertNull(coordinator.recordParticleEmission(emitterId, null, spriteCount = 340, maxParticles = 400))
        nowMs += 1_200L
        val reQuarantined = coordinator.recordParticleEmission(emitterId, null, spriteCount = 340, maxParticles = 400)
        assertNotNull(reQuarantined)
        assertTrue(store.state.value.isTemporary(emitterId))
    }

    @Test
    fun communicationFloodQuarantinesAcrossChannelsAndDropsSubsequentEventsSilently() {
        var nowMs = 50_000L
        val selfId = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { selfId },
            regionNameProvider = { "Sandbox Island" },
        )

        val dialogObj = UUID.randomUUID()
        val dialogOwner = UUID.randomUUID()
        repeat(9) {
            nowMs += 100L
            val d = coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.SCRIPT_DIALOG,
                sourceId = dialogObj,
                ownerId = dialogOwner,
                sourceName = "Vendor Bot #4",
                ownerName = "Griefer Resident",
                isObject = true,
            )
            assertFalse(d.blocked)
            assertNull(d.incident)
        }

        // 10th event within 2 seconds triggers quarantine.
        nowMs += 100L
        val triggered = coordinator.recordCommunicationEvent(
            channel = GriefGuardSpamChannel.SCRIPT_DIALOG,
            sourceId = dialogObj,
            ownerId = dialogOwner,
            sourceName = "Vendor Bot #4",
            ownerName = "Griefer Resident",
            isObject = true,
        )
        assertTrue(triggered.blocked)
        val triggeredIncident = triggered.incident
        assertNotNull(triggeredIncident)
        assertEquals(GriefGuardAnomalyKind.SCRIPT_DIALOG_FLOOD, triggeredIncident!!.reason)
        assertEquals(
            GriefGuardIncidentDetail.EventFlood(
                eventCount = 10,
                windowSeconds = 2L,
                channel = GriefGuardSpamChannel.SCRIPT_DIALOG,
            ),
            triggeredIncident.detail,
        )
        assertTrue(store.state.value.isTemporary(dialogObj))

        // Subsequent events from already-quarantined object are dropped silently with no duplicate incident.
        nowMs += 50L
        val followUp = coordinator.recordCommunicationEvent(
            channel = GriefGuardSpamChannel.SCRIPT_DIALOG,
            sourceId = dialogObj,
            ownerId = dialogOwner,
            sourceName = "Vendor Bot #4",
            isObject = true,
        )
        assertTrue(followUp.blocked)
        assertNull(followUp.incident)
        assertEquals(1, coordinator.state.value.incidents.size)

        // Restore unblocks and exempts the object for the rest of the session.
        assertTrue(coordinator.restoreIncident(dialogObj))
        assertFalse(coordinator.isQuarantined(dialogObj))
        assertTrue(coordinator.isSessionExempt(dialogObj))
        repeat(12) {
            nowMs += 50L
            val afterRestore = coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.SCRIPT_DIALOG,
                sourceId = dialogObj,
                ownerId = dialogOwner,
                sourceName = "Vendor Bot #4",
                isObject = true,
            )
            assertFalse(afterRestore.blocked)
        }
    }

    @Test
    fun newlineFloodQuarantinesAboveCapAndRespectsExactBoundary() {
        var nowMs = 60_000L
        val selfId = UUID.randomUUID()
        val spammerId = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { selfId },
            regionNameProvider = { "Welcome Hub" },
        )

        // Exactly 70 newlines is allowed (default cap = 70).
        val exactCapMessage = "\n".repeat(70)
        val okDecision = coordinator.recordCommunicationEvent(
            channel = GriefGuardSpamChannel.CHAT,
            sourceId = spammerId,
            sourceName = "Spammer Alt",
            isObject = false,
            messageText = exactCapMessage,
        )
        assertFalse(okDecision.blocked)
        assertNull(okDecision.incident)

        // 71 newlines exceeds cap -> immediate quarantine with NEWLINE_FLOOD.
        nowMs += 100L
        val bombDecision = coordinator.recordCommunicationEvent(
            channel = GriefGuardSpamChannel.CHAT,
            sourceId = spammerId,
            sourceName = "Spammer Alt",
            isObject = false,
            messageText = "\n".repeat(71),
        )
        assertTrue(bombDecision.blocked)
        val bombIncident = bombDecision.incident
        assertNotNull(bombIncident)
        assertEquals(GriefGuardAnomalyKind.NEWLINE_FLOOD, bombIncident!!.reason)
        assertEquals(
            GriefGuardIncidentDetail.NewlineFlood(newlineCount = 71, channel = GriefGuardSpamChannel.CHAT),
            bombIncident.detail,
        )
        assertEquals(AssetBlacklistType.AVATAR, bombIncident.targetType)
        assertTrue(store.state.value.isTemporary(spammerId))
    }

    @Test
    fun communicationAntiSpamExemptsSystemLindenSelfWornHudAndOwnObjectsUnlessOptedIn() {
        var nowMs = 70_000L
        val selfId = UUID.randomUUID()
        val lindenId = UUID.randomUUID()
        val hudId = UUID.randomUUID()
        val ownObjId = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { selfId },
        )

        val bomb = "\n".repeat(120)

        // System message, Linden, self avatar, worn HUD, and own object are exempt by default.
        assertFalse(
            coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.CHAT,
                sourceId = UUID.randomUUID(),
                isSystemMessage = true,
                messageText = bomb,
            ).blocked,
        )
        assertFalse(
            coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.CHAT,
                sourceId = lindenId,
                sourceName = "Governor Linden",
                isLinden = true,
                messageText = bomb,
            ).blocked,
        )
        assertFalse(
            coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.CHAT,
                sourceId = selfId,
                sourceName = "Self Resident",
                messageText = bomb,
            ).blocked,
        )
        assertFalse(
            coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.SCRIPT_DIALOG,
                sourceId = hudId,
                ownerId = selfId,
                isObject = true,
                isWornHud = true,
                messageText = bomb,
            ).blocked,
        )
        assertFalse(
            coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.CHAT,
                sourceId = ownObjId,
                ownerId = selfId,
                isObject = true,
                isWornHud = false,
                messageText = bomb,
            ).blocked,
        )
        assertTrue(coordinator.state.value.incidents.isEmpty())

        // Enabling includeOwnObjects (FSUseAntiSpamMine) enforces anti-spam on non-HUD own objects,
        // while still exempting worn HUDs.
        coordinator.updateAntiSpamConfig(
            coordinator.antiSpamConfig.copy(includeOwnObjects = true),
        )
        nowMs += 100L
        assertFalse(
            coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.CHAT,
                sourceId = hudId,
                ownerId = selfId,
                isObject = true,
                isWornHud = true,
                messageText = bomb,
            ).blocked,
        )
        val ownObjBlocked = coordinator.recordCommunicationEvent(
            channel = GriefGuardSpamChannel.CHAT,
            sourceId = ownObjId,
            ownerId = selfId,
            sourceName = "Own Noisy Object",
            isObject = true,
            isWornHud = false,
            messageText = bomb,
        )
        assertTrue(ownObjBlocked.blocked)
        assertNotNull(ownObjBlocked.incident)
    }

    @Test
    fun unblockAllTemporaryClearsSessionSpamQuarantinesAndPreservesPermanentPromotions() {
        var nowMs = 80_000L
        val tempSpammer = UUID.randomUUID()
        val permSpammer = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
        )

        val bomb = "\n".repeat(90)
        assertTrue(
            coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.IM,
                sourceId = tempSpammer,
                sourceName = "Temp Spammer",
                messageText = bomb,
            ).blocked,
        )
        nowMs += 50L
        assertTrue(
            coordinator.recordCommunicationEvent(
                channel = GriefGuardSpamChannel.IM,
                sourceId = permSpammer,
                sourceName = "Perm Spammer",
                messageText = bomb,
            ).blocked,
        )
        // Promote permSpammer to permanent.
        val _ = store.addPermanent(
            AssetBlacklistEntry(
                id = permSpammer,
                name = "Perm Spammer",
                type = AssetBlacklistType.AVATAR,
                regionName = "—",
                timestampMs = nowMs,
            ),
        )
        coordinator.markPromotedPermanent(permSpammer)

        val unblocked = coordinator.unblockAllTemporary()
        assertEquals(1, unblocked)
        assertFalse(coordinator.isQuarantined(tempSpammer))
        assertFalse(store.isBlacklisted(tempSpammer))
        assertTrue(coordinator.isQuarantined(permSpammer))
        assertTrue(store.state.value.isPermanent(permSpammer))
        assertEquals(0, coordinator.state.value.activeIncidentCount)
    }

    @Test
    fun visualStrobeQuarantinesOffendingObjectRespectsSelfAndHudAndUndoMarksSessionExempt() {
        var nowMs = 90_000L
        val selfId = UUID.randomUUID()
        val strobeObjId = UUID.randomUUID()
        val strobeOwnerId = UUID.randomUUID()
        val hudObjId = UUID.randomUUID()
        val store = AssetBlacklistStore()
        val coordinator = GriefGuardCoordinator(
            blacklistStore = store,
            clock = { nowMs },
            selfAvatarIdProvider = { selfId },
            regionNameProvider = { "Neon Club" },
            nameResolver = { if (it == strobeOwnerId) "Strobe Griefer" else null },
        )

        // Never quarantine self avatar or worn local HUD.
        assertNull(
            coordinator.recordVisualStrobe(
                objectId = selfId,
                ownerId = selfId,
                flashHz = 12f,
                isLocalHud = false,
                isSelfAttachment = false,
            ),
        )
        assertNull(
            coordinator.recordVisualStrobe(
                objectId = hudObjId,
                ownerId = selfId,
                flashHz = 12f,
                isLocalHud = true,
                isSelfAttachment = true,
            ),
        )
        assertTrue(store.state.value.isEmpty)

        // Below threshold (<= 3 Hz) never quarantines.
        assertNull(
            coordinator.recordVisualStrobe(
                objectId = strobeObjId,
                ownerId = strobeOwnerId,
                flashHz = 2.5f,
                objectName = "Slow Sign",
            ),
        )
        nowMs += 1_500L
        assertNull(
            coordinator.recordVisualStrobe(
                objectId = strobeObjId,
                ownerId = strobeOwnerId,
                flashHz = 2.5f,
                objectName = "Slow Sign",
            ),
        )
        assertFalse(store.isBlacklisted(strobeObjId))

        // First high-rate observation starts streak without immediate quarantine.
        assertNull(
            coordinator.recordVisualStrobe(
                objectId = strobeObjId,
                ownerId = strobeOwnerId,
                flashHz = 9.5f,
                objectName = "Strobe Cube",
                position = Vec3(64f, 64f, 22f),
            ),
        )
        assertFalse(store.isBlacklisted(strobeObjId))

        // Sustained > 3 Hz within windowMs triggers temporary quarantine.
        nowMs += coordinator.config.visualStrobeSustainedDurationMs + 100L
        val incident = coordinator.recordVisualStrobe(
            objectId = strobeObjId,
            ownerId = strobeOwnerId,
            flashHz = 9.5f,
            objectName = "Strobe Cube",
            position = Vec3(64f, 64f, 22f),
        )
        assertNotNull(incident)
        assertEquals(GriefGuardAnomalyKind.VISUAL_STROBE, incident!!.reason)
        val detail = incident.detail as GriefGuardIncidentDetail.VisualStrobe
        assertEquals(9.5f, detail.flashHz, 1e-4f)
        assertTrue(detail.sustainedMs >= coordinator.config.visualStrobeSustainedDurationMs)
        assertEquals(strobeObjId, incident.targetId)
        assertEquals("Strobe Griefer", incident.offenderName)
        assertTrue(store.state.value.isTemporary(strobeObjId))
        assertFalse(store.state.value.isPermanent(strobeObjId))

        // Undo / Restore unblocks and marks session-exempt so subsequent strobe frames do not re-quarantine.
        assertTrue(coordinator.restoreIncident(strobeObjId))
        assertFalse(store.isBlacklisted(strobeObjId))
        nowMs += 2_000L
        assertNull(
            coordinator.recordVisualStrobe(
                objectId = strobeObjId,
                ownerId = strobeOwnerId,
                flashHz = 12f,
                objectName = "Strobe Cube",
            ),
        )
        assertFalse(store.isBlacklisted(strobeObjId))
    }
}
