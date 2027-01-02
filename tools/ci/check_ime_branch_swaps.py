#!/usr/bin/env python3
"""CI static invariant check guarding against unguarded IME/soft-key/compact-scroll branch swaps.

Scans all production Kotlin source roots (e.g., ``app/src/main/kotlin/``,
``viewer-ui-components/src/main/kotlin/``, ``feature-settings/src/main/kotlin/``,
``viewer-ui-components/src/main/kotlin/``, ``feature-inventory/src/main/kotlin/``,
``viewer-ui-components/src/main/kotlin/``, ``feature-social/src/main/kotlin/``,
``viewer-ui-components/src/main/kotlin/``, ``feature-world-tools/src/main/kotlin/``,
``feature-build-studio/src/main/kotlin/``, ``wear/src/main/kotlin/``, and any
other discovered production module roots) for statement-level ``if/else`` (including
``else if``) blocks and function-scoped complementary ``if (cond) { ... }`` /
``if (!cond) { ... }`` pairs conditioned on IME visibility, soft-key bar visibility,
compact unified scroll, compact height, or chrome unpinning that emit composable UI
in both branches without preserving slot identity via ``movableContentOf``.

Permanent zero-allowlist enforcement: CI fails immediately on any unguarded branch swap
across all production Kotlin source roots.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import sys
from typing import Sequence

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import (  # noqa: E402
    mask_kotlin_strings_and_comments_fast,
    skip_balanced_parens,
    skip_fun_declaration,
)
from kotlin_source_roots import discover_production_kotlin_roots  # noqa: E402

_FAST_CONDITION_SUBSTRINGS: tuple[str, ...] = (
    "imeVisible",
    "ImeVisible",
    "imeOpen",
    "ImeOpen",
    "imeActive",
    "ImeActive",
    "imeBottomPx",
    "ImeBottomPx",
    "imeBottomInsetPx",
    "ImeBottomInsetPx",
    "softKeyBar",
    "SoftKeyBar",
    "unifiedScroll",
    "UnifiedScroll",
    "unifiedChromeScroll",
    "UnifiedChromeScroll",
    "unifiedCompact",
    "UnifiedCompact",
    "nonLazyCompact",
    "NonLazyCompact",
    "compactScroll",
    "CompactScroll",
    "compactHeight",
    "CompactHeight",
    "shouldUnpinChrome",
    "DevicePostureKind",
    "postureKind",
    "PostureKind",
    "isBookPosture",
    "isTabletopPosture",
    "foldingFeature",
    "FoldingFeature",
)

_TEXT_INPUT_COMPOSABLE_NAMES: frozenset[str] = frozenset(
    {
        "TextField",
        "OutlinedTextField",
        "BasicTextField",
        "ThemedTextField",
        "ThemedSearchTextField",
        "LinkpointInlineTextField",
    }
)

_FAST_RESPONSIVE_SUBSTRINGS: tuple[str, ...] = (
    "isCompact",
    "isConstrained",
    "stack",
)

_FAST_FILE_SCAN_SUBSTRINGS: tuple[str, ...] = (
    *_FAST_CONDITION_SUBSTRINGS,
    *_FAST_RESPONSIVE_SUBSTRINGS,
    "movableContentOf",
    "rememberMovableSlot",
    *sorted(_TEXT_INPUT_COMPOSABLE_NAMES),
)

# Condition identifiers tied to IME visibility, soft-key bars, compact unified scroll,
# compact height, chrome unpinning, or foldable posture state.
BRANCH_SWAP_CONDITION_RE = re.compile(
    r"\b[A-Za-z0-9_]*(?:"
    r"imeVisible|ImeVisible|"
    r"imeOpen|ImeOpen|"
    r"imeActive|ImeActive|"
    r"imeBottomPx|ImeBottomPx|"
    r"imeBottomInsetPx|ImeBottomInsetPx|"
    r"softKeyBar|SoftKeyBar|"
    r"unifiedScroll|UnifiedScroll|"
    r"unifiedChromeScroll|UnifiedChromeScroll|"
    r"unifiedCompact|UnifiedCompact|"
    r"nonLazyCompact|NonLazyCompact|"
    r"compactScroll|CompactScroll|"
    r"compactHeight|CompactHeight|"
    r"shouldUnpinChrome|"
    r"DevicePostureKind|postureKind|PostureKind|"
    r"isBookPosture|isTabletopPosture|"
    r"foldingFeature|FoldingFeature"
    r")[A-Za-z0-9_]*\b"
)

# Responsive layout predicates that trigger container reflows (compact width/font-scale,
# hinge-constrained modal panes, and stacked row/column controls).
RESPONSIVE_LAYOUT_CONDITION_RE = re.compile(
    r"\b(?:"
    r"[A-Za-z0-9_]*(?:isCompact|isConstrained)[A-Za-z0-9_]*|"
    r"stack[A-Z][A-Za-z0-9_]*"
    r")\b"
)

# Invocation of a generic composable `content(...)` slot parameter.
_GENERIC_CONTENT_SLOT_CALL_RE = re.compile(r"(?<!\.)\bcontent\s*\(")

# Token scanner for fast block traversal (visits `if`/`when` keywords and `{`/`}` delimiters).
_BLOCK_TOKEN_RE = re.compile(r"\b(?:if|when)\b|\{|\}")
_BRACE_RE = re.compile(r"[{}]")
_PAREN_RE = re.compile(r"[()]")
_FUN_DECL_RE = re.compile(
    r"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_][A-Za-z0-9_.<>?]*\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\("
)
_FUN_SIG_STOP_RE = re.compile(r"[{(;=]|\b(?:fun|class|interface|object|val|var|typealias)\b")
_VAL_LAMBDA_DECL_RE = re.compile(
    r"\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^={}\n]*@Composable[^={}\n]*=\s*\{|=\s*@Composable\s*\{)"
)


def _build_delimiter_map(text: str, regex: re.Pattern[str], open_ch: str) -> dict[int, int]:
    """Build an O(1) lookup mapping each opening delimiter index to end_exclusive."""
    stack: list[int] = []
    matches: dict[int, int] = {}
    for m in regex.finditer(text):
        idx = m.start()
        if text[idx] == open_ch:
            stack.append(idx)
        elif stack:
            matches[stack.pop()] = idx + 1
    return matches


def _find_fun_bodies(
    masked: str,
    paren_map: dict[int, int],
    brace_map: dict[int, int],
) -> tuple[frozenset[int], tuple[tuple[str, int, int], ...]]:
    """Return block-bodied ``fun`` opening ``{`` indices and ``(name, start, end)`` spans."""
    body_braces: set[int] = set()
    fun_bodies: list[tuple[str, int, int]] = []
    n = len(masked)
    for match in _FUN_DECL_RE.finditer(masked):
        name = match.group(1)
        open_paren = match.end() - 1
        close_paren = paren_map.get(open_paren, -1)
        if close_paren < 0:
            continue
        pos = close_paren
        while pos < n:
            stop = _FUN_SIG_STOP_RE.search(masked, pos)
            if stop is None:
                break
            tok = stop.group(0)
            if tok == "(":
                next_pos = paren_map.get(stop.start(), -1)
                if next_pos < 0:
                    break
                pos = next_pos
                continue
            if tok == "{":
                body_braces.add(stop.start())
                end_brace = brace_map.get(stop.start(), -1)
                if end_brace > stop.start():
                    fun_bodies.append((name, stop.start() + 1, end_brace - 1))
            elif tok == "=":
                expr_end = skip_fun_declaration(masked, match.start())
                if expr_end > stop.start() + 1:
                    fun_bodies.append((name, stop.start() + 1, expr_end))
            break
    return frozenset(body_braces), tuple(fun_bodies)


def _find_local_lambda_bodies(
    masked: str,
    brace_map: dict[int, int],
) -> tuple[tuple[str, int, int], ...]:
    """Return ``(name, start, end)`` spans for non-movable local lambda declarations."""
    bodies: list[tuple[str, int, int]] = []
    for match in _VAL_LAMBDA_DECL_RE.finditer(masked):
        name = match.group(1)
        open_brace = match.end() - 1
        end_brace = brace_map.get(open_brace, -1)
        if end_brace <= open_brace:
            continue
        body_start = open_brace + 1
        body_end = end_brace - 1
        body_slice = masked[body_start:body_end]
        if "movableContentOf" in body_slice or "rememberMovableSlot" in body_slice:
            continue
        bodies.append((name, body_start, body_end))
    return tuple(bodies)


def _find_text_input_callables(
    masked: str,
    callable_bodies: Sequence[tuple[str, int, int]],
) -> frozenset[str]:
    """Return direct text-input composables plus same-file callables that transitively host one."""
    if not any(name in masked for name in _TEXT_INPUT_COMPOSABLE_NAMES):
        return frozenset()
    callables: set[str] = set(_TEXT_INPUT_COMPOSABLE_NAMES)
    changed = True
    while changed:
        changed = False
        pattern = re.compile(
            r"\b(" + "|".join(re.escape(name) for name in sorted(callables)) + r")\s*\("
        )
        for name, body_start, body_end in callable_bodies:
            if name in callables:
                continue
            if pattern.search(masked, body_start, body_end):
                callables.add(name)
                changed = True
    return frozenset(callables)


def _compile_text_input_regex(callables: frozenset[str]) -> re.Pattern[str] | None:
    if not callables:
        return None
    return re.compile(
        r"\b(" + "|".join(re.escape(name) for name in sorted(callables)) + r")\s*\("
    )

# Prefix immediately before `if (` indicating a value-expression context rather than a
# statement-level composition branch (e.g. `val x = if (...)`, `modifier = if (...)`,
# `return if (...)`, `-> if (...)`).
_VALUE_CONTEXT_PREFIX_RE = re.compile(r"(?:=|\breturn|->|\(|,|:|\?)\s*$")

# Composable invocation heuristic: PascalCase(...) / PascalCase { ... } or known
# composable content/layout lambda invocations.
_COMPOSABLE_CALL_RE = re.compile(
    r"\b(?:"
    r"[A-Z][A-Za-z0-9_]*\s*(?:<[^>]+>\s*)?[({]|"
    r"(?:render[A-Z][A-Za-z0-9_]*|content|dialogBody|body|header|footer|"
    r"[a-z][A-Za-z0-9_]*(?:Content|Body|Layout|Slot|Pane|Chrome|Header|Footer|"
    r"Sheet|Dialog|Overlay|Grid|List|Section|Panel))\s*\("
    r")"
)

# Non-composable PascalCase types/constructors that commonly appear in pure Modifier,
# PaddingValues, Arrangement, Alignment, or event-handling branches.
_NON_COMPOSABLE_PASCAL_RE = re.compile(
    r"^(?:"
    r"Modifier|PaddingValues|Arrangement|Alignment|Color|Dp|Sp|TextStyle|"
    r"WindowInsets|WindowInsetsSides|Constraints|IntOffset|Offset|Size|Rect|"
    r"RoundedCornerShape|CircleShape|RectangleShape|BorderStroke|"
    r"Key|KeyEvent|KeyEventType|Configuration|Intent|Uri|File|String|"
    r"List|MutableList|Map|MutableMap|Set|MutableSet|Pair|Triple|"
    r"Unit|Boolean|Int|Float|Double|Long|Short|Byte|Char|"
    r"Exception|IllegalStateException|IllegalArgumentException"
    r")\b"
)

# Detects `val <name> = rememberMovableSlot(...)` and
# `val <name> = remember(...) { ... movableContentOf ... }` declarations.
_MOVABLE_DECL_RE = re.compile(
    r"\bval\s+([A-Za-z_][A-Za-z0-9_]*)(?:\s*:[^={}\n]+)?\s*=\s*"
    r"(?:rememberMovableSlot\b|remember\b[^{]*\{[^}]*\bmovableContentOf\b)",
    re.DOTALL,
)


@dataclass(frozen=True)
class BranchSwapFinding:
    rel_path: str
    line: int
    kind: str  # "if-else", "complementary-if", or "when"
    condition: str
    pair_line: int | None = None
    reason: str = "condition"  # "condition", "asymmetric-movable", or "duplicated-text-input"
    detail: str = ""

    def format_diagnostic(self) -> str:
        pair_suffix = f" (paired with line {self.pair_line})" if self.pair_line else ""
        if self.reason == "asymmetric-movable":
            slot_desc = f"`{self.detail}` " if self.detail else ""
            return (
                f"{self.rel_path}:{self.line}: asymmetric movable slot {slot_desc}in "
                f"{self.kind} branch on `{self.condition}`{pair_suffix}. "
                f"Invoke the movable slot in both branches or preserve slot identity with "
                f"`rememberMovableSlot(...)` / `movableContentOf`."
            )
        if self.reason == "duplicated-text-input":
            input_desc = f"`{self.detail}` " if self.detail else ""
            return (
                f"{self.rel_path}:{self.line}: duplicated text-input composable {input_desc}"
                f"across {self.kind} branches on `{self.condition}`{pair_suffix} without "
                f"movableContentOf. Preserve focus and slot identity with "
                f"`rememberMovableSlot(...)` or `remember {{ movableContentOf {{ ... }} }}`."
            )
        if self.reason == "content-slot-swap":
            slot_desc = f"`{self.detail}` " if self.detail else ""
            return (
                f"{self.rel_path}:{self.line}: unguarded generic content slot {slot_desc}"
                f"across {self.kind} branches on `{self.condition}`{pair_suffix} without "
                f"movableContentOf. Keep a single stable container tree or wrap the slot in "
                f"`remember {{ movableContentOf {{ ... }} }}` or `MovableReflowRowOrColumn`."
            )
        return (
            f"{self.rel_path}:{self.line}: unguarded {self.kind} composition branch swap "
            f"on `{self.condition}`{pair_suffix} without movableContentOf. "
            f"Keep a single stable tree around the content slot or wrap the moved slot in "
            f"`remember {{ movableContentOf {{ ... }} }}` or `rememberMovableSlot(...)`."
        )


def _normalize_condition(cond: str) -> str:
    normalized = re.sub(r"\s+", " ", cond.strip())
    while (
        normalized.startswith("(")
        and normalized.endswith(")")
        and skip_balanced_parens(normalized, 0) == len(normalized)
    ):
        normalized = normalized[1:-1].strip()
    return normalized


def _is_complementary_condition(cond_a: str, cond_b: str) -> bool:
    norm_a = _normalize_condition(cond_a)
    norm_b = _normalize_condition(cond_b)
    if not norm_a or not norm_b:
        return False
    if norm_a.startswith("!") and _normalize_condition(norm_a[1:]) == norm_b:
        return True
    if norm_b.startswith("!") and _normalize_condition(norm_b[1:]) == norm_a:
        return True
    return False


def _has_composable_ui(body: str) -> bool:
    for match in _COMPOSABLE_CALL_RE.finditer(body):
        token = match.group(0).strip()
        if _NON_COMPOSABLE_PASCAL_RE.match(token):
            continue
        return True
    return False


def _find_movable_declarations(
    masked: str,
    brace_map: dict[int, int],
) -> tuple[tuple[str, int, int, int], ...]:
    """Return ``(name, decl_pos, scope_start, scope_end)`` for movable slot declarations."""
    if "movableContentOf" not in masked and "rememberMovableSlot" not in masked:
        return ()
    decls: list[tuple[str, int, int, int]] = []
    n = len(masked)
    for match in _MOVABLE_DECL_RE.finditer(masked):
        name = match.group(1)
        decl_pos = match.start()
        scope_start, scope_end = 0, n
        for open_b, close_b in brace_map.items():
            if open_b < decl_pos < close_b and open_b >= scope_start and close_b <= scope_end:
                scope_start, scope_end = open_b, close_b
        decls.append((name, decl_pos, scope_start, scope_end))
    return tuple(decls)


def _in_scope_movable_names(
    movable_decls: Sequence[tuple[str, int, int, int]],
    pos_a: int,
    pos_b: int | None = None,
) -> frozenset[str]:
    """Return movable slot names declared in an enclosing scope before ``pos_a`` (and ``pos_b``)."""
    if not movable_decls:
        return frozenset()
    names: set[str] = set()
    for name, decl_pos, scope_start, scope_end in movable_decls:
        if scope_start <= pos_a < scope_end and decl_pos < pos_a:
            if pos_b is None or (scope_start <= pos_b < scope_end and decl_pos < pos_b):
                names.add(name)
    return frozenset(names)


def _find_movable_slot_usage(
    branch_a: str,
    branch_b: str,
    movable_names: frozenset[str],
) -> tuple[tuple[str, ...], tuple[str, ...]]:
    """Return ``(shared_slots, asymmetric_slots)`` for declared movable slots across two branches."""
    if not movable_names:
        return (), ()
    shared: list[str] = []
    asymmetric: list[str] = []
    for name in sorted(movable_names):
        pattern = re.compile(rf"(?<!\.)\b{re.escape(name)}\b(?!\s*=(?!=))")
        in_a = bool(pattern.search(branch_a))
        in_b = bool(pattern.search(branch_b))
        if in_a and in_b:
            shared.append(name)
        elif in_a or in_b:
            asymmetric.append(name)
    return tuple(shared), tuple(asymmetric)


def _find_duplicated_text_inputs(
    branch_a: str,
    branch_b: str,
    text_input_re: re.Pattern[str] | None,
) -> tuple[str, ...]:
    """Return sorted text-input composable names invoked in both branches, or empty tuple."""
    if text_input_re is None:
        return ()
    calls_a = {m.group(1) for m in text_input_re.finditer(branch_a)}
    if not calls_a:
        return ()
    calls_b = {m.group(1) for m in text_input_re.finditer(branch_b)}
    if not calls_b:
        return ()
    shared = calls_a & calls_b
    if shared:
        return tuple(sorted(shared))
    if (calls_a & _TEXT_INPUT_COMPOSABLE_NAMES) or (calls_b & _TEXT_INPUT_COMPOSABLE_NAMES):
        return tuple(sorted(calls_a | calls_b))
    return ()


def _is_guarded_by_movable_content(
    branch_a: str,
    branch_b: str,
    movable_names: frozenset[str],
    text_input_re: re.Pattern[str] | None = None,
) -> bool:
    shared, asymmetric = _find_movable_slot_usage(branch_a, branch_b, movable_names)
    if not shared or asymmetric:
        return False
    if _find_duplicated_text_inputs(branch_a, branch_b, text_input_re):
        return False
    return True


def _evaluate_branch_pair(
    branch_a: str,
    branch_b: str,
    cond_raw: str,
    movable_names: frozenset[str],
    text_input_re: re.Pattern[str] | None,
    *,
    local_lambda_text_input_re: re.Pattern[str] | None = None,
    check_asymmetric: bool = True,
) -> tuple[str, str] | None:
    """Return ``(reason, detail)`` if ``(branch_a, branch_b)`` is an unguarded swap, else None."""
    if not (_has_composable_ui(branch_a) and _has_composable_ui(branch_b)):
        return None
    _, asymmetric = _find_movable_slot_usage(branch_a, branch_b, movable_names)
    if check_asymmetric and asymmetric:
        return "asymmetric-movable", ", ".join(asymmetric)
    duplicated_inputs = _find_duplicated_text_inputs(branch_a, branch_b, text_input_re)
    if duplicated_inputs:
        return "duplicated-text-input", ", ".join(duplicated_inputs)
    is_responsive_cond = bool(
        BRANCH_SWAP_CONDITION_RE.search(cond_raw)
        or RESPONSIVE_LAYOUT_CONDITION_RE.search(cond_raw)
    )
    if is_responsive_cond and local_lambda_text_input_re is not None:
        duplicated_lambda_inputs = _find_duplicated_text_inputs(
            branch_a, branch_b, local_lambda_text_input_re
        )
        if duplicated_lambda_inputs:
            return "duplicated-text-input", ", ".join(duplicated_lambda_inputs)
    if BRANCH_SWAP_CONDITION_RE.search(cond_raw) and not _is_guarded_by_movable_content(
        branch_a, branch_b, movable_names, text_input_re
    ):
        return "condition", ""
    if (
        RESPONSIVE_LAYOUT_CONDITION_RE.search(cond_raw)
        and _GENERIC_CONTENT_SLOT_CALL_RE.search(branch_a)
        and _GENERIC_CONTENT_SLOT_CALL_RE.search(branch_b)
        and not _is_guarded_by_movable_content(branch_a, branch_b, movable_names, text_input_re)
    ):
        return "content-slot-swap", "content"
    return None


def _extract_else_if_then_body(
    masked: str,
    else_if_pos: int,
    end: int,
    paren_map: dict[int, int],
    brace_map: dict[int, int],
) -> str | None:
    """Return the ``{ ... }`` body of an ``if (...) { ... }`` starting at ``else_if_pos``."""
    if not (else_if_pos + 2 <= end and masked.startswith("if", else_if_pos)):
        return None
    if else_if_pos + 2 < end and (
        masked[else_if_pos + 2].isalnum() or masked[else_if_pos + 2] == "_"
    ):
        return None
    paren_pos = _skip_whitespace(masked, else_if_pos + 2, end)
    if paren_pos >= end or masked[paren_pos] != "(":
        return None
    close_paren = paren_map.get(paren_pos, -1)
    if close_paren < 0 or close_paren > end:
        return None
    then_brace = _skip_whitespace(masked, close_paren, end)
    if then_brace >= end or masked[then_brace] != "{":
        return None
    end_then = brace_map.get(then_brace, -1)
    if end_then < 0 or end_then > end:
        return None
    return masked[then_brace + 1 : end_then - 1]


def _skip_whitespace(text: str, pos: int, end: int) -> int:
    while pos < end and text[pos] in " \t\r\n":
        pos += 1
    return pos


_WHEN_CONTINUATION_BEFORE_RE = re.compile(
    r"(?:,|&&|\|\||==|!=|<=|>=|\?:|\?\.|::|[+\-*/%=<>.]|(?<!\w)(?:!in|!is|in|is))$"
)
_WHEN_CONTINUATION_AFTER_RE = re.compile(
    r"^(?:&&|\|\||==|!=|<=|>=|\?:|\?\.|[+\-*/.<>])"
)


def _split_when_arm_body_and_next_guard(masked: str, body_start: int, next_arrow: int) -> int:
    """Find the split index between a single-expression ``when`` arm body and the next arm guard."""
    paren = brace = bracket = 0
    candidates: list[tuple[int, str]] = []
    i = body_start
    while i < next_arrow:
        ch = masked[i]
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        elif ch == "{":
            brace += 1
        elif ch == "}":
            brace = max(0, brace - 1)
        elif ch == "[":
            bracket += 1
        elif ch == "]":
            bracket = max(0, bracket - 1)
        elif paren == 0 and brace == 0 and bracket == 0 and ch in ("\n", ";"):
            candidates.append((i, ch))
        i += 1

    for pos, sep in reversed(candidates):
        if sep == ";":
            return pos
        before = masked[body_start:pos].rstrip()
        after = masked[pos + 1 : next_arrow].lstrip()
        if not before or not after:
            continue
        if _WHEN_CONTINUATION_BEFORE_RE.search(before):
            continue
        if _WHEN_CONTINUATION_AFTER_RE.search(after):
            continue
        return pos
    return body_start


def _parse_when_arms(
    masked: str,
    body_start: int,
    body_end: int,
    brace_map: dict[int, int],
) -> list[tuple[str, int, int]]:
    """Parse ``when`` arms into ``(guard_raw, arm_body_start, arm_body_end)`` tuples."""
    arrows: list[int] = []
    paren = brace = bracket = 0
    i = body_start
    while i < body_end:
        ch = masked[i]
        if ch == "(":
            paren += 1
        elif ch == ")":
            paren = max(0, paren - 1)
        elif ch == "{":
            brace += 1
        elif ch == "}":
            brace = max(0, brace - 1)
        elif ch == "[":
            bracket += 1
        elif ch == "]":
            bracket = max(0, bracket - 1)
        elif (
            paren == 0
            and brace == 0
            and bracket == 0
            and ch == "-"
            and i + 1 < body_end
            and masked[i + 1] == ">"
        ):
            arrows.append(i)
            i += 2
            continue
        i += 1

    if not arrows:
        return []

    arms: list[tuple[str, int, int]] = []
    guard_start = body_start
    num_arrows = len(arrows)
    for idx, arrow_pos in enumerate(arrows):
        guard_raw = masked[guard_start:arrow_pos].strip()
        arm_start = _skip_whitespace(masked, arrow_pos + 2, body_end)
        if arm_start >= body_end:
            break
        if masked[arm_start] == "{":
            end_brace = brace_map.get(arm_start, -1)
            if end_brace < 0 or end_brace > body_end:
                break
            arms.append((guard_raw, arm_start + 1, end_brace - 1))
            next_guard = _skip_whitespace(masked, end_brace, body_end)
            if next_guard < body_end and masked[next_guard] == ";":
                next_guard += 1
            guard_start = next_guard
        else:
            if idx + 1 < num_arrows:
                split_pos = _split_when_arm_body_and_next_guard(
                    masked, arm_start, arrows[idx + 1]
                )
                arms.append((guard_raw, arm_start, split_pos))
                guard_start = split_pos + 1
            else:
                arms.append((guard_raw, arm_start, body_end))
                guard_start = body_end
    return arms


def _format_when_condition(subject_raw: str, guard_a: str, guard_b: str) -> tuple[str, str]:
    """Return ``(eval_condition, display_condition)`` for a pair of ``when`` arms."""
    norm_subject = _normalize_condition(subject_raw)
    norm_a = _normalize_condition(guard_a)
    norm_b = _normalize_condition(guard_b)
    if norm_subject:
        eval_cond = f"{norm_subject} {norm_a} {norm_b}".strip()
        if BRANCH_SWAP_CONDITION_RE.search(norm_subject) or RESPONSIVE_LAYOUT_CONDITION_RE.search(
            norm_subject
        ):
            return eval_cond, norm_subject
        return eval_cond, norm_subject
    parts = [g for g in (norm_a, norm_b) if g and g != "else"]
    if not parts:
        return "when", "when"
    joined = " / ".join(parts)
    return joined, joined


def _pair_complementary_ifs(
    single_ifs: Sequence[tuple[int, int, str, str]],
    rel_path: str,
    movable_decls: Sequence[tuple[str, int, int, int]],
    text_input_re: re.Pattern[str] | None,
    local_lambda_text_input_re: re.Pattern[str] | None,
    findings: list[BranchSwapFinding],
) -> None:
    matched_indices: set[int] = set()
    for idx_a in range(len(single_ifs)):
        if idx_a in matched_indices:
            continue
        line_a, pos_a, cond_a, body_a = single_ifs[idx_a]
        for idx_b in range(idx_a + 1, len(single_ifs)):
            if idx_b in matched_indices:
                continue
            line_b, pos_b, cond_b, body_b = single_ifs[idx_b]
            if _is_complementary_condition(cond_a, cond_b):
                scoped_movables = _in_scope_movable_names(movable_decls, pos_a, pos_b)
                evaluation = _evaluate_branch_pair(
                    body_a,
                    body_b,
                    cond_a,
                    scoped_movables,
                    text_input_re,
                    local_lambda_text_input_re=local_lambda_text_input_re,
                    check_asymmetric=True,
                )
                if evaluation is not None:
                    reason, detail = evaluation
                    findings.append(
                        BranchSwapFinding(
                            rel_path=rel_path,
                            line=line_a,
                            kind="complementary-if",
                            condition=f"{_normalize_condition(cond_a)} / {_normalize_condition(cond_b)}",
                            pair_line=line_b,
                            reason=reason,
                            detail=detail,
                        )
                    )
                matched_indices.add(idx_a)
                matched_indices.add(idx_b)
                break


def _scan_block(
    source: str,
    masked: str,
    start: int,
    end: int,
    rel_path: str,
    movable_decls: Sequence[tuple[str, int, int, int]],
    text_input_re: re.Pattern[str] | None,
    local_lambda_text_input_re: re.Pattern[str] | None,
    brace_map: dict[int, int],
    paren_map: dict[int, int],
    fun_body_braces: frozenset[int],
    findings: list[BranchSwapFinding],
    function_single_ifs: list[tuple[int, int, str, str]] | None = None,
) -> None:
    pos = start
    local_single_ifs: list[tuple[int, int, str, str]] | None = (
        [] if function_single_ifs is None else None
    )
    active_single_ifs = function_single_ifs if function_single_ifs is not None else local_single_ifs
    # Tracks whether an ongoing `if (...) { ... } else if (...)` chain began in a value context.
    chain_value_context = False

    while pos < end:
        match = _BLOCK_TOKEN_RE.search(masked, pos, end)
        if match is None:
            break
        tok = match.group(0)
        tok_start = match.start()

        if tok == "}":
            chain_value_context = False
            pos = match.end()
            continue

        if tok == "{":
            chain_value_context = False
            close_brace = brace_map.get(tok_start, -1)
            if close_brace < 0 or close_brace > end:
                break
            if tok_start in fun_body_braces:
                fn_single_ifs: list[tuple[int, int, str, str]] = []
                _scan_block(
                    source,
                    masked,
                    tok_start + 1,
                    close_brace - 1,
                    rel_path,
                    movable_decls,
                    text_input_re,
                    local_lambda_text_input_re,
                    brace_map,
                    paren_map,
                    fun_body_braces,
                    findings,
                    fn_single_ifs,
                )
                _pair_complementary_ifs(
                    fn_single_ifs,
                    rel_path,
                    movable_decls,
                    text_input_re,
                    local_lambda_text_input_re,
                    findings,
                )
            else:
                _scan_block(
                    source,
                    masked,
                    tok_start + 1,
                    close_brace - 1,
                    rel_path,
                    movable_decls,
                    text_input_re,
                    local_lambda_text_input_re,
                    brace_map,
                    paren_map,
                    fun_body_braces,
                    findings,
                    function_single_ifs,
                )
            pos = close_brace
            continue

        if tok == "when":
            pre = masked[max(start, tok_start - 24) : tok_start].rstrip()
            is_value_context = bool(_VALUE_CONTEXT_PREFIX_RE.search(pre)) or pre.endswith(".")
            cursor = _skip_whitespace(masked, match.end(), end)
            subject_raw = ""
            if cursor < end and masked[cursor] == "(":
                close_paren = paren_map.get(cursor, -1)
                if close_paren < 0 or close_paren > end:
                    chain_value_context = False
                    pos = match.end()
                    continue
                subject_raw = masked[cursor + 1 : close_paren - 1]
                cursor = _skip_whitespace(masked, close_paren, end)
            if cursor >= end or masked[cursor] != "{":
                chain_value_context = False
                pos = cursor
                continue
            end_when = brace_map.get(cursor, -1)
            if end_when < 0 or end_when > end:
                chain_value_context = False
                pos = cursor
                continue

            arms = _parse_when_arms(masked, cursor + 1, end_when - 1, brace_map)
            for _guard, arm_start, arm_end in arms:
                _scan_block(
                    source,
                    masked,
                    arm_start,
                    arm_end,
                    rel_path,
                    movable_decls,
                    text_input_re,
                    local_lambda_text_input_re,
                    brace_map,
                    paren_map,
                    fun_body_braces,
                    findings,
                    function_single_ifs,
                )

            if not is_value_context and len(arms) >= 2:
                scoped_movables = _in_scope_movable_names(movable_decls, tok_start)
                check_asymmetric = len(arms) == 2
                found_in_when = False
                for idx_a in range(len(arms)):
                    if found_in_when:
                        break
                    guard_a, start_a, end_a = arms[idx_a]
                    body_a = masked[start_a:end_a]
                    for idx_b in range(idx_a + 1, len(arms)):
                        guard_b, start_b, end_b = arms[idx_b]
                        body_b = masked[start_b:end_b]
                        eval_cond, display_cond = _format_when_condition(
                            subject_raw, guard_a, guard_b
                        )
                        if not (
                            BRANCH_SWAP_CONDITION_RE.search(eval_cond)
                            or RESPONSIVE_LAYOUT_CONDITION_RE.search(eval_cond)
                        ):
                            continue
                        evaluation = _evaluate_branch_pair(
                            body_a,
                            body_b,
                            eval_cond,
                            scoped_movables,
                            text_input_re,
                            local_lambda_text_input_re=local_lambda_text_input_re,
                            check_asymmetric=check_asymmetric,
                        )
                        if evaluation is not None:
                            reason, detail = evaluation
                            line = source.count("\n", 0, tok_start) + 1
                            findings.append(
                                BranchSwapFinding(
                                    rel_path=rel_path,
                                    line=line,
                                    kind="when",
                                    condition=display_cond,
                                    reason=reason,
                                    detail=detail,
                                )
                            )
                            found_in_when = True
                            break

            chain_value_context = False
            pos = end_when
            continue

        # tok == "if"
        pre = masked[max(start, tok_start - 24) : tok_start].rstrip()
        is_else_if = pre.endswith("else") and (
            len(pre) == 4 or not (pre[-5].isalnum() or pre[-5] == "_")
        )
        is_value_context = (
            chain_value_context if is_else_if else bool(_VALUE_CONTEXT_PREFIX_RE.search(pre))
        )

        paren_pos = _skip_whitespace(masked, match.end(), end)
        if paren_pos >= end or masked[paren_pos] != "(":
            chain_value_context = False
            pos = match.end()
            continue

        close_paren = paren_map.get(paren_pos, -1)
        if close_paren < 0 or close_paren > end:
            chain_value_context = False
            pos = match.end()
            continue

        cond_raw = masked[paren_pos + 1 : close_paren - 1]
        then_brace = _skip_whitespace(masked, close_paren, end)
        if then_brace >= end or masked[then_brace] != "{":
            chain_value_context = False
            pos = close_paren
            continue

        end_then = brace_map.get(then_brace, -1)
        if end_then < 0 or end_then > end:
            chain_value_context = False
            pos = close_paren
            continue

        then_body = masked[then_brace + 1 : end_then - 1]
        _scan_block(
            source,
            masked,
            then_brace + 1,
            end_then - 1,
            rel_path,
            movable_decls,
            text_input_re,
            local_lambda_text_input_re,
            brace_map,
            paren_map,
            fun_body_braces,
            findings,
            function_single_ifs,
        )

        after_then = _skip_whitespace(masked, end_then, end)
        has_else = (
            after_then + 4 <= end
            and masked.startswith("else", after_then)
            and (
                after_then + 4 >= end
                or not (masked[after_then + 4].isalnum() or masked[after_then + 4] == "_")
            )
        )

        if has_else:
            else_brace = _skip_whitespace(masked, after_then + 4, end)
            if else_brace < end and masked[else_brace] == "{":
                end_else = brace_map.get(else_brace, -1)
                if end_else > 0 and end_else <= end:
                    else_body = masked[else_brace + 1 : end_else - 1]
                    _scan_block(
                        source,
                        masked,
                        else_brace + 1,
                        end_else - 1,
                        rel_path,
                        movable_decls,
                        text_input_re,
                        local_lambda_text_input_re,
                        brace_map,
                        paren_map,
                        fun_body_braces,
                        findings,
                        function_single_ifs,
                    )
                    if not is_value_context:
                        scoped_movables = _in_scope_movable_names(movable_decls, tok_start)
                        evaluation = _evaluate_branch_pair(
                            then_body,
                            else_body,
                            cond_raw,
                            scoped_movables,
                            text_input_re,
                            local_lambda_text_input_re=local_lambda_text_input_re,
                            check_asymmetric=True,
                        )
                        if evaluation is not None:
                            reason, detail = evaluation
                            line = source.count("\n", 0, tok_start) + 1
                            findings.append(
                                BranchSwapFinding(
                                    rel_path=rel_path,
                                    line=line,
                                    kind="if-else",
                                    condition=_normalize_condition(cond_raw),
                                    reason=reason,
                                    detail=detail,
                                )
                            )
                    chain_value_context = False
                    pos = end_else
                    continue
            elif else_brace < end and not is_value_context:
                else_if_body = _extract_else_if_then_body(
                    masked, else_brace, end, paren_map, brace_map
                )
                if else_if_body is not None:
                    scoped_movables = _in_scope_movable_names(movable_decls, tok_start)
                    evaluation = _evaluate_branch_pair(
                        then_body,
                        else_if_body,
                        cond_raw,
                        scoped_movables,
                        text_input_re,
                        local_lambda_text_input_re=local_lambda_text_input_re,
                        check_asymmetric=False,
                    )
                    if evaluation is not None:
                        reason, detail = evaluation
                        line = source.count("\n", 0, tok_start) + 1
                        findings.append(
                            BranchSwapFinding(
                                rel_path=rel_path,
                                line=line,
                                kind="if-else",
                                condition=_normalize_condition(cond_raw),
                                reason=reason,
                                detail=detail,
                            )
                        )

        # Single `if (...) { ... }` without an `else` block: record as candidate for
        # function-scoped complementary `if (cond) { ... }` / `if (!cond) { ... }` pair detection.
        if (
            not has_else
            and not is_value_context
            and _has_composable_ui(then_body)
            and active_single_ifs is not None
        ):
            line = source.count("\n", 0, tok_start) + 1
            active_single_ifs.append((line, tok_start, cond_raw, then_body))

        chain_value_context = is_value_context if has_else else False
        pos = end_then

    if local_single_ifs is not None:
        _pair_complementary_ifs(
            local_single_ifs,
            rel_path,
            movable_decls,
            text_input_re,
            local_lambda_text_input_re,
            findings,
        )


def analyze_kotlin_source(source: str, rel_path: str) -> list[BranchSwapFinding]:
    """Scan a single Kotlin source string and return sorted branch-swap findings."""
    if "if" not in source and "when" not in source:
        return []
    if not any(token in source for token in _FAST_FILE_SCAN_SUBSTRINGS):
        return []
    masked = mask_kotlin_strings_and_comments_fast(source)
    brace_map = _build_delimiter_map(masked, _BRACE_RE, "{")
    paren_map = _build_delimiter_map(masked, _PAREN_RE, "(")
    movable_decls = _find_movable_declarations(masked, brace_map)
    fun_body_braces, fun_bodies = _find_fun_bodies(masked, paren_map, brace_map)
    lambda_bodies = _find_local_lambda_bodies(masked, brace_map)
    text_input_callables = _find_text_input_callables(masked, fun_bodies)
    all_text_input_callables = _find_text_input_callables(masked, (*fun_bodies, *lambda_bodies))
    local_lambda_text_input_callables = all_text_input_callables - text_input_callables
    text_input_re = _compile_text_input_regex(text_input_callables)
    local_lambda_text_input_re = _compile_text_input_regex(local_lambda_text_input_callables)
    if (
        not movable_decls
        and text_input_re is None
        and local_lambda_text_input_re is None
        and not BRANCH_SWAP_CONDITION_RE.search(masked)
        and not RESPONSIVE_LAYOUT_CONDITION_RE.search(masked)
    ):
        return []
    findings: list[BranchSwapFinding] = []
    _scan_block(
        source,
        masked,
        0,
        len(masked),
        rel_path,
        movable_decls,
        text_input_re,
        local_lambda_text_input_re,
        brace_map,
        paren_map,
        fun_body_braces,
        findings,
    )
    findings.sort(key=lambda item: (item.line, item.kind, item.condition))
    return findings


def scan_repository(repo_root: Path) -> list[BranchSwapFinding]:
    """Scan all Kotlin files across discovered production Kotlin source roots."""
    production_roots = discover_production_kotlin_roots(repo_root)
    if not production_roots:
        return []
    all_findings: list[BranchSwapFinding] = []
    for rel_root in production_roots:
        root_dir = repo_root / rel_root
        if not root_dir.is_dir():
            continue
        for kt_file in sorted(root_dir.rglob("*.kt")):
            if not kt_file.is_file():
                continue
            rel_path = kt_file.relative_to(repo_root).as_posix()
            source = kt_file.read_text(encoding="utf-8")
            all_findings.extend(analyze_kotlin_source(source, rel_path))
    return all_findings


def check_ime_branch_swaps(
    repo_root: Path,
) -> tuple[list[str], list[BranchSwapFinding]]:
    """Run the IME/soft-key/compact-scroll branch-swap check against ``repo_root``."""
    findings = scan_repository(repo_root)
    return [f.format_diagnostic() for f in findings], findings


def _default_repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Check production Kotlin source roots for unguarded IME, soft-key bar, "
            "compact unified scroll, and compact-height composition branch swaps "
            "without movableContentOf."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=_default_repo_root(),
        help="Path to the repository root (default: auto-detected).",
    )
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    errors, _findings = check_ime_branch_swaps(repo_root)
    if errors:
        for err in errors:
            print(f"check_ime_branch_swaps error: {err}", file=sys.stderr)
        return 1

    print("[check_ime_branch_swaps] OK: 0 unguarded IME/compact-scroll branch swaps.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
