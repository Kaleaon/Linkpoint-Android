package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GroupRosterModerationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun buildGroupRosterParticipantsMergesSilentLiveMembersAndSortsModeratorsFirst() {
        val groupId = UUID.randomUUID()
        val selfId = UUID.randomUUID()
        val modId = UUID.randomUUID()
        val silentId = UUID.randomUUID()
        val pastSpeakerId = UUID.randomUUID()

        val liveParticipants = mapOf(
            selfId to GroupSessionParticipant(selfId, "Avery Vance", isModerator = true),
            modId to GroupSessionParticipant(modId, "Kira Solis", isModerator = true),
            silentId to GroupSessionParticipant(silentId, "—", isModerator = false, isTextMuted = true),
        )
        val lines = listOf(
            GroupChatEntry(
                id = 1L,
                groupId = groupId,
                fromId = pastSpeakerId,
                fromName = "Aaron Past",
                text = "Earlier message",
                timestampMs = 1_000L,
            ),
        )
        val knownNames = mapOf(silentId to "Devon Park")

        val roster = buildGroupRosterParticipants(
            lines = lines,
            friends = emptyList(),
            nearby = listOf(NearbyAvatar(id = silentId, name = "Devon Park", x = 10, y = 10, z = 25, distance = 8.0)),
            contacts = emptyList(),
            mutedIds = emptySet(),
            selfId = selfId,
            liveParticipants = liveParticipants,
            knownNames = knownNames,
        )

        assertEquals(4, roster.size)
        // Moderators first, alphabetically: Avery Vance, Kira Solis
        assertEquals(selfId, roster[0].id)
        assertTrue(roster[0].isModerator)
        assertEquals(modId, roster[1].id)
        assertTrue(roster[1].isModerator)
        // Next: live silent member resolved via knownNames
        assertEquals(silentId, roster[2].id)
        assertEquals("Devon Park", roster[2].name)
        assertTrue(roster[2].isLiveSessionMember)
        assertEquals(0, roster[2].messageCount)
        assertTrue(roster[2].isTextMuted)
        // Finally: offline past speaker
        assertEquals(pastSpeakerId, roster[3].id)
        assertFalse(roster[3].isLiveSessionMember)
    }

    @Test
    fun moderatorRosterSupportsFiltersInlineMuteTogglesOverflowMenuAndProtectsSelf() {
        val selfId = UUID.randomUUID()
        val modId = UUID.randomUUID()
        val textMutedId = UUID.randomUUID()
        val voiceMutedId = UUID.randomUUID()
        val silentId = UUID.randomUUID()

        val participants = listOf(
            GroupRosterParticipant(
                id = selfId,
                name = "Avery Vance",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = true,
                messageCount = 1,
                isModerator = true,
                isLiveSessionMember = true,
            ),
            GroupRosterParticipant(
                id = modId,
                name = "Kira Solis",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 2,
                isModerator = true,
                isLiveSessionMember = true,
            ),
            GroupRosterParticipant(
                id = textMutedId,
                name = "Marcus Thorne",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 1,
                isTextMuted = true,
                isLiveSessionMember = true,
            ),
            GroupRosterParticipant(
                id = voiceMutedId,
                name = "Nadia Chen",
                isOnline = true,
                isNearby = true,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 1,
                isVoiceMuted = true,
                isLiveSessionMember = true,
            ),
            GroupRosterParticipant(
                id = silentId,
                name = "Devon Park",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 0,
                isLiveSessionMember = true,
            ),
        )

        val muteCalls = mutableListOf<Triple<UUID, Boolean, Boolean>>()
        val blockCalls = mutableListOf<Triple<UUID, String, Boolean>>()
        val profileCalls = mutableListOf<Pair<UUID, String>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupRosterPanel(
                    groupName = "Builders Guild",
                    participants = participants,
                    onClose = {},
                    onOpenProfile = { id, name -> profileCalls += id to name },
                    onToggleBlock = { id, name, blocked -> blockCalls += Triple(id, name, blocked) },
                    canModerate = true,
                    onToggleGroupMute = { id, textMuted, voiceMuted ->
                        muteCalls += Triple(id, textMuted, voiceMuted)
                    },
                )
            }
        }

        // All 5 participants visible initially, including silent member (scroll list for 5th row)
        val _ = composeRule.onNodeWithTag("group_roster_row_$selfId").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Text muted · Online").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_list")
            .performScrollToNode(hasTestTag("group_roster_row_$silentId"))
        val _ = composeRule.onNodeWithTag("group_roster_row_$silentId").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Silent in session · Online").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Voice muted · Nearby").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_list")
            .performScrollToNode(hasTestTag("group_roster_row_$selfId"))

        // Self row exposes profile only, never mute or block
        val _ = composeRule.onNodeWithTag("group_roster_profile_$selfId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_roster_mute_text_$selfId").assertDoesNotExist()
        composeRule.onNodeWithTag("group_roster_mute_voice_$selfId").assertDoesNotExist()
        composeRule.onNodeWithTag("group_roster_more_$selfId").assertDoesNotExist()

        // Touch target >= 48dp on inline moderator mute toggles (scroll rows back into composition)
        val _ = composeRule.onNodeWithTag("group_roster_list")
            .performScrollToNode(hasTestTag("group_roster_row_$voiceMutedId"))
        val _ = composeRule.onNodeWithTag("group_roster_list")
            .performScrollToNode(hasTestTag("group_roster_row_$textMutedId"))
        val _ = composeRule.onNodeWithTag("group_roster_mute_text_$textMutedId")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("group_roster_mute_voice_$voiceMutedId")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Tapping text mute unmutes Marcus (was textMuted=true, voiceMuted=false)
        val _ = composeRule.onNodeWithTag("group_roster_mute_text_$textMutedId").performClick()
        assertEquals(listOf(Triple(textMutedId, false, false)), muteCalls)

        // Tapping voice mute mutes Kira (was textMuted=false, voiceMuted=false)
        val _ = composeRule.onNodeWithTag("group_roster_list")
            .performScrollToNode(hasTestTag("group_roster_row_$modId"))
        val _ = composeRule.onNodeWithTag("group_roster_mute_voice_$modId").performClick()
        assertEquals(Triple(modId, false, true), muteCalls.last())

        // Overflow profile and personal Block actions remain distinct from moderation.
        val _ = composeRule.onNodeWithTag("group_roster_more_$modId").performClick()
        val _ = composeRule.onNodeWithTag("group_roster_profile_$modId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf(modId to "Kira Solis"), profileCalls)
        val _ = composeRule.onNodeWithTag("group_roster_more_$modId").performClick()
        val _ = composeRule.onNodeWithTag("group_roster_block_$modId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf(Triple(modId, "Kira Solis", false)), blockCalls)

        // Moderators filter chip narrows to moderators only
        val _ = composeRule.onNodeWithTag("group_roster_filter_moderators").performClick()
        val _ = composeRule.onNodeWithTag("group_roster_row_$selfId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_row_$modId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_roster_row_$silentId").assertDoesNotExist()

        // Muted filter chip narrows to muted participants only
        val _ = composeRule.onNodeWithTag("group_roster_filter_muted").performClick()
        val _ = composeRule.onNodeWithTag("group_roster_row_$textMutedId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_row_$voiceMutedId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_roster_row_$modId").assertDoesNotExist()
    }

    @Test
    fun nonModeratorSeesLiveStatusWithoutGroupModerationButtonsAndKeepsPersonalActions() {
        val targetId = UUID.randomUUID()
        val participants = listOf(
            GroupRosterParticipant(
                id = targetId,
                name = "Marcus Thorne",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 1,
                isModerator = true,
                isTextMuted = true,
                isLiveSessionMember = true,
            ),
        )
        var openedProfile: Pair<UUID, String>? = null
        var toggledBlock: Triple<UUID, String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupRosterPanel(
                    groupName = "Builders Guild",
                    participants = participants,
                    onClose = {},
                    onOpenProfile = { id, name -> openedProfile = id to name },
                    onToggleBlock = { id, name, blocked -> toggledBlock = Triple(id, name, blocked) },
                    canModerate = false,
                )
            }
        }

        val _ = composeRule.onNodeWithText("Moderator · Text muted · Online").assertIsDisplayed()
        composeRule.onNodeWithTag("group_roster_mute_text_$targetId").assertDoesNotExist()
        composeRule.onNodeWithTag("group_roster_mute_voice_$targetId").assertDoesNotExist()
        composeRule.onNodeWithTag("group_roster_more_$targetId").assertDoesNotExist()

        val profileAction = composeRule.onNodeWithTag("group_roster_profile_$targetId")
        val blockAction = composeRule.onNodeWithTag("group_roster_block_$targetId")
        val _ = profileAction.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        val _ = blockAction.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(targetId to "Marcus Thorne", openedProfile)
        assertEquals(Triple(targetId, "Marcus Thorne", false), toggledBlock)
    }

    @Test
    fun moderationErrorBannerDisplaysAndDismissesCleanly() {
        var errorMessage by mutableStateOf<String?>("The simulator rejected the group mute update.")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupRosterPanel(
                    groupName = "Builders Guild",
                    participants = emptyList(),
                    onClose = {},
                    onOpenProfile = { _, _ -> },
                    onToggleBlock = { _, _, _ -> },
                    canModerate = true,
                    moderationError = errorMessage,
                    onDismissError = { errorMessage = null },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("group_roster_error_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("The simulator rejected the group mute update.").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_error_dismiss").performClick()
        composeRule.onNodeWithTag("group_roster_error_banner").assertDoesNotExist()
    }

    // Mirror c1170 / iOS s2101: eject success is a neutral polite
    // status banner (tag matches the iOS identifier), dismissible,
    // with no bottom action; failure stays on the error banner.
    @Test
    fun ejectStatusBannerDisplaysAndDismissesCleanly() {
        var statusMessage by mutableStateOf<String?>("Ejected Marcus Thorne from the group.")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupRosterPanel(
                    groupName = "Builders Guild",
                    participants = emptyList(),
                    onClose = {},
                    onOpenProfile = { _, _ -> },
                    onToggleBlock = { _, _, _ -> },
                    canModerate = true,
                    moderationStatus = statusMessage,
                    onDismissStatus = { statusMessage = null },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("group_roster_eject_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ejected Marcus Thorne from the group.").assertIsDisplayed()
        composeRule.onNodeWithTag("group_roster_error_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_roster_status_dismiss").performClick()
        composeRule.onNodeWithTag("group_roster_eject_status_banner").assertDoesNotExist()
    }

    @Test
    fun buildGroupRosterParticipantsMapsRoleTitlesOwnerFlagsAndActiveVoiceState() {
        val ownerId = UUID.randomUUID()
        val officerId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val unknownRoleId = UUID.randomUUID()

        val liveParticipants = mapOf(
            ownerId to GroupSessionParticipant(ownerId, "Avery Vance", isModerator = true),
            officerId to GroupSessionParticipant(officerId, "Kira Solis", isModerator = true),
            memberId to GroupSessionParticipant(memberId, "Marcus Thorne", isModerator = false),
            unknownRoleId to GroupSessionParticipant(unknownRoleId, "Devon Park", isModerator = false),
        )
        val groupMembers = listOf(
            GroupMember(
                agentId = ownerId,
                contribution = 0,
                onlineStatus = "Online",
                agentPowers = 0L,
                title = "  Founder  ",
                isOwner = true,
            ),
            GroupMember(
                agentId = officerId,
                contribution = 0,
                onlineStatus = "Online",
                agentPowers = 0L,
                title = "Officer",
                isOwner = false,
            ),
            GroupMember(
                agentId = memberId,
                contribution = 0,
                onlineStatus = "Online",
                agentPowers = 0L,
                title = "—",
                isOwner = false,
            ),
        )
        val voiceParticipants = mapOf(
            officerId to VoiceParticipant(agentId = officerId, level = 0.8f, speaking = true),
            memberId to VoiceParticipant(agentId = memberId, level = 0.0f, speaking = false),
        )

        val roster = buildGroupRosterParticipants(
            lines = emptyList(),
            friends = emptyList(),
            nearby = emptyList(),
            contacts = emptyList(),
            mutedIds = emptySet(),
            selfId = ownerId,
            liveParticipants = liveParticipants,
            groupMembers = groupMembers,
            voiceParticipants = voiceParticipants,
        ).associateBy { it.id }

        val owner = roster.getValue(ownerId)
        assertEquals("Founder", owner.roleTitle)
        assertTrue(owner.isOwner)
        assertFalse(owner.isVoiceSpeaking)

        val officer = roster.getValue(officerId)
        assertEquals("Officer", officer.roleTitle)
        assertFalse(officer.isOwner)
        assertTrue(officer.isVoiceSpeaking)

        val member = roster.getValue(memberId)
        assertNull(member.roleTitle)
        assertFalse(member.isOwner)
        assertFalse(member.isVoiceSpeaking)

        val unknownRole = roster.getValue(unknownRoleId)
        assertNull(unknownRole.roleTitle)
        assertFalse(unknownRole.isOwner)
        assertFalse(unknownRole.isVoiceSpeaking)
    }

    @Test
    fun rosterRendersRoleBadgesVoicePillAndOfficerGatedEjectProtectingSelfAndOwners() {
        val selfId = UUID.randomUUID()
        val otherOwnerId = UUID.randomUUID()
        val speakingOfficerId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val pendingEjectMemberId = UUID.randomUUID()

        val participants = listOf(
            GroupRosterParticipant(
                id = selfId,
                name = "Avery Vance",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = true,
                messageCount = 1,
                isModerator = true,
                isLiveSessionMember = true,
                roleTitle = null,
                isOwner = true,
            ),
            GroupRosterParticipant(
                id = otherOwnerId,
                name = "Elena Cruz",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 1,
                isModerator = true,
                isLiveSessionMember = true,
                roleTitle = "Co-Owner",
                isOwner = true,
            ),
            GroupRosterParticipant(
                id = speakingOfficerId,
                name = "Kira Solis",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 2,
                isModerator = true,
                isLiveSessionMember = true,
                roleTitle = "Officer",
                isVoiceSpeaking = true,
            ),
            GroupRosterParticipant(
                id = memberId,
                name = "Marcus Thorne",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 1,
                isTextMuted = true,
                isLiveSessionMember = true,
                roleTitle = "Member",
            ),
            GroupRosterParticipant(
                id = pendingEjectMemberId,
                name = "Nadia Chen",
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = 1,
                isLiveSessionMember = true,
                roleTitle = null,
            ),
        )

        val ejectRequests = mutableListOf<Pair<UUID, String>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupRosterPanel(
                    groupName = "Builders Guild",
                    participants = participants,
                    onClose = {},
                    onOpenProfile = { _, _ -> },
                    onToggleBlock = { _, _, _ -> },
                    canModerate = false,
                    canEject = true,
                    pendingEjectIds = setOf(pendingEjectMemberId),
                    onRequestEject = { id, name -> ejectRequests += id to name },
                )
            }
        }

        // Role badges render for owner (fallback "Owner"), co-owner, officer, and member,
        // while omitted when role metadata is unloaded.
        val _ = composeRule.onNodeWithTag("group_roster_role_$selfId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_role_$otherOwnerId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_role_$speakingOfficerId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_voice_$speakingOfficerId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_roster_voice_$selfId").assertDoesNotExist()
        composeRule.onNodeWithTag("group_roster_voice_$otherOwnerId").assertDoesNotExist()

        // Eject-only officer (canModerate = false, canEject = true) gets overflow menu without mute buttons.
        composeRule.onNodeWithTag("group_roster_mute_text_$speakingOfficerId").assertDoesNotExist()
        composeRule.onNodeWithTag("group_roster_mute_voice_$speakingOfficerId").assertDoesNotExist()
        composeRule.onNodeWithTag("group_roster_more_$selfId").assertDoesNotExist()

        // Owner cannot be ejected even when canEject = true.
        val _ = composeRule.onNodeWithTag("group_roster_more_$otherOwnerId").performClick()
        composeRule.onNodeWithTag("group_roster_eject_$otherOwnerId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_roster_profile_$otherOwnerId").performClick()

        // Regular member can be ejected via overflow menu.
        val _ = composeRule.onNodeWithTag("group_roster_list")
            .performScrollToNode(hasTestTag("group_roster_row_$memberId"))
        val _ = composeRule.onNodeWithTag("group_roster_role_$memberId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_more_$memberId").performClick()
        val _ = composeRule.onNodeWithTag("group_roster_eject_$memberId")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertEquals(listOf(memberId to "Marcus Thorne"), ejectRequests)

        // Member with in-flight eject has disabled eject item and no role badge when roleTitle is null.
        val _ = composeRule.onNodeWithTag("group_roster_list")
            .performScrollToNode(hasTestTag("group_roster_row_$pendingEjectMemberId"))
        composeRule.onNodeWithTag("group_roster_role_$pendingEjectMemberId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_roster_more_$pendingEjectMemberId").performClick()
        val _ = composeRule.onNodeWithTag("group_roster_eject_$pendingEjectMemberId")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun groupRosterStateCollectorSuppressesVoiceSpeakingOnSpatialChannel() {
        val groupId = UUID.randomUUID()
        val speakerId = UUID.randomUUID()
        val friendsFlow = MutableStateFlow(emptyList<app.linkpoint.core.model.Friend>())
        val nearbyFlow = MutableStateFlow(emptyList<NearbyAvatar>())
        val contactsFlow = MutableStateFlow(emptyList<app.linkpoint.core.tools.Contact>())
        val membersFlow = MutableStateFlow(
            mapOf(
                groupId to GroupMembersState(
                    groupId = groupId,
                    members = listOf(
                        GroupMember(
                            agentId = speakerId,
                            contribution = 0,
                            onlineStatus = "Online",
                            agentPowers = 0L,
                            title = "Officer",
                            isOwner = false,
                        ),
                    ),
                    complete = true,
                ),
            ),
        )
        val voiceFlow = MutableStateFlow(
            mapOf(
                speakerId to VoiceParticipant(agentId = speakerId, level = 0.7f, speaking = true),
            ),
        )
        val isSpatialFlow = MutableStateFlow(false)
        var latestParticipants: List<GroupRosterParticipant> = emptyList()

        composeRule.setContent {
            GroupRosterStateCollector(
                lines = emptyList(),
                friendsFlow = friendsFlow,
                nearbyFlow = nearbyFlow,
                contactsFlow = contactsFlow,
                mutedIds = emptySet(),
                selfId = null,
                liveParticipants = mapOf(
                    speakerId to GroupSessionParticipant(speakerId, "Kira Solis", isModerator = true),
                ),
                groupId = groupId,
                groupMembersFlow = membersFlow,
                voiceParticipantsFlow = voiceFlow,
                isSpatialVoiceFlow = isSpatialFlow,
            ) { participants ->
                latestParticipants = participants
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, latestParticipants.size)
        assertEquals("Officer", latestParticipants.single().roleTitle)
        assertTrue(latestParticipants.single().isVoiceSpeaking)

        isSpatialFlow.value = true
        composeRule.waitForIdle()
        assertFalse(latestParticipants.single().isVoiceSpeaking)
    }
}
