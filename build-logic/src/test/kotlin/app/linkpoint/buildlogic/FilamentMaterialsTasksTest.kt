package app.linkpoint.buildlogic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FilamentMaterialsTasksTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createMaterialsDir(): File {
        val materialsDir = tempFolder.newFolder("materials")
        check(File(materialsDir, "include").mkdirs())
        return materialsDir
    }

    private fun writeFile(
        root: File,
        relativePath: String,
        content: String,
    ): File {
        val target = File(root, relativePath)
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
        return target
    }

    @Test
    fun `direct include marks dependent mat file dirty with quoted and unquoted directives`() {
        val materialsDir = createMaterialsDir()
        val unquotedMat = writeFile(materialsDir, "unquoted.mat", "  //!include direct.glsl  \n")
        val quotedMat = writeFile(materialsDir, "quoted.mat", "//!include \"\"direct.glsl\"\"\n")
        writeFile(materialsDir, "unrelated.mat", "//!include other.glsl\n")
        writeFile(materialsDir, "include/direct.glsl", "// direct header\n")
        writeFile(materialsDir, "include/other.glsl", "// other header\n")

        val resolution =
            FilamentMaterialIncludeResolver.resolveDirtyMaterials(
                materialsRoot = materialsDir,
                changedIncludes = setOf("direct.glsl"),
            )

        assertEquals(
            IncrementalMaterialResolution.DirtyMaterials(
                listOf(quotedMat, unquotedMat).sortedBy { it.absolutePath },
            ),
            resolution,
        )
    }

    @Test
    fun `three-level nested include marks transitively dependent mat files dirty`() {
        val materialsDir = createMaterialsDir()
        val deepMat = writeFile(materialsDir, "deep.mat", "//!include level1.glsl\n")
        val midMat = writeFile(materialsDir, "mid.mat", "//!include level2.glsl\n")
        writeFile(materialsDir, "unrelated.mat", "//!include standalone.glsl\n")
        writeFile(materialsDir, "include/level1.glsl", "//!include \"level2.glsl\"\n")
        writeFile(materialsDir, "include/level2.glsl", "  //!include level3.glsl\n")
        writeFile(materialsDir, "include/level3.glsl", "// leaf header\n")
        writeFile(materialsDir, "include/standalone.glsl", "// standalone header\n")

        val resolution =
            FilamentMaterialIncludeResolver.resolveDirtyMaterials(
                materialsRoot = materialsDir,
                changedIncludes = setOf("level3.glsl"),
            )

        assertEquals(
            IncrementalMaterialResolution.DirtyMaterials(
                listOf(deepMat, midMat).sortedBy { it.absolutePath },
            ),
            resolution,
        )
    }

    @Test
    fun `include cycles terminate safely and still detect dirty headers`() {
        val materialsDir = createMaterialsDir()
        val cycleMat = writeFile(materialsDir, "cycle.mat", "//!include a.glsl\n")
        writeFile(materialsDir, "self.mat", "//!include self.glsl\n")
        writeFile(materialsDir, "include/a.glsl", "//!include b.glsl\n")
        writeFile(materialsDir, "include/b.glsl", "//!include a.glsl\n")
        writeFile(materialsDir, "include/self.glsl", "//!include self.glsl\n")
        writeFile(materialsDir, "include/other.glsl", "// unused\n")

        val dirtyResolution =
            FilamentMaterialIncludeResolver.resolveDirtyMaterials(
                materialsRoot = materialsDir,
                changedIncludes = setOf("b.glsl"),
            )
        assertEquals(
            IncrementalMaterialResolution.DirtyMaterials(listOf(cycleMat)),
            dirtyResolution,
        )

        val cleanResolution =
            FilamentMaterialIncludeResolver.resolveDirtyMaterials(
                materialsRoot = materialsDir,
                changedIncludes = setOf("other.glsl"),
            )
        assertEquals(
            IncrementalMaterialResolution.DirtyMaterials(emptyList()),
            cleanResolution,
        )
    }

    @Test
    fun `deleted or missing nested header falls back to full rebuild`() {
        val materialsDir = createMaterialsDir()
        writeFile(materialsDir, "prim.mat", "//!include mid.glsl\n")
        writeFile(materialsDir, "include/mid.glsl", "//!include deleted_leaf.glsl\n")

        val resolution =
            FilamentMaterialIncludeResolver.resolveDirtyMaterials(
                materialsRoot = materialsDir,
                changedIncludes = setOf("deleted_leaf.glsl"),
            )

        assertEquals(IncrementalMaterialResolution.FullRebuild, resolution)
    }

    @Test
    fun `empty quoted include target falls back to full rebuild`() {
        val materialsDir = createMaterialsDir()
        writeFile(materialsDir, "broken.mat", "//!include \"\"\n")
        writeFile(materialsDir, "include/other.glsl", "// header\n")

        val resolution =
            FilamentMaterialIncludeResolver.resolveDirtyMaterials(
                materialsRoot = materialsDir,
                changedIncludes = setOf("other.glsl"),
            )

        assertEquals(IncrementalMaterialResolution.FullRebuild, resolution)
    }

    @Test
    fun `repository materials graph marks transitive dependents of pbr_local_probe_post dirty`() {
        var dir: File? = File(System.getProperty("user.dir")).canonicalFile
        var repoMaterialsDir: File? = null
        while (dir != null) {
            val candidate = File(dir, "materials")
            if (File(candidate, "include/pbr_local_probe_post.glsl").isFile) {
                repoMaterialsDir = candidate
                break
            }
            dir = dir.parentFile
        }
        val materialsRoot = requireNotNull(repoMaterialsDir) {
            "Could not locate repository materials/ directory from ${System.getProperty("user.dir")}"
        }

        val resolution =
            FilamentMaterialIncludeResolver.resolveDirtyMaterials(
                materialsRoot = materialsRoot,
                changedIncludes = setOf("pbr_local_probe_post.glsl"),
            )

        assertTrue(
            "Expected DirtyMaterials resolution for repository materials graph, got $resolution",
            resolution is IncrementalMaterialResolution.DirtyMaterials,
        )
        val dirtyNames =
            (resolution as IncrementalMaterialResolution.DirtyMaterials)
                .files
                .map { it.name }
                .toSet()
        assertTrue(
            "Expected prim_lit_refract.mat (3-level nested include) to be marked dirty; got $dirtyNames",
            "prim_lit_refract.mat" in dirtyNames,
        )
        assertTrue(
            "Expected prim_lit_refract_thin.mat (3-level nested include) to be marked dirty; got $dirtyNames",
            "prim_lit_refract_thin.mat" in dirtyNames,
        )
        assertTrue(
            "Expected at least 40 dependent .mat files for pbr_local_probe_post.glsl; got ${dirtyNames.size}",
            dirtyNames.size >= 40,
        )
    }
}
