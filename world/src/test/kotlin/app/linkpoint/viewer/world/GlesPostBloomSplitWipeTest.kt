package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesOffscreenFormatPolicy
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.resolveEffectiveGlesCinematicGrade
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin behavioral unit and shader dialect tests for single-pass GLES split-wipe
 * compositing, reference grade uniform uploads, and `GL_CULL_FACE` restoration on exit from
 * [GlesPostBloomPass.finishAndComposite].
 */
class GlesPostBloomSplitWipeTest {

    private fun sampleAuroraFrame(bloomEnabled: Boolean = false) = AuroraAtmosphere.evaluate(
        sample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0),
        cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f)),
        aspectRatio = 16f / 9f,
        waterHeight = 20f,
        timeSeconds = 1.0f,
        glowEnabled = bloomEnabled,
    )

    @Test
    fun resolveEffectiveGlesCinematicGradeHandlesSplitWipeBypassAndClamping() {
        val activeLook = CinematicLookSettings(
            lookFilter = PhotoLookFilter.GOLDEN_FILM,
            toneMapper = ToneMapperCurve.ACES,
            exposureEv = 0.65f,
            contrast = 1.25f,
            vignetteEnabled = true,
        )
        val pinnedRef = CinematicLookSettings(
            lookFilter = PhotoLookFilter.NOIR,
            toneMapper = ToneMapperCurve.FILMIC,
            exposureEv = -0.35f,
            saturation = 0.2f,
        )

        // Default: split-wipe off.
        val defaultResolved = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState.DEFAULT,
        )
        assertEquals(CinematicLook.resolve(activeLook), defaultResolved.activeGrade)
        assertNull(defaultResolved.referenceGrade)
        assertFalse(defaultResolved.splitWipeEnabled)

        // Split-wipe enabled without pinned reference resolves neutral default on left side.
        val neutralSplit = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(
                splitWipeEnabled = true,
                splitRatio = 0.37f,
            ),
        )
        assertEquals(CinematicLook.resolve(activeLook), neutralSplit.activeGrade)
        assertEquals(CinematicLook.resolve(CinematicLookSettings.DEFAULT), neutralSplit.referenceGrade)
        assertTrue(neutralSplit.splitWipeEnabled)
        assertEquals(0.37f, neutralSplit.splitRatio, 1e-6f)

        // Split-wipe enabled with pinned reference clamps out-of-range split ratio.
        val pinnedSplit = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(
                splitWipeEnabled = true,
                splitRatio = 1.8f,
                referenceLook = pinnedRef,
            ),
        )
        assertEquals(CinematicLook.resolve(activeLook), pinnedSplit.activeGrade)
        assertEquals(CinematicLook.resolve(pinnedRef), pinnedSplit.referenceGrade)
        assertTrue(pinnedSplit.splitWipeEnabled)
        assertEquals(CinematicLook.MAX_SPLIT_WIPE_RATIO, pinnedSplit.splitRatio, 1e-6f)

        // Press-and-hold bypass takes precedence over split-wipe and disables split cleanly.
        val bypassOverSplit = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(
                bypassActive = true,
                splitWipeEnabled = true,
                splitRatio = 0.4f,
                referenceLook = pinnedRef,
            ),
        )
        assertEquals(CinematicLook.resolve(pinnedRef), bypassOverSplit.activeGrade)
        assertNull(bypassOverSplit.referenceGrade)
        assertFalse(bypassOverSplit.splitWipeEnabled)

        // Disallowed split-wipe (e.g., ES 2.0 or battery saver) leaves split disabled.
        val disallowed = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(
                splitWipeEnabled = true,
                splitRatio = 0.4f,
                referenceLook = pinnedRef,
            ),
            liveSplitWipeAllowed = false,
        )
        assertEquals(CinematicLook.resolve(activeLook), disallowed.activeGrade)
        assertNull(disallowed.referenceGrade)
        assertFalse(disallowed.splitWipeEnabled)
    }

    @Test
    fun resolveUniformsPopulatesReferenceGradeAndHonorsFallbacks() {
        val activeGrade = CinematicLook.resolve(
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.ACES,
                exposureEv = 0.5f,
                dofEnabled = true,
                vignetteEnabled = true,
                bloomLensFlare = true,
            ),
        )
        val refGrade = CinematicLook.resolve(
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.NOIR,
                toneMapper = ToneMapperCurve.FILMIC,
                exposureEv = -0.4f,
                contrast = 1.3f,
                saturation = 0.15f,
                temperature = -0.2f,
                tint = 0.1f,
                shadowsBalance = -0.3f,
                midtonesBalance = 0.1f,
                highlightsBalance = 0.4f,
                dofEnabled = false,
                vignetteEnabled = true,
                vignetteMidPoint = 0.65f,
                vignetteRoundness = 0.8f,
                vignetteFeather = 0.35f,
                bloomLensFlare = false,
            ),
        )
        val refThreeWay = CinematicLook.threeWayWeights(refGrade)
        val aurora = sampleAuroraFrame(bloomEnabled = true)

        val uniforms = GlesPostBloomPass.resolveUniforms(
            frame = aurora,
            grade = activeGrade,
            isEs3 = true,
            depthTexAvailable = true,
            referenceGrade = refGrade,
            splitWipeEnabled = true,
            splitWipeRatio = 0.62f,
        )

        assertTrue(uniforms.offscreenEnabled)
        assertTrue(uniforms.splitWipeEnabled)
        assertEquals(0.62f, uniforms.splitWipeRatio, 1e-6f)
        assertEquals(GlesPostBloomPass.TONE_MAPPER_FILMIC, uniforms.refToneMapperId)
        assertEquals(refGrade.exposureEv, uniforms.refGradeExposureEv, 1e-5f)
        assertEquals(refGrade.contrast, uniforms.refContrast, 1e-5f)
        assertEquals(refGrade.saturation, uniforms.refSaturation, 1e-5f)
        assertEquals(refGrade.temperature, uniforms.refTemperature, 1e-5f)
        assertEquals(refGrade.tint, uniforms.refTint, 1e-5f)
        assertArrayEquals(refThreeWay.shadows, uniforms.refShadowsBalance, 1e-5f)
        assertArrayEquals(refThreeWay.midtones, uniforms.refMidtonesBalance, 1e-5f)
        assertArrayEquals(refThreeWay.highlights, uniforms.refHighlightsBalance, 1e-5f)
        assertArrayEquals(refThreeWay.ranges, uniforms.refThreeWayRanges, 1e-5f)
        assertTrue(uniforms.refVignetteEnabled)
        assertEquals(0.65f, uniforms.refVignetteMidPoint, 1e-5f)
        assertEquals(0.8f, uniforms.refVignetteRoundness, 1e-5f)
        assertEquals(0.35f, uniforms.refVignetteFeather, 1e-5f)
        assertTrue(uniforms.dofActive)
        assertFalse(uniforms.refDofActive)
        assertTrue(uniforms.bloomLensFlare)
        assertFalse(uniforms.refBloomLensFlare)

        // Neutral active look + active pinned reference with DoF still activates offscreen + refDofActive.
        val neutralActive = CinematicLook.resolve(CinematicLookSettings.DEFAULT)
        val refWithDof = CinematicLook.resolve(
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                dofEnabled = true,
                dofFocusDistanceMeters = 7.5f,
            ),
        )
        val refOnlyUniforms = GlesPostBloomPass.resolveUniforms(
            frame = sampleAuroraFrame(bloomEnabled = false),
            grade = neutralActive,
            isEs3 = true,
            depthTexAvailable = true,
            referenceGrade = refWithDof,
            splitWipeEnabled = true,
            splitWipeRatio = 0.5f,
        )
        assertTrue(refOnlyUniforms.offscreenEnabled)
        assertTrue(refOnlyUniforms.splitWipeEnabled)
        assertFalse(refOnlyUniforms.dofActive)
        assertTrue(refOnlyUniforms.refDofActive)

        // ES 2.0 and Battery Saver disable split-wipe cleanly.
        val es2Uniforms = GlesPostBloomPass.resolveUniforms(
            frame = aurora,
            grade = activeGrade,
            isEs3 = false,
            referenceGrade = refGrade,
            splitWipeEnabled = true,
            splitWipeRatio = 0.5f,
        )
        assertFalse(es2Uniforms.splitWipeEnabled)
        assertFalse(es2Uniforms.refVignetteEnabled)
        assertFalse(es2Uniforms.refDofActive)

        val batteryUniforms = GlesPostBloomPass.resolveUniforms(
            frame = aurora,
            grade = activeGrade,
            isEs3 = true,
            batterySaverEnabled = true,
            referenceGrade = refGrade,
            splitWipeEnabled = true,
            splitWipeRatio = 0.5f,
        )
        assertFalse(batteryUniforms.splitWipeEnabled)
    }

    @Test
    fun finishAndCompositeUploadsSplitWipeUniformsInSingleDrawAndRestoresCulling() {
        val locMode = 10
        val locSplitParams = 20
        val locRefToneMapper = 21
        val locRefExposure = 22
        val locRefContrast = 23
        val locRefSaturation = 24
        val locRefWhiteBalance = 25
        val locRefShadows = 26
        val locRefMidtones = 27
        val locRefHighlights = 28
        val locRefRanges = 29
        val locRefVignette = 30

        val postProgram = GlesProgram(
            id = GlesShaderProgramId.POST_BLOOM,
            handle = 77,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val uniformCacheField =
            GlesProgram::class.java.getDeclaredField("uniformCache").apply { isAccessible = true }
        val uniformCache = uniformCacheField.get(postProgram)
        val putMethod = Map::class.java.getMethod("put", Any::class.java, Any::class.java)
        for ((name, loc) in mapOf(
            "uPassMode" to locMode,
            "uSplitWipeParams" to locSplitParams,
            "uRefToneMapper" to locRefToneMapper,
            "uRefGradeExposureEv" to locRefExposure,
            "uRefContrast" to locRefContrast,
            "uRefSaturation" to locRefSaturation,
            "uRefWhiteBalance" to locRefWhiteBalance,
            "uRefShadowsBalance" to locRefShadows,
            "uRefMidtonesBalance" to locRefMidtones,
            "uRefHighlightsBalance" to locRefHighlights,
            "uRefThreeWayRanges" to locRefRanges,
            "uRefVignetteParams" to locRefVignette,
        )) {
            check(putMethod.invoke(uniformCache, name, loc) == null)
        }

        val uniformInts = HashMap<Int, Int>()
        val uniformFloats = HashMap<Int, Float>()
        val uniformVec2 = HashMap<Int, Pair<Float, Float>>()
        val uniformVec4 = HashMap<Int, FloatArray>()
        val glStateLog = mutableListOf<String>()
        var compositeDraws = 0

        val pass = GlesPostBloomPass(
            isEs3 = true,
            glBindFramebuffer = { _, _ -> },
            glViewport = { _, _, _, _ -> },
            glActiveTexture = { _ -> },
            glBindTexture = { _, _ -> },
            glUniform1i = { loc, value -> uniformInts[loc] = value },
            glUniform1f = { loc, value -> uniformFloats[loc] = value },
            glDrawArrays = { _, _, _ ->
                if (uniformInts[locMode] == 2) compositeDraws++
            },
            glEnable = { cap -> glStateLog += "enable:$cap" },
            glDisable = { cap -> glStateLog += "disable:$cap" },
            glDepthMask = { flag -> glStateLog += "depthMask:$flag" },
            glUniform2f = { loc, x, y -> uniformVec2[loc] = x to y },
            glUniform4f = { loc, x, y, z, w -> uniformVec4[loc] = floatArrayOf(x, y, z, w) },
            glUniform4fv = { loc, _, v, offset ->
                uniformVec4[loc] = floatArrayOf(v[offset], v[offset + 1], v[offset + 2], v[offset + 3])
            },
        )

        fun setPassField(name: String, value: Any) {
            GlesPostBloomPass::class.java.getDeclaredField(name).apply {
                isAccessible = true
                set(pass, value)
            }
        }
        setPassField("quadVbo", 5)
        setPassField("sceneColorTex", 11)
        setPassField("fboWidth", 1080)
        setPassField("fboHeight", 2400)
        setPassField("activeColorTarget", GlesOffscreenFormatPolicy.SPEC_RGBA16F)

        val activeLook = CinematicLookSettings(
            lookFilter = PhotoLookFilter.GOLDEN_FILM,
            toneMapper = ToneMapperCurve.ACES,
            exposureEv = 0.6f,
        )
        val pinnedRef = CinematicLookSettings(
            lookFilter = PhotoLookFilter.NOIR,
            toneMapper = ToneMapperCurve.AGX,
            exposureEv = -0.3f,
            contrast = 1.2f,
            saturation = 0.25f,
            temperature = -0.15f,
            tint = 0.2f,
            vignetteEnabled = true,
            vignetteMidPoint = 0.6f,
            vignetteRoundness = 0.7f,
            vignetteFeather = 0.4f,
        )
        val splitResolved = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(
                splitWipeEnabled = true,
                splitRatio = 0.42f,
                referenceLook = pinnedRef,
            ),
        )
        val refGrade = requireNotNull(splitResolved.referenceGrade)
        val refThreeWay = CinematicLook.threeWayWeights(refGrade)
        val aurora = sampleAuroraFrame(bloomEnabled = false)

        // Frame 1: Split-wipe active -> uploads uSplitWipeParams + all uRef* uniforms in 1 composite draw, restores culling.
        setPassField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 2400,
            frame = aurora,
            grade = splitResolved.activeGrade,
            referenceGrade = splitResolved.referenceGrade,
            splitWipeEnabled = splitResolved.splitWipeEnabled,
            splitWipeRatio = splitResolved.splitRatio,
        )

        assertEquals("Expected single full-screen composite draw for split-wipe", 1, compositeDraws)
        assertArrayEquals(
            floatArrayOf(1f, 0.42f, 0f, 0f),
            requireNotNull(uniformVec4[locSplitParams]),
            1e-5f,
        )
        assertEquals(GlesPostBloomPass.TONE_MAPPER_AGX, uniformInts[locRefToneMapper])
        assertEquals(refGrade.exposureEv, requireNotNull(uniformFloats[locRefExposure]), 1e-5f)
        assertEquals(refGrade.contrast, requireNotNull(uniformFloats[locRefContrast]), 1e-5f)
        assertEquals(refGrade.saturation, requireNotNull(uniformFloats[locRefSaturation]), 1e-5f)
        assertEquals(refGrade.temperature, requireNotNull(uniformVec2[locRefWhiteBalance]).first, 1e-5f)
        assertEquals(refGrade.tint, requireNotNull(uniformVec2[locRefWhiteBalance]).second, 1e-5f)
        assertArrayEquals(refThreeWay.shadows, requireNotNull(uniformVec4[locRefShadows]), 1e-5f)
        assertArrayEquals(refThreeWay.midtones, requireNotNull(uniformVec4[locRefMidtones]), 1e-5f)
        assertArrayEquals(refThreeWay.highlights, requireNotNull(uniformVec4[locRefHighlights]), 1e-5f)
        assertArrayEquals(refThreeWay.ranges, requireNotNull(uniformVec4[locRefRanges]), 1e-5f)
        assertArrayEquals(
            floatArrayOf(0.6f, 0.7f, 0.4f, 1f),
            requireNotNull(uniformVec4[locRefVignette]),
            1e-5f,
        )

        // Verify GL_CULL_FACE, GL_DEPTH_TEST, and depthMask are disabled on entry and restored on exit.
        val disableCullIdx = glStateLog.indexOf("disable:${GLES20.GL_CULL_FACE}")
        val enableCullIdx = glStateLog.lastIndexOf("enable:${GLES20.GL_CULL_FACE}")
        val enableDepthIdx = glStateLog.lastIndexOf("enable:${GLES20.GL_DEPTH_TEST}")
        val depthMaskTrueIdx = glStateLog.lastIndexOf("depthMask:true")
        assertTrue("Expected glDisable(GL_CULL_FACE) on entry", disableCullIdx >= 0)
        assertTrue("Expected glEnable(GL_CULL_FACE) on exit after disable", enableCullIdx > disableCullIdx)
        assertTrue("Expected glEnable(GL_DEPTH_TEST) on exit", enableDepthIdx > disableCullIdx)
        assertTrue("Expected glDepthMask(true) on exit", depthMaskTrueIdx > disableCullIdx)

        // Frame 2: Press-and-hold bypass active -> disables uSplitWipeParams cleanly.
        val bypassResolved = resolveEffectiveGlesCinematicGrade(
            look = activeLook,
            comparison = CinematicLookComparisonState(
                bypassActive = true,
                splitWipeEnabled = true,
                splitRatio = 0.42f,
                referenceLook = pinnedRef,
            ),
        )
        setPassField("activeOffscreen", true)
        pass.finishAndComposite(
            program = postProgram,
            viewportWidth = 1080,
            viewportHeight = 2400,
            frame = aurora,
            grade = bypassResolved.activeGrade,
            referenceGrade = bypassResolved.referenceGrade,
            splitWipeEnabled = bypassResolved.splitWipeEnabled,
            splitWipeRatio = bypassResolved.splitRatio,
        )
        assertEquals(2, compositeDraws)
        assertEquals(0f, requireNotNull(uniformVec4[locSplitParams])[0], 1e-6f)
    }

    @Test
    fun postBloomShaderDeclaresPortableSplitWipeUniformsAndBranchOnEs2AndEs3() {
        val expectedUniformDecls = listOf(
            "uniform vec4 uSplitWipeParams;",
            "uniform int uRefToneMapper;",
            "uniform float uRefGradeExposureEv;",
            "uniform float uRefContrast;",
            "uniform float uRefSaturation;",
            "uniform vec2 uRefWhiteBalance;",
            "uniform vec4 uRefShadowsBalance;",
            "uniform vec4 uRefMidtonesBalance;",
            "uniform vec4 uRefHighlightsBalance;",
            "uniform vec4 uRefThreeWayRanges;",
            "uniform vec4 uRefVignetteParams;",
        )

        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3)
            val fs = pair.fragmentSource

            for (decl in expectedUniformDecls) {
                assertTrue("$label POST_BLOOM must declare $decl", decl in fs)
            }
            assertTrue(
                "$label POST_BLOOM must evaluate vUv.x < uSplitWipeParams.y",
                "vUv.x < uSplitWipeParams.y" in fs,
            )
            assertTrue(
                "$label POST_BLOOM must define applyRefCinematicGrade",
                "vec3 applyRefCinematicGrade(vec3 hdr)" in fs,
            )
            assertTrue(
                "$label POST_BLOOM must define applyVignetteParams",
                "vec3 applyVignetteParams(vec3 col, vec2 uv, vec4 params)" in fs,
            )
            assertFalse(
                "$label POST_BLOOM must remain portable with no #extension directives",
                "#extension" in fs,
            )
            assertEquals(
                "$label POST_BLOOM fragment shader must have balanced braces",
                fs.count { it == '{' },
                fs.count { it == '}' },
            )
        }
    }

    @Test
    fun postBloomDofBlurReusesLinearizedDepthWithoutRedundantFetchesOnEs2AndEs3() {
        val dofBranchMarker = "else if (uPassMode == 3 || uPassMode == 4)"
        val nextBranchMarker = "} else if (uPassMode == 6)"

        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val highp = if (useEs3) "highp" else "HIGHP"
            val texFn = if (useEs3) "texture" else "texture2D"
            val fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3).fragmentSource

            val helperSignature = "$highp float computeSignedCocFromLinearDepth($highp float linearD)"
            assertTrue(
                "$label POST_BLOOM must define $helperSignature",
                helperSignature in fs,
            )

            val branchStart = fs.indexOf(dofBranchMarker)
            val branchEnd = fs.indexOf(nextBranchMarker, startIndex = branchStart)
            assertTrue("$label POST_BLOOM must contain DoF blur branch", branchStart >= 0 && branchEnd > branchStart)
            val dofBranch = fs.substring(branchStart, branchEnd)

            assertEquals(
                "$label DoF blur branch must call computeSignedCocFromLinearDepth once per tap (center + 4 taps)",
                5,
                Regex("""\bcomputeSignedCocFromLinearDepth\(""").findAll(dofBranch).count(),
            )
            assertFalse(
                "$label DoF blur branch must not call computeSignedCoc( directly",
                "computeSignedCoc(" in dofBranch,
            )
            assertEquals(
                "$label DoF blur branch must perform exactly 5 uDepthTex fetches",
                5,
                Regex("""\b${Regex.escape(texFn)}\(uDepthTex,""").findAll(dofBranch).count(),
            )
            assertEquals(
                "$label DoF blur branch must perform exactly 5 linearizeDepth calls",
                5,
                Regex("""\blinearizeDepth\(""").findAll(dofBranch).count(),
            )
            assertFalse(
                "$label POST_BLOOM must remain portable with no #extension directives",
                "#extension" in fs,
            )
            assertEquals(
                "$label POST_BLOOM fragment shader must have balanced braces",
                fs.count { it == '{' },
                fs.count { it == '}' },
            )
        }
    }

    @Test
    fun postBloomDofPass3AndCompositeShareSampleShadedSceneOnEs2AndEs3() {
        val helperMarker = "vec3 sampleShadedScene(vec2 uv)"
        val karisMarker = "float karisWeight(vec3 c)"
        val dofBranchMarker = "else if (uPassMode == 3 || uPassMode == 4)"
        val ssaoBranchMarker = "} else if (uPassMode == 6)"
        val ssrBranchMarker = "} else if (uPassMode == 8)"
        val compositeMarker = "} else {"

        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val texFn = if (useEs3) "texture" else "texture2D"
            val fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3).fragmentSource

            val helperStart = fs.indexOf(helperMarker)
            val helperEnd = fs.indexOf(karisMarker, startIndex = helperStart)
            assertTrue("$label POST_BLOOM must define $helperMarker", helperStart >= 0 && helperEnd > helperStart)
            val helperBody = fs.substring(helperStart, helperEnd)

            assertTrue("$label sampleShadedScene must decode uSceneTex", "decodeSceneInput($texFn(uSceneTex, uv).rgb)" in helperBody)
            assertTrue("$label sampleShadedScene must guard uSsaoTex behind uSsaoEnabled", "uSsaoEnabled > 0.5" in helperBody)
            assertTrue("$label sampleShadedScene must sample uSsaoTex", "$texFn(uSsaoTex, uv).r" in helperBody)
            assertTrue("$label sampleShadedScene must guard uSsrTex behind uSsrEnabled", "uSsrEnabled > 0.5" in helperBody)
            assertTrue("$label sampleShadedScene must sample uSsrTex", "$texFn(uSsrTex, uv)" in helperBody)
            assertTrue("$label sampleShadedScene must handle HDR SSR target", "uSsrHdrTarget > 0.5" in helperBody)
            assertTrue("$label sampleShadedScene must handle SDR SSR fallback target", "else if (ssr.a > 1e-4)" in helperBody)

            val dofStart = fs.indexOf(dofBranchMarker)
            val dofEnd = fs.indexOf(ssaoBranchMarker, startIndex = dofStart)
            assertTrue("$label POST_BLOOM must contain DoF blur branch", dofStart >= 0 && dofEnd > dofStart)
            val dofBranch = fs.substring(dofStart, dofEnd)

            assertEquals(
                "$label DoF Pass 3 must invoke sampleShadedScene once per tap (center + 4 taps)",
                5,
                Regex("""\bsampleShadedScene\(""").findAll(dofBranch).count(),
            )
            assertEquals(
                "$label DoF Pass 4 must still read pre-shaded dofTexA directly from uSceneTex on all 5 taps",
                5,
                Regex("""\b${Regex.escape(texFn)}\(uSceneTex,""").findAll(dofBranch).count(),
            )
            assertEquals(
                "$label DoF blur branch must preserve exactly 5 uDepthTex fetches",
                5,
                Regex("""\b${Regex.escape(texFn)}\(uDepthTex,""").findAll(dofBranch).count(),
            )

            val ssrStart = fs.indexOf(ssrBranchMarker)
            val compositeStart = fs.indexOf(compositeMarker, startIndex = ssrStart)
            assertTrue("$label POST_BLOOM must contain composite branch", ssrStart >= 0 && compositeStart > ssrStart)
            val compositeBranch = fs.substring(compositeStart)

            assertTrue(
                "$label composite branch must initialize sceneCol via sampleShadedScene(vUv)",
                "vec3 sceneCol = sampleShadedScene(vUv);" in compositeBranch,
            )
            assertFalse(
                "$label composite branch must not duplicate uSsaoTex sampling outside sampleShadedScene",
                "uSsaoTex" in compositeBranch,
            )
            assertFalse(
                "$label composite branch must not duplicate uSsrTex sampling outside sampleShadedScene",
                "uSsrTex" in compositeBranch,
            )
            assertFalse(
                "$label POST_BLOOM must remain portable with no #extension directives",
                "#extension" in fs,
            )
            assertEquals(
                "$label POST_BLOOM fragment shader must have balanced braces",
                fs.count { it == '{' },
                fs.count { it == '}' },
            )
        }
    }
}
