package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SharedAvatarQualityPolicyTest {
    private fun budgetFor(tier: AdaptiveFrameGovernor.BudgetTier): AdaptiveFrameGovernor.BudgetSnapshot {
        val base = AdaptiveFrameGovernor().currentSnapshot
        return when (tier) {
            AdaptiveFrameGovernor.BudgetTier.FULL -> base

            AdaptiveFrameGovernor.BudgetTier.BALANCED -> base.copy(
                tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                lodScaleMultiplier = 0.84f,
                crowdCapScale = 0.75f,
                allowSecondaryMaterialMaps = true,
                maxAttachmentsPerAvatarCeiling = RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
                maxAvatarLodFactorCeiling = RenderTierPolicy.UNRESTRICTED_MAX_AVATAR_LOD_FACTOR,
            )

            AdaptiveFrameGovernor.BudgetTier.CONSERVE -> base.copy(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                lodScaleMultiplier = 0.68f,
                crowdCapScale = 0.50f,
                allowSecondaryMaterialMaps = false,
                maxAttachmentsPerAvatarCeiling = RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR,
                maxAvatarLodFactorCeiling = RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR,
            )
        }
    }

    @Test
    fun matchWorldAndAutoFollowWorldSettingsOnStandardTier() {
        val res = SharedAvatarQualityPolicy.resolve(
            worldLodFactor = 1.5f,
            worldPbrMaterialsEnabled = true,
            worldDrawDistanceMeters = 128f,
            avatarLodFactorOverride = RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.MATCH_WORLD,
            avatarDrawDistanceOverrideMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
            userMaxAttachmentsPerAvatar = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
            rlvaMaxAvatarDistanceMeters = null,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            budget = budgetFor(AdaptiveFrameGovernor.BudgetTier.FULL),
        )
        assertEquals(1.5f, res.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(res.avatarPbrEnabled)
        assertTrue(res.allowAvatarSecondaryMaps)
        assertNull(res.effectiveAvatarDrawDistanceMeters)
        assertEquals(RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR, res.effectiveMaxAttachmentsPerAvatar)
        assertFalse(res.clampedBySafetyCeiling)
    }

    @Test
    fun pbrModesDecoupleFromWorldPbrAndRespectBaseColorOnly() {
        val baseOnly = SharedAvatarQualityPolicy.resolve(
            worldLodFactor = 1.0f,
            worldPbrMaterialsEnabled = false,
            worldDrawDistanceMeters = 128f,
            avatarLodFactorOverride = 2.0f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
            avatarDrawDistanceOverrideMeters = 64f,
            userMaxAttachmentsPerAvatar = 20,
            rlvaMaxAvatarDistanceMeters = null,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            budget = budgetFor(AdaptiveFrameGovernor.BudgetTier.FULL),
        )
        assertEquals(2.0f, baseOnly.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(baseOnly.avatarPbrEnabled)
        assertFalse(baseOnly.allowAvatarSecondaryMaps)
        assertEquals(64f, baseOnly.effectiveAvatarDrawDistanceMeters!!, 1e-4f)
        assertEquals(20, baseOnly.effectiveMaxAttachmentsPerAvatar)
        assertFalse(baseOnly.clampedBySafetyCeiling)

        val off = SharedAvatarQualityPolicy.resolve(
            worldLodFactor = 1.0f,
            worldPbrMaterialsEnabled = true,
            worldDrawDistanceMeters = 128f,
            avatarLodFactorOverride = 0f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.OFF,
            avatarDrawDistanceOverrideMeters = 0f,
            userMaxAttachmentsPerAvatar = -1,
            rlvaMaxAvatarDistanceMeters = null,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            budget = budgetFor(AdaptiveFrameGovernor.BudgetTier.FULL),
        )
        assertFalse(off.avatarPbrEnabled)
        assertFalse(off.allowAvatarSecondaryMaps)
    }

    @Test
    fun avatarDrawDistanceIntersectsWorldDrawAndRlvaRestriction() {
        val clampedByWorld = SharedAvatarQualityPolicy.resolve(
            worldLodFactor = 1.0f,
            worldPbrMaterialsEnabled = true,
            worldDrawDistanceMeters = 64f,
            avatarLodFactorOverride = 0f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.MATCH_WORLD,
            avatarDrawDistanceOverrideMeters = 128f,
            userMaxAttachmentsPerAvatar = -1,
            rlvaMaxAvatarDistanceMeters = null,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            budget = budgetFor(AdaptiveFrameGovernor.BudgetTier.FULL),
        )
        assertEquals(64f, clampedByWorld.effectiveAvatarDrawDistanceMeters!!, 1e-4f)

        val clampedByRlva = SharedAvatarQualityPolicy.resolve(
            worldLodFactor = 1.0f,
            worldPbrMaterialsEnabled = true,
            worldDrawDistanceMeters = 256f,
            avatarLodFactorOverride = 0f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.MATCH_WORLD,
            avatarDrawDistanceOverrideMeters = 96f,
            userMaxAttachmentsPerAvatar = -1,
            rlvaMaxAvatarDistanceMeters = 24f,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            budget = budgetFor(AdaptiveFrameGovernor.BudgetTier.FULL),
        )
        assertEquals(24f, clampedByRlva.effectiveAvatarDrawDistanceMeters!!, 1e-4f)
    }

    @Test
    fun conserveBudgetAndConstrainedTierAlwaysClampUserOverrides() {
        val conserve = SharedAvatarQualityPolicy.resolve(
            worldLodFactor = 2.0f,
            worldPbrMaterialsEnabled = true,
            worldDrawDistanceMeters = 256f,
            avatarLodFactorOverride = 4.0f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
            avatarDrawDistanceOverrideMeters = 128f,
            userMaxAttachmentsPerAvatar = RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED,
            rlvaMaxAvatarDistanceMeters = null,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            budget = budgetFor(AdaptiveFrameGovernor.BudgetTier.CONSERVE),
        )
        assertEquals(RenderTierPolicy.CONSERVE_MAX_AVATAR_LOD_FACTOR, conserve.effectiveAvatarLodFactor, 1e-4f)
        assertTrue(conserve.avatarPbrEnabled)
        assertFalse(conserve.allowAvatarSecondaryMaps)
        assertEquals(RenderTierPolicy.CONSERVE_MAX_ATTACHMENTS_PER_AVATAR, conserve.effectiveMaxAttachmentsPerAvatar)
        assertTrue(conserve.clampedBySafetyCeiling)

        val constrained = SharedAvatarQualityPolicy.resolve(
            worldLodFactor = 1.0f,
            worldPbrMaterialsEnabled = true,
            worldDrawDistanceMeters = 128f,
            avatarLodFactorOverride = 3.0f,
            avatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
            avatarDrawDistanceOverrideMeters = 0f,
            userMaxAttachmentsPerAvatar = 40,
            rlvaMaxAvatarDistanceMeters = null,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED),
            budget = budgetFor(AdaptiveFrameGovernor.BudgetTier.FULL),
        )
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_AVATAR_LOD_FACTOR, constrained.effectiveAvatarLodFactor, 1e-4f)
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_ATTACHMENTS_PER_AVATAR, constrained.effectiveMaxAttachmentsPerAvatar)
        assertTrue(constrained.clampedBySafetyCeiling)
    }

    private fun makeAvatar(localId: Long, fullId: UUID, pos: Vec3): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = 0L,
        pcode = PCode.AVATAR,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 1.8f),
        params = PrimParams(),
    )

    private fun makeAttachment(localId: Long, ownerId: Long, scale: Float): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = ownerId,
        pcode = PCode.PRIM,
        position = Vec3.ZERO,
        rotation = Quat.IDENTITY,
        scale = Vec3(scale, scale, scale),
        params = PrimParams(),
        attachmentPoint = 2,
    )

    @Test
    fun sceneCullerAttachmentCapPrioritizesRiggedAndLargeAndExemptsSelfAndFriendsWithParity() {
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()

        val selfAv = makeAvatar(1L, selfId, Vec3(128f, 128f, 25f))
        val friendAv = makeAvatar(2L, friendId, Vec3(130f, 128f, 25f))
        val strangerAv = makeAvatar(3L, strangerId, Vec3(132f, 128f, 25f))

        val allObjects = ArrayList<SimObject>().apply {
            add(selfAv)
            add(friendAv)
            add(strangerAv)
            // 5 self attachments (must all survive)
            for (i in 1..5) add(makeAttachment(100L + i, selfAv.localId, 0.5f))
            // 5 friend attachments (survive iff alwaysShowFriends = true)
            for (i in 1..5) add(makeAttachment(200L + i, friendAv.localId, 0.5f))
            // 5 stranger attachments:
            // 301: unrigged, huge (scale 2.0)
            // 302: rigged, small (scale 0.2) -> priority #1 (rigged)
            // 303: rigged, tiny (scale 0.1)  -> priority #2 (rigged)
            // 304: unrigged, medium (scale 1.0)
            // 305: unrigged, small (scale 0.3)
            add(makeAttachment(301L, strangerAv.localId, 2.0f))
            add(makeAttachment(302L, strangerAv.localId, 0.2f))
            add(makeAttachment(303L, strangerAv.localId, 0.1f))
            add(makeAttachment(304L, strangerAv.localId, 1.0f))
            add(makeAttachment(305L, strangerAv.localId, 0.3f))
        }
        val scene = SceneStore().apply {
            for (o in allObjects) putForTest(o)
        }
        val riggedIds = setOf(302L, 303L)
        val filter = RenderDebugFilter()

        fun runBoth(alwaysShowFriends: Boolean): Pair<Set<Long>, Set<Long>> {
            val unindexed = SharedSceneCuller.collectCandidates(
                all = allObjects,
                scene = scene,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filter,
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                friendAvatarIds = setOf(friendId),
                maxAttachmentsPerAvatar = 3,
                isRiggedAttachment = { it.localId in riggedIds },
                alwaysShowFriends = alwaysShowFriends,
            )
            val indexed = SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filter,
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                friendAvatarIds = setOf(friendId),
                maxAttachmentsPerAvatar = 3,
                isRiggedAttachment = { it.localId in riggedIds },
                alwaysShowFriends = alwaysShowFriends,
            )
            return unindexed.candidates.map { it.obj.localId }.toSet() to
                indexed.candidates.map { it.obj.localId }.toSet()
        }

        val (unindexedExempt, indexedExempt) = runBoth(alwaysShowFriends = true)
        assertEquals(unindexedExempt, indexedExempt)
        // Self keeps all 5.
        for (i in 1..5) assertTrue(100L + i in indexedExempt)
        // Friend keeps all 5 when alwaysShowFriends = true.
        for (i in 1..5) assertTrue(200L + i in indexedExempt)
        // Stranger keeps top 3: rigged 302, rigged 303, largest unrigged 301.
        assertEquals(setOf(301L, 302L, 303L), indexedExempt.filter { it in 301L..305L }.toSet())

        val (unindexedCappedFriend, indexedCappedFriend) = runBoth(alwaysShowFriends = false)
        assertEquals(unindexedCappedFriend, indexedCappedFriend)
        assertEquals(3, indexedCappedFriend.count { it in 201L..205L })
    }
}
