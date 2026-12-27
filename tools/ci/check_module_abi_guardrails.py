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
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys

WORLD_BUILD_REL_PATH = Path("world/build.gradle.kts")
APP_BUILD_REL_PATH = Path("app/build.gradle.kts")

FORBIDDEN_WORLD_API_DEPS: tuple[str, ...] = (
    "libs.filament.android",
    "libs.filamat.android",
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

_GRADLE_COMMENT_OR_STRING_RE = re.compile(
    r'"""[\s\S]*?"""'
    r'|"(?:\\.|[^"\\])*"'
    r"|'(?:\\.|[^'\\])*'"
    r"|//[^\n]*"
    r"|/\*[\s\S]*?\*/"
)


def strip_gradle_comments(source: str) -> str:
    """Replace line and block comments with spaces while preserving line numbers and strings."""

    def _replace(match: re.Match[str]) -> str:
        token = match.group(0)
        if token.startswith("//") or token.startswith("/*"):
            return "".join("\n" if ch == "\n" else " " for ch in token)
        return token

    return _GRADLE_COMMENT_OR_STRING_RE.sub(_replace, source)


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


def check_module_abi_guardrails(repo_root: Path) -> list[str]:
    """Validate :world and :app Gradle ABI boundaries and return any violation messages."""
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
