package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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
        val relativePath = "app/src/main/kotlin/app/linkpoint/viewer/ui/VirtualTouchJoystick.kt"
        val joystick = listOf(File(relativePath), File(relativePath.removePrefix("app/")))
            .firstOrNull { it.isFile }?.readText() ?: error("Missing joystick source")
        val start = joystick.indexOf("drawCyberpunkOctagonWireframe(")
        val end = joystick.indexOf("return@Canvas", start)
        assertTrue(start in 0 until end)
        val branch = joystick.substring(start, end)
        assertTrue(branch.contains("drawCyberpunkOctagonWireframe(\n                    center = center,\n                    radius = outerRadius,"))
        assertTrue(branch.contains("drawCyberpunkOctagonWireframe(\n                    center = knobCenter,\n                    radius = knobRadius,"))
        assertTrue(branch.contains("drawCyberpunkCircularRunDetentGuide(\n                    center = center,\n                    radius = runRingRadius,"))
        assertFalse(branch.contains("drawCyberpunkOctagonWireframe(\n                    center = center,\n                    radius = runRingRadius,"))
    }
}
