package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.view.MotionEvent
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.AvatarTextureSlots
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StylusStrokeEngineTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun sample(
        x: Float,
        y: Float,
        pressure: Float = 0.8f,
        tilt: Float = 0f,
        orientation: Float = 0f,
        toolType: Int = MotionEvent.TOOL_TYPE_STYLUS,
        buttonState: Int = 0,
        eventTimeMs: Long = 100L,
    ): StylusPointerSample = StylusPointerSample(
        x = x,
        y = y,
        pressure = pressure,
        tilt = tilt,
        orientation = orientation,
        toolType = toolType,
        buttonState = buttonState,
        eventTimeMs = eventTimeMs,
    )

    @Test
    fun pressureAndTiltModulateStrokeWidthAndOpacity() {
        val config = SketchBrushConfig(
            baseRadiusPx = 10f,
            baseOpacity = 1f,
            isEraser = false,
        )
        val lightVertical = StylusStrokeEngine.computeStrokePoint(
            sample = sample(100f, 100f, pressure = 0.2f, tilt = 0f),
            config = config,
        )
        val heavyTilted = StylusStrokeEngine.computeStrokePoint(
            sample = sample(120f, 120f, pressure = 0.95f, tilt = 1.0f, orientation = 0.5f),
            config = config,
        )
        assertTrue(
            "Higher pressure + tilt must widen brush radius (${lightVertical.radiusPx} -> ${heavyTilted.radiusPx})",
            heavyTilted.radiusPx > lightVertical.radiusPx,
        )
        assertTrue(
            "Higher pressure must increase stroke opacity (${lightVertical.opacity} -> ${heavyTilted.opacity})",
            heavyTilted.opacity > lightVertical.opacity,
        )
    }

    @Test
    fun eraserToolTypeAndStylusPrimaryButtonEraseToTransparentAlpha() {
        val engine = StylusStrokeEngine()
        val brushConfig = SketchBrushConfig(
            colorArgb = Color.RED,
            baseRadiusPx = 6f,
            baseOpacity = 1f,
            isEraser = false,
        )

        // Paint a solid red stroke across the center of a 64x64 bitmap.
        val _ = engine.beginStroke(sample(10f, 32f, pressure = 1f), brushConfig)
        val _ = engine.appendSamples(listOf(sample(54f, 32f, pressure = 1f)), brushConfig)
        val paintedStroke = engine.endStroke()
        assertNotNull(paintedStroke)
        assertFalse(paintedStroke!!.isEraser)

        // Erase across the center using TOOL_TYPE_ERASER even though config.isEraser == false.
        val _ = engine.beginStroke(sample(32f, 16f, pressure = 1f, toolType = MotionEvent.TOOL_TYPE_ERASER), brushConfig)
        val _ = engine.appendSamples(listOf(sample(32f, 48f, pressure = 1f, toolType = MotionEvent.TOOL_TYPE_ERASER)), brushConfig)
        val eraserStroke = engine.endStroke()
        assertNotNull(eraserStroke)
        assertTrue("TOOL_TYPE_ERASER must force eraser mode", eraserStroke!!.isEraser)

        // Also verify BUTTON_STYLUS_PRIMARY forces eraser mode.
        val _ = engine.beginStroke(
            sample(20f, 32f, pressure = 1f, buttonState = MotionEvent.BUTTON_STYLUS_PRIMARY),
            brushConfig,
        )
        val primaryButtonStroke = engine.endStroke()
        assertNotNull(primaryButtonStroke)
        assertTrue("BUTTON_STYLUS_PRIMARY must force eraser mode", primaryButtonStroke!!.isEraser)

        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            engine.rasterizeTo(bmp)
            val erasedPixel = bmp.getPixel(32, 32)
            assertEquals("Erased center pixel must have transparent alpha", 0, Color.alpha(erasedPixel))
            val paintedPixel = bmp.getPixel(48, 32)
            assertTrue("Non-erased stroke pixel must retain opaque alpha", Color.alpha(paintedPixel) > 200)
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun palmRejectionAndFingerPanZoomRoutingBehaveCorrectly() {
        val engine = StylusStrokeEngine()

        // Before any stylus is detected, single-finger draws normally.
        assertEquals(
            SketchPointerRoute.DRAW,
            engine.routePointer(MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, pointerCount = 1),
        )
        // Two-finger gesture always pans/zooms.
        assertEquals(
            SketchPointerRoute.PAN_ZOOM,
            engine.routePointer(MotionEvent.ACTION_POINTER_DOWN, MotionEvent.TOOL_TYPE_FINGER, pointerCount = 2),
        )

        // Once stylus goes down, stylus draws and finger is rejected as palm.
        assertEquals(
            SketchPointerRoute.DRAW,
            engine.routePointer(MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_STYLUS, pointerCount = 1),
        )
        assertTrue(engine.stylusDetected)
        assertTrue(engine.stylusDown)
        assertEquals(
            SketchPointerRoute.REJECT_PALM,
            engine.routePointer(MotionEvent.ACTION_POINTER_DOWN, MotionEvent.TOOL_TYPE_FINGER, pointerCount = 2),
        )

        // After stylus lifts, finger routes to pan/zoom while stylus/eraser still draw.
        assertEquals(
            SketchPointerRoute.DRAW,
            engine.routePointer(MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_STYLUS, pointerCount = 1),
        )
        assertFalse(engine.stylusDown)
        assertEquals(
            SketchPointerRoute.PAN_ZOOM,
            engine.routePointer(MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, pointerCount = 1),
        )
        assertEquals(
            SketchPointerRoute.DRAW,
            engine.routePointer(MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_ERASER, pointerCount = 1),
        )
    }

    @Test
    fun undoRedoHistoryIsBoundedAndConsistent() {
        val engine = StylusStrokeEngine(maxHistorySteps = 3)
        val config = SketchBrushConfig()
        repeat(5) { idx ->
            val _ = engine.beginStroke(sample(idx * 10f, 10f, toolType = MotionEvent.TOOL_TYPE_FINGER), config)
            assertNotNull(engine.endStroke())
        }
        assertEquals(3, engine.committedStrokes.size)
        assertTrue(engine.canUndo)
        assertFalse(engine.canRedo)

        assertTrue(engine.undo())
        assertEquals(2, engine.committedStrokes.size)
        assertTrue(engine.canRedo)

        assertTrue(engine.redo())
        assertEquals(3, engine.committedStrokes.size)
        assertFalse(engine.canRedo)

        assertTrue(engine.clearAll())
        assertEquals(0, engine.committedStrokes.size)
        assertFalse(engine.hasCommittedStrokes)
        assertTrue(engine.canUndo)
        assertFalse(engine.canRedo)

        assertTrue(engine.undo())
        assertEquals(3, engine.committedStrokes.size)
        assertTrue(engine.hasCommittedStrokes)
        assertTrue(engine.canRedo)

        assertTrue(engine.redo())
        assertEquals(0, engine.committedStrokes.size)
        assertFalse(engine.hasCommittedStrokes)
        assertFalse(engine.canRedo)
    }

    @Test
    fun clearAllIsReversibleAndRestoresExactStrokesAndPixels() {
        val engine = StylusStrokeEngine()
        val redBrush = SketchBrushConfig(colorArgb = Color.RED, baseRadiusPx = 6f, baseOpacity = 1f)
        val blueBrush = SketchBrushConfig(colorArgb = Color.BLUE, baseRadiusPx = 6f, baseOpacity = 1f)

        // Clearing an empty canvas is a no-op and does not pollute undo history.
        assertFalse(engine.clearAll())
        assertFalse(engine.canUndo)
        assertFalse(engine.canRedo)

        val _ = engine.beginStroke(sample(16f, 32f, pressure = 1f), redBrush)
        assertNotNull(engine.endStroke())
        val _ = engine.beginStroke(sample(48f, 32f, pressure = 1f), blueBrush)
        assertNotNull(engine.endStroke())
        val priorStrokes = engine.committedStrokes
        assertEquals(2, priorStrokes.size)

        assertTrue(engine.clearAll())
        assertTrue(engine.committedStrokes.isEmpty())
        assertTrue(engine.canUndo)
        assertFalse(engine.canRedo)

        // Second clear while already empty is a no-op.
        assertFalse(engine.clearAll())

        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            engine.rasterizeTo(bmp)
            assertEquals(0, Color.alpha(bmp.getPixel(16, 32)))
            assertEquals(0, Color.alpha(bmp.getPixel(48, 32)))

            assertTrue(engine.undo())
            assertEquals(priorStrokes, engine.committedStrokes)
            assertTrue(engine.canRedo)
            engine.rasterizeTo(bmp)
            assertTrue(Color.alpha(bmp.getPixel(16, 32)) > 200)
            assertTrue(Color.alpha(bmp.getPixel(48, 32)) > 200)

            assertTrue(engine.redo())
            assertTrue(engine.committedStrokes.isEmpty())
            engine.rasterizeTo(bmp)
            assertEquals(0, Color.alpha(bmp.getPixel(16, 32)))
            assertEquals(0, Color.alpha(bmp.getPixel(48, 32)))
        } finally {
            bmp.recycle()
        }
    }

    @Test
    fun interleavedStrokesAndClearsRespectMaxHistorySteps() {
        val engine = StylusStrokeEngine(maxHistorySteps = 3)
        val config = SketchBrushConfig()
        repeat(6) { idx ->
            val _ = engine.beginStroke(sample(idx * 5f, 12f, toolType = MotionEvent.TOOL_TYPE_FINGER), config)
            assertNotNull(engine.endStroke())
            assertTrue(engine.clearAll())
        }
        var undoSteps = 0
        while (engine.undo()) {
            undoSteps += 1
        }
        assertEquals("Undo history must stay bounded at maxHistorySteps", 3, undoSteps)
    }

    @Test
    fun hotReloadThrottlerLimitsMidStrokeFrequencyAndAlwaysFlushesStrokeEnd() {
        val throttler = LocalTextureHotReloadThrottler(minIntervalMs = 100L)
        assertFalse(throttler.shouldFlushMidStroke(nowMs = 1_000L))
        assertFalse(throttler.shouldFlushOnStrokeEnd())

        throttler.markDirty()
        assertTrue(throttler.shouldFlushMidStroke(nowMs = 1_000L))
        throttler.recordFlushed(nowMs = 1_000L)
        assertFalse(throttler.shouldFlushOnStrokeEnd())

        throttler.markDirty()
        assertFalse(throttler.shouldFlushMidStroke(nowMs = 1_040L))
        assertFalse(throttler.shouldFlushMidStroke(nowMs = 1_099L))
        assertTrue(throttler.shouldFlushMidStroke(nowMs = 1_100L))
        // Stroke-end always reports dirty edits immediately regardless of interval.
        assertTrue(throttler.shouldFlushOnStrokeEnd())

        // Failed flush preserves dirty state for retries/Promote while honoring mid-stroke throttle interval.
        throttler.recordFlushed(nowMs = 1_100L)
        assertFalse(throttler.shouldFlushOnStrokeEnd())
        throttler.recordFlushFailed()
        assertTrue(throttler.shouldFlushOnStrokeEnd())
        assertFalse(throttler.shouldFlushMidStroke(nowMs = 1_150L))
        assertTrue(throttler.shouldFlushMidStroke(nowMs = 1_200L))
    }

    @Test
    fun secondLifeUvTemplatesProvideNormalizedPolylinesAndSlotMapping() {
        assertEquals(SecondLifeUvOverlay.HEAD, SecondLifeUvOverlay.fromBakedSlot(AvatarTextureSlots.HEAD_BAKED))
        assertEquals(SecondLifeUvOverlay.UPPER, SecondLifeUvOverlay.fromBakedSlot(AvatarTextureSlots.UPPER_BAKED))
        assertEquals(SecondLifeUvOverlay.LOWER, SecondLifeUvOverlay.fromBakedSlot(AvatarTextureSlots.LOWER_BAKED))
        assertEquals(SecondLifeUvOverlay.NONE, SecondLifeUvOverlay.fromBakedSlot(AvatarTextureSlots.EYES_BAKED))
        assertEquals(SecondLifeUvOverlay.NONE, SecondLifeUvOverlay.fromBakedSlot(null))

        assertTrue(SecondLifeUvTemplates.polylinesFor(SecondLifeUvOverlay.NONE).isEmpty())
        listOf(SecondLifeUvOverlay.HEAD, SecondLifeUvOverlay.UPPER, SecondLifeUvOverlay.LOWER).forEach { overlay ->
            val polylines = SecondLifeUvTemplates.polylinesFor(overlay)
            assertTrue("$overlay must define UV polylines", polylines.isNotEmpty())
            polylines.forEach { poly ->
                assertTrue(poly.points.size >= 2)
                poly.points.forEach { pt ->
                    assertTrue("u=${pt.u} out of [0,1]", pt.u in 0f..1f)
                    assertTrue("v=${pt.v} out of [0,1]", pt.v in 0f..1f)
                }
            }
        }

        // Canonical top-down SL UPPER layout: arms & hands in top half (v < 0.45), torso in bottom half (v > 0.45).
        val upperPolylines = SecondLifeUvTemplates.polylinesFor(SecondLifeUvOverlay.UPPER)
        val topHalfPolylines = upperPolylines.filter { poly -> poly.points.all { it.v < 0.45f } }
        val bottomHalfPolylines = upperPolylines.filter { poly -> poly.points.all { it.v > 0.45f } }
        assertEquals(
            "Every UPPER wireframe polyline must belong strictly to either the top arm/hand half or bottom torso half",
            upperPolylines.size,
            topHalfPolylines.size + bottomHalfPolylines.size,
        )
        assertTrue("Expected arm and hand polylines above v=0.45", topHalfPolylines.size >= 5)
        assertTrue("Expected front and back torso polylines below v=0.45", bottomHalfPolylines.size >= 8)
        assertTrue(
            "Expected arm wireframe to span top-left island (u <= 0.60, v in 0.02..0.42)",
            topHalfPolylines.any { poly -> poly.closed && poly.points.any { it.u <= 0.06f } && poly.points.any { it.u >= 0.58f } },
        )
        assertTrue(
            "Expected hand wireframe to span top-right island (u >= 0.64, v in 0.02..0.42)",
            topHalfPolylines.any { poly -> poly.closed && poly.points.all { it.u >= 0.64f } },
        )
        assertTrue(
            "Expected front torso wireframe to reach bottom waist seam (v = 0.96)",
            bottomHalfPolylines.any { poly -> poly.closed && poly.points.all { it.u <= 0.48f } && poly.points.any { it.v >= 0.96f } },
        )
        assertTrue(
            "Expected back torso wireframe to reach bottom waist seam (v = 0.96)",
            bottomHalfPolylines.any { poly -> poly.closed && poly.points.all { it.u >= 0.52f } && poly.points.any { it.v >= 0.96f } },
        )

        // LOWER foot wireframes must extend to p.v = 0.99 (v_gl = 0.01 toes).
        val lowerFootPolylines = SecondLifeUvTemplates.polylinesFor(SecondLifeUvOverlay.LOWER)
            .filter { poly -> poly.closed && poly.points.all { it.v >= 0.80f } }
        assertEquals("Expected left and right foot wireframe polygons", 2, lowerFootPolylines.size)
        lowerFootPolylines.forEach { foot ->
            assertTrue(
                "Expected foot wireframe to extend to p.v = 0.99",
                foot.points.any { it.v >= 0.99f },
            )
        }
    }

    @Test
    fun resolveSketchpadCanvasDimensionRespectsTierCap() {
        assertEquals(256, resolveSketchpadCanvasDimension(256))
        assertEquals(512, resolveSketchpadCanvasDimension(512))
        assertEquals(512, resolveSketchpadCanvasDimension(1024))
        assertEquals(64, resolveSketchpadCanvasDimension(64))
    }

    @Test
    fun extractRgbaBottomUpAndCreateMutableBitmapRoundTripPixels() {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        bmp.setPixel(0, 0, Color.argb(255, 250, 100, 50))
        try {
            val extracted = LocalTextureBitmapHelper.extractRgbaBottomUp(bmp)
            assertEquals(16, extracted.width)
            assertEquals(16, extracted.height)
            assertTrue(extracted.hasAlpha)
            // Top-left (y=0) maps to bottom-up row 15.
            val row15Offset = 15 * 16 * 4
            assertEquals(250.toByte(), extracted.rgbaBottomUp[row15Offset])
            assertEquals(100.toByte(), extracted.rgbaBottomUp[row15Offset + 1])
            assertEquals(50.toByte(), extracted.rgbaBottomUp[row15Offset + 2])
            assertEquals(255.toByte(), extracted.rgbaBottomUp[row15Offset + 3])
        } finally {
            bmp.recycle()
        }
        assertNull(
            LocalTextureBitmapHelper.createMutableBitmapFromTextureData(
                TextureData(
                    width = 0,
                    height = 0,
                    levels = emptyList(),
                    hasAlpha = false,
                    isTopDown = false,
                ),
            ),
        )
    }

    @Test
    fun scaleToPowerOfTwoReturnsSameInstanceAndExtractionPreservesCallerBitmap() {
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until 32) {
                for (x in 0 until 32) {
                    bmp.setPixel(x, y, Color.argb(255, (x * 7) and 0xFF, (y * 5) and 0xFF, ((x + y) * 3) and 0xFF))
                }
            }

            val scaled = LocalTextureBitmapHelper.scaleToPowerOfTwo(bmp, maxDimension = 256)
            assertSame("Power-of-two ARGB_8888 source must be returned without copying", bmp, scaled)
            assertFalse(bmp.isRecycled)

            val extracted = LocalTextureBitmapHelper.extractRgbaBottomUp(bmp, maxDimension = 256)
            assertFalse("extractRgbaBottomUp must never recycle caller-owned bitmap", bmp.isRecycled)

            val (squareSize, squareRgba) = LocalTextureBitmapHelper.bitmapToSquarePotRgbaBottomUp(bmp, maxDimension = 256)
            assertFalse("bitmapToSquarePotRgbaBottomUp must never recycle caller-owned bitmap", bmp.isRecycled)
            assertEquals(32, squareSize)
            assertArrayEquals(
                "extractRgbaBottomUp and bitmapToSquarePotRgbaBottomUp must emit identical bottom-up RGBA8 bytes",
                extracted.rgbaBottomUp,
                squareRgba,
            )
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    @Test
    fun strokeEngineScalesUndoHistoryCapByDeviceTierAndTrimsMemory() {
        val constrained = StylusStrokeEngine(DeviceTier.CONSTRAINED)
        val standard = StylusStrokeEngine(DeviceTier.STANDARD)
        val highEnd = StylusStrokeEngine(DeviceTier.HIGH_END)

        assertEquals(StylusStrokeEngine.CONSTRAINED_MAX_HISTORY_STEPS, constrained.maxHistorySteps)
        assertEquals(15, constrained.maxHistorySteps)
        assertEquals(40, standard.maxHistorySteps)
        assertEquals(40, highEnd.maxHistorySteps)

        val config = SketchBrushConfig()
        repeat(25) { idx ->
            val _ = constrained.beginStroke(sample(idx * 2f, 10f, toolType = MotionEvent.TOOL_TYPE_FINGER), config)
            assertNotNull(constrained.endStroke())
        }
        assertEquals(15, constrained.committedStrokes.size)
        var constrainedUndos = 0
        while (constrained.undo()) {
            constrainedUndos += 1
        }
        assertEquals("CONSTRAINED tier must cap undo history at 15 steps", 15, constrainedUndos)

        // Normal trim clears redoStack while preserving undoStack and committed strokes.
        val trimEngine = StylusStrokeEngine(DeviceTier.STANDARD)
        val _ = trimEngine.beginStroke(sample(10f, 10f, toolType = MotionEvent.TOOL_TYPE_FINGER), config)
        assertNotNull(trimEngine.endStroke())
        assertTrue(trimEngine.clearAll())
        val _ = trimEngine.beginStroke(sample(20f, 20f, toolType = MotionEvent.TOOL_TYPE_FINGER), config)
        assertNotNull(trimEngine.endStroke())
        val _ = trimEngine.beginStroke(sample(30f, 30f, toolType = MotionEvent.TOOL_TYPE_FINGER), config)
        assertNotNull(trimEngine.endStroke())
        assertTrue(trimEngine.undo())
        assertTrue(trimEngine.canRedo)

        trimEngine.trimMemory(aggressive = false)
        assertFalse("Normal trim must clear redoStack", trimEngine.canRedo)
        assertEquals("Normal trim must preserve committed strokes", 1, trimEngine.committedStrokes.size)
        assertTrue("Normal trim must preserve undoStack", trimEngine.canUndo)

        // Aggressive trim drops older ClearCanvas snapshots while preserving active stroke & its undo.
        trimEngine.trimMemory(aggressive = true)
        assertFalse(trimEngine.canRedo)
        assertEquals(1, trimEngine.committedStrokes.size)
        assertTrue(trimEngine.undo())
        assertTrue(trimEngine.committedStrokes.isEmpty())
        assertFalse(
            "Aggressive trim must have dropped the older ClearCanvas snapshot behind newer strokes",
            trimEngine.canUndo,
        )
    }

    @Test
    fun hotReloadThrottlerRaisesIntervalUnderMemoryPressure() {
        val throttler = LocalTextureHotReloadThrottler()
        assertEquals(LocalTextureHotReloadThrottler.DEFAULT_MIN_INTERVAL_MS, throttler.currentMinIntervalMs)
        throttler.markDirty()
        assertTrue(throttler.shouldFlushMidStroke(nowMs = 1_000L))
        throttler.recordFlushed(nowMs = 1_000L)

        throttler.setMinIntervalMs(LocalTextureHotReloadThrottler.MEMORY_PRESSURE_MIN_INTERVAL_MS)
        assertEquals(LocalTextureHotReloadThrottler.MEMORY_PRESSURE_MIN_INTERVAL_MS, throttler.currentMinIntervalMs)
        throttler.markDirty()
        assertFalse(throttler.shouldFlushMidStroke(nowMs = 1_200L))
        assertTrue(throttler.shouldFlushMidStroke(nowMs = 1_400L))
    }
}
