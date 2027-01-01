package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.CoreTrace

/**
 * Unified Perfetto trace sections shared by Filament (`WorldRenderer.doFrame`,
 * `WorldRenderer.renderExternalOnlyFrame`) and OpenGL ES (`GlesWorldRenderer.doFrame`) so
 * `ResilientFrameTimingMetric` captures identical frame, render, and swap slices across all
 * render paths and skips tracing cleanly when disabled.
 */
internal object WorldFrameTrace {
    const val SECTION_FRAME: String = "Linkpoint.Frame"
    const val SECTION_RENDER: String = "Linkpoint.Render"

    /**
     * Non-exported structural wrapper around [SECTION_GPU_SUBMIT_SWAP]. Intentionally excluded from
     * `PerfettoTraceCatalog` macrobenchmark metric extraction because swap timing is exported via
     * [SECTION_GPU_SUBMIT_SWAP].
     */
    const val SECTION_SWAP: String = "Linkpoint.Swap"
    const val SECTION_GPU_SUBMIT_SWAP: String = "Linkpoint.GpuSubmitSwap"
    const val SECTION_FIRST_3D_FRAME: String = "Linkpoint.First3DFrame"
    const val SECTION_REGION_FIRST_3D_FRAME: String = "Linkpoint.RegionFirst3DFrame"

    inline fun <T> frame(block: () -> T): T = CoreTrace.section(SECTION_FRAME, block)

    inline fun <T> render(block: () -> T): T = CoreTrace.section(SECTION_RENDER, block)

    inline fun <T> swapAndSubmit(block: () -> T): T = CoreTrace.section(SECTION_SWAP) {
        CoreTrace.section(SECTION_GPU_SUBMIT_SWAP, block)
    }

    inline fun <T> first3DFrame(block: () -> T): T = CoreTrace.section(SECTION_FIRST_3D_FRAME, block)

    inline fun <T> regionFirst3DFrame(block: () -> T): T = CoreTrace.section(SECTION_REGION_FIRST_3D_FRAME, block)
}
