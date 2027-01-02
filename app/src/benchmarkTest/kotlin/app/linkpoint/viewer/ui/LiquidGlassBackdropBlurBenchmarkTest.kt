package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.UiEffectsPolicy
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurElement
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.graphics.BlurEffect as ComposeBlurEffect
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect

/**
 * Deterministic JVM microbenchmarks for [LiquidGlassBackdropBlurElement] and
 * [LiquidGlassBackdropBlurNode] measuring steady-state cached [ComposeRenderEffect] reuse
 * versus radius/density invalidation and reallocation across layer placement passes.
 */
class LiquidGlassBackdropBlurBenchmarkTest {

    private class RecordingGraphicsLayerScope(
        override var density: Float,
    ) : GraphicsLayerScope by GraphicsLayerScope() {
        override var renderEffect: ComposeRenderEffect? = null
    }

    private class BenchmarkPlaceable(
        private val layerScope: RecordingGraphicsLayerScope,
    ) : Placeable() {
        init {
            measuredSize = IntSize(width = 320, height = 180)
        }

        override fun get(alignmentLine: AlignmentLine): Int = AlignmentLine.Unspecified

        override fun placeAt(
            position: IntOffset,
            zIndex: Float,
            layerBlock: (GraphicsLayerScope.() -> Unit)?,
        ) {
            if (layerBlock != null) {
                layerScope.layerBlock()
            } else {
                layerScope.renderEffect = null
            }
        }
    }

    private class BenchmarkPlacementScope : Placeable.PlacementScope() {
        override val parentWidth: Int = 320
        override val parentLayoutDirection: LayoutDirection = LayoutDirection.Ltr
    }

    private class BenchmarkMeasurable(
        private val placeable: Placeable,
    ) : Measurable {
        override val parentData: Any? = null

        override fun measure(constraints: Constraints): Placeable = placeable

        override fun minIntrinsicWidth(height: Int): Int = 320

        override fun maxIntrinsicWidth(height: Int): Int = 320

        override fun minIntrinsicHeight(width: Int): Int = 180

        override fun maxIntrinsicHeight(width: Int): Int = 180
    }

    private class BenchmarkMeasureScope(
        override var density: Float,
    ) : MeasureScope {
        private val placementScope = BenchmarkPlacementScope()

        override val fontScale: Float = 1f
        override val layoutDirection: LayoutDirection = LayoutDirection.Ltr

        override fun layout(
            width: Int,
            height: Int,
            alignmentLines: Map<AlignmentLine, Int>,
            placementBlock: Placeable.PlacementScope.() -> Unit,
        ): MeasureResult = object : MeasureResult {
            override val width: Int = width
            override val height: Int = height
            override val alignmentLines: Map<AlignmentLine, Int> = alignmentLines

            override fun placeChildren() {
                placementScope.placementBlock()
            }
        }
    }

    @Test
    fun benchmarkBackdropBlurRenderEffectCacheReuseAndInvalidation() {
        val constraints = Constraints.fixed(width = 320, height = 180)
        var steadyAllocations = 0
        val steadyLayerScope = RecordingGraphicsLayerScope(density = 2.0f)
        val steadyMeasureScope = BenchmarkMeasureScope(density = 2.0f)
        val steadyMeasurable = BenchmarkMeasurable(BenchmarkPlaceable(steadyLayerScope))
        val steadyElement = LiquidGlassBackdropBlurElement(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 16f,
        )
        val steadyNode = LiquidGlassBackdropBlurNode(
            active = steadyElement.active,
            surfaceTreatment = steadyElement.surfaceTreatment,
            glassEffectsEnabled = steadyElement.glassEffectsEnabled,
            backdropBlurAllowed = steadyElement.backdropBlurAllowed,
            blurRadiusDp = steadyElement.blurRadiusDp,
            sdkInt = UiEffectsPolicy.MIN_BACKDROP_BLUR_API,
            renderEffectFactory = { radiusPx ->
                steadyAllocations++
                ComposeBlurEffect(radiusX = radiusPx, radiusY = radiusPx)
            },
        )

        // Prime steady-state cache and verify single allocation + reference reuse.
        with(steadyNode) {
            steadyMeasureScope.measure(steadyMeasurable, constraints).placeChildren()
        }
        val initialCachedEffect = steadyLayerScope.renderEffect
        assertTrue("Expected initial RenderEffect to be created", initialCachedEffect != null)
        assertEquals("Expected exactly one initial RenderEffect allocation", 1, steadyAllocations)

        steadyElement.update(steadyNode)
        with(steadyNode) {
            steadyMeasureScope.measure(steadyMeasurable, constraints).placeChildren()
        }
        assertEquals("Expected steady-state pass to reuse cached RenderEffect", 1, steadyAllocations)
        assertSame(initialCachedEffect, steadyLayerScope.renderEffect)

        var invalidationAllocations = 0
        val invLayerScope = RecordingGraphicsLayerScope(density = 2.0f)
        val invMeasureScope = BenchmarkMeasureScope(density = 2.0f)
        val invMeasurable = BenchmarkMeasurable(BenchmarkPlaceable(invLayerScope))
        val invNode = LiquidGlassBackdropBlurNode(
            active = true,
            surfaceTreatment = SurfaceTreatment.FROSTED,
            glassEffectsEnabled = true,
            backdropBlurAllowed = true,
            blurRadiusDp = 16f,
            sdkInt = UiEffectsPolicy.MIN_BACKDROP_BLUR_API,
            renderEffectFactory = { radiusPx ->
                invalidationAllocations++
                ComposeBlurEffect(radiusX = radiusPx, radiusY = radiusPx)
            },
        )
        val radii = floatArrayOf(12f, 16f, 20f, 24f)

        fun runSteadyCacheReuseBatch(blackhole: BenchmarkBlackhole): Int {
            var applied = 0
            repeat(2_000) {
                steadyElement.update(steadyNode)
                with(steadyNode) {
                    steadyMeasureScope.measure(steadyMeasurable, constraints).placeChildren()
                }
                if (steadyLayerScope.renderEffect != null) {
                    applied++
                }
            }
            blackhole.consume(applied)
            return applied
        }

        fun runRadiusInvalidationBatch(blackhole: BenchmarkBlackhole): Int {
            var applied = 0
            for (i in 0 until 1_000) {
                val radius = radii[i and 3]
                val density = if ((i and 4) == 0) 2.0f else 3.0f
                invLayerScope.density = density
                invMeasureScope.density = density
                invNode.update(
                    active = true,
                    surfaceTreatment = SurfaceTreatment.FROSTED,
                    glassEffectsEnabled = true,
                    backdropBlurAllowed = true,
                    blurRadiusDp = radius,
                )
                with(invNode) {
                    invMeasureScope.measure(invMeasurable, constraints).placeChildren()
                }
                if (invLayerScope.renderEffect != null) {
                    applied++
                }
            }
            blackhole.consume(applied)
            return applied
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        repeat(30) {
            val _ = runSteadyCacheReuseBatch(blackhole)
            val _ = runRadiusInvalidationBatch(blackhole)
        }

        val allocationsBeforeMeasuredSteady = steadyAllocations
        val allocationsBeforeMeasuredInvalidation = invalidationAllocations

        val samples = 40
        val steadySamplesNs = LongArray(samples)
        val invalidationSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val v0 = runSteadyCacheReuseBatch(blackhole)
            steadySamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(v0)

            val t1 = System.nanoTime()
            val v1 = runRadiusInvalidationBatch(blackhole)
            invalidationSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(v1)
        }

        val flushedBlackhole = blackhole.flush()
        assertEquals(
            "Steady-state blur cache must not reallocate RenderEffect during measured passes",
            allocationsBeforeMeasuredSteady,
            steadyAllocations,
        )
        assertEquals(
            "Radius/density invalidation passes must reallocate once per changed pass",
            allocationsBeforeMeasuredInvalidation + samples * 1_000,
            invalidationAllocations,
        )
        assertTrue("Expected blackhole to consume blur benchmark results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "LiquidGlassBackdropBlurBenchmarkTest",
            metric = "backdrop_blur_cache_hit_2000_passes",
            samplesNanos = steadySamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "LiquidGlassBackdropBlurBenchmarkTest",
            metric = "backdrop_blur_radius_invalidation_1000_passes",
            samplesNanos = invalidationSamplesNs,
            unit = "ms",
        )
    }
}
