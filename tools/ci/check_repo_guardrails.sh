#!/usr/bin/env bash
# Shared repository guardrail check for Linkpoint-Android:
#   1. Verifies file existence, on-disk execute permissions, and Git index mode 100755
#      for all required executable scripts/hooks (including .githooks/pre-push).
#   2. Verifies Gradle wrapper distributionSha256Sum (gradle-wrapper.properties) and
#      gradle-wrapper.jar SHA-256 checksums.
#   3. Runs the GitHub Actions SHA-pinning check (tools/ci/check_pinned_actions.sh).
#   4. Validates .github/dependabot.yml schema, no Gradle wildcard "*" catch-all group,
#      minor/patch-only grouping, isolation of high-risk toolchain updates, and parity
#      between `# dependabot-hold:` markers in gradle/libs.versions.toml and Gradle ignore rules.
#   5. Validates .github/rulesets/main-protection.json (including pull_request
#      review thread resolution and stale review dismissal),
#      .github/rulesets/shared-branches-protection.json (non_fast_forward on shared
#      branches without deletion or pull_request rules),
#      .github/rulesets/sync-branches-protection.json (deletion and non_fast_forward
#      protection on import-build and tests-only without pull_request rules,
#      matching BASE_PROTECTED_BRANCHES in tools/ci/prune_merged_branches.py),
#      single-writer non-force sync workflow uniqueness (.github/workflows/sync-branches.yml
#      with a non-empty concurrency group and cancel-in-progress: false),
#      .coderabbit.yaml request_changes_workflow, and .githooks/pre-push ancestry checks.
#   6. Validates every .github/workflows/*.yml actions/upload-artifact step scopes
#      its artifact name with github.run_attempt (directly or via a step output)
#      or sets overwrite: true so workflow reruns do not fail with HTTP 409.
#   7. Validates .githooks/pre-commit, AGENTS.md, docs/AUTO-PUBLISH.md, and README.md
#      parity against .github/actions/setup-android-sdk/action.yml (SDK package and
#      cache key), .github/workflows/reusable-verify.yml (key Gradle tasks, GMD
#      instrumentation command, consolidated tools/ci/check_repo_guardrails.sh execution
#      inside detect-changes after closed-PR short-circuiting with no standalone
#      repo-guardrails job, needs: [detect-changes] on every downstream verification
#      job, and fail-closed detect-changes enforcement in verify-gate),
#      .github/workflows/refresh-verification-metadata.yml (:app:assembleDebugAndroidTest
#      in local --write-verification-metadata commands), and
#      .github/workflows/publish.yml (no stale push-triggered publishing claims when
#      publish.yml has no push trigger).
#   8. Validates .github/workflows/publish.yml gates jobs.build and jobs.build-wear
#      behind needs: [verify], if: github.ref == 'refs/heads/main', and
#      environment: production-release so unreviewed branches cannot access
#      production signing secrets, while forbidding environment: and secrets.*
#      references on the secret-free jobs.release job.
#   9. Rejects any .github/workflows/*.yml declaring pull_request_target under on.
#  10. Verifies every workflow installing or caching Android SDK packages uses
#      ./.github/actions/setup-android-sdk instead of inline sdkmanager/cache steps.
#  11. Verifies all actions/cache* references across .github/workflows/*.yml and
#      .github/actions/*/action.yml pin one uniform 40-character commit SHA.
#  12. Verifies XML well-formedness for all module AndroidManifest.xml files
#      (<module>/src/<variant>/AndroidManifest.xml), all variant resource XML files
#      (<module>/src/<variant>/res/**/*.xml), and gradle/verification-metadata.xml
#      using Python's xml.etree.ElementTree, and validates AAPT2 string escaping
#      and per-locale duplicate keys across app/ and wear/ resource catalogs via
#      tools/ci/check_android_string_escaping.py.
#  13. Enforces the source-scraping unit test ratchet allowlist via
#      tools/ci/check_source_scraping_tests.py and tools/ci/source_scraping_test_allowlist.txt,
#      and enforces static Kotlin production source invariants, unused-import
#      checks, and compose_stability.conf completeness/hygiene/soundness via
#      tools/ci/check_kotlin_source_invariants.py,
#      tools/ci/check_unused_kotlin_imports.py, and
#      tools/ci/check_compose_stability_conf.py.
#  14. Enforces the repository no-R8 build policy (Dec 15, 2026 directive): rejects
#      isMinifyEnabled = true, isShrinkResources = true, proguardFiles, testProguardFile,
#      minifiedDebug in Gradle scripts (after stripping comments), tracked/working *.pro
#      files, and audit_r8_outputs.py / minifiedDebug references in .github/workflows/*.yml.
#  15. Rejects bare apt-get invocations in .github/workflows/*.yml so Linux package
#      installation uses retried noninteractive helper scripts.
#  16. Validates .github/workflows/ruleset-sync.yml is manual workflow_dispatch-only,
#      keeps top-level permissions at contents: read, pins every external action by
#      40-character SHA, defaults dry_run to true, restricts execution to
#      refs/heads/main, and targets the ruleset-admin environment for live apply.
#  17. Rejects secret/credential template placeholders under pr_review in
#      .revyl/config.yaml via tools/ci/check_revyl_config.py.
#  18. Verifies wear/build.gradle.kts aligns Robolectric unit test memory/fork caps
#      with app/build.gradle.kts (no hardcoded "2g" heap, no eager availableProcessors()
#      outside doFirst, G1GC/metaspace/soft-ref JVM flags, and linkpoint.maxTestForks support).
#  19. Validates tools/ci/benchmark_baseline.json schema, sample-floor invariants, and
#      default-threshold alignment with .github/workflows/benchmark-baseline-refresh.yml
#      via tools/ci/report_benchmarks.py --validate-baseline --check-refresh-workflow.
#  20. Rejects direct ${{ ... }} expression interpolation inside run: shell blocks
#      across .github/workflows/*.yml and .github/actions/*/action.yml so dynamic
#      values are passed through step env: bindings or runner environment variables.
#  21. Rejects `{ ... } ... | tee` piped subshells in .github/workflows/*.yml and
#      .github/actions/*/action.yml run: blocks that assign a shell variable inside
#      the subshell and reference it in the parent shell after the pipe (which
#      silently drops non-zero exit codes updated inside the subshell).
#  22. Validates all .github/workflows/*.yml and .github/actions/*/action.yml files
#      for duplicate mapping keys inside the same YAML mapping block via Psych AST
#      parsing (ignoring block-scalar run: scripts) so bad conflict merges fail
#      Repo Guardrails before merge.

set -euo pipefail

RULESET_ONLY=false
DOCS_ONLY=false
while [ "$#" -gt 0 ]; do
    case "$1" in
        --ruleset-only)
            RULESET_ONLY=true
            shift
            ;;
        --docs-only)
            DOCS_ONLY=true
            shift
            ;;
        *)
            echo "check_repo_guardrails error: unknown option '$1'." >&2
            exit 2
            ;;
    esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
cd "$REPO_ROOT"

if [ "$RULESET_ONLY" != true ]; then
REQUIRED_EXECUTABLES=(
    "gradlew"
    ".githooks/pre-commit"
    ".githooks/pre-push"
    "tools/compile_materials.sh"
    "tools/ci/install_ccache.sh"
    "tools/ci/setup_filament_matc.sh"
    "tools/ci/check_pinned_actions.sh"
    "tools/ci/check_repo_guardrails.sh"
    "tools/ci/apply_main_ruleset.sh"
    "tools/ci/provision_physical_device_lab.sh"
    "tools/ci/check_main_merge_commit.sh"
    "tools/ci/merge_strings_xml.py"
    "tools/ci/merge_verification_metadata_xml.py"
    "tools/ci/sort_string_catalogs.py"
    "tools/ci/audit_open_prs.py"
    "tools/ci/check_android_string_escaping.py"
    "tools/ci/check_benchmark_coverage_guardrail.py"
    "tools/ci/check_compose_stability_conf.py"
    "tools/ci/check_contract_provenance.py"
    "tools/ci/check_form_factor_tokens_parity.py"
    "tools/ci/check_ime_branch_swaps.py"
    "tools/ci/check_kotlin_file_size.py"
    "tools/ci/check_composable_function_size.py"
    "tools/ci/check_kotlin_function_size.py"
    "tools/ci/check_kotlin_source_invariants.py"
    "tools/ci/check_module_abi_guardrails.py"
    "tools/ci/check_named_viewer_resources.py"
    "tools/ci/check_overlay_snapshot_drift.py"
    "tools/ci/check_polling_guardrail_coverage.py"
    "tools/ci/check_unused_kotlin_imports.py"
    "tools/ci/check_xml_localization_guardrails.py"
    "tools/ci/check_revyl_config.py"
    "tools/ci/check_source_scraping_tests.py"
    "tools/ci/check_stranded_app_tests.py"
    "tools/ci/check_test_determinism_guardrails.py"
    "tools/ci/check_test_fork_and_robolectric_guardrails.py"
    "tools/ci/check_test_shard_timings_manifest.py"
    "tools/ci/check_test_timeout_and_scope_guardrails.py"
    "tools/ci/check_trace_catalog_parity.py"
    "tools/ci/check_unweighted_space_between_rows.py"
    "tools/ci/promote_device_baselines.py"
    "tools/ci/prune_merged_branches.py"
    "tools/ci/prune_merged_branches.sh"
    "tools/ci/run_helper_tests.py"
    "tools/ci/summarize_verification_diff.py"
    "tools/ci/verify_apk_native_alignment.py"
    "tools/ci/verify_gradle_memory_budget.py"
    "tools/opensim/install_libgdiplus.sh"
)

in_git_repo=false
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    in_git_repo=true
fi

violations=0

check_exec_file() {
    local path="$1"

    if [ ! -f "$path" ]; then
        echo "check_repo_guardrails error: required file '$path' is missing." >&2
        violations=$((violations + 1))
        return
    fi

    if [ ! -x "$path" ]; then
        echo "check_repo_guardrails error: '$path' is not executable on disk." >&2
        echo "Fix with: chmod +x $path && git update-index --chmod=+x $path" >&2
        violations=$((violations + 1))
    fi

    if [ "$in_git_repo" = true ]; then
        local stage_lines
        stage_lines="$(git ls-files --stage -- "$path" || true)"
        if [ -z "$stage_lines" ]; then
            echo "check_repo_guardrails error: '$path' is not tracked in the git index (expected mode 100755)." >&2
            echo "Fix with: chmod +x $path && git add --chmod=+x $path" >&2
            violations=$((violations + 1))
        else
            while IFS= read -r stage_line; do
                [ -z "$stage_line" ] && continue
                local mode="${stage_line%% *}"
                if [ "$mode" != "100755" ]; then
                    echo "check_repo_guardrails error: '$path' has git index mode $mode (expected 100755)." >&2
                    echo "Fix with: chmod +x $path && git update-index --chmod=+x $path" >&2
                    violations=$((violations + 1))
                fi
            done <<< "$stage_lines"
        fi
    fi
}

for req_file in "${REQUIRED_EXECUTABLES[@]}"; do
    check_exec_file "$req_file"
done

if [ "$violations" -gt 0 ]; then
    exit 1
fi

echo "[check_repo_guardrails] OK: all ${#REQUIRED_EXECUTABLES[@]} required files exist, are executable on disk, and have git index mode 100755."

if [ "$DOCS_ONLY" != true ]; then
# Verify Gradle wrapper distributionSha256Sum and gradle-wrapper.jar SHA-256 before invoking ./gradlew.
EXPECTED_DIST_SHA256="b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b"
EXPECTED_WRAPPER_JAR_SHA256="621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8"
WRAPPER_PROPS="gradle/wrapper/gradle-wrapper.properties"
WRAPPER_JAR="gradle/wrapper/gradle-wrapper.jar"

if [ ! -f "$WRAPPER_PROPS" ]; then
    echo "check_repo_guardrails error: required file '$WRAPPER_PROPS' is missing." >&2
    exit 1
fi

ACTUAL_DIST_SHA256="$(sed -nE 's/^[[:space:]]*distributionSha256Sum[[:space:]]*=[[:space:]]*([0-9a-fA-F]+)[[:space:]]*$/\1/p' "$WRAPPER_PROPS" | tr -d '\r' | tail -n 1)"
if [ -z "$ACTUAL_DIST_SHA256" ]; then
    echo "check_repo_guardrails error: '$WRAPPER_PROPS' is missing distributionSha256Sum." >&2
    echo "Expected: distributionSha256Sum=$EXPECTED_DIST_SHA256" >&2
    exit 1
fi
if [ "$ACTUAL_DIST_SHA256" != "$EXPECTED_DIST_SHA256" ]; then
    echo "check_repo_guardrails error: '$WRAPPER_PROPS' distributionSha256Sum mismatch." >&2
    echo "  actual:   $ACTUAL_DIST_SHA256" >&2
    echo "  expected: $EXPECTED_DIST_SHA256" >&2
    exit 1
fi

if [ ! -f "$WRAPPER_JAR" ]; then
    echo "check_repo_guardrails error: required file '$WRAPPER_JAR' is missing." >&2
    exit 1
fi

if command -v sha256sum >/dev/null 2>&1; then
    ACTUAL_WRAPPER_JAR_SHA256="$(sha256sum "$WRAPPER_JAR" | awk '{print $1}')"
elif command -v shasum >/dev/null 2>&1; then
    ACTUAL_WRAPPER_JAR_SHA256="$(shasum -a 256 "$WRAPPER_JAR" | awk '{print $1}')"
else
    echo "check_repo_guardrails error: neither sha256sum nor shasum is available to verify '$WRAPPER_JAR'." >&2
    exit 1
fi

if [ "$ACTUAL_WRAPPER_JAR_SHA256" != "$EXPECTED_WRAPPER_JAR_SHA256" ]; then
    echo "check_repo_guardrails error: '$WRAPPER_JAR' SHA-256 mismatch." >&2
    echo "  actual:   $ACTUAL_WRAPPER_JAR_SHA256" >&2
    echo "  expected: $EXPECTED_WRAPPER_JAR_SHA256" >&2
    exit 1
fi

echo "[check_repo_guardrails] OK: Gradle wrapper distributionSha256Sum and gradle-wrapper.jar SHA-256 verified."

# Verify XML well-formedness for required app/wear/macrobenchmark XML paths, gradle/verification-metadata.xml, and all discovered Android module manifests (<module>/src/<variant>/AndroidManifest.xml) and variant resource XML files (<module>/src/<variant>/res/**/*.xml).
if ! command -v python3 >/dev/null 2>&1; then
    echo "check_repo_guardrails error: python3 is required to validate XML files but was not found on PATH." >&2
    exit 1
fi
if ! python3 -c 'import os, subprocess, sys, xml.etree.ElementTree as ET
from pathlib import Path, PurePosixPath

repo_root = Path(sys.argv[1])
has_wear = (repo_root / "wear/build.gradle.kts").is_file()
has_macrobenchmark = (repo_root / "macrobenchmark/build.gradle.kts").is_file()
required_files = [
    "app/src/main/AndroidManifest.xml",
    "gradle/verification-metadata.xml",
]
res_dirs = ["app/src/main/res"]
if has_wear:
    required_files.append("wear/src/main/AndroidManifest.xml")
    res_dirs.append("wear/src/main/res")
if has_macrobenchmark:
    required_files.append("macrobenchmark/src/main/AndroidManifest.xml")

skip_dirs = {".git", ".gradle", "build", ".idea"}


def is_android_xml_path(rel: str) -> bool:
    parts = PurePosixPath(rel).parts
    if any(part in skip_dirs for part in parts):
        return False
    for idx, part in enumerate(parts):
        if part != "src":
            continue
        if idx == 0:
            return False
        remaining = parts[idx + 1 :]
        if len(remaining) == 2 and remaining[1] == "AndroidManifest.xml":
            return True
        if len(remaining) >= 3 and remaining[1] == "res" and remaining[-1].endswith(".xml"):
            return True
        return False
    return False


errors: list[str] = []
xml_files_by_rel: dict[str, Path] = {}
required_file_set = set(required_files)

for rel in required_files:
    path = repo_root / rel
    if not path.is_file():
        errors.append(f"check_repo_guardrails error: required file '\''{rel}'\'' is missing.")
    else:
        xml_files_by_rel[rel] = path

for res_rel in res_dirs:
    res_dir = repo_root / res_rel
    if not res_dir.is_dir():
        errors.append(f"check_repo_guardrails error: required directory '\''{res_rel}'\'' is missing.")
    else:
        res_xml = sorted(
            (p for p in res_dir.rglob("*.xml") if not p.is_dir()),
            key=lambda p: p.relative_to(repo_root).as_posix(),
        )
        if not res_xml:
            errors.append(f"check_repo_guardrails error: required directory '\''{res_rel}'\'' contains no XML files.")
        else:
            for p in res_xml:
                xml_files_by_rel[p.relative_to(repo_root).as_posix()] = p

discovered_rel: list[str] = []
if (repo_root / ".git").exists():
    proc = subprocess.run(
        ["git", "ls-files", "-z", "--", "*.xml"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        errors.append(
            f"check_repo_guardrails error: failed to list tracked XML files via git ls-files (exit {proc.returncode}): {proc.stderr.strip()}"
        )
    else:
        for entry in proc.stdout.split("\0"):
            rel = entry.strip().replace("\\", "/")
            while rel.startswith("./"):
                rel = rel[2:]
            if rel and is_android_xml_path(rel):
                discovered_rel.append(rel)
else:
    for dirpath, dirnames, filenames in os.walk(repo_root):
        dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
        for name in sorted(filenames):
            if name.endswith(".xml"):
                rel = (Path(dirpath) / name).relative_to(repo_root).as_posix()
                if is_android_xml_path(rel):
                    discovered_rel.append(rel)

for rel in sorted(set(discovered_rel)):
    if rel in xml_files_by_rel or rel in required_file_set:
        continue
    path = repo_root / rel
    if path.is_file():
        xml_files_by_rel[rel] = path

xml_files = [xml_files_by_rel[rel] for rel in sorted(xml_files_by_rel)]

for xml_path in xml_files:
    rel = xml_path.relative_to(repo_root).as_posix()
    try:
        ET.parse(xml_path)
    except ET.ParseError as exc:
        line, col = exc.position
        if line is not None and col is not None:
            errors.append(
                f"check_repo_guardrails error: {rel} is not well-formed XML (line {line}, column {col}): {exc}"
            )
        else:
            errors.append(f"check_repo_guardrails error: {rel} is not well-formed XML: {exc}")
    except OSError as exc:
        errors.append(f"check_repo_guardrails error: {rel} could not be read: {exc}")

if errors:
    for err in errors:
        sys.stderr.write(f"{err}\n")
    sys.exit(1)

scope_parts = [
    "<module>/src/<variant>/AndroidManifest.xml",
    "<module>/src/<variant>/res/**/*.xml",
    "gradle/verification-metadata.xml",
]
checked_scope = ", ".join(scope_parts)
print(
    f"[check_repo_guardrails] OK: {len(xml_files)} XML files are well-formed ({checked_scope})."
)
' "$REPO_ROOT"; then
    exit 1
fi

# Verify direct [libraries], [plugins], and standalone ktlint versions in gradle/libs.versions.toml have matching coverage in gradle/verification-metadata.xml.
python3 - "$REPO_ROOT" <<'PY'
import re
import sys
import tomllib
import xml.etree.ElementTree as ET
from pathlib import Path

repo_root = Path(sys.argv[1])
ci_dir = str(repo_root / "tools/ci")
if ci_dir not in sys.path:
    sys.path.insert(0, ci_dir)
from summarize_verification_diff import validate_strict_config  # noqa: E402

catalog_path = repo_root / "gradle/libs.versions.toml"
metadata_path = repo_root / "gradle/verification-metadata.xml"

if not catalog_path.is_file():
    sys.stderr.write("check_repo_guardrails error: required file 'gradle/libs.versions.toml' is missing.\n")
    sys.exit(1)

try:
    catalog = tomllib.loads(catalog_path.read_text(encoding="utf-8"))
except tomllib.TOMLDecodeError as exc:
    sys.stderr.write(f"check_repo_guardrails error: gradle/libs.versions.toml is not valid TOML: {exc}\n")
    sys.exit(1)

def local_tag(tag: str) -> str:
    return tag.split("}", 1)[1] if "}" in tag else tag

tree = ET.parse(metadata_path)
root = tree.getroot()

components: set[tuple[str, str, str]] = set()
component_versions_by_module: dict[tuple[str, str], list[str]] = {}
ignored_key_ids: set[str] = set()
ignored_short_key_ids: set[str] = set()
key_servers_enabled = True
trusted_key_elements: list[ET.Element] = []
unpinned_trusted_scopes: list[tuple[str, str | None, bool]] = []
strict_config: dict[str, str] = {}
errors: list[str] = []

for child in root:
    tag = local_tag(child.tag)
    if tag == "components":
        for comp in child:
            if local_tag(comp.tag) != "component":
                continue
            group = comp.attrib.get("group", "").strip()
            name = comp.attrib.get("name", "").strip()
            version = comp.attrib.get("version", "").strip()
            if group and name and version:
                components.add((group, name, version))
                component_versions_by_module.setdefault((group, name), []).append(version)
    elif tag == "configuration":
        for cfg in child:
            cfg_tag = local_tag(cfg.tag)
            if cfg_tag in ("verify-metadata", "verify-signatures"):
                strict_config[cfg_tag] = (cfg.text or "").strip().lower()
            elif cfg_tag == "key-servers":
                strict_config["key-servers-enabled"] = cfg.attrib.get("enabled", "").strip().lower()
                key_servers_enabled = cfg.attrib.get("enabled", "true").strip().lower() != "false"
            elif cfg_tag == "ignored-keys":
                for ik in cfg:
                    if local_tag(ik.tag) != "ignored-key":
                        continue
                    ignored_id = ik.attrib.get("id", "").strip().upper()
                    if ignored_id:
                        ignored_key_ids.add(ignored_id)
                        if len(ignored_id) >= 16:
                            ignored_short_key_ids.add(ignored_id[-16:])
            elif cfg_tag == "trusted-keys":
                for tk in cfg:
                    if local_tag(tk.tag) == "trusted-key":
                        trusted_key_elements.append(tk)

for cfg_err in validate_strict_config(strict_config):
    errors.append(
        f"check_repo_guardrails error: gradle/verification-metadata.xml strict configuration violation: {cfg_err}."
    )

def is_ignored_key(key_id: str) -> bool:
    normalized = key_id.strip().upper()
    if not normalized:
        return False
    if normalized in ignored_key_ids or normalized in ignored_short_key_ids:
        return True
    if len(normalized) >= 16 and normalized[-16:] in ignored_key_ids:
        return True
    return False

for tk in trusted_key_elements:
    key_id = tk.attrib.get("id", "").strip()
    if is_ignored_key(key_id):
        continue
    scope_elems: list[ET.Element] = []
    if "group" in tk.attrib or "name" in tk.attrib:
        scope_elems.append(tk)
    scope_elems.extend(sub for sub in tk if local_tag(sub.tag) == "trusting")
    for elem in scope_elems:
        group_pat = elem.attrib.get("group", "").strip()
        name_pat = elem.attrib.get("name", "").strip() or None
        version_attr = elem.attrib.get("version", "").strip()
        file_attr = elem.attrib.get("file", "").strip()
        is_regex = elem.attrib.get("regex", "").strip().lower() == "true"
        # Only unpinned scopes (no version/file pin) cover arbitrary version bumps.
        if not group_pat or version_attr or file_attr:
            continue
        unpinned_trusted_scopes.append((group_pat, name_pat, is_regex))

def covered_by_unpinned_trusted_key(group: str, name: str) -> bool:
    for group_pat, name_pat, is_regex in unpinned_trusted_scopes:
        if is_regex:
            try:
                if not re.fullmatch(group_pat, group):
                    continue
                if name_pat is not None and not re.fullmatch(name_pat, name):
                    continue
            except re.error as exc:
                errors.append(
                    f"check_repo_guardrails error: gradle/verification-metadata.xml contains invalid trusted-key regex ({group_pat!r}, {name_pat!r}): {exc}"
                )
                continue
        else:
            if group_pat != group:
                continue
            if name_pat is not None and name_pat != name:
                continue
        return True
    return False

def resolve_version_value(
    raw_version: object,
    versions_table: dict[str, object],
    alias: str,
    kind: str = "library",
) -> str | None:
    if raw_version is None:
        return None
    if isinstance(raw_version, str):
        stripped = raw_version.strip()
        return stripped or None
    if isinstance(raw_version, dict):
        if "ref" in raw_version:
            ref_key = str(raw_version["ref"]).strip()
            if ref_key not in versions_table:
                errors.append(
                    f"check_repo_guardrails error: gradle/libs.versions.toml {kind} '{alias}' references unknown version.ref '{ref_key}'."
                )
                return None
            return resolve_version_value(versions_table[ref_key], versions_table, alias, kind=kind)
        for field in ("strictly", "require", "prefer"):
            if field in raw_version and isinstance(raw_version[field], str):
                stripped = raw_version[field].strip()
                if stripped:
                    return stripped
        return None
    return None

versions_table = catalog.get("versions", {})
if not isinstance(versions_table, dict):
    versions_table = {}
libraries_table = catalog.get("libraries", {})
if not isinstance(libraries_table, dict):
    libraries_table = {}
plugins_table = catalog.get("plugins", {})
if not isinstance(plugins_table, dict):
    plugins_table = {}

total_versioned = 0
skipped_bom = 0
covered_by_component = 0
covered_by_trusted_key = 0
total_plugins = 0
plugins_covered_by_component = 0
plugins_covered_by_trusted_key = 0
ktlint_checked = 0
ktlint_covered_by_component = 0
ktlint_covered_by_trusted_key = 0
drifted: list[str] = []

for alias, spec in libraries_table.items():
    group = ""
    name = ""
    version: str | None = None

    if isinstance(spec, str):
        parts = spec.split(":")
        if len(parts) == 3:
            group, name, version = parts[0].strip(), parts[1].strip(), parts[2].strip() or None
        elif len(parts) == 2:
            skipped_bom += 1
            continue
        else:
            continue
    elif isinstance(spec, dict):
        if "module" in spec and isinstance(spec["module"], str) and ":" in spec["module"]:
            group, name = (part.strip() for part in spec["module"].split(":", 1))
        else:
            group = str(spec.get("group", "")).strip()
            name = str(spec.get("name", "")).strip()
        if "version" not in spec:
            skipped_bom += 1
            continue
        version = resolve_version_value(spec.get("version"), versions_table, alias, kind="library")
        if version is None:
            skipped_bom += 1
            continue
    else:
        continue

    if not group or not name or not version:
        continue

    total_versioned += 1
    if (group, name, version) in components:
        covered_by_component += 1
    elif covered_by_unpinned_trusted_key(group, name):
        covered_by_trusted_key += 1
    else:
        existing_versions = sorted(set(component_versions_by_module.get((group, name), [])))
        existing_note = (
            f" (found <component> version(s): {', '.join(existing_versions)})"
            if existing_versions
            else " (no <component> entry found)"
        )
        drifted.append(
            f"check_repo_guardrails error: verification-metadata drift for catalog library '{alias}' ({group}:{name}:{version}): "
            f"missing matching <component> entry and not covered by an unpinned <trusted-key> scope in gradle/verification-metadata.xml{existing_note}."
        )

def check_strict_coordinate(kind_label: str, alias: str, group: str, name: str, version: str) -> str | None:
    if (group, name, version) in components:
        return "component"
    existing_versions = sorted(set(component_versions_by_module.get((group, name), [])))
    if existing_versions:
        existing_note = f" (found <component> version(s): {', '.join(existing_versions)})"
        drifted.append(
            f"check_repo_guardrails error: verification-metadata drift for {kind_label} '{alias}' ({group}:{name}:{version}): "
            f"missing exact <component> entry in gradle/verification-metadata.xml{existing_note}."
        )
        return None
    if covered_by_unpinned_trusted_key(group, name):
        return "trusted_key"
    drifted.append(
        f"check_repo_guardrails error: verification-metadata drift for {kind_label} '{alias}' ({group}:{name}:{version}): "
        f"missing matching <component> entry and not covered by an active unpinned <trusted-key> scope in gradle/verification-metadata.xml (no <component> entry found)."
    )
    return None

for alias, spec in plugins_table.items():
    plugin_id = ""
    version: str | None = None

    if isinstance(spec, str):
        parts = spec.split(":", 1)
        if len(parts) == 2:
            plugin_id, version = parts[0].strip(), parts[1].strip() or None
        else:
            continue
    elif isinstance(spec, dict):
        plugin_id = str(spec.get("id", "")).strip()
        if "version" not in spec:
            continue
        version = resolve_version_value(spec.get("version"), versions_table, alias, kind="plugin")
    else:
        continue

    if not plugin_id or not version:
        continue

    total_plugins += 1
    marker_group = plugin_id
    marker_name = f"{plugin_id}.gradle.plugin"
    coverage = check_strict_coordinate("catalog plugin", alias, marker_group, marker_name, version)
    if coverage == "component":
        plugins_covered_by_component += 1
    elif coverage == "trusted_key":
        plugins_covered_by_trusted_key += 1

if "ktlint" in versions_table:
    ktlint_version = resolve_version_value(versions_table.get("ktlint"), versions_table, "ktlint", kind="version")
    if ktlint_version:
        ktlint_checked += 1
        coverage = check_strict_coordinate(
            "catalog version",
            "ktlint",
            "com.pinterest.ktlint",
            "ktlint-cli",
            ktlint_version,
        )
        if coverage == "component":
            ktlint_covered_by_component += 1
        elif coverage == "trusted_key":
            ktlint_covered_by_trusted_key += 1

if errors or drifted:
    for err in errors:
        sys.stderr.write(f"{err}\n")
    for err in drifted:
        sys.stderr.write(f"{err}\n")
    if drifted:
        sys.stderr.write(
            "check_repo_guardrails hint: refresh gradle/verification-metadata.xml by running "
            "'gh workflow run refresh-verification-metadata.yml -f pr_number=<PR>' (or triggering workflow_dispatch from the Actions tab) "
            "or running the local '--write-verification-metadata pgp,sha256 --export-keys' command in AGENTS.md.\n"
        )
    sys.exit(1)

print(
    f"[check_repo_guardrails] OK: all {total_versioned} versioned [libraries], "
    f"{total_plugins} [plugins], and {ktlint_checked} ktlint entries in gradle/libs.versions.toml "
    f"are covered by gradle/verification-metadata.xml "
    f"({covered_by_component + plugins_covered_by_component + ktlint_covered_by_component} via <component>, "
    f"{covered_by_trusted_key + plugins_covered_by_trusted_key + ktlint_covered_by_trusted_key} via unpinned <trusted-key>; "
    f"{skipped_bom} BOM-managed skipped; key-servers={'enabled' if key_servers_enabled else 'disabled'})."
)
PY
fi

./tools/ci/check_pinned_actions.sh
if [ "$DOCS_ONLY" != true ]; then
# One-way CI ratchets flipped from 0 -> 1 automatically by tools/ci/promote_device_baselines.py
# on the first calibrated promotion PR for each scope (also auto-enforced whenever a committed
# baseline carries CI run provenance or renderer* trace metrics).
JVM_BENCHMARK_STRICT="${JVM_BENCHMARK_STRICT:-0}"
EMULATOR_MACROBENCHMARK_STRICT="${EMULATOR_MACROBENCHMARK_STRICT:-0}"
PHYSICAL_MACROBENCHMARK_STRICT="${PHYSICAL_MACROBENCHMARK_STRICT:-0}"
PSS_SOAK_STRICT="${PSS_SOAK_STRICT:-0}"
PHYSICAL_PSS_SOAK_STRICT="${PHYSICAL_PSS_SOAK_STRICT:-0}"
THERMAL_STABILITY_STRICT="${THERMAL_STABILITY_STRICT:-0}"
PHYSICAL_THERMAL_STABILITY_STRICT="${PHYSICAL_THERMAL_STABILITY_STRICT:-0}"
STRICT_BASELINE_PROFILE="${STRICT_BASELINE_PROFILE:-0}"
OPENSIM_WORKLOAD_STRICT="${OPENSIM_WORKLOAD_STRICT:-0}"
OPENSIM_WORKLOAD_LATENCY_STRICT="${OPENSIM_WORKLOAD_LATENCY_STRICT:-0}"
OPENSIM_LIVE_LATENCY_STRICT="${OPENSIM_LIVE_LATENCY_STRICT:-0}"
APP_TEST_SHARD_TIMINGS_STRICT="${APP_TEST_SHARD_TIMINGS_STRICT:-0}"

JVM_BENCHMARK_STRICT="$JVM_BENCHMARK_STRICT" \
EMULATOR_MACROBENCHMARK_STRICT="$EMULATOR_MACROBENCHMARK_STRICT" \
PHYSICAL_MACROBENCHMARK_STRICT="$PHYSICAL_MACROBENCHMARK_STRICT" \
PSS_SOAK_STRICT="$PSS_SOAK_STRICT" \
PHYSICAL_PSS_SOAK_STRICT="$PHYSICAL_PSS_SOAK_STRICT" \
THERMAL_STABILITY_STRICT="$THERMAL_STABILITY_STRICT" \
PHYSICAL_THERMAL_STABILITY_STRICT="$PHYSICAL_THERMAL_STABILITY_STRICT" \
OPENSIM_WORKLOAD_STRICT="$OPENSIM_WORKLOAD_STRICT" \
OPENSIM_WORKLOAD_LATENCY_STRICT="$OPENSIM_WORKLOAD_LATENCY_STRICT" \
OPENSIM_LIVE_LATENCY_STRICT="$OPENSIM_LIVE_LATENCY_STRICT" \
APP_TEST_SHARD_TIMINGS_STRICT="$APP_TEST_SHARD_TIMINGS_STRICT" \
python3 - "$REPO_ROOT" <<'PY'
from concurrent.futures import ThreadPoolExecutor
import importlib.util
import json
import os
import re
import subprocess
import sys
from pathlib import Path

repo_root = Path(sys.argv[1])
tools_ci_dir = repo_root / "tools" / "ci"
if str(tools_ci_dir) not in sys.path:
    sys.path.insert(0, str(tools_ci_dir))

_MODULE_CACHE = {}
_FAILED_TOOLS: list[tuple[str, int]] = []


def _format_tool_label(script_name: str, argv: list[str]) -> str:
    for flag in ("--validate-baseline", "--validate-latency-baseline"):
        if flag in argv:
            idx = argv.index(flag)
            if idx + 1 < len(argv):
                return f"{script_name} ({Path(argv[idx + 1]).name})"
    return script_name


def run_tool(script_name: str, argv: list[str]) -> int:
    script_path = tools_ci_dir / script_name
    mod = _MODULE_CACHE.get(script_name)
    if mod is None:
        module_name = f"_linkpoint_guardrail_{script_path.stem}"
        spec = importlib.util.spec_from_file_location(module_name, script_path)
        if spec is None or spec.loader is None:
            raise RuntimeError(f"Failed to load guardrail script: {script_path}")
        mod = importlib.util.module_from_spec(spec)
        sys.modules[module_name] = mod
        spec.loader.exec_module(mod)
        _MODULE_CACHE[script_name] = mod

    old_argv = sys.argv
    sys.argv = [str(script_path), *argv]
    try:
        rc = mod.main(argv)
    except SystemExit as exc:
        code = exc.code
        rc = 0 if code is None else (code if isinstance(code, int) else 1)
    finally:
        sys.argv = old_argv

    sys.stdout.flush()
    sys.stderr.flush()
    if rc:
        _FAILED_TOOLS.append((_format_tool_label(script_name, argv), rc))
    return rc


def baseline_has_calibrated_metadata(path: str, kind: str) -> bool:
    try:
        with open(path, encoding="utf-8") as fh:
            data = json.load(fh)
    except (OSError, ValueError):
        return False
    if not isinstance(data, dict):
        return False

    if kind == "jvm":
        commit = data.get("commit") if isinstance(data.get("commit"), dict) else {}
        return any(bool(str(commit.get(k) or "").strip()) for k in ("workflow", "runId"))

    if kind == "macrobenchmark":
        commit = data.get("commit") if isinstance(data.get("commit"), dict) else {}
        benchmarks = data.get("benchmarks") if isinstance(data.get("benchmarks"), dict) else {}
        has_provenance = any(
            bool(str(commit.get(k) or "").strip())
            for k in ("workflow", "runId", "benchmarksSha256")
        )
        has_renderer = any(
            ".rendererFrameDurationMs." in key
            or ".rendererRenderDurationMs." in key
            or ".rendererGpuSubmitSwapDurationMs." in key
            for key in benchmarks
        )
        return has_provenance or has_renderer

    if kind == "commit_provenance":
        commit = data.get("commit") if isinstance(data.get("commit"), dict) else {}
        return any(bool(str(commit.get(k) or "").strip()) for k in ("workflow", "runId"))

    if kind == "shard_timings":
        return "provenance" in data and data.get("provenance") is not None

    provenance = data.get("provenance") if isinstance(data.get("provenance"), dict) else {}
    return any(bool(str(provenance.get(k) or "").strip()) for k in ("workflow", "runId"))


repo_root_str = str(repo_root)

xml_localization_args = ["--repo-root", repo_root_str]
if (repo_root / "wear/build.gradle.kts").is_file():
    xml_localization_args.append("--require-wear")

def _resolve_scanner_workers(scanner_count: int) -> int:
    default_workers = min(4, os.cpu_count() or 1)
    raw_workers = os.environ.get("GUARDRAIL_SCANNER_WORKERS", "").strip()
    if not raw_workers:
        workers = default_workers
    else:
        try:
            workers = int(raw_workers)
        except ValueError:
            sys.stderr.write(
                f"check_repo_guardrails error: invalid GUARDRAIL_SCANNER_WORKERS={raw_workers!r} (expected positive integer).\n"
            )
            sys.exit(2)
        if workers < 1:
            sys.stderr.write(
                f"check_repo_guardrails error: invalid GUARDRAIL_SCANNER_WORKERS={raw_workers!r} (must be >= 1).\n"
            )
            sys.exit(2)
    return max(1, min(workers, scanner_count))


def _run_scanner_subprocess(
    script_name: str, argv: list[str]
) -> tuple[int, str, str]:
    script_path = tools_ci_dir / script_name
    proc = subprocess.run(
        [sys.executable, str(script_path), *argv],
        cwd=repo_root_str,
        capture_output=True,
        text=True,
        check=False,
    )
    return (proc.returncode, proc.stdout, proc.stderr)


# Submit the heaviest scanners first (LPT scheduling) to minimize tail latency while
# still emitting buffered stdout/stderr in the canonical tuple order below.
_HEAVY_SCANNER_PRIORITY = {
    "check_kotlin_source_invariants.py": 0,
    "check_source_scraping_tests.py": 1,
    "check_xml_localization_guardrails.py": 2,
    "check_test_timeout_and_scope_guardrails.py": 3,
    "check_unused_kotlin_imports.py": 4,
    "check_test_fork_and_robolectric_guardrails.py": 5,
    "check_compose_stability_conf.py": 6,
    "check_kotlin_file_size.py": 7,
    "check_composable_function_size.py": 8,
    "check_kotlin_function_size.py": 9,
}


def run_scanners_parallel(scanners: tuple[tuple[str, list[str]], ...]) -> None:
    max_workers = _resolve_scanner_workers(len(scanners))
    indexed = list(enumerate(scanners))
    submit_order = sorted(
        indexed,
        key=lambda item: (_HEAVY_SCANNER_PRIORITY.get(item[1][0], 100), item[0]),
    )
    futures_by_index = {}
    with ThreadPoolExecutor(max_workers=max_workers) as executor:
        for idx, (script_name, args) in submit_order:
            futures_by_index[idx] = executor.submit(
                _run_scanner_subprocess, script_name, args
            )
        results = [futures_by_index[idx].result() for idx in range(len(scanners))]

    for (script_name, args), (rc, out_text, err_text) in zip(scanners, results):
        if out_text:
            sys.stdout.write(out_text)
        if err_text:
            sys.stderr.write(err_text)
        if rc != 0:
            _FAILED_TOOLS.append((_format_tool_label(script_name, args), rc))
    sys.stdout.flush()
    sys.stderr.flush()


app_test_shard_timings_args = ["--repo-root", repo_root_str]
if os.environ.get("APP_TEST_SHARD_TIMINGS_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/app_test_shard_timings.json", "shard_timings"
):
    app_test_shard_timings_args.extend(["--require-provenance", "--reject-synthetic"])

helper_test_shard_timings_args = ["--repo-root", repo_root_str]
if os.environ.get("HELPER_TEST_SHARD_TIMINGS_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/helper_test_shard_timings.json", "shard_timings"
):
    helper_test_shard_timings_args.append("--require-provenance")

run_scanners_parallel(
    (
        ("check_android_string_escaping.py", ["--repo-root", repo_root_str]),
        ("check_contract_provenance.py", ["--repo-root", repo_root_str]),
        ("check_revyl_config.py", ["--repo-root", repo_root_str]),
        ("check_source_scraping_tests.py", ["--repo-root", repo_root_str]),
        ("check_stranded_app_tests.py", ["--repo-root", repo_root_str]),
        ("check_ime_branch_swaps.py", ["--repo-root", repo_root_str]),
        ("check_unweighted_space_between_rows.py", ["--repo-root", repo_root_str]),
        ("check_kotlin_source_invariants.py", ["--repo-root", repo_root_str]),
        ("check_kotlin_file_size.py", ["--repo-root", repo_root_str]),
        ("check_composable_function_size.py", ["--repo-root", repo_root_str]),
        ("check_kotlin_function_size.py", ["--repo-root", repo_root_str]),
        ("check_compose_stability_conf.py", ["--repo-root", repo_root_str]),
        ("check_module_abi_guardrails.py", ["--repo-root", repo_root_str]),
        ("check_named_viewer_resources.py", ["--repo-root", repo_root_str]),
        ("check_unused_kotlin_imports.py", ["--repo-root", repo_root_str]),
        ("check_test_fork_and_robolectric_guardrails.py", ["--repo-root", repo_root_str]),
        ("check_test_shard_timings_manifest.py", app_test_shard_timings_args),
        ("check_helper_test_shard_timings_manifest.py", helper_test_shard_timings_args),
        ("check_test_timeout_and_scope_guardrails.py", ["--repo-root", repo_root_str]),
        ("check_test_determinism_guardrails.py", ["--repo-root", repo_root_str]),
        ("check_polling_guardrail_coverage.py", ["--repo-root", repo_root_str]),
        ("check_overlay_snapshot_drift.py", ["--repo-root", repo_root_str]),
        ("check_trace_catalog_parity.py", ["--repo-root", repo_root_str]),
        ("check_form_factor_tokens_parity.py", ["--repo-root", repo_root_str]),
        ("check_canonical_workload_workflows.py", ["--repo-root", repo_root_str]),
        ("check_benchmark_coverage_guardrail.py", ["--repo-root", repo_root_str]),
        ("sort_string_catalogs.py", ["--check"]),
        ("check_xml_localization_guardrails.py", xml_localization_args),
    )
)

jvm_args = [
    "--validate-baseline", "tools/ci/benchmark_baseline.json",
    "--require-commit",
    "--require-max-spread",
    "--check-refresh-workflow", ".github/workflows/benchmark-baseline-refresh.yml",
    "--check-suites-root", repo_root_str,
    "--require-static-benchmark-metrics",
]
if os.environ.get("JVM_BENCHMARK_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/benchmark_baseline.json", "jvm"
):
    jvm_args.append("--require-run-provenance")
else:
    print(
        "::warning title=benchmark_baseline.json%3A%3Aprovenance::"
        "Baseline file 'tools/ci/benchmark_baseline.json' lacks main-branch CI run provenance "
        "(workflow/runId); run .github/workflows/benchmark-baseline-refresh.yml on main and "
        "promote scope 'jvm' via .github/workflows/promote-device-baselines.yml."
    )
run_tool("report_benchmarks.py", jvm_args)

benchmark_record_path = Path(".github/workflows/benchmark-record.yml")
if benchmark_record_path.is_file():
    text = benchmark_record_path.read_text(encoding="utf-8")
    errors = []
    if re.search(r"^\s*contents\s*:\s*write\b", text, re.MULTILINE):
        errors.append(f"{benchmark_record_path}: diagnostic benchmark-record workflow must not request contents: write")
    if not re.search(r"^\s*contents\s*:\s*read\b", text, re.MULTILINE):
        errors.append(f"{benchmark_record_path}: diagnostic benchmark-record workflow must declare permissions: contents: read")
    if "--dependency-verification=strict" not in text:
        errors.append(f"{benchmark_record_path}: must pass --dependency-verification=strict to ./gradlew")
    if re.search(r"--write-baseline\b", text):
        errors.append(
            f"{benchmark_record_path}: diagnostic benchmark-record workflow must not pass --write-baseline "
            f"(only .github/workflows/benchmark-baseline-refresh.yml may generate candidate baselines)"
        )
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        sys.stderr.flush()
        _FAILED_TOOLS.append(("benchmark-record.yml", 1))

benchmark_refresh_path = Path(".github/workflows/benchmark-baseline-refresh.yml")
if benchmark_refresh_path.is_file():
    refresh_text = benchmark_refresh_path.read_text(encoding="utf-8")
    refresh_active = "\n".join(
        line for line in refresh_text.splitlines() if not line.lstrip().startswith("#")
    )
    refresh_errors = []
    if re.search(r"--warn-on-spread\b", refresh_active):
        refresh_errors.append(
            f"{benchmark_refresh_path}: must not pass --warn-on-spread "
            f"(candidate validation must enforce --require-max-spread strictly after reruns)"
        )
    if "--require-max-spread" not in refresh_active:
        refresh_errors.append(
            f"{benchmark_refresh_path}: candidate validation must pass --require-max-spread"
        )
    if "--require-run-provenance" not in refresh_active:
        refresh_errors.append(
            f"{benchmark_refresh_path}: candidate validation must pass --require-run-provenance"
        )
    if "if: ${{ !cancelled() }}" not in refresh_active:
        refresh_errors.append(
            f"{benchmark_refresh_path}: must keep raw benchmark report uploads active under if: ${{{{ !cancelled() }}}}"
        )
    for module in ("core", "world", "viewer-data", "media-audio", "app"):
        fallback_match = re.search(
            rf'elif\s+find\s+{re.escape(module)}/src/benchmarkTest\b[^\n]*\n(.*?)(?=\n\s*(?:elif|else|fi)\b)',
            refresh_active,
            re.DOTALL,
        )
        expected_rm = f'rm -f "{module}/build/reports/benchmarks/${{suite}}.json"'
        if not fallback_match or expected_rm not in fallback_match.group(1):
            refresh_errors.append(
                f"{benchmark_refresh_path}: fallback find rerun branch for '{module}' must run "
                f"{expected_rm} before invoking Gradle"
            )
    if refresh_errors:
        for err in refresh_errors:
            print(f"ERROR: {err}", file=sys.stderr)
        sys.stderr.flush()
        _FAILED_TOOLS.append(("benchmark-baseline-refresh.yml", 1))

opensim_workload_args = [
    "--validate-baseline", "tools/ci/opensim_workload_baseline.json",
    "--require-commit",
    "--require-max-spread",
    "--strict-pending-calibration",
    "--max-pending-calibration-age-days", "14",
    "--check-refresh-workflow", ".github/workflows/opensim-workload-baseline-refresh.yml",
]
if os.environ.get("OPENSIM_WORKLOAD_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/opensim_workload_baseline.json", "commit_provenance"
):
    opensim_workload_args.append("--require-run-provenance")
run_tool("report_benchmarks.py", opensim_workload_args)

emulator_macro_args = [
    "--validate-baseline", "tools/ci/macrobenchmark_baseline.json",
    "--require-commit",
    "--require-max-spread",
    "--check-refresh-workflow", ".github/workflows/macrobenchmark-baseline-refresh.yml",
]
if os.environ.get("EMULATOR_MACROBENCHMARK_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/macrobenchmark_baseline.json", "macrobenchmark"
):
    emulator_macro_args.extend(["--require-run-provenance", "--require-renderer-trace-baselines"])
run_tool("report_benchmarks.py", emulator_macro_args)

physical_macro_args = [
    "--validate-baseline", "tools/ci/macrobenchmark_baseline_physical.json",
    "--require-commit",
    "--require-max-spread",
    "--check-refresh-workflow", ".github/workflows/physical-device-lab.yml",
]
if os.environ.get("PHYSICAL_MACROBENCHMARK_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/macrobenchmark_baseline_physical.json", "macrobenchmark"
):
    physical_macro_args.extend(["--require-run-provenance", "--require-renderer-trace-baselines"])
run_tool("report_benchmarks.py", physical_macro_args)

pss_soak_args = [
    "--validate-baseline", "tools/ci/pss_soak_baseline.json",
    "--check-refresh-workflow", ".github/workflows/pss-soak-baseline-refresh.yml",
]
if os.environ.get("PSS_SOAK_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/pss_soak_baseline.json", "provenance"
):
    pss_soak_args.append("--require-run-provenance")
run_tool("report_pss_soak.py", pss_soak_args)

thermal_args = [
    "--validate-baseline", "tools/ci/thermal_stability_baseline.json",
    "--check-refresh-workflow", ".github/workflows/thermal-stability-baseline-refresh.yml",
]
if os.environ.get("THERMAL_STABILITY_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/thermal_stability_baseline.json", "provenance"
):
    thermal_args.append("--require-run-provenance")
run_tool("verify_thermal_stability_report.py", thermal_args)

physical_pss_args = [
    "--validate-baseline", "tools/ci/pss_soak_baseline_physical.json",
    "--check-refresh-workflow", ".github/workflows/physical-device-lab.yml",
]
if os.environ.get("PHYSICAL_PSS_SOAK_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/pss_soak_baseline_physical.json", "provenance"
):
    physical_pss_args.extend([
        "--require-run-provenance",
        "--reject-duplicate-backends-from", "tools/ci/pss_soak_baseline.json",
    ])
run_tool("report_pss_soak.py", physical_pss_args)

physical_thermal_args = [
    "--validate-baseline", "tools/ci/thermal_stability_baseline_physical.json",
    "--check-refresh-workflow", ".github/workflows/physical-device-lab.yml",
]
if os.environ.get("PHYSICAL_THERMAL_STABILITY_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/thermal_stability_baseline_physical.json", "provenance"
):
    physical_thermal_args.append("--require-run-provenance")
run_tool("verify_thermal_stability_report.py", physical_thermal_args)

opensim_latency_args = [
    "--validate-latency-baseline", "tools/ci/opensim_live_latency_baseline.json",
    "--check-refresh-workflow", ".github/workflows/opensim-live-latency-baseline-refresh.yml",
    "--check-instrumentation-root", repo_root_str,
    "--require-run-provenance",
]
if os.environ.get("OPENSIM_LIVE_LATENCY_STRICT") != "1":
    opensim_latency_args.append("--allow-pending-calibration")
run_tool("report_junit.py", opensim_latency_args)

opensim_workload_latency_args = [
    "--validate-latency-baseline", "tools/ci/opensim_workload_latency_baseline.json",
    "--check-refresh-workflow", ".github/workflows/opensim-workload-baseline-refresh.yml",
    "--check-instrumentation-root", repo_root_str,
]
if os.environ.get("OPENSIM_WORKLOAD_LATENCY_STRICT") == "1" or baseline_has_calibrated_metadata(
    "tools/ci/opensim_workload_latency_baseline.json", "commit_provenance"
):
    opensim_workload_latency_args.append("--require-run-provenance")
else:
    opensim_workload_latency_args.append("--allow-pending-calibration")
run_tool("report_junit.py", opensim_workload_latency_args)

if _FAILED_TOOLS:
    summary_items = ", ".join(f"{name} (exit {rc})" for name, rc in _FAILED_TOOLS)
    print(
        f"check_repo_guardrails error: {len(_FAILED_TOOLS)} Python guardrail check(s) failed: {summary_items}",
        file=sys.stderr,
    )
    sys.stdout.flush()
    sys.stderr.flush()
    sys.exit(_FAILED_TOOLS[0][1] if len(_FAILED_TOOLS) == 1 else 1)
PY

# Verify app/src/main/baseline-prof.txt and app/src/main/startup-prof.txt anti-placeholder guardrails:
# - Reject missing, empty, or wildcard-only ART baseline profiles (zero non-wildcard rules).
# - Wildcard '->**(**)**' rule counts in baseline-prof.txt are informational
#   only (no count ceiling). Strict mode STRICT_BASELINE_PROFILE=1 requires a
#   non-empty app/src/main/startup-prof.txt once trace-captured rules are promoted.
# - Whenever app/src/main/startup-prof.txt exists, require non-empty concrete ART rules with 0 wildcards.
STRICT_BASELINE_PROFILE="$STRICT_BASELINE_PROFILE" python3 - "$REPO_ROOT" <<'PY'
import os
import sys
from pathlib import Path

repo_root = Path(sys.argv[1])
profile_path = repo_root / "app" / "src" / "main" / "baseline-prof.txt"
startup_path = repo_root / "app" / "src" / "main" / "startup-prof.txt"
if not profile_path.is_file():
    print("check_repo_guardrails error: required ART baseline profile 'app/src/main/baseline-prof.txt' is missing.", file=sys.stderr)
    sys.exit(1)

def read_rule_lines(path: Path) -> list[str]:
    lines = []
    for raw in path.read_text(encoding="utf-8").splitlines():
        stripped = raw.strip()
        if not stripped or stripped.startswith("#"):
            continue
        lines.append(stripped)
    return lines

rule_lines = read_rule_lines(profile_path)
if not rule_lines:
    print("check_repo_guardrails error: 'app/src/main/baseline-prof.txt' contains no ART profile rules.", file=sys.stderr)
    sys.exit(1)

wildcard_lines = [line for line in rule_lines if "->**(**)**" in line]
non_wildcard_lines = [line for line in rule_lines if "->**(**)**" not in line]
explicit_strict = os.environ.get("STRICT_BASELINE_PROFILE", "").strip().lower() in ("1", "true", "yes")
strict_mode = (
    explicit_strict
    or startup_path.is_file()
    or len(wildcard_lines) == 0
)

if not non_wildcard_lines:
    print(
        f"check_repo_guardrails error: 'app/src/main/baseline-prof.txt' is a wildcard-only placeholder "
        f"({len(wildcard_lines)} '->**(**)**' rule(s), 0 concrete rules).",
        file=sys.stderr,
    )
    sys.exit(1)

if explicit_strict and wildcard_lines:
    print(
        f"check_repo_guardrails error: 'app/src/main/baseline-prof.txt' contains {len(wildcard_lines)} "
        f"wildcard '->**(**)**' rule(s), exceeding limit 0 under STRICT_BASELINE_PROFILE=1; "
        f"refresh trace-captured ART rules via .github/workflows/baseline-profile-refresh.yml.",
        file=sys.stderr,
    )
    sys.exit(1)

startup_summary = "not yet promoted"
if strict_mode and not startup_path.is_file():
    print(
        "check_repo_guardrails error: required ART startup profile 'app/src/main/startup-prof.txt' is missing "
        "under STRICT_BASELINE_PROFILE=1; promote trace-captured startup-prof.txt via "
        ".github/workflows/baseline-profile-refresh.yml.",
        file=sys.stderr,
    )
    sys.exit(1)

if startup_path.is_file():
    startup_rule_lines = read_rule_lines(startup_path)
    if not startup_rule_lines:
        print(
            "check_repo_guardrails error: 'app/src/main/startup-prof.txt' contains no ART profile rules.",
            file=sys.stderr,
        )
        sys.exit(1)
    startup_wildcards = [line for line in startup_rule_lines if "->**(**)**" in line]
    if startup_wildcards:
        print(
            f"check_repo_guardrails error: 'app/src/main/startup-prof.txt' contains {len(startup_wildcards)} "
            f"wildcard '->**(**)**' rule(s), exceeding limit 0; "
            f"refresh trace-captured ART rules via .github/workflows/baseline-profile-refresh.yml.",
            file=sys.stderr,
        )
        sys.exit(1)
    startup_summary = f"{len(startup_rule_lines)} rule(s), 0 wildcard rule(s)"

print(
    f"[check_repo_guardrails] OK: app/src/main/baseline-prof.txt validated "
    f"({len(rule_lines)} rule(s), {len(wildcard_lines)} wildcard rule(s), no count ceiling); "
    f"startup-prof.txt: {startup_summary}."
)
PY

# Verify committed baseline timestampUtc freshness against configurable window.
# Defaults to a 30-day non-blocking warning (BASELINE_FRESHNESS_STRICT=0); set
# BASELINE_FRESHNESS_STRICT=1 to fail hard when any baseline exceeds the window.
BASELINE_FRESHNESS_MAX_AGE_DAYS="${BASELINE_FRESHNESS_MAX_AGE_DAYS:-30}"
BASELINE_FRESHNESS_STRICT="${BASELINE_FRESHNESS_STRICT:-0}"
BASELINE_FRESHNESS_NOW_UTC="${BASELINE_FRESHNESS_NOW_UTC:-}"
BASELINE_FRESHNESS_MAX_AGE_DAYS="$BASELINE_FRESHNESS_MAX_AGE_DAYS" \
BASELINE_FRESHNESS_STRICT="$BASELINE_FRESHNESS_STRICT" \
BASELINE_FRESHNESS_NOW_UTC="$BASELINE_FRESHNESS_NOW_UTC" \
python3 - "$REPO_ROOT" <<'PY'
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import sys

repo_root = Path(sys.argv[1])
raw_max_age = os.environ.get("BASELINE_FRESHNESS_MAX_AGE_DAYS", "30").strip()
try:
    max_age_days = float(raw_max_age)
except ValueError:
    print(
        f"check_repo_guardrails error: invalid BASELINE_FRESHNESS_MAX_AGE_DAYS={raw_max_age!r} (expected positive number).",
        file=sys.stderr,
    )
    sys.exit(2)
if max_age_days <= 0:
    print(
        f"check_repo_guardrails error: invalid BASELINE_FRESHNESS_MAX_AGE_DAYS={raw_max_age!r} (must be > 0).",
        file=sys.stderr,
    )
    sys.exit(2)

strict_freshness = os.environ.get("BASELINE_FRESHNESS_STRICT", "0").strip().lower() in ("1", "true", "yes")
raw_now = os.environ.get("BASELINE_FRESHNESS_NOW_UTC", "").strip()
if raw_now:
    try:
        now_utc = datetime.fromisoformat(raw_now.replace("Z", "+00:00"))
        if now_utc.tzinfo is None:
            now_utc = now_utc.replace(tzinfo=timezone.utc)
        else:
            now_utc = now_utc.astimezone(timezone.utc)
    except ValueError:
        print(
            f"check_repo_guardrails error: invalid BASELINE_FRESHNESS_NOW_UTC={raw_now!r} (expected ISO-8601 UTC timestamp).",
            file=sys.stderr,
        )
        sys.exit(2)
else:
    now_utc = datetime.now(timezone.utc)

tracked_baselines = (
    ("tools/ci/macrobenchmark_baseline.json", "commit", ".github/workflows/macrobenchmark-baseline-refresh.yml"),
    ("tools/ci/pss_soak_baseline.json", "provenance", ".github/workflows/pss-soak-baseline-refresh.yml"),
    ("tools/ci/thermal_stability_baseline.json", "provenance", ".github/workflows/thermal-stability-baseline-refresh.yml"),
    ("tools/ci/benchmark_baseline.json", "commit", ".github/workflows/benchmark-baseline-refresh.yml"),
    ("tools/ci/macrobenchmark_baseline_physical.json", "commit", ".github/workflows/physical-device-lab.yml"),
    ("tools/ci/pss_soak_baseline_physical.json", "provenance", ".github/workflows/physical-device-lab.yml"),
    ("tools/ci/thermal_stability_baseline_physical.json", "provenance", ".github/workflows/physical-device-lab.yml"),
    ("tools/ci/opensim_workload_baseline.json", "commit", ".github/workflows/opensim-workload-baseline-refresh.yml"),
)

checked_count = 0
stale_findings: list[tuple[str, str, str]] = []
for rel_path, section_key, refresh_workflow in tracked_baselines:
    full_path = repo_root / rel_path
    if not full_path.is_file():
        continue
    checked_count += 1
    try:
        payload = json.loads(full_path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        stale_findings.append((
            rel_path,
            f"unreadable JSON ({exc}); dispatch {refresh_workflow} to refresh",
            refresh_workflow,
        ))
        continue
    section = payload.get(section_key) if isinstance(payload, dict) else None
    raw_ts = str(section.get("timestampUtc") or "").strip() if isinstance(section, dict) else ""
    if not raw_ts:
        stale_findings.append((
            rel_path,
            f"missing {section_key}.timestampUtc; dispatch {refresh_workflow} to refresh",
            refresh_workflow,
        ))
        continue
    try:
        parsed_ts = datetime.fromisoformat(raw_ts.replace("Z", "+00:00"))
        if parsed_ts.tzinfo is None:
            parsed_ts = parsed_ts.replace(tzinfo=timezone.utc)
        else:
            parsed_ts = parsed_ts.astimezone(timezone.utc)
    except ValueError:
        stale_findings.append((
            rel_path,
            f"invalid {section_key}.timestampUtc={raw_ts!r}; dispatch {refresh_workflow} to refresh",
            refresh_workflow,
        ))
        continue
    age_days = (now_utc - parsed_ts).total_seconds() / 86400.0
    if age_days > max_age_days:
        stale_findings.append((
            rel_path,
            f"timestampUtc={raw_ts} is {age_days:.1f} day(s) old (exceeds {max_age_days:g}-day freshness window); "
            f"dispatch {refresh_workflow} to refresh",
            refresh_workflow,
        ))

if stale_findings:
    summary_env = os.environ.get("GITHUB_STEP_SUMMARY", "").strip()
    if summary_env:
        try:
            summary_path = Path(summary_env)
            if summary_path.parent.is_dir():
                with summary_path.open("a", encoding="utf-8") as fh:
                    fh.write(f"\n### Baseline Freshness ({max_age_days:g}-day window)\n")
                    for rel_path, detail, _ in stale_findings:
                        fh.write(f"- `{rel_path}`: {detail}\n")
        except OSError:
            pass
    if strict_freshness:
        for rel_path, detail, _ in stale_findings:
            print(
                f"check_repo_guardrails error: stale baseline '{rel_path}': {detail}.",
                file=sys.stderr,
            )
        sys.exit(1)
    for rel_path, detail, _ in stale_findings:
        print(f"::warning title=Baseline freshness ({Path(rel_path).name})::{rel_path}: {detail}.")
    print(
        f"[check_repo_guardrails] WARNING: {len(stale_findings)}/{checked_count} baseline(s) "
        f"exceeded the {max_age_days:g}-day freshness window (set BASELINE_FRESHNESS_STRICT=1 to fail)."
    )
else:
    print(
        f"[check_repo_guardrails] OK: baseline freshness verified "
        f"({checked_count} baseline(s) within {max_age_days:g}-day window)."
    )
PY

# Non-blocking status line making uncalibrated device baseline ratchets visible on every CI run.
EMULATOR_MACROBENCHMARK_STRICT="$EMULATOR_MACROBENCHMARK_STRICT" \
PHYSICAL_MACROBENCHMARK_STRICT="$PHYSICAL_MACROBENCHMARK_STRICT" \
PSS_SOAK_STRICT="$PSS_SOAK_STRICT" \
THERMAL_STABILITY_STRICT="$THERMAL_STABILITY_STRICT" \
STRICT_BASELINE_PROFILE="$STRICT_BASELINE_PROFILE" \
python3 - "$REPO_ROOT" <<'PY'
import json
import os
from pathlib import Path
import sys

repo_root = Path(sys.argv[1])
core_ratchets = (
    "EMULATOR_MACROBENCHMARK_STRICT",
    "PHYSICAL_MACROBENCHMARK_STRICT",
    "PSS_SOAK_STRICT",
    "THERMAL_STABILITY_STRICT",
    "STRICT_BASELINE_PROFILE",
)
disabled_ratchets = [
    name
    for name in core_ratchets
    if os.environ.get(name, "0").strip().lower() not in ("1", "true", "yes")
]

disabled_fail_on_new: list[str] = []
ratchet_json_path = repo_root / "tools" / "ci" / "device_baseline_ratchet.json"
if ratchet_json_path.is_file():
    try:
        ratchet_data = json.loads(ratchet_json_path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        ratchet_data = {}
    if isinstance(ratchet_data, dict):
        for key in ("emulatorMacrobenchmarkFailOnNew", "physicalMacrobenchmarkFailOnNew"):
            if ratchet_data.get(key) is False:
                disabled_fail_on_new.append(key)

if disabled_ratchets or disabled_fail_on_new:
    fail_on_new_note = (
        f"; fail-on-new disabled: {', '.join(disabled_fail_on_new)}"
        if disabled_fail_on_new
        else ""
    )
    ratchet_list = ", ".join(disabled_ratchets) if disabled_ratchets else "none"
    status_line = (
        f"[check_repo_guardrails] STATUS: uncalibrated device baseline ratchets remaining at 0 "
        f"({len(disabled_ratchets)}/{len(core_ratchets)}): {ratchet_list}{fail_on_new_note}."
    )
    print(status_line)
else:
    status_line = (
        f"[check_repo_guardrails] OK: all {len(core_ratchets)} device baseline ratchets are enabled (1) "
        f"and macrobenchmark fail-on-new ratchets are active."
    )
    print(status_line)

sys.path.insert(0, str(repo_root / "tools" / "ci"))
from perfetto_trace_catalog import (  # noqa: E402
    ALL_VIEWPORT_RENDERER_TRACE_METRICS,
    CORE_VIEWPORT_RENDERER_TRACE_METRICS,
    SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS,
)


def baseline_renderer_trace_coverage(path: Path) -> tuple[int, list[str], list[str]]:
    if not path.is_file():
        return (
            0,
            list(CORE_VIEWPORT_RENDERER_TRACE_METRICS),
            list(SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS),
        )
    try:
        payload = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return (
            0,
            list(CORE_VIEWPORT_RENDERER_TRACE_METRICS),
            list(SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS),
        )
    if not isinstance(payload, dict):
        return (
            0,
            list(CORE_VIEWPORT_RENDERER_TRACE_METRICS),
            list(SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS),
        )
    benchmarks = payload.get("benchmarks")
    if not isinstance(benchmarks, dict):
        return (
            0,
            list(CORE_VIEWPORT_RENDERER_TRACE_METRICS),
            list(SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS),
        )
    benchmark_keys = tuple(benchmarks.keys())
    missing_core = [
        metric
        for metric in CORE_VIEWPORT_RENDERER_TRACE_METRICS
        if not any(f".{metric}." in key for key in benchmark_keys)
    ]
    missing_subsystem = [
        metric
        for metric in SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS
        if not any(f".{metric}." in key for key in benchmark_keys)
    ]
    present_total = len(ALL_VIEWPORT_RENDERER_TRACE_METRICS) - len(missing_core) - len(missing_subsystem)
    return present_total, missing_core, missing_subsystem


total_catalog_metrics = len(ALL_VIEWPORT_RENDERER_TRACE_METRICS)
total_core_metrics = len(CORE_VIEWPORT_RENDERER_TRACE_METRICS)
total_subsystem_metrics = len(SUBSYSTEM_VIEWPORT_RENDERER_TRACE_METRICS)

promotion_warnings: list[tuple[str, str, str]] = []
for scope_name, rel_baseline, strict_env, refresh_hint in (
    (
        "emulator-macrobenchmark",
        "tools/ci/macrobenchmark_baseline.json",
        "EMULATOR_MACROBENCHMARK_STRICT",
        "macrobenchmark-baseline-refresh.yml and promote-device-baselines.yml (scope=emulator-macrobenchmark)",
    ),
    (
        "physical-macrobenchmark",
        "tools/ci/macrobenchmark_baseline_physical.json",
        "PHYSICAL_MACROBENCHMARK_STRICT",
        "physical-device-lab.yml (refresh_baselines=true) and promote-device-baselines.yml (scope=physical-macrobenchmark)",
    ),
):
    strict_enabled = os.environ.get(strict_env, "0").strip().lower() in ("1", "true", "yes")
    present_total, missing_core, missing_subsystem = baseline_renderer_trace_coverage(repo_root / rel_baseline)
    if missing_core or missing_subsystem:
        missing_all = [*missing_core, *missing_subsystem]
        preview = ", ".join(missing_all[:5])
        more = f", +{len(missing_all) - 5} more" if len(missing_all) > 5 else ""
        missing_detail = (
            f"missing {len(missing_core)}/{total_core_metrics} core, "
            f"{len(missing_subsystem)}/{total_subsystem_metrics} subsystem: {preview}{more}"
        )
        if not strict_enabled:
            promotion_warnings.append((
                f"Promotion readiness ({scope_name})",
                f"{rel_baseline} covers {present_total}/{total_catalog_metrics} cataloged 3D renderer trace metric(s) "
                f"({missing_detail}) and {strict_env}=0; "
                f"run {refresh_hint} to lock renderer trace gating.",
                f"- Promotion readiness warning (`{scope_name}`): `{rel_baseline}` covers "
                f"{present_total}/{total_catalog_metrics} cataloged 3D renderer trace metrics "
                f"(missing {len(missing_core)} core, {len(missing_subsystem)} subsystem; `{strict_env}=0`).",
            ))
        else:
            promotion_warnings.append((
                f"Renderer trace coverage ({scope_name})",
                f"{rel_baseline} covers {present_total}/{total_catalog_metrics} cataloged 3D renderer trace metric(s) "
                f"({missing_detail}); "
                f"run {refresh_hint} to calibrate full-catalog renderer trace baselines.",
                f"- Renderer trace coverage warning (`{scope_name}`): `{rel_baseline}` covers "
                f"{present_total}/{total_catalog_metrics} cataloged 3D renderer trace metrics "
                f"(missing {len(missing_core)} core, {len(missing_subsystem)} subsystem).",
            ))

startup_profile_path = repo_root / "app" / "src" / "main" / "startup-prof.txt"
strict_profile_enabled = os.environ.get("STRICT_BASELINE_PROFILE", "0").strip().lower() in ("1", "true", "yes")
if not strict_profile_enabled and not startup_profile_path.is_file():
    promotion_warnings.append((
        "Promotion readiness (profile)",
        "app/src/main/startup-prof.txt is missing and STRICT_BASELINE_PROFILE=0; "
        "run baseline-profile-refresh.yml and promote-device-baselines.yml (scope=profile) "
        "to lock trace-captured ART profiles.",
        "- Promotion readiness warning (`profile`): `app/src/main/startup-prof.txt` is missing (`STRICT_BASELINE_PROFILE=0`).",
    ))

for warn_title, warn_message, _ in promotion_warnings:
    print(f"::warning title={warn_title}::{warn_message}")

summary_env = os.environ.get("GITHUB_STEP_SUMMARY", "").strip()
if summary_env:
    try:
        summary_path = Path(summary_env)
        if summary_path.parent.is_dir():
            with summary_path.open("a", encoding="utf-8") as fh:
                fh.write("\n### Device Baseline Ratchet Status\n")
                if disabled_ratchets:
                    fh.write(
                        f"- Uncalibrated strict ratchets remaining at `0` "
                        f"({len(disabled_ratchets)}/{len(core_ratchets)}): "
                        + ", ".join(f"`{name}`" for name in disabled_ratchets)
                        + "\n"
                    )
                else:
                    fh.write(
                        f"- All {len(core_ratchets)} core device baseline strict ratchets are enabled (`1`).\n"
                    )
                if disabled_fail_on_new:
                    fh.write(
                        "- Macrobenchmark `--fail-on-new` ratchets disabled in `tools/ci/device_baseline_ratchet.json`: "
                        + ", ".join(f"`{key}`" for key in disabled_fail_on_new)
                        + "\n"
                    )
                for _, _, summary_bullet in promotion_warnings:
                    fh.write(summary_bullet + "\n")
    except OSError:
        pass
PY

# Verify .gitattributes declares the XML merge drivers for string catalogs and verification metadata.
python3 -c 'import fnmatch
import re
import subprocess
import sys
from pathlib import Path

repo_root = Path(sys.argv[1])
gitattributes = repo_root / ".gitattributes"
if not gitattributes.is_file():
    print("check_repo_guardrails error: required file \".gitattributes\" is missing.", file=sys.stderr)
    sys.exit(1)

sys.path.insert(0, str(repo_root / "tools" / "ci"))
from android_res_modules import discover_android_string_res_modules

wildcard_pattern = "**/src/*/res/values*/strings*.xml"
required_rules = [
    (wildcard_pattern, "merge=android-strings"),
    ("gradle/verification-metadata.xml", "merge=gradle-verification-metadata"),
]
parsed_rules: list[tuple[str, list[str]]] = []
found_rules = set()
for raw_line in gitattributes.read_text(encoding="utf-8").splitlines():
    stripped = raw_line.strip()
    if not stripped or stripped.startswith("#"):
        continue
    tokens = stripped.split()
    if len(tokens) >= 2:
        if tokens[0].startswith("[attr]"):
            continue
        parsed_rules.append((tokens[0], tokens[1:]))
        for pattern, attr in required_rules:
            if tokens[0] == pattern and attr in tokens[1:]:
                found_rules.add((pattern, attr))

missing = [rule for rule in required_rules if rule not in found_rules]
if missing:
    for pattern, attr in missing:
        print(
            f"check_repo_guardrails error: .gitattributes must declare \"{pattern} {attr}\".",
            file=sys.stderr,
        )
    sys.exit(1)


def gitattr_pattern_matches(pattern: str, rel_path: str) -> bool:
    cleaned = pattern.lstrip("/")
    if "/" not in cleaned:
        return fnmatch.fnmatchcase(Path(rel_path).name, cleaned)
    parts: list[str] = ["^"]
    i = 0
    n = len(cleaned)
    while i < n:
        if cleaned.startswith("**/", i):
            parts.append("(?:.*/)?")
            i += 3
        elif cleaned.startswith("/**", i):
            parts.append("(?:/.*)?")
            i += 3
        elif cleaned[i] == "*":
            parts.append("[^/]*")
            i += 1
        elif cleaned[i] == "?":
            parts.append("[^/]")
            i += 1
        elif cleaned[i] == "[":
            j = i + 1
            if j < n and cleaned[j] in ("!", "^"):
                j += 1
            if j < n and cleaned[j] == "]":
                j += 1
            while j < n and cleaned[j] != "]":
                j += 1
            if j >= n:
                parts.append(re.escape("["))
                i += 1
            else:
                body = cleaned[i + 1 : j]
                if body.startswith("!"):
                    body = "^" + body[1:]
                parts.append("[" + body + "]")
                i = j + 1
        else:
            parts.append(re.escape(cleaned[i]))
            i += 1
    parts.append("$")
    return re.match("".join(parts), rel_path) is not None


def effective_merge_attr(rel_path: str) -> str:
    merge_attr = "unspecified"
    for pattern, attrs in parsed_rules:
        if not gitattr_pattern_matches(pattern, rel_path):
            continue
        for token in attrs:
            if token.startswith("merge="):
                merge_attr = token.split("=", 1)[1]
            elif token == "merge":
                merge_attr = "set"
            elif token in ("-merge", "!merge", "binary"):
                merge_attr = "unset" if token in ("-merge", "binary") else "unspecified"
    return merge_attr


errors: list[str] = []
for module in discover_android_string_res_modules(repo_root):
    candidate_paths = sorted(
        p.relative_to(repo_root).as_posix()
        for p in module.res_dir.glob("values*/strings*.xml")
        if p.is_file()
    )
    if not candidate_paths:
        candidate_paths = [f"{module.rel_res_dir.as_posix()}/values/strings.xml"]
    for rel_path in candidate_paths:
        resolved = effective_merge_attr(rel_path)
        if resolved != "android-strings":
            errors.append(
                f"check_repo_guardrails error: .gitattributes resolves merge={resolved} "
                f"(expected merge=android-strings) for module {module.gradle_path} ({rel_path})."
            )
            break

if (repo_root / ".git").exists():
    ls_result = subprocess.run(
        ["git", "-C", str(repo_root), "ls-files", "-z", "--", "*strings*.xml"],
        capture_output=True,
        text=True,
        check=False,
    )
    if ls_result.returncode != 0:
        errors.append(
            f"check_repo_guardrails error: git ls-files failed for strings*.xml: {ls_result.stderr.strip()}"
        )
    else:
        tracked = [p for p in ls_result.stdout.split("\0") if p]
        if tracked:
            attr_result = subprocess.run(
                ["git", "-C", str(repo_root), "check-attr", "-z", "merge", "--stdin"],
                input="\0".join(tracked) + "\0",
                capture_output=True,
                text=True,
                check=False,
            )
            if attr_result.returncode != 0:
                errors.append(
                    f"check_repo_guardrails error: git check-attr merge failed: {attr_result.stderr.strip()}"
                )
            else:
                parts = attr_result.stdout.split("\0")
                if parts and parts[-1] == "":
                    parts.pop()
                for idx in range(0, len(parts) - 2, 3):
                    file_path, _attr_name, value = parts[idx], parts[idx + 1], parts[idx + 2]
                    if value != "android-strings":
                        errors.append(
                            f"check_repo_guardrails error: git check-attr merge resolved \"{value}\" "
                            f"(expected \"android-strings\") for tracked file {file_path}."
                        )

if errors:
    for err in errors:
        print(err, file=sys.stderr)
    sys.exit(1)

print(
    "[check_repo_guardrails] OK: .gitattributes declares merge=android-strings "
    "for all Android string catalog modules and merge=gradle-verification-metadata."
)
' "$REPO_ROOT"
fi
fi

ruby -ryaml -rjson - "$REPO_ROOT" "$RULESET_ONLY" <<'CHECK_REPO_GUARDRAILS_RUBY_EOF'
repo_root = ARGV[0]
ruleset_only = ARGV[1] == "true"
errors = []

unless ruleset_only
# 1. Validate .github/dependabot.yml
dependabot_path = File.join(repo_root, ".github", "dependabot.yml")
dependabot = YAML.safe_load(File.read(dependabot_path), permitted_classes: [], aliases: false)

errors << "dependabot.yml: version must be 2" unless dependabot.is_a?(Hash) && dependabot["version"] == 2
updates = dependabot["updates"]
errors << "dependabot.yml: updates must be a non-empty array" unless updates.is_a?(Array) && !updates.empty?

if updates.is_a?(Array)
  gh_actions = updates.find { |u| u["package-ecosystem"] == "github-actions" }
  if gh_actions.nil?
    errors << "dependabot.yml: missing github-actions ecosystem"
  else
    gh_groups = gh_actions["groups"] || {}
    gh_group = gh_groups["github-actions"]
    if gh_group.nil?
      errors << "dependabot.yml: missing github-actions group"
    else
      ut = (gh_group["update-types"] || []).sort
      unless ut == %w[minor patch]
        errors << "dependabot.yml: github-actions group update-types must be [minor, patch], got #{ut.inspect}"
      end
    end
  end

  gradle = updates.find { |u| u["package-ecosystem"] == "gradle" }
  if gradle.nil?
    errors << "dependabot.yml: missing gradle ecosystem"
  else
    groups = gradle["groups"] || {}
    if groups.empty?
      errors << "dependabot.yml: gradle must define risk-tiered groups"
    end

    lockstep_groups = %w[kotlin-plugins filament-runtime]

    groups.each do |name, cfg|
      patterns = cfg["patterns"] || []
      if patterns.include?("*")
        errors << "dependabot.yml: gradle group #{name.inspect} must not use wildcard pattern \"*\""
      end
      next if lockstep_groups.include?(name)

      ut = (cfg["update-types"] || []).sort
      unless ut == %w[minor patch]
        errors << "dependabot.yml: gradle group #{name.inspect} update-types must be [minor, patch], got #{ut.inspect}"
      end
    end

    matching_groups = lambda do |dep|
      groups.select do |_name, cfg|
        pats = cfg["patterns"] || []
        excl = cfg["exclude-patterns"] || []
        pats.any? { |p| File.fnmatch?(p, dep) } && excl.none? { |e| File.fnmatch?(e, dep) }
      end.keys
    end

    # Standalone high-risk toolchain & networking dependencies MUST NOT match any group.
    isolated_deps = [
      "com.android.application",
      "com.android.tools.build:gradle",
      "com.google.devtools.ksp",
      "gradle",
      "org.gradle:gradle-wrapper",
      "com.squareup.okhttp3:okhttp",
      "com.diffplug.spotless"
    ]
    isolated_deps.each do |dep|
      matched = matching_groups.call(dep)
      unless matched.empty?
        errors << "dependabot.yml: high-risk dependency #{dep.inspect} must not match any group, matched #{matched.inspect}"
      end
    end

    # Tightly coupled multi-artifact ecosystems MUST match ONLY their dedicated lockstep group.
    expected_lockstep = {
      "org.jetbrains.kotlin.android" => "kotlin-plugins",
      "org.jetbrains.kotlin.jvm" => "kotlin-plugins",
      "org.jetbrains.kotlin.plugin.compose" => "kotlin-plugins",
      "org.jetbrains.kotlin.plugin.serialization" => "kotlin-plugins",
      "com.google.android.filament:filament-android" => "filament-runtime"
    }
    expected_lockstep.each do |dep, expected_group|
      matched = matching_groups.call(dep)
      unless matched == [expected_group]
        errors << "dependabot.yml: lockstep dependency #{dep.inspect} expected group #{expected_group.inspect}, matched #{matched.inspect}"
      end
    end

    # Routine libraries MUST match their expected minor/patch group.
    expected_grouped = {
      "androidx.compose:compose-bom" => "androidx",
      "androidx.activity:activity-compose" => "androidx",
      "androidx.lifecycle:lifecycle-runtime-compose" => "androidx",
      "androidx.media3:media3-exoplayer" => "androidx",
      "org.jetbrains.kotlinx:kotlinx-coroutines-core" => "kotlinx",
      "org.jetbrains.kotlinx:kotlinx-serialization-json" => "kotlinx",
      "io.coil-kt.coil3:coil" => "app-libraries",
      "io.getstream:stream-webrtc-android" => "app-libraries",
      "junit:junit" => "app-libraries"
    }
    expected_grouped.each do |dep, expected_group|
      matched = matching_groups.call(dep)
      unless matched == [expected_group]
        errors << "dependabot.yml: routine dependency #{dep.inspect} expected group #{expected_group.inspect}, matched #{matched.inspect}"
      end
    end

    # Parse structured `# dependabot-hold:` markers from gradle/libs.versions.toml
    # and enforce bidirectional parity with gradle ignore rules in .github/dependabot.yml.
    catalog_path = File.join(repo_root, "gradle", "libs.versions.toml")
    if !File.exist?(catalog_path)
      errors << "gradle/libs.versions.toml: file not found"
    else
      section = nil
      holds = []
      ref_modules = Hash.new { |h, k| h[k] = [] }

      File.readlines(catalog_path, chomp: true).each_with_index do |raw_line, idx|
        line_no = idx + 1
        stripped = raw_line.strip
        next if stripped.empty?

        if stripped =~ /^\[([a-zA-Z0-9_.-]+)\]\s*(?:#.*)?$/
          section = Regexp.last_match(1)
          next
        end
        next if stripped.start_with?("#")

        case section
        when "versions"
          if raw_line =~ /^\s*([A-Za-z0-9_.-]+)\s*=\s*"([^"]+)"(?:\s*#\s*(.*))?$/
            key = Regexp.last_match(1)
            ver = Regexp.last_match(2)
            comment = (Regexp.last_match(3) || "").strip
            if comment.include?("dependabot-hold:")
              hold_body = comment.sub(/^.*?dependabot-hold:\s*/, "")
              fields = {}
              hold_body.scan(/([a-zA-Z0-9_-]+)="([^"]*)"/) do |k, v|
                fields[k] = v
              end
              missing_fields = %w[dependency max reason].select { |f| fields[f].nil? || fields[f].empty? }
              if !missing_fields.empty?
                errors << "gradle/libs.versions.toml:#{line_no}: dependabot-hold on #{key.inspect} is missing required field(s): #{missing_fields.join(", ")}"
              else
                if fields["max"] != ver
                  errors << "gradle/libs.versions.toml:#{line_no}: dependabot-hold on #{key.inspect} has max=#{fields["max"].inspect} but pinned version is #{ver.inspect}"
                end
                holds << {
                  key: key,
                  line: line_no,
                  dependency: fields["dependency"],
                  max: fields["max"],
                  sdk: fields["sdk"],
                  reason: fields["reason"]
                }
              end
            end
          elsif raw_line.include?("dependabot-hold:")
            errors << "gradle/libs.versions.toml:#{line_no}: malformed dependabot-hold entry"
          end
        when "libraries"
          if raw_line =~ /module\s*=\s*"([^"]+)"/ && raw_line =~ /version\.ref\s*=\s*"([^"]+)"/
            mod = raw_line[/module\s*=\s*"([^"]+)"/, 1]
            ref = raw_line[/version\.ref\s*=\s*"([^"]+)"/, 1]
            ref_modules[ref] << mod
          end
        when "plugins"
          if raw_line =~ /id\s*=\s*"([^"]+)"/ && raw_line =~ /version\.ref\s*=\s*"([^"]+)"/
            pid = raw_line[/id\s*=\s*"([^"]+)"/, 1]
            ref = raw_line[/version\.ref\s*=\s*"([^"]+)"/, 1]
            ref_modules[ref] << pid
          end
        end
      end

      holds.each do |hold|
        linked = ref_modules[hold[:key]]
        if linked.empty? || linked.none? { |m| File.fnmatch?(hold[:dependency], m) }
          errors << "gradle/libs.versions.toml:#{hold[:line]}: dependabot-hold dependency #{hold[:dependency].inspect} does not match any library/plugin referencing version key #{hold[:key].inspect} (found #{linked.inspect})"
        end
      end

      ignores = gradle["ignore"]
      if !ignores.nil? && !ignores.is_a?(Array)
        errors << "dependabot.yml: gradle ignore must be an array"
        ignores = []
      end
      ignores ||= []

      holds.each do |hold|
        expected_constraint = ">#{hold[:max]}"
        matching_ignore = ignores.find do |ig|
          ig.is_a?(Hash) &&
            ig["dependency-name"] == hold[:dependency] &&
            ig["versions"].is_a?(Array) &&
            ig["versions"].include?(expected_constraint)
        end
        if matching_ignore.nil?
          sdk_clause = hold[:sdk] && !hold[:sdk].empty? ? " for #{hold[:sdk]}" : ""
          errors << "dependabot.yml: missing gradle ignore rule for held dependency #{hold[:dependency].inspect} with version constraint #{expected_constraint.inspect} (held in gradle/libs.versions.toml:#{hold[:line]} key #{hold[:key].inspect}#{sdk_clause}: #{hold[:reason]})"
        end
      end

      ignores.each_with_index do |ig, idx|
        unless ig.is_a?(Hash) && ig["dependency-name"].is_a?(String) && ig["versions"].is_a?(Array) && !ig["versions"].empty?
          errors << "dependabot.yml: gradle ignore[#{idx}] must define dependency-name and non-empty versions array"
          next
        end
        dep_name = ig["dependency-name"]
        matching_hold = holds.find do |hold|
          hold[:dependency] == dep_name && ig["versions"].include?(">#{hold[:max]}")
        end
        if matching_hold.nil?
          errors << "dependabot.yml: gradle ignore rule for #{dep_name.inspect} (#{ig["versions"].inspect}) has no matching `# dependabot-hold:` annotation in gradle/libs.versions.toml"
        end
      end
    end
  end
end
end

# 2. Validate .github/rulesets/main-protection.json against workflows
ruleset_path = File.join(repo_root, ".github", "rulesets", "main-protection.json")
ruleset = JSON.parse(File.read(ruleset_path))

errors << "main-protection.json: target must be branch" unless ruleset["target"] == "branch"
errors << "main-protection.json: enforcement must be active" unless ruleset["enforcement"] == "active"
errors << "main-protection.json: bypass_actors must be empty" unless ruleset["bypass_actors"] == []

includes = ruleset.dig("conditions", "ref_name", "include") || []
errors << "main-protection.json: ref_name.include must contain refs/heads/main" unless includes.include?("refs/heads/main")

rules = ruleset["rules"] || []
rule_types = rules.map { |r| r["type"] }
%w[deletion non_fast_forward pull_request merge_queue].each do |req_type|
  errors << "main-protection.json: missing required rule #{req_type.inspect}" unless rule_types.include?(req_type)
end
# CI status checks are informational only and must not gate merges: the
# declarative ruleset must not declare a required_status_checks rule.
if rule_types.include?("required_status_checks")
  errors << 'main-protection.json: must exclude rule "required_status_checks" (CI status checks are informational, not required)'
end

pr_rule = rules.find { |r| r["type"] == "pull_request" }
if pr_rule
  pr_params = pr_rule["parameters"] || {}
  %w[dismiss_stale_reviews_on_push required_review_thread_resolution require_code_owner_review require_last_push_approval].each do |flag|
    unless pr_params[flag] == false
      errors << "main-protection.json: pull_request.#{flag} must be false (got #{pr_params[flag].inspect})"
    end
  end
end

mq = rules.find { |r| r["type"] == "merge_queue" }
if mq
  mq_params = mq["parameters"] || {}
  expected_mq = {
    "grouping_strategy" => "ALLGREEN",
    "merge_method" => "MERGE",
    "max_entries_to_build" => 5,
    "max_entries_to_merge" => 5,
    "min_entries_to_merge" => 1,
    "min_entries_to_merge_wait_minutes" => 2
  }
  expected_mq.each do |key, expected_val|
    actual_val = mq_params[key]
    unless actual_val == expected_val
      errors << "main-protection.json: merge_queue.#{key} must be #{expected_val.inspect}, got #{actual_val.inspect}"
    end
  end
end

resolve_merge_group_timeout_minutes = lambda do |raw_timeout, job_label|
  if raw_timeout.nil?
    # GitHub Actions defaults omitted job timeout-minutes to 360 minutes.
    next 360
  elsif raw_timeout.is_a?(Integer)
    if raw_timeout >= 1
      next raw_timeout
    end
    errors << "#{job_label}: timeout-minutes must be a positive integer, got #{raw_timeout.inspect}"
    next nil
  elsif raw_timeout.is_a?(String)
    stripped = raw_timeout.strip
    if stripped.match?(/\A\d+\z/)
      parsed = stripped.to_i
      if parsed >= 1
        next parsed
      end
      errors << "#{job_label}: timeout-minutes must be a positive integer, got #{raw_timeout.inspect}"
      next nil
    elsif (expr_match = stripped.match(/\A\$\{\{\s*(.+?)\s*\}\}\z/))
      expr = expr_match[1]
      if (ternary_match = expr.match(/\A(.+?)\s*&&\s*(\d+)\s*\|\|\s*(\d+)\z/))
        cond = ternary_match[1]
        true_val = ternary_match[2].to_i
        false_val = ternary_match[3].to_i
        if cond.include?("workflow_dispatch") && !cond.include?("merge_group")
          next false_val
        elsif cond.include?("merge_group") && !cond.include?("workflow_dispatch")
          next true_val
        end
      end
    end
  end
  errors << "#{job_label}: unable to resolve merge_group timeout-minutes from #{raw_timeout.inspect}"
  nil
end

compute_workflow_critical_paths = lambda do |jobs_map, wf_label|
  memo = {}
  visiting = {}

  visit = lambda do |job_id|
    return memo[job_id] if memo.key?(job_id)
    if visiting[job_id]
      errors << "#{wf_label}: cyclic job dependency involving #{job_id.inspect}"
      return nil
    end

    job = jobs_map[job_id]
    unless job.is_a?(Hash)
      errors << "#{wf_label}: referenced job #{job_id.inspect} is missing"
      return nil
    end

    visiting[job_id] = true
    job_if = job["if"].to_s.strip
    own_timeout = if job["uses"].is_a?(String)
                    0
                  elsif !job_if.include?("||") && job_if.match?(/\A(?:\$\{\{\s*)?github\.event_name\s*==\s*'(?:schedule|push)'(?:\s|\z)/)
                    0
                  else
                    resolve_merge_group_timeout_minutes.call(job["timeout-minutes"], "#{wf_label}:#{job_id}")
                  end

    raw_needs = job["needs"]
    dep_ids = case raw_needs
              when Array then raw_needs.map(&:to_s)
              when String, Symbol then [raw_needs.to_s]
              else []
              end

    best_dep = nil
    dep_ids.each do |dep_id|
      dep_result = visit.call(dep_id)
      next unless dep_result
      if best_dep.nil? || dep_result[:minutes] > best_dep[:minutes]
        best_dep = dep_result
      end
    end

    visiting.delete(job_id)
    return nil if own_timeout.nil?

    total_minutes = own_timeout + (best_dep ? best_dep[:minutes] : 0)
    chain = (best_dep ? best_dep[:chain] : []) + ["#{job_id}(#{own_timeout}m)"]
    memo[job_id] = { minutes: total_minutes, chain: chain }
  end

  jobs_map.each_key { |job_id| visit.call(job_id.to_s) }
  memo
end

# The Verify/OpenSim gate jobs are informational CI checks, not required
# status checks; they are still validated here for existence and for the
# merge_queue check-response timeout critical path below.
merge_queue_gate_contexts = [
  "verify / Verify Gate",
  "opensim-live / OpenSim Live Gate"
]
workflow_job_critical_paths = {}
if mq
  workflow_job_names = []
  %w[ci.yml opensim-live.yml].each do |wf_name|
    wf = YAML.safe_load(File.read(File.join(repo_root, ".github", "workflows", wf_name)), permitted_classes: [Symbol], aliases: true)
    wf_triggers = if wf.is_a?(Hash)
                    wf.key?("on") ? wf["on"] : wf[true]
                  end
    wf_trigger_names = case wf_triggers
                       when Hash then wf_triggers.keys.map(&:to_s)
                       when Array then wf_triggers.map(&:to_s)
                       when String, Symbol then [wf_triggers.to_s]
                       else []
                       end
    unless wf_trigger_names.include?("merge_group")
      errors << "#{wf_name}: required merge queue workflow must trigger on merge_group"
    end

    wf_jobs = wf["jobs"] || {}
    wf_paths = compute_workflow_critical_paths.call(wf_jobs, wf_name)
    wf_jobs.each do |job_id, job|
      next unless job.is_a?(Hash)

      if job["uses"].is_a?(String) && job["uses"].start_with?("./.github/workflows/")
        caller_label = job["name"] || job_id
        caller_prefix = wf_paths[job_id.to_s]
        callee_rel = job["uses"].delete_prefix("./")
        callee_path = File.join(repo_root, callee_rel)
        if File.exist?(callee_path)
          callee = YAML.safe_load(File.read(callee_path), permitted_classes: [Symbol], aliases: true)
          callee_jobs = callee["jobs"] || {}
          callee_paths = compute_workflow_critical_paths.call(callee_jobs, callee_rel)
          callee_jobs.each do |callee_job_id, callee_job|
            next unless callee_job.is_a?(Hash) && callee_job["name"]
            full_name = "#{caller_label} / #{callee_job["name"]}"
            workflow_job_names << full_name
            callee_cp = callee_paths[callee_job_id.to_s]
            if callee_cp
              prefix_minutes = caller_prefix ? caller_prefix[:minutes] : 0
              workflow_job_critical_paths[full_name] = {
                minutes: prefix_minutes + callee_cp[:minutes],
                chain: callee_cp[:chain],
                workflow: callee_rel
              }
            end
          end
        else
          errors << "#{wf_name}: reusable workflow #{job["uses"].inspect} does not exist"
        end
      elsif job["name"]
        workflow_job_names << job["name"]
        if wf_paths[job_id.to_s]
          workflow_job_critical_paths[job["name"]] = {
            minutes: wf_paths[job_id.to_s][:minutes],
            chain: wf_paths[job_id.to_s][:chain],
            workflow: ".github/workflows/#{wf_name}"
          }
        end
      end
    end
  end

  merge_queue_gate_contexts.each do |ctx|
    unless workflow_job_names.include?(ctx)
      errors << "main-protection.json: merge queue gate job #{ctx.inspect} does not match any job name in ci.yml/reusable-verify.yml/opensim-live.yml/reusable-opensim-live.yml"
    end
  end
end

if mq
  mq_params = mq["parameters"] || {}
  mq_timeout = mq_params["check_response_timeout_minutes"]
  if !mq_timeout.is_a?(Integer) || mq_timeout < 1 || mq_timeout > 360
    errors << "main-protection.json: merge_queue.check_response_timeout_minutes must be an integer between 1 and 360, got #{mq_timeout.inspect}"
  else
    max_critical_ctx = nil
    max_critical_info = nil
    merge_queue_gate_contexts.each do |ctx|
      info = workflow_job_critical_paths[ctx]
      next unless info
      if max_critical_info.nil? || info[:minutes] > max_critical_info[:minutes]
        max_critical_ctx = ctx
        max_critical_info = info
      end
    end

    if max_critical_info && mq_timeout < max_critical_info[:minutes]
      errors << "main-protection.json: merge_queue.check_response_timeout_minutes (#{mq_timeout}) must be >= required merge_group critical-path timeout (#{max_critical_info[:minutes]}m for #{max_critical_ctx.inspect} via #{max_critical_info[:chain].join(" -> ")})"
    end
  end
end

# 2b. Validate .github/rulesets/shared-branches-protection.json
shared_branch_patterns = %w[
  refs/heads/stitch/*
  refs/heads/fix/*
  refs/heads/feature/*
  refs/heads/release/*
  refs/heads/dependabot/*
]
shared_ruleset_path = File.join(repo_root, ".github", "rulesets", "shared-branches-protection.json")
if !File.exist?(shared_ruleset_path)
  errors << "shared-branches-protection.json: file not found"
else
  shared_ruleset = JSON.parse(File.read(shared_ruleset_path))
  errors << "shared-branches-protection.json: target must be branch" unless shared_ruleset["target"] == "branch"
  errors << "shared-branches-protection.json: enforcement must be active" unless shared_ruleset["enforcement"] == "active"
  errors << "shared-branches-protection.json: bypass_actors must be empty" unless shared_ruleset["bypass_actors"] == []

  shared_includes = shared_ruleset.dig("conditions", "ref_name", "include") || []
  shared_branch_patterns.each do |pattern|
    unless shared_includes.include?(pattern)
      errors << "shared-branches-protection.json: ref_name.include missing #{pattern.inspect}"
    end
  end

  shared_rules = shared_ruleset["rules"] || []
  shared_rule_types = shared_rules.map { |r| r["type"] }
  unless shared_rule_types.include?("non_fast_forward")
    errors << "shared-branches-protection.json: missing required rule \"non_fast_forward\""
  end
  %w[deletion pull_request].each do |forbidden_type|
    if shared_rule_types.include?(forbidden_type)
      errors << "shared-branches-protection.json: must exclude rule #{forbidden_type.inspect}"
    end
  end
end

# 2b2. Validate .github/rulesets/sync-branches-protection.json and prune allowlist parity
sync_branch_refs = %w[
  refs/heads/import-build
  refs/heads/tests-only
]
sync_ruleset_path = File.join(repo_root, ".github", "rulesets", "sync-branches-protection.json")
if !File.exist?(sync_ruleset_path)
  errors << "sync-branches-protection.json: file not found"
else
  sync_ruleset = JSON.parse(File.read(sync_ruleset_path))
  errors << "sync-branches-protection.json: target must be branch" unless sync_ruleset["target"] == "branch"
  errors << "sync-branches-protection.json: enforcement must be active" unless sync_ruleset["enforcement"] == "active"
  errors << "sync-branches-protection.json: bypass_actors must be empty" unless sync_ruleset["bypass_actors"] == []

  sync_includes = sync_ruleset.dig("conditions", "ref_name", "include") || []
  sync_branch_refs.each do |ref|
    unless sync_includes.include?(ref)
      errors << "sync-branches-protection.json: ref_name.include missing #{ref.inspect}"
    end
  end

  sync_rules = sync_ruleset["rules"] || []
  sync_rule_types = sync_rules.map { |r| r["type"] }
  %w[deletion non_fast_forward].each do |req_type|
    unless sync_rule_types.include?(req_type)
      errors << "sync-branches-protection.json: missing required rule #{req_type.inspect}"
    end
  end
  %w[pull_request].each do |forbidden_type|
    if sync_rule_types.include?(forbidden_type)
      errors << "sync-branches-protection.json: must exclude rule #{forbidden_type.inspect}"
    end
  end
end

prune_py_path = File.join(repo_root, "tools", "ci", "prune_merged_branches.py")
if !File.exist?(prune_py_path)
  errors << "tools/ci/prune_merged_branches.py: file not found"
else
  prune_py_text = File.read(prune_py_path, encoding: "UTF-8")
  base_protected_match = prune_py_text.match(/BASE_PROTECTED_BRANCHES[^=]*=\s*frozenset\(\s*\{(.*?)\}\s*\)/m)
  if !base_protected_match
    errors << "tools/ci/prune_merged_branches.py: missing BASE_PROTECTED_BRANCHES frozenset definition"
  else
    protected_entries = base_protected_match[1].gsub(/#.*$/, "").scan(/["\x27]([^"\x27]*)["\x27]/).flatten
    %w[import-build tests-only].each do |branch_name|
      unless protected_entries.include?(branch_name)
        errors << "tools/ci/prune_merged_branches.py: BASE_PROTECTED_BRANCHES missing #{branch_name.inspect}"
      end
    end
  end
end

unless ruleset_only
# 2b3. Validate single non-force workflow publishing import-build / tests-only
sync_writer_workflows = []
sync_workflow_candidates = Dir.glob(File.join(repo_root, ".github", "workflows", "*.{yml,yaml}")).sort
sync_workflow_candidates.each do |wf_path|
  wf_rel = wf_path.sub(%r{\A#{Regexp.escape(repo_root)}/}, "")
  begin
    wf_doc = YAML.safe_load(File.read(wf_path, encoding: "UTF-8"), permitted_classes: [], aliases: true)
  rescue StandardError
    next
  end
  next unless wf_doc.is_a?(Hash)

  writes_sync_branches = false
  force_pushes_sync_branches = false
  jobs_map = wf_doc["jobs"]
  if jobs_map.is_a?(Hash)
    jobs_map.each_value do |job_cfg|
      next unless job_cfg.is_a?(Hash)
      steps = job_cfg["steps"]
      next unless steps.is_a?(Array)
      steps.each do |step_cfg|
        next unless step_cfg.is_a?(Hash)
        run_script = step_cfg["run"]
        next unless run_script.is_a?(String)

        # Strip shell comments and join backslash line continuations.
        cleaned_lines = run_script.lines.map { |l| l.sub(/^\s*#.*$/, "") }.join
        joined_script = cleaned_lines.gsub(/\\\r?\n/, " ")

        if joined_script.include?("export_sync_branches.py") && joined_script.include?("--publish-from-staging")
          writes_sync_branches = true
        end

        joined_script.each_line do |cmd_line|
          next unless cmd_line.match?(/\bgit\s+push\b/)
          targets_sync_branch = cmd_line.match?(%r{(?:\A|[\s:+])(?:refs/heads/)?(?:import-build|tests-only)(?:[\s"\x27]|\z)})
          next unless targets_sync_branch

          writes_sync_branches = true
          uses_force_flag = cmd_line.match?(/(?:\A|\s)(?:--force|-f|--force-with-lease)(?:=|\s|\z)/)
          uses_plus_refspec = cmd_line.match?(%r{(?:\A|\s)\+(?:[^\s:]*:)?(?:refs/heads/)?(?:import-build|tests-only)(?:[\s"\x27]|\z)})
          if uses_force_flag || uses_plus_refspec
            force_pushes_sync_branches = true
          end
        end
      end
    end
  end

  sync_writer_workflows << wf_rel if writes_sync_branches
  if force_pushes_sync_branches
    errors << "sync-branches workflow guardrail: #{wf_rel} must not use git push --force on import-build or tests-only"
  end

  if wf_rel == ".github/workflows/sync-branches.yml"
    conc = wf_doc["concurrency"]
    conc_group = conc.is_a?(Hash) ? conc["group"] : nil
    unless conc_group.is_a?(String) && !conc_group.strip.empty?
      errors << "sync-branches workflow guardrail: .github/workflows/sync-branches.yml must set a non-empty concurrency.group"
    end
    unless conc.is_a?(Hash) && conc["cancel-in-progress"] == false
      errors << "sync-branches workflow guardrail: .github/workflows/sync-branches.yml must set concurrency.cancel-in-progress: false"
    end
  end
end

if sync_writer_workflows.empty?
  errors << "sync-branches workflow guardrail: expected .github/workflows/sync-branches.yml to publish import-build/tests-only, found none"
elsif sync_writer_workflows.length > 1
  errors << "sync-branches workflow guardrail: multiple workflows publish import-build/tests-only (#{sync_writer_workflows.join(", ")}); only .github/workflows/sync-branches.yml may write to these branches"
elsif sync_writer_workflows != [".github/workflows/sync-branches.yml"]
  errors << "sync-branches workflow guardrail: unexpected sync writer workflow #{sync_writer_workflows.first}; expected .github/workflows/sync-branches.yml"
end

# 2c. Validate .coderabbit.yaml review gating settings
coderabbit_path = File.join(repo_root, ".coderabbit.yaml")
if !File.exist?(coderabbit_path)
  errors << ".coderabbit.yaml: file not found"
else
  coderabbit = YAML.safe_load(File.read(coderabbit_path, encoding: "UTF-8"), permitted_classes: [], aliases: false)
  reviews_cfg = coderabbit.is_a?(Hash) ? coderabbit["reviews"] : nil
  if !reviews_cfg.is_a?(Hash)
    errors << ".coderabbit.yaml: missing reviews section"
  else
    unless reviews_cfg["request_changes_workflow"] == true
      errors << ".coderabbit.yaml: reviews.request_changes_workflow must be true"
    end
    unless reviews_cfg["profile"] == "assertive"
      errors << ".coderabbit.yaml: reviews.profile must be \"assertive\""
    end
    unless reviews_cfg.dig("auto_review", "enabled") == true
      errors << ".coderabbit.yaml: reviews.auto_review.enabled must be true"
    end
  end
end

# 2d. Validate .githooks/pre-push blocks main and enforces shared-branch ancestry checks
pre_push_path = File.join(repo_root, ".githooks", "pre-push")
pre_push_text = File.read(pre_push_path, encoding: "UTF-8")
unless pre_push_text.include?("refs/heads/main")
  errors << ".githooks/pre-push: must block direct pushes to refs/heads/main"
end
unless pre_push_text.include?("git merge-base --is-ancestor")
  errors << ".githooks/pre-push: must enforce non-fast-forward ancestry checks with git merge-base --is-ancestor"
end
shared_branch_patterns.each do |pattern|
  unless pre_push_text.include?(pattern)
    errors << ".githooks/pre-push: must enforce ancestry checks for shared branch pattern #{pattern.inspect}"
  end
end

# 2e. Validate .github/CODEOWNERS syntax and duplicate patterns
codeowners_path = File.join(repo_root, ".github", "CODEOWNERS")
owner_re = /\A@[A-Za-z0-9_.-]+(?:\/[A-Za-z0-9_.-]+)?\z/
if !File.exist?(codeowners_path)
  errors << "CODEOWNERS: required file .github/CODEOWNERS is missing"
else
  seen_codeowners = {}
  ownerless_seen = false
  File.readlines(codeowners_path, chomp: true, encoding: "UTF-8").each_with_index do |raw_line, idx|
    line = raw_line.strip
    next if line.empty? || line.start_with?("#")
    parts = line.split(/\s+/)
    pattern = parts[0]
    owners = parts[1..] || []
    line_no = idx + 1
    if seen_codeowners.key?(pattern)
      errors << "CODEOWNERS:#{line_no}: duplicate pattern #{pattern.inspect}"
    end
    seen_codeowners[pattern] = true
    if owners.empty?
      ownerless_seen = true
    else
      if ownerless_seen
        errors << "CODEOWNERS:#{line_no}: owned pattern #{pattern.inspect} must not appear after ownerless exclusion override(s)"
      end
      invalid_owners = owners.reject { |o| o.match?(owner_re) }
      unless invalid_owners.empty?
        errors << "CODEOWNERS:#{line_no}: invalid owner handle(s) #{invalid_owners.inspect} for pattern #{pattern.inspect}"
      end
    end
  end
end

# 2f. Validate tools/ci/audit_open_prs.py merge-method parity with the ruleset
audit_script_path = File.join(repo_root, "tools", "ci", "audit_open_prs.py")
if !File.exist?(audit_script_path)
  errors << "audit_open_prs.py: required file tools/ci/audit_open_prs.py is missing"
else
  audit_text = File.read(audit_script_path, encoding: "UTF-8")
  expected_merge_method = mq && mq["parameters"].is_a?(Hash) ? mq["parameters"]["merge_method"].to_s.upcase : "MERGE"
  sq = 39.chr
  if (match = audit_text.match(/^\s*DEFAULT_MERGE_METHOD\s*=\s*["\x27]([^"\x27]+)["\x27]/))
    actual_merge_method = match[1]
    if actual_merge_method != expected_merge_method
      errors << "audit_open_prs.py: DEFAULT_MERGE_METHOD must match main-protection.json merge_queue.merge_method (#{sq}#{expected_merge_method}#{sq}), got #{sq}#{actual_merge_method}#{sq}"
    end
  else
    errors << "audit_open_prs.py: DEFAULT_MERGE_METHOD must match main-protection.json merge_queue.merge_method (#{sq}#{expected_merge_method}#{sq}), got nil"
  end
end
# 3. Validate every .github/workflows/*.yml triggers, Android SDK cache keys, and rerun-safe artifact uploads
expected_sdk_cache_keys = [
  "android-sdk-linux-37.0-37.0.0-ndk-28.2.13676358-cmake-3.22.1-v3",
  "android-sdk-linux-37.0-37.0.0-v3"
]
workflow_paths = Dir.glob(File.join(repo_root, ".github", "workflows", "*.{yml,yaml}")).sort
errors << "workflows: no .github/workflows/*.yml files found" if workflow_paths.empty?
action_paths = Dir.glob(File.join(repo_root, ".github", "actions", "*", "action.{yml,yaml}")).sort

# 3a. Reject duplicate YAML mapping keys inside the same mapping block across all workflows and composite actions.
check_yaml_duplicate_keys = lambda do |node, rel_path|
  next if node.nil?

  if node.is_a?(Psych::Nodes::Mapping)
    seen_keys = {}
    Array(node.children).each_slice(2) do |key_node, val_node|
      if key_node.is_a?(Psych::Nodes::Scalar)
        key = key_node.value
        line = key_node.start_line + 1
        if seen_keys.key?(key)
          errors << "#{rel_path}: duplicate YAML mapping key #{key.inspect} (first defined at line #{seen_keys[key]}, duplicated at line #{line})"
        else
          seen_keys[key] = line
        end
      end
      check_yaml_duplicate_keys.call(key_node, rel_path)
      check_yaml_duplicate_keys.call(val_node, rel_path)
    end
  elsif node.respond_to?(:children) && node.children
    node.children.each { |child| check_yaml_duplicate_keys.call(child, rel_path) }
  end
end

(workflow_paths + action_paths).sort.each do |file_path|
  rel_path = file_path.delete_prefix("#{repo_root}/")
  begin
    ast = Psych.parse_stream(File.read(file_path, encoding: "UTF-8"), filename: rel_path)
    check_yaml_duplicate_keys.call(ast, rel_path)
  rescue Psych::SyntaxError => e
    errors << "#{rel_path}: invalid YAML syntax (#{e.message})"
  end
end

step_output_encodes_run_attempt = lambda do |preceding_steps, step_id, output_key|
  producer = preceding_steps.find { |s| s.is_a?(Hash) && s["id"].to_s == step_id }
  next false unless producer

  run_script = producer["run"].to_s
  next false if run_script.empty?
  next false unless run_script.match?(/\b#{Regexp.escape(output_key)}=/)

  next true if run_script.include?("github.run_attempt")

  env_vars = producer["env"]
  next false unless env_vars.is_a?(Hash)

  env_vars.any? do |env_key, env_val|
    env_val.to_s.include?("github.run_attempt") &&
      run_script.match?(/(?:\$\{#{Regexp.escape(env_key.to_s)}\}|\$#{Regexp.escape(env_key.to_s)}\b)/)
  end
end

workflow_dispatch_write_guard_exceptions = [
  "codeql.yml"
]
privileged_write_scopes = %w[contents pull-requests actions]

workflow_paths.each do |wf_path|
  wf_name = File.basename(wf_path)
  wf = YAML.safe_load(File.read(wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  unless wf.is_a?(Hash)
    errors << "#{wf_name}: workflow YAML must parse to a mapping"
    next
  end

  triggers = wf.key?("on") ? wf["on"] : wf[true]
  trigger_names = case triggers
                  when Hash then triggers.keys.map(&:to_s)
                  when Array then triggers.map(&:to_s)
                  when String, Symbol then [triggers.to_s]
                  else []
                  end
  if trigger_names.include?("pull_request_target")
    errors << "#{wf_name}: must not use pull_request_target trigger (blocked on public repos by default; use workflow_dispatch)"
  end

  has_workflow_dispatch = trigger_names.include?("workflow_dispatch")
  wf_permissions = wf["permissions"]

  (wf["jobs"] || {}).each do |job_id, job|
    next unless job.is_a?(Hash)

    if has_workflow_dispatch && !workflow_dispatch_write_guard_exceptions.include?(wf_name)
      effective_perms = job.key?("permissions") ? job["permissions"] : wf_permissions
      write_scopes = []
      if effective_perms.is_a?(String) && effective_perms.strip.downcase == "write-all"
        write_scopes << "write-all"
      elsif effective_perms.is_a?(Hash)
        privileged_write_scopes.each do |scope|
          write_scopes << "#{scope}: write" if effective_perms[scope].to_s.strip.downcase == "write"
        end
      end

      unless write_scopes.empty?
        job_env = job["environment"]
        has_environment = (job_env.is_a?(String) && !job_env.strip.empty?) ||
                          (job_env.is_a?(Hash) && !job_env["name"].to_s.strip.empty?)
        job_if = job["if"].to_s.gsub(/\s+/, " ").strip
        has_default_branch_guard =
          job_if.match?(/github\.ref\s*==\s*['"]refs\/heads\/main['"]/) ||
          job_if.match?(/github\.ref\s*==\s*format\(\s*['"]refs\/heads\/\{0\}['"]\s*,\s*github\.event\.repository\.default_branch\s*\)/)
        unless has_default_branch_guard || has_environment
          errors << "#{wf_name} (job #{job_id}): workflow_dispatch job with write permissions (#{write_scopes.join(', ')}) must guard execution to refs/heads/main (or github.event.repository.default_branch) or declare a protected environment (got if=#{job["if"].inspect})"
        end
      end
    end

    steps = job["steps"]
    next unless steps.is_a?(Array)

    steps.each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      uses = step["uses"].to_s
      next unless uses.start_with?("actions/upload-artifact@")

      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      overwrite = with_cfg["overwrite"]
      next if overwrite == true || overwrite.to_s.strip.downcase == "true"

      artifact_name = with_cfg["name"].to_s
      next if artifact_name.include?("github.run_attempt")

      preceding_steps = steps[0...idx]
      encoded_in_output = artifact_name.scan(/\$\{\{\s*steps\.([A-Za-z0-9_-]+)\.outputs\.([A-Za-z0-9_-]+)\s*\}\}/).any? do |step_id, output_key|
        step_output_encodes_run_attempt.call(preceding_steps, step_id, output_key)
      end
      next if encoded_in_output

      step_label = step["name"] || "step ##{idx + 1}"
      errors << "#{wf_name} (job #{job_id}, #{step_label.inspect}): actions/upload-artifact must scope name with github.run_attempt (directly or via a step output) or set overwrite: true (got name=#{artifact_name.inspect})"
    end
  end
end

# 4. Validate .githooks/pre-commit, AGENTS.md, and docs parity against setup-android-sdk/action.yml and reusable-verify.yml
reusable_verify_path = File.join(repo_root, ".github", "workflows", "reusable-verify.yml")
reusable_verify_text = File.read(reusable_verify_path, encoding: "UTF-8")
reusable_verify = YAML.safe_load(reusable_verify_text, permitted_classes: [Symbol], aliases: true)
reusable_jobs = reusable_verify.is_a?(Hash) && reusable_verify["jobs"].is_a?(Hash) ? reusable_verify["jobs"] : {}
if reusable_jobs.empty?
  errors << "reusable-verify.yml: must define at least one job"
else
  detect_changes_job = reusable_jobs["detect-changes"]
  if !detect_changes_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define a detect-changes job"
  else
    if detect_changes_job.key?("if")
      errors << "reusable-verify.yml (job detect-changes): must not set a job-level \"if\" condition (got #{detect_changes_job["if"].inspect})"
    end
    detect_steps = detect_changes_job["steps"].is_a?(Array) ? detect_changes_job["steps"] : []
    changes_step_idx = detect_steps.index { |step| step.is_a?(Hash) && step["id"].to_s == "changes" }
    detect_guardrail_steps = detect_steps.each_with_index.select do |step, _idx|
      step.is_a?(Hash) && step["run"].to_s.include?("tools/ci/check_repo_guardrails.sh")
    end
    if detect_guardrail_steps.empty?
      errors << "reusable-verify.yml (job detect-changes): must include a step running tools/ci/check_repo_guardrails.sh after closed-PR short-circuiting"
    else
      expected_guardrail_if = "steps.changes.outputs.pr_closed != 'true'"
      detect_guardrail_steps.each do |step, idx|
        step_label = step["name"] || "step ##{idx + 1}"
        if changes_step_idx.nil? || idx <= changes_step_idx
          errors << "reusable-verify.yml (job detect-changes, #{step_label.inspect}): step running tools/ci/check_repo_guardrails.sh must run after the id: changes step"
        end
        guardrail_step_if = step["if"].to_s.strip
        if guardrail_step_if != expected_guardrail_if
          errors << "reusable-verify.yml (job detect-changes, #{step_label.inspect}): step running tools/ci/check_repo_guardrails.sh must guard only closed/merged PRs with if: #{expected_guardrail_if} (got #{step["if"].inspect})"
        end
      end
    end
  end

  if reusable_jobs.key?("repo-guardrails")
    errors << "reusable-verify.yml: must not define a separate repo-guardrails job (consolidate tools/ci/check_repo_guardrails.sh into detect-changes)"
  end

  reusable_jobs.each do |job_id, job|
    next if job_id == "detect-changes"
    next unless job.is_a?(Hash)

    raw_needs = job["needs"]
    needs_list = case raw_needs
                 when Array then raw_needs.map(&:to_s)
                 when String then [raw_needs]
                 else []
                 end
    unless needs_list.include?("detect-changes")
      errors << "reusable-verify.yml (job #{job_id}): must declare needs: [detect-changes] (got #{raw_needs.inspect})"
    end
    if needs_list.include?("repo-guardrails")
      errors << "reusable-verify.yml (job #{job_id}): must not depend on removed repo-guardrails job (got #{raw_needs.inspect})"
    end
    if job["if"].to_s.include?("needs.repo-guardrails")
      errors << "reusable-verify.yml (job #{job_id}): must not reference needs.repo-guardrails in \"if\" (got #{job["if"].inspect})"
    end
  end

  verify_gate_job = reusable_jobs["verify-gate"]
  if !verify_gate_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define a verify-gate job"
  else
    verify_gate_if = verify_gate_job["if"]
    if !verify_gate_job.key?("if") || !verify_gate_if.is_a?(String) || verify_gate_if.strip.empty?
      errors << "reusable-verify.yml (job verify-gate): must declare a job-level \"if\" condition using !cancelled() (got #{verify_gate_if.inspect})"
    elsif verify_gate_if.match?(/\balways\s*\(\s*\)/) || !verify_gate_if.match?(/!\s*cancelled\s*\(\s*\)/)
      errors << "reusable-verify.yml (job verify-gate): job-level \"if\" condition must use !cancelled() and must not use always() (got #{verify_gate_if.inspect})"
    end
  end

  strip_gradle_comments = lambda do |source|
    source.gsub(%r{"(?:\\.|[^"\\])*"|/\*.*?\*/|//[^\n]*}m) do |match|
      match.start_with?('"') ? match : (match.include?("\n") ? "\n" * match.count("\n") : " ")
    end
  end
  android_library_plugin_re = /\b(?:id\s*\(\s*"(?:linkpoint\.android-(?:compose-)?library(?:-robolectric)?|com\.android\.library)"\s*\)|alias\s*\(\s*libs\.plugins\.android\.library\s*\))/
  discovered_android_library_modules = []
  settings_path = File.join(repo_root, "settings.gradle.kts")
  if File.file?(settings_path)
    settings_text = strip_gradle_comments.call(File.read(settings_path, encoding: "UTF-8"))
    settings_text.scan(/\binclude\s*\(([^)]*)\)/m).each do |args_match|
      args_match[0].scan(/"(:[A-Za-z0-9_-]+)"/).each do |mod_match|
        mod = mod_match[0]
        next if discovered_android_library_modules.include?(mod)

        mod_dir = mod.delete_prefix(":")
        next if mod_dir == "build-logic"

        build_file = File.join(repo_root, mod_dir, "build.gradle.kts")
        next unless File.file?(build_file)

        build_text = strip_gradle_comments.call(File.read(build_file, encoding: "UTF-8"))
        if build_text.match?(android_library_plugin_re)
          discovered_android_library_modules << mod
        end
      end
    end
  end
  required_lib_compile_tasks = discovered_android_library_modules.flat_map { |mod| ["#{mod}:compileDebugKotlin", "#{mod}:compileDebugUnitTestKotlin"] }
  required_app_compile_tasks = %w[
    :app:compileDebugKotlin
    :app:compileDebugUnitTestKotlin
  ]

  lib_compile_debug_job = reusable_jobs["lib-compile-debug"]
  if !lib_compile_debug_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define a lib-compile-debug warm-up job"
  else
    lib_compile_needs = Array(lib_compile_debug_job["needs"])
    if lib_compile_needs != ["detect-changes"]
      errors << "reusable-verify.yml (job lib-compile-debug): needs must be [\"detect-changes\"] (got #{lib_compile_needs.inspect})"
    end
    lib_compile_if = lib_compile_debug_job["if"].to_s
    unless lib_compile_if.include?("needs.detect-changes.outputs.app == 'true'")
      errors << "reusable-verify.yml (job lib-compile-debug): \"if\" condition must gate on needs.detect-changes.outputs.app == 'true' (got #{lib_compile_if.inspect})"
    end
    lib_compile_steps = lib_compile_debug_job["steps"].is_a?(Array) ? lib_compile_debug_job["steps"] : []
    lib_compile_step = lib_compile_steps.find { |s| s.is_a?(Hash) && s["id"] == "lib-compile-debug" }
    if lib_compile_step.nil?
      errors << "reusable-verify.yml (job lib-compile-debug): must define a lib-compile-debug step"
    else
      lib_compile_run = lib_compile_step["run"].to_s
      required_lib_compile_tasks.each do |task|
        unless lib_compile_run.match?(/(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/)
          errors << "reusable-verify.yml (job lib-compile-debug): must run #{task}"
        end
      end
    end
    lib_compile_config_step = lib_compile_steps.find { |s| s.is_a?(Hash) && s["id"] == "restore-config-cache" }
    if lib_compile_config_step.is_a?(Hash) && lib_compile_config_step["with"].is_a?(Hash)
      lib_compile_task_sig = lib_compile_config_step["with"]["task-signature"].to_s
      required_lib_compile_tasks.each do |task|
        unless lib_compile_task_sig.match?(/(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/)
          errors << "reusable-verify.yml (job lib-compile-debug, step restore-config-cache): task-signature must include #{task}"
        end
      end
    end
  end

  app_compile_debug_job = reusable_jobs["app-compile-debug"]
  if !app_compile_debug_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define an app-compile-debug warm-up job"
  else
    app_compile_needs = Array(app_compile_debug_job["needs"])
    if app_compile_needs != ["detect-changes", "lib-compile-debug"]
      errors << "reusable-verify.yml (job app-compile-debug): needs must be [\"detect-changes\", \"lib-compile-debug\"] (got #{app_compile_needs.inspect})"
    end
    app_compile_if = app_compile_debug_job["if"].to_s
    unless app_compile_if.include?("needs.detect-changes.outputs.app == 'true'")
      errors << "reusable-verify.yml (job app-compile-debug): \"if\" condition must gate on needs.detect-changes.outputs.app == 'true' (got #{app_compile_if.inspect})"
    end
    app_compile_steps = app_compile_debug_job["steps"].is_a?(Array) ? app_compile_debug_job["steps"] : []
    app_compile_step = app_compile_steps.find { |s| s.is_a?(Hash) && s["id"] == "app-compile-debug" }
    if app_compile_step.nil?
      errors << "reusable-verify.yml (job app-compile-debug): must define an app-compile-debug step"
    else
      app_compile_run = app_compile_step["run"].to_s
      required_app_compile_tasks.each do |task|
        unless app_compile_run.match?(/(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/)
          errors << "reusable-verify.yml (job app-compile-debug): must run #{task}"
        end
      end
    end
    app_compile_config_step = app_compile_steps.find { |s| s.is_a?(Hash) && s["id"] == "restore-config-cache" }
    if app_compile_config_step.is_a?(Hash) && app_compile_config_step["with"].is_a?(Hash)
      app_compile_task_sig = app_compile_config_step["with"]["task-signature"].to_s
      required_app_compile_tasks.each do |task|
        unless app_compile_task_sig.match?(/(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/)
          errors << "reusable-verify.yml (job app-compile-debug, step restore-config-cache): task-signature must include #{task}"
        end
      end
    end
  end

  app_checks_job = reusable_jobs["app-checks"]
  if !app_checks_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define an app-checks job"
  else
    app_checks_needs = Array(app_checks_job["needs"])
    if app_checks_needs != ["detect-changes", "lib-compile-debug", "app-compile-debug"]
      errors << "reusable-verify.yml (job app-checks): needs must be [\"detect-changes\", \"lib-compile-debug\", \"app-compile-debug\"] (got #{app_checks_needs.inspect})"
    end
    app_checks_steps = app_checks_job["steps"].is_a?(Array) ? app_checks_job["steps"] : []
    app_checks_step = app_checks_steps.find { |s| s.is_a?(Hash) && s["id"] == "app-checks" }
    if app_checks_step.nil?
      errors << "reusable-verify.yml (job app-checks): must define an app-checks step"
    else
      app_checks_run = app_checks_step["run"].to_s
      unless app_checks_run.match?(/(?:^|\s)--continue(?:\s|$)/)
        errors << "reusable-verify.yml (job app-checks, step app-checks): must pass --continue so all test and guardrail tasks run before failing"
      end
    end
    save_config_idx = app_checks_steps.index { |s| s.is_a?(Hash) && s["name"] == "Save Gradle configuration cache (app-checks)" }
    warmup_idx = app_checks_steps.index { |s| s.is_a?(Hash) && s["id"] == "warmup-verification-dependencies" }
    if warmup_idx.nil?
      errors << "reusable-verify.yml (job app-checks): must define a warmup-verification-dependencies step to populate gradle-dependencies-v2-* with Roborazzi and Android Lint artifacts"
    else
      warmup_step = app_checks_steps[warmup_idx]
      warmup_if = warmup_step["if"].to_s
      unless warmup_if.include?("github.event_name != 'pull_request'")
        errors << "reusable-verify.yml (job app-checks, step warmup-verification-dependencies): if condition must gate on github.event_name != 'pull_request' (got #{warmup_if.inspect})"
      end
      if !save_config_idx.nil? && warmup_idx <= save_config_idx
        errors << "reusable-verify.yml (job app-checks, step warmup-verification-dependencies): must run after Save Gradle configuration cache (app-checks) to keep the app-checks config cache isolated"
      end
      warmup_run = warmup_step["run"].to_s
      unless warmup_run.match?(/(?:^|\s):app:resolveVerificationDependencies(?:\s|$)/)
        errors << "reusable-verify.yml (job app-checks, step warmup-verification-dependencies): must invoke :app:resolveVerificationDependencies"
      end
      unless warmup_run.match?(/(?:^|\s)--dependency-verification=strict(?:\s|$)/)
        errors << "reusable-verify.yml (job app-checks, step warmup-verification-dependencies): must pass --dependency-verification=strict"
      end
      unless warmup_run.match?(/(?:^|\s)--no-daemon(?:\s|$)/)
        errors << "reusable-verify.yml (job app-checks, step warmup-verification-dependencies): must pass --no-daemon"
      end
      unless warmup_run.match?(/(?:^|\s)--no-configuration-cache(?:\s|$)/) && warmup_run.include?("-Dorg.gradle.unsafe.isolated-projects=false")
        errors << "reusable-verify.yml (job app-checks, step warmup-verification-dependencies): must pass --no-configuration-cache and -Dorg.gradle.unsafe.isolated-projects=false"
      end
    end
  end

  lib_unit_tests_job = reusable_jobs["lib-unit-tests"]
  if !lib_unit_tests_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define a lib-unit-tests job"
  else
    lib_unit_needs = Array(lib_unit_tests_job["needs"])
    if lib_unit_needs != ["detect-changes", "lib-compile-debug"]
      errors << "reusable-verify.yml (job lib-unit-tests): needs must be [\"detect-changes\", \"lib-compile-debug\"] (got #{lib_unit_needs.inspect})"
    end
    lib_unit_if = lib_unit_tests_job["if"].to_s
    unless lib_unit_if.include?("needs.detect-changes.outputs.app == 'true'")
      errors << "reusable-verify.yml (job lib-unit-tests): \"if\" condition must gate on needs.detect-changes.outputs.app == 'true' (got #{lib_unit_if.inspect})"
    end
    lib_unit_strategy = lib_unit_tests_job["strategy"]
    lib_unit_matrix = lib_unit_strategy.is_a?(Hash) ? lib_unit_strategy["matrix"] : nil
    lib_unit_shards = lib_unit_matrix.is_a?(Hash) ? lib_unit_matrix["shard_index"] : nil
    unless lib_unit_strategy.is_a?(Hash) && lib_unit_strategy["fail-fast"] == false
      errors << "reusable-verify.yml (job lib-unit-tests): strategy.fail-fast must be false so all library unit test shards report failures"
    end
    if lib_unit_shards != [0, 1, 2]
      errors << "reusable-verify.yml (job lib-unit-tests): strategy.matrix.shard_index must be [0, 1, 2] (got #{lib_unit_shards.inspect})"
    end
    lib_unit_steps = lib_unit_tests_job["steps"].is_a?(Array) ? lib_unit_tests_job["steps"] : []
    lib_unit_step = lib_unit_steps.find { |s| s.is_a?(Hash) && s["id"] == "lib-unit-tests" }
    if lib_unit_step.nil?
      errors << "reusable-verify.yml (job lib-unit-tests): must define a lib-unit-tests step"
    else
      lib_unit_run = lib_unit_step["run"].to_s
      %w[
        :world:testDebugUnitTest
        :viewer-contracts:testDebugUnitTest
        :viewer-theme:testDebugUnitTest
        :viewer-host:testDebugUnitTest
        :feature-build-studio:testDebugUnitTest
        :feature-settings:testDebugUnitTest
        :viewer-data:testDebugUnitTest
        :media-audio:testDebugUnitTest
        :viewer-ui-components:testDebugUnitTest
        :viewer-ui-state:testDebugUnitTest
      ].each do |task|
        unless lib_unit_run.match?(/(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/)
          errors << "reusable-verify.yml (job lib-unit-tests, step lib-unit-tests): must run #{task}"
        end
      end
      unless lib_unit_run.include?("-Plinkpoint.maxConcurrentTestModules=2")
        errors << "reusable-verify.yml (job lib-unit-tests, step lib-unit-tests): must pass -Plinkpoint.maxConcurrentTestModules=2"
      end
      unless lib_unit_run.match?(/(?:^|\s)--continue(?:\s|$)/)
        errors << "reusable-verify.yml (job lib-unit-tests, step lib-unit-tests): must pass --continue"
      end
    end
  end

  app_benchmark_dex_job = reusable_jobs["app-benchmark-dex-check"]
  if !app_benchmark_dex_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define an app-benchmark-dex-check job"
  else
    dex_needs = Array(app_benchmark_dex_job["needs"])
    if dex_needs != ["detect-changes", "lib-compile-debug", "app-compile-debug"]
      errors << "reusable-verify.yml (job app-benchmark-dex-check): needs must be [\"detect-changes\", \"lib-compile-debug\", \"app-compile-debug\"] (got #{dex_needs.inspect})"
    end
    dex_if = app_benchmark_dex_job["if"].to_s
    unless dex_if.include?("needs.detect-changes.outputs.app == 'true'")
      errors << "reusable-verify.yml (job app-benchmark-dex-check): \"if\" condition must gate on needs.detect-changes.outputs.app == 'true' (got #{dex_if.inspect})"
    end
    dex_steps = app_benchmark_dex_job["steps"].is_a?(Array) ? app_benchmark_dex_job["steps"] : []
    dex_step = dex_steps.find { |s| s.is_a?(Hash) && s["id"] == "app-benchmark-dex-check" }
    if dex_step.nil?
      errors << "reusable-verify.yml (job app-benchmark-dex-check): must define an app-benchmark-dex-check step"
    else
      dex_run = dex_step["run"].to_s
      unless dex_run.match?(/(?:^|\s):app:mergeDexBenchmark(?:\s|$)/)
        errors << "reusable-verify.yml (job app-benchmark-dex-check, step app-benchmark-dex-check): must run :app:mergeDexBenchmark"
      end
      unless dex_run.match?(/(?:^|\s)--dependency-verification=strict(?:\s|$)/)
        errors << "reusable-verify.yml (job app-benchmark-dex-check, step app-benchmark-dex-check): must pass --dependency-verification=strict"
      end
    end
  end

  check_unit_test_timeout_parity = lambda do |job_name, step_name, job_cfg, steps, run_script|
    job_timeout = job_cfg["timeout-minutes"]
    timeout_match = run_script.match(/(?:^|\s)"?-Plinkpoint\.unitTestTimeoutMinutes=(\d+)"?(?:\s|$)/)
    if timeout_match.nil?
      errors << "reusable-verify.yml (job #{job_name}, step #{step_name}): must pass an explicit positive integer -Plinkpoint.unitTestTimeoutMinutes=<N>"
    else
      unit_timeout_minutes = timeout_match[1].to_i
      if unit_timeout_minutes <= 0
        errors << "reusable-verify.yml (job #{job_name}, step #{step_name}): -Plinkpoint.unitTestTimeoutMinutes must be positive (got #{unit_timeout_minutes})"
      elsif !job_timeout.is_a?(Integer) || job_timeout <= 0
        errors << "reusable-verify.yml (job #{job_name}): timeout-minutes must be a positive integer (got #{job_timeout.inspect})"
      elsif unit_timeout_minutes >= job_timeout
        errors << "reusable-verify.yml (job #{job_name}, step #{step_name}): -Plinkpoint.unitTestTimeoutMinutes=#{unit_timeout_minutes} must be strictly below job timeout-minutes (#{job_timeout})"
      end
    end
    restore_config_step = steps.find { |s| s.is_a?(Hash) && s["id"] == "restore-config-cache" }
    if restore_config_step.is_a?(Hash) && timeout_match
      restore_task_signature = (restore_config_step["with"].is_a?(Hash) ? restore_config_step["with"]["task-signature"] : nil).to_s
      expected_timeout_flag = "-Plinkpoint.unitTestTimeoutMinutes=#{timeout_match[1]}"
      unless restore_task_signature.include?(expected_timeout_flag)
        errors << "reusable-verify.yml (job #{job_name}, step restore-config-cache): task-signature must include #{expected_timeout_flag} to match step #{step_name}"
      end
    end
  end

  app_unit_tests_job = reusable_jobs["app-unit-tests"]
  if !app_unit_tests_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define an app-unit-tests job"
  else
    app_unit_needs = Array(app_unit_tests_job["needs"])
    if app_unit_needs != ["detect-changes", "lib-compile-debug", "app-compile-debug"]
      errors << "reusable-verify.yml (job app-unit-tests): needs must be [\"detect-changes\", \"lib-compile-debug\", \"app-compile-debug\"] (got #{app_unit_needs.inspect})"
    end
    app_unit_strategy = app_unit_tests_job["strategy"]
    app_unit_matrix = app_unit_strategy.is_a?(Hash) ? app_unit_strategy["matrix"] : nil
    app_unit_shards = app_unit_matrix.is_a?(Hash) ? app_unit_matrix["shard_index"] : nil
    unless app_unit_strategy.is_a?(Hash) && app_unit_strategy["fail-fast"] == false
      errors << "reusable-verify.yml (job app-unit-tests): strategy.fail-fast must be false so all unit test shards report failures"
    end
    if app_unit_shards != [0, 1, 2, 3]
      errors << "reusable-verify.yml (job app-unit-tests): strategy.matrix.shard_index must be [0, 1, 2, 3] (got #{app_unit_shards.inspect})"
    end
    app_unit_steps = app_unit_tests_job["steps"].is_a?(Array) ? app_unit_tests_job["steps"] : []
    app_unit_step = app_unit_steps.find { |s| s.is_a?(Hash) && s["id"] == "app-unit-tests" }
    if app_unit_step.nil?
      errors << "reusable-verify.yml (job app-unit-tests): must define an app-unit-tests step"
    else
      app_unit_run = app_unit_step["run"].to_s
      unless app_unit_run.match?(/(?:^|\s):app:testDebugUnitTest(?:\s|$)/)
        errors << "reusable-verify.yml (job app-unit-tests, step app-unit-tests): must run :app:testDebugUnitTest"
      end
      if app_unit_run.match?(/(?:^|\s):app:verifyRoborazziDebug(?:\s|$)/)
        errors << "reusable-verify.yml (job app-unit-tests, step app-unit-tests): must not run :app:verifyRoborazziDebug (isolated in app-roborazzi)"
      end
      unless app_unit_run.include?("-Plinkpoint.testShardIndex=") && app_unit_run.include?("-Plinkpoint.testShardCount=4")
        errors << "reusable-verify.yml (job app-unit-tests, step app-unit-tests): must pass -Plinkpoint.testShardIndex and -Plinkpoint.testShardCount=4"
      end
      unless app_unit_run.include?("-Plinkpoint.excludeRoborazzi=true")
        errors << "reusable-verify.yml (job app-unit-tests, step app-unit-tests): must pass -Plinkpoint.excludeRoborazzi=true"
      end
      unless app_unit_run.match?(/(?:^|\s)--continue(?:\s|$)/)
        errors << "reusable-verify.yml (job app-unit-tests, step app-unit-tests): must pass --continue"
      end
      check_unit_test_timeout_parity.call("app-unit-tests", "app-unit-tests", app_unit_tests_job, app_unit_steps, app_unit_run)
    end
  end

  app_roborazzi_job = reusable_jobs["app-roborazzi"]
  if !app_roborazzi_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define a dedicated parallel app-roborazzi job"
  else
    roborazzi_needs = Array(app_roborazzi_job["needs"])
    if roborazzi_needs != ["detect-changes", "lib-compile-debug", "app-compile-debug"]
      errors << "reusable-verify.yml (job app-roborazzi): needs must be [\"detect-changes\", \"lib-compile-debug\", \"app-compile-debug\"] (got #{roborazzi_needs.inspect})"
    end
    roborazzi_if = app_roborazzi_job["if"].to_s
    unless roborazzi_if.include?("needs.detect-changes.outputs.app == 'true'")
      errors << "reusable-verify.yml (job app-roborazzi): \"if\" condition must gate on needs.detect-changes.outputs.app == 'true' (got #{roborazzi_if.inspect})"
    end
    roborazzi_steps = app_roborazzi_job["steps"].is_a?(Array) ? app_roborazzi_job["steps"] : []
    roborazzi_step = roborazzi_steps.find { |s| s.is_a?(Hash) && s["id"] == "app-roborazzi" }
    if roborazzi_step.nil?
      errors << "reusable-verify.yml (job app-roborazzi): must define an app-roborazzi step"
    else
      roborazzi_run = roborazzi_step["run"].to_s
      unless roborazzi_run.match?(/(?:^|\s):app:verifyRoborazziDebug(?:\s|$)/)
        errors << "reusable-verify.yml (job app-roborazzi, step app-roborazzi): must run :app:verifyRoborazziDebug"
      end
      unless roborazzi_run.include?("-Plinkpoint.roborazziOnly=true")
        errors << "reusable-verify.yml (job app-roborazzi, step app-roborazzi): must pass -Plinkpoint.roborazziOnly=true"
      end
      unless roborazzi_run.match?(/(?:^|\s)--continue(?:\s|$)/)
        errors << "reusable-verify.yml (job app-roborazzi, step app-roborazzi): must pass --continue"
      end
      check_unit_test_timeout_parity.call("app-roborazzi", "app-roborazzi", app_roborazzi_job, roborazzi_steps, roborazzi_run)
    end
    roborazzi_upload_steps = roborazzi_steps.select do |s|
      s.is_a?(Hash) && s["uses"].to_s.start_with?("actions/upload-artifact@")
    end
    has_roborazzi_diff_upload = roborazzi_upload_steps.any? do |step|
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      upload_path = with_cfg["path"].to_s
      upload_if = step["if"].to_s
      upload_path.include?("app/build/outputs/roborazzi/**") &&
        upload_path.include?("app/build/reports/roborazzi/**") &&
        upload_if.include?("failure()")
    end
    unless has_roborazzi_diff_upload
      errors << "reusable-verify.yml (job app-roborazzi): must upload app/build/outputs/roborazzi/** and app/build/reports/roborazzi/** on failure()"
    end
  end

  app_lint_debug_job = reusable_jobs["app-lint-debug"]
  if !app_lint_debug_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define a parallel app-lint-debug job running :app:lintDebug"
  else
    lint_needs = Array(app_lint_debug_job["needs"])
    if lint_needs != ["detect-changes", "lib-compile-debug", "app-compile-debug"]
      errors << "reusable-verify.yml (job app-lint-debug): needs must be [\"detect-changes\", \"lib-compile-debug\", \"app-compile-debug\"] so debug lint runs in parallel independent of app-checks and app-unit-tests after debug compile warm-up passes (got #{lint_needs.inspect})"
    end
    lint_if = app_lint_debug_job["if"].to_s
    unless lint_if.include?("needs.detect-changes.outputs.app == 'true'")
      errors << "reusable-verify.yml (job app-lint-debug): \"if\" condition must gate on needs.detect-changes.outputs.app == 'true' (got #{lint_if.inspect})"
    end
    lint_steps = app_lint_debug_job["steps"].is_a?(Array) ? app_lint_debug_job["steps"] : []
    lint_gradle_step = lint_steps.find do |step|
      step.is_a?(Hash) && step["run"].to_s.match?(/(?:^|\s):app:lintDebug(?:\s|$)/)
    end
    if lint_gradle_step.nil?
      errors << "reusable-verify.yml (job app-lint-debug): must run :app:lintDebug"
    else
      lint_run = lint_gradle_step["run"].to_s
      %w[:viewer-contracts:lintDebug :world:lintDebug :viewer-data:lintDebug :media-audio:lintDebug :viewer-host:lintDebug :viewer-theme:lintDebug :viewer-ui-state:lintDebug :viewer-ui-components:lintDebug :viewer-host-ui:lintDebug :feature-build-studio:lintDebug :feature-settings:lintDebug :feature-inventory:lintDebug :feature-social:lintDebug :feature-world-tools:lintDebug].each do |lib_task|
        if lint_run.match?(/(?:^|\s)#{Regexp.escape(lib_task)}(?:\s|$)/)
          errors << "reusable-verify.yml (job app-lint-debug): library task #{lib_task} must run in lib-lint-debug, not app-lint-debug"
        end
      end
      unless lint_run.match?(/(?:^|\s)--continue(?:\s|$)/)
        errors << "reusable-verify.yml (job app-lint-debug): must pass --continue"
      end
    end
    lint_upload_steps = lint_steps.select do |s|
      s.is_a?(Hash) && s["uses"].to_s.start_with?("actions/upload-artifact@")
    end
    has_lint_report_upload = lint_upload_steps.any? do |step|
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      upload_path = with_cfg["path"].to_s
      upload_if = step["if"].to_s
      upload_path.include?("app/build/reports/lint-results-*.*") &&
        upload_if.include?("failure()")
    end
    unless has_lint_report_upload
      errors << "reusable-verify.yml (job app-lint-debug): must upload app/build/reports/lint-results-*.* reports on failure() so debug lint reports are collected even when lint fails"
    end
  end

  lib_lint_debug_job = reusable_jobs["lib-lint-debug"]
  if !lib_lint_debug_job.is_a?(Hash)
    errors << "reusable-verify.yml: must define a parallel lib-lint-debug job running library :lintDebug tasks"
  else
    lib_lint_needs = Array(lib_lint_debug_job["needs"])
    if lib_lint_needs != ["detect-changes", "lib-compile-debug"]
      errors << "reusable-verify.yml (job lib-lint-debug): needs must be [\"detect-changes\", \"lib-compile-debug\"] so library debug lint runs in parallel as soon as library debug compile warm-up passes (got #{lib_lint_needs.inspect})"
    end
    lib_lint_if = lib_lint_debug_job["if"].to_s
    unless lib_lint_if.include?("needs.detect-changes.outputs.app == 'true'")
      errors << "reusable-verify.yml (job lib-lint-debug): \"if\" condition must gate on needs.detect-changes.outputs.app == 'true' (got #{lib_lint_if.inspect})"
    end
    lib_lint_steps = lib_lint_debug_job["steps"].is_a?(Array) ? lib_lint_debug_job["steps"] : []
    lib_lint_gradle_step = lib_lint_steps.find do |step|
      step.is_a?(Hash) && step["run"].to_s.include?("./gradlew")
    end
    if lib_lint_gradle_step.nil?
      errors << "reusable-verify.yml (job lib-lint-debug): must run library :lintDebug tasks"
    else
      lib_lint_run = lib_lint_gradle_step["run"].to_s
      %w[:viewer-contracts:lintDebug :world:lintDebug :viewer-data:lintDebug :media-audio:lintDebug :viewer-host:lintDebug :viewer-theme:lintDebug :viewer-ui-state:lintDebug :viewer-ui-components:lintDebug :viewer-host-ui:lintDebug :feature-build-studio:lintDebug :feature-settings:lintDebug :feature-inventory:lintDebug :feature-social:lintDebug :feature-world-tools:lintDebug].each do |task|
        unless lib_lint_run.match?(/(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/)
          errors << "reusable-verify.yml (job lib-lint-debug): must run #{task}"
        end
      end
      if lib_lint_run.match?(/(?:^|\s):app:lintDebug(?:\s|$)/)
        errors << "reusable-verify.yml (job lib-lint-debug): must not run :app:lintDebug (belongs in app-lint-debug)"
      end
      unless lib_lint_run.match?(/(?:^|\s)--continue(?:\s|$)/)
        errors << "reusable-verify.yml (job lib-lint-debug): must pass --continue"
      end
    end
    lib_lint_upload_steps = lib_lint_steps.select do |s|
      s.is_a?(Hash) && s["uses"].to_s.start_with?("actions/upload-artifact@")
    end
    has_lib_lint_report_upload = lib_lint_upload_steps.any? do |step|
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      upload_path = with_cfg["path"].to_s
      upload_if = step["if"].to_s
      upload_path.include?("viewer-contracts/build/reports/lint-results-*.*") &&
        upload_path.include?("world/build/reports/lint-results-*.*") &&
        upload_path.include?("viewer-data/build/reports/lint-results-*.*") &&
        upload_path.include?("media-audio/build/reports/lint-results-*.*") &&
        upload_path.include?("viewer-host/build/reports/lint-results-*.*") &&
        upload_path.include?("viewer-theme/build/reports/lint-results-*.*") &&
        upload_path.include?("viewer-ui-state/build/reports/lint-results-*.*") &&
        upload_path.include?("viewer-ui-components/build/reports/lint-results-*.*") &&
        upload_path.include?("viewer-host-ui/build/reports/lint-results-*.*") &&
        upload_path.include?("feature-build-studio/build/reports/lint-results-*.*") &&
        upload_path.include?("feature-settings/build/reports/lint-results-*.*") &&
        upload_path.include?("feature-inventory/build/reports/lint-results-*.*") &&
        upload_path.include?("feature-social/build/reports/lint-results-*.*") &&
        upload_path.include?("feature-world-tools/build/reports/lint-results-*.*") &&
        upload_if.include?("failure()")
    end
    unless has_lib_lint_report_upload
      errors << "reusable-verify.yml (job lib-lint-debug): must upload library lint-results-*.* reports on failure() so library debug lint reports are collected even when lint fails"
    end
  end

  fast_wave_jobs = %w[
    ci-helper-tests
    core-and-mockgrid
    android-spotless
    lib-compile-debug
    app-compile-debug
    app-checks
    lib-unit-tests
    app-benchmark-dex-check
    app-unit-tests
    app-roborazzi
    app-lint-debug
    lib-lint-debug
  ]
  late_wave_jobs = %w[
    app-instrumentation
    app-macrobenchmark
    import-build-compile
    benchmarks
  ]
  late_wave_jobs.each do |late_job_id|
    late_job = reusable_jobs[late_job_id]
    if !late_job.is_a?(Hash)
      errors << "reusable-verify.yml: must define late-wave job #{late_job_id}"
      next
    end
    late_needs = Array(late_job["needs"]).map(&:to_s)
    late_if = late_job["if"].to_s
    fast_wave_jobs.each do |fast_job_id|
      unless late_needs.include?(fast_job_id)
        errors << "reusable-verify.yml (job #{late_job_id}): must include fast-wave job #{fast_job_id} in needs for fail-fast stage gating (got #{late_needs.inspect})"
      end
      expected_gate = "(needs.#{fast_job_id}.result == 'success' || needs.#{fast_job_id}.result == 'skipped')"
      unless late_if.include?(expected_gate)
        errors << "reusable-verify.yml (job #{late_job_id}): \"if\" condition must gate on #{expected_gate} (got #{late_if.inspect})"
      end
    end
  end

  stage1b_release_jobs = {
    "app-build" => %w[detect-changes],
    "app-lint-release" => %w[detect-changes app-compile-release],
    "lib-lint-release" => %w[detect-changes app-compile-release],
  }
  stage1b_release_jobs.each do |rel_job_id, expected_needs|
    rel_job = reusable_jobs[rel_job_id]
    if !rel_job.is_a?(Hash)
      errors << "reusable-verify.yml: must define Stage-1b release job #{rel_job_id}"
      next
    end
    rel_needs = Array(rel_job["needs"]).map(&:to_s)
    rel_if = rel_job["if"].to_s
    if rel_needs != expected_needs
      errors << "reusable-verify.yml (job #{rel_job_id}): must declare needs: #{expected_needs.inspect} to run in parallel with debug warm-up (got #{rel_needs.inspect})"
    end
    unless rel_if.include?("needs.detect-changes.result == 'success'")
      errors << "reusable-verify.yml (job #{rel_job_id}): \"if\" condition must gate on detect-changes success (got #{rel_if.inspect})"
    end
  end
end

ci_run_scripts = reusable_jobs.values.flat_map do |job|
  next [] unless job.is_a?(Hash) && job["steps"].is_a?(Array)

  job["steps"].map { |step| step.is_a?(Hash) ? step["run"].to_s : "" }
end.join("\n")

sdk_action_path = File.join(repo_root, ".github", "actions", "setup-android-sdk", "action.yml")
if !File.exist?(sdk_action_path)
  errors << ".github/actions/setup-android-sdk/action.yml: missing shared Android SDK setup composite action"
else
  sdk_action = YAML.safe_load(File.read(sdk_action_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  sdk_action_steps = sdk_action.is_a?(Hash) && sdk_action["runs"].is_a?(Hash) ? sdk_action["runs"]["steps"] : nil
  sdk_monolithic_cache_steps = (sdk_action_steps.is_a?(Array) ? sdk_action_steps : []).select do |s|
    s.is_a?(Hash) && s["uses"].to_s.start_with?("actions/cache@")
  end
  unless sdk_monolithic_cache_steps.empty?
    errors << ".github/actions/setup-android-sdk/action.yml: must split actions/cache into actions/cache/restore and main-only actions/cache/save"
  end
  [
    ["actions/cache/restore@", "actions/cache/restore"],
    ["actions/cache/save@", "actions/cache/save"],
  ].each do |uses_prefix, action_label|
    sdk_cache_steps = (sdk_action_steps.is_a?(Array) ? sdk_action_steps : []).select do |s|
      s.is_a?(Hash) && s["uses"].to_s.start_with?(uses_prefix)
    end
    if sdk_cache_steps.empty?
      errors << ".github/actions/setup-android-sdk/action.yml: missing #{action_label} step for Android SDK 37"
    else
      seen_sdk_cache_keys = []
      sdk_cache_steps.each_with_index do |step, idx|
        with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
        cache_key = with_cfg["key"].to_s.strip
        seen_sdk_cache_keys << cache_key
        unless expected_sdk_cache_keys.include?(cache_key)
          step_label = step["name"] || "step ##{idx + 1}"
          errors << ".github/actions/setup-android-sdk/action.yml (#{step_label.inspect}): Android SDK 37 cache key must be one of #{expected_sdk_cache_keys.inspect} (got #{cache_key.inspect})"
        end
      end
      missing_sdk_cache_keys = expected_sdk_cache_keys - seen_sdk_cache_keys
      unless missing_sdk_cache_keys.empty?
        errors << ".github/actions/setup-android-sdk/action.yml: missing expected Android SDK 37 cache key(s) #{missing_sdk_cache_keys.inspect}"
      end
    end
  end
  sdk_action_scripts = sdk_action_steps.is_a?(Array) ? sdk_action_steps.map { |s| s.is_a?(Hash) ? s["run"].to_s : "" }.join("\n") : ""
  ci_sdk_packages = sdk_action_scripts.scan(/platforms;android-[0-9.]+/).uniq
  if ci_sdk_packages.length != 1
    errors << ".github/actions/setup-android-sdk/action.yml: expected exactly one Android SDK platform package token, found #{ci_sdk_packages.inspect}"
  else
    expected_sdk_pkg = ci_sdk_packages.first
    [".githooks/pre-commit", "AGENTS.md", "docs/AUTO-PUBLISH.md", "docs/android-kotlin-README.md"].each do |rel_path|
      file_text = File.read(File.join(repo_root, rel_path), encoding: "UTF-8")
      unless file_text.include?(expected_sdk_pkg)
        errors << "#{rel_path}: must reference active CI Android SDK package #{expected_sdk_pkg.inspect}"
      end
      stale_pkgs = file_text.scan(/platforms;android-[0-9.]+/).uniq - [expected_sdk_pkg]
      unless stale_pkgs.empty?
        errors << "#{rel_path}: references stale Android SDK package(s) #{stale_pkgs.inspect} (expected #{expected_sdk_pkg.inspect})"
      end
    end
  end
end

required_ci_baseline_tasks = %w[
  :build-logic:test
  :wear-contract:test
  :core:test
  :core:settingsTest
  :core:compileBenchmarkTestKotlin
  :core:compileLiveTestKotlin
  :mockgrid:test
  :mockgrid:runOar
  :app:testNativeTexcomp
  :app:testNativeOcclusion
  :app:testNativeJ2k
  :app:testNativeVorbis
  :viewer-contracts:testDebugUnitTest
  :world:testDebugUnitTest
  :viewer-data:testDebugUnitTest
  :media-audio:testDebugUnitTest
  :viewer-host:testDebugUnitTest
  :viewer-theme:testDebugUnitTest
  :viewer-ui-state:testDebugUnitTest
  :viewer-ui-components:testDebugUnitTest
  :viewer-host-ui:testDebugUnitTest
  :feature-build-studio:testDebugUnitTest
  :feature-settings:testDebugUnitTest
  :feature-inventory:testDebugUnitTest
  :feature-social:testDebugUnitTest
  :feature-world-tools:testDebugUnitTest
  :app:verifyRoborazziDebug
  :app:compileDebugAndroidTestKotlin
  :app:checkDebugAarMetadata
  :viewer-contracts:lintDebug
  :world:lintDebug
  :viewer-data:lintDebug
  :media-audio:lintDebug
  :viewer-host:lintDebug
  :viewer-theme:lintDebug
  :viewer-ui-state:lintDebug
  :viewer-ui-components:lintDebug
  :viewer-host-ui:lintDebug
  :feature-build-studio:lintDebug
  :feature-settings:lintDebug
  :feature-inventory:lintDebug
  :feature-social:lintDebug
  :feature-world-tools:lintDebug
  :app:lintDebug
  :viewer-contracts:lintRelease
  :world:lintRelease
  :viewer-data:lintRelease
  :media-audio:lintRelease
  :viewer-host:lintRelease
  :viewer-theme:lintRelease
  :viewer-ui-state:lintRelease
  :viewer-ui-components:lintRelease
  :viewer-host-ui:lintRelease
  :feature-build-studio:lintRelease
  :feature-settings:lintRelease
  :feature-inventory:lintRelease
  :feature-social:lintRelease
  :feature-world-tools:lintRelease
  :app:lintRelease
]
required_ci_baseline_tasks.each do |task|
  unless ci_run_scripts.include?(task)
    errors << "reusable-verify.yml: expected active CI task #{task.inspect} not found in workflow steps"
  end
end

active_verification_job_ids = %w[
  core-and-mockgrid
  app-checks
  lib-unit-tests
  app-benchmark-dex-check
  app-roborazzi
  app-lint-debug
  lib-lint-debug
  app-lint-release
  lib-lint-release
]
dynamic_ci_tasks = active_verification_job_ids.flat_map do |job_id|
  job = reusable_jobs[job_id]
  next [] unless job.is_a?(Hash) && job["steps"].is_a?(Array)

  job["steps"].flat_map do |step|
    next [] unless step.is_a?(Hash)

    run_script = step["run"].to_s
    next [] if run_script.empty? || run_script.include?("--dry-run") || run_script.include?("-Dorg.gradle.unsafe.isolated-projects=true") || step["id"] == "warmup-verification-dependencies"

    run_script.gsub(/\\\r?\n/, " ").scan(/(?:^|[\s(])(:[A-Za-z0-9_-]+:[A-Za-z0-9_-]+)\b/).flatten
  end
end.uniq

required_ci_tasks = (required_ci_baseline_tasks + dynamic_ci_tasks).uniq

required_wear_local_tasks = %w[
  :wear:testDebugUnitTest
  :wear:checkDebugAarMetadata
  :wear:checkReleaseAarMetadata
  :wear:lintDebug
  :wear:lintRelease
]

required_local_checks = [
  "python3 tools/ci/run_helper_tests.py"
]

[".githooks/pre-commit", "AGENTS.md", "docs/AUTO-PUBLISH.md"].each do |rel_path|
  file_text = File.read(File.join(repo_root, rel_path), encoding: "UTF-8")
  required_ci_tasks.each do |task|
    unless file_text.include?(task)
      errors << "#{rel_path}: missing required CI task #{task.inspect}"
    end
  end
end

compiled_debug_modules = %w[lib-compile-debug app-compile-debug].flat_map do |job_id|
  compile_job = reusable_jobs[job_id]
  next [] unless compile_job.is_a?(Hash) && compile_job["steps"].is_a?(Array)

  compile_job["steps"].flat_map do |step|
    next [] unless step.is_a?(Hash)

    run_script = step["run"].to_s
    next [] if run_script.empty? || run_script.include?("--dry-run")

    run_script.gsub(/\\\r?\n/, " ").scan(/(?:^|[\s(])(:[A-Za-z0-9_-]+):compileDebugKotlin\b/).flatten
  end
end.uniq
unless compiled_debug_modules.empty?
  auto_publish_compile_text = File.read(File.join(repo_root, "docs", "AUTO-PUBLISH.md"), encoding: "UTF-8")
  compiled_debug_modules.each do |mod|
    unless auto_publish_compile_text.include?("`#{mod}`")
      errors << "docs/AUTO-PUBLISH.md: missing active debug compile warm-up module #{mod.inspect}"
    end
  end
end

[".githooks/pre-commit", "AGENTS.md"].each do |rel_path|
  file_text = File.read(File.join(repo_root, rel_path), encoding: "UTF-8")
  required_wear_local_tasks.each do |task|
    unless file_text.include?(task)
      errors << "#{rel_path}: missing required Wear local task #{task.inspect}"
    end
  end
  required_local_checks.each do |check|
    unless file_text.include?(check)
      errors << "#{rel_path}: missing required local check #{check.inspect}"
    end
  end
  if file_text.include?("platforms;android-37.2")
    errors << "#{rel_path}: must not reference stale SDK package \"platforms;android-37.2\""
  end
  if file_text.include?("app/lint-baseline.xml")
    errors << "#{rel_path}: must not reference deleted \"app/lint-baseline.xml\""
  end
end

pre_commit_text = File.read(File.join(repo_root, ".githooks", "pre-commit"), encoding: "UTF-8")
unless pre_commit_text.include?("tools/ci/detect_ci_changes.py --check-precommit-roborazzi")
  errors << ".githooks/pre-commit: must delegate Roborazzi path triggering to tools/ci/detect_ci_changes.py --check-precommit-roborazzi"
end

detect_ci_changes_path = File.join(repo_root, "tools", "ci", "detect_ci_changes.py")
if File.exist?(detect_ci_changes_path)
  require "open3"
  py_probe = <<~PY
    import importlib.util, json, re, sys
    spec = importlib.util.spec_from_file_location("detect_ci_changes", sys.argv[1])
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    non_lib = {"app/", "materials/"}
    expected = []
    for m in re.finditer(r"(?<=[(|])([a-z0-9-]+/)(?=[|)])", mod.APP_TEST_AND_LINT_RE.pattern):
        p = m.group(1)
        if p not in non_lib and p not in expected:
            expected.append(p)
    missing = [p for p in expected if not mod.needs_precommit_roborazzi([f"{p}src/main/kotlin/Example.kt"])]
    print(json.dumps({"expected": expected, "missing": missing}))
  PY
  probe_out, probe_err, probe_status = Open3.capture3("python3", "-c", py_probe, detect_ci_changes_path)
  if !probe_status.success?
    errors << "tools/ci/detect_ci_changes.py: failed to verify pre-commit Roborazzi library module parity: #{probe_err.strip}"
  else
    probe_data = JSON.parse(probe_out)
    expected_roborazzi_modules = probe_data["expected"] || []
    missing_roborazzi_modules = probe_data["missing"] || []
    unless missing_roborazzi_modules.empty?
      errors << "tools/ci/detect_ci_changes.py: needs_precommit_roborazzi does not trigger for APP_TEST_AND_LINT_RE library module(s) #{missing_roborazzi_modules.inspect}"
    end
    agents_roborazzi_text = File.read(File.join(repo_root, "AGENTS.md"), encoding: "UTF-8")
    expected_roborazzi_modules.each do |prefix|
      unless agents_roborazzi_text.include?("`#{prefix}`")
        errors << "AGENTS.md: must document pre-commit Roborazzi trigger path #{prefix.inspect}"
      end
    end
  end
end

agents_md_text = File.read(File.join(repo_root, "AGENTS.md"), encoding: "UTF-8")
unless agents_md_text.include?("app-lint-debug") && agents_md_text.include?(":app:lintDebug") && agents_md_text.include?("--continue")
  errors << "AGENTS.md: must document that app-tests passes --continue and app-lint-debug runs :app:lintDebug independently of unit test failures"
end
unless agents_md_text.include?(":app:recordRoborazziDebug")
  errors << "AGENTS.md: must document :app:recordRoborazziDebug for regenerating approved Roborazzi snapshot baselines"
else
  record_roborazzi_cmds = agents_md_text.scan(/`([^`]*:app:recordRoborazziDebug[^`]*)`/).flatten
  if record_roborazzi_cmds.empty? || record_roborazzi_cmds.any? { |cmd| !cmd.include?("-Plinkpoint.roborazziOnly=true") }
    errors << "AGENTS.md: :app:recordRoborazziDebug command must include -Plinkpoint.roborazziOnly=true"
  end
end

required_full_ci_tasks = required_ci_tasks + required_wear_local_tasks + %w[
  :wear:assembleRelease
  :macrobenchmark:assembleBenchmark
]
agents_unfolded = agents_md_text.gsub(/\\\r?\n/, " ")
full_ci_section = agents_unfolded[/^[ \t]*-[ \t]+Full CI check suite\b.*?(?=^- |^#|\z)/m]
full_ci_cmd_matches = if full_ci_section
                        matches = full_ci_section.scan(/```[^\n]*\n(.*?\.\/gradlew\b.*?)```/m).flatten
                        matches.concat(full_ci_section.scan(/`([^`]*\.\/gradlew\b[^`]*)`/).flatten)
                        if matches.empty?
                          matches = full_ci_section.lines.map(&:strip).select { |line| line.match?(/\.\/gradlew\b/) }
                        end
                        matches
                      else
                        []
                      end
if full_ci_cmd_matches.empty?
  errors << "AGENTS.md: missing Full CI check suite ./gradlew command"
else
  full_ci_block = full_ci_cmd_matches.join(" ")
  required_full_ci_tasks.each do |task|
    task_re = /(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/
    unless full_ci_block.match?(task_re)
      errors << "AGENTS.md: Full CI check suite command must include #{task}"
    end
  end
end

benchmarks_job = reusable_jobs["benchmarks"]
if benchmarks_job.is_a?(Hash) && benchmarks_job["steps"].is_a?(Array)
  benchmark_steps = benchmarks_job["steps"]
  run_benchmarks_step = benchmark_steps.find { |s| s.is_a?(Hash) && s["id"] == "run-benchmarks" }
  compare_benchmarks_step = benchmark_steps.find { |s| s.is_a?(Hash) && s["id"] == "compare-benchmarks" }

  ci_benchmark_tasks = if run_benchmarks_step && run_benchmarks_step["run"].is_a?(String)
                         run_benchmarks_step["run"].gsub(/\\\r?\n/, " ").scan(/:[A-Za-z0-9_-]+:benchmarkTest\b/).uniq
                       else
                         []
                       end
  ci_benchmark_results_dirs = if compare_benchmarks_step && compare_benchmarks_step["run"].is_a?(String)
                                compare_benchmarks_step["run"].gsub(/\\\r?\n/, " ").scan(/--results-dir\s+([^\s\x27"]+)/).flatten.uniq
                              else
                                []
                              end

  if ci_benchmark_tasks.empty?
    errors << "reusable-verify.yml (job benchmarks): unable to extract :*:benchmarkTest tasks from run-benchmarks step"
  end
  if ci_benchmark_results_dirs.empty?
    errors << "reusable-verify.yml (job benchmarks): unable to extract --results-dir paths from compare-benchmarks step"
  end

  benchmark_section = agents_unfolded[/^[ \t]*-[ \t]+JVM benchmark\b.*?(?=^[ \t]{2}- |^- |^#|\z)/m]
  benchmark_cmd_matches = if benchmark_section
                            matches = benchmark_section.scan(/```[^\n]*\n(.*?)```/m).flatten
                            matches.concat(benchmark_section.scan(/`([^`]+)`/).flatten)
                            matches
                          else
                            []
                          end
  benchmark_gradle_cmds = benchmark_cmd_matches.select { |cmd| cmd.match?(/\.\/gradlew\b/) && cmd.include?(":benchmarkTest") }
  benchmark_report_cmds = benchmark_cmd_matches.select { |cmd| cmd.include?("report_benchmarks.py") && cmd.include?("--results-dir") }

  if benchmark_gradle_cmds.empty?
    errors << "AGENTS.md: missing JVM benchmark ./gradlew command"
  else
    benchmark_gradle_block = benchmark_gradle_cmds.join(" ")
    ci_benchmark_tasks.each do |task|
      task_re = /(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/
      unless benchmark_gradle_block.match?(task_re)
        errors << "AGENTS.md: JVM benchmark command must include #{task}"
      end
    end
  end

  if benchmark_report_cmds.empty?
    errors << "AGENTS.md: missing JVM benchmark report_benchmarks.py --results-dir command"
  else
    benchmark_report_block = benchmark_report_cmds.join(" ")
    ci_benchmark_results_dirs.each do |results_dir|
      dir_re = /--results-dir\s+#{Regexp.escape(results_dir)}(?:\s|$)/
      unless benchmark_report_block.match?(dir_re)
        errors << "AGENTS.md: JVM benchmark command must include --results-dir #{results_dir}"
      end
    end
  end
end

wrapper_props_path = File.join(repo_root, "gradle", "wrapper", "gradle-wrapper.properties")
if File.file?(wrapper_props_path)
  wrapper_props_text = File.read(wrapper_props_path, encoding: "UTF-8")
  dist_url_line = wrapper_props_text.lines.find { |line| line.strip.start_with?("distributionUrl=") }
  pinned_gradle_version = dist_url_line && dist_url_line[/gradle-(\d+\.\d+(?:\.\d+)?)-(?:bin|all)\.zip/, 1]
  if pinned_gradle_version.nil? || pinned_gradle_version.empty?
    errors << "gradle/wrapper/gradle-wrapper.properties: unable to parse pinned Gradle version from distributionUrl"
  else
    expected_gradle_label = "Gradle #{pinned_gradle_version}"
    unless agents_md_text.match?(/\bGradle\s+#{Regexp.escape(pinned_gradle_version)}\b/)
      errors << "AGENTS.md: must document pinned Gradle wrapper version #{expected_gradle_label.inspect}"
    end
    stale_gradle_versions = agents_md_text.scan(/\bGradle\s+(\d+\.\d+(?:\.\d+)?)\b/).flatten.uniq - [pinned_gradle_version]
    unless stale_gradle_versions.empty?
      stale_labels = stale_gradle_versions.map { |v| "Gradle #{v}" }
      errors << "AGENTS.md: references stale Gradle version(s) #{stale_labels.inspect} (expected #{expected_gradle_label.inspect})"
    end
  end
end

pre_commit_text = File.read(File.join(repo_root, ".githooks", "pre-commit"), encoding: "UTF-8")
pre_commit_uncommented = pre_commit_text.lines.reject { |line| line.lstrip.start_with?("#") }.join
if pre_commit_uncommented.match?(/\bgrep\b[^\n#]*(?:\s-[A-Za-z]*P[A-Za-z]*\b|\s--perl-regexp\b)/)
  errors << ".githooks/pre-commit: must not use non-portable GNU grep -P / --perl-regexp flags"
end
pre_commit_record_lines = pre_commit_uncommented.lines.select { |line| line.include?(":app:recordRoborazziDebug") }
if pre_commit_record_lines.empty? || pre_commit_record_lines.any? { |line| !line.include?("-Plinkpoint.roborazziOnly=true") }
  errors << ".githooks/pre-commit: :app:recordRoborazziDebug hint must include -Plinkpoint.roborazziOnly=true"
end

required_common_verification_tasks = %w[
  :build-logic:compileKotlin
  :build-logic:compileTestKotlin
  :wear-contract:compileTestKotlin
  :core:compileTestKotlin
  :core:compileBenchmarkTestKotlin
  :core:compileLiveTestKotlin
  :mockgrid:compileTestKotlin
  resolveVerificationDependencies
  :viewer-contracts:compileDebugUnitTestKotlin
  :viewer-contracts:compileReleaseKotlin
  :world:compileDebugUnitTestKotlin
  :world:compileDebugTestFixturesKotlin
  :world:compileReleaseKotlin
  :viewer-data:compileDebugUnitTestKotlin
  :viewer-data:compileReleaseKotlin
  :media-audio:compileDebugUnitTestKotlin
  :media-audio:compileReleaseKotlin
  :viewer-host:compileDebugUnitTestKotlin
  :viewer-host:compileReleaseKotlin
  :viewer-theme:compileDebugUnitTestKotlin
  :viewer-theme:compileReleaseKotlin
  :viewer-ui-state:compileDebugUnitTestKotlin
  :viewer-ui-state:compileDebugTestFixturesKotlin
  :viewer-ui-components:compileDebugUnitTestKotlin
  :viewer-host-ui:compileDebugUnitTestKotlin
  :feature-build-studio:compileDebugUnitTestKotlin
  :feature-settings:compileDebugUnitTestKotlin
  :feature-inventory:compileDebugUnitTestKotlin
  :feature-social:compileDebugUnitTestKotlin
  :feature-world-tools:compileDebugUnitTestKotlin
  :viewer-ui-state:compileReleaseKotlin
  :viewer-ui-components:compileReleaseKotlin
  :viewer-host-ui:compileReleaseKotlin
  :feature-build-studio:compileReleaseKotlin
  :feature-settings:compileReleaseKotlin
  :feature-inventory:compileReleaseKotlin
  :feature-social:compileReleaseKotlin
  :feature-world-tools:compileReleaseKotlin
  :app:checkDebugAarMetadata
  :app:checkReleaseAarMetadata
  :app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin
  :app:compileReleaseKotlin
  :wear:checkDebugAarMetadata
  :wear:checkReleaseAarMetadata
  :wear:compileDebugUnitTestKotlin
  :wear:compileReleaseKotlin
  :macrobenchmark:compileBenchmarkKotlin
]
required_write_verification_tasks = [":core:compileSettingsTestKotlin"] + required_common_verification_tasks
required_strict_verification_tasks = [":core:settingsTest"] + required_common_verification_tasks

require "shellwords"
gradle_flags_with_value = %w[
  --write-verification-metadata
  --dependency-verification
  --exclude-task
  -x
  --max-workers
  --project-dir
  -p
  --build-file
  -b
  --settings-file
  -c
  --init-script
  -I
  --gradle-user-home
  -g
  --args
  --tests
  --console
  --warning-mode
  --configuration-cache-problems
  --priority
  --include-build
  -D
  -P
  --system-prop
  --project-prop
]
extract_gradle_verification_tasks = lambda do |cmd|
  tokens = begin
    Shellwords.split(cmd)
  rescue ArgumentError
    cmd.split(/\s+/)
  end
  gradlew_idx = tokens.index { |tok| tok == "./gradlew" || tok.end_with?("/gradlew") }
  return [] unless gradlew_idx

  tasks = []
  skip_next = false
  tokens[(gradlew_idx + 1)..].each do |tok|
    if skip_next
      skip_next = false
      next
    end
    break if tok.match?(/\A(?:&&|\|\||;|\||[0-9]*>[>&]?|>>|<)\z/)

    if gradle_flags_with_value.include?(tok)
      skip_next = true
      next
    end
    next if tok.start_with?("-")

    tasks << tok
  end
  tasks.uniq
end

doc_write_verification_task_sets = {}
["AGENTS.md", "docs/AUTO-PUBLISH.md"].each do |rel_path|
  file_text = File.read(File.join(repo_root, rel_path), encoding: "UTF-8")
  unfolded = file_text.gsub(/\\\r?\n/, " ")
  write_cmd_matches = unfolded.scan(/`([^`]*\.\/gradlew\b[^`]*--write-verification-metadata[^`]*)`/).flatten
  if write_cmd_matches.empty?
    write_cmd_matches = unfolded.lines.map(&:strip).select do |line|
      line.match?(/\.\/gradlew\b/) && line.include?("--write-verification-metadata")
    end
  end
  if write_cmd_matches.empty?
    errors << "#{rel_path}: missing local ./gradlew --write-verification-metadata command"
  else
    doc_write_verification_task_sets[rel_path] = write_cmd_matches.map do |cmd|
      extract_gradle_verification_tasks.call(cmd)
    end
    settings_test_re = /(?:^|\s):core:settingsTest(?:\s|$)/
    if write_cmd_matches.any? { |cmd| cmd.match?(settings_test_re) }
      errors << "#{rel_path}: local --write-verification-metadata command must use :core:compileSettingsTestKotlin instead of :core:settingsTest"
    end
    if write_cmd_matches.any? { |cmd| !cmd.match?(/(?:^|\s)--no-build-cache(?:\s|$)/) }
      errors << "#{rel_path}: local --write-verification-metadata command must pass --no-build-cache"
    end
    required_write_verification_tasks.each do |task|
      task_re = /(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/
      if write_cmd_matches.any? { |cmd| !cmd.match?(task_re) }
        errors << "#{rel_path}: local --write-verification-metadata command must include #{task}"
      end
    end
  end
end

agents_text = File.read(File.join(repo_root, "AGENTS.md"), encoding: "UTF-8")
unless agents_text.match?(/(?:^|\s|`):app:pixel6Api34AtdDebugAndroidTest(?:\s|`|$)/)
  errors << "AGENTS.md: must document local :app:pixel6Api34AtdDebugAndroidTest instrumentation command"
end

auto_publish_text = File.read(File.join(repo_root, "docs", "AUTO-PUBLISH.md"), encoding: "UTF-8")
if auto_publish_text.include?("setup-gradle@v5")
  errors << "docs/AUTO-PUBLISH.md: must not reference stale \"setup-gradle@v5\""
end

# 5. Validate .github/workflows/publish.yml gates the build job before exposing signing secrets
#    and keeps release artifact upload/download names deterministic and aligned
publish_path = File.join(repo_root, ".github", "workflows", "publish.yml")
publish_wf = YAML.safe_load(File.read(publish_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
publish_triggers = if publish_wf.is_a?(Hash)
                     publish_wf.key?("on") ? publish_wf["on"] : publish_wf[true]
                   end
publish_trigger_names = case publish_triggers
                        when Hash then publish_triggers.keys.map(&:to_s)
                        when Array then publish_triggers.map(&:to_s)
                        when String, Symbol then [publish_triggers.to_s]
                        else []
                        end
unless publish_trigger_names.include?("push")
  stale_publish_push_patterns = [
    /every\s+(?:code\s+)?push\s+to\s+`?main`?/i,
    /code\s+pushes\s+to\s+`?main`?\s+are\s+verified\s+and\s+published/i,
    /push(?:es)?\s+to\s+`?main`?\s+(?:trigger|triggers)\s+`?(?:\.github\/workflows\/)?publish\.yml`?/i
  ]
  ["AGENTS.md", "docs/AUTO-PUBLISH.md", "README.md"].each do |rel_path|
    doc_path = File.join(repo_root, rel_path)
    if !File.exist?(doc_path)
      errors << "#{rel_path}: required documentation file is missing"
      next
    end
    normalized_text = File.read(doc_path, encoding: "UTF-8").gsub(/\s+/, " ")
    if stale_publish_push_patterns.any? { |pat| normalized_text.match?(pat) }
      errors << "#{rel_path}: claims push-triggered publishing to main, but .github/workflows/publish.yml has no push trigger (triggers: #{publish_trigger_names.inspect})"
    end
  end
end
verify_job = publish_wf.is_a?(Hash) ? (publish_wf["jobs"] || {})["verify"] : nil
verify_conc_group = nil
if !verify_job.is_a?(Hash)
  errors << "publish.yml: missing verify job"
else
  verify_conc = verify_job["concurrency"]
  verify_conc_group = verify_conc.is_a?(Hash) ? verify_conc["group"] : nil
  unless verify_conc_group.is_a?(String) && !verify_conc_group.strip.empty?
    errors << "publish.yml (job verify): must set a non-empty concurrency.group"
  end
end

publish_jobs = publish_wf.is_a?(Hash) && publish_wf["jobs"].is_a?(Hash) ? publish_wf["jobs"] : {}
build_conc_groups = {}
release_upload_names = []
%w[build build-wear].each do |job_id|
  job = publish_jobs[job_id]
  if !job.is_a?(Hash)
    errors << "publish.yml: missing #{job_id} job"
    next
  end

  job_conc = job["concurrency"]
  job_conc_group = job_conc.is_a?(Hash) ? job_conc["group"] : nil
  unless job_conc_group.is_a?(String) && !job_conc_group.strip.empty?
    errors << "publish.yml (job #{job_id}): must set a non-empty concurrency.group"
  else
    build_conc_groups[job_id] = job_conc_group.strip
  end
  unless job_conc.is_a?(Hash) && job_conc["cancel-in-progress"] == false
    errors << "publish.yml (job #{job_id}): must set concurrency.cancel-in-progress: false"
  end
  if verify_conc_group.is_a?(String) && !verify_conc_group.strip.empty? &&
     job_conc_group.is_a?(String) && !job_conc_group.strip.empty? &&
     verify_conc_group.strip == job_conc_group.strip
    errors << "publish.yml: jobs verify and #{job_id} must use distinct concurrency.group values (both use #{job_conc_group.strip.inspect})"
  end

  raw_needs = job["needs"]
  needs_list = case raw_needs
               when Array then raw_needs.map(&:to_s)
               when String then [raw_needs]
               else []
               end
  unless needs_list.include?("verify")
    errors << "publish.yml (job #{job_id}): must declare needs: [verify] (got #{raw_needs.inspect})"
  end

  job_if = job["if"].to_s.strip
  unless job_if == "github.ref == 'refs/heads/main'"
    errors << "publish.yml (job #{job_id}): must guard with if: github.ref == 'refs/heads/main' (got #{job["if"].inspect})"
  end

  raw_env = job["environment"]
  env_name = raw_env.is_a?(Hash) ? raw_env["name"].to_s.strip : raw_env.to_s.strip
  unless env_name == "production-release"
    errors << "publish.yml (job #{job_id}): must target environment: production-release (got #{raw_env.inspect})"
  end

  job_perms = job["permissions"]
  unless job_perms.is_a?(Hash) && job_perms == { "contents" => "read" }
    errors << "publish.yml (job #{job_id}): permissions must be strictly {contents: read} (got #{job_perms.inspect})"
  end

  job_outputs = job["outputs"]
  if job_outputs.is_a?(Hash) && !job_outputs.empty?
    errors << "publish.yml (job #{job_id}): must not export job outputs (found #{job_outputs.keys.map(&:to_s).sort.inspect}; secret-bearing job outputs risk GitHub Actions masking and must be derived deterministically in jobs.release)"
  elsif !job_outputs.nil? && !job_outputs.is_a?(Hash)
    errors << "publish.yml (job #{job_id}): must not define outputs (got #{job_outputs.inspect})"
  end

  job_steps = job["steps"].is_a?(Array) ? job["steps"] : []
  release_upload_steps = job_steps.each_with_index.select do |step, _idx|
    step.is_a?(Hash) &&
      step["uses"].to_s.start_with?("actions/upload-artifact@") &&
      !step["if"].to_s.include?("failure()")
  end
  if release_upload_steps.empty?
    errors << "publish.yml (job #{job_id}): missing release actions/upload-artifact step"
  else
    release_upload_steps.each do |step, idx|
      step_label = step["name"] || "step ##{idx + 1}"
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      upload_name = with_cfg["name"].to_s.strip
      if upload_name.empty?
        errors << "publish.yml (job #{job_id}, #{step_label.inspect}): release actions/upload-artifact must specify a non-empty name"
      else
        release_upload_names << upload_name
        preceding_steps = job_steps[0...idx]
        encoded_in_output = upload_name.scan(/\$\{\{\s*steps\.([A-Za-z0-9_-]+)\.outputs\.([A-Za-z0-9_-]+)\s*\}\}/).any? do |step_id, output_key|
          step_output_encodes_run_attempt.call(preceding_steps, step_id, output_key)
        end
        if upload_name.include?("github.run_attempt") || encoded_in_output
          errors << "publish.yml (job #{job_id}, #{step_label.inspect}): release actions/upload-artifact name must not include github.run_attempt (got #{upload_name.inspect}); use a run-scoped name with overwrite: true so Re-run failed jobs can download the artifact from attempt 1"
        end
      end

      overwrite = with_cfg["overwrite"]
      unless overwrite == true || overwrite.to_s.strip.downcase == "true"
        errors << "publish.yml (job #{job_id}, #{step_label.inspect}): release actions/upload-artifact must set overwrite: true so full workflow reruns replace the cross-job artifact cleanly"
      end
    end
  end
end

if build_conc_groups["build"] && build_conc_groups["build-wear"] &&
   build_conc_groups["build"] == build_conc_groups["build-wear"]
  errors << "publish.yml: jobs build and build-wear must use distinct concurrency.group values (both use #{build_conc_groups["build"].inspect})"
end

release_job = publish_jobs["release"]
if !release_job.is_a?(Hash)
  errors << "publish.yml: missing release job"
else
  raw_release_needs = release_job["needs"]
  release_needs_list = case raw_release_needs
                       when Array then raw_release_needs.map(&:to_s)
                       when String then [raw_release_needs]
                       else []
                       end
  %w[verify build build-wear].each do |required_need|
    unless release_needs_list.include?(required_need)
      errors << "publish.yml (job release): must declare needs including #{required_need} (got #{raw_release_needs.inspect})"
    end
  end

  if release_job.key?("environment")
    errors << "publish.yml (job release): must not declare environment (got #{release_job["environment"].inspect}); keep release secret-free outside production-release"
  end

  check_release_secrets = lambda do |node, path_label|
    case node
    when Hash
      node.each do |k, v|
        check_release_secrets.call(v, "#{path_label}.#{k}")
      end
    when Array
      node.each_with_index do |item, idx|
        check_release_secrets.call(item, "#{path_label}[#{idx}]")
      end
    when String
      if node.match?(/\bsecrets\s*(?:\.|\[)/)
        errors << "publish.yml (job release, #{path_label}): must not reference secrets.*"
      end
    end
  end
  check_release_secrets.call(release_job, "release")

  forbidden_output_refs = %w[needs.build.outputs. needs.build-wear.outputs.]
  forbidden_output_refs.each do |ref|
    if release_job["if"].to_s.include?(ref)
      errors << "publish.yml (job release): if must not reference #{ref} (got #{release_job["if"].inspect})"
    end
    if release_job["env"].is_a?(Hash)
      release_job["env"].each do |env_key, env_val|
        if env_val.to_s.include?(ref)
          errors << "publish.yml (job release, env.#{env_key}): must not reference #{ref} (got #{env_val.inspect})"
        end
      end
    end
  end

  release_steps = release_job["steps"].is_a?(Array) ? release_job["steps"] : []
  release_steps.each_with_index do |step, idx|
    next unless step.is_a?(Hash)

    step_label = step["name"] || "step ##{idx + 1}"
    forbidden_output_refs.each do |ref|
      if step["if"].to_s.include?(ref)
        errors << "publish.yml (job release, #{step_label.inspect}): if must not reference #{ref} (got #{step["if"].inspect})"
      end
      if step["run"].to_s.include?(ref)
        errors << "publish.yml (job release, #{step_label.inspect}): run must not reference #{ref}"
      end
      if step["env"].is_a?(Hash)
        step["env"].each do |env_key, env_val|
          if env_val.to_s.include?(ref)
            errors << "publish.yml (job release, #{step_label.inspect}, env.#{env_key}): must not reference #{ref} (got #{env_val.inspect})"
          end
        end
      end
      if step["with"].is_a?(Hash)
        step["with"].each do |with_key, with_val|
          if with_val.to_s.include?(ref)
            errors << "publish.yml (job release, #{step_label.inspect}, with.#{with_key}): must not reference #{ref} (got #{with_val.inspect})"
          end
        end
      end
    end
  end

  download_steps = release_steps.each_with_index.select do |step, _idx|
    step.is_a?(Hash) && step["uses"].to_s.start_with?("actions/download-artifact@")
  end
  release_download_names = []
  if download_steps.empty?
    errors << "publish.yml (job release): missing actions/download-artifact step"
  else
    download_steps.each do |step, idx|
      step_label = step["name"] || "step ##{idx + 1}"
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      download_name = with_cfg["name"].to_s.strip
      if download_name.empty?
        errors << "publish.yml (job release, #{step_label.inspect}): actions/download-artifact must specify a non-empty name"
      else
        release_download_names << download_name
        preceding_steps = release_steps[0...idx]
        encoded_in_output = download_name.scan(/\$\{\{\s*steps\.([A-Za-z0-9_-]+)\.outputs\.([A-Za-z0-9_-]+)\s*\}\}/).any? do |step_id, output_key|
          step_output_encodes_run_attempt.call(preceding_steps, step_id, output_key)
        end
        if download_name.include?("github.run_attempt") || encoded_in_output
          errors << "publish.yml (job release, #{step_label.inspect}): actions/download-artifact name must not include github.run_attempt (got #{download_name.inspect}); use a run-scoped name so Re-run failed jobs can download the artifact from attempt 1"
        end
        if forbidden_output_refs.none? { |ref| download_name.include?(ref) } && !release_upload_names.empty? && !release_upload_names.include?(download_name)
          errors << "publish.yml (job release, #{step_label.inspect}): actions/download-artifact name #{download_name.inspect} must match jobs.build release upload name or jobs.build-wear release upload name (#{release_upload_names.map(&:inspect).join(", ")})"
        end
      end
    end
    release_upload_names.uniq.each do |expected_upload|
      unless release_download_names.include?(expected_upload)
        errors << "publish.yml (job release): missing actions/download-artifact step for release upload #{expected_upload.inspect}"
      end
    end
  end

  release_cmd_lines = lambda do |script|
    uncommented = script.lines.reject { |line| line.lstrip.start_with?("#") }.join
    unfolded = uncommented.gsub(/\\\r?\n/, " ")
    unfolded.lines.map(&:strip)
  end

  release_create_cmds = []
  release_upload_cmds = []
  release_edit_cmds = []
  release_steps.each do |step|
    next unless step.is_a?(Hash)

    cmds = release_cmd_lines.call(step["run"].to_s)
    release_create_cmds.concat(cmds.select { |cmd| cmd.match?(/\bgh\s+release\s+create\b/) })
    release_upload_cmds.concat(cmds.select { |cmd| cmd.match?(/\bgh\s+release\s+upload\b/) })
    release_edit_cmds.concat(cmds.select { |cmd| cmd.match?(/\bgh\s+release\s+edit\b/) })
  end

  if release_create_cmds.empty?
    errors << "publish.yml (job release): missing gh release create --draft invocation"
  elsif release_create_cmds.any? { |cmd| !cmd.match?(/(?:^|\s)--draft(?:\s|;|&&|\|\||$)/) }
    errors << "publish.yml (job release): every gh release create invocation must pass --draft for atomic draft-then-promote publishing"
  end

  if release_upload_cmds.none? { |cmd| cmd.match?(/(?:^|\s)--clobber(?:\s|;|&&|\|\||$)/) }
    errors << "publish.yml (job release): must upload release assets via gh release upload with --clobber"
  end

  if release_edit_cmds.none? { |cmd| cmd.match?(/(?:^|\s)--draft=false(?:\s|;|&&|\|\||$)/) }
    errors << "publish.yml (job release): must promote draft release via gh release edit --draft=false"
  end
end

# 6. Enforce shared ./.github/actions/setup-android-sdk usage instead of inline sdkmanager/cache steps.
expected_sdk_action_jobs = {
  "gradle-memory-budget.yml" => ["verify-memory-budget"],
  "refresh-verification-metadata.yml" => ["compute-refresh"],
  "reusable-verify.yml" => ["android-spotless", "lib-compile-debug", "app-compile-debug", "app-compile-release", "app-checks", "lib-unit-tests", "app-benchmark-dex-check", "app-unit-tests", "app-roborazzi", "app-lint-debug", "lib-lint-debug", "app-lint-release", "lib-lint-release", "app-build", "app-instrumentation", "app-macrobenchmark", "wear-test-and-lint", "import-build-compile"],
  "warm-lint-caches.yml" => ["warm-app-debug", "warm-lib-debug", "warm-app-lint-debug", "warm-lib-lint-debug"],
  "publish.yml" => ["build", "build-wear"]
}

workflow_paths.each do |wf_path|
  wf_name = File.basename(wf_path)
  wf = YAML.safe_load(File.read(wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  next unless wf.is_a?(Hash)

  jobs = wf["jobs"]
  next unless jobs.is_a?(Hash)

  jobs.each do |job_id, job|
    next unless job.is_a?(Hash)

    steps = job["steps"]
    next unless steps.is_a?(Array)

    uses_shared_sdk_action = false
    steps.each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      step_label = step["name"] || "step ##{idx + 1}"
      uses = step["uses"].to_s.strip
      uses_shared_sdk_action = true if uses == "./.github/actions/setup-android-sdk"

      run_script = step["run"].to_s
      if run_script.match?(/\bsdkmanager\b/)
        errors << "#{wf_name} (job #{job_id}, #{step_label.inspect}): inline sdkmanager invocation is forbidden; use ./.github/actions/setup-android-sdk"
      end

      uncommented_run = run_script.lines.reject { |line| line.lstrip.start_with?("#") }.join
      if uncommented_run.match?(/\bapt-get\b/)
        errors << "#{wf_name} (job #{job_id}, #{step_label.inspect}): bare apt-get invocation is forbidden in workflows; use a retried noninteractive helper script (e.g. ./tools/opensim/install_libgdiplus.sh)"
      end

      if uses.start_with?("actions/cache@")
        with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
        cache_path = with_cfg["path"].to_s
        cache_key = with_cfg["key"].to_s
        if cache_path.match?(/(?:android-sdk|platforms\/android-|build-tools\/)/i) || cache_key.match?(/android-sdk/i)
          errors << "#{wf_name} (job #{job_id}, #{step_label.inspect}): inline Android SDK caching is forbidden; use ./.github/actions/setup-android-sdk"
        end
      end
    end

    if (expected_sdk_action_jobs[wf_name] || []).include?(job_id.to_s) && !uses_shared_sdk_action
      errors << "#{wf_name} (job #{job_id}): must use ./.github/actions/setup-android-sdk"
    end
  end
end

# 7. Ensure refresh-verification-metadata.yml declares only workflow_dispatch, isolates read-only compute-refresh from privileged commit-and-comment, and resolves/re-verifies required tasks.
refresh_wf_path = File.join(repo_root, ".github", "workflows", "refresh-verification-metadata.yml")
refresh_wf = YAML.safe_load(File.read(refresh_wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
refresh_jobs = refresh_wf.is_a?(Hash) && refresh_wf["jobs"].is_a?(Hash) ? refresh_wf["jobs"] : {}

refresh_triggers = if refresh_wf.is_a?(Hash)
                     raw_triggers = refresh_wf.key?("on") ? refresh_wf["on"] : refresh_wf[true]
                     case raw_triggers
                     when Hash then raw_triggers.keys.map(&:to_s)
                     when Array then raw_triggers.map(&:to_s)
                     when String, Symbol then [raw_triggers.to_s]
                     else []
                     end
                   else
                     []
                   end
if refresh_triggers.include?("issue_comment")
  errors << "refresh-verification-metadata.yml: must not use issue_comment trigger (use workflow_dispatch to avoid skipped runs on main)"
end
unless refresh_triggers == ["workflow_dispatch"]
  errors << "refresh-verification-metadata.yml: must declare only workflow_dispatch under on (got #{refresh_triggers.inspect})"
end

gradlew_invocations = lambda do |script|
  uncommented = script.lines.reject { |line| line.lstrip.start_with?("#") }.join
  unfolded = uncommented.gsub(/\\\r?\n/, " ")
  unfolded.lines.map(&:strip).select { |line| line.match?(/(?:^|&&|\|\||;)\s*\.\/gradlew\b/) }
end

gradle_properties_path = File.join(repo_root, "gradle.properties")
isolated_projects_enabled = File.exist?(gradle_properties_path) &&
  File.read(gradle_properties_path, encoding: "UTF-8")
      .lines
      .reject { |line| line.lstrip.start_with?("#", "!") }
      .any? { |line| line.strip.match?(/\Aorg\.gradle\.unsafe\.isolated-projects\s*=\s*true\z/) }
isolated_projects_false_re = /(?:^|[\s'"])-Dorg\.gradle\.unsafe\.isolated-projects=false(?=$|[\s'"|;&])/
no_config_cache_re = /(?:^|[\s'"])--no-configuration-cache(?=$|[\s'"|;&])/

compute_job = refresh_jobs["compute-refresh"]
if !compute_job.is_a?(Hash) || !compute_job["steps"].is_a?(Array)
  errors << "refresh-verification-metadata.yml: missing compute-refresh job steps"
else
  compute_perms = compute_job["permissions"]
  if !compute_perms.is_a?(Hash) || compute_perms != { "contents" => "read" }
    errors << "refresh-verification-metadata.yml (job compute-refresh): permissions must be strictly {contents: read} (got #{compute_perms.inspect})"
  end

  compute_outputs = compute_job["outputs"]
  if !compute_outputs.is_a?(Hash) ||
     compute_outputs["head_sha"].to_s.strip != "${{ steps.validate.outputs.head_sha }}" ||
     compute_outputs["head_ref"].to_s.strip != "${{ steps.validate.outputs.head_ref }}"
    errors << "refresh-verification-metadata.yml (job compute-refresh): outputs must export head_sha and head_ref from steps.validate.outputs (got #{compute_outputs.inspect})"
  end

  if compute_job["env"].is_a?(Hash) && compute_job["env"].values.any? { |val| val.to_s.include?("VERIFICATION_REFRESH_TOKEN") }
    errors << "refresh-verification-metadata.yml (job compute-refresh): job env must not reference VERIFICATION_REFRESH_TOKEN"
  end

  write_cmds = []
  strict_cmds = []
  has_checkout = false
  has_setup_gradle = false
  has_upload = false
  compute_job["steps"].each_with_index do |step, idx|
    next unless step.is_a?(Hash)

    step_label = step["name"] || "step ##{idx + 1}"
    uses = step["uses"].to_s.strip
    with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}

    if uses.start_with?("actions/checkout@")
      has_checkout = true
      persist = with_cfg["persist-credentials"]
      unless persist == false || persist.to_s.strip.downcase == "false"
        errors << "refresh-verification-metadata.yml (job compute-refresh, #{step_label.inspect}): actions/checkout must set persist-credentials: false (got #{persist.inspect})"
      end
    end
    if uses.start_with?("gradle/actions/setup-gradle@")
      has_setup_gradle = true
      cache_ro = with_cfg["cache-read-only"]
      unless cache_ro == true || cache_ro.to_s.strip.downcase == "true"
        errors << "refresh-verification-metadata.yml (job compute-refresh, #{step_label.inspect}): gradle/actions/setup-gradle must set cache-read-only: true (got #{cache_ro.inspect})"
      end
    end
    if uses.start_with?("actions/cache/save@") || uses.start_with?("actions/cache@")
      errors << "refresh-verification-metadata.yml (job compute-refresh, #{step_label.inspect}): must not write GitHub Actions caches via #{uses} (use actions/cache/restore only)"
    end
    has_upload = true if uses.start_with?("actions/upload-artifact@")

    step_refs_token = [step["run"], step["if"], with_cfg.values, step["env"].is_a?(Hash) ? step["env"].values : []]
      .flatten
      .any? { |val| val.to_s.include?("VERIFICATION_REFRESH_TOKEN") }
    if step_refs_token
      errors << "refresh-verification-metadata.yml (job compute-refresh, #{step_label.inspect}): must not reference VERIFICATION_REFRESH_TOKEN"
    end

    cmds = gradlew_invocations.call(step["run"].to_s)
    write_cmds.concat(cmds.select { |cmd| cmd.include?("--write-verification-metadata") })
    strict_cmds.concat(cmds.select { |cmd| cmd.include?("--dependency-verification=strict") })
  end

  unless has_checkout
    errors << "refresh-verification-metadata.yml (job compute-refresh): missing actions/checkout step"
  end
  unless has_setup_gradle
    errors << "refresh-verification-metadata.yml (job compute-refresh): missing gradle/actions/setup-gradle step"
  end
  unless has_upload
    errors << "refresh-verification-metadata.yml (job compute-refresh): missing actions/upload-artifact step"
  end

  write_cmds.each do |cmd|
    unless cmd.match?(/(?:^|\s)--no-configuration-cache(?:\s|$)/)
      errors << "refresh-verification-metadata.yml (job compute-refresh): every --write-verification-metadata command must pass --no-configuration-cache"
    end
    if isolated_projects_enabled && !cmd.match?(isolated_projects_false_re)
      errors << "refresh-verification-metadata.yml (job compute-refresh): every --write-verification-metadata command must pass -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache"
    end
    unless cmd.match?(/(?:^|\s)--no-build-cache(?:\s|$)/)
      errors << "refresh-verification-metadata.yml (job compute-refresh): every --write-verification-metadata command must pass --no-build-cache"
    end
  end

  settings_test_re = /(?:^|\s):core:settingsTest(?:\s|$)/
  if write_cmds.any? { |cmd| cmd.match?(settings_test_re) }
    errors << "refresh-verification-metadata.yml (job compute-refresh): write-verification-metadata step must use :core:compileSettingsTestKotlin instead of :core:settingsTest"
  end

  required_write_verification_tasks.each do |task|
    task_re = /(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/
    if write_cmds.none? { |cmd| cmd.match?(task_re) }
      errors << "refresh-verification-metadata.yml (job compute-refresh): write-verification-metadata step must include #{task}"
    end
  end

  required_strict_verification_tasks.each do |task|
    task_re = /(?:^|\s)#{Regexp.escape(task)}(?:\s|$)/
    if strict_cmds.none? { |cmd| cmd.match?(task_re) }
      errors << "refresh-verification-metadata.yml (job compute-refresh): strict re-verification step must include #{task}"
    end
  end

  build_logic_compile_re = /(?:^|\s):build-logic:compileKotlin(?:\s|$)/
  build_logic_strict_cmds = strict_cmds.select { |cmd| cmd.match?(build_logic_compile_re) }
  if build_logic_strict_cmds.any? && build_logic_strict_cmds.none? { |cmd| cmd.match?(/(?:^|\s)--no-build-cache(?:\s|$)/) }
    errors << "refresh-verification-metadata.yml (job compute-refresh): strict re-verification command running :build-logic:compileKotlin must pass --no-build-cache"
  end

  settings_gradle_path = File.join(repo_root, "settings.gradle.kts")
  if !File.exist?(settings_gradle_path)
    errors << "settings.gradle.kts: required file is missing"
  else
    settings_included_modules = File.read(settings_gradle_path, encoding: "UTF-8")
                                    .lines
                                    .reject { |line| line.lstrip.start_with?("//") }
                                    .join
                                    .scan(/\binclude\(\s*"(:[A-Za-z0-9_-]+)"\s*\)/)
                                    .flatten
                                    .uniq
    settings_included_modules.each do |mod|
      mod_task_re = /(?:^|\s)#{Regexp.escape(mod)}:[A-Za-z0-9_:-]+(?:\s|$)/
      if write_cmds.none? { |cmd| cmd.match?(mod_task_re) }
        errors << "refresh-verification-metadata.yml (job compute-refresh): write-verification-metadata step must include a task for settings.gradle.kts module #{mod}"
      end
      if strict_cmds.none? { |cmd| cmd.match?(mod_task_re) }
        errors << "refresh-verification-metadata.yml (job compute-refresh): strict re-verification step must include a task for settings.gradle.kts module #{mod}"
      end
    end
  end

  unless write_cmds.empty?
    workflow_write_tasks = write_cmds.flat_map { |cmd| extract_gradle_verification_tasks.call(cmd) }.uniq - ["spotlessCheck"]
    doc_write_verification_task_sets.each do |rel_path, cmd_task_lists|
      cmd_task_lists.each do |doc_tasks|
        missing_in_doc = workflow_write_tasks - doc_tasks
        unless missing_in_doc.empty?
          errors << "#{rel_path}: local --write-verification-metadata command is missing task(s) from refresh-verification-metadata.yml: #{missing_in_doc.join(', ')}"
        end
        extra_in_doc = doc_tasks - workflow_write_tasks
        unless extra_in_doc.empty?
          errors << "#{rel_path}: local --write-verification-metadata command has extra task(s) not in refresh-verification-metadata.yml: #{extra_in_doc.join(', ')}"
        end
      end
    end
  end
end

commit_job = refresh_jobs["commit-and-comment"]
if !commit_job.is_a?(Hash) || !commit_job["steps"].is_a?(Array)
  errors << "refresh-verification-metadata.yml: missing commit-and-comment job steps"
else
  commit_needs = case commit_job["needs"]
                 when Array then commit_job["needs"].map(&:to_s)
                 when String, Symbol then [commit_job["needs"].to_s]
                 else []
                 end
  unless commit_needs.include?("compute-refresh")
    errors << "refresh-verification-metadata.yml (job commit-and-comment): needs must include compute-refresh (got #{commit_job["needs"].inspect})"
  end

  commit_perms = commit_job["permissions"]
  if !commit_perms.is_a?(Hash) || commit_perms["contents"] != "write" || commit_perms["pull-requests"] != "write"
    errors << "refresh-verification-metadata.yml (job commit-and-comment): permissions must grant contents: write and pull-requests: write (got #{commit_perms.inspect})"
  end

  has_download = false
  has_summarizer = false
  has_summarizer_checkout = false
  has_head_sha_check = false
  has_head_ref_check = false
  commit_job["steps"].each_with_index do |step, idx|
    next unless step.is_a?(Hash)

    step_label = step["name"] || "step ##{idx + 1}"
    uses = step["uses"].to_s.strip
    has_download = true if uses.start_with?("actions/download-artifact@")

    if uses.start_with?("actions/checkout@")
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      if with_cfg["sparse-checkout"].to_s.include?("tools/ci/summarize_verification_diff.py")
        has_summarizer_checkout = true
        checkout_ref = with_cfg["ref"].to_s.strip
        unless checkout_ref == "main"
          errors << "refresh-verification-metadata.yml (job commit-and-comment, #{step_label.inspect}): diff summarizer checkout must pin ref: main (got ref=#{with_cfg["ref"].inspect})"
        end
      end
    end

    run_script = step["run"].to_s
    step_env = step["env"].is_a?(Hash) ? step["env"] : {}
    sha_env_keys = step_env.select { |_k, v| v.to_s.include?("needs.compute-refresh.outputs.head_sha") }.keys
    if run_script.include?("needs.compute-refresh.outputs.head_sha") ||
       sha_env_keys.any? { |k| run_script.include?(k.to_s) }
      has_head_sha_check = true
    end
    ref_env_keys = step_env.select { |_k, v| v.to_s.include?("needs.compute-refresh.outputs.head_ref") }.keys
    if run_script.include?("needs.compute-refresh.outputs.head_ref") ||
       ref_env_keys.any? { |k| run_script.include?(k.to_s) }
      has_head_ref_check = true
    end

    has_summarizer = true if run_script.include?("summarize_verification_diff.py")
    unless gradlew_invocations.call(run_script).empty?
      errors << "refresh-verification-metadata.yml (job commit-and-comment, #{step_label.inspect}): must not invoke ./gradlew"
    end
  end

  unless has_download
    errors << "refresh-verification-metadata.yml (job commit-and-comment): missing actions/download-artifact step"
  end
  unless has_summarizer
    errors << "refresh-verification-metadata.yml (job commit-and-comment): must run summarize_verification_diff.py"
  end
  unless has_summarizer_checkout
    errors << "refresh-verification-metadata.yml (job commit-and-comment): missing actions/checkout step for tools/ci/summarize_verification_diff.py pinned to ref: main"
  end
  unless has_head_sha_check
    errors << "refresh-verification-metadata.yml (job commit-and-comment): must verify PR head SHA against needs.compute-refresh.outputs.head_sha"
  end
  unless has_head_ref_check
    errors << "refresh-verification-metadata.yml (job commit-and-comment): must verify PR head ref against needs.compute-refresh.outputs.head_ref"
  end
end

# 7c. Ensure the four emulator/ART-profile baseline refresh workflows enforce two-stage split-privilege isolation.
split_privilege_refresh_specs = [
  {
    wf: "pss-soak-baseline-refresh.yml",
    stage1: "refresh-pss-soak-baseline",
    stage2: "promote-pss-soak-baseline",
    revalidation_token: "--require-run-provenance",
    artifact_prefix: "pss-soak-baseline-candidate-"
  },
  {
    wf: "thermal-stability-baseline-refresh.yml",
    stage1: "refresh-thermal-stability-baseline",
    stage2: "promote-thermal-stability-baseline",
    revalidation_token: "--require-run-provenance",
    artifact_prefix: "thermal-stability-baseline-candidate-"
  },
  {
    wf: "macrobenchmark-baseline-refresh.yml",
    stage1: "refresh-macrobenchmark-baseline",
    stage2: "promote-macrobenchmark-baseline",
    revalidation_token: "--require-run-provenance",
    artifact_prefix: "macrobenchmark-baseline-candidate-"
  },
  {
    wf: "baseline-profile-refresh.yml",
    stage1: "generate-baseline-profile",
    stage2: "promote-baseline-profile",
    revalidation_token: "->**(**)**",
    artifact_prefix: "baseline-profile-candidate-"
  }
]

split_privilege_refresh_specs.each do |spec|
  wf_name = spec[:wf]
  stage1_id = spec[:stage1]
  stage2_id = spec[:stage2]
  wf_path = File.join(repo_root, ".github", "workflows", wf_name)
  next unless File.file?(wf_path)

  wf_data = YAML.safe_load(File.read(wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  next unless wf_data.is_a?(Hash)

  top_perms = wf_data["permissions"]
  if top_perms != { "contents" => "read" }
    errors << "#{wf_name}: top-level permissions must be strictly {contents: read} (got #{top_perms.inspect})"
  end

  wf_jobs = wf_data["jobs"].is_a?(Hash) ? wf_data["jobs"] : {}
  stage1_job = wf_jobs[stage1_id]
  if !stage1_job.is_a?(Hash) || !stage1_job["steps"].is_a?(Array)
    errors << "#{wf_name}: missing Stage 1 job #{stage1_id}"
  else
    stage1_perms = stage1_job["permissions"]
    if stage1_perms != { "contents" => "read" }
      errors << "#{wf_name} (job #{stage1_id}): Stage 1 permissions must be strictly {contents: read} (got #{stage1_perms.inspect})"
    end
  end

  stage2_job = wf_jobs[stage2_id]
  if !stage2_job.is_a?(Hash) || !stage2_job["steps"].is_a?(Array)
    errors << "#{wf_name}: missing Stage 2 promotion job #{stage2_id}"
  else
    stage2_needs = Array(stage2_job["needs"]).map(&:to_s)
    unless stage2_needs.include?(stage1_id)
      errors << "#{wf_name} (job #{stage2_id}): needs must include #{stage1_id} (got #{stage2_job["needs"].inspect})"
    end

    stage2_if = stage2_job["if"].to_s.gsub(/\s+/, " ").strip
    unless stage2_if.include?("github.ref == 'refs/heads/main'")
      errors << "#{wf_name} (job #{stage2_id}): if condition must guard execution to refs/heads/main (got #{stage2_job["if"].inspect})"
    end

    if stage2_job["environment"].to_s.strip != "pr-automation"
      errors << "#{wf_name} (job #{stage2_id}): must declare environment: pr-automation (got #{stage2_job["environment"].inspect})"
    end

    stage2_perms = stage2_job["permissions"]
    if stage2_perms != { "contents" => "write", "pull-requests" => "write" }
      errors << "#{wf_name} (job #{stage2_id}): permissions must be strictly {contents: write, pull-requests: write} (got #{stage2_perms.inspect})"
    end

    has_download = false
    has_revalidation = false
    has_promote_script = false
    stage2_job["steps"].each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      step_label = step["name"] || "step ##{idx + 1}"
      uses = step["uses"].to_s.strip
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      run_script = step["run"].to_s

      if uses.start_with?("actions/download-artifact@") && with_cfg["name"].to_s.include?(spec[:artifact_prefix])
        has_download = true
      end
      has_revalidation = true if run_script.include?(spec[:revalidation_token])
      has_promote_script = true if run_script.include?("promote_device_baselines.py")

      unless gradlew_invocations.call(run_script).empty?
        errors << "#{wf_name} (job #{stage2_id}, #{step_label.inspect}): Stage 2 promotion job must not invoke ./gradlew"
      end
      if run_script.match?(/\bgh\s+pr\s+merge\b/)
        errors << "#{wf_name} (job #{stage2_id}, #{step_label.inspect}): Stage 2 promotion job must never auto-merge pull requests"
      end
      if run_script.match?(/\bgit\s+push\b[^\n]*\brefs\/heads\/main\b/)
        errors << "#{wf_name} (job #{stage2_id}, #{step_label.inspect}): Stage 2 promotion job must never push directly to refs/heads/main"
      end
    end

    unless has_download
      errors << "#{wf_name} (job #{stage2_id}): missing actions/download-artifact step for #{spec[:artifact_prefix]}"
    end
    unless has_revalidation
      errors << "#{wf_name} (job #{stage2_id}): must re-validate downloaded candidate artifact with #{spec[:revalidation_token]}"
    end
    unless has_promote_script
      errors << "#{wf_name} (job #{stage2_id}): must invoke tools/ci/promote_device_baselines.py"
    end
  end
end

# 7b. Ensure pr-audit.yml pins actions/checkout to the default branch with persist-credentials: false and guards workflow_dispatch to the default branch.
pr_audit_wf_path = File.join(repo_root, ".github", "workflows", "pr-audit.yml")
pr_audit_wf = YAML.safe_load(File.read(pr_audit_wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
pr_audit_jobs = pr_audit_wf.is_a?(Hash) && pr_audit_wf["jobs"].is_a?(Hash) ? pr_audit_wf["jobs"] : {}
pr_audit_job = pr_audit_jobs["audit-open-prs"]
if !pr_audit_job.is_a?(Hash) || !pr_audit_job["steps"].is_a?(Array)
  errors << "pr-audit.yml: missing audit-open-prs job steps"
else
  audit_if_normalized = pr_audit_job["if"].to_s.gsub(/\s+/, " ").strip
  expected_dispatch_guard = "github.event_name == \x27workflow_dispatch\x27 && github.ref == format(\x27refs/heads/{0}\x27, github.event.repository.default_branch)"
  if !audit_if_normalized.include?(expected_dispatch_guard) ||
     audit_if_normalized.match?(/github\.event_name\s*==\s*[\x27"]workflow_dispatch[\x27"]\s*(?:\|\||\z)/)
    errors << "pr-audit.yml (job audit-open-prs): if condition must guard workflow_dispatch to the default branch (#{expected_dispatch_guard})"
  end

  has_pr_audit_checkout = false
  pr_audit_job["steps"].each_with_index do |step, idx|
    next unless step.is_a?(Hash)

    step_label = step["name"] || "step ##{idx + 1}"
    uses = step["uses"].to_s.strip
    next unless uses.start_with?("actions/checkout@")

    has_pr_audit_checkout = true
    with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
    checkout_ref = with_cfg["ref"].to_s.strip
    unless checkout_ref == "${{ github.event.repository.default_branch }}"
      errors << "pr-audit.yml (job audit-open-prs, #{step_label.inspect}): actions/checkout must pin ref to ${{ github.event.repository.default_branch }} (got #{with_cfg["ref"].inspect})"
    end

    persist = with_cfg["persist-credentials"]
    unless persist == false || persist.to_s.strip.downcase == "false"
      errors << "pr-audit.yml (job audit-open-prs, #{step_label.inspect}): actions/checkout must set persist-credentials: false (got #{persist.inspect})"
    end
  end

  unless has_pr_audit_checkout
    errors << "pr-audit.yml (job audit-open-prs): missing actions/checkout step"
  end
end

# 8. Enforce one uniform 40-character commit SHA across all actions/cache* references.
cache_shas = Hash.new { |h, k| h[k] = [] }
(workflow_paths + action_paths).each do |file_path|
  rel_path = file_path.delete_prefix("#{repo_root}/")
  doc = YAML.safe_load(File.read(file_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  next unless doc.is_a?(Hash)

  step_groups = []
  if doc["jobs"].is_a?(Hash)
    doc["jobs"].each do |job_id, job|
      next unless job.is_a?(Hash) && job["steps"].is_a?(Array)

      step_groups << ["job #{job_id}", job["steps"]]
    end
  end
  if doc["runs"].is_a?(Hash) && doc["runs"]["steps"].is_a?(Array)
    step_groups << ["composite", doc["runs"]["steps"]]
  end

  step_groups.each do |group_label, steps|
    steps.each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      uses = step["uses"].to_s.strip
      next unless uses =~ /\Aactions\/cache(?:\/[^@]+)?@(.+)\z/

      sha = Regexp.last_match(1)
      step_label = step["name"] || "step ##{idx + 1}"
      loc = "#{rel_path} (#{group_label}, #{step_label.inspect})"
      if sha =~ /\A[0-9a-f]{40}\z/
        cache_shas[sha] << loc
      else
        errors << "#{loc}: actions/cache reference #{uses.inspect} must pin a 40-character lowercase hex commit SHA"
      end
    end
  end
end

if cache_shas.empty?
  errors << "actions/cache: no actions/cache* references found across .github/workflows/*.yml and .github/actions/*/action.yml"
elsif cache_shas.keys.length > 1
  details = cache_shas.map { |sha, locs| "#{sha} (#{locs.join(", ")})" }.join("; ")
  errors << "actions/cache: all actions/cache* references must pin one uniform commit SHA, found #{cache_shas.keys.length} distinct SHAs: #{details}"
end

# 8a. Reject direct ${{ ... }} expression interpolation and piped-subshell variable leaks inside run: blocks across workflows and composite actions.
strip_shell_comment = lambda do |line|
  in_single = false
  in_double = false
  escaped = false
  out = +""
  line.each_char.with_index do |ch, idx|
    if escaped
      out << ch
      escaped = false
      next
    end
    if ch == "\\" && !in_single
      out << ch
      escaped = true
      next
    end
    if ch == "'" && !in_double
      in_single = !in_single
      out << ch
      next
    end
    if ch == '"' && !in_single
      in_double = !in_double
      out << ch
      next
    end
    if ch == "#" && !in_single && !in_double && (idx == 0 || line[idx - 1] =~ /\s/)
      break
    end
    out << ch
  end
  out
end

var_referenced_in_line = lambda do |code, var|
  return true if code.match?(/(?<!\\)\$#{Regexp.escape(var)}(?![A-Za-z0-9_])/)
  return true if code.match?(/(?<!\\)\$\{#{Regexp.escape(var)}(?:[^A-Za-z0-9_}]|\})/)

  code.scan(/\(\((.*?)\)\)/).any? { |expr| expr[0].match?(/\b#{Regexp.escape(var)}\b/) }
end

extract_subshell_assigned_vars = lambda do |body_lines|
  assigned = []
  body_lines.each do |raw_line|
    code = strip_shell_comment.call(raw_line)
    next if code.strip.empty?
    next if code.match?(/^\s*local\b/)
    next if code.match?(/^\s*for\s+[A-Za-z_][A-Za-z0-9_]*\s+in\b/)

    code.scan(/(?:^|[;&|]\s*|(?:then|else|do)\s+)(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)=(?!=)([^\s;&|}]*(?:"[^"]*"|'[^']*'|[^\s;&|}])*)\s*(?:$|[;&|}])/) do |var_name, _rhs|
      assigned << var_name unless assigned.include?(var_name)
    end
  end
  assigned
end

find_piped_tee_subshell_leaks = lambda do |run_script|
  lines = run_script.lines.map(&:chomp)
  piped_blocks = []
  brace_stack = []

  lines.each_with_index do |raw_line, idx|
    code = strip_shell_comment.call(raw_line)
    next if code.strip.empty?

    if code =~ /^\s*\{(.*)\}\s*(?:[0-9]*>&[0-9]+|[0-9]*>[^|]+|\s)*(?:\|\&|\|)\s*(?:[^|#]*\s)?tee(?:\s|$)/
      piped_blocks << { body: [Regexp.last_match(1)], end_idx: idx }
      next
    end

    if code.match?(/(?:^|[;&|]\s*|\)\s*|(?:then|else|do)\s+)\{\s*$/)
      brace_stack << idx
      next
    end

    if code =~ /^\s*\}(.*)$/
      rest = Regexp.last_match(1)
      start_idx = brace_stack.pop
      next if start_idx.nil?

      if rest.match?(/^\s*(?:[0-9]*>&[0-9]+|[0-9]*>[^|]+|\s)*(?:\|\&|\|)\s*(?:[^|#]*\s)?tee(?:\s|$)/)
        piped_blocks << { body: lines[(start_idx + 1)...idx], end_idx: idx }
      end
    end
  end

  leaked = []
  piped_blocks.each do |block|
    active_vars = extract_subshell_assigned_vars.call(block[:body])
    next if active_vars.empty?

    lines[(block[:end_idx] + 1)..-1].each do |after_raw|
      after_code = strip_shell_comment.call(after_raw)
      next if after_code.strip.empty?

      active_vars.dup.each do |var|
        if after_code =~ /^\s*(?:export\s+)?#{Regexp.escape(var)}=(?!=)(.*)$/
          rhs = Regexp.last_match(1)
          if var_referenced_in_line.call(rhs, var)
            leaked << var unless leaked.include?(var)
          else
            active_vars.delete(var)
          end
          next
        end
        if var_referenced_in_line.call(after_code, var)
          leaked << var unless leaked.include?(var)
        end
      end
    end
  end

  leaked
end

(workflow_paths + action_paths).each do |file_path|
  rel_path = file_path.delete_prefix("#{repo_root}/")
  doc = YAML.safe_load(File.read(file_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  next unless doc.is_a?(Hash)

  step_groups = []
  if doc["jobs"].is_a?(Hash)
    doc["jobs"].each do |job_id, job|
      next unless job.is_a?(Hash) && job["steps"].is_a?(Array)

      step_groups << ["job #{job_id}", job["steps"]]
    end
  end
  if doc["runs"].is_a?(Hash) && doc["runs"]["steps"].is_a?(Array)
    step_groups << ["composite", doc["runs"]["steps"]]
  end

  step_groups.each do |group_label, steps|
    steps.each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      run_script = step["run"]
      next unless run_script.is_a?(String)

      step_label = step["name"] || "step ##{idx + 1}"
      if run_script.include?("${{")
        errors << "#{rel_path} (#{group_label}, #{step_label.inspect}): run: block must not interpolate ${{ ... }} expressions directly; bind them via step env: and reference quoted shell variables instead"
      end

      leaked_vars = find_piped_tee_subshell_leaks.call(run_script)
      unless leaked_vars.empty?
        errors << "#{rel_path} (#{group_label}, #{step_label.inspect}): `{ ... } | tee` piped subshell assigns #{leaked_vars.join(", ")} inside the subshell and references it in the parent shell after the pipe; move initialization and exit inside the piped `{ ... }` block so `set -o pipefail` propagates failures"
      end
    end
  end
end

# 8a-cache-save. Every actions/cache/save step in workflows and composite actions must set
#                continue-on-error: true so transient cache service errors do not fail jobs.
(workflow_paths + action_paths).each do |file_path|
  rel_path = file_path.delete_prefix("#{repo_root}/")
  doc = YAML.safe_load(File.read(file_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  next unless doc.is_a?(Hash)

  step_groups = []
  if doc["jobs"].is_a?(Hash)
    doc["jobs"].each do |job_id, job|
      next unless job.is_a?(Hash) && job["steps"].is_a?(Array)

      step_groups << ["job #{job_id}", job["steps"]]
    end
  end
  if doc["runs"].is_a?(Hash) && doc["runs"]["steps"].is_a?(Array)
    step_groups << ["composite", doc["runs"]["steps"]]
  end

  step_groups.each do |group_label, steps|
    steps.each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      uses = step["uses"].to_s.strip
      next unless uses.start_with?("actions/cache/save@")

      unless step["continue-on-error"] == true
        step_label = step["name"] || "step ##{idx + 1}"
        errors << "#{rel_path} (#{group_label}, #{step_label.inspect}): actions/cache/save step must set continue-on-error: true so transient cache API failures do not fail the job"
      end
    end
  end
end

# 8b. Reject unallowlisted duplicate .gradle/configuration-cache scopes or static save keys across distinct workflow jobs.
allowed_shared_config_cache_job_groups = [
  [
    ".github/workflows/reusable-verify.yml:benchmarks",
    ".github/workflows/benchmark-baseline-refresh.yml:refresh-baseline",
  ],
]
config_cache_scopes_by_pair = Hash.new { |h, k| h[k] = [] }
config_cache_saves_by_key = Hash.new { |h, k| h[k] = [] }
workflow_paths.each do |file_path|
  rel_path = file_path.delete_prefix("#{repo_root}/")
  doc = YAML.safe_load(File.read(file_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  next unless doc.is_a?(Hash) && doc["jobs"].is_a?(Hash)

  doc["jobs"].each do |job_id, job|
    next unless job.is_a?(Hash) && job["steps"].is_a?(Array)

    has_restore_config_cache_action = false
    job["steps"].each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      uses = step["uses"].to_s.strip
      step_label = step["name"] || "step ##{idx + 1}"
      loc = "#{rel_path} (job #{job_id}, #{step_label.inspect})"
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}

      if uses == "./.github/actions/setup-gradle-config-cache"
        has_restore_config_cache_action = true if step["id"].to_s.strip == "restore-config-cache"
        scope = with_cfg["scope"].to_s.strip
        key_version = with_cfg["key-version"].to_s.strip
        key_version = "v5" if key_version.empty?
        if scope.empty?
          errors << "#{loc}: ./.github/actions/setup-gradle-config-cache must define a non-empty scope"
        else
          config_cache_scopes_by_pair["#{key_version}:#{scope}"] << { job_ref: "#{rel_path}:#{job_id}", loc: loc }
        end
        task_signature = with_cfg["task-signature"].to_s.strip
        if task_signature.empty?
          errors << "#{loc}: ./.github/actions/setup-gradle-config-cache must define a non-empty task-signature"
        end
        raw_restore_path = with_cfg["path"].to_s.strip
        unless raw_restore_path.empty?
          restore_paths = raw_restore_path.lines.map(&:strip).reject(&:empty?)
          has_build_logic_gradle_path = restore_paths.any? do |p|
            p == "build-logic/.gradle" || p.end_with?("/build-logic/.gradle")
          end
          unless has_build_logic_gradle_path
            errors << "#{loc}: ./.github/actions/setup-gradle-config-cache path must include build-logic/.gradle"
          end
          has_build_logic_path = restore_paths.any? do |p|
            p == "build-logic/build" || p.end_with?("/build-logic/build")
          end
          unless has_build_logic_path
            errors << "#{loc}: ./.github/actions/setup-gradle-config-cache path must include build-logic/build"
          end
        end
        next
      end

      next unless uses.start_with?("actions/cache/save@")

      cache_paths = with_cfg["path"].to_s.lines.map(&:strip).reject(&:empty?)
      targets_config_cache = cache_paths.any? do |p|
        p == ".gradle/configuration-cache" || p.end_with?("/.gradle/configuration-cache")
      end
      next unless targets_config_cache

      has_build_logic_gradle_save_path = cache_paths.any? do |p|
        p == "build-logic/.gradle" || p.end_with?("/build-logic/.gradle")
      end
      unless has_build_logic_gradle_save_path
        errors << "#{loc}: actions/cache/save targeting .gradle/configuration-cache must also include build-logic/.gradle"
      end
      has_build_logic_save_path = cache_paths.any? do |p|
        p == "build-logic/build" || p.end_with?("/build-logic/build")
      end
      unless has_build_logic_save_path
        errors << "#{loc}: actions/cache/save targeting .gradle/configuration-cache must also include build-logic/build"
      end

      cache_key = with_cfg["key"].to_s.strip
      if cache_key.empty?
        errors << "#{loc}: actions/cache/save targeting .gradle/configuration-cache must define a non-empty key"
      elsif cache_key == "${{ steps.restore-config-cache.outputs.cache-key }}"
        unless has_restore_config_cache_action
          errors << "#{loc}: actions/cache/save references steps.restore-config-cache.outputs.cache-key without a preceding ./.github/actions/setup-gradle-config-cache step with id: restore-config-cache"
        end
      else
        config_cache_saves_by_key[cache_key] << { job_ref: "#{rel_path}:#{job_id}", loc: loc }
      end
    end
  end
end

config_cache_scopes_by_pair.each do |pair, entries|
  distinct_jobs = entries.map { |entry| entry[:job_ref] }.uniq
  next if distinct_jobs.length <= 1

  allowlisted = allowed_shared_config_cache_job_groups.any? do |group|
    (distinct_jobs - group).empty?
  end
  next if allowlisted

  locs = entries.map { |entry| entry[:loc] }.join(", ")
  errors << "gradle configuration-cache: duplicate (key-version, scope) #{pair.inspect} shared across unallowlisted distinct jobs (#{locs})"
end

config_cache_saves_by_key.each do |cache_key, entries|
  distinct_jobs = entries.map { |entry| entry[:job_ref] }.uniq
  next if distinct_jobs.length <= 1

  allowlisted = allowed_shared_config_cache_job_groups.any? do |group|
    (distinct_jobs - group).empty?
  end
  next if allowlisted

  locs = entries.map { |entry| entry[:loc] }.join(", ")
  errors << "gradle configuration-cache: duplicate static save key #{cache_key.inspect} shared across unallowlisted distinct jobs (#{locs})"
end

# 8b-gmd. Enforce --no-configuration-cache on all Gradle Managed Device (GMD) invocations
#         and reject unused .gradle/configuration-cache restore/snapshot/save steps in GMD jobs.
gmd_task_re = /:[A-Za-z0-9_-]+:pixel6Api34Atd[A-Za-z0-9_]*(?:AndroidTest|Setup)\b/
workflow_paths.each do |file_path|
  rel_path = file_path.delete_prefix("#{repo_root}/")
  doc = YAML.safe_load(File.read(file_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  next unless doc.is_a?(Hash) && doc["jobs"].is_a?(Hash)

  doc["jobs"].each do |job_id, job|
    next unless job.is_a?(Hash) && job["steps"].is_a?(Array)

    job_has_gmd = false
    job_has_config_cache_gradle_cmd = false
    job["steps"].each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      run_script = step["run"].to_s
      next unless run_script.include?("./gradlew")

      unfolded = run_script.gsub(/\\\r?\n\s*/, " ")
      gradle_cmds = unfolded.lines.map(&:strip).select do |line|
        !line.empty? && !line.start_with?("#") && line.include?("./gradlew") && !line.match?(/^\.\/gradlew\s+--stop(?:\s|$)/)
      end
      if gradle_cmds.any? { |cmd| !cmd.match?(/(?:^|\s)--no-configuration-cache(?:\s|$)/) }
        job_has_config_cache_gradle_cmd = true
      end

      next unless run_script.match?(gmd_task_re)

      job_has_gmd = true
      step_label = step["name"] || "step ##{idx + 1}"
      loc = "#{rel_path} (job #{job_id}, #{step_label.inspect})"
      gmd_cmds = gradle_cmds.select { |cmd| cmd.match?(gmd_task_re) || cmd.include?("GRADLE_ARGS") }
      gmd_cmds = gradle_cmds if gmd_cmds.empty?
      gmd_cmds.each do |cmd|
        unless cmd.match?(/(?:^|\s)--no-configuration-cache(?:\s|$)/)
          errors << "#{loc}: Gradle Managed Device invocation must pass --no-configuration-cache"
        end
        if isolated_projects_enabled && !cmd.match?(isolated_projects_false_re)
          errors << "#{loc}: Gradle Managed Device invocation must pass -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache"
        end
      end
    end

    next unless job_has_gmd

    job["steps"].each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      uses = step["uses"].to_s.strip
      step_label = step["name"] || "step ##{idx + 1}"
      loc = "#{rel_path} (job #{job_id}, #{step_label.inspect})"
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      cache_paths = with_cfg["path"].to_s.lines.map(&:strip).reject(&:empty?)
      targets_config_cache = cache_paths.any? do |p|
        p == ".gradle/configuration-cache" || p.end_with?("/.gradle/configuration-cache")
      end
      setup_targets_config_cache = uses == "./.github/actions/setup-gradle-config-cache" && (cache_paths.empty? || targets_config_cache)

      if !job_has_config_cache_gradle_cmd &&
         (setup_targets_config_cache ||
          ((uses.start_with?("actions/cache/restore@") || uses.start_with?("actions/cache/save@") || uses.start_with?("actions/cache@")) && targets_config_cache))
        errors << "#{loc}: Gradle Managed Device job must not restore or save .gradle/configuration-cache"
      end

      run_script = step["run"].to_s
      if !job_has_config_cache_gradle_cmd && (run_script.include?("snapshot_config_cache") || run_script.include?("save_config_cache="))
        errors << "#{loc}: Gradle Managed Device job must not snapshot .gradle/configuration-cache"
      end
    end
  end
end

# 8b-ip. When gradle.properties enables org.gradle.unsafe.isolated-projects=true, every
#        ./gradlew invocation or gradle/actions/* step in .github/workflows/* that passes
#        --no-configuration-cache must pair it with -Dorg.gradle.unsafe.isolated-projects=false.
if isolated_projects_enabled
  workflow_paths.each do |file_path|
    rel_path = file_path.delete_prefix("#{repo_root}/")
    doc = YAML.safe_load(File.read(file_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
    next unless doc.is_a?(Hash) && doc["jobs"].is_a?(Hash)

    doc["jobs"].each do |job_id, job|
      next unless job.is_a?(Hash) && job["steps"].is_a?(Array)

      job["steps"].each_with_index do |step, idx|
        next unless step.is_a?(Hash)

        step_label = step["name"] || "step ##{idx + 1}"
        loc = "#{rel_path} (job #{job_id}, #{step_label.inspect})"
        run_script = step["run"].to_s
        if run_script.include?("./gradlew")
          uncommented = run_script.lines.reject { |line| line.lstrip.start_with?("#") }.join
          unfolded = uncommented.gsub(/\\\r?\n\s*/, " ")
          unfolded.lines.map(&:strip).each do |line|
            next if line.empty? || !line.include?("./gradlew")
            next unless line.match?(no_config_cache_re)
            next if line.match?(isolated_projects_false_re)

            array_vars = line.scan(/\$\{([A-Za-z_][A-Za-z0-9_]*)\[@\]\}/).flatten
            handled_by_array = array_vars.any? do |var|
              run_script.match?(/\b#{Regexp.escape(var)}\+=\([^)]*-Dorg\.gradle\.unsafe\.isolated-projects=false/)
            end
            next if handled_by_array

            errors << "#{loc}: Gradle invocation passes --no-configuration-cache without -Dorg.gradle.unsafe.isolated-projects=false while gradle.properties enables org.gradle.unsafe.isolated-projects=true"
          end
        end

        uses = step["uses"].to_s.strip
        if uses.start_with?("gradle/actions/")
          with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
          with_cfg.each do |arg_key, raw_val|
            val = raw_val.to_s
            if val.match?(no_config_cache_re) && !val.match?(isolated_projects_false_re)
              errors << "#{loc}: Gradle action #{uses} (#{arg_key}) passes --no-configuration-cache without -Dorg.gradle.unsafe.isolated-projects=false while gradle.properties enables org.gradle.unsafe.isolated-projects=true"
            end
          end
        end
      end
    end
  end
end

# 8c. Enforce persist-credentials: false on every actions/checkout step across workflows and composite actions
#     with zero exceptions.
checkout_workflow_paths = Dir.glob(File.join(repo_root, ".github", "workflows", "*.{yml,yaml}")).sort
checkout_action_paths = Dir.glob(File.join(repo_root, ".github", "actions", "**", "action.{yml,yaml}")).sort
(checkout_workflow_paths + checkout_action_paths).each do |file_path|
  rel_path = file_path.delete_prefix("#{repo_root}/")
  doc = YAML.safe_load(File.read(file_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  next unless doc.is_a?(Hash)

  step_groups = []
  if doc["jobs"].is_a?(Hash)
    doc["jobs"].each do |job_id, job|
      next unless job.is_a?(Hash) && job["steps"].is_a?(Array)

      step_groups << ["job #{job_id}", job["steps"]]
    end
  end
  if doc["runs"].is_a?(Hash) && doc["runs"]["steps"].is_a?(Array)
    step_groups << ["composite", doc["runs"]["steps"]]
  end

  step_groups.each do |group_label, steps|
    steps.each_with_index do |step, idx|
      next unless step.is_a?(Hash)

      uses = step["uses"].to_s.strip.downcase
      next unless uses == "actions/checkout" || uses.start_with?("actions/checkout@")

      step_label = step["name"] || "step ##{idx + 1}"
      loc = "#{rel_path} (#{group_label}, #{step_label.inspect})"
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      persist = with_cfg["persist-credentials"]
      has_persist_false = (persist == false || persist.to_s.strip.downcase == "false")

      unless has_persist_false
        errors << "#{loc}: actions/checkout must set persist-credentials: false (got #{persist.inspect})"
      end
    end
  end
end

# 9. Validate checkReleaseBuilds parity in AGENTS.md, app-build task parity in docs/AUTO-PUBLISH.md,
#    and omit dead lint-results uploads from non-lint build jobs when checkReleaseBuilds is false.
app_gradle_path = File.join(repo_root, "app", "build.gradle.kts")
check_release_builds = nil
if !File.exist?(app_gradle_path)
  errors << "app/build.gradle.kts: required file not found"
else
  app_gradle_text = File.read(app_gradle_path, encoding: "UTF-8")
  lint_block_match = app_gradle_text.match(/\blint\s*\{(.*?)\n\s*\}/m)
  lint_block = lint_block_match ? lint_block_match[1] : ""
  crb_matches = lint_block.scan(/\bcheckReleaseBuilds\s*=\s*(true|false)\b/).flatten
  if crb_matches.length != 1
    errors << "app/build.gradle.kts: expected exactly one checkReleaseBuilds = <true|false> setting in lint { ... } (found #{crb_matches.inspect})"
  else
    check_release_builds = crb_matches.first
    agents_crb_matches = agents_text.scan(/\bcheckReleaseBuilds\s*=\s*(true|false)\b/).flatten.uniq
    unless agents_crb_matches == [check_release_builds]
      errors << "AGENTS.md: must document checkReleaseBuilds = #{check_release_builds} matching app/build.gradle.kts (found #{agents_crb_matches.inspect})"
    end
    if check_release_builds == "false" && agents_text.match?(/\bvital\s+lint\b/i)
      errors << "AGENTS.md: must not claim vital lint runs during :app:assembleRelease when app/build.gradle.kts sets checkReleaseBuilds = false"
    end
  end
end

app_build_job = reusable_jobs["app-build"]
if app_build_job.is_a?(Hash) && app_build_job["steps"].is_a?(Array)
  app_build_tasks = app_build_job["steps"].flat_map do |step|
    next [] unless step.is_a?(Hash)

    run_script = step["run"].to_s
    next [] unless run_script.match?(/\.\/gradlew\b/)
    next [] if run_script.include?("--dry-run")

    run_script.scan(/(?:^|\s)(:[A-Za-z0-9_-]+(?::[A-Za-z0-9_-]+)+)(?=\s|$)/).flatten
  end
  app_build_job_name = app_build_job["name"].to_s
  auto_publish_app_build_lines = auto_publish_text.lines.select do |line|
    line.include?("verify / #{app_build_job_name}")
  end
  if auto_publish_app_build_lines.empty?
    errors << "docs/AUTO-PUBLISH.md: missing documentation line for \"verify / #{app_build_job_name}\""
  else
    doc_cmd = auto_publish_app_build_lines.map { |l| l[/`([^`]*\.\/gradlew\b[^`]*)`/, 1] }.compact.first
    if doc_cmd.nil?
      errors << "docs/AUTO-PUBLISH.md: missing ./gradlew command for \"verify / #{app_build_job_name}\""
    else
      doc_tasks = doc_cmd.scan(/(?:^|\s)(:[A-Za-z0-9_-]+(?::[A-Za-z0-9_-]+)+)(?=\s|$)/).flatten
      unless doc_tasks == app_build_tasks
        errors << "docs/AUTO-PUBLISH.md: Gradle tasks for \"verify / #{app_build_job_name}\" (#{doc_tasks.inspect}) must match reusable-verify.yml job app-build (#{app_build_tasks.inspect})"
      end
    end
  end
end

if check_release_builds == "false"
  [
    ["reusable-verify.yml", reusable_jobs],
    ["publish.yml", publish_wf.is_a?(Hash) && publish_wf["jobs"].is_a?(Hash) ? publish_wf["jobs"] : {}]
  ].each do |wf_name, jobs_map|
    jobs_map.each do |job_id, job|
      next unless job.is_a?(Hash) && job["steps"].is_a?(Array)

      runs_lint = job["steps"].any? do |step|
        step.is_a?(Hash) && step["run"].to_s.match?(/(?:^|\s):[A-Za-z0-9_-]+:lint[A-Za-z0-9_-]*(?=\s|$)/)
      end
      next if runs_lint

      job["steps"].each_with_index do |step, idx|
        next unless step.is_a?(Hash)
        next unless step["uses"].to_s.start_with?("actions/upload-artifact@")

        with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
        upload_path = with_cfg["path"].to_s
        if upload_path.include?("app/build/reports/lint-results-*.*")
          step_label = step["name"] || "step ##{idx + 1}"
          errors << "#{wf_name} (job #{job_id}, #{step_label.inspect}): non-lint build job must not upload app/build/reports/lint-results-*.* when app/build.gradle.kts sets checkReleaseBuilds = false"
        end
      end
    end
  end
end
end

# 10. Validate .github/workflows/ruleset-drift-check.yml runs live ruleset drift verification on schedule and workflow_dispatch.
drift_wf_path = File.join(repo_root, ".github", "workflows", "ruleset-drift-check.yml")
if !File.exist?(drift_wf_path)
  errors << "ruleset-drift-check.yml: file not found"
else
  drift_wf = YAML.safe_load(File.read(drift_wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  if !drift_wf.is_a?(Hash)
    errors << "ruleset-drift-check.yml: workflow YAML must parse to a mapping"
  else
    drift_triggers = drift_wf.key?("on") ? drift_wf["on"] : drift_wf[true]
    drift_trigger_names = case drift_triggers
                          when Hash then drift_triggers.keys.map(&:to_s)
                          when Array then drift_triggers.map(&:to_s)
                          when String, Symbol then [drift_triggers.to_s]
                          else []
                          end
    %w[schedule workflow_dispatch].each do |req_trigger|
      unless drift_trigger_names.include?(req_trigger)
        errors << "ruleset-drift-check.yml: must declare #{req_trigger} trigger"
      end
    end

    drift_run_scripts = (drift_wf["jobs"].is_a?(Hash) ? drift_wf["jobs"].values : []).flat_map do |job|
      next [] unless job.is_a?(Hash) && job["steps"].is_a?(Array)

      job["steps"].map { |step| step.is_a?(Hash) ? step["run"].to_s : "" }
    end.join("\n")

    invokes_verify = drift_run_scripts.lines.any? do |line|
      stripped = line.strip
      next false if stripped.start_with?("#", "echo ")

      stripped.match?(/tools\/ci\/apply_main_ruleset\.sh[^\n]*--verify(?:-effective)?(?:\s|$)/)
    end
    unless invokes_verify
      errors << "ruleset-drift-check.yml: must invoke tools/ci/apply_main_ruleset.sh with --verify"
    end
  end
end

# 11. Validate .github/workflows/ruleset-sync.yml manual gated sync contract.
sync_wf_path = File.join(repo_root, ".github", "workflows", "ruleset-sync.yml")
if !File.exist?(sync_wf_path)
  errors << "ruleset-sync.yml: file not found"
else
  sync_wf = YAML.safe_load(File.read(sync_wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  if !sync_wf.is_a?(Hash)
    errors << "ruleset-sync.yml: workflow YAML must parse to a mapping"
  else
    sync_triggers = sync_wf.key?("on") ? sync_wf["on"] : sync_wf[true]
    sync_trigger_names = case sync_triggers
                         when Hash then sync_triggers.keys.map(&:to_s)
                         when Array then sync_triggers.map(&:to_s)
                         when String, Symbol then [sync_triggers.to_s]
                         else []
                         end
    unless sync_trigger_names == ["workflow_dispatch"]
      errors << "ruleset-sync.yml: must declare only workflow_dispatch trigger (got #{sync_trigger_names.inspect})"
    end

    sync_perms = sync_wf["permissions"]
    unless sync_perms == { "contents" => "read" }
      errors << "ruleset-sync.yml: top-level permissions must be {contents: read} (got #{sync_perms.inspect})"
    end

    wd_cfg = sync_triggers.is_a?(Hash) ? sync_triggers["workflow_dispatch"] : nil
    dry_run_input = wd_cfg.is_a?(Hash) && wd_cfg["inputs"].is_a?(Hash) ? wd_cfg["inputs"]["dry_run"] : nil
    if !dry_run_input.is_a?(Hash)
      errors << "ruleset-sync.yml: workflow_dispatch.inputs.dry_run must be defined"
    else
      unless dry_run_input["type"].to_s == "boolean"
        errors << "ruleset-sync.yml: workflow_dispatch.inputs.dry_run.type must be boolean (got #{dry_run_input["type"].inspect})"
      end
      unless dry_run_input["default"] == true
        errors << "ruleset-sync.yml: workflow_dispatch.inputs.dry_run.default must be true (got #{dry_run_input["default"].inspect})"
      end
    end

    phase_input = wd_cfg.is_a?(Hash) && wd_cfg["inputs"].is_a?(Hash) ? wd_cfg["inputs"]["phase"] : nil
    if !phase_input.is_a?(Hash)
      errors << "ruleset-sync.yml: workflow_dispatch.inputs.phase must be defined"
    else
      unless phase_input["type"].to_s == "choice"
        errors << "ruleset-sync.yml: workflow_dispatch.inputs.phase.type must be choice (got #{phase_input["type"].inspect})"
      end
      phase_options = phase_input["options"].is_a?(Array) ? phase_input["options"].map(&:to_s) : []
      unless phase_options.sort == %w[phase1 phase2]
        errors << "ruleset-sync.yml: workflow_dispatch.inputs.phase.options must be [\"phase1\", \"phase2\"] (got #{phase_options.inspect})"
      end
      unless phase_input["default"].to_s == "phase2"
        errors << "ruleset-sync.yml: workflow_dispatch.inputs.phase.default must be \"phase2\" (got #{phase_input["default"].inspect})"
      end
    end

    sync_jobs = sync_wf["jobs"]
    if !sync_jobs.is_a?(Hash) || sync_jobs.empty?
      errors << "ruleset-sync.yml: must define jobs"
    else
      sync_jobs.each do |job_id, job|
        next unless job.is_a?(Hash)

        job_if = job["if"].to_s.strip
        unless job_if.include?("github.ref == 'refs/heads/main'")
          errors << "ruleset-sync.yml (job #{job_id}): must restrict execution to refs/heads/main via github.ref == 'refs/heads/main' (got #{job["if"].inspect})"
        end

        job_steps = job["steps"].is_a?(Array) ? job["steps"] : []
        job_steps.each_with_index do |step, idx|
          next unless step.is_a?(Hash)

          uses = step["uses"].to_s.strip
          next if uses.empty? || uses.start_with?("./")

          unless uses =~ /\A[^[:space:]@]+@[0-9a-f]{40}\z/
            step_label = step["name"] || "step ##{idx + 1}"
            errors << "ruleset-sync.yml (job #{job_id}, #{step_label.inspect}): action reference #{uses.inspect} must pin a 40-character lowercase hex commit SHA"
          end
        end
      end

      dry_run_job = sync_jobs["dry-run"]
      if !dry_run_job.is_a?(Hash)
        errors << "ruleset-sync.yml: missing dry-run job"
      else
        dry_env = dry_run_job["environment"]
        unless dry_env.nil?
          errors << "ruleset-sync.yml (job dry-run): must not target an environment (got #{dry_env.inspect})"
        end
        dry_scripts = (dry_run_job["steps"].is_a?(Array) ? dry_run_job["steps"] : []).map { |s| s.is_a?(Hash) ? s["run"].to_s : "" }.join("\n")
        unless dry_scripts.match?(/tools\/ci\/apply_main_ruleset\.sh[^\n]*--dry-run(?:\s|$)/)
          errors << "ruleset-sync.yml (job dry-run): must invoke tools/ci/apply_main_ruleset.sh with --dry-run"
        end
      end

      apply_job = sync_jobs["apply-rulesets"]
      if !apply_job.is_a?(Hash)
        errors << "ruleset-sync.yml: missing apply-rulesets job"
      else
        apply_needs = case apply_job["needs"]
                      when Array then apply_job["needs"].map(&:to_s)
                      when String then [apply_job["needs"]]
                      else []
                      end
        unless apply_needs.include?("dry-run")
          errors << "ruleset-sync.yml (job apply-rulesets): must declare needs: [dry-run] (got #{apply_job["needs"].inspect})"
        end

        apply_if = apply_job["if"].to_s.strip
        unless apply_if.include?("inputs.dry_run == false")
          errors << "ruleset-sync.yml (job apply-rulesets): must guard live apply with inputs.dry_run == false (got #{apply_job["if"].inspect})"
        end

        raw_sync_env = apply_job["environment"]
        sync_env_name = raw_sync_env.is_a?(Hash) ? raw_sync_env["name"].to_s.strip : raw_sync_env.to_s.strip
        unless sync_env_name == "ruleset-admin"
          errors << "ruleset-sync.yml (job apply-rulesets): must target environment: ruleset-admin (got #{raw_sync_env.inspect})"
        end

        apply_steps = apply_job["steps"].is_a?(Array) ? apply_job["steps"] : []
        apply_scripts = apply_steps.map { |s| s.is_a?(Hash) ? s["run"].to_s : "" }.join("\n")
        apply_step_envs = apply_steps.select { |s| s.is_a?(Hash) && s["env"].is_a?(Hash) }.map { |s| s["env"] }

        uses_admin_token = apply_step_envs.any? { |e| e["RULESET_ADMIN_TOKEN"].to_s.strip == "${{ secrets.RULESET_ADMIN_TOKEN }}" }
        unless uses_admin_token
          errors << "ruleset-sync.yml (job apply-rulesets): must pass RULESET_ADMIN_TOKEN from secrets.RULESET_ADMIN_TOKEN without falling back to github.token"
        end

        invokes_apply = apply_scripts.lines.any? do |line|
          stripped = line.strip
          next false if stripped.start_with?("#", "echo ")

          stripped.include?("tools/ci/apply_main_ruleset.sh") &&
            !stripped.include?("--dry-run") &&
            !stripped.include?("--verify")
        end
        unless invokes_apply
          errors << "ruleset-sync.yml (job apply-rulesets): must invoke tools/ci/apply_main_ruleset.sh to apply live rulesets"
        end

        invokes_post_verify = apply_scripts.lines.any? do |line|
          stripped = line.strip
          next false if stripped.start_with?("#", "echo ")

          stripped.match?(/tools\/ci\/apply_main_ruleset\.sh[^\n]*--verify(?:\s|$)/)
        end
        unless invokes_post_verify
          errors << "ruleset-sync.yml (job apply-rulesets): must invoke tools/ci/apply_main_ruleset.sh with --verify after apply"
        end
      end
    end
  end
end

# 12. Enforce physical-device-lab.yml build-vs-FTL-dispatch isolation, environment, main-only gate, input validation, and OIDC credential shredding.
unless ruleset_only
  pdl_wf_path = File.join(repo_root, ".github", "workflows", "physical-device-lab.yml")
  if !File.file?(pdl_wf_path)
    errors << "physical-device-lab.yml: missing workflow file"
  else
    pdl_wf = YAML.safe_load(File.read(pdl_wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
    if !pdl_wf.is_a?(Hash)
      errors << "physical-device-lab.yml: invalid YAML mapping"
    else
      pdl_raw_triggers = pdl_wf.key?("on") ? pdl_wf["on"] : pdl_wf[true]
      pdl_trigger_names = case pdl_raw_triggers
                          when Hash then pdl_raw_triggers.keys.map(&:to_s)
                          when Array then pdl_raw_triggers.map(&:to_s)
                          when String then [pdl_raw_triggers]
                          else []
                          end
      %w[schedule workflow_dispatch].each do |req_trigger|
        unless pdl_trigger_names.include?(req_trigger)
          errors << "physical-device-lab.yml: must declare #{req_trigger} trigger (got #{pdl_trigger_names.inspect})"
        end
      end
      %w[pull_request pull_request_target].each do |forbidden_trigger|
        if pdl_trigger_names.include?(forbidden_trigger)
          errors << "physical-device-lab.yml: must not declare #{forbidden_trigger} trigger"
        end
      end

      pdl_top_perms = pdl_wf["permissions"]
      unless pdl_top_perms.is_a?(Hash) && pdl_top_perms == { "contents" => "read" }
        errors << "physical-device-lab.yml: top-level permissions must be strictly {contents: read} (got #{pdl_top_perms.inspect})"
      end

      pdl_jobs = pdl_wf["jobs"]
      if !pdl_jobs.is_a?(Hash) || pdl_jobs.empty?
        errors << "physical-device-lab.yml: missing jobs mapping"
      else
        expected_preflight_job = "ftl-preflight"
        expected_build_jobs = {
          "build-instrumentation-apks" => "-Plinkpoint.debugAbis=arm64-v8a",
          "build-benchmark-apks" => "-Plinkpoint.benchmarkAbis=arm64-v8a"
        }
        expected_ftl_jobs = {
          "ftl-instrumentation" => "build-instrumentation-apks",
          "ftl-macrobenchmark" => "build-benchmark-apks",
          "ftl-baseline-profile" => "build-benchmark-apks"
        }
        expected_report_jobs = {
          "report-instrumentation" => "ftl-instrumentation",
          "report-macrobenchmark" => "ftl-macrobenchmark"
        }

        ([expected_preflight_job] + expected_build_jobs.keys + expected_ftl_jobs.keys + expected_report_jobs.keys).each do |req_job|
          unless pdl_jobs[req_job].is_a?(Hash)
            errors << "physical-device-lab.yml: missing required job #{req_job}"
          end
        end

        allowed_build_debug_secrets = %w[
          DEBUG_KEYSTORE_BASE64
          DEBUG_KEYSTORE_PASSWORD
          DEBUG_KEY_ALIAS
          DEBUG_KEY_PASSWORD
        ]

        check_pdl_no_secrets = lambda do |node, path_label, allow_debug_signing_secrets|
          case node
          when Hash
            node.each { |k, v| check_pdl_no_secrets.call(v, "#{path_label}.#{k}", allow_debug_signing_secrets) }
          when Array
            node.each_with_index { |item, idx| check_pdl_no_secrets.call(item, "#{path_label}[#{idx}]", allow_debug_signing_secrets) }
          when String
            node.scan(/\bsecrets\s*(?:\.\s*([A-Za-z0-9_]+)|\[[^\]]*\])/) do |match|
              secret_name = match[0]
              next if allow_debug_signing_secrets && secret_name && allowed_build_debug_secrets.include?(secret_name)
              errors << "physical-device-lab.yml (#{path_label}): unprivileged job must not reference secrets.*"
              break
            end
          end
        end

        pdl_jobs.each do |job_id, job|
          next unless job.is_a?(Hash)

          job_id_s = job_id.to_s
          job_perms = job["permissions"]
          grants_id_token = job_perms.is_a?(Hash) && job_perms["id-token"].to_s.strip == "write"
          is_preflight_job = job_id_s == expected_preflight_job
          is_ftl_job = !is_preflight_job && (grants_id_token || expected_ftl_jobs.key?(job_id_s))
          job_steps = job["steps"].is_a?(Array) ? job["steps"] : []

          if is_preflight_job
            unless job_perms.is_a?(Hash) && job_perms == { "contents" => "read" }
              errors << "physical-device-lab.yml (job #{job_id_s}): preflight job permissions must be strictly {contents: read} without id-token: write (got #{job_perms.inspect})"
            end

            raw_env = job["environment"]
            env_name = raw_env.is_a?(Hash) ? raw_env["name"].to_s.strip : raw_env.to_s.strip
            unless env_name == "physical-device-lab"
              errors << "physical-device-lab.yml (job #{job_id_s}): preflight job must target environment: physical-device-lab (got #{raw_env.inspect})"
            end

            job_if = job["if"].to_s.strip
            unless job_if.include?("github.repository == 'Kaleaon/Linkpoint-Android'") &&
                   job_if.include?("github.ref == 'refs/heads/main'")
              errors << "physical-device-lab.yml (job #{job_id_s}): preflight job must guard with github.repository == 'Kaleaon/Linkpoint-Android' and github.ref == 'refs/heads/main' (got #{job["if"].inspect})"
            end
            if job_if.match?(/workflow_dispatch[^\n&]*\|\|[^\n&]*refs\/heads\/main|refs\/heads\/main[^\n&]*\|\|[^\n&]*workflow_dispatch/)
              errors << "physical-device-lab.yml (job #{job_id_s}): preflight job must not allow workflow_dispatch to bypass refs/heads/main (got #{job["if"].inspect})"
            end

            job_outputs = job["outputs"]
            unless job_outputs.is_a?(Hash) && job_outputs["ftl_configured"].to_s.strip != ""
              errors << "physical-device-lab.yml (job #{job_id_s}): preflight job must declare ftl_configured output"
            end

            job_steps.each_with_index do |step, idx|
              next unless step.is_a?(Hash)

              step_label = step["name"] || "step ##{idx + 1}"
              uses = step["uses"].to_s.strip
              run_script = step["run"].to_s
              uncommented_run = run_script.lines.reject { |line| line.lstrip.start_with?("#") }.join

              if uses.start_with?("actions/checkout@")
                errors << "physical-device-lab.yml (job #{job_id_s}, #{step_label.inspect}): preflight job must not run actions/checkout"
              end
              if uncommented_run.match?(/(?:^|\s)\.\/gradlew(?:\s|$)/)
                errors << "physical-device-lab.yml (job #{job_id_s}, #{step_label.inspect}): preflight job must not invoke ./gradlew"
              end
              if uncommented_run.match?(/tools\/ci\/[A-Za-z0-9_.-]+\.py/)
                errors << "physical-device-lab.yml (job #{job_id_s}, #{step_label.inspect}): preflight job must not execute repository Python scripts"
              end
            end
          elsif is_ftl_job
            unless job_perms.is_a?(Hash) && job_perms == { "contents" => "read", "id-token" => "write" }
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch permissions must be strictly {contents: read, id-token: write} (got #{job_perms.inspect})"
            end

            raw_env = job["environment"]
            env_name = raw_env.is_a?(Hash) ? raw_env["name"].to_s.strip : raw_env.to_s.strip
            unless env_name == "physical-device-lab"
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch job must target environment: physical-device-lab (got #{raw_env.inspect})"
            end

            job_if = job["if"].to_s.strip
            unless job_if.include?("github.repository == 'Kaleaon/Linkpoint-Android'") &&
                   job_if.include?("github.ref == 'refs/heads/main'")
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch job must guard with github.repository == 'Kaleaon/Linkpoint-Android' and github.ref == 'refs/heads/main' (got #{job["if"].inspect})"
            end
            if job_if.match?(/workflow_dispatch[^\n&]*\|\|[^\n&]*refs\/heads\/main|refs\/heads\/main[^\n&]*\|\|[^\n&]*workflow_dispatch/)
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch job must not allow workflow_dispatch to bypass refs/heads/main (got #{job["if"].inspect})"
            end
            unless job_if.include?("needs.ftl-preflight.outputs.ftl_configured == 'true'")
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch job must gate on needs.ftl-preflight.outputs.ftl_configured == 'true' (got #{job["if"].inspect})"
            end

            if expected_ftl_jobs.key?(job_id_s)
              raw_needs = job["needs"]
              needs_list = case raw_needs
                           when Array then raw_needs.map(&:to_s)
                           when String then [raw_needs]
                           else []
                           end
              req_build = expected_ftl_jobs[job_id_s]
              unless needs_list.include?(req_build)
                errors << "physical-device-lab.yml (job #{job_id_s}): must declare needs including #{req_build} (got #{raw_needs.inspect})"
              end
              unless needs_list.include?(expected_preflight_job)
                errors << "physical-device-lab.yml (job #{job_id_s}): must declare needs including #{expected_preflight_job} (got #{raw_needs.inspect})"
              end
            end

            if job_id_s == "ftl-baseline-profile" && !job_if.include?("needs.build-benchmark-apks.outputs.run_baseline_profile == 'true'")
              errors << "physical-device-lab.yml (job #{job_id_s}): must enforce weekly Sunday schedule gate via needs.build-benchmark-apks.outputs.run_baseline_profile == 'true'"
            end

            has_pinned_download = false
            has_model_validation = false
            has_os_validation = false
            has_timeout_validation = false
            has_umask_before_oidc = false
            has_always_shred = false

            job_steps.each_with_index do |step, idx|
              next unless step.is_a?(Hash)

              step_label = step["name"] || "step ##{idx + 1}"
              uses = step["uses"].to_s.strip
              run_script = step["run"].to_s
              uncommented_run = run_script.lines.reject { |line| line.lstrip.start_with?("#") }.join

              if uses.start_with?("actions/checkout@")
                errors << "physical-device-lab.yml (job #{job_id_s}, #{step_label.inspect}): id-token: write job must not run actions/checkout"
              end
              if uncommented_run.match?(/(?:^|\s)\.\/gradlew(?:\s|$)/)
                errors << "physical-device-lab.yml (job #{job_id_s}, #{step_label.inspect}): id-token: write job must not invoke ./gradlew"
              end
              if uncommented_run.match?(/tools\/ci\/[A-Za-z0-9_.-]+\.py/)
                errors << "physical-device-lab.yml (job #{job_id_s}, #{step_label.inspect}): id-token: write job must not execute repository Python scripts"
              end

              if uses.start_with?("actions/download-artifact@")
                if uses =~ /\Aactions\/download-artifact@[0-9a-f]{40}\z/
                  has_pinned_download = true
                else
                  errors << "physical-device-lab.yml (job #{job_id_s}, #{step_label.inspect}): actions/download-artifact must be pinned to a 40-character commit SHA (got #{uses.inspect})"
                end
              end

              non_echo_run = uncommented_run.lines.reject { |line| line.lstrip.start_with?("echo ") }.join
              if non_echo_run.match?(/DEVICE_MODEL[^\n]*=~\s*\^\[a-zA-Z0-9\._-\]\{1,64\}\$/)
                has_model_validation = true
              end
              if non_echo_run.match?(/DEVICE_OS_VERSION[^\n]*=~\s*\^\[0-9\]\{2,3\}\$/)
                has_os_validation = true
              end
              if non_echo_run.match?(/DEVICE_TIMEOUT[^\n]*=~\s*\^\(\[1-9\]\|\[1-3\]\[0-9\]\|4\[0-5\]\)m\$/)
                has_timeout_validation = true
              end

              if uncommented_run.include?("github-oidc-token.txt") && uncommented_run.include?("gcp-wif-cred.json")
                umask_idx = uncommented_run.index("umask 077")
                token_idx = uncommented_run.index("github-oidc-token.txt")
                if umask_idx && token_idx && umask_idx < token_idx
                  has_umask_before_oidc = true
                end
              end

              step_if = step["if"].to_s.strip
              if step_if.match?(/\A(?:\$\{\{\s*)?always\(\)(?:\s*\}\})?\z/) &&
                 uncommented_run.include?("github-oidc-token.txt") &&
                 uncommented_run.include?("gcp-wif-cred.json") &&
                 uncommented_run.include?("shred -u -z -n 3") &&
                 uncommented_run.include?("rm -f")
                has_always_shred = true
              end
            end

            unless has_pinned_download
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch job must download APK artifacts via SHA-pinned actions/download-artifact"
            end
            unless has_model_validation && has_os_validation && has_timeout_validation
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch job must validate DEVICE_MODEL, DEVICE_OS_VERSION, and DEVICE_TIMEOUT before invoking gcloud"
            end
            unless has_umask_before_oidc
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch job must set umask 077 before creating temporary OIDC/WIF credential files"
            end
            unless has_always_shred
              errors << "physical-device-lab.yml (job #{job_id_s}): FTL dispatch job must shred github-oidc-token.txt and gcp-wif-cred.json in an if: always() step with shred -u -z -n 3 and rm -f fallback"
            end
          else
            unless job_perms.is_a?(Hash) && job_perms == { "contents" => "read" }
              errors << "physical-device-lab.yml (job #{job_id_s}): unprivileged job permissions must be strictly {contents: read} (got #{job_perms.inspect})"
            end
            if job.key?("environment")
              errors << "physical-device-lab.yml (job #{job_id_s}): unprivileged job must not target an environment (got #{job["environment"].inspect})"
            end
            check_pdl_no_secrets.call(job, "job #{job_id_s}", expected_build_jobs.key?(job_id_s))

            if expected_build_jobs.key?(job_id_s)
              raw_build_needs = job["needs"]
              build_needs_list = case raw_build_needs
                                 when Array then raw_build_needs.map(&:to_s)
                                 when String then [raw_build_needs]
                                 else []
                                 end
              unless build_needs_list.include?(expected_preflight_job)
                errors << "physical-device-lab.yml (job #{job_id_s}): build job must declare needs including #{expected_preflight_job} (got #{raw_build_needs.inspect})"
              end

              build_if = job["if"].to_s.strip
              unless build_if.include?("needs.ftl-preflight.outputs.ftl_configured == 'true'")
                errors << "physical-device-lab.yml (job #{job_id_s}): build job must gate scheduled runs on needs.ftl-preflight.outputs.ftl_configured == 'true' (got #{job["if"].inspect})"
              end
              if build_if.match?(/needs\.ftl-preflight\.outputs\.ftl_configured\s*==\s*'true'[^&]*\|\|[^&]*(?:github\.event_name\s*==\s*'schedule'|github\.event_name\s*!=\s*'workflow_dispatch')/) ||
                 build_if.match?(/(?:github\.event_name\s*==\s*'schedule'|github\.event_name\s*!=\s*'workflow_dispatch')[^&]*\|\|[^&]*needs\.ftl-preflight\.outputs\.ftl_configured\s*==\s*'true'/)
                errors << "physical-device-lab.yml (job #{job_id_s}): build job must not allow schedule runs to bypass needs.ftl-preflight.outputs.ftl_configured == 'true' (got #{job["if"].inspect})"
              end
              if build_if.include?("inputs.build_only_if_unconfigured") &&
                 !build_if.match?(/github\.event_name\s*==\s*'workflow_dispatch'\s*&&\s*inputs\.build_only_if_unconfigured\s*==\s*true/)
                errors << "physical-device-lab.yml (job #{job_id_s}): build_only_if_unconfigured bypass must be strictly scoped to github.event_name == 'workflow_dispatch' && inputs.build_only_if_unconfigured == true (got #{job["if"].inspect})"
              end

              expected_abi_flag = expected_build_jobs[job_id_s]
              build_scripts = job_steps.map { |s| s.is_a?(Hash) ? s["run"].to_s : "" }.join("\n")
              unless build_scripts.include?(expected_abi_flag) && build_scripts.include?("--dependency-verification=strict")
                errors << "physical-device-lab.yml (job #{job_id_s}): build job must invoke Gradle with #{expected_abi_flag} and --dependency-verification=strict"
              end
              unless build_scripts.include?("--no-configuration-cache")
                errors << "physical-device-lab.yml (job #{job_id_s}): build job must invoke Gradle with --no-configuration-cache"
              end
              if isolated_projects_enabled && !build_scripts.match?(isolated_projects_false_re)
                errors << "physical-device-lab.yml (job #{job_id_s}): build job must invoke Gradle with -Dorg.gradle.unsafe.isolated-projects=false alongside --no-configuration-cache"
              end
              apk_uploads = job_steps.select { |s| s.is_a?(Hash) && s["uses"].to_s.start_with?("actions/upload-artifact@") }
              if apk_uploads.empty?
                errors << "physical-device-lab.yml (job #{job_id_s}): build job must upload compiled APKs via actions/upload-artifact"
              else
                apk_uploads.each do |up|
                  with_cfg = up["with"].is_a?(Hash) ? up["with"] : {}
                  overwrite = with_cfg["overwrite"]
                  unless overwrite == true || overwrite.to_s.strip.downcase == "true"
                    errors << "physical-device-lab.yml (job #{job_id_s}): APK actions/upload-artifact must set overwrite: true"
                  end
                  if with_cfg["name"].to_s.include?("github.run_attempt")
                    errors << "physical-device-lab.yml (job #{job_id_s}): cross-job APK artifact name must be run-scoped without github.run_attempt"
                  end
                end
              end
              has_failure_log_upload = apk_uploads.any? do |up|
                up_if = up["if"].to_s
                with_cfg = up["with"].is_a?(Hash) ? up["with"] : {}
                up_if.include?("failure()") && with_cfg["path"].to_s.include?("gradle.log")
              end
              unless has_failure_log_upload
                errors << "physical-device-lab.yml (job #{job_id_s}): build job must upload Gradle build logs on failure()"
              end
            end

            if expected_report_jobs.key?(job_id_s)
              req_ftl = expected_report_jobs[job_id_s]
              raw_needs = job["needs"]
              needs_list = case raw_needs
                           when Array then raw_needs.map(&:to_s)
                           when String then [raw_needs]
                           else []
                           end
              unless needs_list.include?(req_ftl)
                errors << "physical-device-lab.yml (job #{job_id_s}): report job must declare needs including #{req_ftl} (got #{raw_needs.inspect})"
              end
              unless job_steps.any? { |s| s.is_a?(Hash) && s["uses"].to_s.start_with?("actions/download-artifact@") }
                errors << "physical-device-lab.yml (job #{job_id_s}): report job must download raw FTL results via actions/download-artifact"
              end
            end
          end
        end
      end
    end
  end

  # Verify external debug signing workflow coverage and release isolation:
  # 1. Every caller of ./.github/workflows/reusable-verify.yml must explicitly forward all four DEBUG_KEYSTORE_* secrets.
  # 2. Every workflow job executing debug or benchmark APK tasks (excluding --dry-run) must invoke ./.github/actions/setup-debug-keystore
  #    with all four secrets before the Gradle step.
  # 3. publish.yml release jobs (build, build-wear) must never reference DEBUG_KEYSTORE_* / DEBUG_KEY_* secrets or invoke setup-debug-keystore.
  required_debug_signing_secrets = {
    "keystore_base64" => "DEBUG_KEYSTORE_BASE64",
    "store_password" => "DEBUG_KEYSTORE_PASSWORD",
    "key_alias" => "DEBUG_KEY_ALIAS",
    "key_password" => "DEBUG_KEY_PASSWORD"
  }
  debug_apk_task_re = /(?:^|[\s"':])(?:assemble(?:Debug|DebugAndroidTest|Benchmark)|package(?:Debug|DebugAndroidTest|Benchmark)|install(?:Debug|Benchmark)|[A-Za-z0-9_]+(?:Debug|Benchmark)AndroidTest)(?=$|[\s"'\\])/
  dry_run_flag_re = /(?:^|\s)(?:--dry-run|-m)(?=$|\s)/
  debug_secret_ref_re = /\b(?:DEBUG_KEYSTORE_[A-Z0-9_]*|DEBUG_KEY_(?:ALIAS|PASSWORD))\b/

  step_runs_debug_or_benchmark_apk = lambda do |run_script|
    next false unless run_script.is_a?(String) && run_script.include?("gradlew")
    uncommented = run_script.lines.reject { |line| line.lstrip.start_with?("#") }.join
    joined = uncommented.gsub(/\\\r?\n/, " ")
    logical_lines = joined.lines.map(&:strip).reject(&:empty?)
    gradlew_lines = logical_lines.select { |line| line.match?(/(?:^|[\s;&|])(?:\.\/)?gradlew\b/) && !line.match?(/gradlew\s+--stop\b/) }
    next false if gradlew_lines.empty?
    real_gradlew_lines = gradlew_lines.reject { |line| line.match?(dry_run_flag_re) }
    next false if real_gradlew_lines.empty?
    next true if real_gradlew_lines.any? { |line| line.match?(debug_apk_task_re) }
    dry_run_gradlew_lines = gradlew_lines.select { |line| line.match?(dry_run_flag_re) }
    non_dry_run_lines = logical_lines - dry_run_gradlew_lines
    non_dry_run_lines.any? { |line| line.match?(debug_apk_task_re) }
  end

  find_release_debug_leak = lambda do |node, path_label, leaks|
    case node
    when Hash
      node.each do |k, v|
        if k.to_s.match?(debug_secret_ref_re) || k.to_s.include?("setup-debug-keystore")
          leaks << "#{path_label}.#{k}"
        end
        find_release_debug_leak.call(v, "#{path_label}.#{k}", leaks)
      end
    when Array
      node.each_with_index { |item, idx| find_release_debug_leak.call(item, "#{path_label}[#{idx}]", leaks) }
    when String
      if node.match?(debug_secret_ref_re) || node.include?("setup-debug-keystore")
        leaks << path_label
      end
    end
  end

  Dir.glob(File.join(repo_root, ".github", "workflows", "*.yml")).sort.each do |wf_path|
    wf_name = File.basename(wf_path)
    wf_data = YAML.safe_load(File.read(wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
    next unless wf_data.is_a?(Hash) && wf_data["jobs"].is_a?(Hash)

    wf_data["jobs"].each do |job_id, job|
      next unless job.is_a?(Hash)
      job_id_s = job_id.to_s

      if job["uses"].to_s.strip == "./.github/workflows/reusable-verify.yml"
        job_secrets = job["secrets"]
        if !job_secrets.is_a?(Hash)
          errors << "#{wf_name} (job #{job_id_s}): caller of ./.github/workflows/reusable-verify.yml must define an explicit secrets mapping forwarding #{required_debug_signing_secrets.values.join(', ')} (got #{job_secrets.inspect})"
        else
          required_debug_signing_secrets.each_value do |secret_name|
            expected_expr = "${{ secrets.#{secret_name} }}"
            actual_expr = job_secrets[secret_name].to_s.strip
            unless actual_expr == expected_expr
              errors << "#{wf_name} (job #{job_id_s}): caller of ./.github/workflows/reusable-verify.yml must forward #{secret_name}: #{expected_expr} (got #{job_secrets[secret_name].inspect})"
            end
          end
        end
      end

      job_steps = job["steps"].is_a?(Array) ? job["steps"] : []
      first_apk_gradle_idx = job_steps.index do |step|
        step.is_a?(Hash) && step_runs_debug_or_benchmark_apk.call(step["run"])
      end
      if first_apk_gradle_idx
        setup_indices = job_steps.each_index.select do |idx|
          step = job_steps[idx]
          step.is_a?(Hash) && step["uses"].to_s.strip == "./.github/actions/setup-debug-keystore"
        end
        valid_setup_idx = setup_indices.find { |idx| idx < first_apk_gradle_idx }
        if valid_setup_idx.nil?
          errors << "#{wf_name} (job #{job_id_s}): job runs debug or benchmark APK Gradle tasks without invoking ./.github/actions/setup-debug-keystore before the Gradle step"
        else
          setup_with = job_steps[valid_setup_idx]["with"]
          if !setup_with.is_a?(Hash)
            errors << "#{wf_name} (job #{job_id_s}): ./.github/actions/setup-debug-keystore step must pass all four DEBUG_KEYSTORE_* inputs via with:"
          else
            required_debug_signing_secrets.each do |input_name, secret_name|
              expected_expr = "${{ secrets.#{secret_name} }}"
              actual_expr = setup_with[input_name].to_s.strip
              unless actual_expr == expected_expr
                errors << "#{wf_name} (job #{job_id_s}): ./.github/actions/setup-debug-keystore step must pass #{input_name}: #{expected_expr} (got #{setup_with[input_name].inspect})"
              end
            end
          end
        end
      end

      if wf_name == "publish.yml" && %w[build build-wear].include?(job_id_s)
        leaks = []
        find_release_debug_leak.call(job, "jobs.#{job_id_s}", leaks)
        unless leaks.empty?
          errors << "publish.yml (job #{job_id_s}): release build job must not reference DEBUG_KEYSTORE_* secrets or invoke setup-debug-keystore (found at #{leaks.uniq.join(', ')})"
        end
      end
    end
  end
end

unless errors.empty?
  errors.each { |e| STDERR.puts "check_repo_guardrails error: #{e}" }
  exit 1
end

if ruleset_only
  puts "[check_repo_guardrails] OK: ruleset definitions, prune allowlist parity, and ruleset workflow contracts verified."
else
  puts "[check_repo_guardrails] OK: Dependabot risk-tiered groups, main branch ruleset definition, workflow trigger/cache/artifact guardrails, pre-push hook, pre-commit/docs CI parity, publish.yml build gate, shared Android SDK action, verification refresh instrumentation task, and uniform actions/cache SHA pin verified."
end
CHECK_REPO_GUARDRAILS_RUBY_EOF

if [ "$RULESET_ONLY" = true ]; then
    exit 0
fi

# Verify ci.yml non-cancelling main push concurrency, standalone prune-actions-caches.yml, and publish.yml serialized concurrency and verified-commit promotion contract.
ruby -ryaml - "$REPO_ROOT" <<'RUBY'
repo_root = ARGV[0]
errors = []

ci_path = File.join(repo_root, ".github", "workflows", "ci.yml")
ci_wf = YAML.safe_load(File.read(ci_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
if ci_wf.is_a?(Hash) && ci_wf.key?("concurrency")
  errors << "ci.yml: must not set top-level concurrency (use job-level concurrency on verify and main-static-guardrails so fast static guardrails on main pushes never queue behind APK builds)"
end
ci_perms = ci_wf.is_a?(Hash) ? ci_wf["permissions"] : nil
unless ci_perms == { "contents" => "read" }
  errors << "ci.yml: top-level permissions must be strictly { \"contents\" => \"read\" } (got #{ci_perms.inspect})"
end
ci_jobs = ci_wf.is_a?(Hash) && ci_wf["jobs"].is_a?(Hash) ? ci_wf["jobs"] : {}
if ci_jobs.key?("prune-superseded-caches")
  errors << "ci.yml: must not define prune-superseded-caches (extracted to standalone .github/workflows/prune-actions-caches.yml)"
end
ci_jobs.each do |job_id, job|
  next unless job.is_a?(Hash)
  job_perms = job["permissions"]
  next unless job_perms.is_a?(Hash)
  if job_perms["actions"].to_s == "write" || job_perms.values.any? { |v| v.to_s == "write" }
    errors << "ci.yml (job #{job_id}): must not request write permissions (got #{job_perms.inspect})"
  elsif job_perms.key?("actions") && job_id != "scheduled-main-check"
    errors << "ci.yml (job #{job_id}): must not request actions permission (got #{job_perms.inspect})"
  elsif job_id == "scheduled-main-check" && job_perms != { "contents" => "read", "actions" => "read" }
    errors << "ci.yml (job scheduled-main-check): permissions must be strictly { \"contents\" => \"read\", \"actions\" => \"read\" } (got #{job_perms.inspect})"
  end
end
ci_on = ci_wf.is_a?(Hash) ? (ci_wf["on"] || ci_wf[true]) : nil
ci_pr_types = ci_on.is_a?(Hash) && ci_on["pull_request"].is_a?(Hash) ? ci_on["pull_request"]["types"] : nil
unless ci_pr_types.is_a?(Array) && ci_pr_types.sort == %w[opened synchronize reopened ready_for_review closed].sort
  errors << "ci.yml: pull_request must subscribe only to code/lifecycle events, not label events (got #{ci_pr_types.inspect})"
end
ci_schedule = ci_on.is_a?(Hash) ? ci_on["schedule"] : nil
unless ci_schedule.is_a?(Array) && ci_schedule.any? { |entry| entry.is_a?(Hash) && !entry["cron"].to_s.strip.empty? }
  errors << "ci.yml: must declare a schedule trigger with a non-empty cron expression for coalesced main verification (got #{ci_schedule.inspect})"
end
ci_sched_check_job = ci_jobs["scheduled-main-check"]
if !ci_sched_check_job.is_a?(Hash)
  errors << "ci.yml: must define job scheduled-main-check to skip redundant scheduled main verify runs"
else
  sched_check_if = ci_sched_check_job["if"].to_s.strip
  unless sched_check_if == "github.event_name == 'schedule' && github.ref == 'refs/heads/main'"
    errors << "ci.yml (job scheduled-main-check): must run only on scheduled main runs (got #{sched_check_if.inspect})"
  end
  sched_check_outputs = ci_sched_check_job["outputs"]
  unless sched_check_outputs.is_a?(Hash) && !sched_check_outputs["should_verify"].to_s.strip.empty?
    errors << "ci.yml (job scheduled-main-check): outputs must export should_verify"
  end
  sched_check_steps = ci_sched_check_job["steps"].is_a?(Array) ? ci_sched_check_job["steps"] : []
  sched_check_runs = sched_check_steps.map { |s| s.is_a?(Hash) ? s["run"].to_s : "" }.join("\n")
  unless sched_check_runs.include?("actions/workflows/ci.yml/runs?branch=main&head_sha=${HEAD_SHA}&per_page=100") &&
         sched_check_runs.include?("verify / Verify Gate")
    errors << "ci.yml (job scheduled-main-check): must check completed green ci.yml runs for HEAD_SHA with verify / Verify Gate"
  end
end
ci_verify_job = ci_jobs["verify"].is_a?(Hash) ? ci_jobs["verify"] : {}
raw_ci_verify_needs = ci_verify_job["needs"]
ci_verify_needs = case raw_ci_verify_needs
                  when Array then raw_ci_verify_needs.map(&:to_s)
                  when String then [raw_ci_verify_needs]
                  else []
                  end
unless ci_verify_needs.include?("scheduled-main-check")
  errors << "ci.yml (job verify): must declare needs including scheduled-main-check (got #{raw_ci_verify_needs.inspect})"
end
ci_conc = ci_verify_job["concurrency"]
ci_group = ci_conc.is_a?(Hash) ? ci_conc["group"].to_s : ""
ci_cancel = ci_conc.is_a?(Hash) ? ci_conc["cancel-in-progress"] : nil
expected_ci_cancel = "${{ github.event_name == 'pull_request' || github.event_name == 'merge_group' }}"
unless ci_cancel.is_a?(String) && ci_cancel.strip == expected_ci_cancel
  errors << "ci.yml: concurrency.cancel-in-progress must be #{expected_ci_cancel.inspect} so superseded pull_request/merge_group runs cancel while scheduled main and manual dispatches finish without cancellation (got #{ci_cancel.inspect})"
end
expected_ci_group = "${{ github.event_name == 'workflow_dispatch' && format('ci-dispatch-{0}', github.run_id) || format('ci-{0}-{1}-{2}', github.workflow, github.event_name, github.event.pull_request.number || github.ref) }}"
unless ci_group.gsub(/\s+/, " ").strip == expected_ci_group
  errors << "ci.yml: concurrency.group must use the stable workflow/event/PR-or-ref key for code events and dedicated dispatch key for workflow_dispatch (got #{ci_group.inspect})"
end
ci_verify_if = ci_verify_job["if"].to_s.gsub(/\s+/, " ").strip
unless ci_verify_if.include?("!cancelled()") &&
       ci_verify_if.include?("github.event_name == 'pull_request' && !github.event.pull_request.draft && github.event.action != 'closed' && github.event.pull_request.state != 'closed' && !github.event.pull_request.merged") &&
       ci_verify_if.include?("github.event_name == 'merge_group'") &&
       ci_verify_if.include?("github.event_name == 'workflow_dispatch'") &&
       ci_verify_if.include?("github.event_name == 'schedule' && github.ref == 'refs/heads/main' && needs.scheduled-main-check.result == 'success' && needs.scheduled-main-check.outputs.should_verify == 'true'") &&
       !ci_verify_if.include?("github.event_name != 'pull_request'") &&
       !ci_verify_if.include?("github.event_name == 'push'") &&
       !ci_verify_if.include?("labels") &&
       !ci_verify_if.include?("duplicate-pr")
  errors << "ci.yml (job verify): open non-draft code events must run required verification independently of labels, and main verification must run via scheduled-main-check or workflow_dispatch rather than per-push (got #{ci_verify_if.inspect})"
end
ci_guardrails_job = ci_jobs["main-static-guardrails"]
if !ci_guardrails_job.is_a?(Hash)
  errors << "ci.yml: must define job main-static-guardrails so fast static guardrails on main pushes are isolated from APK build concurrency queues"
else
  guardrails_if = ci_guardrails_job["if"].to_s.strip
  unless guardrails_if == "github.event_name == 'push' && github.ref == 'refs/heads/main'"
    errors << "ci.yml (job main-static-guardrails): must run only on main pushes (got #{guardrails_if.inspect})"
  end
  guardrails_conc = ci_guardrails_job["concurrency"]
  guardrails_group = guardrails_conc.is_a?(Hash) ? guardrails_conc["group"].to_s.strip : ""
  unless guardrails_group.include?("github.ref") && !guardrails_group.include?("github.run_id") && guardrails_group != ci_group.gsub(/\s+/, " ").strip
    errors << "ci.yml (job main-static-guardrails): concurrency.group must be ref-scoped (github.ref, not github.run_id) and distinct from verify (got #{guardrails_group.inspect})"
  end
  unless guardrails_conc.is_a?(Hash) && guardrails_conc["cancel-in-progress"] == false
    errors << "ci.yml (job main-static-guardrails): concurrency.cancel-in-progress must be false (got #{guardrails_conc.inspect})"
  end
  guardrails_steps = ci_guardrails_job["steps"].is_a?(Array) ? ci_guardrails_job["steps"] : []
  unless guardrails_steps.any? { |s| s.is_a?(Hash) && s["run"].to_s.include?("tools/ci/check_repo_guardrails.sh") }
    errors << "ci.yml (job main-static-guardrails): must run tools/ci/check_repo_guardrails.sh"
  end
end
ci_cancel_closed_job = ci_jobs["cancel-closed-pr"]
if !ci_cancel_closed_job.is_a?(Hash)
  errors << "ci.yml: must define job cancel-closed-pr so closed or merged pull_request events cancel active verify runs"
else
  cancel_closed_if = ci_cancel_closed_job["if"].to_s.gsub(/\s+/, " ").strip
  unless cancel_closed_if.include?("github.event_name == 'pull_request'") &&
         cancel_closed_if.include?("github.event.action == 'closed'") &&
         cancel_closed_if.include?("github.event.pull_request.state == 'closed'") &&
         cancel_closed_if.include?("github.event.pull_request.merged") &&
         !cancel_closed_if.include?("github.event.action != 'closed'") &&
         !cancel_closed_if.include?("github.event_name == 'push'") &&
         !cancel_closed_if.include?("github.event_name == 'schedule'")
    errors << "ci.yml (job cancel-closed-pr): must run only on closed or merged pull_request events (got #{cancel_closed_if.inspect})"
  end
  cancel_closed_conc = ci_cancel_closed_job["concurrency"]
  cancel_closed_group = cancel_closed_conc.is_a?(Hash) ? cancel_closed_conc["group"].to_s.gsub(/\s+/, " ").strip : ""
  expected_pr_group_expr = "format('ci-{0}-{1}-{2}', github.workflow, github.event_name, github.event.pull_request.number || github.ref)"
  unless cancel_closed_group == "${{ #{expected_pr_group_expr} }}" || cancel_closed_group == expected_ci_group
    errors << "ci.yml (job cancel-closed-pr): concurrency.group must share verify's PR concurrency group expression (got #{cancel_closed_group.inspect})"
  end
  cancel_closed_cancel = cancel_closed_conc.is_a?(Hash) ? cancel_closed_conc["cancel-in-progress"] : nil
  expected_cancel_closed_cancel = "${{ github.event_name == 'pull_request' }}"
  unless cancel_closed_cancel.is_a?(String) && cancel_closed_cancel.strip == expected_cancel_closed_cancel
    errors << "ci.yml (job cancel-closed-pr): concurrency.cancel-in-progress must be #{expected_cancel_closed_cancel.inspect} (got #{cancel_closed_cancel.inspect})"
  end
  if ci_cancel_closed_job["runs-on"].to_s.strip != "ubuntu-latest"
    errors << "ci.yml (job cancel-closed-pr): runs-on must be ubuntu-latest (got #{ci_cancel_closed_job["runs-on"].inspect})"
  end
  cancel_closed_timeout = ci_cancel_closed_job["timeout-minutes"]
  unless cancel_closed_timeout.is_a?(Integer) && cancel_closed_timeout > 0 && cancel_closed_timeout <= 5
    errors << "ci.yml (job cancel-closed-pr): timeout-minutes must be a short positive integer <= 5 (got #{cancel_closed_timeout.inspect})"
  end
  if ci_cancel_closed_job.key?("secrets")
    errors << "ci.yml (job cancel-closed-pr): must not request secrets"
  end
  cancel_closed_steps = ci_cancel_closed_job["steps"].is_a?(Array) ? ci_cancel_closed_job["steps"] : []
  if cancel_closed_steps.empty? || cancel_closed_steps.any? { |s| s.is_a?(Hash) && s["uses"].to_s.include?("actions/checkout") }
    errors << "ci.yml (job cancel-closed-pr): must have a lightweight no-op step without repository checkout"
  end
end

prune_wf_path = File.join(repo_root, ".github", "workflows", "prune-actions-caches.yml")
if !File.exist?(prune_wf_path)
  errors << "prune-actions-caches.yml: standalone scheduled cache pruning workflow not found"
else
  prune_wf = YAML.safe_load(File.read(prune_wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  if !prune_wf.is_a?(Hash)
    errors << "prune-actions-caches.yml: workflow YAML must parse to a mapping"
  else
    prune_on = prune_wf["on"] || prune_wf[true]
    if !prune_on.is_a?(Hash) || !prune_on.key?("schedule") || !prune_on.key?("workflow_dispatch")
      errors << "prune-actions-caches.yml: must declare both schedule and workflow_dispatch triggers"
    end
    prune_perms = prune_wf["permissions"]
    unless prune_perms == { "contents" => "read" }
      errors << "prune-actions-caches.yml: top-level permissions must be { \"contents\" => \"read\" } (got #{prune_perms.inspect})"
    end
    prune_conc = prune_wf["concurrency"]
    unless prune_conc.is_a?(Hash) && !prune_conc["group"].to_s.strip.empty? && prune_conc["cancel-in-progress"] == false
      errors << "prune-actions-caches.yml: must set a non-empty concurrency.group with cancel-in-progress: false (got #{prune_conc.inspect})"
    end
    prune_jobs = prune_wf["jobs"].is_a?(Hash) ? prune_wf["jobs"] : {}
    prune_job = prune_jobs["prune-superseded-caches"]
    if !prune_job.is_a?(Hash)
      errors << "prune-actions-caches.yml: must define job prune-superseded-caches"
    else
      unless prune_job["permissions"] == { "contents" => "read", "actions" => "write" }
        errors << "prune-actions-caches.yml (job prune-superseded-caches): permissions must be { \"contents\" => \"read\", \"actions\" => \"write\" } (got #{prune_job["permissions"].inspect})"
      end
      prune_if = prune_job["if"].to_s.gsub(/\s+/, " ").strip
      expected_prune_if = "github.ref == 'refs/heads/main' && (github.event_name != 'workflow_run' || github.event.workflow_run.conclusion != 'cancelled')"
      unless prune_if == expected_prune_if
        errors << "prune-actions-caches.yml (job prune-superseded-caches): if must skip cancelled workflow_run completions on main (#{expected_prune_if.inspect}, got #{prune_if.inspect})"
      end
      prune_steps = prune_job["steps"].is_a?(Array) ? prune_job["steps"] : []
      prune_scripts = prune_steps.map { |s| s.is_a?(Hash) ? s["run"].to_s : "" }.join("\n")
      unless prune_scripts.include?('python3 tools/ci/prune_actions_caches.py --repo "${GITHUB_REPOSITORY}"')
        errors << "prune-actions-caches.yml (job prune-superseded-caches): must run python3 tools/ci/prune_actions_caches.py --repo \"${GITHUB_REPOSITORY}\""
      end
    end
  end
end

opensim_path = File.join(repo_root, ".github", "workflows", "opensim-live.yml")
opensim_wf = YAML.safe_load(File.read(opensim_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
opensim_group = opensim_wf.is_a?(Hash) && opensim_wf["concurrency"].is_a?(Hash) ? opensim_wf["concurrency"]["group"].to_s : ""
unless opensim_group.include?("format('opensim-live-noop-{0}', github.run_id)") &&
       opensim_group.include?("github.event.action == 'labeled'") &&
       opensim_group.include?("github.event.action == 'unlabeled'") &&
       opensim_group.include?("github.event.label.name != 'duplicate-pr'") &&
       opensim_group.include?("github.event.label.name != 'run-opensim-benchmarks'")
  errors << "opensim-live.yml: concurrency.group must route unrelated pull_request labeled/unlabeled events to format('opensim-live-noop-{0}', github.run_id) while preserving duplicate-pr and run-opensim-benchmarks (got #{opensim_group.inspect})"
end
opensim_on = opensim_wf.is_a?(Hash) ? (opensim_wf["on"] || opensim_wf[true]) : nil
opensim_pr_types = opensim_on.is_a?(Hash) && opensim_on["pull_request"].is_a?(Hash) ? opensim_on["pull_request"]["types"] : nil
unless opensim_pr_types.is_a?(Array) && %w[labeled unlabeled].all? { |event| opensim_pr_types.include?(event) }
  errors << "opensim-live.yml: duplicate gate must still evaluate labeled and unlabeled events"
end
opensim_caller_job = opensim_wf.is_a?(Hash) && opensim_wf["jobs"].is_a?(Hash) ? opensim_wf["jobs"]["opensim-live"] : nil
unless opensim_caller_job.is_a?(Hash) && opensim_caller_job["uses"] == "./.github/workflows/reusable-opensim-live.yml"
  errors << "opensim-live.yml (job opensim-live): must invoke ./.github/workflows/reusable-opensim-live.yml (got #{opensim_caller_job.is_a?(Hash) ? opensim_caller_job["uses"].inspect : "missing"})"
end
opensim_caller_if = opensim_caller_job.is_a?(Hash) ? opensim_caller_job["if"].to_s : ""
unless opensim_caller_if.include?("github.event.action != 'labeled'") &&
       opensim_caller_if.include?("github.event.action != 'unlabeled'") &&
       opensim_caller_if.include?("github.event.label.name == 'duplicate-pr'") &&
       opensim_caller_if.include?("github.event.label.name == 'run-opensim-benchmarks'")
  errors << "opensim-live.yml (job opensim-live): if guard must skip unrelated pull_request labeled/unlabeled events while preserving duplicate-pr and run-opensim-benchmarks (got #{opensim_caller_if.inspect})"
end
reusable_opensim_path = File.join(repo_root, ".github", "workflows", "reusable-opensim-live.yml")
if !File.exist?(reusable_opensim_path)
  errors << "reusable-opensim-live.yml: reusable workflow not found"
else
  reusable_opensim_wf = YAML.safe_load(File.read(reusable_opensim_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  opensim_gate_if = reusable_opensim_wf.is_a?(Hash) && reusable_opensim_wf["jobs"].is_a?(Hash) && reusable_opensim_wf["jobs"]["opensim-live-gate"].is_a?(Hash) ? reusable_opensim_wf["jobs"]["opensim-live-gate"]["if"].to_s : ""
  if opensim_gate_if.include?("labeled") || opensim_gate_if.include?("duplicate-pr")
    errors << "reusable-opensim-live.yml (job opensim-live-gate): required gate job must not skip labeled/unlabeled/duplicate-pr events at job if (got #{opensim_gate_if.inspect})"
  end
end

publish_path = File.join(repo_root, ".github", "workflows", "publish.yml")
publish_wf = YAML.safe_load(File.read(publish_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
publish_on = publish_wf.is_a?(Hash) ? (publish_wf["on"] || publish_wf[true]) : nil
publish_wf_run = publish_on.is_a?(Hash) ? publish_on["workflow_run"] : nil
publish_wf_run_workflows = publish_wf_run.is_a?(Hash) && publish_wf_run["workflows"].is_a?(Array) ? publish_wf_run["workflows"].map(&:to_s) : []
publish_wf_run_types = publish_wf_run.is_a?(Hash) && publish_wf_run["types"].is_a?(Array) ? publish_wf_run["types"].map(&:to_s) : []
publish_wf_run_branches = publish_wf_run.is_a?(Hash) && publish_wf_run["branches"].is_a?(Array) ? publish_wf_run["branches"].map(&:to_s) : []
unless publish_wf_run_workflows.include?("CI") && publish_wf_run_types.include?("completed") && publish_wf_run_branches.include?("main")
  errors << "publish.yml: must declare workflow_run trigger for workflows: [\"CI\"], types: [completed], branches: [main] (got #{publish_wf_run.inspect})"
end
publish_conc = publish_wf.is_a?(Hash) ? publish_wf["concurrency"] : nil
publish_conc_group = publish_conc.is_a?(Hash) ? publish_conc["group"].to_s.strip : ""
unless publish_conc_group == "publish-android-release-${{ github.ref }}"
  errors << "publish.yml: top-level concurrency.group must be \"publish-android-release-${{ github.ref }}\" (got #{publish_conc.is_a?(Hash) ? publish_conc["group"].inspect : publish_conc.inspect})"
end
unless publish_conc.is_a?(Hash) && publish_conc["cancel-in-progress"] == false
  errors << "publish.yml: top-level concurrency.cancel-in-progress must be false (got #{publish_conc.is_a?(Hash) ? publish_conc["cancel-in-progress"].inspect : publish_conc.inspect})"
end
publish_jobs = publish_wf.is_a?(Hash) && publish_wf["jobs"].is_a?(Hash) ? publish_wf["jobs"] : {}

check_changes_job = publish_jobs["check-changes"]
if !check_changes_job.is_a?(Hash)
  errors << "publish.yml: missing check-changes job"
else
  check_outputs = check_changes_job["outputs"]
  %w[should_publish target_sha verification_mode ci_run_id].each do |out_key|
    unless check_outputs.is_a?(Hash) && !check_outputs[out_key].to_s.strip.empty?
      errors << "publish.yml (job check-changes): outputs must export #{out_key}"
    end
  end
  check_steps = check_changes_job["steps"].is_a?(Array) ? check_changes_job["steps"] : []
  check_runs = check_steps.map { |s| s.is_a?(Hash) ? s["run"].to_s : "" }.join("\n")
  unless check_runs.include?("GITHUB_STEP_SUMMARY")
    errors << "publish.yml (job check-changes): must write release check status to GITHUB_STEP_SUMMARY"
  end
  unless check_runs.include?("exit 1")
    errors << "publish.yml (job check-changes): must fail loud (exit 1) when unreleased non-docs changes are blocked"
  end
  unless check_runs.include?("actions/workflows/ci.yml/runs?branch=main&head_sha=${HEAD_SHA}&per_page=100")
    errors << "publish.yml (job check-changes): must query ci.yml runs for HEAD_SHA with branch=main&head_sha=${HEAD_SHA}&per_page=100"
  end
  if check_runs.include?("/commits?sha=")
    errors << "publish.yml (job check-changes): must not rely on unpaginated /commits?sha= history scan"
  end
  if check_runs.include?("/compare/${candidate_sha}...${HEAD_SHA}") || check_runs.include?("SELECTED_SHA")
    errors << "publish.yml (job check-changes): must not promote earlier ancestor commits; scheduled runs must target HEAD_SHA for SLSA OIDC parity"
  end
  unless check_runs.include?("verify / Verify Gate")
    errors << "publish.yml (job check-changes): must verify that promoted ci.yml runs completed verify / Verify Gate"
  end
  unless check_runs.include?('"queued"') && check_runs.include?('"in_progress"') && check_runs.include?("Deferred (ci.yml active)")
    errors << "publish.yml (job check-changes): must defer cleanly when a non-cancelled ci.yml run for HEAD_SHA is queued or in_progress instead of launching duplicate verify-full"
  end
  if check_runs.include?("Proceeding (scheduled verify fallback)")
    errors << "publish.yml (job check-changes): must not fall back to reusable-verify on schedule runs"
  end
  unless check_runs.include?("Deferred (awaiting green Verify Gate)")
    errors << "publish.yml (job check-changes): must defer cleanly when scheduled main HEAD has no green Verify Gate"
  end
end

verify_full_job = publish_jobs["verify-full"]
if !verify_full_job.is_a?(Hash)
  errors << "publish.yml: missing verify-full job"
else
  vf_conc = verify_full_job["concurrency"]
  vf_conc_group = vf_conc.is_a?(Hash) ? vf_conc["group"].to_s.strip : ""
  if vf_conc_group.empty?
    errors << "publish.yml (job verify-full): must set a non-empty concurrency.group"
  end
  unless vf_conc.is_a?(Hash) && vf_conc["cancel-in-progress"] == false
    errors << "publish.yml (job verify-full): must set concurrency.cancel-in-progress: false (got #{vf_conc.is_a?(Hash) ? vf_conc["cancel-in-progress"].inspect : vf_conc.inspect})"
  end
  unless verify_full_job["uses"].to_s.strip == "./.github/workflows/reusable-verify.yml"
    errors << "publish.yml (job verify-full): must call ./.github/workflows/reusable-verify.yml (got #{verify_full_job["uses"].inspect})"
  end
  vf_if = verify_full_job["if"].to_s
  unless vf_if.include?("github.event_name == 'workflow_dispatch'") && vf_if.include?("needs.check-changes.outputs.verification_mode == 'reusable-verify'")
    errors << "publish.yml (job verify-full): must gate on github.event_name == 'workflow_dispatch' and needs.check-changes.outputs.verification_mode == 'reusable-verify' (got #{verify_full_job["if"].inspect})"
  end
  vf_with = verify_full_job["with"].is_a?(Hash) ? verify_full_job["with"] : {}
  expected_non_blocking = "${{ github.event_name == 'workflow_dispatch' && inputs.override_instrumentation_failure }}"
  unless vf_with["instrumentation_non_blocking"].to_s.strip == expected_non_blocking
    errors << "publish.yml (job verify-full): instrumentation_non_blocking must be #{expected_non_blocking.inspect} so schedule events require full blocking verification (got #{vf_with["instrumentation_non_blocking"].inspect})"
  end
end

verify_job = publish_jobs["verify"]
if verify_job.is_a?(Hash)
  v_conc = verify_job["concurrency"]
  unless v_conc.is_a?(Hash) && v_conc["cancel-in-progress"] == false
    errors << "publish.yml (job verify): must set concurrency.cancel-in-progress: false (got #{v_conc.is_a?(Hash) ? v_conc["cancel-in-progress"].inspect : v_conc.inspect})"
  end
  raw_verify_needs = verify_job["needs"]
  verify_needs_list = case raw_verify_needs
                      when Array then raw_verify_needs.map(&:to_s)
                      when String then [raw_verify_needs]
                      else []
                      end
  %w[check-changes verify-full].each do |required_need|
    unless verify_needs_list.include?(required_need)
      errors << "publish.yml (job verify): must declare needs including #{required_need} (got #{raw_verify_needs.inspect})"
    end
  end
  verify_outputs = verify_job["outputs"]
  %w[target_sha verification_mode ci_run_id].each do |out_key|
    unless verify_outputs.is_a?(Hash) && !verify_outputs[out_key].to_s.strip.empty?
      errors << "publish.yml (job verify): outputs must export #{out_key}"
    end
  end
  verify_steps = verify_job["steps"].is_a?(Array) ? verify_job["steps"] : []
  verify_runs = verify_steps.map { |s| s.is_a?(Hash) ? s["run"].to_s : "" }.join("\n")
  unless verify_runs.include?("verify / Verify Gate")
    errors << "publish.yml (job verify): must validate required \"verify / Verify Gate\" job status for promoted ci.yml runs"
  end
  unless verify_runs.include?('if [ "${EVENT_NAME:-}" != "workflow_dispatch" ]; then')
    errors << "publish.yml (job verify): must restrict verification_mode=reusable-verify strictly to workflow_dispatch events"
  end
  has_verify_head_parity = verify_steps.any? do |step|
    next false unless step.is_a?(Hash)
    step_env = step["env"].is_a?(Hash) ? step["env"] : {}
    run_text = step["run"].to_s
    parity_idx = run_text.index('if [ "$TARGET_SHA" != "$HEAD_SHA" ]; then')
    mode_idx = run_text.index('if [ "${VERIFICATION_MODE:-}" = "reusable-verify" ]; then')
    step_env["HEAD_SHA"].to_s.strip == "${{ github.sha }}" &&
      step_env["TARGET_SHA"].to_s.strip == "${{ needs.check-changes.outputs.target_sha }}" &&
      !parity_idx.nil? &&
      !mode_idx.nil? &&
      parity_idx < mode_idx
  end
  unless has_verify_head_parity
    errors << "publish.yml (job verify): must enforce fail-closed target_sha == github.sha parity for all verification modes before branching on VERIFICATION_MODE"
  end
end

%w[build build-wear].each do |job_id|
  job = publish_jobs[job_id]
  next unless job.is_a?(Hash)

  job_steps = job["steps"].is_a?(Array) ? job["steps"] : []
  checkout_steps = job_steps.select do |step|
    step.is_a?(Hash) && step["uses"].to_s.start_with?("actions/checkout@")
  end
  if checkout_steps.empty?
    errors << "publish.yml (job #{job_id}): missing actions/checkout step"
  else
    checkout_steps.each do |step|
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      checkout_ref = with_cfg["ref"].to_s.strip
      unless checkout_ref == "${{ needs.verify.outputs.target_sha }}"
        errors << "publish.yml (job #{job_id}): actions/checkout must check out ref: ${{ needs.verify.outputs.target_sha }} (got #{with_cfg["ref"].inspect})"
      end
    end
  end

  build_cache_restore_steps = job_steps.select do |step|
    next false unless step.is_a?(Hash)
    uses = step["uses"].to_s
    with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
    uses.start_with?("actions/cache/restore@") && with_cfg["path"].to_s.strip == "~/.gradle/caches/build-cache-1"
  end
  if build_cache_restore_steps.empty?
    errors << "publish.yml (job #{job_id}): missing actions/cache/restore step for ~/.gradle/caches/build-cache-1"
  else
    build_cache_restore_steps.each do |step|
      with_cfg = step["with"].is_a?(Hash) ? step["with"] : {}
      cache_key = with_cfg["key"].to_s.strip
      if !cache_key.include?("${{ needs.verify.outputs.target_sha }}") || cache_key.include?("${{ github.sha }}")
        errors << "publish.yml (job #{job_id}): build-cache-1 restore key must use ${{ needs.verify.outputs.target_sha }} instead of ${{ github.sha }} (got #{with_cfg["key"].inspect})"
      end
    end
  end
end

release_job = publish_jobs["release"]
if release_job.is_a?(Hash)
  release_steps = release_job["steps"].is_a?(Array) ? release_job["steps"] : []
  attest_idx = release_steps.index do |step|
    step.is_a?(Hash) && step["uses"].to_s.start_with?("actions/attest-build-provenance@")
  end
  if attest_idx.nil?
    errors << "publish.yml (job release): missing actions/attest-build-provenance step"
  else
    prior_steps = release_steps[0...attest_idx]
    has_release_parity_guard = prior_steps.any? do |step|
      next false unless step.is_a?(Hash)
      step_env = step["env"].is_a?(Hash) ? step["env"] : {}
      run_text = step["run"].to_s
      step_env["TARGET_SHA"].to_s.strip == "${{ needs.verify.outputs.target_sha }}" &&
        step_env["HEAD_SHA"].to_s.strip == "${{ github.sha }}" &&
        run_text.include?('"$TARGET_SHA" != "$HEAD_SHA"') &&
        run_text.include?("exit 1")
    end
    unless has_release_parity_guard
      errors << "publish.yml (job release): must enforce fail-closed target_sha == github.sha parity before actions/attest-build-provenance"
    end
  end
  publish_release_steps = release_steps.select do |step|
    step.is_a?(Hash) && step["name"].to_s == "Publish GitHub Release"
  end
  if publish_release_steps.empty?
    errors << "publish.yml (job release): missing Publish GitHub Release step"
  else
    pub_env = publish_release_steps.first["env"].is_a?(Hash) ? publish_release_steps.first["env"] : {}
    unless pub_env["COMMIT_SHA"].to_s.strip == "${{ needs.verify.outputs.target_sha }}"
      errors << "publish.yml (job release): Publish GitHub Release must set COMMIT_SHA: ${{ needs.verify.outputs.target_sha }} (got #{pub_env["COMMIT_SHA"].inspect})"
    end
  end
end

warm_wf_path = File.join(repo_root, ".github", "workflows", "warm-lint-caches.yml")
if !File.exist?(warm_wf_path)
  errors << "warm-lint-caches.yml: canonical cache warming workflow not found"
else
  warm_wf = YAML.safe_load(File.read(warm_wf_path, encoding: "UTF-8"), permitted_classes: [Symbol], aliases: true)
  if !warm_wf.is_a?(Hash)
    errors << "warm-lint-caches.yml: workflow YAML must parse to a mapping"
  else
    warm_on = warm_wf["on"] || warm_wf[true]
    warm_sched = warm_on.is_a?(Hash) ? warm_on["schedule"] : nil
    warm_crons = warm_sched.is_a?(Array) ? warm_sched.map { |e| e.is_a?(Hash) ? e["cron"].to_s.strip : "" } : []
    unless warm_on.is_a?(Hash) && warm_on.key?("workflow_dispatch") && warm_crons.any? { |c| c.match?(%r{\A\d+\s+(?:\*|\d+-\d+)/4\s+\*\s+\*\s+\*\z}) }
      errors << "warm-lint-caches.yml: must declare a 4-hour schedule cron and workflow_dispatch (got schedule=#{warm_crons.inspect})"
    end
    warm_perms = warm_wf["permissions"]
    unless warm_perms == { "contents" => "read" }
      errors << "warm-lint-caches.yml: top-level permissions must be { \"contents\" => \"read\" } (got #{warm_perms.inspect})"
    end
    warm_conc = warm_wf["concurrency"]
    unless warm_conc.is_a?(Hash) && !warm_conc["group"].to_s.strip.empty? && warm_conc["cancel-in-progress"] == false
      errors << "warm-lint-caches.yml: must set a non-empty concurrency.group with cancel-in-progress: false (got #{warm_conc.inspect})"
    end
    warm_jobs = warm_wf["jobs"].is_a?(Hash) ? warm_wf["jobs"] : {}
    { "warm-app-debug" => "app-debug", "warm-lib-debug" => "lib-debug" }.each do |build_job_id, expected_scope|
      build_job = warm_jobs[build_job_id]
      if !build_job.is_a?(Hash)
        errors << "warm-lint-caches.yml: must define job #{build_job_id} to warm canonical #{expected_scope} build cache on main"
      else
        unless build_job["if"].to_s.strip == "github.ref == 'refs/heads/main'"
          errors << "warm-lint-caches.yml (job #{build_job_id}): must guard with if: github.ref == 'refs/heads/main' (got #{build_job["if"].inspect})"
        end
        build_steps = build_job["steps"].is_a?(Array) ? build_job["steps"] : []
        setup_gradle_step = build_steps.find { |s| s.is_a?(Hash) && s["uses"].to_s.start_with?("gradle/actions/setup-gradle@") }
        if !setup_gradle_step.is_a?(Hash)
          errors << "warm-lint-caches.yml (job #{build_job_id}): must invoke gradle/actions/setup-gradle with cache-read-only: true"
        else
          sg_with = setup_gradle_step["with"].is_a?(Hash) ? setup_gradle_step["with"] : {}
          unless sg_with["cache-read-only"] == true &&
                 sg_with["gradle-home-cache-excludes"].to_s.strip == "caches/build-cache-1"
            errors << "warm-lint-caches.yml (job #{build_job_id}): setup-gradle must be read-only (cache-read-only: true) with gradle-home-cache-excludes: caches/build-cache-1 (got #{sg_with.inspect})"
          end
        end
        build_save = build_steps.find { |s| s.is_a?(Hash) && s["uses"].to_s.start_with?("actions/cache/save@") }
        if !build_save.is_a?(Hash)
          errors << "warm-lint-caches.yml (job #{build_job_id}): must save canonical #{expected_scope} Gradle build cache"
        else
          save_key = build_save["with"].is_a?(Hash) ? build_save["with"]["key"].to_s.strip : ""
          expected_key = "gradle-build-cache-v2-${{ runner.os }}-#{expected_scope}-${{ github.sha }}-${{ github.run_attempt }}${{ inputs.force_refresh == true && format('-{0}', github.run_id) || '' }}"
          unless save_key == expected_key
            errors << "warm-lint-caches.yml (job #{build_job_id}): build cache save key must target #{expected_scope} with force_refresh run-ID suffix (got #{save_key.inspect})"
          end
        end
      end
    end
    %w[warm-app-lint-debug warm-lib-lint-debug].each do |lint_job_id|
      lint_job = warm_jobs[lint_job_id]
      if !lint_job.is_a?(Hash)
        errors << "warm-lint-caches.yml: missing #{lint_job_id} job"
      elsif !lint_job["if"].to_s.include?("github.ref == 'refs/heads/main'")
        errors << "warm-lint-caches.yml (job #{lint_job_id}): must guard execution on refs/heads/main (got #{lint_job["if"].inspect})"
      end
    end
  end
end

unless errors.empty?
  errors.each { |e| STDERR.puts "check_repo_guardrails error: #{e}" }
  exit 1
end
puts "[check_repo_guardrails] OK: ci.yml scheduled main verification, warm-lint-caches.yml canonical cache warming, and publish.yml verified-commit promotion contract verified."
RUBY

if [ "$DOCS_ONLY" = true ]; then
    echo "[check_repo_guardrails] OK: --docs-only guardrails verified (executable bits, workflows, rulesets, and docs parity)."
    exit 0
fi

# Enforce the repository no-R8 build policy across Gradle scripts, build-logic sources, *.pro files, GitHub workflows, and composite actions.
python3 -c 'import os, re, subprocess, sys
from pathlib import Path

repo_root = Path(sys.argv[1])
sys.path.insert(0, str(repo_root / "tools" / "ci"))
from kotlin_lexing_helpers import strip_kotlin_comments as strip_gradle_comments

skip_dirs = {".git", ".gradle", "build", ".idea"}
policy_note = "R8 minification and ProGuard rules are prohibited by the no-R8 build policy (Dec 15, 2026 directive)."


gradle_rules = (
    (
        re.compile(r"\b(?:is)?[Mm]inifyEnabled\s*(?:=|\s)\s*true\b|\bsetMinifyEnabled\s*\(\s*true\s*\)"),
        "enables R8 minification (isMinifyEnabled = true)",
    ),
    (
        re.compile(r"\b(?:is)?[Ss]hrinkResources\s*(?:=|\s)\s*true\b|\bsetShrinkResources\s*\(\s*true\s*\)"),
        "enables R8 resource shrinking (isShrinkResources = true)",
    ),
    (
        re.compile(
            r"\b(?:isRemoveUnusedCode|removeUnusedCode|isObfuscate|obfuscate"
            r"|isRemoveUnusedResources|removeUnusedResources|isOptimizeCode|optimizeCode)\s*(?:=|\s)\s*true\b"
            r"|\bset(?:RemoveUnusedCode|Obfuscate|RemoveUnusedResources|OptimizeCode)\s*\(\s*true\s*\)"
        ),
        "enables AGP postprocessing R8 minification/obfuscation",
    ),
    (
        re.compile(r"\b(?:proguardFiles?|consumerProguardFiles?)\b"),
        "declares ProGuard configuration (proguardFiles)",
    ),
    (
        re.compile(r"\btestProguardFiles?\b"),
        "declares test ProGuard configuration (testProguardFile)",
    ),
    (
        re.compile(r"\bgetDefaultProguardFile\s*\("),
        "references default ProGuard rules (getDefaultProguardFile)",
    ),
    (
        re.compile(r"\bminifiedDebug\b"),
        "references prohibited minifiedDebug build type",
    ),
)

workflow_rules = (
    (
        re.compile(r"\baudit_r8_outputs\.py\b"),
        "invokes prohibited R8 audit script (audit_r8_outputs.py)",
    ),
    (
        re.compile(r"\bminifiedDebug\b"),
        "references prohibited minifiedDebug build type",
    ),
    (
        re.compile(r"\bmapping\.txt\b"),
        "references prohibited R8 mapping artifact (mapping.txt)",
    ),
    (
        re.compile(r"\bmapping\.zip\b"),
        "references prohibited R8 mapping archive (mapping.zip)",
    ),
    (
        re.compile(r"\bretrace\b", re.IGNORECASE),
        "references prohibited R8 retrace tooling (retrace)",
    ),
)

gradle_properties_r8_rule = re.compile(r"^android\.enableR8[^\s=:]*")

errors: list[str] = []

# 1. Scan all Gradle scripts (*.gradle and *.gradle.kts) and build-logic/buildSrc plugin sources after stripping comments.
gradle_files: list[Path] = []
for dirpath, dirnames, filenames in os.walk(repo_root):
    dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
    for name in sorted(filenames):
        if name.endswith(".gradle") or name.endswith(".gradle.kts"):
            gradle_files.append(Path(dirpath) / name)

gradle_file_set = set(gradle_files)
build_logic_suffixes = (".kt", ".kts", ".java", ".groovy")
build_logic_files: list[Path] = []
for build_logic_rel in ("build-logic/src", "buildSrc/src"):
    build_logic_dir = repo_root / build_logic_rel
    if not build_logic_dir.is_dir():
        continue
    for dirpath, dirnames, filenames in os.walk(build_logic_dir):
        dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
        for name in sorted(filenames):
            if name.endswith(build_logic_suffixes):
                candidate = Path(dirpath) / name
                if candidate not in gradle_file_set:
                    build_logic_files.append(candidate)

for gradle_file in sorted(
    gradle_files + build_logic_files,
    key=lambda p: p.relative_to(repo_root).as_posix(),
):
    rel = gradle_file.relative_to(repo_root).as_posix()
    raw = gradle_file.read_text(encoding="utf-8")
    stripped = strip_gradle_comments(raw)
    file_matches: list[tuple[int, int, str]] = []
    for rule_idx, (pattern, reason) in enumerate(gradle_rules):
        for match in pattern.finditer(stripped):
            line_no = stripped.count("\n", 0, match.start()) + 1
            file_matches.append((line_no, rule_idx, reason))
    for line_no, _rule_idx, reason in sorted(file_matches):
        errors.append(
            f"check_repo_guardrails error: {rel}:{line_no}: {reason}. {policy_note}"
        )

# 2. Scan gradle.properties files outside skip_dirs for active android.enableR8* properties.
gradle_properties_files: list[Path] = []
for dirpath, dirnames, filenames in os.walk(repo_root):
    dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
    for name in sorted(filenames):
        if name == "gradle.properties":
            gradle_properties_files.append(Path(dirpath) / name)

for prop_file in sorted(gradle_properties_files, key=lambda p: p.relative_to(repo_root).as_posix()):
    rel = prop_file.relative_to(repo_root).as_posix()
    for line_no, line in enumerate(prop_file.read_text(encoding="utf-8").splitlines(), start=1):
        stripped_line = line.lstrip()
        if not stripped_line or stripped_line.startswith("#") or stripped_line.startswith("!"):
            continue
        match = gradle_properties_r8_rule.match(stripped_line)
        if match:
            prop_name = match.group(0)
            errors.append(
                f"check_repo_guardrails error: {rel}:{line_no}: configures prohibited R8 Gradle property ({prop_name}). {policy_note}"
            )

# 3. Reject any tracked or working-tree *.pro files across the repository.
pro_files: set[str] = set()
for dirpath, dirnames, filenames in os.walk(repo_root):
    dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
    for name in sorted(filenames):
        if name.endswith(".pro"):
            rel = (Path(dirpath) / name).relative_to(repo_root).as_posix()
            pro_files.add(rel)

if (repo_root / ".git").exists():
    proc = subprocess.run(
        ["git", "ls-files", "--", "*.pro"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode == 0:
        for line in proc.stdout.splitlines():
            line = line.strip()
            if line:
                pro_files.add(line)

for pro_rel in sorted(pro_files):
    errors.append(
        f"check_repo_guardrails error: {pro_rel}: ProGuard rule file is not allowed. {policy_note}"
    )

# 4. Reject R8 audit, mapping, retrace, and minifiedDebug references in GitHub workflows and composite actions.
workflows_dir = repo_root / ".github" / "workflows"
workflow_files: list[Path] = []
if workflows_dir.is_dir():
    workflow_files = sorted(
        (p for p in workflows_dir.iterdir() if p.is_file() and p.suffix in (".yml", ".yaml")),
        key=lambda p: p.relative_to(repo_root).as_posix(),
    )

actions_dir = repo_root / ".github" / "actions"
action_files: list[Path] = []
if actions_dir.is_dir():
    for dirpath, dirnames, filenames in os.walk(actions_dir):
        dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
        for name in sorted(filenames):
            if name.endswith(".yml") or name.endswith(".yaml"):
                action_files.append(Path(dirpath) / name)
    action_files.sort(key=lambda p: p.relative_to(repo_root).as_posix())

for wf_file in workflow_files + action_files:
    rel = wf_file.relative_to(repo_root).as_posix()
    for line_no, line in enumerate(wf_file.read_text(encoding="utf-8").splitlines(), start=1):
        if line.lstrip().startswith("#"):
            continue
        for pattern, reason in workflow_rules:
            if pattern.search(line):
                errors.append(
                    f"check_repo_guardrails error: {rel}:{line_no}: {reason}. {policy_note}"
                )

if errors:
    for err in errors:
        print(err, file=sys.stderr)
    sys.exit(1)

print(
    f"[check_repo_guardrails] OK: no-R8 policy verified ({len(gradle_files)} Gradle script(s), "
    f"{len(build_logic_files)} build-logic source file(s), "
    f"{len(gradle_properties_files)} gradle.properties file(s), 0 *.pro files, "
    f"{len(workflow_files)} workflow(s), {len(action_files)} composite action(s))."
)
' "$REPO_ROOT"

# Verify :wear and all dynamically discovered Android library modules align unit test memory, GC flags, and fork capping with app/build.gradle.kts.
python3 -c 'import re, sys
from pathlib import Path

repo_root = Path(sys.argv[1])
sys.path.insert(0, str(repo_root / "tools" / "ci"))
from kotlin_lexing_helpers import strip_kotlin_comments as strip_gradle_comments

SINGLE_QUOTE = chr(39)


def to_camel_case(module_name: str) -> str:
    parts = [part for part in re.split(r"[-_]", module_name) if part]
    if not parts:
        return ""
    first = parts[0][0].lower() + parts[0][1:]
    rest = [part[0].upper() + part[1:] for part in parts[1:]]
    return first + "".join(rest)


def build_module_spec(dir_name: str) -> tuple[str, str, str, tuple[tuple[str, str], ...]]:
    module_name = f":{dir_name}"
    rel_path = f"{dir_name}/build.gradle.kts"
    camel_name = to_camel_case(dir_name)
    heap_prop = f"linkpoint.{camel_name}TestMaxHeapSize"
    forks_prop = f"linkpoint.{camel_name}TestMaxParallelForks"
    required_tokens = (
        ("configureTestWorkerIsolation(", "shared worker isolation helper (configureTestWorkerIsolation)"),
        ("DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE", "metaspace cap (DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE / 1024m)"),
        ("linkpoint.maxTestForks", "-Plinkpoint.maxTestForks support"),
        (forks_prop, f"-P{forks_prop} support"),
        (heap_prop, f"-P{heap_prop} support"),
    )
    return (module_name, rel_path, heap_prop, required_tokens)



def find_block_spans(source: str, pattern: str, openers: tuple[str, ...]) -> list[tuple[int, int]]:
    spans: list[tuple[int, int]] = []
    n = len(source)
    for match in re.finditer(pattern, source):
        i = match.end()
        while i < n and source[i].isspace():
            i += 1
        if i >= n or source[i] not in openers:
            continue
        opener = source[i]
        closer = ")" if opener == "(" else "}"
        start = i
        depth = 0
        while i < n:
            ch = source[i]
            if ch == "\"" or ch == SINGLE_QUOTE:
                quote = ch
                i += 1
                while i < n:
                    if source[i] == "\\" and i + 1 < n:
                        i += 2
                    elif source[i] == quote:
                        i += 1
                        break
                    else:
                        i += 1
                continue
            if ch == opener:
                depth += 1
            elif ch == closer:
                depth -= 1
                if depth == 0:
                    spans.append((start, i + 1))
                    break
            i += 1
    return spans


def find_do_first_spans(source: str) -> list[tuple[int, int]]:
    return find_block_spans(source, r"\bdoFirst\b", ("(", "{"))


def find_benchmark_test_spans(source: str) -> list[tuple[int, int]]:
    return find_block_spans(
        source,
        r"\btasks\s*\.\s*register\s*<\s*Test\s*>\s*\(\s*\"benchmarkTest\"\s*\)",
        ("{",),
    )


android_library_plugin_re = re.compile(
    r"\b(?:id\s*\(\s*\"(?:linkpoint\.android-(?:compose-)?library(?:-robolectric)?|com\.android\.library)\"\s*\)"
    r"|alias\s*\(\s*libs\.plugins\.android\.library\s*\))"
)
non_android_library_modules = {
    "app",
    "build-logic",
    "core",
    "macrobenchmark",
    "mockgrid",
    "wear",
    "wear-contract",
}
module_specs: list[tuple[str, str, str, tuple[tuple[str, str], ...]]] = [build_module_spec("wear")]
seen_module_dirs: set[str] = {"wear"}
settings_file = repo_root / "settings.gradle.kts"
if settings_file.is_file():
    settings_stripped = strip_gradle_comments(settings_file.read_text(encoding="utf-8"))
    for include_match in re.finditer(r"\binclude\s*\(([^)]*)\)", settings_stripped):
        for dir_name in re.findall(r"\":([A-Za-z0-9_-]+)\"", include_match.group(1)):
            if dir_name in seen_module_dirs or dir_name in non_android_library_modules:
                continue
            seen_module_dirs.add(dir_name)
            build_file = repo_root / dir_name / "build.gradle.kts"
            if not build_file.is_file():
                module_specs.append(build_module_spec(dir_name))
                continue
            build_stripped = strip_gradle_comments(build_file.read_text(encoding="utf-8"))
            if android_library_plugin_re.search(build_stripped):
                module_specs.append(build_module_spec(dir_name))

convention_plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryConventionPlugin.kt"
robolectric_convention_plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidLibraryRobolectricConventionPlugin.kt"
compose_convention_plugin_rel = "build-logic/src/main/kotlin/app/linkpoint/buildlogic/AndroidComposeLibraryConventionPlugin.kt"
convention_plugin_checked = False
robolectric_convention_plugin_checked = False
compose_convention_plugin_checked = False
convention_plugin_required_tokens = (
    ("configureTestWorkerIsolation(", "shared worker isolation helper (configureTestWorkerIsolation)"),
    ("DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE", "metaspace cap (DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE / 512m)"),
    ("linkpoint.maxTestForks", "-Plinkpoint.maxTestForks support"),
    ("linkpoint.${camelModuleName}TestMaxParallelForks", "per-module TestMaxParallelForks support"),
    ("linkpoint.${camelModuleName}TestMaxHeapSize", "per-module TestMaxHeapSize support"),
)
robolectric_convention_plugin_required_tokens = (
    ("configureTestWorkerIsolation(", "shared worker isolation helper (configureTestWorkerIsolation)"),
    ("DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE", "metaspace cap (DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE / 1024m)"),
    ("linkpoint.${camelModuleName}TestMaxHeapSize", "per-module TestMaxHeapSize support"),
    ("linkpoint.robolectric-test-limiter", "shared Robolectric test limiter plugin (linkpoint.robolectric-test-limiter)"),
)

errors: list[str] = []
verified_modules: list[tuple[str, str]] = []
skipped_modules: list[tuple[str, str]] = []

for module_name, rel_path, heap_prop, required_tokens in module_specs:
    gradle_file = repo_root / rel_path
    if not gradle_file.is_file():
        skipped_modules.append((module_name, rel_path))
        continue

    raw = gradle_file.read_text(encoding="utf-8")
    stripped = strip_gradle_comments(raw)

    benchmark_test_spans = find_benchmark_test_spans(stripped)
    for hardcoded_2g in re.finditer(r"\bmaxHeapSize\s*=\s*\"2[gG]\"", stripped):
        pos = hardcoded_2g.start()
        if any(start <= pos < end for start, end in benchmark_test_spans):
            continue
        line_no = stripped.count("\n", 0, pos) + 1
        errors.append(
            f"check_repo_guardrails error: {rel_path}:{line_no}: must not hardcode maxHeapSize = \"2g\"; use {heap_prop} with 1536m default."
        )

    do_first_spans = find_do_first_spans(stripped)
    for match in re.finditer(r"\bavailableProcessors\s*\(\s*\)", stripped):
        pos = match.start()
        if not any(start <= pos < end for start, end in do_first_spans):
            line_no = stripped.count("\n", 0, pos) + 1
            errors.append(
                f"check_repo_guardrails error: {rel_path}:{line_no}: availableProcessors() must be evaluated inside doFirst to keep the Gradle configuration cache portable."
            )

    uses_base_library_convention = bool(
        re.search(r"\bid\s*\(\s*\"linkpoint\.android-library\"\s*\)", stripped)
    )
    uses_robolectric_library_convention = bool(
        re.search(r"\bid\s*\(\s*\"linkpoint\.android-library-robolectric\"\s*\)", stripped)
    )
    uses_compose_library_convention = bool(
        re.search(r"\bid\s*\(\s*\"linkpoint\.android-compose-library\"\s*\)", stripped)
    )
    uses_android_library_convention = (
        uses_base_library_convention
        or uses_robolectric_library_convention
        or uses_compose_library_convention
    )
    if uses_android_library_convention:
        if not convention_plugin_checked:
            convention_plugin_checked = True
            plugin_file = repo_root / convention_plugin_rel
            if not plugin_file.is_file():
                errors.append(
                    f"check_repo_guardrails error: {rel_path}: applies linkpoint.android-library but {convention_plugin_rel} is missing."
                )
            else:
                plugin_stripped = strip_gradle_comments(plugin_file.read_text(encoding="utf-8"))
                for hardcoded_2g in re.finditer(r"\bmaxHeapSize\s*=\s*\"2[gG]\"", plugin_stripped):
                    line_no = plugin_stripped.count("\n", 0, hardcoded_2g.start()) + 1
                    errors.append(
                        f"check_repo_guardrails error: {convention_plugin_rel}:{line_no}: must not hardcode maxHeapSize = \"2g\"; use linkpoint.${{camelModuleName}}TestMaxHeapSize with 512m default."
                    )
                plugin_do_first_spans = find_do_first_spans(plugin_stripped)
                for match in re.finditer(r"\bavailableProcessors\s*\(\s*\)", plugin_stripped):
                    pos = match.start()
                    if not any(start <= pos < end for start, end in plugin_do_first_spans):
                        line_no = plugin_stripped.count("\n", 0, pos) + 1
                        errors.append(
                            f"check_repo_guardrails error: {convention_plugin_rel}:{line_no}: availableProcessors() must be evaluated inside doFirst to keep the Gradle configuration cache portable."
                        )
                for token, label in convention_plugin_required_tokens:
                    needle = token if token.startswith("configureTestWorkerIsolation") or token.startswith("DEFAULT_") else f"\"{token}\""
                    if needle not in plugin_stripped:
                        errors.append(
                            f"check_repo_guardrails error: {convention_plugin_rel}: missing required {label}."
                        )
                if "\"linkpoint.robolectric-test-limiter\"" in plugin_stripped:
                    errors.append(
                        f"check_repo_guardrails error: {convention_plugin_rel}: pure-JVM Android library base plugin must not apply linkpoint.robolectric-test-limiter."
                    )
        if uses_compose_library_convention and not compose_convention_plugin_checked:
            compose_convention_plugin_checked = True
            compose_plugin_file = repo_root / compose_convention_plugin_rel
            if not compose_plugin_file.is_file():
                errors.append(
                    f"check_repo_guardrails error: {rel_path}: applies linkpoint.android-compose-library but {compose_convention_plugin_rel} is missing."
                )
            else:
                compose_stripped = strip_gradle_comments(compose_plugin_file.read_text(encoding="utf-8"))
                if "\"linkpoint.android-library\"" not in compose_stripped:
                    errors.append(
                        f"check_repo_guardrails error: {compose_convention_plugin_rel}: missing required linkpoint.android-library plugin."
                    )
                if "\"linkpoint.android-library-robolectric\"" in compose_stripped:
                    errors.append(
                        f"check_repo_guardrails error: {compose_convention_plugin_rel}: Compose library convention plugin must not apply linkpoint.android-library-robolectric unconditionally."
                    )
                if "\"linkpoint.robolectric-test-limiter\"" in compose_stripped:
                    errors.append(
                        f"check_repo_guardrails error: {compose_convention_plugin_rel}: Compose library convention plugin must not apply linkpoint.robolectric-test-limiter unconditionally."
                    )
        if uses_robolectric_library_convention and not robolectric_convention_plugin_checked:
            robolectric_convention_plugin_checked = True
            robo_plugin_file = repo_root / robolectric_convention_plugin_rel
            if not robo_plugin_file.is_file():
                errors.append(
                    f"check_repo_guardrails error: {rel_path}: applies linkpoint.android-library-robolectric but {robolectric_convention_plugin_rel} is missing."
                )
            else:
                robo_stripped = strip_gradle_comments(robo_plugin_file.read_text(encoding="utf-8"))
                for hardcoded_2g in re.finditer(r"\bmaxHeapSize\s*=\s*\"2[gG]\"", robo_stripped):
                    line_no = robo_stripped.count("\n", 0, hardcoded_2g.start()) + 1
                    errors.append(
                        f"check_repo_guardrails error: {robolectric_convention_plugin_rel}:{line_no}: must not hardcode maxHeapSize = \"2g\"; use linkpoint.${{camelModuleName}}TestMaxHeapSize with 1536m default."
                    )
                robo_do_first_spans = find_do_first_spans(robo_stripped)
                for match in re.finditer(r"\bavailableProcessors\s*\(\s*\)", robo_stripped):
                    pos = match.start()
                    if not any(start <= pos < end for start, end in robo_do_first_spans):
                        line_no = robo_stripped.count("\n", 0, pos) + 1
                        errors.append(
                            f"check_repo_guardrails error: {robolectric_convention_plugin_rel}:{line_no}: availableProcessors() must be evaluated inside doFirst to keep the Gradle configuration cache portable."
                        )
                for token, label in robolectric_convention_plugin_required_tokens:
                    needle = token if token.startswith("configureTestWorkerIsolation") or token.startswith("DEFAULT_") else f"\"{token}\""
                    if needle not in robo_stripped:
                        errors.append(
                            f"check_repo_guardrails error: {robolectric_convention_plugin_rel}: missing required {label}."
                        )
    else:
        for token, label in required_tokens:
            needle = token if token.startswith("configureTestWorkerIsolation") or token.startswith("DEFAULT_") else f"\"{token}\""
            if needle not in stripped:
                errors.append(
                    f"check_repo_guardrails error: {rel_path}: missing required {label}."
                )

    verified_modules.append((module_name, rel_path))

android_plugin_re = re.compile(
    r"\b(?:id\s*\(\s*\"(?:com\.android\.(?:application|library|test)|linkpoint\.android-(?:compose-)?library(?:-robolectric)?)\"\s*\)"
    r"|alias\s*\(\s*libs\.plugins\.android\.(?:application|library|test)\s*\))"
)
robolectric_limiter_re = re.compile(r"\bid\s*\(\s*\"linkpoint\.robolectric-test-limiter\"\s*\)")
android_library_base_convention_re = re.compile(r"\bid\s*\(\s*\"linkpoint\.android-library\"\s*\)")
android_library_robolectric_convention_re = re.compile(r"\bid\s*\(\s*\"linkpoint\.android-library-robolectric\"\s*\)")
android_compose_library_convention_re = re.compile(r"\bid\s*\(\s*\"linkpoint\.android-compose-library\"\s*\)")
verified_test_limiter_modules: list[str] = []
verified_pure_jvm_modules: list[str] = []

for build_file in sorted(repo_root.glob("*/build.gradle.kts")):
    module_dir = build_file.parent
    if module_dir.name == "build-logic":
        continue
    if not (module_dir / "src/test").is_dir():
        continue
    stripped_module = strip_gradle_comments(build_file.read_text(encoding="utf-8"))
    if not android_plugin_re.search(stripped_module):
        continue
    rel_build = build_file.relative_to(repo_root).as_posix()
    has_direct_limiter = bool(robolectric_limiter_re.search(stripped_module))
    has_base_convention = bool(android_library_base_convention_re.search(stripped_module))
    has_robolectric_convention = bool(android_library_robolectric_convention_re.search(stripped_module))
    has_compose_convention = bool(android_compose_library_convention_re.search(stripped_module))
    if (has_base_convention or has_compose_convention) and not has_robolectric_convention:
        if has_direct_limiter:
            errors.append(
                f"check_repo_guardrails error: {rel_build}: pure-JVM Android library should not apply id(\"linkpoint.robolectric-test-limiter\") directly; opt into id(\"linkpoint.android-library-robolectric\") if Robolectric is required."
            )
        verified_pure_jvm_modules.append(f":{module_dir.name}")
        continue
    if has_robolectric_convention:
        robo_plugin_file = repo_root / robolectric_convention_plugin_rel
        if not robo_plugin_file.is_file():
            errors.append(
                f"check_repo_guardrails error: {rel_build}: applies linkpoint.android-library-robolectric but {robolectric_convention_plugin_rel} is missing."
            )
        else:
            robo_plugin_stripped = strip_gradle_comments(robo_plugin_file.read_text(encoding="utf-8"))
            if "\"linkpoint.robolectric-test-limiter\"" not in robo_plugin_stripped:
                errors.append(
                    f"check_repo_guardrails error: {robolectric_convention_plugin_rel}: missing required shared Robolectric test limiter plugin (linkpoint.robolectric-test-limiter)."
                )
    elif not has_direct_limiter:
        errors.append(
            f"check_repo_guardrails error: {rel_build}: Android module with src/test must apply id(\"linkpoint.robolectric-test-limiter\") (directly or via id(\"linkpoint.android-library-robolectric\"))."
        )
    verified_test_limiter_modules.append(f":{module_dir.name}")

if errors:
    for err in errors:
        print(err, file=sys.stderr)
    sys.exit(1)

for module_name, rel_path in skipped_modules:
    print(f"[check_repo_guardrails] OK: {rel_path} not present; skipping {module_name} unit test guardrail.")

for module_name, rel_path in verified_modules:
    print(f"[check_repo_guardrails] OK: {rel_path} ({module_name}) unit test memory, GC flags, and doFirst fork caps verified.")

if verified_test_limiter_modules:
    joined_limiter_modules = ", ".join(verified_test_limiter_modules)
    print(
        f"[check_repo_guardrails] OK: Robolectric Android modules with src/test apply linkpoint.robolectric-test-limiter ({joined_limiter_modules})."
    )
if verified_pure_jvm_modules:
    joined_pure_jvm_modules = ", ".join(verified_pure_jvm_modules)
    print(
        f"[check_repo_guardrails] OK: Pure-JVM Android library modules omit linkpoint.robolectric-test-limiter ({joined_pure_jvm_modules})."
    )
' "$REPO_ROOT"

python3 -c '
import pathlib, re, sys

repo_root = pathlib.Path(sys.argv[1])
errors: list[str] = []

libs_toml = repo_root / "gradle/libs.versions.toml"
if libs_toml.is_file():
    for lineno, line in enumerate(libs_toml.read_text(encoding="utf-8").splitlines(), 1):
        stripped = line.split("#", 1)[0]
        if "material-icons-extended" in stripped or "compose-icons-extended" in stripped:
            errors.append(
                f"check_repo_guardrails error: gradle/libs.versions.toml:{lineno}: "
                "must not declare material-icons-extended / compose-icons-extended (use vendored icons in :viewer-theme)."
            )

verif_xml = repo_root / "gradle/verification-metadata.xml"
if verif_xml.is_file():
    for lineno, line in enumerate(verif_xml.read_text(encoding="utf-8").splitlines(), 1):
        if "material-icons-extended" in line:
            errors.append(
                f"check_repo_guardrails error: gradle/verification-metadata.xml:{lineno}: "
                "must not retain material-icons-extended verification entries."
            )

for build_file in sorted(repo_root.glob("**/build.gradle.kts")):
    rel = build_file.relative_to(repo_root).as_posix()
    if rel.startswith(".gradle/") or "/build/" in f"/{rel}":
        continue
    for lineno, line in enumerate(build_file.read_text(encoding="utf-8").splitlines(), 1):
        code = line.split("//", 1)[0]
        if re.search(r"\bcompose\.icons\.extended\b|material-icons-extended", code):
            errors.append(
                f"check_repo_guardrails error: {rel}:{lineno}: "
                "must not depend on material-icons-extended / libs.compose.icons.extended (use vendored icons in :viewer-theme)."
            )

if errors:
    for err in errors:
        print(err, file=sys.stderr)
    sys.exit(1)

print("[check_repo_guardrails] OK: No Gradle module, version catalog, or verification metadata references material-icons-extended.")
' "$REPO_ROOT"
