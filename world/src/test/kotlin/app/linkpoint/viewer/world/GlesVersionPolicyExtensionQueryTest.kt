package app.linkpoint.viewer.world

import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.viewer.world.gles.GlesAnisotropyPolicy
import app.linkpoint.viewer.world.gles.GlesGpuTimerPolicy
import app.linkpoint.viewer.world.gles.GlesTextureCompressionPolicy
import app.linkpoint.viewer.world.gles.GlesVersionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pure-JVM unit tests for [GlesVersionPolicy.resolveMajorVersion] and
 * [GlesVersionPolicy.queryExtensions] covering native ES 3.0, driver-downgraded ES 2.0,
 * native ES 2.0, and empty/missing `GL_VERSION` strings.
 */
class GlesVersionPolicyExtensionQueryTest {
    @Test
    fun nativeEs3PreservesMajorVersionAndUsesIndexedExtensionQuery() {
        val resolvedMajor = GlesVersionPolicy.resolveMajorVersion(
            requestedMajorVersion = 3,
            glVersionString = "OpenGL ES 3.2 V@0530.0 (GIT@abcd)",
        )
        assertEquals(3, resolvedMajor)
        assertEquals(
            3,
            GlesVersionPolicy.resolveMajorVersion(
                requestedMajorVersion = 3,
                glVersionString = "opengl es 3.0 swiftshader",
            ),
        )

        val indexed = listOf(
            "GL_EXT_texture_filter_anisotropic",
            "GL_KHR_texture_compression_astc_ldr",
            "GL_EXT_disjoint_timer_query",
        )
        var indexedCountCalls = 0
        var legacyCalls = 0
        val extensions = GlesVersionPolicy.queryExtensions(
            majorVersion = resolvedMajor,
            queryIndexedCount = {
                indexedCountCalls++
                indexed.size
            },
            queryIndexedExtension = { index -> indexed[index] },
            queryLegacyExtensions = {
                legacyCalls++
                fail("Native ES 3.0 must not call legacy glGetString(GL_EXTENSIONS)")
                null
            },
        )

        assertEquals(1, indexedCountCalls)
        assertEquals(0, legacyCalls)
        assertEquals(
            "GL_EXT_texture_filter_anisotropic GL_KHR_texture_compression_astc_ldr GL_EXT_disjoint_timer_query",
            extensions,
        )
    }

    @Test
    fun indexedEs3QueryReturnsNullWhenZeroOrBlankExtensionsReported() {
        val zeroResult = GlesVersionPolicy.queryExtensions(
            majorVersion = 3,
            queryIndexedCount = { 0 },
            queryIndexedExtension = {
                fail("queryIndexedExtension must not be called when count is 0")
                null
            },
            queryLegacyExtensions = {
                fail("Legacy query must not be called on ES 3.0")
                null
            },
        )
        assertNull(zeroResult)

        val negativeResult = GlesVersionPolicy.queryExtensions(
            majorVersion = 3,
            queryIndexedCount = { -5 },
            queryIndexedExtension = {
                fail("queryIndexedExtension must not be called when count is negative")
                null
            },
            queryLegacyExtensions = {
                fail("Legacy query must not be called on ES 3.0")
                null
            },
        )
        assertNull(negativeResult)

        val blankOnlyResult = GlesVersionPolicy.queryExtensions(
            majorVersion = 3,
            queryIndexedCount = { 2 },
            queryIndexedExtension = { index -> if (index == 0) null else "   " },
            queryLegacyExtensions = {
                fail("Legacy query must not be called on ES 3.0")
                null
            },
        )
        assertNull(blankOnlyResult)
    }

    @Test
    fun downgradedEs2SkipsIndexedQueryAndRestoresAllExtensionGatedCapabilities() {
        val resolvedMajor = GlesVersionPolicy.resolveMajorVersion(
            requestedMajorVersion = 3,
            glVersionString = "OpenGL ES 2.0 build 1.13@5776728",
        )
        assertEquals(2, resolvedMajor)

        val legacyExtString = listOf(
            "GL_OES_element_index_uint",
            "GL_KHR_texture_compression_astc_ldr",
            "GL_EXT_texture_filter_anisotropic",
            "GL_EXT_disjoint_timer_query",
        ).joinToString(" ")

        var legacyCalls = 0
        val extensions = GlesVersionPolicy.queryExtensions(
            majorVersion = resolvedMajor,
            queryIndexedCount = {
                fail("Downgraded ES 2.0 context must not call GL_NUM_EXTENSIONS")
                0
            },
            queryIndexedExtension = {
                fail("Downgraded ES 2.0 context must not call glGetStringi")
                null
            },
            queryLegacyExtensions = {
                legacyCalls++
                legacyExtString
            },
        )

        assertEquals(1, legacyCalls)
        assertEquals(legacyExtString, extensions)

        // Downstream capability checks must all succeed with the recovered ES 2.0 extensions.
        assertTrue(GlesVersionPolicy.supportsUintIndices(resolvedMajor, extensions))
        val compressionProfile = GlesTextureCompressionPolicy.selectCompressionProfile(
            glMajorVersion = resolvedMajor,
            extensions = extensions,
            compressedFormats = IntArray(0),
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, compressionProfile.opaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, compressionProfile.alphaFormat)
        assertTrue(GlesAnisotropyPolicy.supportsAnisotropy(extensions))
        assertTrue(GlesGpuTimerPolicy.supportsDisjointTimerQuery(extensions))
        assertEquals(
            8.0f,
            GlesAnisotropyPolicy.resolveHardwareMaxAnisotropy(extensions) { 8.0f },
            1e-6f,
        )
    }

    @Test
    fun nativeEs2NeverUpgradesAndUsesLegacyExtensionQuery() {
        assertEquals(
            2,
            GlesVersionPolicy.resolveMajorVersion(
                requestedMajorVersion = 2,
                glVersionString = "OpenGL ES 2.0",
            ),
        )
        assertEquals(
            2,
            GlesVersionPolicy.resolveMajorVersion(
                requestedMajorVersion = 2,
                glVersionString = "OpenGL ES 3.0",
            ),
        )

        var legacyCalls = 0
        val extensions = GlesVersionPolicy.queryExtensions(
            majorVersion = 2,
            queryIndexedCount = {
                fail("Native ES 2.0 must not call GL_NUM_EXTENSIONS")
                0
            },
            queryIndexedExtension = {
                fail("Native ES 2.0 must not call glGetStringi")
                null
            },
            queryLegacyExtensions = {
                legacyCalls++
                "GL_OES_element_index_uint"
            },
        )

        assertEquals(1, legacyCalls)
        assertEquals("GL_OES_element_index_uint", extensions)
        assertTrue(GlesVersionPolicy.supportsUintIndices(2, extensions))
        assertFalse(GlesAnisotropyPolicy.supportsAnisotropy(extensions))
    }

    @Test
    fun emptyOrMissingGlVersionDowngradesEs3RequestToEs2LegacyQuery() {
        for (version in listOf(null, "", "—", "   ")) {
            val resolvedMajor = GlesVersionPolicy.resolveMajorVersion(
                requestedMajorVersion = 3,
                glVersionString = version,
            )
            assertEquals("Expected downgrade to ES 2.0 for GL_VERSION='$version'", 2, resolvedMajor)

            var legacyCalls = 0
            val extensions = GlesVersionPolicy.queryExtensions(
                majorVersion = resolvedMajor,
                queryIndexedCount = {
                    fail("Downgraded context for GL_VERSION='$version' must not call GL_NUM_EXTENSIONS")
                    0
                },
                queryIndexedExtension = {
                    fail("Downgraded context for GL_VERSION='$version' must not call glGetStringi")
                    null
                },
                queryLegacyExtensions = {
                    legacyCalls++
                    "GL_EXT_texture_filter_anisotropic"
                },
            )
            assertEquals(1, legacyCalls)
            assertEquals("GL_EXT_texture_filter_anisotropic", extensions)
            assertTrue(GlesAnisotropyPolicy.supportsAnisotropy(extensions))
        }
    }
}
