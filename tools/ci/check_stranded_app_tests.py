#!/usr/bin/env python3
"""Prevent new stranded unit tests from entering app/src/test/kotlin.

A test file under ``app/src/test/kotlin`` is considered "stranded" if it:
  1. References zero top-level production declarations in ``app/src/main/kotlin``
     (neither directly nor transitively through ``app/src/test/kotlin`` helper files),
  2. References zero ``app/src/main/res`` resources (``R.<type>.<name>``),
  3. Does not reference ``BuildConfig`` or ``LinkpointApp``, and
  4. Is not a benchmark (``*BenchmarkTest.kt``) or Roborazzi snapshot test.

Legacy stranded tests are ratcheted in ``tools/ci/stranded_app_test_allowlist.txt``.
Adding a new stranded test file fails CI with a hint pointing to the inferred owning
module; migrating or removing an allowlisted test requires removing its stale entry
from the allowlist to lock in progress.
"""

from __future__ import annotations

import argparse
from collections import defaultdict
from pathlib import Path
import re
import sys

DEFAULT_ALLOWLIST_REL = "tools/ci/stranded_app_test_allowlist.txt"

EXTRACTED_MODULES: tuple[str, ...] = (
    "core",
    "wear-contract",
    "viewer-contracts",
    "world",
    "viewer-data",
    "media-audio",
    "viewer-host",
    "viewer-theme",
    "viewer-ui-state",
    "viewer-ui-components",
    "viewer-host-ui",
    "feature-build-studio",
    "feature-settings",
    "feature-inventory",
    "feature-social",
    "feature-world-tools",
)

_TOP_DECL_RE = re.compile(
    r"^(?:(?:public|internal|open|final|abstract|sealed|data|enum|annotation|value|inline|"
    r"external|expect|actual|suspend|tailrec|operator|infix|const)\s+)*"
    r"(?:class|interface|object|fun|val|var|typealias)\s+"
    r"(?:<[^>]+>\s+)?(?:[A-Za-z0-9_?.<>]+\.)?([A-Za-z_][A-Za-z0-9_]*)",
    re.MULTILINE,
)
_PKG_RE = re.compile(r"^\s*package\s+([A-Za-z0-9_.]+)", re.MULTILINE)
_IMP_RE = re.compile(r"^\s*import\s+([A-Za-z0-9_.]+(?:\.\*)?)", re.MULTILINE)
_IDENT_RE = re.compile(r"\b[A-Za-z_][A-Za-z0-9_]*\b")
_FQ_RE = re.compile(r"\bapp\.linkpoint\.[A-Za-z0-9_.]+\b")
_R_REF_RE = re.compile(
    r"\bR\.(?:string|drawable|id|layout|color|dimen|raw|xml|style|plurals|array|"
    r"bool|integer|attr|font|mipmap|menu)\.([A-Za-z0-9_]+)"
)
_RES_NAME_RE = re.compile(r'name="([A-Za-z0-9_]+)"')
_APP_SENTINEL_RE = re.compile(r"\b(?:BuildConfig|LinkpointApp)\b")
_BLOCK_COMMENT_RE = re.compile(r"/\*.*?\*/", re.DOTALL)
_LINE_COMMENT_RE = re.compile(r"//[^\n]*")


def strip_comments(text: str) -> str:
    text = _BLOCK_COMMENT_RE.sub(" ", text)
    return _LINE_COMMENT_RE.sub(" ", text)


def _collect_module_symbols(src_dir: Path) -> tuple[set[str], dict[str, set[str]]]:
    fq_syms: set[str] = set()
    by_pkg: dict[str, set[str]] = defaultdict(set)
    if not src_dir.is_dir():
        return fq_syms, {}
    for kt_file in sorted(src_dir.rglob("*.kt")):
        text = kt_file.read_text(encoding="utf-8", errors="ignore")
        pkg_match = _PKG_RE.search(text)
        pkg = pkg_match.group(1) if pkg_match else ""
        for match in _TOP_DECL_RE.finditer(text):
            name = match.group(1)
            fq_syms.add(f"{pkg}.{name}" if pkg else name)
            by_pkg[pkg].add(name)
    return fq_syms, dict(by_pkg)


def _collect_app_resources(res_dir: Path) -> set[str]:
    names: set[str] = set()
    if not res_dir.is_dir():
        return names
    for xml_file in res_dir.rglob("*.xml"):
        if "values" in xml_file.parent.name:
            text = xml_file.read_text(encoding="utf-8", errors="ignore")
            names.update(_RES_NAME_RE.findall(text))
        else:
            names.add(xml_file.stem)
    return names


def _references_symbols(
    idents: set[str],
    imports: list[str],
    fqs: set[str],
    pkg: str,
    fq_syms: set[str],
    by_pkg: dict[str, set[str]],
) -> bool:
    for imp in imports:
        if imp in fq_syms:
            return True
        if imp.endswith(".*"):
            imp_pkg = imp[:-2]
            if imp_pkg in by_pkg and (idents & by_pkg[imp_pkg]):
                return True
        else:
            parts = imp.split(".")
            for idx in range(2, len(parts)):
                if ".".join(parts[:idx]) in fq_syms:
                    return True
    if pkg in by_pkg and (idents & by_pkg[pkg]):
        return True
    for fq in fqs:
        if fq in fq_syms:
            return True
    return False


def _load_allowlist(allowlist_path: Path) -> set[str]:
    if not allowlist_path.is_file():
        return set()
    entries: set[str] = set()
    for raw_line in allowlist_path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        entries.add(line)
    return entries


def find_stranded_app_tests(repo_root: Path) -> dict[str, str]:
    """Return a mapping of stranded ``app/src/test/kotlin/...Test.kt`` rel paths to inferred owners."""
    app_test_dir = repo_root / "app/src/test/kotlin"
    if not app_test_dir.is_dir():
        return {}

    app_fq_syms, app_by_pkg = _collect_module_symbols(repo_root / "app/src/main/kotlin")
    app_res_names = _collect_app_resources(repo_root / "app/src/main/res")

    # Collect extracted module symbols for owning-module hints.
    ext_syms: dict[str, tuple[set[str], dict[str, set[str]]]] = {}
    for mod in EXTRACTED_MODULES:
        ext_syms[mod] = _collect_module_symbols(repo_root / mod / "src/main/kotlin")

    all_app_test_files = sorted(app_test_dir.rglob("*.kt"))
    helper_files = [p for p in all_app_test_files if not p.name.endswith("Test.kt")]
    test_files = [p for p in all_app_test_files if p.name.endswith("Test.kt")]

    # Pre-parse helper files and compute transitive closure of helpers that depend on :app.
    helper_meta: list[tuple[Path, str, set[str], list[str], set[str], set[str], bool]] = []
    helper_decls_by_pkg: dict[str, set[str]] = defaultdict(set)
    helper_fq_decls: set[str] = set()

    for hf in helper_files:
        txt = strip_comments(hf.read_text(encoding="utf-8", errors="ignore"))
        pm = _PKG_RE.search(txt)
        pkg = pm.group(1) if pm else ""
        idents = set(_IDENT_RE.findall(txt))
        imports = _IMP_RE.findall(txt)
        fqs = set(_FQ_RE.findall(txt))
        decls = set(_TOP_DECL_RE.findall(txt))
        r_refs = set(_R_REF_RE.findall(txt))
        direct_app = (
            _references_symbols(idents, imports, fqs, pkg, app_fq_syms, app_by_pkg)
            or bool(r_refs & app_res_names)
            or bool(_APP_SENTINEL_RE.search(txt))
        )
        helper_meta.append((hf, pkg, idents, imports, fqs, decls, direct_app))

    app_dependent_helpers: set[Path] = {m[0] for m in helper_meta if m[6]}
    changed = True
    while changed:
        changed = False
        app_helper_fq: set[str] = set()
        app_helper_by_pkg: dict[str, set[str]] = defaultdict(set)
        for hf, pkg, _, _, _, decls, _ in helper_meta:
            if hf in app_dependent_helpers:
                for d in decls:
                    app_helper_fq.add(f"{pkg}.{d}" if pkg else d)
                    app_helper_by_pkg[pkg].add(d)
        for hf, pkg, idents, imports, fqs, _, _ in helper_meta:
            if hf in app_dependent_helpers:
                continue
            if _references_symbols(idents, imports, fqs, pkg, app_helper_fq, app_helper_by_pkg):
                app_dependent_helpers.add(hf)
                changed = True

    for hf, pkg, _, _, _, decls, _ in helper_meta:
        if hf in app_dependent_helpers:
            for d in decls:
                helper_fq_decls.add(f"{pkg}.{d}" if pkg else d)
                helper_decls_by_pkg[pkg].add(d)

    mod_rank = {m: idx for idx, m in enumerate(EXTRACTED_MODULES)}
    stranded: dict[str, str] = {}

    for tf in test_files:
        if tf.name.endswith("BenchmarkTest.kt") or "Roborazzi" in tf.name:
            continue
        raw = tf.read_text(encoding="utf-8", errors="ignore")
        if "captureRoboImage" in raw:
            continue
        txt = strip_comments(raw)
        pm = _PKG_RE.search(txt)
        pkg = pm.group(1) if pm else ""
        idents = set(_IDENT_RE.findall(txt))
        imports = _IMP_RE.findall(txt)
        fqs = set(_FQ_RE.findall(txt))

        if _APP_SENTINEL_RE.search(txt):
            continue
        if _references_symbols(idents, imports, fqs, pkg, app_fq_syms, app_by_pkg):
            continue
        if _references_symbols(idents, imports, fqs, pkg, helper_fq_decls, helper_decls_by_pkg):
            continue
        r_refs = set(_R_REF_RE.findall(txt))
        if r_refs & app_res_names:
            continue

        # Infer owning extracted module (highest-ranked module referenced).
        referenced_ext = [
            mod
            for mod in EXTRACTED_MODULES
            if _references_symbols(idents, imports, fqs, pkg, ext_syms[mod][0], ext_syms[mod][1])
        ]
        owner = (
            f":{max(referenced_ext, key=lambda m: mod_rank[m])}"
            if referenced_ext
            else "owning extracted module"
        )
        rel = tf.relative_to(repo_root).as_posix()
        stranded[rel] = owner

    return stranded


def check_stranded_app_tests(
    repo_root: Path,
    *,
    allowlist_rel: str = DEFAULT_ALLOWLIST_REL,
) -> tuple[list[str], dict[str, str]]:
    app_test_dir = repo_root / "app/src/test/kotlin"
    if not app_test_dir.is_dir():
        return [], {}

    stranded = find_stranded_app_tests(repo_root)
    allowlist_path = repo_root / allowlist_rel
    allowlisted = _load_allowlist(allowlist_path)

    errors: list[str] = []
    unlisted = sorted(set(stranded.keys()) - allowlisted)
    for rel in unlisted:
        owner = stranded[rel]
        errors.append(
            f"check_stranded_app_tests error: {rel} references zero :app production "
            f"declarations or :app resources; move it into {owner}/src/test/kotlin instead "
            f"of adding new stranded tests under app/src/test/kotlin."
        )

    stale = sorted(allowlisted - set(stranded.keys()))
    for rel in stale:
        errors.append(
            f"check_stranded_app_tests error: stale entry in {allowlist_rel}: {rel} "
            f"(file was migrated, deleted, or now references :app declarations; remove it "
            f"from the allowlist to lock in progress)."
        )

    return errors, stranded


def write_allowlist(allowlist_path: Path, stranded: dict[str, str]) -> None:
    header = [
        "# Ratchet allowlist of legacy stranded *Test.kt files under app/src/test/kotlin",
        "# that reference zero :app production declarations or :app resources.",
        "# Do NOT add new entries here — place new tests in their owning module instead.",
        "# Removing a migrated test requires removing its entry from this file.",
    ]
    body = sorted(stranded.keys())
    allowlist_path.write_text("\n".join(header + body) + "\n", encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".", help="Path to the repository root.")
    parser.add_argument(
        "--allowlist",
        default=DEFAULT_ALLOWLIST_REL,
        help="Path (relative to repo root) to the ratchet allowlist file.",
    )
    parser.add_argument(
        "--write-allowlist",
        action="store_true",
        help="Regenerate the allowlist file from currently stranded tests and exit 0.",
    )
    args = parser.parse_args(argv)

    repo_root = Path(args.repo_root).resolve()
    app_test_dir = repo_root / "app/src/test/kotlin"
    if not app_test_dir.is_dir():
        print("[check_stranded_app_tests] SKIP: app/src/test/kotlin not present.")
        return 0

    if args.write_allowlist:
        stranded = find_stranded_app_tests(repo_root)
        allowlist_path = repo_root / args.allowlist
        write_allowlist(allowlist_path, stranded)
        print(
            f"[check_stranded_app_tests] Wrote {len(stranded)} entries to {args.allowlist}."
        )
        return 0

    errors, stranded = check_stranded_app_tests(repo_root, allowlist_rel=args.allowlist)
    if errors:
        for err in errors:
            sys.stderr.write(f"{err}\n")
        return 1

    print(
        f"[check_stranded_app_tests] OK: 0 new stranded app tests "
        f"({len(stranded)} legacy allowlisted entries in {args.allowlist})."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
