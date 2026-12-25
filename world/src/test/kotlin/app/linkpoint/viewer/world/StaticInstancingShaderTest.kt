package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StaticInstancingShaderTest {
    @Test
    fun `instanced prim shaders declare instanced mode and uInstanceColors within the 9-sampler budget`() {
        val materialsDir = listOf(File("materials"), File("../materials")).firstOrNull { it.isDirectory }
            ?: error("Could not locate materials/ directory from ${File(".").absolutePath}")

        val instancedPrimMats = listOf(
            "prim_lit.mat",
            "prim.mat",
            "prim_lit_mask.mat",
            "prim_mask.mat",
            "prim_lit_blend.mat",
            "prim_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_blend_2pass.mat",
            "prim_lit_low.mat",
            "prim_lit_mask_low.mat",
        )

        for (fileName in instancedPrimMats) {
            val matFile = File(materialsDir, fileName)
            assertTrue("Expected material file $fileName to exist", matFile.exists())
            val expanded = MatFileParser.expandIncludes(matFile.readText()) { includeRel ->
                val direct = File(materialsDir, includeRel)
                val inIncludeDir = File(materialsDir, "include/$includeRel")
                when {
                    direct.exists() -> direct.readText()
                    inIncludeDir.exists() -> inIncludeDir.readText()
                    else -> null
                }
            }
            val parsed = MatFileParser.parse(expanded)
            assertTrue("$fileName must declare instanced : true", parsed.instanced)
            val useColorsParam = parsed.parameters.firstOrNull { it.name == "uUseInstanceColors" }
            assertNotNull("$fileName must declare uUseInstanceColors", useColorsParam)
            val colorsParam = parsed.parameters.firstOrNull { it.name == "uInstanceColors" }
            assertNotNull("$fileName must declare uInstanceColors", colorsParam)
            assertEquals("$fileName uInstanceColors must be float4", "float4", colorsParam!!.type)
            assertEquals(
                "$fileName uInstanceColors must match MAX_INSTANCES_PER_BATCH (64)",
                StaticInstancingPolicy.MAX_INSTANCES_PER_BATCH,
                colorsParam.arraySize,
            )
            assertTrue("$fileName must index uInstanceColors by getInstanceIndex()", expanded.contains("getInstanceIndex()"))
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue(
                "$fileName must stay within FL1 9-sampler budget (found $samplerCount)",
                samplerCount <= 9,
            )
        }
    }
}
