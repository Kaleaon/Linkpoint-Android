package app.linkpoint.core

import app.linkpoint.core.diagnostics.BugBreadcrumb
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.GitHubBugReportBuilder
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.scene.MatFileParser
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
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
    fun sanitizerRedactsCapabilityUrlsSessionIdsJsonSecretsAndXmlRpcCredentials() {
        val capUrl1 = "https://simhost-01.agni.lindenlab.com:12043/cap/9a8b7c6d-1111-2222-3333-444455556666/EventQueueGet"
        val capUrl2 = "http://grid.opensim.example.org:9000/CAPS/secret-seed-token-998877/"
        val raw = """
            POST $capUrl1 failed; fallback seed=$capUrl2
            query=https://login.agni.lindenlab.com/cgi-bin/login.cgi?session_id=sec_sess_999&auth_token=tok_xyz_777
            json={"password": "JsonSecretPassword!", "secure_session_id": "deadbeef-cafe-1234", "agent_access_token": "agt_secret_42"}
            xml=<member><name>passwd</name><value><string>${'$'}1${'$'}md5secretvalue</string></value></member>
            llsd=<key>session_id</key><string>llsd-secret-session-uuid</string>
        """.trimIndent()

        val clean = BugReportSanitizer.sanitize(raw)

        assertFalse("Capability UUID path must be redacted: $clean", clean.contains("9a8b7c6d-1111-2222-3333-444455556666"))
        assertFalse("OpenSim CAPS path must be redacted: $clean", clean.contains("secret-seed-token-998877"))
        assertFalse("Query session_id must be redacted: $clean", clean.contains("sec_sess_999"))
        assertFalse("Query auth_token must be redacted: $clean", clean.contains("tok_xyz_777"))
        assertFalse("JSON password must be redacted: $clean", clean.contains("JsonSecretPassword!"))
        assertFalse("JSON secure_session_id must be redacted: $clean", clean.contains("deadbeef-cafe-1234"))
        assertFalse("JSON agent_access_token must be redacted: $clean", clean.contains("agt_secret_42"))
        assertFalse("XML-RPC passwd value must be redacted: $clean", clean.contains("md5secretvalue"))
        assertFalse("LLSD session_id value must be redacted: $clean", clean.contains("llsd-secret-session-uuid"))
        assertTrue(clean.contains("[REDACTED_CAP_URL]"))
    }

    @Test
    fun githubBugReportBuilderGeneratesValidUrlEncodedIssueAndTruncatesHugeStackTracesSafely() {
        val shortReport = BugReport(
            fingerprint = "abcd1234ef56",
            severity = BugReportSeverity.FATAL_CRASH,
            title = "Fatal crash on main: NullPointerException & <special> #chars?",
            exceptionClass = "java.lang.NullPointerException",
            message = "Attempt to read field on https://sim.agni.lindenlab.com:12043/cap/secret-cap-token with session_id=mySecretSession",
            stackTrace = """
                java.lang.NullPointerException: password=superSecretPassword
                    at app.linkpoint.viewer.ui.LoginScreenKt.LoginScreen(LoginScreen.kt:120)
                    at app.linkpoint.viewer.MainActivity.onCreate(MainActivity.kt:42)
            """.trimIndent(),
            threadName = "main",
            appVersion = "2.0.0 (1)",
            filamentVersion = "1.70.0",
            androidVersion = "15 (API 35)",
            deviceModel = "Google Pixel 9",
            abi = "arm64-v8a",
            regionName = "Ahern",
            connectionState = "DISCONNECTED",
            layoutPack = "polished",
            palette = "aurora",
            breadcrumbs = listOf(BugBreadcrumb(1_700_000_000_000L, "auth", "Tried cap https://sim.example.com/cap/hidden-cap-999")),
        )

        val payload = GitHubBugReportBuilder.build(
            report = shortReport,
            additionalNotes = "Tapped Log in with password=userNoteSecret & special=100%!",
        )

        assertTrue(
            "Issue URL must target Kaleaon/Linkpoint-Android/issues/new",
            payload.issueUrl.startsWith("https://github.com/Kaleaon/Linkpoint-Android/issues/new?title="),
        )
        assertFalse("Short stack trace should not be truncated", payload.isTruncated)
        // Must parse cleanly as a valid RFC 2396 / 3986 URI (no unescaped spaces, #, <, >, quotes, newlines)
        val parsedUri = URI(payload.issueUrl)
        assertEquals("github.com", parsedUri.host)
        assertEquals("/Kaleaon/Linkpoint-Android/issues/new", parsedUri.path)

        val rawQuery = parsedUri.rawQuery
        assertFalse("Spaces must be %20 encoded", rawQuery.contains(" "))
        val params = rawQuery.split("&").associate { part ->
            val idx = part.indexOf('=')
            val k = part.substring(0, idx)
            val v = URLDecoder.decode(part.substring(idx + 1).replace("+", "%2B"), StandardCharsets.UTF_8.name())
            k to v
        }
        val decodedTitle = params.getValue("title")
        val decodedBody = params.getValue("body")

        assertTrue(decodedTitle.startsWith("[Fatal Crash]"))
        assertTrue(decodedTitle.contains("& <special> #chars?"))
        assertTrue(decodedBody.contains("2.0.0 (1)"))
        assertTrue(decodedBody.contains("Google Pixel 9"))
        assertTrue(decodedBody.contains("15 (API 35)"))
        assertTrue(decodedBody.contains("LoginScreen.kt:120"))
        assertFalse(decodedBody.contains("secret-cap-token"))
        assertFalse(decodedBody.contains("mySecretSession"))
        assertFalse(decodedBody.contains("superSecretPassword"))
        assertFalse(decodedBody.contains("hidden-cap-999"))
        assertFalse(decodedBody.contains("userNoteSecret"))

        // Huge stack trace with multi-byte UTF-8 emoji/surrogates to verify safe URL truncation
        val hugeFrames = buildString {
            appendLine("java.lang.RuntimeException: Deep recursion crash 🔥")
            repeat(350) { idx ->
                appendLine("    at app.linkpoint.viewer.world.WorldRenderer.renderFrame_${idx}_🌍(WorldRenderer.kt:${100 + idx})")
            }
        }
        val hugeReport = shortReport.copy(stackTrace = hugeFrames)
        val maxLen = 3_500
        val truncatedPayload = GitHubBugReportBuilder.build(
            report = hugeReport,
            additionalNotes = "Reproduced on region crossing",
            maxEncodedUrlLength = maxLen,
        )

        assertTrue("Huge stack trace must set isTruncated=true", truncatedPayload.isTruncated)
        assertTrue(
            "Encoded URL (${truncatedPayload.issueUrl.length}) must stay <= $maxLen",
            truncatedPayload.issueUrl.length <= maxLen,
        )
        val truncUri = URI(truncatedPayload.issueUrl)
        val truncParams = truncUri.rawQuery.split("&").associate { part ->
            val idx = part.indexOf('=')
            part.substring(0, idx) to URLDecoder.decode(
                part.substring(idx + 1).replace("+", "%2B"),
                StandardCharsets.UTF_8.name(),
            )
        }
        val truncBody = truncParams.getValue("body")
        assertTrue("Truncated body must mention stack trace truncation", truncBody.contains("Stack trace truncated"))
        val fenceCount = Regex("```").findAll(truncBody).count()
        assertEquals("Markdown code fences must remain balanced after truncation", 0, fenceCount % 2)
        assertTrue("Full Markdown for clipboard must retain final stack frames", truncatedPayload.fullMarkdown.contains("renderFrame_349"))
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
