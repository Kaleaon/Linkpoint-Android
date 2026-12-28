package app.linkpoint.core.tools

import app.linkpoint.core.model.Friend
import app.linkpoint.core.net.Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ContactSetsTest {
    private val aliceId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val bobId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val carolId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val selfId = UUID.fromString("99999999-9999-9999-9999-999999999999")

    @Test
    fun resolveDefaultsForResidentInNoSet() {
        val resolved = ContactSets.resolve(ContactSetState.EMPTY, aliceId)
        assertTrue(resolved.sets.isEmpty())
        assertNull(resolved.primarySet)
        assertNull(resolved.colorArgb)
        assertNull(resolved.alias)
        assertTrue(resolved.shouldNotifyPresence)
        assertEquals("Alice Resident", resolved.displayName("Alice Resident"))
    }

    @Test
    fun multiSetColorAndAlertResolutionIsDeterministic() {
        val red = 0xFFC62828L
        val blue = 0xFF1565C0L
        var state = ContactSetState.EMPTY
        state = ContactSets.createSet(
            state = state,
            name = "Close Friends",
            colorArgb = red,
            notifyPresence = false,
            memberIds = listOf(aliceId, bobId),
            id = "set-close",
            now = 100L,
        )
        state = ContactSets.createSet(
            state = state,
            name = "Club Staff",
            colorArgb = blue,
            notifyPresence = true,
            memberIds = listOf(aliceId, carolId),
            id = "set-staff",
            now = 200L,
        )
        state = ContactSets.setAlias(state, aliceId, "DJ Ali")

        // Alice is in both Close Friends (first, red, notify=false) and Club Staff (second, blue, notify=true).
        // Color resolves deterministically from the first set; presence alert stays true because one set enables it.
        val alice = ContactSets.resolve(state, aliceId)
        assertEquals(listOf("set-close", "set-staff"), alice.sets.map { it.id })
        assertEquals("set-close", alice.primarySet?.id)
        assertEquals(red, alice.colorArgb)
        assertEquals("DJ Ali", alice.alias)
        assertEquals("DJ Ali", alice.displayName("Alice Resident"))
        assertTrue(alice.shouldNotifyPresence)

        // Bob is only in Close Friends (notify=false) -> presence alerts suppressed.
        val bob = ContactSets.resolve(state, bobId)
        assertEquals(red, bob.colorArgb)
        assertFalse(bob.shouldNotifyPresence)

        // Blocked resident never gets a Contact Set color override.
        val blockedAlice = ContactSets.resolve(state, aliceId, isBlocked = true)
        assertNull(blockedAlice.colorArgb)
        assertEquals("DJ Ali", blockedAlice.alias)
    }

    @Test
    fun multiSetAllMutedSuppressesPresenceAlerts() {
        var state = ContactSetState.EMPTY
        state = ContactSets.createSet(
            state = state,
            name = "Quiet A",
            notifyPresence = false,
            memberIds = listOf(aliceId),
            id = "a",
        )
        state = ContactSets.createSet(
            state = state,
            name = "Quiet B",
            notifyPresence = false,
            memberIds = listOf(aliceId),
            id = "b",
        )
        assertFalse(ContactSets.shouldNotifyPresence(state, aliceId))
        assertTrue(ContactSets.shouldNotifyPresence(state, bobId))
    }

    @Test
    fun presenceNotificationOverrideDistinguishesUngroupedEnabledAndMuted() {
        var state = ContactSetState.EMPTY
        state = ContactSets.createSet(
            state = state,
            name = "Muted Set",
            notifyPresence = false,
            memberIds = listOf(aliceId, bobId),
            id = "muted",
        )
        state = ContactSets.createSet(
            state = state,
            name = "VIP Set",
            notifyPresence = true,
            memberIds = listOf(aliceId),
            id = "vip",
        )

        // Ungrouped resident or null/NULL_UUID returns null override, with shouldNotifyPresence defaulting to true.
        assertNull(ContactSets.presenceNotificationOverride(state, carolId))
        assertNull(ContactSets.presenceNotificationOverride(state, null))
        assertNull(ContactSets.presenceNotificationOverride(state, Messages.NULL_UUID))
        assertTrue(ContactSets.shouldNotifyPresence(state, carolId))

        // Member in both a muted set and an enabled set resolves to true.
        assertEquals(true, ContactSets.presenceNotificationOverride(state, aliceId))
        assertTrue(ContactSets.shouldNotifyPresence(state, aliceId))

        // Member only in muted sets resolves to false.
        assertEquals(false, ContactSets.presenceNotificationOverride(state, bobId))
        assertFalse(ContactSets.shouldNotifyPresence(state, bobId))
    }

    @Test
    fun defensiveDecodeHandlesCorruptOversizedAndInvalidData() {
        assertEquals(ContactSetState.EMPTY, ContactSets.decode(null))
        assertEquals(ContactSetState.EMPTY, ContactSets.decode(""))
        assertEquals(ContactSetState.EMPTY, ContactSets.decode("{not-valid-json"))

        val oversizedPayload = """
            {
              "schemaVersion": 99,
              "sets": [
                {
                  "id": "dup",
                  "name": "  ${"A".repeat(80)}\nLine2  ",
                  "colorArgb": 255,
                  "notifyPresence": false,
                  "sortByOnline": false,
                  "memberIds": [
                    "${aliceId.toString().uppercase()}",
                    "$aliceId",
                    "not-a-uuid",
                    "${Messages.NULL_UUID}"
                  ],
                  "createdAt": 0,
                  "updatedAt": -5
                },
                {
                  "id": "dup",
                  "name": "Duplicate ID Dropped",
                  "colorArgb": 123456
                },
                {
                  "id": "blank-name",
                  "name": "   ",
                  "colorArgb": 123456
                },
                {
                  "id": "zero-color",
                  "name": "Zero Color",
                  "colorArgb": 0
                }
              ],
              "aliases": {
                "${aliceId.toString().uppercase()}": "  ${"B".repeat(100)}  ",
                "bad-uuid": "Ignored",
                "$bobId": "   "
              }
            }
        """.trimIndent()

        val decoded = ContactSets.decode(oversizedPayload, now = 5000L)
        assertEquals(ContactSets.SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(2, decoded.sets.size)

        val first = decoded.sets[0]
        assertEquals("dup", first.id)
        assertEquals(ContactSets.MAX_SET_NAME_LENGTH, first.name.length)
        assertFalse(first.name.contains('\n'))
        // Opaque alpha enforced: 0xFF0000FF
        assertEquals(0xFF0000FFL, first.colorArgb)
        assertFalse(first.notifyPresence)
        assertFalse(first.sortByOnline)
        assertEquals(listOf(aliceId.toString()), first.memberIds)
        assertEquals(5000L, first.createdAt)
        assertEquals(5000L, first.updatedAt)

        val second = decoded.sets[1]
        assertEquals("zero-color", second.id)
        assertEquals(ContactSets.DEFAULT_COLOR_ARGB, second.colorArgb)

        assertEquals(1, decoded.aliases.size)
        assertEquals("B".repeat(ContactSets.MAX_ALIAS_LENGTH), decoded.aliases[aliceId.toString()])
    }

    @Test
    fun encodeDecodeRoundTripPreservesState() {
        var state = ContactSetState.EMPTY
        state = ContactSets.createSet(
            state = state,
            name = "Builders",
            colorArgb = 0xFF00838FL,
            notifyPresence = true,
            sortByOnline = false,
            memberIds = listOf(aliceId, bobId),
            id = "builders",
            now = 1234L,
        )
        state = ContactSets.setAlias(state, bobId, "Master Builder")
        val encoded = ContactSets.encode(state)
        val decoded = ContactSets.decode(encoded, now = 9999L)
        assertEquals(state, decoded)
    }

    @Test
    fun onlineBatchRecipientsFiltersOfflineSelfAndNullAndCapsCount() {
        val set = ContactSet(
            id = "staff",
            name = "Staff",
            memberIds = listOf(
                aliceId.toString(),
                bobId.toString(),
                carolId.toString(),
                selfId.toString(),
            ),
        )
        val friends = listOf(
            Friend(id = aliceId, name = "Alice", rightsGiven = 0, rightsHas = 0, online = true),
            Friend(id = bobId, name = "Bob", rightsGiven = 0, rightsHas = 0, online = false),
            Friend(id = carolId, name = "Carol", rightsGiven = 0, rightsHas = 0, online = true),
            Friend(id = selfId, name = "Self", rightsGiven = 0, rightsHas = 0, online = true),
            Friend(id = Messages.NULL_UUID, name = "Null", rightsGiven = 0, rightsHas = 0, online = true),
        )

        val recipients = ContactSets.onlineBatchRecipients(set, friends, selfId = selfId, maxCount = 10)
        assertEquals(listOf(aliceId, carolId), recipients.map { it.id })

        val capped = ContactSets.onlineBatchRecipients(set, friends, selfId = selfId, maxCount = 1)
        assertEquals(listOf(aliceId), capped.map { it.id })
    }

    @Test
    fun legacyV1SchemaMigratesCleanlyWithEmptyAltGroupsAndNotes() {
        val legacyJson = """
            {
              "schemaVersion": 1,
              "sets": [
                {
                  "id": "friends",
                  "name": "Close Friends",
                  "colorArgb": 4281236786,
                  "notifyPresence": true,
                  "sortByOnline": true,
                  "memberIds": ["$aliceId"],
                  "createdAt": 100,
                  "updatedAt": 200
                }
              ],
              "aliases": {
                "$aliceId": "Maya"
              }
            }
        """.trimIndent()

        val decoded = ContactSets.decode(legacyJson, now = 5000L)
        assertEquals(ContactSets.SCHEMA_VERSION, decoded.schemaVersion)
        assertEquals(1, decoded.sets.size)
        assertEquals("Maya", decoded.aliases[aliceId.toString()])
        assertTrue(decoded.altGroups.isEmpty())
        assertTrue(decoded.notes.isEmpty())
    }

    @Test
    fun altGroupsLinkMergeAndUnlinkWithoutCyclesOrDuplicates() {
        val daveId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        var state = ContactSetState.EMPTY

        // Self-linking and NULL_UUID are rejected
        assertEquals(state, ContactSets.linkAlt(state, aliceId, aliceId, id = "self", now = 10L))
        assertEquals(state, ContactSets.linkAlt(state, aliceId, Messages.NULL_UUID, id = "null", now = 10L))

        // Group 1: Alice (primary) <-> Bob
        state = ContactSets.linkAlt(state, aliceId, bobId, label = "Maya's Accounts", id = "g1", now = 100L)
        assertEquals(1, state.altGroups.size)
        assertEquals(listOf(bobId), ContactSets.resolve(state, aliceId).linkedAlts)
        assertEquals(listOf(aliceId), ContactSets.resolve(state, bobId).linkedAlts)
        assertEquals(aliceId, ContactSets.resolve(state, bobId).primaryAltId)
        assertTrue(ContactSets.resolve(state, bobId).isAltOfPrimary(bobId))
        assertFalse(ContactSets.resolve(state, aliceId).isAltOfPrimary(aliceId))

        // Group 2: Carol (primary) <-> Dave
        state = ContactSets.linkAlt(state, carolId, daveId, id = "g2", now = 200L)
        assertEquals(2, state.altGroups.size)

        // Linking Bob (in g1) with Carol (in g2) merges into a single flat disjoint group
        state = ContactSets.linkAlt(state, bobId, carolId, now = 300L)
        assertEquals(1, state.altGroups.size)
        val merged = state.altGroups.single()
        assertEquals(
            listOf(aliceId.toString(), bobId.toString(), carolId.toString(), daveId.toString()),
            merged.memberIds,
        )
        assertEquals(setOf(bobId, carolId, daveId), ContactSets.resolve(state, aliceId).linkedAlts.toSet())
        assertFalse(aliceId in ContactSets.resolve(state, aliceId).linkedAlts)

        // Unlinking primary promotes next remaining member
        state = ContactSets.unlinkAlt(state, aliceId, now = 400L)
        assertEquals(1, state.altGroups.size)
        assertEquals(bobId.toString(), state.altGroups.single().primaryResidentId)
        assertTrue(ContactSets.resolve(state, aliceId).linkedAlts.isEmpty())

        // Unlinking until < 2 members remain drops the group
        state = ContactSets.unlinkAlt(state, carolId, now = 500L)
        assertEquals(1, state.altGroups.size)
        state = ContactSets.unlinkAlt(state, daveId, now = 600L)
        assertTrue(state.altGroups.isEmpty())
    }

    @Test
    fun decodeSanitizesOverlappingAltGroupsAndClampsPrivateNotes() {
        val rawJson = """
            {
              "schemaVersion": 2,
              "altGroups": [
                {
                  "id": "g1",
                  "label": "  ${"L".repeat(80)}  ",
                  "primaryResidentId": "${aliceId.toString().uppercase()}",
                  "memberIds": ["$bobId", "$aliceId", "not-a-uuid", "${Messages.NULL_UUID}"]
                },
                {
                  "id": "g2-overlap",
                  "primaryResidentId": "$bobId",
                  "memberIds": ["$bobId", "$carolId"]
                }
              ],
              "notes": {
                "${aliceId.toString().uppercase()}": "  ${"N".repeat(700)}  ",
                "$bobId": "   \n  ",
                "invalid": "ignored"
              }
            }
        """.trimIndent()

        val decoded = ContactSets.decode(rawJson, now = 9000L)
        // bobId was already claimed by g1, so g2-overlap drops to 1 member (carolId) and is pruned
        assertEquals(1, decoded.altGroups.size)
        assertEquals(ContactSets.MAX_ALT_GROUP_LABEL_LENGTH, decoded.altGroups[0].label.length)
        assertEquals(listOf(aliceId.toString(), bobId.toString()), decoded.altGroups[0].memberIds)

        // Private note is trimmed and clamped to MAX_NOTE_LENGTH; blank and invalid entries dropped
        assertEquals(1, decoded.notes.size)
        val expectedNote = "N".repeat(ContactSets.MAX_NOTE_LENGTH)
        assertEquals(expectedNote, decoded.notes[aliceId.toString()])

        // Shared note visibility: Bob (linked alt of Alice) resolves Alice's note as shared privateNote
        val bobResolved = ContactSets.resolve(decoded, bobId)
        assertEquals(expectedNote, bobResolved.privateNote)
        assertTrue(bobResolved.isSharedPrivateNote)
        assertEquals(null, bobResolved.ownPrivateNote)

        // Setting Bob's own note overrides shared note; clearing restores shared note
        val withBobNote = ContactSets.setNote(decoded, bobId, "  Met at Sandbox\r\nBuilder  ")
        val bobOwn = ContactSets.resolve(withBobNote, bobId)
        assertEquals("Met at Sandbox\nBuilder", bobOwn.privateNote)
        assertEquals("Met at Sandbox\nBuilder", bobOwn.ownPrivateNote)
        assertFalse(bobOwn.isSharedPrivateNote)

        val cleared = ContactSets.setNote(withBobNote, bobId, "   ")
        assertEquals(expectedNote, ContactSets.resolve(cleared, bobId).privateNote)
        assertTrue(ContactSets.resolve(cleared, bobId).isSharedPrivateNote)
    }

    @Test
    fun restoreAltGroupRestoresTwoAndThreeMemberGroupsAndRejectsStaleConflicts() {
        val aliceId = UUID.fromString("00000000-0000-0000-0000-000000000031")
        val bobId = UUID.fromString("00000000-0000-0000-0000-000000000032")
        val carolId = UUID.fromString("00000000-0000-0000-0000-000000000033")
        val daveId = UUID.fromString("00000000-0000-0000-0000-000000000034")

        // 2-member group: unlink drops group, restore recreates exact prior group (id, label, primary, members)
        val twoMember = ContactSets.linkAlt(
            state = ContactSetState(),
            residentId = aliceId,
            altId = bobId,
            label = "Main Family",
            id = "grp-two",
            now = 100L,
        )
        val priorTwo = requireNotNull(ContactSets.altGroupFor(twoMember, aliceId))
        val unlinkedTwo = ContactSets.unlinkAlt(twoMember, aliceId, now = 200L)
        assertTrue(unlinkedTwo.altGroups.isEmpty())

        val restoredTwo = ContactSets.restoreAltGroup(unlinkedTwo, priorTwo, aliceId, now = 300L)
        assertEquals(1, restoredTwo.altGroups.size)
        assertEquals("grp-two", restoredTwo.altGroups[0].id)
        assertEquals("Main Family", restoredTwo.altGroups[0].label)
        assertEquals(aliceId.toString(), restoredTwo.altGroups[0].primaryResidentId)
        assertEquals(listOf(aliceId.toString(), bobId.toString()), restoredTwo.altGroups[0].memberIds)

        // Stale conflict on 2-member restore: if Bob was linked to Dave during undo window, do not overwrite
        val bobRelinked = ContactSets.linkAlt(unlinkedTwo, bobId, daveId, id = "grp-new", now = 250L)
        val rejectedTwo = ContactSets.restoreAltGroup(bobRelinked, priorTwo, aliceId, now = 300L)
        assertEquals(bobRelinked, rejectedTwo)

        // 3-member group: unlink primary reassigns primary, restore brings back original primary & order
        val threeMember = ContactSets.linkAlt(twoMember, aliceId, carolId, now = 150L)
        val priorThree = requireNotNull(ContactSets.altGroupFor(threeMember, aliceId))
        val unlinkedThree = ContactSets.unlinkAlt(threeMember, aliceId, now = 200L)
        assertEquals(bobId.toString(), unlinkedThree.altGroups[0].primaryResidentId)
        assertEquals(listOf(bobId.toString(), carolId.toString()), unlinkedThree.altGroups[0].memberIds)

        val restoredThree = ContactSets.restoreAltGroup(unlinkedThree, priorThree, aliceId, now = 300L)
        assertEquals(aliceId.toString(), restoredThree.altGroups[0].primaryResidentId)
        assertEquals("Main Family", restoredThree.altGroups[0].label)
        assertEquals(
            listOf(aliceId.toString(), bobId.toString(), carolId.toString()),
            restoredThree.altGroups[0].memberIds,
        )

        // Stale conflict on 3-member restore: if remaining group was modified (label changed or member added), abort
        val labelModified = ContactSets.setAltGroupLabel(unlinkedThree, "grp-two", "Renamed", now = 250L)
        assertEquals(labelModified, ContactSets.restoreAltGroup(labelModified, priorThree, aliceId, now = 300L))
        val memberAdded = ContactSets.linkAlt(unlinkedThree, bobId, daveId, now = 260L)
        assertEquals(memberAdded, ContactSets.restoreAltGroup(memberAdded, priorThree, aliceId, now = 300L))
    }
}
