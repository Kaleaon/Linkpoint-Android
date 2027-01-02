package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

class UiSoundInventoryPickerLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `collectSoundItems filters by ASSET_SOUND and valid UUID, matches query, and sorts with locale Collator`() {
        val folderA = UUID(0, 1)
        val folderB = UUID(0, 2)
        val bellId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val chimeId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val alphaId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val textureId = UUID.fromString("44444444-4444-4444-8444-444444444444")

        val bell = InventoryItem(UUID(1, 1), folderA, "Zeta Bell", InventoryActionLogic.ASSET_SOUND, 1, "loud alert", bellId)
        val chime = InventoryItem(UUID(1, 2), folderB, "Crystal Chime", InventoryActionLogic.ASSET_SOUND, 1, "soft tone", chimeId)
        val alpha = InventoryItem(UUID(1, 3), folderA, "alpha ping", InventoryActionLogic.ASSET_SOUND, 1, "ping", alphaId)
        val sentinel = InventoryItem(UUID(1, 4), folderA, "Sentinel Sound", InventoryActionLogic.ASSET_SOUND, 1, "", Messages.NULL_UUID)
        val nullAsset = InventoryItem(UUID(1, 5), folderA, "Null Asset Sound", InventoryActionLogic.ASSET_SOUND, 1, "", null)
        val texture = InventoryItem(UUID(1, 6), folderB, "Chime Texture", InventoryActionLogic.ASSET_TEXTURE, 0, "chime", textureId)

        val items = mapOf(
            folderA to listOf(bell, alpha, sentinel, nullAsset),
            folderB to listOf(chime, texture),
        )

        val all = UiSoundInventoryPickerLogic.collectSoundItems(items, query = "", locale = Locale.US)
        assertEquals(listOf(alpha, chime, bell), all)

        // Query matches by name, description, and assetId case-insensitively.
        assertEquals(listOf(chime), UiSoundInventoryPickerLogic.collectSoundItems(items, query = "  chime ", locale = Locale.US))
        assertEquals(listOf(bell), UiSoundInventoryPickerLogic.collectSoundItems(items, query = "LOUD ALERT", locale = Locale.US))
        assertEquals(listOf(alpha), UiSoundInventoryPickerLogic.collectSoundItems(items, query = alphaId.toString().uppercase(Locale.US), locale = Locale.US))
    }

    @Test
    fun `collectSoundItemsOffMainThread executes on injected background dispatcher`() = runBlocking {
        val folderId = UUID(0, 1)
        val soundId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val sound = InventoryItem(UUID(1, 1), folderId, "Bell", InventoryActionLogic.ASSET_SOUND, 1, "", soundId)
        val callerThread = Thread.currentThread().name
        var observedThread: String? = null
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "sound-picker-logic-worker")
        }
        val worker = executor.asCoroutineDispatcher()
        try {
            val result = UiSoundInventoryPickerLogic.collectSoundItemsOffMainThread(
                items = mapOf(folderId to listOf(sound)),
                query = "bell",
                locale = Locale.US,
                dispatcher = object : kotlinx.coroutines.CoroutineDispatcher() {
                    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: kotlinx.coroutines.Runnable) {
                        worker.dispatch(context) {
                            observedThread = Thread.currentThread().name
                            block.run()
                        }
                    }
                },
            )
            assertEquals(listOf(sound), result)
            assertEquals("sound-picker-logic-worker", observedThread)
            assertTrue(observedThread != callerThread)
        } finally {
            val _ = executor.shutdownNow()
        }
    }
}
