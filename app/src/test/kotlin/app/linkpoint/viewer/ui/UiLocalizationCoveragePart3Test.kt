package app.linkpoint.viewer.ui

import androidx.compose.ui.text.TextStyle
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.isExplicitSlimExport
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.resolveLocaleCatalogFile
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.CanonicalPalettes
import app.linkpoint.viewer.theme.FeaturedDesignCombo
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.localizedLabelResOrNull
import app.linkpoint.viewer.theme.localizedNameResOrNull
import app.linkpoint.viewer.theme.localizedNoteResOrNull
import app.linkpoint.viewer.theme.localizedSubtitleResOrNull
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.labelRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.shortLabelRes as presenceShortLabelRes

class UiLocalizationCoveragePart3Test : UiLocalizationCoverageTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun multiModuleGuardrailScannersDetectViolationsInExtractedModules() {
        val tempRoot = Files.createTempDirectory("linkpoint-multimodule-guardrail-").toFile()
        try {
            File(tempRoot, "settings.gradle.kts").writeText("// synthetic root\n")
            val manifestFile = File(tempRoot, UiSourceRootManifest.MANIFEST_REL_PATH)
            manifestFile.parentFile?.mkdirs()
            manifestFile.writeText(
                """
                {
                  "schema_version": 1,
                  "ui_kotlin_source_roots": [
                    "app/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui",
                    "viewer-data/src/main/kotlin/app/linkpoint/viewer/ui",
                    "media-audio/src/main/kotlin/app/linkpoint/viewer/ui"
                  ]
                }
                """.trimIndent(),
            )
            File(tempRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui").mkdirs()
            val buildStudioUiFile = File(
                tempRoot,
                "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/ExtractedBuildWidget.kt",
            ).apply {
                parentFile?.mkdirs()
                writeText("package app.linkpoint.viewer.ui\nval s = String.format(Locale.US, \"%.1f\", 1.5f)\n")
            }
            val viewerDataFile = File(
                tempRoot,
                "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/ExtractedSorter.kt",
            ).apply {
                parentFile?.mkdirs()
                writeText("package app.linkpoint.viewer.data\nfun sort(xs: List<String>) = xs.sortedBy { it.lowercase(Locale.ROOT) }\n")
            }
            File(tempRoot, "viewer-data/src/main/kotlin/app/linkpoint/viewer/ui").mkdirs()
            File(tempRoot, "media-audio/src/main/kotlin/app/linkpoint/viewer/ui").mkdirs()
            val mediaAudioFile = File(
                tempRoot,
                "media-audio/src/main/kotlin/app/linkpoint/viewer/audio/ExtractedTimer.kt",
            ).apply {
                parentFile?.mkdirs()
                writeText("package app.linkpoint.viewer.audio\nval t = String.format(Locale.US, \"%02d:%02d\", 1, 2)\n")
            }

            val uiViolations = scanLocaleUsViolations(tempRoot, UiSourceRootManifest.resolveUiDirs(tempRoot))
            assertTrue(
                "Expected Locale.US violation in extracted feature-build-studio module (got $uiViolations)",
                uiViolations.any { it.startsWith("feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/ExtractedBuildWidget.kt:") },
            )

            val sorterRoots = UiSourceRootManifest.resolveUiDirs(tempRoot) +
                UiSourceRootManifest.resolveViewerDataDirs(tempRoot) +
                UiSourceRootManifest.resolveViewerRoots(tempRoot)
            val sorterViolations = scanListSorterViolations(tempRoot, sorterRoots)
            assertTrue(
                "Expected lowercase(Locale.ROOT) sorter violation in extracted viewer-data module (got $sorterViolations)",
                sorterViolations.any { it.startsWith("viewer-data/src/main/kotlin/app/linkpoint/viewer/data/ExtractedSorter.kt:") },
            )

            val audioViolations = scanLocaleUsViolations(tempRoot, UiSourceRootManifest.resolveViewerAudioDirs(tempRoot))
            assertTrue(
                "Expected Locale.US violation in extracted media-audio module (got $audioViolations)",
                audioViolations.any { it.startsWith("media-audio/src/main/kotlin/app/linkpoint/viewer/audio/ExtractedTimer.kt:") },
            )
            assertTrue(buildStudioUiFile.isFile && viewerDataFile.isFile && mediaAudioFile.isFile)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun manualPluralAndStateNoticeDetectorsCatchViolations() {
        val badPluralSource = """
            fun label(count: Int): String {
                val suffix = if (count == 1) "" else "s"
                val alt = if (count != 1) "items" else "item"
                return "${'$'}count item${'$'}suffix ${'$'}alt"
            }
        """.trimIndent()
        val pluralViolations = findManualEnglishPluralViolations("BadSample.kt", badPluralSource)
        assertEquals(2, pluralViolations.size)

        val goodPluralSource = """
            // if (count == 1) "commented out"
            fun label(count: Int): UiText = UiText.PluralResource(FeatureWorldToolsR.plurals.world_map_resident_count, count, count)
        """.trimIndent()
        assertTrue(findManualEnglishPluralViolations("GoodSample.kt", goodPluralSource).isEmpty())

        val badStateSource = """
            fun onSave() {
                statusMessage = "Saved settings"
                onStatus("Applied region settings.")
                notecardError = "Object ID is unavailable."
                adFeeError = "Fee must be at least L${'$'}50."
                cautionTitle = "Script Debit Warning"
            }
        """.trimIndent()
        val stateViolations = findHardcodedUiStateNoticeViolations("BadUi.kt", badStateSource)
        assertEquals(5, stateViolations.size)

        val goodStateSource = """
            fun onSave(ctx: Context) {
                // statusMessage = "Commented out"
                statusMessage = ctx.getString(R.string.world_estate_status_applied_region_settings)
                onStatus(ctx.getString(R.string.world_estate_status_applied_estate_settings))
                notecardError = ""
            }
        """.trimIndent()
        assertTrue(findHardcodedUiStateNoticeViolations("GoodUi.kt", goodStateSource).isEmpty())

        val badElvisSource = """
            fun render(err: Throwable?) {
                val msg = err?.message ?: "Something went wrong."
                val label = name ?: "Unknown Resident"
            }
        """.trimIndent()
        val elvisViolations = findHardcodedElvisFallbackViolations("BadElvis.kt", badElvisSource)
        assertEquals(2, elvisViolations.size)

        val goodElvisSource = """
            fun render(context: Context?, err: Throwable?, tabs: Map<String, String>) {
                // val commented = err?.message ?: "Commented fallback"
                val localized = err?.message ?: context?.getString(R.string.common_error) ?: "Error"
                val route = tabs["chat"] ?: "local"
                val color = hex ?: "#FFFFFF"
            }
        """.trimIndent()
        assertTrue(findHardcodedElvisFallbackViolations("GoodElvis.kt", goodElvisSource).isEmpty())
    }

    @Test
    fun arabicRtlCatalogsFlipArrowsAndIsolateEmbeddedLtrTokens() {
        val resDir = resolveAppFile("src/main/res")
        val arDir = File(resDir, "values-ar")
        assertTrue("Expected values-ar directory at ${arDir.path}", arDir.isDirectory)

        val xmlFiles = discoverBaseStringCatalogs(File(resDir, "values"))
        val factory = DocumentBuilderFactory.newInstance()
        val violations = mutableListOf<String>()
        val allArabicStrings = linkedMapOf<String, String>()
        val allArabicPlurals = linkedMapOf<String, Map<String, String>>()

        for (fileName in xmlFiles) {
            val arFile = File(arDir, fileName)
            assertTrue("Expected Arabic catalog: ${arFile.path}", arFile.isFile)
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
            allArabicStrings.putAll(strings)
            allArabicPlurals.putAll(plurals)
            violations += findArabicRtlBidiViolations(fileName, strings, plurals)
        }

        assertTrue(
            "Found ${violations.size} Arabic RTL arrow or BiDi isolate violation(s) in values-ar:\n" +
                violations.take(25).joinToString("\n"),
            violations.isEmpty(),
        )

        // Verify java.text.Bidi in DIRECTION_RIGHT_TO_LEFT mode preserves LTR visual token order
        // on representative values-ar entries across ratios, dimensions, ranges, dates, commands, and tuples.
        val bidiChecks = listOf(
            "conflict_resolver_cap_ready_subtitle" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("conflict_resolver_cap_ready_subtitle"), 12, 38, "Hat"),
                "12 / 38",
            ),
            "contact_sheet_grid_3x2" to Pair(
                allArabicStrings.getValue("contact_sheet_grid_3x2"),
                "3×2",
            ),
            "outfits_attachment_budget_count[other]" to Pair(
                String.format(
                    Locale.ROOT,
                    allArabicPlurals.getValue("outfits_attachment_budget_count").getValue("other"),
                    12,
                    38,
                ),
                "12 / 38",
            ),
            "outfits_slot_occupied_count" to Pair(
                String.format(
                    Locale.ROOT,
                    allArabicStrings.getValue("outfits_slot_occupied_count"),
                    2,
                    5,
                ),
                "2 / 5",
            ),
            "settings_graphics_progressive_draw_distance_interval_summary" to Pair(
                allArabicStrings.getValue("settings_graphics_progressive_draw_distance_interval_summary"),
                "5–30",
            ),
            "settings_parcel_admin_landing_coords" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("settings_parcel_admin_landing_coords"), "128", "64", "25"),
                "(128, 64, 25)",
            ),
            "commerce_texture_dimensions_format" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("commerce_texture_dimensions_format"), 1024, 512, "1.5 MB"),
                "1024 × 512",
            ),
            "world_script_debug_coords" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("world_script_debug_coords"), 128, 64, 25),
                "(128, 64, 25)",
            ),
            "social_calendar_error_start_format" to Pair(
                allArabicStrings.getValue("social_calendar_error_start_format"),
                "2026-11-05 19:30",
            ),
            "world_chat_error_usage_rezplat" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("world_chat_error_usage_rezplat"), "/"),
                "/rezplat [0.01-64]",
            ),
        )
        for ((key, formattedAndExpected) in bidiChecks) {
            val (formatted, expectedVisualToken) = formattedAndExpected
            val visual = reorderRtlVisually(formatted)
            assertTrue(
                "Expected $key to preserve LTR token \"$expectedVisualToken\" in RTL BiDi visual order, got \"$visual\"",
                expectedVisualToken in visual,
            )
        }

        // Verify the detector catches every violation class and accepts isolated RTL strings.
        val syntheticBad = findArabicRtlBidiViolations(
            fileName = "strings_synthetic.xml",
            localizedStrings = mapOf(
                "ascii_arrow" to "ترجمة تلقائية: %1\$s -> %2\$s",
                "unicode_arrow" to "ترجمة تلقائية → %1\$s",
                "unbalanced_lri" to "\u2066+2.00 m",
                "unisolated_linden" to "الرسوم: L\$%1\$d",
                "unisolated_bare_linden" to "دفع L\$",
                "unisolated_signed_linden" to "تم بلوغ الحد اليومي (+L\$ %1\$d إضافي)",
                "unisolated_signed_placeholder" to "أعلى (+%1\$dم)",
                "unisolated_signed_digit" to "تمديد +45 ثانية",
                "unisolated_latin_signed_digit" to "+2.00 m",
                "unisolated_ratio" to "لديك الآن %1\$d / %2\$d ملحقًا",
                "unisolated_split_currency_ratio" to "إنفاق اليوم: \u2066L\$ %1\$d\u2069 / \u2066L\$ %2\$d\u2069",
                "unisolated_dimension_literal" to "عرض 3×2",
                "unisolated_dimension_placeholder" to "%1\$d × %2\$d بكسل",
                "unisolated_endash_range" to "الوقت (5–30 ثانية)",
                "unisolated_hyphen_date" to "استخدم التنسيق 2026-11-05 19:30.",
                "unisolated_hyphen_uuid" to "مثال: 00000000-0000-0000-0000-000000000000.",
                "unisolated_slash_command" to "الاستخدام: /follow <اسم المقيم>",
                "unisolated_slash_placeholder" to "أنت ← /%1\$d",
                "unisolated_coord_tuple" to "نقطة الهبوط: (%1\$s, %2\$s, %3\$s)",
                "unisolated_arabic_comma_tuple" to "الكاميرا (%1\$d، %2\$d، %3\$d)",
            ),
            localizedPlurals = mapOf(
                "unisolated_plural" to mapOf("other" to "المطلوب L\$%1\$d"),
                "unisolated_ratio_plural" to mapOf("other" to "%1\$d / %2\$d ملحق"),
            ),
        )
        assertTrue(syntheticBad.any { "[unflipped_rtl_arrow]" in it && "ascii_arrow" in it })
        assertTrue(syntheticBad.any { "[unflipped_rtl_arrow]" in it && "unicode_arrow" in it })
        assertTrue(syntheticBad.any { "[unbalanced_rtl_bidi_isolate]" in it && "unbalanced_lri" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$%1\$d]" in it && "unisolated_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$]" in it && "unisolated_bare_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:+L\$ %1\$d]" in it && "unisolated_signed_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+%1\$d]" in it && "unisolated_signed_placeholder" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+45]" in it && "unisolated_signed_digit" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+2.00]" in it && "unisolated_latin_signed_digit" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_ratio:%1\$d / %2\$d]" in it && "unisolated_ratio" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_ratio:" in it && "unisolated_split_currency_ratio" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_dimension:3×2]" in it && "unisolated_dimension_literal" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_dimension:%1\$d × %2\$d]" in it && "unisolated_dimension_placeholder" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_range:5–30]" in it && "unisolated_endash_range" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_range:2026-11-05]" in it && "unisolated_hyphen_date" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_range:00000000-0000-0000-0000-000000000000]" in it && "unisolated_hyphen_uuid" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_slash_command:/follow]" in it && "unisolated_slash_command" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_slash_command:/%1\$d]" in it && "unisolated_slash_placeholder" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_coordinate_tuple:(%1\$s, %2\$s, %3\$s)]" in it && "unisolated_coord_tuple" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_coordinate_tuple:(%1\$d، %2\$d، %3\$d)]" in it && "unisolated_arabic_comma_tuple" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$%1\$d]" in it && "unisolated_plural[other]" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_ratio:%1\$d / %2\$d]" in it && "unisolated_ratio_plural[other]" in it })

        val syntheticGood = findArabicRtlBidiViolations(
            fileName = "strings_synthetic.xml",
            localizedStrings = mapOf(
                "flipped_arrow" to "ترجمة تلقائية: %1\$s ← %2\$s",
                "isolated_linden" to "الرسوم: \u2066L\$%1\$d\u2069",
                "isolated_bare_linden" to "دفع \u2066L\$\u2069",
                "isolated_signed_linden" to "تم بلوغ الحد اليومي (\u2066+L\$ %1\$d\u2069 إضافي)",
                "isolated_signed_placeholder" to "أعلى (\u2066+%1\$d\u2069م)",
                "isolated_signed_digit" to "تمديد \u2066+45\u2069 ثانية",
                "isolated_latin_signed_digit" to "\u2066+2.00 m\u2069",
                "isolated_ratio" to "لديك الآن \u2066%1\$d / %2\$d\u2069 ملحقًا",
                "isolated_currency_ratio" to "إنفاق اليوم: \u2066L\$ %1\$d / L\$ %2\$d\u2069",
                "isolated_dimension" to "عرض \u20663×2\u2069 و\u2066%1\$d × %2\$d\u2069 بكسل",
                "isolated_range" to "الوقت (\u20665–30\u2069 ثانية)",
                "isolated_date" to "استخدم التنسيق \u20662026-11-05 19:30\u2069.",
                "isolated_uuid" to "مثال: \u206600000000-0000-0000-0000-000000000000\u2069.",
                "isolated_slash_command" to "الاستخدام: \u2066/follow\u2069 <اسم المقيم>",
                "isolated_slash_placeholder" to "أنت ← \u2066/%1\$d\u2069",
                "isolated_coord_tuple" to "نقطة الهبوط: \u2066(%1\$s, %2\$s, %3\$s)\u2069",
                "isolated_arabic_comma_tuple" to "الكاميرا \u2066(%1\$d، %2\$d، %3\$d)\u2069",
                "prose_hyphenation" to "منخفض-متوسط · Wi-Fi · Z-Up · الاسم (أ–ي)",
                "prose_parenthetical" to "بعض الأصول مفقودة (%1\$s، %2\$s)",
                "unspaced_ratio" to "إعدادات محفوظة (%1\$d/%2\$d)",
            ),
            localizedPlurals = mapOf(
                "isolated_plural" to mapOf("other" to "المطلوب \u2066L\$%1\$d\u2069"),
                "isolated_ratio_plural" to mapOf("other" to "\u2066%1\$d / %2\$d\u2069 ملحق"),
            ),
        )
        assertEquals(emptyList<String>(), syntheticGood)
    }

    @Test
    fun chatIntelligenceEnginesAvoidHardcodedEnglishAndHaveFull11LocaleCatalogCoverage() {
        val viewerChatDir = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/chat")
        val coreChatDir = File(resolveAppFile(".."), "core/src/main/kotlin/app/linkpoint/core/chat").canonicalFile
        assertTrue("viewer/chat directory must exist: ${viewerChatDir.path}", viewerChatDir.isDirectory)
        assertTrue("core/chat directory must exist: ${coreChatDir.path}", coreChatDir.isDirectory)

        val forbiddenChatUiLiterals = listOf(
            "\"Mention from ",
            "\"Location/TP from ",
            "\"TP/Location from ",
            "\"Question from ",
            "\"Resident\"",
            "\"On my way!\"",
            "\"Send TP please\"",
            "\"Be there in a min\"",
            "\"Sending TP now\"",
            "\"Just landed\"",
            "\"Hey! How's it going?\"",
            "\"Hi there!\"",
            "\"Hey! Good to see you\"",
            "\"You're welcome!\"",
            "\"Anytime!\"",
            "\"Happy to help\"",
            "\"No rush!\"",
            "\"Sounds good, see you soon\"",
            "\"Okay, take your time\"",
            "\"Ready!\"",
            "\"See you soon!\"",
            "\"Sounds good\"",
            "\"Yes, I'm here!\"",
            "\"One sec, checking\"",
            "\"Sounds good!\"",
            "\"Let me check\"",
            "\"Not right now, sorry\"",
            "\"Got it, thanks!\"",
            "\"On my way\"",
            " speakers\"",
            " unread (",
        )

        val violations = mutableListOf<String>()
        for ((prefix, dir) in listOf("viewer/chat" to viewerChatDir, "core/chat" to coreChatDir)) {
            val files = dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .toList()
            for (file in files) {
                val relative = "$prefix/${file.relativeTo(dir).path.replace('\\', '/')}"
                val source = readUtf8(file)
                violations += findManualEnglishPluralViolations(relative, source)
                if (".setLanguage(SummarizerOptions.Language.ENGLISH)" in source) {
                    violations += "$relative: hardcoded .setLanguage(SummarizerOptions.Language.ENGLISH)"
                }
                for (literal in forbiddenChatUiLiterals) {
                    if (literal in source) {
                        violations += "$relative: hardcoded English UI literal $literal"
                    }
                }
            }
        }
        assertTrue(
            "Found hardcoded English Chat Intelligence literals or locked GenAI English language:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )

        // Verify all Chat Intelligence semantic string and plural keys exist across all 11 locale catalogs.
        val expectedStrings = setOf(
            "chat_ai_catchup_line",
            "chat_ai_digest_bullet_mention",
            "chat_ai_digest_bullet_question",
            "chat_ai_digest_bullet_speaker_turn",
            "chat_ai_digest_bullet_teleport",
            "chat_ai_digest_bullet_teleport_region",
            "chat_ai_resident_fallback",
            "chat_ai_smart_reply_anytime",
            "chat_ai_smart_reply_be_there_in_a_min",
            "chat_ai_smart_reply_got_it_thanks",
            "chat_ai_smart_reply_happy_to_help",
            "chat_ai_smart_reply_hey_good_to_see_you",
            "chat_ai_smart_reply_hey_hows_it_going",
            "chat_ai_smart_reply_hi_there",
            "chat_ai_smart_reply_just_landed",
            "chat_ai_smart_reply_let_me_check",
            "chat_ai_smart_reply_no_rush",
            "chat_ai_smart_reply_not_right_now_sorry",
            "chat_ai_smart_reply_okay_take_your_time",
            "chat_ai_smart_reply_on_my_way",
            "chat_ai_smart_reply_on_my_way_excl",
            "chat_ai_smart_reply_one_sec_checking",
            "chat_ai_smart_reply_ready",
            "chat_ai_smart_reply_see_you_soon",
            "chat_ai_smart_reply_send_tp_please",
            "chat_ai_smart_reply_sending_tp_now",
            "chat_ai_smart_reply_sounds_good",
            "chat_ai_smart_reply_sounds_good_excl",
            "chat_ai_smart_reply_sounds_good_see_you_soon",
            "chat_ai_smart_reply_yes_im_here",
            "chat_ai_smart_reply_youre_welcome",
        )
        val expectedPlurals = setOf(
            "chat_ai_catchup_questions",
            "chat_ai_catchup_speakers",
            "chat_ai_catchup_unread",
            "chat_ai_digest_mentions_badge",
            "chat_ai_digest_slurls_badge",
        )
        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        for (localeDirName in allLocaleDirs) {
            val socialXml = resolveLocaleCatalogFile(resDir, localeDirName, "strings_social.xml")
            assertTrue("Missing ${socialXml.path}", socialXml.isFile)
            val doc = factory.newDocumentBuilder().parse(socialXml)
            val foundStrings = HashSet<String>()
            val foundPlurals = HashSet<String>()
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val name = node.getAttribute("name")
                when (node.tagName) {
                    "string" -> {
                        val _ = foundStrings.add(name)
                    }

                    "plurals" -> {
                        val _ = foundPlurals.add(name)
                    }
                }
            }
            val missingStrings = expectedStrings - foundStrings
            val missingPlurals = expectedPlurals - foundPlurals
            assertTrue(
                "Missing Chat Intelligence strings in $localeDirName/strings_social.xml: $missingStrings",
                missingStrings.isEmpty(),
            )
            assertTrue(
                "Missing Chat Intelligence plurals in $localeDirName/strings_social.xml: $missingPlurals",
                missingPlurals.isEmpty(),
            )
        }
    }

    @Test
    fun typedCoreResultModelsExposeTypedReasonsAndAllLocaleKeysExist() {
        fun fieldNames(clazz: Class<*>): Set<String> = clazz.declaredFields.map { it.name }.toSet()

        // 1. AppearanceSyncState carries typed stages/outcomes/failureReason instead of raw message: String.
        assertTrue("stage" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Uploading::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Uploading::class.java))
        assertTrue("stage" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Baking::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Baking::class.java))
        assertTrue("outcome" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Succeeded::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Succeeded::class.java))
        assertTrue("failureReason" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Failed::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Failed::class.java))

        // 2. AvatarHealthActionResult carries typed AvatarHealthOutcome instead of raw message: String.
        assertTrue("outcome" in fieldNames(app.linkpoint.core.AvatarHealthActionResult::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.AvatarHealthActionResult::class.java))

        // 3. LinkResult.Error carries typed LinkValidationError instead of raw message: String.
        assertTrue("error" in fieldNames(app.linkpoint.core.tools.LinkResult.Error::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.tools.LinkResult.Error::class.java))

        // 4. SaveOutfitResult.Failed carries typed SessionNoticeReason instead of raw reason: String.
        assertTrue("failureReason" in fieldNames(app.linkpoint.core.model.SaveOutfitResult.Failed::class.java))
        assertFalse("reason" in fieldNames(app.linkpoint.core.model.SaveOutfitResult.Failed::class.java))

        // 5. BuyObjectResult.InvalidSale carries typed InvalidObjectSaleReason instead of raw reason: String.
        assertTrue("saleReason" in fieldNames(app.linkpoint.core.model.BuyObjectResult.InvalidSale::class.java))
        assertFalse("reason" in fieldNames(app.linkpoint.core.model.BuyObjectResult.InvalidSale::class.java))

        // 6. TerrainRawXferException and StudioPlanParseException carry typed failure objects,
        // and StudioPlanRezOutcome.Interrupted/Failed carry typed reasons instead of raw Strings.
        assertTrue("failure" in fieldNames(app.linkpoint.core.net.TerrainRawXferException::class.java))
        assertTrue("failure" in fieldNames(app.linkpoint.core.scene.StudioPlanParseException::class.java))
        assertTrue("interruptionReason" in fieldNames(app.linkpoint.core.scene.StudioPlanRezOutcome.Interrupted::class.java))
        assertFalse("reason" in fieldNames(app.linkpoint.core.scene.StudioPlanRezOutcome.Interrupted::class.java))
        assertTrue("failureReason" in fieldNames(app.linkpoint.core.scene.StudioPlanRezOutcome.Failed::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.scene.StudioPlanRezOutcome.Failed::class.java))

        // 7. All required string & plural keys for the typed result models exist in default + all 10 shipped locales.
        val requiredStrings = setOf(
            "core_appearance_upload_shape",
            "core_appearance_save_new_shape",
            "core_appearance_upload_wearable",
            "core_appearance_save_new_wearable",
            "core_appearance_bake_requesting",
            "core_appearance_bake_syncing_shape",
            "core_appearance_bake_in_progress",
            "core_appearance_success_synced_to_grid",
            "core_appearance_success_baked_on_grid",
            "core_appearance_success_synced_body_shape",
            "core_appearance_success_saved_and_synced_shape",
            "core_appearance_success_saved_new_shape_baked",
            "core_appearance_success_saved_new_shape_synced",
            "core_appearance_success_saved_body_shape",
            "core_appearance_success_saved_and_equipped_new_shape",
            "core_appearance_success_saved_wearable",
            "core_appearance_success_saved_wearable_copy_baked",
            "core_appearance_failed_not_connected",
            "core_appearance_failed_rlva_shape_restricted",
            "core_appearance_failed_worn_shape_metadata_unavailable",
            "core_appearance_failed_worn_shape_no_modify",
            "core_appearance_failed_shape_uploaded_bake_failed",
            "core_appearance_failed_wearable_uploaded_bake_failed",
            "core_appearance_failed_grid_bake_http",
            "core_appearance_failed_grid_bake_request",
            "core_appearance_failed_grid_bake_request_detail",
            "core_appearance_failed_legacy_bake",
            "core_appearance_failed_legacy_bake_detail",
            "core_appearance_failed_shape_sync",
            "core_appearance_failed_shape_sync_detail",
            "core_appearance_failed_save_shape",
            "core_appearance_failed_save_shape_detail",
            "core_appearance_failed_save_new_shape",
            "core_appearance_failed_save_new_shape_detail",
            "core_appearance_failed_save_wearable",
            "core_appearance_failed_save_wearable_detail",
            "core_appearance_failed_save_wearable_copy",
            "core_appearance_failed_save_wearable_copy_detail",
            "core_avatar_health_offline",
            "core_avatar_health_offline_local_reset",
            "core_avatar_health_no_animation_selected",
            "core_avatar_health_stopped_and_revoked",
            "core_avatar_health_stopped_single_animation",
            "core_avatar_health_stopped_single_animation_revoked",
            "core_avatar_health_requested_appearance_update",
            "core_avatar_health_full_reset_complete",
            "core_contact_link_error_empty_value",
            "core_contact_link_error_invalid_telegram",
            "core_contact_link_error_invalid_discord",
            "core_contact_link_error_invalid_web_address",
            "core_contact_link_error_unsupported_web_scheme",
            "core_contact_link_error_url_credentials_not_allowed",
            "core_buy_object_invalid_sale",
        )
        val requiredPlurals = setOf(
            "core_avatar_health_stopped_active_animations",
            "core_avatar_health_stopped_animations_clause",
            "core_avatar_health_revoked_objects_clause",
            "core_avatar_health_refreshed_attachments",
        )
        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf("values") + listOf(
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in localeDirs) {
            val xmlFile = File(File(resDir, dirName), "strings.xml")
            assertTrue("Missing catalog ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val stringKeys = mutableSetOf<String>()
            val pluralKeys = mutableSetOf<String>()
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                when (node.tagName) {
                    "string" -> stringKeys += node.getAttribute("name")
                    "plurals" -> pluralKeys += node.getAttribute("name")
                }
            }
            for (key in requiredStrings - stringKeys) {
                missing += "$dirName/strings.xml missing <string name=\"$key\">"
            }
            for (key in requiredPlurals - pluralKeys) {
                missing += "$dirName/strings.xml missing <plurals name=\"$key\">"
            }

            val requiredSettingsStrings = setOf(
                "settings_estate_admin_terrain_error_read_selected_file",
                "settings_estate_admin_terrain_error_write_selected_file",
                "settings_estate_admin_terrain_xfer_download_init_timeout",
                "settings_estate_admin_terrain_xfer_download_packet_timeout",
                "settings_estate_admin_terrain_xfer_download_size_exceeded",
                "settings_estate_admin_terrain_xfer_session_disconnected",
                "settings_estate_admin_terrain_xfer_simulator_aborted_download",
                "settings_estate_admin_terrain_xfer_simulator_aborted_upload",
                "settings_estate_admin_terrain_xfer_truncated_header_packet",
                "settings_estate_admin_terrain_xfer_upload_packet_stalled",
                "settings_estate_admin_terrain_xfer_upload_timeout",
            )
            val requiredSettingsPlurals = setOf(
                "settings_estate_admin_terrain_xfer_download_size_exceeded_bytes",
                "settings_estate_admin_terrain_xfer_invalid_file_size",
            )
            val settingsFile = resolveLocaleCatalogFile(resDir, dirName, "strings_settings.xml")
            assertTrue("Missing catalog ${settingsFile.path}", settingsFile.isFile)
            val settingsDoc = factory.newDocumentBuilder().parse(settingsFile)
            val settingsStringKeys = mutableSetOf<String>()
            val settingsPluralKeys = mutableSetOf<String>()
            val settingsChildren = settingsDoc.documentElement.childNodes
            for (i in 0 until settingsChildren.length) {
                val node = settingsChildren.item(i) as? Element ?: continue
                when (node.tagName) {
                    "string" -> settingsStringKeys += node.getAttribute("name")
                    "plurals" -> settingsPluralKeys += node.getAttribute("name")
                }
            }
            for (key in requiredSettingsStrings - settingsStringKeys) {
                missing += "$dirName/strings_settings.xml missing <string name=\"$key\">"
            }
            for (key in requiredSettingsPlurals - settingsPluralKeys) {
                missing += "$dirName/strings_settings.xml missing <plurals name=\"$key\">"
            }

            val requiredWorldStrings = setOf(
                "world_build_rez_studio_plan_error_open_file",
                "world_build_rez_studio_plan_failed_blocked_by_session",
                "world_build_rez_studio_plan_failed_object_update_timeout",
                "world_build_rez_studio_plan_failed_unexpected",
                "world_build_rez_studio_plan_interrupted_after_prim",
                "world_build_rez_studio_plan_interrupted_awaiting_object_update",
                "world_build_rez_studio_plan_interrupted_before_texture_upload",
                "world_build_rez_studio_plan_interrupted_connection_lost",
                "world_build_rez_studio_plan_parse_empty_file",
                "world_build_rez_studio_plan_parse_invalid_json",
                "world_build_rez_studio_plan_parse_invalid_local_texture_id",
                "world_build_rez_studio_plan_parse_unsupported_version",
            )
            val requiredWorldPlurals = setOf(
                "world_build_rez_studio_plan_interrupted_after_prims",
                "world_build_rez_studio_plan_interrupted_before_linking",
                "world_build_rez_studio_plan_parse_root_index_out_of_range",
            )
            val worldFile = resolveLocaleCatalogFile(resDir, dirName, "strings_world.xml")
            assertTrue("Missing catalog ${worldFile.path}", worldFile.isFile)
            val worldDoc = factory.newDocumentBuilder().parse(worldFile)
            val worldStringKeys = mutableSetOf<String>()
            val worldPluralKeys = mutableSetOf<String>()
            val worldChildren = worldDoc.documentElement.childNodes
            for (i in 0 until worldChildren.length) {
                val node = worldChildren.item(i) as? Element ?: continue
                when (node.tagName) {
                    "string" -> worldStringKeys += node.getAttribute("name")
                    "plurals" -> worldPluralKeys += node.getAttribute("name")
                }
            }
            for (key in requiredWorldStrings - worldStringKeys) {
                missing += "$dirName/strings_world.xml missing <string name=\"$key\">"
            }
            for (key in requiredWorldPlurals - worldPluralKeys) {
                missing += "$dirName/strings_world.xml missing <plurals name=\"$key\">"
            }
        }
        assertEquals("Missing localized keys for typed :core result models", emptyList<String>(), missing)
    }

    @Test
    fun centralizedSkyAndRoutineLabelMappersCoverAllKeysAndSixScreensAvoidRawLiterals() {
        val skyCases = listOf(
            "Region" to FeatureWorldToolsR.string.world_quick_prefs_sky_preset_region,
            "Sunrise" to R.string.world_quick_prefs_sky_preset_sunrise,
            "Midday" to R.string.world_quick_prefs_sky_preset_midday,
            "Golden Hour" to R.string.world_quick_prefs_sky_preset_golden_hour,
            "Portrait" to R.string.world_quick_prefs_sky_preset_portrait,
            "Sunset" to R.string.world_quick_prefs_sky_preset_sunset,
            "Midnight" to R.string.world_quick_prefs_sky_preset_midnight,
            "Custom" to R.string.world_quick_prefs_sky_preset_custom,
        )
        for ((key, expectedRes) in skyCases) {
            assertEquals("skyPresetLabelResOrNull($key)", expectedRes, skyPresetLabelResOrNull(key))
            assertEquals("skyPresetLabelRes($key)", expectedRes, skyPresetLabelRes(key))
            assertEquals(
                "Case-insensitive skyPresetLabelRes($key)",
                expectedRes,
                skyPresetLabelRes(key.lowercase()),
            )
        }
        assertEquals(skyCases.size, skyCases.map { it.second }.toSet().size)
        assertNull(skyPresetLabelResOrNull("unknown_sky"))
        assertEquals(FeatureWorldToolsR.string.world_quick_prefs_sky_preset_region, skyPresetLabelRes("unknown_sky"))

        val presenceCases = listOf(
            "online" to (PresenceStatus.ONLINE to PresenceStatus.ONLINE.presenceShortLabelRes()),
            "away" to (PresenceStatus.AWAY to PresenceStatus.AWAY.presenceShortLabelRes()),
            "busy" to (PresenceStatus.BUSY to PresenceStatus.BUSY.presenceShortLabelRes()),
        )
        for ((key, expected) in presenceCases) {
            assertEquals("routinePresenceStatusOrNull($key)", expected.first, routinePresenceStatusOrNull(key))
            assertEquals("routinePresenceLabelRes($key)", expected.second, routinePresenceLabelRes(key))
        }
        assertNull(routinePresenceStatusOrNull("unknown_presence"))

        val cameraCases = listOf(
            "behind" to CameraSnapPreset.BEHIND.labelRes(),
            "shoulder" to CameraSnapPreset.SHOULDER.labelRes(),
            "front" to CameraSnapPreset.FRONT.labelRes(),
            "left" to CameraSnapPreset.LEFT.labelRes(),
            "right" to CameraSnapPreset.RIGHT.labelRes(),
            "overhead" to CameraSnapPreset.OVERHEAD.labelRes(),
            "reset" to R.string.automation_camera_preset_reset,
        )
        for ((key, expectedRes) in cameraCases) {
            assertEquals("routineCameraPresetLabelResOrNull($key)", expectedRes, routineCameraPresetLabelResOrNull(key))
            assertEquals("routineCameraPresetLabelRes($key)", expectedRes, routineCameraPresetLabelRes(key))
        }
        assertEquals(cameraCases.size, cameraCases.map { it.second }.toSet().size)
        assertNull(routineCameraPresetLabelResOrNull("unknown_camera"))

        val weatherCases = listOf(
            "clear" to WeatherPreset.CLEAR.labelRes(),
            "light_rain" to WeatherPreset.LIGHT_RAIN.labelRes(),
            "thunderstorm" to WeatherPreset.THUNDERSTORM.labelRes(),
            "gentle_snow" to WeatherPreset.GENTLE_SNOW.labelRes(),
            "blizzard" to WeatherPreset.BLIZZARD.labelRes(),
            "misty_fog" to WeatherPreset.MISTY_FOG.labelRes(),
            "northern_lights" to WeatherPreset.NORTHERN_LIGHTS.labelRes(),
        )
        for ((key, expectedRes) in weatherCases) {
            assertEquals(
                "routineWeatherPresetLabelResOrNull($key)",
                expectedRes,
                routineWeatherPresetLabelResOrNull(key),
            )
            assertEquals("routineWeatherPresetLabelRes($key)", expectedRes, routineWeatherPresetLabelRes(key))
        }
        assertEquals(weatherCases.size, weatherCases.map { it.second }.toSet().size)
        assertNull(routineWeatherPresetLabelResOrNull("unknown_weather"))

        val graphicsCases = listOf(
            "low" to GraphicsPreset.LOW.labelRes,
            "low_mid" to GraphicsPreset.LOW_MID.labelRes,
            "mid" to GraphicsPreset.MID.labelRes,
            "medium" to GraphicsPreset.MID.labelRes,
            "mid_high" to GraphicsPreset.MID_HIGH.labelRes,
            "high" to GraphicsPreset.HIGH.labelRes,
            "high_ultra" to GraphicsPreset.HIGH_ULTRA.labelRes,
            "ultra" to GraphicsPreset.ULTRA.labelRes,
        )
        for ((key, expectedRes) in graphicsCases) {
            assertEquals(
                "routineGraphicsPresetLabelResOrNull($key)",
                expectedRes,
                routineGraphicsPresetLabelResOrNull(key),
            )
            assertEquals("routineGraphicsPresetLabelRes($key)", expectedRes, routineGraphicsPresetLabelRes(key))
        }
        assertNull(routineGraphicsPresetLabelResOrNull("unknown_graphics"))

        // Verify all new string keys exist in default + all 10 shipped locales.
        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val requiredByCatalog = mapOf(
            "strings_world.xml" to setOf(
                "automation_camera_preset_reset",
                "world_object_perm_none",
                "world_quick_prefs_sky_preset_custom",
                "world_quick_prefs_sky_preset_golden_hour",
                "world_quick_prefs_sky_preset_midday",
                "world_quick_prefs_sky_preset_midnight",
                "world_quick_prefs_sky_preset_portrait",
                "world_quick_prefs_sky_preset_region",
                "world_quick_prefs_sky_preset_sunrise",
                "world_quick_prefs_sky_preset_sunset",
            ),
            "strings_social.xml" to setOf("social_profile_action_im"),
            "strings_settings.xml" to setOf(
                "settings_appearance_preview_chip_nearby",
                "settings_appearance_preview_chip_friends",
                "settings_appearance_preview_chip_groups",
            ),
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missingKeys = mutableListOf<String>()
        for (dirName in localeDirs) {
            for ((catalogFile, requiredKeys) in requiredByCatalog) {
                val xmlFile = resolveLocaleCatalogFile(resDir, dirName, catalogFile)
                assertTrue("Missing catalog ${xmlFile.path}", xmlFile.isFile)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val found = mutableSetOf<String>()
                val children = doc.documentElement.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName == "string") {
                        found += node.getAttribute("name")
                    }
                }
                for (key in requiredKeys - found) {
                    missingKeys += "$dirName/$catalogFile missing <string name=\"$key\">"
                }
            }
        }
        assertEquals("Missing localized keys for sky/routine/secondary controls", emptyList<String>(), missingKeys)

        // Verify the six affected screens route through centralized mappers / string resources
        // and do not render raw preset literals or formatted snake_case keys.
        val uiDir = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui")
        val phototoolsSrc = readUtf8(File(uiDir, "PhototoolsDrawer.kt")) + "\n" +
            readUtf8(File(uiDir, "PhototoolsEnvironmentTab.kt"))
        assertTrue("PhototoolsDrawer should use skyPresetLabelRes", "skyPresetLabelRes(preset)" in phototoolsSrc)
        assertFalse("PhototoolsDrawer must not render raw Text(preset)", "Text(preset)" in phototoolsSrc)

        val quickPrefsSrc = readUtf8(File(uiDir, "QuickPrefsDrawer.kt"))
        assertTrue("QuickPrefsDrawer should use skyPresetLabelRes", "skyPresetLabelRes(preset)" in quickPrefsSrc)
        assertFalse("QuickPrefsDrawer must not render raw Text(preset)", "Text(preset)" in quickPrefsSrc)

        val routinesSrc = readUtf8(resolveUiFile("RoutinesAndRulesScreen.kt")) + readUtf8(resolveUiFile("RoutineBuilderUi.kt"))
        assertTrue("RoutinesAndRulesScreen should use skyPresetLabelRes", "skyPresetLabelRes(opt)" in routinesSrc)
        assertTrue(
            "RoutinesAndRulesScreen should use localizedShortLabel",
            "localizedShortLabel()" in routinesSrc,
        )
        assertTrue(
            "RoutinesAndRulesScreen should use routineCameraPresetLabelRes",
            "routineCameraPresetLabelRes(opt)" in routinesSrc,
        )
        assertTrue(
            "RoutinesAndRulesScreen should use routineWeatherPresetLabelRes",
            "routineWeatherPresetLabelRes(opt)" in routinesSrc,
        )
        assertTrue(
            "RoutinesAndRulesScreen should use routineGraphicsPresetLabelRes",
            "routineGraphicsPresetLabelRes(opt)" in routinesSrc,
        )
        assertFalse(
            "RoutinesAndRulesScreen must not format raw keys with replaceFirstChar",
            "opt.replaceFirstChar" in routinesSrc,
        )
        assertFalse(
            "RoutinesAndRulesScreen must not format snake_case keys with replace('_', ' ')",
            "opt.replace('_', ' ')" in routinesSrc,
        )

        val buildStudioSrc =
            listOf(
                "BuildStudioSheet.kt",
                "BuildStudioSections.kt",
                "BuildStudioPermissionsTab.kt",
            ).joinToString("\n") { readUtf8(resolveUiFile(it)) }
        assertTrue(
            "BuildStudioSheet should use inventory_properties_perm_modify",
            "inventory_properties_perm_modify" in buildStudioSrc,
        )
        assertTrue(
            "BuildStudioSheet should use world_object_perm_none",
            "world_object_perm_none" in buildStudioSrc,
        )
        assertFalse("BuildStudioSheet must not hardcode Modify", "add(\"Modify\")" in buildStudioSrc)
        assertFalse("BuildStudioSheet must not hardcode Copy", "add(\"Copy\")" in buildStudioSrc)
        assertFalse("BuildStudioSheet must not hardcode Transfer", "add(\"Transfer\")" in buildStudioSrc)
        assertFalse("BuildStudioSheet must not hardcode None", "listOf(\"None\")" in buildStudioSrc)

        val appearanceSrc = loadPackage("app", "app.linkpoint.viewer.ui") +
            "\n" +
            loadPackage("feature-settings", "app.linkpoint.viewer.ui")
        assertTrue(
            "AppearancePicker should use settings_appearance_preview_chip_nearby",
            "settings_appearance_preview_chip_nearby" in appearanceSrc,
        )
        assertTrue(
            "AppearancePicker should use settings_appearance_preview_chip_friends",
            "settings_appearance_preview_chip_friends" in appearanceSrc,
        )
        assertTrue(
            "AppearancePicker should use settings_appearance_preview_chip_groups",
            "settings_appearance_preview_chip_groups" in appearanceSrc,
        )

        val profileExtrasSrc = readUtf8(resolveUiFile("ProfileExtrasDialog.kt")) +
            "\n" +
            readUtf8(resolveUiFile("ProfileExtrasActionsAndPortrait.kt"))
        assertTrue(
            "ProfileExtrasActionsAndPortrait should use social_profile_action_im",
            "social_profile_action_im" in profileExtrasSrc,
        )
        assertFalse("ProfileExtrasDialog must not hardcode Text(\"IM\")", "Text(\"IM\")" in profileExtrasSrc)
    }

    @Test
    fun frutigerAeroTranslationsAvoidMistranslationsAndMapCatalogMetadataToStringResources() {
        val resDir = resolveAppFile("src/main/res")
        val factory = DocumentBuilderFactory.newInstance()

        fun parseStringMap(xmlFile: File): Map<String, String> {
            assertTrue("Missing XML catalog ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val result = linkedMapOf<String, String>()
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName == "string") {
                    result[node.getAttribute("name")] = node.textContent ?: ""
                }
            }
            return result
        }

        // 1. Guard against the three mistranslated Frutiger Aero XML strings.
        val esShell = parseStringMap(resolveLocaleCatalogFile(resDir, "values-es", "strings_shell.xml"))
        val esGridAccess = esShell["shell_login_aero_glass_grid_access"]
        assertNotNull("Missing shell_login_aero_glass_grid_access in values-es/strings_shell.xml", esGridAccess)
        assertFalse(
            "Spanish shell_login_aero_glass_grid_access must not mistranslate Grid as plancha: $esGridAccess",
            "plancha" in esGridAccess!!.lowercase(),
        )
        assertEquals("Aero Glass · Acceso al grid", esGridAccess)

        val zhSettings = parseStringMap(resolveLocaleCatalogFile(resDir, "values-zh-rCN", "strings_settings.xml"))
        val zhDaylightTagline = zhSettings["settings_settings_theme_style_tagline_daylight"]
        assertNotNull("Missing settings_settings_theme_style_tagline_daylight in values-zh-rCN/strings_settings.xml", zhDaylightTagline)
        assertFalse(
            "Simplified Chinese daylight tagline must not translate aero as 航空: $zhDaylightTagline",
            "航空" in zhDaylightTagline!!,
        )
        assertTrue(
            "Simplified Chinese daylight tagline should retain Aero as a style name: $zhDaylightTagline",
            "Aero" in zhDaylightTagline,
        )

        val arSettings = parseStringMap(resolveLocaleCatalogFile(resDir, "values-ar", "strings_settings.xml"))
        val arDaylightTagline = arSettings["settings_settings_theme_style_tagline_daylight"]
        assertNotNull("Missing settings_settings_theme_style_tagline_daylight in values-ar/strings_settings.xml", arDaylightTagline)
        assertFalse(
            "Arabic daylight tagline must not translate aero as هوائية: $arDaylightTagline",
            "هوائية" in arDaylightTagline!!,
        )
        assertTrue(
            "Arabic daylight tagline should retain Aero as a style name: $arDaylightTagline",
            "Aero" in arDaylightTagline,
        )

        // 2. Verify @StringRes lookup helpers cover 100% of canonical catalog entries while keeping custom fallbacks null.
        assertEquals(
            R.string.settings_theme_pack_frutiger_aero_name,
            LayoutPacks.FRUTIGER_AERO.localizedNameResOrNull(),
        )
        assertEquals(
            R.string.settings_theme_pack_frutiger_aero_subtitle,
            LayoutPacks.FRUTIGER_AERO.localizedSubtitleResOrNull(),
        )
        for (pack in CanonicalLayoutPacks.ALL) {
            assertNotNull("Missing localizedNameResOrNull for layout pack ${pack.key}", pack.localizedNameResOrNull())
            assertNotNull(
                "Missing localizedSubtitleResOrNull for layout pack ${pack.key}",
                pack.localizedSubtitleResOrNull(),
            )
        }
        val customPack = LayoutPacks.DEFAULT.copy(key = "custom_user_pack")
        assertNull(customPack.localizedNameResOrNull())
        assertNull(customPack.localizedSubtitleResOrNull())

        val aeroPalette = Palettes.byKey("aero")
        val aeroAuroraPalette = Palettes.byKey("aero_aurora")
        assertEquals(R.string.settings_theme_palette_aero_name, aeroPalette.localizedNameResOrNull())
        assertEquals(R.string.settings_theme_palette_aero_note, aeroPalette.localizedNoteResOrNull())
        assertEquals(R.string.settings_theme_palette_aero_aurora_name, aeroAuroraPalette.localizedNameResOrNull())
        assertEquals(R.string.settings_theme_palette_aero_aurora_note, aeroAuroraPalette.localizedNoteResOrNull())
        for (palette in CanonicalPalettes.ALL) {
            assertNotNull(
                "Missing localizedNameResOrNull for palette ${palette.key}",
                palette.localizedNameResOrNull(),
            )
            assertNotNull(
                "Missing localizedNoteResOrNull for palette ${palette.key}",
                palette.localizedNoteResOrNull(),
            )
        }
        val customPalette = PaletteDef(
            key = "custom_user_palette",
            name = "Custom Palette",
            light = aeroPalette.light,
            note = "Custom note",
            c = aeroPalette.c,
        )
        assertNull(customPalette.localizedNameResOrNull())
        assertNull(customPalette.localizedNoteResOrNull())

        val aeroCombo = LayoutPacks.FEATURED_COMBOS.firstOrNull { it.id == "frutiger_aero_glass" }
        assertNotNull("Expected frutiger_aero_glass in LayoutPacks.FEATURED_COMBOS", aeroCombo)
        assertEquals(
            R.string.settings_theme_combo_frutiger_aero_glass_label,
            aeroCombo!!.localizedLabelResOrNull(),
        )
        val artDecoCombo = LayoutPacks.FEATURED_COMBOS.firstOrNull { it.id == "art_deco_gold" }
        assertNotNull("Expected art_deco_gold in LayoutPacks.FEATURED_COMBOS", artDecoCombo)
        assertEquals(
            R.string.settings_theme_combo_art_deco_gold_label,
            artDecoCombo!!.localizedLabelResOrNull(),
        )
        assertEquals(
            R.string.settings_theme_combo_art_deco_gold_label,
            artDecoCombo.copy(labelRes = null).localizedLabelResOrNull(),
        )
        val skeuomorphCombo = LayoutPacks.FEATURED_COMBOS.firstOrNull { it.id == "skeuomorph_cassette" }
        assertNotNull("Expected skeuomorph_cassette in LayoutPacks.FEATURED_COMBOS", skeuomorphCombo)
        assertEquals(
            R.string.settings_theme_combo_skeuomorph_cassette_label,
            skeuomorphCombo!!.localizedLabelResOrNull(),
        )
        assertEquals(
            R.string.settings_theme_combo_skeuomorph_cassette_label,
            skeuomorphCombo.copy(labelRes = null).localizedLabelResOrNull(),
        )
        for (combo in LayoutPacks.FEATURED_COMBOS) {
            assertNotNull("Missing labelRes on featured combo ${combo.id}", combo.labelRes)
            assertNotNull(
                "Missing localizedLabelResOrNull for featured combo ${combo.id}",
                combo.localizedLabelResOrNull(),
            )
        }
        val customCombo = FeaturedDesignCombo(
            id = "custom_user_combo",
            label = "Custom Combo",
            layoutKey = LayoutPacks.DEFAULT.key,
            paletteKey = aeroPalette.key,
        )
        assertNull(customCombo.localizedLabelResOrNull())

        // 3. Verify resolveLayoutPackTileTypography supports localized displayName override while keeping default.
        val defaultTile = resolveLayoutPackTileTypography(
            pack = LayoutPacks.FRUTIGER_AERO,
            baseTitleStyle = TextStyle.Default,
            baseSubtitleStyle = TextStyle.Default,
        )
        assertEquals("Frutiger Aero", defaultTile.formattedTitle)
        val localizedTile = resolveLayoutPackTileTypography(
            pack = LayoutPacks.FRUTIGER_AERO,
            baseTitleStyle = TextStyle.Default,
            baseSubtitleStyle = TextStyle.Default,
            displayName = "Frutiger Aero (Localized)",
        )
        assertEquals("Frutiger Aero (Localized)", localizedTile.formattedTitle)

        // 4. Verify all 190 theme catalog keys exist and are non-blank in default + all 10 shipped locales.
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val requiredCatalogKeys = buildSet {
            for (pack in CanonicalLayoutPacks.ALL) {
                add("settings_theme_pack_${pack.key}_name")
                add("settings_theme_pack_${pack.key}_subtitle")
            }
            for (palette in CanonicalPalettes.ALL) {
                add("settings_theme_palette_${palette.key}_name")
                add("settings_theme_palette_${palette.key}_note")
            }
            for (combo in LayoutPacks.FEATURED_COMBOS) {
                val key = if (combo.id == "m3_material_you") {
                    "settings_theme_combo_material_you_label"
                } else {
                    "settings_theme_combo_${combo.id}_label"
                }
                add(key)
            }
        }
        assertEquals("Expected 190 canonical theme catalog keys", 190, requiredCatalogKeys.size)
        val missingOrBlank = mutableListOf<String>()
        val extraModuleResDirs = listOf(
            "feature-settings",
            "viewer-ui-components",
            "viewer-theme",
        ).mapNotNull { mod ->
            listOf(File("../$mod/src/main/res"), File("$mod/src/main/res")).firstOrNull { it.isDirectory }
        }
        for (dirName in localeDirs) {
            val catalog = buildMap<String, String> {
                putAll(parseStringMap(resolveLocaleCatalogFile(resDir, dirName, "strings_settings.xml")))
                for (modResDir in extraModuleResDirs) {
                    val modStrings = File(modResDir, "$dirName/strings.xml")
                    if (modStrings.exists()) {
                        putAll(parseStringMap(modStrings))
                    }
                }
            }
            for (key in requiredCatalogKeys) {
                val value = catalog[key]
                if (value.isNullOrBlank()) {
                    missingOrBlank += "$dirName/strings_settings.xml missing or blank <string name=\"$key\">"
                }
            }
        }
        assertEquals("Missing or blank theme catalog keys", emptyList<String>(), missingOrBlank)
    }

    @Test
    fun stargateShellStringsStayCompactAndWellFormedAcrossTier1Locales() {
        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val chevronTemplateRegex = Regex("""^[^\s;()]+ %1\${'$'}s ?[·・] ?%2\${'$'}s$""")
        val factory = DocumentBuilderFactory.newInstance()
        val chevronByLocale = mutableMapOf<String, String>()
        val sgcByLocale = mutableMapOf<String, String>()

        for (dirName in localeDirs) {
            val xmlFile = resolveLocaleCatalogFile(resDir, dirName, "strings_shell.xml")
            assertTrue("Missing catalog ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName != "string") continue
                when (node.getAttribute("name")) {
                    "shell_design_pack_chevron" -> chevronByLocale[dirName] = node.textContent ?: ""
                    "shell_design_pack_sgc" -> sgcByLocale[dirName] = node.textContent ?: ""
                }
            }
        }

        for (dirName in localeDirs) {
            val chevron = chevronByLocale[dirName]
            assertTrue("Missing shell_design_pack_chevron in $dirName/strings_shell.xml", !chevron.isNullOrBlank())
            val chevronText = chevron!!
            assertTrue(
                "Missing positional placeholders %1\$s and %2\$s in $dirName/strings_shell.xml shell_design_pack_chevron: \"$chevronText\"",
                "%1\$s" in chevronText && "%2\$s" in chevronText,
            )
            assertFalse(
                "Leaked locale tag or parenthetical marker in $dirName/strings_shell.xml shell_design_pack_chevron: \"$chevronText\"",
                '(' in chevronText || ')' in chevronText || "中文" in chevronText || "简体" in chevronText,
            )
            assertFalse(
                "Unexpected semicolon separator in $dirName/strings_shell.xml shell_design_pack_chevron: \"$chevronText\"",
                ';' in chevronText,
            )
            assertTrue(
                "Malformed chevron template in $dirName/strings_shell.xml shell_design_pack_chevron: \"$chevronText\"",
                chevronTemplateRegex.matches(chevronText),
            )

            val sgc = sgcByLocale[dirName]
            assertTrue("Missing shell_design_pack_sgc in $dirName/strings_shell.xml", !sgc.isNullOrBlank())
            val sgcText = sgc!!
            assertTrue(
                "Expected compact SGC rail badge (<= 4 chars) in $dirName/strings_shell.xml, got \"$sgcText\"",
                sgcText.length <= 4,
            )
            assertEquals(
                "Expected compact SGC badge in $dirName/strings_shell.xml",
                "SGC",
                sgcText,
            )
        }

        val jaChevron = chevronByLocale.getValue("values-ja")
        assertFalse("Japanese chevron must not contain シボロン typo: \"$jaChevron\"", "シボロン" in jaChevron)
        assertEquals("シェブロン %1\$s・%2\$s", jaChevron)
        assertEquals("CHEVRON %1\$s · %2\$s", chevronByLocale.getValue("values-zh-rCN"))
        assertEquals("CHEVRON %1\$s · %2\$s", chevronByLocale.getValue("values-ar"))
        Assume.assumeTrue(
            "Split values/strings_shell.xml required for isolated shell catalog parity",
            !isExplicitSlimExport(resDir),
        )
        assertTier1CatalogParity(resDir, listOf("strings_shell.xml"))
    }

    @Test
    fun commerceAndConsoleEnumLabelsAndParcelFallbacksAreLocalizedAcrossAll11Locales() {
        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val requiredByCatalog = mapOf(
            "strings_shell.xml" to setOf(
                "dest_grid_console_severity_info",
                "dest_grid_console_severity_warn",
                "dest_grid_console_severity_error",
            ),
            "strings_settings.xml" to setOf(
                "settings_estate_tools_parcel_fallback",
                "settings_parcel_admin_parcel_fallback_with_id",
            ),
            "strings_commerce.xml" to setOf(
                "commerce_payment_status_sent",
                "commerce_payment_status_confirmed",
                "commerce_payment_status_received",
                "commerce_payment_status_failed",
            ),
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missingOrInvalid = mutableListOf<String>()
        for (dirName in localeDirs) {
            for ((catalogFile, requiredKeys) in requiredByCatalog) {
                val xmlFile = resolveLocaleCatalogFile(resDir, dirName, catalogFile)
                assertTrue("Missing catalog ${xmlFile.path}", xmlFile.isFile)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val valuesByKey = mutableMapOf<String, String>()
                val children = doc.documentElement.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName == "string") {
                        valuesByKey[node.getAttribute("name")] = (node.textContent ?: "").trim()
                    }
                }
                for (key in requiredKeys) {
                    val value = valuesByKey[key]
                    if (value.isNullOrBlank()) {
                        missingOrInvalid += "$dirName/$catalogFile missing or blank <string name=\"$key\">"
                    } else if (key == "settings_parcel_admin_parcel_fallback_with_id" && "%1\$d" !in value) {
                        missingOrInvalid += "$dirName/$catalogFile:$key missing %1\$d placeholder: \"$value\""
                    }
                }
            }
        }
        assertEquals(
            "Missing or malformed severity/parcel/payment localization keys across 11 locales",
            emptyList<String>(),
            missingOrInvalid,
        )

        // Verify GridConsoleSeverity maps exhaustively to localized @StringRes resources.
        val severityResByEnum = GridConsoleSeverity.entries.associateWith { GridConsoleLogic.severityLabelRes(it) }
        assertEquals(R.string.dest_grid_console_severity_info, severityResByEnum[GridConsoleSeverity.INFO])
        assertEquals(R.string.dest_grid_console_severity_warn, severityResByEnum[GridConsoleSeverity.WARN])
        assertEquals(R.string.dest_grid_console_severity_error, severityResByEnum[GridConsoleSeverity.ERROR])

        // Verify TransactionsLogic.formatReceiptText() uses injected ReceiptLabels status text
        // and preserves valid English defaults when called without an Android Context.
        val customLabels = ReceiptLabels(
            status = "Status: %1\$s",
            statusSent = "Gesendet",
            statusConfirmed = "Bestätigt",
            statusReceived = "Empfangen",
            statusFailed = "Fehlgeschlagen",
        )
        val expectedCustom = mapOf(
            PaymentStatus.SENT to "Gesendet",
            PaymentStatus.CONFIRMED to "Bestätigt",
            PaymentStatus.RECEIVED to "Empfangen",
            PaymentStatus.FAILED to "Fehlgeschlagen",
        )
        val expectedDefault = mapOf(
            PaymentStatus.SENT to "Sent",
            PaymentStatus.CONFIRMED to "Confirmed",
            PaymentStatus.RECEIVED to "Received",
            PaymentStatus.FAILED to "Failed",
        )
        for (status in PaymentStatus.entries) {
            val notice = PaymentNotice(
                id = 100L + status.ordinal,
                direction = PaymentDirection.OUTGOING,
                targetId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
                targetName = "Alice Resident",
                isResident = true,
                amount = 50,
                status = status,
                timestampMs = 1_750_000_000_000L,
                description = "Test payment",
                balanceAfter = 950,
            )
            val localizedReceipt = TransactionsLogic.formatReceiptText(
                notice = notice,
                zoneId = ZoneOffset.UTC,
                locale = Locale.GERMANY,
                labels = customLabels,
            )
            assertTrue(
                "Expected localized status '${expectedCustom.getValue(status)}' in receipt:\n$localizedReceipt",
                "Status: ${expectedCustom.getValue(status)}" in localizedReceipt,
            )
            assertFalse(
                "Receipt must not leak raw enum name '${status.name}':\n$localizedReceipt",
                "Status: ${status.name}" in localizedReceipt,
            )

            val defaultReceipt = TransactionsLogic.formatReceiptText(
                notice = notice,
                zoneId = ZoneOffset.UTC,
                locale = Locale.US,
            )
            assertTrue(
                "Expected default English status '${expectedDefault.getValue(status)}' in receipt:\n$defaultReceipt",
                "Status: ${expectedDefault.getValue(status)}" in defaultReceipt,
            )
        }

        // Guard against raw enum .name leaks and hardcoded English "Parcel" .ifBlank fallbacks.
        val uiDir = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui")
        val destinationScreensSrc = readUtf8(resolveUiFile("DestinationScreens.kt"))
        val gridConsoleScreenSrc = readUtf8(resolveUiFile("GridConsoleScreen.kt"))
        assertFalse(
            "DestinationScreens.kt must not interpolate raw notice.status.name in receipts",
            "notice.status.name" in destinationScreensSrc,
        )
        assertFalse(
            "GridConsoleScreen.kt must not render raw [severity.name] in Grid Console rows",
            "[\${severity.name}]" in gridConsoleScreenSrc,
        )
        assertTrue(
            "DestinationScreens.kt should format receipt status via labels.statusLabel(notice.status)",
            "labels.statusLabel(notice.status)" in destinationScreensSrc,
        )
        assertTrue(
            "GridConsoleScreen.kt should resolve Grid Console row severity via GridConsoleLogic.severityLabelRes",
            "GridConsoleLogic.severityLabelRes(severity)" in gridConsoleScreenSrc,
        )

        val buyLandSrc = readUtf8(resolveUiFile("BuyLandModal.kt"))
        assertFalse(
            "BuyLandModal.kt must not hardcode English \"Parcel\" fallback",
            ".ifBlank { \"Parcel\" }" in buyLandSrc,
        )
        assertTrue(
            "BuyLandModal.kt should use R.string.settings_estate_tools_parcel_fallback",
            "settings_estate_tools_parcel_fallback" in buyLandSrc,
        )

        val parcelAdminSrc = loadSymbolSource("app", "app.linkpoint.viewer.ui", "ParcelAdminScreenState")
        assertFalse(
            "ParcelAdminScreen.kt must not hardcode English \"Parcel #id\" fallback",
            "\"Parcel #\${liveParcel.localId}\"" in parcelAdminSrc,
        )
        assertTrue(
            "ParcelAdminScreen.kt should use FeatureWorldToolsR.string.settings_parcel_admin_parcel_fallback_with_id",
            "FeatureWorldToolsR.string.settings_parcel_admin_parcel_fallback_with_id" in parcelAdminSrc,
        )
        val splitCatalogs = listOf("strings_shell.xml", "strings_settings.xml", "strings_commerce.xml")
        Assume.assumeTrue(
            "Split strings_shell.xml/strings_settings.xml/strings_commerce.xml required for isolated catalog parity",
            !isExplicitSlimExport(resDir),
        )
        assertTier1CatalogParity(resDir, splitCatalogs)
    }

    @Test
    fun koreanWinampLoginDeckAvoidsDemoMistranslation() {
        val koShellFile = resolveLocaleCatalogFile(resolveAppFile("src/main/res"), "values-ko", "strings_shell.xml")
        assertTrue("Missing XML catalog ${koShellFile.path}", koShellFile.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(koShellFile)
        val strings = linkedMapOf<String, String>()
        val children = doc.documentElement.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            if (node.tagName == "string") {
                strings[node.getAttribute("name")] = node.textContent ?: ""
            }
        }

        val koWinampDeck = strings["shell_login_winamp_linkpoint_deck"]
        assertNotNull("Missing shell_login_winamp_linkpoint_deck in values-ko/strings_shell.xml", koWinampDeck)
        assertFalse(
            "Korean shell_login_winamp_linkpoint_deck must not mistranslate DECK as 데모 (demo): $koWinampDeck",
            "데모" in koWinampDeck!!,
        )
        assertEquals("WINAMP // LINKPOINT 데크", koWinampDeck)
    }

    @Test
    fun desktopChromeFloatersPanelsAndShortcutsUseLocalizedStringResourcesAcrossAllTier1Locales() {
        // Verify no raw English string fields remain on desktop chrome and shortcut models.
        val forbiddenFieldsByClass = mapOf(
            DesktopMenuId::class.java to setOf("label"),
            DesktopDockButtonId::class.java to setOf("label", "contentDescription"),
            DesktopMenuItemSpec::class.java to setOf("label"),
            DesktopFloaterEntry::class.java to setOf("title"),
            DesktopShortcutSheetGroup::class.java to setOf("label"),
            DesktopShortcutEntry::class.java to setOf("label", "sheetLabel"),
        )
        for ((clazz, forbidden) in forbiddenFieldsByClass) {
            val present = clazz.declaredFields.map { it.name }.toSet() intersect forbidden
            assertTrue(
                "${clazz.simpleName} must not declare raw English fields $present",
                present.isEmpty(),
            )
        }

        val rStringNameById: Map<Int, String> = allModuleRStringNameById()

        val referencedKeys = linkedMapOf<String, String>()
        fun recordDesktopRes(owner: String, resId: Int?) {
            assertNotNull("Expected non-null @StringRes for $owner", resId)
            assertTrue("Expected non-zero @StringRes for $owner", resId!! != 0)
            val keyName = rStringNameById[resId]
            assertNotNull("Unknown R.string ID $resId for $owner", keyName)
            referencedKeys[owner] = keyName!!
        }

        // 1. All 6 top-level desktop menus
        DesktopMenuId.entries.forEach { menu ->
            recordDesktopRes("DesktopMenuId.${menu.name}.labelRes", menu.labelRes)
        }

        // 2. All 12 dock buttons (compact label + accessibility contentDescription)
        DesktopDockButtonId.entries.forEach { btn ->
            recordDesktopRes("DesktopDockButtonId.${btn.name}.labelRes", btn.labelRes)
            recordDesktopRes("DesktopDockButtonId.${btn.name}.contentDescriptionRes", btn.contentDescriptionRes)
        }

        // 3. All 32 LpLayoutModel.REGISTRY panels
        assertEquals(32, LpLayoutModel.REGISTRY.size)
        LpLayoutModel.REGISTRY.forEach { panelDef ->
            recordDesktopRes("LpLayoutModel.REGISTRY.${panelDef.id}.titleRes", panelDef.titleRes)
        }

        // 4. All desktop menu items across all 6 menus (including all 20 View floaters)
        val floaters = defaultDesktopFloaters()
        assertEquals(20, floaters.size)
        floaters.forEach { floater ->
            recordDesktopRes("DesktopFloaterEntry.${floater.id}.titleRes", floater.titleRes)
        }
        DesktopMenuId.entries.forEach { menuId ->
            buildDesktopMenuItems(menuId, floaters)
                .filterNot { it.isSeparator }
                .forEach { item ->
                    recordDesktopRes("DesktopMenuItem.${menuId.name}.${item.id}.labelRes", item.labelRes)
                }
        }

        // 5. All shortcut sheet groups and shortcut catalog entries
        DesktopShortcutSheetGroup.entries.forEach { group ->
            recordDesktopRes("DesktopShortcutSheetGroup.${group.name}.labelRes", group.labelRes)
        }
        DesktopShortcutCatalog.ALL.forEachIndexed { index, entry ->
            recordDesktopRes("DesktopShortcutCatalog.ALL[$index].labelRes", entry.labelRes)
            recordDesktopRes("DesktopShortcutCatalog.ALL[$index].sheetLabelRes", entry.sheetLabelRes)
        }

        // 6. Telemetry fallback strings used by DesktopMenuTelemetryStrip
        recordDesktopRes("DesktopMenuTelemetryStrip.fps", R.string.world_lag_meter_fps_value)
        recordDesktopRes("DesktopMenuTelemetryStrip.balance", R.string.commerce_linden_placeholder)

        // Verify every referenced string key exists and is non-blank in base English + all 10 Tier-1 locales.
        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val moduleResDirs = allModuleResDirs()
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in allLocaleDirs) {
            val stringsByKey = mutableMapOf<String, String>()
            for (modResDir in moduleResDirs) {
                val localeDir = File(modResDir, dirName)
                val modXmlFiles = localeDir.listFiles { file ->
                    file.isFile && file.name.startsWith("strings") && file.name.endsWith(".xml")
                }?.sortedBy { it.name }.orEmpty()
                for (xmlFile in modXmlFiles) {
                    val doc = factory.newDocumentBuilder().parse(xmlFile)
                    val children = doc.documentElement.childNodes
                    for (i in 0 until children.length) {
                        val node = children.item(i) as? Element ?: continue
                        if (node.tagName == "string") {
                            stringsByKey[node.getAttribute("name")] = (node.textContent ?: "").trim()
                        }
                    }
                }
            }
            for ((owner, keyName) in referencedKeys) {
                val value = stringsByKey[keyName]
                if (value.isNullOrBlank()) {
                    missing += "$dirName missing or blank <string name=\"$keyName\"> (referenced by $owner)"
                }
            }
        }
        assertEquals(
            "Every desktop chrome, floater, panel, and shortcut resource must exist across all 11 locales",
            emptyList<String>(),
            missing,
        )
    }

    @Test
    fun baseStringCatalogsAvoidPluralSuffixAndCountablePluralsCandidateSuppressions() {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }

        // Matches plural suffix "(s)" attached directly to a word (e.g. "asset(s)", "face(s)"),
        // while keeping standalone unit symbols like "Ease-In (s)" exempt.
        val pluralSuffixRegex = Regex("""\b[A-Za-z]+\(s\)""")
        val countableNounRegex = Regex(
            """%\d+\$[ds]\+?\s+(?:[A-Za-z]+\s+){0,2}(?:angles?|assets?|avatars?|bytes?|contents?|demos?|faces?|folders?|frames?|groups?|items?|layers?|linksets?|notices?|overrides?|parts?|prims?|seconds?|sliders?|slots?|steps?|swatch(?:es)?|textures?|triangles?|uploads?|wearables?)\b""",
            RegexOption.IGNORE_CASE,
        )
        val unsuppressedIntegerCountPluralRegex = Regex(
            """%\d+[$]d\+?\s+(?:[A-Za-z]+\s+){0,2}(?:angles|assets|avatars|bytes|contents|demos|faces|folders|frames|groups|items|layers|linksets|notices|overrides|parts|prims|seconds|sliders|slots|steps|swatches|textures|triangles|uploads|wearables)\b""",
            RegexOption.IGNORE_CASE,
        )
        val knownMultiCountExemptions = setOf(
            "snapshot_preview_outfit_credits_selected_count",
            "world_build_rez_studio_plan_failed_missing_asset_payload",
            "world_lsl_preproc_diag_output_size_limit_exceeded",
        )

        val violations = mutableListOf<String>()
        for (resDir in allModuleResDirs()) {
            val valuesDir = File(resDir, "values")
            if (!valuesDir.isDirectory) continue
            val allXmlFiles = discoverBaseStringCatalogs(valuesDir)
            val moduleLabel = resDir.parentFile?.parentFile?.parentFile?.name ?: "app"
            for (fileName in allXmlFiles) {
                val xmlFile = File(valuesDir, fileName)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val children = doc.documentElement.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName != "string") continue
                    val name = node.getAttribute("name")
                    val text = node.textContent ?: ""
                    if (pluralSuffixRegex.find(text) != null) {
                        violations += "$moduleLabel/$fileName/$name embeds literal plural suffix '(s)': \"$text\""
                    }
                    val ignoredChecks = node.getAttributeNS("http://schemas.android.com/tools", "ignore")
                        .split(',')
                        .map { it.trim() }
                    val ignoresPluralsCandidate = ignoredChecks.any { it == "PluralsCandidate" }
                    if (name !in knownMultiCountExemptions) {
                        if (ignoresPluralsCandidate && countableNounRegex.find(text) != null) {
                            violations += "$moduleLabel/$fileName/$name suppresses PluralsCandidate on countable noun: \"$text\""
                        } else if (!ignoresPluralsCandidate && unsuppressedIntegerCountPluralRegex.find(text) != null) {
                            violations += "$moduleLabel/$fileName/$name uses fixed-plural <string> for integer count: \"$text\""
                        }
                    }
                }
            }
        }
        assertTrue(
            "Found variable-count <string> resources that should use <plurals>:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }
}
