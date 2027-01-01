package app.linkpoint.viewer.world

import android.graphics.Bitmap
import app.linkpoint.core.scene.TurnaroundAnglePose

/** One captured angle tile in a turnaround contact sheet. */
data class ContactSheetTile(
    val index: Int,
    val label: String,
    val pose: TurnaroundAnglePose,
    val bitmap: Bitmap,
)
