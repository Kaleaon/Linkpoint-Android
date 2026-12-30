package app.linkpoint.viewer

import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.data.PersonaChatRange
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.data.RoleplayPersonaStoreState
import app.linkpoint.viewer.ui.FormattedOutfitActionOutcome
import app.linkpoint.viewer.ui.LocalChatRange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class RoleplaySessionControllerTest {

    @Test
    fun resetSessionStateCancelsPendingSwitchResetsAllFlowsAndSyncsOutboundOptions() = runTest {
        val outfitGate = CompletableDeferred<Unit>()
        val outfitId = UUID.fromString("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb")
        val persona = RoleplayPersona(
            id = "lyra",
            displayName = "Lyra Voss",
            outfitFolderId = outfitId,
            defaultChatRange = PersonaChatRange.SHOUT,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )
        var syncCalls = 0
        var publishedOutcomes = 0

        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val controller = RoleplaySessionController(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { _, _ ->
                outfitGate.await()
                OutfitActionResult.Success(itemCount = 1, detail = "Cloak")
            },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            formatSwitchOutcomeSummary = { "Switched to ${it.persona.displayName}" },
            onSwitchOutcomePublished = { _, _ -> publishedOutcomes += 1 },
            loadPersonas = { _, _ -> RoleplayPersonaStoreState(activePersonaId = persona.id, personas = listOf(persona)) },
            savePersonas = { _, _, _ -> },
            resolveAvatarId = { avatarId },
            resolveGridScope = { "agni" },
            syncChatOutboundOptions = { syncCalls += 1 },
        )

        controller.loadPersonasForAvatar(avatarId)
        controller.savePersona(persona)
        controller.setOocMode(true)
        val pendingJob = controller.activatePersona(persona)
        // Advance just enough for the switch coroutine to start and suspend at outfitGate.await()
        testScheduler.runCurrent()

        assertTrue("Switch job should be in flight before reset", controller.switchCoordinator.isActive)
        assertEquals(listOf(persona), controller.roleplayPersonas.value)
        assertEquals(persona.id, controller.activeRoleplayPersonaId.value)
        assertTrue(controller.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_BRACKET, controller.roleplayOocStyle.value)
        assertEquals(LocalChatRange.SHOUT, controller.localChatRange.value)

        val syncCallsBeforeReset = syncCalls
        val clearedListObserver = launch(UnconfinedTestDispatcher(testScheduler)) {
            val _ = controller.roleplayPersonas.first { it.isEmpty() }
            // Observe the transition itself, not merely the state after the reset has returned.
            assertNull(controller.activeRoleplayPersonaId.value)
            assertFalse(controller.roleplayOocMode.value)
            assertEquals(OocBracketStyle.DOUBLE_PAREN, controller.roleplayOocStyle.value)
            assertEquals(LocalChatRange.SAY, controller.localChatRange.value)
            assertNull(controller.roleplaySwitchStatus.value)
            assertEquals(syncCallsBeforeReset + 1, syncCalls)
        }
        controller.resetSessionState()
        clearedListObserver.join()
        advanceUntilIdle()

        assertTrue("Pending switch job must be cancelled on reset", pendingJob?.isCancelled == true)
        assertFalse(controller.switchCoordinator.isActive)
        assertEquals(0, publishedOutcomes)
        assertTrue(controller.roleplayPersonas.value.isEmpty())
        assertNull(controller.activeRoleplayPersonaId.value)
        assertFalse(controller.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, controller.roleplayOocStyle.value)
        assertEquals(LocalChatRange.SAY, controller.localChatRange.value)
        assertNull(controller.roleplaySwitchStatus.value)
        assertEquals(syncCallsBeforeReset + 1, syncCalls)
    }

    @Test
    fun loadPersonasForAvatarResetsDefaultsAndSyncsOutboundOptionsWhenNoActivePersona() = runTest {
        val gridAPersona = RoleplayPersona(
            id = "rp-a",
            displayName = "Grid A Persona",
            defaultChatRange = PersonaChatRange.WHISPER,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )
        val gridBPersona = RoleplayPersona(
            id = "rp-b",
            displayName = "Grid B Persona",
            defaultChatRange = PersonaChatRange.SHOUT,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )
        var currentGrid = "grid_a"
        val avatarId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        var syncCalls = 0

        val controller = RoleplaySessionController(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success(itemCount = 0) },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            formatSwitchOutcomeSummary = { "Switched to ${it.persona.displayName}" },
            onSwitchOutcomePublished = { _, _ -> },
            loadPersonas = { _, gridScope ->
                when (gridScope) {
                    "grid_a" -> RoleplayPersonaStoreState(
                        activePersonaId = gridAPersona.id,
                        personas = listOf(gridAPersona),
                    )

                    "grid_b" -> RoleplayPersonaStoreState(
                        activePersonaId = null,
                        personas = listOf(gridBPersona),
                    )

                    else -> RoleplayPersonaStoreState()
                }
            },
            savePersonas = { _, _, _ -> },
            resolveAvatarId = { avatarId },
            resolveGridScope = { currentGrid },
            syncChatOutboundOptions = { syncCalls += 1 },
        )

        // Load Grid A with active persona, enable OOC mode, and complete a persona switch so status is populated.
        controller.loadPersonasForAvatar(avatarId)
        controller.setOocMode(true)
        val _ = controller.activatePersona(gridAPersona)
        advanceUntilIdle()

        assertEquals(listOf(gridAPersona), controller.roleplayPersonas.value)
        assertEquals(gridAPersona.id, controller.activeRoleplayPersonaId.value)
        assertTrue(controller.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_BRACKET, controller.roleplayOocStyle.value)
        assertEquals(LocalChatRange.WHISPER, controller.localChatRange.value)
        assertEquals("Switched to Grid A Persona", controller.roleplaySwitchStatus.value)

        // Load Grid B where there is no active persona: range, OOC mode, OOC style, and switch status must reset.
        currentGrid = "grid_b"
        val syncCallsBeforeLoad = syncCalls
        controller.loadPersonasForAvatar(avatarId)

        assertEquals(listOf(gridBPersona), controller.roleplayPersonas.value)
        assertNull(controller.activeRoleplayPersonaId.value)
        assertFalse(controller.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_PAREN, controller.roleplayOocStyle.value)
        assertEquals(LocalChatRange.SAY, controller.localChatRange.value)
        assertNull(controller.roleplaySwitchStatus.value)
        assertEquals(syncCallsBeforeLoad + 1, syncCalls)
    }

    @Test
    fun loadPersonasForAvatarWithActivePersonaAppliesPersonaDefaultsAndClearsOocModeAndStatus() = runTest {
        val persona = RoleplayPersona(
            id = "rp-active",
            displayName = "Active Persona",
            defaultChatRange = PersonaChatRange.WHISPER,
            oocBracketStyle = OocBracketStyle.DOUBLE_BRACKET,
        )
        val avatarId = UUID.fromString("33333333-4444-5555-6666-777777777777")
        var syncCalls = 0

        val controller = RoleplaySessionController(
            scope = this,
            isConnected = { true },
            wearOutfitFolder = { _, _ -> OutfitActionResult.Success(itemCount = 0) },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            formatSwitchOutcomeSummary = { "Switched to ${it.persona.displayName}" },
            onSwitchOutcomePublished = { _, _ -> },
            loadPersonas = { _, _ ->
                RoleplayPersonaStoreState(
                    activePersonaId = persona.id,
                    personas = listOf(persona),
                )
            },
            savePersonas = { _, _, _ -> },
            resolveAvatarId = { avatarId },
            resolveGridScope = { "agni" },
            syncChatOutboundOptions = { syncCalls += 1 },
        )

        controller.loadPersonasForAvatar(avatarId)
        controller.setOocMode(true)
        val _ = controller.activatePersona(persona)
        advanceUntilIdle()
        assertEquals("Switched to Active Persona", controller.roleplaySwitchStatus.value)

        val syncCallsBeforeLoad = syncCalls
        controller.loadPersonasForAvatar(avatarId)

        assertEquals(listOf(persona), controller.roleplayPersonas.value)
        assertEquals(persona.id, controller.activeRoleplayPersonaId.value)
        assertFalse("OOC mode must reset on reconnect load", controller.roleplayOocMode.value)
        assertEquals(OocBracketStyle.DOUBLE_BRACKET, controller.roleplayOocStyle.value)
        assertEquals(LocalChatRange.WHISPER, controller.localChatRange.value)
        assertNull("Switch status must reset on reconnect load", controller.roleplaySwitchStatus.value)
        assertEquals(syncCallsBeforeLoad + 1, syncCalls)
    }

    @Test
    fun activatePersonaForwardsCanOpenInventoryLockToSwitchCoordinator() = runTest {
        val outfitId = UUID.fromString("44444444-5555-6666-7777-888888888888")
        val avatarId = UUID.fromString("55555555-6666-7777-8888-999999999999")
        val persona = RoleplayPersona(
            id = "rp-locked",
            displayName = "Locked Persona",
            outfitFolderId = outfitId,
            outfitFolderName = "Evening Gown",
            aoSetId = "ao-1",
            aoSetName = "Walk",
            titlerChannel = 7,
            titlerCommand = "title Locked",
        )
        var wearCalled = false
        val published = mutableListOf<PersonaSwitchOutcome>()

        val controller = RoleplaySessionController(
            scope = this,
            isConnected = { true },
            canOpenInventory = { false },
            wearOutfitFolder = { _, _ ->
                wearCalled = true
                OutfitActionResult.Success(itemCount = 1)
            },
            selectAoSet = { true },
            sendTitlerCommand = { _, _ -> },
            formatOutfitOutcome = { FormattedOutfitActionOutcome("ok", isError = false) },
            formatSwitchOutcomeSummary = { "Switched with ${it.failures.size} failure(s)" },
            onSwitchOutcomePublished = { outcome, _ -> published += outcome },
            loadPersonas = { _, _ ->
                RoleplayPersonaStoreState(activePersonaId = null, personas = listOf(persona))
            },
            savePersonas = { _, _, _ -> },
            resolveAvatarId = { avatarId },
            resolveGridScope = { "agni" },
            syncChatOutboundOptions = {},
        )

        controller.loadPersonasForAvatar(avatarId)
        val _ = controller.activatePersona(persona)
        advanceUntilIdle()

        assertFalse("wearOutfitFolder must not run when canOpenInventory returns false", wearCalled)
        assertEquals(1, published.size)
        assertEquals(listOf(PersonaSwitchFailure.OutfitInventoryLocked), published.single().failures)
        assertFalse(published.single().outfitEquipped)
        assertTrue(published.single().aoSelected)
        assertTrue(published.single().titlerSent)
    }
}
