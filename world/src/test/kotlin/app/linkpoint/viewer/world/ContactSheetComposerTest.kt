package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class ContactSheetComposerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun makeTiles(preset: TurnaroundPreset, color: Int = Color.rgb(60, 120, 200)): List<ContactSheetTile> {
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(preset, rig.captureRailAnchorPose())
        return plan.angles.map { angle ->
            val bmp = createBitmap(200, 250, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(color)
            ContactSheetTile(
                index = angle.index,
                label = angle.label,
                pose = angle,
                bitmap = bmp,
            )
        }
    }

    @Test
    fun composeContactSheetSupports2x2_3x2_And4x2WithinMaxEdgeCap() {
        for (preset in TurnaroundPreset.entries) {
            val tiles = makeTiles(preset)
            try {
                val sheet = ContactSheetComposer.composeContactSheet(
                    tiles = tiles,
                    options = ContactSheetOptions(
                        preset = preset,
                        showAngleLabels = true,
                        transparentCutout = false,
                        includePostcardFooter = true,
                        studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                    ),
                    metadata = SnapshotMetadata(regionName = "Atelier", parcelName = "Lookbook Studio"),
                    maxOutputLongEdgePx = 640,
                )
                assertNotNull("Expected sheet for $preset", sheet)
                val out = sheet!!
                assertTrue(out.width in 64..640)
                assertTrue(out.height in 64..640)
                // Caller tile bitmaps must remain intact and non-recycled
                assertTrue(tiles.none { it.bitmap.isRecycled })
                out.recycle()
            } finally {
                ContactSheetComposer.recycleTiles(tiles)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun chromaKeyCutoutMakesChromaGreenBackgroundTransparentWhileKeepingSubjectOpaque() {
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        val tiles = plan.angles.map { angle ->
            val bmp = createBitmap(120, 150, Bitmap.Config.ARGB_8888)
            // Pure Chroma Green backdrop (0.02, 0.78, 0.14) -> approx (5, 199, 36)
            bmp.eraseColor(Color.rgb(5, 199, 36))
            // Draw opaque warm subject patch in the center
            for (y in 50 until 100) {
                for (x in 40 until 80) {
                    bmp.setPixel(x, y, Color.rgb(210, 140, 120))
                }
            }
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
        try {
            val sheet = ContactSheetComposer.composeContactSheet(
                tiles = tiles,
                options = ContactSheetOptions(
                    preset = TurnaroundPreset.LOOKBOOK_4,
                    showAngleLabels = false,
                    transparentCutout = true,
                    includePostcardFooter = false,
                    studioBackdrop = StudioBackdropMode.CHROMA_GREEN,
                ),
                maxOutputLongEdgePx = 512,
            )!!
            // Corner pixel of first cell should be keyed transparent
            val cornerAlpha = Color.alpha(sheet.getPixel(4, 4))
            assertTrue("Expected transparent chroma-key background, got alpha=$cornerAlpha", cornerAlpha < 16)
            // Center of first cell should remain opaque
            val cellCenterX = sheet.width / 4
            val cellCenterY = sheet.height / 4
            val subjectAlpha = Color.alpha(sheet.getPixel(cellCenterX, cellCenterY))
            assertEquals(255, subjectAlpha)
            sheet.recycle()
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun swapTilesAndReplaceTileBitmapUpdateTargetWithoutCorruptingSiblings() {
        val tiles = makeTiles(TurnaroundPreset.LOOKBOOK_4)
        try {
            val swapped = ContactSheetComposer.swapTiles(tiles, 0, 2)
            assertEquals("Back", swapped[0].label)
            assertEquals("Front", swapped[2].label)
            assertEquals(0, swapped[0].index)
            assertEquals(2, swapped[2].index)

            val oldBitmap = swapped[1].bitmap
            val replacement = createBitmap(200, 250, Bitmap.Config.ARGB_8888)
            replacement.eraseColor(Color.RED)
            val replaced = ContactSheetComposer.replaceTileBitmap(
                tiles = swapped,
                tileIndex = 1,
                newBitmap = replacement,
                recycleOld = true,
            )
            assertTrue(oldBitmap.isRecycled)
            assertFalse(replacement.isRecycled)
            assertEquals(replacement, replaced[1].bitmap)
            assertFalse(replaced[0].bitmap.isRecycled)
            assertFalse(replaced[2].bitmap.isRecycled)
            assertFalse(replaced[3].bitmap.isRecycled)
            ContactSheetComposer.recycleTiles(replaced)
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }
}
