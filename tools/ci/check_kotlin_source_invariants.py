#!/usr/bin/env python3
"""CI guardrail enforcing static Kotlin production source invariants.

Runs fast static checks across app/src/main/kotlin/ and world/src/main/kotlin/
that previously lived as source-scraping unit tests under app/src/test/kotlin/:

  1. Raw androidx.compose.ui.window.Dialog imports and Dialog(...) calls under
     app/src/main/kotlin/app/linkpoint/viewer/ui/ outside
     components/ThemedDialog.kt and components/AccessibleControls.kt.
  2. Raw Material IconButton(...) and DropdownMenuItem(...) calls under
     app/src/main/kotlin/app/linkpoint/viewer/ui/ outside
     components/ThemedControls.kt.
  3. Nested performUiAudio(...) inside ThemedIconButton(...) without
     playInteractionSound = false under
     app/src/main/kotlin/app/linkpoint/viewer/ui/.
  4. Inverted fillMaxSize(...) or fillMaxWidth(...) before widthIn(max = ...)
     in Compose modifier chains under
     app/src/main/kotlin/app/linkpoint/viewer/ui/.
  5. References to Build.VERSION_CODES.O, O_MR1, P, or Q under
     app/src/main/kotlin/ and world/src/main/kotlin/ (enforcing the Android 10
     / minSdk >= 29 baseline).
  6. Direct localized enum .label/.shortLabel reads and hardcoded
     "${routine.name} Copy" suffixes under
     app/src/main/kotlin/app/linkpoint/viewer/ui/.
  7. Hardcoded fixed-dp RoundedCornerShape(<n>.dp) literals in UI screen files
     under app/src/main/kotlin/app/linkpoint/viewer/ui/ (excluding components/
     wrappers and SettingsThemeStyle.kt NavChrome preview branches).
  8. DialogProperties(...) calls under app/src/main/kotlin/ missing
     decorFitsSystemWindows = false (enforcing Android 15-17 edge-to-edge modals).
  9. Scaffold(...) calls under app/src/main/kotlin/ missing an explicit
     contentWindowInsets argument (preventing default systemBars-only insets
     from clipping display cutouts and desktop caption bars).
 10. Legacy .collectAsState(...) calls under app/src/main/kotlin/ outside the
     shrinking allowlist in tools/ci/collect_as_state_allowlist.txt, exceeding
     an allowlisted file's site budget, or leaving stale zero-count allowlist
     entries behind.
 11. ThemedBottomSheet(...) calls under app/src/main/kotlin/ missing an
     explicit archetype argument (preventing unmapped full-width tablet bottom
     sheets).
 12. Non-AutoMirrored directional Material icons and non-Filled Material icon
     families (Default, Outlined, Rounded, Sharp, TwoTone) under
     app/src/main/kotlin/app/linkpoint/viewer/ui/ (enforcing RTL mirroring and
     single-family consistency via LinkpointIcons).
 13. Legacy raw Icons.* references under
     app/src/main/kotlin/app/linkpoint/viewer/ui/ outside the shrinking
     allowlist in tools/ci/raw_material_icons_allowlist.txt, exceeding an
     allowlisted file's site budget, or leaving stale zero-count allowlist
     entries behind.
"""

from __future__ import annotations

import argparse
from collections.abc import Mapping
import re
import sys
from pathlib import Path

MAIN_KOTLIN_REL_PATH = Path("app/src/main/kotlin")
WORLD_MAIN_KOTLIN_REL_PATH = Path("world/src/main/kotlin")
MAIN_KOTLIN_REL_PATHS = (
    MAIN_KOTLIN_REL_PATH,
    WORLD_MAIN_KOTLIN_REL_PATH,
)
UI_KOTLIN_REL_PATH = Path("app/src/main/kotlin/app/linkpoint/viewer/ui")
COLLECT_AS_STATE_ALLOWLIST_REL_PATH = Path("tools/ci/collect_as_state_allowlist.txt")
RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH = Path("tools/ci/raw_material_icons_allowlist.txt")

ALLOWED_RAW_DIALOG_FILES = frozenset(
    {
        "components/ThemedDialog.kt",
        "components/AccessibleControls.kt",
    }
)
ALLOWED_RAW_CONTROLS_FILES = frozenset(
    {
        "components/ThemedControls.kt",
    }
)

_KOTLIN_TOKEN_RE = re.compile(
    r'"""[\s\S]*?"""'
    r'|"(?:\\.|[^"\\])*"'
    r"|'(?:\\.|[^'\\])*'"
    r"|//[^\n]*"
    r"|/\*[\s\S]*?\*/"
)

_RAW_DIALOG_IMPORT_RE = re.compile(r"^\s*import\s+androidx\.compose\.ui\.window\.Dialog\b")
_RAW_DIALOG_CALL_RE = re.compile(r"\bDialog\s*\(")

_RAW_ICON_BUTTON_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])IconButton\s*\(")
_RAW_DROPDOWN_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])DropdownMenuItem\s*\(")

_THEMED_ICON_BUTTON_CALL_RE = re.compile(r"\bThemedIconButton\s*\(")
_FUN_DECL_RE = re.compile(r"\bfun\s+$")
_PERFORM_UI_AUDIO_RE = re.compile(r"\bperformUiAudio\s*\(")
_OPT_OUT_RE = re.compile(r"\bplayInteractionSound\s*=\s*false\b")

_FILL_START_RE = re.compile(r"\b(?:fillMaxSize|fillMaxWidth)\s*\(")
_WIDTH_IN_CALL_RE = re.compile(r"\bwidthIn\s*\(")
_MAX_ARG_RE = re.compile(r"\bmax\s*=")

_FORBIDDEN_ANDROID10_VERSION_CODES_RE = re.compile(
    r"\bBuild\.VERSION_CODES\.(?:O(?:_MR1)?|P|Q)\b"
)

_RAW_MATERIAL_ICON_REF_RE = re.compile(
    r"\bIcons(?:\.(AutoMirrored))?\.(Default|Filled|Outlined|Rounded|Sharp|TwoTone)\.([A-Za-z0-9_]+)\b"
)
_NON_FILLED_ICON_IMPORT_RE = re.compile(
    r"^\s*import\s+androidx\.compose\.material\.icons\.(?:automirrored\.)?"
    r"(?:outlined|rounded|sharp|twotone)\.[A-Za-z0-9_]+\b"
)
# Directional Material icons that have AutoMirrored equivalents and must mirror in RTL layouts.
# Spatial LTR-locked strafe arrows (KeyboardDoubleArrowLeft/Right) and symmetric SwapHoriz are
# intentionally excluded so spatial movement pads preserve LayoutDirection.Ltr semantics.
_FORBIDDEN_NON_AUTOMIRRORED_DIRECTIONAL_ICONS = frozenset(
    {
        "ArrowBack",
        "ArrowForward",
        "Backspace",
        "ChevronLeft",
        "ChevronRight",
        "DriveFileMove",
        "ExitToApp",
        "FirstPage",
        "FormatAlignLeft",
        "FormatAlignRight",
        "FormatIndentDecrease",
        "FormatIndentIncrease",
        "FormatListBulleted",
        "KeyboardArrowLeft",
        "KeyboardArrowRight",
        "LastPage",
        "List",
        "Login",
        "Logout",
        "MenuOpen",
        "NavigateBefore",
        "NavigateNext",
        "OpenInNew",
        "Redo",
        "Reply",
        "ReplyAll",
        "Send",
        "Undo",
        "VolumeDown",
        "VolumeMute",
        "VolumeOff",
        "VolumeUp",
    }
)

_LOCALIZED_ENUM_NAMES = (
    "AbuseReportCategory",
    "AoSlot",
    "AssetBlacklistType",
    "BugReportSeverity",
    "BugReportStatus",
    "CacheBucket",
    "CameraMode",
    "CameraSnapPreset",
    "GridSearchLandType",
    "GridSearchPlaceCategory",
    "GridSearchSortOrder",
    "GridSearchTab",
    "MaturityRating",
    "McpAccessScope",
    "McpAuditDecision",
    "McpPermissionProfile",
    "McpToolCategory",
    "McpToolPermission",
    "MeshAnomalyType",
    "MeshAssetSourceKind",
    "MuteType",
    "PhotoLookFilter",
    "PoseBoneGroup",
    "PresenceStatus",
    "PrimPreset",
    "StudioBackdropMode",
    "StudioLightPlacement",
    "TerraformAction",
    "ToneMapperCurve",
    "WearableCategory",
    "WearableType",
    "WeatherPreset",
    "MovementControlStyle",
    "JoystickHorizontalMode",
    "ThumbstickPlacement",
    "DoubleTapLandAction",
    "ActionCategory",
    "WorldAction",
    "LeftStickMode",
    "GamepadPreset",
    "CornerProfile",
    "DensityProfile",
    "MotionProfile",
    "ShadowPolicy",
    "PaletteFamily",
    "AreaSearchBulkAction",
    "LayerManagerCategory",
    "BuildStudioTab",
    "LegacyMappingOption",
    "LegacyShininessOption",
    "LegacyBumpinessOption",
    "GridSplashTab",
    "InventoryViewMode",
    "RecentTimeWindow",
    "InventoryAssetFilter",
    "NotificationFilterTab",
    "PhototoolsTab",
    "ClassifiedCategory",
    "LocalChatRange",
    "TouchCockpitTab",
    "UiAudioProfile",
    "VSyncMode",
    "FrameRateCap",
    "GraphicsPreset",
    "SnapshotFormat",
    "SnapshotResolution",
    "SnapshotFramingMode",
    "VideoResolution",
    "FilamentBackendApi",
    "AntiAliasingMode",
    "SsaoQuality",
)

_DIRECT_ENUM_LABEL_RE = re.compile(
    r"\b(?:" + "|".join(_LOCALIZED_ENUM_NAMES) + r")\.[A-Z0-9_]+\.(?:label|shortLabel)\b"
)
_RAW_ROUTINE_COPY_RE = re.compile(r"\$\{routine\.name\}\s+Copy")

_FIXED_DP_ROUNDED_CORNER_SHAPE_RE = re.compile(
    r"(?<![A-Za-z0-9_.])RoundedCornerShape\s*\([^)]*\b\d+(?:\.\d+)?\.dp\b[^)]*\)"
)

_DECL_PREFIX_RE = re.compile(r"\b(?:fun|class)\s+$")
_DIALOG_PROPERTIES_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])DialogProperties\s*\(")
_DECOR_FITS_SYSTEM_WINDOWS_FALSE_RE = re.compile(r"\bdecorFitsSystemWindows\s*=\s*false\b")

_SCAFFOLD_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])Scaffold\s*\(")
_CONTENT_WINDOW_INSETS_ARG_RE = re.compile(r"\bcontentWindowInsets\s*=")

_COLLECT_AS_STATE_CALL_RE = re.compile(r"\.\s*collectAsState\s*\(")

_THEMED_BOTTOM_SHEET_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])ThemedBottomSheet\s*\(")
_ARCHETYPE_ARG_RE = re.compile(r"\barchetype\s*=")

def mask_kotlin_strings_and_comments(source: str) -> str:
    """Replace comments and string/char literals with spaces while preserving line numbers and indices."""

    def _replace(match: re.Match[str]) -> str:
        token = match.group(0)
        return "".join("\n" if ch == "\n" else " " for ch in token)

    return _KOTLIN_TOKEN_RE.sub(_replace, source)


def _skip_balanced_parens(masked: str, open_idx: int) -> int:
    """Return index immediately after the matching ')' for masked[open_idx] == '(', or -1."""
    depth = 0
    i = open_idx
    n = len(masked)
    while i < n:
        ch = masked[i]
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return -1


def find_raw_compose_dialog_violations(source: str, rel_path: str) -> list[str]:
    """Find raw androidx.compose.ui.window.Dialog imports or Dialog(...) calls in a UI file."""
    if rel_path in ALLOWED_RAW_DIALOG_FILES:
        return []
    masked = mask_kotlin_strings_and_comments(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()
    violations: list[str] = []
    for idx, masked_line in enumerate(masked_lines):
        if _RAW_DIALOG_IMPORT_RE.search(masked_line) or _RAW_DIALOG_CALL_RE.search(masked_line):
            trimmed = raw_lines[idx].strip() if idx < len(raw_lines) else masked_line.strip()
            violations.append(
                f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{idx + 1}: "
                f"raw Compose Dialog must route through ThemedModalDialog: {trimmed}"
            )
    return violations


def find_raw_icon_button_or_dropdown_violations(source: str, rel_path: str) -> list[str]:
    """Find raw Material IconButton(...) or DropdownMenuItem(...) calls in a UI file."""
    if rel_path in ALLOWED_RAW_CONTROLS_FILES:
        return []
    masked = mask_kotlin_strings_and_comments(source)
    raw_lines = source.splitlines()
    masked_lines = masked.splitlines()
    violations: list[str] = []
    for idx, masked_line in enumerate(masked_lines):
        if _RAW_ICON_BUTTON_CALL_RE.search(masked_line) or _RAW_DROPDOWN_CALL_RE.search(
            masked_line
        ):
            trimmed = raw_lines[idx].strip() if idx < len(raw_lines) else masked_line.strip()
            violations.append(
                f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{idx + 1}: "
                f"raw IconButton/DropdownMenuItem must route through ThemedIconButton/ThemedDropdownMenuItem: {trimmed}"
            )
    return violations


def find_nested_perform_ui_audio_violations(source: str, rel_path: str) -> list[str]:
    """Find ThemedIconButton(...) calls nesting performUiAudio(...) without playInteractionSound = false."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    n = len(masked)
    search_from = 0

    while search_from < n:
        match = _THEMED_ICON_BUTTON_CALL_RE.search(masked, search_from)
        if match is None:
            break
        search_from = match.end()
        prefix_start = max(0, match.start() - 12)
        if _FUN_DECL_RE.search(masked[prefix_start : match.start()]) is not None:
            continue

        open_paren_idx = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren_idx)
        if call_end < 0:
            call_end = n
        call_masked = masked[match.start() : call_end]
        if (
            _PERFORM_UI_AUDIO_RE.search(call_masked) is not None
            and _OPT_OUT_RE.search(call_masked) is None
        ):
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{line}: "
                f"nests performUiAudio inside ThemedIconButton without playInteractionSound = false"
            )

    return violations


def _contains_width_in_max(masked_expr: str) -> bool:
    """Return True if masked_expr contains a widthIn(...) call with a max = ... argument."""
    for width_match in _WIDTH_IN_CALL_RE.finditer(masked_expr):
        open_paren = width_match.end() - 1
        call_end = _skip_balanced_parens(masked_expr, open_paren)
        args = (
            masked_expr[open_paren + 1 :]
            if call_end < 0
            else masked_expr[open_paren + 1 : call_end - 1]
        )
        if _MAX_ARG_RE.search(args) is not None:
            return True
    return False


def find_inverted_fill_max_before_width_in(source: str) -> list[tuple[int, str]]:
    """Find Compose modifier chains placing fillMaxSize()/fillMaxWidth() before widthIn(max = ...)."""
    masked = mask_kotlin_strings_and_comments(source)
    results: list[tuple[int, str]] = []
    n = len(masked)

    for match in _FILL_START_RE.finditer(masked):
        open_paren_idx = match.end() - 1
        pos = _skip_balanced_parens(masked, open_paren_idx)
        while 0 <= pos < n:
            while pos < n and masked[pos].isspace():
                pos += 1
            if pos >= n or masked[pos] != ".":
                break
            pos += 1
            while pos < n and masked[pos].isspace():
                pos += 1
            name_start = pos
            while pos < n and (masked[pos].isalnum() or masked[pos] == "_"):
                pos += 1
            call_name = masked[name_start:pos]
            if not call_name:
                break
            while pos < n and masked[pos].isspace():
                pos += 1
            if pos >= n or masked[pos] != "(":
                break
            call_end = _skip_balanced_parens(masked, pos)
            if call_end < 0:
                break
            if call_name == "widthIn":
                args = masked[pos + 1 : call_end - 1]
                if _MAX_ARG_RE.search(args) is not None:
                    line = source.count("\n", 0, match.start()) + 1
                    snippet = re.sub(r"\s+", " ", source[match.start() : call_end])
                    results.append((line, snippet))
                    break
            elif call_name == "then":
                args = masked[pos + 1 : call_end - 1]
                if _contains_width_in_max(args):
                    line = source.count("\n", 0, match.start()) + 1
                    snippet = re.sub(r"\s+", " ", source[match.start() : call_end])
                    results.append((line, snippet))
                    break
            pos = call_end

    return results


def find_android10_version_code_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find Build.VERSION_CODES.{O,O_MR1,P,Q} references in production Kotlin source."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    for idx, masked_line in enumerate(masked.splitlines()):
        match = _FORBIDDEN_ANDROID10_VERSION_CODES_RE.search(masked_line)
        if match is not None:
            violations.append(
                f"{repo_rel_path}:{idx + 1}: "
                f"production Kotlin code must not reference {match.group(0)} under Android 10 (minSdk >= 29)"
            )
    return violations


def mask_kotlin_comments(source: str) -> str:
    """Replace // and /* ... */ comments with spaces while preserving strings, line numbers, and indices."""

    def _replace(match: re.Match[str]) -> str:
        token = match.group(0)
        if token.startswith(('"', "'")):
            return token
        return "".join("\n" if ch == "\n" else " " for ch in token)

    return _KOTLIN_TOKEN_RE.sub(_replace, source)


def find_raw_enum_label_or_routine_copy_violations(source: str, rel_path: str) -> list[str]:
    """Find direct localized enum .label/.shortLabel reads or hardcoded routine Copy suffixes in viewer/ui."""
    masked = mask_kotlin_strings_and_comments(source)
    comments_masked = mask_kotlin_comments(source)
    violations: list[str] = []

    for match in _DIRECT_ENUM_LABEL_RE.finditer(masked):
        line = source.count("\n", 0, match.start()) + 1
        violations.append(
            f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{line}: "
            f"direct raw enum label '{match.group(0)}' must resolve via stringResource(...labelRes)"
        )

    for match in _RAW_ROUTINE_COPY_RE.finditer(comments_masked):
        line = source.count("\n", 0, match.start()) + 1
        violations.append(
            f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{line}: "
            f"hardcoded routine Copy suffix '{match.group(0)}' must use R.string.automation_routine_copy_name"
        )

    return violations


def find_fixed_dp_rounded_corner_shape_violations(source: str, rel_path: str) -> list[str]:
    """Find hardcoded fixed-dp RoundedCornerShape(<n>.dp) literals in UI screen files."""
    if rel_path.startswith("components/") or rel_path == "SettingsThemeStyle.kt":
        return []
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    for match in _FIXED_DP_ROUNDED_CORNER_SHAPE_RE.finditer(masked):
        line = source.count("\n", 0, match.start()) + 1
        snippet = re.sub(r"\s+", " ", source[match.start() : match.end()])
        violations.append(
            f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_path}:{line}: "
            f"screen files must use look/layout shape tokens instead of hardcoded fixed-dp shape '{snippet}'"
        )
    return violations


def _strip_nested_groups(masked_args: str) -> str:
    """Replace characters inside nested (...), {...}, or [...] groups with spaces."""
    out: list[str] = []
    depth = 0
    for ch in masked_args:
        if ch in "({[":
            depth += 1
            out.append(" ")
        elif ch in ")}]":
            depth = max(0, depth - 1)
            out.append(" ")
        elif depth == 0:
            out.append(ch)
        else:
            out.append("\n" if ch == "\n" else " ")
    return "".join(out)


def find_dialog_properties_insets_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find DialogProperties(...) calls missing decorFitsSystemWindows = false."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    n = len(masked)
    search_from = 0

    while search_from < n:
        match = _DIALOG_PROPERTIES_CALL_RE.search(masked, search_from)
        if match is None:
            break
        search_from = match.end()
        prefix_start = max(0, match.start() - 12)
        if _DECL_PREFIX_RE.search(masked[prefix_start : match.start()]) is not None:
            continue

        open_paren_idx = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren_idx)
        args = masked[open_paren_idx + 1 : call_end - 1] if call_end > open_paren_idx else masked[open_paren_idx + 1 :]
        top_level_args = _strip_nested_groups(args)
        if _DECOR_FITS_SYSTEM_WINDOWS_FALSE_RE.search(top_level_args) is None:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: "
                f"DialogProperties(...) must explicitly set decorFitsSystemWindows = false"
            )

    return violations


def find_scaffold_insets_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find Scaffold(...) calls missing an explicit contentWindowInsets argument."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    n = len(masked)
    search_from = 0

    while search_from < n:
        match = _SCAFFOLD_CALL_RE.search(masked, search_from)
        if match is None:
            break
        search_from = match.end()
        prefix_start = max(0, match.start() - 12)
        if _DECL_PREFIX_RE.search(masked[prefix_start : match.start()]) is not None:
            continue

        open_paren_idx = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren_idx)
        args = masked[open_paren_idx + 1 : call_end - 1] if call_end > open_paren_idx else masked[open_paren_idx + 1 :]
        top_level_args = _strip_nested_groups(args)
        if _CONTENT_WINDOW_INSETS_ARG_RE.search(top_level_args) is None:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: "
                f"Scaffold(...) must explicitly set contentWindowInsets (e.g. safeAreaChromeInsets() or WindowInsets(0, 0, 0, 0))"
            )

    return violations


def load_collect_as_state_allowlist(allowlist_path: Path) -> tuple[dict[str, int], list[str]]:
    """Parse tools/ci/collect_as_state_allowlist.txt into ({repo_rel_path: max_sites}, errors)."""
    allowlist: dict[str, int] = {}
    errors: list[str] = []
    rel_display = COLLECT_AS_STATE_ALLOWLIST_REL_PATH.as_posix()
    for line_no, raw_line in enumerate(allowlist_path.read_text(encoding="utf-8").splitlines(), start=1):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        parts = stripped.split()
        if len(parts) != 2:
            errors.append(
                f"{rel_display}:{line_no}: malformed allowlist entry '{stripped}' "
                f"(expected '<repo-relative-path> <positive-int>')"
            )
            continue
        file_path, budget_str = parts
        try:
            budget = int(budget_str)
        except ValueError:
            errors.append(
                f"{rel_display}:{line_no}: invalid budget '{budget_str}' for '{file_path}' "
                f"(expected a positive integer)"
            )
            continue
        if budget <= 0:
            errors.append(
                f"{rel_display}:{line_no}: allowlist budget for '{file_path}' must be > 0 "
                f"(got {budget}); remove zero-count entries instead"
            )
            continue
        if file_path in allowlist:
            errors.append(f"{rel_display}:{line_no}: duplicate allowlist entry '{file_path}'")
            continue
        allowlist[file_path] = budget
    return allowlist, errors


def find_collect_as_state_violations(
    source: str,
    repo_rel_path: str,
    allowlist: Mapping[str, int] | None = None,
) -> tuple[list[str], int]:
    """Find forbidden or over-budget .collectAsState(...) calls in a production Kotlin file.

    Returns (violations, observed_call_count).
    """
    masked = mask_kotlin_strings_and_comments(source)
    matches = list(_COLLECT_AS_STATE_CALL_RE.finditer(masked))
    count = len(matches)
    if count == 0:
        return [], 0

    budget = allowlist.get(repo_rel_path) if allowlist is not None else None
    if budget is None:
        violations: list[str] = []
        for match in matches:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: production Kotlin code must use "
                f"collectAsStateWithLifecycle() instead of collectAsState()"
            )
        return violations, count

    if count > budget:
        first_line = source.count("\n", 0, matches[0].start()) + 1
        return [
            f"{repo_rel_path}:{first_line}: .collectAsState(...) call count ({count}) exceeds "
            f"allowlist budget ({budget}); migrate new or existing calls to collectAsStateWithLifecycle()"
        ], count

    return [], count


def find_stale_collect_as_state_allowlist_entries(
    observed_counts: Mapping[str, int],
    allowlist: Mapping[str, int],
) -> list[str]:
    """Report allowlisted files that now have 0 .collectAsState(...) calls (or no longer exist)."""
    violations: list[str] = []
    allowlist_rel = COLLECT_AS_STATE_ALLOWLIST_REL_PATH.as_posix()
    for rel_path, budget in sorted(allowlist.items()):
        observed = observed_counts.get(rel_path, 0)
        if observed == 0:
            violations.append(
                f"{rel_path}: stale collectAsState allowlist entry (0 calls remaining, budget={budget}); "
                f"remove it from {allowlist_rel}"
            )
    return violations


def find_themed_bottom_sheet_archetype_violations(source: str, repo_rel_path: str) -> list[str]:
    """Find ThemedBottomSheet(...) calls missing an explicit archetype argument."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    n = len(masked)
    search_from = 0

    while search_from < n:
        match = _THEMED_BOTTOM_SHEET_CALL_RE.search(masked, search_from)
        if match is None:
            break
        search_from = match.end()
        prefix_start = max(0, match.start() - 12)
        if _DECL_PREFIX_RE.search(masked[prefix_start : match.start()]) is not None:
            continue

        open_paren_idx = match.end() - 1
        call_end = _skip_balanced_parens(masked, open_paren_idx)
        args = (
            masked[open_paren_idx + 1 : call_end - 1]
            if call_end > open_paren_idx
            else masked[open_paren_idx + 1 :]
        )
        top_level_args = _strip_nested_groups(args)
        if _ARCHETYPE_ARG_RE.search(top_level_args) is None:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: "
                f"ThemedBottomSheet(...) must explicitly set archetype "
                f"(e.g. AdaptiveSheetArchetype.WORLD_HUD_DRAWER, CONTENT_READER, or CREATIVE_STUDIO)"
            )

    return violations


def find_material_icon_family_and_direction_violations(source: str, rel_ui_path: str) -> list[str]:
    """Find non-Filled Material icon families and non-AutoMirrored directional icons in UI code."""
    masked = mask_kotlin_strings_and_comments(source)
    violations: list[str] = []
    display_path = f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_ui_path}"

    for line_no, line in enumerate(masked.splitlines(), start=1):
        if _NON_FILLED_ICON_IMPORT_RE.match(line):
            violations.append(
                f"{display_path}:{line_no}: forbidden non-Filled Material icon import "
                f"(use LinkpointIcons from app.linkpoint.viewer.theme.LinkpointIcons)"
            )

    for match in _RAW_MATERIAL_ICON_REF_RE.finditer(masked):
        is_auto_mirrored = match.group(1) is not None
        family = match.group(2)
        icon_name = match.group(3)
        line = source.count("\n", 0, match.start()) + 1
        if family != "Filled":
            violations.append(
                f"{display_path}:{line}: forbidden non-Filled Material icon '{match.group(0)}' "
                f"(use canonical LinkpointIcons instead of Icons.{family}.*)"
            )
        elif not is_auto_mirrored and icon_name in _FORBIDDEN_NON_AUTOMIRRORED_DIRECTIONAL_ICONS:
            violations.append(
                f"{display_path}:{line}: forbidden non-AutoMirrored directional Material icon "
                f"'{match.group(0)}' (use LinkpointIcons backed by Icons.AutoMirrored.Filled.* "
                f"so directional icons mirror in RTL layouts)"
            )

    return violations


def load_raw_material_icons_allowlist(allowlist_path: Path) -> tuple[dict[str, int], list[str]]:
    """Parse tools/ci/raw_material_icons_allowlist.txt into ({repo_rel_path: max_sites}, errors)."""
    allowlist: dict[str, int] = {}
    errors: list[str] = []
    rel_display = RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH.as_posix()
    for line_no, raw_line in enumerate(allowlist_path.read_text(encoding="utf-8").splitlines(), start=1):
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        parts = stripped.split()
        if len(parts) != 2:
            errors.append(
                f"{rel_display}:{line_no}: malformed allowlist entry '{stripped}' "
                f"(expected '<repo-relative-path> <positive-int>')"
            )
            continue
        file_path, budget_str = parts
        try:
            budget = int(budget_str)
        except ValueError:
            errors.append(
                f"{rel_display}:{line_no}: invalid budget '{budget_str}' for '{file_path}' "
                f"(expected a positive integer)"
            )
            continue
        if budget <= 0:
            errors.append(
                f"{rel_display}:{line_no}: allowlist budget for '{file_path}' must be > 0 "
                f"(got {budget}); remove zero-count entries instead"
            )
            continue
        if file_path in allowlist:
            errors.append(f"{rel_display}:{line_no}: duplicate allowlist entry '{file_path}'")
            continue
        allowlist[file_path] = budget
    return allowlist, errors


def find_raw_material_icons_violations(
    source: str,
    repo_rel_path: str,
    allowlist: Mapping[str, int] | None = None,
) -> tuple[list[str], int]:
    """Find forbidden or over-budget raw Icons.* references in a UI Kotlin file.

    Returns (violations, observed_ref_count).
    """
    masked = mask_kotlin_strings_and_comments(source)
    matches = list(_RAW_MATERIAL_ICON_REF_RE.finditer(masked))
    count = len(matches)
    if count == 0:
        return [], 0

    budget = allowlist.get(repo_rel_path) if allowlist is not None else None
    if budget is None:
        violations: list[str] = []
        for match in matches:
            line = source.count("\n", 0, match.start()) + 1
            violations.append(
                f"{repo_rel_path}:{line}: new UI code must use LinkpointIcons instead of raw "
                f"'{match.group(0)}'"
            )
        return violations, count

    if count > budget:
        first_line = source.count("\n", 0, matches[0].start()) + 1
        return [
            f"{repo_rel_path}:{first_line}: raw Icons.* reference count ({count}) exceeds "
            f"allowlist budget ({budget}); use LinkpointIcons instead of adding raw Icons.* calls"
        ], count

    return [], count


def find_stale_raw_material_icons_allowlist_entries(
    observed_counts: Mapping[str, int],
    allowlist: Mapping[str, int],
) -> list[str]:
    """Report allowlisted UI files that now have 0 raw Icons.* calls (or no longer exist)."""
    violations: list[str] = []
    allowlist_rel = RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH.as_posix()
    for rel_path, budget in sorted(allowlist.items()):
        observed = observed_counts.get(rel_path, 0)
        if observed == 0:
            violations.append(
                f"{rel_path}: stale raw Icons.* allowlist entry (0 references remaining, budget={budget}); "
                f"remove it from {allowlist_rel}"
            )
    return violations


def check_repo(
    repo_root: Path,
    *,
    collect_as_state_allowlist: Mapping[str, int] | None = None,
    raw_material_icons_allowlist: Mapping[str, int] | None = None,
) -> tuple[list[str], int, int]:
    """Run all thirteen static Kotlin source invariants.

    Returns (violations, ui_files_scanned, main_files_scanned).
    """
    violations: list[str] = []

    ui_dir = repo_root / UI_KOTLIN_REL_PATH
    if not ui_dir.is_dir():
        return [f"missing UI Kotlin directory '{UI_KOTLIN_REL_PATH.as_posix()}'"], 0, 0

    main_dir = repo_root / MAIN_KOTLIN_REL_PATH
    if not main_dir.is_dir():
        return [f"missing production Kotlin directory '{MAIN_KOTLIN_REL_PATH.as_posix()}'"], 0, 0

    main_dirs = [main_dir]
    world_main_dir = repo_root / WORLD_MAIN_KOTLIN_REL_PATH
    if world_main_dir.is_dir():
        main_dirs.append(world_main_dir)

    effective_allowlist: Mapping[str, int]
    if collect_as_state_allowlist is not None:
        effective_allowlist = collect_as_state_allowlist
    else:
        allowlist_path = repo_root / COLLECT_AS_STATE_ALLOWLIST_REL_PATH
        if allowlist_path.is_file():
            parsed_allowlist, parse_errors = load_collect_as_state_allowlist(allowlist_path)
            violations.extend(parse_errors)
            effective_allowlist = parsed_allowlist
        else:
            effective_allowlist = {}

    effective_raw_icons_allowlist: Mapping[str, int]
    if raw_material_icons_allowlist is not None:
        effective_raw_icons_allowlist = raw_material_icons_allowlist
    else:
        raw_icons_allowlist_path = repo_root / RAW_MATERIAL_ICONS_ALLOWLIST_REL_PATH
        if raw_icons_allowlist_path.is_file():
            parsed_raw_icons, raw_icons_errors = load_raw_material_icons_allowlist(
                raw_icons_allowlist_path
            )
            violations.extend(raw_icons_errors)
            effective_raw_icons_allowlist = parsed_raw_icons
        else:
            effective_raw_icons_allowlist = {}

    ui_files = sorted(
        (p for p in ui_dir.rglob("*.kt") if p.is_file()),
        key=lambda p: p.relative_to(ui_dir).as_posix(),
    )
    observed_raw_icon_counts: dict[str, int] = {}
    for kt_file in ui_files:
        rel_ui = kt_file.relative_to(ui_dir).as_posix()
        rel_repo = kt_file.relative_to(repo_root).as_posix()
        source = kt_file.read_text(encoding="utf-8")
        violations.extend(find_raw_compose_dialog_violations(source, rel_ui))
        violations.extend(find_raw_icon_button_or_dropdown_violations(source, rel_ui))
        violations.extend(find_nested_perform_ui_audio_violations(source, rel_ui))
        violations.extend(find_raw_enum_label_or_routine_copy_violations(source, rel_ui))
        violations.extend(find_fixed_dp_rounded_corner_shape_violations(source, rel_ui))
        violations.extend(find_material_icon_family_and_direction_violations(source, rel_ui))
        raw_icon_violations, raw_icon_count = find_raw_material_icons_violations(
            source, rel_repo, effective_raw_icons_allowlist
        )
        violations.extend(raw_icon_violations)
        if raw_icon_count > 0:
            observed_raw_icon_counts[rel_repo] = raw_icon_count
        for line, snippet in find_inverted_fill_max_before_width_in(source):
            violations.append(
                f"{UI_KOTLIN_REL_PATH.as_posix()}/{rel_ui}:{line}: "
                f"inverted fillMaxSize()/fillMaxWidth() before widthIn(max = ...) "
                f"(place widthIn(max = ...) first or use ResponsiveScreenContainer): {snippet}"
            )

    violations.extend(
        find_stale_raw_material_icons_allowlist_entries(
            observed_raw_icon_counts, effective_raw_icons_allowlist
        )
    )

    main_files = sorted(
        (p for d in main_dirs for p in d.rglob("*.kt") if p.is_file()),
        key=lambda p: p.relative_to(repo_root).as_posix(),
    )
    observed_collect_as_state_counts: dict[str, int] = {}
    for kt_file in main_files:
        rel_repo = kt_file.relative_to(repo_root).as_posix()
        source = kt_file.read_text(encoding="utf-8")
        violations.extend(find_android10_version_code_violations(source, rel_repo))
        violations.extend(find_dialog_properties_insets_violations(source, rel_repo))
        violations.extend(find_scaffold_insets_violations(source, rel_repo))
        violations.extend(find_themed_bottom_sheet_archetype_violations(source, rel_repo))
        collect_violations, collect_count = find_collect_as_state_violations(
            source, rel_repo, effective_allowlist
        )
        violations.extend(collect_violations)
        if collect_count > 0:
            observed_collect_as_state_counts[rel_repo] = collect_count

    violations.extend(
        find_stale_collect_as_state_allowlist_entries(
            observed_collect_as_state_counts, effective_allowlist
        )
    )

    return violations, len(ui_files), len(main_files)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Enforce static Kotlin production source invariants."
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    violations, ui_count, main_count = check_repo(repo_root)
    if violations:
        for err in violations:
            sys.stderr.write(f"check_kotlin_source_invariants error: {err}\n")
        return 1

    print(
        f"[check_kotlin_source_invariants] OK: all 13 static Kotlin source invariants passed "
        f"({ui_count} UI file(s), {main_count} production file(s) scanned)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
