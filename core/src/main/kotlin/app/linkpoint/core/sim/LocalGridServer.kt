package app.linkpoint.core.sim

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.mcp.McpSelfSignedTls
import app.linkpoint.core.mcp.McpTlsServerIdentity
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.util.LocaleCollation
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Logger
import javax.net.ssl.SSLSocket

/** Resource budget configuration for [LocalGridServer] scaled by [app.linkpoint.core.DeviceTier]. */
data class LocalGridServerConfig(
    val maxHttpWorkers: Int = LocalGridServer.MAX_HTTP_WORKERS,
    val maxHttpQueueCapacity: Int = LocalGridServer.MAX_HTTP_QUEUE_CAPACITY,
    val maxHttpBodyBytes: Int = LocalGridServer.DEFAULT_MAX_BODY_BYTES,
    val udpSocketBufferBytes: Int = LocalGridServer.DEFAULT_UDP_SOCKET_BUFFER_BYTES,
    val maxImportedAssetBytes: Long = LocalGridServer.DEFAULT_MAX_IMPORTED_ASSET_BYTES,
    val maxImportedAssetCount: Int = LocalGridIarCodec.MAX_TAR_ENTRIES,
    val maxSavedLinksetSnapshots: Int = LocalGridServer.MAX_SAVED_PRIM_SNAPSHOTS,
) {
    init {
        require(maxHttpWorkers > 0) { "maxHttpWorkers must be positive" }
        require(maxHttpQueueCapacity > 0) { "maxHttpQueueCapacity must be positive" }
        require(maxHttpBodyBytes > 0) { "maxHttpBodyBytes must be positive" }
        require(udpSocketBufferBytes > 0) { "udpSocketBufferBytes must be positive" }
        require(maxImportedAssetBytes > 0L) { "maxImportedAssetBytes must be positive" }
        require(maxImportedAssetCount > 0) { "maxImportedAssetCount must be positive" }
        require(maxSavedLinksetSnapshots > 0) { "maxSavedLinksetSnapshots must be positive" }
    }
}

internal data class LocalGridAccount(
    val id: UUID,
    val first: String,
    val last: String,
    val root: UUID,
    val passwordHash: String? = null,
    val inventory: AccountInventory = AccountInventory(id, root),
)

internal class LocalGridPeer(
    val account: LocalGridAccount,
    val session: UUID,
    val circuitCode: Int,
    val capabilityToken: String,
    @Volatile var remote: InetSocketAddress,
    @Volatile var movementCompleted: Boolean = false,
    var physics: LocalSimPhysics.AvatarPhysicsState = defaultLocalGridSpawnState(),
    var input: LocalSimPhysics.AvatarControlInput = LocalSimPhysics.AvatarControlInput(),
    val yawTracker: LocalGridPeerYawTracker = LocalGridPeerYawTracker(),
    var pendingSitTargetId: UUID? = null,
    var pendingSitOffsetX: Float = 0f,
    var pendingSitOffsetY: Float = 0f,
    var pendingSitOffsetZ: Float = 0.55f,
)

/**
 * A deliberately small, single-region OpenSimulator-compatible runtime for Linkpoint visitors.
 *
 * This is a protocol sandbox, not a general OpenSim replacement: it implements the XML-RPC
 * login, seed capabilities, a small inventory tree, one UDP region, prim/avatar updates and
 * nearby chat. Script execution, physics, uploads and crossings are not implemented.
 */
class LocalGridServer(
    private val storageFile: File,
    private val advertisedHost: String,
    private val httpPort: Int = DEFAULT_HTTP_PORT,
    private val udpPort: Int = DEFAULT_UDP_PORT,
    private val bindAddress: String = "127.0.0.1",
    private val inviteCode: String? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    val config: LocalGridServerConfig = LocalGridServerConfig(),
    private val requireTls: Boolean = false,
) : AutoCloseable {
    data class Endpoint(
        val host: String,
        val httpPort: Int,
        val udpPort: Int,
        val tlsEnabled: Boolean = false,
        val tlsCertSha256Fingerprint: String? = null,
    ) {
        val httpScheme: String get() = if (tlsEnabled) "https" else "http"
        val loginUrl: String get() = "$httpScheme://$host:$httpPort/login"
    }

    private val accountByName = ConcurrentHashMap<String, LocalGridAccount>()
    private val peerByCircuit = ConcurrentHashMap<Int, LocalGridPeer>()
    private val peerByAgent = ConcurrentHashMap<UUID, LocalGridPeer>()
    private val capabilityOwners = ConcurrentHashMap<String, LocalGridCapabilityOwner>()
    private val loginFailures = ConcurrentHashMap<String, LocalGridAuthFailureBucket>()
    private val libraryInventory = AccountInventory(LIBRARY_OWNER_ID, LIBRARY_ROOT_ID, isLibrary = true)
    private val importedAssets = LocalGridImportedAssetStore(config.maxImportedAssetBytes, config.maxImportedAssetCount)
    private val sceneLock = Any()

    @Volatile private var sceneObjects: List<LocalScenePrim> = DEFAULT_SCENE_PRIMS

    @Volatile private var sceneColliders: List<LocalSimPhysics.PrimCollider> = SCENE_COLLIDERS
    private val sceneRevisionCounter = AtomicLong(0L)
    private var nextAllocatedLocalId: Long = INITIAL_DYNAMIC_LOCAL_ID
    private val taskSerialByFullId = HashMap<UUID, Int>()
    private val savedLinksetSnapshotsByAssetId = object : LinkedHashMap<UUID, LocalGridSavedLinksetSnapshot>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, LocalGridSavedLinksetSnapshot>?): Boolean = size > config.maxSavedLinksetSnapshots
    }
    private val taskXferStore = LocalGridTaskXferStore()
    private val activeHttpSockets = LocalGridHttpSocketRegistry()
    private val sequence = AtomicInteger()
    private val httpWorkerIds = AtomicInteger()

    @Volatile var lastActivityAtMs: Long = clock()

    private val mapTileLock = Any()

    @Volatile private var cachedMapTilePng: ByteArray? = null
    private val workers: ThreadPoolExecutor = ThreadPoolExecutor(
        config.maxHttpWorkers,
        config.maxHttpWorkers,
        DEFAULT_HTTP_WORKER_KEEP_ALIVE_SECONDS,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(config.maxHttpQueueCapacity),
        { runnable ->
            Thread(runnable, "linkpoint-local-grid-http-worker-${httpWorkerIds.incrementAndGet()}").apply {
                isDaemon = true
            }
        },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    @Volatile private var running = false

    @Volatile private var activeTlsIdentity: McpTlsServerIdentity? = null
    private var http: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private var acceptThread: Thread? = null
    private var udpThread: Thread? = null
    private var physicsScheduler: ScheduledExecutorService? = null

    private val physicsLoop = LocalGridPhysicsLoop(
        isRunning = { running },
        clock = clock,
        peerByAgent = peerByAgent,
        sceneObjects = { sceneObjects },
        sceneColliders = { sceneColliders },
        sendPacket = ::send,
        primitiveUpdate = ::encodePrimitiveUpdate,
    )

    private val httpRouter = LocalGridHttpRouter(
        object : LocalGridHttpStateBridge {
            override val advertisedHost: String get() = this@LocalGridServer.advertisedHost
            override val endpoint: Endpoint get() = this@LocalGridServer.endpoint
            override val inviteCode: String? get() = this@LocalGridServer.inviteCode
            override val maxHttpBodyBytes: Int get() = config.maxHttpBodyBytes
            override val clock: () -> Long get() = this@LocalGridServer.clock
            override val libraryInventory: AccountInventory get() = this@LocalGridServer.libraryInventory
            override val importedAssets: LocalGridImportedAssetStore get() = this@LocalGridServer.importedAssets
            override val capabilityOwners: ConcurrentHashMap<String, LocalGridCapabilityOwner>
                get() = this@LocalGridServer.capabilityOwners
            override val loginFailures: ConcurrentHashMap<String, LocalGridAuthFailureBucket>
                get() = this@LocalGridServer.loginFailures
            override val peerByCircuit: ConcurrentHashMap<Int, LocalGridPeer> get() = this@LocalGridServer.peerByCircuit
            override val peerByAgent: ConcurrentHashMap<UUID, LocalGridPeer> get() = this@LocalGridServer.peerByAgent

            override fun account(first: String, last: String): LocalGridAccount = this@LocalGridServer.account(first, last)
            override fun persistAccounts() = this@LocalGridServer.persistAccounts()
            override fun updatePhysicsSchedule() = physicsLoop.updatePhysicsSchedule()
            override fun getOrGenerateMapTilePng(): ByteArray = this@LocalGridServer.getOrGenerateMapTilePng()
        },
    )

    private val sceneBridge = object : LocalGridSceneBridge {
        override fun rezInventoryObject(
            peer: LocalGridPeer,
            item: InventoryItem,
            position: Vec3?,
            restoreSavedTransform: Boolean,
            removeItemFromInventory: Boolean,
        ): LocalGridRezResult = this@LocalGridServer.rezInventoryObject(
            peer = peer,
            item = item,
            position = position,
            restoreSavedTransform = restoreSavedTransform,
            removeItemFromInventory = removeItemFromInventory,
        )

        override fun deRezObjects(
            peer: LocalGridPeer,
            localIds: List<Long>,
            destination: Int,
            destFolderId: UUID,
            transactionId: UUID,
        ): LocalGridDeRezResult = this@LocalGridServer.deRezObjects(
            peer = peer,
            localIds = localIds,
            destination = destination,
            destFolderId = destFolderId,
            transactionId = transactionId,
        )

        override fun requestTaskInventory(localId: Long): LocalGridTaskInventoryReply? = this@LocalGridServer.requestTaskInventory(localId)

        override fun takeTaskXferPayload(filename: String, deleteOnCompletion: Boolean): ByteArray? = taskXferStore.take(filename, deleteOnCompletion)

        override fun updateTaskInventory(peer: LocalGridPeer, localId: Long, item: TaskInventoryItem): Boolean = this@LocalGridServer.updateTaskInventory(peer, localId, item)

        override fun moveTaskInventory(peer: LocalGridPeer, localId: Long, itemId: UUID, folderId: UUID): InventoryItem? = this@LocalGridServer.moveTaskInventory(peer, localId, itemId, folderId)

        override fun removeTaskInventory(localId: Long, itemId: UUID): Boolean = this@LocalGridServer.removeTaskInventory(localId, itemId)
    }

    private val udpDispatcher = LocalGridUdpDispatcher(
        clock = clock,
        peerByCircuit = peerByCircuit,
        peerByAgent = peerByAgent,
        capabilityOwners = capabilityOwners,
        libraryInventory = libraryInventory,
        sceneColliders = { sceneColliders },
        physicsLoop = physicsLoop,
        sceneBridge = sceneBridge,
        sendPacket = ::send,
    )

    val endpoint: Endpoint
        get() = Endpoint(
            host = advertisedHost,
            httpPort = http?.localPort ?: httpPort,
            udpPort = udp?.localPort ?: udpPort,
            tlsEnabled = activeTlsIdentity != null,
            tlsCertSha256Fingerprint = activeTlsIdentity?.sha256Fingerprint,
        )
    val connectedPeerCount: Int get() = peerByAgent.size
    val sceneRevision: Long get() = sceneRevisionCounter.get()
    internal val httpWorkerMaxPoolSize: Int get() = workers.maximumPoolSize
    internal val httpQueueCapacity: Int get() = config.maxHttpQueueCapacity
    internal val maxHttpBodyBytes: Int get() = config.maxHttpBodyBytes
    internal val targetUdpBufferBytes: Int get() = config.udpSocketBufferBytes
    internal val maxImportedAssetBytes: Long get() = config.maxImportedAssetBytes
    internal val maxSavedLinksetSnapshots: Int get() = config.maxSavedLinksetSnapshots
    internal val importedAssetBytesTotal: Long get() = importedAssets.retainedBytes()
    internal val importedAssetCount: Int get() = importedAssets.size()
    internal val hasCachedMapTile: Boolean get() = cachedMapTilePng != null
    internal val trackedLoginFailureCount: Int get() = loginFailures.size
    internal val currentHttpKeepAliveMs: Long get() = workers.getKeepAliveTime(TimeUnit.MILLISECONDS)
    internal val isPhysicsLoopActive: Boolean get() = physicsLoop.isPhysicsLoopActive
    internal val savedLinksetSnapshotCount: Int get() = synchronized(sceneLock) { savedLinksetSnapshotsByAssetId.size }

    internal fun clearSavedLinksetSnapshots() {
        synchronized(sceneLock) {
            savedLinksetSnapshotsByAssetId.clear()
        }
    }

    @Synchronized
    fun start(): LocalGridServer {
        check(!running) { "Local simulator is already running" }
        loadAccounts()
        val address = InetAddress.getByName(bindAddress)
        val useTls = requireTls || !address.isLoopbackAddress
        val tlsIdentity = if (useTls) {
            McpSelfSignedTls.create(address, commonName = "Linkpoint Local Region")
        } else {
            null
        }
        val httpSocket: ServerSocket = if (tlsIdentity != null) {
            tlsIdentity.createServerSocket(httpPort, 32, address)
        } else {
            ServerSocket()
        }
        val udpSocket = DatagramSocket(null)
        try {
            if (tlsIdentity == null) {
                httpSocket.reuseAddress = true
                httpSocket.bind(InetSocketAddress(address, httpPort), 32)
            }
            udpSocket.reuseAddress = true
            val targetUdpBuffer = config.udpSocketBufferBytes
            val _ = runCatching {
                udpSocket.receiveBufferSize = targetUdpBuffer
                udpSocket.sendBufferSize = targetUdpBuffer
            }
            udpSocket.bind(InetSocketAddress(address, udpPort))
        } catch (e: Exception) {
            httpSocket.close()
            udpSocket.close()
            throw e
        }
        activeTlsIdentity = tlsIdentity
        http = httpSocket
        udp = udpSocket
        lastActivityAtMs = clock()
        running = true
        acceptThread = Thread(::acceptHttp, "linkpoint-local-grid-http").apply {
            isDaemon = true
            start()
        }
        udpThread = Thread(::serveUdp, "linkpoint-local-grid-udp").apply {
            isDaemon = true
            start()
        }
        physicsScheduler = physicsLoop.startScheduler()
        return this
    }

    /** Lists all persisted local resident accounts. */
    fun listAccounts(): List<LocalGridAccountInfo> = accountByName.values
        .map { LocalGridAccountInfo(it.id, it.root, it.first, it.last, it.passwordHash) }
        .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.fullName })

    /** Creates a new local resident account with an optional per-account password and persists it. */
    fun createAccount(first: String, last: String, password: String? = null): LocalGridAccountInfo {
        val created = LocalGridAccountStore.createAccount(storageFile, first, last, password)
        val key = LocalGridAccountStore.accountKey(created.firstName, created.lastName)
        accountByName[key] = LocalGridAccount(
            id = created.id,
            first = created.firstName,
            last = created.lastName,
            root = created.rootFolderId,
            passwordHash = created.passwordHash,
        )
        return created
    }

    /** Resets the password for an existing local resident account and persists it. */
    fun resetPassword(first: String, last: String, newPassword: String): LocalGridAccountInfo {
        val updated = LocalGridAccountStore.resetPassword(storageFile, first, last, newPassword)
        val key = LocalGridAccountStore.accountKey(updated.firstName, updated.lastName)
        accountByName.compute(key) { _, prev ->
            if (prev != null) {
                prev.copy(passwordHash = updated.passwordHash)
            } else {
                LocalGridAccount(
                    id = updated.id,
                    first = updated.firstName,
                    last = updated.lastName,
                    root = updated.rootFolderId,
                    passwordHash = updated.passwordHash,
                )
            }
        }
        return updated
    }

    /** Returns a snapshot of the local region's hosted scene prims. */
    fun sceneObjectsSnapshot(): List<LocalScenePrim> = sceneObjects.toList()

    /**
     * Exports the local region's current scene prims and referenced bundled assets into a `.oar`
     * archive stream.
     */
    fun exportOar(
        output: OutputStream,
        additionalAssets: Map<UUID, OarArchiveAsset> = emptyMap(),
    ): OarExportResult {
        val prims = sceneObjects.toList()
        val referencedTypes = LocalGridOarCodec.collectReferencedAssetTypes(prims)
        val bundledAssets = LinkedHashMap<UUID, OarArchiveAsset>(referencedTypes.size + additionalAssets.size)
        val materialPayloads = ArrayList<ByteArray>()

        fun resolveOarAsset(assetId: UUID, fallbackAssetType: Int): OarArchiveAsset? {
            val extra = additionalAssets[assetId]
            if (extra != null && extra.data.isNotEmpty()) {
                return extra
            }
            val record = importedAssets.getRecord(assetId) ?: return null
            if (record.bytes.isEmpty()) return null
            val resolvedType = record.oarAssetType ?: fallbackAssetType
            val suffix = record.oarExtension?.takeIf { it.isNotBlank() }
                ?: LocalGridOarCodec.assetFileSuffixForType(resolvedType)
            return OarArchiveAsset(
                assetId = assetId,
                assetType = resolvedType,
                extension = suffix,
                path = "assets/${assetId}_$suffix",
                data = record.bytes,
            )
        }

        for ((assetId, assetType) in referencedTypes) {
            val resolved = resolveOarAsset(assetId, assetType) ?: continue
            bundledAssets[assetId] = resolved
            if (assetType == LocalGridOarCodec.ASSET_TYPE_MATERIAL ||
                resolved.assetType == LocalGridOarCodec.ASSET_TYPE_MATERIAL
            ) {
                materialPayloads += resolved.data
            }
        }
        // Include textures referenced by live PBR materials (including KHR extension slots).
        for (materialBytes in materialPayloads) {
            val material = runCatching { GltfMaterial.parseAsset(materialBytes) }.getOrNull() ?: continue
            for (texId in material.referencedTextureIds()) {
                if (texId in bundledAssets) continue
                val resolvedTex = resolveOarAsset(texId, LocalGridOarCodec.ASSET_TYPE_TEXTURE) ?: continue
                bundledAssets[texId] = resolvedTex
            }
        }
        // Include any additional assets that were explicitly supplied.
        for ((assetId, extra) in additionalAssets) {
            if (assetId !in bundledAssets && extra.data.isNotEmpty()) {
                bundledAssets[assetId] = extra
            }
        }
        return LocalGridOarCodec.exportOar(
            regionName = REGION_NAME,
            prims = prims,
            output = output,
            assets = bundledAssets,
        )
    }

    /**
     * Imports scene prims and bundled `assets/` payloads from a `.oar` archive stream, committing
     * admitted assets into [importedAssets] before replacing hosted scene objects and broadcasting
     * updates to connected peers.
     */
    fun importOar(
        input: InputStream,
        limits: OarReadLimits = OarReadLimits(),
    ): OarImportResult {
        val effectiveLimits = limits.copy(
            maxAssetBytes = minOf(limits.maxAssetBytes, config.maxImportedAssetBytes),
            maxAssetCount = minOf(limits.maxAssetCount, config.maxImportedAssetCount),
        )
        val parsed = LocalGridOarCodec.importOar(input, effectiveLimits)
        val committedIds = if (parsed.assets.isNotEmpty()) {
            val records = LinkedHashMap<UUID, ImportedAssetRecord>(parsed.assets.size)
            for ((assetId, asset) in parsed.assets) {
                records[assetId] = LocalGridImportedAssetStore.fromOarAsset(asset)
            }
            importedAssets.putRecordsWithinBudget(records)
        } else {
            emptySet()
        }
        val committedAssets = if (committedIds.size == parsed.assets.size) {
            parsed.assets
        } else {
            parsed.assets.filterKeys { it in committedIds }
        }
        val storeSkipped = parsed.assets.size - committedAssets.size
        if (parsed.prims.isNotEmpty()) {
            replaceSceneObjects(parsed.prims)
        }
        return parsed.copy(
            assets = committedAssets,
            loadedAssetCount = committedAssets.size,
            skippedAssetCount = parsed.skippedAssetCount + storeSkipped,
        )
    }

    /**
     * Parses and imports an OpenSim `.iar` inventory archive stream into [LocalGridServer]'s
     * library and active resident inventories, storing bundled assets offline.
     */
    fun importIar(
        input: InputStream,
        selectedFolderIds: Set<UUID>? = null,
        limits: IarReadLimits = IarReadLimits(),
    ): IarImportSummary {
        val parsed = LocalGridIarCodec.inspectIar(input, limits)
        return importParsedIar(parsed, selectedFolderIds = selectedFolderIds)
    }

    /**
     * Imports a previously inspected [IarInspectResult] (optionally filtered to [selectedFolderIds]
     * and their descendants) into [LocalGridServer]'s inventory and local asset store.
     */
    fun importParsedIar(
        parsed: IarInspectResult,
        selectedFolderIds: Set<UUID>? = null,
    ): IarImportSummary {
        val includedFolderIds = resolveIncludedIarFolderIds(parsed, selectedFolderIds)
        val selectedFolders = parsed.folders.filter { it.id in includedFolderIds }
        val selectedItems = parsed.items.filter { item ->
            if (selectedFolderIds == null) {
                true
            } else {
                item.parentFolderId in includedFolderIds
            }
        }
        val referencedAssetIds = selectedItems.mapNotNull { it.assetId }.toSet()
        val assetsToImport = if (selectedFolderIds == null) {
            parsed.assets
        } else {
            parsed.assets.filterKeys { it in referencedAssetIds }
        }
        AccountInventory.validateImportedIarFolders(
            archiveRootId = parsed.rootFolderId,
            foldersToMerge = selectedFolders,
            includedFolderIds = includedFolderIds,
        )
        importedAssets.putBatchCopy(assetsToImport)

        val libraryDelta = libraryInventory.mergeImportedIar(
            ownerId = LIBRARY_OWNER_ID,
            parsed = parsed,
            foldersToMerge = selectedFolders,
            itemsToMerge = selectedItems,
            includedFolderIds = includedFolderIds,
        )
        val deltasByAccountId = HashMap<UUID, MergedIarDelta>()
        for (account in accountByName.values) {
            deltasByAccountId[account.id] = account.inventory.mergeImportedIar(
                ownerId = account.id,
                parsed = parsed,
                foldersToMerge = selectedFolders,
                itemsToMerge = selectedItems,
                includedFolderIds = includedFolderIds,
            )
        }
        if (running && peerByAgent.isNotEmpty()) {
            val transactionId = UUID.randomUUID()
            val maxDatagramBytes = minOf(MAX_UDP_DATAGRAM_BYTES, MAX_BULK_UPDATE_DATAGRAM_BYTES)
            for (peer in peerByAgent.values) {
                val delta = deltasByAccountId[peer.account.id] ?: continue
                if (delta.folders.isEmpty() && delta.items.isEmpty()) continue
                val packets = Messages.bulkUpdateInventoryChunks(
                    agentId = peer.account.id,
                    transactionId = transactionId,
                    folders = delta.folders,
                    items = delta.items,
                    maxDatagramBytes = maxDatagramBytes,
                )
                for (packet in packets) {
                    send(peer, packet)
                }
            }
        }

        return IarImportSummary(
            importedFolderCount = selectedFolders.size,
            importedItemCount = selectedItems.size,
            importedAssetCount = assetsToImport.size,
            targetRootFolderId = libraryDelta.importRootId,
        )
    }

    /** Returns a copy of raw asset bytes previously imported from an `.iar` archive, if present. */
    fun importedAssetBytes(assetId: UUID): ByteArray? = importedAssets.get(assetId)?.copyOf()

    /** Returns a snapshot of folders currently hosted in the local grid's shared library inventory. */
    fun libraryFoldersSnapshot(): List<InventoryFolder> = libraryInventory.foldersSnapshot()

    /** Returns a snapshot of items currently hosted in the local grid's shared library inventory. */
    fun libraryItemsSnapshot(): List<InventoryItem> = libraryInventory.itemsSnapshot()

    private fun resolveIncludedIarFolderIds(
        parsed: IarInspectResult,
        selectedFolderIds: Set<UUID>?,
    ): Set<UUID> {
        if (selectedFolderIds == null) {
            return parsed.folders.mapTo(LinkedHashSet()) { it.id }
        }
        val childrenByParent = parsed.folders.groupBy { it.parentId }
        val result = LinkedHashSet<UUID>()
        val queue = ArrayDeque<UUID>()
        for (id in selectedFolderIds) {
            if (parsed.folders.any { it.id == id }) {
                queue.add(id)
            }
        }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (result.add(current)) {
                childrenByParent[current].orEmpty().forEach { child -> queue.add(child.id) }
            }
        }
        return result
    }

    /**
     * Reclaims cached server memory and idle worker resources in response to an Android
     * memory-trim signal without disconnecting active peers.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        synchronized(mapTileLock) {
            cachedMapTilePng = null
        }
        httpRouter.trimLoginFailures(tier)
        trimSavedLinksetSnapshots(tier)
        workers.purge()
        when (tier) {
            MemoryTrimTier.MODERATE -> Unit
            MemoryTrimTier.NORMAL -> workers.setKeepAliveTime(1L, TimeUnit.SECONDS)
            MemoryTrimTier.AGGRESSIVE -> workers.setKeepAliveTime(1L, TimeUnit.MILLISECONDS)
        }
    }

    private fun trimSavedLinksetSnapshots(tier: MemoryTrimTier) {
        if (tier == MemoryTrimTier.MODERATE) return
        val snapshotKeys = synchronized(sceneLock) {
            savedLinksetSnapshotsByAssetId.keys.toList()
        }
        if (snapshotKeys.isEmpty()) return
        val backedKeys = snapshotKeys.filter { importedAssets.contains(it) }
        if (backedKeys.isEmpty()) return
        val keysToEvict = when (tier) {
            MemoryTrimTier.MODERATE -> return
            MemoryTrimTier.NORMAL -> backedKeys.subList(0, (backedKeys.size + 1) / 2)
            MemoryTrimTier.AGGRESSIVE -> backedKeys
        }
        synchronized(sceneLock) {
            for (assetId in keysToEvict) {
                val _ = savedLinksetSnapshotsByAssetId.remove(assetId)
            }
        }
    }

    /**
     * Loads bundled assets and LLSD-encoded PBR materials from [project] into this server's
     * unified asset store within [config] byte and count budgets so `/asset/<token>` serves them
     * immediately. Existing entries (such as active `.iar` inventory assets) are preserved.
     */
    fun importProjectAssets(project: PrimforgeProject): Set<UUID> {
        if (project.assets.isEmpty() && project.pbrMaterials.isEmpty()) return emptySet()
        val records = LinkedHashMap<UUID, ImportedAssetRecord>(project.assets.size + project.pbrMaterials.size)
        for ((matId, material) in project.pbrMaterials) {
            records[matId] = LocalGridImportedAssetStore.fromGltfMaterial(material)
        }
        for ((assetId, bundled) in project.assets) {
            if (assetId in records || bundled.bytes.isEmpty()) continue
            records[assetId] = LocalGridImportedAssetStore.fromPfsAsset(bundled)
        }
        return importedAssets.putRecordsWithinBudget(records)
    }

    /**
     * Collects live referenced PBR materials and bundled assets from this server's unified asset
     * store for [prims], merging any caller-supplied [pbrMaterials] and [assets] with caller
     * entries taking precedence.
     */
    fun collectProjectAssets(
        prims: List<LocalScenePrim> = sceneObjectsSnapshot(),
        pbrMaterials: Map<UUID, GltfMaterial> = emptyMap(),
        assets: Map<UUID, PfsBundledAsset> = emptyMap(),
    ): LocalGridProjectAssets {
        val referencedMaterialIds = PrimforgeProjectCodec.collectReferencedMaterialIds(prims)
        val candidatePbrMaterials = LinkedHashMap<UUID, GltfMaterial>(referencedMaterialIds.size + pbrMaterials.size)
        for (matId in referencedMaterialIds) {
            if (matId in pbrMaterials) continue
            val record = importedAssets.getRecord(matId) ?: continue
            val parsed = LocalGridImportedAssetStore.tryParseStoredMaterial(record) ?: continue
            candidatePbrMaterials[matId] = parsed
        }
        candidatePbrMaterials.putAll(pbrMaterials)

        val liveRefs = PrimforgeProjectCodec.collectLiveAssetReferences(
            prims = prims,
            pbrMaterials = candidatePbrMaterials,
        )
        val referencedTypes = LocalGridOarCodec.collectReferencedAssetTypes(prims)
        val sculptAssetIds = HashSet<UUID>()
        for (prim in prims) {
            val sculpt = prim.sculpt
            if (sculpt != null && sculpt.kind != SculptKind.MESH) {
                val _ = sculptAssetIds.add(sculpt.assetId)
            }
        }

        val mergedAssets = LinkedHashMap<UUID, PfsBundledAsset>(liveRefs.referencedAssetIds.size + assets.size)
        for (assetId in liveRefs.referencedAssetIds) {
            // Live PBR materials are emitted from liveRefs.pbrMaterials as canonical glTF JSON.
            if (assetId in liveRefs.pbrMaterials) continue
            val record = importedAssets.getRecord(assetId) ?: continue
            if (record.bytes.isEmpty()) continue
            val kind = when {
                record.pfsKind != null -> record.pfsKind

                assetId in sculptAssetIds -> PfsAssetKind.SCULPT

                else -> referencedTypes[assetId]?.let(LocalGridImportedAssetStore::pfsKindFromOarAssetType)
                    ?: PfsAssetKind.BINARY
            }
            val extension = record.pfsExtension?.takeIf { it.isNotBlank() } ?: kind.defaultExtension
            mergedAssets[assetId] = PfsBundledAsset(
                id = assetId,
                extension = extension,
                bytes = record.bytes,
                kind = kind,
            )
        }
        for ((assetId, asset) in assets) {
            if (assetId in liveRefs.referencedAssetIds) {
                mergedAssets[assetId] = asset
            }
        }
        return LocalGridProjectAssets(
            pbrMaterials = liveRefs.pbrMaterials,
            assets = mergedAssets,
        )
    }

    /** Exports the local region's current scene prims and live assets into a versioned `.pfs` ZIP package. */
    fun exportPfs(
        output: OutputStream,
        projectName: String = REGION_NAME,
        pbrMaterials: Map<UUID, GltfMaterial> = emptyMap(),
        assets: Map<UUID, PfsBundledAsset> = emptyMap(),
    ): PfsExportResult {
        val prims = sceneObjects.toList()
        val collected = collectProjectAssets(
            prims = prims,
            pbrMaterials = pbrMaterials,
            assets = assets,
        )
        return PrimforgeProjectCodec.write(
            project = PrimforgeProject(
                manifest = PfsManifest(projectName = projectName),
                regionName = REGION_NAME,
                prims = prims,
                pbrMaterials = collected.pbrMaterials,
                assets = collected.assets,
            ),
            output = output,
        )
    }

    /**
     * Imports scene prims and bundled assets from a `.pfs` ZIP package or legacy JSON studio plan,
     * committing admitted assets into [importedAssets] before replacing hosted scene objects and
     * broadcasting updates to connected peers.
     */
    fun importPfs(
        input: InputStream,
        limits: PfsReadLimits = PfsReadLimits(),
        migrations: List<PfsSchemaMigration> = PrimforgeProjectCodec.DEFAULT_MIGRATIONS,
    ): PfsImportResult {
        val result = StudioPlanCodec.readProjectResult(
            input = input,
            limits = limits,
            migrations = migrations,
        )
        val _ = importProjectAssets(result.project)
        if (result.project.prims.isNotEmpty()) {
            replaceSceneObjects(result.project.prims)
        }
        return result
    }

    /**
     * Replaces the local region's scene prims, unseats peers whose seated prim was removed or
     * replaced, syncs seated peers whose occupied prim moved, rotated, or scaled, clears stale
     * pending sit targets, sends `KillObject` for removed local IDs, and broadcasts updated
     * `ObjectUpdate` packets to peers.
     */
    fun replaceSceneObjects(prims: List<LocalScenePrim>) {
        val nextPrims = prims.toList()
        val newByLocalId = nextPrims.associateBy { it.localId }
        val newColliders = nextPrims.map { toLocalGridPrimCollider(it, newByLocalId) }
        val newCollidersByLocalId = newColliders.associateBy { it.localId }
        val previousPrims = synchronized(sceneLock) {
            val prev = sceneObjects
            sceneObjects = nextPrims
            sceneColliders = newColliders
            val _ = sceneRevisionCounter.incrementAndGet()
            prev
        }
        synchronized(mapTileLock) {
            cachedMapTilePng = null
        }
        val newFullIds = nextPrims.mapTo(HashSet(nextPrims.size)) { it.fullId }
        val removedLocalIds = previousPrims
            .mapNotNull { prev -> prev.localId.takeIf { it !in newByLocalId } }
            .distinct()
        val invalidatedSeatLocalIds = previousPrims
            .mapNotNull { prev ->
                val replacement = newByLocalId[prev.localId]
                prev.localId.takeIf { replacement == null || replacement.fullId != prev.fullId }
            }
            .toHashSet()

        val peers = peerByAgent.values.toList()
        val avatarUpdates = ArrayList<Pair<Outgoing, Outgoing?>>()
        for (peer in peers) {
            val updated = synchronized(peer) {
                val pending = peer.pendingSitTargetId
                if (pending != null && pending !in newFullIds) {
                    peer.pendingSitTargetId = null
                }
                val prev = peer.physics
                val seatedId = prev.seatedOnLocalId
                if (seatedId != 0L && (seatedId in invalidatedSeatLocalIds || seatedId !in newByLocalId)) {
                    val stepped = LocalSimPhysics.step(
                        state = prev,
                        input = peer.input.copy(controlFlags = AgentControl.STAND_UP),
                        colliders = newColliders,
                        terrainHeight = TERRAIN_HEIGHT,
                        dt = LocalSimPhysics.FIXED_DT,
                    )
                    val next = peer.yawTracker.reconcileSeatingTransition(prev, stepped)
                    peer.physics = next
                    peer.input = peer.input.copy(controlFlags = peer.input.controlFlags and AgentControl.STAND_UP.inv())
                    peer.yawTracker.clearDirty()
                    val prevAnims = animationsFor(prev)
                    val nextAnims = animationsFor(next)
                    val animsChanged = if (nextAnims != prevAnims) nextAnims else null
                    next to animsChanged
                } else if (seatedId != 0L) {
                    val seatCollider = newCollidersByLocalId[seatedId]
                    val next = seatCollider?.let { LocalSimPhysics.syncSeatedPrim(prev, it) }
                    if (next != null && next != prev) {
                        peer.physics = next
                        next to null
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            if (updated != null) {
                val (state, animsChanged) = updated
                avatarUpdates += physicsLoop.avatarUpdate(peer, state) to
                    animsChanged?.let { physicsLoop.avatarAnimation(peer.account.id, it) }
            }
        }

        val killPackets = physicsLoop.killObjects(removedLocalIds)
        val primUpdates = nextPrims.map(::encodePrimitiveUpdate)
        for (peer in peers) {
            for ((avatarMsg, animMsg) in avatarUpdates) {
                send(peer, avatarMsg)
                if (animMsg != null) {
                    send(peer, animMsg)
                }
            }
            for (killMsg in killPackets) {
                send(peer, killMsg)
            }
            for (primMsg in primUpdates) {
                send(peer, primMsg)
            }
        }
    }

    private fun resolveLinksetSnapshot(item: InventoryItem): Pair<LocalGridSavedLinksetSnapshot?, Boolean> {
        val assetId = item.assetId
        if (assetId == null) {
            logger.warning("Inventory item '${item.name}' (${item.id}) has no assetId; falling back to default cube")
            return null to false
        }
        synchronized(sceneLock) {
            savedLinksetSnapshotsByAssetId[assetId]
        }?.let { return it to false }

        val record = importedAssets.getRecord(assetId)
        if (record == null || record.bytes.isEmpty()) {
            logger.warning("Object asset $assetId for inventory item '${item.name}' was not found; falling back to default cube")
            return null to false
        }
        val parsed = try {
            LocalGridOarCodec.parseSceneObjectGroupXml(
                data = record.bytes,
                fallbackName = item.name.ifBlank { "Object" },
            )
        } catch (e: Exception) {
            logger.warning(
                "Failed to parse SceneObjectGroup XML for asset $assetId ('${item.name}'): " +
                    "${e.message ?: e::class.simpleName}; falling back to default cube",
            )
            return null to false
        }
        if (parsed == null) {
            logger.warning("Object asset $assetId ('${item.name}') contained no valid SceneObjectPart; falling back to default cube")
            return null to false
        }
        return parsed to true
    }

    private fun rezInventoryObject(
        peer: LocalGridPeer,
        item: InventoryItem,
        position: Vec3?,
        restoreSavedTransform: Boolean,
        removeItemFromInventory: Boolean,
    ): LocalGridRezResult {
        val peerPhysics = synchronized(peer) { peer.physics }
        val (saved, parsedFromXml) = resolveLinksetSnapshot(item)
        val (createdRoot, createdChildren) = synchronized(sceneLock) {
            if (parsedFromXml && saved != null && item.assetId != null) {
                savedLinksetSnapshotsByAssetId[item.assetId] = saved
            }
            val maxExisting = sceneObjects.maxOfOrNull { it.localId } ?: 0L
            if (nextAllocatedLocalId <= maxExisting) {
                nextAllocatedLocalId = maxExisting + 1L
            }
            val rootLocalId = nextAllocatedLocalId++
            val rootFullId = UUID.randomUUID()
            val defaultX = (peerPhysics.x + kotlin.math.cos(peerPhysics.yaw) * 2.0f).coerceIn(1f, 255f)
            val defaultY = (peerPhysics.y + kotlin.math.sin(peerPhysics.yaw) * 2.0f).coerceIn(1f, 255f)
            val defaultZ = maxOf(peerPhysics.z, TERRAIN_HEIGHT + 0.5f).coerceIn(TERRAIN_HEIGHT + 0.25f, 4096f)
            val spawnX: Float
            val spawnY: Float
            val spawnZ: Float
            if (restoreSavedTransform && saved != null) {
                spawnX = saved.root.x.coerceIn(1f, 255f)
                spawnY = saved.root.y.coerceIn(1f, 255f)
                spawnZ = saved.root.z.coerceIn(TERRAIN_HEIGHT + 0.25f, 4096f)
            } else if (position != null && position.x.isFinite() && position.y.isFinite() && position.z.isFinite()) {
                spawnX = position.x.coerceIn(1f, 255f)
                spawnY = position.y.coerceIn(1f, 255f)
                spawnZ = position.z.coerceIn(TERRAIN_HEIGHT + 0.25f, 4096f)
            } else {
                spawnX = defaultX
                spawnY = defaultY
                spawnZ = defaultZ
            }
            val resolvedName = item.name.ifBlank { saved?.root?.name?.ifBlank { "Object" } ?: "Object" }
            val rootInspectInfo = (saved?.root?.inspectInfo ?: ObjectInspectInfo(objectId = rootFullId)).copy(
                objectId = rootFullId,
                name = resolvedName,
                description = item.description,
                creatorId = item.creatorId.takeIf { it != Messages.NULL_UUID }
                    ?: saved?.root?.inspectInfo?.creatorId
                    ?: peer.account.id,
                ownerId = peer.account.id,
                groupId = item.groupId.takeIf { it != Messages.NULL_UUID },
                baseMask = item.baseMask,
                ownerMask = item.ownerMask,
                groupMask = item.groupMask,
                everyoneMask = item.everyoneMask,
                nextOwnerMask = item.nextOwnerMask,
                saleType = item.saleType,
                salePrice = item.salePrice,
                creationDate = item.creationDate.toLong(),
            )
            val root = if (saved != null) {
                saved.root.copy(
                    localId = rootLocalId,
                    name = resolvedName,
                    x = spawnX,
                    y = spawnY,
                    z = spawnZ,
                    fullId = rootFullId,
                    parentId = 0L,
                    inspectInfo = rootInspectInfo,
                    taskInventory = saved.root.taskInventory.map { it.copy(parentId = rootFullId) },
                )
            } else {
                LocalScenePrim(
                    localId = rootLocalId,
                    name = resolvedName,
                    x = spawnX,
                    y = spawnY,
                    z = spawnZ,
                    sx = 0.5f,
                    sy = 0.5f,
                    sz = 0.5f,
                    fullId = rootFullId,
                    rotation = Quat.IDENTITY,
                    inspectInfo = rootInspectInfo,
                )
            }
            val children = saved?.children?.map { savedChild ->
                val childLocalId = nextAllocatedLocalId++
                val childFullId = UUID.randomUUID()
                savedChild.copy(
                    localId = childLocalId,
                    fullId = childFullId,
                    parentId = rootLocalId,
                    inspectInfo = savedChild.inspectInfo?.copy(
                        objectId = childFullId,
                        ownerId = peer.account.id,
                    ),
                    taskInventory = savedChild.taskInventory.map { it.copy(parentId = childFullId) },
                )
            }.orEmpty()
            val nextPrims = sceneObjects + root + children
            val byLocalId = nextPrims.associateBy { it.localId }
            sceneObjects = nextPrims
            sceneColliders = nextPrims.map { toLocalGridPrimCollider(it, byLocalId) }
            val _ = sceneRevisionCounter.incrementAndGet()
            root to children
        }
        synchronized(mapTileLock) {
            cachedMapTilePng = null
        }
        val updates = (listOf(createdRoot) + createdChildren).map(::encodePrimitiveUpdate)
        for (recipient in peerByAgent.values) {
            for (update in updates) {
                send(recipient, update)
            }
        }
        val shouldRemove = removeItemFromInventory || !item.canOwnerCopy
        val removedId = if (shouldRemove && peer.account.inventory.hasItem(item.id)) {
            peer.account.inventory.removeItem(item.id)?.id
        } else {
            null
        }
        return LocalGridRezResult(
            prim = createdRoot,
            children = createdChildren,
            removedInventoryItemId = removedId,
        )
    }

    private fun deRezObjects(
        peer: LocalGridPeer,
        localIds: List<Long>,
        destination: Int,
        destFolderId: UUID,
        transactionId: UUID,
    ): LocalGridDeRezResult {
        val keepInWorld: Boolean
        val defaultFolderType: Int
        val allowExplicitDestFolder: Boolean
        when (destination) {
            Messages.DEST_TAKE_COPY -> {
                keepInWorld = true
                defaultFolderType = FOLDER_TYPE_OBJECTS
                allowExplicitDestFolder = true
            }

            Messages.DEST_TAKE_TO_INVENTORY -> {
                keepInWorld = false
                defaultFolderType = FOLDER_TYPE_OBJECTS
                allowExplicitDestFolder = true
            }

            Messages.DEST_TRASH -> {
                keepInWorld = false
                defaultFolderType = FOLDER_TYPE_TRASH
                allowExplicitDestFolder = true
            }

            Messages.DEST_RETURN_TO_OWNER,
            DEST_RETURN_TO_LAST_OWNER,
            -> {
                keepInWorld = false
                defaultFolderType = FOLDER_TYPE_LOST_AND_FOUND
                allowExplicitDestFolder = false
            }

            else -> return LocalGridDeRezResult(success = false)
        }
        val inv = peer.account.inventory
        val targetFolderId = if (allowExplicitDestFolder && destFolderId != Messages.NULL_UUID && inv.hasFolder(destFolderId)) {
            destFolderId
        } else {
            inv.findSystemFolderId(defaultFolderType) ?: inv.rootId
        }
        val uniqueIds = localIds.distinct()
        val matchedLinksets: List<LocalGridSavedLinksetSnapshot>
        val collectedPrims: List<LocalScenePrim>
        val newColliders: List<LocalSimPhysics.PrimCollider>
        val remainingFullIds: Set<UUID>
        val removedIdSet: Set<Long>
        synchronized(sceneLock) {
            val byLocalId = sceneObjects.associateBy { it.localId }
            val rootsByLocalId = LinkedHashMap<Long, LocalScenePrim>()
            for (requestedId in uniqueIds) {
                var current = byLocalId[requestedId] ?: continue
                val visited = HashSet<Long>()
                while (current.parentId != 0L && visited.add(current.localId)) {
                    val parent = byLocalId[current.parentId] ?: break
                    current = parent
                }
                val _ = rootsByLocalId.putIfAbsent(current.localId, current)
            }
            if (rootsByLocalId.isEmpty()) {
                return LocalGridDeRezResult(success = false)
            }
            val childrenByParentId = sceneObjects
                .filter { it.parentId != 0L }
                .groupBy { it.parentId }
            val linksets = ArrayList<LocalGridSavedLinksetSnapshot>(rootsByLocalId.size)
            val allPrims = ArrayList<LocalScenePrim>(rootsByLocalId.size)
            val seenLocalIds = HashSet<Long>()
            for (root in rootsByLocalId.values) {
                val _ = seenLocalIds.add(root.localId)
                allPrims += root
                val children = ArrayList<LocalScenePrim>()
                val queue = ArrayDeque<Long>()
                queue.addLast(root.localId)
                while (queue.isNotEmpty()) {
                    val parentId = queue.removeFirst()
                    val directChildren = childrenByParentId[parentId]
                        .orEmpty()
                        .sortedBy { if (it.linkOrder > 0) it.linkOrder else Int.MAX_VALUE }
                    for (child in directChildren) {
                        if (seenLocalIds.add(child.localId)) {
                            children += child
                            allPrims += child
                            queue.addLast(child.localId)
                        }
                    }
                }
                linksets += LocalGridSavedLinksetSnapshot(root = root, children = children)
            }
            matchedLinksets = linksets
            collectedPrims = allPrims
            if (keepInWorld) {
                newColliders = sceneColliders
                remainingFullIds = emptySet()
                removedIdSet = emptySet()
            } else {
                removedIdSet = collectedPrims.mapTo(HashSet(collectedPrims.size)) { it.localId }
                val remaining = sceneObjects.filterNot { it.localId in removedIdSet }
                val remainingByLocalId = remaining.associateBy { it.localId }
                newColliders = remaining.map { toLocalGridPrimCollider(it, remainingByLocalId) }
                remainingFullIds = remaining.mapTo(HashSet(remaining.size)) { it.fullId }
                sceneObjects = remaining
                sceneColliders = newColliders
                for (prim in collectedPrims) {
                    val _ = taskSerialByFullId.remove(prim.fullId)
                }
                val _ = sceneRevisionCounter.incrementAndGet()
            }
        }
        val nowSeconds = (clock() / 1000L).toInt()
        val createdItems = ArrayList<InventoryItem>(matchedLinksets.size)
        for (linkset in matchedLinksets) {
            val root = linkset.root
            val inspect = root.inspectInfo
            val newItemId = UUID.randomUUID()
            val newAssetId = UUID.randomUUID()
            val invItem = InventoryItem(
                id = newItemId,
                parentId = targetFolderId,
                name = root.name.ifBlank { "Object" },
                assetType = ASSET_TYPE_OBJECT,
                invType = INV_TYPE_OBJECT,
                description = inspect?.description.orEmpty(),
                assetId = newAssetId,
                creatorId = inspect?.creatorId ?: peer.account.id,
                ownerId = peer.account.id,
                groupId = inspect?.groupId ?: Messages.NULL_UUID,
                baseMask = inspect?.baseMask?.takeIf { it != 0L } ?: FULL_PERM_MASK,
                ownerMask = inspect?.ownerMask?.takeIf { it != 0L } ?: FULL_PERM_MASK,
                groupMask = inspect?.groupMask ?: 0L,
                everyoneMask = inspect?.everyoneMask ?: 0L,
                nextOwnerMask = inspect?.nextOwnerMask?.takeIf { it != 0L } ?: FULL_PERM_MASK,
                saleType = inspect?.saleType ?: 0,
                salePrice = inspect?.salePrice ?: 0,
                creationDate = nowSeconds,
            )
            inv.addItem(invItem)?.let { stored ->
                createdItems += stored
                val snapshotAssetId = stored.assetId ?: newAssetId
                val serializedXml = LocalGridOarCodec.serializeSceneObjectGroup(linkset.root, linkset.children)
                    .toByteArray(Charsets.UTF_8)
                val _ = importedAssets.putRecordsWithinBudget(
                    mapOf(
                        snapshotAssetId to ImportedAssetRecord(
                            bytes = serializedXml,
                            pfsKind = PfsAssetKind.BINARY,
                            pfsExtension = PfsAssetKind.BINARY.defaultExtension,
                            oarAssetType = LocalGridOarCodec.ASSET_TYPE_OBJECT,
                            oarExtension = LocalGridOarCodec.assetFileSuffixForType(LocalGridOarCodec.ASSET_TYPE_OBJECT),
                        ),
                    ),
                )
                synchronized(sceneLock) {
                    savedLinksetSnapshotsByAssetId[snapshotAssetId] = linkset
                }
            }
        }
        if (!keepInWorld && removedIdSet.isNotEmpty()) {
            synchronized(mapTileLock) {
                cachedMapTilePng = null
            }
            val peers = peerByAgent.values.toList()
            val avatarUpdates = ArrayList<Pair<Outgoing, Outgoing?>>()
            for (connected in peers) {
                val updated = synchronized(connected) {
                    val pending = connected.pendingSitTargetId
                    if (pending != null && pending !in remainingFullIds) {
                        connected.pendingSitTargetId = null
                    }
                    val prev = connected.physics
                    if (prev.seatedOnLocalId != 0L && prev.seatedOnLocalId in removedIdSet) {
                        val stepped = LocalSimPhysics.step(
                            state = prev,
                            input = connected.input.copy(controlFlags = AgentControl.STAND_UP),
                            colliders = newColliders,
                            terrainHeight = TERRAIN_HEIGHT,
                            dt = LocalSimPhysics.FIXED_DT,
                        )
                        val next = connected.yawTracker.reconcileSeatingTransition(prev, stepped)
                        connected.physics = next
                        connected.input = connected.input.copy(controlFlags = connected.input.controlFlags and AgentControl.STAND_UP.inv())
                        connected.yawTracker.clearDirty()
                        val prevAnims = animationsFor(prev)
                        val nextAnims = animationsFor(next)
                        val animsChanged = if (nextAnims != prevAnims) nextAnims else null
                        next to animsChanged
                    } else {
                        null
                    }
                }
                if (updated != null) {
                    val (state, animsChanged) = updated
                    avatarUpdates += physicsLoop.avatarUpdate(connected, state) to
                        animsChanged?.let { physicsLoop.avatarAnimation(connected.account.id, it) }
                }
            }
            val killPackets = physicsLoop.killObjects(collectedPrims.map { it.localId })
            for (connected in peers) {
                for ((avatarMsg, animMsg) in avatarUpdates) {
                    send(connected, avatarMsg)
                    if (animMsg != null) {
                        send(connected, animMsg)
                    }
                }
                for (killMsg in killPackets) {
                    send(connected, killMsg)
                }
            }
        }
        return LocalGridDeRezResult(success = true, createdItems = createdItems)
    }

    private fun requestTaskInventory(localId: Long): LocalGridTaskInventoryReply? {
        val (prim, serial) = synchronized(sceneLock) {
            val found = sceneObjects.firstOrNull { it.localId == localId } ?: return null
            found to (taskSerialByFullId[found.fullId] ?: 0)
        }
        if (prim.taskInventory.isEmpty()) {
            return LocalGridTaskInventoryReply(taskId = prim.fullId, serial = serial, filename = "")
        }
        val payload = LocalGridTaskInventoryCodec.serialize(prim.taskInventory)
        val filename = "inventory_${prim.fullId}_$serial.inv"
        taskXferStore.put(filename, payload)
        return LocalGridTaskInventoryReply(taskId = prim.fullId, serial = serial, filename = filename)
    }

    private fun updateTaskInventory(peer: LocalGridPeer, localId: Long, item: TaskInventoryItem): Boolean {
        val sourceItem = peer.account.inventory.findItem(item.itemId) ?: libraryInventory.findItem(item.itemId)
        return synchronized(sceneLock) {
            val idx = sceneObjects.indexOfFirst { it.localId == localId }
            if (idx < 0) return@synchronized false
            val prim = sceneObjects[idx]
            val existingIdx = prim.taskInventory.indexOfFirst { it.itemId == item.itemId }
            val updatedList = prim.taskInventory.toMutableList()
            if (existingIdx >= 0) {
                val existing = updatedList[existingIdx]
                updatedList[existingIdx] = item.copy(
                    parentId = prim.fullId,
                    assetId = item.assetId ?: existing.assetId ?: sourceItem?.assetId,
                    ownerId = item.ownerId ?: existing.ownerId ?: peer.account.id,
                    creatorId = item.creatorId ?: existing.creatorId ?: peer.account.id,
                )
            } else {
                updatedList += item.copy(
                    parentId = prim.fullId,
                    assetId = item.assetId ?: sourceItem?.assetId ?: UUID.randomUUID(),
                    ownerId = item.ownerId ?: peer.account.id,
                    creatorId = item.creatorId ?: sourceItem?.creatorId ?: peer.account.id,
                )
            }
            val nextPrims = sceneObjects.toMutableList()
            nextPrims[idx] = prim.copy(taskInventory = updatedList)
            sceneObjects = nextPrims
            taskSerialByFullId[prim.fullId] = (taskSerialByFullId[prim.fullId] ?: 0) + 1
            val _ = sceneRevisionCounter.incrementAndGet()
            true
        }
    }

    private fun moveTaskInventory(
        peer: LocalGridPeer,
        localId: Long,
        itemId: UUID,
        folderId: UUID,
    ): InventoryItem? {
        val inv = peer.account.inventory
        val targetFolder = if (folderId != Messages.NULL_UUID && inv.hasFolder(folderId)) {
            folderId
        } else {
            inv.rootId
        }
        val movedTaskItem = synchronized(sceneLock) {
            val idx = sceneObjects.indexOfFirst { it.localId == localId }
            if (idx < 0) return@synchronized null
            val prim = sceneObjects[idx]
            val taskItem = prim.taskInventory.firstOrNull { it.itemId == itemId } ?: return@synchronized null
            val isCopyable = (taskItem.ownerMask and PERM_COPY) != 0L
            if (!isCopyable) {
                val nextPrims = sceneObjects.toMutableList()
                nextPrims[idx] = prim.copy(taskInventory = prim.taskInventory.filterNot { it.itemId == itemId })
                sceneObjects = nextPrims
                taskSerialByFullId[prim.fullId] = (taskSerialByFullId[prim.fullId] ?: 0) + 1
                val _ = sceneRevisionCounter.incrementAndGet()
            }
            taskItem
        } ?: return null
        val newInvItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = targetFolder,
            name = movedTaskItem.name,
            assetType = movedTaskItem.assetType,
            invType = movedTaskItem.invType,
            description = movedTaskItem.description,
            assetId = movedTaskItem.assetId ?: UUID.randomUUID(),
            flags = movedTaskItem.flags.toInt(),
            creatorId = movedTaskItem.creatorId ?: peer.account.id,
            ownerId = peer.account.id,
            lastOwnerId = movedTaskItem.lastOwnerId ?: Messages.NULL_UUID,
            groupId = movedTaskItem.groupId ?: Messages.NULL_UUID,
            groupOwned = movedTaskItem.groupOwned,
            baseMask = movedTaskItem.baseMask.takeIf { it != 0L } ?: FULL_PERM_MASK,
            ownerMask = movedTaskItem.ownerMask.takeIf { it != 0L } ?: FULL_PERM_MASK,
            groupMask = movedTaskItem.groupMask,
            everyoneMask = movedTaskItem.everyoneMask,
            nextOwnerMask = movedTaskItem.nextOwnerMask.takeIf { it != 0L } ?: FULL_PERM_MASK,
            saleType = movedTaskItem.saleType,
            salePrice = movedTaskItem.salePrice,
            creationDate = if (movedTaskItem.creationDate != 0) movedTaskItem.creationDate else (clock() / 1000L).toInt(),
        )
        return inv.addItem(newInvItem)
    }

    private fun removeTaskInventory(localId: Long, itemId: UUID): Boolean = synchronized(sceneLock) {
        val idx = sceneObjects.indexOfFirst { it.localId == localId }
        if (idx < 0) return@synchronized false
        val prim = sceneObjects[idx]
        val filtered = prim.taskInventory.filterNot { it.itemId == itemId }
        if (filtered.size == prim.taskInventory.size) return@synchronized false
        val nextPrims = sceneObjects.toMutableList()
        nextPrims[idx] = prim.copy(taskInventory = filtered)
        sceneObjects = nextPrims
        taskSerialByFullId[prim.fullId] = (taskSerialByFullId[prim.fullId] ?: 0) + 1
        val _ = sceneRevisionCounter.incrementAndGet()
        true
    }

    private fun loadAccounts() {
        if (!storageFile.isFile) return
        val values = Properties()
        storageFile.inputStream().use(values::load)
        for ((key, value) in values) {
            val name = key.toString()
            val display = value.toString()
            if (name.isBlank()) continue
            val parsed = LocalGridAccountStore.parseLine(display)
            if (parsed != null) {
                accountByName[name] = LocalGridAccount(
                    id = parsed.id,
                    first = parsed.firstName,
                    last = parsed.lastName,
                    root = parsed.rootFolderId,
                    passwordHash = parsed.passwordHash,
                )
                continue
            }
            val parts = display.split(' ', limit = 2)
            if (parts.size == 2) {
                accountByName[name] = account(parts[0], parts[1])
            }
        }
    }

    private fun persistAccounts() {
        storageFile.parentFile?.mkdirs()
        val values = Properties()
        accountByName.forEach { (key, user) ->
            values[key] = LocalGridAccountStore.formatLine(
                LocalGridAccountInfo(user.id, user.root, user.first, user.last, user.passwordHash),
            )
        }
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.outputStream().use { values.store(it, "Linkpoint local region residents") }
        if (!tmp.renameTo(storageFile)) {
            tmp.copyTo(storageFile, overwrite = true)
            val _ = tmp.delete()
        }
    }

    private fun account(first: String, last: String): LocalGridAccount {
        val key = "${first.lowercase()} ${last.lowercase()}"
        return accountByName.computeIfAbsent(key) {
            LocalGridAccount(
                id = UUID.randomUUID(),
                first = first,
                last = last,
                root = UUID.randomUUID(),
            )
        }
    }

    private fun acceptHttp() {
        while (running) {
            try {
                val client = http?.accept() ?: return
                if (!activeHttpSockets.registerIfRunning(client) { running }) {
                    client.close()
                    return
                }
                lastActivityAtMs = clock()
                try {
                    workers.execute {
                        try {
                            client.use { socket ->
                                if (!running) return@use
                                try {
                                    httpRouter.handleHttp(socket)
                                } catch (_: java.io.IOException) {
                                    // Client disconnected or timed out while reading/writing HTTP traffic.
                                }
                            }
                        } finally {
                            activeHttpSockets.unregister(client)
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    try {
                        client.use { rejected ->
                            if (running && rejected !is SSLSocket) {
                                try {
                                    rejected.soTimeout = 1_000
                                    httpRouter.writeHttp(
                                        rejected,
                                        503,
                                        "text/plain",
                                        "Local region is busy. Please retry.".toByteArray(Charsets.UTF_8),
                                    )
                                } catch (_: java.io.IOException) {
                                    // Ignore write failures on overloaded or closed sockets.
                                }
                            }
                        }
                    } finally {
                        activeHttpSockets.unregister(client)
                    }
                }
            } catch (_: SocketException) {
                if (running) close()
                return
            } catch (_: java.io.IOException) {
                if (running) close()
                return
            }
        }
    }

    private fun serveUdp() {
        val packetBuffer = ByteArray(MAX_UDP_DATAGRAM_BYTES)
        while (running) {
            val datagram = DatagramPacket(packetBuffer, packetBuffer.size)
            try {
                udp?.receive(datagram) ?: return
                lastActivityAtMs = clock()
                val packet = try {
                    PacketCodec.decode(datagram.data, datagram.length)
                } catch (_: IllegalArgumentException) {
                    continue
                }
                try {
                    udpDispatcher.handlePacket(
                        packet.messageId,
                        packet.body,
                        packet.sequence,
                        packet.reliable,
                        datagram.socketAddress as InetSocketAddress,
                    )
                } catch (_: IllegalArgumentException) {
                    continue
                }
            } catch (_: SocketException) {
                if (running) close()
                return
            } catch (_: java.io.IOException) {
                if (running) close()
                return
            }
        }
    }

    private fun send(peer: LocalGridPeer, message: Outgoing) {
        if (!running) return
        val bytes = PacketCodec.encode(
            sequence.incrementAndGet(),
            if (message.reliable) PacketFlags.RELIABLE else 0,
            message.id,
            message.body,
        )
        try {
            udp?.send(DatagramPacket(bytes, bytes.size, peer.remote))
        } catch (_: java.io.IOException) {
            val _ = peerByAgent.remove(peer.account.id)
            physicsLoop.updatePhysicsSchedule()
        }
    }

    private fun getOrGenerateMapTilePng(): ByteArray {
        cachedMapTilePng?.let { return it }
        return synchronized(mapTileLock) {
            cachedMapTilePng ?: generateLocalGridTerrainMapTilePng(
                sceneObjects = sceneObjects,
                terrainHeight = TERRAIN_HEIGHT,
                waterHeight = WATER_HEIGHT,
            ).also { cachedMapTilePng = it }
        }
    }

    override fun close() {
        val scheduler: ScheduledExecutorService?
        val httpSocket: ServerSocket?
        val udpSocket: DatagramSocket?
        val accept: Thread?
        val udpReader: Thread?
        val openSockets: List<Socket>
        synchronized(this) {
            if (!running) return
            running = false
            scheduler = physicsLoop.stopAndDrain()
            physicsScheduler = null
            httpSocket = http
            http = null
            activeTlsIdentity = null
            udpSocket = udp
            udp = null
            accept = acceptThread
            acceptThread = null
            udpReader = udpThread
            udpThread = null
            try {
                httpSocket?.close()
            } catch (_: java.io.IOException) { }
            udpSocket?.close()
            // running is already false. Registration and the drain share the registry lock:
            // every accepted socket is either in this snapshot or rejected and closed by acceptHttp.
            openSockets = activeHttpSockets.drain()
            for (socket in openSockets) {
                try {
                    socket.close()
                } catch (_: java.io.IOException) { }
            }
            val _ = workers.shutdownNow()
            peerByAgent.clear()
            peerByCircuit.clear()
            capabilityOwners.clear()
            loginFailures.clear()
            taskXferStore.clear()
            synchronized(sceneLock) {
                taskSerialByFullId.clear()
                savedLinksetSnapshotsByAssetId.clear()
            }
            synchronized(mapTileLock) {
                cachedMapTilePng = null
            }
        }
        val current = Thread.currentThread()
        try {
            if (accept != null && accept !== current) {
                accept.join(2_000)
            }
            if (udpReader != null && udpReader !== current) {
                udpReader.join(2_000)
            }
            val _ = scheduler?.awaitTermination(2, TimeUnit.SECONDS)
            val _ = workers.awaitTermination(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    companion object {
        const val DEFAULT_HTTP_PORT = 19000
        const val DEFAULT_UDP_PORT = 19001
        const val REGION_NAME = "Linkpoint Local"
        const val REGION_X = 1000
        const val REGION_Y = 1000
        internal const val LOCAL_REGION_HANDLE: Long = ((REGION_X.toLong() * 256L) shl 32) or ((REGION_Y.toLong() * 256L) and 0xFFFFFFFFL)
        const val TERRAIN_HEIGHT = 24f
        const val WATER_HEIGHT = 20f
        const val SPAWN_X = 128f
        const val SPAWN_Y = 128f
        const val SPAWN_Z = TERRAIN_HEIGHT + LocalSimPhysics.STANDING_HALF_HEIGHT
        const val MAX_HTTP_WORKERS = 16
        const val MAX_HTTP_QUEUE_CAPACITY = 32
        const val DEFAULT_MAX_BODY_BYTES = 1 * 1024 * 1024
        const val DEFAULT_MAX_IMPORTED_ASSET_BYTES: Long = 64L * 1024L * 1024L
        const val DEFAULT_UDP_SOCKET_BUFFER_BYTES = 1 * 1024 * 1024
        const val MAX_UDP_DATAGRAM_BYTES = 4_096
        internal const val MAX_BULK_UPDATE_DATAGRAM_BYTES = 1_200
        private const val INITIAL_DYNAMIC_LOCAL_ID = 100L
        const val MAX_SAVED_PRIM_SNAPSHOTS = 256
        private val logger: Logger = Logger.getLogger("LocalGridServer")
        private const val DEST_RETURN_TO_LAST_OWNER = 10
        private const val FOLDER_TYPE_OBJECTS = 6
        private const val FOLDER_TYPE_TRASH = 14
        private const val FOLDER_TYPE_LOST_AND_FOUND = 16
        private const val ASSET_TYPE_OBJECT = 6
        private const val INV_TYPE_OBJECT = 6
        private const val PERM_COPY = 0x00008000L
        private const val FULL_PERM_MASK = 0x7FFFFFFFL
        const val MAX_LOGIN_FAILURES = 5
        const val LOGIN_LOCKOUT_MS = 60_000L
        private const val DEFAULT_HTTP_WORKER_KEEP_ALIVE_SECONDS = 30L
        val LIBRARY_OWNER_ID: UUID = UUID.fromString("11111111-1111-0000-0000-000100bba000")
        val LIBRARY_ROOT_ID: UUID = UUID.nameUUIDFromBytes("linkpoint-local-library-root".toByteArray(Charsets.UTF_8))
        private val DEFAULT_SCENE_PRIMS = listOf(
            LocalScenePrim(1, "Welcome Monolith", 128f, 122f, TERRAIN_HEIGHT + 1f, 2f, 2f, 2f),
            LocalScenePrim(2, "East Pillar", 134f, 128f, TERRAIN_HEIGHT + 1.5f, 2f, 2f, 3f),
            LocalScenePrim(3, "West Platform", 122f, 128f, TERRAIN_HEIGHT + 1f, 3f, 3f, 2f),
            LocalScenePrim(4, "North Marker", 128f, 134f, TERRAIN_HEIGHT + 1f, 3f, 3f, 2f),
        )

        internal val SCENE_COLLIDERS: List<LocalSimPhysics.PrimCollider> = DEFAULT_SCENE_PRIMS.map {
            LocalSimPhysics.PrimCollider(it.localId, it.x, it.y, it.z, it.sx, it.sy, it.sz, it.rotation)
        }

        internal fun animationsFor(state: LocalSimPhysics.AvatarPhysicsState): List<UUID> = localGridAnimationsFor(state)

        internal fun encodePrimitiveUpdate(obj: LocalScenePrim): Outgoing = encodeLocalGridPrimitiveUpdate(obj)
    }
}
