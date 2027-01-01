package app.linkpoint.core.diagnostics

import app.linkpoint.core.model.SimTelemetry
import kotlinx.serialization.Serializable

/**
 * Versioned JSON representation of all 21 [SimTelemetry] simulator metrics.
 */
@Serializable
internal data class JsonSimTelemetry(
    val simFps: Float?,
    val timeDilation: Float?,
    val physicsFps: Float?,
    val pingRttMs: Long?,
    val packetLossRatio: Float,
    val activeAgents: Int?,
    val activeScripts: Int?,
    val updatedAtMs: Long,
    val frameTimeMs: Float?,
    val netTimeMs: Float?,
    val physicsTimeMs: Float?,
    val scriptsTimeMs: Float?,
    val agentTimeMs: Float?,
    val imageTimeMs: Float?,
    val simObjects: Int? = null,
    val activeObjects: Int? = null,
    val spareTimeMs: Float? = null,
    val sleepTimeMs: Float? = null,
    val scriptIps: Float? = null,
    val inPps: Float? = null,
    val outPps: Float? = null,
)

internal fun SimTelemetry.toJsonSimTelemetry(): JsonSimTelemetry = JsonSimTelemetry(
    simFps = simFps?.let(SceneDiagnosticsFormatter::cleanFloat),
    timeDilation = timeDilation?.let(SceneDiagnosticsFormatter::cleanFloat),
    physicsFps = physicsFps?.let(SceneDiagnosticsFormatter::cleanFloat),
    pingRttMs = pingRttMs,
    packetLossRatio = SceneDiagnosticsFormatter.cleanFloat(packetLossRatio),
    activeAgents = activeAgents,
    activeScripts = activeScripts,
    updatedAtMs = updatedAtMs,
    frameTimeMs = frameTimeMs?.let(SceneDiagnosticsFormatter::cleanFloat),
    netTimeMs = netTimeMs?.let(SceneDiagnosticsFormatter::cleanFloat),
    physicsTimeMs = physicsTimeMs?.let(SceneDiagnosticsFormatter::cleanFloat),
    scriptsTimeMs = scriptsTimeMs?.let(SceneDiagnosticsFormatter::cleanFloat),
    agentTimeMs = agentTimeMs?.let(SceneDiagnosticsFormatter::cleanFloat),
    imageTimeMs = imageTimeMs?.let(SceneDiagnosticsFormatter::cleanFloat),
    simObjects = simObjects,
    activeObjects = activeObjects,
    spareTimeMs = SceneDiagnosticsFormatter.cleanNullableFloat(spareTimeMs),
    sleepTimeMs = SceneDiagnosticsFormatter.cleanNullableFloat(sleepTimeMs),
    scriptIps = SceneDiagnosticsFormatter.cleanNullableFloat(scriptIps),
    inPps = SceneDiagnosticsFormatter.cleanNullableFloat(inPps),
    outPps = SceneDiagnosticsFormatter.cleanNullableFloat(outPps),
)

fun StringBuilder.appendSimTelemetryMarkdown(sim: SimTelemetry) {
    val simFps = SceneDiagnosticsFormatter.cleanNullableFloat(sim.simFps)
        ?.let(SceneDiagnosticsFormatter::f2)
        ?: "—"
    val td = SceneDiagnosticsFormatter.cleanNullableFloat(sim.timeDilation)
        ?.let(SceneDiagnosticsFormatter::f2)
        ?: "—"
    val physFps = SceneDiagnosticsFormatter.cleanNullableFloat(sim.physicsFps)
        ?.let(SceneDiagnosticsFormatter::f2)
        ?: "—"
    val ping = sim.pingRttMs?.let { "$it ms" } ?: "—"
    val packetLoss = SceneDiagnosticsFormatter.cleanNullableFloat(sim.packetLossRatio)
        ?.coerceIn(0f, 1f)
        ?.let { "${SceneDiagnosticsFormatter.f2(it * 100f)}%" }
        ?: "—"
    appendLine(
        "- **Simulator:** simFps=`$simFps`, timeDilation=`$td`, physicsFps=`$physFps`, " +
            "ping=`$ping`, packetLoss=`$packetLoss`, " +
            "agents=`${sim.activeAgents?.toString() ?: "—"}`, scripts=`${sim.activeScripts?.toString() ?: "—"}`",
    )
    val simFrameMs = SceneDiagnosticsFormatter.cleanNullableFloat(sim.frameTimeMs)
        ?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" }
        ?: "—"
    val simNetMs = SceneDiagnosticsFormatter.cleanNullableFloat(sim.netTimeMs)
        ?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" }
        ?: "—"
    val simPhysicsMs = SceneDiagnosticsFormatter.cleanNullableFloat(sim.physicsTimeMs)
        ?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" }
        ?: "—"
    val simScriptsMs = SceneDiagnosticsFormatter.cleanNullableFloat(sim.scriptsTimeMs)
        ?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" }
        ?: "—"
    val simAgentMs = SceneDiagnosticsFormatter.cleanNullableFloat(sim.agentTimeMs)
        ?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" }
        ?: "—"
    val simImageMs = SceneDiagnosticsFormatter.cleanNullableFloat(sim.imageTimeMs)
        ?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" }
        ?: "—"
    val simSpareMs = SceneDiagnosticsFormatter.cleanNullableFloat(sim.spareTimeMs)
        ?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" }
        ?: "—"
    val simSleepMs = SceneDiagnosticsFormatter.cleanNullableFloat(sim.sleepTimeMs)
        ?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" }
        ?: "—"
    appendLine(
        "- **Simulator Times:** frame=`$simFrameMs`, net=`$simNetMs`, physics=`$simPhysicsMs`, " +
            "scripts=`$simScriptsMs`, agent=`$simAgentMs`, image=`$simImageMs`, " +
            "spare=`$simSpareMs`, sleep=`$simSleepMs`",
    )
    val simObjects = sim.simObjects?.toString() ?: "—"
    val activeObjects = sim.activeObjects?.toString() ?: "—"
    val scriptIps = SceneDiagnosticsFormatter.cleanNullableFloat(sim.scriptIps)
        ?.let(SceneDiagnosticsFormatter::f2)
        ?: "—"
    val inPps = SceneDiagnosticsFormatter.cleanNullableFloat(sim.inPps)
        ?.let(SceneDiagnosticsFormatter::f2)
        ?: "—"
    val outPps = SceneDiagnosticsFormatter.cleanNullableFloat(sim.outPps)
        ?.let(SceneDiagnosticsFormatter::f2)
        ?: "—"
    appendLine(
        "- **Simulator Load & Packets:** simObjects=`$simObjects`, activeObjects=`$activeObjects`, " +
            "scriptIps=`$scriptIps`, inPps=`$inPps`, outPps=`$outPps`",
    )
}
