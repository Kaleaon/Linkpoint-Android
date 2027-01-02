#!/usr/bin/env python3
"""Deterministically export and optionally publish `import-build` and `tests-only` trees.

`import-build` contains only the minimal production Android/Gradle build files.

`tests-only` contains isolated unit/instrumentation/benchmark/live tests, `:mockgrid`,
`:macrobenchmark`, `app/src/benchmark/`, `app/src/main/design-tokens/`,
`core/src/testFixtures/`, `world/src/testFixtures/`, `viewer-data/src/testFixtures/`,
`viewer-host/src/testFixtures/`, `viewer-ui-state/src/testFixtures/`,
`build-logic/src/test/`, `test-vectors/`,
`tools/opensim/`, and `tools/j2k/`, plus a deterministic `SYNC_MANIFEST.json` recording
the exact source `main` commit SHA.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from collections import Counter
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from xml.sax.saxutils import quoteattr

_CI_DIR = str(Path(__file__).resolve().parent)
if _CI_DIR not in sys.path:
    sys.path.insert(0, _CI_DIR)

from import_build_manifest import (  # noqa: E402
    IMPORT_BUILD_EXACT_FILES,
    IMPORT_BUILD_PREFIXES,
    enumerate_import_build_files,
    enumerate_import_build_source_files,
    is_import_build_path,
    is_locale_strings_xml_path,
    normalize_rel_path as _normalize_rel_path,
    project_import_build_files,
    project_import_build_path,
)

IMPORT_BUILD_BRANCH = "import-build"
TESTS_ONLY_BRANCH = "tests-only"
SYNC_MANIFEST_FILENAME = "SYNC_MANIFEST.json"
IMPORT_BUILD_GRADLE_XMX = "-Xmx2560m"
IMPORT_BUILD_GRADLE_WORKERS_MAX = "2"
_GRADLE_JVMARGS_LINE_RE = re.compile(r"^(org\.gradle\.jvmargs\s*=\s*)(.*)$")
_GRADLE_WORKERS_MAX_LINE_RE = re.compile(r"^\s*org\.gradle\.workers\.max\s*=")
_XMX_FLAG_RE = re.compile(r"-Xmx\d+[kKmMgG]\b")
EXTERNAL_TESTS_REPO_ENV = "LINKPOINT_TESTS_REPO"
EXTERNAL_TESTS_TOKEN_ENV = "TESTS_REPO_TOKEN"
EXTERNAL_TESTS_BRANCH = "main"

IMPORT_BUILD_DIR_PREFIXES: tuple[str, ...] = IMPORT_BUILD_PREFIXES

REQUIRED_IMPORT_BUILD_FILES: tuple[str, ...] = (
    "settings.gradle.kts",
    "build.gradle.kts",
    "config/compose-stability/core.conf",
    "config/compose-stability/world.conf",
    "config/compose-stability/viewer-contracts.conf",
    "config/compose-stability/viewer-data.conf",
    "config/compose-stability/media-audio.conf",
    "config/compose-stability/viewer-host.conf",
    "config/compose-stability/viewer-theme.conf",
    "config/compose-stability/viewer-ui-state.conf",
    "gradle.properties",
    "gradle/libs.versions.toml",
    "gradlew",
    "wear-contract/build.gradle.kts",
    "core/build.gradle.kts",
    "viewer-contracts/build.gradle.kts",
    "world/build.gradle.kts",
    "viewer-data/build.gradle.kts",
    "media-audio/build.gradle.kts",
    "viewer-host/build.gradle.kts",
    "viewer-theme/build.gradle.kts",
    "viewer-ui-state/build.gradle.kts",
    "viewer-ui-components/build.gradle.kts",
    "viewer-host-ui/build.gradle.kts",
    "feature-build-studio/build.gradle.kts",
    "feature-settings/build.gradle.kts",
    "feature-inventory/build.gradle.kts",
    "feature-social/build.gradle.kts",
    "feature-world-tools/build.gradle.kts",
    "app/build.gradle.kts",
    "tools/compile_materials.sh",
    "tools/ci/filament_matc.sha256",
    "tools/ci/setup_filament_matc.sh",
)

TESTS_ONLY_DIR_PREFIXES: tuple[str, ...] = (
    "app/src/test/",
    "app/src/androidTest/",
    "app/src/benchmark/",
    "app/src/benchmarkTest/",
    "app/src/main/design-tokens/",
    "build-logic/src/test/",
    "wear-contract/src/test/",
    "core/src/test/",
    "core/src/testFixtures/",
    "core/src/liveTest/",
    "core/src/benchmarkTest/",
    "core/src/settingsTest/",
    "viewer-contracts/src/test/",
    "world/src/test/",
    "world/src/testFixtures/",
    "world/src/benchmarkTest/",
    "viewer-data/src/test/",
    "viewer-data/src/testFixtures/",
    "viewer-data/src/benchmarkTest/",
    "media-audio/src/test/",
    "media-audio/src/benchmarkTest/",
    "viewer-host/src/test/",
    "viewer-host/src/testFixtures/",
    "viewer-theme/src/test/",
    "viewer-ui-state/src/test/",
    "viewer-ui-components/src/test/",
    "viewer-host-ui/src/test/",
    "feature-build-studio/src/test/",
    "feature-settings/src/test/",
    "feature-inventory/src/test/",
    "feature-social/src/test/",
    "feature-world-tools/src/test/",
    "viewer-ui-state/src/testFixtures/",
    "macrobenchmark/",
    "mockgrid/",
    "test-support/",
    "test-vectors/",
    "tools/opensim/",
    "tools/j2k/",
)

TESTS_ONLY_EXACT_FILES: frozenset[str] = frozenset(
    {
        "tools/ci/app_test_shard_timings.json",
        "tools/ci/baseline_common.py",
        "tools/ci/benchmark_baseline.json",
        "tools/ci/canonical_workloads.json",
        "tools/ci/device_baseline_ratchet.json",
        "tools/ci/feature_module_overlay_allowlist.json",
        "tools/ci/frosted_calibration_ratchet_baseline.json",
        "tools/ci/macrobenchmark_baseline.json",
        "tools/ci/macrobenchmark_baseline_physical.json",
        "tools/ci/opensim_live_latency_baseline.json",
        "tools/ci/opensim_workload_baseline.json",
        "tools/ci/opensim_workload_latency_baseline.json",
        "tools/ci/pss_soak_baseline.json",
        "tools/ci/pss_soak_baseline_physical.json",
        "tools/ci/real_dispatcher_test_baseline.txt",
        "tools/ci/report_junit.py",
        "tools/ci/source_scraping_test_allowlist.txt",
        "tools/ci/strict_json.py",
        "tools/ci/thermal_stability_baseline.json",
        "tools/ci/thermal_stability_baseline_physical.json",
        "tools/ci/ui_token_exemption_manifest.json",
    }
)

DEFAULT_AUTHOR_NAME = "github-actions[bot]"
DEFAULT_AUTHOR_EMAIL = "41898282+github-actions[bot]@users.noreply.github.com"
DEFAULT_REMOTE_GIT_MAX_ATTEMPTS = 3
DEFAULT_REMOTE_GIT_INITIAL_BACKOFF_SECONDS = 2.0

_NON_TRANSIENT_GIT_ERROR_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"couldn't find remote ref", re.IGNORECASE),
    re.compile(r"remote ref does not exist", re.IGNORECASE),
    re.compile(r"authentication failed", re.IGNORECASE),
    re.compile(r"could not read (?:username|password)", re.IGNORECASE),
    re.compile(r"permission to .+ denied", re.IGNORECASE),
    re.compile(r"non-fast-forward", re.IGNORECASE),
    re.compile(r"\[\s*rejected\s*\]", re.IGNORECASE),
    re.compile(r"returned error:\s*4\d\d\b", re.IGNORECASE),
    re.compile(r"\bhttp(?:/\d(?:\.\d)?)?\s+4\d\d\b", re.IGNORECASE),
    re.compile(r"repository not found", re.IGNORECASE),
)

_TRANSIENT_GIT_ERROR_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"\b(?:connection|operation|fetch|ssl\s+connection)?\s*timed?\s*out\b", re.IGNORECASE),
    re.compile(r"\bfailed to connect to\b", re.IGNORECASE),
    re.compile(r"\bcould not connect to server\b", re.IGNORECASE),
    re.compile(r"\bconnection refused\b", re.IGNORECASE),
    re.compile(r"\bconnection reset(?:\s+by peer)?\b", re.IGNORECASE),
    re.compile(r"\bconnection closed\b", re.IGNORECASE),
    re.compile(r"\bremote end hung up unexpectedly\b", re.IGNORECASE),
    re.compile(r"\bearly eof\b", re.IGNORECASE),
    re.compile(r"\bunexpected disconnect\b", re.IGNORECASE),
    re.compile(r"\bbroken pipe\b", re.IGNORECASE),
    re.compile(r"\bnetwork is unreachable\b", re.IGNORECASE),
    re.compile(r"\bno route to host\b", re.IGNORECASE),
    re.compile(r"\bcould not resolve host(?:name)?\b", re.IGNORECASE),
    re.compile(r"\btemporary failure in name resolution\b", re.IGNORECASE),
    re.compile(r"\bname or service not known\b", re.IGNORECASE),
    re.compile(r"\bservice(?: temporarily)? unavailable\b", re.IGNORECASE),
    re.compile(r"\btemporarily unavailable\b", re.IGNORECASE),
    re.compile(r"\binternal server error\b", re.IGNORECASE),
    re.compile(r"\bbad gateway\b", re.IGNORECASE),
    re.compile(r"\bgateway timeout\b", re.IGNORECASE),
    re.compile(r"\breturned error:\s*5\d\d\b", re.IGNORECASE),
    re.compile(r"\bhttp(?:/\d(?:\.\d)?)?\s+5\d\d\b", re.IGNORECASE),
    re.compile(r"\brpc failed;\s*(?:curl\b|http\s+5\d\d\b)", re.IGNORECASE),
    re.compile(r"\b(?:gnutls|openssl)\b.*(?:reset|eof|timeout|handshake|recv error)", re.IGNORECASE),
)


class ExportError(RuntimeError):
    """Raised when exporting or publishing sync branches fails."""


@dataclass(frozen=True)
class ExportResult:
    source_sha: str
    source_ref: str
    import_build_dir: Path
    tests_only_dir: Path
    import_build_files: tuple[str, ...]
    tests_only_files: tuple[str, ...]
    manifest_path: Path

    @property
    def import_build_count(self) -> int:
        return len(self.import_build_files)

    @property
    def tests_only_count(self) -> int:
        return len(self.tests_only_files)


def _run_git(
    args: Sequence[str],
    cwd: Path,
    env: dict[str, str] | None = None,
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=cwd,
        env=env,
        capture_output=True,
        text=True,
        check=False,
    )


def _is_transient_git_error(stderr: str) -> bool:
    """Return True if git stderr indicates a retryable transient transport or HTTP 5xx error."""
    if not stderr or not stderr.strip():
        return False
    if any(pattern.search(stderr) for pattern in _NON_TRANSIENT_GIT_ERROR_PATTERNS):
        return False
    return any(pattern.search(stderr) for pattern in _TRANSIENT_GIT_ERROR_PATTERNS)


def _run_git_with_retry(
    args: Sequence[str],
    cwd: Path,
    env: dict[str, str] | None = None,
    *,
    max_attempts: int = DEFAULT_REMOTE_GIT_MAX_ATTEMPTS,
    initial_backoff_seconds: float = DEFAULT_REMOTE_GIT_INITIAL_BACKOFF_SECONDS,
    secret: str | None = None,
    operation: str | None = None,
) -> subprocess.CompletedProcess[str]:
    """Run a remote git command via `_run_git` with bounded exponential backoff on transient errors."""
    attempts = max(1, max_attempts)
    op_label = operation or (f"git {args[0]}" if args else "git")
    last_proc: subprocess.CompletedProcess[str] | None = None

    for attempt in range(1, attempts + 1):
        proc = _run_git(args, cwd=cwd, env=env)
        last_proc = proc
        if proc.returncode == 0:
            return proc
        stderr_text = proc.stderr or ""
        if attempt >= attempts or not _is_transient_git_error(stderr_text):
            return proc
        delay = initial_backoff_seconds * (2 ** (attempt - 1))
        log_msg = _redact_secret(
            f"[export_sync_branches] Transient error during {op_label} "
            f"(attempt {attempt}/{attempts}); retrying in {delay:.1f}s: {stderr_text.strip()}",
            secret,
        )
        print(log_msg, file=sys.stderr)
        time.sleep(delay)

    assert last_proc is not None
    return last_proc


def is_tests_only_path(rel_path: str) -> bool:
    norm = _normalize_rel_path(rel_path)
    return norm in TESTS_ONLY_EXACT_FILES or norm.startswith(TESTS_ONLY_DIR_PREFIXES)


def list_source_files(source_dir: Path) -> list[str]:
    """Return sorted POSIX relative file paths from git index (or filesystem fallback)."""
    in_git = _run_git(["rev-parse", "--is-inside-work-tree"], cwd=source_dir)
    if in_git.returncode == 0 and in_git.stdout.strip() == "true":
        proc = subprocess.run(
            ["git", "ls-files", "-z"],
            cwd=source_dir,
            capture_output=True,
            check=False,
        )
        if proc.returncode != 0:
            stderr = proc.stderr.decode("utf-8", errors="replace").strip()
            raise ExportError(f"git ls-files failed in '{source_dir}': {stderr}")
        entries = [
            _normalize_rel_path(raw.decode("utf-8"))
            for raw in proc.stdout.split(b"\x00")
            if raw
        ]
        return sorted(entries)

    files: list[str] = []
    for root, dirs, filenames in os.walk(source_dir):
        dirs[:] = sorted(d for d in dirs if d not in {".git", ".gradle", "build"})
        root_path = Path(root)
        for name in sorted(filenames):
            rel = (root_path / name).relative_to(source_dir).as_posix()
            files.append(_normalize_rel_path(rel))
    return sorted(files)


def resolve_source_sha(source_dir: Path, explicit_sha: str | None = None) -> str:
    if explicit_sha:
        sha = explicit_sha.strip()
        if not sha:
            raise ExportError("--source-sha must not be empty.")
        return sha
    proc = _run_git(["rev-parse", "HEAD"], cwd=source_dir)
    if proc.returncode != 0:
        raise ExportError(
            f"failed to resolve HEAD commit SHA in '{source_dir}': {proc.stderr.strip()}"
        )
    return proc.stdout.strip()


def directory_bucket(rel_path: str) -> str:
    norm = _normalize_rel_path(rel_path)
    parts = norm.split("/")
    if len(parts) == 1:
        return "<root>"
    if (
        parts[0] in {"app", "core", "media-audio", "viewer-contracts", "viewer-data", "viewer-host", "viewer-theme", "viewer-ui-state", "viewer-ui-components", "viewer-host-ui", "feature-build-studio", "feature-settings", "feature-inventory", "feature-social", "feature-world-tools", "wear", "wear-contract", "world"}
        and len(parts) >= 3
        and parts[1] == "src"
    ):
        return "/".join(parts[:3]) + "/"
    if len(parts) >= 2:
        return parts[0] + "/"
    return "<root>"


def count_files_by_directory(paths: Sequence[str]) -> list[tuple[str, int]]:
    counts: Counter[str] = Counter(directory_bucket(p) for p in paths)
    return sorted(counts.items(), key=lambda item: (-item[1], item[0]))


def format_directory_counts(paths: Sequence[str]) -> str:
    lines = [f"  {bucket}: {count}" for bucket, count in count_files_by_directory(paths)]
    return "\n".join(lines) if lines else "  (empty)"


def _copy_selected_files(source_dir: Path, dest_dir: Path, rel_paths: Sequence[str]) -> None:
    if dest_dir.exists():
        shutil.rmtree(dest_dir)
    dest_dir.mkdir(parents=True, exist_ok=True)

    for rel in rel_paths:
        src = source_dir / rel
        if not src.exists() and not src.is_symlink():
            raise ExportError(f"tracked allowlisted file is missing on disk: {rel}")
        dst = dest_dir / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        if src.is_symlink():
            os.symlink(os.readlink(src), dst)
        else:
            shutil.copy2(src, dst)


def tune_import_build_gradle_properties(text: str) -> str:
    """Tune `org.gradle.jvmargs` down to `-Xmx2560m` and cap workers for 12 GB `import-build` containers.

    `main` keeps `-Xmx5120m` so Android Lint (`lintAnalyzeDebug` / `lintVitalAnalyzeRelease`)
    does not OOM in CI. Because `import-build` skips Android Lint, lowering the Gradle daemon
    heap while preserving `kotlin.daemon.jvmargs` (`-Xmx4g`) and capping concurrent workers
    leaves headroom for parallel native CMake/clang and AAPT2 builds.
    """
    updated_lines: list[str] = []
    found_gradle_jvmargs = False
    found_workers_max = False
    for raw_line in text.splitlines(keepends=True):
        line_ending = ""
        if raw_line.endswith("\r\n"):
            line_body, line_ending = raw_line[:-2], "\r\n"
        elif raw_line.endswith("\n"):
            line_body, line_ending = raw_line[:-1], "\n"
        else:
            line_body = raw_line

        if _GRADLE_WORKERS_MAX_LINE_RE.match(line_body):
            found_workers_max = True

        match = _GRADLE_JVMARGS_LINE_RE.match(line_body)
        if match:
            found_gradle_jvmargs = True
            prefix, value = match.group(1), match.group(2)
            if _XMX_FLAG_RE.search(value):
                new_value = _XMX_FLAG_RE.sub(IMPORT_BUILD_GRADLE_XMX, value, count=1)
            elif value.strip():
                new_value = f"{IMPORT_BUILD_GRADLE_XMX} {value.lstrip()}"
            else:
                new_value = IMPORT_BUILD_GRADLE_XMX
            updated_lines.append(f"{prefix}{new_value}{line_ending}")
        else:
            updated_lines.append(raw_line)

    if not found_gradle_jvmargs:
        if updated_lines and not updated_lines[-1].endswith(("\n", "\r\n")):
            updated_lines.append("\n")
        updated_lines.append(f"org.gradle.jvmargs={IMPORT_BUILD_GRADLE_XMX}\n")

    if not found_workers_max:
        if updated_lines and not updated_lines[-1].endswith(("\n", "\r\n")):
            updated_lines.append("\n")
        updated_lines.append(f"org.gradle.workers.max={IMPORT_BUILD_GRADLE_WORKERS_MAX}\n")

    if not any(line.strip() == "linkpoint.exportedImportBuild=true" for line in updated_lines):
        if updated_lines and not updated_lines[-1].endswith(("\n", "\r\n")):
            updated_lines.append("\n")
        updated_lines.append("linkpoint.exportedImportBuild=true\n")

    return "".join(updated_lines)


def _tune_import_build_gradle_properties(import_dir: Path) -> None:
    props_path = import_dir / "gradle.properties"
    if not props_path.is_file():
        raise ExportError(f"{IMPORT_BUILD_BRANCH} export: missing required gradle.properties")
    original = props_path.read_text(encoding="utf-8")
    tuned = tune_import_build_gradle_properties(original)
    if tuned != original:
        props_path.write_text(tuned, encoding="utf-8")


def _validate_required_import_files(rel_paths: Sequence[str], context: str) -> None:
    present = set(rel_paths)
    missing = [req for req in REQUIRED_IMPORT_BUILD_FILES if req not in present]
    if missing:
        raise ExportError(
            f"{context}: missing required build file(s): {', '.join(missing)}"
        )


_XML_DECLARATION = '<?xml version="1.0" encoding="utf-8"?>'
_CONTAINER_RESOURCE_TAGS: frozenset[str] = frozenset(
    {"plurals", "string-array", "integer-array", "array"}
)


def _format_merged_resources_tree(root: ET.Element) -> None:
    """Apply canonical 4-space indentation without altering text inside <string> elements."""
    children = list(root)
    if not children:
        root.text = None
        return
    root.text = "\n    "
    for idx, child in enumerate(children):
        child.tail = "\n    " if idx < len(children) - 1 else "\n"
        if child.tag in _CONTAINER_RESOURCE_TAGS:
            subchildren = list(child)
            if subchildren:
                child.text = "\n        "
                for sub_idx, sub in enumerate(subchildren):
                    sub.tail = "\n        " if sub_idx < len(subchildren) - 1 else "\n    "


def _ensure_root_xmlns_declarations(xml_body: str, namespaces: dict[str, str]) -> str:
    """Ensure every declared xmlns attribute is present on the serialized <resources> tag."""
    if not namespaces:
        return xml_body
    tag_end = xml_body.find(">")
    if tag_end == -1:
        return xml_body
    self_closing = tag_end > 0 and xml_body[tag_end - 1] == "/"
    open_tag_prefix = xml_body[: tag_end - 1] if self_closing else xml_body[:tag_end]
    open_tag_suffix = xml_body[tag_end - 1 :] if self_closing else xml_body[tag_end:]

    missing_attrs: list[str] = []
    for prefix, uri in sorted(namespaces.items()):
        attr_name = "xmlns" if prefix == "" else f"xmlns:{prefix}"
        if re.search(rf"\b{re.escape(attr_name)}\s*=", open_tag_prefix) is None:
            missing_attrs.append(f"{attr_name}={quoteattr(uri)}")

    if not missing_attrs:
        return xml_body
    return f"{open_tag_prefix} {' '.join(missing_attrs)}{open_tag_suffix}"


def merge_locale_strings_xml(
    source_paths: Sequence[Path],
    *,
    locale_label: str,
) -> str:
    """Deterministically merge per-locale Android strings*.xml files into one strings.xml.

    Uses only Python standard-library XML parsing (`xml.etree.ElementTree`), preserves XML
    declarations and root `<resources>` attributes (including `xmlns:tools`), sorts child
    elements deterministically, and rejects duplicate `(tag, name)` resource keys.
    """
    if not source_paths:
        raise ExportError(f"cannot merge empty strings catalog list for locale '{locale_label}'")

    ordered_sources = sorted(source_paths, key=lambda p: p.as_posix())
    namespaces: dict[str, str] = {}
    root_attribs: dict[str, str] = {}
    seen_keys: dict[tuple[str, str], str] = {}
    collected_children: list[tuple[tuple[str, str, int], ET.Element]] = []
    unnamed_index = 0

    for src_path in ordered_sources:
        if not src_path.exists() and not src_path.is_symlink():
            raise ExportError(f"tracked allowlisted file is missing on disk: {src_path}")

        file_namespaces: dict[str, str] = {}
        root_elem: ET.Element | None = None
        try:
            for event, elem in ET.iterparse(src_path, events=("start-ns", "start")):
                if event == "start-ns":
                    prefix, uri = elem
                    if prefix in file_namespaces and file_namespaces[prefix] != uri:
                        raise ExportError(
                            f"conflicting XML namespace prefix '{prefix}' in {src_path}: "
                            f"{file_namespaces[prefix]!r} vs {uri!r}"
                        )
                    file_namespaces[prefix] = uri
                elif event == "start" and root_elem is None:
                    root_elem = elem
        except ET.ParseError as exc:
            raise ExportError(
                f"invalid XML in locale string catalog '{src_path}': {exc}"
            ) from exc

        if root_elem is None:
            raise ExportError(f"empty XML document in locale string catalog '{src_path}'")
        if root_elem.tag != "resources":
            raise ExportError(
                f"expected <resources> root element in '{src_path}', got <{root_elem.tag}>"
            )

        for prefix, uri in sorted(file_namespaces.items()):
            if prefix in namespaces and namespaces[prefix] != uri:
                raise ExportError(
                    f"conflicting XML namespace prefix '{prefix}' while merging locale "
                    f"'{locale_label}': {namespaces[prefix]!r} vs {uri!r} (in {src_path.name})"
                )
            namespaces[prefix] = uri

        for attr_key, attr_val in sorted(root_elem.attrib.items()):
            if attr_key in root_attribs and root_attribs[attr_key] != attr_val:
                raise ExportError(
                    f"conflicting <resources> attribute '{attr_key}' while merging locale "
                    f"'{locale_label}': {root_attribs[attr_key]!r} vs {attr_val!r} "
                    f"(in {src_path.name})"
                )
            root_attribs[attr_key] = attr_val

        for child in list(root_elem):
            name = child.attrib.get("name")
            if name is not None:
                key = (child.tag, name)
                if key in seen_keys:
                    raise ExportError(
                        f"duplicate <{child.tag} name=\"{name}\"> key while merging locale "
                        f"'{locale_label}' (first in {seen_keys[key]}, duplicate in {src_path.name})"
                    )
                seen_keys[key] = src_path.name
                sort_key = (name, child.tag, 0)
            else:
                unnamed_index += 1
                sort_key = ("", child.tag, unnamed_index)
            collected_children.append((sort_key, child))

    for prefix, uri in sorted(namespaces.items()):
        ET.register_namespace(prefix, uri)

    merged_root = ET.Element("resources", dict(sorted(root_attribs.items())))
    for _, child in sorted(collected_children, key=lambda item: item[0]):
        merged_root.append(child)

    _format_merged_resources_tree(merged_root)
    xml_body = ET.tostring(merged_root, encoding="unicode")
    xml_body = _ensure_root_xmlns_declarations(xml_body, namespaces)
    return f"{_XML_DECLARATION}\n{xml_body}\n"


def _write_merged_locale_strings(
    source_dir: Path,
    import_dir: Path,
    locale_groups: dict[str, list[str]],
) -> None:
    """Merge grouped per-locale strings*.xml source files into staged import_dir."""
    for dest_rel in sorted(locale_groups):
        src_rels = sorted(locale_groups[dest_rel])
        src_paths = [source_dir / rel for rel in src_rels]
        locale_label = Path(dest_rel).parent.name
        merged_xml = merge_locale_strings_xml(src_paths, locale_label=locale_label)
        dst_path = import_dir / dest_rel
        dst_path.parent.mkdir(parents=True, exist_ok=True)
        dst_path.write_text(merged_xml, encoding="utf-8")


def export_sync_trees(
    source_dir: Path,
    output_dir: Path,
    source_sha: str | None = None,
    source_ref: str = "refs/heads/main",
) -> ExportResult:
    resolved_source = source_dir.resolve()
    resolved_output = output_dir.resolve()
    if resolved_output == resolved_source:
        raise ExportError("--output-dir must be distinct from --source-dir.")

    sha = resolve_source_sha(resolved_source, explicit_sha=source_sha)
    try:
        source_import_files = enumerate_import_build_source_files(resolved_source)
    except RuntimeError as exc:
        raise ExportError(str(exc)) from exc
    import_files = project_import_build_files(source_import_files)
    all_files = list_source_files(resolved_source)
    tests_files = sorted(f for f in all_files if is_tests_only_path(f))

    _validate_required_import_files(import_files, f"{IMPORT_BUILD_BRANCH} export")

    import_dir = resolved_output / IMPORT_BUILD_BRANCH
    tests_dir = resolved_output / TESTS_ONLY_BRANCH

    plain_import_files: list[str] = []
    locale_string_groups: dict[str, list[str]] = {}
    for rel in source_import_files:
        if is_locale_strings_xml_path(rel):
            projected = project_import_build_path(rel)
            locale_string_groups.setdefault(projected, []).append(rel)
        else:
            plain_import_files.append(rel)

    _copy_selected_files(resolved_source, import_dir, plain_import_files)
    _write_merged_locale_strings(resolved_source, import_dir, locale_string_groups)
    _tune_import_build_gradle_properties(import_dir)
    _copy_selected_files(resolved_source, tests_dir, tests_files)

    manifest_payload = {
        "schema_version": 1,
        "branch": TESTS_ONLY_BRANCH,
        "source_ref": source_ref,
        "source_sha": sha,
        "import_build_file_count": len(import_files),
        "tests_only_file_count": len(tests_files),
        "tests_only_total_files": len(tests_files) + 1,
        "included_prefixes": list(TESTS_ONLY_DIR_PREFIXES),
        "included_exact_files": sorted(TESTS_ONLY_EXACT_FILES),
    }
    manifest_path = tests_dir / SYNC_MANIFEST_FILENAME
    manifest_path.write_text(
        json.dumps(manifest_payload, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )

    return ExportResult(
        source_sha=sha,
        source_ref=source_ref,
        import_build_dir=import_dir,
        tests_only_dir=tests_dir,
        import_build_files=tuple(import_files),
        tests_only_files=tuple(tests_files),
        manifest_path=manifest_path,
    )


def _count_files_in_dir(root_dir: Path) -> list[str]:
    found: list[str] = []
    for root, dirs, filenames in os.walk(root_dir):
        dirs[:] = sorted(d for d in dirs if d != ".git")
        root_path = Path(root)
        for name in sorted(filenames):
            found.append((root_path / name).relative_to(root_dir).as_posix())
    return sorted(found)


def _build_tree_from_dir(repo_dir: Path, work_tree: Path) -> str:
    git_dir_proc = _run_git(["rev-parse", "--absolute-git-dir"], cwd=repo_dir)
    if git_dir_proc.returncode != 0:
        raise ExportError(f"failed to locate git dir in '{repo_dir}': {git_dir_proc.stderr.strip()}")
    git_dir = git_dir_proc.stdout.strip()

    with tempfile.TemporaryDirectory(prefix="sync-index-") as tmpdir:
        index_path = Path(tmpdir) / "index"
        env = os.environ.copy()
        env["GIT_INDEX_FILE"] = str(index_path)

        add_proc = _run_git(
            ["--git-dir", git_dir, "--work-tree", str(work_tree), "add", "-A", "-f"],
            cwd=repo_dir,
            env=env,
        )
        if add_proc.returncode != 0:
            raise ExportError(f"git add failed for '{work_tree}': {add_proc.stderr.strip()}")

        tree_proc = _run_git(["--git-dir", git_dir, "write-tree"], cwd=repo_dir, env=env)
        if tree_proc.returncode != 0:
            raise ExportError(f"git write-tree failed for '{work_tree}': {tree_proc.stderr.strip()}")
        return tree_proc.stdout.strip()


def _redact_secret(text: str, secret: str | None) -> str:
    if not secret:
        return text
    return text.replace(secret, "***")


_EXTERNAL_REPO_SLUG_RE = re.compile(
    r"^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})/[A-Za-z0-9._-]{1,100}$"
)
_SOURCE_COMMIT_TRAILER_RE = re.compile(r"^Source-Commit:\s*([0-9a-fA-F]{7,64})\s*$")


def _resolve_external_repo_url(repo_spec: str) -> str:
    """Resolve a strict GitHub `owner/repo` slug to its pinned HTTPS remote URL.

    Cleartext HTTP, SSH, file://, local filesystem paths, arbitrary hosts, and
    malformed specs are rejected so `TESTS_REPO_TOKEN` can never be sent to an
    unintended host or protocol.
    """
    cleaned = repo_spec.strip()
    if not cleaned:
        raise ExportError("external tests repository must not be empty.")
    if not _EXTERNAL_REPO_SLUG_RE.fullmatch(cleaned):
        raise ExportError(
            f"invalid external tests repository '{cleaned}': expected strict 'owner/repo' GitHub slug."
        )
    _, repo_name = cleaned.split("/", 1)
    if repo_name in {".", ".."} or repo_name.endswith(".git"):
        raise ExportError(
            f"invalid external tests repository '{cleaned}': expected strict 'owner/repo' GitHub slug."
        )
    return f"https://github.com/{cleaned}.git"


def _mirror_tests_only_to_external_repo(
    tests_dir: Path,
    external_repo: str,
    token: str | None,
    source_sha: str,
    author_name: str = DEFAULT_AUTHOR_NAME,
    author_email: str = DEFAULT_AUTHOR_EMAIL,
    target_branch: str = "main",
    source_repo_dir: Path | None = None,
    source_remote: str = "origin",
) -> str | None:
    """Mirror staged `tests-only` tree to an external repository using an isolated repo."""
    try:
        remote_url = _resolve_external_repo_url(external_repo)
    except ExportError as exc:
        raise ExportError(_redact_secret(str(exc), token)) from exc
    with tempfile.TemporaryDirectory(prefix="sync-external-tests-") as tmpdir:
        tmp_path = Path(tmpdir)
        mirror_repo = tmp_path / "repo"
        mirror_repo.mkdir(parents=True, exist_ok=True)

        env = os.environ.copy()
        env.pop("GIT_ASKPASS", None)
        env.update(
            {
                "GIT_AUTHOR_NAME": author_name,
                "GIT_AUTHOR_EMAIL": author_email,
                "GIT_COMMITTER_NAME": author_name,
                "GIT_COMMITTER_EMAIL": author_email,
                "GIT_TERMINAL_PROMPT": "0",
            }
        )

        if token:
            askpass = tmp_path / "git-askpass.sh"
            askpass.write_text(
                "#!/usr/bin/env sh\n"
                "case \"$1\" in\n"
                "  *Username*) printf '%s\\n' 'x-access-token' ;;\n"
                "  *) printf '%s\\n' \"$LINKPOINT_EXTERNAL_TESTS_TOKEN\" ;;\n"
                "esac\n",
                encoding="utf-8",
            )
            askpass.chmod(stat.S_IRWXU)
            env["GIT_ASKPASS"] = str(askpass)
            env["LINKPOINT_EXTERNAL_TESTS_TOKEN"] = token

        init_proc = _run_git(["init", "-b", target_branch], cwd=mirror_repo, env=env)
        if init_proc.returncode != 0:
            raise ExportError(
                f"external mirror git init failed: {_redact_secret(init_proc.stderr.strip(), token)}"
            )

        remote_add = _run_git(["remote", "add", "external", remote_url], cwd=mirror_repo, env=env)
        if remote_add.returncode != 0:
            raise ExportError(
                f"external mirror git remote add failed: {_redact_secret(remote_add.stderr.strip(), token)}"
            )

        remote_ref = f"refs/remotes/external/{target_branch}"
        ls_proc = _run_git_with_retry(
            ["ls-remote", "--heads", "external", f"refs/heads/{target_branch}"],
            cwd=mirror_repo,
            env=env,
            secret=token,
            operation=f"external mirror git ls-remote ({external_repo})",
        )
        if ls_proc.returncode != 0:
            raise ExportError(
                _redact_secret(
                    f"external mirror git ls-remote for '{external_repo}' failed: {ls_proc.stderr.strip()}",
                    token,
                )
            )

        parent_sha: str | None = None
        if ls_proc.stdout.strip():
            fetch_proc = _run_git_with_retry(
                [
                    "fetch",
                    "--no-tags",
                    "--depth=1",
                    "external",
                    f"refs/heads/{target_branch}:{remote_ref}",
                ],
                cwd=mirror_repo,
                env=env,
                secret=token,
                operation=f"external mirror git fetch ({external_repo})",
            )
            if fetch_proc.returncode != 0:
                raise ExportError(
                    _redact_secret(
                        f"external mirror git fetch from '{external_repo}' failed: {fetch_proc.stderr.strip()}",
                        token,
                    )
                )
            rev_proc = _run_git(["rev-parse", "--verify", remote_ref], cwd=mirror_repo, env=env)
            if rev_proc.returncode != 0 or not rev_proc.stdout.strip():
                raise ExportError(
                    _redact_secret(
                        f"external mirror git rev-parse failed for '{remote_ref}': {rev_proc.stderr.strip()}",
                        token,
                    )
                )
            parent_sha = rev_proc.stdout.strip()

        if parent_sha is not None and source_repo_dir is not None:
            _ensure_monotonic_source_commit(
                repo_dir=source_repo_dir,
                remote=source_remote,
                branch_name=f"{external_repo}:{target_branch}",
                parent_sha=parent_sha,
                source_sha=source_sha,
                parent_repo_dir=mirror_repo,
            )

        tree_sha = _build_tree_from_dir(mirror_repo, tests_dir)
        if parent_sha is not None:
            parent_tree_proc = _run_git(
                ["rev-parse", f"{parent_sha}^{{tree}}"],
                cwd=mirror_repo,
                env=env,
            )
            if parent_tree_proc.returncode == 0 and parent_tree_proc.stdout.strip() == tree_sha:
                return None

        commit_args = ["commit-tree", tree_sha]
        if parent_sha is not None:
            commit_args.extend(["-p", parent_sha])
        commit_args.extend(
            ["-m", f"Sync {TESTS_ONLY_BRANCH} from main ({source_sha[:12]})\n\nSource-Commit: {source_sha}"]
        )
        commit_proc = _run_git(commit_args, cwd=mirror_repo, env=env)
        if commit_proc.returncode != 0:
            raise ExportError(
                f"external mirror git commit-tree failed: {_redact_secret(commit_proc.stderr.strip(), token)}"
            )
        new_sha = commit_proc.stdout.strip()

        push_proc = _run_git_with_retry(
            ["push", remote_url, f"{new_sha}:refs/heads/{target_branch}"],
            cwd=mirror_repo,
            env=env,
            secret=token,
            operation=f"external mirror git push ({external_repo})",
        )
        if push_proc.returncode != 0:
            raise ExportError(
                _redact_secret(
                    f"external mirror git push to '{external_repo}' failed: {push_proc.stderr.strip()}",
                    token,
                )
            )
        return new_sha


def _read_source_commit_trailer(repo_dir: Path, commit_sha: str) -> str | None:
    """Return the `Source-Commit` trailer SHA from `commit_sha`, or None if absent."""
    proc = _run_git(["show", "-s", "--format=%B", commit_sha], cwd=repo_dir)
    if proc.returncode != 0:
        return None
    found: str | None = None
    for line in proc.stdout.splitlines():
        match = _SOURCE_COMMIT_TRAILER_RE.match(line.strip())
        if match:
            found = match.group(1)
    return found


def _ensure_monotonic_source_commit(
    repo_dir: Path,
    remote: str,
    branch_name: str,
    parent_sha: str,
    source_sha: str,
    parent_repo_dir: Path | None = None,
) -> None:
    """Reject publishing `source_sha` if it is strictly older than `parent_sha`'s `Source-Commit`."""
    existing_source_sha = _read_source_commit_trailer(parent_repo_dir or repo_dir, parent_sha)
    if existing_source_sha is None or existing_source_sha == source_sha:
        return

    has_existing = (
        _run_git(["cat-file", "-e", f"{existing_source_sha}^{{commit}}"], cwd=repo_dir).returncode == 0
    )
    shallow_proc = _run_git(["rev-parse", "--is-shallow-repository"], cwd=repo_dir)
    is_shallow = shallow_proc.returncode == 0 and shallow_proc.stdout.strip() == "true"

    if not has_existing or is_shallow:
        fetch_sha = _run_git_with_retry(
            ["fetch", "--no-tags", remote, existing_source_sha],
            cwd=repo_dir,
            operation=f"git fetch ({remote} {existing_source_sha[:12]})",
        )
        if fetch_sha.returncode != 0:
            fallback_args = (
                ["fetch", "--no-tags", "--unshallow", remote, "refs/heads/main"]
                if is_shallow
                else ["fetch", "--no-tags", remote, "refs/heads/main"]
            )
            fallback_proc = _run_git_with_retry(
                fallback_args,
                cwd=repo_dir,
                operation=f"git fetch ({remote} refs/heads/main)",
            )
            if fallback_proc.returncode != 0 and is_shallow:
                _run_git_with_retry(
                    ["fetch", "--no-tags", remote, "refs/heads/main"],
                    cwd=repo_dir,
                    operation=f"git fetch ({remote} refs/heads/main)",
                )

    ancestry_proc = _run_git(
        ["merge-base", "--is-ancestor", source_sha, existing_source_sha],
        cwd=repo_dir,
    )
    if ancestry_proc.returncode == 0:
        raise ExportError(
            f"refusing to regress '{branch_name}': source commit {source_sha} is strictly older "
            f"than already-published Source-Commit {existing_source_sha} on {parent_sha}."
        )
    if ancestry_proc.returncode != 1:
        raise ExportError(
            f"failed to verify Source-Commit ordering for '{branch_name}' "
            f"({source_sha} vs {existing_source_sha}): {ancestry_proc.stderr.strip()}"
        )


def publish_staged_branches(
    repo_dir: Path,
    staging_dir: Path,
    remote: str = "origin",
    source_sha: str | None = None,
    dry_run: bool = False,
    external_tests_repo: str | None = None,
    external_tests_token: str | None = None,
) -> dict[str, str | None]:
    """Commit staged `import-build` and `tests-only` trees and push atomically.

    Returns a mapping ``{branch: new_commit_sha_or_None_if_unchanged}``.
    When ``external_tests_repo`` and ``external_tests_token`` are both non-empty
    and ``dry_run`` is False, mirrors the verified ``tests-only`` tree to the
    external repository's ``main`` branch only after the atomic push to
    ``remote`` succeeds.
    """
    resolved_repo = repo_dir.resolve()
    resolved_staging = staging_dir.resolve()
    sha = resolve_source_sha(resolved_repo, explicit_sha=source_sha)

    import_dir = resolved_staging / IMPORT_BUILD_BRANCH
    tests_dir = resolved_staging / TESTS_ONLY_BRANCH
    for branch_name, branch_dir in (
        (IMPORT_BUILD_BRANCH, import_dir),
        (TESTS_ONLY_BRANCH, tests_dir),
    ):
        if not branch_dir.is_dir():
            raise ExportError(f"staged directory for '{branch_name}' not found: {branch_dir}")

    staged_import_files = _count_files_in_dir(import_dir)
    _validate_required_import_files(staged_import_files, f"staged {IMPORT_BUILD_BRANCH}")

    author_name = os.environ.get("GIT_AUTHOR_NAME", DEFAULT_AUTHOR_NAME)
    author_email = os.environ.get("GIT_AUTHOR_EMAIL", DEFAULT_AUTHOR_EMAIL)
    commit_env = os.environ.copy()
    commit_env.update(
        {
            "GIT_AUTHOR_NAME": author_name,
            "GIT_AUTHOR_EMAIL": author_email,
            "GIT_COMMITTER_NAME": author_name,
            "GIT_COMMITTER_EMAIL": author_email,
        }
    )

    updates: dict[str, str | None] = {}
    push_refspecs: list[str] = []

    for branch_name, branch_dir in (
        (IMPORT_BUILD_BRANCH, import_dir),
        (TESTS_ONLY_BRANCH, tests_dir),
    ):
        remote_ref = f"refs/remotes/{remote}/{branch_name}"
        fetch_proc = _run_git_with_retry(
            ["fetch", "--no-tags", "--depth=1", remote, f"refs/heads/{branch_name}:{remote_ref}"],
            cwd=resolved_repo,
            operation=f"git fetch ({remote} {branch_name})",
        )
        parent_sha: str | None = None
        if fetch_proc.returncode == 0:
            rev_proc = _run_git(["rev-parse", "--verify", remote_ref], cwd=resolved_repo)
            if rev_proc.returncode == 0:
                parent_sha = rev_proc.stdout.strip()

        if parent_sha is not None:
            _ensure_monotonic_source_commit(
                repo_dir=resolved_repo,
                remote=remote,
                branch_name=branch_name,
                parent_sha=parent_sha,
                source_sha=sha,
            )

        tree_sha = _build_tree_from_dir(resolved_repo, branch_dir)

        if parent_sha is not None:
            parent_tree_proc = _run_git(["rev-parse", f"{parent_sha}^{{tree}}"], cwd=resolved_repo)
            if parent_tree_proc.returncode == 0 and parent_tree_proc.stdout.strip() == tree_sha:
                updates[branch_name] = None
                continue

        commit_args = ["commit-tree", tree_sha]
        if parent_sha is not None:
            commit_args.extend(["-p", parent_sha])
        commit_args.extend(["-m", f"Sync {branch_name} from main ({sha[:12]})\n\nSource-Commit: {sha}"])

        commit_proc = _run_git(commit_args, cwd=resolved_repo, env=commit_env)
        if commit_proc.returncode != 0:
            raise ExportError(
                f"git commit-tree failed for '{branch_name}': {commit_proc.stderr.strip()}"
            )
        new_sha = commit_proc.stdout.strip()
        updates[branch_name] = new_sha
        push_refspecs.append(f"{new_sha}:refs/heads/{branch_name}")

    if push_refspecs and not dry_run:
        push_proc = _run_git_with_retry(
            ["push", "--atomic", remote, *push_refspecs],
            cwd=resolved_repo,
            operation=f"atomic git push ({remote})",
        )
        if push_proc.returncode != 0:
            raise ExportError(
                f"atomic git push to '{remote}' failed: {push_proc.stderr.strip()}"
            )

    if external_tests_repo and not external_tests_repo.strip():
        raise ExportError("external tests repository must not be empty.")
    ext_repo = (external_tests_repo or "").strip()
    ext_token = (external_tests_token or "").strip()
    if ext_repo and ext_token and not dry_run:
        _mirror_tests_only_to_external_repo(
            tests_dir=tests_dir,
            external_repo=ext_repo,
            token=ext_token,
            source_sha=sha,
            author_name=author_name,
            author_email=author_email,
            source_repo_dir=resolved_repo,
            source_remote=remote,
        )

    return updates


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="export_sync_branches",
        description=(
            "Export minimal `import-build` and `tests-only` staging trees "
            "from the repository, and optionally publish them atomically to a git remote."
        ),
    )
    parser.add_argument(
        "--source-dir",
        type=Path,
        default=Path.cwd(),
        help="Path to the source repository (default: current working directory).",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=None,
        help="Directory where `import-build/` and `tests-only/` staging trees will be written.",
    )
    parser.add_argument(
        "--publish-from-staging",
        type=Path,
        default=None,
        help=(
            "Create commits from an already-verified staging directory containing "
            "`import-build/` and `tests-only/` and push them atomically to --remote."
        ),
    )
    parser.add_argument(
        "--remote",
        default="origin",
        help="Git remote name for --publish-from-staging (default: origin).",
    )
    parser.add_argument(
        "--source-sha",
        default=None,
        help="Override source commit SHA recorded in SYNC_MANIFEST.json and commit messages.",
    )
    parser.add_argument(
        "--source-ref",
        default="refs/heads/main",
        help="Source ref recorded in SYNC_MANIFEST.json (default: refs/heads/main).",
    )
    parser.add_argument(
        "--external-tests-repo",
        default=None,
        help=(
            "Optional external GitHub repository slug ('owner/repo' only; mapped to "
            "https://github.com/<owner>/<repo>.git) to mirror `tests-only` to after "
            f"atomic push succeeds (defaults to ${EXTERNAL_TESTS_REPO_ENV}; "
            f"requires ${EXTERNAL_TESTS_TOKEN_ENV})."
        ),
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="With --publish-from-staging, create commits locally without pushing to --remote.",
    )
    parser.add_argument(
        "--external-tests-token-env",
        default="TESTS_REPO_TOKEN",
        help="Environment variable holding the token for --external-tests-repo (default: TESTS_REPO_TOKEN).",
    )
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    if args.output_dir is None and args.publish_from_staging is None:
        parser.error("either --output-dir or --publish-from-staging must be specified.")

    try:
        if args.output_dir is not None:
            result = export_sync_trees(
                source_dir=args.source_dir,
                output_dir=args.output_dir,
                source_sha=args.source_sha,
                source_ref=args.source_ref,
            )
            print(
                f"[export_sync_branches] Exported {IMPORT_BUILD_BRANCH}: "
                f"{result.import_build_count} files -> {result.import_build_dir}"
            )
            print("  Per-directory breakdown (import-build):")
            print(format_directory_counts(result.import_build_files))
            print(
                f"[export_sync_branches] Exported {TESTS_ONLY_BRANCH}: "
                f"{result.tests_only_count} files + {SYNC_MANIFEST_FILENAME} "
                f"(source_sha={result.source_sha}) -> {result.tests_only_dir}"
            )
            print("  Per-directory breakdown (tests-only):")
            print(format_directory_counts(result.tests_only_files))

        if args.publish_from_staging is not None:
            external_repo = (
                args.external_tests_repo
                if args.external_tests_repo is not None
                else os.environ.get(EXTERNAL_TESTS_REPO_ENV)
            )
            external_token = os.environ.get(args.external_tests_token_env)
            updates = publish_staged_branches(
                repo_dir=args.source_dir,
                staging_dir=args.publish_from_staging,
                remote=args.remote,
                source_sha=args.source_sha,
                dry_run=args.dry_run,
                external_tests_repo=external_repo,
                external_tests_token=external_token,
            )
            action = "Prepared (dry-run)" if args.dry_run else "Published"
            for branch_name, new_sha in updates.items():
                if new_sha is None:
                    print(f"[export_sync_branches] {branch_name}: unchanged; skipped push.")
                else:
                    print(f"[export_sync_branches] {action} {branch_name} -> {new_sha}")
            ext_repo_clean = (external_repo or "").strip()
            ext_token_clean = (external_token or "").strip()
            if ext_repo_clean and ext_token_clean and not args.dry_run:
                print(
                    f"[export_sync_branches] Mirrored {TESTS_ONLY_BRANCH} to external repo "
                    f"{ext_repo_clean} ({EXTERNAL_TESTS_BRANCH})"
                )
            elif ext_repo_clean and not ext_token_clean:
                print(
                    f"[export_sync_branches] External mirror to '{ext_repo_clean}' skipped "
                    f"({args.external_tests_token_env} unset)."
                )
    except ExportError as exc:
        print(f"export_sync_branches error: {exc}", file=sys.stderr)
        return 1

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
