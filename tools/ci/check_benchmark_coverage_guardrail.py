#!/usr/bin/env python3
"""Static CI guardrail enforcing benchmark coverage for native texcomp formats, perf commits, and hot-path files.

Enforces two checks:
1. Native texture compression format coverage:
   Every compressed ``linkpoint::texcomp::Format`` enumerator declared in
   ``app/src/main/cpp/linkpoint_texcomp.h`` (excluding uncompressed pack formats
   ``kRgba8`` / ``kRg8`` and any explicitly allowlisted legacy formats) must be
   referenced in ``app/src/test/cpp/linkpoint_texcomp_benchmark.cpp`` AND emit
   at least one ``summarize_nanos(...)`` metric matching the format name.

2. Conventional ``perf`` commit and hot-path file coverage:
   When commit metadata (or PR title/body) in the inspected diff range contains
   any Conventional Commits ``perf`` prefix (``perf:``, ``perf!:``, or
   ``perf(<scope>):``) OR the diff modifies a tracked hot-path cache/rendering
   file, the change must either touch a benchmark file
   (``*/src/benchmarkTest/*``, ``app/src/test/cpp/*_benchmark.cpp``,
   ``macrobenchmark/*``, or ``tools/ci/benchmark_baseline.json``) or include an
   explicit documented exemption token ``BENCHMARK_EXEMPT: <reason>``.
"""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import re
import subprocess
import sys
from typing import Sequence

TEXCOMP_HEADER_REL = "app/src/main/cpp/linkpoint_texcomp.h"
TEXCOMP_BENCHMARK_REL = "app/src/test/cpp/linkpoint_texcomp_benchmark.cpp"

# Uncompressed pixel packing formats that are not texture compression codecs.
UNCOMPRESSED_TEXCOMP_FORMATS: frozenset[str] = frozenset(
    {
        "kRgba8",
        "kRg8",
    }
)

# Pre-existing compressed formats without dedicated native texcomp benchmarks.
# Must remain empty: every compressed codec in linkpoint_texcomp.h must be benchmarked
# in app/src/test/cpp/linkpoint_texcomp_benchmark.cpp.
LEGACY_ALLOWLISTED_TEXCOMP_FORMATS: frozenset[str] = frozenset()

# Hot-path memory budget, UI blur cache, and texture eviction files whose changes
# require benchmark coverage or an explicit BENCHMARK_EXEMPT reason even without a perf tag.
HOT_PATH_BENCHMARK_FILES: frozenset[str] = frozenset(
    {
        "viewer-contracts/src/main/kotlin/app/linkpoint/viewer/MemoryBudgetProfile.kt",
        "viewer-theme/src/main/kotlin/app/linkpoint/viewer/ui/components/LiquidGlassShaderSources.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/shared/SharedTextureCacheEviction.kt",
        "world/src/main/kotlin/app/linkpoint/viewer/world/shared/SharedTextureCacheCoordinator.kt",
        "core/src/main/kotlin/app/linkpoint/core/image/TextureEviction.kt",
    }
)

_CPP_COMMENT_RE = re.compile(r"//[^\n]*|/\*[\s\S]*?\*/")
_FORMAT_ENUM_RE = re.compile(
    r"\benum\s+class\s+Format\b[^{]*\{([\s\S]*?)\}",
    re.MULTILINE,
)
_ENUMERATOR_RE = re.compile(r"\b(k[A-Za-z0-9_]+)\b")
_SUMMARIZE_NANOS_METRIC_RE = re.compile(
    r'\bsummarize_nanos\s*\(\s*[^,]+,\s*"([^"]+)"',
    re.MULTILINE,
)

PERF_SCOPE_RE = re.compile(
    r"^\s*(?:[-*]\s+)?perf(?:\s*\([^)\r\n]+\))?\s*!?\s*:",
    re.IGNORECASE | re.MULTILINE,
)
EXEMPTION_TOKEN_RE = re.compile(r"\bBENCHMARK_EXEMPT\s*:\s*([^\r\n]+)", re.IGNORECASE)


def _strip_cpp_comments(source: str) -> str:
    return _CPP_COMMENT_RE.sub("", source)


def _normalize_format_token(name: str) -> str:
    """Normalize a Format enumerator (e.g. ``kEacRg11``) or metric name for matching."""
    stripped = name[1:] if name.startswith("k") and len(name) > 1 and name[1].isupper() else name
    return re.sub(r"[^a-z0-9]+", "", stripped.lower())


def extract_texcomp_format_enumerators(header_source: str) -> list[str]:
    """Extract all enumerator names from ``enum class Format`` in linkpoint_texcomp.h."""
    cleaned = _strip_cpp_comments(header_source)
    match = _FORMAT_ENUM_RE.search(cleaned)
    if match is None:
        return []
    body = match.group(1)
    enumerators: list[str] = []
    for entry in body.split(","):
        lhs = entry.split("=", 1)[0].strip()
        if not lhs:
            continue
        ident = _ENUMERATOR_RE.search(lhs)
        if ident is not None:
            enumerators.append(ident.group(1))
    return enumerators


def extract_native_texcomp_benchmark_metrics(benchmark_source: str) -> list[str]:
    """Extract metric string literals passed to ``summarize_nanos`` in linkpoint_texcomp_benchmark.cpp."""
    cleaned = _strip_cpp_comments(benchmark_source)
    return [m.group(1) for m in _SUMMARIZE_NANOS_METRIC_RE.finditer(cleaned)]


def check_native_texcomp_format_coverage(
    repo_root: Path,
    *,
    uncompressed_formats: frozenset[str] = UNCOMPRESSED_TEXCOMP_FORMATS,
    allowlisted_formats: frozenset[str] = LEGACY_ALLOWLISTED_TEXCOMP_FORMATS,
) -> list[str]:
    """Verify every compressed ``linkpoint::texcomp::Format`` enumerator has a native benchmark."""
    resolved_root = Path(repo_root).resolve()
    header_path = resolved_root / TEXCOMP_HEADER_REL
    benchmark_path = resolved_root / TEXCOMP_BENCHMARK_REL
    errors: list[str] = []

    if not header_path.is_file():
        return [f"Missing native texcomp header: {TEXCOMP_HEADER_REL}"]
    if not benchmark_path.is_file():
        return [f"Missing native texcomp benchmark: {TEXCOMP_BENCHMARK_REL}"]

    header_text = header_path.read_text(encoding="utf-8")
    benchmark_text = benchmark_path.read_text(encoding="utf-8")
    cleaned_benchmark = _strip_cpp_comments(benchmark_text)

    enumerators = extract_texcomp_format_enumerators(header_text)
    if not enumerators:
        return [f"Could not locate 'enum class Format' enumerators in {TEXCOMP_HEADER_REL}"]

    metric_names = extract_native_texcomp_benchmark_metrics(benchmark_text)
    normalized_metrics = [_normalize_format_token(m) for m in metric_names]

    excluded = uncompressed_formats | allowlisted_formats
    for fmt in enumerators:
        if fmt in excluded:
            continue
        format_ref_re = re.compile(rf"\bFormat\s*::\s*{re.escape(fmt)}\b")
        has_format_ref = format_ref_re.search(cleaned_benchmark) is not None
        norm_fmt = _normalize_format_token(fmt)
        has_metric = any(norm_fmt in norm_metric for norm_metric in normalized_metrics)
        if not has_format_ref or not has_metric:
            missing_parts = []
            if not has_format_ref:
                missing_parts.append(f"Format::{fmt} benchmark execution")
            if not has_metric:
                missing_parts.append(f"summarize_nanos metric containing '{norm_fmt}'")
            errors.append(
                f"Native texcomp format 'linkpoint::texcomp::Format::{fmt}' in {TEXCOMP_HEADER_REL} "
                f"lacks benchmark coverage in {TEXCOMP_BENCHMARK_REL} "
                f"(missing {' and '.join(missing_parts)})."
            )

    return errors


def _normalize_repo_path(rel_path: str) -> str:
    return rel_path.replace("\\", "/").lstrip("./")


def is_benchmark_coverage_path(rel_path: str) -> bool:
    """Return True if ``rel_path`` represents benchmark source or baseline coverage."""
    normalized = _normalize_repo_path(rel_path)
    if "/src/benchmarkTest/" in f"/{normalized}":
        return True
    if normalized.startswith("app/src/test/cpp/") and normalized.endswith("_benchmark.cpp"):
        return True
    if normalized.startswith("macrobenchmark/"):
        return True
    if normalized == "tools/ci/benchmark_baseline.json":
        return True
    return False


def is_hot_path_benchmark_file(
    rel_path: str,
    *,
    hot_path_files: frozenset[str] = HOT_PATH_BENCHMARK_FILES,
) -> bool:
    """Return True if ``rel_path`` is a tracked hot-path file requiring benchmark coverage."""
    return _normalize_repo_path(rel_path) in hot_path_files


def has_valid_benchmark_exemption(messages: Sequence[str]) -> bool:
    """Return True if any commit/PR message contains ``BENCHMARK_EXEMPT: <non-empty reason>``."""
    for msg in messages:
        for match in EXEMPTION_TOKEN_RE.finditer(msg):
            reason = match.group(1).strip()
            if len(reason) >= 3:
                return True
    return False


def check_perf_commit_benchmark_coverage(
    commit_messages: Sequence[str],
    changed_files: Sequence[str],
) -> list[str]:
    """Require benchmark coverage or explicit exemption for ``perf`` commits and hot-path file edits."""
    matching_subjects: list[str] = []
    for msg in commit_messages:
        if PERF_SCOPE_RE.search(msg):
            first_line = msg.strip().splitlines()[0] if msg.strip() else "<empty>"
            matching_subjects.append(first_line)

    matching_hot_paths: list[str] = sorted(
        {_normalize_repo_path(path) for path in changed_files if is_hot_path_benchmark_file(path)}
    )

    if not matching_subjects and not matching_hot_paths:
        return []

    if any(is_benchmark_coverage_path(path) for path in changed_files):
        return []

    if has_valid_benchmark_exemption(commit_messages):
        return []

    trigger_parts: list[str] = []
    if matching_subjects:
        trigger_parts.append(f"perf commit ({'; '.join(matching_subjects[:3])})")
    if matching_hot_paths:
        trigger_parts.append(f"hot-path file change ({', '.join(matching_hot_paths[:5])})")

    return [
        f"Detected {' and '.join(trigger_parts)} without matching benchmark coverage. "
        f"Add or update a benchmark under */src/benchmarkTest/, app/src/test/cpp/*_benchmark.cpp, "
        f"macrobenchmark/, or tools/ci/benchmark_baseline.json, or document an explicit exemption "
        f"with 'BENCHMARK_EXEMPT: <reason>' in the commit message or PR description."
    ]


def _run_git(repo_root: Path, args: Sequence[str]) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )


def _resolve_git_base_ref(repo_root: Path, explicit_base_ref: str | None) -> str | None:
    candidates: list[str] = []
    if explicit_base_ref:
        candidates.append(explicit_base_ref)
    else:
        env_base = os.environ.get("GITHUB_BASE_REF", "").strip()
        if env_base:
            candidates.extend([f"origin/{env_base}", env_base])
        candidates.extend(["origin/main", "main"])

    for ref in candidates:
        res = _run_git(repo_root, ["rev-parse", "--verify", "--quiet", ref])
        if res.returncode == 0 and res.stdout.strip():
            return ref
    return None


def collect_git_diff_metadata(
    repo_root: Path,
    *,
    base_ref: str | None = None,
    head_ref: str = "HEAD",
) -> tuple[list[str], list[str]]:
    """Collect commit messages and changed file paths between merge-base and ``head_ref``."""
    resolved_root = Path(repo_root).resolve()
    inside = _run_git(resolved_root, ["rev-parse", "--is-inside-work-tree"])
    if inside.returncode != 0:
        return [], []

    resolved_base = _resolve_git_base_ref(resolved_root, base_ref)
    if resolved_base is None:
        return [], []

    merge_base_res = _run_git(resolved_root, ["merge-base", resolved_base, head_ref])
    if merge_base_res.returncode != 0 or not merge_base_res.stdout.strip():
        return [], []
    merge_base = merge_base_res.stdout.strip()

    head_res = _run_git(resolved_root, ["rev-parse", "--verify", head_ref])
    if head_res.returncode != 0 or not head_res.stdout.strip():
        return [], []
    head_sha = head_res.stdout.strip()

    if merge_base == head_sha:
        return [], []

    log_res = _run_git(
        resolved_root,
        ["log", "--format=%B%x1e", f"{merge_base}..{head_sha}"],
    )
    messages: list[str] = []
    if log_res.returncode == 0 and log_res.stdout:
        messages = [chunk.strip() for chunk in log_res.stdout.split("\x1e") if chunk.strip()]

    pr_title = os.environ.get("PR_TITLE", "").strip()
    pr_body = os.environ.get("PR_BODY", "").strip()
    if pr_title or pr_body:
        messages.append(f"{pr_title}\n{pr_body}".strip())

    diff_res = _run_git(
        resolved_root,
        ["diff", "--name-only", f"{merge_base}..{head_sha}"],
    )
    changed_files: list[str] = []
    if diff_res.returncode == 0 and diff_res.stdout:
        changed_files = [line.strip() for line in diff_res.stdout.splitlines() if line.strip()]

    # Include staged/unstaged local edits when inspecting HEAD locally before commit.
    if head_ref == "HEAD":
        wt_res = _run_git(resolved_root, ["status", "--porcelain"])
        if wt_res.returncode == 0 and wt_res.stdout:
            for line in wt_res.stdout.splitlines():
                if len(line) >= 4:
                    path_part = line[3:].strip()
                    if " -> " in path_part:
                        path_part = path_part.split(" -> ", 1)[1].strip()
                    if path_part:
                        changed_files.append(path_part)

    return messages, changed_files


def check_benchmark_coverage_guardrail(
    repo_root: Path,
    *,
    base_ref: str | None = None,
    head_ref: str = "HEAD",
    commit_messages: Sequence[str] | None = None,
    changed_files: Sequence[str] | None = None,
) -> list[str]:
    """Run both native texcomp format and perf/hot-path benchmark coverage checks."""
    errors = check_native_texcomp_format_coverage(repo_root)
    if commit_messages is not None or changed_files is not None:
        msgs = list(commit_messages or [])
        files = list(changed_files or [])
    else:
        msgs, files = collect_git_diff_metadata(
            repo_root,
            base_ref=base_ref,
            head_ref=head_ref,
        )
    errors.extend(check_perf_commit_benchmark_coverage(msgs, files))
    return errors


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Verify native texcomp Format benchmark coverage and require benchmark "
            "coverage or explicit exemption for perf commits and hot-path file changes."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path("."),
        help="Path to repository root (default: current directory).",
    )
    parser.add_argument(
        "--base-ref",
        default=None,
        help="Optional git base ref for perf/hot-path commit range inspection.",
    )
    parser.add_argument(
        "--head-ref",
        default="HEAD",
        help="Git head ref for perf/hot-path commit range inspection (default: HEAD).",
    )
    parser.add_argument(
        "--commit-message",
        action="append",
        default=None,
        help="Explicit commit/PR message(s) to evaluate instead of querying git log.",
    )
    parser.add_argument(
        "--changed-file",
        action="append",
        default=None,
        help="Explicit changed file path(s) to evaluate instead of querying git diff.",
    )
    args = parser.parse_args(argv)

    errors = check_benchmark_coverage_guardrail(
        args.repo_root,
        base_ref=args.base_ref,
        head_ref=args.head_ref,
        commit_messages=args.commit_message,
        changed_files=args.changed_file,
    )
    if errors:
        for err in errors:
            print(f"check_benchmark_coverage_guardrail error: {err}", file=sys.stderr)
        return 1

    print(
        "[check_benchmark_coverage_guardrail] OK: all compressed native texcomp formats, "
        "perf commits, and hot-path file changes satisfy benchmark coverage requirements."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
