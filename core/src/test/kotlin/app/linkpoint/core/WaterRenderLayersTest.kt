package app.linkpoint.core

import app.linkpoint.core.scene.WaterRenderLayers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterRenderLayersTest {
    @Test fun waterLayerIsBitOne() {
        assertEquals(1, WaterRenderLayers.WATER_LAYER)
        assertEquals(0x02, WaterRenderLayers.WATER_LAYER_MASK)
    }

    @Test fun nonCasterLayerIsBitTwo() {
        assertEquals(2, WaterRenderLayers.NON_CASTER_LAYER)
        assertEquals(0x04, WaterRenderLayers.NON_CASTER_LAYER_MASK)
    }

    @Test fun defaultLayerIsBitZero() {
        assertEquals(0x01, WaterRenderLayers.DEFAULT_LAYER_MASK)
    }

    @Test fun mainViewShowsDefaultWaterAndNonCaster() {
        assertEquals(0x07, WaterRenderLayers.MAIN_VIEW_LAYERS)
        assertTrue(WaterRenderLayers.waterVisible(WaterRenderLayers.MAIN_VIEW_LAYERS))
        assertTrue(WaterRenderLayers.nonCasterVisible(WaterRenderLayers.MAIN_VIEW_LAYERS))
    }

    @Test fun refractionViewShowsDefaultAndNonCasterWithoutWater() {
        assertEquals(0x05, WaterRenderLayers.REFRACTION_VIEW_LAYERS)
        assertFalse(WaterRenderLayers.waterVisible(WaterRenderLayers.REFRACTION_VIEW_LAYERS))
        assertTrue(WaterRenderLayers.nonCasterVisible(WaterRenderLayers.REFRACTION_VIEW_LAYERS))
    }

    @Test fun projectorShadowViewExcludesWaterAndNonCasters() {
        assertEquals(0x01, WaterRenderLayers.PROJECTOR_SHADOW_VIEW_LAYERS)
        assertFalse(WaterRenderLayers.waterVisible(WaterRenderLayers.PROJECTOR_SHADOW_VIEW_LAYERS))
        assertFalse(WaterRenderLayers.nonCasterVisible(WaterRenderLayers.PROJECTOR_SHADOW_VIEW_LAYERS))
    }

    @Test fun layerMaskSelectAndValues() {
        assertEquals(0x03, WaterRenderLayers.WATER_LAYER_SELECT)
        assertEquals(0x02, WaterRenderLayers.WATER_LAYER_VALUES)
        assertEquals(0x05, WaterRenderLayers.NON_CASTER_LAYER_SELECT)
        assertEquals(0x04, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
        assertEquals(0x01, WaterRenderLayers.CASTER_LAYER_VALUES)
    }

    @Test fun defaultRenderableMovesToWaterOnly() {
        assertEquals(0x02, WaterRenderLayers.waterOnlyLayerMask(0x01))
    }

    @Test fun defaultRenderableMovesToNonCasterOnly() {
        val nonCasterMask = WaterRenderLayers.nonCasterOnlyLayerMask(WaterRenderLayers.DEFAULT_LAYER_MASK)
        assertEquals(0x04, nonCasterMask)
        assertTrue(WaterRenderLayers.isOnNonCasterLayer(nonCasterMask))
        assertFalse(WaterRenderLayers.isOnWaterLayer(nonCasterMask))
        assertTrue(nonCasterMask and WaterRenderLayers.MAIN_VIEW_LAYERS != 0)
        assertTrue(nonCasterMask and WaterRenderLayers.REFRACTION_VIEW_LAYERS != 0)
        assertEquals(0, nonCasterMask and WaterRenderLayers.PROJECTOR_SHADOW_VIEW_LAYERS)
    }

    @Test fun waterOnlyKeepsHigherBits() {
        // Bits above 1 are untouched: 0xFF -> 0xFE (bit 0 cleared, bit 1 set).
        assertEquals(0xFE, WaterRenderLayers.waterOnlyLayerMask(0xFF))
    }

    @Test fun nonCasterOnlyKeepsUnrelatedBits() {
        // Bits other than 0 and 2 are untouched: 0xFF -> 0xFE (bit 0 cleared, bit 2 kept set).
        assertEquals(0xFE, WaterRenderLayers.nonCasterOnlyLayerMask(0xFF))
        assertEquals(0x04, WaterRenderLayers.nonCasterOnlyLayerMask(0x04))
    }

    @Test fun waterOnlyIsIdempotent() {
        assertEquals(0x02, WaterRenderLayers.waterOnlyLayerMask(0x02))
    }

    @Test fun isOnWaterLayer() {
        assertTrue(WaterRenderLayers.isOnWaterLayer(0x02))
        assertTrue(WaterRenderLayers.isOnWaterLayer(0x03))
        assertFalse(WaterRenderLayers.isOnWaterLayer(0x01))
        assertFalse(WaterRenderLayers.isOnWaterLayer(0x00))
    }

    @Test fun isOnNonCasterLayer() {
        assertTrue(WaterRenderLayers.isOnNonCasterLayer(0x04))
        assertTrue(WaterRenderLayers.isOnNonCasterLayer(0x05))
        assertFalse(WaterRenderLayers.isOnNonCasterLayer(0x01))
        assertFalse(WaterRenderLayers.isOnNonCasterLayer(0x02))
        assertFalse(WaterRenderLayers.isOnNonCasterLayer(0x00))
    }

    @Test fun waterVisiblePredicate() {
        assertTrue(WaterRenderLayers.waterVisible(0x02))
        assertTrue(WaterRenderLayers.waterVisible(0xFF))
        assertFalse(WaterRenderLayers.waterVisible(0x01))
        assertFalse(WaterRenderLayers.waterVisible(0x00))
    }

    @Test fun nonCasterVisiblePredicate() {
        assertTrue(WaterRenderLayers.nonCasterVisible(0x04))
        assertTrue(WaterRenderLayers.nonCasterVisible(0xFF))
        assertFalse(WaterRenderLayers.nonCasterVisible(0x01))
        assertFalse(WaterRenderLayers.nonCasterVisible(0x02))
        assertFalse(WaterRenderLayers.nonCasterVisible(0x00))
    }
}
