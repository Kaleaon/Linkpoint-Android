package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class WornAttachmentRlvaGatePolicyComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installTestResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { android.R.string.ok },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun resetTestResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSelf(session: ViewerSession, selfId: UUID) {
        val loginResult = LoginResult(
            agentId = selfId.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 1,
            simIp = "127.0.0.1",
            simPort = 9000,
            seedCapability = "",
            firstName = "Test",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = UUID.randomUUID().toString(),
            mfaHash = null,
            raw = emptyMap(),
        )
        ViewerSession::class.java.getDeclaredField("login").apply {
            isAccessible = true
            set(session, loginResult)
        }
        ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
            set(session, selfId)
        }
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
    }

    @Test
    fun resolveWornAttachmentRlvaGateStateHandlesTemporaryAttachmentsAndTouchLocks() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val selfId = UUID.randomUUID()
            val tempObjId = UUID.randomUUID()
            val hudObjId = UUID.randomUUID()
            val session = host.session
            configureConnectedSelf(session, selfId)
            session.scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = 47, position = Vec3(128f, 128f, 25f)))
            session.scene.putForTest(
                SimObject(
                    localId = 201L,
                    fullId = tempObjId,
                    parentId = 10L,
                    pcode = 9,
                    attachmentPoint = 1, // Chest
                    attachItemId = null,
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = 202L,
                    fullId = hudObjId,
                    parentId = 10L,
                    pcode = 9,
                    attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                    attachItemId = null,
                ),
            )

            // RLVa disabled -> opt-in guarantee returns allowed immediately.
            val disabledState = resolveWornAttachmentRlvaGateState(
                session = session,
                context = app,
                canMutate = true,
                rlvaEnabled = false,
                liveLocalId = 201L,
                detachItemId = null,
                isTemporary = true,
                resolvedPointName = "chest",
            )
            assertTrue(disabledState.canDetach)
            assertNull(disabledState.detachBlockReason)
            assertTrue(disabledState.canTouch)
            assertNull(disabledState.touchBlockReason)

            // Enable RLVa and lock temporary attachment + HUD touch.
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(tempObjId, "Temp Collar", "@detach=n")
            val _ = session.rlva.processCommand(hudObjId, "HUD Lock", "@touchhud=n")

            val lockedTemp = resolveWornAttachmentRlvaGateState(
                session = session,
                context = app,
                canMutate = true,
                rlvaEnabled = true,
                liveLocalId = 201L,
                detachItemId = null,
                isTemporary = true,
                resolvedPointName = "chest",
            )
            assertFalse(lockedTemp.canDetach)
            assertNotNull(lockedTemp.detachBlockReason)
            assertTrue(lockedTemp.canTouch)

            val lockedHud = resolveWornAttachmentRlvaGateState(
                session = session,
                context = app,
                canMutate = true,
                rlvaEnabled = true,
                liveLocalId = 202L,
                detachItemId = null,
                isTemporary = false,
                resolvedPointName = "hud top left",
            )
            assertFalse(lockedHud.canTouch)
            assertEquals(SessionNoticeReason.RlvaTouchRestricted.formatLocalized(app), lockedHud.touchBlockReason)

            // formatWornAttachmentTouchOutcome surfaces localized RLVa reason instead of generic failure.
            val blockedOutcome = formatWornAttachmentTouchOutcome(
                context = app,
                attachmentName = "Combat HUD",
                result = SessionActionResult.BlockedByRlva(
                    reason = "Touching objects is blocked by RLVa restrictions.",
                    typedReason = SessionNoticeReason.RlvaTouchRestricted,
                ),
            )
            assertTrue(blockedOutcome.isError)
            assertEquals(SessionNoticeReason.RlvaTouchRestricted.formatLocalized(app), blockedOutcome.text)
            assertFalse(
                blockedOutcome.text == app.getString(FeatureInventoryR.string.outfits_worn_attachment_touch_failed, "Combat HUD"),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun wornAttachmentRowCardAndAttachmentSummaryRowDisableLockedActionsAndReenableOnClear() {
        val entryId = UUID.randomUUID()
        val entry = MergedWornAttachment(
            key = "hud-$entryId",
            testTagId = entryId.toString(),
            name = "AO HUD",
            detachItemId = entryId,
            localId = 301L,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
        )
        val detachReason = "Detaching is restricted by RLVa"
        val touchReason = "Touching objects is blocked by RLVa restrictions."

        var activeDetachReason by mutableStateOf<String?>(detachReason)
        var activeTouchReason by mutableStateOf<String?>(touchReason)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(360.dp)) {
                    WornAttachmentRowCard(
                        entry = entry,
                        resolvedSlotLabel = "HUD Top Left",
                        matchedComplexity = null,
                        maxAvatarComplexity = 100_000,
                        isHud = true,
                        liveLocalId = 301L,
                        canTouch = activeTouchReason == null,
                        touchBlockReason = activeTouchReason,
                        onTouch = {},
                        canDetach = activeDetachReason == null,
                        detachBlockReason = activeDetachReason,
                        onDetach = {},
                        onOpenActions = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cof_attachment_touch_${entry.testTagId}").assertIsNotEnabled()
        composeRule.onNodeWithTag("cof_detach_${entry.testTagId}").assertIsNotEnabled()
        composeRule.onNodeWithTag("cof_attachment_detach_lock_${entry.testTagId}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("cof_attachment_touch_lock_${entry.testTagId}", useUnmergedTree = true).assertIsDisplayed()

        // Clearing restrictions re-enables both chips.
        composeRule.runOnIdle {
            activeDetachReason = null
            activeTouchReason = null
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cof_attachment_touch_${entry.testTagId}").assertIsEnabled()
        composeRule.onNodeWithTag("cof_detach_${entry.testTagId}").assertIsEnabled()
        composeRule.onNodeWithTag("cof_attachment_detach_lock_${entry.testTagId}", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("cof_attachment_touch_lock_${entry.testTagId}", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun wornAttachmentActionSheetDisablesTouchAndTakeOffWithLocalizedReasons() {
        val entryId = UUID.randomUUID()
        val entry = MergedWornAttachment(
            key = "att-$entryId",
            testTagId = entryId.toString(),
            name = "Locked Collar",
            detachItemId = entryId,
            localId = 401L,
            attachmentPoint = 39, // Neck
        )
        val touchReason = "Touching objects is blocked by RLVa restrictions."
        val detachReason = "Detaching this locked attachment is restricted by RLVa"

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                WornAttachmentActionSheet(
                    entry = entry,
                    slotLabel = "Neck",
                    fallbackSlotLabel = "Attachment",
                    liveLocalId = 401L,
                    isConnected = true,
                    isOutfitMutationBusy = false,
                    touchBlockReason = touchReason,
                    detachBlockReason = detachReason,
                    onDismiss = {},
                    onTouch = {},
                    onEditInBuildStudio = {},
                    onAttachTo = {},
                    onFindOriginal = {},
                    onTakeOff = {},
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("worn_attachment_action_touch").assertIsNotEnabled()
        composeRule.onNodeWithTag("worn_attachment_action_take_off").assertIsNotEnabled()
        composeRule.onNodeWithText(touchReason).assertIsDisplayed()
        composeRule.onNodeWithText(detachReason).assertIsDisplayed()
    }

    @Test
    fun attachmentSummaryRowDisablesDetachWhenLockedAndReenablesWhenCleared() {
        val itemId = UUID.randomUUID()
        val summary = WornAttachmentSummary(
            key = "bom-$itemId",
            name = "Mesh Jacket",
            attachmentPoint = 1, // Chest
            attachmentPointLabel = "Chest",
            isHud = false,
            bomChannelsBound = emptyList(),
            detachItemId = itemId,
            localId = 501L,
        )
        val lockReason = "Detaching from chest is restricted by RLVa"
        var activeReason by mutableStateOf<String?>(lockReason)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(360.dp)) {
                    AttachmentSummaryRow(
                        summary = summary,
                        onDetach = {},
                        detachEnabled = true,
                        detachBlockReason = activeReason,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bom_detach_$itemId").assertIsNotEnabled()
        composeRule.onNodeWithTag("bom_detach_lock_$itemId").assertIsDisplayed()
        composeRule.onNodeWithText(lockReason).assertIsDisplayed()

        composeRule.runOnIdle { activeReason = null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bom_detach_$itemId").assertIsEnabled()
        composeRule.onNodeWithTag("bom_detach_lock_$itemId").assertDoesNotExist()
    }
}
