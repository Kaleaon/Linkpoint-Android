package app.linkpoint.buildlogic

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesignTokenCodegenTest {
    @Test
    fun renderEmitsCanonicalColorSchemeOverridesForMaterialDesignPalettes() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected canonical-tokens.json at ${snapshot.absolutePath}", snapshot.isFile)

        val generated = DesignTokenCodegen.render(snapshot)
        val palettesKt = requireNotNull(generated["GeneratedCanonicalPalettes.kt"])

        assertTrue(
            "Expected PaletteColorSchemeOverrides block for material_design",
            palettesKt.contains("private fun paletteMaterialDesign(): PaletteDef =") &&
                palettesKt.contains("secondaryContainer = 0xFFCAC7D2,") &&
                palettesKt.contains("onSecondaryContainer = 0xFF21005D,") &&
                palettesKt.contains("tertiaryContainer = 0xFFDBC8CE,") &&
                palettesKt.contains("onTertiaryContainer = 0xFF21005D,") &&
                palettesKt.contains("errorContainer = 0xFFFFDAD6,") &&
                palettesKt.contains("onErrorContainer = 0xFF410002,") &&
                palettesKt.contains("surfaceVariant = 0xFFE7E0EC,") &&
                palettesKt.contains("outline = 0xFF877A93,"),
        )
        assertTrue(
            "Expected PaletteColorSchemeOverrides block for material_design_dark",
            palettesKt.contains("private fun paletteMaterialDesignDark(): PaletteDef =") &&
                palettesKt.contains("secondaryContainer = 0xFF4C3B68,") &&
                palettesKt.contains("onSecondaryContainer = 0xFFFFFFFF,") &&
                palettesKt.contains("tertiaryContainer = 0xFFB8305B,") &&
                palettesKt.contains("onTertiaryContainer = 0xFFFFFFFF,") &&
                palettesKt.contains("errorContainer = 0xFF93000A,") &&
                palettesKt.contains("onErrorContainer = 0xFFFFDAD6,") &&
                palettesKt.contains("surfaceVariant = 0xFF49454F,") &&
                palettesKt.contains("outline = 0xFFA7A3AE,"),
        )
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun renderOmitsColorSchemeOverridesWhenAbsentFromSnapshot() {
        val snapshot = File("../app/src/main/design-tokens/canonical-tokens.json")
        val parsed = JsonSlurper().parse(snapshot) as MutableMap<String, Any?>
        val palettes = parsed["palettes"] as List<MutableMap<String, Any?>>
        for (palette in palettes) {
            palette.remove("colorScheme")
        }
        val tempFile = Files.createTempFile("canonical-tokens-no-cs-", ".json").toFile()
        try {
            tempFile.writeText(JsonOutput.toJson(parsed))
            val generated = DesignTokenCodegen.render(tempFile)
            val palettesKt = requireNotNull(generated["GeneratedCanonicalPalettes.kt"])
            assertFalse(
                "Palettes without colorScheme must not emit PaletteColorSchemeOverrides",
                palettesKt.contains("colorScheme = PaletteColorSchemeOverrides("),
            )
        } finally {
            tempFile.delete()
        }
    }
}
