package app.linkpoint.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

@CacheableTask
abstract class StampReleaseManifestTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val updatedManifest: RegularFileProperty

    @get:Input
    abstract val versionCode: Property<Int>

    @get:Input
    abstract val versionName: Property<String>

    @TaskAction
    fun stamp() {
        val code = versionCode.get()
        val name = versionName.get()
        var manifest = mergedManifest.get().asFile.readText(Charsets.UTF_8)
        manifest =
            manifest.replace(
                Regex("android:versionCode=\"[^\"]*\""),
                "android:versionCode=\"$code\"",
            )
        manifest =
            manifest.replace(
                Regex("android:versionName=\"[^\"]*\""),
                Regex.escapeReplacement("android:versionName=\"$name\""),
            )
        val outFile = updatedManifest.get().asFile
        outFile.parentFile?.mkdirs()
        outFile.writeText(manifest, Charsets.UTF_8)
    }

    companion object {
        const val WEAR_VERSION_CODE_OFFSET = 100_000_000
        const val MAX_PLAY_VERSION_CODE = 2_100_000_000

        fun parseExplicitWearVersionCode(raw: String): Int = raw.trim().toIntOrNull()?.takeIf { it in 1..MAX_PLAY_VERSION_CODE }
            ?: error(
                "Invalid LINKPOINT_WEAR_VERSION_CODE/linkpointWearVersionCode '$raw' (expected 1..$MAX_PLAY_VERSION_CODE)",
            )

        fun deriveWearVersionCode(raw: String): Int {
            val baseCode =
                raw.trim().toIntOrNull()?.takeIf { it > 0 }
                    ?: error("Invalid LINKPOINT_VERSION_CODE/linkpointVersionCode '$raw' (expected positive integer)")
            val wearCode = baseCode.toLong() + WEAR_VERSION_CODE_OFFSET.toLong()
            require(wearCode in 1L..MAX_PLAY_VERSION_CODE.toLong()) {
                "Derived Wear OS versionCode $wearCode exceeds Google Play limit $MAX_PLAY_VERSION_CODE"
            }
            return wearCode.toInt()
        }
    }
}

@DisableCachingByDefault(
    because = "Stamps optional BUG_REPORT_KEY secret into the merged manifest; outputs must not enter shared Gradle build caches.",
)
abstract class StampManifestBugReportKeyTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val updatedManifest: RegularFileProperty

    @get:Input
    abstract val bugReportKey: Property<String>

    @TaskAction
    fun stamp() {
        val key = normalizeBugReportKey(bugReportKey.get())
        var manifest = mergedManifest.get().asFile.readText(Charsets.UTF_8)
        manifest =
            manifest.replace(
                Regex(
                    """\s*<meta-data\b[^>]*android:name="app\.linkpoint\.viewer\.BUG_REPORT_KEY"[^>]*/>""",
                ),
                "",
            )
        if (key.isNotEmpty()) {
            val closingTag = "</application>"
            val insertIdx = manifest.lastIndexOf(closingTag)
            check(insertIdx >= 0) {
                "Merged manifest is missing $closingTag closing tag"
            }
            val escapedKey = escapeXmlAttribute(key)
            val metaDataElement =
                "\n        <meta-data\n" +
                    "            android:name=\"app.linkpoint.viewer.BUG_REPORT_KEY\"\n" +
                    "            android:value=\"$escapedKey\" />\n    "
            manifest =
                buildString(manifest.length + metaDataElement.length) {
                    append(manifest, 0, insertIdx)
                    append(metaDataElement)
                    append(manifest, insertIdx, manifest.length)
                }
        }
        val outFile = updatedManifest.get().asFile
        outFile.parentFile?.mkdirs()
        outFile.writeText(manifest, Charsets.UTF_8)
    }

    companion object {
        fun readDotEnvValue(
            dotEnvText: String?,
            key: String,
        ): String? {
            if (dotEnvText.isNullOrEmpty()) return null
            return dotEnvText
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) {
                        null
                    } else {
                        val k = line.substring(0, idx).trim()
                        val v =
                            line
                                .substring(idx + 1)
                                .trim()
                                .removeSurrounding("\"")
                                .removeSurrounding("'")
                        k to v
                    }
                }.firstOrNull { it.first == key }
                ?.second
        }

        fun normalizeBugReportKey(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            return if (trimmed == "BUG_REPORT_KEY_DEFAULT_VALUE") "" else trimmed
        }

        fun escapeXmlAttribute(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    '\r' -> append("&#13;")
                    '\n' -> append("&#10;")
                    '\t' -> append("&#9;")
                    else -> append(ch)
                }
            }
        }
    }
}
