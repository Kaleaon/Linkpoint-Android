package app.linkpoint.viewer.data

import androidx.core.content.edit
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings

interface PrefsBuildGridSettings {
    fun loadBuildGridSettings(): BuildGridSettings {
        val prefs = this as Prefs
        return BuildGridSettings(
            frame = BuildCoordinateFrame.fromKey(prefs.sp.getString(Prefs.KEY_BUILD_GRID_FRAME, BuildCoordinateFrame.WORLD.name)),
            snapEnabled = prefs.sp.getBoolean(Prefs.KEY_BUILD_GRID_SNAP_ENABLED, false),
            gridUnitMeters = prefs.sp.getFloat(Prefs.KEY_BUILD_GRID_UNIT_METERS, BuildGridSettings.DEFAULT_GRID_UNIT_METERS),
            snapToSubUnits = prefs.sp.getBoolean(Prefs.KEY_BUILD_GRID_SNAP_SUB_UNITS, false),
            rotationStepDegrees = prefs.sp.getFloat(Prefs.KEY_BUILD_GRID_ROTATION_STEP_DEG, BuildGridSettings.DEFAULT_ROTATION_STEP_DEGREES),
            decimalPrecision = prefs.sp.getInt(Prefs.KEY_BUILD_GRID_DECIMAL_PRECISION, BuildGridSettings.DEFAULT_DECIMAL_PRECISION),
            stretchBothSides = prefs.sp.getBoolean(Prefs.KEY_BUILD_STRETCH_BOTH_SIDES, true),
            stretchTextures = prefs.sp.getBoolean(Prefs.KEY_BUILD_STRETCH_TEXTURES, false),
        ).sanitized()
    }

    fun saveBuildGridSettings(settings: BuildGridSettings) {
        val clean = settings.sanitized()
        (this as Prefs).sp.edit {
            putString(Prefs.KEY_BUILD_GRID_FRAME, clean.frame.name)
            putBoolean(Prefs.KEY_BUILD_GRID_SNAP_ENABLED, clean.snapEnabled)
            putFloat(Prefs.KEY_BUILD_GRID_UNIT_METERS, clean.gridUnitMeters)
            putBoolean(Prefs.KEY_BUILD_GRID_SNAP_SUB_UNITS, clean.snapToSubUnits)
            putFloat(Prefs.KEY_BUILD_GRID_ROTATION_STEP_DEG, clean.rotationStepDegrees)
            putInt(Prefs.KEY_BUILD_GRID_DECIMAL_PRECISION, clean.decimalPrecision)
            putBoolean(Prefs.KEY_BUILD_STRETCH_BOTH_SIDES, clean.stretchBothSides)
            putBoolean(Prefs.KEY_BUILD_STRETCH_TEXTURES, clean.stretchTextures)
        }
    }
}
