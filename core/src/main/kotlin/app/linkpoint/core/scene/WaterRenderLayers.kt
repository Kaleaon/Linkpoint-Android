package app.linkpoint.core.scene

/**
 * Filament layer assignment for the water render-target pass (studio-plan
 * water prims, Phase 5 track, step (c)+(d)).
 *
 * Filament layers are an 8-bit mask. A renderable defaults to layer 0 only
 * (mask 0x01 — RenderableManager.h: "By default, this is 0x1") and a View
 * shows only layer 0 by default (View.h: "By default, only layer 0
 * (bitmask 0x01) is visible"). So water entities live on their own layer
 * bit and both Views opt in/out explicitly:
 *
 * - the main View shows layer 0 + the water layer ([MAIN_VIEW_LAYERS]);
 * - the refraction View shows layer 0 only ([REFRACTION_VIEW_LAYERS]),
 *   so the offscreen target holds the scene behind the water.
 *
 * Bit 1 is the trunk choice for water; no other layer is assigned yet, so
 * bit 1 is free for the whole water set (region water, prim-water surfaces
 * and finite-box walls). The underwater variant swaps material instances on
 * the same surface entity, so it needs no separate layer.
 *
 * This object is pure (no Filament dependency) so the assignment is pinned
 * by JVM unit tests ([WaterRenderLayersTest]); the app code only passes
 * these constants to the Filament builders.
 */
object WaterRenderLayers {
    /** Bit index of the water layer. */
    const val WATER_LAYER = 1

    /** Mask with only the water bit set. */
    const val WATER_LAYER_MASK = 0x02

    /** Bit index of the planar mirror layer (excluded from PlanarMirrorPass and LocalProbeCapturePass). */
    const val MIRROR_LAYER = 2

    /** Mask with only the planar mirror bit set. */
    const val MIRROR_LAYER_MASK = 0x04

    /** Mask with only the default layer (layer 0) set. */
    const val DEFAULT_LAYER_MASK = 0x01

    /** Layers the main View shows: default + water. */
    const val MAIN_VIEW_LAYERS = DEFAULT_LAYER_MASK or WATER_LAYER_MASK // 0x03

    /** Layers the main View shows when planar mirrors are enabled: default + water + mirror. */
    const val MAIN_VIEW_WITH_MIRROR_LAYERS = DEFAULT_LAYER_MASK or WATER_LAYER_MASK or MIRROR_LAYER_MASK // 0x07

    /** Layers the refraction View shows: default only — water excluded. */
    const val REFRACTION_VIEW_LAYERS = DEFAULT_LAYER_MASK // 0x01

    /** Layers the planar mirror View shows: default + water — mirror layer excluded to prevent self-reflection. */
    const val MIRROR_VIEW_LAYERS = DEFAULT_LAYER_MASK or WATER_LAYER_MASK // 0x03

    /** Layers the local probe cubemap capture View shows: default + water — mirror layer excluded. */
    const val PROBE_CAPTURE_VIEW_LAYERS = DEFAULT_LAYER_MASK or WATER_LAYER_MASK // 0x03

    /**
     * The `select` argument for `RenderableManager.Builder.layerMask` when
     * moving an entity onto the water layer: bits 0 and 1 are the ones this
     * pass owns, everything above bit 1 is left alone.
     */
    const val WATER_LAYER_SELECT = DEFAULT_LAYER_MASK or WATER_LAYER_MASK // 0x03

    /**
     * The `values` argument paired with [WATER_LAYER_SELECT]: bit 1 set,
     * bit 0 clear — the entity ends up on the water layer only.
     */
    const val WATER_LAYER_VALUES = WATER_LAYER_MASK // 0x02

    /**
     * The `select` argument for `RenderableManager.Builder.layerMask` when
     * moving a planar mirror entity onto [MIRROR_LAYER]: bits 0 and 2 are owned,
     * leaving water and higher bits untouched.
     */
    const val MIRROR_LAYER_SELECT = DEFAULT_LAYER_MASK or MIRROR_LAYER_MASK // 0x05

    /**
     * The `values` argument paired with [MIRROR_LAYER_SELECT]: bit 2 set,
     * bit 0 clear — the entity ends up on [MIRROR_LAYER] only.
     */
    const val MIRROR_LAYER_VALUES = MIRROR_LAYER_MASK // 0x04

    /**
     * The renderable mask that results from moving [mask] onto the water
     * layer only: bits 0–1 are replaced by [WATER_LAYER_VALUES], all higher
     * bits are kept. A default renderable (0x01) becomes 0x02.
     */
    fun waterOnlyLayerMask(mask: Int): Int = (mask and WATER_LAYER_SELECT.inv()) or WATER_LAYER_VALUES

    /**
     * The renderable mask that results from moving [mask] onto the mirror
     * layer only: bits 0 and 2 are replaced by [MIRROR_LAYER_VALUES], all other
     * bits are kept. A default renderable (0x01) becomes 0x04.
     */
    fun mirrorOnlyLayerMask(mask: Int): Int = (mask and MIRROR_LAYER_SELECT.inv()) or MIRROR_LAYER_VALUES

    /** True when [mask] has the water bit set. */
    fun isOnWaterLayer(mask: Int): Boolean = mask and WATER_LAYER_MASK != 0

    /** True when a View showing [visibleLayers] renders the water layer. */
    fun waterVisible(visibleLayers: Int): Boolean = visibleLayers and WATER_LAYER_MASK != 0

    /** True when [mask] has the mirror bit set. */
    fun isOnMirrorLayer(mask: Int): Boolean = mask and MIRROR_LAYER_MASK != 0

    /** True when a View showing [visibleLayers] renders the mirror layer. */
    fun mirrorVisible(visibleLayers: Int): Boolean = visibleLayers and MIRROR_LAYER_MASK != 0
}
