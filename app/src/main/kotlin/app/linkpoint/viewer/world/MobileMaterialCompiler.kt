package app.linkpoint.viewer.world

import android.content.Context
import android.util.Log
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.ParsedMatFile
import app.linkpoint.core.scene.ParsedMatParameter
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.filamat.MaterialBuilder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Compiles Filament `.mat` material definitions into mobile `.filamat` binary packages directly
 * on Android devices using `com.google.android.filament:filamat-android` (`libfilamat-jni.so`),
 * with SHA-256 content-addressed disk caching so each shader compiles once per install/update.
 *
 * Loading order for [loadOrCompile]:
 *  1. Precompiled `assets/materials/<name>.filamat` (if bundled by CI/matc)
 *  2. On-device cached mobile `.filamat` (`noBackupFilesDir/filamat_cache/<name>_v<ver>_<hash>.filamat`)
 *  3. Runtime mobile compilation of `assets/materials/<name>.mat` via `MaterialBuilder`
 *     targeting `Platform.MOBILE` + `TargetApi.OPENGL` + `Optimization.SIZE`
 */
object MobileMaterialCompiler {
    private const val TAG = "MobileFilamat"
    const val FILAMENT_VERSION = "1.81.0"
    private const val CACHE_DIR_NAME = "filamat_cache"

    private val initLock = Any()
    @Volatile private var initialized = false

    private val _records = MutableStateFlow<List<MaterialCompileRecord>>(emptyList())
    val records: StateFlow<List<MaterialCompileRecord>> = _records.asStateFlow()

    @Volatile var onCompileFailure: ((name: String, error: Throwable) -> Unit)? = null

    fun ensureInitialized() {
        if (initialized) return
        synchronized(initLock) {
            if (!initialized) {
                MaterialBuilder.init()
                initialized = true
                Log.i(TAG, "Initialized filamat-android mobile material compiler ($FILAMENT_VERSION)")
            }
        }
    }

    /** Record a precompiled asset material so Diagnostics shows the full material table. */
    fun recordAssetLoad(name: String, sizeBytes: Int, elapsedMs: Long) {
        upsertRecord(
            MaterialCompileRecord(
                name = name,
                source = "Asset (.filamat)",
                sizeBytes = sizeBytes,
                compileMs = elapsedMs,
            ),
        )
    }

    /**
     * Load `<name>.filamat` from assets if present, or compile `<name>.mat` natively on mobile
     * (using the persistent disk cache when up-to-date). Returns null if neither exists or
     * compilation fails, allowing callers to fall back gracefully without crashing.
     */
    fun loadOrCompile(
        engine: Engine,
        context: Context,
        name: String,
        targetApi: MaterialBuilder.TargetApi = MaterialBuilder.TargetApi.OPENGL,
        preferSourceOverAsset: Boolean = false,
    ): Material? {
        val startNs = System.nanoTime()

        // 1. Prefer precompiled asset .filamat if bundled (unless caller requests updated .mat source first).
        if (!preferSourceOverAsset) {
            val assetBytes = runCatching {
                context.assets.open("materials/$name.filamat").use { it.readBytes() }
            }.getOrNull()
            if (assetBytes != null && assetBytes.isNotEmpty()) {
                return runCatching {
                    val mat = buildMaterialFromBytes(engine, assetBytes)
                    val ms = (System.nanoTime() - startNs) / 1_000_000L
                    recordAssetLoad(name, assetBytes.size, ms)
                    mat
                }.onFailure { err ->
                    Log.e(TAG, "Failed to load asset materials/$name.filamat", err)
                    onCompileFailure?.invoke(name, err)
                }.getOrNull()
            }
        }

        // 2. Load .mat source from assets for on-device mobile compilation.
        val matSource = runCatching {
            context.assets.open("materials/$name.mat").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
        if (matSource == null) {
            upsertRecord(
                MaterialCompileRecord(
                    name = name,
                    source = "Missing",
                    sizeBytes = 0,
                    compileMs = 0L,
                    error = "Neither materials/$name.filamat nor materials/$name.mat found in assets",
                ),
            )
            return null
        }

        val sourceHash = sha256Short("$FILAMENT_VERSION|${targetApi.name}|$matSource")
        val cacheDir = cacheDirectory(context)
        val cacheFile = File(cacheDir, "${name}_v${FILAMENT_VERSION}_${sourceHash}.filamat")

        // 3. Check persistent mobile .filamat disk cache.
        if (cacheFile.isFile && cacheFile.length() > 32L) {
            val cachedBytes = runCatching { cacheFile.readBytes() }.getOrNull()
            if (cachedBytes != null) {
                val cachedMat = runCatching { buildMaterialFromBytes(engine, cachedBytes) }.getOrNull()
                if (cachedMat != null) {
                    val ms = (System.nanoTime() - startNs) / 1_000_000L
                    upsertRecord(
                        MaterialCompileRecord(
                            name = name,
                            source = "Mobile Cache (.filamat)",
                            sizeBytes = cachedBytes.size,
                            compileMs = ms,
                        ),
                    )
                    return cachedMat
                } else {
                    // Corrupted or incompatible cache file — remove and recompile cleanly.
                    cacheFile.delete()
                }
            }
        }

        // 4. Compile .mat -> mobile .filamat natively on-device using filamat-android.
        return try {
            ensureInitialized()
            val parsed = MatFileParser.parse(matSource)
            val compiledBytes = compileParsedMaterial(parsed, targetApi)
            // Persist atomically so future runs skip compilation.
            val _ = runCatching {
                cacheDir.mkdirs()
                // Clean old hashes for this material name.
                cacheDir.listFiles { f -> f.name.startsWith("${name}_v") && f.name != cacheFile.name }
                    ?.forEach { it.delete() }
                val tmp = File(cacheDir, "${cacheFile.name}.tmp")
                tmp.writeBytes(compiledBytes)
                if (!tmp.renameTo(cacheFile)) {
                    cacheFile.writeBytes(compiledBytes)
                    tmp.delete()
                }
            }
            val mat = buildMaterialFromBytes(engine, compiledBytes)
            val ms = (System.nanoTime() - startNs) / 1_000_000L
            Log.i(TAG, "Compiled mobile .filamat '$name' (${compiledBytes.size} bytes) in ${ms}ms")
            upsertRecord(
                MaterialCompileRecord(
                    name = name,
                    source = "Mobile Compiled (filamat-android)",
                    sizeBytes = compiledBytes.size,
                    compileMs = ms,
                ),
            )
            mat
        } catch (t: Throwable) {
            val ms = (System.nanoTime() - startNs) / 1_000_000L
            Log.e(TAG, "Mobile .filamat compilation failed for '$name'", t)
            upsertRecord(
                MaterialCompileRecord(
                    name = name,
                    source = "Fallback",
                    sizeBytes = 0,
                    compileMs = ms,
                    error = "${t::class.simpleName}: ${t.message}",
                ),
            )
            onCompileFailure?.invoke(name, t)
            null
        }
    }

    /** Delete all cached on-device `.filamat` binaries so they recompile fresh on next renderer init. */
    fun clearCache(context: Context): Int {
        val dir = cacheDirectory(context)
        val files = dir.listFiles() ?: return 0
        var deleted = 0
        for (f in files) {
            if (f.delete()) deleted++
        }
        return deleted
    }

    fun cacheSizeBytes(context: Context): Long {
        val dir = cacheDirectory(context)
        return dir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    private fun cacheDirectory(context: Context): File = File(context.noBackupFilesDir, CACHE_DIR_NAME)

    private fun buildMaterialFromBytes(engine: Engine, bytes: ByteArray): Material {
        val buf = ByteBuffer.allocateDirect(bytes.size)
            .order(ByteOrder.nativeOrder())
            .put(bytes)
            .also { it.flip() }
        return Material.Builder().payload(buf, buf.remaining()).build(engine)
    }

    private fun compileParsedMaterial(
        parsed: ParsedMatFile,
        targetApi: MaterialBuilder.TargetApi,
    ): ByteArray {
        val builder = MaterialBuilder()
            .platform(MaterialBuilder.Platform.MOBILE)
            .targetApi(targetApi)
            .optimization(MaterialBuilder.Optimization.SIZE)
            .name(parsed.name)
            .shading(mapShading(parsed.shadingModel))
            .blending(mapBlending(parsed.blending))
            .vertexDomain(mapVertexDomain(parsed.vertexDomain))
            .culling(mapCulling(parsed.culling))
            .doubleSided(parsed.doubleSided)
            .depthCulling(parsed.depthCulling)
            .colorWrite(parsed.colorWrite)
            .flipUV(parsed.flipUV)
            .linearFog(parsed.linearFog)

        parsed.depthWrite?.let { builder.depthWrite(it) }
        parsed.maskThreshold?.let { builder.maskThreshold(it) }

        for (attr in parsed.requires) {
            mapVertexAttribute(attr)?.let { builder.require(it) }
        }
        val varSlots = arrayOf(
            MaterialBuilder.Variable.CUSTOM0,
            MaterialBuilder.Variable.CUSTOM1,
            MaterialBuilder.Variable.CUSTOM2,
            MaterialBuilder.Variable.CUSTOM3,
            MaterialBuilder.Variable.CUSTOM4,
        )
        parsed.variables.forEachIndexed { idx, varName ->
            if (idx < varSlots.size) {
                builder.variable(varSlots[idx], varName)
            }
        }
        for (param in parsed.parameters) {
            applyParameter(builder, param)
        }

        parsed.vertexCode?.let { builder.materialVertex(it) }
        builder.material(parsed.fragmentCode)

        val pkg = builder.build()
        check(pkg.isValid) { "filamat-android produced an invalid MaterialPackage for '${parsed.name}'" }
        val buf = pkg.buffer
        val out = ByteArray(buf.remaining())
        buf.get(out)
        return out
    }

    private fun applyParameter(builder: MaterialBuilder, p: ParsedMatParameter) {
        val precision = when (p.precision?.lowercase()) {
            "low" -> MaterialBuilder.ParameterPrecision.LOW
            "medium" -> MaterialBuilder.ParameterPrecision.MEDIUM
            "high" -> MaterialBuilder.ParameterPrecision.HIGH
            else -> MaterialBuilder.ParameterPrecision.DEFAULT
        }
        val samplerType = mapSamplerType(p.type)
        if (samplerType != null) {
            val fmt = when (p.format?.lowercase()) {
                "int" -> MaterialBuilder.SamplerFormat.INT
                "uint" -> MaterialBuilder.SamplerFormat.UINT
                "shadow" -> MaterialBuilder.SamplerFormat.SHADOW
                else -> MaterialBuilder.SamplerFormat.FLOAT
            }
            builder.samplerParameter(samplerType, fmt, precision, p.name)
            return
        }
        val uniformType = mapUniformType(p.type)
            ?: throw IllegalArgumentException("Unsupported .mat parameter type '${p.type}' for '${p.name}'")
        val arr = p.arraySize
        if (arr != null && arr > 0) {
            builder.uniformParameterArray(uniformType, arr, precision, p.name)
        } else {
            builder.uniformParameter(uniformType, precision, p.name)
        }
    }

    private fun mapShading(raw: String): MaterialBuilder.Shading = when (raw.lowercase()) {
        "unlit" -> MaterialBuilder.Shading.UNLIT
        "subsurface" -> MaterialBuilder.Shading.SUBSURFACE
        "cloth" -> MaterialBuilder.Shading.CLOTH
        "specularglossiness", "specular_glossiness" -> MaterialBuilder.Shading.SPECULAR_GLOSSINESS
        else -> MaterialBuilder.Shading.LIT
    }

    private fun mapBlending(raw: String): MaterialBuilder.BlendingMode = when (raw.lowercase()) {
        "transparent" -> MaterialBuilder.BlendingMode.TRANSPARENT
        "add" -> MaterialBuilder.BlendingMode.ADD
        "masked" -> MaterialBuilder.BlendingMode.MASKED
        "fade" -> MaterialBuilder.BlendingMode.FADE
        "multiply" -> MaterialBuilder.BlendingMode.MULTIPLY
        "screen" -> MaterialBuilder.BlendingMode.SCREEN
        else -> MaterialBuilder.BlendingMode.OPAQUE
    }

    private fun mapVertexDomain(raw: String): MaterialBuilder.VertexDomain = when (raw.lowercase()) {
        "world" -> MaterialBuilder.VertexDomain.WORLD
        "view" -> MaterialBuilder.VertexDomain.VIEW
        "device" -> MaterialBuilder.VertexDomain.DEVICE
        else -> MaterialBuilder.VertexDomain.OBJECT
    }

    private fun mapCulling(raw: String): MaterialBuilder.CullingMode = when (raw.lowercase()) {
        "none" -> MaterialBuilder.CullingMode.NONE
        "front" -> MaterialBuilder.CullingMode.FRONT
        "frontandback", "front_and_back" -> MaterialBuilder.CullingMode.FRONT_AND_BACK
        else -> MaterialBuilder.CullingMode.BACK
    }

    private fun mapVertexAttribute(raw: String): MaterialBuilder.VertexAttribute? = when (raw.lowercase()) {
        "position" -> MaterialBuilder.VertexAttribute.POSITION
        "tangents" -> MaterialBuilder.VertexAttribute.TANGENTS
        "color" -> MaterialBuilder.VertexAttribute.COLOR
        "uv0" -> MaterialBuilder.VertexAttribute.UV0
        "uv1" -> MaterialBuilder.VertexAttribute.UV1
        "boneindices", "bone_indices" -> MaterialBuilder.VertexAttribute.BONE_INDICES
        "boneweights", "bone_weights" -> MaterialBuilder.VertexAttribute.BONE_WEIGHTS
        "custom0" -> MaterialBuilder.VertexAttribute.CUSTOM0
        "custom1" -> MaterialBuilder.VertexAttribute.CUSTOM1
        else -> null
    }

    private fun mapSamplerType(raw: String): MaterialBuilder.SamplerType? = when (raw.lowercase()) {
        "sampler2d" -> MaterialBuilder.SamplerType.SAMPLER_2D
        "sampler2darray" -> MaterialBuilder.SamplerType.SAMPLER_2D_ARRAY
        "samplercubemap" -> MaterialBuilder.SamplerType.SAMPLER_CUBEMAP
        "samplerexternal" -> MaterialBuilder.SamplerType.SAMPLER_EXTERNAL
        "sampler3d" -> MaterialBuilder.SamplerType.SAMPLER_3D
        "samplercubemaparray" -> MaterialBuilder.SamplerType.SAMPLER_CUBEMAP_ARRAY
        else -> null
    }

    private fun mapUniformType(raw: String): MaterialBuilder.UniformType? = when (raw.lowercase()) {
        "bool" -> MaterialBuilder.UniformType.BOOL
        "bool2" -> MaterialBuilder.UniformType.BOOL2
        "bool3" -> MaterialBuilder.UniformType.BOOL3
        "bool4" -> MaterialBuilder.UniformType.BOOL4
        "float" -> MaterialBuilder.UniformType.FLOAT
        "float2" -> MaterialBuilder.UniformType.FLOAT2
        "float3" -> MaterialBuilder.UniformType.FLOAT3
        "float4" -> MaterialBuilder.UniformType.FLOAT4
        "int" -> MaterialBuilder.UniformType.INT
        "int2" -> MaterialBuilder.UniformType.INT2
        "int3" -> MaterialBuilder.UniformType.INT3
        "int4" -> MaterialBuilder.UniformType.INT4
        "uint" -> MaterialBuilder.UniformType.UINT
        "uint2" -> MaterialBuilder.UniformType.UINT2
        "uint3" -> MaterialBuilder.UniformType.UINT3
        "uint4" -> MaterialBuilder.UniformType.UINT4
        "mat3" -> MaterialBuilder.UniformType.MAT3
        "mat4" -> MaterialBuilder.UniformType.MAT4
        else -> null
    }

    private fun upsertRecord(record: MaterialCompileRecord) {
        val current = _records.value.filterNot { it.name == record.name } + record
        _records.value = current.sortedBy { it.name }
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
