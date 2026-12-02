package app.linkpoint.core

import app.linkpoint.core.diagnostics.BugBreadcrumb
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BugReportAndMatParserTest {

    @Test
    fun sanitizerRedactsSecretsTokensEmailsAndPublicIps() {
        val raw = "Login failed for alice@example.com at https://user:supersecret@grid.example.com " +
            "with password=myPass123 token=abcdef123456 Bearer eyJhbGciOiJIUzI1NiJ9.payload " +
            "from 203.0.113.42 (local 127.0.0.1)"
        val clean = BugReportSanitizer.sanitize(raw)

        assertFalse(clean.contains("alice@example.com"))
        assertFalse(clean.contains("supersecret"))
        assertFalse(clean.contains("myPass123"))
        assertFalse(clean.contains("abcdef123456"))
        assertFalse(clean.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(clean.contains("203.0.113.42"))
        assertTrue(clean.contains("[REDACTED]"))
        assertTrue(clean.contains("[REDACTED_EMAIL]"))
        assertTrue(clean.contains("[REDACTED_IP]"))
        assertTrue("Loopback IP should remain readable for local diagnostics", clean.contains("127.0.0.1"))
    }

    @Test
    fun bugReportFingerprintJsonAndMarkdownRoundTrip() {
        val trace = """
            java.lang.IllegalStateException: Texture upload failed
                at app.linkpoint.viewer.world.GpuTextures.upload(GpuTextures.kt:120)
                at app.linkpoint.viewer.world.WorldRenderer.syncObjects(WorldRenderer.kt:420)
        """.trimIndent()
        val fp1 = BugReportSanitizer.fingerprint(
            BugReportSeverity.FATAL_CRASH,
            "java.lang.IllegalStateException",
            "Texture upload failed",
            trace,
        )
        val fp2 = BugReportSanitizer.fingerprint(
            BugReportSeverity.FATAL_CRASH,
            "java.lang.IllegalStateException",
            "Different message same stack",
            trace,
        )
        assertEquals(fp1, fp2)

        val report = BugReport(
            fingerprint = fp1,
            occurrenceCount = 3,
            severity = BugReportSeverity.RENDERER_ERROR,
            title = "Shader compile test",
            exceptionClass = "java.lang.IllegalStateException",
            message = "Test error",
            stackTrace = trace,
            threadName = "main",
            appVersion = "2.0.0 (1)",
            deviceModel = "Pixel 9",
            androidVersion = "15 (API 35)",
            abi = "arm64-v8a",
            regionName = "Ahern",
            connectionState = "CONNECTED",
            layoutPack = "lcars",
            palette = "ink",
            materialStatuses = listOf(
                MaterialCompileRecord("beacon", "Mobile Compiled (filamat-android)", 14_336, 42L),
            ),
            breadcrumbs = listOf(
                BugBreadcrumb(1_700_000_000_000L, "region", "Entered Ahern"),
            ),
        )

        val json = BugReportFormatter.toJson(report)
        val parsed = BugReportFormatter.fromJson(json)
        assertNotNull(parsed)
        assertEquals(report.fingerprint, parsed!!.fingerprint)
        assertEquals(3, parsed.occurrenceCount)
        assertEquals(1, parsed.materialStatuses.size)

        val md = BugReportFormatter.toMarkdown(report)
        assertTrue(md.contains("# Linkpoint Bug Report"))
        assertTrue(md.contains("Mobile Compiled (filamat-android)"))
        assertTrue(md.contains("Entered Ahern"))

        val ghUrl = BugReportFormatter.toGitHubIssueUrl(
            report.copy(severity = BugReportSeverity.FATAL_CRASH, userNotes = "Crashed while teleporting"),
        )
        assertTrue(ghUrl.startsWith("https://github.com/Kaleaon/Linkpoint-Android/issues/new?title="))
        assertTrue(ghUrl.contains("labels=bug%2Ccrash-report"))
        assertTrue(ghUrl.contains("Crashed+while+teleporting"))
    }

    @Test
    fun matFileParserParsesBeaconAndPrimLitSkinnedShaders() {
        val beaconSrc = """
            material {
                name : beacon,
                shadingModel : unlit,
                blending : add,
                depthWrite : false,
                doubleSided : true,
                requires : [
                    uv0
                ],
                parameters : [
                    { type : float4, name : beamColor },
                    { type : float,  name : timeSeconds }
                ]
            }

            fragment {
                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    material.baseColor = materialParams.beamColor;
                }
            }
        """.trimIndent()

        val beacon = MatFileParser.parse(beaconSrc)
        assertEquals("beacon", beacon.name)
        assertEquals("unlit", beacon.shadingModel)
        assertEquals("add", beacon.blending)
        assertEquals(false, beacon.depthWrite)
        assertTrue(beacon.doubleSided)
        assertEquals(listOf("uv0"), beacon.requires)
        assertEquals(2, beacon.parameters.size)
        assertEquals("float4", beacon.parameters[0].type)
        assertEquals("beamColor", beacon.parameters[0].name)
        assertNull(beacon.vertexCode)
        assertTrue(beacon.fragmentCode.contains("prepareMaterial"))

        val skinnedSrc = """
            material {
                name : prim_lit_skinned,
                shadingModel : lit,
                blending : opaque,
                doubleSided : true,
                vertexDomain : object,
                requires : [
                    uv0,
                    tangents,
                    boneIndices,
                    boneWeights
                ],
                parameters : [
                    { type : sampler2d, name : baseColorMap },
                    { type : float4,    name : baseColorFactor },
                    { type : float,     name : metallicFactor },
                    { type : float,     name : roughnessFactor },
                    { type : float3,    name : emissiveFactor },
                    { type : float,     name : glowStrength },
                    { type : float4,    name : uvTransform }
                ]
            }

            vertex {
                void materialVertex(inout MaterialVertexInputs material) {
                    // Comment inside vertex shader
                    material.uv0 = material.uv0 * materialParams.uvTransform.xy + materialParams.uvTransform.zw;
                }
            }

            fragment {
                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    vec4 tex = texture(materialParams_baseColorMap, getUV0());
                    material.baseColor = tex * materialParams.baseColorFactor;
                }
            }
        """.trimIndent()

        val skinned = MatFileParser.parse(skinnedSrc)
        assertEquals("prim_lit_skinned", skinned.name)
        assertEquals("lit", skinned.shadingModel)
        assertEquals("opaque", skinned.blending)
        assertEquals("object", skinned.vertexDomain)
        assertEquals(listOf("uv0", "tangents", "boneIndices", "boneWeights"), skinned.requires)
        assertEquals(7, skinned.parameters.size)
        assertEquals("sampler2d", skinned.parameters[0].type)
        assertEquals("baseColorMap", skinned.parameters[0].name)
        assertNotNull(skinned.vertexCode)
        assertTrue(skinned.vertexCode!!.contains("materialVertex"))
        assertTrue(skinned.fragmentCode.contains("materialParams_baseColorMap"))
    }
}
