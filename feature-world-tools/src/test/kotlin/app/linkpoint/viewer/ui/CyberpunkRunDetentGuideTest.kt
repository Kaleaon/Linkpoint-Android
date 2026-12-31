package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawContext
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.math.abs

class CyberpunkRunDetentGuideTest {
    @Test
    fun guideDrawsBothCircularStrokesAtPhysicalRunThreshold() {
        val center = Offset(17f, 19f)
        val radius = 82f
        val circles = mutableListOf<List<Any?>>()
        val lines = mutableListOf<List<Any?>>()
        val scope = Proxy.newProxyInstance(DrawScope::class.java.classLoader, arrayOf(DrawScope::class.java)) { _, method, args ->
            when {
                method.name.startsWith("drawCircle") -> circles += requireNotNull(args).toList()
                method.name.startsWith("drawLine") -> lines += requireNotNull(args).toList()
                else -> error("Unexpected draw call ${method.name}")
            }
            null
        } as DrawScope

        scope.drawCyberpunkCircularRunDetentGuide(
            center = center,
            radius = radius,
            strokeColor = Color.White,
            haloColor = Color.Black,
            strokeWidthPx = 2f,
            haloPadPx = 1.5f,
        )

        assertEquals("No polygon edges should mark a circular movement threshold", 0, lines.size)
        assertEquals(2, circles.size)
        for (call in circles) {
            assertEquals(radius, call[1] as Float, 0f)
            assertEquals(center.packedValue, call[2] as Long)
        }
        assertEquals(Color.Black.value.toLong(), circles[0][0] as Long)
        assertEquals(Color.White.value.toLong(), circles[1][0] as Long)
        assertEquals(3.5f, circles[0].filterIsInstance<Stroke>().single().width, 0f)
        assertEquals(2f, circles[1].filterIsInstance<Stroke>().single().width, 0f)
    }

    @Test
    fun octagonalFrameWouldUndershootCardinalDetentByItsApothem() {
        val radius = 82f
        val center = Offset.Zero
        val topLeft = cyberpunkOctagonVertex(center, radius, 5)
        val topRight = cyberpunkOctagonVertex(center, radius, 6)
        assertEquals(topLeft.y, topRight.y, 1e-4f)
        val topEdgeDistance = abs((topLeft.y + topRight.y) * 0.5f)
        assertEquals(75.75812f, topEdgeDistance, 1e-3f)
        assertTrue(topEdgeDistance < radius)
    }

    @Test
    fun cyberpunkCanvasWiresTrueDetentGuideWhileKeepingOctagonalBaseAndKnob() {
        val center = Offset(100f, 100f)
        val outerRadius = 92f
        val runRingRadius = 70f
        val knobCenter = Offset(112f, 94f)
        val knobRadius = 36f
        val circles = mutableListOf<List<Any?>>()
        val lines = mutableListOf<List<Any?>>()
        val paths = mutableListOf<Long>()
        var rects = 0
        val canvasProxy = Proxy.newProxyInstance(Canvas::class.java.classLoader, arrayOf(Canvas::class.java)) { _, _, _ -> null } as Canvas
        val transformProxy = Proxy.newProxyInstance(DrawTransform::class.java.classLoader, arrayOf(DrawTransform::class.java)) { _, _, _ -> null } as DrawTransform
        val drawContextProxy = Proxy.newProxyInstance(DrawContext::class.java.classLoader, arrayOf(DrawContext::class.java)) { _, method, _ ->
            when {
                method.name == "getCanvas" -> canvasProxy
                method.name == "getTransform" -> transformProxy
                method.name.startsWith("getSize") -> Size(200f, 200f).packedValue
                else -> null
            }
        } as DrawContext
        val scope = Proxy.newProxyInstance(DrawScope::class.java.classLoader, arrayOf(DrawScope::class.java)) { _, method, args ->
            when {
                method.name.startsWith("drawCircle") -> {
                    circles += requireNotNull(args).toList()
                    null
                }

                method.name.startsWith("drawLine") -> {
                    lines += requireNotNull(args).toList()
                    null
                }

                method.name.startsWith("drawPath") -> {
                    paths += requireNotNull(args)[1] as Long
                    null
                }

                method.name.startsWith("drawRect") -> {
                    rects += 1
                    null
                }

                method.name == "getDrawContext" -> drawContextProxy

                else -> error("Unexpected draw call ${method.name}")
            }
        } as DrawScope
        val pathProxy = Proxy.newProxyInstance(Path::class.java.classLoader, arrayOf(Path::class.java)) { _, _, _ -> null } as Path
        val colors = JoystickContrastColors(
            baseFill = Color.DarkGray,
            frostedBaseTint = Color.DarkGray,
            outerBorder = Color.Cyan,
            outerHalo = Color.Black,
            frostedOuterBorder = Color.Cyan,
            frostedOuterHalo = Color.Black,
            runGuideRing = Color.Yellow,
            guideHalo = Color.Black,
            directionTick = Color.Magenta,
            tickHalo = Color.Black,
            knobBorderColor = Color.Cyan,
            knobCenterDot = Color.White,
        )

        scope.drawCyberpunkJoystickReticle(
            center = center,
            outerRadius = outerRadius,
            runRingRadius = runRingRadius,
            knobCenter = knobCenter,
            knobRadius = knobRadius,
            strokePx = 2f,
            outerStrokeWidth = 3.2f,
            colors = colors,
            knobBaseColor = Color.Gray,
            knobBorderColor = Color.Green,
            knobHaloColor = Color.Black,
            octagonPath = pathProxy,
        )

        // Two circular strokes (halo + ring) at the exact physical runRingRadius.
        assertEquals(2, circles.size)
        for (call in circles) {
            assertEquals(runRingRadius, call[1] as Float, 0f)
            assertEquals(center.packedValue, call[2] as Long)
        }
        // Octagonal outer wireframe (8 edges * 2 strokes) + 4 cardinal ticks * 2 + octagonal knob (8 * 2) = 40 lines;
        // no extra 16-line octagonal wireframe is drawn for runRingRadius.
        assertEquals(40, lines.size)
        assertTrue(paths.size >= 2)
        assertEquals(1, rects)
    }
}
