#!/usr/bin/env python3
"""Verify R8 minification outputs and minified release APK startup classes.

Checks performed on an assembled release APK and its R8 artifacts:
  1. ``mapping.txt`` exists, is non-empty, does not contain a placeholder
     unminified notice, and contains real R8 class mapping lines (``->``).
  2. ``configuration.txt`` (when provided) exists, is non-empty, and includes
     the required Room and Firebase/ML Kit ``ComponentRegistrar`` keep rules.
  3. Using Android SDK ``dexdump`` on all ``classes*.dex`` inside the APK,
     every ``com.google.firebase.components.ComponentRegistrar`` declared in
     the merged release ``AndroidManifest.xml`` and the required pre-splash
     startup classes (including ``androidx.work.impl.WorkDatabase_Impl`` and
     ``com.google.mlkit.common.internal.MlKitInitProvider``) are present in
     the minified DEX with a no-arg ``<init>()V`` constructor.
"""

from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from collections.abc import Callable, Iterable, Sequence
from dataclasses import dataclass
from pathlib import Path

PREFERRED_BUILD_TOOLS_VERSION = "37.0.0"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
COMPONENT_REGISTRAR_VALUE = "com.google.firebase.components.ComponentRegistrar"
COMPONENT_REGISTRAR_PREFIX = "com.google.firebase.components:"

R8_CLASS_MAPPING_RE = re.compile(r"^[A-Za-z0-9_.$]+\s+->\s+[A-Za-z0-9_.$]+:\s*$")
DEXDUMP_CLASS_RE = re.compile(r"Class descriptor\s*:\s*'L([^;]+);'")
DEXDUMP_METHOD_NAME_RE = re.compile(r"name\s*:\s*'([^']+)'")
DEXDUMP_METHOD_TYPE_RE = re.compile(r"type\s*:\s*'([^']+)'")

REQUIRED_STARTUP_CLASSES: tuple[str, ...] = (
    "androidx.work.impl.WorkDatabase_Impl",
    "com.google.mlkit.common.internal.MlKitInitProvider",
    "androidx.startup.InitializationProvider",
    "app.linkpoint.viewer.LinkpointApp",
    "app.linkpoint.viewer.MainActivity",
)

REQUIRED_CONFIGURATION_TOKENS: tuple[str, ...] = (
    "com.google.firebase.components.ComponentRegistrar",
    "com.google.mlkit.common.internal",
    "androidx.room.RoomDatabase",
    "**_Impl",
)


@dataclass(frozen=True)
class VerificationResult:
    """Structured result from verifying R8 outputs and minified DEX classes."""

    apk_path: Path
    mapping_path: Path
    configuration_path: Path | None
    manifest_path: Path | None
    dexdump_path: str | None
    dex_file_count: int
    mapping_class_count: int
    manifest_registrars: tuple[str, ...]
    verified_classes: tuple[str, ...]
    errors: tuple[str, ...]

    @property
    def ok(self) -> bool:
        return not self.errors


def _version_sort_key(version_name: str) -> tuple[tuple[int, str], ...]:
    parts: list[tuple[int, str]] = []
    for token in version_name.replace("-", ".").split("."):
        if token.isdigit():
            parts.append((int(token), ""))
        else:
            parts.append((-1, token))
    return tuple(parts)


def resolve_dexdump(
    dexdump_override: str | Path | None = None,
    sdk_dir: str | Path | None = None,
    env: dict[str, str] | None = None,
) -> Path | None:
    """Resolve the path to an executable ``dexdump`` binary."""
    if dexdump_override:
        candidate = Path(dexdump_override)
        return candidate if candidate.is_file() and os.access(candidate, os.X_OK) else None

    env_map = os.environ if env is None else env
    sdk_candidates: list[Path] = []
    if sdk_dir:
        sdk_candidates.append(Path(sdk_dir))
    for var in ("SDK_DIR", "ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = env_map.get(var, "").strip()
        if val:
            path = Path(val)
            if path not in sdk_candidates:
                sdk_candidates.append(path)

    for root in sdk_candidates:
        preferred = root / "build-tools" / PREFERRED_BUILD_TOOLS_VERSION / "dexdump"
        if preferred.is_file() and os.access(preferred, os.X_OK):
            return preferred

        build_tools_dir = root / "build-tools"
        if build_tools_dir.is_dir():
            versions = sorted(
                (p for p in build_tools_dir.iterdir() if p.is_dir()),
                key=lambda p: _version_sort_key(p.name),
                reverse=True,
            )
            for version_dir in versions:
                candidate = version_dir / "dexdump"
                if candidate.is_file() and os.access(candidate, os.X_OK):
                    return candidate

    which_path = shutil.which("dexdump")
    if which_path:
        candidate = Path(which_path)
        if candidate.is_file() and os.access(candidate, os.X_OK):
            return candidate
    return None


def extract_manifest_registrars(manifest_path: Path) -> tuple[str, ...]:
    """Extract Firebase/ML Kit ComponentRegistrar class names from a merged AndroidManifest.xml."""
    tree = ET.parse(manifest_path)
    root = tree.getroot()
    registrars: list[str] = []
    for elem in root.iter("meta-data"):
        name = elem.attrib.get(f"{ANDROID_NS}name", "")
        value = elem.attrib.get(f"{ANDROID_NS}value", "")
        if value == COMPONENT_REGISTRAR_VALUE and name.startswith(COMPONENT_REGISTRAR_PREFIX):
            cls_name = name[len(COMPONENT_REGISTRAR_PREFIX) :].strip()
            if cls_name and cls_name not in registrars:
                registrars.append(cls_name)
    return tuple(registrars)


def parse_dexdump_classes(dexdump_output: str) -> dict[str, set[str]]:
    """Parse ``dexdump`` output into a map of dotted class name -> set of ``name:type`` methods."""
    classes: dict[str, set[str]] = {}
    current_class: str | None = None
    pending_method_name: str | None = None

    for raw_line in dexdump_output.splitlines():
        line = raw_line.strip()
        class_match = DEXDUMP_CLASS_RE.search(line)
        if class_match:
            current_class = class_match.group(1).replace("/", ".")
            classes.setdefault(current_class, set())
            pending_method_name = None
            continue

        if current_class is None:
            continue

        name_match = DEXDUMP_METHOD_NAME_RE.match(line)
        if name_match:
            pending_method_name = name_match.group(1)
            continue

        if pending_method_name is not None:
            type_match = DEXDUMP_METHOD_TYPE_RE.match(line)
            if type_match:
                classes[current_class].add(f"{pending_method_name}:{type_match.group(1)}")
                pending_method_name = None

    return classes


def _default_run_dexdump(
    dexdump_path: Path, dex_files: Sequence[Path]
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        [str(dexdump_path), *(str(p) for p in dex_files)],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )


def verify_release_apk_r8(
    apk_path: Path,
    *,
    mapping_path: Path,
    configuration_path: Path | None = None,
    manifest_path: Path | None = None,
    required_classes: Iterable[str] = REQUIRED_STARTUP_CLASSES,
    sdk_dir: str | Path | None = None,
    dexdump_override: str | Path | None = None,
    dexdump_runner: Callable[[Path, Sequence[Path]], subprocess.CompletedProcess[str]] = _default_run_dexdump,
    env: dict[str, str] | None = None,
) -> VerificationResult:
    """Verify R8 mapping, R8 configuration, and minified APK DEX startup classes."""
    errors: list[str] = []
    mapping_class_count = 0
    manifest_registrars: tuple[str, ...] = ()
    verified_classes: list[str] = []
    dex_file_count = 0

    # 1. Verify mapping.txt
    if not mapping_path.is_file():
        errors.append(f"R8 mapping file is missing: {mapping_path}")
    else:
        try:
            mapping_size = mapping_path.stat().st_size
            if mapping_size == 0:
                errors.append(f"R8 mapping file is empty: {mapping_path}")
            else:
                has_placeholder = False
                with mapping_path.open("r", encoding="utf-8", errors="replace") as fh:
                    for line in fh:
                        if not has_placeholder and "No R8 mapping" in line:
                            has_placeholder = True
                        if R8_CLASS_MAPPING_RE.match(line):
                            mapping_class_count += 1
                if has_placeholder:
                    errors.append(
                        f"R8 mapping file contains unminified placeholder notice: {mapping_path}"
                    )
                if mapping_class_count == 0:
                    errors.append(
                        f"R8 mapping file contains no class mapping entries ('A -> B:'): {mapping_path}"
                    )
        except OSError as exc:
            errors.append(f"Failed to read R8 mapping file {mapping_path}: {exc}")

    # 2. Verify configuration.txt
    if configuration_path is not None:
        if not configuration_path.is_file():
            errors.append(f"R8 configuration file is missing: {configuration_path}")
        else:
            try:
                config_text = configuration_path.read_text(encoding="utf-8", errors="replace")
                if not config_text.strip():
                    errors.append(f"R8 configuration file is empty: {configuration_path}")
                else:
                    for token in REQUIRED_CONFIGURATION_TOKENS:
                        if token not in config_text:
                            errors.append(
                                f"R8 configuration {configuration_path} is missing required keep rule token: {token}"
                            )
            except OSError as exc:
                errors.append(f"Failed to read R8 configuration file {configuration_path}: {exc}")

    # 3. Parse merged manifest for ComponentRegistrar declarations
    if manifest_path is not None:
        if not manifest_path.is_file():
            errors.append(f"Merged release AndroidManifest.xml is missing: {manifest_path}")
        else:
            try:
                manifest_registrars = extract_manifest_registrars(manifest_path)
                if not manifest_registrars:
                    errors.append(
                        f"No {COMPONENT_REGISTRAR_VALUE} declarations found in {manifest_path}"
                    )
            except (ET.ParseError, OSError) as exc:
                errors.append(f"Failed to parse merged manifest {manifest_path}: {exc}")

    # 4. Inspect minified APK DEX classes with dexdump
    dexdump_bin = resolve_dexdump(dexdump_override=dexdump_override, sdk_dir=sdk_dir, env=env)
    if dexdump_bin is None:
        errors.append(
            "Unable to locate an executable dexdump binary (pass --sdk-dir, --dexdump, or set ANDROID_HOME)."
        )

    if not apk_path.is_file():
        errors.append(f"Release APK is missing: {apk_path}")
    elif dexdump_bin is not None:
        try:
            with zipfile.ZipFile(apk_path, "r") as zf:
                dex_names = sorted(
                    name
                    for name in zf.namelist()
                    if re.fullmatch(r"classes\d*\.dex", name)
                )
                dex_file_count = len(dex_names)
                if not dex_names:
                    errors.append(f"Release APK contains no classes*.dex files: {apk_path}")
                else:
                    with tempfile.TemporaryDirectory(prefix="linkpoint-r8-dex-") as tmpdir:
                        extracted_dex: list[Path] = []
                        for dex_name in dex_names:
                            dest = Path(tmpdir) / dex_name
                            dest.write_bytes(zf.read(dex_name))
                            extracted_dex.append(dest)

                        proc = dexdump_runner(dexdump_bin, extracted_dex)
                        if proc.returncode != 0:
                            detail = (proc.stderr or proc.stdout or "").strip()
                            errors.append(
                                f"dexdump failed with exit code {proc.returncode}: {detail}"
                            )
                        else:
                            dex_classes = parse_dexdump_classes(proc.stdout)
                            targets: list[str] = []
                            for cls in (*manifest_registrars, *required_classes):
                                if cls not in targets:
                                    targets.append(cls)
                            for cls in targets:
                                methods = dex_classes.get(cls)
                                if methods is None:
                                    errors.append(
                                        f"Minified release APK is missing required startup class: {cls}"
                                    )
                                elif "<init>:()V" not in methods:
                                    errors.append(
                                        f"Minified release APK stripped no-arg constructor <init>()V from: {cls}"
                                    )
                                else:
                                    verified_classes.append(cls)
        except zipfile.BadZipFile as exc:
            errors.append(f"Release APK is not a valid ZIP archive ({apk_path}): {exc}")

    return VerificationResult(
        apk_path=apk_path,
        mapping_path=mapping_path,
        configuration_path=configuration_path,
        manifest_path=manifest_path,
        dexdump_path=str(dexdump_bin) if dexdump_bin else None,
        dex_file_count=dex_file_count,
        mapping_class_count=mapping_class_count,
        manifest_registrars=manifest_registrars,
        verified_classes=tuple(verified_classes),
        errors=tuple(errors),
    )


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify R8 mapping/configuration outputs and minified release APK startup classes."
    )
    parser.add_argument("apk", type=Path, help="Path to the assembled release APK.")
    parser.add_argument(
        "--mapping",
        type=Path,
        default=Path("app/build/outputs/mapping/release/mapping.txt"),
        help="Path to R8 mapping.txt.",
    )
    parser.add_argument(
        "--configuration",
        type=Path,
        default=Path("app/build/outputs/mapping/release/configuration.txt"),
        help="Path to R8 configuration.txt.",
    )
    parser.add_argument(
        "--merged-manifest",
        type=Path,
        default=Path("app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml"),
        help="Path to the merged release AndroidManifest.xml.",
    )
    parser.add_argument(
        "--sdk-dir",
        type=Path,
        default=None,
        help="Android SDK root directory used to locate build-tools/dexdump.",
    )
    parser.add_argument(
        "--dexdump",
        type=Path,
        default=None,
        help="Explicit path to the dexdump executable.",
    )
    args = parser.parse_args(argv)

    result = verify_release_apk_r8(
        args.apk,
        mapping_path=args.mapping,
        configuration_path=args.configuration,
        manifest_path=args.merged_manifest,
        sdk_dir=args.sdk_dir,
        dexdump_override=args.dexdump,
    )

    if not result.ok:
        print(
            f"[verify_release_apk_r8] FAILED ({len(result.errors)} error(s)) for {result.apk_path}:",
            file=sys.stderr,
        )
        for err in result.errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(
        f"[verify_release_apk_r8] OK: {result.apk_path} "
        f"(mapping classes={result.mapping_class_count}, "
        f"dex files={result.dex_file_count}, "
        f"manifest registrars={len(result.manifest_registrars)}, "
        f"verified startup classes={len(result.verified_classes)} via {result.dexdump_path})."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
