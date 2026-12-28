package app.linkpoint.viewer.ui

fun formatParcelPassHoursInput(passHours: Float): String {
    if (!passHours.isFinite() || passHours <= 0f) return "0"
    return if (passHours % 1f == 0f) {
        passHours.toInt().toString()
    } else {
        passHours.toString()
    }
}

const val PARCEL_GRID_MIN_ZOOM = 1f
const val PARCEL_GRID_MAX_ZOOM = 4f
