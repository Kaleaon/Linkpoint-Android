package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID

class BodyShapePresetsAndInventoryTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun `all five proportional presets resolve valid sex-aware shape-only params`() {
        assertEquals(5, BodyShapeEditorLogic.proportionalPresets.size)
        for (preset in BodyShapeEditorLogic.proportionalPresets) {
            for (isMale in listOf(false, true)) {
                val params = BodyShapeEditorLogic.presetParams(preset.id, isMale)
                assertTrue("Preset ${preset.id} (male=$isMale) must not be empty", params.isNotEmpty())
                assertFalse("Preset ${preset.id} must never alter avatar sex (id=80)", 80 in params)
                for ((paramId, value) in params) {
                    val spec = VisualParams.sliderFor(WearableType.SHAPE, paramId)
                    assertTrue("Param $paramId must be a SHAPE slider", spec != null)
                    assertTrue(
                        "Param $paramId must match sex isMale=$isMale",
                        VisualParams.matchesAvatarSex(spec!!, isMale),
                    )
                    assertTrue(
                        "Value $value for param $paramId must be within [${spec.valueMin}, ${spec.valueMax}]",
                        value in spec.valueMin..spec.valueMax,
                    )
                }
            }
            val femaleParams = BodyShapeEditorLogic.presetParams(preset.id, isMale = false)
            val maleParams = BodyShapeEditorLogic.presetParams(preset.id, isMale = true)
            assertNotEquals("Preset ${preset.id} must be sex-aware", femaleParams, maleParams)
        }
    }

    @Test
    fun `savedShapeInventoryItems filters to non-trash non-link shape wearables`() {
        val rootId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val wornShapeId = UUID.randomUUID()
        val targetShapeAId = UUID.randomUUID()
        val targetShapeBId = UUID.randomUUID()
        val trashShapeId = UUID.randomUUID()
        val skinId = UUID.randomUUID()
        val nullAssetShapeId = UUID.randomUUID()

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 1),
                bodyPartsId to InventoryFolder(id = bodyPartsId, parentId = rootId, name = "Body Parts", typeDefault = 13, version = 1),
                trashId to InventoryFolder(id = trashId, parentId = rootId, name = "Trash", typeDefault = 14, version = 1),
            ),
            items = mapOf(
                bodyPartsId to listOf(
                    InventoryItem(
                        id = wornShapeId,
                        parentId = bodyPartsId,
                        name = "Current Shape",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = UUID.randomUUID(),
                        flags = WearableType.SHAPE.code,
                    ),
                    InventoryItem(
                        id = targetShapeBId,
                        parentId = bodyPartsId,
                        name = "Stylized Shape",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = UUID.randomUUID(),
                        flags = WearableType.SHAPE.code,
                    ),
                    InventoryItem(
                        id = targetShapeAId,
                        parentId = bodyPartsId,
                        name = "Athletic Base",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = UUID.randomUUID(),
                        flags = WearableType.SHAPE.code,
                    ),
                    InventoryItem(
                        id = skinId,
                        parentId = bodyPartsId,
                        name = "My Skin",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = UUID.randomUUID(),
                        flags = WearableType.SKIN.code,
                    ),
                    InventoryItem(
                        id = nullAssetShapeId,
                        parentId = bodyPartsId,
                        name = "Broken Shape",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = UUID(0L, 0L),
                        flags = WearableType.SHAPE.code,
                    ),
                ),
                trashId to listOf(
                    InventoryItem(
                        id = trashShapeId,
                        parentId = trashId,
                        name = "Trashed Shape",
                        assetType = 13,
                        invType = 18,
                        description = "",
                        assetId = UUID.randomUUID(),
                        flags = WearableType.SHAPE.code,
                    ),
                ),
            ),
        )

        val shapes = BodyShapeEditorLogic.savedShapeInventoryItems(inv, excludeItemId = wornShapeId)
        assertEquals(listOf("Athletic Base", "Stylized Shape"), shapes.map { it.name })
    }
}
