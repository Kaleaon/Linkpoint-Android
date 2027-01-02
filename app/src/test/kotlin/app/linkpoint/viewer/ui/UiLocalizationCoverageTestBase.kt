package app.linkpoint.viewer.ui

import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.viewer.locale.AppLanguages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.w3c.dom.Element
import java.io.File
import java.text.Bidi
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

abstract class UiLocalizationCoverageTestBase : UiLocalizationCoverageTestSupport() {
    protected val sentenceTerminatorRegex = Regex("""[.!?。！？؟]+""")

    protected val sentenceWordCharRegex = Regex("""[\p{L}\p{N}]""")

    internal fun countSentences(text: String): Int {
        var cleaned = text.trim()
        if (cleaned.isEmpty()) return 0
        cleaned = sentenceNumPrefixRegex.replace(cleaned, "")
        cleaned = sentenceUrlRegex.replace(cleaned, " ")
        cleaned = sentenceDomainRegex.replace(cleaned, " ")
        cleaned = sentenceFileExtRegex.replace(cleaned, " ")
        cleaned = formatPlaceholderStripRegex.replace(cleaned, " ")
        cleaned = sentenceIpv4OrDecimalRegex.replace(cleaned, " ")
        cleaned = sentenceEllipsisRegex.replace(cleaned, " ")
        cleaned = sentenceAbbrevRegex.replace(cleaned, " ")
        cleaned = sentenceQuotedSpanRegex.replace(cleaned, " quoted ")
        return sentenceTerminatorRegex.split(cleaned).count { part ->
            sentenceWordCharRegex.find(part.trim()) != null
        }
    }

    internal fun cleanProseLength(text: String): Int {
        val withoutPlaceholders = formatPlaceholderStripRegex.replace(text, "")
        return passthroughWhitespaceRegex.replace(withoutPlaceholders, " ").trim().length
    }

    internal fun findTruncationReason(
        localeDirName: String,
        stringName: String,
        baseText: String,
        localizedText: String,
    ): String? {
        val baseSentences = countSentences(baseText)
        if (baseSentences < 2) return null
        val baseLen = cleanProseLength(baseText)
        if (baseLen < 30) return null
        val locSentences = countSentences(localizedText)
        val locLen = cleanProseLength(localizedText)
        val ratio = if (baseLen > 0) locLen.toDouble() / baseLen.toDouble() else 1.0

        val idiomAllowed = singleSentenceIdiomAllowlist[localeDirName].orEmpty()
        if (locSentences < baseSentences && stringName !in idiomAllowed) {
            when (localeDirName) {
                "values-zh-rCN" -> {
                    if (("，" !in localizedText && "," !in localizedText) || ratio < 0.22) {
                        return "dropped sentence(s): expected>=$baseSentences actual=$locSentences " +
                            "ratio=${"%.2f".format(Locale.ROOT, ratio)}"
                    }
                }

                "values-ar" -> {
                    if (ratio < 0.72) {
                        return "dropped sentence(s): expected>=$baseSentences actual=$locSentences " +
                            "ratio=${"%.2f".format(Locale.ROOT, ratio)}"
                    }
                }

                else -> {
                    return "dropped sentence(s): expected>=$baseSentences actual=$locSentences " +
                        "ratio=${"%.2f".format(Locale.ROOT, ratio)}"
                }
            }
        }

        val minLongRatio = longProseMinRatioByLocale[localeDirName]
        if (minLongRatio != null && baseLen >= 120 && ratio < minLongRatio) {
            return "short multi-sentence translation: ratio=${"%.2f".format(Locale.ROOT, ratio)} < " +
                "${"%.2f".format(Locale.ROOT, minLongRatio)} (base_len=$baseLen, loc_len=$locLen)"
        }

        return null
    }

    protected fun hasUnescapedDoubleQuote(body: String): Boolean {
        val target = if (body.length >= 2 &&
            body.startsWith("\"") &&
            body.endsWith("\"") &&
            (body[1].isWhitespace() || body[body.length - 2].isWhitespace())
        ) {
            body.drop(1).dropLast(1)
        } else {
            body
        }
        return unescapedDoubleQuoteRegex.find(target) != null
    }

    internal fun findRawXmlEntityViolations(
        localeDirName: String,
        fileName: String,
        rawXml: String,
    ): List<String> {
        val violations = mutableListOf<String>()
        rawXml.lineSequence().forEachIndexed { idx, line ->
            if (doubleEscapedXmlEntityRegex.find(line) != null) {
                val key = xmlNameAttrRegex.find(line)?.groupValues?.get(1) ?: "line:${idx + 1}"
                violations += "$localeDirName/$fileName:$key [double_escaped_entity] (\"${line.trim()}\")"
            }
        }
        val withoutComments = xmlCommentRegex.replace(rawXml, "")
        for (match in generateSequence(xmlStringElementRegex.find(withoutComments)) { it.next() }) {
            val attrs = match.groupValues[1]
            val body = match.groupValues[2]
            val key = xmlNameAttrRegex.find(attrs)?.groupValues?.get(1) ?: "unknown"
            if (hasUnescapedDoubleQuote(body)) {
                violations += "$localeDirName/$fileName:string:$key [unescaped_double_quote] (\"${body.trim()}\")"
            }
            if (escapedCurlyApostropheRegex.find(body) != null) {
                violations += "$localeDirName/$fileName:string:$key [escaped_curly_apostrophe] (\"${body.trim()}\")"
            }
        }
        for (pluralMatch in generateSequence(xmlPluralsElementRegex.find(withoutComments)) { it.next() }) {
            val pluralAttrs = pluralMatch.groupValues[1]
            val pluralName = xmlNameAttrRegex.find(pluralAttrs)?.groupValues?.get(1) ?: "unknown"
            val pluralBody = pluralMatch.groupValues[2]
            for (itemMatch in generateSequence(xmlItemElementRegex.find(pluralBody)) { it.next() }) {
                val itemAttrs = itemMatch.groupValues[1]
                val itemBody = itemMatch.groupValues[2]
                val quantity = xmlQuantityAttrRegex.find(itemAttrs)?.groupValues?.get(1) ?: "unknown"
                if (hasUnescapedDoubleQuote(itemBody)) {
                    violations += "$localeDirName/$fileName:plurals:$pluralName[$quantity] [unescaped_double_quote] (\"${itemBody.trim()}\")"
                }
                if (escapedCurlyApostropheRegex.find(itemBody) != null) {
                    violations += "$localeDirName/$fileName:plurals:$pluralName[$quantity] [escaped_curly_apostrophe] (\"${itemBody.trim()}\")"
                }
            }
        }
        return violations
    }

    protected fun stripRepetitionExemptions(text: String): String {
        var cleaned = formatPlaceholderStripRegex.replace(text, " 0 ")
        for (phrase in repetitionExemptPhrases) {
            cleaned = cleaned.replace(phrase, " 0 ")
        }
        return cleaned
    }

    protected fun hasRepetitionLoop(text: String, localeDirName: String): Boolean {
        val cleaned = combiningDiacriticsRegex.replace(stripRepetitionExemptions(text), "")
        if (repeatedWordRegex.find(cleaned) != null) return true
        if (repeatedNonLatinChunkRegex.find(cleaned) != null) return true
        if (repeatedSeparatedCharRegex.find(cleaned) != null) return true
        if (localeDirName == "values-ja" && japaneseWholeDupRegex.matches(cleaned.trim())) return true
        return false
    }

    // These exact protocol/product identifiers occur in the two bridge-help resources.
    // The prim name must stay byte-for-byte intact for setup; the prose is still localized.

    protected val lslBridgeObjectNameRegex = Regex("""(?<![A-Za-z0-9_])#Linkpoint LSL Bridge v1\.0(?![A-Za-z0-9_]|\.[0-9])""")

    protected val lslBridgeProductNames = listOf(
        Regex("""(?<![A-Za-z0-9_#])Firestorm LSL Bridge(?![A-Za-z0-9_])"""),
        Regex("""(?<![A-Za-z0-9_#])Linkpoint LSL Bridge(?![A-Za-z0-9_])"""),
    )

    protected fun hasEmbeddedEnglishRun(text: String, resourceLabel: String, baseText: String): Boolean {
        val withoutPlaceholders = formatPlaceholderStripRegex.replace(text, " ")
        val withoutUris = uriStripRegex.replace(withoutPlaceholders, " ")
        var withoutExempt = exemptEnglishPhrasesRegex.replace(withoutUris, " ")
        if (resourceLabel == "string:lsl_bridge_setup_guide_body" ||
            resourceLabel == "string:lsl_bridge_no_bridge_hint"
        ) {
            if (resourceLabel == "string:lsl_bridge_setup_guide_body" &&
                lslBridgeObjectNameRegex.find(baseText) != null
            ) {
                withoutExempt = lslBridgeObjectNameRegex.replace(withoutExempt, " ")
            }
            for (product in lslBridgeProductNames) {
                if (product.find(baseText) != null) {
                    withoutExempt = product.replace(withoutExempt, " ")
                }
            }
        }
        return embeddedEnglishRunRegex.find(withoutExempt) != null
    }

    protected fun findNonLatinEnglishUiLeakTokens(text: String): List<String> {
        val withoutPlaceholders = formatPlaceholderStripRegex.replace(text, " ")
        val withoutUris = uriStripRegex.replace(withoutPlaceholders, " ")
        val cleaned = exemptEnglishPhrasesRegex.replace(withoutUris, " ")
        return nonLatinEnglishUiLeakRegex.findAll(cleaned).map { it.value }.toSortedSet().toList()
    }

    internal fun hasBalancedParentheses(text: String): Boolean {
        var depth = 0
        for (ch in text) {
            when (ch) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth < 0) return false
                }
            }
        }
        return depth == 0
    }

    protected fun isValidTime12To24Conversion(baseText: String, localizedText: String): Boolean = time12HourRegex.find(baseText) != null && time24HourRegex.find(localizedText) != null

    protected fun checkSemanticQualityForEntry(
        localeDirName: String,
        fileName: String,
        resourceLabel: String,
        allowlistKeys: List<String>,
        baseText: String,
        localizedText: String,
        allowed: Set<String>,
        violations: MutableList<String>,
    ) {
        val isAllowlisted = allowlistKeys.any { it in allowed }

        // 1. SentencePiece unknown token (U+2047 ⁇)
        if ("\u2047" in localizedText && "\u2047" !in baseText) {
            violations += "$localeDirName/$fileName:$resourceLabel [u2047_unk] (\"$localizedText\")"
        }

        // 2. NMT repetition loops, hallucinated symbols, asterisk-only garbage, parenthesized echo loops
        if (hallucinatedSymbolRegex.find(localizedText) != null && hallucinatedSymbolRegex.find(baseText) == null) {
            violations += "$localeDirName/$fileName:$resourceLabel [symbol_hallucination] (\"$localizedText\")"
        }
        if (asteriskOnlyRegex.matches(localizedText) && !asteriskOnlyRegex.matches(baseText)) {
            violations += "$localeDirName/$fileName:$resourceLabel [asterisk_only] (\"$localizedText\")"
        }
        if (parenEchoRegex.find(localizedText) != null && parenEchoRegex.find(baseText) == null) {
            violations += "$localeDirName/$fileName:$resourceLabel [paren_echo] (\"$localizedText\")"
        }
        if (hasRepetitionLoop(localizedText, localeDirName) && !hasRepetitionLoop(baseText, localeDirName)) {
            violations += "$localeDirName/$fileName:$resourceLabel [repetition_loop] (\"$localizedText\")"
        }

        // 3. Exact lowercase protocol scheme preservation
        for (scheme in requiredProtocolSchemes) {
            if (scheme in baseText && scheme !in localizedText) {
                violations += "$localeDirName/$fileName:$resourceLabel [uri_scheme:$scheme] (\"$localizedText\")"
            }
        }

        // 4. Ampersand-to-escaped-quote substitution (\" replacing base &)
        if ("&" in baseText && "&" !in localizedText && "\\\"" in localizedText && "\\\"" !in baseText) {
            violations += "$localeDirName/$fileName:$resourceLabel [amp_to_quote] (\"$localizedText\")"
        }

        val isTimeConversion = isValidTime12To24Conversion(baseText, localizedText)
        val baseWithoutPlaceholders = formatPlaceholderStripRegex.replace(baseText, "")
        val locWithoutPlaceholders = formatPlaceholderStripRegex.replace(localizedText, "")

        // 5. Target-script presence in non-Latin locales
        val scriptRegex = targetScriptRegexByLocale[localeDirName]
        if (scriptRegex != null &&
            !isAllowlisted &&
            !isTimeConversion &&
            baseAsciiLetterRegex.find(baseWithoutPlaceholders) != null &&
            scriptRegex.find(localizedText) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [missing_target_script] (\"$localizedText\")"
        }

        // 6. Placeholder-only translation when base English contains non-placeholder prose words
        if (!isAllowlisted &&
            !isTimeConversion &&
            baseAsciiWordRegex.find(baseWithoutPlaceholders) != null &&
            anyUnicodeLetterRegex.find(locWithoutPlaceholders) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [placeholder_only] (\"$localizedText\")"
        }

        // 7. Embedded English prose run (3+ consecutive ASCII words) in non-Latin locales
        if (scriptRegex != null &&
            !isAllowlisted &&
            hasEmbeddedEnglishRun(localizedText, resourceLabel, baseText)
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [embedded_english] (\"$localizedText\")"
        }

        if (resourceLabel == "string:lsl_bridge_setup_guide_body" &&
            lslBridgeObjectNameRegex.find(baseText) != null &&
            lslBridgeObjectNameRegex.find(localizedText) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [lsl_bridge_object_identifier_changed] (\"$localizedText\")"
        }

        // 8. Arabic RTL directional arrow must flip LTR → / ASCII -> to RTL ←
        if (localeDirName == "values-ar" &&
            (("→" in baseText && "→" in localizedText) || "->" in localizedText)
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [unflipped_rtl_arrow] (\"$localizedText\")"
        }

        // 9. Untranslated English status prefixes (Off —, Active —, Enabled —, Disabled —) in Latin-script locales
        if (localeDirName in latinScriptLocales &&
            !isAllowlisted &&
            englishStatusPrefixRegex.find(localizedText.trim()) != null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [english_status_prefix] (\"$localizedText\")"
        }

        // 10. Untranslated English safety command phrases in Latin-script locales
        if (localeDirName in latinScriptLocales &&
            !isAllowlisted &&
            englishSafetyPhraseRegex.find(localizedText) != null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [english_safety_phrase] (\"$localizedText\")"
        }

        // 11. Multi-sentence truncation (dropped sentences or severe length-ratio drop on long prose)
        if (!isAllowlisted && resourceLabel.startsWith("string:")) {
            val stringName = resourceLabel.removePrefix("string:")
            val truncationReason = findTruncationReason(
                localeDirName = localeDirName,
                stringName = stringName,
                baseText = baseText,
                localizedText = localizedText,
            )
            if (truncationReason != null) {
                violations += "$localeDirName/$fileName:$resourceLabel [truncated_translation] ($truncationReason: \"$localizedText\")"
            }
        }

        // 12. Hallucinated Arabic "(أ)" list prefix absent from base English text
        if (localeDirName == "values-ar" &&
            arabicHallucinatedAlifPrefixRegex.find(localizedText) != null &&
            baseLetterAPrefixRegex.find(baseText) == null &&
            "(أ)" !in baseText
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [arabic_hallucinated_alif_prefix] (\"$localizedText\")"
        }

        // 12b. Stray KDE desktop trailing "Name" suffix in Simplified Chinese absent from base English text
        if (localeDirName == "values-zh-rCN" &&
            zhTrailingNameArtifactRegex.find(localizedText) != null &&
            zhTrailingNameArtifactRegex.find(baseText) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [zh_trailing_name_artifact] (\"$localizedText\")"
        }

        // 12c. Corrupted "^" or "\" separator in Simplified Chinese where base uses "·" or "→"
        if (localeDirName == "values-zh-rCN" &&
            zhBaseSeparatorRegex.find(baseText) != null &&
            zhCorruptedSeparatorRegex.find(baseText) == null &&
            zhCorruptedSeparatorRegex.find(localizedText) != null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [zh_separator_corruption] (\"$localizedText\")"
        }

        // 12d. Hallucinated spaced desktop accelerator tokens such as "( A)" or "( E)" absent from base English text
        if (hallucinatedDesktopMnemonicRegex.find(localizedText) != null &&
            hallucinatedDesktopMnemonicRegex.find(baseText) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [hallucinated_desktop_mnemonic] (\"$localizedText\")"
        }

        // 13. Base-text-conditioned domain glossary and NMT jargon guardrails
        val glossaryMatchText = if (localeDirName == "values-ar") {
            arabicDiacriticsRegex.replace(localizedText, "")
        } else {
            localizedText
        }
        val resourceName = resourceLabel.substringAfter(':').substringBefore('[')
        for (rule in glossaryRules) {
            if (rule.localeDirName != "*" && rule.localeDirName != localeDirName) continue
            if (rule.keyExcludePattern?.find(resourceName) != null) continue
            if (rule.basePattern.find(baseText) == null) continue
            if (rule.baseExcludePattern?.find(baseText) != null) continue
            if (rule.bannedPattern.find(glossaryMatchText) != null) {
                violations += "$localeDirName/$fileName:$resourceLabel [${rule.category}] (\"$localizedText\")"
            }
        }

        // 13b. Unexempted common English UI words leaked inside non-Latin Tier-1 strings
        if (!isAllowlisted && localeDirName in targetScriptRegexByLocale) {
            val leakedTokens = findNonLatinEnglishUiLeakTokens(localizedText)
            if (leakedTokens.isNotEmpty()) {
                violations += "$localeDirName/$fileName:$resourceLabel [non_latin_english_ui_leak] (${leakedTokens.joinToString(", ")}) (\"$localizedText\")"
            }
        }

        // 14. Parenthesis balance when base English is balanced
        if (hasBalancedParentheses(baseText) && !hasBalancedParentheses(localizedText)) {
            violations += "$localeDirName/$fileName:$resourceLabel [unbalanced_parentheses] (\"$localizedText\")"
        }
    }

    internal fun findSemanticQualityViolations(
        localeDirName: String,
        fileName: String,
        localizedStrings: Map<String, String>,
        localizedPlurals: Map<String, Map<String, String>>,
        baseStrings: Map<String, String>,
        basePlurals: Map<String, String>,
        allowlist: Map<String, Set<String>>,
    ): List<String> {
        val allowed = (allowlist["global"].orEmpty()) + (allowlist[localeDirName].orEmpty())
        val violations = mutableListOf<String>()
        for ((name, text) in localizedStrings) {
            val baseText = baseStrings[name] ?: continue
            checkSemanticQualityForEntry(
                localeDirName = localeDirName,
                fileName = fileName,
                resourceLabel = "string:$name",
                allowlistKeys = listOf("string:$name"),
                baseText = baseText,
                localizedText = text,
                allowed = allowed,
                violations = violations,
            )
        }
        for ((name, items) in localizedPlurals) {
            val baseOther = basePlurals[name] ?: continue
            if (localeDirName == "values-ar" &&
                name !in arabicIdenticalPluralAllowlist &&
                "plurals:$name" !in allowed &&
                items.size >= 2
            ) {
                val distinctForms = items.values.map { it.trim() }.toSet()
                val oneForm = items["one"]?.trim()
                val twoForm = items["two"]?.trim()
                val fewForm = items["few"]?.trim()
                val manyForm = items["many"]?.trim()
                val otherForm = items["other"]?.trim()
                if (distinctForms.size == 1) {
                    violations += "$localeDirName/$fileName:plurals:$name [collapsed_arabic_plural] (\"${items.values.first()}\")"
                } else if ("plurals:$name[two]" !in allowed &&
                    oneForm != null &&
                    twoForm != null &&
                    oneForm == twoForm
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [collapsed_arabic_dual] (\"$twoForm\")"
                } else if (twoForm != null &&
                    fewForm != null &&
                    manyForm != null &&
                    otherForm != null &&
                    twoForm == fewForm &&
                    fewForm == manyForm &&
                    manyForm == otherForm
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [collapsed_arabic_non_singular] (\"$twoForm\")"
                } else if (distinctForms.size <= 2) {
                    violations += "$localeDirName/$fileName:plurals:$name [collapsed_arabic_plural_forms] (\"${distinctForms.joinToString(" | ")}\")"
                }
            }
            if (localeDirName == "values-ru" &&
                name !in russianPluralInflectionAllowlist &&
                "plurals:$name" !in allowed &&
                items.size >= 2
            ) {
                val distinctForms = items.values.map { it.trim() }.toSet()
                val oneForm = items["one"]?.trim()
                val fewForm = items["few"]?.trim()
                val manyForm = items["many"]?.trim()
                val parentheticalForm = items.values.firstOrNull { russianParentheticalPluralRegex.find(it) != null }
                if (parentheticalForm != null) {
                    violations += "$localeDirName/$fileName:plurals:$name [russian_parenthetical_plural] (\"$parentheticalForm\")"
                } else if (distinctForms.size == 1 &&
                    oneForm != null &&
                    russianGenitivePluralAfterCountRegex.find(oneForm) != null
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [russian_uninflected_genitive_plural] (\"$oneForm\")"
                } else if (distinctForms.size > 1 &&
                    oneForm != null &&
                    fewForm != null &&
                    oneForm == fewForm
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [russian_collapsed_one_few] (\"$oneForm\")"
                } else if (distinctForms.size > 1 &&
                    fewForm != null &&
                    manyForm != null &&
                    fewForm == manyForm &&
                    hasRussianNominativeGenitivePluralAfterCount(fewForm)
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [russian_collapsed_few_many_genitive] (\"$fewForm\")"
                }
            }
            for ((quantity, text) in items) {
                checkSemanticQualityForEntry(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    resourceLabel = "plurals:$name[$quantity]",
                    allowlistKeys = listOf("plurals:$name", "plurals:$name[$quantity]"),
                    baseText = baseOther,
                    localizedText = text,
                    allowed = allowed,
                    violations = violations,
                )
            }
        }
        return violations
    }

    internal fun assertTier1CatalogParity(resDir: File, xmlFiles: List<String>) {
        val baseDir = File(resDir, "values")

        val tier1Locales = linkedMapOf(
            "values-es" to setOf("one", "many", "other"),
            "values-pt-rBR" to setOf("one", "many", "other"),
            "values-fr" to setOf("one", "many", "other"),
            "values-de" to setOf("one", "other"),
            "values-it" to setOf("one", "many", "other"),
            "values-ru" to setOf("one", "few", "many", "other"),
            "values-ja" to setOf("other"),
            "values-ko" to setOf("other"),
            "values-zh-rCN" to setOf("other"),
            "values-ar" to setOf("zero", "one", "two", "few", "many", "other"),
        )

        // Verify 1:1 directory-to-BCP-47-tag parity with AppLanguages.ALL and actual res/values-* directories.
        val expectedNonEnglishTags = AppLanguages.ALL
            .map { it.tag }
            .filter { it != "en" }
            .toSet()
        val configuredTags = tier1Locales.keys.map(::localeDirToBcp47Tag).toSet()
        assertEquals(
            "Expected tier1Locales directories to match non-English AppLanguages.ALL tags 1:1",
            expectedNonEnglishTags,
            configuredTags,
        )
        val actualLocaleDirs = resDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("values-") && File(it, "strings.xml").isFile }
            ?.map { it.name }
            ?.toSet()
            .orEmpty()
        assertEquals(
            "Expected res/values-* locale directories to match tier1Locales 1:1",
            tier1Locales.keys,
            actualLocaleDirs,
        )

        val allowlistFile = resolveAppFile("src/test/resources/localization/english_passthrough_allowlist.txt")
        assertTrue("Expected passthrough allowlist at ${allowlistFile.path}", allowlistFile.isFile)
        val passthroughAllowlist = parseEnglishPassthroughAllowlist(allowlistFile)
        val validAllowlistSections = setOf("global") + tier1Locales.keys
        val unknownSections = passthroughAllowlist.keys - validAllowlistSections
        assertTrue(
            "Unknown sections in ${allowlistFile.name}: $unknownSections",
            unknownSections.isEmpty(),
        )

        val unnumberedFormatRegex = Regex("""(?<!%)%(?!%|\d+\$)[sdfoxegacSDX]""")
        val positionalFormatRegex = Regex("""(?<!%)%(\d+)\$(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?([sdfoxegacSDX])""")

        fun extractPlaceholders(text: String): Map<Int, String> {
            val result = mutableMapOf<Int, String>()
            for (match in positionalFormatRegex.findAll(text)) {
                val index = match.groupValues[1].toInt()
                val type = match.groupValues[2].lowercase()
                result[index] = type
            }
            return result
        }

        val factory = DocumentBuilderFactory.newInstance()

        data class BaseStringEntry(
            val translatable: Boolean,
            val formatted: Boolean,
            val text: String,
            val placeholders: Map<Int, String>,
        )

        data class BasePluralEntry(
            val itemTexts: Set<String>,
            val otherText: String,
            val placeholders: Map<Int, String>,
        )

        val baseStringsByFile = mutableMapOf<String, Map<String, BaseStringEntry>>()
        val basePluralsByFile = mutableMapOf<String, Map<String, BasePluralEntry>>()
        val orderingViolations = mutableListOf<String>()
        val missingStringViolations = mutableListOf<String>()
        val missingPluralViolations = mutableListOf<String>()
        val passthroughViolations = mutableListOf<String>()
        val semanticViolations = mutableListOf<String>()

        for (fileName in xmlFiles) {
            val baseFile = File(baseDir, fileName)
            assertTrue("Expected base XML file: ${baseFile.path}", baseFile.isFile)
            semanticViolations += findRawXmlEntityViolations(
                localeDirName = "values",
                fileName = fileName,
                rawXml = readUtf8(baseFile),
            )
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
                        val itemTexts = mutableSetOf<String>()
                        for (j in 0 until items.length) {
                            val item = items.item(j) as Element
                            val itemText = item.textContent ?: ""
                            itemTexts += itemText.trim()
                            if (item.getAttribute("quantity") == "other") {
                                otherText = itemText
                                otherPlaceholders = extractPlaceholders(itemText)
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
            baseStringsByFile[fileName] = strings
            basePluralsByFile[fileName] = plurals
        }

        for ((localeDirName, expectedQuantities) in tier1Locales) {
            val localeDir = File(resDir, localeDirName)
            assertTrue("Missing Tier-1 locale directory: ${localeDir.path}", localeDir.isDirectory)

            for (fileName in xmlFiles) {
                val localeFile = File(localeDir, fileName)
                assertTrue("Missing translated catalog: ${localeFile.path}", localeFile.isFile)
                val doc = factory.newDocumentBuilder().parse(localeFile)
                val baseStrings = baseStringsByFile.getValue(fileName)
                val basePlurals = basePluralsByFile.getValue(fileName)

                val expectedTranslatableStrings = baseStrings.filterValues { it.translatable }.keys
                val nonTranslatableStrings = baseStrings.filterValues { !it.translatable }.keys
                val foundStrings = mutableMapOf<String, String>()
                val foundPlurals = mutableMapOf<String, Map<String, String>>()
                val orderedEntries = mutableListOf<Pair<String, String>>()

                val children = doc.documentElement.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    val name = node.getAttribute("name")
                    orderedEntries += name to node.tagName
                    when (node.tagName) {
                        "string" -> {
                            assertFalse(
                                "Non-translatable string $name must be omitted from $localeDirName/$fileName",
                                name in nonTranslatableStrings,
                            )
                            val base = baseStrings[name]
                            assertTrue(
                                "Extra string $name in $localeDirName/$fileName not present in values/$fileName",
                                base != null && base.translatable,
                            )
                            val text = node.textContent ?: ""
                            assertTrue(
                                "Duplicate string $name in $localeDirName/$fileName",
                                foundStrings.put(name, text) == null,
                            )
                            assertTrue(
                                "Blank translation for $name in $localeDirName/$fileName",
                                text.isNotBlank(),
                            )
                            if (base!!.formatted) {
                                assertFalse(
                                    "Unnumbered format specifier in $localeDirName/$fileName/$name: \"$text\"",
                                    unnumberedFormatRegex.containsMatchIn(text),
                                )
                                val actualPlaceholders = extractPlaceholders(text)
                                assertTrue(
                                    "Placeholder mismatch in $localeDirName/$fileName/$name: " +
                                        "expected=${base.placeholders} actual=$actualPlaceholders text=\"$text\"",
                                    actualPlaceholders == base.placeholders,
                                )
                            }
                        }

                        "plurals" -> {
                            val base = basePlurals[name]
                            assertTrue(
                                "Extra plurals $name in $localeDirName/$fileName not present in values/$fileName",
                                base != null,
                            )
                            val items = node.getElementsByTagName("item")
                            val actualQuantities = mutableMapOf<String, String>()
                            for (j in 0 until items.length) {
                                val item = items.item(j) as Element
                                val q = item.getAttribute("quantity")
                                val text = item.textContent ?: ""
                                assertTrue(
                                    "Duplicate quantity '$q' in $localeDirName/$fileName/$name",
                                    actualQuantities.put(q, text) == null,
                                )
                                assertTrue(
                                    "Blank plural '$q' for $name in $localeDirName/$fileName",
                                    text.isNotBlank(),
                                )
                                assertFalse(
                                    "Unnumbered format specifier in $localeDirName/$fileName/$name[$q]: \"$text\"",
                                    unnumberedFormatRegex.containsMatchIn(text),
                                )
                                val actualPlaceholders = extractPlaceholders(text)
                                assertTrue(
                                    "Placeholder mismatch in $localeDirName/$fileName/$name[$q]: " +
                                        "expected=${base!!.placeholders} actual=$actualPlaceholders text=\"$text\"",
                                    actualPlaceholders == base.placeholders,
                                )
                            }
                            assertTrue(
                                "Duplicate plurals $name in $localeDirName/$fileName",
                                foundPlurals.put(name, actualQuantities) == null,
                            )
                            assertTrue(
                                "CLDR plural quantity mismatch in $localeDirName/$fileName/$name: " +
                                    "expected=$expectedQuantities actual=${actualQuantities.keys}",
                                actualQuantities.keys == expectedQuantities,
                            )
                        }
                    }
                }

                val outOfOrder = findOutOfOrderKeys(orderedEntries)
                if (outOfOrder.isNotEmpty()) {
                    orderingViolations += "$localeDirName/$fileName (${outOfOrder.size}): ${outOfOrder.take(5)}"
                }

                val missingStrings = expectedTranslatableStrings - foundStrings.keys
                if (missingStrings.isNotEmpty()) {
                    missingStringViolations += "$localeDirName/$fileName (${missingStrings.size}): ${missingStrings.take(10)}"
                }
                val missingPlurals = basePlurals.keys - foundPlurals.keys
                if (missingPlurals.isNotEmpty()) {
                    missingPluralViolations += "$localeDirName/$fileName (${missingPlurals.size}): ${missingPlurals.take(10)}"
                }

                passthroughViolations += findEnglishPassthroughViolations(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    localizedStrings = foundStrings,
                    localizedPlurals = foundPlurals,
                    baseStrings = baseStrings.mapValues { it.value.text },
                    basePlurals = basePlurals.mapValues { it.value.itemTexts },
                    allowlist = passthroughAllowlist,
                )

                val rawXml = readUtf8(localeFile)
                semanticViolations += findRawXmlEntityViolations(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    rawXml = rawXml,
                )
                semanticViolations += findSemanticQualityViolations(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    localizedStrings = foundStrings,
                    localizedPlurals = foundPlurals,
                    baseStrings = baseStrings.mapValues { it.value.text },
                    basePlurals = basePlurals.mapValues { it.value.otherText },
                    allowlist = passthroughAllowlist,
                )
            }
        }

        val failureSections = buildList {
            if (orderingViolations.isNotEmpty()) {
                add(
                    "Found ${orderingViolations.size} catalog(s) with out-of-order keys " +
                        "(run: python3 tools/ci/sort_string_catalogs.py --fix): ${orderingViolations.take(20)}",
                )
            }
            if (missingStringViolations.isNotEmpty()) {
                add(
                    "Found ${missingStringViolations.size} catalog(s) with missing strings: " +
                        "${missingStringViolations.take(20)}",
                )
            }
            if (missingPluralViolations.isNotEmpty()) {
                add(
                    "Found ${missingPluralViolations.size} catalog(s) with missing plurals: " +
                        "${missingPluralViolations.take(20)}",
                )
            }
            if (passthroughViolations.isNotEmpty()) {
                add(
                    "Found ${passthroughViolations.size} untranslated English passthrough string(s)/plural(s) " +
                        "not in ${allowlistFile.name}: ${passthroughViolations.take(20)}",
                )
            }
            if (semanticViolations.isNotEmpty()) {
                add(
                    "Found ${semanticViolations.size} localization semantic quality violation(s): " +
                        "${semanticViolations.take(20)}",
                )
            }
        }
        assertTrue(
            failureSections.joinToString(separator = "\n"),
            failureSections.isEmpty(),
        )
    }

    protected fun scanDecimalFormatAndRawFloatParseViolations(
        repoRoot: File,
        scanDirs: List<File>,
        allowlistedFiles: Map<String, String>,
    ): Pair<List<String>, Set<String>> {
        val forbiddenPatterns = listOf(
            "locale_root_decimal_format" to Regex("""String\.format\s*\(\s*Locale\.ROOT\s*,\s*"%\."""),
            "raw_float_or_double_parse" to Regex("""\.to(?:Float|Double)OrNull\s*\(\s*\)"""),
        )
        val violations = mutableListOf<String>()
        val matchedAllowlistedFiles = mutableSetOf<String>()

        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, scanDirs)) {
            if (file.name == "LocaleFormatters.kt") continue
            val codeOnly = readKotlinSourceWithoutComments(file)
            for ((ruleName, regex) in forbiddenPatterns) {
                var match = regex.find(codeOnly)
                while (match != null) {
                    if (allowlistedFiles[relative] != null) {
                        matchedAllowlistedFiles += relative
                    } else {
                        val offset = match.range.first
                        var lineNumber = 1
                        for (i in 0 until offset) {
                            if (codeOnly[i] == '\n') lineNumber++
                        }
                        val snippet = match.value.trim().replace('\n', ' ')
                        violations += "$relative:$lineNumber [$ruleName]: $snippet"
                    }
                    match = match.next()
                }
            }
        }
        return violations to matchedAllowlistedFiles
    }

    protected fun scanUiLocaleGuardrailViolations(
        repoRoot: File,
        scanDirs: List<File>,
        allowlistedLocaleGetDefaultFormatters: Map<String, String>,
    ): Pair<List<String>, Set<String>> {
        val stringFormatCallRegex = Regex("""\bString\.format\s*\(([^,\n)]+)""")
        val localeGetDefaultFormatterRegex = Regex(
            """(?:String\.format\s*\(\s*(?:java\.util\.)?Locale\.getDefault\s*\(\s*\)|\.withLocale\s*\(\s*(?:java\.util\.)?Locale\.getDefault\s*\(\s*\))""",
        )
        val ofLocalizedWithoutWithLocaleRegex = Regex(
            """DateTimeFormatter\.ofLocalized(?:Date|Time|DateTime)\s*\([^)]*\)(?:\s*\.\s*(?!withLocale\b)[A-Za-z0-9_]+\s*\((?:\([^()]*\)|[^()])*\))*\s*\.\s*format\s*\(""",
        )
        val rememberBlockRegex = Regex("""\bremember\s*\(([^)]*)\)\s*\{""")
        val dateFormatterInRememberRegex = Regex("""\b(?:DateTimeFormatter|[A-Za-z0-9_]*(?:DateFmt|TimeFmt)|SimpleDateFormat)\b""")

        val violations = mutableListOf<String>()
        val matchedAllowlisted = mutableSetOf<String>()

        fun lineNumberAt(code: String, offset: Int): Int {
            var lineNumber = 1
            for (i in 0 until offset) {
                if (code[i] == '\n') lineNumber++
            }
            return lineNumber
        }

        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, scanDirs)) {
            if (file.name == "LocaleFormatters.kt") continue
            val codeOnly = readKotlinSourceWithoutComments(file)

            // 1. Implicit-locale String.format(...)
            var fmtMatch = stringFormatCallRegex.find(codeOnly)
            while (fmtMatch != null) {
                val firstArg = fmtMatch.groupValues[1].trim()
                val hasExplicitLocale = firstArg.startsWith("Locale") ||
                    firstArg.startsWith("java.util.Locale") ||
                    firstArg.contains("locale", ignoreCase = true)
                if (!hasExplicitLocale) {
                    val line = lineNumberAt(codeOnly, fmtMatch.range.first)
                    violations += "$relative:$line [implicit_locale_string_format]: ${fmtMatch.value.trim()}"
                }
                fmtMatch = fmtMatch.next()
            }

            // 2. Locale.getDefault() directly inside UI formatters
            var defaultMatch = localeGetDefaultFormatterRegex.find(codeOnly)
            while (defaultMatch != null) {
                if (allowlistedLocaleGetDefaultFormatters[relative] != null) {
                    matchedAllowlisted += relative
                } else {
                    val line = lineNumberAt(codeOnly, defaultMatch.range.first)
                    violations += "$relative:$line [locale_get_default_ui_formatter]: ${defaultMatch.value.trim()}"
                }
                defaultMatch = defaultMatch.next()
            }

            // 3. DateTimeFormatter.ofLocalized* chained directly to .format(...) without .withLocale(...)
            var dtMatch = ofLocalizedWithoutWithLocaleRegex.find(codeOnly)
            while (dtMatch != null) {
                val line = lineNumberAt(codeOnly, dtMatch.range.first)
                violations += "$relative:$line [of_localized_date_time_missing_with_locale]: ${dtMatch.value.trim().replace('\n', ' ')}"
                dtMatch = dtMatch.next()
            }

            // 4. Unkeyed remember(...) blocks caching DateTimeFormatter / *DateFmt / *TimeFmt formatting
            var remMatch = rememberBlockRegex.find(codeOnly)
            while (remMatch != null) {
                val keys = remMatch.groupValues[1]
                val bodyStart = remMatch.range.last + 1
                var depth = 1
                var idx = bodyStart
                while (idx < codeOnly.length && depth > 0) {
                    when (codeOnly[idx]) {
                        '{' -> depth++
                        '}' -> depth--
                    }
                    idx++
                }
                val body = codeOnly.substring(bodyStart, (idx - 1).coerceAtLeast(bodyStart))
                if (dateFormatterInRememberRegex.containsMatchIn(body) && !keys.contains("locale", ignoreCase = true)) {
                    val line = lineNumberAt(codeOnly, remMatch.range.first)
                    violations += "$relative:$line [unkeyed_remember_date_formatter]: remember(${keys.trim().replace('\n', ' ')})"
                }
                remMatch = remMatch.next()
            }
        }
        return violations to matchedAllowlisted
    }

    protected fun readKotlinSourceWithoutComments(file: File): String = stripKotlinCommentsPreservingLines(readUtf8(file))

    protected fun scanListSorterViolations(
        repoRoot: File,
        roots: List<File>,
        allowlistedFiles: Map<String, String> = emptyMap(),
        matchedAllowlistedFiles: MutableSet<String>? = null,
    ): List<String> {
        val forbiddenPatterns = listOf(
            "String.CASE_INSENSITIVE_ORDER" to Regex("""\bString\.CASE_INSENSITIVE_ORDER\b"""),
            "compareCaseInsensitive" to Regex("""\bcompareCaseInsensitive\b"""),
            "lowercase_in_sorter" to Regex(
                """\b(?:sortedBy|sortedByDescending|sortBy|sortByDescending|thenBy|thenByDescending|compareBy|compareByDescending)\b[^{;\n]*\{[^{}]{0,240}\.lowercase\s*\(""",
            ),
            "lowercase_before_compareTo" to Regex("""\.lowercase\s*\([^)]*\)\s*\.compareTo\s*\("""),
            "lowercase_inside_compareTo" to Regex("""\.compareTo\s*\([^)]*\.lowercase\s*\("""),
            "lowerName_in_sorter" to Regex(
                """\b(?:sortedBy|sortedByDescending|sortBy|sortByDescending|thenBy|thenByDescending|compareBy|compareByDescending)\b[^{;\n]*\{[^{}]{0,240}\blowerName\b""",
            ),
            "raw_name_orEmpty_in_sorter" to Regex(
                """\b(?:sortedBy|sortedByDescending|sortBy|sortByDescending|thenBy|thenByDescending|compareBy|compareByDescending)\b[^{;\n]*\{[^{}]{0,240}\.name\.orEmpty\s*\(""",
            ),
        )
        val violations = mutableListOf<String>()

        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, roots)) {
            val codeOnly = readKotlinSourceWithoutComments(file)
            for ((ruleName, regex) in forbiddenPatterns) {
                var match = regex.find(codeOnly)
                while (match != null) {
                    if (allowlistedFiles[relative] != null) {
                        if (matchedAllowlistedFiles != null) {
                            matchedAllowlistedFiles += relative
                        }
                    } else {
                        val offset = match.range.first
                        var lineNumber = 1
                        for (i in 0 until offset) {
                            if (codeOnly[i] == '\n') lineNumber++
                        }
                        val snippet = match.value.trim().replace('\n', ' ')
                        violations += "$relative:$lineNumber [$ruleName]: $snippet"
                    }
                    match = match.next()
                }
            }
        }
        return violations
    }

    protected fun stripKotlinCommentsPreservingLines(rawSource: String): String {
        val blockCommentRegex = Regex("""/\*[\s\S]*?\*/""")
        val lineCommentRegex = Regex("""//[^\n]*""")
        val withoutBlock = blockCommentRegex.replace(rawSource) { match ->
            match.value.replace(Regex("""[^\n]"""), " ")
        }
        return lineCommentRegex.replace(withoutBlock) { match ->
            " ".repeat(match.value.length)
        }
    }

    internal fun findManualEnglishPluralViolations(
        relativePath: String,
        rawSource: String,
    ): List<String> {
        val codeOnly = stripKotlinCommentsPreservingLines(rawSource)
        val pluralRegex = Regex("""\bif\s*\([^)\n]*(?:==|!=)\s*1\b[^)\n]*\)\s*"[^"\n]*"""")
        val violations = mutableListOf<String>()
        var match = pluralRegex.find(codeOnly)
        while (match != null) {
            val offset = match.range.first
            var lineNumber = 1
            for (i in 0 until offset) {
                if (codeOnly[i] == '\n') lineNumber++
            }
            violations += "$relativePath:$lineNumber: ${match.value.trim()}"
            match = match.next()
        }
        return violations
    }

    internal fun findHardcodedUiStateNoticeViolations(
        relativePath: String,
        rawSource: String,
    ): List<String> {
        val codeOnly = stripKotlinCommentsPreservingLines(rawSource)
        val stateNoticeRegex = Regex(
            """\b(?:statusMessage|statusText|errorMessage|errorText|actionStatus|bannerMessage|feedbackMessage|notecardError|contentsError|balanceError|exportStatus|uploadError|importError|saveError|loadError|onStatus|setStatus|adFeeError|startError|uuidError|searchError|captureStatus|openErrorMessage|fallbackMessage|crashOrErrorMessage|slImageUuidError|flImageUuidError|parseError|browserLaunchError|launchError|titleError|minutesError|destinationError|customAmountError|nameError|mfaError|customStartError|cautionTitle|cautionBody)\s*(?:=|\()\s*"[A-Za-z][^"\n]*"""",
        )
        val violations = mutableListOf<String>()
        var match = stateNoticeRegex.find(codeOnly)
        while (match != null) {
            val offset = match.range.first
            var lineNumber = 1
            for (i in 0 until offset) {
                if (codeOnly[i] == '\n') lineNumber++
            }
            violations += "$relativePath:$lineNumber: ${match.value.trim()}"
            match = match.next()
        }
        return violations
    }

    protected val elvisStringLiteralRegex = Regex("""\?:\s*"([^"\n\\]*(?:\\.[^"\n\\]*)*)"""")

    protected val technicalIdOrRouteRegex = Regex("""^[a-z0-9][a-z0-9_:/.-]*$""")

    protected val hexColorLiteralRegex = Regex("""^#[0-9A-Fa-f]{3,8}$""")

    protected val contextGetStringFallbackRegex = Regex(
        """\?\.(?:getString|resources\?\.getQuantityString)\s*\(|(?:context|ctx)\s*\?\.\s*let\s*\{""",
    )

    internal fun findHardcodedElvisFallbackViolations(
        relativePath: String,
        rawSource: String,
    ): List<String> {
        val codeOnly = stripKotlinCommentsPreservingLines(rawSource)
        val violations = mutableListOf<String>()
        var match = elvisStringLiteralRegex.find(codeOnly)
        while (match != null) {
            val literal = match.groupValues[1]
            val offset = match.range.first
            val prefixStart = (offset - 160).coerceAtLeast(0)
            val prefix = codeOnly.substring(prefixStart, offset)
            val isContextGetStringFallback = contextGetStringFallbackRegex.containsMatchIn(prefix)
            val isTechnicalToken = technicalIdOrRouteRegex.matches(literal.trim()) ||
                hexColorLiteralRegex.matches(literal.trim()) ||
                literal.startsWith("scene_") ||
                literal.startsWith("folder_") ||
                literal.startsWith("rule_") ||
                literal.startsWith("custom_") ||
                literal.startsWith("local:") ||
                literal.startsWith("application/") ||
                literal.startsWith("image/") ||
                literal.startsWith("text/") ||
                literal.startsWith("audio/") ||
                literal.startsWith("secondlife://") ||
                literal.startsWith("https://") ||
                literal.startsWith("http://")
            if (!isContextGetStringFallback && !isTechnicalToken && isNonExemptEnglishLiteral(literal)) {
                var lineNumber = 1
                for (i in 0 until offset) {
                    if (codeOnly[i] == '\n') lineNumber++
                }
                violations += "$relativePath:$lineNumber: ?: \"$literal\""
            }
            match = match.next()
        }
        return violations
    }

    protected val arabicCurrencyTokenRegex = Regex("""[+-]?L\$(?:\s*(?:%\d+\$[sdfoxegac]|\d+))?""")

    protected val arabicSignedPlaceholderRegex = Regex("""(?<![A-Za-z0-9_$])[+-]%\d+\$(?:[.,0-9]+)?[sdfoxegac]""")

    protected val arabicSignedDigitTokenRegex = Regex("""(?<![A-Za-z0-9_$\d])[+-]\d+(?:\.\d+)?""")

    protected val arabicNumAtomPattern = """(?:%\d+\$(?:[.,0-9]+)?[sdfoxegac]|\d+(?:\.\d+)?)"""

    protected val arabicStrictNumAtomPattern = """(?:%\d+\$(?:[.,0-9]+)?[dfoxeg]|\d+(?:\.\d+)?)"""

    protected val arabicSpacedSlashRatioRegex = Regex(
        """(?:L\$\s*)?$arabicNumAtomPattern(?:[a-zA-Z%]{1,3})?(?:\s+/\s+(?:L\$\s*)?$arabicNumAtomPattern(?:[a-zA-Z%]{1,3})?)+|\u2069\s+/\s+\u2066""",
    )

    protected val arabicMultiplicationDimensionRegex = Regex(
        """$arabicNumAtomPattern(?:\s*×\s*$arabicNumAtomPattern)+""",
    )

    protected val arabicNumericRangeRegex = Regex(
        """$arabicNumAtomPattern(?:%%|[%xم])?(?:\s*–\s*$arabicNumAtomPattern(?:%%|[%xم])?)+|(?<![A-Za-z0-9_])(?:$arabicNumAtomPattern(?:-$arabicNumAtomPattern)+|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?![A-Za-z0-9_])""",
    )

    protected val arabicSlashCommandRegex = Regex(
        """(?<![A-Za-z0-9_/:$)\u0600-\u06FF])/(?:[A-Za-z][A-Za-z0-9_-]*|%\d+\$[sdfoxegac])""",
    )

    protected val arabicCoordinateTupleRegex = Regex(
        """\(\s*$arabicNumAtomPattern(?:\s*,\s*$arabicNumAtomPattern){1,3}\s*\)|\(\s*$arabicNumAtomPattern(?:\s*،\s*$arabicNumAtomPattern){2,3}\s*\)|\(\s*$arabicStrictNumAtomPattern\s*،\s*$arabicStrictNumAtomPattern\s*\)""",
    )

    protected fun isRangeEnclosedInLriPdi(text: String, range: IntRange): Boolean {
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

    protected fun hasBalancedLriPdi(text: String): Boolean {
        var depth = 0
        for (ch in text) {
            when (ch) {
                '\u2066' -> depth++

                '\u2069' -> {
                    depth--
                    if (depth < 0) return false
                }
            }
        }
        return depth == 0
    }

    protected fun reorderRtlVisually(text: String): String {
        val bidi = Bidi(text, Bidi.DIRECTION_RIGHT_TO_LEFT)
        val runCount = bidi.runCount
        val levels = ByteArray(runCount)
        val runs = Array(runCount) { "" }
        val indices = Array(runCount) { it }
        for (i in 0 until runCount) {
            levels[i] = bidi.getRunLevel(i).toByte()
            runs[i] = text.substring(bidi.getRunStart(i), bidi.getRunLimit(i))
        }
        Bidi.reorderVisually(levels, 0, indices, 0, runCount)
        return buildString {
            for (idx in indices) {
                val run = runs[idx]
                if ((levels[idx].toInt() and 1) == 1) {
                    append(run.reversed())
                } else {
                    append(run)
                }
            }
        }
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
            if (!hasBalancedLriPdi(text)) {
                violations += "values-ar/$fileName:$resourceLabel [unbalanced_rtl_bidi_isolate] (\"$text\")"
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
            for (match in generateSequence(arabicSpacedSlashRatioRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_ratio:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicMultiplicationDimensionRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_dimension:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicNumericRangeRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_range:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicSlashCommandRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_slash_command:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicCoordinateTupleRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_coordinate_tuple:${match.value}] (\"$text\")"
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

    protected val rawCoreResultFieldRegex = Regex(
        """\b(?:AppearanceSyncState\.(?:Uploading|Baking|Succeeded|Failed)\s*\)\??\.message""" +
            """|AvatarHealthActionResult\s*\)\??\.message""" +
            """|LinkResult\.Error\s*\)\??\.message""" +
            """|SaveOutfitResult\.Failed\s*\)\??\.reason""" +
            """|BuyObjectResult\.InvalidSale\s*\)\??\.reason""" +
            """|StudioPlanRezOutcome\.Interrupted\s*\)\??\.reason""" +
            """|StudioPlanRezOutcome\.Failed\s*\)\??\.message)\b""",
    )

    protected val rawExceptionDetailFieldRegex = Regex("""\b(?:err|writeErr|e|outcome)\??\.(?:message|reason)\b""")

    protected fun findRawCoreResultFieldReads(relativePath: String, source: String): List<String> {
        val hits = mutableListOf<String>()
        val matches = generateSequence(rawCoreResultFieldRegex.find(source)) { it.next() }
        for (match in matches) {
            hits += "$relativePath: ${match.value}"
        }
        val stem = relativePath.substringBeforeLast('.')
        if (stem == "EstateTerrainTab" || stem == "RezStudioPlanWizardDialog") {
            val codeOnly = stripKotlinCommentsPreservingLines(source)
            val errMatches = generateSequence(rawExceptionDetailFieldRegex.find(codeOnly)) { it.next() }
            for (match in errMatches) {
                hits += "$relativePath: raw ${match.value}"
            }
        }
        return hits
    }

    internal fun findProtocolJargonViolations(
        text: String,
        key: String,
        location: String,
    ): List<String> {
        if (key in protocolJargonKeyAllowlist) return emptyList()
        val matches = protocolJargonDenylistRegex.findAll(text).map { it.value }.distinct().sorted().toList()
        if (matches.isEmpty()) return emptyList()
        return listOf("[protocol_jargon] $location: exposes raw protocol/capability jargon (${matches.joinToString(", ")})")
    }

    protected fun resolveModuleResDir(moduleName: String): File {
        val candidates = listOf(
            File("../$moduleName/src/main/res"),
            File("$moduleName/src/main/res"),
        )
        return candidates.firstOrNull { it.isDirectory } ?: candidates.first()
    }

    protected data class ParsedXmlStrings(
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>,
    )

    protected fun parseStringsXmlEntries(xmlFile: File): ParsedXmlStrings {
        val factory = DocumentBuilderFactory.newInstance()
        val doc = factory.newDocumentBuilder().parse(xmlFile)
        val root = doc.documentElement
        val strings = linkedMapOf<String, String>()
        val plurals = linkedMapOf<String, Map<String, String>>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != org.w3c.dom.Node.ELEMENT_NODE) continue
            val el = node as Element
            val name = el.getAttribute("name")
            if (name.isBlank() || el.getAttribute("translatable") == "false") continue
            when (el.tagName) {
                "string" -> strings[name] = el.textContent

                "plurals" -> {
                    val items = linkedMapOf<String, String>()
                    val itemNodes = el.getElementsByTagName("item")
                    for (j in 0 until itemNodes.length) {
                        val itemEl = itemNodes.item(j) as Element
                        val qty = itemEl.getAttribute("quantity")
                        if (qty.isNotBlank()) items[qty] = itemEl.textContent
                    }
                    plurals[name] = items
                }
            }
        }
        return ParsedXmlStrings(strings = strings, plurals = plurals)
    }
}
