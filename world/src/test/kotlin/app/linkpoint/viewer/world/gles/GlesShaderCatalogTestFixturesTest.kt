package app.linkpoint.viewer.world.gles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlesShaderCatalogTestFixturesTest {
    @Test
    fun `domain fixture groups partition every GlesShaderProgramId without overlap`() {
        val seen = HashSet<GlesShaderProgramId>()
        for (group in GlesShaderCatalogTestFixtures.fixtureGroups) {
            for (id in group.programIds) {
                assertTrue("Duplicate program ownership for $id", seen.add(id))
            }
        }
        assertEquals(GlesShaderProgramId.entries.toSet(), seen)
    }

    @Test
    fun `facade resolves non-empty base uniforms and valid es3 uniforms for every program`() {
        for (id in GlesShaderProgramId.entries) {
            val base = GlesShaderCatalogTestFixtures.requiredUniforms(id)
            assertTrue("Expected non-empty base uniforms for $id", base.isNotEmpty())
            val es3 = GlesShaderCatalogTestFixtures.requiredEs3Uniforms(id)
            assertEquals("Duplicate ES3 uniforms for $id", es3.distinct(), es3)
        }
    }
}
