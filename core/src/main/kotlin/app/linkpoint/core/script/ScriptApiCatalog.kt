package app.linkpoint.core.script

import app.linkpoint.core.model.ScriptLanguage
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/** Typed parameter descriptor for an LSL or SLua built-in function or event. */
data class ScriptApiParam(
    val type: String,
    val name: String,
) {
    fun format(language: ScriptLanguage): String = when (language) {
        ScriptLanguage.LSL -> "$type $name"
        ScriptLanguage.SLUA -> "$name: ${ScriptApiCatalog.toSluaType(type)}"
    }
}

/** Read-only catalog entry for a canonical Second Life LSL or SLua function. */
data class ScriptApiFunction(
    val name: String,
    val returnType: String,
    val params: List<ScriptApiParam>,
    val sluaOnly: Boolean = false,
) {
    val minArgs: Int get() = params.size
    val maxArgs: Int get() = params.size

    fun displayName(language: ScriptLanguage): String = when {
        sluaOnly -> name

        language == ScriptLanguage.SLUA && name.startsWith("ll") && name.length > 2 ->
            "ll.${name.substring(2)}"

        else -> name
    }

    fun formatSignature(language: ScriptLanguage): String {
        val formattedParams = params.joinToString(", ") { it.format(language) }
        return "${displayName(language)}($formattedParams)"
    }
}

/** Read-only catalog entry for a canonical Second Life LSL/SLua constant. */
data class ScriptApiConstant(
    val name: String,
    val type: String,
)

/** Read-only catalog entry for a canonical Second Life LSL event. */
data class ScriptApiEvent(
    val name: String,
    val params: List<ScriptApiParam>,
) {
    fun formatSignature(language: ScriptLanguage): String {
        val formattedParams = params.joinToString(", ") { it.format(language) }
        return "$name($formattedParams)"
    }
}

/**
 * Compact read-only catalog of canonical Second Life LSL and SLua functions, constants, and events
 * loaded lazily from the bundled `script/lsl_slua_catalog.tsv` classpath resource.
 */
object ScriptApiCatalog {
    private const val RESOURCE_PATH = "script/lsl_slua_catalog.tsv"

    private class LoadedCatalog(
        val lslFunctions: List<ScriptApiFunction>,
        val sluaFunctions: List<ScriptApiFunction>,
        val constants: List<ScriptApiConstant>,
        val events: List<ScriptApiEvent>,
        val lslFunctionByName: Map<String, ScriptApiFunction>,
        val sluaFunctionByName: Map<String, ScriptApiFunction>,
        val constantByName: Map<String, ScriptApiConstant>,
        val eventByName: Map<String, ScriptApiEvent>,
    )

    private val loaded: LoadedCatalog by lazy { loadCatalog() }

    val lslFunctions: List<ScriptApiFunction> get() = loaded.lslFunctions
    val sluaFunctions: List<ScriptApiFunction> get() = loaded.sluaFunctions
    val constants: List<ScriptApiConstant> get() = loaded.constants
    val events: List<ScriptApiEvent> get() = loaded.events

    fun functionsFor(language: ScriptLanguage): List<ScriptApiFunction> = when (language) {
        ScriptLanguage.LSL -> loaded.lslFunctions
        ScriptLanguage.SLUA -> loaded.sluaFunctions
    }

    fun findFunction(name: String, language: ScriptLanguage): ScriptApiFunction? = when (language) {
        ScriptLanguage.LSL -> loaded.lslFunctionByName[name]
        ScriptLanguage.SLUA -> loaded.sluaFunctionByName[name]
    }

    fun findConstant(name: String): ScriptApiConstant? = loaded.constantByName[name]

    fun findEvent(name: String): ScriptApiEvent? = loaded.eventByName[name]

    fun toSluaType(lslType: String): String = when (lslType) {
        "integer", "float" -> "number"
        "key" -> "uuid"
        "rotation" -> "quaternion"
        "list" -> "table"
        "void" -> "()"
        else -> lslType
    }

    private fun parseParams(raw: String): List<ScriptApiParam> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return trimmed.split(',').mapNotNull { part ->
            val p = part.trim()
            if (p.isEmpty()) return@mapNotNull null
            val spaceIdx = p.indexOf(' ')
            if (spaceIdx <= 0 || spaceIdx >= p.lastIndex) {
                ScriptApiParam(type = "any", name = p)
            } else {
                ScriptApiParam(
                    type = p.substring(0, spaceIdx).trim(),
                    name = p.substring(spaceIdx + 1).trim(),
                )
            }
        }
    }

    private fun loadCatalog(): LoadedCatalog {
        val lslFns = ArrayList<ScriptApiFunction>(400)
        val sluaFns = ArrayList<ScriptApiFunction>(410)
        val consts = ArrayList<ScriptApiConstant>(320)
        val evts = ArrayList<ScriptApiEvent>(48)

        val lslFnMap = HashMap<String, ScriptApiFunction>(512)
        val sluaFnMap = HashMap<String, ScriptApiFunction>(512)
        val constMap = HashMap<String, ScriptApiConstant>(512)
        val evtMap = HashMap<String, ScriptApiEvent>(64)

        val stream = requireNotNull(
            ScriptApiCatalog::class.java.classLoader?.getResourceAsStream(RESOURCE_PATH)
                ?: Thread.currentThread().contextClassLoader?.getResourceAsStream(RESOURCE_PATH),
        ) {
            "Missing bundled script API catalog resource: $RESOURCE_PATH"
        }

        BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
            reader.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith('#')) return@forEach
                val cols = line.split('\t')
                when (cols.firstOrNull()) {
                    "F" -> if (cols.size >= 3) {
                        val fn = ScriptApiFunction(
                            name = cols[1],
                            returnType = cols[2],
                            params = parseParams(cols.getOrElse(3) { "" }),
                            sluaOnly = false,
                        )
                        lslFns.add(fn)
                        sluaFns.add(fn)
                        lslFnMap[fn.name] = fn
                        sluaFnMap[fn.displayName(ScriptLanguage.SLUA)] = fn
                    }

                    "SF" -> if (cols.size >= 3) {
                        val fn = ScriptApiFunction(
                            name = cols[1],
                            returnType = cols[2],
                            params = parseParams(cols.getOrElse(3) { "" }),
                            sluaOnly = true,
                        )
                        sluaFns.add(fn)
                        sluaFnMap[fn.name] = fn
                    }

                    "C" -> if (cols.size >= 3) {
                        val constant = ScriptApiConstant(name = cols[1], type = cols[2])
                        consts.add(constant)
                        constMap[constant.name] = constant
                    }

                    "E" -> if (cols.size >= 2) {
                        val evt = ScriptApiEvent(
                            name = cols[1],
                            params = parseParams(cols.getOrElse(2) { "" }),
                        )
                        evts.add(evt)
                        evtMap[evt.name] = evt
                    }
                }
            }
        }

        lslFns.sortBy { it.name }
        sluaFns.sortBy { it.displayName(ScriptLanguage.SLUA) }
        consts.sortBy { it.name }
        evts.sortBy { it.name }

        return LoadedCatalog(
            lslFunctions = lslFns,
            sluaFunctions = sluaFns,
            constants = consts,
            events = evts,
            lslFunctionByName = lslFnMap,
            sluaFunctionByName = sluaFnMap,
            constantByName = constMap,
            eventByName = evtMap,
        )
    }
}
