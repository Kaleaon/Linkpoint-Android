#!/usr/bin/env python3
"""Repo-wide static CI guardrail for test fork policy and Robolectric configs.

Enforces across all Gradle modules in the repository:
  1. Shared worker isolation helper (`configureTestWorkerIsolation`) and
     Gradle-property-overridable `forkEvery` resolver
     (`resolveConfiguredTestForkEvery`) in
     `build-logic/src/main/kotlin/app/linkpoint/buildlogic/TestConfigHelpers.kt`.
  2. Every JVM and Android unit-test module configures worker recycling through
     `TestConfigHelpers.kt` (either directly or via `linkpoint.android-library`
     / `AndroidLibraryConventionPlugin.kt`), and Android modules keep a 1024m
     Metaspace cap.
  3. Every Android module with `src/test` declares
     `src/test/resources/robolectric.properties` with standardized `sdk=35` and
     canonical default `qualifiers` (plus `application` for `:app`).
  4. Kotlin unit tests across all Android modules obey canonical `@Config`
     qualifier allowlists, reject empty or redundant default `@Config`
     annotations, and stay within per-module distinct `@Config` combination
     caps.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import sys
from typing import Sequence

TEST_CONFIG_HELPERS_REL = (
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/TestConfigHelpers.kt"
)
ANDROID_LIBRARY_PLUGIN_REL = (
    "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt"
)
ROBOLECTRIC_GUARDRAIL_SELF_REL = (
    "app/src/test/kotlin/app/linkpoint/viewer/RobolectricConfigGuardrailTest.kt"
)

KNOWN_UNIT_TEST_MODULES = frozenset(
    {
        "app",
        "core",
        "media-audio",
        "mockgrid",
        "viewer-contracts",
        "viewer-data",
        "viewer-host",
        "viewer-theme",
        "viewer-ui-state",
        "wear",
        "world",
    }
)
EXCLUDED_MODULE_DIRS = frozenset({"build-logic", "macrobenchmark"})

DEFAULT_SDK = "35"
DEFAULT_PHONE_QUALIFIERS = "w411dp-h891dp"
DEFAULT_WEAR_QUALIFIERS = "w227dp-h227dp-round"
DEFAULT_APP_APPLICATION = "app.linkpoint.viewer.TestLinkpointApp"

MAX_DISTINCT_CONFIGS_APP = 25
MAX_DISTINCT_CONFIGS_WEAR = 6
MAX_DISTINCT_CONFIGS_ANDROID_LIBRARY = 10

PHONE_CANONICAL_QUALIFIERS: frozenset[str] = frozenset(
    {
        "w320dp-h533dp",
        "w360dp-h800dp",
        "w640dp-h360dp-land",
        "w412dp-h915dp-port",
        "w480dp-h1400dp",
        "w600dp-h900dp-port",
        "w600dp-h800dp-port",
        "w720dp-h900dp-port",
        "w768dp-h1024dp-port",
        "w800dp-h1280dp-port",
        "w840dp-h1200dp-port",
        "w840dp-h768dp-land",
        "w840dp-h900dp-land",
        "w1024dp-h768dp-land",
        "w1280dp-h800dp-land",
        "w1440dp-h900dp-land",
        "+night",
        "+de",
        "+es",
        "+fr",
        "+ja",
    }
)

WEAR_CANONICAL_QUALIFIERS: frozenset[str] = frozenset(
    {
        "w210dp-h210dp-notround",
        "ar-w227dp-h227dp-round",
    }
)

ANDROID_PLUGIN_RE = re.compile(
    r"\b(?:id\s*\(\s*\"(?:com\.android\.(?:application|library)|linkpoint\.android-library)\"\s*\)"
    r"|alias\s*\(\s*libs\.plugins\.android\.(?:application|library)\s*\))"
)
ANDROID_LIBRARY_CONVENTION_RE = re.compile(
    r"\bid\s*\(\s*\"linkpoint\.android-library\"\s*\)"
)
CONFIGURE_ISOLATION_CALL_RE = re.compile(r"\bconfigureTestWorkerIsolation\s*\(")
RESOLVE_FORK_EVERY_CALL_RE = re.compile(r"\bresolveConfiguredTestForkEvery\s*\(")
ANDROID_METASPACE_TOKEN_RE = re.compile(
    r'(?:DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE|"1024m")'
)
JVM_METASPACE_IN_ANDROID_RE = re.compile(
    r'\bmaxMetaspaceSize\s*=\s*(?:DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE|"512m")'
)
SDK_35_TOKEN_RE = re.compile(r"(?<![A-Za-z0-9_])35(?![A-Za-z0-9_])")


@dataclass(frozen=True)
class ModuleRobolectricPolicy:
    default_sdk: str
    default_qualifiers: str
    canonical_qualifiers: frozenset[str]
    max_distinct_configs: int
    default_application: str | None = None


def policy_for_module(module_name: str) -> ModuleRobolectricPolicy:
    if module_name == "wear":
        return ModuleRobolectricPolicy(
            default_sdk=DEFAULT_SDK,
            default_qualifiers=DEFAULT_WEAR_QUALIFIERS,
            canonical_qualifiers=WEAR_CANONICAL_QUALIFIERS,
            max_distinct_configs=MAX_DISTINCT_CONFIGS_WEAR,
        )
    if module_name == "app":
        return ModuleRobolectricPolicy(
            default_sdk=DEFAULT_SDK,
            default_qualifiers=DEFAULT_PHONE_QUALIFIERS,
            canonical_qualifiers=PHONE_CANONICAL_QUALIFIERS,
            max_distinct_configs=MAX_DISTINCT_CONFIGS_APP,
            default_application=DEFAULT_APP_APPLICATION,
        )
    return ModuleRobolectricPolicy(
        default_sdk=DEFAULT_SDK,
        default_qualifiers=DEFAULT_PHONE_QUALIFIERS,
        canonical_qualifiers=PHONE_CANONICAL_QUALIFIERS,
        max_distinct_configs=MAX_DISTINCT_CONFIGS_ANDROID_LIBRARY,
    )


def strip_kotlin_comments(source: str) -> str:
    """Strip // and nested /* ... */ comments while preserving string/char literals."""
    out: list[str] = []
    i = 0
    n = len(source)
    while i < n:
        ch = source[i]
        if source.startswith('"""', i):
            out.append('"""')
            i += 3
            while i < n:
                if source.startswith('"""', i):
                    while i + 3 < n and source[i + 3] == '"':
                        out.append(source[i])
                        i += 1
                    out.append('"""')
                    i += 3
                    break
                out.append(source[i])
                i += 1
            continue
        if ch in ('"', "'"):
            quote = ch
            out.append(ch)
            i += 1
            while i < n:
                c = source[i]
                out.append(c)
                i += 1
                if c == "\\" and i < n:
                    out.append(source[i])
                    i += 1
                elif c == quote:
                    break
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "/":
            i += 2
            while i < n and source[i] != "\n":
                i += 1
            continue
        if ch == "/" and i + 1 < n and source[i + 1] == "*":
            depth = 1
            i += 2
            out.append(" ")
            while i < n and depth > 0:
                if source[i] == "/" and i + 1 < n and source[i + 1] == "*":
                    depth += 1
                    i += 2
                elif source[i] == "*" and i + 1 < n and source[i + 1] == "/":
                    depth -= 1
                    i += 2
                else:
                    if source[i] == "\n":
                        out.append("\n")
                    i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def parse_properties_file(path: Path) -> dict[str, str]:
    props: dict[str, str] = {}
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or line.startswith("!"):
            continue
        if "=" in line:
            key, value = line.split("=", 1)
        elif ":" in line:
            key, value = line.split(":", 1)
        else:
            continue
        props[key.strip()] = value.strip()
    return props


def _skip_string_literal(source: str, idx: int) -> int:
    n = len(source)
    if source.startswith('"""', idx):
        i = idx + 3
        while i < n:
            if source.startswith('"""', i):
                while i + 3 < n and source[i + 3] == '"':
                    i += 1
                return i + 3
            i += 1
        return n
    quote = source[idx]
    i = idx + 1
    while i < n:
        c = source[i]
        i += 1
        if c == "\\" and i < n:
            i += 1
        elif c == quote:
            break
    return i


def extract_config_annotations(source: str) -> list[tuple[int, str | None]]:
    """Return list of (1-based line_no, raw_args_or_None) for @Config annotations in Kotlin code."""
    if "@Config" not in source:
        return []
    stripped = strip_kotlin_comments(source)
    results: list[tuple[int, str | None]] = []
    i = 0
    n = len(stripped)
    while i < n:
        ch = stripped[i]
        if ch in ('"', "'"):
            i = _skip_string_literal(stripped, i)
            continue
        if ch == "@" and stripped.startswith("@Config", i):
            after_name = i + len("@Config")
            if after_name < n and (stripped[after_name].isalnum() or stripped[after_name] == "_"):
                i = after_name
                continue
            line_no = stripped.count("\n", 0, i) + 1
            j = after_name
            while j < n and stripped[j].isspace():
                j += 1
            if j < n and stripped[j] == "(":
                depth = 0
                start_args = j + 1
                k = j
                while k < n:
                    c = stripped[k]
                    if c in ('"', "'"):
                        k = _skip_string_literal(stripped, k)
                        continue
                    if c == "(":
                        depth += 1
                    elif c == ")":
                        depth -= 1
                        if depth == 0:
                            results.append((line_no, stripped[start_args:k]))
                            i = k + 1
                            break
                    k += 1
                else:
                    results.append((line_no, stripped[start_args:]))
                    i = n
            else:
                results.append((line_no, None))
                i = after_name
            continue
        i += 1
    return results


def _split_top_level_args(raw_args: str) -> list[str]:
    parts: list[str] = []
    current: list[str] = []
    depth = 0
    i = 0
    n = len(raw_args)
    while i < n:
        ch = raw_args[i]
        if ch in ('"', "'"):
            end = _skip_string_literal(raw_args, i)
            current.append(raw_args[i:end])
            i = end
            continue
        if ch in "([{":
            depth += 1
            current.append(ch)
        elif ch in ")]}":
            depth = max(0, depth - 1)
            current.append(ch)
        elif ch == "," and depth == 0:
            token = "".join(current).strip()
            if token:
                parts.append(token)
            current = []
        else:
            current.append(ch)
        i += 1
    trailing = "".join(current).strip()
    if trailing:
        parts.append(trailing)
    return parts


def _parse_config_args(raw_args: str) -> tuple[dict[str, str], list[str]]:
    named: dict[str, str] = {}
    positional: list[str] = []
    for part in _split_top_level_args(raw_args):
        if "=" in part:
            key, value = part.split("=", 1)
            key_clean = key.strip()
            if re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", key_clean):
                named[key_clean] = value.strip()
                continue
        positional.append(part)
    return named, positional


def _unquote_kotlin_string(value: str) -> str | None:
    v = value.strip()
    if len(v) >= 6 and v.startswith('"""') and v.endswith('"""'):
        return v[3:-3]
    if len(v) >= 2 and v.startswith('"') and v.endswith('"'):
        return v[1:-1]
    return None


def _normalize_expr(value: str) -> str:
    return re.sub(r"\s+", "", value.strip())


def validate_config_annotation(
    owner: str,
    raw_args: str | None,
    policy: ModuleRobolectricPolicy,
) -> tuple[list[str], str | None]:
    if raw_args is None or not raw_args.strip():
        return (
            [
                f"{owner}: empty @Config() annotation; remove it to inherit robolectric.properties defaults."
            ],
            None,
        )

    named, positional = _parse_config_args(raw_args)
    errors: list[str] = []

    if "sdk" in named:
        sdk_val = named["sdk"]
        if SDK_35_TOKEN_RE.search(sdk_val):
            errors.append(
                f"{owner}: redundant sdk = [35] (already set in robolectric.properties)."
            )

    if policy.default_application is not None and "application" in named:
        app_val = _normalize_expr(named["application"])
        short_name = policy.default_application.rsplit(".", 1)[-1]
        if app_val in (
            f"{short_name}::class",
            f"{policy.default_application}::class",
        ):
            errors.append(
                f"{owner}: redundant application = {short_name}::class (already set in robolectric.properties)."
            )

    if "qualifiers" in named:
        qual = _unquote_kotlin_string(named["qualifiers"])
        if qual is not None:
            if qual == policy.default_qualifiers:
                errors.append(
                    f'{owner}: redundant default qualifiers = "{policy.default_qualifiers}" '
                    "(already set in robolectric.properties)."
                )
            elif qual and qual not in policy.canonical_qualifiers:
                allowed = ", ".join(sorted(policy.canonical_qualifiers))
                errors.append(
                    f'{owner}: unapproved ad-hoc qualifiers = "{qual}". '
                    f"Use one of [{allowed}], omit @Config for default ({policy.default_qualifiers}), "
                    "or call RuntimeEnvironment.setQualifiers(...) inside a single edge-case test."
                )

    sig_parts: list[str] = []
    for k in sorted(named):
        norm_val = _normalize_expr(named[k])
        if k == "fontScale":
            try:
                if float(norm_val.rstrip("fF")) == 1.0:
                    continue
            except ValueError:
                pass
        elif k == "application" and norm_val.endswith("::class"):
            cls_ref = norm_val[: -len("::class")]
            norm_val = f"{cls_ref.rsplit('.', 1)[-1]}::class"
        elif k == "shadows" and norm_val.startswith("[") and norm_val.endswith("]"):
            inner = norm_val[1:-1]
            elems = sorted(e for e in inner.split(",") if e)
            norm_val = f"[{','.join(elems)}]"
        sig_parts.append(f"{k}={norm_val}")
    sig_parts.extend(_normalize_expr(p) for p in positional)
    signature = f"@Config({', '.join(sig_parts)})"
    return errors, signature


def check_test_config_helpers(repo_root: Path) -> list[str]:
    errors: list[str] = []
    helpers_path = repo_root / TEST_CONFIG_HELPERS_REL
    if not helpers_path.is_file():
        return [f"missing required shared test config helper '{TEST_CONFIG_HELPERS_REL}'."]

    stripped = strip_kotlin_comments(helpers_path.read_text(encoding="utf-8"))
    required_snippets = (
        ("fun resolveConfiguredTestForkEvery", "resolveConfiguredTestForkEvery helper"),
        ('"linkpoint.testForkEvery"', "global linkpoint.testForkEvery property override"),
        ("fun configureTestWorkerIsolation", "configureTestWorkerIsolation helper"),
        ("test.forkEvery = forkEvery", "test.forkEvery assignment"),
        ('"-XX:MaxMetaspaceSize=$maxMetaspaceSize"', "MaxMetaspaceSize JVM arg"),
        ('"-XX:+UseG1GC"', "G1GC JVM arg"),
        ('"-XX:SoftRefLRUPolicyMSPerMB=50"', "SoftRefLRUPolicyMSPerMB=50 JVM arg"),
    )
    for snippet, label in required_snippets:
        if snippet not in stripped:
            errors.append(f"{TEST_CONFIG_HELPERS_REL}: missing required {label}.")
    return errors


def check_android_library_plugin(repo_root: Path) -> list[str]:
    plugin_path = repo_root / ANDROID_LIBRARY_PLUGIN_REL
    if not plugin_path.is_file():
        return [f"missing required convention plugin '{ANDROID_LIBRARY_PLUGIN_REL}'."]

    stripped = strip_kotlin_comments(plugin_path.read_text(encoding="utf-8"))
    errors: list[str] = []
    if not RESOLVE_FORK_EVERY_CALL_RE.search(stripped):
        errors.append(
            f"{ANDROID_LIBRARY_PLUGIN_REL}: must resolve forkEvery via resolveConfiguredTestForkEvery(...)."
        )
    if not CONFIGURE_ISOLATION_CALL_RE.search(stripped):
        errors.append(
            f"{ANDROID_LIBRARY_PLUGIN_REL}: must configure test worker isolation via configureTestWorkerIsolation(...)."
        )
    if not ANDROID_METASPACE_TOKEN_RE.search(stripped):
        errors.append(
            f"{ANDROID_LIBRARY_PLUGIN_REL}: must configure 1024m Metaspace cap via DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE."
        )
    if JVM_METASPACE_IN_ANDROID_RE.search(stripped):
        errors.append(
            f"{ANDROID_LIBRARY_PLUGIN_REL}: must not downgrade Android unit test Metaspace to 512m."
        )
    return errors


def check_repository(repo_root: Path) -> tuple[list[str], dict[str, int]]:
    errors: list[str] = []
    stats = {
        "modules_checked": 0,
        "android_modules_checked": 0,
        "test_files_scanned": 0,
        "config_annotations_checked": 0,
    }

    errors.extend(check_test_config_helpers(repo_root))

    android_library_plugin_checked = False
    for build_file in sorted(repo_root.glob("*/build.gradle.kts")):
        module_dir = build_file.parent
        module_name = module_dir.name
        if module_name in EXCLUDED_MODULE_DIRS:
            continue

        has_test_dir = (module_dir / "src/test").is_dir()
        if not has_test_dir and module_name not in KNOWN_UNIT_TEST_MODULES:
            continue

        rel_build = build_file.relative_to(repo_root).as_posix()
        stripped = strip_kotlin_comments(build_file.read_text(encoding="utf-8"))
        is_android = bool(ANDROID_PLUGIN_RE.search(stripped))
        uses_android_lib_convention = bool(ANDROID_LIBRARY_CONVENTION_RE.search(stripped))

        stats["modules_checked"] += 1
        if uses_android_lib_convention:
            if not android_library_plugin_checked:
                android_library_plugin_checked = True
                errors.extend(check_android_library_plugin(repo_root))
        else:
            if not RESOLVE_FORK_EVERY_CALL_RE.search(stripped):
                errors.append(
                    f"{rel_build}: must resolve forkEvery via resolveConfiguredTestForkEvery(...)."
                )
            if not CONFIGURE_ISOLATION_CALL_RE.search(stripped):
                errors.append(
                    f"{rel_build}: must configure worker recycling via configureTestWorkerIsolation(...)."
                )
            if is_android:
                if not ANDROID_METASPACE_TOKEN_RE.search(stripped):
                    errors.append(
                        f"{rel_build}: Android module must use 1024m Metaspace cap (DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE)."
                    )
                if JVM_METASPACE_IN_ANDROID_RE.search(stripped):
                    errors.append(
                        f"{rel_build}: Android module must not downgrade Metaspace to 512m."
                    )

        if not (is_android and has_test_dir):
            continue

        stats["android_modules_checked"] += 1
        policy = policy_for_module(module_name)
        props_path = module_dir / "src/test/resources/robolectric.properties"
        rel_props = props_path.relative_to(repo_root).as_posix()
        if not props_path.is_file():
            errors.append(
                f"{rel_props}: missing required robolectric.properties for Android module :{module_name}."
            )
        else:
            props = parse_properties_file(props_path)
            if props.get("sdk") != policy.default_sdk:
                errors.append(
                    f"{rel_props}: expected sdk={policy.default_sdk}, got {props.get('sdk')!r}."
                )
            if props.get("qualifiers") != policy.default_qualifiers:
                errors.append(
                    f"{rel_props}: expected qualifiers={policy.default_qualifiers}, "
                    f"got {props.get('qualifiers')!r}."
                )
            if policy.default_application is not None:
                if props.get("application") != policy.default_application:
                    errors.append(
                        f"{rel_props}: expected application={policy.default_application}, "
                        f"got {props.get('application')!r}."
                    )

        kotlin_test_dir = module_dir / "src/test/kotlin"
        if not kotlin_test_dir.is_dir():
            continue

        distinct_configs: set[str] = set()
        for kt_file in sorted(kotlin_test_dir.rglob("*.kt")):
            rel_kt = kt_file.relative_to(repo_root).as_posix()
            if rel_kt == ROBOLECTRIC_GUARDRAIL_SELF_REL:
                continue
            stats["test_files_scanned"] += 1
            annotations = extract_config_annotations(kt_file.read_text(encoding="utf-8"))
            for line_no, raw_args in annotations:
                stats["config_annotations_checked"] += 1
                ann_errors, signature = validate_config_annotation(
                    owner=f"{rel_kt}:{line_no}",
                    raw_args=raw_args,
                    policy=policy,
                )
                errors.extend(ann_errors)
                if signature is not None:
                    distinct_configs.add(signature)

        if len(distinct_configs) > policy.max_distinct_configs:
            joined = ", ".join(sorted(distinct_configs))
            errors.append(
                f":{module_name}: expected at most {policy.max_distinct_configs} distinct @Config "
                f"combinations, found {len(distinct_configs)} ({joined})."
            )

    return errors, stats


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Validate shared test forkEvery policy, robolectric.properties defaults, "
            "and canonical @Config usage across all Gradle modules."
        )
    )
    parser.add_argument(
        "--repo-root",
        default=str(Path(__file__).resolve().parents[2]),
        help="Path to the repository root.",
    )
    args = parser.parse_args(argv)
    repo_root = Path(args.repo_root).resolve()

    errors, stats = check_repository(repo_root)
    if errors:
        for err in errors:
            sys.stderr.write(f"check_test_fork_and_robolectric_guardrails error: {err}\n")
        return 1

    print(
        "[check_test_fork_and_robolectric_guardrails] OK: "
        f"verified fork policy across {stats['modules_checked']} module(s), "
        f"robolectric.properties across {stats['android_modules_checked']} Android module(s), "
        f"and {stats['config_annotations_checked']} @Config annotation(s) across "
        f"{stats['test_files_scanned']} Kotlin test file(s)."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
