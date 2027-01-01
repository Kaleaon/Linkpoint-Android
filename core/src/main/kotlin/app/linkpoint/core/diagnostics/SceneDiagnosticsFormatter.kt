package app.linkpoint.core.diagnostics

import app.linkpoint.core.model.SimTelemetry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale

object SceneDiagnosticsFormatter {
    const val JSON_SCHEMA_VERSION: Int = 1

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = true
    }

    private val compactJson = Json {
        prettyPrint = false
        encodeDefaults = true
        explicitNulls = true
    }

    internal fun f2(v: Float): String = String.format(Locale.US, "%.2f", v)
    private fun f3(v: Float): String = String.format(Locale.US, "%.3f", v)
    private fun f2MsOrDash(v: Float?): String = cleanNullableFloat(v)?.let { "${f2(it)} ms" } ?: "—"
    private fun f2PctOrDash(ratio: Float?): String = cleanNullableFloat(ratio)?.coerceIn(0f, 1f)?.let { "${f2(it * 100f)}%" } ?: "—"
    private fun f2KbpsOrDash(v: Float?): String = cleanNullableFloat(v)?.coerceAtLeast(0f)?.let { "${f2(it)} kbps" } ?: "—"
    internal fun cleanFloat(v: Float): Float = if (v.isFinite()) v else 0f
    internal fun cleanNullableFloat(v: Float?): Float? = v?.takeIf { it.isFinite() }
    private fun cleanStr(s: String): String = BugReportSanitizer.sanitize(s)
    private fun cleanNullableStr(s: String?): String? = s?.let(BugReportSanitizer::sanitize)

    fun appendPipelineTelemetryMarkdown(
        out: StringBuilder,
        pipelineTelemetry: RenderPipelineTelemetry,
    ) {
        out.appendLine("## Render Pipeline & Post-Processing Telemetry")
        val postProc = pipelineTelemetry.postProcessingEnabled?.toString() ?: "—"
        val toneMap = pipelineTelemetry.toneMapping ?: "—"
        val bloomOn = pipelineTelemetry.bloomEnabled?.toString() ?: "—"
        val bloomStr = cleanNullableFloat(pipelineTelemetry.bloomStrength)?.let(::f3) ?: "—"
        val bloomLvls = pipelineTelemetry.bloomLevels?.toString() ?: "—"
        val bloomClamp = cleanNullableFloat(pipelineTelemetry.bloomHighlightClamp)?.let(::f2) ?: "—"
        val fogOn = pipelineTelemetry.viewFogEnabled?.toString() ?: "—"
        val fogIbl = pipelineTelemetry.viewFogIblColor?.toString() ?: "—"
        val dynRes = pipelineTelemetry.dynamicResolutionEnabled?.toString() ?: "—"
        val maxScale = pipelineTelemetry.maxRenderScalePercent?.let { "$it%" } ?: "—"
        val aurora = pipelineTelemetry.auroraSkyActive?.toString() ?: "—"
        val godRays = pipelineTelemetry.godRaysActive?.toString() ?: "—"
        val godRaysStr = cleanNullableFloat(pipelineTelemetry.godRaysStrength)?.let(::f3) ?: "—"
        val refraction = pipelineTelemetry.refractionPassActive?.toString() ?: "—"
        val warmed = pipelineTelemetry.shaderVariantsWarmed?.toString() ?: "—"
        val scheduled = pipelineTelemetry.shaderVariantsScheduled?.toString() ?: "—"
        out.appendLine("- **Backend:** `${pipelineTelemetry.backendLabel}` · **Post-Processing:** `$postProc` · **Tone Mapping:** `$toneMap`")
        out.appendLine("- **Bloom:** enabled=`$bloomOn`, strength=`$bloomStr`, levels=`$bloomLvls`, highlightClamp=`$bloomClamp`")
        out.appendLine("- **Filament View Fog:** enabled=`$fogOn`, iblColor=`$fogIbl`")
        out.appendLine("- **Dynamic Resolution:** enabled=`$dynRes`, maxScale=`$maxScale`")
        out.appendLine("- **Atmosphere & Offscreen Passes:** auroraSky=`$aurora`, godRays=`$godRays` (strength=`$godRaysStr`), refractionPass=`$refraction`")
        out.appendLine("- **Shader Variant Warmup:** warmed=`$warmed/$scheduled`")
        out.appendLine(
            "- **Skip Frame Hints:** idle=`${pipelineTelemetry.skipFrameIdleCount}`, spurious=`${pipelineTelemetry.skipFrameSpuriousCount}`, " +
                "displayStuffed=`${pipelineTelemetry.skipFrameDisplayStuffedCount}`, reclaimMemory=`${pipelineTelemetry.skipFrameReclaimMemoryCount}`",
        )
        out.appendLine(
            "- **GLES PBO Staging:** stagingBytes=`${pipelineTelemetry.pboStagingBytes.coerceAtLeast(0L)}`, " +
                "uploads=`${pipelineTelemetry.pboUploadCount.coerceAtLeast(0L)}`, cpuFallbacks=`${pipelineTelemetry.pboCpuFallbackCount.coerceAtLeast(0L)}`",
        )
    }

    fun appendFrameAndUiTelemetryMarkdown(
        out: StringBuilder,
        frameTelemetry: FramePerformanceTelemetry?,
        uiFrameTelemetry: UiFramePerformanceTelemetry?,
    ) {
        if (frameTelemetry == null && uiFrameTelemetry == null) return
        out.appendLine("## Frame Pacing, Phase Splits & Memory Telemetry")
        frameTelemetry?.let { ft ->
            out.appendLine(
                "- **Frame Pacing:** fps=`${ft.fps}/${ft.targetFps}`, mean=`${f2(cleanFloat(ft.meanFrameMs))} ms`, " +
                    "cpu=`${f2(cleanFloat(ft.cpuFrameMs))} ms`, gpu=`${f2(cleanFloat(ft.gpuFrameMs))} ms`, " +
                    "p50=`${f2(cleanFloat(ft.p50FrameMs))} ms`, p95=`${f2(cleanFloat(ft.p95FrameMs))} ms`, p99=`${f2(cleanFloat(ft.p99FrameMs))} ms`, " +
                    "jank=`${ft.jankFrames}/${ft.sampleCount}` (`${f2(cleanFloat(ft.jankPercent))}%`), " +
                    "uiToSwap=`${f2(cleanFloat(ft.uiToSwapMs))} ms`, source=`${ft.source}`",
            )
            out.appendLine(
                "- **Phase Splits:** sync=`${f2(cleanFloat(ft.syncPhaseMs))} ms`, avatarSkin=`${f2(cleanFloat(ft.avatarSkinPhaseMs))} ms`, " +
                    "ui=`${f2(cleanFloat(ft.uiPhaseMs))} ms`, swap=`${f2(cleanFloat(ft.swapPhaseMs))} ms`",
            )
            val drawScope = ft.drawTelemetryScope?.takeIf { it.isNotBlank() } ?: "—"
            val mainKTris = f2(cleanFloat(ft.mainPassTriangleCount.coerceAtLeast(0) / 1000f))
            val offscreenKTris = f2(cleanFloat(ft.offscreenTriangleCount.coerceAtLeast(0) / 1000f))
            out.appendLine(
                "- **Draw Load:** drawCalls=`${ft.drawCalls}`, triangles=`${ft.triangleCount}` (`${f2(cleanFloat(ft.kTris))} KTris`) · " +
                    "main=`${ft.mainPassDrawCalls}` calls / `${ft.mainPassTriangleCount}` tris (`$mainKTris KTris`), " +
                    "offscreen=`${ft.offscreenDrawCalls}` calls / `${ft.offscreenTriangleCount}` tris (`$offscreenKTris KTris`), " +
                    "scope=`$drawScope`",
            )
            val nativePss = if (ft.nativePssMb >= 0) "${ft.nativePssMb} MB" else "—"
            val gfxPss = if (ft.graphicsPssMb >= 0) "${ft.graphicsPssMb} MB" else "—"
            val totalPss = if (ft.totalPssMb >= 0) "${ft.totalPssMb} MB" else "—"
            out.appendLine(
                "- **Unified Memory:** trackedGpu=`${ft.trackedGpuMemoryMb} MB` " +
                    "(tex=`${ft.textureMemoryMb} MB`, geom=`${ft.geometryMemoryMb} MB`, shadow=`${ft.shadowBufferMemoryMb} MB`) · " +
                    "PSS: native=`$nativePss`, graphics=`$gfxPss`, total=`$totalPss`",
            )
            val gpuMean = f2MsOrDash(ft.gpuDurationMeanMs)
            val gpuP50 = f2MsOrDash(ft.gpuDurationP50Ms)
            val gpuP95 = f2MsOrDash(ft.gpuDurationP95Ms)
            val gpuSrc = ft.gpuDurationSource ?: "—"
            out.appendLine(
                "- **GPU Duration:** mean=`$gpuMean`, p50=`$gpuP50`, p95=`$gpuP95`, " +
                    "samples=`${ft.gpuDurationSampleCount}`, source=`$gpuSrc`",
            )
        }
        uiFrameTelemetry?.let { ui ->
            val uiGpuMean = f2MsOrDash(ui.gpuDurationMeanMs)
            val uiGpuP50 = f2MsOrDash(ui.gpuDurationP50Ms)
            val uiGpuP95 = f2MsOrDash(ui.gpuDurationP95Ms)
            val uiGpuSrc = ui.gpuDurationSource ?: "—"
            out.appendLine(
                "- **Compose UI Frame Pacing:** cpu=`${f2(cleanFloat(ui.cpuFrameMs))} ms`, " +
                    "gpu=`${f2(cleanFloat(ui.gpuFrameMs))} ms`, " +
                    "p50=`${f2(cleanFloat(ui.p50FrameMs))} ms`, p95=`${f2(cleanFloat(ui.p95FrameMs))} ms`, p99=`${f2(cleanFloat(ui.p99FrameMs))} ms`, " +
                    "jank=`${ui.jankFrames}/${ui.sampleCount}` (`${f2(cleanFloat(ui.jankPercent))}%`), " +
                    "uiToSwap=`${f2(cleanFloat(ui.uiToSwapMs))} ms`, " +
                    "gpuDuration=`mean $uiGpuMean / p50 $uiGpuP50 / p95 $uiGpuP95` (samples=`${ui.gpuDurationSampleCount}`, source=`$uiGpuSrc`), " +
                    "source=`${ui.source}`",
            )
        }
    }

    fun appendNetworkDiagnosticsTelemetryMarkdown(
        out: StringBuilder,
        networkDiagnosticsTelemetry: NetworkDiagnosticsTelemetry,
    ) {
        out.appendLine("## Simulator & Network Telemetry")
        val simFps = cleanNullableFloat(networkDiagnosticsTelemetry.simFps)?.let(::f2) ?: "—"
        val dilation = cleanNullableFloat(networkDiagnosticsTelemetry.timeDilation)?.let(::f2) ?: "—"
        val physFps = cleanNullableFloat(networkDiagnosticsTelemetry.physicsFps)?.let(::f2) ?: "—"
        val rtt = networkDiagnosticsTelemetry.pingRttMs?.let { "$it ms" } ?: "—"
        val loss = f2PctOrDash(networkDiagnosticsTelemetry.packetLossRatio)
        val eqMs = networkDiagnosticsTelemetry.eventQueueLatencyMs?.let { "$it ms" } ?: "—"
        out.appendLine(
            "- **Simulator:** simFps=`$simFps`, timeDilation=`$dilation`, physicsFps=`$physFps`, " +
                "agents=`${networkDiagnosticsTelemetry.activeAgents ?: "—"}`, scripts=`${networkDiagnosticsTelemetry.activeScripts ?: "—"}`",
        )
        out.appendLine(
            "- **UDP & EventQueue:** pingRtt=`$rtt`, packetLoss=`$loss`, " +
                "sent=`${networkDiagnosticsTelemetry.packetsSentCount ?: "—"}`, resent=`${networkDiagnosticsTelemetry.packetsResentCount ?: "—"}`, " +
                "lost=`${networkDiagnosticsTelemetry.packetsLostCount ?: "—"}`, eventQueueLatency=`$eqMs`",
        )
    }

    fun appendTextureDecodeTelemetryMarkdown(
        out: StringBuilder,
        textureDecodeTelemetry: TextureDecodeTelemetry,
    ) {
        out.appendLine("## JPEG 2000 Decode & Texture Cache Telemetry")
        val j2kMean = f2MsOrDash(textureDecodeTelemetry.j2kMeanDecodeMs)
        val j2kP95 = f2MsOrDash(textureDecodeTelemetry.j2kP95DecodeMs)
        val j2kMpx = cleanNullableFloat(textureDecodeTelemetry.j2kDecodeMegapixelsPerSec)?.let { "${f2(it)} MP/s" } ?: "—"
        val j2kMb = cleanNullableFloat(textureDecodeTelemetry.j2kDecodeMegabytesPerSec)?.let { "${f2(it)} MB/s" } ?: "—"
        val hitRate = f2PctOrDash(textureDecodeTelemetry.textureCacheHitRate)
        out.appendLine(
            "- **J2K Decode:** count=`${textureDecodeTelemetry.j2kDecodeCount}` (native=`${textureDecodeTelemetry.j2kNativeDecodeCount}`), " +
                "mean=`$j2kMean`, p95=`$j2kP95`, throughput=`$j2kMpx / $j2kMb` · **Texture Cache:** hits=`${textureDecodeTelemetry.textureCacheHits}`, " +
                "misses=`${textureDecodeTelemetry.textureCacheMisses}`, hitRate=`$hitRate`",
        )
    }

    fun appendAssetAndStreamerTelemetryMarkdown(
        out: StringBuilder,
        assetTelemetry: AssetPipelineTelemetry?,
        streamerStats: TextureStreamerTelemetry?,
        gpuTextureEvictions: Long = 0L,
        gpuTextureEvictedBytes: Long = 0L,
    ) {
        if (assetTelemetry == null &&
            streamerStats == null &&
            gpuTextureEvictions <= 0L &&
            gpuTextureEvictedBytes <= 0L
        ) {
            return
        }
        out.appendLine("## Asset Pipeline & Texture Streamer Telemetry")
        assetTelemetry?.let { at ->
            val ramPct = f2PctOrDash(at.ramHitRate)
            val diskPct = f2PctOrDash(at.diskHitRate)
            val windowErrRatePct = f2PctOrDash(at.windowHttpErrorRate)
            out.appendLine(
                "- **Cache & HTTP:** ramHits=`${at.totalRamHits}` ($ramPct), diskHits=`${at.totalDiskHits}` ($diskPct), " +
                    "misses=`${at.totalMisses}`, coalescedJoins=`${at.totalCoalescedJoins}` " +
                    "(tex=${at.textures.coalescedJoins}, mesh=${at.meshes.coalescedJoins}, mat=${at.materials.coalescedJoins}, sculpt=${at.sculpts.coalescedJoins}), " +
                    "httpErrors=`${at.totalHttpErrors}` (429=${at.totalHttpErrors429}, 5xx=${at.totalHttpErrors5xx}, 4xx=${at.totalHttpErrors4xx}, timeouts=${at.totalHttpTimeouts}, retries=${at.totalHttpRetries}, windowErrRate=`$windowErrRatePct`), activeHttp=`${at.totalActiveHttp}`",
            )
            fun fmtDecode(f: AssetFetcherTelemetry): String = "`avg ${f2MsOrDash(f.decodeAvgMs)} / max ${f2MsOrDash(f.decodeMaxMs)}` (n=${f.decodeCount}) " +
                "[p50 ${f2MsOrDash(f.decodeP50Ms)} / p95 ${f2MsOrDash(f.decodeP95Ms)}]"
            fun fmtHttpFetch(f: AssetFetcherTelemetry): String = "`avg ${f2MsOrDash(f.httpFetchAvgMs)} / max ${f2MsOrDash(f.httpFetchMaxMs)} / last ${f2MsOrDash(f.httpFetchLastMs)}` (n=${f.httpFetchCount}) " +
                "[p50 ${f2MsOrDash(f.httpFetchP50Ms)} / p95 ${f2MsOrDash(f.httpFetchP95Ms)}]"
            out.appendLine(
                "- **Decode Latency:** tex=${fmtDecode(at.textures)}, " +
                    "mesh=${fmtDecode(at.meshes)}, " +
                    "mat=${fmtDecode(at.materials)}, " +
                    "sculpt=${fmtDecode(at.sculpts)}",
            )
            out.appendLine(
                "- **HTTP Fetch Latency:** tex=${fmtHttpFetch(at.textures)}, " +
                    "mesh=${fmtHttpFetch(at.meshes)}, " +
                    "mat=${fmtHttpFetch(at.materials)}, " +
                    "sculpt=${fmtHttpFetch(at.sculpts)}",
            )
            out.appendLine(
                "- **HTTP Asset Bandwidth:** total=`${f2KbpsOrDash(at.totalHttpInKbps)}` (`${at.totalHttpBytesIn}` bytes) · " +
                    "tex=`${f2KbpsOrDash(at.textures.httpInKbps)}` (`${at.textures.httpBytesIn}` B), " +
                    "mesh=`${f2KbpsOrDash(at.meshes.httpInKbps)}` (`${at.meshes.httpBytesIn}` B), " +
                    "mat=`${f2KbpsOrDash(at.materials.httpInKbps)}` (`${at.materials.httpBytesIn}` B), " +
                    "sculpt=`${f2KbpsOrDash(at.sculpts.httpInKbps)}` (`${at.sculpts.httpBytesIn}` B)",
            )
            if (at.textures.rawRamHits > 0L || at.textures.rawDiskHits > 0L) {
                out.appendLine(
                    "- **Raw J2K Byte Cache Hits:** ram=`${at.textures.rawRamHits}`, disk=`${at.textures.rawDiskHits}`",
                )
            }
        }
        if (gpuTextureEvictions > 0L || gpuTextureEvictedBytes > 0L) {
            val evictedMb = f2(gpuTextureEvictedBytes / (1024f * 1024f))
            out.appendLine(
                "- **GPU Texture Evictions:** count=`$gpuTextureEvictions`, evictedBytes=`$gpuTextureEvictedBytes` ($evictedMb MB)",
            )
        }
        streamerStats?.let { st ->
            out.appendLine(
                "- **Texture Streamer:** queued=`${st.queuedCount}`, active=`${st.activeCount}`, " +
                    "readyForGpu=`${st.readyForGpuCount}` (${st.readyForGpuBytes / (1024L * 1024L)} MB), " +
                    "completed=`${st.asyncStreamsCompleted}`, prefetches=`${st.asyncPrefetchesCompleted}`, failed=`${st.failedStreams}`",
            )
        }
    }

    fun appendNetworkAndSimTelemetryMarkdown(
        out: StringBuilder,
        networkTelemetry: NetworkTelemetry?,
        simTelemetry: SimTelemetry?,
    ) {
        if (networkTelemetry == null && simTelemetry == null) return
        out.appendLine("## Network & Simulator Telemetry")
        networkTelemetry?.let { nt ->
            val ping = nt.pingRttMs?.let { "$it ms" } ?: "—"
            val eqLast = nt.eventQueueLastPollMs?.let { "$it ms" } ?: "—"
            val eqAvg = f2MsOrDash(nt.eventQueueAvgPollMs)
            val eqMax = nt.eventQueueMaxPollMs?.let { "$it ms" } ?: "—"
            out.appendLine(
                "- **UDP Circuit:** in=`${f2KbpsOrDash(nt.udpInKbps)}`, out=`${f2KbpsOrDash(nt.udpOutKbps)}`, " +
                    "lossWindow=`${f2PctOrDash(nt.windowPacketLossRatio)}`, resendRateWindow=`${f2PctOrDash(nt.windowResendRate)}`, lossLifetime=`${f2PctOrDash(nt.packetLossRatio)}`, " +
                    "resent=`${nt.packetsResent}`, lost=`${nt.packetsLost}`, ping=`$ping`",
            )
            out.appendLine(
                "- **EventQueue:** polls=`${nt.eventQueuePollCount}`, last=`$eqLast`, avg=`$eqAvg`, max=`$eqMax`, " +
                    "idleTimeouts=`${nt.eventQueueIdleTimeouts}`, errorPolls=`${nt.eventQueueErrorPollCount}`",
            )
        }
        simTelemetry?.let(out::appendSimTelemetryMarkdown)
    }

    fun appendThermalGovernorTelemetryMarkdown(
        out: StringBuilder,
        thermalGovernor: ThermalGovernorTelemetry,
    ) {
        out.appendLine("## Thermal, Power & Frame Governor Telemetry")
        val headroomLabel = thermalGovernor.thermalHeadroom?.takeIf { it.isFinite() && it >= 0f }?.let(::f3) ?: "—"
        out.appendLine(
            "- **Governor:** budgetTier=`${thermalGovernor.budgetTier}`, emaFrameMs=`${f2MsOrDash(thermalGovernor.emaFrameTimeMs)}`, " +
                "targetFrameMs=`${f2MsOrDash(thermalGovernor.targetFrameTimeMs)}`, gpuOverloaded=`${thermalGovernor.gpuOverloaded}`",
        )
        out.appendLine(
            "- **Thermal & Power:** pressure=`${thermalGovernor.thermalPressure}`, headroom=`$headroomLabel` " +
                "(tier=`${thermalGovernor.thermalHeadroomTier}`), batterySaver=`${thermalGovernor.effectiveBatterySaver}`, " +
                "gameMode=`${thermalGovernor.androidGameMode}`, preferPowerEfficiency=`${thermalGovernor.preferPowerEfficiency}`",
        )
    }

    fun appendAvatarComplexityTelemetryMarkdown(
        out: StringBuilder,
        avatarComplexity: AvatarComplexitySummary,
    ) {
        out.appendLine("## Avatar Complexity (ARC) Telemetry")
        val selfArcLabel = avatarComplexity.selfArc?.toString() ?: "—"
        val limitLabel = if (avatarComplexity.maxComplexityLimit > 0) avatarComplexity.maxComplexityLimit.toString() else "unlimited"
        out.appendLine(
            "- **Summary:** nearbyAvatars=`${avatarComplexity.nearbyAvatarCount}`, totalNearbyArc=`${avatarComplexity.totalNearbyArc}`, " +
                "selfArc=`$selfArcLabel`, overLimit=`${avatarComplexity.overLimitCount}`, jellyDolls=`${avatarComplexity.jellyDollCount}`, " +
                "maxComplexityLimit=`$limitLabel`",
        )
        if (avatarComplexity.topHeaviestAvatars.isNotEmpty()) {
            val topSummary = avatarComplexity.topHeaviestAvatars.joinToString(", ") { entry ->
                val flags = buildList {
                    if (entry.isSelf) add("self")
                    if (entry.isJellyDoll) add("jelly")
                    if (entry.isOverLimit) add("over")
                }.joinToString("/").let { if (it.isNotEmpty()) " [$it]" else "" }
                "${entry.avatarId}=${entry.score} (att=${entry.attachmentCount}, tris=${entry.triangleEstimate})$flags"
            }
            out.appendLine("- **Top Heaviest Avatars:** $topSummary")
        }
    }

    /**
     * Serializes [snapshot] into deterministic, versioned JSON suitable for automated
     * performance regression harnesses without Markdown scraping.
     *
     * Never emits device-identifying strings or unsanitized secrets/PII. Unmeasured PSS values
     * (`< 0`) are serialized as `null`.
     */
    fun toJson(
        snapshot: SceneDiagnosticsSnapshot,
        prettyPrint: Boolean = true,
    ): String {
        val labelCounts = LinkedHashMap<String, Int>()
        for (obj in snapshot.objects) {
            for (lbl in obj.labels) {
                labelCounts[lbl.tag] = (labelCounts[lbl.tag] ?: 0) + 1
            }
        }
        val sortedLabels = labelCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { JsonLabelCount(tag = it.key, count = it.value) }

        val dto = JsonSceneDiagnosticsReport(
            schemaVersion = JSON_SCHEMA_VERSION,
            timestampMs = snapshot.timestampMs,
            timestampUtc = Instant.ofEpochMilli(snapshot.timestampMs).toString(),
            regionName = cleanStr(snapshot.regionName),
            waterHeight = cleanFloat(snapshot.waterHeight),
            camera = JsonCameraState(
                mode = cleanStr(snapshot.cameraMode),
                fovDegrees = cleanFloat(snapshot.fovDegrees),
                drawDistanceMeters = cleanFloat(snapshot.drawDistanceMeters),
                eye = JsonVec3(
                    x = cleanFloat(snapshot.cameraEye.x),
                    y = cleanFloat(snapshot.cameraEye.y),
                    z = cleanFloat(snapshot.cameraEye.z),
                ),
                lookAt = JsonVec3(
                    x = cleanFloat(snapshot.cameraLookAt.x),
                    y = cleanFloat(snapshot.cameraLookAt.y),
                    z = cleanFloat(snapshot.cameraLookAt.z),
                ),
            ),
            counts = JsonSceneCounts(
                drawn = snapshot.drawnCount,
                inSightTotal = snapshot.inSightTotalCount,
                regionObjects = snapshot.regionObjectCount,
                avatars = snapshot.avatarsCount,
                attachments = snapshot.attachmentsCount,
                particles = snapshot.particlesCount,
                lights = snapshot.lightsCount,
            ),
            environment = JsonEnvironmentLayers(
                skyEnabled = snapshot.skyEnabled,
                cloudsActive = snapshot.cloudsActive,
                starsActive = snapshot.starsActive,
                terrainActive = snapshot.terrainActive,
                waterActive = snapshot.waterActive,
            ),
            pipeline = snapshot.pipelineTelemetry?.let { pt ->
                JsonRenderPipelineTelemetry(
                    backendLabel = cleanStr(pt.backendLabel),
                    postProcessingEnabled = pt.postProcessingEnabled,
                    toneMapping = cleanNullableStr(pt.toneMapping),
                    bloomEnabled = pt.bloomEnabled,
                    bloomStrength = cleanNullableFloat(pt.bloomStrength),
                    bloomLevels = pt.bloomLevels,
                    bloomHighlightClamp = cleanNullableFloat(pt.bloomHighlightClamp),
                    viewFogEnabled = pt.viewFogEnabled,
                    viewFogIblColor = pt.viewFogIblColor,
                    dynamicResolutionEnabled = pt.dynamicResolutionEnabled,
                    maxRenderScalePercent = pt.maxRenderScalePercent,
                    auroraSkyActive = pt.auroraSkyActive,
                    godRaysActive = pt.godRaysActive,
                    godRaysStrength = cleanNullableFloat(pt.godRaysStrength),
                    refractionPassActive = pt.refractionPassActive,
                    shaderVariantsWarmed = pt.shaderVariantsWarmed,
                    shaderVariantsScheduled = pt.shaderVariantsScheduled,
                    skipFrameIdleCount = pt.skipFrameIdleCount,
                    skipFrameSpuriousCount = pt.skipFrameSpuriousCount,
                    skipFrameDisplayStuffedCount = pt.skipFrameDisplayStuffedCount,
                    skipFrameReclaimMemoryCount = pt.skipFrameReclaimMemoryCount,
                    pboStagingBytes = pt.pboStagingBytes.coerceAtLeast(0L),
                    pboUploadCount = pt.pboUploadCount.coerceAtLeast(0L),
                    pboCpuFallbackCount = pt.pboCpuFallbackCount.coerceAtLeast(0L),
                )
            },
            frameTelemetry = snapshot.frameTelemetry?.let { ft ->
                JsonFramePerformanceTelemetry(
                    fps = ft.fps,
                    targetFps = ft.targetFps,
                    meanFrameMs = cleanFloat(ft.meanFrameMs),
                    cpuFrameMs = cleanFloat(ft.cpuFrameMs),
                    gpuFrameMs = cleanFloat(ft.gpuFrameMs),
                    percentiles = JsonFramePercentiles(
                        p50Ms = cleanFloat(ft.p50FrameMs),
                        p95Ms = cleanFloat(ft.p95FrameMs),
                        p99Ms = cleanFloat(ft.p99FrameMs),
                    ),
                    jankFrames = ft.jankFrames,
                    sampleCount = ft.sampleCount,
                    jankPercent = cleanFloat(ft.jankPercent),
                    uiToSwapMs = cleanFloat(ft.uiToSwapMs),
                    source = cleanStr(ft.source),
                    phases = JsonFramePhases(
                        syncMs = cleanFloat(ft.syncPhaseMs),
                        avatarSkinMs = cleanFloat(ft.avatarSkinPhaseMs),
                        uiMs = cleanFloat(ft.uiPhaseMs),
                        swapMs = cleanFloat(ft.swapPhaseMs),
                    ),
                    drawLoad = JsonDrawLoad(
                        drawCalls = ft.drawCalls.coerceAtLeast(0),
                        triangleCount = ft.triangleCount.coerceAtLeast(0),
                        kTris = cleanFloat(ft.kTris),
                        mainPassDrawCalls = ft.mainPassDrawCalls.coerceAtLeast(0),
                        mainPassTriangleCount = ft.mainPassTriangleCount.coerceAtLeast(0),
                        offscreenDrawCalls = ft.offscreenDrawCalls.coerceAtLeast(0),
                        offscreenTriangleCount = ft.offscreenTriangleCount.coerceAtLeast(0),
                        scope = cleanNullableStr(ft.drawTelemetryScope),
                    ),
                    memory = JsonMemoryAccounting(
                        textureMb = ft.textureMemoryMb,
                        geometryMb = ft.geometryMemoryMb,
                        shadowBufferMb = ft.shadowBufferMemoryMb,
                        trackedGpuMb = ft.trackedGpuMemoryMb,
                        nativePssMb = ft.nativePssMb.takeIf { it >= 0 },
                        graphicsPssMb = ft.graphicsPssMb.takeIf { it >= 0 },
                        totalPssMb = ft.totalPssMb.takeIf { it >= 0 },
                    ),
                    gpu = JsonGpuDurationTelemetry(
                        meanMs = cleanNullableFloat(ft.gpuDurationMeanMs),
                        p50Ms = cleanNullableFloat(ft.gpuDurationP50Ms),
                        p95Ms = cleanNullableFloat(ft.gpuDurationP95Ms),
                        sampleCount = ft.gpuDurationSampleCount,
                        source = cleanNullableStr(ft.gpuDurationSource),
                    ),
                )
            },
            uiFrameTelemetry = snapshot.uiFrameTelemetry?.let { ui ->
                JsonUiFramePerformanceTelemetry(
                    cpuFrameMs = cleanFloat(ui.cpuFrameMs),
                    gpuFrameMs = cleanFloat(ui.gpuFrameMs),
                    percentiles = JsonFramePercentiles(
                        p50Ms = cleanFloat(ui.p50FrameMs),
                        p95Ms = cleanFloat(ui.p95FrameMs),
                        p99Ms = cleanFloat(ui.p99FrameMs),
                    ),
                    uiToSwapMs = cleanFloat(ui.uiToSwapMs),
                    jankFrames = ui.jankFrames,
                    sampleCount = ui.sampleCount,
                    jankPercent = cleanFloat(ui.jankPercent),
                    source = cleanStr(ui.source),
                    gpu = JsonGpuDurationTelemetry(
                        meanMs = cleanNullableFloat(ui.gpuDurationMeanMs),
                        p50Ms = cleanNullableFloat(ui.gpuDurationP50Ms),
                        p95Ms = cleanNullableFloat(ui.gpuDurationP95Ms),
                        sampleCount = ui.gpuDurationSampleCount,
                        source = cleanNullableStr(ui.gpuDurationSource),
                    ),
                )
            },
            networkDiagnosticsTelemetry = snapshot.networkDiagnosticsTelemetry?.let { nt ->
                JsonNetworkDiagnosticsTelemetry(
                    simFps = cleanNullableFloat(nt.simFps),
                    timeDilation = cleanNullableFloat(nt.timeDilation),
                    physicsFps = cleanNullableFloat(nt.physicsFps),
                    pingRttMs = nt.pingRttMs?.takeIf { it >= 0L },
                    packetLossRatio = cleanNullableFloat(nt.packetLossRatio),
                    packetsSentCount = nt.packetsSentCount?.takeIf { it >= 0L },
                    packetsResentCount = nt.packetsResentCount?.takeIf { it >= 0L },
                    packetsLostCount = nt.packetsLostCount?.takeIf { it >= 0L },
                    activeAgents = nt.activeAgents?.takeIf { it >= 0 },
                    activeScripts = nt.activeScripts?.takeIf { it >= 0 },
                    eventQueueLatencyMs = nt.eventQueueLatencyMs?.takeIf { it >= 0L },
                )
            },
            textureDecodeTelemetry = snapshot.textureDecodeTelemetry?.let { td ->
                JsonTextureDecodeTelemetry(
                    j2kDecodeCount = td.j2kDecodeCount.coerceAtLeast(0L),
                    j2kMeanDecodeMs = cleanNullableFloat(td.j2kMeanDecodeMs),
                    j2kP95DecodeMs = cleanNullableFloat(td.j2kP95DecodeMs),
                    j2kLastDecodeMs = cleanNullableFloat(td.j2kLastDecodeMs),
                    j2kNativeDecodeCount = td.j2kNativeDecodeCount.coerceAtLeast(0L),
                    j2kDecodeMegapixelsPerSec = cleanNullableFloat(td.j2kDecodeMegapixelsPerSec)?.coerceAtLeast(0f),
                    j2kDecodeMegabytesPerSec = cleanNullableFloat(td.j2kDecodeMegabytesPerSec)?.coerceAtLeast(0f),
                    textureCacheHits = td.textureCacheHits.coerceAtLeast(0L),
                    textureCacheMisses = td.textureCacheMisses.coerceAtLeast(0L),
                    textureCacheHitRate = cleanNullableFloat(td.textureCacheHitRate),
                )
            },
            assetTelemetry = snapshot.assetTelemetry?.let { at ->
                fun mapFetcher(f: AssetFetcherTelemetry) = JsonAssetFetcherTelemetry(
                    ramHits = f.ramHits,
                    diskHits = f.diskHits,
                    rawRamHits = f.rawRamHits,
                    rawDiskHits = f.rawDiskHits,
                    misses = f.misses,
                    coalescedJoins = f.coalescedJoins,
                    httpErrors = f.httpErrors,
                    httpErrors429 = f.httpErrors429,
                    httpErrors5xx = f.httpErrors5xx,
                    httpErrors4xx = f.httpErrors4xx,
                    httpTimeouts = f.httpTimeouts,
                    httpRetries = f.httpRetries,
                    windowHttpErrorRate = cleanFloat(f.windowHttpErrorRate).coerceIn(0f, 1f),
                    activeHttpRequests = f.activeHttpRequests,
                    pending = f.pending,
                    decodeCount = f.decodeCount,
                    decodeAvgMs = cleanFloat(f.decodeAvgMs),
                    decodeP50Ms = cleanFloat(f.decodeP50Ms),
                    decodeP95Ms = cleanFloat(f.decodeP95Ms),
                    decodeMaxMs = cleanFloat(f.decodeMaxMs),
                    decodeLastMs = cleanFloat(f.decodeLastMs),
                    httpFetchCount = f.httpFetchCount,
                    httpFetchAvgMs = cleanFloat(f.httpFetchAvgMs),
                    httpFetchP50Ms = cleanFloat(f.httpFetchP50Ms),
                    httpFetchP95Ms = cleanFloat(f.httpFetchP95Ms),
                    httpFetchMaxMs = cleanFloat(f.httpFetchMaxMs),
                    httpFetchLastMs = cleanFloat(f.httpFetchLastMs),
                    httpBytesIn = f.httpBytesIn.coerceAtLeast(0L),
                    httpInKbps = cleanFloat(f.httpInKbps).coerceAtLeast(0f),
                    ramHitRate = f.ramHitRate?.let(::cleanFloat),
                    diskHitRate = f.diskHitRate?.let(::cleanFloat),
                )
                JsonAssetPipelineTelemetry(
                    textures = mapFetcher(at.textures),
                    meshes = mapFetcher(at.meshes),
                    materials = mapFetcher(at.materials),
                    sculpts = mapFetcher(at.sculpts),
                    texturePreloadPending = at.texturePreloadPending,
                    totalRamHits = at.totalRamHits,
                    totalDiskHits = at.totalDiskHits,
                    totalMisses = at.totalMisses,
                    totalCoalescedJoins = at.totalCoalescedJoins,
                    totalHttpErrors = at.totalHttpErrors,
                    totalHttpErrors429 = at.totalHttpErrors429,
                    totalHttpErrors5xx = at.totalHttpErrors5xx,
                    totalHttpErrors4xx = at.totalHttpErrors4xx,
                    totalHttpTimeouts = at.totalHttpTimeouts,
                    totalHttpRetries = at.totalHttpRetries,
                    totalHttpBytesIn = at.totalHttpBytesIn.coerceAtLeast(0L),
                    totalHttpInKbps = cleanFloat(at.totalHttpInKbps).coerceAtLeast(0f),
                    ramHitRate = at.ramHitRate?.let(::cleanFloat),
                    diskHitRate = at.diskHitRate?.let(::cleanFloat),
                    overallCacheHitRate = at.overallCacheHitRate?.let(::cleanFloat),
                    windowHttpErrorRate = cleanFloat(at.windowHttpErrorRate).coerceIn(0f, 1f),
                )
            },
            networkTelemetry = snapshot.networkTelemetry?.let { nt ->
                JsonNetworkTelemetry(
                    udpInKbps = cleanFloat(nt.udpInKbps),
                    udpOutKbps = cleanFloat(nt.udpOutKbps),
                    bytesIn = nt.bytesIn,
                    bytesOut = nt.bytesOut,
                    packetsSent = nt.packetsSent,
                    packetsReceived = nt.packetsReceived,
                    packetsResent = nt.packetsResent,
                    packetsLost = nt.packetsLost,
                    packetLossRatio = cleanFloat(nt.packetLossRatio),
                    windowPacketLossRatio = cleanFloat(nt.windowPacketLossRatio),
                    windowResendRate = cleanFloat(nt.windowResendRate).coerceIn(0f, 1f),
                    windowSeconds = cleanFloat(nt.windowSeconds),
                    pingRttMs = nt.pingRttMs,
                    eventQueuePollCount = nt.eventQueuePollCount,
                    eventQueueLastPollMs = nt.eventQueueLastPollMs,
                    eventQueueAvgPollMs = nt.eventQueueAvgPollMs?.let(::cleanFloat),
                    eventQueueMaxPollMs = nt.eventQueueMaxPollMs,
                    eventQueueIdleTimeouts = nt.eventQueueIdleTimeouts,
                    eventQueueErrorPollCount = nt.eventQueueErrorPollCount,
                )
            },
            streamerStats = snapshot.streamerStats?.let { st ->
                JsonTextureStreamerStats(
                    queuedCount = st.queuedCount,
                    activeCount = st.activeCount,
                    readyForGpuCount = st.readyForGpuCount,
                    readyForGpuBytes = st.readyForGpuBytes,
                    asyncStreamsCompleted = st.asyncStreamsCompleted,
                    asyncPrefetchesCompleted = st.asyncPrefetchesCompleted,
                    failedStreams = st.failedStreams,
                    workerPoolCoreSize = st.workerPoolCoreSize,
                    workerPoolMaxSize = st.workerPoolMaxSize,
                )
            },
            simTelemetry = snapshot.simTelemetry?.toJsonSimTelemetry(),
            thermalGovernor = snapshot.thermalGovernor?.let { tg ->
                JsonThermalGovernorTelemetry(
                    budgetTier = cleanStr(tg.budgetTier),
                    emaFrameTimeMs = cleanFloat(tg.emaFrameTimeMs),
                    targetFrameTimeMs = cleanFloat(tg.targetFrameTimeMs),
                    thermalPressure = cleanStr(tg.thermalPressure),
                    thermalHeadroom = tg.thermalHeadroom?.takeIf { it.isFinite() && it >= 0f }?.let(::cleanFloat),
                    thermalHeadroomTier = cleanStr(tg.thermalHeadroomTier),
                    effectiveBatterySaver = tg.effectiveBatterySaver,
                    androidGameMode = cleanStr(tg.androidGameMode),
                    preferPowerEfficiency = tg.preferPowerEfficiency,
                    gpuOverloaded = tg.gpuOverloaded,
                )
            },
            avatarComplexity = snapshot.avatarComplexity?.let { arc ->
                JsonAvatarComplexitySummary(
                    nearbyAvatarCount = arc.nearbyAvatarCount.coerceAtLeast(0),
                    totalNearbyArc = arc.totalNearbyArc.coerceAtLeast(0L),
                    selfArc = arc.selfArc?.coerceAtLeast(0),
                    jellyDollCount = arc.jellyDollCount.coerceAtLeast(0),
                    overLimitCount = arc.overLimitCount.coerceAtLeast(0),
                    maxComplexityLimit = arc.maxComplexityLimit.coerceAtLeast(0),
                    topHeaviestAvatars = arc.topHeaviestAvatars.take(AvatarComplexitySummary.DEFAULT_TOP_HEAVIEST_LIMIT).map { entry ->
                        JsonAvatarComplexityEntry(
                            avatarId = entry.avatarId.toString(),
                            score = entry.score.coerceAtLeast(0),
                            attachmentCount = entry.attachmentCount.coerceAtLeast(0),
                            triangleEstimate = entry.triangleEstimate.coerceAtLeast(0),
                            isJellyDoll = entry.isJellyDoll,
                            isOverLimit = entry.isOverLimit,
                            isCrasherSpike = entry.isCrasherSpike,
                            isSelf = entry.isSelf,
                        )
                    },
                )
            },
            gpuTextureEvictions = snapshot.gpuTextureEvictions,
            gpuTextureEvictedBytes = snapshot.gpuTextureEvictedBytes,
            materialStatuses = snapshot.materialStatuses
                .sortedBy { it.name }
                .map { m ->
                    JsonMaterialStatus(
                        name = cleanStr(m.name),
                        source = cleanStr(m.source),
                        sizeBytes = m.sizeBytes,
                        compileMs = m.compileMs,
                        error = cleanNullableStr(m.error),
                    )
                },
            labelSummary = sortedLabels,
            objects = snapshot.objects.map { obj ->
                JsonSceneObject(
                    localId = obj.localId,
                    fullId = cleanNullableStr(obj.fullId),
                    displayName = cleanStr(obj.displayName),
                    category = obj.category.name,
                    renderState = cleanStr(obj.renderState),
                    distanceMeters = cleanFloat(obj.distanceMeters),
                    screenFillPercent = cleanFloat(obj.screenFillPercent),
                    inFrustum = obj.inFrustum,
                    cameraInsideBounds = obj.cameraInsideBounds,
                    geometryKind = cleanStr(obj.geometryKind),
                    lod = cleanNullableStr(obj.lod),
                    skinningMode = cleanStr(obj.skinningMode),
                    suspectScore = obj.suspectScore,
                    labels = obj.labels.map { it.tag }.sorted(),
                    faceCount = obj.faces.size,
                )
            },
        )
        return (if (prettyPrint) prettyJson else compactJson).encodeToString(dto)
    }

    fun toFullSceneMarkdown(snapshot: SceneDiagnosticsSnapshot): String = toMarkdown(snapshot = snapshot, maxDetailedObjects = Int.MAX_VALUE, fullScene = true)

    fun toMarkdown(
        snapshot: SceneDiagnosticsSnapshot,
        maxDetailedObjects: Int = 150,
        fullScene: Boolean = false,
    ): String {
        val nearLimit = if (fullScene) Int.MAX_VALUE else 60
        val anomalyLimit = if (fullScene) Int.MAX_VALUE else 60
        val emitterLimit = if (fullScene) Int.MAX_VALUE else 40
        val suspectLimit = if (fullScene) Int.MAX_VALUE else 25
        val detailLimit = if (fullScene) Int.MAX_VALUE else maxDetailedObjects.coerceAtLeast(0)
        val faceLimit = if (fullScene) Int.MAX_VALUE else 16

        val raw = buildString {
            appendLine(
                if (fullScene) {
                    "# Linkpoint Full 3D Scene Diagnostic Report"
                } else {
                    "# Linkpoint 3D In-Sight Self-Diagnostic Report"
                },
            )
            appendLine()
            appendLine("- **Timestamp (UTC):** `${Instant.ofEpochMilli(snapshot.timestampMs)}`")
            appendLine("- **Capture Scope:** ${if (fullScene) "Full 3D Region Scene (${snapshot.objects.size} of ${snapshot.regionObjectCount} scene objects)" else "In-Sight & Proximate Scene"}")
            appendLine("- **Region:** `${snapshot.regionName}` · **Water Height:** `${f2(snapshot.waterHeight)} m`")
            appendLine("- **Camera Mode:** `${snapshot.cameraMode}` · **FOV:** `${f2(snapshot.fovDegrees)}°` · **Draw Distance:** `${f2(snapshot.drawDistanceMeters)} m`")
            appendLine("- **Camera Eye:** `(${f2(snapshot.cameraEye.x)}, ${f2(snapshot.cameraEye.y)}, ${f2(snapshot.cameraEye.z)})` → **LookAt:** `(${f2(snapshot.cameraLookAt.x)}, ${f2(snapshot.cameraLookAt.y)}, ${f2(snapshot.cameraLookAt.z)})`")
            appendLine("- **Counts:** Drawn=${snapshot.drawnCount}, Captured Objects=${snapshot.inSightTotalCount}, Total Region Objects=${snapshot.regionObjectCount} · Avatars=${snapshot.avatarsCount}, Attachments=${snapshot.attachmentsCount}, Particles=${snapshot.particlesCount}, Lights=${snapshot.lightsCount}")
            appendLine("- **Environment Layers:** Sky=${snapshot.skyEnabled}, Clouds=${snapshot.cloudsActive}, Stars=${snapshot.starsActive}, Terrain=${snapshot.terrainActive}, Water=${snapshot.waterActive}")

            val f = snapshot.filter
            appendLine(
                "- **Active Layer Filters:** SelfAv=${f.showSelfAvatar}, HideSelfMouselook=${f.hideSelfInMouselook}, " +
                    "MouselookSelfVis=${f.mouselookSelfVisibility.name}, SelfAtt=${f.showSelfAttachments}, " +
                    "OtherAv=${f.showOtherAvatars}, OtherAtt=${f.showOtherAttachments}, Meshes=${f.showMeshes}, Sculpts=${f.showSculpts}, " +
                    "Prims=${f.showPrims}, ReflectionProbes=${f.showReflectionProbes}, Particles=${f.showParticles}, Terrain=${f.showTerrain}, Water=${f.showWater}, Sky=${f.showSky}, " +
                    "CloudsStars=${f.showCloudsAndStars}, Aurora=${f.showSkyAurora}, GodRays=${f.showGodRays}, " +
                    "FilamentBloom=${f.showFilamentBloom}, FilamentViewFog=${f.showFilamentViewFog}, DynRes=${f.enableDynamicResolution}, " +
                    "HiddenIDs=${f.hiddenLocalIds.size}, Isolated=${f.isolatedLocalId ?: "none"}",
            )
            snapshot.pipelineTelemetry?.let { pt ->
                appendLine()
                appendPipelineTelemetryMarkdown(this, pt)
            }
            if (snapshot.frameTelemetry != null || snapshot.uiFrameTelemetry != null) {
                appendLine()
                appendFrameAndUiTelemetryMarkdown(this, snapshot.frameTelemetry, snapshot.uiFrameTelemetry)
            }
            snapshot.networkDiagnosticsTelemetry?.let { nt ->
                appendLine()
                appendNetworkDiagnosticsTelemetryMarkdown(this, nt)
            }
            snapshot.textureDecodeTelemetry?.let { td ->
                appendLine()
                appendTextureDecodeTelemetryMarkdown(this, td)
            }
            if (snapshot.assetTelemetry != null ||
                snapshot.streamerStats != null ||
                snapshot.gpuTextureEvictions > 0L ||
                snapshot.gpuTextureEvictedBytes > 0L
            ) {
                appendLine()
                appendAssetAndStreamerTelemetryMarkdown(
                    out = this,
                    assetTelemetry = snapshot.assetTelemetry,
                    streamerStats = snapshot.streamerStats,
                    gpuTextureEvictions = snapshot.gpuTextureEvictions,
                    gpuTextureEvictedBytes = snapshot.gpuTextureEvictedBytes,
                )
            }
            if (snapshot.networkTelemetry != null || snapshot.simTelemetry != null) {
                appendLine()
                appendNetworkAndSimTelemetryMarkdown(this, snapshot.networkTelemetry, snapshot.simTelemetry)
            }
            snapshot.thermalGovernor?.let { tg ->
                appendLine()
                appendThermalGovernorTelemetryMarkdown(this, tg)
            }
            snapshot.avatarComplexity?.let { arc ->
                appendLine()
                appendAvatarComplexityTelemetryMarkdown(this, arc)
            }
            appendLine()

            if (snapshot.materialStatuses.isNotEmpty()) {
                appendLine("## Compiled Filament Shaders (.filamat)")
                for (m in snapshot.materialStatuses) {
                    val err = m.error?.let { " — ERROR: $it" } ?: ""
                    appendLine("- `${m.name}`: ${m.source} (${m.sizeBytes} bytes, ${m.compileMs} ms)$err")
                }
                appendLine()
            }

            // Label summary across all captured objects
            val labelCounts = LinkedHashMap<SceneDiagnosticLabel, Int>()
            for (obj in snapshot.objects) {
                for (lbl in obj.labels) {
                    labelCounts[lbl] = (labelCounts[lbl] ?: 0) + 1
                }
            }
            if (labelCounts.isNotEmpty()) {
                appendLine("## Auto-Labeled Diagnostic Breakdown (All ${snapshot.objects.size} Captured Objects)")
                for ((lbl, count) in labelCounts.entries.sortedByDescending { it.value }) {
                    val prefix = if (lbl.isSuspect) "[SUSPECT]" else "[INFO]"
                    appendLine("- $prefix `${lbl.tag}` (${lbl.title}): **$count**")
                }
                appendLine()
            }

            val selfParts = snapshot.objects
                .filter { it.category == SceneObjectCategory.SELF_AVATAR || it.category == SceneObjectCategory.SELF_ATTACHMENT }
                .sortedWith(compareBy<SceneObjectDiagnostics> { it.category != SceneObjectCategory.SELF_AVATAR }.thenBy { it.distanceMeters })
            appendLine("## Self Avatar & Worn Attachments (${selfParts.size})")
            if (selfParts.isEmpty()) {
                appendLine("_No self avatar or worn attachments captured._")
            } else {
                for ((idx, obj) in selfParts.withIndex()) {
                    val shaders = obj.faces.map { it.shaderPath }.distinct().joinToString(", ").ifEmpty { "none" }
                    val tagStr = obj.labels.joinToString(", ") { it.tag }
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, point=`${obj.attachmentPointName ?: "Body"}`, " +
                            "state=`${obj.renderState}`, skin=`${obj.skinningMode}`) · dist=`${f2(obj.distanceMeters)}m`, " +
                            "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})`, shaders=`[$shaders]` · Labels: `[$tagStr]`",
                    )
                }
            }
            appendLine()

            val allSuspects = snapshot.objects.filter { obj -> obj.labels.any { it.isSuspect } }
            val topSuspects = allSuspects.take(suspectLimit)
            appendLine("## Top Viewport-Blocker & Anomaly Suspects (${topSuspects.size})")
            if (topSuspects.isEmpty()) {
                appendLine("_No suspect blockers detected in sight._")
            } else {
                for ((idx, obj) in topSuspects.withIndex()) {
                    val tagStr = obj.labels.joinToString(", ") { it.tag }
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, `${obj.category.label}`, `${obj.renderState}`) · " +
                            "fill=`${f2(obj.screenFillPercent)}%`, dist=`${f2(obj.distanceMeters)}m`, scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})`, " +
                            "score=`${obj.suspectScore}` · Labels: `[$tagStr]`",
                    )
                }
                if (allSuspects.size > topSuspects.size) {
                    appendLine("_… ${allSuspects.size - topSuspects.size} more suspects omitted_")
                }
            }
            appendLine()

            val nearCamera = snapshot.objects
                .filter { it.distanceMeters <= 25f }
                .sortedBy { it.distanceMeters }
            appendLine("## Near-Camera Objects (<= 25m) (${nearCamera.size})")
            if (nearCamera.isEmpty()) {
                appendLine("_No objects captured within 25m of camera._")
            } else {
                val visibleNear = nearCamera.take(nearLimit)
                for ((idx, obj) in visibleNear.withIndex()) {
                    val tagStr = obj.labels.joinToString(", ") { it.tag }
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, `${obj.category.label}`, `${obj.renderState}`) · " +
                            "dist=`${f2(obj.distanceMeters)}m`, fill=`${f2(obj.screenFillPercent)}%`, " +
                            "pos=`(${f2(obj.worldPos.x)}, ${f2(obj.worldPos.y)}, ${f2(obj.worldPos.z)})`, " +
                            "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})`, " +
                            "rot=`(${f3(obj.worldRot.x)}, ${f3(obj.worldRot.y)}, ${f3(obj.worldRot.z)}, ${f3(obj.worldRot.w)})` · Labels: `[$tagStr]`",
                    )
                }
                if (nearCamera.size > visibleNear.size) {
                    appendLine("_… ${nearCamera.size - visibleNear.size} more near-camera objects omitted_")
                }
            }
            appendLine()

            val anomalyLabels = setOf(
                SceneDiagnosticLabel.NEGATIVE_SCALE,
                SceneDiagnosticLabel.MESH_ANOMALY,
                SceneDiagnosticLabel.UNLIT_WHITE_UNTEXTURED,
                SceneDiagnosticLabel.ZERO_ALPHA_NOT_HIDDEN,
                SceneDiagnosticLabel.FAILED_ASSET,
            )
            val anomalies = snapshot.objects.filter { obj -> obj.labels.any { it in anomalyLabels } }
            appendLine("## Geometry, Winding, Scale & Shader Anomalies (${anomalies.size})")
            if (anomalies.isEmpty()) {
                appendLine("_No geometry, scale, shader, or failed-asset anomalies detected._")
            } else {
                val visibleAnomalies = anomalies.take(anomalyLimit)
                for ((idx, obj) in visibleAnomalies.withIndex()) {
                    val matchingTags = obj.labels.filter { it in anomalyLabels }.joinToString(", ") { it.tag }
                    val meshNote = obj.meshAnomalySummary?.let { " · Mesh: `$it`" } ?: ""
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, `${obj.category.label}`, `${obj.renderState}`) · " +
                            "dist=`${f2(obj.distanceMeters)}m`, fill=`${f2(obj.screenFillPercent)}%`, " +
                            "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})` · Flags: `[$matchingTags]`$meshNote",
                    )
                }
                if (anomalies.size > visibleAnomalies.size) {
                    appendLine("_… ${anomalies.size - visibleAnomalies.size} more anomalous objects omitted_")
                }
            }
            appendLine()

            val emitterObjects = snapshot.objects
                .filter { it.category == SceneObjectCategory.PARTICLE_EMITTER || SceneDiagnosticLabel.PARTICLE_EMITTER in it.labels }
                .sortedBy { it.distanceMeters }
            appendLine("## Particle Emitters (${emitterObjects.size})")
            if (emitterObjects.isEmpty()) {
                appendLine("_No active particle emitters captured._")
            } else {
                val visibleEmitters = emitterObjects.take(emitterLimit)
                for ((idx, obj) in visibleEmitters.withIndex()) {
                    val tagStr = obj.labels.joinToString(", ") { it.tag }
                    appendLine(
                        "${idx + 1}. **${obj.displayName}** (`localId=${obj.localId}`, `${obj.category.label}`, `${obj.renderState}`) · " +
                            "dist=`${f2(obj.distanceMeters)}m`, owner=`${obj.ownerName ?: obj.ownerAvatarId?.toString() ?: "—"}`, " +
                            "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})` · Labels: `[$tagStr]`",
                    )
                }
                if (emitterObjects.size > visibleEmitters.size) {
                    appendLine("_… ${emitterObjects.size - visibleEmitters.size} more particle emitters omitted_")
                }
            }
            appendLine()

            val detailList = snapshot.objects.take(detailLimit)
            val inventoryHeading = if (fullScene) {
                "## Full 3D Scene Inventory (All Objects: ${snapshot.objects.size})"
            } else {
                "## Detailed In-Sight Scene Inventory (Top ${detailList.size} of ${snapshot.objects.size})"
            }
            appendLine(inventoryHeading)
            appendLine()
            for (obj in detailList) {
                appendLine("### ${obj.displayName}")
                appendLine("- **IDs:** localId=`${obj.localId}` · fullId=`${obj.fullId ?: "—"}` · State=`${obj.renderState}` · Category=`${obj.category.label}`")
                appendLine("- **Labels:** `${obj.labels.joinToString(", ") { it.tag }}` (suspectScore=${obj.suspectScore})")
                if (obj.attachmentPointName != null || obj.ownerAvatarId != null) {
                    appendLine("- **Attachment:** Point=`${obj.attachmentPointName ?: "—"}` · Owner=`${obj.ownerName ?: "—"}` (`localId=${obj.ownerAvatarId ?: "—"}`)")
                }
                appendLine(
                    "- **Transform & Coverage:** pos=`(${f2(obj.worldPos.x)}, ${f2(obj.worldPos.y)}, ${f2(obj.worldPos.z)})` · " +
                        "rot=`(${f3(obj.worldRot.x)}, ${f3(obj.worldRot.y)}, ${f3(obj.worldRot.z)}, ${f3(obj.worldRot.w)})` · " +
                        "scale=`(${f2(obj.scale.x)}, ${f2(obj.scale.y)}, ${f2(obj.scale.z)})` · radius=`${f2(obj.boundingRadius)}m` · " +
                        "dist=`${f2(obj.distanceMeters)}m` · screenFill=`${f2(obj.screenFillPercent)}%` · inFrustum=${obj.inFrustum} · cameraInside=${obj.cameraInsideBounds}",
                )
                appendLine(
                    "- **Geometry:** kind=`${obj.geometryKind}` · assetId=`${obj.assetId ?: "—"}` · lod=`${obj.lod ?: "—"}` · " +
                        "skinning=`${obj.skinningMode}`" +
                        (obj.meshAnomalySummary?.let { " · **MeshAnomalies:** `$it`" } ?: ""),
                )
                if (!obj.hoverText.isNullOrBlank()) {
                    appendLine("- **HoverText:** `${obj.hoverText.replace('\n', ' ').take(120)}`")
                }
                if (obj.faces.isNotEmpty()) {
                    appendLine("- **Faces (${obj.faces.size}):**")
                    val visibleFaces = obj.faces.take(faceLimit)
                    for (face in visibleFaces) {
                        appendLine(
                            "  - Face ${face.faceIndex}: shader=`${face.shaderPath}` hidden=${face.hidden} " +
                                "rgba=`(${f2(face.colorR)},${f2(face.colorG)},${f2(face.colorB)},a=${f3(face.alpha)})` " +
                                "fb=${face.fullbright} glow=${f2(face.glow)} tex=`${face.textureId ?: "none"}` " +
                                "(${face.textureState}) pbrAlpha=${face.pbrAlphaMode ?: "none"} bom=${face.isBom}",
                        )
                    }
                    if (obj.faces.size > visibleFaces.size) {
                        appendLine("  - _… ${obj.faces.size - visibleFaces.size} more faces omitted_")
                    }
                }
                appendLine()
            }
        }
        return BugReportSanitizer.sanitize(raw)
    }
}
