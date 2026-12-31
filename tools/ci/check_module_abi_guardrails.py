#!/usr/bin/env python3
"""Static CI guardrail for module compile-ABI boundaries and pruned :app dependencies.

Enforces two invariants across Gradle build scripts (after stripping comments):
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
     dependency on `:world`, `:media-audio`, or `:viewer-host`.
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
    strip_kotlin_comments_preserving_strings as strip_gradle_comments,
)

WORLD_BUILD_REL_PATH = Path("world/build.gradle.kts")
APP_BUILD_REL_PATH = Path("app/build.gradle.kts")
VIEWER_UI_COMPONENTS_BUILD_REL_PATH = Path("viewer-ui-components/build.gradle.kts")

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
        line_no = stripped_source.count("\n", 0, match.start()) + 1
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
        line_no = stripped_source.count("\n", 0, match.start()) + 1
        hits.append((line_no, match.group(1)))
    return hits


def check_module_abi_guardrails(repo_root: Path) -> list[str]:
    """Validate :world, :app, and :viewer-ui-components Gradle boundaries and return violations."""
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

    ui_components_build = repo_root / VIEWER_UI_COMPONENTS_BUILD_REL_PATH
    if ui_components_build.is_file():
        ui_stripped = strip_gradle_comments(ui_components_build.read_text(encoding="utf-8"))
        for proj in FORBIDDEN_VIEWER_UI_COMPONENTS_PROJECT_DEPS:
            for line_no, cfg in _find_project_dependency_calls(ui_stripped, proj):
                violations.append(
                    f"{VIEWER_UI_COMPONENTS_BUILD_REL_PATH.as_posix()}:{line_no}: forbidden "
                    f"dependency '{cfg}(project(\"{proj}\"))' couples :viewer-ui-components to "
                    f"engine/host modules; move shared contracts to :viewer-contracts/:viewer-ui-state "
                    f"or place host-bound widgets in :viewer-host-ui"
                )

    return violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify :world and :app module compile-ABI guardrails."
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
        "[check_module_abi_guardrails] OK: world/build.gradle.kts keeps Filament/Filamat "
        "internal and app/build.gradle.kts omits all pruned main dependencies."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
