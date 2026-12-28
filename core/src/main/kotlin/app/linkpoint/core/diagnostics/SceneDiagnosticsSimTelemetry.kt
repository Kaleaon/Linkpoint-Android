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

internal fun StringBuilder.appendSimTelemetryMarkdown(sim: SimTelemetry) {
    val simFps = sim.simFps?.let(SceneDiagnosticsFormatter::f2) ?: "—"
    val td = sim.timeDilation?.let(SceneDiagnosticsFormatter::f2) ?: "—"
    val physFps = sim.physicsFps?.let(SceneDiagnosticsFormatter::f2) ?: "—"
    appendLine(
        "- **Simulator:** simFps=`$simFps`, timeDilation=`$td`, physicsFps=`$physFps`, " +
            "agents=`${sim.activeAgents?.toString() ?: "—"}`, scripts=`${sim.activeScripts?.toString() ?: "—"}`",
    )
    val simFrameMs = sim.frameTimeMs?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" } ?: "—"
    val simNetMs = sim.netTimeMs?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" } ?: "—"
    val simPhysicsMs = sim.physicsTimeMs?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" } ?: "—"
    val simScriptsMs = sim.scriptsTimeMs?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" } ?: "—"
    val simAgentMs = sim.agentTimeMs?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" } ?: "—"
    val simImageMs = sim.imageTimeMs?.let { "${SceneDiagnosticsFormatter.f2(it)} ms" } ?: "—"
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
