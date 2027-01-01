package app.linkpoint.wear

import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.complication.buildLinkpointComplicationData
import app.linkpoint.wear.data.WearPresenceDataMapCodec
import app.linkpoint.wear.data.WearPresenceStore
import app.linkpoint.wear.locale.WearLocaleHelper
import app.linkpoint.wear.tile.handleLinkpointTileRequest
import com.google.android.gms.wearable.DataMap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
class WearLocalizationParityTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Before
    fun setUp() {
        WearPresenceStore.resetForTesting()
    }

    @After
    fun tearDown() {
        WearPresenceStore.resetForTesting()
    }
    private val tier1Locales: Map<String, Set<String>> = linkedMapOf(
        "values-ar" to setOf("zero", "one", "two", "few", "many", "other"),
        "values-de" to setOf("one", "other"),
        "values-es" to setOf("one", "many", "other"),
        "values-fr" to setOf("one", "many", "other"),
        "values-it" to setOf("one", "many", "other"),
        "values-ja" to setOf("other"),
        "values-ko" to setOf("other"),
        "values-pt-rBR" to setOf("one", "many", "other"),
        "values-ru" to setOf("one", "few", "many", "other"),
        "values-zh-rCN" to setOf("other"),
    )

    private val unnumberedFormatRegex = Regex("""(?<!%)%(?!%|\d+\$)[sdfoxegacSDX]""")
    private val positionalFormatRegex = Regex("""(?<!%)%(\d+)\$(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?([sdfoxegacSDX])""")
    private val formatPlaceholderStripRegex = Regex(
        """%(?:\d+\$)?(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?[sdfoxegacSDX]|%%""",
    )
    private val baseAsciiLetterRegex = Regex("""[A-Za-z]""")
    private val passthroughWhitespaceRegex = Regex("""[\s\u00A0]+""")
    private val passthroughPunctuationRegex = Regex("""[^\p{L}\p{N}\s%$]""")
    private val arabicCurrencyTokenRegex = Regex("""[+-]?L\$(?:\s*(?:%\d+\$[sdfoxegac]|\d+))?""")
    private val arabicSignedPlaceholderRegex = Regex("""(?<![A-Za-z0-9_$])[+-]%\d+\$[sdfoxegac]""")
    private val arabicSignedDigitTokenRegex = Regex("""(?<![A-Za-z0-9_$\d])[+-]\d+(?:\.\d+)?""")
    private val arabicDoubledDualRegex = Regex("""[\u0600-\u06FF]+(?:تانان|انان)(?![\u0600-\u06FF])""")
    private val europeanSingularPluralLocales: Set<String> = setOf(
        "values-de",
        "values-es",
        "values-fr",
        "values-it",
        "values-pt-rBR",
    )
    private val invariantEuropeanPluralAllowlist: Map<String, Set<String>> = mapOf(
        "values-de" to setOf(
            "wear_nav_im_unread_summary",
            "wear_nav_offers_count_summary",
            "wear_nav_outfits_count_summary",
            "wear_nav_radar_count_summary",
            "wear_nav_routines_count_summary",
        ),
        "values-es" to setOf(
            "wear_complication_im_cd",
            "wear_complication_im_long",
            "wear_complication_im_short",
            "wear_nav_im_unread_summary",
            "wear_nav_radar_count_summary",
            "wear_unread_im_count",
        ),
        "values-fr" to setOf(
            "wear_complication_im_short",
            "wear_nav_offers_count_summary",
            "wear_nav_radar_count_summary",
            "wear_unread_im_count",
        ),
        "values-it" to setOf(
            "wear_complication_im_short",
            "wear_nav_offers_count_summary",
            "wear_unread_im_count",
        ),
        "values-pt-rBR" to setOf(
            "wear_nav_radar_count_summary",
        ),
    )
    private val targetScriptRegexByLocale: Map<String, Regex> = mapOf(
        "values-ar" to Regex("""[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF]"""),
        "values-ja" to Regex("""[\u3040-\u309F\u30A0-\u30FF\u4E00-\u9FFF]"""),
        "values-ko" to Regex("""[\uAC00-\uD7AF\u1100-\u11FF\u3130-\u318F]"""),
        "values-ru" to Regex("""[\u0400-\u04FF]"""),
        "values-zh-rCN" to Regex("""[\u4E00-\u9FFF]"""),
    )

    private val allowlistEntryRegex = Regex(
        """^(?:string:[A-Za-z0-9_]+|plurals:[A-Za-z0-9_]+(?:\[(?:zero|one|two|few|many|other)\])?)$""",
    )

    internal fun parseEnglishPassthroughAllowlist(
        file: File,
        validSections: Set<String> = setOf("global") + tier1Locales.keys,
    ): Map<String, Set<String>> {
        val sections = linkedMapOf<String, MutableSet<String>>()
        var currentSection: String? = null
        file.readLines().forEachIndexed { idx, rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            if (line.startsWith("[") && line.endsWith("]")) {
                val sectionName = line.substring(1, line.length - 1).trim()
                require(sectionName in validSections) {
                    "Unknown allowlist section [$sectionName] at ${file.name}:${idx + 1}"
                }
                currentSection = sectionName
                sections.putIfAbsent(sectionName, linkedSetOf())
            } else {
                val section = requireNotNull(currentSection) {
                    "Allowlist entry before section header at ${file.name}:${idx + 1}: $line"
                }
                require(allowlistEntryRegex.matches(line)) {
                    "Malformed allowlist entry at ${file.name}:${idx + 1}: $line"
                }
                sections.getValue(section).add(line)
            }
        }
        return sections
    }

    private fun loadWearEnglishPassthroughAllowlist(): Map<String, Set<String>> {
        val allowlistFile = resolveWearFile("src/test/resources/localization/english_passthrough_allowlist.txt")
        assertTrue("Expected Wear passthrough allowlist at ${allowlistFile.path}", allowlistFile.isFile)
        return parseEnglishPassthroughAllowlist(allowlistFile)
    }

    private val wearEnglishPassthroughAllowlist: Map<String, Set<String>> by lazy {
        loadWearEnglishPassthroughAllowlist()
    }

    @Test
    fun allowlistParserRejectsUnknownSectionMissingHeaderAndMalformedEntry() {
        val tempDir = Files.createTempDirectory("wear-allowlist-parse-test").toFile()
        try {
            val unknownSection = File(tempDir, "unknown.txt").apply {
                writeText("[values-zz]\nstring:wear_nav_radar\n")
            }
            val unknownErr = runCatching { parseEnglishPassthroughAllowlist(unknownSection) }.exceptionOrNull()
            assertTrue(
                "Expected IllegalArgumentException for unknown section, got: $unknownErr",
                unknownErr is IllegalArgumentException && unknownErr.message?.contains("values-zz") == true,
            )

            val missingHeader = File(tempDir, "no_header.txt").apply {
                writeText("string:wear_nav_radar\n")
            }
            val missingHeaderErr = runCatching { parseEnglishPassthroughAllowlist(missingHeader) }.exceptionOrNull()
            assertTrue(
                "Expected IllegalArgumentException for entry before header, got: $missingHeaderErr",
                missingHeaderErr is IllegalArgumentException && missingHeaderErr.message?.contains("before section header") == true,
            )

            val malformedEntry = File(tempDir, "malformed.txt").apply {
                writeText("[global]\nwear_nav_radar\n")
            }
            val malformedErr = runCatching { parseEnglishPassthroughAllowlist(malformedEntry) }.exceptionOrNull()
            assertTrue(
                "Expected IllegalArgumentException for malformed entry, got: $malformedErr",
                malformedErr is IllegalArgumentException && malformedErr.message?.contains("Malformed allowlist entry") == true,
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun normalizeForPassthroughComparison(text: String): String = text
        .lowercase(java.util.Locale.ROOT)
        .let { passthroughPunctuationRegex.replace(it, "") }
        .let { passthroughWhitespaceRegex.replace(it, " ") }
        .trim()

    @Test
    fun tier1LocaleCatalogsHaveFullKeyPluralPlaceholderAndConfigParity() {
        val gradleFile = resolveWearFile("build.gradle.kts")
        assertTrue("Expected wear/build.gradle.kts at ${gradleFile.path}", gradleFile.isFile)
        val gradleText = gradleFile.readText()
        assertTrue(
            "wear/build.gradle.kts must enable automatic per-app localeConfig generation (generateLocaleConfig = true)",
            Regex("""generateLocaleConfig\s*=\s*true""").containsMatchIn(gradleText),
        )
        assertTrue(
            "wear/build.gradle.kts must enable debug pseudolocales (isPseudoLocalesEnabled = true)",
            Regex("""debug\s*\{[^}]*isPseudoLocalesEnabled\s*=\s*true""", setOf(RegexOption.DOT_MATCHES_ALL))
                .containsMatchIn(gradleText),
        )

        val resDir = resolveWearFile("src/main/res")
        val resourcesProps = File(resDir, "resources.properties")
        assertTrue("Expected wear/src/main/res/resources.properties at ${resourcesProps.path}", resourcesProps.isFile)
        assertTrue(
            "wear/src/main/res/resources.properties must declare unqualifiedResLocale=en",
            resourcesProps.readLines().any { it.trim() == "unqualifiedResLocale=en" },
        )

        val baseStringsFile = File(resDir, "values/strings.xml")
        assertTrue("Expected base strings.xml at ${baseStringsFile.path}", baseStringsFile.isFile)
        val baseCatalog = parseBaseCatalog(baseStringsFile)
        assertEquals(
            "Expected wear_app_name and wear_region_unknown to be marked translatable=\"false\"",
            setOf("wear_app_name", "wear_region_unknown"),
            baseCatalog.strings.filterValues { !it.translatable }.keys,
        )

        val actualLocaleDirs = resDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("values-") && File(it, "strings.xml").isFile }
            ?.map { it.name }
            ?.toSet()
            .orEmpty()
        assertEquals(
            "Expected wear/src/main/res/values-* locale directories to match Tier-1 locales 1:1",
            tier1Locales.keys,
            actualLocaleDirs,
        )

        val violations = validateTier1CatalogParity(resDir, tier1Locales)
        assertTrue(
            "Found ${violations.size} Wear OS localization parity violation(s):\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun validatorDetectsMissingKeyMissingPluralQuantityAndBrokenPlaceholder() {
        val tempResDir = Files.createTempDirectory("wear-l10n-test").toFile()
        try {
            val baseDir = File(tempResDir, "values").apply { mkdirs() }
            File(baseDir, "strings.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <plurals name="wear_friends_count">
                        <item quantity="one">%1${'$'}d friend</item>
                        <item quantity="other">%1${'$'}d friends</item>
                    </plurals>
                    <string name="wear_action_away">Away</string>
                    <string name="wear_app_name" translatable="false">Linkpoint</string>
                    <string name="wear_unread_im_count">%1${'$'}d IM</string>
                </resources>
                """.trimIndent(),
            )

            val brokenDeDir = File(tempResDir, "values-de").apply { mkdirs() }
            File(brokenDeDir, "strings.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <plurals name="wear_friends_count">
                        <item quantity="other">%1${'$'}d Freunde</item>
                    </plurals>
                    <string name="wear_app_name">Linkpoint</string>
                    <string name="wear_unread_im_count">%d IM</string>
                </resources>
                """.trimIndent(),
            )

            val violations = validateTier1CatalogParity(
                resDir = tempResDir,
                expectedLocales = mapOf("values-de" to setOf("one", "other")),
            )

            assertTrue(
                "Expected missing string violation, got: $violations",
                violations.any { it.contains("Missing strings in values-de/strings.xml") && it.contains("wear_action_away") },
            )
            assertTrue(
                "Expected CLDR plural quantity violation, got: $violations",
                violations.any { it.contains("CLDR plural quantity mismatch in values-de/strings.xml/wear_friends_count") },
            )
            assertTrue(
                "Expected placeholder violation, got: $violations",
                violations.any {
                    it.contains("Placeholder mismatch in values-de/strings.xml/wear_unread_im_count") ||
                        it.contains("Unnumbered format specifier in values-de/strings.xml/wear_unread_im_count")
                },
            )
            assertTrue(
                "Expected non-translatable string violation, got: $violations",
                violations.any { it.contains("Non-translatable string wear_app_name") },
            )
        } finally {
            tempResDir.deleteRecursively()
        }
    }

    @Test
    fun validatorDetectsCollapsedArabicPluralMissingTargetScriptAndEnglishPassthrough() {
        val tempResDir = Files.createTempDirectory("wear-l10n-semantic-test").toFile()
        try {
            val baseDir = File(tempResDir, "values").apply { mkdirs() }
            File(baseDir, "strings.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <plurals name="wear_nav_im_unread_summary">
                        <item quantity="one">%1${'$'}d unread</item>
                        <item quantity="other">%1${'$'}d unread</item>
                    </plurals>
                    <string name="wear_action_away">Away</string>
                </resources>
                """.trimIndent(),
            )

            val brokenArDir = File(tempResDir, "values-ar").apply { mkdirs() }
            File(brokenArDir, "strings.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <plurals name="wear_nav_im_unread_summary">
                        <item quantity="zero">%1${'$'}d غير مقروءة</item>
                        <item quantity="one">%1${'$'}d غير مقروءة</item>
                        <item quantity="two">%1${'$'}d غير مقروءة</item>
                        <item quantity="few">%1${'$'}d غير مقروءة</item>
                        <item quantity="many">%1${'$'}d غير مقروءة</item>
                        <item quantity="other">%1${'$'}d غير مقروءة</item>
                    </plurals>
                    <string name="wear_action_away">Away</string>
                </resources>
                """.trimIndent(),
            )

            val brokenJaDir = File(tempResDir, "values-ja").apply { mkdirs() }
            File(brokenJaDir, "strings.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <plurals name="wear_nav_im_unread_summary">
                        <item quantity="other">%1${'$'}d unread</item>
                    </plurals>
                    <string name="wear_action_away">Away</string>
                </resources>
                """.trimIndent(),
            )

            val violations = validateTier1CatalogParity(
                resDir = tempResDir,
                expectedLocales = mapOf(
                    "values-ar" to setOf("zero", "one", "two", "few", "many", "other"),
                    "values-ja" to setOf("other"),
                ),
            )

            assertTrue(
                "Expected collapsed Arabic plural violation, got: $violations",
                violations.any {
                    it.contains("values-ar/strings.xml:plurals:wear_nav_im_unread_summary [collapsed_arabic_plural]")
                },
            )
            assertTrue(
                "Expected missing target script violation for values-ar, got: $violations",
                violations.any {
                    it.contains("values-ar/strings.xml:string:wear_action_away [missing_target_script]")
                },
            )
            assertTrue(
                "Expected missing target script violation for values-ja plural, got: $violations",
                violations.any {
                    it.contains("values-ja/strings.xml:plurals:wear_nav_im_unread_summary[other] [missing_target_script]")
                },
            )
            assertTrue(
                "Expected English passthrough violation, got: $violations",
                violations.any {
                    it.contains("values-ja/strings.xml:string:wear_action_away [english_passthrough]")
                },
            )
        } finally {
            tempResDir.deleteRecursively()
        }
    }

    @Test
    fun validatorDetectsArabicDoubledDualCollapsedArabicDualAndEuropeanPluralCollapse() {
        val tempResDir = Files.createTempDirectory("wear-l10n-plural-quality-test").toFile()
        try {
            val baseDir = File(tempResDir, "values").apply { mkdirs() }
            File(baseDir, "strings.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <plurals name="wear_nav_im_unread_summary">
                        <item quantity="one">%1${'$'}d unread</item>
                        <item quantity="other">%1${'$'}d unread</item>
                    </plurals>
                    <plurals name="wear_nav_radar_count_summary">
                        <item quantity="one">%1${'$'}d nearby</item>
                        <item quantity="other">%1${'$'}d nearby</item>
                    </plurals>
                    <plurals name="wear_nav_routines_count_summary">
                        <item quantity="one">%1${'$'}d available</item>
                        <item quantity="other">%1${'$'}d available</item>
                    </plurals>
                </resources>
                """.trimIndent(),
            )

            val arDir = File(tempResDir, "values-ar").apply { mkdirs() }
            File(arDir, "strings.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <plurals name="wear_nav_im_unread_summary">
                        <item quantity="zero">%1${'$'}d عنصر</item>
                        <item quantity="one">عنصر واحد (%1${'$'}d)</item>
                        <item quantity="two">%1${'$'}d عنصرانان</item>
                        <item quantity="few">%1${'$'}d عناصر</item>
                        <item quantity="many">%1${'$'}d عنصرًا</item>
                        <item quantity="other">%1${'$'}d عنصر</item>
                    </plurals>
                    <plurals name="wear_nav_radar_count_summary">
                        <item quantity="zero">%1${'$'}d قريب</item>
                        <item quantity="one">واحد قريب (%1${'$'}d)</item>
                        <item quantity="two">%1${'$'}d قريب</item>
                        <item quantity="few">%1${'$'}d قريبون</item>
                        <item quantity="many">%1${'$'}d قريبًا</item>
                        <item quantity="other">%1${'$'}d قريب</item>
                    </plurals>
                    <plurals name="wear_nav_routines_count_summary">
                        <item quantity="zero">%1${'$'}d روتين</item>
                        <item quantity="one">روتين واحد (%1${'$'}d)</item>
                        <item quantity="two">روتينان (%1${'$'}d)</item>
                        <item quantity="few">%1${'$'}d روتينات</item>
                        <item quantity="many">%1${'$'}d روتينًا</item>
                        <item quantity="other">%1${'$'}d روتين</item>
                    </plurals>
                </resources>
                """.trimIndent(),
            )

            val frDir = File(tempResDir, "values-fr").apply { mkdirs() }
            File(frDir, "strings.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <resources>
                    <plurals name="wear_nav_im_unread_summary">
                        <item quantity="one">%1${'$'}d non lus</item>
                        <item quantity="many">%1${'$'}d non lus</item>
                        <item quantity="other">%1${'$'}d non lus</item>
                    </plurals>
                    <plurals name="wear_nav_radar_count_summary">
                        <item quantity="one">%1${'$'}d à proximité</item>
                        <item quantity="many">%1${'$'}d à proximité</item>
                        <item quantity="other">%1${'$'}d à proximité</item>
                    </plurals>
                    <plurals name="wear_nav_routines_count_summary">
                        <item quantity="one">%1${'$'}d disponible</item>
                        <item quantity="many">%1${'$'}d disponibles</item>
                        <item quantity="other">%1${'$'}d disponibles</item>
                    </plurals>
                </resources>
                """.trimIndent(),
            )

            val violations = validateTier1CatalogParity(
                resDir = tempResDir,
                expectedLocales = mapOf(
                    "values-ar" to setOf("zero", "one", "two", "few", "many", "other"),
                    "values-fr" to setOf("one", "many", "other"),
                ),
            )

            assertTrue(
                "Expected Arabic doubled-dual violation, got: $violations",
                violations.any {
                    it.contains("values-ar/strings.xml:plurals:wear_nav_im_unread_summary[two] [arabic_doubled_dual]")
                },
            )
            assertTrue(
                "Expected collapsed Arabic dual violation, got: $violations",
                violations.any {
                    it.contains("values-ar/strings.xml:plurals:wear_nav_radar_count_summary[two] [collapsed_arabic_dual]")
                },
            )
            assertTrue(
                "Expected collapsed European plural violation for French non lus, got: $violations",
                violations.any {
                    it.contains("values-fr/strings.xml:plurals:wear_nav_im_unread_summary[one] [collapsed_european_plural]")
                },
            )
            assertFalse(
                "Expected allowlisted invariant French à proximité to pass, got: $violations",
                violations.any { it.contains("wear_nav_radar_count_summary") && it.contains("values-fr") },
            )
        } finally {
            tempResDir.deleteRecursively()
        }
    }

    private fun isRangeEnclosedInLriPdi(text: String, range: IntRange): Boolean {
        var depth = 0
        var openAtStart = false
        for (i in text.indices) {
            when (text[i]) {
                '\u2066' -> depth++
                '\u2069' -> if (depth > 0) depth--
            }
            if (i == range.first) {
                openAtStart = depth > 0
            }
            if (i in range && depth <= 0) {
                return false
            }
        }
        return openAtStart && depth == 0
    }

    internal fun findArabicRtlBidiViolations(
        fileName: String,
        localizedStrings: Map<String, String>,
        localizedPlurals: Map<String, Map<String, String>>,
    ): List<String> {
        val violations = mutableListOf<String>()

        fun inspect(resourceLabel: String, text: String) {
            if ("->" in text || "→" in text) {
                violations += "values-ar/$fileName:$resourceLabel [unflipped_rtl_arrow] (\"$text\")"
            }
            for (match in generateSequence(arabicCurrencyTokenRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_currency:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicSignedPlaceholderRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_signed_number:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicSignedDigitTokenRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_signed_number:${match.value}] (\"$text\")"
                }
            }
        }

        for ((name, text) in localizedStrings) {
            inspect("string:$name", text)
        }
        for ((name, items) in localizedPlurals) {
            for ((quantity, text) in items) {
                inspect("plurals:$name[$quantity]", text)
            }
        }
        return violations
    }

    @Test
    fun arabicRtlCatalogFlipsArrowsAndIsolatesEmbeddedLtrTokens() {
        val resDir = resolveWearFile("src/main/res")
        val arFile = File(resDir, "values-ar/strings.xml")
        assertTrue("Expected Arabic Wear catalog at ${arFile.path}", arFile.isFile)

        val factory = DocumentBuilderFactory.newInstance()
        val doc = factory.newDocumentBuilder().parse(arFile)
        val strings = linkedMapOf<String, String>()
        val plurals = linkedMapOf<String, Map<String, String>>()
        val children = doc.documentElement.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            when (node.tagName) {
                "string" -> strings[name] = node.textContent ?: ""

                "plurals" -> {
                    val items = node.getElementsByTagName("item")
                    val quantities = linkedMapOf<String, String>()
                    for (j in 0 until items.length) {
                        val item = items.item(j) as Element
                        quantities[item.getAttribute("quantity")] = item.textContent ?: ""
                    }
                    plurals[name] = quantities
                }
            }
        }

        val violations = findArabicRtlBidiViolations("strings.xml", strings, plurals)
        assertTrue(
            "Found ${violations.size} Arabic RTL arrow or BiDi isolate violation(s) in wear/src/main/res/values-ar:\n" +
                violations.take(25).joinToString("\n"),
            violations.isEmpty(),
        )

        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val arContext = WearLocaleHelper.wrapContextInternal(baseContext, sdkInt = 31, languageTag = "ar")
        val arLocale = arContext.resources.configuration.locales[0]
        val formatted250 = String.format(arLocale, "%d", 250)
        val formatted500 = String.format(arLocale, "%d", 500)
        val feeText = arContext.getString(R.string.wear_offers_fee_linden, 250)
        assertTrue(
            "Expected wear_offers_fee_linden to isolate L$ amount with LRI/PDI at runtime, got: $feeText",
            feeText.contains("\u2066L\$$formatted250\u2069"),
        )
        val confirmBodyText = arContext.getString(R.string.wear_offer_confirm_group_fee_body, "Builders", 500)
        assertTrue(
            "Expected wear_offer_confirm_group_fee_body to isolate L$ amount with LRI/PDI at runtime, got: $confirmBodyText",
            confirmBodyText.contains("\u2066L\$$formatted500\u2069"),
        )
    }

    @Test
    fun arabicRtlBidiDetectorCatchesUnisolatedTokensAndAcceptsIsolatedStrings() {
        val syntheticBad = findArabicRtlBidiViolations(
            fileName = "strings_synthetic.xml",
            localizedStrings = mapOf(
                "ascii_arrow" to "ترجمة تلقائية: %1\$s -> %2\$s",
                "unicode_arrow" to "ترجمة تلقائية → %1\$s",
                "unisolated_linden" to "الرسوم: L\$%1\$d",
                "unisolated_bare_linden" to "دفع L\$",
                "unisolated_signed_linden" to "تم بلوغ الحد اليومي (+L\$ %1\$d إضافي)",
                "unbalanced_linden" to "الرسوم: \u2066L\$%1\$d",
                "unisolated_signed_placeholder" to "أعلى (+%1\$dم)",
                "unisolated_signed_digit" to "تمديد +45 ثانية",
                "unisolated_latin_signed_digit" to "+2.00 m",
            ),
            localizedPlurals = mapOf(
                "unisolated_plural" to mapOf("other" to "المطلوب L\$%1\$d"),
            ),
        )
        assertTrue(syntheticBad.any { "[unflipped_rtl_arrow]" in it && "ascii_arrow" in it })
        assertTrue(syntheticBad.any { "[unflipped_rtl_arrow]" in it && "unicode_arrow" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$%1\$d]" in it && "unisolated_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$]" in it && "unisolated_bare_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:+L\$ %1\$d]" in it && "unisolated_signed_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$%1\$d]" in it && "unbalanced_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+%1\$d]" in it && "unisolated_signed_placeholder" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+45]" in it && "unisolated_signed_digit" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+2.00]" in it && "unisolated_latin_signed_digit" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$%1\$d]" in it && "unisolated_plural[other]" in it })

        val syntheticGood = findArabicRtlBidiViolations(
            fileName = "strings_synthetic.xml",
            localizedStrings = mapOf(
                "flipped_arrow" to "ترجمة تلقائية: %1\$s ← %2\$s",
                "isolated_linden" to "الرسوم: \u2066L\$%1\$d\u2069",
                "isolated_group_fee" to "هل تريد الانضمام إلى %1\$s مقابل \u2066L\$%2\$d\u2069؟",
                "isolated_bare_linden" to "دفع \u2066L\$\u2069",
                "isolated_signed_linden" to "تم بلوغ الحد اليومي (\u2066+L\$ %1\$d\u2069 إضافي)",
                "isolated_signed_placeholder" to "أعلى (\u2066+%1\$d\u2069م)",
                "isolated_signed_digit" to "تمديد \u2066+45\u2069 ثانية",
                "isolated_latin_signed_digit" to "\u2066+2.00 m\u2069",
            ),
            localizedPlurals = mapOf(
                "isolated_plural" to mapOf("other" to "المطلوب \u2066L\$%1\$d\u2069"),
            ),
        )
        assertEquals(emptyList<String>(), syntheticGood)
    }

    private data class BaseStringEntry(
        val translatable: Boolean,
        val formatted: Boolean,
        val text: String,
        val placeholders: Map<Int, String>,
    )

    private data class BasePluralEntry(
        val itemTexts: Set<String>,
        val otherText: String,
        val placeholders: Map<Int, String>,
    )

    private data class BaseCatalog(
        val strings: Map<String, BaseStringEntry>,
        val plurals: Map<String, BasePluralEntry>,
    )

    private fun extractPlaceholders(text: String): Map<Int, String> {
        val result = mutableMapOf<Int, String>()
        for (match in positionalFormatRegex.findAll(text)) {
            val index = match.groupValues[1].toInt()
            val type = match.groupValues[2].lowercase()
            result[index] = type
        }
        return result
    }

    private fun parseBaseCatalog(baseFile: File): BaseCatalog {
        val factory = DocumentBuilderFactory.newInstance()
        val doc = factory.newDocumentBuilder().parse(baseFile)
        val strings = linkedMapOf<String, BaseStringEntry>()
        val plurals = linkedMapOf<String, BasePluralEntry>()
        val children = doc.documentElement.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            when (node.tagName) {
                "string" -> {
                    val translatable = node.getAttribute("translatable") != "false"
                    val formatted = node.getAttribute("formatted") != "false"
                    val text = node.textContent ?: ""
                    strings[name] = BaseStringEntry(
                        translatable = translatable,
                        formatted = formatted,
                        text = text,
                        placeholders = if (formatted) extractPlaceholders(text) else emptyMap(),
                    )
                }

                "plurals" -> {
                    val items = node.getElementsByTagName("item")
                    var otherPlaceholders = emptyMap<Int, String>()
                    var otherText = ""
                    val itemTexts = linkedSetOf<String>()
                    for (j in 0 until items.length) {
                        val item = items.item(j) as Element
                        val text = item.textContent ?: ""
                        itemTexts += text.trim()
                        if (item.getAttribute("quantity") == "other") {
                            otherText = text
                            otherPlaceholders = extractPlaceholders(text)
                        }
                    }
                    plurals[name] = BasePluralEntry(
                        itemTexts = itemTexts,
                        otherText = otherText,
                        placeholders = otherPlaceholders,
                    )
                }
            }
        }
        return BaseCatalog(strings = strings, plurals = plurals)
    }

    private fun validateTier1CatalogParity(
        resDir: File,
        expectedLocales: Map<String, Set<String>>,
        passthroughAllowlist: Map<String, Set<String>> = wearEnglishPassthroughAllowlist,
    ): List<String> {
        val violations = mutableListOf<String>()
        val baseFile = File(resDir, "values/strings.xml")
        if (!baseFile.isFile) {
            violations += "Missing base strings.xml at ${baseFile.path}"
            return violations
        }
        val base = parseBaseCatalog(baseFile)
        val expectedTranslatableStrings = base.strings.filterValues { it.translatable }.keys
        val nonTranslatableStrings = base.strings.filterValues { !it.translatable }.keys
        val factory = DocumentBuilderFactory.newInstance()

        for ((localeDirName, expectedQuantities) in expectedLocales) {
            val localeFile = File(resDir, "$localeDirName/strings.xml")
            if (!localeFile.isFile) {
                violations += "Missing translated catalog: $localeDirName/strings.xml"
                continue
            }
            val allowed = passthroughAllowlist["global"].orEmpty() + passthroughAllowlist[localeDirName].orEmpty()
            val scriptRegex = targetScriptRegexByLocale[localeDirName]
            val doc = factory.newDocumentBuilder().parse(localeFile)
            val foundStrings = mutableMapOf<String, String>()
            val foundPlurals = mutableMapOf<String, Map<String, String>>()
            val children = doc.documentElement.childNodes

            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val name = node.getAttribute("name")
                when (node.tagName) {
                    "string" -> {
                        if (name in nonTranslatableStrings) {
                            violations += "Non-translatable string $name must be omitted from $localeDirName/strings.xml"
                            continue
                        }
                        val baseEntry = base.strings[name]
                        if (baseEntry == null || !baseEntry.translatable) {
                            violations += "Extra string $name in $localeDirName/strings.xml not present in values/strings.xml"
                            continue
                        }
                        val text = node.textContent ?: ""
                        if (foundStrings.put(name, text) != null) {
                            violations += "Duplicate string $name in $localeDirName/strings.xml"
                        }
                        if (text.isBlank()) {
                            violations += "Blank translation for $name in $localeDirName/strings.xml"
                        }
                        if (baseEntry.formatted) {
                            if (unnumberedFormatRegex.containsMatchIn(text)) {
                                violations += "Unnumbered format specifier in $localeDirName/strings.xml/$name: \"$text\""
                            }
                            val actualPlaceholders = extractPlaceholders(text)
                            if (actualPlaceholders != baseEntry.placeholders) {
                                violations += "Placeholder mismatch in $localeDirName/strings.xml/$name: " +
                                    "expected=${baseEntry.placeholders} actual=$actualPlaceholders text=\"$text\""
                            }
                        }
                        val isAllowlisted = "string:$name" in allowed
                        val baseWithoutPlaceholders = formatPlaceholderStripRegex.replace(baseEntry.text, "")
                        val hasAsciiLetters = baseAsciiLetterRegex.find(baseWithoutPlaceholders) != null
                        if (!isAllowlisted) {
                            val isPassthrough = text.trim() == baseEntry.text.trim() ||
                                (
                                    hasAsciiLetters &&
                                        normalizeForPassthroughComparison(text) ==
                                        normalizeForPassthroughComparison(baseEntry.text)
                                    )
                            if (isPassthrough) {
                                violations += "$localeDirName/strings.xml:string:$name [english_passthrough] (\"$text\")"
                            }
                            if (scriptRegex != null && hasAsciiLetters && scriptRegex.find(text) == null) {
                                violations += "$localeDirName/strings.xml:string:$name [missing_target_script] (\"$text\")"
                            }
                        }
                    }

                    "plurals" -> {
                        val baseEntry = base.plurals[name]
                        if (baseEntry == null) {
                            violations += "Extra plurals $name in $localeDirName/strings.xml not present in values/strings.xml"
                            continue
                        }
                        val items = node.getElementsByTagName("item")
                        val actualQuantities = mutableMapOf<String, String>()
                        val normalizedBaseTexts = baseEntry.itemTexts.map(::normalizeForPassthroughComparison).toSet()
                        val baseWithoutPlaceholders = formatPlaceholderStripRegex.replace(baseEntry.otherText, "")
                        val hasAsciiLetters = baseAsciiLetterRegex.find(baseWithoutPlaceholders) != null
                        for (j in 0 until items.length) {
                            val item = items.item(j) as Element
                            val q = item.getAttribute("quantity")
                            val text = item.textContent ?: ""
                            if (actualQuantities.put(q, text) != null) {
                                violations += "Duplicate quantity '$q' in $localeDirName/strings.xml/$name"
                            }
                            if (text.isBlank()) {
                                violations += "Blank plural '$q' for $name in $localeDirName/strings.xml"
                            }
                            if (unnumberedFormatRegex.containsMatchIn(text)) {
                                violations += "Unnumbered format specifier in $localeDirName/strings.xml/$name[$q]: \"$text\""
                            }
                            val actualPlaceholders = extractPlaceholders(text)
                            if (actualPlaceholders != baseEntry.placeholders) {
                                violations += "Placeholder mismatch in $localeDirName/strings.xml/$name[$q]: " +
                                    "expected=${baseEntry.placeholders} actual=$actualPlaceholders text=\"$text\""
                            }
                            val isItemAllowlisted = "plurals:$name" in allowed || "plurals:$name[$q]" in allowed
                            if (!isItemAllowlisted) {
                                val isPassthrough = text.trim() in baseEntry.itemTexts ||
                                    normalizeForPassthroughComparison(text) in normalizedBaseTexts
                                if (isPassthrough) {
                                    violations += "$localeDirName/strings.xml:plurals:$name[$q] [english_passthrough] (\"$text\")"
                                }
                                if (scriptRegex != null && hasAsciiLetters && scriptRegex.find(text) == null) {
                                    violations += "$localeDirName/strings.xml:plurals:$name[$q] [missing_target_script] (\"$text\")"
                                }
                            }
                        }
                        if (foundPlurals.put(name, actualQuantities) != null) {
                            violations += "Duplicate plurals $name in $localeDirName/strings.xml"
                        }
                        if (actualQuantities.keys != expectedQuantities) {
                            violations += "CLDR plural quantity mismatch in $localeDirName/strings.xml/$name: " +
                                "expected=$expectedQuantities actual=${actualQuantities.keys}"
                        }
                        if (localeDirName == "values-ar" && "plurals:$name" !in allowed) {
                            val trimmedItems = actualQuantities.mapValues { it.value.trim() }
                            for ((q, trimmedText) in trimmedItems) {
                                val doubledDualMatch = arabicDoubledDualRegex.find(trimmedText)
                                if (doubledDualMatch != null) {
                                    violations += "$localeDirName/strings.xml:plurals:$name[$q] [arabic_doubled_dual] " +
                                        "(\"${doubledDualMatch.value}\" in \"$trimmedText\")"
                                }
                            }
                            if (trimmedItems.size >= 2 && trimmedItems.values.toSet().size == 1) {
                                violations += "$localeDirName/strings.xml:plurals:$name [collapsed_arabic_plural] " +
                                    "(\"${trimmedItems.values.first()}\")"
                            } else {
                                val twoText = trimmedItems["two"]
                                if (twoText != null) {
                                    val matching = listOf("zero", "few", "many", "other")
                                        .filter { trimmedItems[it] == twoText }
                                    if (matching.isNotEmpty()) {
                                        violations += "$localeDirName/strings.xml:plurals:$name[two] [collapsed_arabic_dual] " +
                                            "(matches $matching: \"$twoText\")"
                                    }
                                }
                            }
                        } else if (localeDirName in europeanSingularPluralLocales) {
                            val oneText = actualQuantities["one"]?.trim()
                            val otherText = actualQuantities["other"]?.trim()
                            if (
                                oneText != null &&
                                otherText != null &&
                                oneText == otherText &&
                                name !in invariantEuropeanPluralAllowlist[localeDirName].orEmpty()
                            ) {
                                violations += "$localeDirName/strings.xml:plurals:$name[one] [collapsed_european_plural] " +
                                    "(\"$oneText\")"
                            }
                        }
                    }
                }
            }

            val missingStrings = expectedTranslatableStrings - foundStrings.keys
            if (missingStrings.isNotEmpty()) {
                violations += "Missing strings in $localeDirName/strings.xml (${missingStrings.size}): $missingStrings"
            }
            val missingPlurals = base.plurals.keys - foundPlurals.keys
            if (missingPlurals.isNotEmpty()) {
                violations += "Missing plurals in $localeDirName/strings.xml (${missingPlurals.size}): $missingPlurals"
            }
        }

        return violations
    }

    @Test
    fun watchLocaleHelperWrapsContextOnApi30To32AndClearsPlatformOverrideOnApi33Plus() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()

        // API 30-32: wraps context with synced locale and updates layout direction for RTL.
        val jaContext = WearLocaleHelper.wrapContextInternal(baseContext, sdkInt = 30, languageTag = "ja")
        assertEquals("オフライン", jaContext.getString(R.string.wear_presence_offline))
        assertEquals("離席中", jaContext.getString(R.string.wear_action_away))

        val arContext = WearLocaleHelper.wrapContextInternal(baseContext, sdkInt = 31, languageTag = "ar")
        assertEquals(View.LAYOUT_DIRECTION_RTL, arContext.resources.configuration.layoutDirection)

        // Blank tag returns base context unchanged (System default fallback).
        assertSame(baseContext, WearLocaleHelper.wrapContextInternal(baseContext, sdkInt = 30, languageTag = ""))
        assertSame(baseContext, WearLocaleHelper.wrapContextInternal(baseContext, sdkInt = 32, languageTag = "   "))

        // API 33+: wrapContext returns base unchanged because LocaleManager manages Activity contexts natively.
        assertSame(baseContext, WearLocaleHelper.wrapContextInternal(baseContext, sdkInt = 33, languageTag = "ja"))

        // API 33+: applySyncedLocaleInternal writes new tags, skips no-ops, and clears override when blank.
        var platformTag = ""
        val writes = mutableListOf<String>()
        assertTrue(
            WearLocaleHelper.applySyncedLocaleInternal(
                sdkInt = 33,
                languageTag = "de",
                readPlatformTag = { platformTag },
                writePlatformTag = { tag ->
                    platformTag = tag
                    writes += tag
                    true
                },
            ),
        )
        assertEquals(listOf("de"), writes)

        // Identical tag does not rewrite platform locale.
        assertFalse(
            WearLocaleHelper.applySyncedLocaleInternal(
                sdkInt = 33,
                languageTag = "de",
                readPlatformTag = { platformTag },
                writePlatformTag = { tag ->
                    writes += tag
                    true
                },
            ),
        )
        assertEquals(listOf("de"), writes)

        // Blank tag clears previous override on API 33+.
        assertTrue(
            WearLocaleHelper.applySyncedLocaleInternal(
                sdkInt = 33,
                languageTag = "",
                readPlatformTag = { platformTag },
                writePlatformTag = { tag ->
                    platformTag = tag
                    writes += tag
                    true
                },
            ),
        )
        assertEquals(listOf("de", ""), writes)

        // API 30-32: applySyncedLocaleInternal is a safe no-op.
        assertFalse(
            WearLocaleHelper.applySyncedLocaleInternal(
                sdkInt = 30,
                languageTag = "ja",
                readPlatformTag = { "" },
                writePlatformTag = { true },
            ),
        )
    }

    @Test
    fun wearStorePersistsLanguageTagOfflineRefreshesSurfacesAndLocalizesTileAndComplication() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        var tileRefreshes = 0
        var complicationRefreshes = 0
        val appliedTags = mutableListOf<String>()
        WearPresenceStore.tileUpdateDispatcher = { tileRefreshes++ }
        WearPresenceStore.complicationUpdateDispatcher = { complicationRefreshes++ }
        WearPresenceStore.localeApplier = { _, tag -> appliedTags += tag }

        // Legacy DataMap omitting KEY_APP_LANGUAGE_TAG decodes cleanly to "".
        val legacyMap = DataMap().apply {
            putBoolean(WearPresenceKeys.CONNECTED, false)
            putLong(WearPresenceKeys.UPDATED_AT_MS, 100L)
        }
        val decodedLegacy = WearPresenceDataMapCodec.fromDataMap(legacyMap)
        assertEquals("", decodedLegacy.appLanguageTag)

        // Offline snapshot with language tag persists across cold reload and triggers refreshes.
        val offlineDe = WearPresenceSnapshot(connected = false, updatedAtMs = 200L, appLanguageTag = "de")
        WearPresenceStore.update(baseContext, offlineDe)
        assertEquals(1, tileRefreshes)
        assertEquals(1, complicationRefreshes)
        assertEquals(listOf("de"), appliedTags)

        // Cold restart preserves persisted language tag in SharedPreferences even while offline.
        WearPresenceStore.resetForTesting()
        WearPresenceStore.tileUpdateDispatcher = { tileRefreshes++ }
        WearPresenceStore.complicationUpdateDispatcher = { complicationRefreshes++ }
        WearPresenceStore.localeApplier = { _, tag -> appliedTags += tag }
        assertEquals("de", WearPresenceStore.read(baseContext).appLanguageTag)

        // Changing ONLY the language tag triggers Tile and Complication refreshes.
        WearPresenceStore.update(baseContext, offlineDe.copy(appLanguageTag = "ja"))
        assertEquals(2, tileRefreshes)
        assertEquals(2, complicationRefreshes)
        assertEquals("ja", appliedTags.last())

        // Tile renders Japanese offline strings via localized context.
        val deviceParams = DeviceParametersBuilders.DeviceParameters.Builder()
            .setScreenWidthDp(227)
            .setScreenHeightDp(227)
            .setScreenDensity(2.0f)
            .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
            .build()
        val tile = handleLinkpointTileRequest(baseContext, clickableId = null, deviceConfiguration = deviceParams)
            .get(5, TimeUnit.SECONDS)
        val tileTexts = collectTileTexts(tile.tileTimeline!!.timelineEntries.first().layout!!.root!!)
        assertTrue("Expected Japanese offline string in tile, got $tileTexts", tileTexts.contains("オフライン"))

        // Complication renders Japanese offline short text when passed localized context.
        val localizedContext = WearLocaleHelper.createLocalizedContext(baseContext, "ja")
        val complication = buildLinkpointComplicationData(
            context = localizedContext,
            type = ComplicationType.SHORT_TEXT,
            snapshot = offlineDe.copy(appLanguageTag = "ja"),
        ) as ShortTextComplicationData
        assertEquals(
            "オフ",
            complication.text.getTextAt(localizedContext.resources, Instant.ofEpochSecond(1_700_000_000L)).toString(),
        )
    }

    private fun collectTileTexts(root: LayoutElementBuilders.LayoutElement): List<String> {
        val texts = mutableListOf<String>()
        fun walk(element: LayoutElementBuilders.LayoutElement) {
            when (element) {
                is LayoutElementBuilders.Text -> element.text?.value?.let { texts += it }

                is LayoutElementBuilders.Spannable -> {
                    for (span in element.spans) {
                        if (span is LayoutElementBuilders.SpanText) {
                            span.text?.value?.let { texts += it }
                        }
                    }
                }
            }
            val children: List<LayoutElementBuilders.LayoutElement> = when (element) {
                is LayoutElementBuilders.Box -> element.contents
                is LayoutElementBuilders.Column -> element.contents
                is LayoutElementBuilders.Row -> element.contents
                else -> emptyList()
            }
            for (child in children) {
                walk(child)
            }
        }
        walk(root)
        return texts
    }

    private fun resolveWearFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("wear", relativePath)
    }
}
