package app.linkpoint.core.inventory

import java.util.UUID

/**
 * Low-level sender that transmits real Second Life / OpenSim UDP inventory packets over an active circuit.
 */
interface UdpInventoryPacketSender {
    fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int)
    fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int)
    fun moveFolder(folderId: UUID, targetFolderId: UUID)
    fun removeFolder(folderId: UUID)
    fun purgeFolder(folderId: UUID)
    fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String = "")
    fun removeItem(itemId: UUID)
}

class UdpInventoryDataSource(
    private val packetSender: UdpInventoryPacketSender? = null,
    private val folderIdGenerator: () -> UUID = { UUID.randomUUID() },
) {
    val operationLog = mutableListOf<String>()

    fun copyFolder(folderId: String, targetFolderId: String): String {
        val resultId = "udp-copy-$folderId"
        operationLog.add("UDP:MoveInventoryFolder(folderId=$folderId, targetFolderId=$targetFolderId, copy=true)")
        if (packetSender != null) {
            val fid = parseUuidOrNull(folderId)
            val tid = parseUuidOrNull(targetFolderId)
            if (fid != null && tid != null) {
                packetSender.moveFolder(fid, tid)
            }
        }
        return resultId
    }

    fun moveFolder(folderId: String, targetFolderId: String): String {
        operationLog.add("UDP:MoveInventoryFolder(folderId=$folderId, targetFolderId=$targetFolderId, copy=false)")
        if (packetSender != null) {
            val fid = parseUuidOrNull(folderId)
            val tid = parseUuidOrNull(targetFolderId)
            if (fid != null && tid != null) {
                packetSender.moveFolder(fid, tid)
            }
        }
        return folderId
    }

    fun renameFolder(folderId: String, parentId: String, newName: String, folderType: Int = -1): String {
        operationLog.add("UDP:UpdateInventoryFolder(folderId=$folderId, parentId=$parentId, name=$newName, type=$folderType)")
        if (packetSender != null) {
            val fid = parseUuidOrNull(folderId)
            val pid = parseUuidOrNull(parentId) ?: UUID(0L, 0L)
            if (fid != null) {
                packetSender.updateFolder(fid, pid, newName, folderType)
            }
        }
        return folderId
    }

    fun moveItem(itemId: String, targetFolderId: String, newName: String = ""): String {
        val suffix = if (newName.isNotEmpty()) ", newName=$newName" else ""
        operationLog.add("UDP:MoveInventoryItem(itemId=$itemId, targetFolderId=$targetFolderId$suffix)")
        if (packetSender != null) {
            val iid = parseUuidOrNull(itemId)
            val tid = parseUuidOrNull(targetFolderId)
            if (iid != null && tid != null) {
                packetSender.moveItem(iid, tid, newName)
            }
        }
        return itemId
    }

    fun renameItem(itemId: String, currentFolderId: String, newName: String): String {
        operationLog.add("UDP:MoveInventoryItem(itemId=$itemId, targetFolderId=$currentFolderId, newName=$newName)")
        if (packetSender != null) {
            val iid = parseUuidOrNull(itemId)
            val fid = parseUuidOrNull(currentFolderId)
            if (iid != null && fid != null) {
                packetSender.moveItem(iid, fid, newName)
            }
        }
        return itemId
    }

    fun createFolder(parentId: String, name: String, folderType: Int = -1): String {
        operationLog.add("UDP:CreateInventoryFolder(parentId=$parentId, name=$name, type=$folderType)")
        if (packetSender != null) {
            val pid = parseUuidOrNull(parentId)
            if (pid != null) {
                val createdId = folderIdGenerator()
                packetSender.createFolder(createdId, pid, name, folderType)
                return createdId.toString()
            }
        }
        return "udp-folder-$name-$parentId"
    }

    fun deleteFolder(folderId: String): Boolean {
        operationLog.add("UDP:RemoveInventoryFolder(folderId=$folderId)")
        if (packetSender != null) {
            parseUuidOrNull(folderId)?.let { packetSender.removeFolder(it) }
        }
        return true
    }

    fun purgeFolder(folderId: String): Boolean {
        operationLog.add("UDP:PurgeInventoryDescendents(folderId=$folderId)")
        if (packetSender != null) {
            parseUuidOrNull(folderId)?.let { packetSender.purgeFolder(it) }
        }
        return true
    }

    fun deleteItem(itemId: String): Boolean {
        operationLog.add("UDP:RemoveInventoryItem(itemId=$itemId)")
        if (packetSender != null) {
            parseUuidOrNull(itemId)?.let { packetSender.removeItem(it) }
        }
        return true
    }

    private fun parseUuidOrNull(raw: String): UUID? = runCatching { UUID.fromString(raw) }.getOrNull()
}
