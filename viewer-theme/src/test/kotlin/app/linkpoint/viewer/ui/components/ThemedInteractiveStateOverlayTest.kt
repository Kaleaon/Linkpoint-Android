package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM geometric tests for [drawThemedInteractiveStateOverlay] and
 * [Modifier.themedInteractiveStateOverlay], verifying full-bounds fill overlays and half-stroke
 * inset centered borders across rectangle, rounded, generic, and undersized containers at
 * 1 dp (standard) and 2 dp (High Contrast) widths.
 */
class ThemedInteractiveStateOverlayTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val activeVisuals = InteractiveStateVisuals(
        overlayColor = Color(0x283366FF),
        borderColor = Color(0xFF3366FF),
        isInteractiveActive = true,
    )

    @Test
    fun rectangleShapeKeepsFullFillAndInsetsBorderAt1dpAnd2dp() {
        val density = Density(density = 2f)
        val size = Size(width = 120f, height = 64f)
        val drawScope = CanvasDrawScope()

        for (borderWidth in listOf(1.dp, 2.dp)) {
            val halfStrokePx = with(density) { borderWidth.toPx() / 2f }
            val canvas = RecordingOverlayCanvas()

            drawScope.draw(density, LayoutDirection.Ltr, canvas, size) {
                drawThemedInteractiveStateOverlay(
                    visuals = activeVisuals,
                    shape = RectangleShape,
                    borderWidth = borderWidth,
                    drawBorder = true,
                )
            }

            assertEquals("Expected fill + border rect draws for $borderWidth", 2, canvas.rectDraws.size)
            val (fillDraw, borderDraw) = canvas.rectDraws

            assertEquals("Fill must stay on full outline", Rect(0f, 0f, size.width, size.height), fillDraw.rect)
            assertEquals("Fill must not be translated", Offset.Zero, fillDraw.translation)

            assertEquals(
                "Border must be inset by half stroke ($halfStrokePx px) for $borderWidth",
                Rect(halfStrokePx, halfStrokePx, size.width - halfStrokePx, size.height - halfStrokePx),
                borderDraw.rect,
            )
            assertEquals("Rectangle border must not translate", Offset.Zero, borderDraw.translation)
        }
    }

    @Test
    fun roundedAndCircleShapesKeepFullFillAndShrinkCornerRadiusConcentrically() {
        val density = Density(density = 2f)
        val drawScope = CanvasDrawScope()

        for (borderWidth in listOf(1.dp, 2.dp)) {
            val halfStrokePx = with(density) { borderWidth.toPx() / 2f }
            val size = Size(width = 120f, height = 64f)
            val roundedCanvas = RecordingOverlayCanvas()

            drawScope.draw(density, LayoutDirection.Ltr, roundedCanvas, size) {
                drawThemedInteractiveStateOverlay(
                    visuals = activeVisuals,
                    shape = RoundedCornerShape(12.dp),
                    borderWidth = borderWidth,
                    drawBorder = true,
                )
            }

            assertEquals("Expected fill + border round-rect draws for $borderWidth", 2, roundedCanvas.roundRectDraws.size)
            val (fillDraw, borderDraw) = roundedCanvas.roundRectDraws
            val fullRadiusPx = with(density) { 12.dp.toPx() }

            assertEquals(Rect(0f, 0f, size.width, size.height), fillDraw.rect)
            assertEquals(fullRadiusPx, fillDraw.radiusX, 0.01f)
            assertEquals(fullRadiusPx, fillDraw.radiusY, 0.01f)
            assertEquals(Offset.Zero, fillDraw.translation)

            assertEquals(
                Rect(halfStrokePx, halfStrokePx, size.width - halfStrokePx, size.height - halfStrokePx),
                borderDraw.rect,
            )
            assertEquals(fullRadiusPx - halfStrokePx, borderDraw.radiusX, 0.01f)
            assertEquals(fullRadiusPx - halfStrokePx, borderDraw.radiusY, 0.01f)
            assertEquals(Offset.Zero, borderDraw.translation)

            val circleSize = Size(width = 48f, height = 48f)
            val circleCanvas = RecordingOverlayCanvas()
            drawScope.draw(density, LayoutDirection.Ltr, circleCanvas, circleSize) {
                drawThemedInteractiveStateOverlay(
                    visuals = activeVisuals,
                    shape = CircleShape,
                    borderWidth = borderWidth,
                    drawBorder = true,
                )
            }

            assertEquals(2, circleCanvas.roundRectDraws.size)
            val (_, circleBorder) = circleCanvas.roundRectDraws
            assertEquals(24f - halfStrokePx, circleBorder.radiusX, 0.01f)
            assertEquals(24f - halfStrokePx, circleBorder.radiusY, 0.01f)
        }
    }

    @Test
    fun genericShapeKeepsFullFillAndTranslatesShrunkBorderOutlineByHalfStroke() {
        val density = Density(density = 2f)
        val size = Size(width = 120f, height = 64f)
        val drawScope = CanvasDrawScope()

        for (borderWidth in listOf(1.dp, 2.dp)) {
            val strokePx = with(density) { borderWidth.toPx() }
            val halfStrokePx = strokePx / 2f
            val requestedSizes = mutableListOf<Size>()
            val createdPaths = mutableListOf<StubPath>()
            val genericShape = object : Shape {
                override fun createOutline(
                    size: Size,
                    layoutDirection: LayoutDirection,
                    density: Density,
                ): Outline {
                    requestedSizes += size
                    val path = StubPath(size)
                    createdPaths += path
                    return Outline.Generic(path)
                }
            }
            val canvas = RecordingOverlayCanvas()

            drawScope.draw(density, LayoutDirection.Ltr, canvas, size) {
                drawThemedInteractiveStateOverlay(
                    visuals = activeVisuals,
                    shape = genericShape,
                    borderWidth = borderWidth,
                    drawBorder = true,
                )
            }

            assertEquals("Expected fill + border path draws for $borderWidth", 2, canvas.pathDraws.size)
            val (fillDraw, borderDraw) = canvas.pathDraws

            assertEquals("Fill path must use full control bounds", size, (fillDraw.path as StubPath).sourceSize)
            assertEquals("Fill path must not be translated", Offset.Zero, fillDraw.translation)

            val expectedInsetSize = Size(size.width - strokePx, size.height - strokePx)
            assertEquals(
                "Generic border path must be created at shrunk size for $borderWidth",
                expectedInsetSize,
                (borderDraw.path as StubPath).sourceSize,
            )
            assertEquals(
                "Generic border path must be translated by halfStrokePx on both axes for $borderWidth",
                Offset(halfStrokePx, halfStrokePx),
                borderDraw.translation,
            )
            assertTrue("Shape should have created an inset outline", requestedSizes.contains(expectedInsetSize))
        }
    }

    @Test
    fun undersizedBoundsFallBackSafelyToUnInsetOutlineWithoutTranslation() {
        val density = Density(density = 2f)
        val drawScope = CanvasDrawScope()
        val borderWidth = 2.dp // 4px at 2x density

        for (tinySize in listOf(Size(4f, 20f), Size(20f, 4f), Size(2f, 2f))) {
            val rectCanvas = RecordingOverlayCanvas()
            drawScope.draw(density, LayoutDirection.Ltr, rectCanvas, tinySize) {
                drawThemedInteractiveStateOverlay(
                    visuals = activeVisuals,
                    shape = RectangleShape,
                    borderWidth = borderWidth,
                    drawBorder = true,
                )
            }

            assertEquals(2, rectCanvas.rectDraws.size)
            val (fillDraw, borderDraw) = rectCanvas.rectDraws
            assertEquals(Rect(0f, 0f, tinySize.width, tinySize.height), fillDraw.rect)
            assertEquals(
                "Undersized rect ($tinySize) must fall back to un-inset outline",
                Rect(0f, 0f, tinySize.width, tinySize.height),
                borderDraw.rect,
            )
            assertEquals(Offset.Zero, borderDraw.translation)

            val genericCanvas = RecordingOverlayCanvas()
            val genericShape = object : Shape {
                override fun createOutline(
                    size: Size,
                    layoutDirection: LayoutDirection,
                    density: Density,
                ): Outline = Outline.Generic(StubPath(size))
            }
            drawScope.draw(density, LayoutDirection.Ltr, genericCanvas, tinySize) {
                drawThemedInteractiveStateOverlay(
                    visuals = activeVisuals,
                    shape = genericShape,
                    borderWidth = borderWidth,
                    drawBorder = true,
                )
            }

            assertEquals(2, genericCanvas.pathDraws.size)
            val (_, genericBorder) = genericCanvas.pathDraws
            assertEquals(tinySize, (genericBorder.path as StubPath).sourceSize)
            assertEquals(Offset.Zero, genericBorder.translation)
        }
    }

    @Test
    fun drawBorderFalseZeroWidthAndInactiveStatesPreserveZeroOverheadContracts() {
        val density = Density(density = 2f)
        val size = Size(width = 80f, height = 40f)
        val drawScope = CanvasDrawScope()

        val noBorderCanvas = RecordingOverlayCanvas()
        drawScope.draw(density, LayoutDirection.Ltr, noBorderCanvas, size) {
            drawThemedInteractiveStateOverlay(
                visuals = activeVisuals,
                shape = RectangleShape,
                borderWidth = 2.dp,
                drawBorder = false,
            )
        }
        assertEquals("Only fill overlay should draw when drawBorder=false", 1, noBorderCanvas.rectDraws.size)

        val zeroWidthCanvas = RecordingOverlayCanvas()
        drawScope.draw(density, LayoutDirection.Ltr, zeroWidthCanvas, size) {
            drawThemedInteractiveStateOverlay(
                visuals = activeVisuals,
                shape = RectangleShape,
                borderWidth = 0.dp,
                drawBorder = true,
            )
        }
        assertEquals("Only fill overlay should draw when borderWidth=0.dp", 1, zeroWidthCanvas.rectDraws.size)

        val cs = buildLinkpointColorScheme(Palettes.ALL.first(), LayoutPacks.M3_EXPRESSIVE)
        val lp = buildLinkpointExtraColors(Palettes.ALL.first(), LayoutPacks.M3_EXPRESSIVE)
        val look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, cs, lp)
        val tokens = ThemedControlStateTokens.resolve(look, cs, lp.trackFill)
        val baseModifier: Modifier = Modifier

        assertSame(
            "Resting modifier must return receiver unchanged",
            baseModifier,
            baseModifier.themedInteractiveStateOverlay(tokens = tokens, enabled = true),
        )
        assertSame(
            "Disabled modifier must return receiver unchanged even when hovered/pressed/dragged",
            baseModifier,
            baseModifier.themedInteractiveStateOverlay(
                tokens = tokens,
                enabled = false,
                hovered = true,
                pressed = true,
                dragged = true,
            ),
        )
        assertNotEquals(
            "Active modifier must attach draw node",
            baseModifier,
            baseModifier.themedInteractiveStateOverlay(
                tokens = tokens,
                enabled = true,
                hovered = true,
                borderWidth = 2.dp,
            ),
        )
    }

    private data class RecordedRectDraw(
        val rect: Rect,
        val translation: Offset,
    )

    private data class RecordedRoundRectDraw(
        val rect: Rect,
        val radiusX: Float,
        val radiusY: Float,
        val translation: Offset,
    )

    private data class RecordedPathDraw(
        val path: Path,
        val translation: Offset,
    )

    private class RecordingOverlayCanvas : Canvas {
        val rectDraws = mutableListOf<RecordedRectDraw>()
        val roundRectDraws = mutableListOf<RecordedRoundRectDraw>()
        val pathDraws = mutableListOf<RecordedPathDraw>()

        private val translationStack = ArrayDeque<Offset>().apply { addLast(Offset.Zero) }
        private var currentTranslation: Offset = Offset.Zero

        override fun save() {
            translationStack.addLast(currentTranslation)
        }

        override fun restore() {
            if (translationStack.size > 1) {
                currentTranslation = translationStack.removeLast()
            }
        }

        override fun translate(dx: Float, dy: Float) {
            currentTranslation = Offset(currentTranslation.x + dx, currentTranslation.y + dy)
        }

        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            rectDraws += RecordedRectDraw(
                rect = Rect(left, top, right, bottom),
                translation = currentTranslation,
            )
        }

        override fun drawRoundRect(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            radiusX: Float,
            radiusY: Float,
            paint: Paint,
        ) {
            roundRectDraws += RecordedRoundRectDraw(
                rect = Rect(left, top, right, bottom),
                radiusX = radiusX,
                radiusY = radiusY,
                translation = currentTranslation,
            )
        }

        override fun drawPath(path: Path, paint: Paint) {
            pathDraws += RecordedPathDraw(
                path = path,
                translation = currentTranslation,
            )
        }

        override fun saveLayer(bounds: Rect, paint: Paint) = Unit
        override fun scale(sx: Float, sy: Float) = Unit
        override fun rotate(degrees: Float) = Unit
        override fun skew(sx: Float, sy: Float) = Unit
        override fun concat(matrix: Matrix) = Unit
        override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: ClipOp) = Unit
        override fun clipPath(path: Path, clipOp: ClipOp) = Unit
        override fun drawLine(p1: Offset, p2: Offset, paint: Paint) = Unit
        override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) = Unit
        override fun drawCircle(center: Offset, radius: Float, paint: Paint) = Unit
        override fun drawArc(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            startAngle: Float,
            sweepAngle: Float,
            useCenter: Boolean,
            paint: Paint,
        ) = Unit

        override fun drawImage(image: ImageBitmap, topLeftOffset: Offset, paint: Paint) = Unit
        override fun drawImageRect(
            image: ImageBitmap,
            srcOffset: IntOffset,
            srcSize: IntSize,
            dstOffset: IntOffset,
            dstSize: IntSize,
            paint: Paint,
        ) = Unit

        override fun drawPoints(pointMode: PointMode, points: List<Offset>, paint: Paint) = Unit
        override fun drawRawPoints(pointMode: PointMode, points: FloatArray, paint: Paint) = Unit
        override fun drawVertices(vertices: Vertices, blendMode: BlendMode, paint: Paint) = Unit
        override fun enableZ() = Unit
        override fun disableZ() = Unit
    }

    private class StubPath(val sourceSize: Size) : Path {
        override var fillType: PathFillType = PathFillType.NonZero
        override val isConvex: Boolean = true
        override val isEmpty: Boolean = false

        override fun moveTo(x: Float, y: Float) = Unit
        override fun relativeMoveTo(dx: Float, dy: Float) = Unit
        override fun lineTo(x: Float, y: Float) = Unit
        override fun relativeLineTo(dx: Float, dy: Float) = Unit

        @Deprecated("Deprecated in Compose Path")
        override fun quadraticBezierTo(x1: Float, y1: Float, x2: Float, y2: Float) = Unit

        @Deprecated("Deprecated in Compose Path")
        override fun relativeQuadraticBezierTo(dx1: Float, dy1: Float, dx2: Float, dy2: Float) = Unit

        override fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = Unit
        override fun relativeCubicTo(dx1: Float, dy1: Float, dx2: Float, dy2: Float, dx3: Float, dy3: Float) = Unit
        override fun arcTo(rect: Rect, startAngleDegrees: Float, sweepAngleDegrees: Float, forceMoveTo: Boolean) = Unit

        @Deprecated("Deprecated in Compose Path")
        override fun addRect(rect: Rect) = Unit

        override fun addRect(rect: Rect, direction: Path.Direction) = Unit

        @Deprecated("Deprecated in Compose Path")
        override fun addOval(oval: Rect) = Unit

        override fun addOval(oval: Rect, direction: Path.Direction) = Unit
        override fun addArcRad(oval: Rect, startAngleRadians: Float, sweepAngleRadians: Float) = Unit
        override fun addArc(oval: Rect, startAngleDegrees: Float, sweepAngleDegrees: Float) = Unit

        @Deprecated("Deprecated in Compose Path")
        override fun addRoundRect(roundRect: RoundRect) = Unit

        override fun addRoundRect(roundRect: RoundRect, direction: Path.Direction) = Unit
        override fun addPath(path: Path, offset: Offset) = Unit
        override fun close() = Unit
        override fun reset() = Unit
        override fun translate(offset: Offset) = Unit
        override fun getBounds(): Rect = Rect(0f, 0f, sourceSize.width, sourceSize.height)
        override fun op(path1: Path, path2: Path, operation: PathOperation): Boolean = true
    }
}
