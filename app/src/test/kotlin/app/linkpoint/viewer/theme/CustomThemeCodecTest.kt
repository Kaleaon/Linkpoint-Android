package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomThemeCodecTest {

    @Test
    fun editableTokensAndContrastPairsMatchUpstreamSchema() {
        assertEquals(15, CustomThemeCodec.EDITABLE_THEME_TOKENS.size)
        assertEquals(
            setOf("onerr", "onok", "onwarn", "muted"),
            CustomThemeCodec.OPTIONAL_THEME_TOKENS,
        )
        assertEquals(18, CustomThemeCodec.CUSTOM_THEME_CONTRAST_PAIRS.size)
        assertEquals(11, CustomThemeCodec.EDITABLE_THEME_TOKENS.count { !it.optional })
        assertEquals(4, CustomThemeCodec.EDITABLE_THEME_TOKENS.count { it.optional })
    }

    @Test
    fun normalizeHexExpandsThreeDigitHexToSixDigitUppercase() {
        assertEquals("#AABBCC", CustomThemeCodec.normalizeHexColor("#abc"))
        assertEquals("#00FF88", CustomThemeCodec.normalizeHexColor("  #0f8  "))
        assertEquals("#1234AB", CustomThemeCodec.normalizeHexColor("#1234ab"))
    }

    @Test
    fun validateThemeJsonAcceptsValidV1AndNormalizesHexAndName() {
        val longName = "   " + "A".repeat(60) + "   "
        val json = """
            {
              "version": 1,
              "name": "$longName",
              "colors": {
                "pri": "#0f8",
                "sec": "#ffbd58",
                "sec2": "#00e477",
                "bg": "#0a0f0e",
                "surf": "#181d1b",
                "surf2": "#262b2a",
                "ink": "#dfe3e1",
                "ink2": "#b9cbb9",
                "ok": "#61ff97",
                "warn": "#ffba4b",
                "err": "#ffb4ab"
              }
            }
        """.trimIndent()

        val result = CustomThemeCodec.validateThemeJson(json)
        assertTrue(result.errors.joinToString(), result.valid)
        val theme = requireNotNull(result.theme)
        assertEquals(1, theme.version)
        assertTrue(theme.active)
        assertEquals("A".repeat(48), theme.name)
        assertEquals("#00FF88", theme.colors["pri"])
        assertEquals("#0A0F0E", theme.colors["bg"])
        // Optional tokens absent in v1 payload stay absent so base palette fills them at runtime.
        assertFalse(theme.colors.containsKey("onerr"))
        assertFalse(theme.colors.containsKey("onok"))
        assertFalse(theme.colors.containsKey("onwarn"))
        assertFalse(theme.colors.containsKey("muted"))
    }

    @Test
    fun validateThemeJsonRejectsMalformedOversizedUnsupportedVersionAndMissingTokens() {
        assertFalse(CustomThemeCodec.validateThemeJson("").valid)
        assertFalse(CustomThemeCodec.validateThemeJson("[]").valid)
        assertFalse(CustomThemeCodec.validateThemeJson("{not-json").valid)

        val oversized = "{\"version\":1,\"colors\":{},\"pad\":\"${"x".repeat(CustomThemeCodec.MAX_THEME_FILE_SIZE + 64)}\"}"
        val oversizedResult = CustomThemeCodec.validateThemeJson(oversized)
        assertFalse(oversizedResult.valid)
        assertTrue(oversizedResult.errors.any { it.contains("exceeds the maximum limit") })

        val v2Result = CustomThemeCodec.validateThemeJson(
            """{"version":2,"colors":{"pri":"#111","sec":"#111","sec2":"#111","bg":"#111","surf":"#111","surf2":"#111","ink":"#fff","ink2":"#fff","ok":"#0f0","warn":"#ff0","err":"#f00"}}""",
        )
        assertFalse(v2Result.valid)
        assertTrue(v2Result.errors.any { it.contains("Unsupported theme version") })

        val missingPriResult = CustomThemeCodec.validateThemeJson(
            """{"version":1,"colors":{"sec":"#111","sec2":"#111","bg":"#111","surf":"#111","surf2":"#111","ink":"#fff","ink2":"#fff","ok":"#0f0","warn":"#ff0","err":"#f00"}}""",
        )
        assertFalse(missingPriResult.valid)
        assertTrue(missingPriResult.errors.any { it.contains("\"pri\"") })

        val badOptionalResult = CustomThemeCodec.validateThemeJson(
            """{"version":1,"colors":{"pri":"#111","sec":"#111","sec2":"#111","bg":"#111","surf":"#111","surf2":"#111","ink":"#fff","ink2":"#fff","ok":"#0f0","warn":"#ff0","err":"#f00","muted":"not-hex"}}""",
        )
        assertFalse(badOptionalResult.valid)
        assertTrue(badOptionalResult.errors.any { it.contains("\"muted\"") })
    }

    @Test
    fun auditCustomThemeContrastFlagsAllLowContrastPairs() {
        val base = Palettes.byKey("ink")
        val fallback = CustomThemeCodec.fallbackColorsForPalette(base)
        // Set ink2 equal to surf and onwarn equal to warn -> guaranteed 1.0:1 warnings
        val lowContrastColors = fallback.toMutableMap().apply {
            put("ink2", getValue("surf"))
            put("onwarn", getValue("warn"))
        }

        val warnings = CustomThemeCodec.auditCustomThemeContrast(lowContrastColors, fallback)
        assertTrue(warnings.any { it.label == "Muted text on surface" && it.ratio < 1.1 })
        assertTrue(warnings.any { it.label == "Warning text on warning" && it.ratio < 1.1 })
    }

    @Test
    fun jsonAndBase64UrlShareLinkRoundTrip() {
        val base = Palettes.byKey("ink")
        val theme = CustomThemeCodec.themeFromPalette(base, name = "Midnight Phosphor", active = true)
        val json = CustomThemeCodec.toJsonString(theme, pretty = true)
        val validated = CustomThemeCodec.validateThemeJson(json)
        assertTrue(validated.valid)
        assertEquals("Midnight Phosphor", validated.theme?.name)
        assertEquals(15, validated.theme?.colors?.size)

        val encoded = CustomThemeCodec.encodeSharedTheme(theme)
        assertFalse(encoded.contains('+'))
        assertFalse(encoded.contains('/'))
        assertFalse(encoded.contains('='))
        assertEquals(theme.colors, CustomThemeCodec.decodeSharedTheme(encoded)?.colors)

        val shareLink = CustomThemeCodec.encodeShareLink(theme)
        assertTrue(shareLink.startsWith(CustomThemeCodec.SHARE_LINK_PREFIX))
        val decodedFromLink = CustomThemeCodec.decodeSharedTheme(shareLink)
        assertNotNull(decodedFromLink)
        assertEquals("Midnight Phosphor", decodedFromLink?.name)
        assertNull(CustomThemeCodec.decodeSharedTheme("not-valid-base64!!!"))
    }

    @Test
    fun mergeWithPaletteRespectsOptionalTokenOverridesInThemeBuilders() {
        val base = Palettes.byKey("ink")
        val customColors = CustomThemeCodec.fallbackColorsForPalette(base).toMutableMap().apply {
            put("bg", "#0A0A0A")
            put("surf", "#141414")
            put("surf2", "#202020")
            put("err", "#FF8A80")
            put("onerr", "#1A0000")
            put("ok", "#69F0AE")
            put("onok", "#002411")
            put("warn", "#FFD54F")
            put("onwarn", "#261800")
            put("muted", "#B0C4DE")
        }
        val custom = CustomTheme(
            version = 1,
            active = true,
            name = "Custom Overrides",
            colors = customColors,
        )

        val merged = CustomThemeCodec.mergeWithPalette(base, custom)
        assertNull(merged.surfaceContainer)
        assertNull(merged.surfaceContainerHigh)

        val scheme = buildLinkpointColorScheme(merged, LayoutPacks.DEFAULT)
        val extra = buildLinkpointExtraColors(merged, LayoutPacks.DEFAULT)

        assertEquals(Color(0xFF0A0A0A), scheme.background)
        assertEquals(Color(0xFF141414), scheme.surface)
        assertEquals(Color(0xFF202020), scheme.surfaceContainerHigh)
        assertEquals(Color(0xFF1A0000), scheme.onError)
        assertEquals(Color(0xFF002411), extra.onOk)
        assertEquals(Color(0xFF261800), extra.onWarn)
        assertEquals(Color(0xFFB0C4DE), extra.mutedOnSurface)
    }

    @Test
    fun prefsKeyRegistryRegistersCustomThemeKeyUnderAppearanceUi() {
        val spec = PrefsKeyRegistry.EXACT_KEYS.find { it.key == Prefs.KEY_CUSTOM_THEME_JSON }
        assertNotNull(spec)
        assertEquals(SettingsCategory.APPEARANCE_UI, spec?.category)
    }
}
