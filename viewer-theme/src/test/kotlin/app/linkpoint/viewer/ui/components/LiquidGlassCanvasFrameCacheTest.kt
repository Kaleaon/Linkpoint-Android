package app.linkpoint.viewer.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawContext
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.DrawTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Proxy

class LiquidGlassCanvasFrameCacheTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
