package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AttachmentLocalTransform
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class AttachmentFitPresetStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun saveReloadRenameAndDeleteRestoreExactTransformAcrossAppRestarts() {
        val backingFile = File(tempFolder.root, "attachment_fit_presets.json")
        val itemId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val key = AttachmentFitPresetStore.attachmentKeyFor(itemId, "Moonstone Drop Earring (L)")
        val expectedTransform = AttachmentLocalTransform(
            position = Vec3(0.0145f, -0.0085f, 0.023f),
            rotation = Quat.fromEulerDegrees(12.5f, -7.25f, 31.0f).normalized(),
            scale = Vec3(0.032f, 0.018f, 0.064f),
        )

        val store1 = AttachmentFitPresetStore(backingFile)
        val saved = store1.savePreset(
            attachmentKey = key,
            name = "Lobe Default",
            attachmentPoint = 13, // Left Ear
            transform = expectedTransform,
            nowMs = 10_000L,
        )

        // Simulate app restart with a fresh store instance reading the same file.
        val store2 = AttachmentFitPresetStore(backingFile)
        val reloaded = store2.presetsFor(key)
        assertEquals(1, reloaded.size)
        val preset = reloaded.single()
        assertEquals(saved.id, preset.id)
        assertEquals("Lobe Default", preset.name)
        assertEquals(13, preset.attachmentPoint)

        val restored = preset.toLocalTransform()
        assertEquals(expectedTransform.position.x, restored.position.x, 1e-6f)
        assertEquals(expectedTransform.position.y, restored.position.y, 1e-6f)
        assertEquals(expectedTransform.position.z, restored.position.z, 1e-6f)
        assertEquals(expectedTransform.rotation.x, restored.rotation.x, 1e-6f)
        assertEquals(expectedTransform.rotation.y, restored.rotation.y, 1e-6f)
        assertEquals(expectedTransform.rotation.z, restored.rotation.z, 1e-6f)
        assertEquals(expectedTransform.rotation.w, restored.rotation.w, 1e-6f)
        assertEquals(expectedTransform.scale.x, restored.scale.x, 1e-6f)
        assertEquals(expectedTransform.scale.y, restored.scale.y, 1e-6f)
        assertEquals(expectedTransform.scale.z, restored.scale.z, 1e-6f)

        // Rename and verify across another fresh instance.
        val renamed = store2.renamePreset(saved.id, "High Piercing", nowMs = 20_000L)
        assertNotNull(renamed)
        assertEquals("High Piercing", AttachmentFitPresetStore(backingFile).presetsFor(key).single().name)

        // Delete and verify empty.
        assertTrue(store2.deletePreset(saved.id))
        assertFalse(store2.deletePreset(saved.id))
        assertTrue(AttachmentFitPresetStore(backingFile).presetsFor(key).isEmpty())
    }

    @Test
    fun attachmentKeyFallsBackToNormalizedObjectNameWhenItemUuidIsNull() {
        val k1 = AttachmentFitPresetStore.attachmentKeyFor(null, "  Fairy Wings (Unrigged) ")
        val k2 = AttachmentFitPresetStore.attachmentKeyFor(null, "fairy wings (unrigged)")
        assertEquals("name:fairy wings (unrigged)", k1)
        assertEquals(k1, k2)
    }
}
