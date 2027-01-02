package app.linkpoint.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

@DisableCachingByDefault(
    because = "Writes generated Kotlin design token sources directly into checked-in source paths.",
)
abstract class GenerateDesignTokensTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val snapshotFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val iconRegistryFile: RegularFileProperty

    @get:OutputFile
    abstract val layoutPacksOutputFile: RegularFileProperty

    @get:OutputDirectory
    abstract val layoutPackShardsOutputDir: DirectoryProperty

    @get:OutputFile
    abstract val motionTokensOutputFile: RegularFileProperty

    @get:OutputFile
    abstract val palettesOutputFile: RegularFileProperty

    @get:OutputDirectory
    abstract val paletteShardsOutputDir: DirectoryProperty

    @get:OutputFile
    abstract val iconsOutputFile: RegularFileProperty

    @get:OutputFile
    abstract val wearTokensOutputFile: RegularFileProperty

    @get:OutputDirectory
    abstract val wearPaletteShardsOutputDir: DirectoryProperty

    @get:OutputFile
    abstract val densityAndBevelOutputFile: RegularFileProperty

    private fun writeShards(
        shardsDir: File,
        prefix: String,
        rendered: Map<String, String>,
        label: String,
    ) {
        val _ = shardsDir.mkdirs()
        val expectedShardNames =
            rendered.keys
                .filter { it.startsWith(prefix) }
                .map { it.removePrefix(prefix) }
                .toSet()
        for (existing in shardsDir.listFiles().orEmpty()) {
            if (existing.isFile && existing.name.endsWith(".kt") && existing.name !in expectedShardNames) {
                check(existing.delete()) { "Failed to delete stale $label shard file: ${existing.path}" }
            }
        }
        for ((relPath, content) in rendered) {
            if (!relPath.startsWith(prefix)) continue
            val shardName = relPath.removePrefix(prefix)
            File(shardsDir, shardName).writeText(content, Charsets.UTF_8)
        }
    }

    @TaskAction
    fun generate() {
        val rendered =
            DesignTokenCodegen.render(snapshotFile.get().asFile) { warning ->
                logger.warn(warning)
            }
        val layoutOut = layoutPacksOutputFile.get().asFile
        val _ = layoutOut.parentFile?.mkdirs()
        layoutOut.writeText(rendered.getValue("GeneratedCanonicalLayoutPacks.kt"), Charsets.UTF_8)
        writeShards(
            shardsDir = layoutPackShardsOutputDir.get().asFile,
            prefix = DesignTokenCodegen.LAYOUT_PACK_SHARD_DIR_PREFIX,
            rendered = rendered,
            label = "layout pack",
        )

        val motionOut = motionTokensOutputFile.get().asFile
        val _ = motionOut.parentFile?.mkdirs()
        motionOut.writeText(rendered.getValue("GeneratedCanonicalMotionTokens.kt"), Charsets.UTF_8)

        val palettesOut = palettesOutputFile.get().asFile
        val _ = palettesOut.parentFile?.mkdirs()
        palettesOut.writeText(rendered.getValue("GeneratedCanonicalPalettes.kt"), Charsets.UTF_8)
        writeShards(
            shardsDir = paletteShardsOutputDir.get().asFile,
            prefix = DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX,
            rendered = rendered,
            label = "palette",
        )

        val iconsOut = iconsOutputFile.get().asFile
        val _ = iconsOut.parentFile?.mkdirs()
        iconsOut.writeText(IconRegistryCodegen.render(iconRegistryFile.get().asFile), Charsets.UTF_8)

        val wearTokensOut = wearTokensOutputFile.get().asFile
        val _ = wearTokensOut.parentFile?.mkdirs()
        wearTokensOut.writeText(rendered.getValue("GeneratedWearDesignTokens.kt"), Charsets.UTF_8)
        writeShards(
            shardsDir = wearPaletteShardsOutputDir.get().asFile,
            prefix = DesignTokenCodegen.WEAR_PALETTE_SHARD_DIR_PREFIX,
            rendered = rendered,
            label = "Wear palette",
        )

        val densityAndBevelContent = rendered["GeneratedCanonicalDensityAndBevelTokens.kt"]
        if (densityAndBevelContent != null) {
            val densityOut = densityAndBevelOutputFile.get().asFile
            val _ = densityOut.parentFile?.mkdirs()
            densityOut.writeText(densityAndBevelContent, Charsets.UTF_8)
        }
    }
}
