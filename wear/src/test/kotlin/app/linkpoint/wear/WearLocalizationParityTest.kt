package app.linkpoint.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory

class WearLocalizationParityTest {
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

    private data class BaseStringEntry(
        val translatable: Boolean,
        val formatted: Boolean,
        val placeholders: Map<Int, String>,
    )

    private data class BasePluralEntry(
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
                        placeholders = if (formatted) extractPlaceholders(text) else emptyMap(),
                    )
                }

                "plurals" -> {
                    val items = node.getElementsByTagName("item")
                    var otherPlaceholders = emptyMap<Int, String>()
                    for (j in 0 until items.length) {
                        val item = items.item(j) as Element
                        if (item.getAttribute("quantity") == "other") {
                            otherPlaceholders = extractPlaceholders(item.textContent ?: "")
                        }
                    }
                    plurals[name] = BasePluralEntry(placeholders = otherPlaceholders)
                }
            }
        }
        return BaseCatalog(strings = strings, plurals = plurals)
    }

    private fun validateTier1CatalogParity(
        resDir: File,
        expectedLocales: Map<String, Set<String>>,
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
                    }

                    "plurals" -> {
                        val baseEntry = base.plurals[name]
                        if (baseEntry == null) {
                            violations += "Extra plurals $name in $localeDirName/strings.xml not present in values/strings.xml"
                            continue
                        }
                        val items = node.getElementsByTagName("item")
                        val actualQuantities = mutableMapOf<String, String>()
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
                        }
                        if (foundPlurals.put(name, actualQuantities) != null) {
                            violations += "Duplicate plurals $name in $localeDirName/strings.xml"
                        }
                        if (actualQuantities.keys != expectedQuantities) {
                            violations += "CLDR plural quantity mismatch in $localeDirName/strings.xml/$name: " +
                                "expected=$expectedQuantities actual=${actualQuantities.keys}"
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

    private fun resolveWearFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("wear", relativePath)
    }
}
