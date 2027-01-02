package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchPlaceCategory
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.MeanCollisionType
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ParcelCategory
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.model.WearableCategory
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRailEasing
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.StudioLightPlacement
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.LinkService
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.input.ActionCategory
import app.linkpoint.viewer.input.GamepadPreset
import app.linkpoint.viewer.input.LeftStickMode
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.resolveLocaleCatalogFile
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.ui.components.UiAudioProfile
import app.linkpoint.viewer.ui.poser.POSER_EMOTE_OPTIONS
import app.linkpoint.viewer.ui.poser.POSER_HAND_POSE_OPTIONS
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.SnapshotSource
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.labelRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import app.linkpoint.viewer.labelRes as presenceLabelRes
import app.linkpoint.viewer.shortLabelRes as presenceShortLabelRes

class UiLocalizationCoveragePart2Test : UiLocalizationCoverageTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun desktopMnemonicGuardrailRejectsSpacedLatinTokensAndAllowsMaturityAndUnitTags() {
        val badZh = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_shell.xml",
            localizedStrings = mapOf(
                "all_tab" to "全部( A)",
                "group_everyone" to "组( E)",
                "cam_hover_fullwidth" to "相机高频（ H）",
                "refresh_trailing_space" to "刷新(R )",
            ),
            localizedPlurals = mapOf(
                "items_plural" to mapOf(
                    "other" to "%1\$d 个项目( A)",
                ),
            ),
            baseStrings = mapOf(
                "all_tab" to "All",
                "group_everyone" to "Group & Everyone",
                "cam_hover_fullwidth" to "Camera & Hover",
                "refresh_trailing_space" to "Refresh",
            ),
            basePlurals = mapOf(
                "items_plural" to "%1\$d items",
            ),
            allowlist = emptyMap(),
        )
        assertEquals(
            setOf(
                """values-zh-rCN/strings_shell.xml:string:all_tab [hallucinated_desktop_mnemonic] ("全部( A)")""",
                """values-zh-rCN/strings_shell.xml:string:group_everyone [hallucinated_desktop_mnemonic] ("组( E)")""",
                """values-zh-rCN/strings_shell.xml:string:cam_hover_fullwidth [hallucinated_desktop_mnemonic] ("相机高频（ H）")""",
                """values-zh-rCN/strings_shell.xml:string:refresh_trailing_space [hallucinated_desktop_mnemonic] ("刷新(R )")""",
                """values-zh-rCN/strings_shell.xml:plurals:items_plural[other] [hallucinated_desktop_mnemonic] ("%1${'$'}d 个项目( A)")""",
            ),
            badZh.toSet(),
        )

        val goodZh = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "maturity_adult" to "成人 (A)",
                "maturity_general" to "大众 (G)",
                "maturity_moderate" to "适度 (M)",
                "unit_meter" to "单位 (m)",
                "clean_amp" to "群组与所有人",
                "base_has_spaced" to "示例 ( A)",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "maturity_adult" to "Adult",
                "maturity_general" to "General (G)",
                "maturity_moderate" to "Moderate",
                "unit_meter" to "Grid units (m)",
                "clean_amp" to "Group & Everyone",
                "base_has_spaced" to "Example ( A)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), goodZh)

        val goodJa = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "size_meters" to "サイズ（m）",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "size_meters" to "Size (m)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), goodJa)
    }

    @Test
    fun transactionsDestinationSubtitlePreservesFinancialBalanceAndTransferLogClauses() {
        val resDir = resolveAppFile("src/main/res")
        fun readShellString(localeDirName: String, key: String): String {
            val file = resolveLocaleCatalogFile(resDir, localeDirName, "strings_shell.xml")
            assertTrue("Missing XML catalog ${file.path}", file.isFile)
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName == "string" && node.getAttribute("name") == key) {
                    return node.textContent ?: ""
                }
            }
            error("Missing string $key in $localeDirName/strings_shell.xml")
        }

        val arSubtitle = readShellString("values-ar", "dest_transactions_subtitle")
        assertEquals("الرصيد المباشر وسجل تحويلات الجلسة", arSubtitle)

        val frSubtitle = readShellString("values-fr", "dest_transactions_subtitle")
        assertEquals("Solde en direct et journal des transferts de la session", frSubtitle)

        val ptSubtitle = readShellString("values-pt-rBR", "dest_transactions_subtitle")
        assertEquals("Saldo ao vivo e registro de transferências da sessão", ptSubtitle)

        val zhSubtitle = readShellString("values-zh-rCN", "dest_transactions_subtitle")
        assertEquals("实时余额与会话转账日志", zhSubtitle)
    }

    @Test
    fun semanticQualityValidatorsAllowValidArabicMorphologyAnd24HourTimeFormats() {
        val arViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "wearable_morphology" to "تحويم الشكل القابل للارتداء",
                "time_24h" to "14:30",
                "valid_schemes" to "اضغط على secondlife:// أو hop:// مع wss:// و https://",
                "allowlisted_token" to "L$ %1\$s",
                "flipped_arrow" to "الرسوم المقدّرة: %1\$s  ←  المتبقي: %2\$s",
                "exempt_brand" to "إعادة معالجة طبقات Bakes on Mesh والملابس الكلاسيكية",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "wearable_morphology" to "Wearable shape hover",
                "time_24h" to "2:30 PM",
                "valid_schemes" to "Tap secondlife:// or hop:// with wss:// and https://",
                "allowlisted_token" to "L$ %1\$s",
                "flipped_arrow" to "Quoted Fee: %1\$s  →  Remaining: %2\$s",
                "exempt_brand" to "Rebake Bakes on Mesh layers and classic wearables",
            ),
            basePlurals = emptyMap(),
            allowlist = mapOf("global" to setOf("string:allowlisted_token")),
        )
        assertEquals(emptyList<String>(), arViolations)

        val grammarPairViolations = findSemanticQualityViolations(
            localeDirName = "values-de",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "valid_sie_sie" to "Aktivieren Sie sie in Einstellungen.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_sie_sie" to "Enable it in Settings.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        ) + findSemanticQualityViolations(
            localeDirName = "values-fr",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "valid_vous_vous" to "La prochaine fois que vous vous connectez.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_vous_vous" to "Next time you sign in.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), grammarPairViolations)

        val jaTimeViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "quoted_only" to "「%1\$s」",
                "time_24h" to "09:15",
                "valid_sign_in" to "サインイン後に続行します。",
                "valid_starter" to "スターター在庫を備えています。",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "quoted_only" to "“%1\$s”",
                "time_24h" to "9:15 AM",
                "valid_sign_in" to "Continue after sign-in.",
                "valid_starter" to "Includes a starter inventory.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), jaTimeViolations)
    }

    @Test
    fun rawXmlAndSemanticQualityValidatorsCatchNewDefectClassesAndAllowValidExemptions() {
        // 1. Unescaped double quotes in base and localized <string> and <plurals><item>
        val rawQuoteXml = """
            <resources>
                <string name="bad_inner_quote">Return "%1${'$'}s" to owner?</string>
                <string name="bad_leading_quote">"%1${'$'}s" is locked.</string>
                <string name="good_escaped_quote">Return \"%1${'$'}s\" to owner?</string>
                <string name="good_whitespace_wrapper">" · Battery Saver (30 FPS)"</string>
                <string name="good_trailing_space_wrapper">"[OK] "</string>
                <plurals name="bad_plural_quote">
                    <item quantity="one">Uploaded "%1${'$'}s" (%2${'$'}d item)</item>
                    <item quantity="other">Uploaded \"%1${'$'}s\" (%2${'$'}d items)</item>
                </plurals>
                <plurals name="good_plural_whitespace_wrapper">
                    <item quantity="one">" · %1${'$'}d mip"</item>
                    <item quantity="other">" · %1${'$'}d mips"</item>
                </plurals>
            </resources>
        """.trimIndent()
        val quoteViolations = findRawXmlEntityViolations("values", "strings_commerce.xml", rawQuoteXml)
        assertEquals(3, quoteViolations.size)
        assertTrue(quoteViolations.all { "[unescaped_double_quote]" in it })
        assertTrue(quoteViolations.any { "string:bad_inner_quote" in it })
        assertTrue(quoteViolations.any { "string:bad_leading_quote" in it })
        assertTrue(quoteViolations.any { "plurals:bad_plural_quote[one]" in it })

        // 2. Untranslated English status prefixes in Latin-script locales vs valid localized / allowlisted strings
        val esPrefixViolations = findSemanticQualityViolations(
            localeDirName = "values-es",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "bad_off" to "Off — una conexión perdida permanece desconectada",
                "bad_active" to "Active — mantiene un bloqueo Wi-Fi",
                "bad_enabled" to "Enabled - animaciones desactivadas",
                "good_off" to "Desactivado — una conexión perdida permanece desconectada",
                "allowlisted_prefix" to "Off — allowlisted token",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "bad_off" to "Off — a dropped connection stays logged out",
                "bad_active" to "Active — holds a Wi-Fi lock",
                "bad_enabled" to "Enabled — animations disabled",
                "good_off" to "Off — a dropped connection stays logged out",
                "allowlisted_prefix" to "Off — allowlisted token",
            ),
            basePlurals = emptyMap(),
            allowlist = mapOf("values-es" to setOf("string:allowlisted_prefix")),
        )
        assertEquals(3, esPrefixViolations.size)
        assertTrue(esPrefixViolations.all { "[english_status_prefix]" in it })
        assertTrue(esPrefixViolations.any { "bad_off" in it })
        assertTrue(esPrefixViolations.any { "bad_active" in it })
        assertTrue(esPrefixViolations.any { "bad_enabled" in it })

        // 3. Collapsed Arabic plurals vs distinct Arabic CLDR forms and explicit technical-unit allowlist
        val arPluralViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_social.xml",
            localizedStrings = emptyMap(),
            localizedPlurals = mapOf(
                "bad_collapsed" to mapOf(
                    "zero" to "%1\$d قيود نشطة",
                    "one" to "%1\$d قيود نشطة",
                    "two" to "%1\$d قيود نشطة",
                    "few" to "%1\$d قيود نشطة",
                    "many" to "%1\$d قيود نشطة",
                    "other" to "%1\$d قيود نشطة",
                ),
                "bad_collapsed_dual" to mapOf(
                    "zero" to "ملخص (%1\$d رسالة)",
                    "one" to "ملخص (%1\$d رسالة)",
                    "two" to "ملخص (%1\$d رسالة)",
                    "few" to "ملخص (%1\$d رسائل)",
                    "many" to "ملخص (%1\$d رسالة)",
                    "other" to "ملخص (%1\$d رسالة)",
                ),
                "bad_collapsed_non_singular" to mapOf(
                    "zero" to "تم تشغيل %1\$d سكربتات في %2\$s",
                    "one" to "تم تشغيل %1\$d سكربت في %2\$s",
                    "two" to "تم تشغيل %1\$d سكربتات في %2\$s",
                    "few" to "تم تشغيل %1\$d سكربتات في %2\$s",
                    "many" to "تم تشغيل %1\$d سكربتات في %2\$s",
                    "other" to "تم تشغيل %1\$d سكربتات في %2\$s",
                ),
                "chat_conference_invite_sent" to mapOf(
                    "zero" to "تمت دعوة %1\$d مشارك",
                    "one" to "تمت دعوة %1\$d مشارك",
                    "two" to "تمت دعوة %1\$d مشاركين",
                    "few" to "تمت دعوة %1\$d مشاركين",
                    "many" to "تمت دعوة %1\$d مشاركاً",
                    "other" to "تمت دعوة %1\$d مشارك",
                ),
                "good_distinct" to mapOf(
                    "zero" to "لا توجد قيود نشطة (%1\$d)",
                    "one" to "قيد واحد نشط (%1\$d)",
                    "two" to "قيدان نشطان (%1\$d)",
                    "few" to "%1\$d قيود نشطة",
                    "many" to "%1\$d قيدًا نشطًا",
                    "other" to "%1\$d قيد نشط",
                ),
                "bad_collapsed_two_forms" to mapOf(
                    "zero" to "%1\$d غير مقروءة",
                    "one" to "%1\$d غير مقروءة",
                    "two" to "%1\$d غير مقروءتين",
                    "few" to "%1\$d غير مقروءة",
                    "many" to "%1\$d غير مقروءة",
                    "other" to "%1\$d غير مقروءة",
                ),
                "chat_ai_digest_slurls_badge" to mapOf(
                    "zero" to "%1\$d SLURL",
                    "one" to "%1\$d SLURL",
                    "two" to "%1\$d SLURL",
                    "few" to "%1\$d SLURL",
                    "many" to "%1\$d SLURL",
                    "other" to "%1\$d SLURL",
                ),
            ),
            baseStrings = emptyMap(),
            basePlurals = mapOf(
                "bad_collapsed" to "%1\$d active restrictions",
                "bad_collapsed_dual" to "Catch-up (%1\$d messages)",
                "bad_collapsed_non_singular" to "Started %1\$d scripts in %2\$s",
                "bad_collapsed_two_forms" to "%1\$d unread",
                "chat_conference_invite_sent" to "Invited %1\$d participants",
                "good_distinct" to "%1\$d active restrictions",
                "chat_ai_digest_slurls_badge" to "%1\$d SLURLs",
            ),
            allowlist = mapOf("global" to setOf("plurals:chat_ai_digest_slurls_badge")),
        )
        assertEquals(4, arPluralViolations.size)
        assertTrue(arPluralViolations.any { "[collapsed_arabic_plural]" in it && "bad_collapsed" in it })
        assertTrue(arPluralViolations.any { "[collapsed_arabic_dual]" in it && "bad_collapsed_dual" in it })
        assertTrue(arPluralViolations.any { "[collapsed_arabic_non_singular]" in it && "bad_collapsed_non_singular" in it })
        assertTrue(arPluralViolations.any { "[collapsed_arabic_plural_forms]" in it && "bad_collapsed_two_forms" in it })

        // 3b. Russian plural inflection guards vs valid inflected, invariant, and allowlisted plurals
        val ruPluralViolations = findSemanticQualityViolations(
            localeDirName = "values-ru",
            fileName = "strings_world.xml",
            localizedStrings = emptyMap(),
            localizedPlurals = mapOf(
                "bad_parenthetical" to mapOf(
                    "one" to "Плоские грани выровнены для %1\$d объект(ов)",
                    "few" to "Плоские грани выровнены для %1\$d объект(ов)",
                    "many" to "Плоские грани выровнены для %1\$d объект(ов)",
                    "other" to "Плоские грани выровнены для %1\$d объект(ов)",
                ),
                "bad_genitive_all_identical" to mapOf(
                    "one" to "Загрузка: %1\$d мешей · %2\$d текстур",
                    "few" to "Загрузка: %1\$d мешей · %2\$d текстур",
                    "many" to "Загрузка: %1\$d мешей · %2\$d текстур",
                    "other" to "Загрузка: %1\$d мешей · %2\$d текстур",
                ),
                "bad_one_eq_few" to mapOf(
                    "one" to "%1\$d / %2\$d байта",
                    "few" to "%1\$d / %2\$d байта",
                    "many" to "%1\$d / %2\$d байт",
                    "other" to "%1\$d / %2\$d байт",
                ),
                "bad_few_eq_many_noun" to mapOf(
                    "one" to "Распределён %1\$d набор по %2\$s",
                    "few" to "Распределено %1\$d наборов по %2\$s",
                    "many" to "Распределено %1\$d наборов по %2\$s",
                    "other" to "Распределено %1\$d наборов по %2\$s",
                ),
                "bad_few_eq_many_adj_noun" to mapOf(
                    "one" to "Пропущен %1\$d заблокированный набор",
                    "few" to "Пропущено %1\$d заблокированных наборов",
                    "many" to "Пропущено %1\$d заблокированных наборов",
                    "other" to "Пропущено %1\$d заблокированных наборов",
                ),
                "bad_few_eq_many_fem_adj_noun" to mapOf(
                    "one" to "Обнаружена %1\$d ключевая точка · %2\$s",
                    "few" to "Обнаружено %1\$d ключевых точек · %2\$s",
                    "many" to "Обнаружено %1\$d ключевых точек · %2\$s",
                    "other" to "Обнаружено %1\$d ключевых точек · %2\$s",
                ),
                "good_inflected" to mapOf(
                    "one" to "Загрузка: %1\$d меш · %2\$d текстур",
                    "few" to "Загрузка: %1\$d меша · %2\$d текстур",
                    "many" to "Загрузка: %1\$d мешей · %2\$d текстур",
                    "other" to "Загрузка: %1\$d мешей · %2\$d текстур",
                ),
                "good_oblique_few_eq_many" to mapOf(
                    "one" to "Копирование %1\$d объекта в инвентарь…",
                    "few" to "Копирование %1\$d объектов в инвентарь…",
                    "many" to "Копирование %1\$d объектов в инвентарь…",
                    "other" to "Копирование %1\$d объектов в инвентарь…",
                ),
                "good_invariant_photo" to mapOf(
                    "one" to "%1\$d фото",
                    "few" to "%1\$d фото",
                    "many" to "%1\$d фото",
                    "other" to "%1\$d фото",
                ),
                "good_allowlisted_ru" to mapOf(
                    "one" to "%1\$d мешей",
                    "few" to "%1\$d мешей",
                    "many" to "%1\$d мешей",
                    "other" to "%1\$d мешей",
                ),
            ),
            baseStrings = emptyMap(),
            basePlurals = mapOf(
                "bad_parenthetical" to "Aligned planar faces across %1\$d objects",
                "bad_genitive_all_identical" to "Loading: %1\$d meshes · %2\$d textures",
                "bad_one_eq_few" to "%1\$d / %2\$d bytes",
                "bad_few_eq_many_noun" to "Distributed %1\$d linksets along %2\$s",
                "bad_few_eq_many_adj_noun" to "Skipped %1\$d locked linksets",
                "bad_few_eq_many_fem_adj_noun" to "%1\$d landmarks detected · %2\$s",
                "good_inflected" to "Loading: %1\$d meshes · %2\$d textures",
                "good_oblique_few_eq_many" to "Copying %1\$d items to inventory…",
                "good_invariant_photo" to "%1\$d photos",
                "good_allowlisted_ru" to "%1\$d meshes",
            ),
            allowlist = mapOf("values-ru" to setOf("plurals:good_allowlisted_ru")),
        )
        assertEquals(6, ruPluralViolations.size)
        assertTrue(ruPluralViolations.any { "[russian_parenthetical_plural]" in it && "bad_parenthetical" in it })
        assertTrue(ruPluralViolations.any { "[russian_uninflected_genitive_plural]" in it && "bad_genitive_all_identical" in it })
        assertTrue(ruPluralViolations.any { "[russian_collapsed_one_few]" in it && "bad_one_eq_few" in it })
        assertTrue(ruPluralViolations.any { "[russian_collapsed_few_many_genitive]" in it && "bad_few_eq_many_noun" in it })
        assertTrue(ruPluralViolations.any { "[russian_collapsed_few_many_genitive]" in it && "bad_few_eq_many_adj_noun" in it })
        assertTrue(ruPluralViolations.any { "[russian_collapsed_few_many_genitive]" in it && "bad_few_eq_many_fem_adj_noun" in it })

        // 4. Diacritic-aware repetition-loop detection (catches vocalized Arabic loops, allows valid vocalization and Japanese dakuten)
        val arDiacriticViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_social.xml",
            localizedStrings = mapOf(
                "vocalized_loop" to "مُديرة مُديرة أطفأت الميكروفون",
                "mixed_vocalization_loop" to "مُديرة مديرة أطفأت الميكروفون",
                "valid_vocalized_arabic" to "تَحديثُ الإعداداتِ بنجاحٍ",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "vocalized_loop" to "A moderator muted your microphone",
                "mixed_vocalization_loop" to "A moderator muted your microphone",
                "valid_vocalized_arabic" to "Settings updated successfully",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(2, arDiacriticViolations.size)
        assertTrue(arDiacriticViolations.all { "[repetition_loop]" in it })
        assertTrue(arDiacriticViolations.any { "vocalized_loop" in it })
        assertTrue(arDiacriticViolations.any { "mixed_vocalization_loop" in it })

        val jaDakutenViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings_social.xml",
            localizedStrings = mapOf(
                "valid_dakuten" to "レーダータップ: テレポート",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_dakuten" to "Tap radar: Teleport",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), jaDakutenViolations)
    }

    @Test
    fun bridgeIdentifiersAllowOnlyExactNamesInLocalizedSetupProse() {
        val guide = "lsl_bridge_setup_guide_body"
        val hint = "lsl_bridge_no_bridge_hint"
        val baseGuide = "Wear Firestorm LSL Bridge or name the prim #Linkpoint LSL Bridge v1.0."
        val baseHint = "Wear an existing Firestorm LSL Bridge."
        fun check(key: String, localized: String, base: String = baseGuide): List<String> = findSemanticQualityViolations(
            localeDirName = "values-ru",
            fileName = "strings.xml",
            localizedStrings = mapOf(key to localized),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(key to base),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )

        val localizedGuide = "Наденьте Firestorm LSL Bridge или назовите прим «#Linkpoint LSL Bridge v1.0»."
        assertEquals(emptyList<String>(), check(guide, localizedGuide))
        assertEquals(emptyList<String>(), check(hint, "Наденьте существующий Firestorm LSL Bridge.", baseHint))
        assertTrue(check(guide, "$localizedGuide Tap reconnect bridge now.").any { "[embedded_english]" in it })
        assertTrue(check(guide, localizedGuide.replace("v1.0", "v1.1")).any { "[lsl_bridge_object_identifier_changed]" in it })
        assertTrue(check(guide, localizedGuide.replace("v1.0", "v1.01")).any { "[lsl_bridge_object_identifier_changed]" in it })
        assertTrue(check(guide, baseGuide).any { "[missing_target_script]" in it })
        assertTrue(check("unrelated_help", localizedGuide).any { "[embedded_english]" in it })
    }

    @Test
    fun isoDateFormatExemptionAllowsIsoTimestampsWhileRejectingEmbeddedEnglish() {
        val ruViolations = findSemanticQualityViolations(
            localeDirName = "values-ru",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "land_watchdog_error_expiry_format" to "Используйте формат YYYY-MM-DD HH:MM для срока истечения.",
                "land_watchdog_field_expiry" to "Истекает (YYYY-MM-DD HH:MM)",
                "bad_embedded" to "Direct Delivery Marketplace не поддерживается в этой сети.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "land_watchdog_error_expiry_format" to "Use YYYY-MM-DD HH:MM format for expiry.",
                "land_watchdog_field_expiry" to "Expires (YYYY-MM-DD HH:MM)",
                "bad_embedded" to "Direct Delivery Marketplace is not supported on this grid.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(ruViolations.none { "land_watchdog_error_expiry_format" in it })
        assertTrue(ruViolations.none { "land_watchdog_field_expiry" in it })
        assertEquals(1, ruViolations.size)
        assertTrue("[embedded_english]" in ruViolations.first() && "bad_embedded" in ruViolations.first())
    }

    @Test
    fun englishSafetyPhraseValidatorFlagsPartialEnglishSafetyStringsAndRespectsAllowlist() {
        val frViolations = findSemanticQualityViolations(
            localeDirName = "values-fr",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "bad_panic" to "1-Tap PANIC STOP Tous les jouets",
                "bad_restop" to "PANIC STOP ENGAGED (Appuyez pour Re-Stop)",
                "good_panic" to "ARRÊT D'URGENCE en 1 appui (tous les jouets)",
                "allowlisted_safety" to "1-Tap PANIC STOP",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "bad_panic" to "1-Tap PANIC STOP All Toys",
                "bad_restop" to "PANIC STOP ENGAGED (Tap to Re-Stop)",
                "good_panic" to "1-Tap PANIC STOP All Toys",
                "allowlisted_safety" to "1-Tap PANIC STOP",
            ),
            basePlurals = emptyMap(),
            allowlist = mapOf("values-fr" to setOf("string:allowlisted_safety")),
        )
        assertEquals(2, frViolations.size)
        assertTrue(frViolations.all { "[english_safety_phrase]" in it })
        assertTrue(frViolations.any { "bad_panic" in it })
        assertTrue(frViolations.any { "bad_restop" in it })

        val deViolations = findSemanticQualityViolations(
            localeDirName = "values-de",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "bad_hide" to "Hide Control und Not-Aus",
                "good_hide" to "Steuerung und Not-Aus ausblenden",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "bad_hide" to "Hide Control & Panic Stop",
                "good_hide" to "Hide Control & Panic Stop",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(1, deViolations.size)
        assertTrue("[english_safety_phrase]" in deViolations.first() && "bad_hide" in deViolations.first())
    }

    @Test
    fun assertTier1CatalogParityAggregatesMissingKeysPassthroughAndSemanticViolationsAcrossLocales() {
        val tmpResDir = kotlin.io.path.createTempDirectory("linkpoint-l10n-aggregate").toFile()
        try {
            val baseDir = File(tmpResDir, "values").apply { mkdirs() }
            File(baseDir, "strings.xml").writeText(
                """
                <resources>
                    <string name="sample_a">Hello world</string>
                    <string name="sample_b">Stop now</string>
                </resources>
                """.trimIndent(),
            )

            val localePayloads = mapOf(
                // Missing sample_b in the first locale (previously aborted the entire loop).
                "values-es" to """
                    <resources>
                        <string name="sample_a">Hola mundo</string>
                    </resources>
                """.trimIndent(),
                // Passthrough violation in a later locale.
                "values-pt-rBR" to """
                    <resources>
                        <string name="sample_a">Hello world</string>
                        <string name="sample_b">Parar agora</string>
                    </resources>
                """.trimIndent(),
                // Semantic violation (english_safety_phrase) in another later locale.
                "values-fr" to """
                    <resources>
                        <string name="sample_a">Bonjour le monde</string>
                        <string name="sample_b">1-Tap PANIC STOP maintenant</string>
                    </resources>
                """.trimIndent(),
                "values-de" to """
                    <resources>
                        <string name="sample_a">Hallo Welt</string>
                        <string name="sample_b">Jetzt stoppen</string>
                    </resources>
                """.trimIndent(),
                "values-it" to """
                    <resources>
                        <string name="sample_a">Ciao mondo</string>
                        <string name="sample_b">Ferma ora</string>
                    </resources>
                """.trimIndent(),
                "values-ru" to """
                    <resources>
                        <string name="sample_a">Привет мир</string>
                        <string name="sample_b">Остановить сейчас</string>
                    </resources>
                """.trimIndent(),
                "values-ja" to """
                    <resources>
                        <string name="sample_a">こんにちは世界</string>
                        <string name="sample_b">今すぐ停止</string>
                    </resources>
                """.trimIndent(),
                "values-ko" to """
                    <resources>
                        <string name="sample_a">안녕하세요 세계</string>
                        <string name="sample_b">지금 중지</string>
                    </resources>
                """.trimIndent(),
                "values-zh-rCN" to """
                    <resources>
                        <string name="sample_a">你好世界</string>
                        <string name="sample_b">立即停止</string>
                    </resources>
                """.trimIndent(),
                "values-ar" to """
                    <resources>
                        <string name="sample_a">مرحبًا بالعالم</string>
                        <string name="sample_b">أوقف الآن</string>
                    </resources>
                """.trimIndent(),
            )
            for ((dirName, xml) in localePayloads) {
                val dir = File(tmpResDir, dirName).apply { mkdirs() }
                File(dir, "strings.xml").writeText(xml)
            }

            var failureMessage: String? = null
            try {
                assertTier1CatalogParity(tmpResDir, listOf("strings.xml"))
            } catch (e: AssertionError) {
                failureMessage = e.message
            }
            assertTrue("Expected assertTier1CatalogParity to fail with aggregated violations", failureMessage != null)
            val msg = failureMessage!!
            assertTrue("Expected missing strings section in failure message: $msg", "missing strings" in msg && "values-es/strings.xml" in msg)
            assertTrue("Expected passthrough section in failure message: $msg", "untranslated English passthrough" in msg && "values-pt-rBR/strings.xml:string:sample_a" in msg)
            assertTrue("Expected semantic violations section in failure message: $msg", "semantic quality violation" in msg && "values-fr/strings.xml:string:sample_b" in msg)
        } finally {
            tmpResDir.deleteRecursively()
        }
    }

    @Test
    fun arabicAndRussianPluralsHaveValidInflectionAndPlaceholderParity() {
        val resDir = resolveAppFile("src/main/res")
        val baseDir = File(resDir, "values")
        val xmlFiles = discoverBaseStringCatalogs(baseDir)
        val allowlist = parseEnglishPassthroughAllowlist(
            resolveAppFile("src/test/resources/localization/english_passthrough_allowlist.txt"),
        )
        val factory = DocumentBuilderFactory.newInstance()
        val positionalFormatRegex = Regex("""(?<!%)%(\d+)\$(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?([sdfoxegacSDX])""")

        fun extractPlaceholders(text: String): Map<Int, String> {
            val result = mutableMapOf<Int, String>()
            for (match in generateSequence(positionalFormatRegex.find(text)) { it.next() }) {
                result[match.groupValues[1].toInt()] = match.groupValues[2].lowercase()
            }
            return result
        }

        fun parsePlurals(xmlFile: File): Map<String, Map<String, String>> {
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val result = linkedMapOf<String, Map<String, String>>()
            val nodes = doc.getElementsByTagName("plurals")
            for (i in 0 until nodes.length) {
                val elem = nodes.item(i) as Element
                val name = elem.getAttribute("name")
                val items = linkedMapOf<String, String>()
                val itemNodes = elem.getElementsByTagName("item")
                for (j in 0 until itemNodes.length) {
                    val itemElem = itemNodes.item(j) as Element
                    items[itemElem.getAttribute("quantity")] = itemElem.textContent.orEmpty()
                }
                result[name] = items
            }
            return result
        }

        val violations = mutableListOf<String>()
        val placeholderMismatches = mutableListOf<String>()
        for (fileName in xmlFiles) {
            val basePlurals = parsePlurals(File(baseDir, fileName))
            if (basePlurals.isEmpty()) continue
            val baseOtherMap = basePlurals.mapValues { (_, items) -> items["other"] ?: items.values.firstOrNull().orEmpty() }
            val basePlaceholders = baseOtherMap.mapValues { (_, text) -> extractPlaceholders(text) }
            for (localeDirName in listOf("values-ar", "values-ru")) {
                val locFile = File(File(resDir, localeDirName), fileName)
                assertTrue("Expected $localeDirName/$fileName", locFile.isFile)
                val locPlurals = parsePlurals(locFile)
                violations += findSemanticQualityViolations(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    localizedStrings = emptyMap(),
                    localizedPlurals = locPlurals,
                    baseStrings = emptyMap(),
                    basePlurals = baseOtherMap,
                    allowlist = allowlist,
                )
                for ((name, items) in locPlurals) {
                    val expected = basePlaceholders[name] ?: continue
                    for ((quantity, text) in items) {
                        val actual = extractPlaceholders(text)
                        if (actual != expected) {
                            placeholderMismatches += "$localeDirName/$fileName:plurals:$name[$quantity] expected=$expected actual=$actual"
                        }
                    }
                }
            }
        }
        assertTrue(
            "Arabic/Russian plural semantic violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
        assertTrue(
            "Arabic/Russian plural placeholder mismatches:\n${placeholderMismatches.joinToString("\n")}",
            placeholderMismatches.isEmpty(),
        )
    }

    @Test
    fun canonicalKeyOrderAndDynamicCatalogDiscoveryWork() {
        val sorted = listOf(
            "a_first" to "string",
            "m_items" to "plurals",
            "z_last" to "string",
        )
        assertTrue(findOutOfOrderKeys(sorted).isEmpty())

        val unsorted = listOf(
            "z_last" to "string",
            "a_first" to "string",
        )
        assertEquals(listOf("string:a_first after string:z_last"), findOutOfOrderKeys(unsorted))

        val tmpDir = kotlin.io.path.createTempDirectory("linkpoint-l10n-discovery").toFile()
        try {
            File(tmpDir, "strings.xml").writeText("<resources/>")
            File(tmpDir, "strings_example.xml").writeText("<resources/>")
            File(tmpDir, "colors.xml").writeText("<resources/>")
            assertEquals(
                listOf("strings.xml", "strings_example.xml"),
                discoverBaseStringCatalogs(tmpDir),
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun viewerUiDoesNotIntroduceHardcodedLocaleUsOutsideDiagnosticBlock() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val worldSharedDir = File(repoRoot, "world/src/main/kotlin/app/linkpoint/viewer/world/shared")
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())
        assertTrue("world/shared directory must exist: ${worldSharedDir.path}", worldSharedDir.isDirectory)

        val violations = scanLocaleUsViolations(repoRoot, uiDirs + worldSharedDir)

        assertTrue(
            "Found hardcoded Locale.US in viewer/ui or world/shared across manifest modules. " +
                "Use LocaleFormatters for user-facing text or Locale.ROOT for ASCII protocol/diagnostic formatting. " +
                "Violations: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun viewerUiDoesNotIntroduceLocaleRootDecimalFormattingOrRawFloatParsing() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val viewerDataMainDir = File(repoRoot, "viewer-data/src/main/kotlin")
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())
        assertTrue("viewer-data main Kotlin root must exist", viewerDataMainDir.isDirectory)

        // Strict, minimal allowlist keyed by repo-relative path with explicit rationale per file.
        // Do NOT add new UI editors or user-facing parsers here — use LocaleFormatters.formatTrimmedDecimal /
        // LocaleFormatters.parseDecimalFloat / LocaleFormatters.parseDecimalDouble instead.
        val allowlistedFiles = mapOf(
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui/AssetUploadLogic.kt" to
                "ASCII Biovision Hierarchy (.bvh) Frame Time header parser",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/HudOverlayLayoutSettings.kt" to
                "Persisted SharedPreferences ASCII coordinate serialization",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/SavedAccountProfiles.kt" to
                "Persisted SharedPreferences ASCII coordinate serialization",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/SpatialPinStore.kt" to
                "Persisted SharedPreferences ASCII coordinate serialization",
        )
        listOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/QuickPrefsEditMode.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/MaterialEditorDialog.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/MaterialEditorDialog.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatSlashCommands.kt",
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatSlashCommands.kt",
            "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/OfflineLinearArrayDialog.kt",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/PrefsDebugSettings.kt",
        ).forEach { migratedPath ->
            assertNull(
                "$migratedPath must remain migrated to LocaleFormatters and never be allowlisted",
                allowlistedFiles[migratedPath],
            )
        }
        allowlistedFiles.forEach { (file, rationale) ->
            assertTrue("Allowlist entry '$file' must document a non-blank rationale", rationale.isNotBlank())
        }

        val (violations, matchedAllowlistedFiles) = scanDecimalFormatAndRawFloatParseViolations(
            repoRoot = repoRoot,
            scanDirs = uiDirs + viewerDataMainDir,
            allowlistedFiles = allowlistedFiles,
        )

        assertTrue(
            "Found unallowlisted Locale.ROOT decimal formatting or raw .toFloatOrNull()/.toDoubleOrNull() " +
                "in viewer/ui or viewer-data across manifest modules. Use LocaleFormatters.formatTrimmedDecimal and " +
                "LocaleFormatters.parseDecimalFloat/parseDecimalDouble with the active Compose locale instead. " +
                "Violations: $violations",
            violations.isEmpty(),
        )
        val staleAllowlistEntries = (allowlistedFiles.keys - matchedAllowlistedFiles).sorted()
        assertTrue(
            "Remove stale entries from viewerUiDoesNotIntroduceLocaleRootDecimalFormattingOrRawFloatParsing " +
                "allowlist once migrated: $staleAllowlistEntries",
            staleAllowlistEntries.isEmpty(),
        )
    }

    @Test
    fun viewerUiAndDataEnforceLocaleGuardrailsAcrossModules() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val viewerDataMainDir = File(repoRoot, "viewer-data/src/main/kotlin")
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())
        assertTrue("viewer-data main Kotlin root must exist", viewerDataMainDir.isDirectory)

        val allowlistedLocaleGetDefaultFormatters = mapOf(
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ChatLogHistorySheet.kt" to
                "Legacy chat log timestamp formatter tracked separately from migrated sites",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/EstateCovenantTab.kt" to
                "Legacy covenant timestamp formatter tracked separately from migrated sites",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/EstateToolsSection.kt" to
                "Legacy covenant timestamp formatter tracked separately from migrated sites",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/ViewerDataHostBridge.kt" to
                "Non-Compose fallback string template formatter in viewer-data bridge",
        )
        listOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsCameraTab.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PlacesDrawer.kt",
            "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioArrayUi.kt",
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/ProfileInventoryTexturePicker.kt",
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/EventReminderDialog.kt",
        ).forEach { migratedPath ->
            assertNull(
                "$migratedPath must remain migrated and never be allowlisted",
                allowlistedLocaleGetDefaultFormatters[migratedPath],
            )
        }
        allowlistedLocaleGetDefaultFormatters.forEach { (file, rationale) ->
            assertTrue("Allowlist entry '$file' must document a non-blank rationale", rationale.isNotBlank())
        }

        val (violations, matchedAllowlisted) = scanUiLocaleGuardrailViolations(
            repoRoot = repoRoot,
            scanDirs = uiDirs + viewerDataMainDir,
            allowlistedLocaleGetDefaultFormatters = allowlistedLocaleGetDefaultFormatters,
        )
        assertTrue(
            "Found locale guardrail violations across :app, :viewer-host-ui, :viewer-data, and :feature-*:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
        val staleEntries = (allowlistedLocaleGetDefaultFormatters.keys - matchedAllowlisted).sorted()
        assertTrue(
            "Remove stale entries from viewerUiAndDataEnforceLocaleGuardrailsAcrossModules allowlist: $staleEntries",
            staleEntries.isEmpty(),
        )
    }

    @Test
    fun staticLocaleGuardrailScannersCatchSyntheticRegressionsAcrossModules() {
        val tmpRoot = kotlin.io.path.createTempDirectory("linkpoint-l10n-guardrails").toFile()
        try {
            val viewerDataDir = File(tmpRoot, "viewer-data/src/main/kotlin/app/linkpoint/viewer/data").apply { mkdirs() }
            val viewerHostUiDir = File(tmpRoot, "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui").apply { mkdirs() }
            val featureDir = File(tmpRoot, "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui").apply { mkdirs() }

            File(viewerDataDir, "SyntheticDebugParser.kt").writeText(
                """
                package app.linkpoint.viewer.data
                fun parseBad(raw: String): Float? = raw.trim().toFloatOrNull()
                """.trimIndent(),
            )
            File(featureDir, "SyntheticSpeedHud.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                import java.util.Locale
                fun badSpeed(v: Float): String = String.format(Locale.ROOT, "%.1f m/s", v)
                fun badStatus(tpl: String, name: String): String = String.format(tpl, name)
                """.trimIndent(),
            )
            File(viewerHostUiDir, "SyntheticLocaleRegressions.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                import java.time.Instant
                import java.time.ZoneId
                import java.time.format.DateTimeFormatter
                import java.time.format.FormatStyle
                import java.util.Locale
                fun badDefaultFmt(v: Float): String = String.format(Locale.getDefault(), "%.1f", v)
                fun badLocalizedDate(ms: Long): String =
                    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(ms))
                fun badRemember(ts: Long, activeLocale: Locale) {
                    val x = remember(ts) {
                        Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(cooldownDateFmt.withLocale(activeLocale))
                    }
                }
                """.trimIndent(),
            )

            val scanDirs = listOf(viewerDataDir, viewerHostUiDir, featureDir)
            val (numericViolations, _) = scanDecimalFormatAndRawFloatParseViolations(
                repoRoot = tmpRoot,
                scanDirs = scanDirs,
                allowlistedFiles = emptyMap(),
            )
            assertTrue(
                "Expected raw_float_or_double_parse in viewer-data, got: $numericViolations",
                numericViolations.any { it.contains("viewer-data/") && it.contains("[raw_float_or_double_parse]") },
            )
            assertTrue(
                "Expected locale_root_decimal_format in feature-world-tools, got: $numericViolations",
                numericViolations.any { it.contains("feature-world-tools/") && it.contains("[locale_root_decimal_format]") },
            )

            val (uiViolations, _) = scanUiLocaleGuardrailViolations(
                repoRoot = tmpRoot,
                scanDirs = scanDirs,
                allowlistedLocaleGetDefaultFormatters = emptyMap(),
            )
            assertTrue(
                "Expected implicit_locale_string_format in feature-world-tools, got: $uiViolations",
                uiViolations.any { it.contains("feature-world-tools/") && it.contains("[implicit_locale_string_format]") },
            )
            assertTrue(
                "Expected locale_get_default_ui_formatter in viewer-host-ui, got: $uiViolations",
                uiViolations.any { it.contains("viewer-host-ui/") && it.contains("[locale_get_default_ui_formatter]") },
            )
            assertTrue(
                "Expected of_localized_date_time_missing_with_locale in viewer-host-ui, got: $uiViolations",
                uiViolations.any { it.contains("viewer-host-ui/") && it.contains("[of_localized_date_time_missing_with_locale]") },
            )
            assertTrue(
                "Expected unkeyed_remember_date_formatter in viewer-host-ui, got: $uiViolations",
                uiViolations.any { it.contains("viewer-host-ui/") && it.contains("[unkeyed_remember_date_formatter]") },
            )
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun viewerUiAndDataListSortersUseLocaleCollationWithoutRawCaseFolding() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val coreRoot = File(repoRoot, "core/src/main/kotlin")
        assertTrue("Expected :core main Kotlin root to exist at ${coreRoot.absolutePath}", coreRoot.isDirectory)
        val scanRoots = UiSourceRootManifest.resolveUiDirs(repoRoot) +
            UiSourceRootManifest.resolveViewerDataDirs(repoRoot) +
            UiSourceRootManifest.resolveViewerRoots(repoRoot) +
            coreRoot
        assertTrue("Manifest scan roots must not be empty", scanRoots.isNotEmpty())

        // Strict, minimal allowlist keyed by repo-relative path with explicit rationale per file.
        // Only deterministic serialization / archive wire-order sites belong here — all user-facing
        // list sorters in viewer/ui, viewer/data, viewer, and :core must use LocaleCollation.
        val allowlistedFiles = mapOf(
            "core/src/main/kotlin/app/linkpoint/core/sim/LocalGridIarCodec.kt" to
                "Deterministic IAR archive inspection/serialization ordering using Locale.ROOT",
        )
        allowlistedFiles.forEach { (file, rationale) ->
            assertTrue("Allowlist entry '$file' must document a non-blank rationale", rationale.isNotBlank())
        }
        val matchedAllowlistedFiles = mutableSetOf<String>()

        val violations = scanListSorterViolations(
            repoRoot = repoRoot,
            roots = scanRoots,
            allowlistedFiles = allowlistedFiles,
            matchedAllowlistedFiles = matchedAllowlistedFiles,
        )

        assertTrue(
            "Found raw UTF-16 / lowercase list sorters across manifest viewer/ui, viewer/data, viewer, and :core roots. " +
                "Use LocaleFormatters / LocaleCollation (Collator.SECONDARY) instead. " +
                "Violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
        val staleAllowlistEntries = (allowlistedFiles.keys - matchedAllowlistedFiles).sorted()
        assertTrue(
            "Remove stale entries from viewerUiAndDataListSortersUseLocaleCollationWithoutRawCaseFolding " +
                "allowlist once migrated: $staleAllowlistEntries",
            staleAllowlistEntries.isEmpty(),
        )
    }

    @Test
    fun allLocalizedCoreAndAppEnumsBuiltInRoutinesAndAppFunctionsHaveValidStringResources() {
        val checkedIds = mutableListOf<Pair<String, Int>>()
        fun record(label: String, resId: Int) {
            assertTrue("Expected non-zero @StringRes for $label", resId != 0)
            checkedIds += label to resId
        }

        // Pure-JVM :core enum mappers in LocalizedCoreEnums.kt + PresenceLocalization.kt
        AbuseReportCategory.entries.forEach { record("AbuseReportCategory.${it.name}", it.labelRes()) }
        AoSlot.entries.forEach {
            record("AoSlot.${it.name}.label", it.labelRes())
            record("AoSlot.${it.name}.short", it.shortLabelRes())
        }
        AssetBlacklistType.entries.forEach { record("AssetBlacklistType.${it.name}", it.labelRes()) }
        BugReportSeverity.entries.forEach { record("BugReportSeverity.${it.name}", it.labelRes()) }
        BugReportStatus.entries.forEach { record("BugReportStatus.${it.name}", it.labelRes()) }
        CacheBucket.entries.forEach {
            record("CacheBucket.${it.name}.label", it.labelRes())
            record("CacheBucket.${it.name}.desc", it.descriptionRes())
        }
        CameraMode.entries.forEach { record("CameraMode.${it.name}", it.labelRes()) }
        CameraRailEasing.entries.forEach { record("CameraRailEasing.${it.name}", it.labelRes()) }
        assertEquals(
            "CameraRailEasing.labelRes() entries must be distinct",
            CameraRailEasing.entries.size,
            CameraRailEasing.entries.map { it.labelRes() }.toSet().size,
        )
        CameraSnapPreset.entries.forEach { record("CameraSnapPreset.${it.name}", it.labelRes()) }
        ConnectionState.entries.forEach { record("ConnectionState.${it.name}", it.labelRes()) }
        GridSearchLandType.entries.forEach { record("GridSearchLandType.${it.name}", it.labelRes()) }
        GridSearchPlaceCategory.entries.forEach { record("GridSearchPlaceCategory.${it.name}", it.labelRes()) }
        ParcelCategory.entries.forEach { record("ParcelCategory.${it.name}", it.labelRes()) }
        assertEquals(
            "ParcelCategory.labelRes() entries must be distinct",
            ParcelCategory.entries.size,
            ParcelCategory.entries.map { it.labelRes() }.toSet().size,
        )
        GridSearchSortOrder.entries.forEach { record("GridSearchSortOrder.${it.name}", it.labelRes()) }
        GridSearchTab.entries.forEach { record("GridSearchTab.${it.name}", it.labelRes()) }
        MaturityRating.entries.forEach { record("MaturityRating.${it.name}", it.labelRes()) }
        McpAccessScope.entries.forEach {
            record("McpAccessScope.${it.name}.label", it.labelRes())
            record("McpAccessScope.${it.name}.summary", it.summaryRes())
        }
        McpAuditDecision.entries.forEach { record("McpAuditDecision.${it.name}", it.labelRes()) }
        McpPermissionProfile.entries.forEach {
            record("McpPermissionProfile.${it.name}.label", it.labelRes())
            record("McpPermissionProfile.${it.name}.desc", it.descriptionRes())
        }
        McpToolCategory.entries.forEach { record("McpToolCategory.${it.name}", it.labelRes()) }
        McpToolPermission.entries.forEach { record("McpToolPermission.${it.name}", it.labelRes()) }
        MeanCollisionType.entries.forEach { record("MeanCollisionType.${it.name}", it.descriptionRes()) }
        MeshAnomalyType.entries.forEach { record("MeshAnomalyType.${it.name}", it.labelRes()) }
        MeshAssetSourceKind.entries.forEach { record("MeshAssetSourceKind.${it.name}", it.labelRes()) }
        MuteType.entries.forEach { record("MuteType.${it.name}", it.labelRes()) }
        PhotoLookFilter.entries.forEach { record("PhotoLookFilter.${it.name}", it.labelRes()) }
        PoseBoneGroup.entries.forEach { group ->
            record("PoseBoneGroup.${group.name}", group.labelRes())
            group.joints.forEach { joint ->
                record("PoseJointSpec.${joint.boneName}", joint.labelRes())
            }
        }
        POSER_HAND_POSE_OPTIONS.forEach { opt ->
            record("POSER_HAND_POSE_OPTIONS.${opt.id}", opt.labelRes)
        }
        POSER_EMOTE_OPTIONS.forEach { opt ->
            record("POSER_EMOTE_OPTIONS.${opt.emoteName.ifEmpty { "none" }}", opt.labelRes)
        }
        assertEquals(
            "POSER_EMOTE_OPTIONS.labelRes entries must be distinct",
            POSER_EMOTE_OPTIONS.size,
            POSER_EMOTE_OPTIONS.map { it.labelRes }.toSet().size,
        )
        LinkService.entries.forEach { record("LinkService.${it.name}", it.labelRes()) }
        assertEquals(
            "LinkService.labelRes() entries must be distinct",
            LinkService.entries.size,
            LinkService.entries.map { it.labelRes() }.toSet().size,
        )
        PresenceStatus.entries.forEach {
            record("PresenceStatus.${it.name}.label", it.presenceLabelRes())
            record("PresenceStatus.${it.name}.short", it.presenceShortLabelRes())
        }
        PrimPreset.entries.forEach { record("PrimPreset.${it.name}", it.labelRes()) }
        StudioBackdropMode.entries.forEach { record("StudioBackdropMode.${it.name}", it.labelRes()) }
        StudioLightPlacement.entries.forEach { record("StudioLightPlacement.${it.name}", it.labelRes()) }
        TerraformAction.entries.forEach { record("TerraformAction.${it.name}", it.labelRes()) }
        ToneMapperCurve.entries.forEach { record("ToneMapperCurve.${it.name}", it.labelRes()) }
        VideoPolicyBlockReason.entries.forEach { record("VideoPolicyBlockReason.${it.name}", it.labelRes()) }
        WearableCategory.entries.forEach { record("WearableCategory.${it.name}", it.labelRes()) }
        WearableType.entries.forEach { record("WearableType.${it.name}", it.labelRes()) }
        WeatherPreset.entries.forEach { record("WeatherPreset.${it.name}", it.labelRes()) }

        // All 55 attachment points + all 11 BoM channels + wardrobe type badges
        val positiveAttachmentPoints = AttachmentPoints.ALL.filter { it.first > 0 }
        assertEquals(55, positiveAttachmentPoints.size)
        val attachmentPointResIds = positiveAttachmentPoints.map { (id, name) ->
            val resId = attachmentPointLabelResOrNull(id)
            assertNotNull("Missing attachmentPointLabelResOrNull for point $id ($name)", resId)
            record("AttachmentPoint.$id", resId!!)
            resId
        }
        assertEquals(
            "attachmentPointLabelResOrNull entries must be distinct",
            positiveAttachmentPoints.size,
            attachmentPointResIds.toSet().size,
        )
        assertEquals(
            UiText.StringResource(R.string.enum_attachment_point_generic),
            attachmentPointLabelUiText(0),
        )
        assertEquals(
            UiText.StringResource(R.string.enum_attachment_point_numbered, 99),
            attachmentPointLabelUiText(99),
        )

        assertEquals(11, AvatarTextureSlots.BOM_CHANNELS.size)
        val bomLabelResIds = AvatarTextureSlots.BOM_CHANNELS.map { spec ->
            val fullRes = bomChannelLabelResOrNull(spec.bakedSlot)
            val shortRes = bomChannelShortLabelResOrNull(spec.bakedSlot)
            assertNotNull("Missing bomChannelLabelResOrNull for ${spec.label}", fullRes)
            assertNotNull("Missing bomChannelShortLabelResOrNull for ${spec.shortLabel}", shortRes)
            assertEquals(fullRes, spec.labelRes())
            assertEquals(shortRes, spec.shortLabelRes())
            record("BomChannelSpec.${spec.bakedSlot}.label", fullRes!!)
            record("BomChannelSpec.${spec.bakedSlot}.short", shortRes!!)
            fullRes
        }
        assertEquals(
            "bomChannelLabelResOrNull entries must be distinct",
            AvatarTextureSlots.BOM_CHANNELS.size,
            bomLabelResIds.toSet().size,
        )
        val dummyItem = InventoryItem(
            id = java.util.UUID(0L, 1L),
            parentId = java.util.UUID(0L, 2L),
            name = "Sample",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
        )
        for (assetType in listOf(49, 6, 13, 5, 0)) {
            val candidate = InventoryWardrobeCandidate(
                item = dummyItem,
                targetItemId = dummyItem.id,
                resolvedName = dummyItem.name,
                folderBreadcrumb = "Objects",
                wearableType = null,
                effectiveAssetType = assetType,
                isAlreadyWorn = false,
            )
            record("InventoryWardrobeCandidate.assetType.$assetType", candidate.typeBadgeLabelRes)
        }

        // :app enums with @StringRes properties
        MovementControlStyle.entries.forEach {
            record("MovementControlStyle.${it.name}.label", it.labelRes)
            record("MovementControlStyle.${it.name}.short", it.shortLabelRes)
        }
        JoystickHorizontalMode.entries.forEach { record("JoystickHorizontalMode.${it.name}", it.labelRes) }
        ThumbstickPlacement.entries.forEach {
            record("ThumbstickPlacement.${it.name}.label", it.labelRes)
            record("ThumbstickPlacement.${it.name}.short", it.shortLabelRes)
        }
        DoubleTapLandAction.entries.forEach {
            record("DoubleTapLandAction.${it.name}.label", it.labelRes)
            record("DoubleTapLandAction.${it.name}.short", it.shortLabelRes)
        }
        ActionCategory.entries.forEach { record("ActionCategory.${it.name}", it.labelRes) }
        WorldAction.entries.forEach { record("WorldAction.${it.name}", it.labelRes) }
        LeftStickMode.entries.forEach {
            record("LeftStickMode.${it.name}.label", it.labelRes)
            record("LeftStickMode.${it.name}.summary", it.summaryRes)
        }
        GamepadPreset.entries.forEach {
            record("GamepadPreset.${it.name}.label", it.labelRes)
            record("GamepadPreset.${it.name}.summary", it.summaryRes)
        }
        CornerProfile.entries.forEach { record("CornerProfile.${it.name}", it.labelRes) }
        DensityProfile.entries.forEach { record("DensityProfile.${it.name}", it.labelRes) }
        MotionProfile.entries.forEach { record("MotionProfile.${it.name}", it.labelRes) }
        ShadowPolicy.entries.forEach { record("ShadowPolicy.${it.name}", it.labelRes) }
        PaletteFamily.entries.forEach { record("PaletteFamily.${it.name}", it.labelRes) }
        AreaSearchBulkAction.entries.forEach { record("AreaSearchBulkAction.${it.name}", it.labelRes) }
        LayerManagerCategory.entries.forEach { record("LayerManagerCategory.${it.name}", it.labelRes) }
        BuildStudioTab.entries.forEach { record("BuildStudioTab.${it.name}", it.labelRes) }
        LegacyMappingOption.entries.forEach { record("LegacyMappingOption.${it.name}", it.labelRes) }
        LegacyShininessOption.entries.forEach { record("LegacyShininessOption.${it.name}", it.labelRes) }
        LegacyBumpinessOption.entries.forEach { record("LegacyBumpinessOption.${it.name}", it.labelRes) }
        GridSplashTab.entries.forEach { record("GridSplashTab.${it.name}", it.labelRes) }
        InventoryViewMode.entries.forEach { record("InventoryViewMode.${it.name}", it.labelRes) }
        RecentTimeWindow.entries.forEach { record("RecentTimeWindow.${it.name}", it.labelRes) }
        InventoryAssetFilter.entries.forEach { record("InventoryAssetFilter.${it.name}", it.labelRes) }
        NotificationFilterTab.entries.forEach { record("NotificationFilterTab.${it.name}", it.labelRes) }
        PhototoolsTab.entries.forEach { record("PhototoolsTab.${it.name}", it.labelRes) }
        ClassifiedCategory.entries.forEach { record("ClassifiedCategory.${it.name}", it.labelRes) }
        LocalChatRange.entries.forEach {
            record("LocalChatRange.${it.name}.short", it.shortLabelRes)
            record("LocalChatRange.${it.name}.placeholder", it.placeholderRes)
        }
        TouchCockpitTab.entries.forEach { record("TouchCockpitTab.${it.name}", it.labelRes) }
        UiAudioProfile.entries.forEach { record("UiAudioProfile.${it.name}", it.labelRes) }
        VSyncMode.entries.forEach {
            record("VSyncMode.${it.name}.label", it.labelRes)
            record("VSyncMode.${it.name}.short", it.shortLabelRes)
            record("VSyncMode.${it.name}.summary", it.summaryRes)
        }
        FrameRateCap.entries.forEach { record("FrameRateCap.${it.name}", it.labelRes()) }
        GraphicsPreset.entries.forEach {
            record("GraphicsPreset.${it.name}.label", it.labelRes)
            record("GraphicsPreset.${it.name}.short", it.shortLabelRes)
            record("GraphicsPreset.${it.name}.summary", it.summaryRes)
        }
        SnapshotFormat.entries.forEach { record("SnapshotFormat.${it.name}", it.labelRes) }
        SnapshotResolution.entries.forEach { record("SnapshotResolution.${it.name}", it.labelRes) }
        SnapshotFramingMode.entries.forEach { record("SnapshotFramingMode.${it.name}", it.labelRes) }
        SnapshotSource.entries.forEach { record("SnapshotSource.${it.name}", it.labelRes()) }
        VideoResolution.entries.forEach { record("VideoResolution.${it.name}", it.labelRes) }
        RenderEngineBackend.entries.forEach {
            record("RenderEngineBackend.${it.name}.display", it.displayNameRes)
            record("RenderEngineBackend.${it.name}.short", it.shortLabelRes)
        }
        FilamentGraphicsApi.entries.forEach {
            record("FilamentGraphicsApi.${it.name}.display", it.displayNameRes)
            record("FilamentGraphicsApi.${it.name}.short", it.shortLabelRes)
        }
        FilamentBackendApi.entries.forEach {
            record("FilamentBackendApi.${it.name}.label", it.labelRes)
            record("FilamentBackendApi.${it.name}.engine", it.engineLabelRes)
        }
        AntiAliasingMode.entries.forEach {
            record("AntiAliasingMode.${it.name}.label", it.labelRes)
            record("AntiAliasingMode.${it.name}.short", it.shortLabelRes)
        }
        SsaoQuality.entries.forEach {
            record("SsaoQuality.${it.name}.label", it.labelRes)
            record("SsaoQuality.${it.name}.short", it.shortLabelRes)
        }

        // All 10 built-in Quick Routines + all 30 built-in steps
        assertEquals(10, BuiltInRoutines.ALL.size)
        var totalBuiltInSteps = 0
        for (routine in BuiltInRoutines.ALL) {
            val nameRes = LocalizedQuickRoutines.nameResOrNull(routine.id)
            val summaryRes = LocalizedQuickRoutines.summaryResOrNull(routine.id)
            assertNotNull("Missing localized nameRes for built-in routine ${routine.id}", nameRes)
            assertNotNull("Missing localized summaryRes for built-in routine ${routine.id}", summaryRes)
            record("QuickRoutine.${routine.id}.name", nameRes!!)
            record("QuickRoutine.${routine.id}.summary", summaryRes!!)
            routine.steps.forEachIndexed { idx, step ->
                totalBuiltInSteps++
                val stepRes = LocalizedQuickRoutines.stepLabelResOrNull(routine.id, idx)
                assertNotNull("Missing localized stepLabelRes for ${routine.id}[$idx]", stepRes)
                record("QuickRoutine.${routine.id}.step[$idx]", stepRes!!)
                val byToolAndLabel = LocalizedQuickRoutines.builtInStepLabelResOrNull(step.toolName, step.label)
                assertNotNull("Missing builtInStepLabelResOrNull for ${step.toolName}/${step.label}", byToolAndLabel)
                assertTrue("Expected non-zero builtInStepLabelResOrNull", byToolAndLabel!! != 0)
            }
        }
        assertEquals(30, totalBuiltInSteps)
        assertNull(LocalizedQuickRoutines.nameResOrNull("custom_user_routine"))
        assertNull(LocalizedQuickRoutines.summaryResOrNull("custom_user_routine"))
        assertNull(LocalizedQuickRoutines.stepLabelResOrNull("custom_user_routine", 0))

        // All 12 AppFunctions error resources (11 strings + 1 plurals) + routine copy format string
        listOf(
            "app_functions_error_disabled" to R.string.app_functions_error_disabled,
            "app_functions_error_unknown_function" to R.string.app_functions_error_unknown_function,
            "app_functions_error_kill_switch_engaged" to R.string.app_functions_error_kill_switch_engaged,
            "app_functions_error_runner_uninitialized" to R.string.app_functions_error_runner_uninitialized,
            "app_functions_error_missing_routine_selector" to R.string.app_functions_error_missing_routine_selector,
            "app_functions_error_routine_not_found" to R.string.app_functions_error_routine_not_found,
            "app_functions_error_disallowed_routine_tool" to R.string.app_functions_error_disallowed_routine_tool,
            "app_functions_error_routine_cancelled" to R.plurals.app_functions_error_routine_cancelled,
            "app_functions_error_routine_failed" to R.string.app_functions_error_routine_failed,
            "app_functions_error_routine_already_running" to R.string.app_functions_error_routine_already_running,
            "app_functions_error_runtime_unavailable" to R.string.app_functions_error_runtime_unavailable,
            "app_functions_error_cancelled" to R.string.app_functions_error_cancelled,
            "app_functions_error_unexpected" to R.string.app_functions_error_unexpected,
            "automation_routine_copy_name" to R.string.automation_routine_copy_name,
        ).forEach { (k, id) -> record(k, id) }

        assertTrue("Expected hundreds of verified @StringRes mappings", checkedIds.size >= 400)
    }

    @Test
    fun viewerUiFormattingRoutesThroughLocaleFormattersWithoutUnlocalizedPatterns() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val privacyShieldFile = File(repoRoot, "media-audio/src/main/kotlin/app/linkpoint/viewer/PrivacyShield.kt")
        val worldSharedDir = File(repoRoot, "world/src/main/kotlin/app/linkpoint/viewer/world/shared")
        val parcelBudgetModelsFile = File(repoRoot, "core/src/main/kotlin/app/linkpoint/core/scene/ParcelBudgetModels.kt")
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())
        assertTrue("PrivacyShield.kt must exist: ${privacyShieldFile.path}", privacyShieldFile.isFile)
        assertTrue("world/shared directory must exist: ${worldSharedDir.path}", worldSharedDir.isDirectory)
        assertTrue("ParcelBudgetModels.kt must exist: ${parcelBudgetModelsFile.path}", parcelBudgetModelsFile.isFile)

        val forbiddenPatterns = listOf(
            "direct_float_format" to Regex(""""[^"\n]*%[+-]?\d*\.\d+f[^"\n]*"\s*\.format\s*\("""),
            "locale_us" to Regex("""\bLocale\.US\b"""),
            "locale_root" to Regex("""\bLocale\.ROOT\b"""),
            "date_time_of_pattern" to Regex("""\bDateTimeFormatter\.ofPattern\b"""),
        )

        // Explicit technical allowlist keyed by repo-relative path for ASCII tokens, test tags,
        // ISO codes, hex colors, MIME/URL matching, slash-command parsing, and CSV filename timestamps.
        val technicalAllowlist: Map<String, Set<String>> = mapOf(
            "core/src/main/kotlin/app/linkpoint/core/scene/ParcelBudgetModels.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/DestinationScreens.kt" to setOf("locale_root", "date_time_of_pattern"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/GroupDetailItems.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/GroupsChat.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryFilterSheet.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PeopleFriendsTab.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ProfileScreen.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/RootSubViewBarHost.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldScreenStateSyncEffects.kt" to setOf("locale_root"),
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/RecentPeopleScreen.kt" to setOf("locale_root"),
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/SocialAndRlvaUi.kt" to setOf("locale_root"),
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatSlashCommands.kt" to setOf("locale_root"),
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/CustomThemeStudioSection.kt" to setOf("locale_root"),
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/BomLayerManagerTab.kt" to setOf("locale_root"),
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/FavoriteWearablesTab.kt" to setOf("locale_root"),
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/OutfitColorMatcherUi.kt" to setOf("locale_root"),
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/WearableColorTintUi.kt" to setOf("locale_root"),
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ChatMenusAndVoiceCall.kt" to setOf("locale_root"),
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/GroupListSortFilter.kt" to setOf("locale_root"),
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/GroupNotificationRulesSheet.kt" to setOf("locale_root"),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/CombatSettingsDialog.kt" to setOf("locale_root"),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/MaterialEditorDialog.kt" to setOf("locale_root"),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/SharedMediaLogicAndProber.kt" to setOf("locale_root"),
            "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui/RadarFilterSortLogic.kt" to setOf("locale_root"),
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui/AssetUploadLogic.kt" to setOf("locale_root"),
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui/MerchantImContextLogic.kt" to setOf("locale_root"),
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui/OfflineCompanionHubLogic.kt" to setOf("locale_root"),
        )
        listOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldHudTopOverlay.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/VehicleCockpitOverlay.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/PlacesRegionTrackerTabContent.kt",
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ResidentVaultBackupSheets.kt",
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InventoryMediaPreviewSheet.kt",
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ParcelVenueProfileSheet.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/SoundStudioWaveform.kt",
            "world/src/main/kotlin/app/linkpoint/viewer/world/shared/RenderMetadataOverlayCollector.kt",
        ).forEach { migratedPath ->
            assertNull(
                "$migratedPath must remain migrated and never be in technicalAllowlist",
                technicalAllowlist[migratedPath],
            )
        }

        val scanFiles = buildList {
            addAll(UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs))
            add("media-audio/src/main/kotlin/app/linkpoint/viewer/PrivacyShield.kt" to privacyShieldFile)
            addAll(UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, listOf(worldSharedDir)))
            add("core/src/main/kotlin/app/linkpoint/core/scene/ParcelBudgetModels.kt" to parcelBudgetModelsFile)
        }

        val violations = mutableListOf<String>()
        val matchedAllowlistRules = mutableMapOf<String, MutableSet<String>>()
        for ((relative, file) in scanFiles) {
            if (file.name == "LocaleFormatters.kt") continue
            val allowedRules = technicalAllowlist[relative].orEmpty()
            val codeOnly = readKotlinSourceWithoutComments(file)
            for ((ruleName, regex) in forbiddenPatterns) {
                var match = regex.find(codeOnly)
                while (match != null) {
                    if (ruleName in allowedRules) {
                        matchedAllowlistRules.getOrPut(relative) { mutableSetOf() } += ruleName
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

        assertTrue(
            "Found unlocalized UI formatting calls bypassing LocaleFormatters. " +
                "Route user-facing decimals, currency, timestamps, and case-folding through LocaleFormatters / Locale.getDefault(). " +
                "Violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
        val staleAllowlistEntries = technicalAllowlist.entries.flatMap { (path, rules) ->
            val matched = matchedAllowlistRules[path].orEmpty()
            (rules - matched).map { "$path [$it]" }
        }.sorted()
        assertTrue(
            "Remove stale entries from viewerUiFormattingRoutesThroughLocaleFormattersWithoutUnlocalizedPatterns " +
                "technicalAllowlist once migrated: $staleAllowlistEntries",
            staleAllowlistEntries.isEmpty(),
        )
    }

    @Test
    fun chatTranslationLanguagePickerLocalizesAndSortsWithLocaleCollation() {
        assertEquals(59, SupportedTranslationLanguages.all.size)

        val locales = listOf(
            java.util.Locale.ENGLISH,
            java.util.Locale.FRENCH,
            java.util.Locale.GERMAN,
        )
        for (locale in locales) {
            val sorted = filterAndSortTranslationLanguages(query = "", locale = locale)
            assertEquals("Expected all 59 languages for $locale", 59, sorted.size)
            val collator = LocaleCollation.stringComparator(locale)
            val expectedOrder = sorted.sortedWith(
                Comparator { a, b ->
                    val cmp = collator.compare(a.localizedDisplayName(locale), b.localizedDisplayName(locale))
                    if (cmp != 0) cmp else a.code.compareTo(b.code)
                },
            )
            assertEquals("Languages must be collated with LocaleCollation for $locale", expectedOrder, sorted)
        }

        // Verify display names actually localize across locales (not stuck on hardcoded English)
        val germanEn = SupportedTranslationLanguages.displayNameFor("de", java.util.Locale.ENGLISH)
        val germanFr = SupportedTranslationLanguages.displayNameFor("de", java.util.Locale.FRENCH)
        val germanDe = SupportedTranslationLanguages.displayNameFor("de", java.util.Locale.GERMAN)
        assertEquals("German", germanEn)
        assertTrue(
            "Expected French localized name for 'de' (got '$germanFr')",
            germanFr.equals("allemand", ignoreCase = true),
        )
        assertTrue(
            "Expected German localized name for 'de' (got '$germanDe')",
            germanDe.equals("Deutsch", ignoreCase = true),
        )

        // Verify filtering matches both localized display name and BCP-47 code
        val frMatchesByName = filterAndSortTranslationLanguages(query = "allemand", locale = java.util.Locale.FRENCH)
        assertTrue("Expected 'de' when searching 'allemand' in French", frMatchesByName.any { it.code == "de" })
        val frMatchesByCode = filterAndSortTranslationLanguages(query = "ja", locale = java.util.Locale.FRENCH)
        assertTrue("Expected 'ja' when searching code 'ja' in French", frMatchesByCode.any { it.code == "ja" })

        // Verify offline packs keep downloaded models first while collating within each partition
        val offlineFr = filterAndSortOfflineLanguagePacks(
            query = "",
            downloadedModels = setOf("ja", "de"),
            locale = java.util.Locale.FRENCH,
        )
        assertEquals(59, offlineFr.size)
        assertEquals(setOf("de", "ja"), offlineFr.take(2).map { it.code }.toSet())
        assertEquals("de", offlineFr[0].code) // "allemand" < "japonais" in French collation
        assertEquals("ja", offlineFr[1].code)
    }

    @Test
    fun appKotlinSourcesDoNotUseManualEnglishPluralization() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val kotlinRoots = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)
        assertTrue("Manifest main Kotlin roots must not be empty", kotlinRoots.isNotEmpty())

        val violations = mutableListOf<String>()
        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, kotlinRoots)) {
            val source = readUtf8(file)
            violations += findManualEnglishPluralViolations(relative, source)
        }

        assertTrue(
            "Found manual English pluralization (`== 1` / `!= 1` string branches) across manifest src/main/kotlin roots. " +
                "Use Android <plurals> resources with UiText.PluralResource, pluralStringResource, or getQuantityString instead.\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun viewerUiDoesNotAssignHardcodedEnglishStateNotices() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())

        val stateViolations = mutableListOf<String>()
        val elvisViolations = mutableListOf<String>()
        val rawCoreResultFieldViolations = mutableListOf<String>()
        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)) {
            if (file.name.startsWith("Mcp")) continue
            val source = readUtf8(file)
            stateViolations += findHardcodedUiStateNoticeViolations(relative, source)
            elvisViolations += findHardcodedElvisFallbackViolations(relative, source)
            rawCoreResultFieldViolations += findRawCoreResultFieldReads(relative, source)
        }

        assertTrue(
            "Found hardcoded English UI state/error/status notices across manifest viewer/ui roots. " +
                "Move user-facing notices to strings_*.xml and use stringResource / getString / UiText.\n" +
                stateViolations.joinToString("\n"),
            stateViolations.isEmpty(),
        )
        assertTrue(
            "Found hardcoded English Elvis fallback literals (`?: \"...\"`) across manifest viewer/ui roots. " +
                "Move user-facing fallbacks to strings_*.xml and use stringResource / getString / UiText.\n" +
                elvisViolations.joinToString("\n"),
            elvisViolations.isEmpty(),
        )
        assertTrue(
            "Found viewer/ui reads of raw .message/.reason on typed :core result models. " +
                "Use formatLocalized() / toUiText() from LocalizedCoreMessages.kt instead.\n" +
                rawCoreResultFieldViolations.joinToString("\n"),
            rawCoreResultFieldViolations.isEmpty(),
        )
    }

    @Test
    fun voiceAndAudioControllersRespectAppLocaleAndAvoidHardcodedEnglishFallbacks() {
        val localeDefaultRegex = Regex("""\bLocale\.getDefault\s*\(""")
        val localeUsFormatRegex = Regex("""String\.format\s*\(\s*Locale\.US\b""")
        val fallbackBlockLiteralRegex = Regex("""\.(?:ifBlank|ifEmpty)\s*\{\s*"([^"\n$]+)"\s*\}""")
        val defaultLabelConstRegex = Regex("""\bDEFAULT_[A-Z0-9_]*LABEL\b[^=\n]*=\s*"([^"\n$]+)"""")
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val scannedDirs = UiSourceRootManifest.resolveViewerVoiceDirs(repoRoot) +
            UiSourceRootManifest.resolveViewerAudioDirs(repoRoot)
        assertTrue("Manifest viewer/voice and viewer/audio roots must not be empty", scannedDirs.isNotEmpty())
        val localeViolations = mutableListOf<String>()
        val fallbackViolations = mutableListOf<String>()

        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, scannedDirs)) {
            val rawSource = readUtf8(file)
            val codeOnly = stripKotlinCommentsPreservingLines(rawSource)

            var localeMatch = localeDefaultRegex.find(codeOnly)
            while (localeMatch != null) {
                var lineNumber = 1
                for (i in 0 until localeMatch.range.first) {
                    if (codeOnly[i] == '\n') lineNumber++
                }
                localeViolations += "$relative:$lineNumber: Locale.getDefault()"
                localeMatch = localeMatch.next()
            }

            var localeUsMatch = localeUsFormatRegex.find(codeOnly)
            while (localeUsMatch != null) {
                var lineNumber = 1
                for (i in 0 until localeUsMatch.range.first) {
                    if (codeOnly[i] == '\n') lineNumber++
                }
                localeViolations += "$relative:$lineNumber: String.format(Locale.US, ...)"
                localeUsMatch = localeUsMatch.next()
            }

            fallbackViolations += findHardcodedElvisFallbackViolations(relative, rawSource)

            var blockMatch = fallbackBlockLiteralRegex.find(codeOnly)
            while (blockMatch != null) {
                val literal = blockMatch.groupValues[1]
                if (literal.firstOrNull()?.isUpperCase() == true && isNonExemptEnglishLiteral(literal)) {
                    var lineNumber = 1
                    for (i in 0 until blockMatch.range.first) {
                        if (codeOnly[i] == '\n') lineNumber++
                    }
                    fallbackViolations += "$relative:$lineNumber: fallback literal \"$literal\""
                }
                blockMatch = blockMatch.next()
            }

            var constMatch = defaultLabelConstRegex.find(codeOnly)
            while (constMatch != null) {
                val literal = constMatch.groupValues[1]
                if (isNonExemptEnglishLiteral(literal)) {
                    var lineNumber = 1
                    for (i in 0 until constMatch.range.first) {
                        if (codeOnly[i] == '\n') lineNumber++
                    }
                    fallbackViolations += "$relative:$lineNumber: DEFAULT_*_LABEL = \"$literal\""
                }
                constMatch = constMatch.next()
            }
        }

        assertTrue(
            "Found forbidden Locale.getDefault() or String.format(Locale.US, ...) calls in viewer/voice or viewer/audio. " +
                "Use AppLocaleController.resolveEffectiveLocale / LocaleFormatters instead.\n" +
                localeViolations.joinToString("\n"),
            localeViolations.isEmpty(),
        )
        assertTrue(
            "Found hardcoded English fallback labels in viewer/voice or viewer/audio. " +
                "Resolve user-facing labels from strings*.xml via LocalizedContextProvider.\n" +
                fallbackViolations.joinToString("\n"),
            fallbackViolations.isEmpty(),
        )
    }
}
