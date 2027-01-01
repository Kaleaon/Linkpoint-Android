package app.linkpoint.viewer.world.shared

import app.linkpoint.core.MemoryTrimTier

/**
 * Shared render-thread lifecycle coordinator for renderer scratch buffers and background
 * frame-preparation state across both Filament (`WorldRenderer`) and OpenGL ES
 * (`GlesWorldRenderer`).
 *
 * Subsystems register once during renderer initialization and receive explicit [onMemoryTrim],
 * [onRegionChange], and [onDestroy] notifications on the owning render thread at existing
 * lifecycle boundaries so high-water-mark JVM allocations and stale scene snapshots are
 * reclaimed consistently without concurrent frame races.
 *
 * Render-thread only; intentionally unsynchronized.
 */
internal class RendererScratchLifecycleCoordinator {
    /**
     * Participant whose scratch arrays, draw-item lists, or queued prep state should be
     * reclaimed across memory pressure, region teleports, and renderer teardown.
     */
    interface Subsystem {
        fun onMemoryTrim(tier: MemoryTrimTier) {}

        fun onRegionChange() {}

        fun onDestroy() {}
    }

    private val subsystems = ArrayList<Subsystem>(4)

    val registeredCount: Int
        get() = subsystems.size

    fun register(subsystem: Subsystem) {
        val _ = subsystems.add(subsystem)
    }

    fun register(
        onMemoryTrim: (MemoryTrimTier) -> Unit = {},
        onRegionChange: () -> Unit = {},
        onDestroy: () -> Unit = {},
    ) {
        register(
            object : Subsystem {
                override fun onMemoryTrim(tier: MemoryTrimTier) = onMemoryTrim(tier)

                override fun onRegionChange() = onRegionChange()

                override fun onDestroy() = onDestroy()
            },
        )
    }

    fun onMemoryTrim(tier: MemoryTrimTier) {
        for (i in subsystems.indices) {
            subsystems[i].onMemoryTrim(tier)
        }
    }

    fun onRegionChange() {
        for (i in subsystems.indices) {
            subsystems[i].onRegionChange()
        }
    }

    fun onDestroy() {
        for (i in subsystems.indices) {
            subsystems[i].onDestroy()
        }
    }
}
