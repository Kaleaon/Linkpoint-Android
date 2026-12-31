package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BuildStudioLiveNotecardEditTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val agentId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
    private val objectId = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
    private val itemId = UUID.fromString("cccccccc-3333-4333-8333-333333333333")

    private fun inspectInfo(
        ownerId: UUID = agentId,
        ownerMask: Long = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
    ) = ObjectInspectInfo(
        objectId = objectId,
        name = "Config Prim",
        ownerId = ownerId,
        ownerMask = ownerMask,
        baseMask = ownerMask,
    )

    private fun notecardItem(
        ownerId: UUID = agentId,
        ownerMask: Long = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
    ) = TaskInventoryItem(
        itemId = itemId,
        parentId = objectId,
        name = "Settings",
        description = "",
        assetType = 7,
        invType = 7,
        assetId = null,
        ownerId = ownerId,
        ownerMask = ownerMask,
        baseMask = ownerMask,
    )

    @Test
    fun allowsEditingWhenConnectedWithCapabilityRlvaAndModifyPermissions() {
        assertTrue(
            canEditLiveTaskNotecard(
                isConnected = true,
                hasUpdateNotecardTaskCap = true,
                rlvaAllowsViewNote = true,
                rlvaAllowsEdit = true,
                inspectInfo = inspectInfo(),
                item = notecardItem(),
                agentId = agentId,
                activeGroupId = null,
            ),
        )
    }

    @Test
    fun deniesEditingWhenDisconnectedOrCapabilityMissing() {
        assertFalse(
            canEditLiveTaskNotecard(
                isConnected = false,
                hasUpdateNotecardTaskCap = true,
                rlvaAllowsViewNote = true,
                rlvaAllowsEdit = true,
                inspectInfo = inspectInfo(),
                item = notecardItem(),
                agentId = agentId,
                activeGroupId = null,
            ),
        )
        assertFalse(
            canEditLiveTaskNotecard(
                isConnected = true,
                hasUpdateNotecardTaskCap = false,
                rlvaAllowsViewNote = true,
                rlvaAllowsEdit = true,
                inspectInfo = inspectInfo(),
                item = notecardItem(),
                agentId = agentId,
                activeGroupId = null,
            ),
        )
    }

    @Test
    fun deniesEditingWhenRlvaViewNoteOrEditBlocked() {
        assertFalse(
            canEditLiveTaskNotecard(
                isConnected = true,
                hasUpdateNotecardTaskCap = true,
                rlvaAllowsViewNote = false,
                rlvaAllowsEdit = true,
                inspectInfo = inspectInfo(),
                item = notecardItem(),
                agentId = agentId,
                activeGroupId = null,
            ),
        )
        assertFalse(
            canEditLiveTaskNotecard(
                isConnected = true,
                hasUpdateNotecardTaskCap = true,
                rlvaAllowsViewNote = true,
                rlvaAllowsEdit = false,
                inspectInfo = inspectInfo(),
                item = notecardItem(),
                agentId = agentId,
                activeGroupId = null,
            ),
        )
    }

    @Test
    fun deniesEditingWhenObjectOrItemLacksModifyPermission() {
        assertFalse(
            canEditLiveTaskNotecard(
                isConnected = true,
                hasUpdateNotecardTaskCap = true,
                rlvaAllowsViewNote = true,
                rlvaAllowsEdit = true,
                inspectInfo = inspectInfo(ownerMask = ObjectPermissionsLogic.PERM_COPY),
                item = notecardItem(),
                agentId = agentId,
                activeGroupId = null,
            ),
        )
        assertFalse(
            canEditLiveTaskNotecard(
                isConnected = true,
                hasUpdateNotecardTaskCap = true,
                rlvaAllowsViewNote = true,
                rlvaAllowsEdit = true,
                inspectInfo = inspectInfo(),
                item = notecardItem(ownerMask = ObjectPermissionsLogic.PERM_COPY),
                agentId = agentId,
                activeGroupId = null,
            ),
        )
    }
}
