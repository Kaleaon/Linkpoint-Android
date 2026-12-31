#!/usr/bin/env python3
"""Fast pre-merge XML localization parity guardrail for :app and :wear Tier-1 catalogs.

Aligned with app/src/test/kotlin/app/linkpoint/viewer/ui/UiLocalizationCoverageTest.kt,
app/src/test/resources/localization/english_passthrough_allowlist.txt,
wear/src/test/kotlin/app/linkpoint/wear/WearLocalizationParityTest.kt, and
wear/src/test/resources/localization/english_passthrough_allowlist.txt using only
the Python 3 standard library.

Enforces regression classes across app/src/main/res/values*/strings*.xml and
wear/src/main/res/values*/strings*.xml:
  1. Positional placeholder parity, no unnumbered format specifiers, and CLDR plural
     quantity parity for translated <string> and <plurals> entries.
  2. No literal '(s)' plural suffixes in base English <string> resources
     (e.g. 'argument(s)', while keeping standalone unit symbols like 'Ease-In (s)' exempt).
  3. Compliance with module english_passthrough_allowlist.txt files
     (no unallowlisted English passthroughs, no malformed entries, and no unknown sections).
  4. Target-script presence in non-Latin Tier-1 locales (values-ar, values-ja,
     values-ko, values-ru, values-zh-rCN), respecting allowlist and 12h->24h time exemptions.
  5. Multi-sentence truncation detection (sentence-count parity and script-aware
     length-ratio thresholds) so dropped warning or recovery clauses fail CI.
  6. Missing-key parity across Tier-1 locales: every translatable base <string>
     and <plurals> entry must be present in every Tier-1 locale catalog
     (respecting translatable="false" exemptions).
  7. Arabic RTL BiDi safety in values-ar: no unflipped LTR arrows ('->' or '→')
     and balanced LRI/PDI (U+2066..U+2069) isolation around embedded L$ currency
     tokens and signed placeholders/numbers in <string> and <plurals> entries.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import sys
import unicodedata
import xml.etree.ElementTree as ET

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import strip_kotlin_comments as _strip_kotlin_comments  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_ALLOWLIST_REL_PATH = Path("app/src/test/resources/localization/english_passthrough_allowlist.txt")
DEFAULT_RES_REL_PATH = Path("app/src/main/res")
WEAR_ALLOWLIST_REL_PATH = Path("wear/src/test/resources/localization/english_passthrough_allowlist.txt")
WEAR_RES_REL_PATH = Path("wear/src/main/res")
DEFAULT_APP_TEST_REL_PATH = Path("app/src/test")
SHARED_LOCALE_CATALOG_HELPER_REL_PATH = (
    "app/src/test/kotlin/app/linkpoint/viewer/ImportBuildGuardrailModeTest.kt"
)
ALLOWLIST_ENTRY_RE = re.compile(
    r"^(?:string:[A-Za-z0-9_]+|plurals:[A-Za-z0-9_]+(?:\[(?:zero|one|two|few|many|other)\])?)$"
)

TIER1_LOCALES: dict[str, frozenset[str]] = {
    "values-es": frozenset({"one", "many", "other"}),
    "values-pt-rBR": frozenset({"one", "many", "other"}),
    "values-fr": frozenset({"one", "many", "other"}),
    "values-de": frozenset({"one", "other"}),
    "values-it": frozenset({"one", "many", "other"}),
    "values-ru": frozenset({"one", "few", "many", "other"}),
    "values-ja": frozenset({"other"}),
    "values-ko": frozenset({"other"}),
    "values-zh-rCN": frozenset({"other"}),
    "values-ar": frozenset({"zero", "one", "two", "few", "many", "other"}),
}

TARGET_SCRIPT_REGEX_BY_LOCALE: dict[str, re.Pattern[str]] = {
    "values-ar": re.compile(r"[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF]"),
    "values-ja": re.compile(r"[\u3040-\u309F\u30A0-\u30FF\u4E00-\u9FFF]"),
    "values-ko": re.compile(r"[\uAC00-\uD7AF\u1100-\u11FF\u3130-\u318F]"),
    "values-ru": re.compile(r"[\u0400-\u04FF]"),
    "values-zh-rCN": re.compile(r"[\u4E00-\u9FFF]"),
}

# Script-family minimum clean character length ratio for long multi-sentence strings (>= 120 chars).
LONG_PROSE_MIN_RATIO_BY_LOCALE: dict[str, float] = {
    "values-es": 0.70,
    "values-pt-rBR": 0.70,
    "values-fr": 0.70,
    "values-de": 0.70,
    "values-it": 0.70,
    "values-ru": 0.70,
    "values-ar": 0.55,
    "values-ja": 0.30,
    "values-ko": 0.30,
    "values-zh-rCN": 0.20,
}

# Genuine single-sentence idioms where a two-sentence English string is idiomatically
# rendered as a single complete sentence in a specific locale without dropping meaning.
SINGLE_SENTENCE_IDIOM_ALLOWLIST: dict[str, frozenset[str]] = {
    "values-es": frozenset({"error_recovery_reconnecting"}),
    "values-pt-rBR": frozenset({"error_recovery_reconnecting"}),
}

# Regexes intentionally kept 1:1 with UiLocalizationCoverageTest.kt.
UNNUMBERED_FORMAT_RE = re.compile(r"(?<!%)%(?!%|\d+\$)[sdfoxegacSDX]")
POSITIONAL_FORMAT_RE = re.compile(
    r"(?<!%)%(\d+)\$(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?([sdfoxegacSDX])"
)
FORMAT_PLACEHOLDER_STRIP_RE = re.compile(
    r"%(?:\d+\$)?(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?[sdfoxegacSDX]|%%"
)
BASE_ASCII_LETTER_RE = re.compile(r"[A-Za-z]")
PLURAL_SUFFIX_RE = re.compile(r"\b[A-Za-z]+\(s\)")
TOOLS_IGNORE_ATTR = "{http://schemas.android.com/tools}ignore"
COUNTABLE_NOUN_RE = re.compile(
    r"%\d+\$[ds]\s+(?:[A-Za-z]+\s+){0,2}"
    r"(?:angles?|assets?|bytes?|demos?|faces?|folders?|frames?|groups?|layers?|linksets?|"
    r"notices?|overrides?|parts?|prims?|seconds?|sliders?|slots?|steps?|swatch(?:es)?|wearables?)\b",
    re.IGNORECASE,
)
UNSUPPRESSED_INTEGER_COUNT_PLURAL_RE = re.compile(
    r"%\d+\$d\s+(?:[A-Za-z]+\s+){0,2}"
    r"(?:angles|assets|bytes|demos|faces|folders|frames|groups|layers|linksets|"
    r"notices|overrides|parts|prims|seconds|sliders|slots|steps|swatches|wearables)\b",
    re.IGNORECASE,
)
KNOWN_MULTI_COUNT_PLURAL_EXEMPTIONS: frozenset[str] = frozenset(
    {
        "world_build_rez_studio_plan_failed_missing_asset_payload",
        "world_lsl_preproc_diag_output_size_limit_exceeded",
        "world_oxp_backup_cancelled_summary",
        "world_oxp_backup_completed_summary",
        "world_oxp_backup_completed_with_skips",
        "world_oxp_backup_failed_downloads_detail",
        "world_oxp_backup_failed_summary",
        "world_oxp_backup_interrupted_summary",
        "world_oxp_backup_limit_exceeded_summary",
        "world_oxp_backup_summary_counts",
        "world_oxp_import_cancelled_summary",
        "world_oxp_import_completed_linked",
        "world_oxp_import_completed_unlinked",
        "world_oxp_import_confirm_fee_message",
        "world_oxp_import_interrupted_summary",
    }
)
PASSTHROUGH_WHITESPACE_RE = re.compile(r"[\s\u00A0]+")
TIME_12_HOUR_RE = re.compile(r"\b\d{1,2}:\d{2}\s*(?:AM|PM)\b", re.IGNORECASE)
TIME_24_HOUR_RE = re.compile(r"\b\d{1,2}:\d{2}\b")
SENTENCE_NUM_PREFIX_RE = re.compile(r"^\s*\d+\.\s+")
SENTENCE_URL_RE = re.compile(
    r"\b(?:https?|wss?|sl|secondlife)://[^\s]*?(?=[.!?。！？؟)]*(?:\s|$))",
    re.IGNORECASE,
)
SENTENCE_DOMAIN_RE = re.compile(
    r"(?:\*?\.|\b)(?:[a-z0-9-]+\.)+(?:com|org|net|io|dev|app|club|edu|gov|gg|me|info)\b",
    re.IGNORECASE,
)
SENTENCE_FILE_EXT_RE = re.compile(r"(?<!\w)\.[a-z0-9]{1,8}\b", re.IGNORECASE)
SENTENCE_IPV4_OR_DECIMAL_RE = re.compile(r"\b[vV]?\d+(?:\.\d+)+\b")
SENTENCE_ELLIPSIS_RE = re.compile(r"\.\.\.|…")
SENTENCE_ABBREV_RE = re.compile(
    r"\b(?:e\.g|i\.e|vs|etc|approx|est|min|max|sec|hr|hrs|no|L|R|Mr|Mrs|Ms|Dr|St)\.",
    re.IGNORECASE,
)
SENTENCE_QUOTED_SPAN_RE = re.compile(
    r"""(?:^|\s)(?:\\'|'|\\"|“|«)[^'"”»\n]{2,80}(?:\\'|'|\\"|”|»)(?=\s|$|[.,;:!?)])"""
)
SENTENCE_TERMINATOR_RE = re.compile(r"[.!?。！？؟]+")
SENTENCE_WORD_CHAR_RE = re.compile(r"[\w\u0600-\u06FF\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF]")
ARABIC_HALLUCINATED_ALIF_PREFIX_RE = re.compile(r"^\s*\(أ\)")
ARABIC_DIACRITICS_RE = re.compile(r"[\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED]+")
ARABIC_CURRENCY_TOKEN_RE = re.compile(r"[+-]?L\$(?:\s*(?:%\d+\$[sdfoxegac]|\d+))?")
ARABIC_SIGNED_PLACEHOLDER_RE = re.compile(r"(?<![A-Za-z0-9_$])[+-]%\d+\$(?:[.,0-9]+)?[sdfoxegac]")
ARABIC_SIGNED_DIGIT_TOKEN_RE = re.compile(r"(?<![A-Za-z0-9_$\d])[+-]\d+(?:\.\d+)?")
_ARABIC_NUM_ATOM = r"(?:%\d+\$(?:[.,0-9]+)?[sdfoxegac]|\d+(?:\.\d+)?)"
_ARABIC_STRICT_NUM_ATOM = r"(?:%\d+\$(?:[.,0-9]+)?[dfoxeg]|\d+(?:\.\d+)?)"
ARABIC_SPACED_SLASH_RATIO_RE = re.compile(
    rf"(?:L\$\s*)?{_ARABIC_NUM_ATOM}(?:[a-zA-Z%]{{1,3}})?(?:\s+/\s+(?:L\$\s*)?{_ARABIC_NUM_ATOM}(?:[a-zA-Z%]{{1,3}})?)+"
    rf"|\u2069\s+/\s+\u2066"
)
ARABIC_MULTIPLICATION_DIMENSION_RE = re.compile(rf"{_ARABIC_NUM_ATOM}(?:\s*×\s*{_ARABIC_NUM_ATOM})+")
ARABIC_NUMERIC_RANGE_RE = re.compile(
    rf"{_ARABIC_NUM_ATOM}(?:%%|[%xم])?(?:\s*–\s*{_ARABIC_NUM_ATOM}(?:%%|[%xم])?)+"
    rf"|(?<![A-Za-z0-9_])(?:{_ARABIC_NUM_ATOM}(?:-{_ARABIC_NUM_ATOM})+|[0-9a-fA-F]{{8}}-[0-9a-fA-F]{{4}}-[0-9a-fA-F]{{4}}-[0-9a-fA-F]{{4}}-[0-9a-fA-F]{{12}})(?![A-Za-z0-9_])"
)
ARABIC_SLASH_COMMAND_RE = re.compile(
    r"(?<![A-Za-z0-9_/:$)\u0600-\u06FF])/(?:[A-Za-z][A-Za-z0-9_-]*|%\d+\$[sdfoxegac])"
)
ARABIC_COORDINATE_TUPLE_RE = re.compile(
    rf"\(\s*{_ARABIC_NUM_ATOM}(?:\s*,\s*{_ARABIC_NUM_ATOM}){{1,3}}\s*\)"
    rf"|\(\s*{_ARABIC_NUM_ATOM}(?:\s*،\s*{_ARABIC_NUM_ATOM}){{2,3}}\s*\)"
    rf"|\(\s*{_ARABIC_STRICT_NUM_ATOM}\s*،\s*{_ARABIC_STRICT_NUM_ATOM}\s*\)"
)
BASE_LETTER_A_PREFIX_RE = re.compile(r"^\s*\([Aa]\)")
FREE_SPACE_OR_ORBIT_BASE_RE = re.compile(r"\bfree\s+(?:orbit|storage|disk|space)\b", re.IGNORECASE)
HEADROOM_BASE_RE = re.compile(r"\bheadroom\b", re.IGNORECASE)
ARABIC_EJECT_OR_KICK_BASE_RE = re.compile(r"\b(?:eject|kick)\w*\b", re.IGNORECASE)
FINANCIAL_BALANCE_BASE_RE = re.compile(r"\bbalances?\b", re.IGNORECASE)
NON_FINANCIAL_BALANCE_BASE_EXCLUDE_RE = re.compile(
    r"\b(?:white\s+balance|to\s+balance\b|dynamically\s+balances\b|balances?\s+(?:sharpness|frame\s+latency))",
    re.IGNORECASE,
)
PARCEL_BASE_RE = re.compile(r"\bparcels?\b", re.IGNORECASE)
PARCEL_PACKAGE_BASE_EXCLUDE_RE = re.compile(r"\b(?:packets?|packages?)\b", re.IGNORECASE)
BAKE_DOMAIN_BASE_RE = re.compile(r"\b(?:re-?)?bak(?:e|ed|es|ing)\b", re.IGNORECASE)
SAVE_DOMAIN_BASE_RE = re.compile(r"\bsav(?:e|ed|es|ing)\b", re.IGNORECASE)
WEAR_DOMAIN_BASE_RE = re.compile(r"\b(?:wear(?:s|ing|ables?)?|worn)\b", re.IGNORECASE)
GRID_DOMAIN_BASE_RE = re.compile(r"\bgrids?\b", re.IGNORECASE)
BIO_DOMAIN_BASE_RE = re.compile(r"\bbio\b", re.IGNORECASE)
BLOOM_DOMAIN_BASE_RE = re.compile(r"\bbloom\b", re.IGNORECASE)
FLY_DOMAIN_BASE_RE = re.compile(r"\bfly\b", re.IGNORECASE)
QUOTE_DOMAIN_BASE_RE = re.compile(r"\bquot(?:es?|ed|ing)\b", re.IGNORECASE)
ZH_TRAILING_NAME_ARTIFACT_RE = re.compile(r"Name\s*$")
ZH_BASE_SEPARATOR_RE = re.compile(r"[·→]")
ZH_CORRUPTED_SEPARATOR_RE = re.compile(r"""\^|\\(?!['"ntr@?u])""")
GENERAL_LABEL_BASE_RE = re.compile(r"\bgeneral\b", re.IGNORECASE)
MATURITY_KEY_EXCLUDE_RE = re.compile(r"(?:^|_)maturity(?:_|$)")
CONTACT_SHEET_BASE_RE = re.compile(r"\bcontact\s+sheets?\b", re.IGNORECASE)
SETTINGS_BASE_RE = re.compile(r"\bsettings\b", re.IGNORECASE)
NO_TOYS_DISCOVERED_BASE_RE = re.compile(r"\bno\s+toys\s+discovered\b", re.IGNORECASE)
ARROW_PATH_BASE_RE = re.compile(r"→")
DIRECT_OPEN_CALL_RE = re.compile(
    r"(?:\b(?:File|Paths\.get|Path\.of|resolveAppFile|readAppFile|readAppSource|readResFile|readResXml|read)\s*\(|\.\s*resolve\s*\()"
)
SPLIT_CATALOG_LITERAL_RE = re.compile(r"""["'][^"'\n]*strings_[A-Za-z0-9_]+\.xml["']""")
SYNTHETIC_WRITE_FOLLOWUP_RE = re.compile(r"""^\s*\.\s*(?:writeText|writeBytes|createNewFile)\s*\(""")


@dataclass(frozen=True)
class BaseStringEntry:
    translatable: bool
    formatted: bool
    text: str
    stripped_text: str
    has_ascii_letters: bool
    normalized_text: str
    placeholders: dict[int, str]


@dataclass(frozen=True)
class BasePluralEntry:
    translatable: bool
    item_texts: frozenset[str]
    normalized_item_texts: frozenset[str]
    other_text: str
    other_has_ascii_letters: bool
    placeholders: dict[int, str]


@dataclass(frozen=True)
class LocalizationViolation:
    category: str
    location: str
    detail: str

    def format(self) -> str:
        return f"[{self.category}] {self.location}: {self.detail}"


@dataclass(frozen=True)
class GlossaryRule:
    locale_dir_name: str
    category: str
    base_pattern: re.Pattern[str]
    banned_pattern: re.Pattern[str]
    base_exclude_pattern: re.Pattern[str] | None = None
    key_exclude_pattern: re.Pattern[str] | None = None


# Rules intentionally kept 1:1 with UiLocalizationCoverageTest.kt.
GLOSSARY_RULES: tuple[GlossaryRule, ...] = (
    # 3D & UI jargon mistranslations
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\banti-?aliasing\b", re.IGNORECASE),
        banned_pattern=re.compile(r"التأشيرات"),
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\b(?:UVs?|URIs?)\b", re.IGNORECASE),
        banned_pattern=re.compile(r"الأشعة فوق البنفسجية"),
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\bshaders?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"المظلات|خطأ مظل"),
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\bbug\s+reports?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"حشر"),
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\bjoysticks?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"حشر"),
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\bpaste\b", re.IGNORECASE),
        banned_pattern=re.compile(r"المعجنات"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\bgeometr(?:y|ies)\b", re.IGNORECASE),
        banned_pattern=re.compile(r"几何美图"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\bUVs?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"紫外线"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\brigs?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"钻机"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\banti-?aliasing\b", re.IGNORECASE),
        banned_pattern=re.compile(r"反变异"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_jargon_mistranslation",
        base_pattern=re.compile(r"\bshaders?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"遮蔽器"),
    ),
    # Free-of-charge & physical-room mistranslations for Free Orbit / free storage / Headroom
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=FREE_SPACE_OR_ORBIT_BASE_RE,
        banned_pattern=re.compile(r"مجاناً?|مجاني|مجانية"),
    ),
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=FREE_SPACE_OR_ORBIT_BASE_RE,
        banned_pattern=re.compile(r"\b(?:kostenlos\w*|gratis)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=HEADROOM_BASE_RE,
        banned_pattern=re.compile(r"\bHeadroom\b"),
    ),
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=FREE_SPACE_OR_ORBIT_BASE_RE,
        banned_pattern=re.compile(r"\b(?:gratuito|gratuita|gratis)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=HEADROOM_BASE_RE,
        banned_pattern=re.compile(r"\bSalón\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=FREE_SPACE_OR_ORBIT_BASE_RE,
        banned_pattern=re.compile(r"\bgratuit(?:e|s|es)?\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=HEADROOM_BASE_RE,
        banned_pattern=re.compile(r"\bSalle de tête\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-ja",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=FREE_SPACE_OR_ORBIT_BASE_RE,
        banned_pattern=re.compile(r"無料の|自由なディスク"),
    ),
    GlossaryRule(
        locale_dir_name="values-ja",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=HEADROOM_BASE_RE,
        banned_pattern=re.compile(r"ヘッドルーム"),
    ),
    GlossaryRule(
        locale_dir_name="values-ko",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=FREE_SPACE_OR_ORBIT_BASE_RE,
        banned_pattern=re.compile(r"무료"),
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=FREE_SPACE_OR_ORBIT_BASE_RE,
        banned_pattern=re.compile(r"\b(?:grátis|gratuito|gratuita)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=HEADROOM_BASE_RE,
        banned_pattern=re.compile(r"\bsala de comando\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=FREE_SPACE_OR_ORBIT_BASE_RE,
        banned_pattern=re.compile(r"免费(?:存储|磁盘|空间|轨道)|自由(?:存储|磁盘)"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_free_or_headroom_mistranslation",
        base_pattern=HEADROOM_BASE_RE,
        banned_pattern=re.compile(r"前厅"),
    ),
    # Arabic Second Life domain mistranslations (simulator, parcel, cache)
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_ar_domain_mistranslation",
        base_pattern=re.compile(r"\bsimulators?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"محفز|المحفز"),
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_ar_domain_mistranslation",
        base_pattern=re.compile(r"\bparcels?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"الطرد|الطرود"),
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_ar_domain_mistranslation",
        base_pattern=re.compile(r"\bparcels?\b", re.IGNORECASE),
        banned_pattern=re.compile(r"(?<!\S)طرد(?![\u0621-\u064A])"),
        base_exclude_pattern=ARABIC_EJECT_OR_KICK_BASE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_ar_domain_mistranslation",
        base_pattern=re.compile(r"\bcach(?:e|ed|ing)\b", re.IGNORECASE),
        banned_pattern=re.compile(r"مخبأ|المخبأ|المخبأة|مخبأة|مخبئ|المخابئ"),
    ),
    # Physical equilibrium mistranslations for financial account balance
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_financial_balance_mistranslation",
        base_pattern=FINANCIAL_BALANCE_BASE_RE,
        banned_pattern=re.compile(r"\bGleichgewicht\w*\b", re.IGNORECASE),
        base_exclude_pattern=NON_FINANCIAL_BALANCE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_financial_balance_mistranslation",
        base_pattern=FINANCIAL_BALANCE_BASE_RE,
        banned_pattern=re.compile(r"\bEquilibrio\w*\b", re.IGNORECASE),
        base_exclude_pattern=NON_FINANCIAL_BALANCE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_financial_balance_mistranslation",
        base_pattern=FINANCIAL_BALANCE_BASE_RE,
        banned_pattern=re.compile(r"(?<![A-Za-zÀ-ÖØ-öø-ÿ])[ÉEé]quilibre", re.IGNORECASE),
        base_exclude_pattern=NON_FINANCIAL_BALANCE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_financial_balance_mistranslation",
        base_pattern=FINANCIAL_BALANCE_BASE_RE,
        banned_pattern=re.compile(r"\bEquil[íÍi]brio\w*\b", re.IGNORECASE),
        base_exclude_pattern=NON_FINANCIAL_BALANCE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_financial_balance_mistranslation",
        base_pattern=FINANCIAL_BALANCE_BASE_RE,
        banned_pattern=re.compile(r"平衡"),
        base_exclude_pattern=NON_FINANCIAL_BALANCE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_financial_balance_mistranslation",
        base_pattern=FINANCIAL_BALANCE_BASE_RE,
        banned_pattern=re.compile(r"توازن"),
        base_exclude_pattern=NON_FINANCIAL_BALANCE_BASE_EXCLUDE_RE,
    ),
    # Postal-package mistranslations for Second Life land parcels across Tier-1 locales
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_parcel_mistranslation",
        base_pattern=PARCEL_BASE_RE,
        banned_pattern=re.compile(r"paket|päckchen", re.IGNORECASE),
        base_exclude_pattern=PARCEL_PACKAGE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-ko",
        category="glossary_parcel_mistranslation",
        base_pattern=PARCEL_BASE_RE,
        banned_pattern=re.compile(r"소포|택배|꾸러미"),
        base_exclude_pattern=PARCEL_PACKAGE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-ja",
        category="glossary_parcel_mistranslation",
        base_pattern=PARCEL_BASE_RE,
        banned_pattern=re.compile(r"小包|宅配"),
        base_exclude_pattern=PARCEL_PACKAGE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_parcel_mistranslation",
        base_pattern=PARCEL_BASE_RE,
        banned_pattern=re.compile(r"包裹|邮包"),
        base_exclude_pattern=PARCEL_PACKAGE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_parcel_mistranslation",
        base_pattern=PARCEL_BASE_RE,
        banned_pattern=re.compile(r"\b(?:colis|paquets?)\b", re.IGNORECASE),
        base_exclude_pattern=PARCEL_PACKAGE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_parcel_mistranslation",
        base_pattern=PARCEL_BASE_RE,
        banned_pattern=re.compile(r"\b(?:paquetes?|encomiendas?)\b", re.IGNORECASE),
        base_exclude_pattern=PARCEL_PACKAGE_BASE_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_parcel_mistranslation",
        base_pattern=PARCEL_BASE_RE,
        banned_pattern=re.compile(r"\b(?:encomendas?|pacotes?)\b", re.IGNORECASE),
        base_exclude_pattern=PARCEL_PACKAGE_BASE_EXCLUDE_RE,
    ),
    # Second Life domain mistranslations: culinary bake (standard 3D terms 烘焙/запекание/굽기 remain allowed)
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_bake_culinary_mistranslation",
        base_pattern=BAKE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"خبز|مخبوز|مخبز"),
    ),
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_bake_culinary_mistranslation",
        base_pattern=BAKE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:backen|gebacken\w*)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_bake_culinary_mistranslation",
        base_pattern=BAKE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:horne\w*|pastel\w*)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_bake_culinary_mistranslation",
        base_pattern=BAKE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:cuisson\w*|cuite?s?|cuire)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_bake_culinary_mistranslation",
        base_pattern=BAKE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:assar|assad[oa]s?|bolo|cozimento)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_bake_culinary_mistranslation",
        base_pattern=BAKE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"烤制|烤箱|烘烤"),
    ),
    # Second Life domain mistranslations: rescue verbs for UI Save
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_save_rescue_mistranslation",
        base_pattern=SAVE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"انقذ|أنقذ|إنقاذ|انقاذ|ينقذ|تنقذ|منقذ"),
    ),
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_save_rescue_mistranslation",
        base_pattern=SAVE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:rettung|gerettet|rettet|retten)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_save_rescue_mistranslation",
        base_pattern=SAVE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:salvando|salvado|salvar)\b", re.IGNORECASE),
    ),
    # Second Life domain mistranslations: physical abrasion for clothing Wear / Wearable
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_wear_abrasion_mistranslation",
        base_pattern=WEAR_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:abnutzung\w*|verschleiß\w*)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_wear_abrasion_mistranslation",
        base_pattern=WEAR_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bdesgaste\w*\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_wear_abrasion_mistranslation",
        base_pattern=WEAR_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\busures?\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-ja",
        category="glossary_wear_abrasion_mistranslation",
        base_pattern=WEAR_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"摩耗"),
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_wear_abrasion_mistranslation",
        base_pattern=WEAR_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bdesgaste\w*\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_wear_abrasion_mistranslation",
        base_pattern=WEAR_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"磨损"),
    ),
    # Second Life domain mistranslations: barbecue grill for virtual world Grid
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_grid_grill_mistranslation",
        base_pattern=GRID_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bparrilla\w*\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_grid_grill_mistranslation",
        base_pattern=GRID_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bgrelha\w*\b", re.IGNORECASE),
    ),
    # Second Life domain mistranslations: biology for profile Bio
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_bio_biology_mistranslation",
        base_pattern=BIO_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"بيولوج|الحيوي|أحياء"),
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_bio_biology_mistranslation",
        base_pattern=BIO_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bbiologi\w*\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-ko",
        category="glossary_bio_biology_mistranslation",
        base_pattern=BIO_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"생물"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_bio_biology_mistranslation",
        base_pattern=BIO_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"生物"),
    ),
    # Second Life domain mistranslations: flower blossom for post-FX Bloom
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_bloom_flower_mistranslation",
        base_pattern=BLOOM_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"زهرة|أزهار|ازهار"),
    ),
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_bloom_flower_mistranslation",
        base_pattern=BLOOM_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:blüte\w*|blume\w*)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_bloom_flower_mistranslation",
        base_pattern=BLOOM_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:florecer|floración|flor)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_bloom_flower_mistranslation",
        base_pattern=BLOOM_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:floraison\w*|fleur\w*)\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-ja",
        category="glossary_bloom_flower_mistranslation",
        base_pattern=BLOOM_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"花|開花"),
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_bloom_flower_mistranslation",
        base_pattern=BLOOM_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\b(?:florescer|floração|flor)\b", re.IGNORECASE),
    ),
    # Second Life domain mistranslations: housefly insect for avatar Fly
    GlossaryRule(
        locale_dir_name="values-es",
        category="glossary_fly_insect_mistranslation",
        base_pattern=FLY_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bmoscas?\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_fly_insect_mistranslation",
        base_pattern=FLY_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bmouches?\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-pt-rBR",
        category="glossary_fly_insect_mistranslation",
        base_pattern=FLY_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bmoscas?\b", re.IGNORECASE),
    ),
    # Second Life domain mistranslations: literary citation for upload fee Quote
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_quote_citation_mistranslation",
        base_pattern=QUOTE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"اقتباس|الاقتباس"),
    ),
    GlossaryRule(
        locale_dir_name="values-de",
        category="glossary_quote_citation_mistranslation",
        base_pattern=QUOTE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bzitat\w*\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-fr",
        category="glossary_quote_citation_mistranslation",
        base_pattern=QUOTE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"\bcitations?\b", re.IGNORECASE),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_quote_citation_mistranslation",
        base_pattern=QUOTE_DOMAIN_BASE_RE,
        banned_pattern=re.compile(r"引用|引文|使用过时参数|coauthors", re.IGNORECASE),
    ),
    # Simplified Chinese NMT hallucinations and corrupted technical identifiers
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_zh_nmt_hallucination",
        base_pattern=re.compile(r"."),
        banned_pattern=re.compile(
            r"(?<![A-Za-z])(?:SASAO|sorder|hoptic|restractLove|Clubbbing|Photology|MeterialParams|App-Privated|Draw\s+District|Inter-\s*World)(?![A-Za-z])",
            re.IGNORECASE,
        ),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_zh_nmt_hallucination",
        base_pattern=re.compile(r"."),
        banned_pattern=re.compile(r"畜力率|电池自救器|德伦德"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_zh_nmt_hallucination",
        base_pattern=re.compile(r"\bambient\s+occlusion\b", re.IGNORECASE),
        banned_pattern=re.compile(r"环境渗透"),
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_zh_nmt_hallucination",
        base_pattern=re.compile(r"\btap\b", re.IGNORECASE),
        banned_pattern=re.compile(r"磁带"),
    ),
    # CJK maturity rating badge bleed onto non-maturity General labels
    GlossaryRule(
        locale_dir_name="values-ko",
        category="glossary_maturity_badge_bleed",
        base_pattern=GENERAL_LABEL_BASE_RE,
        banned_pattern=re.compile(r"\(G\)|전체\s*이용가"),
        key_exclude_pattern=MATURITY_KEY_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-ja",
        category="glossary_maturity_badge_bleed",
        base_pattern=GENERAL_LABEL_BASE_RE,
        banned_pattern=re.compile(r"\(G\)"),
        key_exclude_pattern=MATURITY_KEY_EXCLUDE_RE,
    ),
    GlossaryRule(
        locale_dir_name="values-zh-rCN",
        category="glossary_maturity_badge_bleed",
        base_pattern=GENERAL_LABEL_BASE_RE,
        banned_pattern=re.compile(r"\(G\)"),
        key_exclude_pattern=MATURITY_KEY_EXCLUDE_RE,
    ),
    # Arabic photography Contact Sheet mistranslated as calling/communication board
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_contact_sheet_mistranslation",
        base_pattern=CONTACT_SHEET_BASE_RE,
        banned_pattern=re.compile(r"لوحة\s+الاتصال"),
    ),
    # Lovense setup prompt regressions (Arabic transliteration hallucination & Japanese double negative)
    GlossaryRule(
        locale_dir_name="values-ar",
        category="glossary_lovense_setup_mistranslation",
        base_pattern=SETTINGS_BASE_RE,
        banned_pattern=re.compile(r"ستينينغز"),
    ),
    GlossaryRule(
        locale_dir_name="values-ja",
        category="glossary_lovense_setup_mistranslation",
        base_pattern=NO_TOYS_DISCOVERED_BASE_RE,
        banned_pattern=re.compile(r"未発見のおもちゃはありません"),
    ),
    # Corrupted caret separator on arrowed setup instruction paths
    GlossaryRule(
        locale_dir_name="*",
        category="glossary_arrow_path_corruption",
        base_pattern=ARROW_PATH_BASE_RE,
        banned_pattern=re.compile(r"\^"),
    ),
)


def is_range_enclosed_in_lri_pdi(text: str, start: int, end: int) -> bool:
    """Return True iff [start, end) is enclosed in balanced U+2066 (LRI) .. U+2069 (PDI)."""
    depth = 0
    open_at_start = False
    for i, ch in enumerate(text):
        if ch == "\u2066":
            depth += 1
        elif ch == "\u2069":
            if depth > 0:
                depth -= 1
        if i == start:
            open_at_start = depth > 0
        if start <= i < end and depth <= 0:
            return False
    return open_at_start and depth == 0


def has_balanced_lri_pdi(text: str) -> bool:
    """Return True iff every U+2066 (LRI) has a matching U+2069 (PDI) and depth never drops below zero."""
    depth = 0
    for ch in text:
        if ch == "\u2066":
            depth += 1
        elif ch == "\u2069":
            depth -= 1
            if depth < 0:
                return False
    return depth == 0


def find_arabic_rtl_bidi_violations(
    file_name: str,
    localized_strings: dict[str, str],
    localized_plurals: dict[str, dict[str, str]],
) -> list[LocalizationViolation]:
    """Detect unflipped LTR arrows, unbalanced LRI/PDI, and unisolated LTR numeric/command tokens in values-ar catalogs."""
    violations: list[LocalizationViolation] = []

    def inspect(resource_label: str, text: str) -> None:
        location = f"values-ar/{file_name}:{resource_label}"
        if "->" in text or "→" in text:
            violations.append(
                LocalizationViolation(
                    category="unflipped_rtl_arrow",
                    location=location,
                    detail=f'unflipped LTR arrow in Arabic string ("{text}")',
                )
            )
        if not has_balanced_lri_pdi(text):
            violations.append(
                LocalizationViolation(
                    category="unbalanced_rtl_bidi_isolate",
                    location=location,
                    detail=f'unbalanced LRI/PDI BiDi isolate in Arabic string ("{text}")',
                )
            )
        for match in ARABIC_CURRENCY_TOKEN_RE.finditer(text):
            if not is_range_enclosed_in_lri_pdi(text, match.start(), match.end()):
                violations.append(
                    LocalizationViolation(
                        category="unisolated_rtl_currency",
                        location=location,
                        detail=f'unisolated LTR currency token "{match.group(0)}" ("{text}")',
                    )
                )
        for match in ARABIC_SIGNED_PLACEHOLDER_RE.finditer(text):
            if not is_range_enclosed_in_lri_pdi(text, match.start(), match.end()):
                violations.append(
                    LocalizationViolation(
                        category="unisolated_rtl_signed_number",
                        location=location,
                        detail=f'unisolated LTR signed token "{match.group(0)}" ("{text}")',
                    )
                )
        for match in ARABIC_SIGNED_DIGIT_TOKEN_RE.finditer(text):
            if not is_range_enclosed_in_lri_pdi(text, match.start(), match.end()):
                violations.append(
                    LocalizationViolation(
                        category="unisolated_rtl_signed_number",
                        location=location,
                        detail=f'unisolated LTR signed token "{match.group(0)}" ("{text}")',
                    )
                )
        for match in ARABIC_SPACED_SLASH_RATIO_RE.finditer(text):
            if not is_range_enclosed_in_lri_pdi(text, match.start(), match.end()):
                violations.append(
                    LocalizationViolation(
                        category="unisolated_rtl_ratio",
                        location=location,
                        detail=f'unisolated LTR ratio token "{match.group(0)}" ("{text}")',
                    )
                )
        for match in ARABIC_MULTIPLICATION_DIMENSION_RE.finditer(text):
            if not is_range_enclosed_in_lri_pdi(text, match.start(), match.end()):
                violations.append(
                    LocalizationViolation(
                        category="unisolated_rtl_dimension",
                        location=location,
                        detail=f'unisolated LTR dimension token "{match.group(0)}" ("{text}")',
                    )
                )
        for match in ARABIC_NUMERIC_RANGE_RE.finditer(text):
            if not is_range_enclosed_in_lri_pdi(text, match.start(), match.end()):
                violations.append(
                    LocalizationViolation(
                        category="unisolated_rtl_range",
                        location=location,
                        detail=f'unisolated LTR range token "{match.group(0)}" ("{text}")',
                    )
                )
        for match in ARABIC_SLASH_COMMAND_RE.finditer(text):
            if not is_range_enclosed_in_lri_pdi(text, match.start(), match.end()):
                violations.append(
                    LocalizationViolation(
                        category="unisolated_rtl_slash_command",
                        location=location,
                        detail=f'unisolated LTR slash command token "{match.group(0)}" ("{text}")',
                    )
                )
        for match in ARABIC_COORDINATE_TUPLE_RE.finditer(text):
            if not is_range_enclosed_in_lri_pdi(text, match.start(), match.end()):
                violations.append(
                    LocalizationViolation(
                        category="unisolated_rtl_coordinate_tuple",
                        location=location,
                        detail=f'unisolated LTR coordinate tuple "{match.group(0)}" ("{text}")',
                    )
                )

    for name, text in localized_strings.items():
        inspect(f"string:{name}", text)
    for name, items in localized_plurals.items():
        for quantity, text in items.items():
            inspect(f"plurals:{name}[{quantity}]", text)
    return violations


def has_balanced_parentheses(text: str) -> bool:
    """Return True iff every '(' has a matching ')' and depth never drops below zero."""
    depth = 0
    for ch in text:
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth < 0:
                return False
    return depth == 0


def check_glossary_and_prefix_violations(
    locale_dir_name: str,
    location: str,
    base_text: str,
    localized_text: str,
    resource_name: str = "",
) -> list[LocalizationViolation]:
    found: list[LocalizationViolation] = []
    if (
        locale_dir_name == "values-ar"
        and ARABIC_HALLUCINATED_ALIF_PREFIX_RE.search(localized_text) is not None
        and BASE_LETTER_A_PREFIX_RE.search(base_text) is None
        and "(أ)" not in base_text
    ):
        found.append(
            LocalizationViolation(
                category="arabic_hallucinated_alif_prefix",
                location=location,
                detail=f'hallucinated Arabic "(أ)" prefix ("{localized_text}")',
            )
        )

    if (
        locale_dir_name == "values-zh-rCN"
        and ZH_TRAILING_NAME_ARTIFACT_RE.search(localized_text) is not None
        and ZH_TRAILING_NAME_ARTIFACT_RE.search(base_text) is None
    ):
        found.append(
            LocalizationViolation(
                category="zh_trailing_name_artifact",
                location=location,
                detail=f'stray trailing "Name" artifact in "{localized_text}" (base="{base_text}")',
            )
        )

    if (
        locale_dir_name == "values-zh-rCN"
        and ZH_BASE_SEPARATOR_RE.search(base_text) is not None
        and ZH_CORRUPTED_SEPARATOR_RE.search(base_text) is None
        and ZH_CORRUPTED_SEPARATOR_RE.search(localized_text) is not None
    ):
        found.append(
            LocalizationViolation(
                category="zh_separator_corruption",
                location=location,
                detail=f'corrupted "^" or "\\" separator in "{localized_text}" (base="{base_text}")',
            )
        )

    glossary_match_text = (
        ARABIC_DIACRITICS_RE.sub("", localized_text)
        if locale_dir_name == "values-ar"
        else localized_text
    )
    for rule in GLOSSARY_RULES:
        if rule.locale_dir_name != "*" and rule.locale_dir_name != locale_dir_name:
            continue
        if rule.key_exclude_pattern is not None and rule.key_exclude_pattern.search(resource_name) is not None:
            continue
        if rule.base_pattern.search(base_text) is None:
            continue
        if rule.base_exclude_pattern is not None and rule.base_exclude_pattern.search(base_text) is not None:
            continue
        if rule.banned_pattern.search(glossary_match_text) is not None:
            found.append(
                LocalizationViolation(
                    category=rule.category,
                    location=location,
                    detail=f'banned NMT glossary term in "{localized_text}" (base="{base_text}")',
                )
            )
    return found


def extract_placeholders(text: str) -> dict[int, str]:
    result: dict[int, str] = {}
    for match in POSITIONAL_FORMAT_RE.finditer(text):
        result[int(match.group(1))] = match.group(2).lower()
    return result


def normalize_for_passthrough_comparison(text: str) -> str:
    kept_chars: list[str] = []
    for ch in text.lower():
        cat = unicodedata.category(ch)
        if cat[0] in ("L", "N") or ch.isspace() or ch in "%$":
            kept_chars.append(ch)
    collapsed = PASSTHROUGH_WHITESPACE_RE.sub(" ", "".join(kept_chars))
    return collapsed.strip()


def is_valid_time_12_to_24_conversion(base_text: str, localized_text: str) -> bool:
    return bool(TIME_12_HOUR_RE.search(base_text) and TIME_24_HOUR_RE.search(localized_text))


def count_sentences(text: str) -> int:
    """Count prose sentences while ignoring URLs, domains, decimals, ellipses, abbreviations, and placeholders."""
    cleaned = text.strip()
    if not cleaned:
        return 0
    cleaned = SENTENCE_NUM_PREFIX_RE.sub("", cleaned)
    cleaned = SENTENCE_URL_RE.sub(" ", cleaned)
    cleaned = SENTENCE_DOMAIN_RE.sub(" ", cleaned)
    cleaned = SENTENCE_FILE_EXT_RE.sub(" ", cleaned)
    cleaned = FORMAT_PLACEHOLDER_STRIP_RE.sub(" ", cleaned)
    cleaned = SENTENCE_IPV4_OR_DECIMAL_RE.sub(" ", cleaned)
    cleaned = SENTENCE_ELLIPSIS_RE.sub(" ", cleaned)
    cleaned = SENTENCE_ABBREV_RE.sub(" ", cleaned)
    cleaned = SENTENCE_QUOTED_SPAN_RE.sub(" quoted ", cleaned)
    parts = [
        part.strip()
        for part in SENTENCE_TERMINATOR_RE.split(cleaned)
        if SENTENCE_WORD_CHAR_RE.search(part)
    ]
    return len(parts)


def clean_prose_length(text: str) -> int:
    """Return placeholder-stripped, whitespace-collapsed character length."""
    without_placeholders = FORMAT_PLACEHOLDER_STRIP_RE.sub("", text)
    return len(PASSTHROUGH_WHITESPACE_RE.sub(" ", without_placeholders).strip())


def find_truncation_reason(
    locale_dir_name: str,
    string_name: str,
    base_text: str,
    localized_text: str,
) -> str | None:
    """Return a human-readable reason if a multi-sentence translation appears truncated, else None."""
    base_sentences = count_sentences(base_text)
    if base_sentences < 2:
        return None
    base_len = clean_prose_length(base_text)
    if base_len < 30:
        return None
    loc_sentences = count_sentences(localized_text)
    loc_len = clean_prose_length(localized_text)
    ratio = loc_len / base_len if base_len > 0 else 1.0

    # 1. Dropped sentence check for multi-sentence base prose.
    if loc_sentences < base_sentences and string_name not in SINGLE_SENTENCE_IDIOM_ALLOWLIST.get(
        locale_dir_name, frozenset()
    ):
        if locale_dir_name == "values-zh-rCN":
            # Chinese idiomatically joins short two-sentence strings with a fullwidth comma.
            if ("，" not in localized_text and "," not in localized_text) or ratio < 0.22:
                return (
                    f"dropped sentence(s): expected>={base_sentences} actual={loc_sentences} "
                    f'ratio={ratio:.2f} text="{localized_text}"'
                )
        elif locale_dir_name == "values-ar":
            # Arabic frequently links adjacent clauses with ، or و; flag when noticeably shortened.
            if ratio < 0.72:
                return (
                    f"dropped sentence(s): expected>={base_sentences} actual={loc_sentences} "
                    f'ratio={ratio:.2f} text="{localized_text}"'
                )
        else:
            return (
                f"dropped sentence(s): expected>={base_sentences} actual={loc_sentences} "
                f'ratio={ratio:.2f} text="{localized_text}"'
            )

    # 2. Script-aware length-ratio check for long multi-sentence prose (catches stale/abridged clauses).
    min_long_ratio = LONG_PROSE_MIN_RATIO_BY_LOCALE.get(locale_dir_name)
    if min_long_ratio is not None and base_len >= 120 and ratio < min_long_ratio:
        return (
            f"short multi-sentence translation: ratio={ratio:.2f} < {min_long_ratio:.2f} "
            f'(base_len={base_len}, loc_len={loc_len}) text="{localized_text}"'
        )

    return None


def parse_english_passthrough_allowlist(allowlist_path: Path) -> dict[str, set[str]]:
    sections: dict[str, set[str]] = {}
    current_section: str | None = None
    for idx, raw_line in enumerate(allowlist_path.read_text(encoding="utf-8").splitlines(), start=1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("[") and line.endswith("]"):
            section_name = line[1:-1].strip()
            current_section = section_name
            sections.setdefault(section_name, set())
        else:
            if current_section is None:
                raise ValueError(
                    f"Allowlist entry before section header at {allowlist_path.name}:{idx}: {line}"
                )
            if ALLOWLIST_ENTRY_RE.match(line) is None:
                raise ValueError(
                    f"Malformed allowlist entry at {allowlist_path.name}:{idx}: {line}"
                )
            sections[current_section].add(line)
    return sections


def _element_text(element: ET.Element) -> str:
    return "".join(element.itertext())


def discover_base_string_catalogs(base_dir: Path) -> list[str]:
    if not base_dir.is_dir():
        return []
    return sorted(p.name for p in base_dir.glob("strings*.xml") if p.is_file())


def check_xml_localization(
    res_dir: Path,
    allowlist_path: Path,
    *,
    require_tier1: bool = False,
    location_prefix: str = "",
) -> list[LocalizationViolation]:
    def _prefix_location(loc: str) -> str:
        return f"{location_prefix}{loc}" if location_prefix else loc

    violations: list[LocalizationViolation] = []
    base_dir = res_dir / "values"
    xml_files = discover_base_string_catalogs(base_dir)
    if not xml_files:
        violations.append(
            LocalizationViolation(
                category="missing_catalog",
                location=str(base_dir),
                detail="no base values/strings*.xml catalogs found",
            )
        )
        return violations

    base_strings_by_file: dict[str, dict[str, BaseStringEntry]] = {}
    base_plurals_by_file: dict[str, dict[str, BasePluralEntry]] = {}

    # 1. Parse and validate base English catalogs.
    for file_name in xml_files:
        base_file = base_dir / file_name
        try:
            root = ET.parse(base_file).getroot()
        except ET.ParseError as exc:
            violations.append(
                LocalizationViolation(
                    category="xml_parse_error",
                    location=f"values/{file_name}",
                    detail=str(exc),
                )
            )
            continue

        strings: dict[str, BaseStringEntry] = {}
        plurals: dict[str, BasePluralEntry] = {}

        for child in root:
            name = child.attrib.get("name", "")
            if child.tag == "string":
                translatable = child.attrib.get("translatable") != "false"
                formatted = child.attrib.get("formatted") != "false"
                text = _element_text(child)
                if formatted and UNNUMBERED_FORMAT_RE.search(text):
                    violations.append(
                        LocalizationViolation(
                            category="unnumbered_placeholder",
                            location=f"values/{file_name}:string:{name}",
                            detail=f'unnumbered format specifier in "{text}"',
                        )
                    )
                if PLURAL_SUFFIX_RE.search(text):
                    violations.append(
                        LocalizationViolation(
                            category="plural_suffix",
                            location=f"values/{file_name}:string:{name}",
                            detail=f'embeds literal plural suffix "(s)" (use <plurals>): "{text}"',
                        )
                    )
                ignored_checks = [
                    part.strip()
                    for part in child.attrib.get(TOOLS_IGNORE_ATTR, "").split(",")
                    if part.strip()
                ]
                ignores_plurals_candidate = "PluralsCandidate" in ignored_checks
                if name not in KNOWN_MULTI_COUNT_PLURAL_EXEMPTIONS:
                    if ignores_plurals_candidate and COUNTABLE_NOUN_RE.search(text):
                        violations.append(
                            LocalizationViolation(
                                category="suppressed_countable_plural",
                                location=f"values/{file_name}:string:{name}",
                                detail=f'suppresses PluralsCandidate on countable noun (use <plurals>): "{text}"',
                            )
                        )
                    elif not ignores_plurals_candidate and UNSUPPRESSED_INTEGER_COUNT_PLURAL_RE.search(text):
                        violations.append(
                            LocalizationViolation(
                                category="fixed_plural_string",
                                location=f"values/{file_name}:string:{name}",
                                detail=f'uses fixed-plural <string> for integer count (use <plurals>): "{text}"',
                            )
                        )
                base_without_ph = FORMAT_PLACEHOLDER_STRIP_RE.sub("", text)
                has_ascii = BASE_ASCII_LETTER_RE.search(base_without_ph) is not None
                strings[name] = BaseStringEntry(
                    translatable=translatable,
                    formatted=formatted,
                    text=text,
                    stripped_text=text.strip(),
                    has_ascii_letters=has_ascii,
                    normalized_text=normalize_for_passthrough_comparison(text) if has_ascii else "",
                    placeholders=extract_placeholders(text) if formatted else {},
                )
            elif child.tag == "plurals":
                translatable = child.attrib.get("translatable") != "false"
                quantities: dict[str, str] = {}
                for item in child.findall("item"):
                    quantity = item.attrib.get("quantity", "")
                    item_text = _element_text(item)
                    quantities[quantity] = item_text
                    if UNNUMBERED_FORMAT_RE.search(item_text):
                        violations.append(
                            LocalizationViolation(
                                category="unnumbered_placeholder",
                                location=f"values/{file_name}:plurals:{name}[{quantity}]",
                                detail=f'unnumbered format specifier in "{item_text}"',
                            )
                        )
                if "one" not in quantities:
                    violations.append(
                        LocalizationViolation(
                            category="base_plural_quantity",
                            location=f"values/{file_name}:plurals:{name}",
                            detail="base <plurals> must define 'one' quantity",
                        )
                    )
                if "other" not in quantities:
                    violations.append(
                        LocalizationViolation(
                            category="base_plural_quantity",
                            location=f"values/{file_name}:plurals:{name}",
                            detail="base <plurals> must define 'other' quantity",
                        )
                    )
                other_text = quantities.get("other", "")
                item_texts = frozenset(t.strip() for t in quantities.values())
                other_without_ph = FORMAT_PLACEHOLDER_STRIP_RE.sub("", other_text)
                plurals[name] = BasePluralEntry(
                    translatable=translatable,
                    item_texts=item_texts,
                    normalized_item_texts=frozenset(
                        normalize_for_passthrough_comparison(t) for t in item_texts
                    ),
                    other_text=other_text,
                    other_has_ascii_letters=BASE_ASCII_LETTER_RE.search(other_without_ph) is not None,
                    placeholders=extract_placeholders(other_text),
                )

        base_strings_by_file[file_name] = strings
        base_plurals_by_file[file_name] = plurals

    # Determine whether Tier-1 localization packs are present in this res_dir.
    present_locale_dirs = [
        child.name
        for child in res_dir.iterdir()
        if child.is_dir() and child.name.startswith("values-") and (child / "strings.xml").is_file()
    ]
    if not present_locale_dirs and not require_tier1:
        return violations

    if not allowlist_path.is_file():
        violations.append(
            LocalizationViolation(
                category="missing_allowlist",
                location=str(allowlist_path),
                detail="english_passthrough_allowlist.txt is missing",
            )
        )
        return violations

    try:
        allowlist = parse_english_passthrough_allowlist(allowlist_path)
    except ValueError as exc:
        violations.append(
            LocalizationViolation(
                category="allowlist_syntax",
                location=allowlist_path.name,
                detail=str(exc),
            )
        )
        return violations

    valid_sections = {"global"} | set(TIER1_LOCALES.keys())
    unknown_sections = sorted(set(allowlist.keys()) - valid_sections)
    if unknown_sections:
        violations.append(
            LocalizationViolation(
                category="allowlist_unknown_section",
                location=allowlist_path.name,
                detail=f"unknown sections: {unknown_sections}",
            )
        )

    # 2. Validate every Tier-1 locale catalog.
    for locale_dir_name, expected_quantities in TIER1_LOCALES.items():
        locale_dir = res_dir / locale_dir_name
        if not locale_dir.is_dir():
            violations.append(
                LocalizationViolation(
                    category="missing_locale_dir",
                    location=locale_dir_name,
                    detail="missing Tier-1 locale directory",
                )
            )
            continue

        allowed = allowlist.get("global", set()) | allowlist.get(locale_dir_name, set())
        script_regex = TARGET_SCRIPT_REGEX_BY_LOCALE.get(locale_dir_name)

        for file_name in xml_files:
            if file_name not in base_strings_by_file:
                continue
            locale_file = locale_dir / file_name
            if not locale_file.is_file():
                violations.append(
                    LocalizationViolation(
                        category="missing_catalog",
                        location=f"{locale_dir_name}/{file_name}",
                        detail="missing translated catalog",
                    )
                )
                continue

            try:
                root = ET.parse(locale_file).getroot()
            except ET.ParseError as exc:
                violations.append(
                    LocalizationViolation(
                        category="xml_parse_error",
                        location=f"{locale_dir_name}/{file_name}",
                        detail=str(exc),
                    )
                )
                continue

            base_strings = base_strings_by_file[file_name]
            base_plurals = base_plurals_by_file[file_name]
            seen_strings: set[str] = set()
            seen_plurals: set[str] = set()
            ar_strings: dict[str, str] = {}
            ar_plurals: dict[str, dict[str, str]] = {}

            for child in root:
                name = child.attrib.get("name", "")
                if child.tag == "string":
                    if name:
                        seen_strings.add(name)
                    text = _element_text(child)
                    if locale_dir_name == "values-ar":
                        ar_strings[name] = text
                    base_entry = base_strings.get(name)
                    if base_entry is None or not base_entry.translatable:
                        continue
                    if not text.strip():
                        violations.append(
                            LocalizationViolation(
                                category="blank_translation",
                                location=f"{locale_dir_name}/{file_name}:string:{name}",
                                detail="translation is blank",
                            )
                        )
                        continue

                    if base_entry.formatted:
                        if UNNUMBERED_FORMAT_RE.search(text):
                            violations.append(
                                LocalizationViolation(
                                    category="unnumbered_placeholder",
                                    location=f"{locale_dir_name}/{file_name}:string:{name}",
                                    detail=f'unnumbered format specifier in "{text}"',
                                )
                            )
                        actual_placeholders = extract_placeholders(text)
                        if actual_placeholders != base_entry.placeholders:
                            violations.append(
                                LocalizationViolation(
                                    category="placeholder_mismatch",
                                    location=f"{locale_dir_name}/{file_name}:string:{name}",
                                    detail=(
                                        f"expected={base_entry.placeholders} "
                                        f'actual={actual_placeholders} text="{text}"'
                                    ),
                                )
                            )

                    is_allowlisted = f"string:{name}" in allowed
                    if not is_allowlisted:
                        has_target_script = (
                            script_regex.search(text) is not None if script_regex is not None else False
                        )
                        is_passthrough = base_entry.has_ascii_letters and (
                            text.strip() == base_entry.stripped_text
                            or (
                                not has_target_script
                                and normalize_for_passthrough_comparison(text) == base_entry.normalized_text
                            )
                        )
                        if is_passthrough:
                            violations.append(
                                LocalizationViolation(
                                    category="english_passthrough",
                                    location=f"{locale_dir_name}/{file_name}:string:{name}",
                                    detail=f'unallowlisted English passthrough ("{text}")',
                                )
                            )

                        if (
                            script_regex is not None
                            and not has_target_script
                            and base_entry.has_ascii_letters
                            and not is_valid_time_12_to_24_conversion(base_entry.text, text)
                        ):
                            violations.append(
                                LocalizationViolation(
                                    category="missing_target_script",
                                    location=f"{locale_dir_name}/{file_name}:string:{name}",
                                    detail=f'missing target script for {locale_dir_name} ("{text}")',
                                )
                            )

                        truncation_reason = find_truncation_reason(
                            locale_dir_name=locale_dir_name,
                            string_name=name,
                            base_text=base_entry.text,
                            localized_text=text,
                        )
                        if truncation_reason is not None:
                            violations.append(
                                LocalizationViolation(
                                    category="truncated_translation",
                                    location=f"{locale_dir_name}/{file_name}:string:{name}",
                                    detail=truncation_reason,
                                )
                            )

                    if has_balanced_parentheses(base_entry.text) and not has_balanced_parentheses(text):
                        violations.append(
                            LocalizationViolation(
                                category="unbalanced_parentheses",
                                location=f"{locale_dir_name}/{file_name}:string:{name}",
                                detail=f'unbalanced or inverted parentheses in "{text}" (base="{base_entry.text}")',
                            )
                        )

                    violations.extend(
                        check_glossary_and_prefix_violations(
                            locale_dir_name=locale_dir_name,
                            location=f"{locale_dir_name}/{file_name}:string:{name}",
                            base_text=base_entry.text,
                            localized_text=text,
                            resource_name=name,
                        )
                    )

                elif child.tag == "plurals":
                    if name:
                        seen_plurals.add(name)
                    raw_items: dict[str, str] = {}
                    for item in child.findall("item"):
                        quantity = item.attrib.get("quantity", "")
                        raw_items[quantity] = _element_text(item)
                    if locale_dir_name == "values-ar":
                        ar_plurals[name] = raw_items
                    base_plural = base_plurals.get(name)
                    if base_plural is None or not base_plural.translatable:
                        continue
                    items: dict[str, str] = {}
                    for item in child.findall("item"):
                        quantity = item.attrib.get("quantity", "")
                        item_text = _element_text(item)
                        if quantity in items:
                            violations.append(
                                LocalizationViolation(
                                    category="duplicate_plural_quantity",
                                    location=f"{locale_dir_name}/{file_name}:plurals:{name}[{quantity}]",
                                    detail=f"duplicate quantity '{quantity}'",
                                )
                            )
                        items[quantity] = item_text

                    if set(items.keys()) != set(expected_quantities):
                        violations.append(
                            LocalizationViolation(
                                category="plural_quantity_mismatch",
                                location=f"{locale_dir_name}/{file_name}:plurals:{name}",
                                detail=(
                                    f"expected={sorted(expected_quantities)} "
                                    f"actual={sorted(items.keys())}"
                                ),
                            )
                        )

                    for quantity, item_text in items.items():
                        if not item_text.strip():
                            violations.append(
                                LocalizationViolation(
                                    category="blank_translation",
                                    location=f"{locale_dir_name}/{file_name}:plurals:{name}[{quantity}]",
                                    detail="plural translation is blank",
                                )
                            )
                            continue
                        if UNNUMBERED_FORMAT_RE.search(item_text):
                            violations.append(
                                LocalizationViolation(
                                    category="unnumbered_placeholder",
                                    location=f"{locale_dir_name}/{file_name}:plurals:{name}[{quantity}]",
                                    detail=f'unnumbered format specifier in "{item_text}"',
                                )
                            )
                        actual_placeholders = extract_placeholders(item_text)
                        if actual_placeholders != base_plural.placeholders:
                            violations.append(
                                LocalizationViolation(
                                    category="placeholder_mismatch",
                                    location=f"{locale_dir_name}/{file_name}:plurals:{name}[{quantity}]",
                                    detail=(
                                        f"expected={base_plural.placeholders} "
                                        f'actual={actual_placeholders} text="{item_text}"'
                                    ),
                                )
                            )

                        is_allowlisted = (
                            f"plurals:{name}" in allowed
                            or f"plurals:{name}[{quantity}]" in allowed
                        )
                        if not is_allowlisted:
                            has_target_script = (
                                script_regex.search(item_text) is not None
                                if script_regex is not None
                                else False
                            )
                            is_passthrough = item_text.strip() in base_plural.item_texts or (
                                not has_target_script
                                and normalize_for_passthrough_comparison(item_text)
                                in base_plural.normalized_item_texts
                            )
                            if is_passthrough:
                                violations.append(
                                    LocalizationViolation(
                                        category="english_passthrough",
                                        location=f"{locale_dir_name}/{file_name}:plurals:{name}[{quantity}]",
                                        detail=f'unallowlisted English passthrough ("{item_text}")',
                                    )
                                )

                            if (
                                script_regex is not None
                                and not has_target_script
                                and base_plural.other_has_ascii_letters
                                and not is_valid_time_12_to_24_conversion(base_plural.other_text, item_text)
                            ):
                                violations.append(
                                    LocalizationViolation(
                                        category="missing_target_script",
                                        location=f"{locale_dir_name}/{file_name}:plurals:{name}[{quantity}]",
                                        detail=f'missing target script for {locale_dir_name} ("{item_text}")',
                                    )
                                )

                        if has_balanced_parentheses(base_plural.other_text) and not has_balanced_parentheses(item_text):
                            violations.append(
                                LocalizationViolation(
                                    category="unbalanced_parentheses",
                                    location=f"{locale_dir_name}/{file_name}:plurals:{name}[{quantity}]",
                                    detail=(
                                        f'unbalanced or inverted parentheses in "{item_text}" '
                                        f'(base="{base_plural.other_text}")'
                                    ),
                                )
                            )

                        violations.extend(
                            check_glossary_and_prefix_violations(
                                locale_dir_name=locale_dir_name,
                                location=f"{locale_dir_name}/{file_name}:plurals:{name}[{quantity}]",
                                base_text=base_plural.other_text,
                                localized_text=item_text,
                                resource_name=name,
                            )
                        )

            if locale_dir_name == "values-ar":
                violations.extend(
                    find_arabic_rtl_bidi_violations(
                        file_name=file_name,
                        localized_strings=ar_strings,
                        localized_plurals=ar_plurals,
                    )
                )

            for missing_name in sorted(
                key
                for key, entry in base_strings.items()
                if entry.translatable and key not in seen_strings
            ):
                violations.append(
                    LocalizationViolation(
                        category="missing_string",
                        location=f"{locale_dir_name}/{file_name}:string:{missing_name}",
                        detail="missing translated <string> entry",
                    )
                )

            for missing_name in sorted(
                key
                for key, entry in base_plurals.items()
                if entry.translatable and key not in seen_plurals
            ):
                violations.append(
                    LocalizationViolation(
                        category="missing_plural",
                        location=f"{locale_dir_name}/{file_name}:plurals:{missing_name}",
                        detail="missing translated <plurals> entry",
                    )
                )

    return [
        LocalizationViolation(
            category=v.category,
            location=_prefix_location(v.location) if not Path(v.location).is_absolute() else v.location,
            detail=v.detail,
        )
        for v in violations
    ]


def _find_matching_paren(source: str, open_args_start: int) -> int | None:
    """Return index of the closing ')' matching the '(' just before open_args_start."""
    depth = 1
    idx = open_args_start
    length = len(source)
    while idx < length:
        ch = source[idx]
        if ch == '"':
            if source.startswith('"""', idx):
                end_triple = source.find('"""', idx + 3)
                if end_triple == -1:
                    return None
                idx = end_triple + 3
                continue
            idx += 1
            while idx < length:
                c = source[idx]
                if c == "\\":
                    idx += 2
                    continue
                if c == '"':
                    idx += 1
                    break
                idx += 1
            continue
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return idx
        idx += 1
    return None


def check_direct_split_catalog_opens(
    *,
    app_test_dir: Path,
    repo_root: Path,
) -> list[LocalizationViolation]:
    """Reject direct strings_*.xml file opens in app/src/test/ outside the shared helper."""
    if not app_test_dir.is_dir():
        return []

    violations: list[LocalizationViolation] = []
    for kt_file in sorted(app_test_dir.rglob("*.kt"), key=lambda p: p.as_posix()):
        try:
            rel_path = kt_file.relative_to(repo_root).as_posix()
        except ValueError:
            rel_path = kt_file.as_posix()
        if rel_path == SHARED_LOCALE_CATALOG_HELPER_REL_PATH:
            continue

        raw = kt_file.read_text(encoding="utf-8")
        code = _strip_kotlin_comments(raw)
        reported_lines: set[int] = set()
        for match in DIRECT_OPEN_CALL_RE.finditer(code):
            close_idx = _find_matching_paren(code, match.end())
            if close_idx is None:
                continue
            args_text = code[match.end() : close_idx]
            if not SPLIT_CATALOG_LITERAL_RE.search(args_text):
                continue
            followup = code[close_idx + 1 : close_idx + 49]
            if SYNTHETIC_WRITE_FOLLOWUP_RE.match(followup):
                continue
            line_no = code.count("\n", 0, match.start()) + 1
            if line_no in reported_lines:
                continue
            reported_lines.add(line_no)
            violations.append(
                LocalizationViolation(
                    "direct-split-catalog-open",
                    f"{rel_path}:{line_no}",
                    (
                        "direct strings_*.xml open bypasses shared slim-export helper; "
                        "use resolveLocaleCatalogFile(...), resolveAppLocaleCatalogFile(...), "
                        "or readAppLocaleCatalogText(...) from app.linkpoint.viewer"
                    ),
                )
            )
    return violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Validate :app and :wear XML localization parity, placeholders, plural suffixes, "
            "English passthrough allowlist compliance, and non-Latin target scripts."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=REPO_ROOT,
        help="Path to the repository root (defaults to the repo containing this script).",
    )
    parser.add_argument(
        "--res-dir",
        type=Path,
        default=None,
        help="Optional override for a single module res directory (disables multi-module default).",
    )
    parser.add_argument(
        "--allowlist",
        type=Path,
        default=None,
        help="Optional override for english_passthrough_allowlist.txt.",
    )
    parser.add_argument(
        "--app-test-dir",
        type=Path,
        default=None,
        help="Optional override for app/src/test directory scanned for direct strings_*.xml opens.",
    )
    parser.add_argument(
        "--require-tier1",
        action="store_true",
        help="Fail if Tier-1 locale directories are absent.",
    )
    parser.add_argument(
        "--require-wear",
        action="store_true",
        help="Fail if wear/src/main/res is absent when running in default multi-module mode.",
    )
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    violations: list[LocalizationViolation] = []
    validated_modules: list[tuple[str, int]] = []

    if args.res_dir is not None:
        res_dir = args.res_dir.resolve()
        allowlist_path = (
            args.allowlist.resolve()
            if args.allowlist is not None
            else (repo_root / DEFAULT_ALLOWLIST_REL_PATH)
        )
        violations.extend(
            check_xml_localization(
                res_dir=res_dir,
                allowlist_path=allowlist_path,
                require_tier1=args.require_tier1,
            )
        )
        validated_modules.append(("custom", len(discover_base_string_catalogs(res_dir / "values"))))
    else:
        app_res_dir = repo_root / DEFAULT_RES_REL_PATH
        app_allowlist_path = (
            args.allowlist.resolve()
            if args.allowlist is not None
            else (repo_root / DEFAULT_ALLOWLIST_REL_PATH)
        )
        violations.extend(
            check_xml_localization(
                res_dir=app_res_dir,
                allowlist_path=app_allowlist_path,
                require_tier1=args.require_tier1,
            )
        )
        validated_modules.append((":app", len(discover_base_string_catalogs(app_res_dir / "values"))))

        for lib_mod in (
            "viewer-theme",
            "viewer-ui-state",
            "viewer-host",
            "viewer-ui-components",
            "feature-build-studio",
            "feature-settings",
            "feature-inventory",
            "feature-social",
            "feature-world-tools",
        ):
            lib_res_rel = Path(f"{lib_mod}/src/main/res")
            lib_res_dir = repo_root / lib_res_rel
            if (lib_res_dir / "values").is_dir() and discover_base_string_catalogs(lib_res_dir / "values"):
                violations.extend(
                    check_xml_localization(
                        res_dir=lib_res_dir,
                        allowlist_path=app_allowlist_path,
                        require_tier1=args.require_tier1,
                        location_prefix=f"{lib_res_rel.as_posix()}/",
                    )
                )
                validated_modules.append(
                    (f":{lib_mod}", len(discover_base_string_catalogs(lib_res_dir / "values")))
                )

        wear_res_dir = repo_root / WEAR_RES_REL_PATH
        if wear_res_dir.is_dir() or args.require_wear:
            wear_allowlist_path = repo_root / WEAR_ALLOWLIST_REL_PATH
            violations.extend(
                check_xml_localization(
                    res_dir=wear_res_dir,
                    allowlist_path=wear_allowlist_path,
                    require_tier1=args.require_tier1,
                    location_prefix=f"{WEAR_RES_REL_PATH.as_posix()}/",
                )
            )
            validated_modules.append(
                (":wear", len(discover_base_string_catalogs(wear_res_dir / "values")))
            )

    if args.app_test_dir is not None:
        violations.extend(
            check_direct_split_catalog_opens(
                app_test_dir=args.app_test_dir.resolve(),
                repo_root=repo_root,
            )
        )
    elif args.res_dir is None:
        violations.extend(
            check_direct_split_catalog_opens(
                app_test_dir=repo_root / DEFAULT_APP_TEST_REL_PATH,
                repo_root=repo_root,
            )
        )
    if violations:
        print(
            f"check_xml_localization_guardrails error: found {len(violations)} XML localization violation(s):",
            file=sys.stderr,
        )
        for violation in violations[:50]:
            print(f"  - {violation.format()}", file=sys.stderr)
        if len(violations) > 50:
            print(f"  ... and {len(violations) - 50} more violation(s).", file=sys.stderr)
        return 1

    total_catalogs = sum(count for _, count in validated_modules)
    if args.res_dir is None and len(validated_modules) > 1:
        module_summary = ", ".join(f"{name}={count}" for name, count in validated_modules)
        print(
            f"[check_xml_localization_guardrails] OK: validated {total_catalogs} base catalog(s) "
            f"({module_summary}) across Tier-1 XML localization guardrails."
        )
    else:
        print(
            f"[check_xml_localization_guardrails] OK: validated {total_catalogs} base catalog(s) "
            f"across Tier-1 XML localization guardrails."
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
