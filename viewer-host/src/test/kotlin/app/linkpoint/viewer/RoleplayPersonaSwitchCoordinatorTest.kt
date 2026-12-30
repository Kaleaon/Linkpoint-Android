package app.linkpoint.viewer

import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.data.PersonaChatRange
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import app.linkpoint.viewer.ui.LocalChatRange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class RoleplayPersonaSwitchCoordinatorTest {

    @Test
    fun launchSwitchAppliesChatDefaultsAoTitlerAndOutfitOnSuccess() = runTest {
        val outfitId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val persona = RoleplayPersona(
            id = "lyra",
            displayName = "Lyra Voss",
            outfitFolderId = outfitId,
            outfitFolderName = "Midnight Cloak",
            aoSetId = "ao-stealth",
            aoSetName = "Stealth Female",
            titlerChannel = 9,
            titlerCommand = "title Lyra Voss",
            defaultChatRange = PersonaChatRange.WHISPER,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )

        var appliedRange: LocalChatRange? = null
        var appliedOocStyle: OocBracketStyle? = null
        var selectedAo: String? = null
        var titlerCall: Pair<Int, String>? = null
        var wornOutfit: Pair<UUID, Boolean>? = null
        val outcomes = mutableListOf<PersonaSwitchOutcome>()

        val coordinator = RoleplayPersonaSwitchCoordinator(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { folderId, replace ->
                wornOutfit = folderId to replace
                OutfitActionResult.Success(itemCount = 3, detail = "Midnight Cloak")
            },
            selectAoSet = { setId ->
                selectedAo = setId
                true
            },
            sendTitlerCommand = { ch, cmd -> titlerCall = ch to cmd },
            applyChatDefaults = { r, style ->
                appliedRange = r
                appliedOocStyle = style
            },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            onSwitchOutcome = { outcomes += it },
        )

        val _ = coordinator.launchSwitch(persona)
        advanceUntilIdle()

        assertEquals(LocalChatRange.WHISPER, appliedRange)
        assertEquals(OocBracketStyle.DOUBLE_BRACKET, appliedOocStyle)
        assertEquals("ao-stealth", selectedAo)
        assertEquals(9 to "title Lyra Voss", titlerCall)
        assertEquals(outfitId to true, wornOutfit)
        assertEquals(1, outcomes.size)
        val outcome = outcomes.single()
        assertFalse(outcome.hasPartialFailures)
        assertTrue(outcome.aoSelected)
        assertTrue(outcome.titlerSent)
        assertTrue(outcome.outfitEquipped)
    }

    @Test
    fun launchSwitchReportsPartialFailuresAndBlocksZeroTitlerChannel() = runTest {
        val outfitId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val persona = RoleplayPersona(
            id = "broken",
            displayName = "Broken Persona",
            outfitFolderId = outfitId,
            aoSetId = "missing-ao",
            aoSetName = "Missing AO",
            titlerChannel = 0,
            titlerCommand = "bad channel",
            defaultChatRange = PersonaChatRange.SHOUT,
        )

        var titlerInvoked = false
        val outcomes = mutableListOf<PersonaSwitchOutcome>()

        val coordinator = RoleplayPersonaSwitchCoordinator(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { _, _ -> OutfitActionResult.NotConnected },
            selectAoSet = { false },
            sendTitlerCommand = { _, _ -> titlerInvoked = true },
            applyChatDefaults = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("Outfit equip failed", isError = true) },
            onSwitchOutcome = { outcomes += it },
        )

        val _ = coordinator.launchSwitch(persona)
        advanceUntilIdle()

        assertFalse("Channel 0 titler command must never be sent", titlerInvoked)
        assertEquals(1, outcomes.size)
        val outcome = outcomes.single()
        assertTrue(outcome.hasPartialFailures)
        assertEquals(
            listOf(
                PersonaSwitchFailure.AoSetNotFound("Missing AO"),
                PersonaSwitchFailure.TitlerZeroChannel,
                PersonaSwitchFailure.OutfitEquipFailed("Outfit equip failed"),
            ),
            outcome.failures,
        )
        assertFalse(outcome.aoSelected)
        assertFalse(outcome.titlerSent)
        assertFalse(outcome.outfitEquipped)
    }

    @Test
    fun launchSwitchEmitsTypedFailuresForDisconnectAndBlankErrorFallbacks() = runTest {
        val outfitId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val persona = RoleplayPersona(
            id = "offline",
            displayName = "Offline Persona",
            outfitFolderId = outfitId,
            titlerChannel = 5,
            titlerCommand = "title Offline",
        )

        val disconnectedOutcomes = mutableListOf<PersonaSwitchOutcome>()
        val disconnectedCoordinator = RoleplayPersonaSwitchCoordinator(
            scope = this,
            isConnected = { false },
            wearOutfitFolder = { _, _ -> OutfitActionResult.NotConnected },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> },
            applyChatDefaults = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("", isError = true) },
            onSwitchOutcome = { disconnectedOutcomes += it },
        )

        val _ = disconnectedCoordinator.launchSwitch(persona)
        advanceUntilIdle()

        assertEquals(
            listOf(
                PersonaSwitchFailure.TitlerNotConnected,
                PersonaSwitchFailure.OutfitNotConnected,
            ),
            disconnectedOutcomes.single().failures,
        )

        val exceptionOutcomes = mutableListOf<PersonaSwitchOutcome>()
        val exceptionCoordinator = RoleplayPersonaSwitchCoordinator(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { _, _ -> OutfitActionResult.Failed("") },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> throw IllegalStateException("Channel busy") },
            applyChatDefaults = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("   ", isError = true) },
            onSwitchOutcome = { exceptionOutcomes += it },
        )

        val _ = exceptionCoordinator.launchSwitch(persona)
        advanceUntilIdle()

        assertEquals(
            listOf(
                PersonaSwitchFailure.TitlerCommandFailed("Channel busy"),
                PersonaSwitchFailure.OutfitEquipFailed(null),
            ),
            exceptionOutcomes.single().failures,
        )
    }

    @Test
    fun rapidRetapCancelsSupersededOutfitEquipAndCancelPendingStopsInFlightJob() = runTest {
        val firstGate = CompletableDeferred<Unit>()
        val outfit1 = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val outfit2 = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val persona1 = RoleplayPersona(id = "p1", displayName = "First", outfitFolderId = outfit1)
        val persona2 = RoleplayPersona(id = "p2", displayName = "Second", outfitFolderId = outfit2)

        val outcomes = mutableListOf<PersonaSwitchOutcome>()
        val coordinator = RoleplayPersonaSwitchCoordinator(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { folderId, _ ->
                if (folderId == outfit1) {
                    firstGate.await()
                }
                OutfitActionResult.Success(itemCount = 1, detail = folderId.toString())
            },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> },
            applyChatDefaults = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            onSwitchOutcome = { outcomes += it },
        )

        val firstJob = coordinator.launchSwitch(persona1)
        val secondJob = coordinator.launchSwitch(persona2)
        advanceUntilIdle()

        assertTrue("First switch job must be cancelled when superseded", firstJob.isCancelled)
        assertTrue("Second switch job must complete", secondJob.isCompleted)
        assertEquals(1, outcomes.size)
        assertEquals("p2", outcomes.single().persona.id)

        // Cancel pending stops an active switch cleanly (e.g. on disconnect)
        val thirdGate = CompletableDeferred<Unit>()
        val disconnectCoordinator = RoleplayPersonaSwitchCoordinator(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { _, _ ->
                thirdGate.await()
                OutfitActionResult.Success(itemCount = 1, detail = "Never")
            },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> },
            applyChatDefaults = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            onSwitchOutcome = { outcomes += it },
        )
        val pendingJob = disconnectCoordinator.launchSwitch(persona1)
        disconnectCoordinator.cancelPending()
        advanceUntilIdle()
        assertTrue(pendingJob.isCancelled)
        assertFalse(disconnectCoordinator.isActive)
    }

    @Test
    fun staleAccountSwitchDoesNotApplyOrPublishPersona() = runTest {
        var current = true
        var defaults = 0
        var titler = 0
        val outcomes = mutableListOf<PersonaSwitchOutcome>()
        val coordinator = RoleplayPersonaSwitchCoordinator(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { _, _ -> OutfitActionResult.NotConnected },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> titler++ },
            applyChatDefaults = { _, _ -> defaults++ },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            onSwitchOutcome = { outcomes += it },
        )
        val persona = RoleplayPersona(id = "old", displayName = "Old Account", titlerChannel = 9, titlerCommand = "title private")
        val _ = coordinator.launchSwitch(persona) { current }
        current = false
        advanceUntilIdle()
        assertEquals(0, defaults)
        assertEquals(0, titler)
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun launchSwitchSkipsOutfitAndEmitsOutfitInventoryLockedWhenShowInvLocked() = runTest {
        val outfitId = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val persona = RoleplayPersona(
            id = "locked-lyra",
            displayName = "Lyra Locked",
            outfitFolderId = outfitId,
            outfitFolderName = "Midnight Cloak",
            aoSetId = "ao-stealth",
            aoSetName = "Stealth Female",
            titlerChannel = 9,
            titlerCommand = "title Lyra Locked",
            defaultChatRange = PersonaChatRange.WHISPER,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )

        var appliedRange: LocalChatRange? = null
        var appliedOocStyle: OocBracketStyle? = null
        var selectedAo: String? = null
        var titlerCall: Pair<Int, String>? = null
        var wearOutfitCalled = false
        val outcomes = mutableListOf<PersonaSwitchOutcome>()

        val coordinator = RoleplayPersonaSwitchCoordinator(
            scope = this,
            isConnected = { true },
            canOpenInventory = { false },
            wearOutfitFolder = { _, _ ->
                wearOutfitCalled = true
                OutfitActionResult.Success(itemCount = 2, detail = "Midnight Cloak")
            },
            selectAoSet = { setId ->
                selectedAo = setId
                true
            },
            sendTitlerCommand = { ch, cmd -> titlerCall = ch to cmd },
            applyChatDefaults = { r, style ->
                appliedRange = r
                appliedOocStyle = style
            },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            onSwitchOutcome = { outcomes += it },
        )

        val _ = coordinator.launchSwitch(persona)
        advanceUntilIdle()

        assertFalse("wearOutfitFolder must not be invoked when @showinv=n is active", wearOutfitCalled)
        assertEquals(LocalChatRange.WHISPER, appliedRange)
        assertEquals(OocBracketStyle.DOUBLE_BRACKET, appliedOocStyle)
        assertEquals("ao-stealth", selectedAo)
        assertEquals(9 to "title Lyra Locked", titlerCall)
        assertEquals(1, outcomes.size)
        val outcome = outcomes.single()
        assertTrue(outcome.appliedChatDefaults)
        assertTrue(outcome.aoSelected)
        assertTrue(outcome.titlerSent)
        assertFalse(outcome.outfitEquipped)
        assertTrue(outcome.hasPartialFailures)
        assertEquals(listOf(PersonaSwitchFailure.OutfitInventoryLocked), outcome.failures)
    }
}
