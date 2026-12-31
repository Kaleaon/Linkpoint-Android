package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AvatarComplexityTest {

    @Test
    fun evaluatePopulatesPerAttachmentBreakdownSortedDescendingAndSumsToTotalScore() {
        val avId = UUID.randomUUID()
        val avatar = SimObject(localId = 1L, fullId = avId, pcode = PCode.AVATAR)
        val hairFullId = UUID.randomUUID()
        val hairItemId = UUID.randomUUID()
        val coatFullId = UUID.randomUUID()
        val coatItemId = UUID.randomUUID()
        val watchFullId = UUID.randomUUID()
        val watchItemId = UUID.randomUUID()

        val watch = SimObject(
            localId = 10L,
            fullId = watchFullId,
            parentId = 1L,
            attachmentPoint = 21,
            attachItemId = watchItemId,
            pcode = PCode.PRIM,
        )
        val hair = SimObject(
            localId = 11L,
            fullId = hairFullId,
            parentId = 1L,
            attachmentPoint = 2,
            attachItemId = hairItemId,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )
        val coat = SimObject(
            localId = 12L,
            fullId = coatFullId,
            parentId = 1L,
            attachmentPoint = 9,
            attachItemId = coatItemId,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            hasFlexible = true,
        )

        val trianglesByLocalId = mapOf(
            10L to 120,
            11L to 12_000,
            12L to 6_000,
        )
        val namesByLocalId = mapOf(
            10L to "Smart Watch",
            11L to "Rigged Hair",
            12L to "Velvet Coat",
        )

        val report = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(watch, hair, coat),
            triangleLookup = { trianglesByLocalId[it.localId] ?: AvatarComplexity.defaultTriangleEstimate(it) },
            maxComplexity = 25_000,
            isSelf = true,
            nameLookup = { namesByLocalId[it.localId] },
        )

        assertFalse("Self avatar must never JellyDoll", report.isJellyDoll)
        assertEquals(3, report.attachments.size)
        assertEquals(listOf(11L, 12L, 10L), report.attachments.map { it.localId })
        assertTrue(report.attachments[0].score > report.attachments[1].score)
        assertTrue(report.attachments[1].score > report.attachments[2].score)
        assertEquals(
            report.score,
            AvatarComplexity.BASE_SYSTEM_AVATAR_COST + report.attachments.sumOf { it.score },
        )

        val heaviest = report.attachments[0]
        assertEquals(hairFullId, heaviest.fullId)
        assertEquals(hairItemId, heaviest.attachItemId)
        assertEquals("Rigged Hair", heaviest.displayName)
        assertEquals(2, heaviest.attachmentPoint)
        assertEquals(12_000, heaviest.triangleEstimate)
        assertTrue(heaviest.isMesh)

        val lightest = report.attachments[2]
        assertEquals(watchFullId, lightest.fullId)
        assertEquals(watchItemId, lightest.attachItemId)
        assertEquals("Smart Watch", lightest.displayName)
        assertEquals(21, lightest.attachmentPoint)
        assertEquals(120, lightest.triangleEstimate)
        assertFalse(lightest.isMesh)
    }

    @Test
    fun evaluateAggregatesLinkedChildPrimsIntoRootAttachmentEntry() {
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val rootItemId = UUID.randomUUID()
        val rootPrim = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = 1,
            attachItemId = rootItemId,
            pcode = PCode.PRIM,
        )
        val childMesh = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )
        val childPrim = SimObject(
            localId = 102L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
        )

        val report = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(rootPrim, childMesh, childPrim),
            triangleLookup = { obj ->
                when (obj.localId) {
                    100L -> 100
                    101L -> 4_000
                    else -> 200
                }
            },
            nameLookup = { if (it.localId == 100L) "Wing Linkset" else "Child" },
        )

        assertEquals(1, report.attachments.size)
        assertEquals(report.attachments.size, report.attachmentCount)
        val entry = report.attachments.single()
        assertEquals(100L, entry.localId)
        assertEquals(rootItemId, entry.attachItemId)
        assertEquals("Wing Linkset", entry.displayName)
        assertEquals(1, entry.attachmentPoint)
        assertEquals(4_300, entry.triangleEstimate)
        assertTrue("Linkset with a mesh child should be marked as mesh", entry.isMesh)
        assertEquals(
            report.score,
            AvatarComplexity.BASE_SYSTEM_AVATAR_COST + entry.score,
        )
    }

    @Test
    fun evaluateReportsLinksetAttachmentCountAcrossMultipleMultiPrimLinksets() {
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val rootA = SimObject(localId = 100L, fullId = UUID.randomUUID(), parentId = 1L, attachmentPoint = 1, pcode = PCode.PRIM)
        val childA1 = SimObject(localId = 101L, fullId = UUID.randomUUID(), parentId = 100L, pcode = PCode.PRIM)
        val childA2 = SimObject(localId = 102L, fullId = UUID.randomUUID(), parentId = 100L, pcode = PCode.PRIM)
        val rootB = SimObject(localId = 200L, fullId = UUID.randomUUID(), parentId = 1L, attachmentPoint = 2, pcode = PCode.PRIM)
        val childB1 = SimObject(localId = 201L, fullId = UUID.randomUUID(), parentId = 200L, pcode = PCode.PRIM)

        val report = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(rootA, childA1, childA2, rootB, childB1),
            triangleLookup = { 100 },
        )

        assertEquals(2, report.attachments.size)
        assertEquals(report.attachments.size, report.attachmentCount)
        assertEquals(2_400 + 500, report.triangleEstimate)
    }

    @Test
    fun reportDefaultsAttachmentsToEmptyListForBackwardsCompatibility() {
        val report = AvatarComplexityReport(
            avatarId = UUID.randomUUID(),
            localId = 42L,
            score = AvatarComplexity.BASE_SYSTEM_AVATAR_COST,
            attachmentCount = 0,
            triangleEstimate = 2_400,
            isJellyDoll = false,
        )
        assertTrue(report.attachments.isEmpty())
    }

    @Test
    fun evaluateAppliesHysteresisForAutoBystandersInDeadband() {
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val meshAttachment = SimObject(
            localId = 10L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )
        // Score = BASE_SYSTEM_AVATAR_COST (1,500) + (tris * 2.5f).toInt() + 150
        // With ceiling = 100,000, release margin = 85,000.
        // 37,000 tris -> 1,500 + 92,500 + 150 = 94,150 (inside [85,000, 100,000] deadband)
        // 40,000 tris -> 1,500 + 100,000 + 150 = 101,650 (> 100,000)
        // 33,000 tris -> 1,500 + 82,500 + 150 = 84,150 (< 85,000)
        val ceiling = 100_000

        val aboveCeiling = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 40_000 },
            maxComplexity = ceiling,
            wasJellyDolled = false,
        )
        assertTrue(aboveCeiling.score > ceiling)
        assertTrue("Score above ceiling must enter JellyDoll", aboveCeiling.isJellyDoll)

        val deadbandNotYetJelly = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 37_000 },
            maxComplexity = ceiling,
            wasJellyDolled = false,
        )
        assertTrue(deadbandNotYetJelly.score in 85_000..ceiling)
        assertFalse("Fresh bystander inside deadband below ceiling must stay full mesh", deadbandNotYetJelly.isJellyDoll)

        val deadbandWasJelly = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 37_000 },
            maxComplexity = ceiling,
            wasJellyDolled = true,
        )
        assertTrue("Previously JellyDolled bystander inside deadband must remain JellyDolled", deadbandWasJelly.isJellyDoll)

        val belowReleaseMargin = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 33_000 },
            maxComplexity = ceiling,
            wasJellyDolled = true,
        )
        assertTrue(belowReleaseMargin.score < 85_000)
        assertFalse("Bystander dropping below release margin must exit JellyDoll", belowReleaseMargin.isJellyDoll)
    }

    @Test
    fun evaluateHonorsImmediateExemptionsEvenWhenPreviouslyJellyDolled() {
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val meshAttachment = SimObject(
            localId = 10L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )
        val ceiling = 100_000

        val selfReport = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 50_000 },
            maxComplexity = ceiling,
            isSelf = true,
            wasJellyDolled = true,
        )
        assertFalse("isSelf must never be JellyDolled", selfReport.isJellyDoll)

        val alwaysRenderReport = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 50_000 },
            maxComplexity = ceiling,
            override = AvatarRenderOverride.ALWAYS_RENDER,
            wasJellyDolled = true,
        )
        assertFalse("ALWAYS_RENDER must release JellyDoll immediately", alwaysRenderReport.isJellyDoll)

        val alwaysJellyReport = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 1_000 },
            maxComplexity = ceiling,
            override = AvatarRenderOverride.ALWAYS_JELLYDOLL,
            wasJellyDolled = false,
        )
        assertTrue("ALWAYS_JELLYDOLL must JellyDoll regardless of low score", alwaysJellyReport.isJellyDoll)

        val unlimitedReport = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 50_000 },
            maxComplexity = 0,
            wasJellyDolled = true,
        )
        assertFalse("Unlimited (0) ceiling must release JellyDoll immediately", unlimitedReport.isJellyDoll)
    }

    @Test
    fun classifySeverityAndIsHeavyCoverAllTiersUnlimitedCeilingAndCrasherSpikes() {
        val avId = UUID.randomUUID()
        val maxArc = 100_000

        val low = AvatarComplexityReport(avId, 1L, score = 40_000, attachmentCount = 2, triangleEstimate = 10_000, isJellyDoll = false)
        assertEquals(AvatarComplexitySeverity.LOW, AvatarComplexity.classifySeverity(low, maxArc))
        assertFalse(AvatarComplexity.isHeavy(low, maxArc))

        val nearLimit = AvatarComplexityReport(avId, 1L, score = 75_000, attachmentCount = 4, triangleEstimate = 25_000, isJellyDoll = false)
        assertEquals(AvatarComplexitySeverity.NEAR_LIMIT, AvatarComplexity.classifySeverity(nearLimit, maxArc))
        assertFalse(AvatarComplexity.isHeavy(nearLimit, maxArc))

        val overLimit = AvatarComplexityReport(avId, 1L, score = 120_000, attachmentCount = 6, triangleEstimate = 45_000, isJellyDoll = false)
        assertEquals(AvatarComplexitySeverity.OVER_LIMIT, AvatarComplexity.classifySeverity(overLimit, maxArc))
        assertTrue(AvatarComplexity.isHeavy(overLimit, maxArc))

        val jellyDoll = AvatarComplexityReport(avId, 1L, score = 30_000, attachmentCount = 1, triangleEstimate = 5_000, isJellyDoll = true)
        assertEquals(AvatarComplexitySeverity.JELLYDOLL, AvatarComplexity.classifySeverity(jellyDoll, maxArc))
        assertFalse(AvatarComplexity.isHeavy(jellyDoll, maxArc))

        val crasherUnderCeiling = AvatarComplexityReport(
            avId,
            1L,
            score = 50_000,
            attachmentCount = 3,
            triangleEstimate = 20_000,
            isJellyDoll = false,
            isCrasherSpike = true,
        )
        assertEquals(AvatarComplexitySeverity.OVER_LIMIT, AvatarComplexity.classifySeverity(crasherUnderCeiling, maxArc))
        assertTrue(AvatarComplexity.isHeavy(crasherUnderCeiling, maxArc))

        // Unlimited ceiling (0): high score is LOW unless crasher spike or JellyDoll.
        assertEquals(AvatarComplexitySeverity.LOW, AvatarComplexity.classifySeverity(overLimit, maxComplexity = 0))
        assertFalse(AvatarComplexity.isHeavy(overLimit, maxComplexity = 0))
        assertEquals(AvatarComplexitySeverity.OVER_LIMIT, AvatarComplexity.classifySeverity(crasherUnderCeiling, maxComplexity = 0))
        assertTrue(AvatarComplexity.isHeavy(crasherUnderCeiling, maxComplexity = 0))
        assertEquals(AvatarComplexitySeverity.JELLYDOLL, AvatarComplexity.classifySeverity(jellyDoll, maxComplexity = 0))
    }

    @Test
    fun evaluateEnforcesAlwaysShowFriendsPrecedenceBelowSafetyAndExplicitOverrides() {
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val meshAttachment = SimObject(
            localId = 10L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )
        val ceiling = 100_000

        // Above ceiling (45,000 tris -> 114,150 ARC), friend with alwaysShowFriends=false -> JellyDoll.
        val friendDisabled = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 45_000 },
            maxComplexity = ceiling,
            isFriend = true,
            alwaysShowFriends = false,
        )
        assertTrue("Friend above ceiling must JellyDoll when alwaysShowFriends is false", friendDisabled.isJellyDoll)

        // Friend with alwaysShowFriends=true -> full detail immediately, even when previously JellyDolled.
        val friendEnabled = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 45_000 },
            maxComplexity = ceiling,
            isFriend = true,
            alwaysShowFriends = true,
            wasJellyDolled = true,
        )
        assertFalse("Friend must render fully when alwaysShowFriends is true", friendEnabled.isJellyDoll)

        // Stranger with alwaysShowFriends=true -> still JellyDolled.
        val stranger = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 45_000 },
            maxComplexity = ceiling,
            isFriend = false,
            alwaysShowFriends = true,
        )
        assertTrue("Non-friend must remain JellyDolled when alwaysShowFriends is true", stranger.isJellyDoll)

        // Explicit ALWAYS_JELLYDOLL overrides alwaysShowFriends=true.
        val friendExplicitJelly = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 1_000 },
            maxComplexity = ceiling,
            override = AvatarRenderOverride.ALWAYS_JELLYDOLL,
            isFriend = true,
            alwaysShowFriends = true,
        )
        assertTrue("Explicit ALWAYS_JELLYDOLL must override alwaysShowFriends", friendExplicitJelly.isJellyDoll)

        // forceJellyDoll (Grief Panic Shield) overrides alwaysShowFriends=true.
        val friendPanicShield = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 1_000 },
            maxComplexity = ceiling,
            forceJellyDoll = true,
            isFriend = true,
            alwaysShowFriends = true,
        )
        assertTrue("forceJellyDoll must override alwaysShowFriends", friendPanicShield.isJellyDoll)

        // Crasher spike overrides alwaysShowFriends=true.
        val friendCrasherSpike = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 150_000 },
            maxComplexity = ceiling,
            crasherComplexityThreshold = 350_000,
            isFriend = true,
            alwaysShowFriends = true,
        )
        assertTrue(friendCrasherSpike.isCrasherSpike)
        assertTrue("Crasher spike must override alwaysShowFriends", friendCrasherSpike.isJellyDoll)
    }

    @Test
    fun evaluateEnforcesBoundedExemptMaxComplexityWithReleaseHysteresis() {
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val meshAttachment = SimObject(
            localId = 10L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = 2,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )
        val baseCeiling = 35_000
        val exemptCeiling = 100_000

        // ~76,650 ARC (30,000 tris): above base 35k, below exempt 100k -> exempt friend & ALWAYS_RENDER stay non-JellyDoll.
        val friendWithinExempt = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 30_000 },
            maxComplexity = baseCeiling,
            isFriend = true,
            alwaysShowFriends = true,
            exemptMaxComplexity = exemptCeiling,
        )
        assertTrue(friendWithinExempt.score in (baseCeiling + 1)..exemptCeiling)
        assertFalse("Friend within exemptMaxComplexity must not JellyDoll", friendWithinExempt.isJellyDoll)

        val alwaysRenderWithinExempt = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 30_000 },
            maxComplexity = baseCeiling,
            override = AvatarRenderOverride.ALWAYS_RENDER,
            exemptMaxComplexity = exemptCeiling,
        )
        assertFalse("ALWAYS_RENDER within exemptMaxComplexity must not JellyDoll", alwaysRenderWithinExempt.isJellyDoll)

        // ~114,150 ARC (45,000 tris): above exempt 100k -> both friend and ALWAYS_RENDER demote to JellyDoll.
        val friendOverExempt = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 45_000 },
            maxComplexity = baseCeiling,
            isFriend = true,
            alwaysShowFriends = true,
            exemptMaxComplexity = exemptCeiling,
        )
        assertTrue(friendOverExempt.score > exemptCeiling)
        assertTrue("Friend above exemptMaxComplexity must JellyDoll", friendOverExempt.isJellyDoll)

        val alwaysRenderOverExempt = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 45_000 },
            maxComplexity = baseCeiling,
            override = AvatarRenderOverride.ALWAYS_RENDER,
            exemptMaxComplexity = exemptCeiling,
        )
        assertTrue("ALWAYS_RENDER above exemptMaxComplexity must JellyDoll", alwaysRenderOverExempt.isJellyDoll)

        // Hysteresis deadband: release margin is 85% of 100k = 85,000.
        // 36,000 tris -> 91,650 ARC (between 85k and 100k): stays JellyDoll when wasJellyDolled=true.
        val deadbandStillJelly = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 36_000 },
            maxComplexity = baseCeiling,
            isFriend = true,
            alwaysShowFriends = true,
            wasJellyDolled = true,
            exemptMaxComplexity = exemptCeiling,
        )
        assertTrue(deadbandStillJelly.score in 85_000..exemptCeiling)
        assertTrue("Exempt avatar in hysteresis deadband must remain JellyDoll", deadbandStillJelly.isJellyDoll)

        // 30,000 tris -> 76,650 ARC (< 85,000): cleanly releases when wasJellyDolled=true.
        val belowReleaseMargin = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 30_000 },
            maxComplexity = baseCeiling,
            isFriend = true,
            alwaysShowFriends = true,
            wasJellyDolled = true,
            exemptMaxComplexity = exemptCeiling,
        )
        assertTrue(belowReleaseMargin.score < 85_000)
        assertFalse("Exempt avatar below release margin must release from JellyDoll", belowReleaseMargin.isJellyDoll)

        // exemptMaxComplexity = 0 (unrestricted) preserves full detail above 100k (below crasher spike).
        val unrestrictedExempt = AvatarComplexity.evaluate(
            avatar = avatar,
            bodyAttachments = listOf(meshAttachment),
            triangleLookup = { 45_000 },
            maxComplexity = baseCeiling,
            override = AvatarRenderOverride.ALWAYS_RENDER,
            wasJellyDolled = true,
            exemptMaxComplexity = 0,
        )
        assertFalse("Unrestricted exemptMaxComplexity=0 must not JellyDoll below crasher spike", unrestrictedExempt.isJellyDoll)
    }
}
