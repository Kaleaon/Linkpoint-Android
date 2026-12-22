package app.linkpoint.core.tools

import app.linkpoint.core.net.Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PoseStandControllerTest {
    @Test
    fun activateSnapshotsAndPausesEnabledAoAndStopsNonStandAnimations() {
        val controller = PoseStandController()
        val existingAnim = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
        val secondAnim = UUID.fromString("15468e00-3400-bb66-cecc-646d7c14458e")

        val tx = controller.activate(
            stance = PoseStandStance.T_POSE,
            currentAoEnabled = true,
            activeAvatarAnimations = listOf(existingAnim, secondAnim, existingAnim, Messages.NULL_UUID),
            connected = true,
        )

        assertTrue(tx.state.active)
        assertEquals(PoseStandStance.T_POSE, tx.state.selectedStance)
        assertEquals(true, tx.state.rememberedAoEnabled)
        assertTrue(tx.state.aoPausedByStand)
        assertEquals(false, tx.aoEnabledChange)
        assertNull(tx.localPreviewAnimationId)
        assertNull(tx.state.localPreviewStance)
        assertTrue(tx.clearLocalPreview)
        assertEquals(
            listOf(
                existingAnim to false,
                secondAnim to false,
                PoseStandStance.T_POSE.animationId to true,
            ),
            tx.animationUpdates,
        )
    }

    @Test
    fun deactivateStopsStanceAndRestoresPriorEnabledAo() {
        val controller = PoseStandController()
        val _ = controller.activate(
            stance = PoseStandStance.ARMS_DOWNWARD,
            currentAoEnabled = true,
            connected = true,
        )

        val tx = controller.deactivate(connected = true)

        assertFalse(tx.state.active)
        assertFalse(tx.state.aoPausedByStand)
        assertNull(tx.state.rememberedAoEnabled)
        assertEquals(true, tx.aoEnabledChange)
        assertTrue(tx.clearLocalPreview)
        assertEquals(
            listOf(PoseStandStance.ARMS_DOWNWARD.animationId to false),
            tx.animationUpdates,
        )
    }

    @Test
    fun deactivateDoesNotEnableAoWhenAoWasAlreadyDisabled() {
        val controller = PoseStandController()
        val activateTx = controller.activate(
            stance = PoseStandStance.NEUTRAL_STAND,
            currentAoEnabled = false,
            connected = true,
        )
        assertNull(activateTx.aoEnabledChange)
        assertFalse(activateTx.state.aoPausedByStand)
        assertEquals(false, activateTx.state.rememberedAoEnabled)

        val deactivateTx = controller.deactivate(connected = true)
        assertFalse(deactivateTx.state.active)
        assertNull(deactivateTx.aoEnabledChange)
        assertEquals(
            listOf(PoseStandStance.NEUTRAL_STAND.animationId to false),
            deactivateTx.animationUpdates,
        )
    }

    @Test
    fun selectStanceWhileActiveStopsPriorAndStartsNewStance() {
        val controller = PoseStandController()
        val _ = controller.activate(
            stance = PoseStandStance.T_POSE,
            currentAoEnabled = true,
            connected = true,
        )

        for (nextStance in listOf(
            PoseStandStance.ARMS_DOWNWARD,
            PoseStandStance.ARMS_FORWARD,
            PoseStandStance.ARMS_STRAIGHT,
            PoseStandStance.ARMS_UPWARD,
            PoseStandStance.NEUTRAL_STAND,
            PoseStandStance.NEUTRAL_SIT,
        )) {
            val prevStance = controller.state.selectedStance
            val tx = controller.selectStance(nextStance, connected = true)
            assertTrue(tx.state.active)
            assertEquals(nextStance, tx.state.selectedStance)
            assertNull(tx.aoEnabledChange)
            assertEquals(
                listOf(
                    prevStance.animationId to false,
                    nextStance.animationId to true,
                ),
                tx.animationUpdates,
            )
        }
    }

    @Test
    fun selectStanceWhileInactiveOnlyUpdatesSelection() {
        val controller = PoseStandController()
        val tx = controller.selectStance(PoseStandStance.ARMS_FORWARD, connected = true)

        assertFalse(tx.state.active)
        assertEquals(PoseStandStance.ARMS_FORWARD, tx.state.selectedStance)
        assertTrue(tx.animationUpdates.isEmpty())
        assertNull(tx.localPreviewAnimationId)
    }

    @Test
    fun offlineActivationAppliesLocalPreviewWithoutSendingPackets() {
        val controller = PoseStandController()
        val activateTx = controller.activate(
            stance = PoseStandStance.T_POSE,
            currentAoEnabled = true,
            connected = false,
        )

        assertTrue(activateTx.state.active)
        assertTrue(activateTx.animationUpdates.isEmpty())
        assertEquals(PoseStandStance.T_POSE.animationId, activateTx.localPreviewAnimationId)
        assertEquals(PoseStandStance.T_POSE, activateTx.state.localPreviewStance)
        assertEquals(false, activateTx.aoEnabledChange)

        val switchTx = controller.selectStance(PoseStandStance.ARMS_UPWARD, connected = false)
        assertTrue(switchTx.animationUpdates.isEmpty())
        assertEquals(PoseStandStance.ARMS_UPWARD.animationId, switchTx.localPreviewAnimationId)
        assertEquals(PoseStandStance.ARMS_UPWARD, switchTx.state.localPreviewStance)

        val deactivateTx = controller.deactivate(connected = false)
        assertFalse(deactivateTx.state.active)
        assertTrue(deactivateTx.animationUpdates.isEmpty())
        assertTrue(deactivateTx.clearLocalPreview)
        assertNull(deactivateTx.state.localPreviewStance)
        assertEquals(true, deactivateTx.aoEnabledChange)
    }

    @Test
    fun regionChangeAndDisconnectRestoreAoAndStopStand() {
        val controller = PoseStandController()
        val _ = controller.activate(
            stance = PoseStandStance.ARMS_STRAIGHT,
            currentAoEnabled = true,
            connected = true,
        )

        val tpTx = controller.onRegionChanged(connected = true)
        assertFalse(tpTx.state.active)
        assertEquals(true, tpTx.aoEnabledChange)
        assertEquals(listOf(PoseStandStance.ARMS_STRAIGHT.animationId to false), tpTx.animationUpdates)

        val _ = controller.activate(
            stance = PoseStandStance.NEUTRAL_SIT,
            currentAoEnabled = true,
            connected = true,
        )

        val disconnectTx = controller.onDisconnected()
        assertFalse(disconnectTx.state.active)
        assertEquals(true, disconnectTx.aoEnabledChange)
        assertTrue(disconnectTx.animationUpdates.isEmpty())
        assertTrue(disconnectTx.clearLocalPreview)
    }

    @Test
    fun autoStandActivatesOnBodyShapeStudioOpenAndReleasesOnClose() {
        val controller = PoseStandController(initialAutoStand = true)

        val openTx = controller.onBodyShapeStudioOpened(
            currentAoEnabled = true,
            connected = true,
        )
        assertTrue(openTx.state.active)
        assertTrue(openTx.state.autoStandActivated)
        assertEquals(false, openTx.aoEnabledChange)
        assertEquals(listOf(PoseStandStance.T_POSE.animationId to true), openTx.animationUpdates)

        val closeTx = controller.onBodyShapeStudioClosed(connected = true)
        assertFalse(closeTx.state.active)
        assertFalse(closeTx.state.autoStandActivated)
        assertEquals(true, closeTx.aoEnabledChange)
        assertEquals(listOf(PoseStandStance.T_POSE.animationId to false), closeTx.animationUpdates)
    }

    @Test
    fun bodyShapeStudioCloseDoesNotReleaseManuallyActivatedPoseStand() {
        val controller = PoseStandController(initialAutoStand = true)
        val _ = controller.activate(
            stance = PoseStandStance.ARMS_FORWARD,
            currentAoEnabled = true,
            connected = true,
            triggeredByAutoStand = false,
        )

        val openTx = controller.onBodyShapeStudioOpened(currentAoEnabled = false, connected = true)
        assertTrue(openTx.state.active)
        assertFalse(openTx.state.autoStandActivated)

        val closeTx = controller.onBodyShapeStudioClosed(connected = true)
        assertTrue(closeTx.state.active)
        assertTrue(closeTx.animationUpdates.isEmpty())
    }

    @Test
    fun manualAoChangeWhileActivePreventsOverwriteOnDeactivate() {
        val controller = PoseStandController()
        val _ = controller.activate(
            stance = PoseStandStance.T_POSE,
            currentAoEnabled = true,
            connected = true,
        )
        assertTrue(controller.state.aoPausedByStand)

        val manualTx = controller.onManualAoChanged(enabled = false)
        assertFalse(manualTx.state.aoPausedByStand)

        val deactivateTx = controller.deactivate(connected = true)
        assertFalse(deactivateTx.state.active)
        assertNull(deactivateTx.aoEnabledChange)
    }

    @Test
    fun catalogContainsAllSevenUniqueCuratedNeutralStances() {
        assertEquals(7, PoseStandStance.entries.size)
        assertEquals(7, PoseStandStance.entries.map { it.animationId }.toSet().size)
        assertEquals(7, PoseStandStance.entries.map { it.id }.toSet().size)
        assertEquals(PoseStandStance.T_POSE, PoseStandStance.fromId("unknown"))
        assertEquals(PoseStandStance.NEUTRAL_SIT, PoseStandStance.fromId("neutral_sit"))
    }
}
