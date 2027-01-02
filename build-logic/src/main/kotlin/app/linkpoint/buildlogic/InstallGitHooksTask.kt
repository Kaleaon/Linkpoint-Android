package app.linkpoint.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import java.io.File
import javax.inject.Inject

@DisableCachingByDefault(
    because = "Mutates local .git/config hooks, merge drivers, and executable file permissions in the working tree.",
)
abstract class InstallGitHooksTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:Internal
    abstract val repoDir: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val hookFiles: ConfigurableFileCollection

    @get:Input
    abstract val expectedHooksPath: Property<String>

    @get:Input
    abstract val expectedMergeDriverName: Property<String>

    @get:Input
    abstract val expectedMergeDriverCommand: Property<String>

    @get:Input
    abstract val expectedVerificationMergeDriverName: Property<String>

    @get:Input
    abstract val expectedVerificationMergeDriverCommand: Property<String>

    @get:Input
    abstract val expectedRatchetAllowlistMergeDriverName: Property<String>

    @get:Input
    abstract val expectedRatchetAllowlistMergeDriverCommand: Property<String>

    @get:Input
    abstract val expectedHelperTimingsMergeDriverName: Property<String>

    @get:Input
    abstract val expectedHelperTimingsMergeDriverCommand: Property<String>

    @get:OutputFile
    abstract val markerFile: RegularFileProperty

    private fun resolveGitConfigFiles(rootDir: File): List<File> {
        val gitEntry = File(rootDir, ".git")
        val gitDir =
            when {
                gitEntry.isDirectory -> gitEntry

                gitEntry.isFile -> {
                    val gitDirLine =
                        gitEntry
                            .readLines(Charsets.UTF_8)
                            .firstOrNull { it.trim().startsWith("gitdir:", ignoreCase = true) }
                            ?.substringAfter(":")
                            ?.trim()
                            ?: return emptyList()
                    val candidate = File(gitDirLine)
                    if (candidate.isAbsolute) candidate else File(rootDir, gitDirLine).canonicalFile
                }

                else -> return emptyList()
            }
        val configs = mutableListOf<File>()
        val localConfig = File(gitDir, "config")
        if (localConfig.isFile) configs += localConfig
        val commonDirFile = File(gitDir, "commondir")
        if (commonDirFile.isFile) {
            val commonDirPath = commonDirFile.readText(Charsets.UTF_8).trim()
            if (commonDirPath.isNotEmpty()) {
                val commonDir =
                    if (File(commonDirPath).isAbsolute) {
                        File(commonDirPath)
                    } else {
                        File(gitDir, commonDirPath).canonicalFile
                    }
                val commonConfig = File(commonDir, "config")
                if (commonConfig.isFile && commonConfig != localConfig) {
                    configs += commonConfig
                }
            }
        }
        return configs
    }

    private fun readGitConfigValues(configFiles: List<File>): Map<Pair<String, String>, String> {
        val values = mutableMapOf<Pair<String, String>, String>()
        val sectionRegex = Regex("""^\[([^\]]+)]$""")
        for (configFile in configFiles) {
            var currentSection = ""
            for (rawLine in configFile.readLines(Charsets.UTF_8)) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
                val sectionMatch = sectionRegex.matchEntire(line)
                if (sectionMatch != null) {
                    currentSection = sectionMatch.groupValues[1].trim()
                    continue
                }
                val eqIndex = line.indexOf('=')
                if (eqIndex > 0 && currentSection.isNotEmpty()) {
                    val key = line.substring(0, eqIndex).trim().lowercase()
                    val value = line.substring(eqIndex + 1).trim().removeSurrounding("\"")
                    values[currentSection to key] = value
                }
            }
        }
        return values
    }

    fun checkGitHooksConfigured(): Boolean {
        val rootDir = repoDir.get().asFile
        val configFiles = resolveGitConfigFiles(rootDir)
        if (configFiles.isEmpty()) return false
        val configValues = readGitConfigValues(configFiles)
        if (configValues["core" to "hookspath"] != expectedHooksPath.get()) return false
        if (configValues["merge \"android-strings\"" to "name"] != expectedMergeDriverName.get()) return false
        if (configValues["merge \"android-strings\"" to "driver"] != expectedMergeDriverCommand.get()) return false
        if (configValues["merge \"gradle-verification-metadata\"" to "name"] != expectedVerificationMergeDriverName.get()) return false
        if (configValues["merge \"gradle-verification-metadata\"" to "driver"] != expectedVerificationMergeDriverCommand.get()) return false
        if (configValues["merge \"ci-ratchet-allowlist\"" to "name"] != expectedRatchetAllowlistMergeDriverName.get()) return false
        if (configValues["merge \"ci-ratchet-allowlist\"" to "driver"] != expectedRatchetAllowlistMergeDriverCommand.get()) return false
        if (configValues["merge \"helper-timings-json\"" to "name"] != expectedHelperTimingsMergeDriverName.get()) return false
        if (configValues["merge \"helper-timings-json\"" to "driver"] != expectedHelperTimingsMergeDriverCommand.get()) return false

        val isWindows = System.getProperty("os.name").lowercase().contains("win")
        if (!isWindows) {
            val gradlewFile = File(rootDir, "gradlew")
            if (gradlewFile.isFile && !gradlewFile.canExecute()) return false
            val gitHooksDir = File(rootDir, ".githooks")
            val hookScripts = gitHooksDir.listFiles()?.filter { it.isFile }.orEmpty()
            if (hookScripts.any { !it.canExecute() }) return false
            val mergeDriverScript = File(rootDir, "tools/ci/merge_strings_xml.py")
            if (mergeDriverScript.isFile && !mergeDriverScript.canExecute()) return false
            val verificationMergeDriverScript = File(rootDir, "tools/ci/merge_verification_metadata_xml.py")
            if (verificationMergeDriverScript.isFile && !verificationMergeDriverScript.canExecute()) return false
            val ratchetAllowlistMergeDriverScript = File(rootDir, "tools/ci/merge_ratchet_allowlist.py")
            if (ratchetAllowlistMergeDriverScript.isFile && !ratchetAllowlistMergeDriverScript.canExecute()) return false
            val helperTimingsMergeDriverScript = File(rootDir, "tools/ci/merge_helper_timings_json.py")
            if (helperTimingsMergeDriverScript.isFile && !helperTimingsMergeDriverScript.canExecute()) return false
        }
        return true
    }

    @TaskAction
    fun configureGitHooksAndDrivers() {
        val rootDir = repoDir.get().asFile
        val gradlewFile = File(rootDir, "gradlew")
        val gitHooksDir = File(rootDir, ".githooks")
        val mergeDriverScript = File(rootDir, "tools/ci/merge_strings_xml.py")
        val verificationMergeDriverScript = File(rootDir, "tools/ci/merge_verification_metadata_xml.py")
        val ratchetAllowlistMergeDriverScript = File(rootDir, "tools/ci/merge_ratchet_allowlist.py")
        val helperTimingsMergeDriverScript = File(rootDir, "tools/ci/merge_helper_timings_json.py")

        if (gradlewFile.exists()) gradlewFile.setExecutable(true)
        gitHooksDir.listFiles()?.filter { it.isFile }?.forEach { it.setExecutable(true) }
        if (mergeDriverScript.exists()) mergeDriverScript.setExecutable(true)
        if (verificationMergeDriverScript.exists()) verificationMergeDriverScript.setExecutable(true)
        if (ratchetAllowlistMergeDriverScript.exists()) ratchetAllowlistMergeDriverScript.setExecutable(true)
        if (helperTimingsMergeDriverScript.exists()) helperTimingsMergeDriverScript.setExecutable(true)

        val hooksPath = expectedHooksPath.get()
        val mergeDriverName = expectedMergeDriverName.get()
        val mergeDriverCommand = expectedMergeDriverCommand.get()
        val verificationMergeDriverName = expectedVerificationMergeDriverName.get()
        val verificationMergeDriverCommand = expectedVerificationMergeDriverCommand.get()
        val ratchetAllowlistMergeDriverName = expectedRatchetAllowlistMergeDriverName.get()
        val ratchetAllowlistMergeDriverCommand = expectedRatchetAllowlistMergeDriverCommand.get()
        val helperTimingsMergeDriverName = expectedHelperTimingsMergeDriverName.get()
        val helperTimingsMergeDriverCommand = expectedHelperTimingsMergeDriverCommand.get()

        listOf(
            listOf("git", "config", "core.hooksPath", hooksPath),
            listOf(
                "git",
                "config",
                "merge.android-strings.name",
                mergeDriverName,
            ),
            listOf(
                "git",
                "config",
                "merge.android-strings.driver",
                mergeDriverCommand,
            ),
            listOf(
                "git",
                "config",
                "merge.gradle-verification-metadata.name",
                verificationMergeDriverName,
            ),
            listOf(
                "git",
                "config",
                "merge.gradle-verification-metadata.driver",
                verificationMergeDriverCommand,
            ),
            listOf(
                "git",
                "config",
                "merge.ci-ratchet-allowlist.name",
                ratchetAllowlistMergeDriverName,
            ),
            listOf(
                "git",
                "config",
                "merge.ci-ratchet-allowlist.driver",
                ratchetAllowlistMergeDriverCommand,
            ),
            listOf(
                "git",
                "config",
                "merge.helper-timings-json.name",
                helperTimingsMergeDriverName,
            ),
            listOf(
                "git",
                "config",
                "merge.helper-timings-json.driver",
                helperTimingsMergeDriverCommand,
            ),
        ).forEach { cmd ->
            execOperations.exec { spec ->
                spec.workingDir = rootDir
                spec.commandLine(cmd)
            }
        }

        val marker = markerFile.get().asFile
        marker.parentFile?.mkdirs()
        marker.writeText(
            "core.hooksPath=$hooksPath\n" +
                "merge.android-strings.name=$mergeDriverName\n" +
                "merge.android-strings.driver=$mergeDriverCommand\n" +
                "merge.gradle-verification-metadata.name=$verificationMergeDriverName\n" +
                "merge.gradle-verification-metadata.driver=$verificationMergeDriverCommand\n" +
                "merge.ci-ratchet-allowlist.name=$ratchetAllowlistMergeDriverName\n" +
                "merge.ci-ratchet-allowlist.driver=$ratchetAllowlistMergeDriverCommand\n" +
                "merge.helper-timings-json.name=$helperTimingsMergeDriverName\n" +
                "merge.helper-timings-json.driver=$helperTimingsMergeDriverCommand\n",
            Charsets.UTF_8,
        )
    }
}
