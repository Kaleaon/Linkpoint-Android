package app.linkpoint.core.scene

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.net.Http
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Downloads mesh assets from the region's GetMesh2/GetMesh capability and decodes them. Results
 * (including failures) are remembered so an object is requested once. One asset carries all four
 * LOD blocks, so the download happens once per id while the decode is per LOD: [peek] takes the
 * distance-appropriate LOD (design §6, session 235 — [MeshLod]) and decodes it on first use.
 */
class MeshFetcher(
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    maxConcurrent: Int = 4,
    private val diskCache: DiskByteCache? = null,
) {
    private val gate = Semaphore(maxConcurrent)
    /** Raw asset bytes, downloaded once per id. */
    private val downloads = ConcurrentHashMap<UUID, Deferred<Result<ByteArray>>>()
    /** Decoded meshes, one job per (id, preferred LOD); a null LOD means highest available. */
    private val decoded = ConcurrentHashMap<Pair<UUID, String?>, Deferred<Result<LlMesh.Decoded>>>()

    /** The decoded mesh at the requested LOD if it has arrived, null while pending, failed or unavailable. */
    fun peek(id: UUID, preferredLod: String? = null): LlMesh.Decoded? {
        val key = id to preferredLod
        val done = decoded[key]
        if (done != null) return if (done.isCompleted) done.getCompleted().getOrNull() else null
        // No decode job yet: if the bytes already landed, decode them synchronously (one-off per LOD).
        val raw = downloads[id] ?: return null
        if (!raw.isCompleted) return null
        val bytes = raw.getCompleted().getOrNull() ?: return null
        val result = runCatching { LlMesh.decode(bytes, preferredLod) }
        decoded.putIfAbsent(key, CompletableDeferred(result))
        return result.getOrNull()
    }

    /** Start (or join) the download. Call every frame for visible meshes; it is cheap once started. */
    fun request(id: UUID): Deferred<Result<LlMesh.Decoded>>? {
        val download = download(id) ?: return null
        val key = id to null
        decoded[key]?.let { return it }
        val job = scope.async {
            download.await().mapCatching { LlMesh.decode(it) }
        }
        val prior = decoded.putIfAbsent(key, job)
        if (prior != null) { job.cancel(); return prior }
        return job
    }

    private fun download(id: UUID): Deferred<Result<ByteArray>>? {
        downloads[id]?.let { return it }
        val cacheKey = "mesh_$id"
        val cap = capability()
        if (cap == null && diskCache?.contains(cacheKey) != true) return null
        val job = scope.async {
            gate.withPermit {
                runCatching {
                    diskCache?.get(cacheKey) ?: run {
                        val activeCap = cap ?: capability() ?: throw java.io.IOException("No GetMesh capability for $id")
                        val sep = if (activeCap.contains('?')) '&' else '?'
                        val r = http.get("$activeCap${sep}mesh_id=$id", mapOf("Accept" to "application/vnd.ll.mesh"), 60_000)
                        if (!r.ok) throw java.io.IOException("Mesh $id: HTTP ${r.status}")
                        diskCache?.put(cacheKey, r.body)
                        r.body
                    }
                }
            }
        }
        val prior = downloads.putIfAbsent(id, job)
        if (prior != null) { job.cancel(); return prior }
        return job
    }

    fun failure(id: UUID): Throwable? {
        decoded.entries.firstOrNull { it.key.first == id && it.value.isCompleted }
            ?.value?.getCompleted()?.exceptionOrNull()?.let { return it }
        val raw = downloads[id] ?: return null
        return if (raw.isCompleted) raw.getCompleted().exceptionOrNull() else null
    }

    fun clear() { downloads.clear(); decoded.clear() }
}

/**
 * Downloads PBR material assets (AT_MATERIAL = 57) from the region's ViewerAsset
 * capability (`/?material_id=<uuid>`) and parses the LLSD envelope + glTF JSON
 * (design §6; spec-capture session 42: RenderMaterials is requested but never
 * consumed, so it is not the fetch route). Same shape as [MeshFetcher]; results
 * (including failures) are remembered so an asset is requested once.
 */
class MaterialFetcher(
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    maxConcurrent: Int = 4,
    private val diskCache: DiskByteCache? = null,
) {
    private val gate = Semaphore(maxConcurrent)
    private val cache = ConcurrentHashMap<UUID, Deferred<Result<GltfMaterial>>>()

    /** The parsed material if it has arrived, null while pending, failed or unavailable. */
    fun peek(id: UUID): GltfMaterial? {
        val d = cache[id] ?: return null
        if (!d.isCompleted) return null
        return d.getCompleted().getOrNull()
    }

    /** Start (or join) the download. Call every frame for visible material faces; it is cheap once started. */
    fun request(id: UUID): Deferred<Result<GltfMaterial>>? {
        cache[id]?.let { return it }
        val cacheKey = "mat_$id"
        val cap = capability()
        if (cap == null && diskCache?.contains(cacheKey) != true) return null
        val job = scope.async {
            gate.withPermit {
                runCatching {
                    val body = diskCache?.get(cacheKey) ?: run {
                        val activeCap = cap ?: capability() ?: throw java.io.IOException("No ViewerAsset capability for material $id")
                        val sep = if (activeCap.contains('?')) '&' else '?'
                        val r = http.get("$activeCap${sep}material_id=$id", emptyMap(), 60_000)
                        if (!r.ok) throw java.io.IOException("Material $id: HTTP ${r.status}")
                        diskCache?.put(cacheKey, r.body)
                        r.body
                    }
                    GltfMaterial.parseAsset(body)
                }
            }
        }
        val prior = cache.putIfAbsent(id, job)
        if (prior != null) { job.cancel(); return prior }
        return job
    }

    fun failure(id: UUID): Throwable? {
        val d = cache[id] ?: return null
        return if (d.isCompleted) d.getCompleted().exceptionOrNull() else null
    }

    fun clear() { cache.clear() }
}

/**
 * Downloads sculpt maps (JPEG 2000 textures) and decodes them at the small size sculpt geometry
 * needs. The decoded image is kept so the same map can be turned into geometry for any sculpt type.
 */
class SculptFetcher(
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    private val maxDimension: Int = 64,
    private val diskCache: DiskByteCache? = null,
) {
    private val gate = Semaphore(2)
    private val cache = ConcurrentHashMap<UUID, Deferred<Result<app.linkpoint.core.image.J2kImage>>>()

    fun peek(id: UUID): app.linkpoint.core.image.J2kImage? {
        val d = cache[id] ?: return null
        return if (d.isCompleted) d.getCompleted().getOrNull() else null
    }

    fun failure(id: UUID): Throwable? {
        val d = cache[id] ?: return null
        return if (d.isCompleted) d.getCompleted().exceptionOrNull() else null
    }

    fun request(id: UUID): Boolean {
        if (cache.containsKey(id)) return true
        val cacheKey = "sculpt_$id"
        val cap = capability()
        if (cap == null && diskCache?.contains(cacheKey) != true) return false
        val job = scope.async(kotlinx.coroutines.Dispatchers.Default) {
            gate.withPermit {
                runCatching {
                    val body = diskCache?.get(cacheKey) ?: run {
                        val activeCap = cap ?: capability() ?: throw java.io.IOException("No GetTexture capability for sculpt $id")
                        val sep = if (activeCap.contains('?')) '&' else '?'
                        val r = http.get("$activeCap${sep}texture_id=$id", mapOf("Accept" to "image/x-j2c"), 60_000)
                        if (!r.ok) throw java.io.IOException("Sculpt map $id: HTTP ${r.status}")
                        diskCache?.put(cacheKey, r.body)
                        r.body
                    }
                    var d = 0
                    var m = app.linkpoint.core.image.J2kHeader.size(body)?.let { maxOf(it.first, it.second) } ?: 0
                    while (m > maxDimension) { m = (m + 1) / 2; d++ }
                    app.linkpoint.core.image.J2kDecoder.decode(body, d)
                }
            }
        }
        val prior = cache.putIfAbsent(id, job)
        if (prior != null) job.cancel()
        return true
    }

    fun clear() { cache.clear() }
}
