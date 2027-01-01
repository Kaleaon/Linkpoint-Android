"""Shared Gradle Android resource module discovery for CI localization guardrails.

Discovers every Gradle module declared in ``settings.gradle.kts`` whose
``src/main/res`` directory contains Android string XML catalogs (or any
``values*/*.xml`` resource files), using only the Python 3 standard library.
When ``settings.gradle.kts`` is absent (for example in synthetic unit-test
repositories), falls back to scanning immediate module directories on disk.
"""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import sys

_TOOLS_CI_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_CI_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_CI_DIR)

from kotlin_source_roots import SKIP_DIR_NAMES, parse_settings_gradle_modules  # noqa: E402


@dataclass(frozen=True)
class AndroidResModule:
    """A discovered Gradle module with an Android ``src/main/res`` directory."""

    module_name: str
    gradle_path: str
    res_dir: Path
    rel_res_dir: Path


def _module_sort_key(module_name: str) -> tuple[int, str]:
    """Order :app first, :wear second, then remaining modules alphabetically."""
    if module_name == "app":
        return (0, module_name)
    if module_name == "wear":
        return (1, module_name)
    return (2, module_name)


def _candidate_module_names(repo_root: Path) -> list[str]:
    """Return candidate Gradle module relative paths from settings.gradle.kts or disk."""
    settings_path = repo_root / "settings.gradle.kts"
    if settings_path.is_file():
        return sorted(parse_settings_gradle_modules(settings_path), key=_module_sort_key)

    discovered: list[str] = []
    if repo_root.is_dir():
        for child in repo_root.iterdir():
            if not child.is_dir() or child.name in SKIP_DIR_NAMES or child.name.startswith("."):
                continue
            if (child / "src" / "main" / "res").is_dir():
                discovered.append(child.name)
    return sorted(discovered, key=_module_sort_key)


def _has_base_string_catalogs(res_dir: Path) -> bool:
    values_dir = res_dir / "values"
    if not values_dir.is_dir():
        return False
    return any(p.is_file() for p in values_dir.glob("strings*.xml"))


def _has_any_values_xml(res_dir: Path) -> bool:
    if not res_dir.is_dir():
        return False
    return any(p.is_file() for p in res_dir.glob("values*/*.xml"))


def discover_android_string_res_modules(repo_root: Path) -> list[AndroidResModule]:
    """Discover every Gradle module under *repo_root* with ``values/strings*.xml`` catalogs."""
    resolved_root = Path(repo_root).resolve()
    modules: list[AndroidResModule] = []
    for module_name in _candidate_module_names(resolved_root):
        rel_res_dir = Path(module_name) / "src" / "main" / "res"
        res_dir = resolved_root / rel_res_dir
        if not _has_base_string_catalogs(res_dir):
            continue
        gradle_path = ":" + module_name.replace("/", ":")
        modules.append(
            AndroidResModule(
                module_name=module_name,
                gradle_path=gradle_path,
                res_dir=res_dir,
                rel_res_dir=rel_res_dir,
            )
        )
    return modules


def discover_android_res_dirs_with_xml(repo_root: Path) -> list[Path]:
    """Discover every Gradle module ``src/main/res`` directory with ``values*/*.xml`` files."""
    resolved_root = Path(repo_root).resolve()
    res_dirs: list[Path] = []
    for module_name in _candidate_module_names(resolved_root):
        res_dir = resolved_root / module_name / "src" / "main" / "res"
        if _has_any_values_xml(res_dir):
            res_dirs.append(res_dir)
    return res_dirs
