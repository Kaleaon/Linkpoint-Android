#!/usr/bin/env python3
"""Unit tests for tools/ci/check_xml_localization_guardrails.py."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
SCRIPT_PATH = SCRIPT_DIR / "check_xml_localization_guardrails.py"
SORT_SCRIPT_PATH = SCRIPT_DIR / "sort_string_catalogs.py"
REPO_ROOT = SCRIPT_DIR.parents[1]

sys.path.insert(0, str(SCRIPT_DIR))
import check_xml_localization_guardrails as guard  # noqa: E402


def _write_minimal_valid_repo(root: Path) -> tuple[Path, Path]:
    """Create a valid 11-locale :app res tree and allowlist under root."""
    res_dir = root / "app/src/main/res"
    allowlist_path = root / "app/src/test/resources/localization/english_passthrough_allowlist.txt"
    allowlist_path.parent.mkdir(parents=True, exist_ok=True)
    allowlist_path.write_text(
        "[global]\n"
        "string:brush_size\n"
        "[values-fr]\n"
        "string:cognate_date\n",
        encoding="utf-8",
    )

    base_dir = res_dir / "values"
    base_dir.mkdir(parents=True, exist_ok=True)
    (base_dir / "strings.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<resources>\n"
        '    <string name="brush_size">%1$d px</string>\n'
        '    <string name="cognate_date">Date</string>\n'
        '    <string name="ease_in_unit">Ease-In (s)</string>\n'
        '    <string name="greeting">Hello %1$s</string>\n'
        '    <plurals name="items_count">\n'
        '        <item quantity="one">%1$s has %2$d item</item>\n'
        '        <item quantity="other">%1$s has %2$d items</item>\n'
        "    </plurals>\n"
        "</resources>\n",
        encoding="utf-8",
    )

    translations: dict[str, dict[str, str | dict[str, str]]] = {
        "values-es": {
            "brush_size": "%1$d px",
            "cognate_date": "Fecha",
            "ease_in_unit": "Entrada suave (s)",
            "greeting": "Hola %1$s",
            "plural": {
                "one": "%1$s tiene %2$d elemento",
                "many": "%1$s tiene %2$d elementos",
                "other": "%1$s tiene %2$d elementos",
            },
        },
        "values-pt-rBR": {
            "brush_size": "%1$d px",
            "cognate_date": "Data",
            "ease_in_unit": "Entrada suave (s)",
            "greeting": "Olá %1$s",
            "plural": {
                "one": "%1$s tem %2$d item",
                "many": "%1$s tem %2$d itens",
                "other": "%1$s tem %2$d itens",
            },
        },
        "values-fr": {
            "brush_size": "%1$d px",
            "cognate_date": "Date",
            "ease_in_unit": "Entrée douce (s)",
            "greeting": "Bonjour %1$s",
            "plural": {
                "one": "%1$s a %2$d élément",
                "many": "%1$s a %2$d éléments",
                "other": "%1$s a %2$d éléments",
            },
        },
        "values-de": {
            "brush_size": "%1$d px",
            "cognate_date": "Datum",
            "ease_in_unit": "Sanfter Einstieg (s)",
            "greeting": "Hallo %1$s",
            "plural": {
                "one": "%1$s hat %2$d Element",
                "other": "%1$s hat %2$d Elemente",
            },
        },
        "values-it": {
            "brush_size": "%1$d px",
            "cognate_date": "Data",
            "ease_in_unit": "Ingresso morbido (s)",
            "greeting": "Ciao %1$s",
            "plural": {
                "one": "%1$s ha %2$d elemento",
                "many": "%1$s ha %2$d elementi",
                "other": "%1$s ha %2$d elementi",
            },
        },
        "values-ru": {
            "brush_size": "%1$d px",
            "cognate_date": "Дата",
            "ease_in_unit": "Плавный вход (с)",
            "greeting": "Привет, %1$s",
            "plural": {
                "one": "У %1$s %2$d элемент",
                "few": "У %1$s %2$d элемента",
                "many": "У %1$s %2$d элементов",
                "other": "У %1$s %2$d элемента",
            },
        },
        "values-ja": {
            "brush_size": "%1$d px",
            "cognate_date": "日付",
            "ease_in_unit": "イーズイン (秒)",
            "greeting": "こんにちは %1$s",
            "plural": {"other": "%1$s には %2$d 個の項目があります"},
        },
        "values-ko": {
            "brush_size": "%1$d px",
            "cognate_date": "날짜",
            "ease_in_unit": "이지 인 (초)",
            "greeting": "안녕하세요 %1$s",
            "plural": {"other": "%1$s에 %2$d개 항목이 있습니다"},
        },
        "values-zh-rCN": {
            "brush_size": "%1$d px",
            "cognate_date": "日期",
            "ease_in_unit": "缓入 (秒)",
            "greeting": "你好 %1$s",
            "plural": {"other": "%1$s 有 %2$d 个项目"},
        },
        "values-ar": {
            "brush_size": "%1$d بكسل",
            "cognate_date": "التاريخ",
            "ease_in_unit": "دخول سلس (ث)",
            "greeting": "مرحباً %1$s",
            "plural": {
                "zero": "لدى %1$s عدد %2$d عنصر",
                "one": "لدى %1$s عنصر واحد (%2$d)",
                "two": "لدى %1$s عنصران (%2$d)",
                "few": "لدى %1$s %2$d عناصر",
                "many": "لدى %1$s %2$d عنصرًا",
                "other": "لدى %1$s %2$d عنصر",
            },
        },
    }

    for locale, quantities in guard.TIER1_LOCALES.items():
        loc_dir = res_dir / locale
        loc_dir.mkdir(parents=True, exist_ok=True)
        t = translations[locale]
        plural_map = t["plural"]
        assert isinstance(plural_map, dict)
        plural_items = "\n".join(
            f'        <item quantity="{q}">{plural_map[q]}</item>' for q in sorted(quantities)
        )
        (loc_dir / "strings.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<resources>\n"
            f'    <string name="brush_size">{t["brush_size"]}</string>\n'
            f'    <string name="cognate_date">{t["cognate_date"]}</string>\n'
            f'    <string name="ease_in_unit">{t["ease_in_unit"]}</string>\n'
            f'    <string name="greeting">{t["greeting"]}</string>\n'
            '    <plurals name="items_count">\n'
            f"{plural_items}\n"
            "    </plurals>\n"
            "</resources>\n",
            encoding="utf-8",
        )

    return res_dir, allowlist_path


_FILLER_BY_LOCALE: dict[str, str] = {
    "values-es": "Texto de prueba",
    "values-pt-rBR": "Texto de teste",
    "values-fr": "Texte de test",
    "values-de": "Testtext",
    "values-it": "Testo di prova",
    "values-ru": "Тестовый текст",
    "values-ja": "テスト文字列",
    "values-ko": "테스트 문자열",
    "values-zh-rCN": "测试文本",
    "values-ar": "نص تجريبي",
}


def _append_case_string(
    res_dir: Path,
    name: str,
    base_text: str,
    target_locale: str,
    target_text: str,
) -> None:
    """Append a synthetic string to values/ and all Tier-1 locale catalogs."""
    placeholders = guard.extract_placeholders(base_text)
    ph_suffix = " ".join(f"%{idx}${spec}" for idx, spec in sorted(placeholders.items()))
    sentence_count = max(1, guard.count_sentences(base_text))

    def _append(locale: str, text: str) -> None:
        xml_file = res_dir / locale / "strings.xml"
        updated = xml_file.read_text(encoding="utf-8").replace(
            "</resources>",
            f'    <string name="{name}">{text}</string>\n</resources>',
        )
        xml_file.write_text(updated, encoding="utf-8")

    _append("values", base_text)
    for locale in guard.TIER1_LOCALES:
        if locale == target_locale:
            _append(locale, target_text)
        else:
            filler = _FILLER_BY_LOCALE[locale]
            if ph_suffix:
                filler = f"{filler} {ph_suffix}"
            if sentence_count > 1:
                filler = ". ".join([filler] * sentence_count) + "."
            _append(locale, filler)


class CheckXmlLocalizationGuardrailsTest(unittest.TestCase):
    def _run(self, *args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(SCRIPT_PATH), *args],
            capture_output=True,
            text=True,
            check=False,
        )

    def test_valid_tier1_catalog_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_valid_repo(root)
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)
            self.assertIn("OK:", result.stdout)

    def test_rejects_unsorted_keys_via_sort_guardrail(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            base_xml = res_dir / "values/strings.xml"
            content = base_xml.read_text(encoding="utf-8").replace(
                "</resources>",
                '    <string name="aaa_unsorted">Unsorted</string>\n</resources>',
            )
            base_xml.write_text(content, encoding="utf-8")

            result = subprocess.run(
                [sys.executable, str(SORT_SCRIPT_PATH), "--check", "--res-dir", str(res_dir)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("aaa_unsorted", result.stderr)

    def test_rejects_missing_plural_placeholder(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            ar_xml = res_dir / "values-ar/strings.xml"
            updated = ar_xml.read_text(encoding="utf-8").replace(
                '<item quantity="zero">لدى %1$s عدد %2$d عنصر</item>',
                '<item quantity="zero">لدى %1$s عنصر</item>',
            )
            ar_xml.write_text(updated, encoding="utf-8")

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[placeholder_mismatch]", result.stderr)
            self.assertIn("values-ar/strings.xml:plurals:items_count[zero]", result.stderr)

    def test_rejects_literal_plural_suffix_in_base_string(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            base_xml = res_dir / "values/strings.xml"
            updated = base_xml.read_text(encoding="utf-8").replace(
                '<string name="greeting">Hello %1$s</string>',
                '<string name="greeting">Expected %1$s argument(s)</string>',
            )
            base_xml.write_text(updated, encoding="utf-8")

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[plural_suffix]", result.stderr)
            self.assertIn("values/strings.xml:string:greeting", result.stderr)

    def test_rejects_unallowlisted_english_passthrough(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            es_xml = res_dir / "values-es/strings.xml"
            updated = es_xml.read_text(encoding="utf-8").replace(
                '<string name="greeting">Hola %1$s</string>',
                '<string name="greeting">Hello %1$s</string>',
            )
            es_xml.write_text(updated, encoding="utf-8")

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[english_passthrough]", result.stderr)
            self.assertIn("values-es/strings.xml:string:greeting", result.stderr)

    def test_rejects_missing_target_script_in_non_latin_locale(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            ja_xml = res_dir / "values-ja/strings.xml"
            updated = ja_xml.read_text(encoding="utf-8").replace(
                '<string name="greeting">こんにちは %1$s</string>',
                '<string name="greeting">Konnichiwa %1$s</string>',
            )
            ja_xml.write_text(updated, encoding="utf-8")

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[missing_target_script]", result.stderr)
            self.assertIn("values-ja/strings.xml:string:greeting", result.stderr)

    def test_rejects_unknown_allowlist_section(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _, allowlist_path = _write_minimal_valid_repo(root)
            allowlist_path.write_text(
                allowlist_path.read_text(encoding="utf-8") + "[values-zz]\nstring:greeting\n",
                encoding="utf-8",
            )

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[allowlist_unknown_section]", result.stderr)

    def test_exempts_placeholder_and_punctuation_only_templates_from_passthrough(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            for locale_dir in [res_dir / "values", *(res_dir / loc for loc in guard.TIER1_LOCALES)]:
                xml_file = locale_dir / "strings.xml"
                template = "%1$s。%2$s" if locale_dir.name in ("values-ja", "values-zh-rCN") else "%1$s. %2$s"
                updated = xml_file.read_text(encoding="utf-8").replace(
                    "</resources>",
                    f'    <string name="pair_template">{template}</string>\n</resources>',
                )
                xml_file.write_text(updated, encoding="utf-8")

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_rejects_direct_split_catalog_open_in_app_tests(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_valid_repo(root)
            bad_test = root / "app/src/test/kotlin/app/linkpoint/viewer/ui/BadCatalogTest.kt"
            bad_test.parent.mkdir(parents=True, exist_ok=True)
            bad_test.write_text(
                "package app.linkpoint.viewer.ui\n"
                "import java.io.File\n"
                "class BadCatalogTest {\n"
                '    fun load() = File(File("app/src/main/res/values"), "strings_shell.xml").readText()\n'
                '    fun load2() = resolveAppFile("src/main/res/values/strings_world.xml").readText()\n'
                "}\n",
                encoding="utf-8",
            )

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[direct-split-catalog-open]", result.stderr)
            self.assertIn(
                "app/src/test/kotlin/app/linkpoint/viewer/ui/BadCatalogTest.kt:4",
                result.stderr,
            )
            self.assertIn(
                "app/src/test/kotlin/app/linkpoint/viewer/ui/BadCatalogTest.kt:5",
                result.stderr,
            )

    def test_allows_shared_helper_comments_and_synthetic_writes_in_app_tests(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_valid_repo(root)
            good_test = root / "app/src/test/kotlin/app/linkpoint/viewer/ui/GoodCatalogTest.kt"
            good_test.parent.mkdir(parents=True, exist_ok=True)
            good_test.write_text(
                "package app.linkpoint.viewer.ui\n"
                "class GoodCatalogTest {\n"
                "    // Loaded from values-de/strings_shell.xml\n"
                '    fun ok1(resDir: File) = resolveLocaleCatalogFile(resDir, "values", "strings_shell.xml").readText()\n'
                '    fun ok2() = resolveAppLocaleCatalogFile("src/main/res/values/strings_world.xml").readText()\n'
                '    fun ok3() = readAppLocaleCatalogText("src/main/res/values/strings_settings.xml")\n'
                '    fun ok4(tmpDir: File) = File(tmpDir, "strings_example.xml").writeText("<resources/>")\n'
                "}\n",
                encoding="utf-8",
            )
            helper_file = root / guard.SHARED_LOCALE_CATALOG_HELPER_REL_PATH
            helper_file.parent.mkdir(parents=True, exist_ok=True)
            helper_file.write_text(
                "package app.linkpoint.viewer\n"
                'fun helperTest(dir: File) = File(dir, "strings_shell.xml")\n',
                encoding="utf-8",
            )

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_rejects_dropped_sentence_in_multi_sentence_warning(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            base_xml = res_dir / "values/strings.xml"
            base_xml.write_text(
                base_xml.read_text(encoding="utf-8").replace(
                    "</resources>",
                    '    <string name="rotate_token_warning">Immediately invalidates the current Bearer token. '
                    "Connected MCP clients will need the new token to reconnect.</string>\n</resources>",
                ),
                encoding="utf-8",
            )
            valid_by_locale = {
                "values-es": "Invalida inmediatamente el token Bearer actual. Los clientes conectados necesitarán el nuevo token.",
                "values-pt-rBR": "Os clientes conectados do MCP precisarão do novo token para se reconectar.",
                "values-fr": "Invalide immédiatement le jeton Bearer actuel. Les clients connectés auront besoin du nouveau jeton.",
                "values-de": "Macht das aktuelle Bearer-Token sofort ungültig. Verbundene Clients benötigen das neue Token.",
                "values-it": "Invalida immediatamente il token Bearer attuale. I client connessi avranno bisogno del nuovo token.",
                "values-ru": "Немедленно аннулирует текущий Bearer-токен. Подключённым клиентам потребуется новый токен.",
                "values-ja": "現在のBearerトークンを即座に無効化します。接続されたクライアントは新しいトークンが必要です。",
                "values-ko": "현재 Bearer 토큰을 즉시 무효화합니다. 연결된 클라이언트는 새 토큰이 필요합니다.",
                "values-zh-rCN": "立即使当前 Bearer 令牌失效。已连接的客户端需要新令牌才能重新连接。",
                "values-ar": "يُبطل رمز Bearer الحالي فورًا. سيحتاج العملاء المتصلون إلى الرمز الجديد لإعادة الاتصال.",
            }
            for loc, val in valid_by_locale.items():
                loc_xml = res_dir / loc / "strings.xml"
                loc_xml.write_text(
                    loc_xml.read_text(encoding="utf-8").replace(
                        "</resources>",
                        f'    <string name="rotate_token_warning">{val}</string>\n</resources>',
                    ),
                    encoding="utf-8",
                )

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[truncated_translation]", result.stderr)
            self.assertIn("values-pt-rBR/strings.xml:string:rotate_token_warning", result.stderr)

    def test_rejects_short_long_prose_and_allows_concise_cjk_translations(self) -> None:
        base_long = (
            "Active during spatial voice when Push-to-Talk is enabled. "
            "Headset Button works in the background; Volume Down and Volume Up work in the foreground only, "
            "and the other volume button keeps normal system volume."
        )
        # Concise Japanese and Simplified Chinese full translations pass script-family ratio thresholds.
        self.assertIsNone(
            guard.find_truncation_reason(
                "values-ja",
                "social_voice_hardware_ptt_hint",
                base_long,
                "プッシュツートーク有効時の空間音声で使用されます。ヘッドセットボタンはバックグラウンドでも動作します。音量下と音量上はフォアグラウンドでのみ動作し、もう一方の音量ボタンは通常のシステム音量を維持します。",
            )
        )
        self.assertIsNone(
            guard.find_truncation_reason(
                "values-zh-rCN",
                "social_voice_hardware_ptt_hint",
                base_long,
                "启用按键通话时在空间语音中生效。耳机按键在后台也可用；音量减和音量加仅在前台生效，另一个音量键保持正常的系统音量控制。",
            )
        )
        # Stale shorter translations fail in both Latin and CJK locales.
        self.assertIsNotNone(
            guard.find_truncation_reason(
                "values-fr",
                "social_voice_hardware_ptt_hint",
                base_long,
                "Actif pendant la voix spatiale lorsque Pousser pour parler est activé. "
                "L\\'autre bouton de volume conserve le volume normal du système.",
            )
        )
        self.assertIsNotNone(
            guard.find_truncation_reason(
                "values-zh-rCN",
                "social_voice_hardware_ptt_hint",
                base_long,
                "启用按键通话时在空间语音中生效。另一个音量键保持正常的系统音量控制。",
            )
        )

    def test_sentence_counter_ignores_urls_decimals_ellipses_and_placeholders(self) -> None:
        self.assertEqual(
            guard.count_sentences("Connect to https://grid.example.com:8002/login via 127.0.0.1 for %1$s..."),
            1,
        )
        self.assertEqual(
            guard.count_sentences("Requires OpenGL ES 3.0+ (est. ~1.5 ms). Tap Retry to continue."),
            2,
        )
        self.assertEqual(
            guard.count_sentences("1. Uses scoped TLS only for *.lovense.club endpoints."),
            1,
        )
        self.assertEqual(
            guard.count_sentences("Wear Firestorm LSL Bridge or name the prim #Linkpoint LSL Bridge v1.0."),
            1,
        )

    def test_rejects_arabic_hallucinated_prefix_and_glossary_mistranslations(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            def append_string(locale: str, name: str, text: str) -> None:
                xml_file = res_dir / locale / "strings.xml"
                updated = xml_file.read_text(encoding="utf-8").replace(
                    "</resources>",
                    f'    <string name="{name}">{text}</string>\n</resources>',
                )
                xml_file.write_text(updated, encoding="utf-8")

            cases = [
                ("bad_ar_prefix", "Anti-aliasing modes require Filament PBR", "values-ar", "(أ) تتطلب أوضاع تنعيم الحواف محرك Filament PBR"),
                ("bad_ar_aa", "Anti-aliasing modes require Filament PBR", "values-ar", "وسائل مكافحة التأشيرات تتطلب محرك Filament PBR"),
                ("bad_ar_sim", "Waiting for simulator confirmation…", "values-ar", "في انتظار تأكيد المحفز…"),
                ("bad_ar_parcel", "You do not have permission to edit this parcel.", "values-ar", "ليس لديك إذن لتحرير هذا الطرد"),
                ("bad_ar_cache", "Deletes all cached files.", "values-ar", "تحذف جميع الملفات المخبأة."),
                ("bad_zh_uv", "Converting geometries and UVs to glTF", "values-zh-rCN", "将几何美图和紫外线转换为 glTF"),
                ("bad_ja_free_orbit", "Free Orbit", "values-ja", "無料の軌道"),
                ("bad_ko_free_orbit", "Free Orbit", "values-ko", "무료 궤도"),
                ("bad_fr_headroom", "Minimum Free Disk Space Headroom: %1$s", "values-fr", "Salle de tête d\\'espace disque libre minimum: %1$s"),
            ]
            for name, base_text, target_locale, bad_text in cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[arabic_hallucinated_alif_prefix]", result.stderr)
            self.assertIn("[glossary_jargon_mistranslation]", result.stderr)
            self.assertIn("[glossary_ar_domain_mistranslation]", result.stderr)
            self.assertIn("[glossary_free_or_headroom_mistranslation]", result.stderr)
            for name, _, target_locale, _ in cases:
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)

    def test_allows_valid_domain_terms_and_non_corrupt_contextual_uses(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            def append_string(locale: str, name: str, text: str) -> None:
                xml_file = res_dir / locale / "strings.xml"
                updated = xml_file.read_text(encoding="utf-8").replace(
                    "</resources>",
                    f'    <string name="{name}">{text}</string>\n</resources>',
                )
                xml_file.write_text(updated, encoding="utf-8")

            # Legitimate contextual uses that must NOT trigger false positives:
            # 1. Arabic "طرد" for "Eject ... on parcels"
            # 2. Arabic "مجاني" for "Free Upload" (cost-free, not free storage/orbit)
            # 3. Arabic "المخبأ" when English does not mention cache
            # 4. Chinese "紫外线" when English says ultraviolet (not UV coordinates)
            good_cases = [
                ("ar_eject_parcel", "Eject and freeze residents on parcels", "values-ar", "طرد وتجميد المقيمين في القطع"),
                ("ar_free_upload", "Free Upload", "values-ar", "رفع مجاني"),
                ("ar_secret_hideout", "Discover the secret hideout", "values-ar", "اكتشف المخبأ السري"),
                ("zh_ultraviolet", "Ambient ultraviolet intensity", "values-zh-rCN", "环境紫外线强度"),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_financial_balance_glossary_rejects_equilibrium_and_allows_non_financial(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            def append_string(locale: str, name: str, text: str) -> None:
                xml_file = res_dir / locale / "strings.xml"
                updated = xml_file.read_text(encoding="utf-8").replace(
                    "</resources>",
                    f'    <string name="{name}">{text}</string>\n</resources>',
                )
                xml_file.write_text(updated, encoding="utf-8")

            bad_cases = [
                ("bad_de_balance", "Insufficient balance: you need %1$s but have %2$s.", "values-de", "Unzureichendes Gleichgewicht: Sie benötigen %1$s, haben aber %2$s."),
                ("bad_es_balance", "Insufficient balance: short by L$ %1$s", "values-es", "Equilibrio insuficiente: faltan L$ %1$s"),
                ("bad_fr_balance", "Refresh Balance", "values-fr", "Restaurer l\\'équilibre"),
                ("bad_pt_balance", "Balance: %1$s", "values-pt-rBR", "Equilíbrio: %1$s"),
                ("bad_zh_balance", "Live balance &amp; session transfer log", "values-zh-rCN", "实时平衡与会话转账日志"),
                ("bad_ar_balance", "Insufficient balance: you need %1$s but have %2$s.", "values-ar", "توازن غير كاف: تحتاج إلى %1$s ولكن لديك %2$s."),
            ]
            for name, base_text, target_locale, bad_text in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[glossary_financial_balance_mistranslation]", result.stderr)
            for name, _, target_locale, _ in bad_cases:
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            good_cases = [
                ("ok_zh_white_balance", "White Balance", "values-zh-rCN", "白平衡"),
                ("ok_ar_white_balance", "White Balance", "values-ar", "توازن اللون الأبيض"),
                (
                    "ok_fr_sharpness_balance",
                    "Caps decoded texture size to balance sharpness and memory",
                    "values-fr",
                    "Limite la taille des textures pour équilibrer netteté et mémoire",
                ),
                (
                    "ok_zh_sharpness_balance",
                    "Caps decoded texture size to balance sharpness and memory",
                    "values-zh-rCN",
                    "限制纹理尺寸以平衡清晰度与内存占用",
                ),
                (
                    "ok_fr_vsync_balance",
                    "Dynamically balances frame latency and tearing prevention",
                    "values-fr",
                    "Équilibre dynamiquement latence et anti-déchirement",
                ),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_parcel_glossary_rejects_postal_packages_and_allows_land_terms(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            def append_string(locale: str, name: str, text: str) -> None:
                xml_file = res_dir / locale / "strings.xml"
                updated = xml_file.read_text(encoding="utf-8").replace(
                    "</resources>",
                    f'    <string name="{name}">{text}</string>\n</resources>',
                )
                xml_file.write_text(updated, encoding="utf-8")

            bad_cases = [
                ("bad_de_parcel_compound_suffix", "Loading parcel details…", "values-de", "Angaben zum Ladepaket …"),
                ("bad_de_parcel_compound_prefix", "Waiting for parcel data from the region…", "values-de", "Warten auf Paketdaten aus der Region…"),
                ("bad_ko_parcel", "Loading parcel details…", "values-ko", "선적 소포 세부사항…"),
                ("bad_ja_parcel", "Loading parcel details…", "values-ja", "積み荷の小包の細部…"),
                ("bad_zh_parcel", "Loading parcel details…", "values-zh-rCN", "正在装入包裹细节…"),
                ("bad_fr_parcel", "Loading parcel details…", "values-fr", "Chargement des détails du colis…"),
                ("bad_es_parcel", "Loading parcel details…", "values-es", "Cargando detalles del paquete…"),
                ("bad_pt_parcel_encomenda", "Loading parcel details…", "values-pt-rBR", "Carregando detalhes de encomendas…"),
                ("bad_pt_parcel_pacote", "You do not have permission to edit this parcel.", "values-pt-rBR", "Você não tem permissão para editar este pacote."),
            ]
            for name, base_text, target_locale, bad_text in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[glossary_parcel_mistranslation]", result.stderr)
            for name, _, target_locale, _ in bad_cases:
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            good_cases = [
                ("ok_de_parcel", "Loading parcel details…", "values-de", "Parzellendetails werden geladen…"),
                ("ok_ko_parcel", "Loading parcel details…", "values-ko", "구획 세부 정보 불러오는 중…"),
                ("ok_ja_parcel", "Loading parcel details…", "values-ja", "区画の詳細を読み込み中…"),
                ("ok_zh_parcel", "Loading parcel details…", "values-zh-rCN", "正在加载地块详情…"),
                ("ok_fr_parcel", "Loading parcel details…", "values-fr", "Chargement des détails de la parcelle…"),
                ("ok_es_parcel", "Loading parcel details…", "values-es", "Cargando detalles de la parcela…"),
                ("ok_pt_parcel", "Loading parcel details…", "values-pt-rBR", "Carregando detalhes da parcela…"),
                ("ok_de_parcel_packet", "Network packet rate for parcel updates", "values-de", "Netzwerk-Paketrate für Parzellenaktualisierungen"),
                ("ok_es_parcel_packet", "Network packet rate for parcel updates", "values-es", "Tasa de paquetes de red para actualizaciones de la parcela"),
                ("ok_pt_parcel_package", "Install package for parcel tools", "values-pt-rBR", "Instalar pacote para ferramentas da parcela"),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_second_life_domain_glossary_rules_and_arabic_diacritic_stripping(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            def append_string(locale: str, name: str, text: str) -> None:
                xml_file = res_dir / locale / "strings.xml"
                updated = xml_file.read_text(encoding="utf-8").replace(
                    "</resources>",
                    f'    <string name="{name}">{text}</string>\n</resources>',
                )
                xml_file.write_text(updated, encoding="utf-8")

            bad_cases = [
                ("bad_ar_bake_diacritic", "Baking appearance…", "values-ar", "جارٍ خَبز المظهر…", "glossary_bake_culinary_mistranslation"),
                ("bad_de_bake", "Baking appearance…", "values-de", "Aussehen wird gebacken…", "glossary_bake_culinary_mistranslation"),
                ("bad_es_bake", "Baking appearance…", "values-es", "Horneando apariencia…", "glossary_bake_culinary_mistranslation"),
                ("bad_fr_bake", "Baking appearance…", "values-fr", "Cuisson de l\\'apparence…", "glossary_bake_culinary_mistranslation"),
                ("bad_pt_bake_grid", "Requesting grid bake…", "values-pt-rBR", "Solicitando grelha de bolo…", "glossary_bake_culinary_mistranslation"),
                ("bad_zh_bake", "Requesting grid bake…", "values-zh-rCN", "正在请求网格烘烤…", "glossary_bake_culinary_mistranslation"),
                ("bad_ar_save_diacritic", "Save to Device", "values-ar", "أنقذْ الجهاز", "glossary_save_rescue_mistranslation"),
                ("bad_ar_saved_diacritic", "Clear saved passwords?", "values-ar", "مسح كلمات السر المُنقذة؟", "glossary_save_rescue_mistranslation"),
                ("bad_de_save", "Saving…", "values-de", "Rettung…", "glossary_save_rescue_mistranslation"),
                ("bad_es_save_wear", "Saving wearable…", "values-es", "Salvar el desgaste…", "glossary_save_rescue_mistranslation"),
                ("bad_de_wear", "Wear / Add", "values-de", "Abnutzung/Zufügen", "glossary_wear_abrasion_mistranslation"),
                ("bad_fr_wear", "Outfits, wear &amp; shape", "values-fr", "Combinaisons, usure et forme", "glossary_wear_abrasion_mistranslation"),
                ("bad_ja_wear", "Wear / Add", "values-ja", "摩耗/加えて下さい", "glossary_wear_abrasion_mistranslation"),
                ("bad_pt_wear", "New Wearable Name", "values-pt-rBR", "Novo nome de desgaste", "glossary_wear_abrasion_mistranslation"),
                ("bad_zh_wear", "No worn wearables or attachments found.", "values-zh-rCN", "未找到已磨损的可穿戴物或附件。", "glossary_wear_abrasion_mistranslation"),
                ("bad_es_grid", "Grid Access", "values-es", "Acceso a la parrilla", "glossary_grid_grill_mistranslation"),
                ("bad_pt_grid", "Grid", "values-pt-rBR", "Grelha", "glossary_grid_grill_mistranslation"),
                ("bad_ar_bio", "About Bio (Second Life · %1$s/511)", "values-ar", "بشأن البيولوجي (Second Life · %1$s/511)", "glossary_bio_biology_mistranslation"),
                ("bad_fr_bio", "First Life Bio (%1$s/254)", "values-fr", "Premier cycle biologique (%1$s/254)", "glossary_bio_biology_mistranslation"),
                ("bad_ko_bio", "First Life Bio (%1$s/254)", "values-ko", "첫번째 생활 생물 (%1$s/254)", "glossary_bio_biology_mistranslation"),
                ("bad_zh_bio", "First Life Bio (%1$s/254)", "values-zh-rCN", "第一生命生物(%1$s/254)", "glossary_bio_biology_mistranslation"),
                ("bad_ar_bloom", "Physically based PBR materials and bloom", "values-ar", "مواد PBR وزهرة", "glossary_bloom_flower_mistranslation"),
                ("bad_de_bloom", "Physically based PBR materials and bloom", "values-de", "PBR-Materialien und Blüte", "glossary_bloom_flower_mistranslation"),
                ("bad_es_bloom", "Physically based PBR materials and bloom", "values-es", "Materiales PBR y florecer", "glossary_bloom_flower_mistranslation"),
                ("bad_fr_bloom", "Bloom Strength", "values-fr", "Résistance à la floraison", "glossary_bloom_flower_mistranslation"),
                ("bad_ja_bloom", "Physically based PBR materials and bloom", "values-ja", "PBRマテリアルおよび花", "glossary_bloom_flower_mistranslation"),
                ("bad_pt_bloom", "Physically based PBR materials and bloom", "values-pt-rBR", "Materiais PBR e florescer", "glossary_bloom_flower_mistranslation"),
                ("bad_es_fly", "F fly", "values-es", "F mosca", "glossary_fly_insect_mistranslation"),
                ("bad_fr_fly", "F fly", "values-fr", "F mouche", "glossary_fly_insect_mistranslation"),
                ("bad_pt_fly", "F fly", "values-pt-rBR", "F mosca", "glossary_fly_insect_mistranslation"),
                ("bad_ar_quote", "Encoding JPEG2000 &amp; requesting fee quote…", "values-ar", "ترميز JPEG2000 وطلب الاقتباس من الرسوم…", "glossary_quote_citation_mistranslation"),
                ("bad_de_quote", "Fee: Quote on upload", "values-de", "Gebühr: Zitat zum Upload", "glossary_quote_citation_mistranslation"),
                ("bad_fr_quote", "Fee: Quote on upload", "values-fr", "Frais : Citation lors du téléversement", "glossary_quote_citation_mistranslation"),
                ("bad_zh_quote", "Fee: Quote on upload", "values-zh-rCN", "费用：上传时引用", "glossary_quote_citation_mistranslation"),
            ]
            for name, base_text, target_locale, bad_text, _ in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            for name, _, target_locale, _, expected_category in bad_cases:
                self.assertIn(f"[{expected_category}]", result.stderr)
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)
            # Double-category strings hit both categories at once.
            self.assertIn(
                "[glossary_grid_grill_mistranslation] values-pt-rBR/strings.xml:string:bad_pt_bake_grid",
                result.stderr,
            )
            self.assertIn(
                "[glossary_wear_abrasion_mistranslation] values-es/strings.xml:string:bad_es_save_wear",
                result.stderr,
            )

        # Standard 3D graphics terms (烘焙, запекание, 굽기) and valid domain translations must pass.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            good_cases = [
                ("ok_zh_3d_bake", "Baking appearance…", "values-zh-rCN", "正在烘焙外观…"),
                ("ok_ru_3d_bake", "Baking appearance…", "values-ru", "Запекание внешности…"),
                ("ok_ko_3d_bake", "Baking appearance…", "values-ko", "외형 굽기 중…"),
                ("ok_ar_bake", "Baking appearance…", "values-ar", "جارٍ معالجة المظهر…"),
                ("ok_ar_save", "Save to Device", "values-ar", "حفظ على الجهاز"),
                ("ok_pt_grid_bake", "Requesting grid bake…", "values-pt-rBR", "Solicitando bake no grid…"),
                ("ok_de_wear", "Wear / Add", "values-de", "Anziehen / Hinzufügen"),
                ("ok_es_fly", "F fly", "values-es", "F volar"),
                ("ok_fr_bloom", "Bloom Strength", "values-fr", "Intensité du bloom"),
                ("ok_zh_quote", "Fee: Quote on upload", "values-zh-rCN", "费用：上传时报价"),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_maturity_bleed_contact_sheet_lovense_and_arrow_path_glossary_rules(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            bad_cases = [
                (
                    "enum_graphics_settings_tab_general",
                    "General",
                    "values-ko",
                    "전체 이용가 (G)",
                    "glossary_maturity_badge_bleed",
                ),
                (
                    "enum_parcel_admin_tab_general",
                    "General",
                    "values-ja",
                    "一般 (G)",
                    "glossary_maturity_badge_bleed",
                ),
                (
                    "enum_parcel_admin_tab_general_zh",
                    "General",
                    "values-zh-rCN",
                    "普通 (G)",
                    "glossary_maturity_badge_bleed",
                ),
                (
                    "contact_sheet_title",
                    "Contact Sheet",
                    "values-ar",
                    "لوحة الاتصال",
                    "glossary_contact_sheet_mistranslation",
                ),
                (
                    "settings_lovense_no_toys_yet_ar",
                    "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                    "values-ar",
                    'لم يتم اكتشاف أي ألعاب بعد. استخدم \\"ستينينغز\\" ← أجهزة Lovense اللمسية ← اكتشاف الألعاب (GetToys).',
                    "glossary_lovense_setup_mistranslation",
                ),
                (
                    "settings_lovense_no_toys_yet_ja",
                    "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                    "values-ja",
                    "未発見のおもちゃはありません。設定 → Lovenseハプティックス → おもちゃを発見 (GetToys)。",
                    "glossary_lovense_setup_mistranslation",
                ),
                (
                    "settings_lovense_no_toys_yet_zh",
                    "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                    "values-zh-rCN",
                    "尚未发现任何玩具。请使用设置 ^ Lovense Haptics → 发现玩具 (GetToys)。",
                    "glossary_arrow_path_corruption",
                ),
            ]
            for name, base_text, target_locale, bad_text, _ in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            for name, _, target_locale, _, expected_category in bad_cases:
                self.assertIn(f"[{expected_category}]", result.stderr)
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)

        # Positive cases: maturity-rated keys keep (G) / 전체 이용가, and fixed translations pass cleanly.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            good_cases = [
                ("enum_maturity_rating_general", "General", "values-ko", "전체 이용가 (G)"),
                ("enum_maturity_rating_general_ja", "General", "values-ja", "一般 (G)"),
                ("enum_maturity_rating_general_zh", "General", "values-zh-rCN", "普通 (G)"),
                ("enum_graphics_settings_tab_general", "General", "values-ko", "일반"),
                ("enum_parcel_admin_tab_general", "General", "values-ja", "一般"),
                ("enum_parcel_admin_tab_general_zh", "General", "values-zh-rCN", "通用"),
                ("contact_sheet_title", "Contact Sheet", "values-ar", "لوحة الصور المصغّرة"),
                (
                    "settings_lovense_no_toys_yet_ar",
                    "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                    "values-ar",
                    "لم يتم اكتشاف أي ألعاب بعد. استخدم الإعدادات ← أجهزة Lovense اللمسية ← اكتشاف الألعاب (GetToys).",
                ),
                (
                    "settings_lovense_no_toys_yet_ja",
                    "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                    "values-ja",
                    "おもちゃはまだ見つかっていません。設定 → Lovenseハプティックス → おもちゃを発見 (GetToys) を使用してください。",
                ),
                (
                    "settings_lovense_no_toys_yet_zh",
                    "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                    "values-zh-rCN",
                    "尚未发现任何玩具。请使用设置 → Lovense Haptics → 发现玩具 (GetToys)。",
                ),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_rejects_unbalanced_or_inverted_parentheses_and_allows_valid_clarifications(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            def append_string(locale: str, name: str, text: str) -> None:
                xml_file = res_dir / locale / "strings.xml"
                updated = xml_file.read_text(encoding="utf-8").replace(
                    "</resources>",
                    f'    <string name="{name}">{text}</string>\n</resources>',
                )
                xml_file.write_text(updated, encoding="utf-8")

            bad_cases = [
                ("bad_ar_inverted", "Contents (unavailable)", "values-ar", "المحتويات )غير متاحة("),
                ("bad_ar_unclosed", "Add Grid", "values-ar", "(أضف (غريد"),
                ("bad_es_missing_open", "Size (m)", "values-es", "Tamaño m)"),
                ("bad_es_inverted", "Preview (draft)", "values-es", ")text("),
            ]
            for name, base_text, target_locale, bad_text in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            ar_xml = res_dir / "values-ar/strings.xml"
            ar_xml.write_text(
                ar_xml.read_text(encoding="utf-8").replace(
                    '<item quantity="one">لدى %1$s عنصر واحد (%2$d)</item>',
                    '<item quantity="one">لدى %1$s عنصر (%2$d</item>',
                ),
                encoding="utf-8",
            )

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[unbalanced_parentheses]", result.stderr)
            for name, _, target_locale, _ in bad_cases:
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)
            self.assertIn("values-ar/strings.xml:plurals:items_count[one]", result.stderr)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            good_cases = [
                ("ok_ar_lod", "Mesh LOD Factor", "values-ar", "عامل تفاصيل الشبكة (LOD)"),
                ("ok_ar_pack", "~30 MB offline pack", "values-ar", "حزمة غير متصلة (~30 ميغابايت)"),
                ("ok_es_size", "Size (m)", "values-es", "Tamaño (m)"),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_rejects_arabic_insect_stem_for_bug_reports_and_joysticks(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            def append_string(locale: str, name: str, text: str) -> None:
                xml_file = res_dir / locale / "strings.xml"
                updated = xml_file.read_text(encoding="utf-8").replace(
                    "</resources>",
                    f'    <string name="{name}">{text}</string>\n</resources>',
                )
                xml_file.write_text(updated, encoding="utf-8")

            bad_cases = [
                ("bad_bug_1", "Send bug report", "تقرير حشرات"),
                ("bad_bug_2", "Diagnostics &amp; bug reports", "تقارير التشخيص عن الحشرات"),
                ("bad_bug_3", "No bug reports yet", "لا توجد تقارير حشرية بعد"),
                ("bad_joystick", "Virtual movement joystick", "حشرة فرح الحركة الافتراضية"),
            ]
            for name, base_text, bad_text in bad_cases:
                append_string("values", name, base_text)
                append_string("values-ar", name, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[glossary_jargon_mistranslation]", result.stderr)
            for name, _, _ in bad_cases:
                self.assertIn(f"values-ar/strings.xml:string:{name}", result.stderr)

    def test_valid_wear_catalog_and_allowlist_pass_alongside_app(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_valid_repo(root)
            wear_res_dir = root / "wear/src/main/res"
            wear_allowlist = root / "wear/src/test/resources/localization/english_passthrough_allowlist.txt"
            wear_allowlist.parent.mkdir(parents=True, exist_ok=True)
            wear_allowlist.write_text(
                "[global]\n"
                "string:wear_radar_distance_m\n"
                "[values-de]\n"
                "string:wear_presence_online\n",
                encoding="utf-8",
            )
            (wear_res_dir / "values").mkdir(parents=True, exist_ok=True)
            (wear_res_dir / "values/strings.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="wear_presence_online">Online</string>\n'
                '    <string name="wear_radar_distance_m">%1$d m</string>\n'
                '    <string name="wear_action_away">Away</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            wear_translations = {
                "values-es": ("En línea", "%1$d m", "Ausente"),
                "values-pt-rBR": ("Conectado", "%1$d m", "Ausente"),
                "values-fr": ("En ligne", "%1$d m", "Absent"),
                "values-de": ("Online", "%1$d m", "Abwesend"),
                "values-it": ("In linea", "%1$d m", "Assente"),
                "values-ru": ("В сети", "%1$d м", "Нет на месте"),
                "values-ja": ("オンライン", "%1$d m", "離席中"),
                "values-ko": ("온라인", "%1$d m", "자리 비움"),
                "values-zh-rCN": ("在线", "%1$d 米", "离开"),
                "values-ar": ("متصل", "%1$d م", "بعيد"),
            }
            for loc, (online, dist, away) in wear_translations.items():
                loc_dir = wear_res_dir / loc
                loc_dir.mkdir(parents=True, exist_ok=True)
                (loc_dir / "strings.xml").write_text(
                    '<?xml version="1.0" encoding="utf-8"?>\n'
                    "<resources>\n"
                    f'    <string name="wear_presence_online">{online}</string>\n'
                    f'    <string name="wear_radar_distance_m">{dist}</string>\n'
                    f'    <string name="wear_action_away">{away}</string>\n'
                    "</resources>\n",
                    encoding="utf-8",
                )

            result = self._run("--repo-root", str(root), "--require-tier1", "--require-wear")
            self.assertEqual(result.returncode, 0, msg=result.stderr)
            self.assertIn(":app=1", result.stdout)
            self.assertIn(":wear=1", result.stdout)

            # Unallowlisted English passthrough in wear/src/main/res fails.
            es_xml = wear_res_dir / "values-es/strings.xml"
            es_xml.write_text(
                es_xml.read_text(encoding="utf-8").replace("Ausente", "Away"),
                encoding="utf-8",
            )
            passthrough_res = self._run("--repo-root", str(root), "--require-tier1", "--require-wear")
            self.assertNotEqual(passthrough_res.returncode, 0)
            self.assertIn("[english_passthrough]", passthrough_res.stderr)
            self.assertIn("wear/src/main/res/values-es/strings.xml:string:wear_action_away", passthrough_res.stderr)

            # Restore es and break ja target script + base (s) + broken placeholder.
            es_xml.write_text(
                es_xml.read_text(encoding="utf-8").replace("Away", "Ausente"),
                encoding="utf-8",
            )
            ja_xml = wear_res_dir / "values-ja/strings.xml"
            ja_xml.write_text(
                ja_xml.read_text(encoding="utf-8").replace("離席中", "Risekichu"),
                encoding="utf-8",
            )
            script_res = self._run("--repo-root", str(root), "--require-tier1", "--require-wear")
            self.assertNotEqual(script_res.returncode, 0)
            self.assertIn("[missing_target_script]", script_res.stderr)
            self.assertIn("wear/src/main/res/values-ja/strings.xml:string:wear_action_away", script_res.stderr)

            # Restore ja and test malformed allowlist entry in wear allowlist.
            ja_xml.write_text(
                ja_xml.read_text(encoding="utf-8").replace("Risekichu", "離席中"),
                encoding="utf-8",
            )
            wear_allowlist.write_text(
                wear_allowlist.read_text(encoding="utf-8") + "malformed_without_prefix\n",
                encoding="utf-8",
            )
            malformed_res = self._run("--repo-root", str(root), "--require-tier1", "--require-wear")
            self.assertNotEqual(malformed_res.returncode, 0)
            self.assertIn("[allowlist_syntax]", malformed_res.stderr)

            # Restore allowlist and verify missing translatable string in :wear fails.
            wear_allowlist.write_text(
                "[global]\n"
                "string:wear_radar_distance_m\n"
                "[values-de]\n"
                "string:wear_presence_online\n",
                encoding="utf-8",
            )
            fr_xml = wear_res_dir / "values-fr/strings.xml"
            fr_xml.write_text(
                fr_xml.read_text(encoding="utf-8").replace(
                    '    <string name="wear_action_away">Absent</string>\n',
                    "",
                ),
                encoding="utf-8",
            )
            missing_wear_res = self._run("--repo-root", str(root), "--require-tier1", "--require-wear")
            self.assertNotEqual(missing_wear_res.returncode, 0)
            self.assertIn("[missing_string]", missing_wear_res.stderr)
            self.assertIn("wear/src/main/res/values-fr/strings.xml:string:wear_action_away", missing_wear_res.stderr)

    def test_rejects_missing_translatable_string(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            de_xml = res_dir / "values-de/strings.xml"
            de_xml.write_text(
                de_xml.read_text(encoding="utf-8").replace(
                    '    <string name="greeting">Hallo %1$s</string>\n',
                    "",
                ),
                encoding="utf-8",
            )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[missing_string]", result.stderr)
            self.assertIn("values-de/strings.xml:string:greeting", result.stderr)

    def test_rejects_missing_plural(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            ja_xml = res_dir / "values-ja/strings.xml"
            ja_xml.write_text(
                ja_xml.read_text(encoding="utf-8").replace(
                    '    <plurals name="items_count">\n'
                    '        <item quantity="other">%1$s には %2$d 個の項目があります</item>\n'
                    "    </plurals>\n",
                    "",
                ),
                encoding="utf-8",
            )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[missing_plural]", result.stderr)
            self.assertIn("values-ja/strings.xml:plurals:items_count", result.stderr)

    def test_exempts_non_translatable_string_from_missing_key_check(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            base_xml = res_dir / "values/strings.xml"
            base_xml.write_text(
                base_xml.read_text(encoding="utf-8").replace(
                    "</resources>",
                    '    <string name="non_translatable_token" translatable="false">TOKEN-42</string>\n</resources>',
                ),
                encoding="utf-8",
            )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_require_wear_fails_when_wear_res_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_valid_repo(root)
            result = self._run("--repo-root", str(root), "--require-tier1", "--require-wear")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[missing_catalog]", result.stderr)

    def test_rejects_fixed_plural_string_and_suppressed_countable_plural(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            for locale_xml in res_dir.glob("values-*/strings.xml"):
                locale_xml.unlink()
                locale_xml.parent.rmdir()
            base_xml = res_dir / "values/strings.xml"
            base_xml.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                '<resources xmlns:tools="http://schemas.android.com/tools">\n'
                '    <string name="brush_size">%1$d px</string>\n'
                '    <string name="cognate_date">Date</string>\n'
                '    <string name="ease_in_unit">Ease-In (s)</string>\n'
                '    <string name="greeting">Hello %1$s</string>\n'
                '    <string name="bad_fixed_frames">Saved %1$d frames</string>\n'
                '    <string name="bad_fixed_parts">Filter %1$d parts</string>\n'
                '    <string name="bad_fixed_angles">Ready (%1$d angles)</string>\n'
                '    <string name="bad_fixed_folders">Scanned %1$d of %2$d personal folders</string>\n'
                '    <string name="bad_fixed_demos">Moved %1$d skipped demos</string>\n'
                '    <string name="bad_fixed_avatars_plus">Crowd reaches %1$d+ avatars</string>\n'
                '    <string name="bad_fixed_contents">Saved %1$d contents</string>\n'
                '    <string name="bad_fixed_items">Restored %1$d items</string>\n'
                '    <string name="bad_fixed_uploads">Completed %1$d uploads</string>\n'
                '    <string name="bad_suppressed_prims" tools:ignore="PluralsCandidate">%1$d prims</string>\n'
                '    <string name="bad_suppressed_crowd" tools:ignore="PluralsCandidate">Crowd drops to %1$d or fewer avatars</string>\n'
                '    <string name="world_build_rez_studio_plan_failed_missing_asset_payload">%1$d prims · %2$d assets</string>\n'
                '    <plurals name="items_count">\n'
                '        <item quantity="one">%1$s has %2$d item</item>\n'
                '        <item quantity="other">%1$s has %2$d items</item>\n'
                "    </plurals>\n"
                "</resources>\n",
                encoding="utf-8",
            )
            result = self._run("--repo-root", str(root))
            self.assertNotEqual(result.returncode, 0)
            for key in (
                "bad_fixed_frames",
                "bad_fixed_parts",
                "bad_fixed_angles",
                "bad_fixed_folders",
                "bad_fixed_demos",
                "bad_fixed_avatars_plus",
                "bad_fixed_contents",
                "bad_fixed_items",
                "bad_fixed_uploads",
            ):
                self.assertIn(f"[fixed_plural_string] values/strings.xml:string:{key}", result.stderr)
            self.assertIn(
                "[suppressed_countable_plural] values/strings.xml:string:bad_suppressed_prims",
                result.stderr,
            )
            self.assertIn(
                "[suppressed_countable_plural] values/strings.xml:string:bad_suppressed_crowd",
                result.stderr,
            )
            self.assertNotIn("world_build_rez_studio_plan_failed_missing_asset_payload", result.stderr)

    def test_arabic_rtl_bidi_detector_unit(self) -> None:
        synthetic_bad = guard.find_arabic_rtl_bidi_violations(
            file_name="strings_synthetic.xml",
            localized_strings={
                "ascii_arrow": "أنت -> /%1$d",
                "unicode_arrow": "سحب التركيز A → B",
                "unisolated_linden": "تأكيد الرفع (L$%1$d)",
                "unisolated_bare_linden": "دفع L$",
                "unisolated_signed_linden": "تم بلوغ الحد اليومي (+L$ %1$d إضافي)",
                "unisolated_signed_placeholder_d": "+%1$d",
                "unisolated_signed_placeholder_s": "+%1$s",
                "unisolated_signed_digit": "+15 د",
                "unisolated_lrm_only_negative": "مثل 99 أو \u200e-420",
                "unbalanced_lri_only": "\u2066+2.00 m",
                "unisolated_ratio": "لديك الآن %1$d / %2$d ملحقًا",
                "unisolated_split_currency_ratio": "إنفاق اليوم: \u2066L$ %1$d\u2069 / \u2066L$ %2$d\u2069",
                "unisolated_dimension_literal": "عرض 3×2",
                "unisolated_dimension_placeholder": "%1$d × %2$d بكسل",
                "unisolated_endash_range": "الوقت (5–30 ثانية)",
                "unisolated_hyphen_date": "استخدم التنسيق 2026-11-05 19:30.",
                "unisolated_hyphen_uuid": "مثال: 00000000-0000-0000-0000-000000000000.",
                "unisolated_slash_command": "الاستخدام: /follow <اسم المقيم>",
                "unisolated_slash_placeholder": "أنت ← /%1$d",
                "unisolated_coord_tuple": "نقطة الهبوط: (%1$s, %2$s, %3$s)",
                "unisolated_arabic_comma_tuple": "الكاميرا (%1$d، %2$d، %3$d)",
            },
            localized_plurals={
                "unisolated_plural": {"other": "المطلوب L$%1$d"},
                "unisolated_ratio_plural": {"other": "%1$d / %2$d ملحق"},
            },
        )
        formatted = [v.format() for v in synthetic_bad]
        self.assertTrue(any("[unflipped_rtl_arrow]" in v and "string:ascii_arrow" in v for v in formatted))
        self.assertTrue(any("[unflipped_rtl_arrow]" in v and "string:unicode_arrow" in v for v in formatted))
        self.assertTrue(any("[unbalanced_rtl_bidi_isolate]" in v and "string:unbalanced_lri_only" in v for v in formatted))
        self.assertTrue(any("[unisolated_rtl_currency]" in v and "string:unisolated_linden" in v for v in formatted))
        self.assertTrue(
            any("[unisolated_rtl_currency]" in v and "string:unisolated_bare_linden" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_currency]" in v and "string:unisolated_signed_linden" in v for v in formatted)
        )
        self.assertTrue(
            any(
                "[unisolated_rtl_signed_number]" in v and "string:unisolated_signed_placeholder_d" in v
                for v in formatted
            )
        )
        self.assertTrue(
            any(
                "[unisolated_rtl_signed_number]" in v and "string:unisolated_signed_placeholder_s" in v
                for v in formatted
            )
        )
        self.assertTrue(
            any("[unisolated_rtl_signed_number]" in v and "string:unisolated_signed_digit" in v for v in formatted)
        )
        self.assertTrue(
            any(
                "[unisolated_rtl_signed_number]" in v and "string:unisolated_lrm_only_negative" in v
                for v in formatted
            )
        )
        self.assertTrue(
            any("[unisolated_rtl_signed_number]" in v and "string:unbalanced_lri_only" in v for v in formatted)
        )
        self.assertTrue(any("[unisolated_rtl_ratio]" in v and "string:unisolated_ratio" in v for v in formatted))
        self.assertTrue(
            any("[unisolated_rtl_ratio]" in v and "string:unisolated_split_currency_ratio" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_dimension]" in v and "string:unisolated_dimension_literal" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_dimension]" in v and "string:unisolated_dimension_placeholder" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_range]" in v and "string:unisolated_endash_range" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_range]" in v and "string:unisolated_hyphen_date" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_range]" in v and "string:unisolated_hyphen_uuid" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_slash_command]" in v and "string:unisolated_slash_command" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_slash_command]" in v and "string:unisolated_slash_placeholder" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_coordinate_tuple]" in v and "string:unisolated_coord_tuple" in v for v in formatted)
        )
        self.assertTrue(
            any(
                "[unisolated_rtl_coordinate_tuple]" in v and "string:unisolated_arabic_comma_tuple" in v
                for v in formatted
            )
        )
        self.assertTrue(
            any("[unisolated_rtl_currency]" in v and "plurals:unisolated_plural[other]" in v for v in formatted)
        )
        self.assertTrue(
            any("[unisolated_rtl_ratio]" in v and "plurals:unisolated_ratio_plural[other]" in v for v in formatted)
        )

        synthetic_good = guard.find_arabic_rtl_bidi_violations(
            file_name="strings_synthetic.xml",
            localized_strings={
                "flipped_arrow": "سحب التركيز A ← B",
                "flipped_outbound": "أنت ← \u2066/%1$d\u2069",
                "isolated_linden": "تأكيد الرفع (\u2066L$%1$d\u2069)",
                "isolated_bare_linden": "دفع \u2066L$\u2069",
                "isolated_signed_linden": "تم بلوغ الحد اليومي (\u2066+L$ %1$d\u2069 إضافي)",
                "isolated_signed_placeholder_d": "\u2066+%1$d\u2069",
                "isolated_signed_placeholder_s": "\u2066+%1$s\u2069",
                "isolated_signed_digit": "\u2066+15\u2069 د",
                "isolated_negative": "مثل 99 أو \u2066-420\u2069",
                "isolated_decimal": "\u2066+2.00 m\u2069",
                "isolated_ratio": "لديك الآن \u2066%1$d / %2$d\u2069 ملحقًا",
                "isolated_currency_ratio": "إنفاق اليوم: \u2066L$ %1$d / L$ %2$d\u2069",
                "isolated_dimension": "عرض \u20663×2\u2069 و\u2066%1$d × %2$d\u2069 بكسل",
                "isolated_range": "الوقت (\u20665–30\u2069 ثانية)",
                "isolated_date": "استخدم التنسيق \u20662026-11-05 19:30\u2069.",
                "isolated_uuid": "مثال: \u206600000000-0000-0000-0000-000000000000\u2069.",
                "isolated_slash_command": "الاستخدام: \u2066/follow\u2069 <اسم المقيم>",
                "isolated_coord_tuple": "نقطة الهبوط: \u2066(%1$s, %2$s, %3$s)\u2069",
                "isolated_arabic_comma_tuple": "الكاميرا \u2066(%1$d، %2$d، %3$d)\u2069",
                "prose_hyphenation": "منخفض-متوسط · Wi-Fi · Z-Up · الاسم (أ–ي)",
                "prose_parenthetical": "بعض الأصول مفقودة (%1$s، %2$s)",
                "unspaced_ratio": "إعدادات محفوظة (%1$d/%2$d)",
            },
            localized_plurals={
                "isolated_plural": {"other": "المطلوب \u2066L$%1$d\u2069"},
                "isolated_ratio_plural": {"other": "\u2066%1$d / %2$d\u2069 ملحق"},
            },
        )
        self.assertEqual(synthetic_good, [])

    def test_rejects_arabic_rtl_bidi_violations_in_app_and_wear_cli(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            _append_case_string(
                res_dir,
                name="bidi_arrow_bad",
                base_text="Pull A → B",
                target_locale="values-ar",
                target_text="سحب التركيز A → B",
            )
            _append_case_string(
                res_dir,
                name="bidi_ascii_arrow_bad",
                base_text="You -&gt; /%1$d",
                target_locale="values-ar",
                target_text="أنت -&gt; /%1$d",
            )
            _append_case_string(
                res_dir,
                name="bidi_currency_bad",
                base_text="Confirm Upload (L$%1$d)",
                target_locale="values-ar",
                target_text="تأكيد الرفع (L$%1$d)",
            )
            _append_case_string(
                res_dir,
                name="bidi_signed_bad",
                base_text="+15m",
                target_locale="values-ar",
                target_text="+15 د",
            )
            _append_case_string(
                res_dir,
                name="bidi_good",
                base_text="Confirm Upload (L$%1$d)",
                target_locale="values-ar",
                target_text="تأكيد الرفع (&#x2066;L$%1$d&#x2069;) ← &#x2066;+15&#x2069; د",
            )

            # Also inject an unisolated L$ into a values-ar plural item.
            ar_xml = res_dir / "values-ar/strings.xml"
            ar_xml.write_text(
                ar_xml.read_text(encoding="utf-8").replace(
                    '<item quantity="other">لدى %1$s %2$d عنصر</item>',
                    '<item quantity="other">لدى %1$s عدد L$%2$d عنصر</item>',
                ),
                encoding="utf-8",
            )

            # Add a minimal :wear catalog whose values-ar has an unisolated currency token.
            wear_res_dir = root / "wear/src/main/res"
            wear_allowlist = root / "wear/src/test/resources/localization/english_passthrough_allowlist.txt"
            wear_allowlist.parent.mkdir(parents=True, exist_ok=True)
            wear_allowlist.write_text("[global]\n", encoding="utf-8")
            (wear_res_dir / "values").mkdir(parents=True, exist_ok=True)
            (wear_res_dir / "values/strings.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="wear_fee">Fee L$%1$d</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            for locale in guard.TIER1_LOCALES:
                loc_dir = wear_res_dir / locale
                loc_dir.mkdir(parents=True, exist_ok=True)
                text = "الرسوم L$%1$d" if locale == "values-ar" else f"{_FILLER_BY_LOCALE[locale]} %1$d"
                (loc_dir / "strings.xml").write_text(
                    '<?xml version="1.0" encoding="utf-8"?>\n'
                    "<resources>\n"
                    f'    <string name="wear_fee">{text}</string>\n'
                    "</resources>\n",
                    encoding="utf-8",
                )

            result = self._run("--repo-root", str(root), "--require-tier1", "--require-wear")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[unflipped_rtl_arrow] values-ar/strings.xml:string:bidi_arrow_bad", result.stderr)
            self.assertIn("[unflipped_rtl_arrow] values-ar/strings.xml:string:bidi_ascii_arrow_bad", result.stderr)
            self.assertIn("[unisolated_rtl_currency] values-ar/strings.xml:string:bidi_currency_bad", result.stderr)
            self.assertIn("[unisolated_rtl_signed_number] values-ar/strings.xml:string:bidi_signed_bad", result.stderr)
            self.assertIn(
                "[unisolated_rtl_currency] values-ar/strings.xml:plurals:items_count[other]", result.stderr
            )
            self.assertIn(
                "[unisolated_rtl_currency] wear/src/main/res/values-ar/strings.xml:string:wear_fee",
                result.stderr,
            )
            self.assertNotIn("bidi_good", result.stderr)

            # Fix the :wear violation with LRI/PDI and verify :wear passes.
            wear_ar_xml = wear_res_dir / "values-ar/strings.xml"
            wear_ar_xml.write_text(
                wear_ar_xml.read_text(encoding="utf-8").replace(
                    "الرسوم L$%1$d",
                    "الرسوم &#x2066;L$%1$d&#x2069;",
                ),
                encoding="utf-8",
            )
            after_wear_fix = self._run("--repo-root", str(root), "--require-tier1", "--require-wear")
            self.assertNotEqual(after_wear_fix.returncode, 0)
            self.assertNotIn("wear/src/main/res/values-ar/strings.xml:string:wear_fee", after_wear_fix.stderr)

    def test_rejects_zh_cn_nmt_hallucinations_trailing_name_and_separator_corruption(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            bad_cases = [
                ("bad_zh_quoted_cs1", "Quoted Fee: %1$s  →  Remaining: %2$s", "values-zh-rCN", "引文使用过时参数coauthors (帮助) %1$s – 剩余: %2$s", "glossary_quote_citation_mistranslation"),
                ("bad_zh_quoting", "Quoting…", "values-zh-rCN", "引文为…", "glossary_quote_citation_mistranslation"),
                ("bad_zh_trailing_name", "Unmute Mic", "values-zh-rCN", "解密密克语Name", "zh_trailing_name_artifact"),
                ("bad_zh_sep_caret", "Enabled · %1$s · Cap %2$d/20", "values-zh-rCN", "已启用 ^ %1$s → Cap %2$d/20", "zh_separator_corruption"),
                ("bad_zh_sep_backslash", "XMB™ Cross Media · Grid Access", "values-zh-rCN", "XMBTM 跨媒体 \\ 网格访问", "zh_separator_corruption"),
                ("bad_zh_sasao", "Ambient Occlusion (SSAO)", "values-zh-rCN", "环境渗透(SASAO)", "glossary_zh_nmt_hallucination"),
                ("bad_zh_sorder", "Keystore Bearer token and rate limiting", "values-zh-rCN", "Keystore Bearer sorder 以及限制人均IP畜力率", "glossary_zh_nmt_hallucination"),
                ("bad_zh_hoptic", "Relays OwnerSay haptic commands", "values-zh-rCN", "转发所有者Say hoptic 命令", "glossary_zh_nmt_hallucination"),
                ("bad_zh_restract", "RestrainedLove API (RLVa) is disabled.", "values-zh-rCN", "restractLove API (RLVa) 默认禁用。", "glossary_zh_nmt_hallucination"),
                ("bad_zh_clubbbing", "Preset name (e.g. Clubbing, Photography)", "values-zh-rCN", "预设名称(如 Clubbbing, Photology)", "glossary_zh_nmt_hallucination"),
                ("bad_zh_meterial", "ModifyMaterialParams capability missing", "values-zh-rCN", "缺少MeterialParams能力", "glossary_zh_nmt_hallucination"),
                ("bad_zh_app_privated", "Store Caches in App-Private Storage", "values-zh-rCN", "在 App-Privated 存储中保存缓存", "glossary_zh_nmt_hallucination"),
                ("bad_zh_draw_district", "Store your current Draw Distance", "values-zh-rCN", "存储您的当前 Draw District", "glossary_zh_nmt_hallucination"),
                ("bad_zh_inter_world", "Delete In-World Object?", "values-zh-rCN", "删除 Inter- World 对象？", "glossary_zh_nmt_hallucination"),
                ("bad_zh_battery", "SSAO is paused while Battery Saver is active.", "values-zh-rCN", "SSAO 在电池自救器活动时被暂停。", "glossary_zh_nmt_hallucination"),
                ("bad_zh_derender", "Derender (Perm)", "values-zh-rCN", "德伦德(Perm)", "glossary_zh_nmt_hallucination"),
                ("bad_zh_tap_tape", "Tap to inspect group", "values-zh-rCN", "磁带检查组", "glossary_zh_nmt_hallucination"),
            ]
            for name, base_text, target_locale, bad_text, _ in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            for name, _, target_locale, _, expected_category in bad_cases:
                self.assertIn(f"[{expected_category}]", result.stderr)
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            good_cases = [
                ("ok_zh_quoted", "Quoted Fee: %1$s  →  Remaining: %2$s", "values-zh-rCN", "报价费用：%1$s  →  剩余：%2$s"),
                ("ok_zh_quoting", "Quoting…", "values-zh-rCN", "正在报价…"),
                ("ok_zh_base_ends_name", "Preset Name", "values-zh-rCN", "预设 Name"),
                ("ok_zh_escaped_quote_with_dot", '"Sale type: %1$s · "', "values-zh-rCN", '\\"销售类型：%1$s · \\"'),
                ("ok_zh_ssao", "Ambient Occlusion (SSAO)", "values-zh-rCN", "环境光遮蔽 (SSAO)"),
                ("ok_zh_tap", "Tap to inspect group", "values-zh-rCN", "点击查看群组"),
                ("ok_zh_cassette_non_tap", "Insert audio cassette", "values-zh-rCN", "插入音频磁带"),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_rejects_hallucinated_desktop_mnemonics_and_allows_maturity_and_unit_tags(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            bad_cases = [
                ("bad_zh_all", "All", "values-zh-rCN", "全部( A)"),
                ("bad_zh_group_everyone", "Group &amp; Everyone", "values-zh-rCN", "组( E)"),
                ("bad_zh_fullwidth", "Camera &amp; Hover", "values-zh-rCN", "相机高频（ H）"),
                ("bad_zh_trailing_space", "Refresh", "values-zh-rCN", "刷新(R )"),
                ("bad_ja_mnemonic", "All", "values-ja", "すべて( A)"),
            ]
            for name, base_text, target_locale, bad_text in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            zh_xml = res_dir / "values-zh-rCN/strings.xml"
            zh_xml.write_text(
                zh_xml.read_text(encoding="utf-8").replace(
                    '<item quantity="other">%1$s 有 %2$d 个项目</item>',
                    '<item quantity="other">%1$s 有 %2$d 个项目( A)</item>',
                ),
                encoding="utf-8",
            )

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[hallucinated_desktop_mnemonic]", result.stderr)
            for name, _, target_locale, _ in bad_cases:
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)
            self.assertIn("values-zh-rCN/strings.xml:plurals:items_count[other]", result.stderr)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            good_cases = [
                ("ok_zh_maturity_adult", "Adult", "values-zh-rCN", "成人 (A)"),
                ("ok_zh_maturity_general", "General (G)", "values-zh-rCN", "大众 (G)"),
                ("ok_zh_maturity_moderate", "Moderate", "values-zh-rCN", "适度 (M)"),
                ("ok_zh_unit_meter", "Grid units (m)", "values-zh-rCN", "单位 (m)"),
                ("ok_zh_clean_amp", "Group &amp; Everyone", "values-zh-rCN", "群组与所有人"),
                ("ok_ja_fullwidth_unit", "Size (m)", "values-ja", "サイズ（m）"),
                ("ok_base_has_spaced", "Example ( A)", "values-zh-rCN", "示例 ( A)"),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_tier1_shared_glossary_rules_and_marketplace_exemptions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            bad_cases = [
                (
                    "bad_ja_inventory_stock",
                    "Search all inventory…",
                    "values-ja",
                    "すべての在庫を検索…",
                    "glossary_inventory_stock_mistranslation",
                ),
                (
                    "bad_ja_inventories_plural",
                    "Returns objects to their owners\\' inventories.",
                    "values-ja",
                    "オブジェクトを所有者の在庫に戻します。",
                    "glossary_inventory_stock_mistranslation",
                ),
                (
                    "bad_ko_inventory_stock",
                    "Search all inventory…",
                    "values-ko",
                    "모든 재고를 검색…",
                    "glossary_inventory_stock_mistranslation",
                ),
                (
                    "bad_ko_rebake_oven",
                    "Rebake Region Navmesh",
                    "values-ko",
                    "리전 내비메시 다시 굽기",
                    "glossary_bake_culinary_mistranslation",
                ),
                (
                    "bad_ko_quote_citation",
                    "Quoted Fee: %1$s",
                    "values-ko",
                    "인용된 요금: %1$s",
                    "glossary_quote_citation_mistranslation",
                ),
                (
                    "bad_ko_from_prefix",
                    "From: %1$s",
                    "values-ko",
                    "부터: %1$s",
                    "glossary_ko_from_prefix_mistranslation",
                ),
                (
                    "bad_zh_unconditional_cs1",
                    "You\\'re on the latest version — v%1$s",
                    "values-zh-rCN",
                    "最新版本是V%1$s,请检查url=值 (帮助).",
                    "glossary_zh_nmt_hallucination",
                ),
                (
                    "bad_ar_controller_comptroller",
                    "Controller: L-Stick Move",
                    "values-ar",
                    "المراقب المالي: عصا اليسار للحركة",
                    "glossary_ar_domain_mistranslation",
                ),
                (
                    "bad_ar_broadcast_transmitter",
                    "Broadcast Region Notice Message",
                    "values-ar",
                    "جهاز إرسال",
                    "glossary_ar_domain_mistranslation",
                ),
            ]
            for name, base_text, target_locale, bad_text, _ in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            for name, _, target_locale, _, expected_category in bad_cases:
                self.assertIn(f"[{expected_category}]", result.stderr)
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)

            good_cases = [
                ("inventory_marketplace_sort_stock", "Inventory stock", "values-ja", "在庫"),
                ("inventory_marketplace_action_sync_stock", "Sync inventory stock", "values-ko", "재고 동기화"),
                ("ok_ja_inventory", "Search all inventory…", "values-ja", "すべてのインベントリを検索…"),
                ("ok_ko_inventory", "Search all inventory…", "values-ko", "모든 인벤토리 검색…"),
                ("ok_ko_rebake", "Rebake Region Navmesh", "values-ko", "리전 내비메시 리베이크"),
                ("ok_ko_quote_fee", "Quoted Fee: %1$s", "values-ko", "예상 수수료: %1$s"),
                ("ok_ko_from_sender", "From: %1$s", "values-ko", "보낸 사람: %1$s"),
                ("ok_zh_up_to_date", "You\\'re on the latest version — v%1$s", "values-zh-rCN", "您当前使用的是最新版本 — v%1$s"),
                ("ok_ar_controller", "Controller: L-Stick Move", "values-ar", "وحدة التحكم: عصا اليسار للحركة"),
                ("ok_ar_broadcast", "Broadcast Region Notice Message", "values-ar", "بث رسالة إشعار المنطقة"),
            ]
            for name, base_text, target_locale, good_text in good_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_protocol_jargon_denylist_flags_raw_capabilities_and_respects_allowlist(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            _append_case_string(
                res_dir,
                "bad_abuse_cap",
                "Uploads via SendUserReportWithScreenshot.",
                "values-es",
                "Sube capturas de forma segura.",
            )
            _append_case_string(
                res_dir,
                "bad_pbr_cap",
                "PBR unavailable (ModifyMaterialParams missing).",
                "values-es",
                "Edición PBR no disponible.",
            )
            _append_case_string(
                res_dir,
                "bad_wire_terms",
                "Exports LLSD XML and Schema v1 JSON using AES-GCM Keystore.",
                "values-es",
                "Exporta ajustes en formato compatible.",
            )
            _append_case_string(
                res_dir,
                "bad_plain_language_jargon",
                "Updated via EstateChangeInfo and ExtEnvironment; AISv3 or Android Keystore failed with ANR.",
                "values-es",
                "Error al guardar la configuración.",
            )

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[protocol_jargon]", result.stderr)
            self.assertIn("values/strings.xml:string:bad_abuse_cap", result.stderr)
            self.assertIn("SendUserReportWithScreenshot", result.stderr)
            self.assertIn("values/strings.xml:string:bad_pbr_cap", result.stderr)
            self.assertIn("ModifyMaterialParams", result.stderr)
            self.assertIn("values/strings.xml:string:bad_wire_terms", result.stderr)
            self.assertIn("values/strings.xml:string:bad_plain_language_jargon", result.stderr)
            self.assertIn("EstateChangeInfo", result.stderr)
            self.assertIn("ExtEnvironment", result.stderr)
            self.assertIn("AISv3", result.stderr)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            _append_case_string(
                res_dir,
                "diagnostics_udp_inbound_label",
                "UDP inbound",
                "values-es",
                "UDP entrante",
            )
            _append_case_string(
                res_dir,
                "technical_details_missing_capability",
                "Missing capability: %1$s",
                "values-es",
                "Capacidad faltante: %1$s",
            )
            _append_case_string(
                res_dir,
                "shell_dev_auto_capture_enabled_summary",
                "Enabled — records fatal crashes, native exits/ANRs, coroutine failures, and shader compile errors.",
                "values-es",
                "Habilitado: registra cierres fatales, salidas nativas/ANR, fallos de corrutinas y errores de compilación de shaders.",
            )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_rejects_arabic_doubled_dual_and_collapsed_plurals(self) -> None:
        # 1. Arabic doubled-dual suffix (عنصرانان / شاشتانان).
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            ar_xml = res_dir / "values-ar/strings.xml"
            ar_xml.write_text(
                ar_xml.read_text(encoding="utf-8").replace(
                    '<item quantity="two">لدى %1$s عنصران (%2$d)</item>',
                    '<item quantity="two">لدى %1$s %2$d عنصرانان</item>',
                ),
                encoding="utf-8",
            )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[arabic_doubled_dual]", result.stderr)
            self.assertIn("values-ar/strings.xml:plurals:items_count[two]", result.stderr)

        # 2. All-identical Arabic plural quantities.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            ar_xml = res_dir / "values-ar/strings.xml"
            ar_xml.write_text(
                ar_xml.read_text(encoding="utf-8")
                .replace('<item quantity="one">لدى %1$s عنصر واحد (%2$d)</item>', '<item quantity="one">لدى %1$s عدد %2$d عنصر</item>')
                .replace('<item quantity="two">لدى %1$s عنصران (%2$d)</item>', '<item quantity="two">لدى %1$s عدد %2$d عنصر</item>')
                .replace('<item quantity="few">لدى %1$s %2$d عناصر</item>', '<item quantity="few">لدى %1$s عدد %2$d عنصر</item>')
                .replace('<item quantity="many">لدى %1$s %2$d عنصرًا</item>', '<item quantity="many">لدى %1$s عدد %2$d عنصر</item>')
                .replace('<item quantity="other">لدى %1$s %2$d عنصر</item>', '<item quantity="other">لدى %1$s عدد %2$d عنصر</item>'),
                encoding="utf-8",
            )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[collapsed_arabic_plural]", result.stderr)
            self.assertIn("values-ar/strings.xml:plurals:items_count", result.stderr)

        # 3. Arabic dual quantity="two" matching zero/few/many/other.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            ar_xml = res_dir / "values-ar/strings.xml"
            ar_xml.write_text(
                ar_xml.read_text(encoding="utf-8").replace(
                    '<item quantity="two">لدى %1$s عنصران (%2$d)</item>',
                    '<item quantity="two">لدى %1$s %2$d عنصر</item>',
                ),
                encoding="utf-8",
            )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[collapsed_arabic_dual]", result.stderr)
            self.assertIn("values-ar/strings.xml:plurals:items_count[two]", result.stderr)

    def test_rejects_unallowlisted_european_one_equals_other_and_exempts_invariant_allowlist(self) -> None:
        # 1. Unallowlisted European one == other collapse fails CI.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            es_xml = res_dir / "values-es/strings.xml"
            es_xml.write_text(
                es_xml.read_text(encoding="utf-8").replace(
                    '<item quantity="one">%1$s tiene %2$d elemento</item>',
                    '<item quantity="one">%1$s tiene %2$d elementos</item>',
                ),
                encoding="utf-8",
            )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[collapsed_european_plural]", result.stderr)
            self.assertIn("values-es/strings.xml:plurals:items_count[one]", result.stderr)

        # 2. Explicitly allowlisted invariant European forms pass CI.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            invariant_plurals = {
                "settings_parcel_admin_highlight_selected_label": {
                    "values": {"one": "%1$d owner", "other": "%1$d owners"},
                    "values-de": {"one": "%1$d Eigentümer", "other": "%1$d Eigentümer"},
                    "values-es": {"one": "%1$d propietario", "many": "%1$d propietarios", "other": "%1$d propietarios"},
                    "values-fr": {"one": "%1$d propriétaire", "many": "%1$d propriétaires", "other": "%1$d propriétaires"},
                    "values-it": {"one": "%1$d proprietario", "many": "%1$d proprietari", "other": "%1$d proprietari"},
                    "values-pt-rBR": {"one": "%1$d proprietário", "many": "%1$d proprietários", "other": "%1$d proprietários"},
                    "values-ru": {"one": "%1$d владелец", "few": "%1$d владельца", "many": "%1$d владельцев", "other": "%1$d владельца"},
                    "values-ja": {"other": "%1$d 人の所有者"},
                    "values-ko": {"other": "소유자 %1$d명"},
                    "values-zh-rCN": {"other": "%1$d 位所有者"},
                    "values-ar": {
                        "zero": "%1$d مالك",
                        "one": "مالك واحد (%1$d)",
                        "two": "مالكان (%1$d)",
                        "few": "%1$d ملاك",
                        "many": "%1$d مالكًا",
                        "other": "%1$d مالك",
                    },
                },
                "shell_badge_unread_cd": {
                    "values": {"one": "%1$d unread", "other": "%1$d unread"},
                    "values-de": {"one": "%1$d ungelesen", "other": "%1$d ungelesen"},
                    "values-es": {"one": "%1$d sin leer", "many": "%1$d sin leer", "other": "%1$d sin leer"},
                    "values-fr": {"one": "%1$d non lu", "many": "%1$d non lus", "other": "%1$d non lus"},
                    "values-it": {"one": "%1$d non letto", "many": "%1$d non letti", "other": "%1$d non letti"},
                    "values-pt-rBR": {"one": "%1$d não lida", "many": "%1$d não lidas", "other": "%1$d não lidas"},
                    "values-ru": {"one": "%1$d непрочитанное", "few": "%1$d непрочитанных", "many": "%1$d непрочитанных", "other": "%1$d непрочитанных"},
                    "values-ja": {"other": "未読 %1$d 件"},
                    "values-ko": {"other": "읽지 않음 %1$d"},
                    "values-zh-rCN": {"other": "%1$d 条未读"},
                    "values-ar": {
                        "zero": "%1$d غير مقروء",
                        "one": "واحد غير مقروء (%1$d)",
                        "two": "اثنان غير مقروءين (%1$d)",
                        "few": "%1$d غير مقروءة",
                        "many": "%1$d غير مقروء",
                        "other": "%1$d غير مقروء",
                    },
                },
                "wear_nav_radar_count_summary": {
                    "values": {"one": "%1$d nearby", "other": "%1$d nearby"},
                    "values-de": {"one": "%1$d in der Nähe", "other": "%1$d in der Nähe"},
                    "values-es": {"one": "%1$d cerca", "many": "%1$d cerca", "other": "%1$d cerca"},
                    "values-fr": {"one": "%1$d à proximité", "many": "%1$d à proximité", "other": "%1$d à proximité"},
                    "values-it": {"one": "%1$d vicino", "many": "%1$d vicini", "other": "%1$d vicini"},
                    "values-pt-rBR": {"one": "%1$d por perto", "many": "%1$d por perto", "other": "%1$d por perto"},
                    "values-ru": {"one": "%1$d рядом", "few": "%1$d рядом", "many": "%1$d рядом", "other": "%1$d рядом"},
                    "values-ja": {"other": "近くに %1$d 人"},
                    "values-ko": {"other": "주변 %1$d명"},
                    "values-zh-rCN": {"other": "附近 %1$d 人"},
                    "values-ar": {
                        "zero": "%1$d قريب",
                        "one": "واحد قريب (%1$d)",
                        "two": "اثنان قريبان (%1$d)",
                        "few": "%1$d قريبون",
                        "many": "%1$d قريبًا",
                        "other": "%1$d قريب",
                    },
                },
            }
            for plural_name, by_locale in invariant_plurals.items():
                for locale, items in by_locale.items():
                    xml_file = res_dir / locale / "strings.xml"
                    block = "\n".join(
                        [f'    <plurals name="{plural_name}">']
                        + [f'        <item quantity="{q}">{txt}</item>' for q, txt in items.items()]
                        + ["    </plurals>"]
                    )
                    xml_file.write_text(
                        xml_file.read_text(encoding="utf-8").replace("</resources>", f"{block}\n</resources>"),
                        encoding="utf-8",
                    )
            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_default_multi_module_mode_validates_viewer_ui_components_plurals(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            app_res_dir, _ = _write_minimal_valid_repo(root)
            ui_res_dir = root / "viewer-ui-components/src/main/res"
            for xml_file in app_res_dir.rglob("strings.xml"):
                rel = xml_file.relative_to(app_res_dir)
                dest = ui_res_dir / rel
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_text(xml_file.read_text(encoding="utf-8"), encoding="utf-8")

            # Clean viewer-ui-components passes and is reported in module summary.
            ok_result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(ok_result.returncode, 0, msg=ok_result.stderr)
            self.assertIn(":viewer-ui-components=", ok_result.stdout)

            # Collapsed Arabic dual in viewer-ui-components fails CI.
            ui_ar_xml = ui_res_dir / "values-ar/strings.xml"
            ui_ar_xml.write_text(
                ui_ar_xml.read_text(encoding="utf-8").replace(
                    '<item quantity="two">لدى %1$s عنصران (%2$d)</item>',
                    '<item quantity="two">لدى %1$s %2$d عنصر</item>',
                ),
                encoding="utf-8",
            )
            bad_result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(bad_result.returncode, 0)
            self.assertIn("[collapsed_arabic_dual]", bad_result.stderr)
            self.assertIn(
                "viewer-ui-components/src/main/res/values-ar/strings.xml:plurals:items_count[two]",
                bad_result.stderr,
            )

    def test_new_nmt_glossary_rules_and_pt_br_activo_ban(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            bad_cases = [
                ("bad_ja_payusu", "paused", "values-ja", "パユース", "glossary_ja_nmt_hallucination"),
                (
                    "bad_ja_frame_passing",
                    "Paused to protect frame pacing",
                    "values-ja",
                    "フレームのパッシングを保護するため一時停止",
                    "glossary_ja_nmt_hallucination",
                ),
                (
                    "bad_es_comida_parada",
                    "Paused · Panic stop active",
                    "values-es",
                    "Pausa · Comida de parada de pánico",
                    "glossary_es_nmt_hallucination",
                ),
                (
                    "bad_ko_drops",
                    "If the connection drops, reconnect automatically",
                    "values-ko",
                    "연결 방울이 발생하면 자동으로 다시 연결합니다",
                    "glossary_ko_nmt_hallucination",
                ),
                (
                    "bad_ko_slow_wifi",
                    "Holds a low-latency Wi-Fi lock",
                    "values-ko",
                    "저속 Wi-Fi 잠금을 유지합니다",
                    "glossary_ko_nmt_hallucination",
                ),
                (
                    "bad_pt_gotas",
                    "Releases lock when idle in the background",
                    "values-pt-rBR",
                    "Reduz as gotas de fundo",
                    "glossary_pt_br_nmt_hallucination",
                ),
                (
                    "bad_ar_qatarat",
                    "Reduces background Wi-Fi drops",
                    "values-ar",
                    "يقلل قطرات المعلومات الأساسية",
                    "glossary_ar_nmt_hallucination",
                ),
                (
                    "bad_zh_dichangtai",
                    "Holds a low-latency Wi-Fi lock",
                    "values-zh-rCN",
                    "保持低常态的 Wi-Fi 锁",
                    "glossary_zh_nmt_hallucination",
                ),
                (
                    "bad_zh_rizhi",
                    "Linkpoint logs back in automatically",
                    "values-zh-rCN",
                    "Linkpoint 日志会自动返回您的位置",
                    "glossary_zh_nmt_hallucination",
                ),
                (
                    "bad_pt_activo",
                    "Active Role",
                    "values-pt-rBR",
                    "Papel Activo",
                    "glossary_pt_br_european_spelling",
                ),
            ]
            for name, base_text, target_locale, bad_text, _ in bad_cases:
                _append_case_string(res_dir, name, base_text, target_locale, bad_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            for name, _, target_locale, _, category in bad_cases:
                self.assertIn(f"[{category}]", result.stderr)
                self.assertIn(f"{target_locale}/strings.xml:string:{name}", result.stderr)

    def test_non_latin_english_ui_leak_detector_flags_leaks_and_allows_technical_tokens(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            _append_case_string(
                res_dir,
                "bad_ar_preview",
                "Live 3D Preview",
                "values-ar",
                "مباشرة 3D Preview",
            )
            _append_case_string(
                res_dir,
                "bad_ko_active",
                "Active Role Title",
                "values-ko",
                "Active 역할 제목",
            )
            _append_case_string(
                res_dir,
                "bad_ja_settings",
                "Enable it in Settings → Advanced &amp; Safety",
                "values-ja",
                "Settings → Advanced &amp; Safety で有効にします",
            )
            _append_case_string(
                res_dir,
                "bad_zh_copy",
                "Share with Group (Copy)",
                "values-zh-rCN",
                "与组共享( Copy)",
            )
            # Also verify feature-settings module is scanned by default multi-module mode.
            feature_res = root / "feature-settings/src/main/res"
            (feature_res / "values").mkdir(parents=True)
            (feature_res / "values-ko").mkdir(parents=True)
            (feature_res / "values/strings.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                '<resources>\n'
                '    <string name="feature_leak">Paused · Panic stop active</string>\n'
                '</resources>\n',
                encoding="utf-8",
            )
            (feature_res / "values-ko/strings.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                '<resources>\n'
                '    <string name="feature_leak">Paused · Panic 정지 활동</string>\n'
                '</resources>\n',
                encoding="utf-8",
            )

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("[non_latin_english_ui_leak]", result.stderr)
            self.assertIn("values-ar/strings.xml:string:bad_ar_preview", result.stderr)
            self.assertIn("values-ko/strings.xml:string:bad_ko_active", result.stderr)
            self.assertIn("values-ja/strings.xml:string:bad_ja_settings", result.stderr)
            self.assertIn("values-zh-rCN/strings.xml:string:bad_zh_copy", result.stderr)
            self.assertIn(
                "feature-settings/src/main/res/values-ko/strings.xml:string:feature_leak",
                result.stderr,
            )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, _ = _write_minimal_valid_repo(root)
            technical_ok_cases = [
                (
                    "ok_ar_tech",
                    "Linkpoint Wi-Fi GPU HTTP HTTPS URL 3D",
                    "values-ar",
                    "يستخدم Linkpoint اتصال Wi-Fi وبطاقة GPU عبر HTTP وHTTPS وURL للعرض 3D",
                ),
                (
                    "ok_ja_tech",
                    "TAA MSAA RLVa Lovense",
                    "values-ja",
                    "バッテリーセーバー有効時は TAA と MSAA と RLVa と Lovense を管理します",
                ),
                (
                    "ok_ko_tech",
                    "Second Life Marketplace Wi-Fi Linkpoint",
                    "values-ko",
                    "Second Life Marketplace와 Wi-Fi 및 Linkpoint 연결을 확인합니다",
                ),
                (
                    "ok_zh_tech",
                    "OpenGL ES Filament PBR Wi-Fi GPU",
                    "values-zh-rCN",
                    "使用 OpenGL ES 和 Filament PBR 以及 Wi-Fi 和 GPU 渲染",
                ),
            ]
            for name, base_text, target_locale, good_text in technical_ok_cases:
                _append_case_string(res_dir, name, base_text, target_locale, good_text)

            result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(result.returncode, 0, msg=result.stderr)

    def test_auto_discovers_decentralized_gradle_modules_from_settings(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write_minimal_valid_repo(root)
            (root / "settings.gradle.kts").write_text(
                'include(":app")\n'
                'include(":feature-custom-panel")\n',
                encoding="utf-8",
            )
            custom_res = root / "feature-custom-panel/src/main/res"
            (custom_res / "values").mkdir(parents=True, exist_ok=True)
            (custom_res / "values/strings.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="custom_panel_title">Custom Panel</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            for locale, text in {
                "values-es": "Panel personalizado",
                "values-pt-rBR": "Painel personalizado",
                "values-fr": "Panneau personnalisé",
                "values-de": "Benutzerdefiniertes Panel",
                "values-it": "Pannello personalizzato",
                "values-ru": "Пользовательская панель",
                "values-ja": "カスタムパネル",
                "values-ko": "사용자 지정 패널",
                "values-zh-rCN": "自定义面板",
                "values-ar": "لوحة مخصصة",
            }.items():
                (custom_res / locale).mkdir(parents=True, exist_ok=True)
                (custom_res / locale / "strings.xml").write_text(
                    '<?xml version="1.0" encoding="utf-8"?>\n'
                    "<resources>\n"
                    f'    <string name="custom_panel_title">{text}</string>\n'
                    "</resources>\n",
                    encoding="utf-8",
                )

            ok_result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertEqual(ok_result.returncode, 0, msg=ok_result.stderr)
            self.assertIn(":app=1", ok_result.stdout)
            self.assertIn(":feature-custom-panel=1", ok_result.stdout)

            # Introduce an unallowlisted English passthrough in the discovered module.
            (custom_res / "values-es/strings.xml").write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                "<resources>\n"
                '    <string name="custom_panel_title">Custom Panel</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            bad_result = self._run("--repo-root", str(root), "--require-tier1")
            self.assertNotEqual(bad_result.returncode, 0)
            self.assertIn(
                "feature-custom-panel/src/main/res/values-es/strings.xml:string:custom_panel_title",
                bad_result.stderr,
            )

    def test_flags_fixed_or_suppressed_textures_and_triangles_plurals(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            res_dir, allowlist_path = _write_minimal_valid_repo(root)
            base_xml = res_dir / "values/strings.xml"
            base_xml.write_text(
                '<?xml version="1.0" encoding="utf-8"?>\n'
                '<resources xmlns:tools="http://schemas.android.com/tools">\n'
                '    <string name="brush_size">%1$d px</string>\n'
                '    <string name="cognate_date">Date</string>\n'
                '    <string name="ease_in_unit">Ease-In (s)</string>\n'
                '    <string name="greeting">Hello %1$s</string>\n'
                '    <plurals name="items_count">\n'
                '        <item quantity="one">%1$s has %2$d item</item>\n'
                '        <item quantity="other">%1$s has %2$d items</item>\n'
                "    </plurals>\n"
                '    <string name="world_collada_export_cancelled_summary">COLLADA export cancelled (%1$d of %2$d textures downloaded).</string>\n'
                '    <string name="world_collada_export_interrupted_summary" tools:ignore="PluralsCandidate">Disconnected during COLLADA export (%1$d of %2$d textures downloaded).</string>\n'
                '    <string name="mesh_triangle_summary">Exported %1$d triangles.</string>\n'
                '    <string name="mesh_triangle_suppressed" tools:ignore="PluralsCandidate">Exported %1$d triangles.</string>\n'
                "</resources>\n",
                encoding="utf-8",
            )
            violations = guard.check_xml_localization(
                res_dir=res_dir,
                allowlist_path=allowlist_path,
                require_tier1=False,
            )
            by_loc = {v.location: v.category for v in violations}
            self.assertEqual(
                by_loc.get("values/strings.xml:string:world_collada_export_cancelled_summary"),
                "fixed_plural_string",
            )
            self.assertEqual(
                by_loc.get("values/strings.xml:string:world_collada_export_interrupted_summary"),
                "suppressed_countable_plural",
            )
            self.assertEqual(
                by_loc.get("values/strings.xml:string:mesh_triangle_summary"),
                "fixed_plural_string",
            )
            self.assertEqual(
                by_loc.get("values/strings.xml:string:mesh_triangle_suppressed"),
                "suppressed_countable_plural",
            )

    def test_passes_on_real_repository(self) -> None:
        result = self._run("--repo-root", str(REPO_ROOT), "--require-tier1", "--require-wear")
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        self.assertIn(":app=", result.stdout)
        self.assertIn(":viewer-ui-components=", result.stdout)
        self.assertIn(":wear=", result.stdout)
        self.assertIn(":feature-build-studio=", result.stdout)
        self.assertIn(":feature-world-tools=", result.stdout)
        self.assertIn(":feature-settings=", result.stdout)


if __name__ == "__main__":
    unittest.main()
