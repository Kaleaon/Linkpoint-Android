package app.linkpoint.core.sim

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.mcp.McpSelfSignedTls
import app.linkpoint.core.mcp.McpTlsServerIdentity
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.StudioPlanCodec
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
import javax.net.ssl.SSLSocket

/** Resource budget configuration for [LocalGridServer] scaled by [app.linkpoint.core.DeviceTier]. */
data class LocalGridServerConfig(
    val maxHttpWorkers: Int = LocalGridServer.MAX_HTTP_WORKERS,
    val maxHttpQueueCapacity: Int = LocalGridServer.MAX_HTTP_QUEUE_CAPACITY,
    val maxHttpBodyBytes: Int = LocalGridServer.DEFAULT_MAX_BODY_BYTES,
    val udpSocketBufferBytes: Int = LocalGridServer.DEFAULT_UDP_SOCKET_BUFFER_BYTES,
    val maxImportedAssetBytes: Long = LocalGridServer.DEFAULT_MAX_IMPORTED_ASSET_BYTES,
    val maxImportedAssetCount: Int = LocalGridIarCodec.MAX_TAR_ENTRIES,
) {
    init {
        require(maxHttpWorkers > 0) { "maxHttpWorkers must be positive" }
        require(maxHttpQueueCapacity > 0) { "maxHttpQueueCapacity must be positive" }
        require(maxHttpBodyBytes > 0) { "maxHttpBodyBytes must be positive" }
        require(udpSocketBufferBytes > 0) { "udpSocketBufferBytes must be positive" }
        require(maxImportedAssetBytes > 0L) { "maxImportedAssetBytes must be positive" }
        require(maxImportedAssetCount > 0) { "maxImportedAssetCount must be positive" }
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

    private val udpDispatcher = LocalGridUdpDispatcher(
        clock = clock,
        peerByCircuit = peerByCircuit,
        peerByAgent = peerByAgent,
        capabilityOwners = capabilityOwners,
        libraryInventory = libraryInventory,
        sceneColliders = { sceneColliders },
        physicsLoop = physicsLoop,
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
    internal val importedAssetBytesTotal: Long get() = importedAssets.retainedBytes()
    internal val importedAssetCount: Int get() = importedAssets.size()
    internal val hasCachedMapTile: Boolean get() = cachedMapTilePng != null
    internal val trackedLoginFailureCount: Int get() = loginFailures.size
    internal val currentHttpKeepAliveMs: Long get() = workers.getKeepAliveTime(TimeUnit.MILLISECONDS)
    internal val isPhysicsLoopActive: Boolean get() = physicsLoop.isPhysicsLoopActive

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
        .sortedBy { it.fullName.lowercase() }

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
        for ((assetId, assetType) in referencedTypes) {
            val extra = additionalAssets[assetId]
            if (extra != null && extra.data.isNotEmpty()) {
                bundledAssets[assetId] = extra
                continue
            }
            val stored = importedAssets.get(assetId)
            if (stored != null && stored.isNotEmpty()) {
                val suffix = LocalGridOarCodec.assetFileSuffixForType(assetType)
                bundledAssets[assetId] = OarArchiveAsset(
                    assetId = assetId,
                    assetType = assetType,
                    extension = suffix,
                    path = "assets/${assetId}_$suffix",
                    data = stored.copyOf(),
                )
            }
        }
        // Include any additional assets that were explicitly supplied (e.g. textures referenced by retained PBR materials).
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
            importedAssets.putWithinBudget(parsed.assets.mapValues { (_, asset) -> asset.data })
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
        workers.purge()
        when (tier) {
            MemoryTrimTier.MODERATE -> Unit
            MemoryTrimTier.NORMAL -> workers.setKeepAliveTime(1L, TimeUnit.SECONDS)
            MemoryTrimTier.AGGRESSIVE -> workers.setKeepAliveTime(1L, TimeUnit.MILLISECONDS)
        }
    }

    /** Exports the local region's current scene prims into a versioned `.pfs` ZIP package. */
    fun exportPfs(
        output: OutputStream,
        projectName: String = REGION_NAME,
        pbrMaterials: Map<UUID, GltfMaterial> = emptyMap(),
        assets: Map<UUID, PfsBundledAsset> = emptyMap(),
    ): PfsExportResult = PrimforgeProjectCodec.write(
        project = PrimforgeProject(
            manifest = PfsManifest(projectName = projectName),
            regionName = REGION_NAME,
            prims = sceneObjects.toList(),
            pbrMaterials = pbrMaterials,
            assets = assets,
        ),
        output = output,
    )

    /** Imports scene prims from a `.pfs` ZIP package or legacy JSON studio plan and broadcasts them to connected peers. */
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
        private const val MAX_BULK_UPDATE_DATAGRAM_BYTES = 1_200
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
