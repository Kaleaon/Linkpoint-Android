"""Shared Kotlin source-root and Gradle unit-test module discovery for CI guardrails.

Discovers all ``<module>/src/<sourceSet>/kotlin`` directories under a repository
root (skipping ``build``, ``.gradle``, and ``.git``) and classifies them into
explicit guardrail categories so new modules are covered automatically and
unclassified source sets fail unit-test validation loudly instead of bypassing
CI preflight checks.
"""

from __future__ import annotations

from dataclasses import dataclass
import os
from pathlib import Path
import re
import sys
from typing import Sequence

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import strip_kotlin_comments as _strip_kotlin_comments  # noqa: E402

SKIP_DIR_NAMES: frozenset[str] = frozenset({"build", ".gradle", ".git"})

PRODUCTION_SOURCE_SETS: frozenset[str] = frozenset({"main", "mcpSchema"})
TEST_AND_BENCHMARK_SOURCE_SETS: frozenset[str] = frozenset(
    {
        "test",
        "androidTest",
        "benchmarkTest",
        "liveTest",
        "settingsTest",
    }
)
BENCHMARK_MAIN_ROOTS: frozenset[Path] = frozenset(
    {
        Path("macrobenchmark/src/main/kotlin"),
    }
)

# Explicitly documented source-scraping exclusions. Any new testFixtures or
# custom source set must be intentionally classified or added here with a clear
# rationale.
SOURCE_SCRAPING_EXCLUDED_ROOTS: dict[Path, str] = {
    Path("core/src/testFixtures/kotlin"): (
        "Shared core test harness and static scanner fixtures "
        "(e.g. WallClockPollingScanner), not unit tests."
    ),
    Path("world/src/testFixtures/kotlin"): (
        "Shared viewer/world test harness and static scanner fixtures "
        "(e.g. TabletLayoutCoverageScanner), not unit tests."
    ),
    Path("viewer-ui-state/src/testFixtures/kotlin"): (
        "Shared HUD slot layout geometry oracle fixtures for JVM and "
        "Robolectric tests, not unit tests."
    ),
    Path("viewer-data/src/testFixtures/kotlin"): (
        "Shared WebView profile and persistence test fixtures for JVM and "
        "Robolectric tests, not unit tests."
    ),
    Path("viewer-host/src/testFixtures/kotlin"): (
        "Shared ViewerHost and Prefs Robolectric factory fixtures for "
        "extracted library and feature module tests, not unit tests."
    ),
}

# Modules excluded from unit-test forkEvery and Robolectric guardrails.
UNIT_TEST_GUARDRAIL_EXCLUDED_MODULES: dict[str, str] = {
    "build-logic": (
        "Included Gradle convention-plugin build; does not use standard "
        "app/library unit-test fork or Robolectric conventions."
    ),
    "macrobenchmark": (
        "Android com.android.test macrobenchmark module; does not run JVM "
        "unit tests or Robolectric."
    ),
}

_INCLUDE_CALL_RE = re.compile(r"\binclude\s*\(([^)]*)\)", re.DOTALL)
_INCLUDE_BUILD_CALL_RE = re.compile(r"\bincludeBuild\s*\(([^)]*)\)", re.DOTALL)
_QUOTED_STRING_RE = re.compile(r'"([^"]+)"')


@dataclass(frozen=True)
class KotlinSourceRoot:
    """A discovered ``<module>/src/<sourceSet>/kotlin`` directory."""

    module: str
    source_set: str
    rel_path: Path


@dataclass(frozen=True)
class RootClassification:
    """Classification of all discovered Kotlin source roots under a repo root."""

    all_roots: tuple[KotlinSourceRoot, ...]
    production_roots: tuple[KotlinSourceRoot, ...]
    source_scraping_roots: tuple[KotlinSourceRoot, ...]
    source_scraping_excluded_roots: tuple[KotlinSourceRoot, ...]
    unclassified_roots: tuple[KotlinSourceRoot, ...]


@dataclass(frozen=True)
class GradleModuleCrossCheck:
    """Comparison between Gradle modules in settings.gradle.kts and disk roots."""

    settings_modules: frozenset[str]
    discovered_modules: frozenset[str]
    missing_from_settings: frozenset[str]
    missing_from_disk: frozenset[str]


def discover_kotlin_source_roots(repo_root: Path) -> list[KotlinSourceRoot]:
    """Discover all ``<module>/src/<sourceSet>/kotlin`` directories under *repo_root*.

    Skips ``build``, ``.gradle``, and ``.git`` directories and works cleanly on
    synthetic temporary repositories without requiring ``settings.gradle.kts``.
    """
    resolved_root = Path(repo_root).resolve()
    discovered: list[KotlinSourceRoot] = []

    for dirpath, dirnames, _filenames in os.walk(resolved_root):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIR_NAMES)
        current = Path(dirpath)
        rel = current.relative_to(resolved_root)
        parts = rel.parts
        # os.walk does not descend into symlinked directories, so a Kotlin
        # source root reached through a symlink (as the guardrail test
        # fixtures build) never appears as dirpath; record it directly.
        for dirname in dirnames:
            child = current / dirname
            if not child.is_symlink() or not child.is_dir():
                continue
            child_rel = rel / dirname
            child_parts = child_rel.parts
            if (
                len(child_parts) >= 4
                and child_parts[-3] == "src"
                and child_parts[-1] == "kotlin"
            ):
                discovered.append(
                    KotlinSourceRoot(
                        module="/".join(child_parts[:-3]),
                        source_set=child_parts[-2],
                        rel_path=child_rel,
                    )
                )
        if len(parts) >= 4 and parts[-3] == "src" and parts[-1] == "kotlin":
            module = "/".join(parts[:-3])
            source_set = parts[-2]
            discovered.append(
                KotlinSourceRoot(
                    module=module,
                    source_set=source_set,
                    rel_path=rel,
                )
            )
            # Do not descend into a matched Kotlin source root looking for nested roots.
            dirnames.clear()

    discovered.sort(key=lambda root: root.rel_path.as_posix())
    return discovered


def classify_kotlin_source_roots(repo_root: Path) -> RootClassification:
    """Classify all discovered Kotlin source roots into guardrail categories."""
    all_roots = discover_kotlin_source_roots(repo_root)
    production: list[KotlinSourceRoot] = []
    source_scraping: list[KotlinSourceRoot] = []
    source_scraping_excluded: list[KotlinSourceRoot] = []
    unclassified: list[KotlinSourceRoot] = []

    for root in all_roots:
        matched = False
        if root.source_set in PRODUCTION_SOURCE_SETS:
            production.append(root)
            matched = True

        if root.rel_path in SOURCE_SCRAPING_EXCLUDED_ROOTS:
            source_scraping_excluded.append(root)
            matched = True
        elif (
            root.source_set in TEST_AND_BENCHMARK_SOURCE_SETS
            or root.rel_path in BENCHMARK_MAIN_ROOTS
        ):
            source_scraping.append(root)
            matched = True

        if not matched:
            unclassified.append(root)

    return RootClassification(
        all_roots=tuple(all_roots),
        production_roots=tuple(production),
        source_scraping_roots=tuple(source_scraping),
        source_scraping_excluded_roots=tuple(source_scraping_excluded),
        unclassified_roots=tuple(unclassified),
    )


def find_unclassified_kotlin_roots(repo_root: Path) -> list[KotlinSourceRoot]:
    """Return any discovered Kotlin source roots not covered or explicitly excluded."""
    return list(classify_kotlin_source_roots(repo_root).unclassified_roots)


def format_unclassified_roots_error(unclassified: Sequence[KotlinSourceRoot]) -> str:
    """Format a clear diagnostic message describing unclassified Kotlin source roots."""
    formatted = ", ".join(root.rel_path.as_posix() for root in unclassified)
    return (
        f"Unclassified Kotlin source root(s): {formatted}. "
        "Map the source set in tools/ci/kotlin_source_roots.py "
        "(PRODUCTION_SOURCE_SETS or TEST_AND_BENCHMARK_SOURCE_SETS) "
        "or add a documented exclusion in SOURCE_SCRAPING_EXCLUDED_ROOTS."
    )


def discover_production_kotlin_roots(repo_root: Path) -> list[Path]:
    """Return sorted repo-relative production Kotlin source roots (main, mcpSchema)."""
    classification = classify_kotlin_source_roots(repo_root)
    return [root.rel_path for root in classification.production_roots]


def discover_source_scraping_test_roots(repo_root: Path) -> list[Path]:
    """Return sorted repo-relative Kotlin roots scanned by source-scraping guardrails."""
    classification = classify_kotlin_source_roots(repo_root)
    return [root.rel_path for root in classification.source_scraping_roots]


def discover_unit_test_module_dirs(repo_root: Path) -> list[Path]:
    """Return sorted module directories containing ``build.gradle.kts`` and ``src/test``.

    Modules listed in ``UNIT_TEST_GUARDRAIL_EXCLUDED_MODULES`` (``build-logic``
    and ``macrobenchmark``) are excluded.
    """
    resolved_root = Path(repo_root).resolve()
    module_dirs: list[Path] = []

    for dirpath, dirnames, filenames in os.walk(resolved_root):
        dirnames[:] = sorted(
            d for d in dirnames if d not in SKIP_DIR_NAMES and d != "src"
        )
        current = Path(dirpath)
        if current == resolved_root:
            continue
        if "build.gradle.kts" not in filenames:
            continue
        rel_module = current.relative_to(resolved_root).as_posix()
        if rel_module in UNIT_TEST_GUARDRAIL_EXCLUDED_MODULES:
            continue
        if (current / "src" / "test").is_dir():
            module_dirs.append(current)

    module_dirs.sort(key=lambda path: path.relative_to(resolved_root).as_posix())
    return module_dirs


def parse_settings_gradle_modules(settings_path: Path) -> set[str]:
    """Parse ``include(...)`` and ``includeBuild(...)`` module paths from settings.gradle.kts."""
    raw = Path(settings_path).read_text(encoding="utf-8")
    stripped = _strip_kotlin_comments(raw)
    modules: set[str] = set()

    for match in _INCLUDE_CALL_RE.finditer(stripped):
        for raw_arg in _QUOTED_STRING_RE.findall(match.group(1)):
            normalized = raw_arg.strip().lstrip(":").replace(":", "/").strip("/")
            if normalized:
                modules.add(normalized)

    for match in _INCLUDE_BUILD_CALL_RE.finditer(stripped):
        for raw_arg in _QUOTED_STRING_RE.findall(match.group(1)):
            normalized = raw_arg.strip()
            while normalized.startswith("./"):
                normalized = normalized[2:]
            normalized = normalized.strip("/")
            if normalized:
                modules.add(normalized)

    return modules


def cross_check_gradle_modules(repo_root: Path) -> GradleModuleCrossCheck:
    """Cross-check discovered Kotlin source-root modules against ``settings.gradle.kts``."""
    resolved_root = Path(repo_root).resolve()
    settings_path = resolved_root / "settings.gradle.kts"
    if not settings_path.is_file():
        raise FileNotFoundError(f"Missing Gradle settings file: {settings_path}")

    settings_modules = frozenset(parse_settings_gradle_modules(settings_path))
    discovered_modules = frozenset(
        root.module for root in discover_kotlin_source_roots(resolved_root)
    )
    return GradleModuleCrossCheck(
        settings_modules=settings_modules,
        discovered_modules=discovered_modules,
        missing_from_settings=discovered_modules - settings_modules,
        missing_from_disk=settings_modules - discovered_modules,
    )
