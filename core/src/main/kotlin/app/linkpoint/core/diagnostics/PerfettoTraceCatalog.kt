package app.linkpoint.core.diagnostics

/**
 * Classification tier for tracked `Linkpoint.*` Perfetto trace sections.
 *
 * - [CORE]: top-level frame/render/swap sections required on every viewport workload.
 * - [SUBSYSTEM]: optional per-workload subsystem sections omitted cleanly when a workload
 *   does not exercise that subsystem (for example zero-sculpt or zero-media tiers).
 */
enum class PerfettoTraceTier {
    CORE,
    SUBSYSTEM,
}

/**
 * Exact `Linkpoint.*` Perfetto slice name mapped to its exported macrobenchmark metric.
 */
data class PerfettoTraceSectionEntry(
    val sliceName: String,
    val metricName: String,
    val tier: PerfettoTraceTier,
    val requiredInBaseline: Boolean = false,
)

/**
 * Parameterized `Linkpoint.*` Perfetto slice prefix (for example `Linkpoint.AssetDecode.<label>`)
 * mapped to a normalized macrobenchmark metric name (`<metricPrefix><NormalizedLabel><metricSuffix>`).
 */
data class PerfettoTracePrefixEntry(
    val slicePrefix: String,
    val metricPrefix: String,
    val metricSuffix: String,
    val tier: PerfettoTraceTier,
    val knownLabels: List<String>,
) {
    fun metricNameForLabel(label: String): String? {
        val token = PerfettoTraceCatalog.normalizeMetricToken(label)
        if (token.isEmpty()) return null
        return "$metricPrefix$token$metricSuffix"
    }

    fun expandedMetricNames(): List<String> = knownLabels.mapNotNull(::metricNameForLabel)
}

/**
 * Explicitly documented non-exported structural wrapper slice excluded from macrobenchmark
 * extraction and CI parity enforcement.
 */
data class PerfettoTraceWrapperExclusion(
    val sliceName: String,
    val reason: String,
)

/**
 * Canonical Kotlin catalog of tracked `Linkpoint.*` Perfetto trace sections.
 *
 * Kept strictly synchronized with `tools/ci/perfetto_trace_catalog.json` via
 * `tools/ci/check_trace_catalog_parity.py`.
 */
object PerfettoTraceCatalog {
    val exactSections: List<PerfettoTraceSectionEntry> = listOf(
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.Frame",
            metricName = "rendererFrameDurationMs",
            tier = PerfettoTraceTier.CORE,
            requiredInBaseline = true,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.Render",
            metricName = "rendererRenderDurationMs",
            tier = PerfettoTraceTier.CORE,
            requiredInBaseline = false,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.GpuSubmitSwap",
            metricName = "rendererGpuSubmitSwapDurationMs",
            tier = PerfettoTraceTier.CORE,
            requiredInBaseline = true,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.SceneSync",
            metricName = "rendererSceneSyncDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.AvatarSkin",
            metricName = "rendererAvatarSkinDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.GpuTextureUpload",
            metricName = "rendererGpuTextureUploadDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.TextureDecode",
            metricName = "rendererTextureDecodeDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.MeshDecode",
            metricName = "rendererMeshDecodeDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.HudRender",
            metricName = "rendererHudRenderDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.HudSync",
            metricName = "rendererHudSyncDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.ProjectedLabels",
            metricName = "rendererProjectedLabelsDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.SculptDecode",
            metricName = "rendererSculptDecodeDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.GpuMediaUpload",
            metricName = "rendererGpuMediaUploadDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.EventQueuePoll",
            metricName = "rendererEventQueuePollDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.First3DFrame",
            metricName = "rendererFirst3DFrameDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.RegionFirst3DFrame",
            metricName = "rendererRegionFirst3DFrameDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.SceneRezWindowStart",
            metricName = "rendererSceneRezWindowStartDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
        PerfettoTraceSectionEntry(
            sliceName = "Linkpoint.SceneRezConverged",
            metricName = "rendererSceneRezConvergedDurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
        ),
    )

    val prefixSections: List<PerfettoTracePrefixEntry> = listOf(
        PerfettoTracePrefixEntry(
            slicePrefix = "Linkpoint.AssetDecode.",
            metricPrefix = "rendererAssetDecode",
            metricSuffix = "DurationMs",
            tier = PerfettoTraceTier.SUBSYSTEM,
            knownLabels = listOf(
                "Material",
                "Sculpt map",
                "Animation",
                "Settings",
            ),
        ),
    )

    val wrapperExclusions: List<PerfettoTraceWrapperExclusion> = listOf(
        PerfettoTraceWrapperExclusion(
            sliceName = "Linkpoint.Swap",
            reason = "Structural wrapper around Linkpoint.GpuSubmitSwap in WorldFrameTrace.swapAndSubmit; " +
                "timing is exported via Linkpoint.GpuSubmitSwap.",
        ),
    )

    private val exactSliceToMetric: Map<String, String> = exactSections.associate { it.sliceName to it.metricName }

    /**
     * Normalizes a parameterized trace label (such as `"Sculpt map"`) into a PascalCase
     * alphanumeric token (`"SculptMap"`) with no spaces or punctuation.
     */
    fun normalizeMetricToken(label: String): String {
        val out = StringBuilder(label.length)
        var capitalizeNext = true
        for (ch in label) {
            if (ch.isLetterOrDigit()) {
                val _ = out.append(if (capitalizeNext) ch.uppercaseChar() else ch)
                capitalizeNext = false
            } else {
                capitalizeNext = true
            }
        }
        return out.toString()
    }

    /**
     * Resolves a Perfetto slice name to its exported macrobenchmark metric name, or `null` if
     * the slice is not tracked by the catalog.
     */
    fun resolveMetricName(sliceName: String): String? {
        exactSliceToMetric[sliceName]?.let { return it }
        for (prefix in prefixSections) {
            if (sliceName.startsWith(prefix.slicePrefix)) {
                val rawLabel = sliceName.removePrefix(prefix.slicePrefix)
                return prefix.metricNameForLabel(rawLabel)
            }
        }
        return null
    }

    /**
     * Builds the Perfetto SQL `WHERE` clause predicates matching every tracked exact slice and
     * parameterized slice prefix.
     */
    fun buildPerfettoSlicePredicates(): List<String> = buildList(exactSections.size + prefixSections.size) {
        for (entry in exactSections) {
            val _ = add("""( slice.name = "${entry.sliceName}" )""")
        }
        for (prefix in prefixSections) {
            val _ = add("""( slice.name LIKE "${prefix.slicePrefix}%" )""")
        }
    }

    /**
     * Returns all exported macrobenchmark metric names in canonical catalog order
     * (core sections followed by exact subsystem sections and expanded prefix sections).
     */
    fun allExportedMetricNames(): List<String> = buildList {
        for (entry in exactSections) {
            val _ = add(entry.metricName)
        }
        for (prefix in prefixSections) {
            val _ = addAll(prefix.expandedMetricNames())
        }
    }
}
