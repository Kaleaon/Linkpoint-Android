package app.linkpoint.core.benchmark

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

/**
 * Shared canonical workload tier contract loaded from `tools/ci/canonical_workloads.json`
 * (packaged into `:core` `testFixtures` resources at build time).
 *
 * Used by `:mockgrid` (`OarBuilderMain.kt`), `:macrobenchmark` (`BenchmarkWorkloadServer.kt`),
 * and `:core` tests so OpenSim protocol baselines and Android Macrobenchmark frame timings
 * exercise identical scene budgets.
 */
@Serializable
data class CanonicalWorkloadManifest(
    val schemaVersion: Int,
    val tiers: List<CanonicalWorkloadTier>,
) {
    init {
        require(schemaVersion == CanonicalWorkloads.SCHEMA_VERSION) {
            "Unsupported canonical workload manifest schemaVersion=$schemaVersion " +
                "(expected ${CanonicalWorkloads.SCHEMA_VERSION})"
        }
        require(tiers.isNotEmpty()) { "Canonical workload manifest must define at least one tier" }
        val ids = tiers.map { it.id }
        require(ids.size == ids.toSet().size) {
            "Canonical workload manifest contains duplicate tier ids: $ids"
        }
    }
}

/**
 * Per-tier scene budget shared across OpenSim OAR generation, OpenSim live provisioning,
 * and Macrobenchmark loopback server emission.
 */
@Serializable
data class CanonicalWorkloadTier(
    val id: String,
    val description: String,
    val regionCount: Int,
    val rootPrimCount: Int,
    val totalPrimCount: Int,
    val linksetCount: Int,
    val primsPerLinkset: Int,
    val meshCount: Int,
    val rootMeshCount: Int,
    val staticMeshVariantCount: Int,
    val riggedMeshVariantCount: Int,
    val sculptCount: Int,
    val pbrMaterialCount: Int,
    val textureBudgetPerRegion: Int,
    val textureDimensions: List<Int>,
    val animeshCount: Int,
    val particleEmitterCount: Int,
    val remoteAvatarCount: Int,
    val opensimAccountCount: Int,
    val bomWearableCount: Int,
    val bomAppearanceMode: String,
    val terseUpdateIntervalMs: Long,
    val transitionMode: String = TRANSITION_MODE_NONE,
    val crossingCycles: Int = 0,
    val crossingBudgetMs: Long = 0L,
    val harnessDeltaNotes: String = "",
) {
    val linksetChildPrimCount: Int
        get() = if (linksetCount == 0) 0 else linksetCount * (primsPerLinkset - 1)

    val linksetMeshChildCount: Int
        get() = meshCount - rootMeshCount

    val standaloneRootPrimCount: Int
        get() = rootPrimCount - linksetCount - rootMeshCount - sculptCount

    val usesPbrMaterials: Boolean
        get() = pbrMaterialCount > 0

    val usesMultiAvatarSession: Boolean
        get() = remoteAvatarCount > 0

    val usesMultiLodMeshes: Boolean
        get() = staticMeshVariantCount > 0

    val usesWearableBakedVisualParams: Boolean
        get() = bomAppearanceMode == BOM_MODE_WEARABLE_BAKED_VISUAL_PARAMS

    val baseTextureDimension: Int
        get() = textureDimensions.first()

    val highResTextureDimension: Int
        get() = textureDimensions.last()

    val usesBorderCrossing: Boolean
        get() = transitionMode == TRANSITION_MODE_BORDER_CROSSING

    init {
        require(id.isNotBlank()) { "Canonical workload tier id must not be blank" }
        require(description.isNotBlank()) { "Tier '$id' description must not be blank" }
        require(regionCount >= 1) { "Tier '$id' regionCount must be >= 1 (was $regionCount)" }
        require(rootPrimCount >= 1) { "Tier '$id' rootPrimCount must be >= 1 (was $rootPrimCount)" }
        require(linksetCount >= 0) { "Tier '$id' linksetCount must be >= 0 (was $linksetCount)" }
        if (linksetCount == 0) {
            require(primsPerLinkset == 0) {
                "Tier '$id' primsPerLinkset must be 0 when linksetCount == 0 (was $primsPerLinkset)"
            }
        } else {
            require(primsPerLinkset >= 2) {
                "Tier '$id' primsPerLinkset must be >= 2 when linksetCount > 0 (was $primsPerLinkset)"
            }
        }
        val expectedTotal = rootPrimCount + linksetChildPrimCount
        require(totalPrimCount == expectedTotal) {
            "Tier '$id' totalPrimCount ($totalPrimCount) must equal rootPrimCount ($rootPrimCount) + " +
                "linksetChildPrimCount ($linksetChildPrimCount) = $expectedTotal"
        }
        require(meshCount >= 0 && rootMeshCount in 0..meshCount) {
            "Tier '$id' invalid mesh counts (meshCount=$meshCount, rootMeshCount=$rootMeshCount)"
        }
        require(linksetMeshChildCount <= linksetChildPrimCount) {
            "Tier '$id' linksetMeshChildCount ($linksetMeshChildCount) exceeds linksetChildPrimCount ($linksetChildPrimCount)"
        }
        require(staticMeshVariantCount >= 0 && riggedMeshVariantCount >= 0) {
            "Tier '$id' mesh variant counts must be non-negative"
        }
        require(sculptCount >= 0) { "Tier '$id' sculptCount must be >= 0 (was $sculptCount)" }
        require(standaloneRootPrimCount >= 0) {
            "Tier '$id' standaloneRootPrimCount must be >= 0 (was $standaloneRootPrimCount)"
        }
        require(pbrMaterialCount >= 0) { "Tier '$id' pbrMaterialCount must be >= 0 (was $pbrMaterialCount)" }
        require(textureBudgetPerRegion >= 1) {
            "Tier '$id' textureBudgetPerRegion must be >= 1 (was $textureBudgetPerRegion)"
        }
        require(textureDimensions.isNotEmpty()) {
            "Tier '$id' textureDimensions must not be empty"
        }
        require(textureDimensions.all { it > 0 && (it and (it - 1)) == 0 }) {
            "Tier '$id' textureDimensions must contain positive power-of-two sizes (was $textureDimensions)"
        }
        require(textureDimensions == textureDimensions.sorted().distinct()) {
            "Tier '$id' textureDimensions must be strictly ascending and distinct (was $textureDimensions)"
        }
        require(animeshCount in 0..rootMeshCount) {
            "Tier '$id' animeshCount ($animeshCount) must be in 0..rootMeshCount ($rootMeshCount)"
        }
        require(particleEmitterCount in 0..totalPrimCount) {
            "Tier '$id' particleEmitterCount ($particleEmitterCount) must be in 0..totalPrimCount ($totalPrimCount)"
        }
        require(remoteAvatarCount >= 0) { "Tier '$id' remoteAvatarCount must be >= 0 (was $remoteAvatarCount)" }
        require(opensimAccountCount >= 1 + remoteAvatarCount) {
            "Tier '$id' opensimAccountCount ($opensimAccountCount) must be >= 1 + remoteAvatarCount (${1 + remoteAvatarCount})"
        }
        require(bomWearableCount >= 0) { "Tier '$id' bomWearableCount must be >= 0 (was $bomWearableCount)" }
        require(bomAppearanceMode in VALID_BOM_MODES) {
            "Tier '$id' has unsupported bomAppearanceMode '$bomAppearanceMode' (expected one of $VALID_BOM_MODES)"
        }
        require(terseUpdateIntervalMs >= 0L) {
            "Tier '$id' terseUpdateIntervalMs must be >= 0 (was $terseUpdateIntervalMs)"
        }
        require(transitionMode in VALID_TRANSITION_MODES) {
            "Tier '$id' has unsupported transitionMode '$transitionMode' (expected one of $VALID_TRANSITION_MODES)"
        }
        require(crossingCycles >= 0) {
            "Tier '$id' crossingCycles must be >= 0 (was $crossingCycles)"
        }
        require(crossingBudgetMs >= 0L) {
            "Tier '$id' crossingBudgetMs must be >= 0 (was $crossingBudgetMs)"
        }
        if (usesBorderCrossing) {
            require(regionCount >= 2) {
                "Tier '$id' border-crossing workload requires regionCount >= 2 (was $regionCount)"
            }
            require(crossingCycles >= 1) {
                "Tier '$id' border-crossing workload requires crossingCycles >= 1 (was $crossingCycles)"
            }
            require(crossingBudgetMs > 0L) {
                "Tier '$id' border-crossing workload requires crossingBudgetMs > 0 (was $crossingBudgetMs)"
            }
        }
    }

    companion object {
        const val BOM_MODE_NONE: String = "none"
        const val BOM_MODE_WEARABLE_BAKED_VISUAL_PARAMS: String = "wearable_baked_visual_params"
        val VALID_BOM_MODES: Set<String> = setOf(BOM_MODE_NONE, BOM_MODE_WEARABLE_BAKED_VISUAL_PARAMS)
        const val TRANSITION_MODE_NONE: String = "none"
        const val TRANSITION_MODE_BORDER_CROSSING: String = "border-crossing"
        val VALID_TRANSITION_MODES: Set<String> = setOf(TRANSITION_MODE_NONE, TRANSITION_MODE_BORDER_CROSSING)
    }
}

@Serializable
data class CanonicalWorkloadContract(
    val manifest: String = CanonicalWorkloads.MANIFEST_REPO_PATH,
    val schemaVersion: Int,
    val tierId: String,
    val manifestSha256: String,
    val tierFingerprint: String,
)

data class OpenSimWorkloadReportSnapshot(
    val accountsConnected: Int = 0,
    val avatarObjectsCount: Int = 0,
    val nonAvatarObjectsCount: Int = 0,
    val animeshObjectsCount: Int = 0,
    val texturesDecoded: Int = 0,
    val riggedMeshesDecoded: Int = 0,
    val multiLodVerifiedCount: Int = 0,
    val sculptsDecoded: Int = 0,
    val materialsRequested: Int = 0,
    val materialsDecoded: Int = 0,
    val materialsFailed: Int = 0,
    val material404Count: Int = 0,
    val teleportCyclesCompleted: Int = 0,
    val teleportDistinctTexturesSeen: Int = 0,
    val teleportCacheEvictions: Int = 0,
    val borderCrossingCyclesCompleted: Int = 0,
    val borderCrossingCount: Int = 0,
    val borderCrossingDistinctTexturesSeen: Int = 0,
    val borderCrossingCacheEvictions: Int = 0,
    val bomWearablesBakedCount: Int = 0,
)

object CanonicalWorkloads {
    const val SCHEMA_VERSION: Int = 1
    const val MANIFEST_REPO_PATH: String = "tools/ci/canonical_workloads.json"
    const val MANIFEST_RESOURCE_PATH: String = "/app/linkpoint/core/benchmark/canonical_workloads.json"
    const val SPARSE_BASELINE_ID: String = "sparse-baseline"
    const val DENSE_PBR_ID: String = "dense-pbr"
    const val CROWDED_AVATARS_ID: String = "crowded-avatars"
    const val TELEPORT_CHURN_ID: String = "teleport-churn"
    const val HEAVY_COMBINED_ID: String = "heavy-combined"
    const val REGION_CROSSING_ID: String = "region-crossing"
    const val EXECUTION_MODE_HEADLESS_JVM_PROTOCOL: String = "headless-jvm-protocol"
    const val EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING: String = "android-device-frame-timing"

    private val json = Json {
        ignoreUnknownKeys = false
    }

    private val rawManifestText: String by lazy {
        val stream =
            CanonicalWorkloads::class.java.getResourceAsStream(MANIFEST_RESOURCE_PATH)
                ?: error(
                    "Missing canonical workload manifest resource at '$MANIFEST_RESOURCE_PATH'. " +
                        "Ensure tools/ci/canonical_workloads.json is packaged into :core testFixtures resources.",
                )
        stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    val manifest: CanonicalWorkloadManifest by lazy {
        parseManifest(rawManifestText)
    }

    val tiers: List<CanonicalWorkloadTier>
        get() = manifest.tiers

    val tierIds: List<String>
        get() = tiers.map { it.id }

    private val tiersByIdMap: Map<String, CanonicalWorkloadTier> by lazy {
        tiers.associateBy { it.id }
    }

    private val cachedManifestSha256: String by lazy {
        manifestSha256(rawManifestText)
    }

    private val cachedTierFingerprints: Map<String, String> by lazy {
        tierFingerprints(rawManifestText)
    }

    fun tierById(id: String): CanonicalWorkloadTier {
        val key = id.trim().lowercase()
        return tiersByIdMap[key]
            ?: throw IllegalArgumentException(
                "Unknown canonical workload tier '$id'. Expected one of: ${tierIds.joinToString(", ")}",
            )
    }

    fun contractFor(tierId: String): CanonicalWorkloadContract {
        val tier = tierById(tierId)
        val fingerprint = cachedTierFingerprints[tier.id]
            ?: error("Missing canonical tier fingerprint for '${tier.id}'")
        return CanonicalWorkloadContract(
            manifest = MANIFEST_REPO_PATH,
            schemaVersion = manifest.schemaVersion,
            tierId = tier.id,
            manifestSha256 = cachedManifestSha256,
            tierFingerprint = fingerprint,
        )
    }

    fun parseManifest(rawJson: String): CanonicalWorkloadManifest = json.decodeFromString(CanonicalWorkloadManifest.serializer(), rawJson)

    /**
     * Evaluates capability-driven functional correctness assertions for an OpenSim workload run
     * against its [CanonicalWorkloadTier]. Returns a list of human-readable violation messages
     * (empty when all required tier capabilities were exercised).
     */
    fun validateOpenSimWorkloadReport(
        tier: CanonicalWorkloadTier,
        report: OpenSimWorkloadReportSnapshot,
    ): List<String> = buildList {
        if (tier.rootPrimCount >= 100) {
            if (report.nonAvatarObjectsCount < tier.rootPrimCount) {
                add(
                    "Expected high-density scene (>= ${tier.rootPrimCount} prims) for '${tier.id}', " +
                        "got ${report.nonAvatarObjectsCount}",
                )
            }
        } else if (tier.totalPrimCount <= 20) {
            if (report.nonAvatarObjectsCount !in 10..40) {
                add(
                    "Expected low-object baseline scene (10..40 prims) for '${tier.id}', " +
                        "got ${report.nonAvatarObjectsCount}",
                )
            }
        }

        val minBaselineTextures = minOf(tier.textureBudgetPerRegion, 3)
        if (report.texturesDecoded < minBaselineTextures) {
            add(
                "Expected >= $minBaselineTextures baseline textures decoded for '${tier.id}', " +
                    "got ${report.texturesDecoded}",
            )
        }

        if (tier.usesMultiLodMeshes && report.multiLodVerifiedCount < tier.staticMeshVariantCount) {
            add(
                "Expected >= ${tier.staticMeshVariantCount} multi-LOD meshes verified for '${tier.id}', " +
                    "got ${report.multiLodVerifiedCount}",
            )
        }

        if (tier.sculptCount > 0 && report.sculptsDecoded < 1) {
            add("Expected >= 1 sculpt decoded for '${tier.id}', got ${report.sculptsDecoded}")
        }

        if (tier.usesPbrMaterials) {
            if (report.material404Count != 0) {
                add("Expected zero PBR material 404s for '${tier.id}', got ${report.material404Count}")
            }
            if (report.materialsFailed != 0) {
                add("Expected zero PBR material decode failures for '${tier.id}', got ${report.materialsFailed}")
            }
            if (report.materialsRequested < tier.pbrMaterialCount) {
                add(
                    "Expected >= ${tier.pbrMaterialCount} PBR materials requested for '${tier.id}', " +
                        "got ${report.materialsRequested}",
                )
            }
            if (report.materialsDecoded != report.materialsRequested) {
                add(
                    "Expected all ${report.materialsRequested} requested PBR materials to decode cleanly for '${tier.id}', " +
                        "got ${report.materialsDecoded}",
                )
            }
        }

        if (tier.usesMultiAvatarSession) {
            if (report.accountsConnected < tier.opensimAccountCount) {
                add(
                    "Expected >= ${tier.opensimAccountCount} active accounts connected for '${tier.id}', " +
                        "got ${report.accountsConnected}",
                )
            }
            val expectedMinAvatars = 1 + tier.remoteAvatarCount
            if (report.avatarObjectsCount < expectedMinAvatars) {
                add(
                    "Expected >= $expectedMinAvatars avatar objects measured in scene for '${tier.id}', " +
                        "got ${report.avatarObjectsCount}",
                )
            }
        }

        if (tier.animeshCount > 0 && report.animeshObjectsCount < tier.animeshCount) {
            add(
                "Expected >= ${tier.animeshCount} Animesh objects in scene for '${tier.id}', " +
                    "got ${report.animeshObjectsCount}",
            )
        }

        if (tier.riggedMeshVariantCount > 0 && report.riggedMeshesDecoded < 1) {
            add("Expected >= 1 rigged mesh decoded for '${tier.id}', got ${report.riggedMeshesDecoded}")
        }

        if (tier.usesWearableBakedVisualParams) {
            val expectedMinBomWearablesBaked = report.accountsConnected * tier.bomWearableCount
            if (tier.bomWearableCount <= 0 || report.bomWearablesBakedCount < expectedMinBomWearablesBaked) {
                add(
                    "Expected BoM wearable baking exercised for all connected avatars " +
                        "(>= $expectedMinBomWearablesBaked) for '${tier.id}', got ${report.bomWearablesBakedCount}",
                )
            }
        }

        if (tier.regionCount >= 2) {
            if (tier.usesBorderCrossing) {
                if (report.borderCrossingCyclesCompleted < tier.crossingCycles) {
                    add(
                        "Expected >= ${tier.crossingCycles} border-crossing cycles completed for '${tier.id}', " +
                            "got ${report.borderCrossingCyclesCompleted}",
                    )
                }
                if (report.borderCrossingCount <= 0) {
                    add("Expected borderCrossingCount > 0 for '${tier.id}', got ${report.borderCrossingCount}")
                }
                if (report.borderCrossingDistinctTexturesSeen < 50) {
                    add(
                        "Expected distinct textures across adjacent regions (>= 50) for '${tier.id}', " +
                            "got ${report.borderCrossingDistinctTexturesSeen}",
                    )
                }
                if (report.borderCrossingCacheEvictions <= 0) {
                    add(
                        "Expected bounded cache turnover/evictions > 0 during region crossings for '${tier.id}', " +
                            "got ${report.borderCrossingCacheEvictions}",
                    )
                }
            } else {
                if (report.teleportCyclesCompleted < 2) {
                    add(
                        "Expected >= 2 teleport cycles completed for '${tier.id}', " +
                            "got ${report.teleportCyclesCompleted}",
                    )
                }
                if (report.teleportDistinctTexturesSeen < 50) {
                    add(
                        "Expected distinct textures across multiple regions (>= 50) for '${tier.id}', " +
                            "got ${report.teleportDistinctTexturesSeen}",
                    )
                }
                if (report.teleportCacheEvictions <= 0) {
                    add(
                        "Expected bounded cache turnover/evictions > 0 for '${tier.id}', " +
                            "got ${report.teleportCacheEvictions}",
                    )
                }
            }
        }
    }

    /**
     * Computes deterministic SHA-256 hex fingerprints per tier using sorted-key compact JSON
     * matching Python's `json.dumps(tier, sort_keys=True, separators=(",", ":"), ensure_ascii=True)`.
     */
    fun tierFingerprints(rawJson: String = rawManifestText): Map<String, String> {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val tiersArray = root["tiers"]?.jsonArray
            ?: error("Canonical workload manifest missing 'tiers' array")
        return buildMap {
            for (element in tiersArray) {
                val obj = element.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content
                    ?: error("Canonical workload tier missing 'id'")
                put(id, sha256Hex(canonicalizeJson(obj)))
            }
        }
    }

    fun manifestSha256(rawJson: String = rawManifestText): String {
        val root = json.parseToJsonElement(rawJson)
        return sha256Hex(canonicalizeJson(root))
    }

    private fun canonicalizeJson(element: JsonElement): String = when (element) {
        is JsonNull -> "null"

        is JsonPrimitive -> element.toString()

        is JsonArray -> element.joinToString(separator = ",", prefix = "[", postfix = "]") { canonicalizeJson(it) }

        is JsonObject ->
            element.entries
                .sortedBy { it.key }
                .joinToString(separator = ",", prefix = "{", postfix = "}") { (k, v) ->
                    "${JsonPrimitive(k)}:${canonicalizeJson(v)}"
                }
    }

    private fun sha256Hex(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).toHexString()
}
