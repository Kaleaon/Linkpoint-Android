#!/usr/bin/env python3
"""Static CI guardrail for module compile-ABI boundaries and pruned dependencies.

Enforces invariants across Gradle build scripts (after stripping comments):
  1. `world/build.gradle.kts` must not re-export `libs.filament.android` or
     `libs.filamat.android` via `api(...)` (keep them as `implementation(...)`).
  2. `app/build.gradle.kts` must not re-introduce main `implementation(...)` or
     `api(...)` dependencies on the pruned libraries:
       - `libs.androidx.core.telecom`
       - `libs.androidx.work.runtime`
       - `libs.filament.android`
       - `libs.filamat.android`
       - `libs.stream.webrtc.android`
       - `libs.media3.exoplayer.hls`
       - `libs.media3.datasource.okhttp`
       - `libs.coil.network.okhttp`
     (`testImplementation` and `androidTestImplementation` remain allowed.)
  3. `viewer-ui-components/build.gradle.kts` must not declare any Gradle project
     dependency on `:world`, `:media-audio`, or `:viewer-host`, and must not
     export `api(libs.compose.icons.extended)`.
  4. Compose library modules applying `id("linkpoint.android-compose-library")`:
       - must not redundantly declare `alias(libs.plugins.kotlin.compose)` or
         `id("org.jetbrains.kotlin.plugin.compose")` (already applied by the
         convention plugin);
       - must not apply `kotlin.serialization` or declare main
         `libs.kotlinx.serialization.*` dependencies when their `src/` Kotlin
         sources have no `@Serializable` or `kotlinx.serialization` usage.
  5. `feature-*/build.gradle.kts` modules must not leak internal `:viewer-*`
     modules via `api(project(":viewer-*"))` (use `implementation(project(...))`)
     and must not re-introduce pruned main dependencies (`libs.compose.icons.extended`,
     `libs.androidx.window`, and for `:feature-settings`, `libs.androidx.biometric`
     and `libs.androidx.fragment`).
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_lexing_helpers import (  # noqa: E402
    strip_kotlin_comments_and_strings,
    strip_kotlin_comments_preserving_strings as strip_gradle_comments,
)

WORLD_BUILD_REL_PATH = Path("world/build.gradle.kts")
APP_BUILD_REL_PATH = Path("app/build.gradle.kts")
VIEWER_UI_COMPONENTS_BUILD_REL_PATH = Path("viewer-ui-components/build.gradle.kts")
COMPOSE_LIBRARY_CONVENTION_PLUGIN_ID = "linkpoint.android-compose-library"

FORBIDDEN_WORLD_API_DEPS: tuple[str, ...] = (
    "libs.filament.android",
    "libs.filamat.android",
)

FORBIDDEN_VIEWER_UI_COMPONENTS_PROJECT_DEPS: tuple[str, ...] = (
    ":world",
    ":media-audio",
    ":viewer-host",
)

FORBIDDEN_APP_MAIN_DEPS: tuple[str, ...] = (
    "libs.androidx.core.telecom",
    "libs.androidx.work.runtime",
    "libs.filament.android",
    "libs.filamat.android",
    "libs.stream.webrtc.android",
    "libs.media3.exoplayer.hls",
    "libs.media3.datasource.okhttp",
    "libs.coil.network.okhttp",
)

FORBIDDEN_VIEWER_UI_COMPONENTS_API_DEPS: tuple[str, ...] = (
    "libs.compose.icons.extended",
)

FORBIDDEN_FEATURE_COMMON_MAIN_DEPS: tuple[str, ...] = (
    "libs.compose.icons.extended",
    "libs.androidx.window",
)

FORBIDDEN_FEATURE_MODULE_MAIN_DEPS: dict[str, tuple[str, ...]] = {
    "feature-settings/build.gradle.kts": (
        "libs.androidx.biometric",
        "libs.androidx.fragment",
    ),
}

_COMPOSE_LIBRARY_CONVENTION_RE = re.compile(
    r"""(?<![A-Za-z0-9_])id\s*\(\s*["']linkpoint\.android-compose-library["']\s*\)"""
)
_REDUNDANT_KOTLIN_COMPOSE_RE = re.compile(
    r"""(?<![A-Za-z0-9_])(?:alias\s*\(\s*libs\.plugins\.kotlin\.compose\s*\)|id\s*\(\s*["']org\.jetbrains\.kotlin\.plugin\.compose["']\s*\))"""
)
_KOTLIN_SERIALIZATION_PLUGIN_RE = re.compile(
    r"""(?<![A-Za-z0-9_])(?:alias\s*\(\s*libs\.plugins\.kotlin\.serialization\s*\)|id\s*\(\s*["']org\.jetbrains\.kotlin\.plugin\.serialization["']\s*\)|kotlin\s*\(\s*["']plugin\.serialization["']\s*\))"""
)
_SERIALIZATION_MAIN_DEP_RE = re.compile(
    r"(?<![A-Za-z0-9_])(implementation|api)\s*\(\s*(libs\.kotlinx\.serialization(?:\.[A-Za-z0-9_]+)*)\s*\)"
)
_FEATURE_VIEWER_API_PROJECT_RE = re.compile(
    r"""(?<![A-Za-z0-9_])api\s*\(\s*project\s*\(\s*(?:path\s*=\s*)?["'](:viewer-[^"']+)["']\s*\)\s*\)"""
)
_KOTLIN_SERIALIZATION_USAGE_RE = re.compile(
    r"@Serializable\b|\bkotlinx\.serialization\b"
)


def _line_number(source: str, offset: int) -> int:
    return source.count("\n", 0, offset) + 1


def _find_dependency_calls(
    stripped_source: str,
    configurations: tuple[str, ...],
    dep_accessor: str,
) -> list[tuple[int, str]]:
    """Find matching `<config>(<dep_accessor>)` calls and return [(line_no, config), ...]."""
    config_alt = "|".join(re.escape(cfg) for cfg in configurations)
    pattern = re.compile(
        rf"(?<![A-Za-z0-9_])({config_alt})\s*\(\s*{re.escape(dep_accessor)}\s*\)"
    )
    hits: list[tuple[int, str]] = []
    for match in pattern.finditer(stripped_source):
        line_no = _line_number(stripped_source, match.start())
        hits.append((line_no, match.group(1)))
    return hits


def _find_project_dependency_calls(
    stripped_source: str,
    project_path: str,
) -> list[tuple[int, str]]:
    """Find `<config>(project(\"<project_path>\"))` (or `path = \"<project_path>\"`) calls."""
    pattern = re.compile(
        rf"(?<![A-Za-z0-9_])([A-Za-z][A-Za-z0-9_]*)\s*\(\s*(?:testFixtures\s*\(\s*)?"
        rf"project\s*\(\s*(?:path\s*=\s*)?['\"]{re.escape(project_path)}['\"][^)]*\)\s*\)?"
    )
    hits: list[tuple[int, str]] = []
    for match in pattern.finditer(stripped_source):
        line_no = _line_number(stripped_source, match.start())
        hits.append((line_no, match.group(1)))
    return hits


def _iter_module_build_scripts(repo_root: Path) -> list[tuple[Path, Path]]:
    """Return sorted (module_dir, build_script_path) pairs for top-level Gradle modules."""
    scripts: list[tuple[Path, Path]] = []
    if not repo_root.is_dir():
        return scripts
    for entry in sorted(repo_root.iterdir(), key=lambda p: p.name):
        if not entry.is_dir() or entry.name.startswith(".") or entry.name in ("build", "build-logic"):
            continue
        build_script = entry / "build.gradle.kts"
        if build_script.is_file():
            scripts.append((entry, build_script))
    return scripts


def _module_uses_kotlin_serialization(module_dir: Path) -> bool:
    """Return True if any Kotlin source under `<module_dir>/src` references serialization."""
    src_dir = module_dir / "src"
    if not src_dir.is_dir():
        return False
    for kt_file in sorted(src_dir.rglob("*.kt")):
        if not kt_file.is_file():
            continue
        stripped = strip_kotlin_comments_and_strings(kt_file.read_text(encoding="utf-8"))
        if _KOTLIN_SERIALIZATION_USAGE_RE.search(stripped):
            return True
    return False


def check_module_abi_guardrails(repo_root: Path) -> list[str]:
    """Validate :world, :app, :viewer-ui-components, Compose library, and feature-* Gradle boundaries."""
    violations: list[str] = []

    world_build = repo_root / WORLD_BUILD_REL_PATH
    if world_build.is_file():
        world_stripped = strip_gradle_comments(world_build.read_text(encoding="utf-8"))
        for dep in FORBIDDEN_WORLD_API_DEPS:
            for line_no, cfg in _find_dependency_calls(world_stripped, ("api",), dep):
                violations.append(
                    f"{WORLD_BUILD_REL_PATH.as_posix()}:{line_no}: forbidden '{cfg}({dep})' "
                    f"leaks Filament onto the :app compile ABI; use 'implementation({dep})' instead"
                )

    app_build = repo_root / APP_BUILD_REL_PATH
    if app_build.is_file():
        app_stripped = strip_gradle_comments(app_build.read_text(encoding="utf-8"))
        for dep in FORBIDDEN_APP_MAIN_DEPS:
            for line_no, cfg in _find_dependency_calls(
                app_stripped, ("implementation", "api"), dep
            ):
                violations.append(
                    f"{APP_BUILD_REL_PATH.as_posix()}:{line_no}: forbidden main dependency "
                    f"'{cfg}({dep})' widens the :app compile classpath; keep it out of main "
                    f"dependencies (testImplementation/androidTestImplementation is allowed if needed)"
                )

    viewer_ui_components_build = repo_root / VIEWER_UI_COMPONENTS_BUILD_REL_PATH
    if viewer_ui_components_build.is_file():
        vuc_stripped = strip_gradle_comments(
            viewer_ui_components_build.read_text(encoding="utf-8")
        )
        for proj in FORBIDDEN_VIEWER_UI_COMPONENTS_PROJECT_DEPS:
            for line_no, cfg in _find_project_dependency_calls(vuc_stripped, proj):
                violations.append(
                    f"{VIEWER_UI_COMPONENTS_BUILD_REL_PATH.as_posix()}:{line_no}: forbidden "
                    f"dependency '{cfg}(project(\"{proj}\"))' couples :viewer-ui-components to "
                    f"engine/host modules; move shared contracts to :viewer-contracts/:viewer-ui-state "
                    f"or place host-bound widgets in :viewer-host-ui"
                )
        for dep in FORBIDDEN_VIEWER_UI_COMPONENTS_API_DEPS:
            for line_no, cfg in _find_dependency_calls(vuc_stripped, ("api",), dep):
                violations.append(
                    f"{VIEWER_UI_COMPONENTS_BUILD_REL_PATH.as_posix()}:{line_no}: forbidden "
                    f"'{cfg}({dep})' leaks extended icons onto downstream compile classpaths; "
                    f"remove it (or keep icon dependencies internal if actually needed)"
                )

    for module_dir, build_script in _iter_module_build_scripts(repo_root):
        rel_path = build_script.relative_to(repo_root).as_posix()
        stripped = strip_gradle_comments(build_script.read_text(encoding="utf-8"))

        if _COMPOSE_LIBRARY_CONVENTION_RE.search(stripped):
            for match in _REDUNDANT_KOTLIN_COMPOSE_RE.finditer(stripped):
                line_no = _line_number(stripped, match.start())
                violations.append(
                    f"{rel_path}:{line_no}: redundant '{match.group(0)}' in Compose library "
                    f"module; '{COMPOSE_LIBRARY_CONVENTION_PLUGIN_ID}' already applies "
                    f"'org.jetbrains.kotlin.plugin.compose'"
                )

            has_serialization_plugin = list(_KOTLIN_SERIALIZATION_PLUGIN_RE.finditer(stripped))
            has_serialization_dep = list(_SERIALIZATION_MAIN_DEP_RE.finditer(stripped))
            if (has_serialization_plugin or has_serialization_dep) and not _module_uses_kotlin_serialization(
                module_dir
            ):
                for match in has_serialization_plugin:
                    line_no = _line_number(stripped, match.start())
                    violations.append(
                        f"{rel_path}:{line_no}: unused '{match.group(0)}' in Compose library "
                        f"module with no @Serializable or kotlinx.serialization usage; remove it "
                        f"to avoid serialization IR compilation overhead"
                    )
                for match in has_serialization_dep:
                    line_no = _line_number(stripped, match.start())
                    cfg, dep = match.group(1), match.group(2)
                    violations.append(
                        f"{rel_path}:{line_no}: unused '{cfg}({dep})' in Compose library module "
                        f"with no @Serializable or kotlinx.serialization usage; remove it"
                    )

        if module_dir.name.startswith("feature-"):
            for match in _FEATURE_VIEWER_API_PROJECT_RE.finditer(stripped):
                line_no = _line_number(stripped, match.start())
                project_path = match.group(1)
                violations.append(
                    f"{rel_path}:{line_no}: forbidden 'api(project(\"{project_path}\"))' in "
                    f"feature module leaks internal viewer module onto downstream compile "
                    f"classpaths; use 'implementation(project(\"{project_path}\"))' instead"
                )

            forbidden_feature_deps = FORBIDDEN_FEATURE_COMMON_MAIN_DEPS + FORBIDDEN_FEATURE_MODULE_MAIN_DEPS.get(
                rel_path, ()
            )
            for dep in forbidden_feature_deps:
                for line_no, cfg in _find_dependency_calls(
                    stripped, ("implementation", "api"), dep
                ):
                    violations.append(
                        f"{rel_path}:{line_no}: forbidden pruned main dependency '{cfg}({dep})' "
                        f"in feature module; remove it (testImplementation is allowed if needed)"
                    )
    return violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Verify :world, :app, Compose library, and feature-* module compile-ABI guardrails."
        )
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Path to repository root (defaults to parent of tools/ci).",
    )
    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()

    violations = check_module_abi_guardrails(repo_root)
    if violations:
        for violation in violations:
            print(f"check_module_abi_guardrails error: {violation}", file=sys.stderr)
        return 1

    print(
        "[check_module_abi_guardrails] OK: module compile-ABI boundaries and pruned "
        "Compose/feature/:app dependencies are clean."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
