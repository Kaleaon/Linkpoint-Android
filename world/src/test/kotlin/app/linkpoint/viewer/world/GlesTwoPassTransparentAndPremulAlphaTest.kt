package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.drawGlesItemWithCullPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral unit tests for GLES two-pass transparent face culling and premultiplied alpha shading:
 * - Two-pass (`GL_FRONT` then `GL_BACK`) draw sequencing for double-sided transparent items and
 *   single-pass (`GL_BACK`) culling for single-sided transparent items while preserving
 *   back-to-front inter-item order.
 * - Pass-exit cull enable and cull mode (`GL_BACK`) restoration via [GlesDrawShadowState].
 * - ES 3.0 and ES 2.0 shader source generation for `PRIM_LIT`, `RIGGED_MESH`, `PRIM_UNLIT`,
 *   and `AVATAR_SILHOUETTE`, verifying premultiplied diffuse/emissive/glow/fog in-scatter with
 *   unscaled PBR Fresnel specular/IBL/probe/mirror reflections and `gl_FrontFacing` normal flips.
 */
class GlesTwoPassTransparentAndPremulAlphaTest {
    @Test
    fun transparentBucketDrawsDoubleSidedItemsInTwoPassesAndSingleSidedOnceInBackToFrontOrder() {
        val state = GlesDrawShadowState()
        val events = ArrayList<String>()

        state.beginPass(initialCullEnabled = true, initialCullFaceMode = GLES20.GL_BACK)

        val setCullEnabled: (Boolean) -> Unit = { enabled ->
            events += if (enabled) "cull:on" else "cull:off"
        }
        val setCullMode: (Int) -> Unit = { mode ->
            events += when (mode) {
                GLES20.GL_FRONT -> "mode:FRONT"
                GLES20.GL_BACK -> "mode:BACK"
                else -> "mode:$mode"
            }
        }

        // Back-to-front bucket: far double-sided hair -> mid single-sided glass -> near double-sided eyelash.
        drawGlesItemWithCullPolicy(
            isTransparentPass = true,
            doubleSided = true,
            shadowState = state,
            setCullEnabled = setCullEnabled,
            setCullFaceMode = setCullMode,
            drawOnce = { events += "draw:hair" },
        )
        drawGlesItemWithCullPolicy(
            isTransparentPass = true,
            doubleSided = false,
            shadowState = state,
            setCullEnabled = setCullEnabled,
            setCullFaceMode = setCullMode,
            drawOnce = { events += "draw:glass" },
        )
        drawGlesItemWithCullPolicy(
            isTransparentPass = true,
            doubleSided = true,
            shadowState = state,
            setCullEnabled = setCullEnabled,
            setCullFaceMode = setCullMode,
            drawOnce = { events += "draw:eyelash" },
        )

        // Hair runs back-then-front before glass; glass reuses GL_BACK without redundant glCullFace;
        // eyelash runs back-then-front after glass.
        assertEquals(
            listOf(
                "mode:FRONT",
                "draw:hair",
                "mode:BACK",
                "draw:hair",
                "draw:glass",
                "mode:FRONT",
                "draw:eyelash",
                "mode:BACK",
                "draw:eyelash",
            ),
            events,
        )
        assertTrue(state.isCullFaceEnabled)
        assertEquals(GLES20.GL_BACK, state.cullFaceMode)
        assertFalse(state.shouldRestoreCullFaceMode())
        assertFalse(state.shouldRestoreCullFace())
    }

    @Test
    fun opaqueBucketPreservesExistingSingleAndDoubleSidedCullingAndRestoresOnExit() {
        val state = GlesDrawShadowState()
        val events = ArrayList<String>()

        state.beginPass(initialCullEnabled = true, initialCullFaceMode = GLES20.GL_BACK)

        val setCullEnabled: (Boolean) -> Unit = { enabled ->
            events += if (enabled) "cull:on" else "cull:off"
        }
        val setCullMode: (Int) -> Unit = { mode ->
            events += if (mode == GLES20.GL_BACK) "mode:BACK" else "mode:$mode"
        }

        drawGlesItemWithCullPolicy(
            isTransparentPass = false,
            doubleSided = false,
            shadowState = state,
            setCullEnabled = setCullEnabled,
            setCullFaceMode = setCullMode,
            drawOnce = { events += "draw:opaqueWall" },
        )
        drawGlesItemWithCullPolicy(
            isTransparentPass = false,
            doubleSided = true,
            shadowState = state,
            setCullEnabled = setCullEnabled,
            setCullFaceMode = setCullMode,
            drawOnce = { events += "draw:opaqueFoliage" },
        )

        assertEquals(
            listOf(
                "draw:opaqueWall",
                "cull:off",
                "draw:opaqueFoliage",
            ),
            events,
        )
        assertFalse(state.isCullFaceEnabled)
        assertFalse(state.shouldRestoreCullFaceMode())
        assertTrue(state.shouldRestoreCullFace())
        assertTrue(state.isCullFaceEnabled)
    }

    @Test
    fun es3LitShadersPremultiplyDiffuseEmissiveGlowAndFogWhilePreservingSpecularAndIbl() {
        val litPrograms = listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)
        for (id in litPrograms) {
            val fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertTrue("$id ES3 must declare uPremulAlpha", "uniform float uPremulAlpha;" in fs)
            assertTrue("$id ES3 must flip back-face normals via gl_FrontFacing", "if (!gl_FrontFacing) geomN = -geomN;" in fs)

            // F0 must be computed from un-premultiplied albedoLin before pbrPremulScale scales albedoLin.
            val f0Idx = fs.indexOf("vec3 F0 = mix(dielectricF0, albedoLin, metallic);")
            val premulIdx = fs.indexOf("float pbrPremulScale = (uPremulAlpha > 0.5 && uToneMapEnabled <= 0.5) ? base.a : 1.0;")
            val albedoScaleIdx = fs.indexOf("albedoLin *= pbrPremulScale;")
            val emissiveScaleIdx = fs.indexOf("emissive *= pbrPremulScale;")
            val directIdx = fs.indexOf("vec3 direct = evalPbrLightF0(")
            assertTrue("$id ES3 must compute F0 before premultiplying albedoLin", f0Idx in 0 until premulIdx)
            assertTrue("$id ES3 must premultiply albedoLin before direct lighting", albedoScaleIdx in premulIdx until directIdx)
            assertTrue("$id ES3 must premultiply emissive before direct lighting", emissiveScaleIdx in premulIdx until directIdx)

            // Fog in-scatter uses gFogInscatterAlpha so low-alpha PBR glass does not produce white fog slabs.
            assertTrue(
                "$id ES3 must scale air fogTint by gFogInscatterAlpha",
                "vec3 fogTint = mix(fogLin, fogInscatterLin, sunScatter) * gFogInscatterAlpha;" in fs,
            )
            assertTrue(
                "$id ES3 must scale water fog in-scatter by gFogInscatterAlpha",
                "return color * D + waterFogRgb * (L * gFogInscatterAlpha);" in fs,
            )

            // Non-PBR ES3 branch sets gFogInscatterAlpha = 1.0 and premultiplies final outCol by base.a;
            // direct tone-mapped PBR also defers premultiplication until after linearToSrgb(acesFilm(outCol)).
            assertTrue("$id ES3 non-PBR branch must reset gFogInscatterAlpha = 1.0", "gFogInscatterAlpha = 1.0;" in fs)
            assertTrue(
                "$id ES3 must premultiply non-PBR and direct tone-mapped PBR outCol without double-multiplying HDR PBR",
                "if (uPremulAlpha > 0.5 && (uPbrParams.z <= 0.5 || uToneMapEnabled > 0.5)) outCol *= base.a;" in fs,
            )
        }

        // Instanced ES3 PRIM_LIT inherits the same premultiplied fragment shader.
        val instancedLitFs = requireNotNull(GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT)).fragmentSource
        assertTrue("Instanced PRIM_LIT must declare uPremulAlpha", "uniform float uPremulAlpha;" in instancedLitFs)
        assertTrue(
            "Instanced PRIM_LIT must gate linear pbrPremulScale on uToneMapEnabled <= 0.5",
            "float pbrPremulScale = (uPremulAlpha > 0.5 && uToneMapEnabled <= 0.5) ? base.a : 1.0;" in instancedLitFs,
        )
        assertTrue(
            "Instanced PRIM_LIT must premultiply non-PBR and direct tone-mapped PBR after sRGB encode",
            "if (uPremulAlpha > 0.5 && (uPbrParams.z <= 0.5 || uToneMapEnabled > 0.5)) outCol *= base.a;" in instancedLitFs,
        )
    }

    @Test
    fun es2LitPrimUnlitAndAvatarSilhouettePremultiplyOutputRgbDuringTransparentPasses() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertTrue("$id ES2 must declare uPremulAlpha", "uniform float uPremulAlpha;" in es2Fs)
            assertTrue("$id ES2 must keep gl_FrontFacing normal flip", "if (!gl_FrontFacing) n = -n;" in es2Fs)
            assertTrue("$id ES2 must premultiply outCol by base.a", "if (uPremulAlpha > 0.5) outCol *= base.a;" in es2Fs)
        }

        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val unlitFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_UNLIT, useEs3 = useEs3).fragmentSource
            assertTrue("PRIM_UNLIT $label must declare uPremulAlpha", "uniform float uPremulAlpha;" in unlitFs)
            assertTrue("PRIM_UNLIT $label must premultiply col by base.a", "if (uPremulAlpha > 0.5) col *= base.a;" in unlitFs)

            val silFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.AVATAR_SILHOUETTE, useEs3 = useEs3).fragmentSource
            assertTrue("AVATAR_SILHOUETTE $label must declare uPremulAlpha", "uniform float uPremulAlpha;" in silFs)
            assertTrue(
                "AVATAR_SILHOUETTE $label lightweight path must premultiply flatRgb by flatAlpha",
                "if (uPremulAlpha > 0.5) flatRgb *= flatAlpha;" in silFs,
            )
            assertTrue(
                "AVATAR_SILHOUETTE $label full path must premultiply rgb by alpha",
                "if (uPremulAlpha > 0.5) rgb *= alpha;" in silFs,
            )
        }

        val instancedUnlitFs = requireNotNull(GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_UNLIT)).fragmentSource
        assertTrue("Instanced PRIM_UNLIT must declare uPremulAlpha", "uniform float uPremulAlpha;" in instancedUnlitFs)
    }
}
