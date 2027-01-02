package app.linkpoint.viewer.ui

import androidx.compose.runtime.saveable.SaverScope
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelUpdateFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ParcelAvatarSoundDraftTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111")

    private fun parcel(
        localId: Int = 41,
        anyAvSounds: Boolean = true,
        groupAvSounds: Boolean = true,
        haveNewParcelLimitData: Boolean = true,
    ): ParcelInfo = ParcelInfo(
        localId = localId,
        name = "Concert Stage",
        description = "Live music venue",
        areaSqm = 2048,
        ownerId = ownerId,
        maxPrims = 702,
        totalPrims = 95,
        musicUrl = "https://stream.example/live.mp3",
        mediaUrl = "https://media.example/stage",
        parcelFlags = ParcelFlags.ALLOW_FLY,
        anyAvSounds = anyAvSounds,
        groupAvSounds = groupAvSounds,
        haveNewParcelLimitData = haveNewParcelLimitData,
    )

    @Test
    fun avatarSoundModeMapsThreeStatesAndNormalizesInvalidServerPair() {
        assertEquals(ParcelAvatarSoundMode.EVERYONE, ParcelAvatarSoundMode.fromBooleans(anyAvSounds = true, groupAvSounds = true))
        assertEquals(ParcelAvatarSoundMode.GROUP, ParcelAvatarSoundMode.fromBooleans(anyAvSounds = false, groupAvSounds = true))
        assertEquals(ParcelAvatarSoundMode.OFF, ParcelAvatarSoundMode.fromBooleans(anyAvSounds = false, groupAvSounds = false))
        assertEquals(
            "Invalid (AnyAVSounds=true, GroupAVSounds=false) must normalize to EVERYONE",
            ParcelAvatarSoundMode.EVERYONE,
            ParcelAvatarSoundMode.fromBooleans(anyAvSounds = true, groupAvSounds = false),
        )

        // Creating a draft from an invalid server pair must not mark the draft dirty
        val invalidServer = parcel(anyAvSounds = true, groupAvSounds = false)
        val draft = ParcelEditDraft.fromParcel(invalidServer)
        assertFalse(draft.hasDirtyFields)
        assertEquals(
            ParcelAvatarSoundMode.EVERYONE,
            ParcelAvatarSoundMode.fromBooleans(draft.anyAvSounds, draft.groupAvSounds),
        )
    }

    @Test
    fun avatarSoundsPreserveDirtyEditsAcrossIncomingUpdatesAndClearOnMediaSave() {
        val initial = parcel(anyAvSounds = true, groupAvSounds = true)
        val editedOff = ParcelEditDraft.fromParcel(initial).withAvatarSoundMode(ParcelAvatarSoundMode.OFF)

        assertFalse(editedOff.anyAvSounds)
        assertFalse(editedOff.groupAvSounds)
        assertEquals(
            setOf(ParcelDraftField.ANY_AV_SOUNDS, ParcelDraftField.GROUP_AV_SOUNDS),
            editedOff.dirtyFields,
        )

        // Switching to Group marks only ANY_AV_SOUNDS dirty relative to (true, true) baseline
        val editedGroup = editedOff.withAvatarSoundMode(ParcelAvatarSoundMode.GROUP)
        assertFalse(editedGroup.anyAvSounds)
        assertTrue(editedGroup.groupAvSounds)
        assertEquals(setOf(ParcelDraftField.ANY_AV_SOUNDS), editedGroup.dirtyFields)

        // Reverting to Everyone clears dirty state
        assertFalse(editedGroup.withAvatarSoundMode(ParcelAvatarSoundMode.EVERYONE).hasDirtyFields)

        // Incoming unrelated ParcelProperties update preserves dirty avatar sounds and syncs clean fields
        val reconciled = editedOff.reconcile(initial.copy(name = "Updated Stage"))
        assertEquals("Updated Stage", reconciled.name)
        assertFalse(reconciled.anyAvSounds)
        assertFalse(reconciled.groupAvSounds)
        assertEquals(
            setOf(ParcelDraftField.ANY_AV_SOUNDS, ParcelDraftField.GROUP_AV_SOUNDS),
            reconciled.dirtyFields,
        )
        assertFalse(reconciled.serverChangedWhileDirty)

        // Unrelated OPTIONS_FLAGS save does not clear dirty avatar sounds
        val afterOptionsSave = reconciled.clearDirtyForUpdateFlags(
            updateFlags = ParcelUpdateFlags.OPTIONS_FLAGS,
            confirmedParcel = reconciled.baseline,
        )
        assertTrue(afterOptionsSave.isDirty(ParcelDraftField.ANY_AV_SOUNDS))
        assertTrue(afterOptionsSave.isDirty(ParcelDraftField.GROUP_AV_SOUNDS))
        assertFalse(afterOptionsSave.anyAvSounds)
        assertFalse(afterOptionsSave.groupAvSounds)

        // Media save confirmation clears dirty avatar sounds and syncs to confirmed parcel
        val confirmed = reconciled.baseline.copy(anyAvSounds = false, groupAvSounds = false)
        val mediaUpdateFlags =
            ParcelUpdateFlags.MUSIC_URL or
                ParcelUpdateFlags.MEDIA_URL or
                ParcelUpdateFlags.MEDIA_ID or
                ParcelUpdateFlags.MEDIA_AUTO_SCALE or
                ParcelUpdateFlags.PARCEL_FLAGS
        val cleared = afterOptionsSave.clearDirtyForUpdateFlags(mediaUpdateFlags, confirmed)
        assertFalse(cleared.isDirty(ParcelDraftField.ANY_AV_SOUNDS))
        assertFalse(cleared.isDirty(ParcelDraftField.GROUP_AV_SOUNDS))
        assertFalse(cleared.hasDirtyFields)
        assertFalse(cleared.anyAvSounds)
        assertFalse(cleared.groupAvSounds)

        // Saver round-trip preserves dirty avatar sounds across process death
        val saver = parcelEditDraftSaver { initial }
        val scope = SaverScope { true }
        val saved = with(saver) { scope.save(editedOff) }!!
        val restored = saver.restore(saved)!!
        assertFalse(restored.anyAvSounds)
        assertFalse(restored.groupAvSounds)
        assertEquals(
            setOf(ParcelDraftField.ANY_AV_SOUNDS, ParcelDraftField.GROUP_AV_SOUNDS),
            restored.dirtyFields,
        )
    }

    @Test
    fun avatarSoundsDetectConflictingServerChangesWhileDirty() {
        val initial = parcel(anyAvSounds = true, groupAvSounds = true)
        val editedOff = ParcelEditDraft.fromParcel(initial).withAvatarSoundMode(ParcelAvatarSoundMode.OFF)

        // Server changes AnyAVSounds to false while GroupAVSounds stays true -> no conflict (converged on AnyAVSounds)
        val converged = editedOff.reconcile(initial.copy(anyAvSounds = false, groupAvSounds = true))
        assertFalse(converged.serverChangedWhileDirty)

        // Another manager switches AnyAVSounds back to true -> differs from local false -> conflict flagged
        val conflicted = converged.reconcile(initial.copy(anyAvSounds = true, groupAvSounds = true))
        assertTrue(conflicted.serverChangedWhileDirty)
        assertFalse(conflicted.anyAvSounds)
        assertFalse(conflicted.groupAvSounds)
    }
}
