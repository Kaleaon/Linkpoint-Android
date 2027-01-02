package app.linkpoint.viewer.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawContext
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.DrawTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

class LiquidGlassShaderContractTest {

    private fun resolveSkinContractsFile(): File {
        val candidates = listOf(
            File("src/main/design-tokens/skin-contracts.v1.json"),
            File("app/src/main/design-tokens/skin-contracts.v1.json"),
            File("../app/src/main/design-tokens/skin-contracts.v1.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate skin-contracts.v1.json from ${File(".").absolutePath}")
    }

    @Test
    fun refractiveGlassAgslDeclaresAsymmetricCornerUniformsAndSmoothedRim() {
        val agsl = LiquidGlassShaderSources.REFRACTIVE_GLASS_AGSL
        assertTrue(
            "REFRACTIVE_GLASS_AGSL must keep uCornerRadius uniform for contract compatibility",
            agsl.contains("uniform float uCornerRadius;"),
        )
        assertTrue(
            "REFRACTIVE_GLASS_AGSL must declare uBottomCornerRadius uniform for docked sheets",
            agsl.contains("uniform float uBottomCornerRadius;"),
        )
        assertTrue(
            "REFRACTIVE_GLASS_AGSL must declare uCornerRadii uniform for per-corner SDF radii",
            agsl.contains("uniform float4 uCornerRadii;"),
        )
        assertTrue(
            "REFRACTIVE_GLASS_AGSL must select left vs right radius by p.x before sdRoundBox",
            agsl.contains("float rTop = (p.x < 0.0) ? rTopLeft : rTopRight;") &&
                agsl.contains("float rBottom = (p.x < 0.0) ? rBottomLeft : rBottomRight;"),
        )
        assertTrue(
            "REFRACTIVE_GLASS_AGSL must select top vs bottom radius by p.y before sdRoundBox",
            agsl.contains("float r = (p.y < 0.0) ? rTop : rBottom;"),
        )
        assertTrue(
            "REFRACTIVE_GLASS_AGSL must smooth Fresnel rim width across p.x and p.y",
            agsl.contains("smoothstep(-14.0, 14.0, p.x)") &&
                agsl.contains("smoothstep(-14.0, 14.0, p.y)"),
        )
        assertTrue(
            "REFRACTIVE_GLASS_AGSL must return premultiplied RGBA matching Skia SRC_OVER rules",
            agsl.contains("return half4(clamp(rgb, 0.0, 1.0) * alpha, alpha);"),
        )
        assertFalse(
            "REFRACTIVE_GLASS_AGSL must not return unpremultiplied RGBA",
            agsl.contains("return half4(clamp(rgb, 0.0, 1.0), alpha);"),
        )
    }

    @Test
    fun skinContractsDocumentsTopAndBottomCornerRadiusBounds() {
        val root = Json.parseToJsonElement(resolveSkinContractsFile().readText(Charsets.UTF_8)).jsonObject
        val uniforms = root
            .getValue("shaders").jsonObject
            .getValue("REFRACTIVE_GLASS_AGSL").jsonObject
            .getValue("uniforms").jsonArray
            .associateBy { it.jsonObject.getValue("name").jsonPrimitive.content }

        for (uniformName in listOf("uCornerRadius", "uBottomCornerRadius")) {
            val uniform = uniforms[uniformName]?.jsonObject
            assertNotNull("skin-contracts.v1.json must declare $uniformName", uniform)
            assertEquals("float", uniform!!.getValue("glslType").jsonPrimitive.content)
            assertEquals("px", uniform.getValue("unit").jsonPrimitive.content)
            assertEquals(0, uniform.getValue("min").jsonPrimitive.int)
            assertTrue(
                "skin-contracts.v1.json $uniformName max must be positive",
                uniform.getValue("max").jsonPrimitive.int > 0,
            )
        }

        val cornerRadii = uniforms["uCornerRadii"]?.jsonObject
        assertNotNull("skin-contracts.v1.json must declare uCornerRadii", cornerRadii)
        assertEquals("float4", cornerRadii!!.getValue("glslType").jsonPrimitive.content)
        assertEquals("px", cornerRadii.getValue("unit").jsonPrimitive.content)
        assertEquals(
            listOf(0, 0, 0, 0),
            cornerRadii.getValue("min").jsonArray.map { it.jsonPrimitive.int },
        )
        val cornerRadiiMax = cornerRadii.getValue("max").jsonArray.map { it.jsonPrimitive.int }
        assertEquals(4, cornerRadiiMax.size)
        assertTrue(
            "skin-contracts.v1.json uCornerRadii max values must all be positive",
            cornerRadiiMax.all { it > 0 },
        )
    }

    @Test
    fun surfaceCornerRadiiMirrorsPhysicalCornersBetweenLtrAndRtl() {
        val leadingSideSheet = SurfaceCornerRadii(
            topStart = 22.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 22.dp,
        )
        assertEquals(22.dp, leadingSideSheet.topLeft(LayoutDirection.Ltr))
        assertEquals(0.dp, leadingSideSheet.topRight(LayoutDirection.Ltr))
        assertEquals(0.dp, leadingSideSheet.bottomRight(LayoutDirection.Ltr))
        assertEquals(22.dp, leadingSideSheet.bottomLeft(LayoutDirection.Ltr))

        assertEquals(0.dp, leadingSideSheet.topLeft(LayoutDirection.Rtl))
        assertEquals(22.dp, leadingSideSheet.topRight(LayoutDirection.Rtl))
        assertEquals(22.dp, leadingSideSheet.bottomRight(LayoutDirection.Rtl))
        assertEquals(0.dp, leadingSideSheet.bottomLeft(LayoutDirection.Rtl))

        val cache = LiquidGlassDrawCache()
        assertNull(
            "Uniform four-corner radii must return null asymmetric path",
            cache.asymmetricPath(
                size = Size(400f, 200f),
                cornerRadii = SurfaceCornerRadii.all(22.dp),
                layoutDirection = LayoutDirection.Ltr,
                density = Density(1f),
            ),
        )
    }

    @Test
    fun clampLiquidGlassCornerRadiusPxCapsRadiiAtHalfMinDimension() {
        // 999.dp at 3x density (~2997px) on a 48dp-tall (144px) pill chat bar or HUD chip
        val pillRadiusPx = 999f * 3f
        assertEquals(
            72f,
            clampLiquidGlassCornerRadiusPx(radiusPx = pillRadiusPx, widthPx = 1080f, heightPx = 144f),
            0.0001f,
        )

        // Tall surface where min(w, h) * 0.5f > 128f clamps to half the shortest side
        assertEquals(
            300f,
            clampLiquidGlassCornerRadiusPx(radiusPx = pillRadiusPx, widthPx = 1080f, heightPx = 600f),
            0.0001f,
        )

        // Circular overlays above 128px (e.g. WorldRadialPieMenu and VirtualTouchJoystick) keep full circular radii
        assertEquals(
            324f,
            clampLiquidGlassCornerRadiusPx(radiusPx = 324f, widthPx = 648f, heightPx = 648f),
            0.0001f,
        )
        assertEquals(
            432f,
            clampLiquidGlassCornerRadiusPx(radiusPx = 432f, widthPx = 864f, heightPx = 864f),
            0.0001f,
        )
        assertEquals(
            187.68f,
            clampLiquidGlassCornerRadiusPx(radiusPx = 187.68f, widthPx = 375.36f, heightPx = 375.36f),
            0.0001f,
        )

        // Normal corner radius within half-dimension bound is preserved
        assertEquals(
            44f,
            clampLiquidGlassCornerRadiusPx(radiusPx = 44f, widthPx = 600f, heightPx = 300f),
            0.0001f,
        )

        // Docked flat-bottom sheet corner radius of 0px stays 0px
        assertEquals(
            0f,
            clampLiquidGlassCornerRadiusPx(radiusPx = 0f, widthPx = 1080f, heightPx = 500f),
            0.0001f,
        )
    }

    @Test
    fun clampLiquidGlassCornerRadiusPxHandlesZeroNegativeAndNonFiniteInputsSafely() {
        val zeroDims = clampLiquidGlassCornerRadiusPx(radiusPx = 24f, widthPx = 0f, heightPx = 0f)
        assertFalse("Zero dimensions must not produce NaN", zeroDims.isNaN())
        assertEquals(0.5f, zeroDims, 0.0001f)

        val negativeDims = clampLiquidGlassCornerRadiusPx(radiusPx = 24f, widthPx = -50f, heightPx = 200f)
        assertFalse("Negative dimensions must not produce NaN", negativeDims.isNaN())
        assertEquals(0.5f, negativeDims, 0.0001f)

        val negativeRadius = clampLiquidGlassCornerRadiusPx(radiusPx = -12f, widthPx = 400f, heightPx = 200f)
        assertEquals(0f, negativeRadius, 0.0001f)

        val nanRadius = clampLiquidGlassCornerRadiusPx(radiusPx = Float.NaN, widthPx = 400f, heightPx = 200f)
        assertEquals(0f, nanRadius, 0.0001f)

        val nanDims = clampLiquidGlassCornerRadiusPx(radiusPx = 24f, widthPx = Float.NaN, heightPx = Float.NaN)
        assertFalse("NaN dimensions must not produce NaN", nanDims.isNaN())
        assertEquals(0.5f, nanDims, 0.0001f)
    }

    @Test
    fun liquidGlassDrawCacheReusesStrokeAndInvalidatesOnDensityChange() {
        val cache = LiquidGlassDrawCache()
        val first = cache.rimStroke(strokeWidthPx = 2.75f)
        val second = cache.rimStroke(strokeWidthPx = 2.75f)
        assertSame("Repeated draws at same density must reuse Stroke instance", first, second)

        val afterDensityChange = cache.rimStroke(strokeWidthPx = 3.0f)
        assertNotSame("Density change must invalidate cached Stroke", first, afterDensityChange)
        assertEquals(3.0f, afterDensityChange.width, 0.0001f)
    }

    @Test
    fun liquidGlassDrawCacheReusesShaderBrushUntilShaderInstanceChanges() {
        val cache = LiquidGlassDrawCache()
        val shaderA = Any()
        val shaderB = Any()
        var creations = 0

        val brushA1 = cache.shaderBrush(shaderKey = shaderA) {
            creations += 1
            SolidColor(Color.White)
        }
        val brushA2 = cache.shaderBrush(shaderKey = shaderA) {
            creations += 1
            SolidColor(Color.White)
        }
        assertSame("Repeated draws for the same shader must reuse Brush instance", brushA1, brushA2)
        assertEquals(1, creations)

        val brushB = cache.shaderBrush(shaderKey = shaderB) {
            creations += 1
            SolidColor(Color.Black)
        }
        assertNotSame("New shader instance must allocate a new Brush", brushA1, brushB)
        assertEquals(2, creations)
    }

    @Test
    fun liquidGlassDrawCacheCachesBorderContrastUntilThemeColorsChange() {
        val cache = LiquidGlassDrawCache()
        val outlineA = Color(0.5f, 0.5f, 0.5f, 1f)
        val surfaceA = Color(0.12f, 0.14f, 0.18f, 0.85f)
        val outlineB = Color(0.6f, 0.6f, 0.65f, 1f)
        val surfaceB = Color(0.92f, 0.94f, 0.96f, 0.85f)
        var contrastCalls = 0

        val compute: (Color, Color) -> Color = { fg, bg ->
            contrastCalls += 1
            ColorContrast.ensureMinContrast(fg = fg, bg = bg, minRatio = ColorContrast.WCAG_AA_CHROME)
        }

        val first = cache.resolvedBorderColor(
            explicitBorderColor = null,
            outlineVariant = outlineA,
            surfaceContainerHigh = surfaceA,
            computeContrast = compute,
        )
        val second = cache.resolvedBorderColor(
            explicitBorderColor = null,
            outlineVariant = outlineA,
            surfaceContainerHigh = surfaceA,
            computeContrast = compute,
        )
        assertEquals(first, second)
        assertEquals("Contrast calculation must be cached across repeated draws", 1, contrastCalls)

        // Low-contrast explicit borderColor is clamped to >= 3.0:1 and cached across steady-state draws
        val lowContrastExplicit = Color(0.14f, 0.16f, 0.20f, 1f)
        val explicitResult = cache.resolvedBorderColor(
            explicitBorderColor = lowContrastExplicit,
            outlineVariant = outlineA,
            surfaceContainerHigh = surfaceA,
            computeContrast = compute,
        )
        val explicitResultCached = cache.resolvedBorderColor(
            explicitBorderColor = lowContrastExplicit,
            outlineVariant = outlineA,
            surfaceContainerHigh = surfaceA,
            computeContrast = compute,
        )
        assertEquals(explicitResult, explicitResultCached)
        assertEquals("Clamped explicit border must be cached across repeated draws", 2, contrastCalls)
        assertTrue(
            "Explicit low-contrast border must be clamped to >= 3.0:1 against surfaceContainerHigh",
            ColorContrast.contrastRatio(explicitResult, surfaceA.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
        )

        // Changing explicitBorderColor invalidates cached contrast
        val differentExplicit = Color(0.18f, 0.20f, 0.24f, 1f)
        val afterExplicitChange = cache.resolvedBorderColor(
            explicitBorderColor = differentExplicit,
            outlineVariant = outlineA,
            surfaceContainerHigh = surfaceA,
            computeContrast = compute,
        )
        assertEquals(3, contrastCalls)
        assertTrue(
            "Changed explicit border must satisfy WCAG AA chrome ratio",
            ColorContrast.contrastRatio(afterExplicitChange, surfaceA.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
        )

        // Changing minChromeContrast invalidates cached contrast
        val highContrastFloor = ColorContrast.chromeFloor(highContrast = true)
        val afterFloorChange = cache.resolvedBorderColor(
            explicitBorderColor = differentExplicit,
            outlineVariant = outlineA,
            surfaceContainerHigh = surfaceA,
            minChromeContrast = highContrastFloor,
            computeContrast = { fg, bg ->
                contrastCalls += 1
                ColorContrast.ensureMinContrast(fg = fg, bg = bg, minRatio = highContrastFloor)
            },
        )
        assertEquals(4, contrastCalls)
        assertTrue(
            "Changed minChromeContrast must clamp explicit border to >= 4.5:1",
            ColorContrast.contrastRatio(afterFloorChange, surfaceA.copy(alpha = 1f)) >= highContrastFloor,
        )

        // Changing outlineVariant invalidates cached contrast
        val afterOutlineChange = cache.resolvedBorderColor(
            explicitBorderColor = null,
            outlineVariant = outlineB,
            surfaceContainerHigh = surfaceA,
            computeContrast = compute,
        )
        assertEquals(5, contrastCalls)
        assertTrue(
            "Cached contrast result must satisfy WCAG AA chrome ratio",
            ColorContrast.contrastRatio(afterOutlineChange, surfaceA.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
        )

        // Changing surfaceContainerHigh invalidates cached contrast
        val afterSurfaceChange = cache.resolvedBorderColor(
            explicitBorderColor = null,
            outlineVariant = outlineB,
            surfaceContainerHigh = surfaceB,
            computeContrast = compute,
        )
        assertEquals(6, contrastCalls)
        assertTrue(
            "Cached contrast result after surface change must satisfy WCAG AA chrome ratio",
            ColorContrast.contrastRatio(afterSurfaceChange, surfaceB.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME,
        )
    }

    @Test
    fun liquidGlassDrawCacheReusesFallbackBrushesAndAsymmetricPath() {
        val cache = LiquidGlassDrawCache()
        val tint = Color(0.1f, 0.15f, 0.2f, 0.8f)
        val highlight = Color(0.9f, 0.95f, 1f, 1f)

        val fill1 = cache.fallbackFillBrush(tint)
        val fill2 = cache.fallbackFillBrush(tint)
        assertSame(fill1, fill2)

        val cap1 = cache.specularCapBrush(highlight, isLight = false)
        val cap2 = cache.specularCapBrush(highlight, isLight = false)
        assertSame(cap1, cap2)

        val capLight = cache.specularCapBrush(highlight, isLight = true)
        assertNotSame(cap1, capLight)

        assertNull(cache.asymmetricPath(size = Size(400f, 200f), topRadiusPx = 22f, bottomRadiusPx = 22f))
    }

    @Test
    fun liquidGlassDrawCacheCachesCompositeEnvelopeBorderContrastUntilInputsChange() {
        val cache = LiquidGlassDrawCache()
        val outline = Color(0.5f, 0.5f, 0.5f, 1f)
        val opaqueSurface = Color(0.12f, 0.14f, 0.18f, 1f)
        val tintA = Color(0.12f, 0.14f, 0.18f, 0.82f)
        val tintB = Color(0.20f, 0.24f, 0.30f, 0.82f)
        val highlight = Color(0.95f, 0.97f, 1f, 1f)
        var contrastCalls = 0

        val compute: () -> Color = {
            contrastCalls += 1
            ColorContrast.ensureMinContrastAgainstAll(
                fg = outline,
                backgrounds = listOf(opaqueSurface, tintA.copy(alpha = 1f)) +
                    ColorContrast.liquidGlassCompositeEnvelope(
                        tint = tintA,
                        highlight = highlight,
                        isLight = false,
                        refractionStrength = 1.0f,
                    ),
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
        }

        val first = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = null,
            outlineVariant = outline,
            opaqueSurfaceColor = opaqueSurface,
            tint = tintA,
            highlight = highlight,
            isLight = false,
            refractionStrength = 1.0f,
            computeContrast = compute,
        )
        val second = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = null,
            outlineVariant = outline,
            opaqueSurfaceColor = opaqueSurface,
            tint = tintA,
            highlight = highlight,
            isLight = false,
            refractionStrength = 1.0f,
            computeContrast = compute,
        )
        assertEquals(first, second)
        assertEquals("Composite envelope contrast must be cached across repeated draws", 1, contrastCalls)

        // Changing tint invalidates cached contrast
        val afterTintChange = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = null,
            outlineVariant = outline,
            opaqueSurfaceColor = opaqueSurface,
            tint = tintB,
            highlight = highlight,
            isLight = false,
            refractionStrength = 1.0f,
            computeContrast = compute,
        )
        assertEquals(2, contrastCalls)
        assertTrue(afterTintChange != Color.Unspecified)

        // Changing refractionStrength invalidates cached contrast
        val afterRefractionChange = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = null,
            outlineVariant = outline,
            opaqueSurfaceColor = opaqueSurface,
            tint = tintB,
            highlight = highlight,
            isLight = false,
            refractionStrength = 0.5f,
            computeContrast = compute,
        )
        assertEquals(3, contrastCalls)
        assertTrue(afterRefractionChange != Color.Unspecified)
    }

    @Test
    fun liquidGlassDrawCacheClampsAndCachesExplicitBorderColor() {
        val cache = LiquidGlassDrawCache()
        val opaqueSurface = Color(0.10f, 0.12f, 0.16f, 1f)
        val tint = ColorContrast.resolveLiquidGlassTint(
            baseTint = opaqueSurface,
            alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
            highlight = Color.White,
            isLight = false,
            refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
        )
        val lowContrastExplicit = Color(0.14f, 0.16f, 0.20f, 1f)
        val clamped = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = lowContrastExplicit,
            outlineVariant = Color.White,
            opaqueSurfaceColor = opaqueSurface,
            tint = tint,
            highlight = Color.White,
            isLight = false,
            refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
        )
        val envelope = listOf(opaqueSurface, tint.copy(alpha = 1f)) +
            ColorContrast.liquidGlassCompositeEnvelope(
                tint = tint,
                highlight = Color.White,
                isLight = false,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
            )
        assertTrue(
            "Explicit low-contrast border must be clamped to >= 3.0:1 across frosted envelope",
            envelope.all { bg -> ColorContrast.contrastRatio(clamped, bg) >= ColorContrast.WCAG_AA_CHROME },
        )

        var computeCalls = 0
        val cachedCache = LiquidGlassDrawCache()
        val first = cachedCache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = lowContrastExplicit,
            outlineVariant = Color.White,
            opaqueSurfaceColor = opaqueSurface,
            tint = tint,
            highlight = Color.White,
            isLight = false,
            refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
            computeContrast = {
                computeCalls += 1
                clamped
            },
        )
        val second = cachedCache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = lowContrastExplicit,
            outlineVariant = Color.White,
            opaqueSurfaceColor = opaqueSurface,
            tint = tint,
            highlight = Color.White,
            isLight = false,
            refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
            computeContrast = {
                computeCalls += 1
                clamped
            },
        )
        assertEquals(first, second)
        assertEquals("Clamped explicit border must be cached across steady-state draws", 1, computeCalls)

        val differentExplicit = Color(0.25f, 0.28f, 0.35f, 1f)
        val afterExplicitChange = cachedCache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = differentExplicit,
            outlineVariant = Color.White,
            opaqueSurfaceColor = opaqueSurface,
            tint = tint,
            highlight = Color.White,
            isLight = false,
            refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
            computeContrast = {
                computeCalls += 1
                differentExplicit
            },
        )
        assertEquals(differentExplicit, afterExplicitChange)
        assertEquals("Changing explicitBorderColor must invalidate cached border contrast", 2, computeCalls)
    }

    @Test
    fun liquidGlassDrawCacheCachesResolvedTintAndInvalidatesOnAnyInputChange() {
        val cache = LiquidGlassDrawCache()
        val baseTintA = Color(0.20f, 0.25f, 0.35f, 1f)
        val baseTintB = Color(0.14f, 0.18f, 0.26f, 1f)
        val overlayColorA = Color(0.30f, 0.50f, 0.80f, 1f)
        val overlayColorB = Color(0.75f, 0.35f, 0.45f, 1f)
        val highlightA = Color(0.95f, 0.97f, 1f, 1f)
        val highlightB = Color(0.85f, 0.90f, 0.98f, 1f)
        var computeCalls = 0

        fun resolve(
            baseTint: Color = baseTintA,
            paletteOverlayEnabled: Boolean = false,
            overlayColor: Color = overlayColorA,
            overlayOpacity: Float = 0.20f,
            overlayBlendMode: String? = "screen",
            alpha: Float = 0.78f,
            highlight: Color = highlightA,
            isLight: Boolean = false,
            refractionStrength: Float = 1.0f,
        ): Color = cache.resolvedLiquidGlassTint(
            baseTint = baseTint,
            paletteOverlayEnabled = paletteOverlayEnabled,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
            alpha = alpha,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
            computeTint = {
                computeCalls += 1
                val raw = if (paletteOverlayEnabled) {
                    applyLiquidGlassOverlayTint(
                        tint = baseTint,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                    )
                } else {
                    baseTint
                }
                ColorContrast.resolveLiquidGlassTint(
                    baseTint = raw,
                    alpha = alpha,
                    highlight = highlight,
                    isLight = isLight,
                    refractionStrength = refractionStrength,
                )
            },
        )

        val first = resolve()
        val second = resolve()
        assertEquals(first, second)
        assertEquals("Resolved tint must be cached across repeated steady-state draws", 1, computeCalls)

        // 1. baseTint change
        val afterBaseTint = resolve(baseTint = baseTintB)
        assertEquals(2, computeCalls)
        assertEquals(afterBaseTint, resolve(baseTint = baseTintB))
        assertEquals(2, computeCalls)

        // 2. paletteOverlayEnabled change
        val afterOverlayEnabled = resolve(baseTint = baseTintB, paletteOverlayEnabled = true)
        assertEquals(3, computeCalls)
        assertEquals(afterOverlayEnabled, resolve(baseTint = baseTintB, paletteOverlayEnabled = true))
        assertEquals(3, computeCalls)

        // 3. overlayColor change
        val afterOverlayColor = resolve(
            baseTint = baseTintB,
            paletteOverlayEnabled = true,
            overlayColor = overlayColorB,
        )
        assertEquals(4, computeCalls)
        assertTrue(afterOverlayColor != Color.Unspecified)

        // 4. overlayOpacity change
        val afterOverlayOpacity = resolve(
            baseTint = baseTintB,
            paletteOverlayEnabled = true,
            overlayColor = overlayColorB,
            overlayOpacity = 0.35f,
        )
        assertEquals(5, computeCalls)
        assertTrue(afterOverlayOpacity != Color.Unspecified)

        // 5. overlayBlendMode change
        val afterBlendMode = resolve(
            baseTint = baseTintB,
            paletteOverlayEnabled = true,
            overlayColor = overlayColorB,
            overlayOpacity = 0.35f,
            overlayBlendMode = "multiply",
        )
        assertEquals(6, computeCalls)
        assertTrue(afterBlendMode != Color.Unspecified)

        // 6. alpha change
        val afterAlpha = resolve(
            baseTint = baseTintB,
            paletteOverlayEnabled = true,
            overlayColor = overlayColorB,
            overlayOpacity = 0.35f,
            overlayBlendMode = "multiply",
            alpha = 0.86f,
        )
        assertEquals(7, computeCalls)
        assertTrue(afterAlpha != Color.Unspecified)

        // 7. highlight change
        val afterHighlight = resolve(
            baseTint = baseTintB,
            paletteOverlayEnabled = true,
            overlayColor = overlayColorB,
            overlayOpacity = 0.35f,
            overlayBlendMode = "multiply",
            alpha = 0.86f,
            highlight = highlightB,
        )
        assertEquals(8, computeCalls)
        assertTrue(afterHighlight != Color.Unspecified)

        // 8. isLight change
        val afterIsLight = resolve(
            baseTint = baseTintB,
            paletteOverlayEnabled = true,
            overlayColor = overlayColorB,
            overlayOpacity = 0.35f,
            overlayBlendMode = "multiply",
            alpha = 0.86f,
            highlight = highlightB,
            isLight = true,
        )
        assertEquals(9, computeCalls)
        assertTrue(afterIsLight != Color.Unspecified)

        // 9. refractionStrength change
        val afterRefraction = resolve(
            baseTint = baseTintB,
            paletteOverlayEnabled = true,
            overlayColor = overlayColorB,
            overlayOpacity = 0.35f,
            overlayBlendMode = "multiply",
            alpha = 0.86f,
            highlight = highlightB,
            isLight = true,
            refractionStrength = 0.5f,
        )
        assertEquals(10, computeCalls)
        assertTrue(afterRefraction != Color.Unspecified)

        // Default computeTint matches uncached applyLiquidGlassOverlayTint + ColorContrast.resolveLiquidGlassTint
        val defaultCache = LiquidGlassDrawCache()
        val expectedDirect = ColorContrast.resolveLiquidGlassTint(
            baseTint = applyLiquidGlassOverlayTint(
                tint = baseTintA,
                overlayColor = overlayColorA,
                overlayOpacity = 0.25f,
                overlayBlendMode = "screen",
            ),
            alpha = 0.78f,
            highlight = highlightA,
            isLight = false,
            refractionStrength = 1.0f,
        )
        val cachedDefault = defaultCache.resolvedLiquidGlassTint(
            baseTint = baseTintA,
            paletteOverlayEnabled = true,
            overlayColor = overlayColorA,
            overlayOpacity = 0.25f,
            overlayBlendMode = "screen",
            alpha = 0.78f,
            highlight = highlightA,
            isLight = false,
            refractionStrength = 1.0f,
        )
        assertEquals(expectedDirect, cachedDefault)
    }

    @Test
    fun resolveFrutigerAeroGlossWeightsClampsSpecularEnforcesOpaqueFallbackAndRimContrast() {
        val darkBase = Color(0.08f, 0.10f, 0.14f, 0.84f)
        val lightBase = Color(0.92f, 0.95f, 0.98f, 0.84f)
        val accent = Color(0.18f, 0.56f, 0.88f, 1f)

        val darkGlass = resolveFrutigerAeroGlossWeights(
            base = darkBase,
            accent = accent,
            glassEnabled = true,
        )
        assertEquals(darkBase.alpha, darkGlass.effectiveBase.alpha, 0.0001f)
        assertEquals(
            ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(darkGlass.effectiveBase)),
            darkGlass.upperPeak,
            0.0001f,
        )
        assertEquals(
            darkGlass.upperPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO,
            darkGlass.upperFloor,
            0.0001f,
        )
        assertEquals(
            ColorContrast.aeroGlossBottomPeak(ColorContrast.relativeLuminance(darkGlass.effectiveBase)),
            darkGlass.bottomPeak,
            0.0001f,
        )
        val darkEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
            base = darkGlass.effectiveBase,
            highlight = ColorContrast.WHITE,
            alpha = darkGlass.effectiveBase.alpha,
        )
        assertTrue(
            "Dark Aero outer rim must meet WCAG AA chrome contrast >= 3.0:1 across aeroGlossCompositeEnvelope",
            darkEnvelope.all {
                ColorContrast.contrastRatio(darkGlass.outerRimColor, it) >= ColorContrast.WCAG_AA_CHROME - 0.01
            },
        )

        val darkOpaque = resolveFrutigerAeroGlossWeights(
            base = darkBase,
            accent = accent,
            glassEnabled = false,
        )
        assertEquals(1f, darkOpaque.effectiveBase.alpha, 0.0001f)

        val lightOpaque = resolveFrutigerAeroGlossWeights(
            base = lightBase,
            accent = accent,
            glassEnabled = false,
        )
        assertEquals(1f, lightOpaque.effectiveBase.alpha, 0.0001f)
        assertTrue(
            "Light Aero outer rim must meet WCAG AA chrome contrast >= 3.0:1",
            ColorContrast.contrastRatio(lightOpaque.outerRimColor, lightBase.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_CHROME - 0.01,
        )
        assertTrue(
            "Reduced-transparency opaque fallback (glassEnabled=false, highContrast=false) must retain specular gloss weights",
            darkOpaque.upperPeak > 0f && darkOpaque.upperFloor > 0f && darkOpaque.bottomPeak > 0f,
        )
    }

    @Test
    fun resolveFrutigerAeroGlossWeightsHighContrastSuppressesGlossAndEnforces45RimAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val accent = resolveFrutigerAeroGlossColors(cs, extra).accent
            val surfaces = listOf(
                "surfaceContainerHigh" to cs.surfaceContainerHigh.copy(alpha = 0.88f),
                "primaryContainer" to cs.primaryContainer.copy(alpha = 0.86f),
                "primary" to cs.primary.copy(alpha = 0.96f),
            )
            for ((surfaceName, base) in surfaces) {
                for (glassEnabled in listOf(true, false)) {
                    val hcWeights = resolveFrutigerAeroGlossWeights(
                        base = base,
                        accent = accent,
                        glassEnabled = glassEnabled,
                        minRimRatio = ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                        highContrast = true,
                    )
                    val tag = "${palette.key}.$surfaceName(glass=$glassEnabled,hc=true)"
                    if (hcWeights.effectiveBase.alpha != 1f) {
                        failures += "$tag effectiveBase.alpha=${hcWeights.effectiveBase.alpha} != 1f"
                    }
                    if (hcWeights.upperPeak != 0f || hcWeights.upperFloor != 0f || hcWeights.bottomPeak != 0f) {
                        failures += "$tag gloss weights must be zero in high contrast (got ${hcWeights.upperPeak}, ${hcWeights.upperFloor}, ${hcWeights.bottomPeak})"
                    }
                    val rimRatio = ColorContrast.contrastRatio(hcWeights.outerRimColor, hcWeights.effectiveBase)
                    if (rimRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - 0.01) {
                        failures += "$tag outerRimColor ratio ${"%.2f".format(rimRatio)}:1 < 4.5:1"
                    }
                }
            }
        }

        assertTrue(
            "High-contrast Aero gloss weight failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveFrutigerAeroGlossWeightsStandardModeEnforcesCompositeEnvelopeRimAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val gloss = resolveFrutigerAeroGlossColors(cs, extra)
            val surfaces = listOf(
                "rail" to cs.surfaceContainerHigh.copy(alpha = 0.86f),
                "topBarDock" to cs.surfaceContainerHigh.copy(alpha = 0.88f),
                "activeRailPill" to cs.primaryContainer.copy(alpha = 0.88f),
                "orbSelected" to cs.primary.copy(alpha = 0.96f),
                "orbUnselected" to cs.primaryContainer.copy(alpha = 0.90f),
            )
            for ((surfaceName, base) in surfaces) {
                for (glassEnabled in listOf(true, false)) {
                    val weights = resolveFrutigerAeroGlossWeights(
                        base = base,
                        accent = gloss.accent,
                        glassEnabled = glassEnabled,
                        minRimRatio = ColorContrast.WCAG_AA_CHROME,
                        highContrast = false,
                        highlight = gloss.highlight,
                    )
                    val envelope = ColorContrast.aeroGlossCompositeEnvelope(
                        base = weights.effectiveBase,
                        highlight = gloss.highlight,
                        alpha = weights.effectiveBase.alpha,
                    )
                    val minRatio = envelope.minOf { ColorContrast.contrastRatio(weights.outerRimColor, it) }
                    if (minRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                        failures += "${palette.key}.$surfaceName(glass=$glassEnabled) outerRim vs envelope ${"%.2f".format(minRatio)}:1 < 3.0:1"
                    }
                }
            }
        }

        assertTrue(
            "Standard-mode Aero gloss outer rim envelope failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun computeLiquidGlassInsetRimGeometryInsetsUniformBoundsAndClampsRadii() {
        // 1dp rim at 1x, 2x, and 3x density stays strictly inside [0, size]
        val at3x = computeLiquidGlassInsetRimGeometry(
            size = Size(300f, 120f),
            cornerRadius = CornerRadius(48f, 48f),
            strokeWidthPx = 3f,
        )
        assertEquals(Offset(1.5f, 1.5f), at3x.topLeft)
        assertEquals(Size(297f, 117f), at3x.size)
        assertEquals(CornerRadius(46.5f, 46.5f), at3x.cornerRadius)
        assertEquals(1.5f, at3x.insetPx, 0.0001f)
        // Outer edge of centered stroke equals container bounds exactly
        assertEquals(0f, at3x.topLeft.x - at3x.insetPx, 0.0001f)
        assertEquals(0f, at3x.topLeft.y - at3x.insetPx, 0.0001f)
        assertEquals(300f, at3x.topLeft.x + at3x.size.width + at3x.insetPx, 0.0001f)
        assertEquals(120f, at3x.topLeft.y + at3x.size.height + at3x.insetPx, 0.0001f)

        // Small corner radii clamp to >= 0f instead of becoming negative
        val clampedRadii = computeLiquidGlassInsetRimGeometry(
            size = Size(100f, 60f),
            cornerRadius = CornerRadius(0.5f, 0f),
            strokeWidthPx = 4f,
        )
        assertEquals(Offset(2f, 2f), clampedRadii.topLeft)
        assertEquals(Size(96f, 56f), clampedRadii.size)
        assertEquals(CornerRadius(0f, 0f), clampedRadii.cornerRadius)
        assertEquals(2f, clampedRadii.insetPx, 0.0001f)
    }

    @Test
    fun computeLiquidGlassInsetRimGeometrySupportsHighContrastTwoDpFallback() {
        val density = Density(3f)
        val hcWidthDp = resolveLiquidGlassFallbackRimWidth(
            rimWidth = 1.dp,
            controlBorderWidth = 1.dp,
            highContrast = true,
        )
        assertEquals(2.dp, hcWidthDp)

        val hcWiderControlDp = resolveLiquidGlassFallbackRimWidth(
            rimWidth = 1.dp,
            controlBorderWidth = 3.dp,
            highContrast = true,
        )
        assertEquals(3.dp, hcWiderControlDp)

        val standardWidthDp = resolveLiquidGlassFallbackRimWidth(
            rimWidth = 1.dp,
            controlBorderWidth = 2.dp,
            highContrast = false,
        )
        assertEquals(1.dp, standardWidthDp)

        val hcStrokePx = with(density) { hcWidthDp.toPx() }
        assertEquals(6f, hcStrokePx, 0.0001f)
        val hcInset = computeLiquidGlassInsetRimGeometry(
            size = Size(360f, 240f),
            cornerRadius = CornerRadius(66f, 66f),
            strokeWidthPx = hcStrokePx,
        )
        assertEquals(Offset(3f, 3f), hcInset.topLeft)
        assertEquals(Size(354f, 234f), hcInset.size)
        assertEquals(CornerRadius(63f, 63f), hcInset.cornerRadius)
        assertEquals(3f, hcInset.insetPx, 0.0001f)
    }

    @Test
    fun computeLiquidGlassInsetRimGeometryGuardsTinyAndDegenerateContainers() {
        val corner = CornerRadius(8f, 8f)

        // Width equals or is smaller than stroke width -> safe un-inset fallback
        val narrow = computeLiquidGlassInsetRimGeometry(
            size = Size(4f, 40f),
            cornerRadius = corner,
            strokeWidthPx = 4f,
        )
        assertEquals(Offset.Zero, narrow.topLeft)
        assertEquals(Size(4f, 40f), narrow.size)
        assertEquals(corner, narrow.cornerRadius)
        assertEquals(0f, narrow.insetPx, 0.0001f)

        // Height smaller than stroke width -> safe un-inset fallback
        val flat = computeLiquidGlassInsetRimGeometry(
            size = Size(40f, 2f),
            cornerRadius = corner,
            strokeWidthPx = 4f,
        )
        assertEquals(Offset.Zero, flat.topLeft)
        assertEquals(Size(40f, 2f), flat.size)
        assertEquals(corner, flat.cornerRadius)
        assertEquals(0f, flat.insetPx, 0.0001f)

        // Zero size, zero stroke, and NaN stroke -> no negative sizes or NaN
        val zeroSize = computeLiquidGlassInsetRimGeometry(
            size = Size.Zero,
            cornerRadius = corner,
            strokeWidthPx = 2f,
        )
        assertEquals(Offset.Zero, zeroSize.topLeft)
        assertEquals(Size.Zero, zeroSize.size)
        assertEquals(0f, zeroSize.insetPx, 0.0001f)

        val zeroStroke = computeLiquidGlassInsetRimGeometry(
            size = Size(100f, 100f),
            cornerRadius = corner,
            strokeWidthPx = 0f,
        )
        assertEquals(Offset.Zero, zeroStroke.topLeft)
        assertEquals(Size(100f, 100f), zeroStroke.size)
        assertEquals(0f, zeroStroke.insetPx, 0.0001f)

        val nanStroke = computeLiquidGlassInsetRimGeometry(
            size = Size(100f, 100f),
            cornerRadius = corner,
            strokeWidthPx = Float.NaN,
        )
        assertEquals(Offset.Zero, nanStroke.topLeft)
        assertEquals(Size(100f, 100f), nanStroke.size)
        assertEquals(0f, nanStroke.insetPx, 0.0001f)
    }

    @Test
    fun liquidGlassDrawCacheCachesAsymmetricRimPathIndependentlyAndInvalidatesOnKeyChanges() {
        val cache = LiquidGlassDrawCache()
        val size = Size(400f, 240f)
        val density = Density(2f)
        val sideSheetRadii = SurfaceCornerRadii(
            topStart = 22.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 22.dp,
        )

        // Uniform corners return null for inset rim path as well
        assertNull(
            "Uniform corners must return null asymmetricRimPath",
            cache.asymmetricRimPath(
                size = size,
                cornerRadii = SurfaceCornerRadii.all(22.dp),
                layoutDirection = LayoutDirection.Ltr,
                density = density,
                insetPx = 1f,
            ),
        )

        // Fill path and inset rim path coexist in separate cache slots without evicting each other
        val fillLtr1 = cache.asymmetricPath(
            size = size,
            cornerRadii = sideSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
        )
        val rimLtr1 = cache.asymmetricRimPath(
            size = size,
            cornerRadii = sideSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
            insetPx = 1f,
        )
        assertNotNull(fillLtr1)
        assertNotNull(rimLtr1)
        assertNotSame("Fill and inset rim paths must be distinct Path instances", fillLtr1, rimLtr1)

        val fillLtr2 = cache.asymmetricPath(
            size = size,
            cornerRadii = sideSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
        )
        val rimLtr2 = cache.asymmetricRimPath(
            size = size,
            cornerRadii = sideSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
            insetPx = 1f,
        )
        assertSame("Steady-state redraw must reuse fill Path without allocation", fillLtr1, fillLtr2)
        assertSame("Steady-state redraw must reuse inset rim Path without allocation", rimLtr1, rimLtr2)

        // High-Contrast 2dp inset change invalidates rim path without invalidating fill path
        val rimHighContrast = cache.asymmetricRimPath(
            size = size,
            cornerRadii = sideSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
            insetPx = 2f,
        )
        assertNotNull(rimHighContrast)
        assertNotSame("Changing insetPx must invalidate cached asymmetricRimPath", rimLtr1, rimHighContrast)
        assertSame(
            "Invalidating rim path must not evict cached fill path",
            fillLtr1,
            cache.asymmetricPath(
                size = size,
                cornerRadii = sideSheetRadii,
                layoutDirection = LayoutDirection.Ltr,
                density = density,
            ),
        )

        // Switching LayoutDirection from LTR to RTL mirrors physical corners and invalidates rim path
        val rimRtl = cache.asymmetricRimPath(
            size = size,
            cornerRadii = sideSheetRadii,
            layoutDirection = LayoutDirection.Rtl,
            density = density,
            insetPx = 2f,
        )
        assertNotNull(rimRtl)
        assertNotSame("RTL corner mirroring must invalidate cached asymmetricRimPath", rimHighContrast, rimRtl)

        // Size change invalidates rim path
        val rimResized = cache.asymmetricRimPath(
            size = Size(420f, 240f),
            cornerRadii = sideSheetRadii,
            layoutDirection = LayoutDirection.Rtl,
            density = density,
            insetPx = 2f,
        )
        assertNotNull(rimResized)
        assertNotSame("Changing size must invalidate cached asymmetricRimPath", rimRtl, rimResized)

        // Tiny container safely clamps inset to 0f without crashing
        val tinyRim = cache.asymmetricRimPath(
            size = Size(3f, 20f),
            topRadiusPx = 1.5f,
            bottomRadiusPx = 0f,
            insetPx = 2f,
        )
        assertNotNull("Tiny asymmetric container must safely fall back to un-inset Path", tinyRim)
    }

    @Test
    fun computeLiquidGlassCanvasFrameRimGeometryContainsOuterRimAndAvoidsInnerHighlightOverlap() {
        val borderWidthsDp = listOf(1.dp, 1.25.dp, 1.5.dp, 2.dp)
        val densities = listOf(Density(1f), Density(2f), Density(3f))
        val frameSize = Size(240f, 96f)
        val corner = CornerRadius(24f, 24f)

        for (density in densities) {
            val highlightStrokePx = with(density) { 1.dp.toPx() }
            for (borderWidthDp in borderWidthsDp) {
                val borderWidthPx = with(density) { borderWidthDp.toPx() }
                val geometry = computeLiquidGlassCanvasFrameRimGeometry(
                    size = frameSize,
                    cornerRadius = corner,
                    borderWidthPx = borderWidthPx,
                    highlightStrokePx = highlightStrokePx,
                )

                // Full outer rim stroke stays strictly inside [0, frameSize]
                val outer = geometry.outerRim
                val halfBorder = borderWidthPx / 2f
                assertEquals(Offset(halfBorder, halfBorder), outer.topLeft)
                assertEquals(Size(frameSize.width - borderWidthPx, frameSize.height - borderWidthPx), outer.size)
                assertEquals(halfBorder, outer.insetPx, 0.0001f)
                assertEquals(0f, outer.topLeft.x - halfBorder, 0.0001f)
                assertEquals(0f, outer.topLeft.y - halfBorder, 0.0001f)
                assertEquals(frameSize.width, outer.topLeft.x + outer.size.width + halfBorder, 0.0001f)
                assertEquals(frameSize.height, outer.topLeft.y + outer.size.height + halfBorder, 0.0001f)

                // Inner specular highlight starts cleanly at the inner edge of the outer rim
                val inner = requireNotNull(geometry.innerHighlight) {
                    "Expected inner highlight for borderWidthDp=$borderWidthDp density=${density.density}"
                }
                val expectedInnerInset = borderWidthPx + highlightStrokePx / 2f
                assertEquals(Offset(expectedInnerInset, expectedInnerInset), inner.topLeft)
                assertEquals(
                    Size(
                        frameSize.width - expectedInnerInset * 2f,
                        frameSize.height - expectedInnerInset * 2f,
                    ),
                    inner.size,
                )
                assertEquals(expectedInnerInset, inner.insetPx, 0.0001f)

                val outerRimInnerEdgeLeft = outer.topLeft.x + halfBorder
                val highlightOuterEdgeLeft = inner.topLeft.x - highlightStrokePx / 2f
                assertEquals(outerRimInnerEdgeLeft, highlightOuterEdgeLeft, 0.0001f)

                val outerRimInnerEdgeRight = outer.topLeft.x + outer.size.width - halfBorder
                val highlightOuterEdgeRight = inner.topLeft.x + inner.size.width + highlightStrokePx / 2f
                assertEquals(outerRimInnerEdgeRight, highlightOuterEdgeRight, 0.0001f)

                val outerRimInnerEdgeBottom = outer.topLeft.y + outer.size.height - halfBorder
                val highlightOuterEdgeBottom = inner.topLeft.y + inner.size.height + highlightStrokePx / 2f
                assertEquals(outerRimInnerEdgeBottom, highlightOuterEdgeBottom, 0.0001f)
            }
        }
    }

    @Test
    fun computeLiquidGlassCanvasFrameRimGeometryClampsCornerRadiiAndGuardsDegenerateBounds() {
        // Small corner radii clamp to >= 0f for both outer rim and inner highlight
        val clamped = computeLiquidGlassCanvasFrameRimGeometry(
            size = Size(120f, 48f),
            cornerRadius = CornerRadius(2f, 5f),
            borderWidthPx = 6f,
            highlightStrokePx = 3f,
        )
        assertEquals(CornerRadius(0f, 2f), clamped.outerRim.cornerRadius)
        val clampedInner = requireNotNull(clamped.innerHighlight)
        assertEquals(CornerRadius(0f, 0f), clampedInner.cornerRadius)

        // Frame fits outer rim (width 10 > 4) but not inner highlight (width 10 <= 2 * (4 + 1) = 10)
        val omitsHighlight = computeLiquidGlassCanvasFrameRimGeometry(
            size = Size(10f, 40f),
            cornerRadius = CornerRadius(4f, 4f),
            borderWidthPx = 4f,
            highlightStrokePx = 2f,
        )
        assertEquals(2f, omitsHighlight.outerRim.insetPx, 0.0001f)
        assertEquals(Size(6f, 36f), omitsHighlight.outerRim.size)
        assertNull(omitsHighlight.innerHighlight)

        // Frame too small for outer rim falls back to un-inset outer rim and omits inner highlight
        val tinyFrame = computeLiquidGlassCanvasFrameRimGeometry(
            size = Size(4f, 40f),
            cornerRadius = CornerRadius(4f, 4f),
            borderWidthPx = 4f,
            highlightStrokePx = 2f,
        )
        assertEquals(Offset.Zero, tinyFrame.outerRim.topLeft)
        assertEquals(Size(4f, 40f), tinyFrame.outerRim.size)
        assertEquals(0f, tinyFrame.outerRim.insetPx, 0.0001f)
        assertNull(tinyFrame.innerHighlight)

        // Zero, negative, and non-finite borderWidthPx are treated as 0f while highlight remains inset by half stroke
        for (degenerateBorder in listOf(0f, -3f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val result = computeLiquidGlassCanvasFrameRimGeometry(
                size = Size(80f, 40f),
                cornerRadius = CornerRadius(8f, 8f),
                borderWidthPx = degenerateBorder,
                highlightStrokePx = 2f,
            )
            assertEquals(Offset.Zero, result.outerRim.topLeft)
            assertEquals(Size(80f, 40f), result.outerRim.size)
            assertEquals(0f, result.outerRim.insetPx, 0.0001f)
            val inner = requireNotNull(result.innerHighlight) {
                "Expected inner highlight for degenerate border=$degenerateBorder"
            }
            assertEquals(Offset(1f, 1f), inner.topLeft)
            assertEquals(Size(78f, 38f), inner.size)
            assertEquals(CornerRadius(7f, 7f), inner.cornerRadius)
            assertEquals(1f, inner.insetPx, 0.0001f)
        }

        // Non-positive or non-finite highlightStrokePx omits inner highlight
        for (degenerateHighlight in listOf(0f, -1f, Float.NaN)) {
            val result = computeLiquidGlassCanvasFrameRimGeometry(
                size = Size(80f, 40f),
                cornerRadius = CornerRadius(8f, 8f),
                borderWidthPx = 2f,
                highlightStrokePx = degenerateHighlight,
            )
            assertEquals(1f, result.outerRim.insetPx, 0.0001f)
            assertNull(result.innerHighlight)
        }
    }

    private class RecordingContentDrawScope(
        override var size: Size,
        override val density: Float = 1f,
        override val fontScale: Float = 1f,
        override val layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) : ContentDrawScope by (
        Proxy.newProxyInstance(
            ContentDrawScope::class.java.classLoader,
            arrayOf(ContentDrawScope::class.java),
        ) { _, method, _ ->
            error("Unexpected ContentDrawScope call: ${method.name}")
        } as ContentDrawScope
        ) {
        var drawContentCalls: Int = 0
        val drawnFillColors = mutableListOf<Color>()
        val drawnFillBrushes = mutableListOf<Brush>()
        val drawnStrokeColors = mutableListOf<Color>()
        val drawnStrokes = mutableListOf<Stroke>()

        override fun Dp.toPx(): Float = value * density

        override fun drawContent() {
            drawContentCalls += 1
        }

        override fun drawRoundRect(
            color: Color,
            topLeft: Offset,
            size: Size,
            cornerRadius: CornerRadius,
            style: DrawStyle,
            alpha: Float,
            colorFilter: ColorFilter?,
            blendMode: BlendMode,
        ) {
            if (style is Stroke) {
                drawnStrokeColors += color
                drawnStrokes += style
            } else {
                drawnFillColors += color
            }
        }

        override fun drawRoundRect(
            brush: Brush,
            topLeft: Offset,
            size: Size,
            cornerRadius: CornerRadius,
            alpha: Float,
            style: DrawStyle,
            colorFilter: ColorFilter?,
            blendMode: BlendMode,
        ) {
            drawnFillBrushes += brush
        }

        override fun drawPath(
            path: Path,
            color: Color,
            alpha: Float,
            style: DrawStyle,
            colorFilter: ColorFilter?,
            blendMode: BlendMode,
        ) {
            if (style is Stroke) {
                drawnStrokeColors += color
                drawnStrokes += style
            } else {
                drawnFillColors += color
            }
        }

        override fun drawPath(
            path: Path,
            brush: Brush,
            alpha: Float,
            style: DrawStyle,
            colorFilter: ColorFilter?,
            blendMode: BlendMode,
        ) {
            drawnFillBrushes += brush
        }
    }

    @Test
    fun liquidGlassSurfaceElementUsesStructuralEqualityAcrossAllParameters() {
        val baseModifier = Modifier.liquidGlassSurface(
            tint = Color(0xCC1A2430),
            accent = Color(0xFF38BDF8),
            highlight = Color.White,
            cornerRadius = 18.dp,
            isLight = false,
            refractionStrength = 0.9f,
            glassEnabled = true,
            borderColor = Color(0xFF64748B),
            bottomCornerRadius = 12.dp,
            rimWidth = 1.dp,
            drawRim = true,
            overlayColor = Color(0xFF00D4FF),
            overlayOpacity = 0.25f,
            overlayBlendMode = "screen",
            cornerRadii = SurfaceCornerRadii.topBottom(top = 18.dp, bottom = 12.dp),
        )
        val identicalModifier = Modifier.liquidGlassSurface(
            tint = Color(0xCC1A2430),
            accent = Color(0xFF38BDF8),
            highlight = Color.White,
            cornerRadius = 18.dp,
            isLight = false,
            refractionStrength = 0.9f,
            glassEnabled = true,
            borderColor = Color(0xFF64748B),
            bottomCornerRadius = 12.dp,
            rimWidth = 1.dp,
            drawRim = true,
            overlayColor = Color(0xFF00D4FF),
            overlayOpacity = 0.25f,
            overlayBlendMode = "screen",
            cornerRadii = SurfaceCornerRadii.topBottom(top = 18.dp, bottom = 12.dp),
        )

        val baseElements = mutableListOf<LiquidGlassSurfaceElement>()
        baseModifier.foldIn(Unit) { _, element ->
            if (element is LiquidGlassSurfaceElement) {
                baseElements += element
            }
        }
        assertEquals("Modifier.liquidGlassSurface must emit a single LiquidGlassSurfaceElement", 1, baseElements.size)

        val base = baseElements.single()
        val identical = identicalModifier.foldIn<LiquidGlassSurfaceElement?>(null) { acc, element ->
            element as? LiquidGlassSurfaceElement ?: acc
        }
        assertNotNull(identical)
        assertEquals("Identical LiquidGlassSurfaceElement instances must be structurally equal", base, identical)
        assertEquals("Identical LiquidGlassSurfaceElement instances must share hashCode", base.hashCode(), identical.hashCode())

        assertNotEquals(base, base.copy(tint = Color(0xCC223344)))
        assertNotEquals(base, base.copy(accent = Color(0xFF22C55E)))
        assertNotEquals(base, base.copy(highlight = Color(0xFFE2E8F0)))
        assertNotEquals(base, base.copy(cornerRadius = 22.dp))
        assertNotEquals(base, base.copy(isLight = true))
        assertNotEquals(base, base.copy(refractionStrength = 0.5f))
        assertNotEquals(base, base.copy(glassEnabled = false))
        assertNotEquals(base, base.copy(borderColor = Color.White))
        assertNotEquals(base, base.copy(bottomCornerRadius = 0.dp))
        assertNotEquals(base, base.copy(rimWidth = 2.dp))
        assertNotEquals(base, base.copy(drawRim = false))
        assertNotEquals(base, base.copy(overlayColor = Color(0xFFFF00AA)))
        assertNotEquals(base, base.copy(overlayOpacity = 0.4f))
        assertNotEquals(base, base.copy(overlayBlendMode = "multiply"))
        assertNotEquals(base, base.copy(cornerRadii = null))
    }

    @Test
    fun liquidGlassSurfaceNodePreservesShaderStateAndDrawCacheAcrossUpdatesAndResizes() {
        val initialElement = LiquidGlassSurfaceElement(
            tint = Color(0xCC1A2430),
            accent = Color(0xFF38BDF8),
            highlight = Color.White,
            cornerRadius = 16.dp,
            isLight = false,
            refractionStrength = 1.0f,
            glassEnabled = false,
            borderColor = Color(0xFF8899AA),
            bottomCornerRadius = 16.dp,
            rimWidth = 1.dp,
            drawRim = true,
            overlayColor = Color.Unspecified,
            overlayOpacity = 0f,
            overlayBlendMode = null,
            cornerRadii = null,
        )
        val node = initialElement.create()

        val shaderInitializedField = LiquidGlassSurfaceNode::class.java.getDeclaredField("shaderInitialized").apply {
            isAccessible = true
        }
        val cachedAgslShaderField = LiquidGlassSurfaceNode::class.java.getDeclaredField("cachedAgslShader").apply {
            isAccessible = true
        }
        val drawCacheField = LiquidGlassSurfaceNode::class.java.getDeclaredField("drawCache").apply {
            isAccessible = true
        }

        val initialDrawCache = drawCacheField.get(node)
        assertFalse("Disabled node must not initialize AGSL shader on creation", shaderInitializedField.getBoolean(node))
        assertNull(cachedAgslShaderField.get(node))

        // Disabled draw executes drawContent() and does not attempt shader compilation.
        val scope = RecordingContentDrawScope(size = Size(200f, 80f), density = 2f)
        with(node) { scope.draw() }
        assertEquals(1, scope.drawContentCalls)
        assertFalse("Disabled draw must not compile AGSL shader", shaderInitializedField.getBoolean(node))
        assertEquals(1, scope.drawnStrokes.size)
        val firstStroke = scope.drawnStrokes.single()

        // Mark shaderInitialized = true (simulating post-compile or failed API 33+ software compile)
        // and verify updates + resizes never reset shader state or recreate drawCache.
        shaderInitializedField.setBoolean(node, true)
        initialElement.copy(glassEnabled = true).update(node)
        with(node) { scope.draw() }
        assertEquals(2, scope.drawContentCalls)
        assertEquals(2, scope.drawnFillBrushes.size)
        val firstFillBrush = scope.drawnFillBrushes[0]
        val firstSpecularBrush = scope.drawnFillBrushes[1]

        // Resize draw at a different container size reuses drawCache, rimStroke, brushes, and shaderInitialized state.
        scope.size = Size(360f, 128f)
        with(node) { scope.draw() }
        assertEquals(3, scope.drawContentCalls)
        assertSame("LiquidGlassSurfaceNode must keep the same drawCache across resizes", initialDrawCache, drawCacheField.get(node))
        assertTrue("Resizing must not reset shaderInitialized", shaderInitializedField.getBoolean(node))
        assertNull("Failed shader compilation must stay null without retrying", cachedAgslShaderField.get(node))
        assertSame("Rim Stroke must be reused across resizes at the same density", firstStroke, scope.drawnStrokes.last())
        assertSame("Fallback fill brush must be reused across resizes", firstFillBrush, scope.drawnFillBrushes[2])
        assertSame("Specular cap brush must be reused across resizes", firstSpecularBrush, scope.drawnFillBrushes[3])

        // Property updates via LiquidGlassSurfaceElement.update(node) keep cached shader state and drawCache intact.
        initialElement.copy(
            glassEnabled = true,
            tint = Color(0xCC243448),
            cornerRadius = 24.dp,
            refractionStrength = 0.7f,
        ).update(node)
        with(node) { scope.draw() }
        assertEquals(4, scope.drawContentCalls)
        assertSame("LiquidGlassSurfaceNode must keep the same drawCache across updates", initialDrawCache, drawCacheField.get(node))
        assertTrue("Element updates must not reset shaderInitialized", shaderInitializedField.getBoolean(node))
        assertNotSame("Changing tint must allocate a new fallback fill brush", firstFillBrush, scope.drawnFillBrushes[4])
        assertSame("Unchanged highlight/isLight must keep reusing specular cap brush", firstSpecularBrush, scope.drawnFillBrushes[5])
    }

    @Test
    fun liquidGlassSurfaceDisabledFallbackPreservesOverlayTintAcrossAllOverlayPalettes() {
        val expectedOverlayPaletteKeys = setOf(
            "stargate_atlantis",
            "aero_aurora",
            "aero",
            "solarpunk",
            "liquid_glass",
            "liquid_sky",
            "aurora",
            "liquid_glass_dark",
        )
        val overlayPalettes = Palettes.ALL.filter { palette ->
            val overlay = palette.effects?.overlays
            overlay != null && overlay.enabled && overlay.opacity > 0f
        }
        assertEquals(
            "Canonical overlay-enabled palette set must match all 8 palettes",
            expectedOverlayPaletteKeys,
            overlayPalettes.map { it.key }.toSet(),
        )

        for (palette in overlayPalettes) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.LIQUID_GLASS)
            val overlay = requireNotNull(palette.effects?.overlays)
            val baseTint = cs.surfaceContainerHigh.copy(alpha = 0.78f)
            val overlayColor = Color(overlay.color)
            val expectedOpaqueFill = applyLiquidGlassOverlayTint(
                tint = baseTint,
                overlayColor = overlayColor,
                overlayOpacity = overlay.opacity,
                overlayBlendMode = overlay.blendMode,
            ).copy(alpha = 1f)

            val node = LiquidGlassSurfaceElement(
                tint = baseTint,
                accent = cs.primary,
                highlight = Color.White,
                cornerRadius = 16.dp,
                isLight = extra.isLight,
                refractionStrength = 1.0f,
                glassEnabled = false,
                borderColor = cs.outlineVariant,
                bottomCornerRadius = 16.dp,
                rimWidth = 1.dp,
                drawRim = true,
                overlayColor = overlayColor,
                overlayOpacity = overlay.opacity,
                overlayBlendMode = overlay.blendMode,
                cornerRadii = null,
            ).create()

            val scope = RecordingContentDrawScope(size = Size(200f, 80f))
            with(node) { scope.draw() }

            assertEquals("${palette.key}: disabled fallback must call drawContent()", 1, scope.drawContentCalls)
            assertEquals("${palette.key}: disabled fallback must draw a single fill", 1, scope.drawnFillColors.size)
            assertEquals(
                "${palette.key}: disabled fallback must preserve effectiveTint.copy(alpha = 1f)",
                expectedOpaqueFill,
                scope.drawnFillColors.single(),
            )
        }

        // Non-overlay callers keep exact parity with tint.copy(alpha = 1f).
        val baseTint = Color(0xC2223344)
        val noOverlayNode = LiquidGlassSurfaceElement(
            tint = baseTint,
            accent = Color(0xFF3399FF),
            highlight = Color.White,
            cornerRadius = 16.dp,
            isLight = false,
            refractionStrength = 1.0f,
            glassEnabled = false,
            borderColor = Color(0xFF8899AA),
            bottomCornerRadius = 16.dp,
            rimWidth = 1.dp,
            drawRim = true,
            overlayColor = Color.Unspecified,
            overlayOpacity = 0f,
            overlayBlendMode = null,
            cornerRadii = null,
        ).create()
        val noOverlayScope = RecordingContentDrawScope(size = Size(200f, 80f))
        with(noOverlayNode) { noOverlayScope.draw() }
        assertEquals(1, noOverlayScope.drawContentCalls)
        assertEquals(baseTint.copy(alpha = 1f), noOverlayScope.drawnFillColors.single())
    }

    private class RecordingCanvasFrameDrawScope(
        override var size: Size,
        override val density: Float = 1f,
        override val fontScale: Float = 1f,
        override val layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) : ContentDrawScope by (
        Proxy.newProxyInstance(
            ContentDrawScope::class.java.classLoader,
            arrayOf(ContentDrawScope::class.java),
        ) { _, method, _ ->
            error("Unexpected ContentDrawScope call: ${method.name}")
        } as ContentDrawScope
        ) {
        val translations = mutableListOf<Offset>()
        var canvasSaveCount: Int = 0
        var canvasRestoreCount: Int = 0
        val drawnFillColors = mutableListOf<Color>()
        val drawnFillBrushes = mutableListOf<Brush>()
        val drawnStrokeColors = mutableListOf<Color>()
        val drawnStrokes = mutableListOf<Stroke>()
        val drawnStrokeTopLefts = mutableListOf<Offset>()
        val drawnStrokeSizes = mutableListOf<Size>()

        private val stubCanvas: Canvas = Proxy.newProxyInstance(
            Canvas::class.java.classLoader,
            arrayOf(Canvas::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "save" -> {
                    canvasSaveCount += 1
                    Unit
                }

                "restore" -> {
                    canvasRestoreCount += 1
                    Unit
                }

                else -> error("Unexpected Canvas call: ${method.name}")
            }
        } as Canvas

        private val stubTransform: DrawTransform = Proxy.newProxyInstance(
            DrawTransform::class.java.classLoader,
            arrayOf(DrawTransform::class.java),
        ) { _, method, args ->
            when (method.name) {
                "translate" -> {
                    val left = (args?.get(0) as? Float) ?: 0f
                    val top = (args?.get(1) as? Float) ?: 0f
                    translations += Offset(left, top)
                    Unit
                }

                else -> error("Unexpected DrawTransform call: ${method.name}")
            }
        } as DrawTransform

        override val drawContext: DrawContext = object : DrawContext {
            override var canvas: Canvas = stubCanvas
            override var size: Size = this@RecordingCanvasFrameDrawScope.size
            override val transform: DrawTransform = stubTransform
        }

        override fun Dp.toPx(): Float = value * density

        override fun drawRoundRect(
            color: Color,
            topLeft: Offset,
            size: Size,
            cornerRadius: CornerRadius,
            style: DrawStyle,
            alpha: Float,
            colorFilter: ColorFilter?,
            blendMode: BlendMode,
        ) {
            if (style is Stroke) {
                drawnStrokeColors += color
                drawnStrokes += style
                drawnStrokeTopLefts += topLeft
                drawnStrokeSizes += size
            } else {
                drawnFillColors += color
            }
        }

        override fun drawRoundRect(
            brush: Brush,
            topLeft: Offset,
            size: Size,
            cornerRadius: CornerRadius,
            alpha: Float,
            style: DrawStyle,
            colorFilter: ColorFilter?,
            blendMode: BlendMode,
        ) {
            drawnFillBrushes += brush
        }
    }

    @Test
    fun fillLiquidGlassCanvasFrameRimGeometryMatchesComputeAcrossDensitiesAndDegenerateBounds() {
        val scratch = MutableLiquidGlassCanvasFrameRimGeometry()
        val densities = listOf(Density(1f), Density(2f), Density(3f))
        val borderWidthsDp = listOf(1.dp, 1.25.dp, 1.5.dp, 2.dp)
        val cases = listOf(
            Triple(Size(240f, 96f), CornerRadius(24f, 24f), 1f),
            Triple(Size(120f, 48f), CornerRadius(2f, 5f), 3f),
            Triple(Size(10f, 40f), CornerRadius(4f, 4f), 2f),
            Triple(Size(4f, 40f), CornerRadius(4f, 4f), 2f),
            Triple(Size(80f, 40f), CornerRadius(-2f, Float.NaN), 2f),
        )

        fun assertMatches(
            size: Size,
            cornerRadius: CornerRadius,
            borderWidthPx: Float,
            highlightStrokePx: Float,
        ) {
            val expected = computeLiquidGlassCanvasFrameRimGeometry(
                size = size,
                cornerRadius = cornerRadius,
                borderWidthPx = borderWidthPx,
                highlightStrokePx = highlightStrokePx,
            )
            fillLiquidGlassCanvasFrameRimGeometry(
                out = scratch,
                size = size,
                cornerRadius = cornerRadius,
                borderWidthPx = borderWidthPx,
                highlightStrokePx = highlightStrokePx,
            )
            assertEquals(expected.outerRim.topLeft.x, scratch.outerLeft, 0.0001f)
            assertEquals(expected.outerRim.topLeft.y, scratch.outerTop, 0.0001f)
            assertEquals(expected.outerRim.size.width, scratch.outerWidth, 0.0001f)
            assertEquals(expected.outerRim.size.height, scratch.outerHeight, 0.0001f)
            assertEquals(expected.outerRim.cornerRadius.x, scratch.outerCornerRadiusX, 0.0001f)
            assertEquals(expected.outerRim.cornerRadius.y, scratch.outerCornerRadiusY, 0.0001f)
            assertEquals(expected.outerRim.insetPx, scratch.outerInsetPx, 0.0001f)

            val expectedInner = expected.innerHighlight
            if (expectedInner == null) {
                assertFalse("Expected hasInnerHighlight=false", scratch.hasInnerHighlight)
                assertEquals(0f, scratch.innerLeft, 0.0001f)
                assertEquals(0f, scratch.innerTop, 0.0001f)
                assertEquals(0f, scratch.innerWidth, 0.0001f)
                assertEquals(0f, scratch.innerHeight, 0.0001f)
                assertEquals(0f, scratch.innerCornerRadiusX, 0.0001f)
                assertEquals(0f, scratch.innerCornerRadiusY, 0.0001f)
                assertEquals(0f, scratch.innerInsetPx, 0.0001f)
            } else {
                assertTrue("Expected hasInnerHighlight=true", scratch.hasInnerHighlight)
                assertEquals(expectedInner.topLeft.x, scratch.innerLeft, 0.0001f)
                assertEquals(expectedInner.topLeft.y, scratch.innerTop, 0.0001f)
                assertEquals(expectedInner.size.width, scratch.innerWidth, 0.0001f)
                assertEquals(expectedInner.size.height, scratch.innerHeight, 0.0001f)
                assertEquals(expectedInner.cornerRadius.x, scratch.innerCornerRadiusX, 0.0001f)
                assertEquals(expectedInner.cornerRadius.y, scratch.innerCornerRadiusY, 0.0001f)
                assertEquals(expectedInner.insetPx, scratch.innerInsetPx, 0.0001f)
            }
        }

        for (density in densities) {
            val highlightPx = with(density) { 1.dp.toPx() }
            for (borderWidthDp in borderWidthsDp) {
                val borderPx = with(density) { borderWidthDp.toPx() }
                assertMatches(Size(240f, 96f), CornerRadius(24f, 24f), borderPx, highlightPx)
            }
        }
        for ((size, corner, highlightPx) in cases) {
            assertMatches(size, corner, 4f, highlightPx)
        }
        for (degenerateBorder in listOf(0f, -3f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertMatches(Size(80f, 40f), CornerRadius(8f, 8f), degenerateBorder, 2f)
        }
        for (degenerateHighlight in listOf(0f, -1f, Float.NaN)) {
            assertMatches(Size(80f, 40f), CornerRadius(8f, 8f), 2f, degenerateHighlight)
        }
    }

    @Test
    fun liquidGlassCanvasFrameCacheReusesStrokeAndSpecularBrushAcrossTopLeftAndMixedHeights() {
        val cache = LiquidGlassCanvasFrameCache()
        val scope = RecordingCanvasFrameDrawScope(size = Size(1080f, 1920f), density = 2f)
        val fillTint = Color(0xCC1A2430)
        val highlight = Color.White
        val borderColor = Color(0xFF94A3B8)

        // Repeated calls with panning topLeft positions must reuse Brush and Stroke references.
        scope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(24f, 40f),
            size = Size(180f, 48f),
            cornerRadiusPx = 12f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            glassEnabled = true,
            borderWidthPx = 3f,
            drawRim = true,
            alphaScale = 1f,
            drawCache = cache,
        )
        scope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(412f, 680f),
            size = Size(220f, 48f),
            cornerRadiusPx = 12f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            glassEnabled = true,
            borderWidthPx = 3f,
            drawRim = true,
            alphaScale = 1f,
            drawCache = cache,
        )

        assertEquals(
            listOf(Offset(24f, 40f), Offset(-24f, -40f), Offset(412f, 680f), Offset(-412f, -680f)),
            scope.translations,
        )
        assertEquals(scope.canvasSaveCount, scope.canvasRestoreCount)
        assertEquals(2, scope.drawnFillBrushes.size)
        assertSame(
            "Specular brush must be reused when topLeft pans and height/theme/alpha are unchanged",
            scope.drawnFillBrushes[0],
            scope.drawnFillBrushes[1],
        )
        assertEquals(4, scope.drawnStrokes.size)
        assertSame(
            "Inner highlight Stroke must be reused across calls",
            scope.drawnStrokes[0],
            scope.drawnStrokes[2],
        )
        assertSame(
            "Outer rim Stroke must be reused across calls",
            scope.drawnStrokes[1],
            scope.drawnStrokes[3],
        )

        // Mixed label heights in the same frame loop must not evict each other.
        val mixedHeights = listOf(28f, 44f, 68f, 92f)
        val firstPassBrushes = mixedHeights.map { h ->
            cache.specularBrush(heightPx = h, highlight = highlight, isLight = false, alphaScale = 1f)
        }
        val secondPassBrushes = mixedHeights.map { h ->
            cache.specularBrush(heightPx = h, highlight = highlight, isLight = false, alphaScale = 1f)
        }
        for (i in mixedHeights.indices) {
            assertSame(
                "Mixed height ${mixedHeights[i]} must remain cached without eviction",
                firstPassBrushes[i],
                secondPassBrushes[i],
            )
        }

        // Key mutations (highlight, isLight, alphaScale) must produce distinct brushes.
        val baseBrush = cache.specularBrush(heightPx = 48f, highlight = highlight, isLight = false, alphaScale = 1f)
        assertNotSame(
            baseBrush,
            cache.specularBrush(heightPx = 48f, highlight = Color(0xFFE0F2FE), isLight = false, alphaScale = 1f),
        )
        assertNotSame(
            baseBrush,
            cache.specularBrush(heightPx = 48f, highlight = highlight, isLight = true, alphaScale = 1f),
        )
        assertNotSame(
            baseBrush,
            cache.specularBrush(heightPx = 48f, highlight = highlight, isLight = false, alphaScale = 0.5f),
        )
    }

    @Test
    fun drawLiquidGlassCanvasFrameGuardsDegenerateInputsAndRespectsModes() {
        val cache = LiquidGlassCanvasFrameCache()
        val fillTint = Color(0x991A2430)
        val highlight = Color.White
        val borderColor = Color(0xFF94A3B8)

        // Non-positive sizes, NaN inputs, and alphaScale <= 0f must short-circuit without drawing.
        val degenerateScope = RecordingCanvasFrameDrawScope(size = Size(400f, 400f), density = 2f)
        degenerateScope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(10f, 10f),
            size = Size(0f, 40f),
            cornerRadiusPx = 8f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            drawCache = cache,
        )
        degenerateScope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(10f, 10f),
            size = Size(Float.NaN, 40f),
            cornerRadiusPx = 8f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            drawCache = cache,
        )
        degenerateScope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(10f, 10f),
            size = Size(80f, 40f),
            cornerRadiusPx = 8f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            alphaScale = 0f,
            drawCache = cache,
        )
        degenerateScope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(10f, 10f),
            size = Size(80f, 40f),
            cornerRadiusPx = 8f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            alphaScale = Float.NaN,
            drawCache = cache,
        )
        assertTrue(degenerateScope.drawnFillColors.isEmpty())
        assertTrue(degenerateScope.drawnFillBrushes.isEmpty())
        assertTrue(degenerateScope.drawnStrokes.isEmpty())

        // glassEnabled = false collapses to opaque fill (scaled by alphaScale) + outer rim only.
        val disabledGlassScope = RecordingCanvasFrameDrawScope(size = Size(400f, 400f), density = 2f)
        disabledGlassScope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(16f, 24f),
            size = Size(120f, 40f),
            cornerRadiusPx = 10f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            glassEnabled = false,
            borderWidthPx = 2f,
            drawRim = true,
            alphaScale = 0.5f,
            drawCache = cache,
        )
        assertEquals(listOf(fillTint.copy(alpha = 0.5f)), disabledGlassScope.drawnFillColors)
        assertTrue(disabledGlassScope.drawnFillBrushes.isEmpty())
        assertEquals(1, disabledGlassScope.drawnStrokes.size)

        // drawRim = false omits both inner highlight and outer border strokes.
        val noRimScope = RecordingCanvasFrameDrawScope(size = Size(400f, 400f), density = 2f)
        noRimScope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(16f, 24f),
            size = Size(120f, 40f),
            cornerRadiusPx = 10f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            glassEnabled = true,
            borderWidthPx = 2f,
            drawRim = false,
            drawCache = cache,
        )
        assertEquals(1, noRimScope.drawnFillColors.size)
        assertEquals(1, noRimScope.drawnFillBrushes.size)
        assertTrue(noRimScope.drawnStrokes.isEmpty())

        // Tiny frame where innerHighlight cannot fit omits inner highlight while keeping outer rim.
        val tinyScope = RecordingCanvasFrameDrawScope(size = Size(400f, 400f), density = 2f)
        tinyScope.drawLiquidGlassCanvasFrame(
            topLeft = Offset(16f, 24f),
            size = Size(10f, 40f),
            cornerRadiusPx = 4f,
            fillTint = fillTint,
            highlight = highlight,
            borderColor = borderColor,
            isLight = false,
            glassEnabled = true,
            borderWidthPx = 4f,
            drawRim = true,
            drawCache = cache,
        )
        assertEquals(1, tinyScope.drawnStrokes.size)
        assertEquals(4f, tinyScope.drawnStrokes.single().width, 0.0001f)
    }
}
