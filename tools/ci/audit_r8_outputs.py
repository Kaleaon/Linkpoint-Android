#!/usr/bin/env python3
"""Post-build R8 audit tool for merged configuration, mapping integrity, and APK size.

Inspects the actual release build outputs produced by ``:app:assembleRelease``:
  1. Merged ``configuration.txt``:
     - Fails on unallowlisted ``-dontobfuscate``, ``-dontshrink``, bare ``-dontwarn``,
       or wildcard ``-dontwarn`` directives (e.g. ``-dontwarn **``, ``-dontwarn pkg.**``),
       reporting line numbers and the source AAR/file comment from R8.
     - Matches directives against a versioned JSON allowlist (default:
       ``tools/ci/r8_audit_allowlist.json``) where every entry requires a non-empty
       ``justification``.
     - Verifies required runtime entry-point ``-keep*`` rules exist for Room database
       ``_Impl`` constructors, WorkManager workers, Filament JNI bridges, and ML Kit
       registrars.
  2. ``mapping.txt``:
     - Verifies genuine R8 output via ``# compiler: R8`` metadata, non-trivial mapping
       line count, and ``app.linkpoint.`` class mapping entries while rejecting synthetic
       placeholder notes.
  3. Release APK (``app-release.apk`` or ``app-release-unsigned.apk``):
     - Verifies the APK exists, is non-empty, and stays within the configured byte budget.

Outputs a structured JSON report (``--report-json``) and appends a Markdown summary to
``--step-summary`` (defaulting to ``$GITHUB_STEP_SUMMARY`` when set). Uses only the
Python 3 standard library.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any

DEFAULT_CONFIGURATION_PATH = Path("app/build/outputs/mapping/release/configuration.txt")
DEFAULT_MAPPING_PATH = Path("app/build/outputs/mapping/release/mapping.txt")
DEFAULT_APK_PATH = Path("app/build/outputs/apk/release/app-release.apk")
DEFAULT_UNSIGNED_APK_PATH = Path("app/build/outputs/apk/release/app-release-unsigned.apk")
DEFAULT_ALLOWLIST_PATH = Path(__file__).resolve().parent / "r8_audit_allowlist.json"

DEFAULT_MAX_APK_BYTES = 100 * 1024 * 1024  # 100 MiB (104,857,600 bytes)
DEFAULT_MIN_MAPPING_LINES = 50

SECTION_START_RE = re.compile(
    r"^#\s*The proguard configuration file for the following section is\s+(.+?)\s*$"
)
SECTION_END_RE = re.compile(r"^#\s*End of content from\s+(.+?)\s*$")
R8_COMPILER_HEADER_RE = re.compile(r"(?m)^#\s*compiler:\s*R8\b")
CLASS_MAPPING_LINE_RE = re.compile(r"^[^\s#][^\s]*\s*->\s*\S+:\s*$")
MEMBER_MAPPING_LINE_RE = re.compile(r"^\s+\S.*->\s*\S+\s*$")
APP_LINKPOINT_MAPPING_RE = re.compile(r"(?m)^app\.linkpoint\.[A-Za-z0-9_.$]+\s*->\s*\S+:\s*$")
SYNTHETIC_MAPPING_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"no\s+r8\s+mapping", re.IGNORECASE),
    re.compile(r"release\s+build\s+is\s+not\s+minified", re.IGNORECASE),
    re.compile(r"unobfuscated", re.IGNORECASE),
)


@dataclass(frozen=True)
class RequiredKeepSpec:
    """Definition of a required runtime entry-point keep pattern in configuration.txt."""

    id: str
    description: str
    pattern: str


REQUIRED_KEEP_SPECS: tuple[RequiredKeepSpec, ...] = (
    RequiredKeepSpec(
        id="room_database_impl",
        description="Room database _Impl reflective constructor keep",
        pattern=r"(?m)^\s*-keep\S*\b[^\n]*_Impl\b",
    ),
    RequiredKeepSpec(
        id="workmanager_workers",
        description="WorkManager Worker / ListenableWorker keep",
        pattern=r"(?m)^\s*-keep\S*\b[^\n]*androidx\.work\.(?:ListenableWorker|CoroutineWorker|Worker)\b",
    ),
    RequiredKeepSpec(
        id="filament_jni",
        description="Filament JNI bridge keep",
        pattern=r"(?m)^\s*-keep\S*\b[^\n]*com\.google\.android\.filament\b",
    ),
    RequiredKeepSpec(
        id="mlkit_registrars",
        description="ML Kit registrar / SDK internal keep",
        pattern=r"(?m)^\s*-keep\S*\b[^\n]*com\.google\.mlkit\.",
    ),
)


@dataclass(frozen=True)
class AllowlistEntry:
    """Versioned allowlist entry for an otherwise disallowed R8 directive."""

    directive: str
    justification: str
    source_contains: str = ""


@dataclass(frozen=True)
class AllowlistConfig:
    """Parsed R8 audit allowlist and budget configuration."""

    version: int
    max_apk_bytes: int
    min_mapping_lines: int
    allowed_directives: tuple[AllowlistEntry, ...]


@dataclass(frozen=True)
class DirectiveFinding:
    """Disallowed or allowlisted directive observed in merged configuration.txt."""

    directive: str
    kind: str
    line_number: int
    source: str
    allowlisted: bool
    justification: str = ""


@dataclass(frozen=True)
class AuditReport:
    """Complete structured output of an R8 post-build audit run."""

    ok: bool
    configuration_path: str
    mapping_path: str
    apk_path: str
    allowlist_path: str
    max_apk_bytes: int
    apk_size_bytes: int | None
    min_mapping_lines: int
    mapping_line_count: int
    app_linkpoint_class_count: int
    disallowed_directives: tuple[DirectiveFinding, ...]
    allowlisted_directives: tuple[DirectiveFinding, ...]
    missing_keep_ids: tuple[str, ...]
    matched_keep_ids: tuple[str, ...]
    errors: tuple[str, ...]
    r8_enabled: bool = True
    skipped: bool = False
    skip_reason: str = ""

    def to_dict(self) -> dict[str, Any]:
        return {
            "ok": self.ok,
            "r8_enabled": self.r8_enabled,
            "skipped": self.skipped,
            "skip_reason": self.skip_reason,
            "configuration_path": self.configuration_path,
            "mapping_path": self.mapping_path,
            "apk_path": self.apk_path,
            "allowlist_path": self.allowlist_path,
            "max_apk_bytes": self.max_apk_bytes,
            "apk_size_bytes": self.apk_size_bytes,
            "min_mapping_lines": self.min_mapping_lines,
            "mapping_line_count": self.mapping_line_count,
            "app_linkpoint_class_count": self.app_linkpoint_class_count,
            "disallowed_directives": [asdict(f) for f in self.disallowed_directives],
            "allowlisted_directives": [asdict(f) for f in self.allowlisted_directives],
            "missing_keep_ids": list(self.missing_keep_ids),
            "matched_keep_ids": list(self.matched_keep_ids),
            "errors": list(self.errors),
        }


def normalize_directive(raw: str) -> str:
    """Collapse internal whitespace for stable directive comparison."""
    return " ".join(raw.strip().split())


def load_allowlist(path: Path) -> AllowlistConfig:
    """Load and strictly validate tools/ci/r8_audit_allowlist.json."""
    if not path.is_file():
        raise ValueError(f"R8 audit allowlist file not found: {path}")

    raw = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(raw, dict):
        raise ValueError("R8 audit allowlist must be a JSON object.")

    version = raw.get("version")
    if version != 1:
        raise ValueError(f"R8 audit allowlist version must be 1 (got {version!r}).")

    max_apk_bytes = raw.get("max_apk_bytes", DEFAULT_MAX_APK_BYTES)
    if not isinstance(max_apk_bytes, int) or isinstance(max_apk_bytes, bool) or max_apk_bytes <= 0:
        raise ValueError(f"R8 audit allowlist max_apk_bytes must be a positive integer (got {max_apk_bytes!r}).")

    min_mapping_lines = raw.get("min_mapping_lines", DEFAULT_MIN_MAPPING_LINES)
    if not isinstance(min_mapping_lines, int) or isinstance(min_mapping_lines, bool) or min_mapping_lines <= 0:
        raise ValueError(
            f"R8 audit allowlist min_mapping_lines must be a positive integer (got {min_mapping_lines!r})."
        )

    raw_entries = raw.get("allowed_directives")
    if not isinstance(raw_entries, list):
        raise ValueError("R8 audit allowlist 'allowed_directives' must be a list.")

    entries: list[AllowlistEntry] = []
    for idx, item in enumerate(raw_entries):
        if not isinstance(item, dict):
            raise ValueError(f"R8 audit allowlist entry #{idx} must be an object.")
        directive = item.get("directive")
        justification = item.get("justification")
        source_contains = item.get("source_contains", "")
        if not isinstance(directive, str) or not normalize_directive(directive):
            raise ValueError(f"R8 audit allowlist entry #{idx} must define a non-empty 'directive' string.")
        if not isinstance(justification, str) or not justification.strip():
            raise ValueError(
                f"R8 audit allowlist entry #{idx} ({directive!r}) must define a non-empty 'justification' string."
            )
        if not isinstance(source_contains, str):
            raise ValueError(f"R8 audit allowlist entry #{idx} 'source_contains' must be a string.")
        entries.append(
            AllowlistEntry(
                directive=normalize_directive(directive),
                justification=justification.strip(),
                source_contains=source_contains.strip(),
            )
        )

    return AllowlistConfig(
        version=version,
        max_apk_bytes=max_apk_bytes,
        min_mapping_lines=min_mapping_lines,
        allowed_directives=tuple(entries),
    )


def _strip_comment(line: str) -> str:
    """Remove trailing '#' comment from a ProGuard configuration line."""
    idx = line.find("#")
    if idx != -1:
        return line[:idx]
    return line


def classify_disallowed_directive(normalized_line: str) -> str | None:
    """Return a finding kind if the normalized directive line is disallowed, else None."""
    if not normalized_line.startswith("-"):
        return None

    tokens = normalized_line.split()
    head = tokens[0]

    if head == "-dontobfuscate":
        return "dontobfuscate"
    if head == "-dontshrink":
        return "dontshrink"
    if head == "-dontwarn":
        if len(tokens) == 1:
            return "blanket_dontwarn"
        args_str = " ".join(tokens[1:])
        targets = [part.strip() for part in args_str.split(",")]
        for target in targets:
            if not target or "*" in target:
                return "blanket_dontwarn"
    return None


def _match_allowlist(
    normalized_directive: str,
    source: str,
    allowlist: tuple[AllowlistEntry, ...],
) -> AllowlistEntry | None:
    for entry in allowlist:
        if entry.directive != normalized_directive:
            continue
        if entry.source_contains and entry.source_contains not in source:
            continue
        return entry
    return None


def audit_configuration_text(
    text: str,
    allowlist: tuple[AllowlistEntry, ...],
    required_keeps: tuple[RequiredKeepSpec, ...] = REQUIRED_KEEP_SPECS,
) -> tuple[list[DirectiveFinding], list[DirectiveFinding], list[str], list[str], list[str]]:
    """Audit merged R8 configuration.txt text for disallowed directives and required keeps."""
    disallowed: list[DirectiveFinding] = []
    allowlisted: list[DirectiveFinding] = []
    errors: list[str] = []

    current_source = "<unknown>"
    uncommented_lines: list[str] = []

    for line_number, raw_line in enumerate(text.splitlines(), start=1):
        stripped = raw_line.strip()
        start_match = SECTION_START_RE.match(stripped)
        if start_match:
            current_source = start_match.group(1).strip()
            continue
        if SECTION_END_RE.match(stripped):
            current_source = "<unknown>"
            continue

        code_part = _strip_comment(raw_line)
        uncommented_lines.append(code_part)
        normalized = normalize_directive(code_part)
        if not normalized:
            continue

        kind = classify_disallowed_directive(normalized)
        if kind is None:
            continue

        matched_entry = _match_allowlist(normalized, current_source, allowlist)
        if matched_entry is not None:
            allowlisted.append(
                DirectiveFinding(
                    directive=normalized,
                    kind=kind,
                    line_number=line_number,
                    source=current_source,
                    allowlisted=True,
                    justification=matched_entry.justification,
                )
            )
        else:
            finding = DirectiveFinding(
                directive=normalized,
                kind=kind,
                line_number=line_number,
                source=current_source,
                allowlisted=False,
            )
            disallowed.append(finding)
            errors.append(
                f"Disallowed R8 directive {normalized!r} ({kind}) at configuration.txt:{line_number} "
                f"(source: {current_source})."
            )

    uncommented_text = "\n".join(uncommented_lines)
    matched_keeps: list[str] = []
    missing_keeps: list[str] = []
    for spec in required_keeps:
        if re.search(spec.pattern, uncommented_text):
            matched_keeps.append(spec.id)
        else:
            missing_keeps.append(spec.id)
            errors.append(
                f"Missing required R8 keep pattern '{spec.id}' ({spec.description}) in merged configuration.txt."
            )

    return disallowed, allowlisted, matched_keeps, missing_keeps, errors


def audit_mapping_text(
    text: str,
    min_mapping_lines: int = DEFAULT_MIN_MAPPING_LINES,
) -> tuple[int, int, list[str]]:
    """Verify mapping.txt is genuine R8 output and not a synthetic placeholder."""
    errors: list[str] = []
    stripped = text.strip()
    if not stripped:
        return 0, 0, ["mapping.txt is empty."]

    for pat in SYNTHETIC_MAPPING_PATTERNS:
        if pat.search(text):
            errors.append(
                f"mapping.txt appears to be a synthetic placeholder note (matched {pat.pattern!r})."
            )
            break

    if not R8_COMPILER_HEADER_RE.search(text):
        errors.append("mapping.txt is missing required '# compiler: R8' metadata header.")

    mapping_lines = 0
    for line in text.splitlines():
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        if CLASS_MAPPING_LINE_RE.match(line) or MEMBER_MAPPING_LINE_RE.match(line):
            mapping_lines += 1

    if mapping_lines < min_mapping_lines:
        errors.append(
            f"mapping.txt contains only {mapping_lines} R8 mapping line(s) "
            f"(minimum required: {min_mapping_lines})."
        )

    app_classes = APP_LINKPOINT_MAPPING_RE.findall(text)
    app_class_count = len(app_classes)
    if app_class_count == 0:
        errors.append("mapping.txt contains no 'app.linkpoint.' class mapping entries.")

    return mapping_lines, app_class_count, errors


def _strip_kotlin_comments(text: str) -> str:
    """Remove // line comments and /* ... */ block comments while preserving string literals."""
    out: list[str] = []
    i = 0
    n = len(text)
    in_string = False
    while i < n:
        ch = text[i]
        if in_string:
            out.append(ch)
            if ch == "\\" and i + 1 < n:
                out.append(text[i + 1])
                i += 2
                continue
            if ch == '"':
                in_string = False
            i += 1
            continue
        if ch == '"':
            in_string = True
            out.append(ch)
            i += 1
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "/":
            while i < n and text[i] != "\n":
                i += 1
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "*":
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                if text[i] == "\n":
                    out.append("\n")
                i += 1
            i = min(n, i + 2)
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def detect_release_minify_enabled(build_gradle_path: Path) -> bool | None:
    """Inspect the release { ... } block in app/build.gradle.kts for isMinifyEnabled."""
    if not build_gradle_path.is_file():
        return None
    try:
        raw = build_gradle_path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return None

    stripped = _strip_kotlin_comments(raw)
    for match in re.finditer(r"\brelease\s*\{", stripped):
        depth = 1
        idx = match.end()
        while idx < len(stripped) and depth > 0:
            if stripped[idx] == "{":
                depth += 1
            elif stripped[idx] == "}":
                depth -= 1
            idx += 1
        if depth != 0:
            continue
        block = stripped[match.end() : idx - 1]
        minify_matches = re.findall(r"\bisMinifyEnabled\s*=\s*(true|false)\b", block)
        if minify_matches:
            return minify_matches[-1] == "true"
    return None


def resolve_apk_path(apk_arg: str | Path | None) -> Path:
    """Resolve the release APK path, falling back to unsigned APK when unspecified."""
    if apk_arg is not None and str(apk_arg).strip():
        return Path(apk_arg)
    if DEFAULT_APK_PATH.is_file():
        return DEFAULT_APK_PATH
    if DEFAULT_UNSIGNED_APK_PATH.is_file():
        return DEFAULT_UNSIGNED_APK_PATH
    return DEFAULT_APK_PATH


def audit_r8_outputs(
    configuration_path: Path,
    mapping_path: Path,
    apk_path: Path,
    allowlist_path: Path = DEFAULT_ALLOWLIST_PATH,
    max_apk_bytes_override: int | None = None,
    min_mapping_lines_override: int | None = None,
    required_keeps: tuple[RequiredKeepSpec, ...] = REQUIRED_KEEP_SPECS,
    build_gradle_path: Path | None = None,
) -> AuditReport:
    """Run all R8 post-build audits and return a structured AuditReport."""
    errors: list[str] = []
    disallowed: list[DirectiveFinding] = []
    allowlisted: list[DirectiveFinding] = []
    matched_keeps: list[str] = []
    missing_keeps: list[str] = []
    mapping_line_count = 0
    app_linkpoint_class_count = 0
    apk_size_bytes: int | None = None

    max_apk_bytes = max_apk_bytes_override or DEFAULT_MAX_APK_BYTES
    min_mapping_lines = min_mapping_lines_override or DEFAULT_MIN_MAPPING_LINES
    allowed_entries: tuple[AllowlistEntry, ...] = ()

    try:
        config = load_allowlist(allowlist_path)
        allowed_entries = config.allowed_directives
        if max_apk_bytes_override is None:
            max_apk_bytes = config.max_apk_bytes
        if min_mapping_lines_override is None:
            min_mapping_lines = config.min_mapping_lines
    except Exception as exc:
        errors.append(f"Failed to load R8 audit allowlist ({allowlist_path}): {exc}")

    # Detect whether release R8 minification is intentionally disabled in build.gradle.kts.
    r8_enabled = True
    skip_reason = ""
    if build_gradle_path is not None:
        detected_minify = detect_release_minify_enabled(build_gradle_path)
        if detected_minify is False:
            r8_enabled = False
            skip_reason = (
                f"Release R8 minification is disabled (isMinifyEnabled = false in {build_gradle_path}); "
                "skipping R8 configuration/mapping checks and minified APK size budget."
            )

    if not r8_enabled:
        if not apk_path.is_file():
            errors.append(f"Release APK not found: {apk_path}")
        else:
            try:
                apk_size_bytes = apk_path.stat().st_size
            except OSError as exc:
                errors.append(f"Failed to stat release APK ({apk_path}): {exc}")
            else:
                if apk_size_bytes <= 0:
                    errors.append(f"Release APK is empty (0 bytes): {apk_path}")
        return AuditReport(
            ok=not errors,
            configuration_path=str(configuration_path),
            mapping_path=str(mapping_path),
            apk_path=str(apk_path),
            allowlist_path=str(allowlist_path),
            max_apk_bytes=max_apk_bytes,
            apk_size_bytes=apk_size_bytes,
            min_mapping_lines=min_mapping_lines,
            mapping_line_count=0,
            app_linkpoint_class_count=0,
            disallowed_directives=(),
            allowlisted_directives=(),
            missing_keep_ids=(),
            matched_keep_ids=(),
            errors=tuple(errors),
            r8_enabled=False,
            skipped=True,
            skip_reason=skip_reason,
        )

    # 1. Audit merged configuration.txt
    if not configuration_path.is_file():
        errors.append(f"Merged R8 configuration file not found: {configuration_path}")
        missing_keeps = [spec.id for spec in required_keeps]
    else:
        try:
            config_text = configuration_path.read_text(encoding="utf-8", errors="replace")
        except OSError as exc:
            errors.append(f"Failed to read configuration.txt ({configuration_path}): {exc}")
            missing_keeps = [spec.id for spec in required_keeps]
        else:
            disallowed, allowlisted, matched_keeps, missing_keeps, cfg_errors = audit_configuration_text(
                config_text,
                allowlist=allowed_entries,
                required_keeps=required_keeps,
            )
            errors.extend(cfg_errors)

    # 2. Audit mapping.txt
    if not mapping_path.is_file():
        errors.append(f"R8 mapping file not found: {mapping_path}")
    else:
        try:
            mapping_text = mapping_path.read_text(encoding="utf-8", errors="replace")
        except OSError as exc:
            errors.append(f"Failed to read mapping.txt ({mapping_path}): {exc}")
        else:
            mapping_line_count, app_linkpoint_class_count, map_errors = audit_mapping_text(
                mapping_text,
                min_mapping_lines=min_mapping_lines,
            )
            errors.extend(map_errors)

    # 3. Audit release APK size
    if not apk_path.is_file():
        errors.append(f"Release APK not found: {apk_path}")
    else:
        try:
            apk_size_bytes = apk_path.stat().st_size
        except OSError as exc:
            errors.append(f"Failed to stat release APK ({apk_path}): {exc}")
        else:
            if apk_size_bytes <= 0:
                errors.append(f"Release APK is empty (0 bytes): {apk_path}")
            elif apk_size_bytes > max_apk_bytes:
                actual_mib = apk_size_bytes / (1024 * 1024)
                budget_mib = max_apk_bytes / (1024 * 1024)
                overrun_bytes = apk_size_bytes - max_apk_bytes
                errors.append(
                    f"Release APK size {apk_size_bytes:,} bytes ({actual_mib:.2f} MiB) exceeds budget "
                    f"{max_apk_bytes:,} bytes ({budget_mib:.2f} MiB) by {overrun_bytes:,} bytes."
                )

    return AuditReport(
        ok=not errors,
        configuration_path=str(configuration_path),
        mapping_path=str(mapping_path),
        apk_path=str(apk_path),
        allowlist_path=str(allowlist_path),
        max_apk_bytes=max_apk_bytes,
        apk_size_bytes=apk_size_bytes,
        min_mapping_lines=min_mapping_lines,
        mapping_line_count=mapping_line_count,
        app_linkpoint_class_count=app_linkpoint_class_count,
        disallowed_directives=tuple(disallowed),
        allowlisted_directives=tuple(allowlisted),
        missing_keep_ids=tuple(missing_keeps),
        matched_keep_ids=tuple(matched_keeps),
        errors=tuple(errors),
    )


def format_markdown_summary(report: AuditReport) -> str:
    """Render a concise Markdown summary suitable for $GITHUB_STEP_SUMMARY."""
    if report.skipped:
        status = "SKIPPED (release minification disabled)" if report.ok else "FAIL"
    else:
        status = "PASS" if report.ok else "FAIL"
    apk_size_display = (
        f"{report.apk_size_bytes:,} bytes ({report.apk_size_bytes / (1024 * 1024):.2f} MiB)"
        if report.apk_size_bytes is not None
        else "missing"
    )
    budget_display = f"{report.max_apk_bytes:,} bytes ({report.max_apk_bytes / (1024 * 1024):.2f} MiB)"

    if report.skipped:
        lines = [
            f"## R8 Post-Build Audit: {status}",
            "",
            report.skip_reason,
            "",
            "| Check | Details |",
            "| --- | --- |",
            f"| Release APK presence | {apk_size_display} |",
        ]
    else:
        lines = [
            f"## R8 Post-Build Audit: {status}",
            "",
            "| Check | Details |",
            "| --- | --- |",
            f"| Merged `configuration.txt` directives | {len(report.disallowed_directives)} disallowed, {len(report.allowlisted_directives)} allowlisted |",
            f"| Required keep patterns | {len(report.matched_keep_ids)} matched, {len(report.missing_keep_ids)} missing |",
            f"| `mapping.txt` integrity | {report.mapping_line_count:,} mapping lines (min {report.min_mapping_lines}), {report.app_linkpoint_class_count:,} `app.linkpoint.` classes |",
            f"| Release APK size | {apk_size_display} / budget {budget_display} |",
        ]

    if report.allowlisted_directives:
        lines.append("")
        lines.append("### Allowlisted Directives")
        for item in report.allowlisted_directives:
            lines.append(
                f"- `{item.directive}` (line {item.line_number}, source `{item.source}`): {item.justification}"
            )

    if report.errors:
        lines.append("")
        lines.append("### Audit Failures")
        for err in report.errors:
            lines.append(f"- {err}")

    lines.append("")
    return "\n".join(lines)


def write_report_outputs(
    report: AuditReport,
    report_json_path: Path | None = None,
    step_summary_path: Path | None = None,
) -> None:
    """Persist structured JSON report and append Markdown step summary when requested."""
    if report_json_path is not None:
        report_json_path.parent.mkdir(parents=True, exist_ok=True)
        report_json_path.write_text(
            json.dumps(report.to_dict(), indent=2, sort_keys=True) + "\n",
            encoding="utf-8",
        )

    if step_summary_path is not None:
        step_summary_path.parent.mkdir(parents=True, exist_ok=True)
        with step_summary_path.open("a", encoding="utf-8") as fh:
            fh.write(format_markdown_summary(report))


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Audit merged R8 configuration.txt, mapping.txt, and release APK size."
    )
    parser.add_argument(
        "--configuration",
        default=str(DEFAULT_CONFIGURATION_PATH),
        help="Path to merged R8 configuration.txt.",
    )
    parser.add_argument(
        "--mapping",
        default=str(DEFAULT_MAPPING_PATH),
        help="Path to R8 mapping.txt.",
    )
    parser.add_argument(
        "--apk",
        default="",
        help="Path to release APK (defaults to app-release.apk or app-release-unsigned.apk).",
    )
    parser.add_argument(
        "--allowlist",
        default=str(DEFAULT_ALLOWLIST_PATH),
        help="Path to versioned R8 audit allowlist JSON.",
    )
    parser.add_argument(
        "--max-apk-bytes",
        type=int,
        default=None,
        help="Optional override for maximum allowed release APK size in bytes.",
    )
    parser.add_argument(
        "--min-mapping-lines",
        type=int,
        default=None,
        help="Optional override for minimum required R8 mapping line count.",
    )
    parser.add_argument(
        "--report-json",
        default="",
        help="Optional path to write the structured JSON audit report.",
    )
    parser.add_argument(
        "--build-gradle",
        default="",
        help=(
            "Optional path to app/build.gradle.kts; when its release block sets "
            "isMinifyEnabled = false, R8-only checks and the minified APK budget are skipped."
        ),
    )
    parser.add_argument(
        "--step-summary",
        default=os.environ.get("GITHUB_STEP_SUMMARY", ""),
        help="Optional Markdown summary file path (defaults to $GITHUB_STEP_SUMMARY).",
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_arg_parser().parse_args(argv)

    config_path = Path(args.configuration)
    mapping_path = Path(args.mapping)
    apk_path = resolve_apk_path(args.apk or None)
    allowlist_path = Path(args.allowlist)
    build_gradle_path = Path(args.build_gradle) if args.build_gradle.strip() else None
    report_json_path = Path(args.report_json) if args.report_json.strip() else None
    step_summary_path = Path(args.step_summary) if args.step_summary.strip() else None

    report = audit_r8_outputs(
        configuration_path=config_path,
        mapping_path=mapping_path,
        apk_path=apk_path,
        allowlist_path=allowlist_path,
        max_apk_bytes_override=args.max_apk_bytes,
        min_mapping_lines_override=args.min_mapping_lines,
        build_gradle_path=build_gradle_path,
    )

    write_report_outputs(
        report,
        report_json_path=report_json_path,
        step_summary_path=step_summary_path,
    )

    if report.ok:
        apk_mib = (report.apk_size_bytes or 0) / (1024 * 1024)
        if report.skipped:
            print(
                f"[audit_r8_outputs] SKIPPED: {report.skip_reason} "
                f"Verified unminified release APK exists ({report.apk_size_bytes:,} bytes, {apk_mib:.2f} MiB)."
            )
            return 0
        print(
            f"[audit_r8_outputs] OK: configuration.txt verified "
            f"({len(report.matched_keep_ids)} keeps, {len(report.allowlisted_directives)} allowlisted), "
            f"mapping.txt verified ({report.mapping_line_count} lines, "
            f"{report.app_linkpoint_class_count} app.linkpoint. classes), "
            f"APK size {report.apk_size_bytes:,} bytes ({apk_mib:.2f} MiB <= {report.max_apk_bytes:,} bytes)."
        )
        return 0

    print(
        f"[audit_r8_outputs] FAILED ({len(report.errors)} error(s)):",
        file=sys.stderr,
    )
    for err in report.errors:
        print(f"  - {err}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
